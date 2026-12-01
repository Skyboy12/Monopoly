package engine;

import model.Dice;
import model.GameRoom;
import model.Player;
import model.PlayerStatus;
import model.RoomStatus;
import model.event.GameEvent;
import model.event.GameEventManager;
import model.item.FortuneSwapItem;
import model.item.Item;
import model.item.ItemFactory;
import model.item.ItemTargetContext;
import model.item.ItemTriggerPhase;
import model.tile.JackpotTile;
import model.tile.PropertyTile;
import model.tile.RailroadProperty;
import model.tile.StreetProperty;
import model.tile.Tile;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Game Engine Authoritative chịu trách nhiệm điều phối luật chơi,
 * validate lượt đi và thực hiện hành động cờ tỷ phú.
 *
 * Server là nguồn sự thật duy nhất.
 * Mọi command được xử lý tuần tự theo từng GameRoom.
 */
public class GameEngine {

    public static final int MAX_TURNS = 80;

    private final GameRoom room;
    private TurnPhase currentPhase;

    private int consecutiveDoubles;
    private boolean swappedPositionThisTurn = false;
    private int landedTileIndex = -1;
    private int landedHouseCount = 0;
    private boolean landedOwnedAtArrival = false;
    private int upgradesCountThisVisit = 0;
    private boolean upgradedThisTurn = false;

    // Thông tin khi Bot tiếp quản do timeout.
    private boolean botControlActive;
    private String timeoutPlayerId;
    private int timeoutTurnId = -1;
    private TurnPhase phaseBeforeTimeout;

    // Lưu action đã xử lý để chống duplicate.
    private final Map<String, ActionResult> actionResults =
            new LinkedHashMap<>();

    private static final int MAX_ACTIONS = 1000;

    // Danh sách nhận sự kiện từ Engine.
    private final CopyOnWriteArrayList<Consumer<EngineEvent>> listeners =
            new CopyOnWriteArrayList<>();

    public GameEngine(GameRoom room) {
        if (room == null) {
            throw new IllegalArgumentException("GameRoom không được null.");
        }

        this.room = room;
        this.currentPhase = TurnPhase.AWAITING_ROLL;
        this.consecutiveDoubles = 0;
    }

    // ================= GETTER =================

    public synchronized boolean isUpgradedThisTurn() {
        synchronized (room) {
            return upgradedThisTurn;
        }
    }

    public synchronized int getUpgradeableTileIndex() {
        synchronized (room) {
            if (getActionPhase() != TurnPhase.AWAITING_DECISION) {
                return -1;
            }
            Player player = room.getCurrentPlayer();
            if (player == null || player.getStatus() != PlayerStatus.ACTIVE) {
                return -1;
            }
            if (swappedPositionThisTurn) {
                return -1;
            }
            int pos = player.getPosition();
            if (pos != landedTileIndex) {
                return -1;
            }
            Tile tile = room.getBoard().getTile(pos);
            if (tile instanceof StreetProperty) {
                StreetProperty street = (StreetProperty) tile;
                if (street.getOwner() != player || street.isMortgaged() || street.isHasHotel()) {
                    return -1;
                }
                if (street.getHouseCount() >= 3 && landedHouseCount < 3) {
                    return -1;
                }
                return pos;
            }
            if (tile instanceof RailroadProperty) {
                RailroadProperty rr = (RailroadProperty) tile;
                if (rr.getOwner() != player
                        || rr.isMortgaged()
                        || rr.getUpgradeLevel() >= RailroadProperty.MAX_UPGRADE_LEVEL
                        || !landedOwnedAtArrival
                        || upgradesCountThisVisit >= 1) {
                    return -1;
                }
                return pos;
            }
            return -1;
        }
    }

    public synchronized int getBuyoutTileIndex() {
        synchronized (room) {
            if (getActionPhase() != TurnPhase.AWAITING_DECISION) {
                return -1;
            }
            Player player = room.getCurrentPlayer();
            if (player == null || player.getStatus() != PlayerStatus.ACTIVE || swappedPositionThisTurn) {
                return -1;
            }
            int pos = player.getPosition();
            if (pos != landedTileIndex) {
                return -1;
            }
            Tile tile = room.getBoard().getTile(pos);
            if (!(tile instanceof StreetProperty)) {
                return -1;
            }
            StreetProperty street = (StreetProperty) tile;
            return street.canBeBoughtOutBy(player) ? pos : -1;
        }
    }

    public synchronized TurnPhase getCurrentPhase() {
        synchronized (room) {
            if (room.getStatus() == RoomStatus.FINISHED) {
                return TurnPhase.FINISHED;
            }

            return currentPhase;
        }
    }

    public synchronized TurnPhase getEffectivePhase() {
        synchronized (room) {
            if (room.getStatus() == RoomStatus.FINISHED) {
                return TurnPhase.FINISHED;
            }
            return getActionPhase();
        }
    }

    public synchronized boolean isBotControlActive() {
        synchronized (room) {
            return botControlActive;
        }
    }

    public synchronized boolean ensureBotTurnResolved(String roomId, int expectedTurnId) {
        synchronized (room) {
            if (validRoom(roomId)
                    && room.getStatus() == RoomStatus.PLAYING
                    && room.getTurnId() == expectedTurnId
                    && (botControlActive
                    || (room.getCurrentPlayer() != null && room.getCurrentPlayer().isBot()))) {
                advanceTurn(room.getCurrentPlayer(), expectedTurnId);
                return true;
            }
            return false;
        }
    }

    public GameRoom getRoom() {
        return room;
    }

    /**
     * Lấy trạng thái tổng hợp của game.
     *
     * WAITING, PLAYING, FINISHED lấy từ RoomStatus.
     * Các phase còn lại lấy từ TurnPhase.
     */
    public synchronized String getStateName() {
        synchronized (room) {

            if (room.getStatus() == RoomStatus.WAITING) {
                return "WAITING";
            }

            if (room.getStatus() == RoomStatus.FINISHED) {
                return "FINISHED";
            }

            if (currentPhase == TurnPhase.AWAITING_ROLL) {
                return "PLAYING";
            }

            return currentPhase.name();
        }
    }

    // ================= EVENT =================

    public void addEventListener(Consumer<EngineEvent> listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeEventListener(Consumer<EngineEvent> listener) {
        listeners.remove(listener);
    }

    private void emit(EngineEvent.Type type, Player player,
                      int turnId, Map<String, String> data) {

        EngineEvent event = new EngineEvent(
                type,
                room.getId(),
                player == null ? null : player.getId(),
                turnId,
                currentPhase,
                data
        );

        for (Consumer<EngineEvent> listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException ignored) {
                // Lỗi listener không làm dừng GameEngine.
            }
        }
    }

    // ================= START GAME =================

    /**
     * Bắt đầu ván chơi.
     * Giữ nguyên phương thức ban đầu trong khung.
     */
    public synchronized boolean startGame() {
        return startGame(room.getId(), newId()).isSuccess();
    }

    // Phương thức bổ sung để kiểm tra roomId và actionId.
    public synchronized ActionResult startGame(
            String roomId, String actionId) {

        synchronized (room) {

            ActionResult old = findDuplicate(
                    "START_GAME", roomId, null,
                    room.getTurnId(), actionId
            );

            if (old != null) {
                return old;
            }

            if (!validRoom(roomId)) {
                return save(result(false, "START_GAME", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        null, room.getTurnId()));
            }

            if (!validActionId(actionId)) {
                return result(false, "START_GAME", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        null, room.getTurnId());
            }

            if (room.getStatus() != RoomStatus.WAITING) {
                return save(result(false, "START_GAME", actionId,
                        "INVALID_STATE", "Phòng không ở trạng thái WAITING.",
                        null, room.getTurnId()));
            }

            if (room.getPlayers().size() < 2) {
                return save(result(false, "START_GAME", actionId,
                        "NOT_ENOUGH_PLAYERS", "Cần ít nhất 2 người chơi.",
                        null, room.getTurnId()));
            }

            room.setStatus(RoomStatus.PLAYING);
            room.setLastDice(null);

            currentPhase = TurnPhase.AWAITING_ROLL;
            consecutiveDoubles = 0;
            swappedPositionThisTurn = false;
            landedTileIndex = -1;
            landedHouseCount = 0;
            landedOwnedAtArrival = false;
            upgradesCountThisVisit = 0;
            upgradedThisTurn = false;
            room.setWinOutcome("", "", "");
            clearBotControl();

            emit(
                    EngineEvent.Type.GAME_STARTED,
                    room.getCurrentPlayer(),
                    room.getTurnId(),
                    Collections.emptyMap()
            );

            return save(result(true, "START_GAME", actionId,
                    "OK", "Ván chơi đã bắt đầu.",
                    null, room.getTurnId()));
        }
    }

    // ================= ROLL DICE =================

    /**
     * Gieo xúc xắc.
     * Giữ nguyên phương thức ban đầu trong khung.
     */
    public synchronized boolean rollDice(String playerId, int turnId) {

        return rollDiceInternal(
                room.getId(),
                playerId,
                turnId,
                newId(),
                false
        ).isSuccess();
    }

    /**
     * Phiên bản có roomId và actionId.
     * Dùng cho command từ server để chống duplicate
     * và cho phép người chơi giành lại quyền từ Bot.
     */
    public synchronized ActionResult rollDice(
            String roomId,
            String playerId,
            int turnId,
            String actionId) {

        return rollDiceInternal(
                roomId, playerId, turnId, actionId, true
        );
    }

    private ActionResult rollDiceInternal(
            String roomId,
            String playerId,
            int turnId,
            String actionId,
            boolean humanAction) {

        synchronized (room) {

            ActionResult old = findDuplicate(
                    "ROLL_DICE", roomId, playerId, turnId, actionId
            );

            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId, "ROLL_DICE", actionId
            );

            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();

            if (humanAction && player.isBot()) {
                return save(result(false, "ROLL_DICE", actionId,
                        "BOT_CONTROLLED",
                        "Người chơi này là Bot.",
                        playerId, turnId));
            }

            if (getActionPhase() != TurnPhase.AWAITING_ROLL) {
                return save(result(false, "ROLL_DICE", actionId,
                        "INVALID_PHASE",
                        "Không thể gieo xúc xắc lúc này.",
                        playerId, turnId));
            }

            if (player.getStatus() != PlayerStatus.ACTIVE
                    && player.getStatus() != PlayerStatus.IN_JAIL) {
                return save(result(false, "ROLL_DICE", actionId,
                        "PLAYER_NOT_ACTIVE",
                        "Người chơi không thể tung xúc xắc ở trạng thái hiện tại.",
                        playerId, turnId));
            }

            if (humanAction) {
                reclaimHumanControl(player, turnId);
            }

            return save(performRoll(
                    player, playerId, turnId, actionId
            ));
        }
    }

    /**
     * Tạo xúc xắc từ server, di chuyển và gọi tile action.
     */
    private ActionResult performRoll(
            Player player,
            String playerId,
            int turnId,
            String actionId) {

        boolean wasInJail = player.getStatus() == PlayerStatus.IN_JAIL;

        Dice dice = new Dice();
        Integer forcedDice = room.getForcedDiceValue();
        if (forcedDice != null && forcedDice >= 2 && forcedDice <= 12) {
            dice.setForcedTotal(forcedDice);
            room.setForcedDiceValue(null);
        } else {
            dice.roll();
        }

        room.setLastDice(dice);

        int fromPosition = player.getPosition();
        int predictedNewPos;
        if (wasInJail) {
            boolean willEscape = dice.isDouble() || player.getTurnsInJail() >= 2;
            predictedNewPos = willEscape ? ((fromPosition + dice.getTotal()) % 40) : fromPosition;
        } else {
            boolean threeDoubles = (consecutiveDoubles + (dice.isDouble() ? 1 : 0)) >= 3;
            predictedNewPos = threeDoubles ? 10 : ((fromPosition + dice.getTotal()) % 40);
        }

        emit(
                EngineEvent.Type.DICE_ROLLED,
                player,
                turnId,
                Map.of(
                        "dice1", String.valueOf(dice.getDice1()),
                        "dice2", String.valueOf(dice.getDice2()),
                        "total", String.valueOf(dice.getTotal()),
                        "fromPosition", String.valueOf(fromPosition),
                        "newPosition", String.valueOf(predictedNewPos)
                )
        );

        if (wasInJail) {
            consecutiveDoubles = 0;
            if (dice.isDouble()) {
                player.setStatus(PlayerStatus.ACTIVE);
                player.setTurnsInJail(0);
            } else {
                Tile jailTile = room.getBoard().getTile(10);
                if (jailTile != null) {
                    jailTile.onLand(player, room);
                }
                if (player.hasPendingDebt()) {
                    setActionPhase(TurnPhase.AWAITING_DEBT_SETTLEMENT);
                    emitDebtPending(player, turnId);
                    return result(true, "ROLL_DICE", actionId,
                            "DEBT_PENDING", "Người chơi cần bán tài sản để trả nợ.",
                            playerId, turnId);
                }
                if (player.getStatus() != PlayerStatus.ACTIVE) {
                    if (player.getStatus() == PlayerStatus.BANKRUPT) {
                        emit(EngineEvent.Type.PLAYER_BANKRUPT, player, turnId, Map.of("creditorId", ""));
                    }
                    if (checkGameFinished()) {
                        return result(true, "ROLL_DICE", actionId,
                                "GAME_FINISHED", "Ván chơi đã kết thúc.",
                                playerId, turnId);
                    }
                    boolean bankrupt = player.getStatus() == PlayerStatus.BANKRUPT;
                    advanceTurn(player, turnId);
                    return result(true, "ROLL_DICE", actionId,
                            bankrupt ? "BANKRUPT" : "JAIL_STAY",
                            bankrupt ? "Người chơi đã phá sản." : "Không tung được đôi, tiếp tục ở tù.",
                            playerId, turnId);
                }
            }
        } else {
            if (dice.isDouble()) {
                consecutiveDoubles++;
            } else {
                consecutiveDoubles = 0;
            }

            // Gieo đôi ba lần liên tiếp thì vào tù.
            if (consecutiveDoubles >= 3) {

                player.sendToJail(10);
                consecutiveDoubles = 0;

                emit(
                        EngineEvent.Type.PLAYER_SENT_TO_JAIL,
                        player,
                        turnId,
                        Collections.emptyMap()
                );

                advanceTurn(player, turnId);

                return result(true, "ROLL_DICE", actionId,
                        "THREE_DOUBLES",
                        "Gieo đôi ba lần, người chơi vào tù.",
                        playerId, turnId);
            }
        }

        setActionPhase(TurnPhase.RESOLVING_ACTION);

        int oldPosition = player.getPosition();
        // Player.move() tự cộng $200 khi đi qua GO.
        player.move(dice.getTotal());

        if (oldPosition + dice.getTotal() >= 40
                && player.getStatus() == PlayerStatus.ACTIVE
                && player.getInventory() != null) {
            player.getInventory().addItem(ItemFactory.createRandomItem());
        }

        // Gọi trực tiếp phương thức đa hình.
        Tile tile = room.getBoard().getTile(player.getPosition());

        if (tile != null) {
            try {
                landWithAutoShieldTracking(player, tile, turnId);

                int hops = 0;
                while (tile.isFrozen() && hops < 5 && player.getStatus() == PlayerStatus.ACTIVE) {
                    hops++;
                    player.move(2);
                    Tile slidTile = room.getBoard().getTile(player.getPosition());
                    if (slidTile == null) {
                        break;
                    }
                    landWithAutoShieldTracking(player, slidTile, turnId);
                    tile = slidTile;
                }

                if (player.getStatus() == PlayerStatus.IN_JAIL) {
                    consecutiveDoubles = 0;
                }

                landedTileIndex = tile.getIndex();
                landedOwnedAtArrival = (tile instanceof PropertyTile)
                        && ((PropertyTile) tile).getOwner() == player;
                landedHouseCount = (tile instanceof StreetProperty)
                        ? ((StreetProperty) tile).getHouseCount()
                        : 0;
                upgradesCountThisVisit = 0;

                emit(
                        EngineEvent.Type.TILE_RESOLVED,
                        player,
                        turnId,
                        Map.of(
                                "tileIndex",
                                String.valueOf(tile.getIndex()),
                                "tileName",
                                tile.getName(),
                                "finalPosition",
                                String.valueOf(player.getPosition()),
                                "slides",
                                String.valueOf(hops)
                        )
                );

            } catch (RuntimeException e) {

                // Không gieo lại xúc xắc vì người chơi đã di chuyển.
                setActionPhase(TurnPhase.AWAITING_DECISION);

                return result(false, "ROLL_DICE", actionId,
                        "TILE_ACTION_ERROR",
                        "Không thể xử lý hành động của ô cờ.",
                        playerId, turnId);
            }
        }

        if (player.hasPendingDebt()) {
            setActionPhase(TurnPhase.AWAITING_DEBT_SETTLEMENT);
            emitDebtPending(player, turnId);
            return result(true, "ROLL_DICE", actionId,
                    "DEBT_PENDING", "Người chơi cần bán tài sản để trả nợ.",
                    playerId, turnId);
        }

        if (checkGameFinished()) {
            return result(true, "ROLL_DICE", actionId,
                    "GAME_FINISHED", "Ván chơi đã kết thúc.",
                    playerId, turnId);
        }

        // Người chơi phá sản thì tự động chuyển lượt.
        if (player.getStatus() == PlayerStatus.BANKRUPT) {
            String creditorId = "";
            if (tile instanceof PropertyTile && ((PropertyTile) tile).getOwner() != null) {
                creditorId = ((PropertyTile) tile).getOwner().getId();
            }
            emit(EngineEvent.Type.PLAYER_BANKRUPT, player, turnId, Map.of("creditorId", creditorId));
            advanceTurn(player, turnId);

            return result(true, "ROLL_DICE", actionId,
                    "BANKRUPT", "Người chơi đã phá sản.",
                    playerId, turnId);
        }

        setActionPhase(TurnPhase.AWAITING_DECISION);

        return result(true, "ROLL_DICE", actionId,
                "OK", "Đã gieo xúc xắc và xử lý ô cờ.",
                playerId, turnId);
    }

    // ================= BUY PROPERTY =================

    /**
     * Phương thức mua tài sản.
     * BotController sử dụng phương thức này.
     */
    public synchronized boolean buyProperty(
            String playerId, int turnId) {

        return buyPropertyInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public synchronized ActionResult buyProperty(
            String roomId, String playerId,
            int turnId, String actionId) {

        return buyPropertyInternal(
                roomId, playerId, turnId, actionId, true
        );
    }

    private ActionResult buyPropertyInternal(
            String roomId,
            String playerId,
            int turnId,
            String actionId,
            boolean humanAction) {

        synchronized (room) {

            ActionResult old = findDuplicate(
                    "BUY_PROPERTY", roomId,
                    playerId, turnId, actionId
            );

            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId,
                    "BUY_PROPERTY", actionId
            );

            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();

            if (humanAction && player.isBot()) {
                return save(result(false, "BUY_PROPERTY",
                        actionId, "BOT_CONTROLLED",
                        "Lượt này do Bot điều khiển.",
                        playerId, turnId));
            }

            invalid = validatePurchase(player);

            if (invalid != null) {
                return save(result(false, "BUY_PROPERTY",
                        actionId, invalid.getCode(),
                        invalid.getMessage(),
                        playerId, turnId));
            }

            if (humanAction) {
                reclaimHumanControl(player, turnId);
            }

            Tile tile = room.getBoard().getTile(player.getPosition());
            PropertyTile property = (PropertyTile) tile;

            player.buyProperty(property);

            boolean success = property.getOwner() == player;

            if (success) {
                emit(
                        EngineEvent.Type.PROPERTY_BOUGHT,
                        player,
                        turnId,
                        Map.of(
                                "tileIndex", String.valueOf(property.getIndex()),
                                "tile", property.getName(),
                                "price", String.valueOf(property.getPrice())
                        )
                );
                if (checkGameFinished()) {
                    return save(result(true, "BUY_PROPERTY", actionId,
                            "GAME_FINISHED", "Mua tài sản và đạt điều kiện chiến thắng!",
                            playerId, turnId));
                }
            }

            return save(result(success, "BUY_PROPERTY", actionId,
                    success ? "OK" : "PURCHASE_FAILED",
                    success ? "Mua tài sản thành công."
                            : "Mua tài sản thất bại.",
                    playerId, turnId));
        }
    }

    // ================= BUYOUT PROPERTY =================

    public synchronized boolean buyoutProperty(String playerId, int turnId) {
        return buyoutPropertyInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public synchronized ActionResult buyoutProperty(
            String roomId, String playerId, int turnId, String actionId) {
        return buyoutPropertyInternal(
                roomId, playerId, turnId, actionId, true
        );
    }

    private ActionResult buyoutPropertyInternal(
            String roomId,
            String playerId,
            int turnId,
            String actionId,
            boolean humanAction) {

        synchronized (room) {
            ActionResult old = findDuplicate(
                    "BUYOUT_PROPERTY", roomId, playerId, turnId, actionId
            );
            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId, "BUYOUT_PROPERTY", actionId
            );
            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();
            if (humanAction && player.isBot()) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "BOT_CONTROLLED", "Lượt này do Bot điều khiển.",
                        playerId, turnId));
            }

            if (getActionPhase() != TurnPhase.AWAITING_DECISION
                    || player.getStatus() != PlayerStatus.ACTIVE) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "INVALID_PHASE", "Chỉ có thể mua lại đất trong pha quyết định.",
                        playerId, turnId));
            }

            if (swappedPositionThisTurn || player.getPosition() != landedTileIndex) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "NOT_ON_TILE", "Chỉ có thể mua lại ô đất mà bạn vừa đáp xuống.",
                        playerId, turnId));
            }

            Tile tile = room.getBoard().getTile(player.getPosition());
            if (!(tile instanceof StreetProperty)) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "NOT_BUYOUT_ELIGIBLE", "Chỉ có thể mua đứt đất phố (không áp dụng cho Nhà ga / Tiện ích).",
                        playerId, turnId));
            }

            StreetProperty street = (StreetProperty) tile;
            if (!street.hasOwner() || street.getOwner() == player) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "NOT_OPPONENT_PROPERTY", "Ô đất này không thuộc sở hữu của đối thủ.",
                        playerId, turnId));
            }

            if (street.isHasHotel()) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "CANNOT_BUYOUT_HOTEL", "Ô đất đã xây Khách sạn được bảo hộ, không thể mua đứt.",
                        playerId, turnId));
            }

            if (street.isFrozen()) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "TILE_FROZEN", "Ô đất đang đóng băng, không thể giao dịch.",
                        playerId, turnId));
            }

            int buyoutPrice = street.getBuyoutPrice();
            if (player.getMoney() < buyoutPrice) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "NOT_ENOUGH_MONEY", "Không đủ tiền để mua đứt ô đất này.",
                        playerId, turnId));
            }

            if (humanAction) {
                reclaimHumanControl(player, turnId);
            }

            Player previousOwner = street.getOwner();
            if (!player.pay(buyoutPrice, previousOwner)) {
                return save(result(false, "BUYOUT_PROPERTY", actionId,
                        "PAYMENT_FAILED", "Thanh toán tiền mua đứt thất bại.",
                        playerId, turnId));
            }

            street.setMortgaged(false);
            previousOwner.transferProperty(street, player);
            landedHouseCount = street.getHouseCount();

            Map<String, String> buyoutData = new HashMap<>();
            buyoutData.put("tileIndex", String.valueOf(street.getIndex()));
            buyoutData.put("tileName", street.getName());
            buyoutData.put("price", String.valueOf(buyoutPrice));
            buyoutData.put("previousOwnerId", previousOwner.getId());
            buyoutData.put("houseCount", String.valueOf(street.getHouseCount()));
            emit(EngineEvent.Type.PROPERTY_BOUGHT_OUT, player, turnId, buyoutData);

            if (checkGameFinished()) {
                return save(result(true, "BUYOUT_PROPERTY", actionId,
                        "GAME_FINISHED", "Mua đứt tài sản và đạt điều kiện chiến thắng!",
                        playerId, turnId));
            }

            return save(result(true, "BUYOUT_PROPERTY", actionId,
                    "OK", "Đã mua đứt ô đất thành công.",
                    playerId, turnId));
        }
    }

    private ActionResult validatePurchase(Player player) {

        if (getActionPhase() != TurnPhase.AWAITING_DECISION
                || player.getStatus() != PlayerStatus.ACTIVE) {

            return result(false, "BUY_PROPERTY", null,
                    "INVALID_PHASE",
                    "Chưa đến giai đoạn quyết định mua đất.",
                    player.getId(), room.getTurnId());
        }

        if (swappedPositionThisTurn) {
            return result(false, "BUY_PROPERTY", null,
                    "CANNOT_BUY_AFTER_SWAP",
                    "Không thể mua đất sau khi hoán đổi vị trí trong lượt này.",
                    player.getId(), room.getTurnId());
        }

        Tile tile = room.getBoard().getTile(player.getPosition());

        if (!(tile instanceof PropertyTile)) {
            return result(false, "BUY_PROPERTY", null,
                    "NOT_PROPERTY",
                    "Ô hiện tại không phải ô tài sản.",
                    player.getId(), room.getTurnId());
        }

        PropertyTile property = (PropertyTile) tile;

        if (property.hasOwner()) {
            return result(false, "BUY_PROPERTY", null,
                    "PROPERTY_OWNED",
                    "Tài sản đã có chủ.",
                    player.getId(), room.getTurnId());
        }

        if (player.getMoney() < property.getPrice()) {
            return result(false, "BUY_PROPERTY", null,
                    "NOT_ENOUGH_MONEY",
                    "Không đủ tiền mua tài sản.",
                    player.getId(), room.getTurnId());
        }

        return null;
    }

    // ================= PAY BAIL =================

    public synchronized boolean payBail(String playerId, int turnId) {
        return payBailInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public synchronized ActionResult payBail(
            String roomId, String playerId, int turnId, String actionId) {
        return payBailInternal(
                roomId, playerId, turnId, actionId, true
        );
    }

    private ActionResult payBailInternal(
            String roomId,
            String playerId,
            int turnId,
            String actionId,
            boolean humanAction) {

        synchronized (room) {
            ActionResult old = findDuplicate(
                    "PAY_BAIL", roomId, playerId, turnId, actionId
            );
            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId, "PAY_BAIL", actionId
            );
            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();
            if (humanAction && player.isBot()) {
                return save(result(false, "PAY_BAIL", actionId,
                        "BOT_CONTROLLED", "Lượt này do Bot điều khiển.",
                        playerId, turnId));
            }

            if (getActionPhase() != TurnPhase.AWAITING_ROLL) {
                return save(result(false, "PAY_BAIL", actionId,
                        "INVALID_PHASE", "Chỉ có thể nộp tiền bảo lãnh trước khi gieo xúc xắc.",
                        playerId, turnId));
            }

            if (player.getStatus() != PlayerStatus.IN_JAIL) {
                return save(result(false, "PAY_BAIL", actionId,
                        "PLAYER_NOT_IN_JAIL", "Người chơi không ở trong tù.",
                        playerId, turnId));
            }

            if (humanAction) {
                reclaimHumanControl(player, turnId);
            }

            if (!player.payBail()) {
                return save(result(false, "PAY_BAIL", actionId,
                        "NOT_ENOUGH_MONEY", "Không đủ $50,000 để nộp tiền bảo lãnh.",
                        playerId, turnId));
            }

            emit(
                    EngineEvent.Type.BAIL_PAID,
                    player,
                    turnId,
                    Map.of("amount", String.valueOf(Player.BAIL_AMOUNT))
            );

            return save(result(true, "PAY_BAIL", actionId,
                    "OK", "Đã nộp tiền bảo lãnh $50,000 ra tù.",
                    playerId, turnId));
        }
    }

    // ================= USE ITEM =================

    public synchronized ActionResult useItem(
            String roomId,
            String playerId,
            int turnId,
            String itemId,
            ItemTargetContext context,
            String actionId) {

        synchronized (room) {
            ActionResult old = findDuplicate(
                    "USE_ITEM", roomId, playerId, turnId, actionId
            );
            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId, "USE_ITEM", actionId
            );
            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();
            if (player.isBot()) {
                return save(result(false, "USE_ITEM", actionId,
                        "BOT_CONTROLLED", "Lượt này do Bot điều khiển.",
                        playerId, turnId));
            }

            reclaimHumanControl(player, turnId);

            if (itemId == null || itemId.isBlank()
                    || player.getInventory() == null
                    || !player.getInventory().hasItem(itemId)) {
                return save(result(false, "USE_ITEM", actionId,
                        "ITEM_NOT_FOUND", "Không tìm thấy vật phẩm trong túi đồ.",
                        playerId, turnId));
            }

            Item item = player.getInventory().getItemById(itemId);
            TurnPhase phase = getActionPhase();
            boolean validPhase = (item.getTriggerPhase() == ItemTriggerPhase.PRE_ROLL
                    && phase == TurnPhase.AWAITING_ROLL)
                    || (item.getTriggerPhase() == ItemTriggerPhase.AWAITING_DECISION
                    && phase == TurnPhase.AWAITING_DECISION)
                    || (item.getTriggerPhase() == ItemTriggerPhase.PRE_ROLL_OR_DECISION
                    && (phase == TurnPhase.AWAITING_ROLL || phase == TurnPhase.AWAITING_DECISION));
            if (!validPhase) {
                return save(result(false, "USE_ITEM", actionId,
                        "INVALID_PHASE", "Không thể dùng vật phẩm ở giai đoạn hiện tại.",
                        playerId, turnId));
            }

            if (player.getStatus() != PlayerStatus.ACTIVE) {
                return save(result(false, "USE_ITEM", actionId,
                        "PLAYER_NOT_ACTIVE", "Người chơi không ở trạng thái ACTIVE.",
                        playerId, turnId));
            }

            if (!item.canUse(player, room, context)) {
                return save(result(false, "USE_ITEM", actionId,
                        "CANNOT_USE_ITEM", "Không đủ điều kiện sử dụng vật phẩm.",
                        playerId, turnId));
            }

            String resolvedTargetPlayerId = (context != null) ? context.getTargetPlayerId() : null;
            if ("FORTUNE_SWAP".equals(item.getId()) && item instanceof FortuneSwapItem) {
                Player swapTarget = ((FortuneSwapItem) item).resolveTargetOpponent(player, room, context);
                if (swapTarget != null) {
                    resolvedTargetPlayerId = swapTarget.getId();
                }
            }

            if (!item.applyEffect(player, room, context)) {
                return save(result(false, "USE_ITEM", actionId,
                        "ITEM_EFFECT_FAILED", "Kích hoạt vật phẩm thất bại.",
                        playerId, turnId));
            }

            player.getInventory().removeItem(itemId);

            if ("FORTUNE_SWAP".equals(item.getId()) && phase == TurnPhase.AWAITING_DECISION) {
                swappedPositionThisTurn = true;
            }
            if ("DYNAMITE".equals(item.getId())
                    && context != null
                    && context.getTargetTileIndex() != null
                    && context.getTargetTileIndex() == landedTileIndex) {
                landedHouseCount = 0;
            }

            Map<String, String> itemData = new HashMap<>();
            itemData.put("itemId", item.getId());
            itemData.put("itemName", item.getName());
            if (resolvedTargetPlayerId != null && !resolvedTargetPlayerId.isBlank()) {
                itemData.put("targetPlayerId", resolvedTargetPlayerId);
            }
            if (context != null) {
                if (context.getTargetTileIndex() != null) {
                    itemData.put("targetTileIndex", String.valueOf(context.getTargetTileIndex()));
                }
                if (context.getDesiredDiceValue() != null) {
                    itemData.put("desiredDiceValue", String.valueOf(context.getDesiredDiceValue()));
                }
            }

            emit(
                    EngineEvent.Type.ITEM_USED,
                    player,
                    turnId,
                    itemData
            );

            if (checkGameFinished()) {
                return save(result(true, "USE_ITEM", actionId,
                        "GAME_FINISHED", "Sử dụng vật phẩm và đạt điều kiện chiến thắng!",
                        playerId, turnId));
            }

            return save(result(true, "USE_ITEM", actionId,
                    "OK", "Đã sử dụng vật phẩm.",
                    playerId, turnId));
        }
    }

    // ================= UPGRADE PROPERTY =================

    public synchronized boolean upgradeProperty(
            String playerId, int turnId, int tileIndex) {
        return upgradePropertyInternal(
                room.getId(), playerId, turnId, tileIndex, newId(), false
        ).isSuccess();
    }

    public synchronized ActionResult upgradeProperty(
            String roomId, String playerId, int turnId, int tileIndex, String actionId) {
        return upgradePropertyInternal(
                roomId, playerId, turnId, tileIndex, actionId, true
        );
    }

    private ActionResult upgradePropertyInternal(
            String roomId,
            String playerId,
            int turnId,
            int tileIndex,
            String actionId,
            boolean humanAction) {

        synchronized (room) {
            ActionResult old = findDuplicate(
                    "UPGRADE_PROPERTY", roomId, playerId, turnId, actionId
            );
            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId, "UPGRADE_PROPERTY", actionId
            );
            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();
            if (humanAction && player.isBot()) {
                return save(result(false, "UPGRADE_PROPERTY", actionId,
                        "BOT_CONTROLLED", "Lượt này do Bot điều khiển.",
                        playerId, turnId));
            }

            if (getActionPhase() != TurnPhase.AWAITING_DECISION
                    || player.getStatus() != PlayerStatus.ACTIVE) {
                return save(result(false, "UPGRADE_PROPERTY", actionId,
                        "INVALID_PHASE", "Chỉ có thể nâng cấp công trình trong pha quyết định.",
                        playerId, turnId));
            }

            if (swappedPositionThisTurn
                    || tileIndex != player.getPosition()
                    || tileIndex != landedTileIndex) {
                return save(result(false, "UPGRADE_PROPERTY", actionId,
                        "NOT_ON_TILE", "Chỉ có thể nâng cấp ô đất mà bạn vừa đáp xuống.",
                        playerId, turnId));
            }

            Tile tile = room.getBoard().getTile(tileIndex);
            if (tile instanceof StreetProperty) {
                StreetProperty street = (StreetProperty) tile;
                if (street.getOwner() != player) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "NOT_OWNER", "Bạn không sở hữu ô đất này.",
                            playerId, turnId));
                }
                if (street.isHasHotel()) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "MAX_LEVEL", "Ô đất đã đạt cấp độ tối đa (Khách sạn).",
                            playerId, turnId));
                }
                if (street.isMortgaged()) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "CANNOT_UPGRADE", "Ô đất đang thế chấp, không thể nâng cấp.",
                            playerId, turnId));
                }
                if (street.getHouseCount() >= 3 && landedHouseCount < 3) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "HOTEL_REQUIRES_REVISIT", "Cần quay lại ô đất này ở lượt sau để nâng cấp lên Khách sạn.",
                            playerId, turnId));
                }

                int cost = street.getBuildingCost();
                if (!player.deductMoney(cost)) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "NOT_ENOUGH_MONEY", "Không đủ tiền để nâng cấp công trình.",
                            playerId, turnId));
                }

                if (humanAction) {
                    reclaimHumanControl(player, turnId);
                }

                street.upgradeBuilding();
                upgradedThisTurn = true;
                upgradesCountThisVisit++;

                Map<String, String> upgData = new HashMap<>();
                upgData.put("tileIndex", String.valueOf(street.getIndex()));
                upgData.put("tileName", street.getName());
                upgData.put("tileType", "STREET");
                upgData.put("cost", String.valueOf(cost));
                upgData.put("houseCount", String.valueOf(street.getHouseCount()));
                upgData.put("hasHotel", String.valueOf(street.isHasHotel()));
                upgData.put("upgradeLevel", "0");
                emit(EngineEvent.Type.PROPERTY_UPGRADED, player, turnId, upgData);

                if (checkGameFinished()) {
                    return save(result(true, "UPGRADE_PROPERTY", actionId,
                            "GAME_FINISHED", "Nâng cấp Khách sạn và đạt điều kiện chiến thắng!",
                            playerId, turnId));
                }

                return save(result(true, "UPGRADE_PROPERTY", actionId,
                        "OK", "Nâng cấp công trình thành công.",
                        playerId, turnId));
            }

            if (tile instanceof RailroadProperty) {
                RailroadProperty rr = (RailroadProperty) tile;
                if (rr.getOwner() != player) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "NOT_OWNER", "Bạn không sở hữu Nhà ga này.",
                            playerId, turnId));
                }
                if (rr.getUpgradeLevel() >= RailroadProperty.MAX_UPGRADE_LEVEL) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "MAX_LEVEL", "Nhà ga đã đạt cấp độ tối đa (Cấp " + RailroadProperty.MAX_UPGRADE_LEVEL + ").",
                            playerId, turnId));
                }
                if (rr.isMortgaged()) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "CANNOT_UPGRADE", "Nhà ga đang thế chấp, không thể nâng cấp.",
                            playerId, turnId));
                }
                if (!landedOwnedAtArrival) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "RAILROAD_REQUIRES_REVISIT", "Cần quay lại Nhà ga ở lượt sau để nâng cấp.",
                            playerId, turnId));
                }
                if (upgradesCountThisVisit >= 1) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "RAILROAD_ONE_UPGRADE_PER_VISIT", "Nhà ga chỉ được nâng cấp 1 lần mỗi lần ghé lại.",
                            playerId, turnId));
                }

                int cost = rr.getBuildingCost();
                if (!player.deductMoney(cost)) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "NOT_ENOUGH_MONEY", "Không đủ tiền để nâng cấp Nhà ga.",
                            playerId, turnId));
                }

                if (humanAction) {
                    reclaimHumanControl(player, turnId);
                }

                rr.upgradeStation();
                upgradedThisTurn = true;
                upgradesCountThisVisit++;

                Map<String, String> upgData = new HashMap<>();
                upgData.put("tileIndex", String.valueOf(rr.getIndex()));
                upgData.put("tileName", rr.getName());
                upgData.put("tileType", "RAILROAD");
                upgData.put("cost", String.valueOf(cost));
                upgData.put("houseCount", "0");
                upgData.put("hasHotel", "false");
                upgData.put("upgradeLevel", String.valueOf(rr.getUpgradeLevel()));
                emit(EngineEvent.Type.PROPERTY_UPGRADED, player, turnId, upgData);

                return save(result(true, "UPGRADE_PROPERTY", actionId,
                        "OK", "Nâng cấp Nhà ga thành công.",
                        playerId, turnId));
            }

            return save(result(false, "UPGRADE_PROPERTY", actionId,
                    "NOT_UPGRADEABLE_PROPERTY", "Ô chỉ định không hỗ trợ nâng cấp.",
                    playerId, turnId));
        }
    }

    // ================= SURRENDER =================

    public synchronized ActionResult surrenderPlayer(
            String roomId, String playerId, String actionId) {

        synchronized (room) {
            int turnId = room.getTurnId();

            ActionResult old = findDuplicate(
                    "SURRENDER", roomId, playerId, turnId, actionId
            );
            if (old != null) {
                return old;
            }

            if (!validActionId(actionId)) {
                return result(false, "SURRENDER", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        playerId, turnId);
            }

            if (!validRoom(roomId)) {
                return save(result(false, "SURRENDER", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        playerId, turnId));
            }

            if (room.getStatus() != RoomStatus.PLAYING) {
                return save(result(false, "SURRENDER", actionId,
                        "ROOM_NOT_PLAYING", "Phòng không ở trạng thái PLAYING.",
                        playerId, turnId));
            }

            if (playerId == null || playerId.isBlank()) {
                return save(result(false, "SURRENDER", actionId,
                        "INVALID_PLAYER", "playerId không hợp lệ.",
                        null, turnId));
            }

            Player target = null;
            for (Player p : room.getPlayers()) {
                if (p.getId().equals(playerId)) {
                    target = p;
                    break;
                }
            }
            if (target == null) {
                return save(result(false, "SURRENDER", actionId,
                        "INVALID_PLAYER", "Không tìm thấy người chơi.",
                        playerId, turnId));
            }

            if (target.getStatus() == PlayerStatus.BANKRUPT) {
                return save(result(false, "SURRENDER", actionId,
                        "ALREADY_BANKRUPT", "Người chơi đã phá sản.",
                        playerId, turnId));
            }

            boolean isCurrent = room.getCurrentPlayer() == target;
            target.declareBankruptcy(null);

            emit(
                    EngineEvent.Type.PLAYER_SURRENDERED,
                    target,
                    turnId,
                    Collections.emptyMap()
            );

            if (!checkGameFinished() && isCurrent) {
                advanceTurn(target, turnId);
            }

            return save(result(true, "SURRENDER", actionId,
                    "OK", "Người chơi đã đầu hàng.",
                    playerId, turnId));
        }
    }

    // ================= END TURN =================

    /**
     * Kết thúc lượt.
     * Giữ nguyên phương thức ban đầu trong khung.
     */
    public synchronized boolean endTurn(String playerId, int turnId) {

        return endTurnInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public synchronized ActionResult endTurn(
            String roomId, String playerId,
            int turnId, String actionId) {

        return endTurnInternal(
                roomId, playerId, turnId, actionId, true
        );
    }

    private ActionResult endTurnInternal(
            String roomId,
            String playerId,
            int turnId,
            String actionId,
            boolean humanAction) {

        synchronized (room) {

            ActionResult old = findDuplicate(
                    "END_TURN", roomId,
                    playerId, turnId, actionId
            );

            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId,
                    "END_TURN", actionId
            );

            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();

            if (humanAction && player.isBot()) {
                return save(result(false, "END_TURN",
                        actionId, "BOT_CONTROLLED",
                        "Lượt này do Bot điều khiển.",
                        playerId, turnId));
            }

            boolean skipTurnInJail =
                    getActionPhase() == TurnPhase.AWAITING_ROLL
                            && player.getStatus() == PlayerStatus.IN_JAIL;

            if (getActionPhase() != TurnPhase.AWAITING_DECISION
                    && !skipTurnInJail) {

                return save(result(false, "END_TURN",
                        actionId, "INVALID_PHASE",
                        "Chưa thể kết thúc lượt.",
                        playerId, turnId));
            }

            if (humanAction) {
                reclaimHumanControl(player, turnId);
            }

            return save(finishTurn(
                    player, playerId, turnId,
                    actionId, skipTurnInJail
            ));
        }
    }

    private ActionResult finishTurn(
            Player player,
            String playerId,
            int turnId,
            String actionId,
            boolean skipTurnInJail) {

        // Người chơi đang trong tù thì cập nhật lượt tù trước khi bỏ lượt.
        if (skipTurnInJail) {
            Tile jailTile = room.getBoard().getTile(10);
            if (jailTile != null) {
                jailTile.onLand(player, room);
            }
            if (player.hasPendingDebt()) {
                setActionPhase(TurnPhase.AWAITING_DEBT_SETTLEMENT);
                emitDebtPending(player, turnId);
                return result(true, "END_TURN", actionId,
                        "DEBT_PENDING", "Người chơi cần bán tài sản để trả nợ.",
                        playerId, turnId);
            }
            if (player.getStatus() == PlayerStatus.BANKRUPT) {
                emit(EngineEvent.Type.PLAYER_BANKRUPT, player, turnId, Map.of("creditorId", ""));
            }
            if (checkGameFinished()) {
                return result(true, "END_TURN", actionId,
                        "GAME_FINISHED", "Ván chơi đã kết thúc.",
                        playerId, turnId);
            }
            advanceTurn(player, turnId);

            return result(true, "END_TURN", actionId,
                    "OK", "Đã bỏ lượt.",
                    playerId, turnId);
        }

        if (checkGameFinished()) {
            return result(true, "END_TURN", actionId,
                    "GAME_FINISHED", "Ván chơi đã kết thúc.",
                    playerId, turnId);
        }

        // Gieo đôi thì được tiếp tục gieo.
        if (player.getStatus() == PlayerStatus.ACTIVE
                && room.getLastDice() != null
                && room.getLastDice().isDouble()
                && consecutiveDoubles > 0) {

            swappedPositionThisTurn = false;
            landedTileIndex = -1;
            landedHouseCount = 0;
            landedOwnedAtArrival = false;
            upgradesCountThisVisit = 0;
            upgradedThisTurn = false;
            setActionPhase(TurnPhase.AWAITING_ROLL);

            emit(
                    EngineEvent.Type.EXTRA_ROLL_GRANTED,
                    player,
                    turnId,
                    Collections.emptyMap()
            );

            return result(true, "END_TURN", actionId,
                    "EXTRA_ROLL",
                    "Gieo đôi, được tiếp tục lượt.",
                    playerId, turnId);
        }

        advanceTurn(player, turnId);

        return result(true, "END_TURN", actionId,
                "OK", "Đã kết thúc lượt.",
                playerId, turnId);
    }

    private void advanceTurn(Player previousPlayer, int previousTurnId) {

        if (checkGameFinished()) {
            return;
        }

        if (room.getTurnId() >= MAX_TURNS) {
            Player richest = findRichestActivePlayer();
            finishGameWithWinner(
                    richest,
                    "TURN_LIMIT_NET_WORTH",
                    "Dẫn đầu tổng tài sản sau " + MAX_TURNS + " lượt",
                    countNonBankruptPlayers()
            );
            return;
        }

        clearBotControl();

        room.nextTurn();

        consecutiveDoubles = 0;
        swappedPositionThisTurn = false;
        landedTileIndex = -1;
        landedHouseCount = 0;
        landedOwnedAtArrival = false;
        upgradesCountThisVisit = 0;
        upgradedThisTurn = false;
        room.setLastDice(null);
        currentPhase = TurnPhase.AWAITING_ROLL;

        Player nextPlayer = room.getCurrentPlayer();
        room.getEventManager().onTurnStart(room, nextPlayer);

        emit(
                EngineEvent.Type.TURN_ENDED,
                previousPlayer,
                previousTurnId,
                Map.of(
                        "nextPlayerId",
                        nextPlayer == null ? "" : nextPlayer.getId(),
                        "nextTurnId",
                        String.valueOf(room.getTurnId())
                )
        );

        if (room.getStatus() == RoomStatus.PLAYING
                && room.getTurnId() >= 10
                && room.getTurnId() % 8 == 0) {
            GameEvent randomEvent = GameEventManager.createRandomEvent();
            if (randomEvent != null) {
                room.getEventManager().triggerEvent(randomEvent, room);
                emit(
                        EngineEvent.Type.SPECIAL_EVENT_TRIGGERED,
                        nextPlayer,
                        room.getTurnId(),
                        Map.of(
                                "eventId", randomEvent.getId(),
                                "eventName", randomEvent.getName(),
                                "description", randomEvent.getDescription(),
                                "durationTurns", String.valueOf(randomEvent.getDurationTurns())
                        )
                );
            }
        }

        checkGameFinished();
    }

    // ================= TIMEOUT =================

    /**
     * Được TurnTimerService gọi khi hết giờ.
     */
    private void emitDebtPending(Player player, int turnId) {
        Player creditor = player.getPendingCreditor();
        Map<String, String> data = new HashMap<>();
        data.put("amount", String.valueOf(player.getPendingDebt()));
        data.put("creditorId", creditor == null ? "" : creditor.getId());
        data.put("liquidationValue", String.valueOf(player.getLiquidationValue()));
        emit(EngineEvent.Type.DEBT_PENDING, player, turnId, data);
    }

    private int computePropertyRefund(PropertyTile p) {
        int buildingValue = 0;
        if (p instanceof StreetProperty) {
            StreetProperty sp = (StreetProperty) p;
            int cost = sp.getBuildingCost();
            buildingValue = sp.isHasHotel() ? 5 * cost : sp.getHouseCount() * cost;
        } else if (p instanceof RailroadProperty) {
            RailroadProperty rr = (RailroadProperty) p;
            buildingValue = rr.getUpgradeLevel() * rr.getBuildingCost();
        }
        return (p.getPrice() + buildingValue) / 2;
    }

    public synchronized boolean sellProperty(String playerId, int turnId, int tileIndex) {
        return sellPropertyInternal(room.getId(), playerId, turnId, tileIndex, newId()).isSuccess();
    }

    public synchronized ActionResult sellProperty(
            String roomId, String playerId, int turnId, int tileIndex, String actionId) {
        return sellPropertyInternal(roomId, playerId, turnId, tileIndex, actionId);
    }

    private ActionResult sellPropertyInternal(
            String roomId, String playerId, int turnId, int tileIndex, String actionId) {
        synchronized (room) {
            ActionResult old = findDuplicate("SELL_PROPERTY", roomId, playerId, turnId, actionId);
            if (old != null) {
                return old;
            }
            ActionResult invalid = validateBase(roomId, playerId, turnId, "SELL_PROPERTY", actionId);
            if (invalid != null) {
                return save(invalid);
            }
            if (getActionPhase() != TurnPhase.AWAITING_DEBT_SETTLEMENT) {
                return save(result(false, "SELL_PROPERTY", actionId,
                        "INVALID_PHASE", "Chỉ có thể bán tài sản khi đang trả nợ.",
                        playerId, turnId));
            }
            Tile tile = room.getBoard().getTile(tileIndex);
            if (!(tile instanceof PropertyTile)) {
                return save(result(false, "SELL_PROPERTY", actionId,
                        "INVALID_TILE", "Ô cờ không phải tài sản có thể bán.",
                        playerId, turnId));
            }
            Player player = room.getCurrentPlayer();
            PropertyTile property = (PropertyTile) tile;
            if (property.getOwner() != player) {
                return save(result(false, "SELL_PROPERTY", actionId,
                        "NOT_OWNER", "Bạn không sở hữu tài sản này.",
                        playerId, turnId));
            }

            int refund = computePropertyRefund(property);
            if (property instanceof StreetProperty) {
                StreetProperty sp = (StreetProperty) property;
                sp.setHouseCount(0);
                sp.setHasHotel(false);
            } else if (property instanceof RailroadProperty) {
                ((RailroadProperty) property).setUpgradeLevel(0);
            }
            property.setMortgaged(false);
            player.transferProperty(property, null);
            player.addMoney(refund);

            int remainingDebt = Math.max(0, player.getPendingDebt() - player.getMoney());
            Map<String, String> soldData = new HashMap<>();
            soldData.put("tileIndex", String.valueOf(tileIndex));
            soldData.put("tileName", property.getName());
            soldData.put("refund", String.valueOf(refund));
            soldData.put("remainingDebt", String.valueOf(remainingDebt));
            emit(EngineEvent.Type.PROPERTY_SOLD, player, turnId, soldData);

            if (player.getMoney() >= player.getPendingDebt()) {
                int debt = player.getPendingDebt();
                Player creditor = player.getPendingCreditor();
                boolean isBail = player.isPendingDebtIsBail();
                if (creditor != null) {
                    player.pay(debt, creditor);
                } else {
                    player.deductMoney(debt);
                    if (!isBail) {
                        room.addJackpot(debt);
                    }
                }
                player.clearDebt();
                if (isBail) {
                    player.setStatus(PlayerStatus.ACTIVE);
                    player.setTurnsInJail(0);
                }
                Map<String, String> settledData = new HashMap<>();
                settledData.put("amount", String.valueOf(debt));
                settledData.put("creditorId", creditor == null ? "" : creditor.getId());
                emit(EngineEvent.Type.DEBT_SETTLED, player, turnId, settledData);
                setActionPhase(TurnPhase.AWAITING_DECISION);
            }

            return save(result(true, "SELL_PROPERTY", actionId,
                    "OK", "Đã bán tài sản.",
                    playerId, turnId));
        }
    }

    public synchronized ActionResult autoSettleDebt(String playerId, int turnId) {
        synchronized (room) {
            if (getActionPhase() != TurnPhase.AWAITING_DEBT_SETTLEMENT) {
                return result(false, "AUTO_SETTLE_DEBT", newId(),
                        "INVALID_PHASE", "Không ở phase trả nợ.",
                        playerId, turnId);
            }
            Player player = room.getCurrentPlayer();
            if (player == null || !same(player.getId(), playerId)) {
                return result(false, "AUTO_SETTLE_DEBT", newId(),
                        "NOT_YOUR_TURN", "Không phải lượt của người chơi.",
                        playerId, turnId);
            }
            java.util.List<PropertyTile> props = new java.util.ArrayList<>(player.getOwnedProperties());
            props.sort(java.util.Comparator.comparingInt(this::computePropertyRefund));
            for (PropertyTile p : props) {
                if (!player.hasPendingDebt() || getActionPhase() != TurnPhase.AWAITING_DEBT_SETTLEMENT) {
                    break;
                }
                sellPropertyInternal(room.getId(), playerId, turnId, p.getIndex(), newId());
            }
            return result(true, "AUTO_SETTLE_DEBT", newId(),
                    "OK", "Đã tự động bán tài sản trả nợ.",
                    playerId, turnId);
        }
    }

    public synchronized ActionResult handleTimeout(
            String roomId, String playerId, int turnId,
            String actionId) {

        synchronized (room) {

            ActionResult old = findDuplicate(
                    "TIMEOUT", roomId,
                    playerId, turnId, actionId
            );

            if (old != null) {
                return old;
            }

            ActionResult invalid = validateBase(
                    roomId, playerId, turnId,
                    "TIMEOUT", actionId
            );

            if (invalid != null) {
                return save(invalid);
            }

            Player player = room.getCurrentPlayer();

            if (player.isBot() || botControlActive) {
                return save(result(false, "TIMEOUT",
                        actionId, "BOT_ALREADY_ACTIVE",
                        "Bot đã tiếp quản lượt.",
                        playerId, turnId));
            }

            if (currentPhase != TurnPhase.AWAITING_ROLL
                    && currentPhase != TurnPhase.AWAITING_DECISION
                    && currentPhase != TurnPhase.AWAITING_DEBT_SETTLEMENT) {

                return save(result(false, "TIMEOUT",
                        actionId, "INVALID_PHASE",
                        "Không thể timeout ở phase này.",
                        playerId, turnId));
            }

            phaseBeforeTimeout = currentPhase;
            timeoutPlayerId = playerId;
            timeoutTurnId = turnId;
            botControlActive = true;

            currentPhase = TurnPhase.TIMEOUT;

            emit(
                    EngineEvent.Type.TURN_TIMED_OUT,
                    player,
                    turnId,
                    Collections.emptyMap()
            );

            emit(
                    EngineEvent.Type.BOT_TAKEOVER,
                    player,
                    turnId,
                    Collections.emptyMap()
            );

            return save(result(true, "TIMEOUT", actionId,
                    "OK", "Bot đã tiếp quản lượt.",
                    playerId, turnId));
        }
    }

    /**
     * Kiểm tra Bot có còn quyền xử lý lượt hiện tại không.
     */
    public synchronized boolean isBotTurnActive(
            String roomId, String playerId, int turnId) {

        synchronized (room) {

            if (!validRoom(roomId)
                    || room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId) {
                return false;
            }

            Player player = room.getCurrentPlayer();

            return player != null
                    && player.getId().equals(playerId)
                    && (player.isBot()
                    || isTimeoutControl(playerId, turnId));
        }
    }

    /**
     * Lấy phase mà Bot được phép xử lý.
     */
    public synchronized TurnPhase getBotActionPhase(
            String roomId, String playerId, int turnId) {

        synchronized (room) {

            if (!isBotTurnActive(roomId, playerId, turnId)) {
                return null;
            }

            return getActionPhase();
        }
    }

    // ================= HUMAN RECLAIM =================

    private void reclaimHumanControl(Player player, int turnId) {

        if (isTimeoutControl(player.getId(), turnId)) {

            currentPhase = phaseBeforeTimeout;

            clearBotControl();

            emit(
                    EngineEvent.Type.HUMAN_CONTROL_RECLAIMED,
                    player,
                    turnId,
                    Collections.emptyMap()
            );
        }
    }

    private boolean isTimeoutControl(String playerId, int turnId) {

        return botControlActive
                && timeoutTurnId == turnId
                && playerId != null
                && playerId.equals(timeoutPlayerId);
    }

    private TurnPhase getActionPhase() {

        if (currentPhase == TurnPhase.TIMEOUT
                && phaseBeforeTimeout != null) {
            return phaseBeforeTimeout;
        }

        return currentPhase;
    }

    private void setActionPhase(TurnPhase nextPhase) {

        if (currentPhase == TurnPhase.TIMEOUT && botControlActive) {
            phaseBeforeTimeout = nextPhase;
        } else {
            currentPhase = nextPhase;
        }
    }

    private void clearBotControl() {
        botControlActive = false;
        timeoutPlayerId = null;
        timeoutTurnId = -1;
        phaseBeforeTimeout = null;
    }

    // ================= VALIDATE =================

    private ActionResult validateBase(
            String roomId, String playerId,
            int turnId, String type, String actionId) {

        if (!validActionId(actionId)) {
            return result(false, type, actionId,
                    "INVALID_ACTION_ID", "actionId không hợp lệ.",
                    playerId, turnId);
        }

        if (!validRoom(roomId)) {
            return result(false, type, actionId,
                    "INVALID_ROOM", "roomId không hợp lệ.",
                    playerId, turnId);
        }

        if (room.getStatus() != RoomStatus.PLAYING) {
            return result(false, type, actionId,
                    "ROOM_NOT_PLAYING",
                    "Phòng chưa bắt đầu hoặc đã kết thúc.",
                    playerId, turnId);
        }

        if (playerId == null || playerId.isBlank()) {
            return result(false, type, actionId,
                    "INVALID_PLAYER", "playerId không hợp lệ.",
                    null, turnId);
        }

        if (room.getTurnId() != turnId) {
            return result(false, type, actionId,
                    "STALE_TURN", "turnId đã cũ.",
                    playerId, turnId);
        }

        Player currentPlayer = room.getCurrentPlayer();

        if (currentPlayer == null
                || !currentPlayer.getId().equals(playerId)) {

            return result(false, type, actionId,
                    "NOT_YOUR_TURN", "Không phải lượt của người chơi này.",
                    playerId, turnId);
        }

        return null;
    }

    // ================= DUPLICATE ACTION =================

    private ActionResult findDuplicate(
            String type, String roomId,
            String playerId, int turnId, String actionId) {

        if (!validActionId(actionId)) {
            return result(false, type, actionId,
                    "INVALID_ACTION_ID", "actionId không hợp lệ.",
                    playerId, turnId);
        }

        ActionResult old = actionResults.get(actionId);

        if (old == null) {
            return null;
        }

        boolean sameAction =
                type.equals(old.getActionType())
                        && same(roomId, old.getRoomId())
                        && same(playerId, old.getPlayerId())
                        && turnId == old.getTurnId();

        if (sameAction) {
            return old;
        }

        return result(false, type, actionId,
                "ACTION_ID_REUSED",
                "actionId đã được dùng cho command khác.",
                playerId, turnId);
    }

    private ActionResult save(ActionResult actionResult) {

        String actionId = actionResult.getActionId();

        if (validActionId(actionId)) {

            actionResults.put(actionId, actionResult);

            while (actionResults.size() > MAX_ACTIONS) {
                String firstKey = actionResults.keySet()
                        .iterator().next();

                actionResults.remove(firstKey);
            }
        }

        return actionResult;
    }

    // ================= CHECK GAME FINISHED =================

    private int countNonBankruptPlayers() {
        int count = 0;
        for (Player player : room.getPlayers()) {
            if (player.getStatus() != PlayerStatus.BANKRUPT) {
                count++;
            }
        }
        return count;
    }

    private Player findRichestActivePlayer() {
        Player richest = null;
        int bestNetWorth = Integer.MIN_VALUE;
        int bestCash = Integer.MIN_VALUE;
        for (Player player : room.getPlayers()) {
            if (player.getStatus() == PlayerStatus.BANKRUPT) {
                continue;
            }
            int nw = player.getNetWorth();
            int cash = player.getMoney();
            if (nw > bestNetWorth || (nw == bestNetWorth && cash > bestCash)) {
                bestNetWorth = nw;
                bestCash = cash;
                richest = player;
            }
        }
        return richest;
    }

    private void finishGameWithWinner(
            Player winner,
            String winReason,
            String winReasonLabel,
            int activePlayers) {
        String winnerId = (winner != null) ? winner.getId() : "";
        room.setWinOutcome(winnerId, winReason, winReasonLabel);
        room.setStatus(RoomStatus.FINISHED);
        currentPhase = TurnPhase.FINISHED;
        clearBotControl();

        Map<String, String> finishData = new LinkedHashMap<>();
        finishData.put("remainingPlayers", String.valueOf(activePlayers));
        finishData.put("winnerId", room.getWinnerId());
        finishData.put("winReason", room.getWinReason());
        finishData.put("winReasonLabel", room.getWinReasonLabel());

        emit(
                EngineEvent.Type.GAME_FINISHED,
                winner != null ? winner : room.getCurrentPlayer(),
                room.getTurnId(),
                finishData
        );
    }

    private boolean checkInstantWinForPlayer(Player player, int activePlayers) {
        if (player == null || player.getStatus() == PlayerStatus.BANKRUPT) {
            return false;
        }
        if (room.getBoard().countFullHotelMonopolies(player) >= 2) {
            finishGameWithWinner(player, "TWO_HOTEL_MONOPOLIES", "Đạt 2 Bộ màu toàn Khách sạn", activePlayers);
            return true;
        }
        if (player.getRailroadCount() >= 3) {
            finishGameWithWinner(player, "THREE_RAILROADS", "Chiếm lĩnh 3 Nhà ga", activePlayers);
            return true;
        }
        if (room.getBoard().countColorMonopolies(player) >= 3) {
            finishGameWithWinner(player, "THREE_COLOR_MONOPOLIES", "Độc quyền 3 Bộ màu", activePlayers);
            return true;
        }
        return false;
    }

    private boolean checkGameFinished() {

        if (room.getStatus() != RoomStatus.PLAYING) {
            return room.getStatus() == RoomStatus.FINISHED;
        }

        int activePlayers = 0;
        Player lastStanding = null;

        for (Player player : room.getPlayers()) {
            if (player.getStatus() != PlayerStatus.BANKRUPT) {
                activePlayers++;
                lastStanding = player;
            }
        }

        Player current = room.getCurrentPlayer();
        if (checkInstantWinForPlayer(current, activePlayers)) {
            return true;
        }
        for (Player player : room.getPlayers()) {
            if (player != current && checkInstantWinForPlayer(player, activePlayers)) {
                return true;
            }
        }

        if (activePlayers <= 1) {
            finishGameWithWinner(
                    lastStanding != null ? lastStanding : current,
                    "LAST_PLAYER_STANDING",
                    "Trụ vững cuối cùng",
                    activePlayers
            );
            return true;
        }

        return false;
    }

    // ================= HELPER =================

    private void landWithAutoShieldTracking(Player player, Tile tile, int turnId) {
        int shieldsBefore = countRentShields(player);
        boolean activeBefore = player.isRentShieldActive();
        int moneyBefore = player.getMoney();
        tile.onLand(player, room);
        int moneyAfter = player.getMoney();
        int moneyDelta = moneyAfter - moneyBefore;
        int shieldsAfter = countRentShields(player);
        boolean activeAfter = player.isRentShieldActive();
        if (shieldsAfter < shieldsBefore || (activeBefore && !activeAfter)) {
            Map<String, String> shieldData = new HashMap<>();
            shieldData.put("itemId", "RENT_SHIELD");
            shieldData.put("itemName", "Khiên Hộ mệnh");
            shieldData.put("auto", "true");
            shieldData.put("tileIndex", String.valueOf(tile.getIndex()));
            emit(EngineEvent.Type.ITEM_USED, player, turnId, shieldData);
        }

        if (tile instanceof PropertyTile) {
            PropertyTile prop = (PropertyTile) tile;
            if (moneyDelta < 0 && prop.getOwner() != null && prop.getOwner() != player) {
                Map<String, String> rentData = new HashMap<>();
                rentData.put("tileIndex", String.valueOf(tile.getIndex()));
                rentData.put("tileName", tile.getName());
                rentData.put("amount", String.valueOf(-moneyDelta));
                rentData.put("ownerId", prop.getOwner().getId());
                emit(EngineEvent.Type.RENT_PAID, player, turnId, rentData);
            }
        } else if (tile instanceof model.tile.TaxTile) {
            if (moneyDelta < 0) {
                Map<String, String> taxData = new HashMap<>();
                taxData.put("tileIndex", String.valueOf(tile.getIndex()));
                taxData.put("tileName", tile.getName());
                taxData.put("amount", String.valueOf(-moneyDelta));
                taxData.put("jackpotPool", String.valueOf(room.getJackpotPool()));
                emit(EngineEvent.Type.TAX_PAID, player, turnId, taxData);
            }
        } else if (tile instanceof JackpotTile) {
            JackpotTile jt = (JackpotTile) tile;
            if (jt.getLastClaimedAmount() > 0 && moneyDelta > 0) {
                Map<String, String> jpData = new HashMap<>();
                jpData.put("tileIndex", String.valueOf(tile.getIndex()));
                jpData.put("tileName", tile.getName());
                jpData.put("amount", String.valueOf(jt.getLastClaimedAmount()));
                jpData.put("jackpotPool", String.valueOf(room.getJackpotPool()));
                emit(EngineEvent.Type.JACKPOT_CLAIMED, player, turnId, jpData);
            }
        } else if (tile instanceof model.tile.CardTile) {
            model.tile.CardTile cardTile = (model.tile.CardTile) tile;
            model.card.Card lastCard = cardTile.getLastDrawnCard();
            if (lastCard != null) {
                Map<String, String> cardData = new HashMap<>();
                cardData.put("tileIndex", String.valueOf(tile.getIndex()));
                cardData.put("deck", cardTile.getDeckType().name());
                cardData.put("description", lastCard.getDescription());
                cardData.put("moneyDelta", String.valueOf(moneyDelta));
                emit(EngineEvent.Type.CARD_DRAWN, player, turnId, cardData);
            }
        }
    }

    private int countRentShields(Player player) {
        if (player == null || player.getInventory() == null) {
            return 0;
        }
        int count = 0;
        for (Item item : player.getInventory().getItems()) {
            if ("RENT_SHIELD".equals(item.getId())) {
                count++;
            }
        }
        return count;
    }

    private boolean validRoom(String roomId) {
        return roomId != null && roomId.equals(room.getId());
    }

    private boolean validActionId(String actionId) {
        return actionId != null && !actionId.isBlank();
    }

    private boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private String newId() {
        return UUID.randomUUID().toString();
    }

    private ActionResult result(
            boolean success,
            String type,
            String actionId,
            String code,
            String message,
            String playerId,
            int turnId) {

        return new ActionResult(
                success,
                type,
                actionId,
                code,
                message,
                room.getId(),
                playerId,
                turnId,
                currentPhase
        );
    }

    // =================================================
    // IMMUTABLE ACTION RESULT
    // =================================================

    public static final class ActionResult {

        private final boolean success;
        private final String actionType;
        private final String actionId;
        private final String code;
        private final String message;
        private final String roomId;
        private final String playerId;
        private final int turnId;
        private final TurnPhase phase;

        public ActionResult(
                boolean success, String actionType,
                String actionId, String code,
                String message, String roomId,
                String playerId, int turnId, TurnPhase phase) {

            this.success = success;
            this.actionType = actionType;
            this.actionId = actionId;
            this.code = code;
            this.message = message;
            this.roomId = roomId;
            this.playerId = playerId;
            this.turnId = turnId;
            this.phase = phase;
        }

        public boolean isSuccess() {
            return success;
        }

        public String getActionType() {
            return actionType;
        }

        public String getActionId() {
            return actionId;
        }

        public String getCode() {
            return code;
        }

        public String getMessage() {
            return message;
        }

        public String getRoomId() {
            return roomId;
        }

        public String getPlayerId() {
            return playerId;
        }

        public int getTurnId() {
            return turnId;
        }

        public TurnPhase getPhase() {
            return phase;
        }
    }

    // =================================================
    // IMMUTABLE ENGINE EVENT
    // =================================================

    public static final class EngineEvent {

        public enum Type {
            GAME_STARTED,
            DICE_ROLLED,
            TILE_RESOLVED,
            PROPERTY_BOUGHT,
            PROPERTY_BOUGHT_OUT,
            PLAYER_SENT_TO_JAIL,
            BAIL_PAID,
            ITEM_USED,
            PROPERTY_UPGRADED,
            SPECIAL_EVENT_TRIGGERED,
            PLAYER_SURRENDERED,
            TURN_TIMED_OUT,
            BOT_TAKEOVER,
            HUMAN_CONTROL_RECLAIMED,
            EXTRA_ROLL_GRANTED,
            TURN_ENDED,
            GAME_FINISHED,
            DEBT_PENDING,
            PROPERTY_SOLD,
            DEBT_SETTLED,
            PLAYER_BANKRUPT,
            RENT_PAID,
            TAX_PAID,
            JACKPOT_CLAIMED,
            CARD_DRAWN
        }

        private final String eventId;
        private final Type type;
        private final String roomId;
        private final String playerId;
        private final int turnId;
        private final TurnPhase phase;
        private final Instant createdAt;
        private final Map<String, String> data;

        public EngineEvent(
                Type type, String roomId,
                String playerId, int turnId,
                TurnPhase phase, Map<String, String> data) {

            this.eventId = UUID.randomUUID().toString();
            this.type = type;
            this.roomId = roomId;
            this.playerId = playerId;
            this.turnId = turnId;
            this.phase = phase;
            this.createdAt = Instant.now();

            this.data = Collections.unmodifiableMap(
                    new LinkedHashMap<>(
                            data == null
                                    ? Collections.emptyMap()
                                    : data
                    )
            );
        }

        public String getEventId() {
            return eventId;
        }

        public Type getType() {
            return type;
        }

        public String getRoomId() {
            return roomId;
        }

        public String getPlayerId() {
            return playerId;
        }

        public int getTurnId() {
            return turnId;
        }

        public TurnPhase getPhase() {
            return phase;
        }

        public Instant getCreatedAt() {
            return createdAt;
        }

        public Map<String, String> getData() {
            return data;
        }
    }
}
