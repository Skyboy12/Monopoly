package engine;

import model.Dice;
import model.GameRoom;
import model.Player;
import model.PlayerStatus;
import model.RoomSettings;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Game Engine Authoritative chịu trách nhiệm điều phối luật chơi,
 * validate lượt đi và thực hiện hành động cờ tỷ phú.
 *
 * Server là nguồn sự thật duy nhất.
 * Mọi command được xử lý tuần tự theo khóa duy nhất {@code room} (tránh deadlock ABBA).
 */
public class GameEngine {

    public static final int MAX_TURNS = 80;
    public static final int ORDER_ROLL_TIMEOUT_SECONDS = 30;
    public static final int GHOST_INTERRUPT_TIMEOUT_SECONDS = 6;
    public static final int END_VOTE_TIMEOUT_SECONDS = 30;
    public static final int END_VOTE_COOLDOWN_ROUNDS = 3;

    private final GameRoom room;
    private TurnPhase currentPhase;

    private int consecutiveDoubles;
    private boolean swappedPositionThisTurn = false;
    private int landedTileIndex = -1;
    private int landedHouseCount = 0;
    private boolean landedOwnedAtArrival = false;
    private int upgradesCountThisVisit = 0;
    private boolean upgradedThisTurn = false;

    // AFK & Bonus Roll & Ghost Mode state
    private boolean isBonusRoll = false;
    private boolean afkCountedThisTurn = false;
    private String lastManipulatedByGhostId = null;
    private PendingGhostInterrupt pendingGhostInterrupt = null;

    // Opening Order Roll state
    private int orderRollRound = 0;
    private List<String> activeOrderRollPlayerIds = new ArrayList<>();
    private List<List<String>> orderRollBuckets = new ArrayList<>();
    private final Map<String, OrderRollRecord> orderRollRecords = new LinkedHashMap<>();
    private long orderRollSeqCounter = 0L;

    // Endless Vote-to-End state
    private boolean endVoteActive = false;
    private long endVoteId = 0L;
    private String endVoteInitiatorId = "";
    private long endVoteDeadlineEpochMs = 0L;
    private int endVoteCooldownUntilRound = 0;
    private final Set<String> endVoteYesIds = new LinkedHashSet<>();
    private final Set<String> endVoteNoIds = new LinkedHashSet<>();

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
        this.room.setEngineManaged(true);
        this.currentPhase = TurnPhase.AWAITING_ROLL;
        this.consecutiveDoubles = 0;
    }

    // ================= GETTER =================

    public boolean isUpgradedThisTurn() {
        synchronized (room) {
            return upgradedThisTurn;
        }
    }

    public int getUpgradeableTileIndex() {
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
                if (street.getOwner() != player
                        || street.isMortgaged()
                        || street.isHasHotel()
                        || street.isUpgradeBlockedByHaunt()) {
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
                        || rr.isUpgradeBlockedByHaunt()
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

    public int getBuyoutTileIndex() {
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

    public TurnPhase getCurrentPhase() {
        synchronized (room) {
            if (room.getStatus() == RoomStatus.FINISHED) {
                return TurnPhase.FINISHED;
            }

            return currentPhase;
        }
    }

    public TurnPhase getEffectivePhase() {
        synchronized (room) {
            if (room.getStatus() == RoomStatus.FINISHED) {
                return TurnPhase.FINISHED;
            }
            return getActionPhase();
        }
    }

    public boolean isBotControlActive() {
        synchronized (room) {
            return botControlActive;
        }
    }

    public boolean ensureBotTurnResolved(String roomId, int expectedTurnId) {
        synchronized (room) {
            TurnPhase actionPhase = getActionPhase();
            if (actionPhase == TurnPhase.ORDER_ROLLING
                    || actionPhase == TurnPhase.AWAITING_GHOST_INTERRUPT) {
                return false;
            }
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

    public int getOrderRollRound() {
        synchronized (room) {
            return orderRollRound;
        }
    }

    public List<String> getActiveOrderRollPlayerIds() {
        synchronized (room) {
            return Collections.unmodifiableList(new ArrayList<>(activeOrderRollPlayerIds));
        }
    }

    public OrderRollSnapshot getOrderRollSnapshot() {
        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING || currentPhase != TurnPhase.ORDER_ROLLING) {
                return null;
            }
            Set<String> activeSet = new LinkedHashSet<>(activeOrderRollPlayerIds);
            List<OrderRollEntry> entries = new ArrayList<>();
            for (Player p : room.getPlayers()) {
                OrderRollRecord rec = orderRollRecords.get(p.getId());
                boolean tied = activeSet.contains(p.getId());
                if (rec == null) {
                    entries.add(new OrderRollEntry(p.getId(), false, 0, 0, 0, 0, 0, false, 0L, tied));
                } else {
                    entries.add(new OrderRollEntry(
                            p.getId(), true, rec.dice1, rec.dice2, rec.bonus, rec.penalty,
                            rec.finalScore, rec.autoRolled, rec.rolledSeq, tied));
                }
            }
            return new OrderRollSnapshot(
                    orderRollRound,
                    ORDER_ROLL_TIMEOUT_SECONDS,
                    new ArrayList<>(activeOrderRollPlayerIds),
                    entries
            );
        }
    }

    public GhostInterruptSnapshot getGhostInterruptSnapshot() {
        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING
                    || getActionPhase() != TurnPhase.AWAITING_GHOST_INTERRUPT
                    || pendingGhostInterrupt == null) {
                return null;
            }
            int total = pendingGhostInterrupt.dice.getTotal();
            return new GhostInterruptSnapshot(
                    pendingGhostInterrupt.turnId,
                    pendingGhostInterrupt.rollerId,
                    pendingGhostInterrupt.dice.getDice1(),
                    pendingGhostInterrupt.dice.getDice2(),
                    total,
                    pendingGhostInterrupt.fromPosition,
                    total > 2,
                    total < 12,
                    GHOST_INTERRUPT_TIMEOUT_SECONDS,
                    new ArrayList<>(pendingGhostInterrupt.eligibleGhostIds),
                    new ArrayList<>(pendingGhostInterrupt.passedGhostIds)
            );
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
    public String getStateName() {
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
    public boolean startGame() {
        return startGame(room.getId(), newId(), false).isSuccess();
    }

    // Phương thức bổ sung để kiểm tra roomId và actionId (mặc định không mở Order Roll để giữ tương thích test cũ).
    public ActionResult startGame(
            String roomId, String actionId) {
        return startGame(roomId, actionId, false);
    }

    public ActionResult startGame(
            String roomId, String actionId, boolean withOrderRoll) {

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

            consecutiveDoubles = 0;
            swappedPositionThisTurn = false;
            landedTileIndex = -1;
            landedHouseCount = 0;
            landedOwnedAtArrival = false;
            upgradesCountThisVisit = 0;
            upgradedThisTurn = false;
            isBonusRoll = false;
            afkCountedThisTurn = false;
            lastManipulatedByGhostId = null;
            pendingGhostInterrupt = null;
            room.setWinOutcome("", "", "");
            clearBotControl();

            if (!withOrderRoll) {
                orderRollRound = 0;
                activeOrderRollPlayerIds.clear();
                orderRollBuckets.clear();
                orderRollRecords.clear();
                orderRollSeqCounter = 0L;
                currentPhase = TurnPhase.AWAITING_ROLL;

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

            orderRollRound = 1;
            orderRollSeqCounter = 0L;
            orderRollRecords.clear();
            activeOrderRollPlayerIds = new ArrayList<>();
            List<String> initialBucket = new ArrayList<>();
            for (Player p : room.getPlayers()) {
                activeOrderRollPlayerIds.add(p.getId());
                initialBucket.add(p.getId());
            }
            orderRollBuckets = new ArrayList<>();
            orderRollBuckets.add(initialBucket);
            currentPhase = TurnPhase.ORDER_ROLLING;

            Map<String, String> startData = new LinkedHashMap<>();
            startData.put("round", String.valueOf(orderRollRound));
            startData.put("timeoutSeconds", String.valueOf(ORDER_ROLL_TIMEOUT_SECONDS));
            startData.put("activePlayerIds", String.join(",", activeOrderRollPlayerIds));
            emit(EngineEvent.Type.ORDER_ROLL_STARTED, null, room.getTurnId(), startData);

            return save(result(true, "START_GAME", actionId,
                    "ORDER_ROLLING", "Bắt đầu tung xúc xắc phân thứ tự lượt.",
                    null, room.getTurnId()));
        }
    }

    // ================= OPENING ORDER ROLL =================

    public ActionResult submitOrderRoll(
            String roomId, String playerId, String actionId) {
        return submitOrderRoll(roomId, playerId, actionId, true);
    }

    public ActionResult submitOrderRoll(
            String roomId, String playerId, String actionId, boolean humanAction) {
        synchronized (room) {
            ActionResult old = findDuplicate("ORDER_ROLL", roomId, playerId, orderRollRound, actionId);
            if (old != null) {
                return old;
            }
            if (!validActionId(actionId)) {
                return result(false, "ORDER_ROLL", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        playerId, room.getTurnId());
            }
            if (!validRoom(roomId)) {
                return save(result(false, "ORDER_ROLL", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        playerId, room.getTurnId()));
            }
            if (room.getStatus() != RoomStatus.PLAYING || currentPhase != TurnPhase.ORDER_ROLLING) {
                return save(result(false, "ORDER_ROLL", actionId,
                        "INVALID_PHASE", "Không ở giai đoạn tung xúc xắc thứ tự.",
                        playerId, room.getTurnId()));
            }
            Player player = findPlayerById(playerId);
            if (player == null) {
                return save(result(false, "ORDER_ROLL", actionId,
                        "INVALID_PLAYER", "Không tìm thấy người chơi.",
                        playerId, room.getTurnId()));
            }
            if (!activeOrderRollPlayerIds.contains(playerId)) {
                return save(result(false, "ORDER_ROLL", actionId,
                        "NOT_IN_ACTIVE_ORDER_ROLL", "Bạn không cần tung ở vòng này.",
                        playerId, room.getTurnId()));
            }
            if (orderRollRecords.containsKey(playerId)) {
                return save(result(false, "ORDER_ROLL", actionId,
                        "ALREADY_ROLLED", "Bạn đã tung xúc xắc thứ tự ở vòng này.",
                        playerId, room.getTurnId()));
            }
            if (humanAction && !player.isBot()) {
                player.resetConsecutiveAfkTurns();
            }

            Dice dice = new Dice();
            dice.roll();
            int d1 = dice.getDice1();
            int d2 = dice.getDice2();
            int bonus = (d1 == d2) ? 10 : 0;
            int finalScore = d1 + d2 + bonus;
            long seq = ++orderRollSeqCounter;

            OrderRollRecord record = new OrderRollRecord(playerId, d1, d2, bonus, 0, finalScore, false, seq);
            orderRollRecords.put(playerId, record);

            emitOrderRollSubmitted(player, record);

            if (allActiveOrderRollersSubmitted()) {
                finalizeOrderRollRound();
            }

            return save(result(true, "ORDER_ROLL", actionId,
                    "OK", "Đã tung xúc xắc chọn thứ tự.",
                    playerId, room.getTurnId()));
        }
    }

    public ActionResult resolveOrderRollTimeout(String roomId, int roundNumber) {
        synchronized (room) {
            if (!validRoom(roomId)) {
                return result(false, "ORDER_ROLL_TIMEOUT", newId(),
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        null, room.getTurnId());
            }
            if (room.getStatus() != RoomStatus.PLAYING || currentPhase != TurnPhase.ORDER_ROLLING) {
                return result(false, "ORDER_ROLL_TIMEOUT", newId(),
                        "INVALID_PHASE", "Không ở giai đoạn tung xúc xắc thứ tự.",
                        null, room.getTurnId());
            }
            if (orderRollRound != roundNumber) {
                return result(false, "ORDER_ROLL_TIMEOUT", newId(),
                        "STALE_ROUND", "Vòng tung thứ tự đã chuyển sang vòng khác.",
                        null, room.getTurnId());
            }

            for (String pid : activeOrderRollPlayerIds) {
                if (orderRollRecords.containsKey(pid)) {
                    continue;
                }
                Player p = findPlayerById(pid);
                int bestBase = Integer.MIN_VALUE;
                int bestD1 = 1;
                int bestD2 = 1;
                int bestBonus = 0;
                for (int attempt = 0; attempt < 3; attempt++) {
                    Dice d = new Dice();
                    d.roll();
                    int d1 = d.getDice1();
                    int d2 = d.getDice2();
                    int bonus = (d1 == d2) ? 10 : 0;
                    int score = d1 + d2 + bonus;
                    if (score > bestBase) {
                        bestBase = score;
                        bestD1 = d1;
                        bestD2 = d2;
                        bestBonus = bonus;
                    }
                }
                int finalScore = bestBase - 10;
                long seq = ++orderRollSeqCounter;
                OrderRollRecord rec = new OrderRollRecord(pid, bestD1, bestD2, bestBonus, -10, finalScore, true, seq);
                orderRollRecords.put(pid, rec);
                emitOrderRollSubmitted(p, rec);
            }

            finalizeOrderRollRound();
            return result(true, "ORDER_ROLL_TIMEOUT", newId(),
                    "OK", "Đã xử lý hết giờ tung xúc xắc thứ tự.",
                    null, room.getTurnId());
        }
    }

    private boolean allActiveOrderRollersSubmitted() {
        for (String pid : activeOrderRollPlayerIds) {
            if (!orderRollRecords.containsKey(pid)) {
                return false;
            }
        }
        return true;
    }

    private void emitOrderRollSubmitted(Player player, OrderRollRecord rec) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("playerId", rec.playerId);
        data.put("round", String.valueOf(orderRollRound));
        data.put("dice1", String.valueOf(rec.dice1));
        data.put("dice2", String.valueOf(rec.dice2));
        data.put("bonus", String.valueOf(rec.bonus));
        data.put("penalty", String.valueOf(rec.penalty));
        data.put("finalScore", String.valueOf(rec.finalScore));
        data.put("autoRolled", String.valueOf(rec.autoRolled));
        data.put("rolledSeq", String.valueOf(rec.rolledSeq));
        data.put("isDouble", String.valueOf(rec.dice1 == rec.dice2));
        emit(EngineEvent.Type.ORDER_ROLL_SUBMITTED, player, room.getTurnId(), data);
    }

    private void finalizeOrderRollRound() {
        List<List<String>> nextBuckets = new ArrayList<>();
        for (List<String> bucket : orderRollBuckets) {
            if (bucket.size() <= 1) {
                nextBuckets.add(bucket);
                continue;
            }
            List<String> sorted = new ArrayList<>(bucket);
            sorted.sort((idA, idB) -> {
                OrderRollRecord a = orderRollRecords.get(idA);
                OrderRollRecord b = orderRollRecords.get(idB);
                int scoreCmp = Integer.compare(b.finalScore, a.finalScore);
                if (scoreCmp != 0) {
                    return scoreCmp;
                }
                int autoCmp = Boolean.compare(a.autoRolled, b.autoRolled);
                if (autoCmp != 0) {
                    return autoCmp;
                }
                if (!a.autoRolled) {
                    return Long.compare(a.rolledSeq, b.rolledSeq);
                }
                return 0;
            });

            List<String> currentGroup = new ArrayList<>();
            OrderRollRecord prevRec = null;
            for (String pid : sorted) {
                OrderRollRecord rec = orderRollRecords.get(pid);
                if (prevRec != null
                        && prevRec.finalScore == rec.finalScore
                        && prevRec.autoRolled
                        && rec.autoRolled) {
                    currentGroup.add(pid);
                } else {
                    if (!currentGroup.isEmpty()) {
                        nextBuckets.add(currentGroup);
                    }
                    currentGroup = new ArrayList<>();
                    currentGroup.add(pid);
                }
                prevRec = rec;
            }
            if (!currentGroup.isEmpty()) {
                nextBuckets.add(currentGroup);
            }
        }

        orderRollBuckets = nextBuckets;
        List<String> tiedPlayers = new ArrayList<>();
        for (List<String> bucket : orderRollBuckets) {
            if (bucket.size() > 1) {
                tiedPlayers.addAll(bucket);
            }
        }

        if (!tiedPlayers.isEmpty()) {
            orderRollRound++;
            activeOrderRollPlayerIds = tiedPlayers;
            for (String pid : tiedPlayers) {
                orderRollRecords.remove(pid);
            }
            Map<String, String> tbData = new LinkedHashMap<>();
            tbData.put("round", String.valueOf(orderRollRound));
            tbData.put("timeoutSeconds", String.valueOf(ORDER_ROLL_TIMEOUT_SECONDS));
            tbData.put("tiedPlayerIds", String.join(",", tiedPlayers));
            emit(EngineEvent.Type.ORDER_ROLL_TIEBREAKER, null, room.getTurnId(), tbData);
            return;
        }

        List<Player> finalOrder = new ArrayList<>();
        List<String> orderedIds = new ArrayList<>();
        for (List<String> bucket : orderRollBuckets) {
            for (String pid : bucket) {
                Player p = findPlayerById(pid);
                if (p != null) {
                    finalOrder.add(p);
                    orderedIds.add(pid);
                }
            }
        }
        room.reorderPlayers(finalOrder);
        activeOrderRollPlayerIds.clear();
        currentPhase = TurnPhase.AWAITING_ROLL;

        Map<String, String> doneData = new LinkedHashMap<>();
        doneData.put("round", String.valueOf(orderRollRound));
        doneData.put("order", String.join(",", orderedIds));
        doneData.put("firstPlayerId", finalOrder.isEmpty() ? "" : finalOrder.get(0).getId());
        emit(
                EngineEvent.Type.ORDER_ROLL_COMPLETED,
                finalOrder.isEmpty() ? null : finalOrder.get(0),
                room.getTurnId(),
                doneData
        );
    }

    // ================= ROLL DICE =================

    /**
     * Gieo xúc xắc.
     * Giữ nguyên phương thức ban đầu trong khung.
     */
    public boolean rollDice(String playerId, int turnId) {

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
    public ActionResult rollDice(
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

            if (!player.isLiving() && !player.isGhost()) {
                return save(result(false, "ROLL_DICE", actionId,
                        "PLAYER_NOT_ACTIVE",
                        "Người chơi không thể tung xúc xắc ở trạng thái hiện tại.",
                        playerId, turnId));
            }

            if (humanAction) {
                reclaimHumanControl(player, turnId);
                player.resetConsecutiveAfkTurns();
            }

            if (player.isGhost()) {
                return save(performGhostRoll(player, playerId, turnId, actionId));
            }

            return save(performRoll(
                    player, playerId, turnId, actionId
            ));
        }
    }

    private ActionResult performGhostRoll(
            Player ghost,
            String playerId,
            int turnId,
            String actionId) {
        Dice dice = new Dice();
        dice.roll();
        room.setLastDice(dice);

        int fromPosition = ghost.getPosition();
        int total = dice.getTotal();
        ghost.moveGhost(total);
        int newPosition = ghost.getPosition();

        Map<String, String> diceData = new LinkedHashMap<>();
        diceData.put("isGhost", "true");
        diceData.put("bot", String.valueOf(ghost.isBot()));
        diceData.put("dice1", String.valueOf(dice.getDice1()));
        diceData.put("dice2", String.valueOf(dice.getDice2()));
        diceData.put("total", String.valueOf(total));
        diceData.put("fromPosition", String.valueOf(fromPosition));
        diceData.put("fromTileName", tileName(fromPosition));
        diceData.put("newPosition", String.valueOf(newPosition));
        diceData.put("toTileName", tileName(newPosition));
        diceData.put("finalPosition", String.valueOf(newPosition));
        diceData.put("finalTileName", tileName(newPosition));
        emit(EngineEvent.Type.DICE_ROLLED, ghost, turnId, diceData);

        String nemesisId = ghost.getNemesisId();
        Player nemesis = findPlayerById(nemesisId);
        boolean nemesisAlive = nemesis != null && nemesis.isLiving();
        PropertyTile.HauntEffect effect = ghost.getGhostCursePreference();
        for (int step = 1; step <= total; step++) {
            int tileIdx = (fromPosition + step) % 40;
            Tile t = room.getBoard().getTile(tileIdx);
            if (t instanceof PropertyTile) {
                PropertyTile prop = (PropertyTile) t;
                Player owner = prop.getOwner();
                if (owner != null && owner != ghost && owner.isLiving()) {
                    boolean matchesTarget = !nemesisAlive || nemesisId.equals(owner.getId());
                    if (matchesTarget) {
                        prop.haunt(ghost.getId(), effect, 2);
                        owner.setLastHauntedByGhostId(ghost.getId());
                        Map<String, String> hauntData = new LinkedHashMap<>();
                        hauntData.put("ghostId", ghost.getId());
                        hauntData.put("tileIndex", String.valueOf(prop.getIndex()));
                        hauntData.put("tileName", prop.getName());
                        hauntData.put("ownerId", owner.getId());
                        hauntData.put("effect", effect.name());
                        hauntData.put("turns", "2");
                        emit(EngineEvent.Type.TILE_HAUNTED, ghost, turnId, hauntData);
                    }
                }
            }
        }

        advanceTurn(ghost, turnId);
        return result(true, "ROLL_DICE", actionId,
                "GHOST_MOVED", "Bóng ma đã di chuyển và gieo lời nguyền.",
                playerId, turnId);
    }

    /**
     * Tạo xúc xắc từ server, mở Ghost Interrupt nếu có Bóng ma đủ Oán hận, hoặc di chuyển luôn.
     */
    private ActionResult performRoll(
            Player player,
            String playerId,
            int turnId,
            String actionId) {

        lastManipulatedByGhostId = null;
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
        boolean stayingInJail = wasInJail && !dice.isDouble() && player.getTurnsInJail() < 2;
        boolean threeDoublesToJail = !wasInJail && (consecutiveDoubles + (dice.isDouble() ? 1 : 0)) >= 3;

        PendingGhostInterrupt pending = new PendingGhostInterrupt(
                turnId, playerId, actionId, wasInJail, dice, fromPosition
        );

        if (!stayingInJail && !threeDoublesToJail) {
            List<String> eligibleGhostIds = findEligibleGhostIds();
            if (!eligibleGhostIds.isEmpty()) {
                pending.eligibleGhostIds.addAll(eligibleGhostIds);
                pendingGhostInterrupt = pending;
                setActionPhase(TurnPhase.AWAITING_GHOST_INTERRUPT);

                Map<String, String> intData = new LinkedHashMap<>();
                intData.put("rollerId", playerId);
                intData.put("dice1", String.valueOf(dice.getDice1()));
                intData.put("dice2", String.valueOf(dice.getDice2()));
                intData.put("total", String.valueOf(dice.getTotal()));
                intData.put("fromPosition", String.valueOf(fromPosition));
                intData.put("eligibleGhostIds", String.join(",", eligibleGhostIds));
                intData.put("timeoutSeconds", String.valueOf(GHOST_INTERRUPT_TIMEOUT_SECONDS));
                intData.put("canDecrease", String.valueOf(dice.getTotal() > 2));
                intData.put("canIncrease", String.valueOf(dice.getTotal() < 12));
                emit(EngineEvent.Type.GHOST_INTERRUPT_OPENED, player, turnId, intData);

                return result(true, "ROLL_DICE", actionId,
                        "AWAITING_GHOST_INTERRUPT",
                        "Đang chờ Bóng ma quyết định can thiệp xúc xắc.",
                        playerId, turnId);
            }
        }

        return completeLivingPlayerRoll(pending, "ROLL_DICE", actionId);
    }

    private List<String> findEligibleGhostIds() {
        List<String> ids = new ArrayList<>();
        for (Player p : room.getPlayers()) {
            if (p.isGhost() && p.getGrudgePoints() >= Player.GHOST_NUDGE_COST) {
                ids.add(p.getId());
            }
        }
        return ids;
    }

    private ActionResult completeLivingPlayerRoll(
            PendingGhostInterrupt pending,
            String resultActionType,
            String resultActionId) {

        Player player = findPlayerById(pending.rollerId);
        if (player == null) {
            return result(false, resultActionType, resultActionId,
                    "INVALID_PLAYER", "Không tìm thấy người chơi.",
                    pending.rollerId, pending.turnId);
        }

        String playerId = pending.rollerId;
        int turnId = pending.turnId;
        boolean wasInJail = pending.wasInJail;
        Dice dice = pending.dice;
        int fromPosition = pending.fromPosition;

        int predictedNewPos;
        int predictedFinalPos;
        if (wasInJail) {
            boolean willEscape = dice.isDouble() || player.getTurnsInJail() >= 2;
            predictedNewPos = willEscape ? ((fromPosition + dice.getTotal()) % 40) : fromPosition;
            predictedFinalPos = willEscape ? predictFinalPosition(predictedNewPos) : fromPosition;
        } else {
            boolean threeDoubles = (consecutiveDoubles + (dice.isDouble() ? 1 : 0)) >= 3;
            predictedNewPos = threeDoubles ? 10 : ((fromPosition + dice.getTotal()) % 40);
            predictedFinalPos = threeDoubles ? 10 : predictFinalPosition(predictedNewPos);
        }

        Map<String, String> diceData = new LinkedHashMap<>();
        diceData.put("isGhost", "false");
        diceData.put("bot", String.valueOf(player.isBot()));
        diceData.put("dice1", String.valueOf(dice.getDice1()));
        diceData.put("dice2", String.valueOf(dice.getDice2()));
        diceData.put("total", String.valueOf(dice.getTotal()));
        diceData.put("fromPosition", String.valueOf(fromPosition));
        diceData.put("fromTileName", tileName(fromPosition));
        diceData.put("newPosition", String.valueOf(predictedNewPos));
        diceData.put("toTileName", tileName(predictedNewPos));
        diceData.put("finalPosition", String.valueOf(predictedFinalPos));
        diceData.put("finalTileName", tileName(predictedFinalPos));
        emit(EngineEvent.Type.DICE_ROLLED, player, turnId, diceData);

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
                    return result(true, resultActionType, resultActionId,
                            "DEBT_PENDING", "Người chơi cần bán tài sản để trả nợ.",
                            playerId, turnId);
                }
                if (player.isInsolvent()) {
                    resolveInsolvency(player, player.getPendingBankruptcyCreditor(), turnId);
                    if (checkGameFinished()) {
                        return result(true, resultActionType, resultActionId,
                                "GAME_FINISHED", "Ván chơi đã kết thúc.",
                                playerId, turnId);
                    }
                    advanceTurn(player, turnId);
                    return result(true, resultActionType, resultActionId,
                            "BANKRUPT", "Người chơi đã phá sản.",
                            playerId, turnId);
                }
                if (player.getStatus() != PlayerStatus.ACTIVE) {
                    if (player.getStatus() == PlayerStatus.BANKRUPT) {
                        emit(EngineEvent.Type.PLAYER_BANKRUPT, player, turnId,
                                Map.of("creditorId", "", "becameGhost", "false", "nemesisId", ""));
                    }
                    if (checkGameFinished()) {
                        return result(true, resultActionType, resultActionId,
                                "GAME_FINISHED", "Ván chơi đã kết thúc.",
                                playerId, turnId);
                    }
                    boolean bankrupt = player.getStatus() == PlayerStatus.BANKRUPT;
                    advanceTurn(player, turnId);
                    return result(true, resultActionType, resultActionId,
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

                return result(true, resultActionType, resultActionId,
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

                return result(false, resultActionType, resultActionId,
                        "TILE_ACTION_ERROR",
                        "Không thể xử lý hành động của ô cờ.",
                        playerId, turnId);
            }
        }

        if (player.hasPendingDebt()) {
            setActionPhase(TurnPhase.AWAITING_DEBT_SETTLEMENT);
            emitDebtPending(player, turnId);
            return result(true, resultActionType, resultActionId,
                    "DEBT_PENDING", "Người chơi cần bán tài sản để trả nợ.",
                    playerId, turnId);
        }

        if (player.isInsolvent()) {
            resolveInsolvency(player, player.getPendingBankruptcyCreditor(), turnId);
            if (checkGameFinished()) {
                return result(true, resultActionType, resultActionId,
                        "GAME_FINISHED", "Ván chơi đã kết thúc.",
                        playerId, turnId);
            }
            advanceTurn(player, turnId);
            return result(true, resultActionType, resultActionId,
                    "BANKRUPT", "Người chơi đã phá sản.",
                    playerId, turnId);
        }

        if (checkGameFinished()) {
            return result(true, resultActionType, resultActionId,
                    "GAME_FINISHED", "Ván chơi đã kết thúc.",
                    playerId, turnId);
        }

        // Người chơi phá sản thì tự động chuyển lượt.
        if (player.getStatus() == PlayerStatus.BANKRUPT) {
            String creditorId = "";
            if (tile instanceof PropertyTile && ((PropertyTile) tile).getOwner() != null) {
                creditorId = ((PropertyTile) tile).getOwner().getId();
            }
            emit(EngineEvent.Type.PLAYER_BANKRUPT, player, turnId,
                    Map.of("creditorId", creditorId, "becameGhost", "false", "nemesisId", ""));
            advanceTurn(player, turnId);

            return result(true, resultActionType, resultActionId,
                    "BANKRUPT", "Người chơi đã phá sản.",
                    playerId, turnId);
        }

        setActionPhase(TurnPhase.AWAITING_DECISION);

        return result(true, resultActionType, resultActionId,
                "OK", "Đã gieo xúc xắc và xử lý ô cờ.",
                playerId, turnId);
    }

    // ================= GHOST MODE ACTIONS =================

    public ActionResult selectGhostCurse(
            String roomId, String playerId, PropertyTile.HauntEffect effect, String actionId) {
        return selectGhostCurse(roomId, playerId, effect, actionId, true);
    }

    public ActionResult selectGhostCurse(
            String roomId, String playerId, PropertyTile.HauntEffect effect, String actionId, boolean humanAction) {
        synchronized (room) {
            int turnId = room.getTurnId();
            ActionResult old = findDuplicate("SELECT_GHOST_CURSE", roomId, playerId, turnId, actionId);
            if (old != null) {
                return old;
            }
            if (!validActionId(actionId)) {
                return result(false, "SELECT_GHOST_CURSE", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        playerId, turnId);
            }
            if (!validRoom(roomId)) {
                return save(result(false, "SELECT_GHOST_CURSE", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        playerId, turnId));
            }
            if (room.getStatus() != RoomStatus.PLAYING || currentPhase == TurnPhase.ORDER_ROLLING) {
                return save(result(false, "SELECT_GHOST_CURSE", actionId,
                        "INVALID_PHASE", "Không thể chọn lời nguyền lúc này.",
                        playerId, turnId));
            }
            Player ghost = findPlayerById(playerId);
            if (ghost == null || !ghost.isGhost()) {
                return save(result(false, "SELECT_GHOST_CURSE", actionId,
                        "PLAYER_NOT_GHOST", "Chỉ Bóng ma mới có thể chọn lời nguyền.",
                        playerId, turnId));
            }
            if (effect != PropertyTile.HauntEffect.RENT_HALVED && effect != PropertyTile.HauntEffect.NO_UPGRADE) {
                return save(result(false, "SELECT_GHOST_CURSE", actionId,
                        "INVALID_CURSE_EFFECT", "Hiệu ứng lời nguyền không hợp lệ.",
                        playerId, turnId));
            }
            if (humanAction && !ghost.isBot()) {
                ghost.resetConsecutiveAfkTurns();
            }

            ghost.setGhostCursePreference(effect);
            emit(EngineEvent.Type.GHOST_CURSE_SELECTED, ghost, turnId,
                    Map.of("ghostId", ghost.getId(), "effect", effect.name()));

            return save(result(true, "SELECT_GHOST_CURSE", actionId,
                    "OK", "Đã cập nhật lời nguyền Bóng ma.",
                    playerId, turnId));
        }
    }

    public ActionResult ghostNudgeDice(
            String roomId, String ghostId, int turnId, int delta, String actionId) {
        return ghostNudgeDice(roomId, ghostId, turnId, delta, actionId, true);
    }

    public ActionResult ghostNudgeDice(
            String roomId, String ghostId, int turnId, int delta, String actionId, boolean humanAction) {
        synchronized (room) {
            ActionResult old = findDuplicate("GHOST_NUDGE_DICE", roomId, ghostId, turnId, actionId);
            if (old != null) {
                return old;
            }
            if (!validActionId(actionId)) {
                return result(false, "GHOST_NUDGE_DICE", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        ghostId, turnId);
            }
            if (!validRoom(roomId)) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        ghostId, turnId));
            }
            if (room.getStatus() != RoomStatus.PLAYING) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "ROOM_NOT_PLAYING", "Phòng chưa bắt đầu hoặc đã kết thúc.",
                        ghostId, turnId));
            }
            if (room.getTurnId() != turnId) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "STALE_TURN", "turnId đã cũ.",
                        ghostId, turnId));
            }
            if (getActionPhase() != TurnPhase.AWAITING_GHOST_INTERRUPT || pendingGhostInterrupt == null) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "INVALID_PHASE", "Không ở giai đoạn Bóng ma can thiệp xúc xắc.",
                        ghostId, turnId));
            }
            Player ghost = findPlayerById(ghostId);
            if (ghost == null || !ghost.isGhost()) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "PLAYER_NOT_GHOST", "Chỉ Bóng ma mới có thể can thiệp xúc xắc.",
                        ghostId, turnId));
            }
            if (!pendingGhostInterrupt.eligibleGhostIds.contains(ghostId)) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "NOT_ELIGIBLE_GHOST", "Bóng ma này không đủ điều kiện can thiệp lượt này.",
                        ghostId, turnId));
            }
            if (delta != 1 && delta != -1) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "INVALID_DELTA", "Chỉ được phép điều chỉnh xúc xắc +1 hoặc -1.",
                        ghostId, turnId));
            }
            if (ghost.getGrudgePoints() < Player.GHOST_NUDGE_COST) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "NOT_ENOUGH_GRUDGE", "Không đủ điểm Oán hận (cần " + Player.GHOST_NUDGE_COST + ").",
                        ghostId, turnId));
            }

            int oldTotal = pendingGhostInterrupt.dice.getTotal();
            if ((oldTotal >= 12 && delta == 1) || (oldTotal <= 2 && delta == -1)) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "DICE_LIMIT_REACHED", "Tổng xúc xắc đã chạm giới hạn 2 hoặc 12.",
                        ghostId, turnId));
            }

            if (!pendingGhostInterrupt.dice.adjustByDelta(delta)) {
                return save(result(false, "GHOST_NUDGE_DICE", actionId,
                        "DICE_LIMIT_REACHED", "Không thể điều chỉnh xúc xắc vượt giới hạn.",
                        ghostId, turnId));
            }

            ghost.deductGrudgePoints(Player.GHOST_NUDGE_COST);
            if (humanAction && !ghost.isBot()) {
                ghost.resetConsecutiveAfkTurns();
            }
            lastManipulatedByGhostId = ghostId;

            PendingGhostInterrupt pending = pendingGhostInterrupt;
            pendingGhostInterrupt = null;

            Map<String, String> manipData = new LinkedHashMap<>();
            manipData.put("ghostId", ghostId);
            manipData.put("rollerId", pending.rollerId);
            manipData.put("delta", String.valueOf(delta));
            manipData.put("oldTotal", String.valueOf(oldTotal));
            manipData.put("newTotal", String.valueOf(pending.dice.getTotal()));
            manipData.put("dice1", String.valueOf(pending.dice.getDice1()));
            manipData.put("dice2", String.valueOf(pending.dice.getDice2()));
            manipData.put("grudgeRemaining", String.valueOf(ghost.getGrudgePoints()));
            emit(EngineEvent.Type.GHOST_DICE_MANIPULATED, ghost, turnId, manipData);

            completeLivingPlayerRoll(pending, "ROLL_DICE", pending.actionId);

            return save(result(true, "GHOST_NUDGE_DICE", actionId,
                    "OK", "Bóng ma đã điều chỉnh xúc xắc.",
                    ghostId, turnId));
        }
    }

    public ActionResult ghostPassInterrupt(
            String roomId, String ghostId, int turnId, String actionId) {
        return ghostPassInterrupt(roomId, ghostId, turnId, actionId, true);
    }

    public ActionResult ghostPassInterrupt(
            String roomId, String ghostId, int turnId, String actionId, boolean humanAction) {
        synchronized (room) {
            ActionResult old = findDuplicate("GHOST_PASS_INTERRUPT", roomId, ghostId, turnId, actionId);
            if (old != null) {
                return old;
            }
            if (!validActionId(actionId)) {
                return result(false, "GHOST_PASS_INTERRUPT", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        ghostId, turnId);
            }
            if (!validRoom(roomId)) {
                return save(result(false, "GHOST_PASS_INTERRUPT", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        ghostId, turnId));
            }
            if (room.getStatus() != RoomStatus.PLAYING || room.getTurnId() != turnId) {
                return save(result(false, "GHOST_PASS_INTERRUPT", actionId,
                        "STALE_TURN", "Lượt chơi không hợp lệ.",
                        ghostId, turnId));
            }
            if (getActionPhase() != TurnPhase.AWAITING_GHOST_INTERRUPT || pendingGhostInterrupt == null) {
                return save(result(false, "GHOST_PASS_INTERRUPT", actionId,
                        "INVALID_PHASE", "Không ở giai đoạn Bóng ma can thiệp.",
                        ghostId, turnId));
            }
            Player ghost = findPlayerById(ghostId);
            if (ghost == null || !ghost.isGhost() || !pendingGhostInterrupt.eligibleGhostIds.contains(ghostId)) {
                return save(result(false, "GHOST_PASS_INTERRUPT", actionId,
                        "NOT_ELIGIBLE_GHOST", "Bóng ma không nằm trong danh sách can thiệp.",
                        ghostId, turnId));
            }

            if (humanAction && !ghost.isBot()) {
                ghost.resetConsecutiveAfkTurns();
            }

            pendingGhostInterrupt.passedGhostIds.add(ghostId);
            if (pendingGhostInterrupt.passedGhostIds.containsAll(pendingGhostInterrupt.eligibleGhostIds)) {
                PendingGhostInterrupt pending = pendingGhostInterrupt;
                pendingGhostInterrupt = null;
                completeLivingPlayerRoll(pending, "ROLL_DICE", pending.actionId);
            }

            return save(result(true, "GHOST_PASS_INTERRUPT", actionId,
                    "OK", "Bóng ma đã bỏ qua can thiệp.",
                    ghostId, turnId));
        }
    }

    public ActionResult resolveGhostInterruptTimeout(String roomId, int turnId) {
        synchronized (room) {
            if (!validRoom(roomId)) {
                return result(false, "GHOST_INTERRUPT_TIMEOUT", newId(),
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        null, turnId);
            }
            if (room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId
                    || getActionPhase() != TurnPhase.AWAITING_GHOST_INTERRUPT
                    || pendingGhostInterrupt == null) {
                return result(false, "GHOST_INTERRUPT_TIMEOUT", newId(),
                        "INVALID_PHASE", "Không còn cửa sổ can thiệp Bóng ma.",
                        null, turnId);
            }
            PendingGhostInterrupt pending = pendingGhostInterrupt;
            pendingGhostInterrupt = null;
            completeLivingPlayerRoll(pending, "ROLL_DICE", pending.actionId);
            return result(true, "GHOST_INTERRUPT_TIMEOUT", newId(),
                    "OK", "Hết thời gian can thiệp của Bóng ma.",
                    pending.rollerId, turnId);
        }
    }

    // ================= BUY PROPERTY =================

    /**
     * Phương thức mua tài sản.
     * BotController sử dụng phương thức này.
     */
    public boolean buyProperty(
            String playerId, int turnId) {

        return buyPropertyInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public ActionResult buyProperty(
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
                player.resetConsecutiveAfkTurns();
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

    public boolean buyoutProperty(String playerId, int turnId) {
        return buyoutPropertyInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public ActionResult buyoutProperty(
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
                player.resetConsecutiveAfkTurns();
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

    public boolean payBail(String playerId, int turnId) {
        return payBailInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public ActionResult payBail(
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
                player.resetConsecutiveAfkTurns();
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

    public ActionResult useItem(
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
            player.resetConsecutiveAfkTurns();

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

    public boolean upgradeProperty(
            String playerId, int turnId, int tileIndex) {
        return upgradePropertyInternal(
                room.getId(), playerId, turnId, tileIndex, newId(), false
        ).isSuccess();
    }

    public ActionResult upgradeProperty(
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
                if (street.isUpgradeBlockedByHaunt()) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "TILE_HAUNTED_NO_UPGRADE", "Ô đất đang bị Bóng ma ám, không thể nâng cấp.",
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
                    player.resetConsecutiveAfkTurns();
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
                if (rr.isUpgradeBlockedByHaunt()) {
                    return save(result(false, "UPGRADE_PROPERTY", actionId,
                            "TILE_HAUNTED_NO_UPGRADE", "Nhà ga đang bị Bóng ma ám, không thể nâng cấp.",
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
                    player.resetConsecutiveAfkTurns();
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

    // ================= ENDLESS VOTE TO END =================

    private List<String> getEligibleEndVoterIds() {
        List<String> eligible = new ArrayList<>();
        for (Player p : room.getPlayers()) {
            if (!p.isBot() && p.getStatus() != PlayerStatus.BANKRUPT) {
                eligible.add(p.getId());
            }
        }
        return eligible;
    }

    private Map<String, String> buildEndVoteEventData(int yesCount, int noCount, int totalVoters) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("voteId", String.valueOf(endVoteId));
        data.put("initiatorId", endVoteInitiatorId);
        data.put("yesCount", String.valueOf(yesCount));
        data.put("noCount", String.valueOf(noCount));
        data.put("totalVoters", String.valueOf(totalVoters));
        data.put("timeoutSeconds", String.valueOf(END_VOTE_TIMEOUT_SECONDS));
        data.put("deadlineEpochMs", String.valueOf(endVoteDeadlineEpochMs));
        return data;
    }

    private void evaluateEndVoteIfActive() {
        if (!endVoteActive || room.getStatus() != RoomStatus.PLAYING) {
            return;
        }
        List<String> eligibleIds = getEligibleEndVoterIds();
        int totalVoters = eligibleIds.size();
        if (totalVoters == 0) {
            endVoteActive = false;
            endVoteDeadlineEpochMs = 0L;
            return;
        }
        endVoteYesIds.retainAll(eligibleIds);
        endVoteNoIds.retainAll(eligibleIds);
        int yesCount = endVoteYesIds.size();
        int noCount = endVoteNoIds.size();

        if (yesCount * 2 > totalVoters) {
            Map<String, String> data = buildEndVoteEventData(yesCount, noCount, totalVoters);
            endVoteActive = false;
            endVoteDeadlineEpochMs = 0L;
            emit(
                    EngineEvent.Type.END_VOTE_PASSED,
                    findPlayerById(endVoteInitiatorId),
                    room.getTurnId(),
                    data
            );
            finishGameWithWinner(
                    findRichestActivePlayer(),
                    "ENDLESS_VOTE_ENDED",
                    "Kết thúc theo biểu quyết (>50%)",
                    countLivingPlayers()
            );
        } else if ((totalVoters - noCount) * 2 <= totalVoters) {
            endVoteCooldownUntilRound = room.getCompletedRounds() + END_VOTE_COOLDOWN_ROUNDS;
            Map<String, String> data = buildEndVoteEventData(yesCount, noCount, totalVoters);
            data.put("reason", "MAJORITY_IMPOSSIBLE");
            data.put("cooldownUntilRound", String.valueOf(endVoteCooldownUntilRound));
            endVoteActive = false;
            endVoteDeadlineEpochMs = 0L;
            emit(
                    EngineEvent.Type.END_VOTE_FAILED,
                    findPlayerById(endVoteInitiatorId),
                    room.getTurnId(),
                    data
            );
        }
    }

    public ActionResult startEndVote(String roomId, String playerId, String actionId) {
        synchronized (room) {
            int turnId = room.getTurnId();

            ActionResult old = findDuplicate("START_END_VOTE", roomId, playerId, turnId, actionId);
            if (old != null) {
                return old;
            }

            if (!validActionId(actionId)) {
                return result(false, "START_END_VOTE", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        playerId, turnId);
            }

            if (!validRoom(roomId)) {
                return save(result(false, "START_END_VOTE", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        playerId, turnId));
            }

            if (room.getStatus() != RoomStatus.PLAYING) {
                return save(result(false, "START_END_VOTE", actionId,
                        "ROOM_NOT_PLAYING", "Phòng không ở trạng thái PLAYING.",
                        playerId, turnId));
            }

            if (!room.getSettings().isEndlessMode()) {
                return save(result(false, "START_END_VOTE", actionId,
                        "END_VOTE_NOT_ALLOWED", "Chỉ khả dụng trong chế độ Vô tận.",
                        playerId, turnId));
            }

            Player initiator = findPlayerById(playerId);
            if (initiator == null) {
                return save(result(false, "START_END_VOTE", actionId,
                        "INVALID_PLAYER", "Không tìm thấy người chơi.",
                        playerId, turnId));
            }

            if (initiator.isBot() || initiator.getStatus() == PlayerStatus.BANKRUPT) {
                return save(result(false, "START_END_VOTE", actionId,
                        "END_VOTE_NOT_ALLOWED", "Người chơi không có quyền mở biểu quyết.",
                        playerId, turnId));
            }

            if (endVoteActive) {
                return save(result(false, "START_END_VOTE", actionId,
                        "END_VOTE_ALREADY_ACTIVE", "Đang có cuộc biểu quyết kết thúc ván đấu.",
                        playerId, turnId));
            }

            int completedRounds = room.getCompletedRounds();
            if (completedRounds < endVoteCooldownUntilRound) {
                int remainingRounds = endVoteCooldownUntilRound - completedRounds;
                return save(result(false, "START_END_VOTE", actionId,
                        "END_VOTE_COOLDOWN",
                        "Chờ thêm " + remainingRounds + " vòng nữa trước khi biểu quyết lại.",
                        playerId, turnId));
            }

            endVoteActive = true;
            endVoteId++;
            endVoteInitiatorId = initiator.getId();
            endVoteDeadlineEpochMs = System.currentTimeMillis() + (END_VOTE_TIMEOUT_SECONDS * 1000L);
            endVoteYesIds.clear();
            endVoteNoIds.clear();
            endVoteYesIds.add(initiator.getId());

            List<String> eligibleIds = getEligibleEndVoterIds();
            int totalVoters = eligibleIds.size();
            int yesCount = endVoteYesIds.size();
            int noCount = endVoteNoIds.size();

            emit(
                    EngineEvent.Type.END_VOTE_STARTED,
                    initiator,
                    turnId,
                    buildEndVoteEventData(yesCount, noCount, totalVoters)
            );

            evaluateEndVoteIfActive();

            return save(result(true, "START_END_VOTE", actionId,
                    "OK", "Đã mở biểu quyết kết thúc ván đấu.",
                    playerId, turnId));
        }
    }

    public ActionResult castEndVote(String roomId, String playerId, boolean agree, String actionId) {
        synchronized (room) {
            int turnId = room.getTurnId();

            ActionResult old = findDuplicate("CAST_END_VOTE", roomId, playerId, turnId, actionId);
            if (old != null) {
                return old;
            }

            if (!validActionId(actionId)) {
                return result(false, "CAST_END_VOTE", actionId,
                        "INVALID_ACTION_ID", "actionId không hợp lệ.",
                        playerId, turnId);
            }

            if (!validRoom(roomId)) {
                return save(result(false, "CAST_END_VOTE", actionId,
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        playerId, turnId));
            }

            if (room.getStatus() != RoomStatus.PLAYING) {
                return save(result(false, "CAST_END_VOTE", actionId,
                        "ROOM_NOT_PLAYING", "Phòng không ở trạng thái PLAYING.",
                        playerId, turnId));
            }

            if (!room.getSettings().isEndlessMode()) {
                return save(result(false, "CAST_END_VOTE", actionId,
                        "END_VOTE_NOT_ALLOWED", "Chỉ khả dụng trong chế độ Vô tận.",
                        playerId, turnId));
            }

            if (!endVoteActive) {
                return save(result(false, "CAST_END_VOTE", actionId,
                        "END_VOTE_NOT_ACTIVE", "Hiện không có cuộc biểu quyết nào.",
                        playerId, turnId));
            }

            Player voter = findPlayerById(playerId);
            if (voter == null) {
                return save(result(false, "CAST_END_VOTE", actionId,
                        "INVALID_PLAYER", "Không tìm thấy người chơi.",
                        playerId, turnId));
            }

            if (voter.isBot() || voter.getStatus() == PlayerStatus.BANKRUPT) {
                return save(result(false, "CAST_END_VOTE", actionId,
                        "END_VOTE_NOT_ALLOWED", "Người chơi không có quyền biểu quyết.",
                        playerId, turnId));
            }

            if (agree) {
                endVoteNoIds.remove(voter.getId());
                endVoteYesIds.add(voter.getId());
            } else {
                endVoteYesIds.remove(voter.getId());
                endVoteNoIds.add(voter.getId());
            }

            List<String> eligibleIds = getEligibleEndVoterIds();
            int totalVoters = eligibleIds.size();
            endVoteYesIds.retainAll(eligibleIds);
            endVoteNoIds.retainAll(eligibleIds);
            int yesCount = endVoteYesIds.size();
            int noCount = endVoteNoIds.size();

            Map<String, String> updateData = buildEndVoteEventData(yesCount, noCount, totalVoters);
            updateData.put("agree", String.valueOf(agree));
            emit(
                    EngineEvent.Type.END_VOTE_UPDATED,
                    voter,
                    turnId,
                    updateData
            );

            evaluateEndVoteIfActive();

            return save(result(true, "CAST_END_VOTE", actionId,
                    "OK", "Đã ghi nhận phiếu biểu quyết.",
                    playerId, turnId));
        }
    }

    public ActionResult resolveEndVoteTimeout(String roomId, long voteId) {
        synchronized (room) {
            int turnId = room.getTurnId();

            if (!validRoom(roomId)) {
                return result(false, "END_VOTE_TIMEOUT", newId(),
                        "INVALID_ROOM", "roomId không hợp lệ.",
                        null, turnId);
            }

            if (room.getStatus() != RoomStatus.PLAYING || !endVoteActive || endVoteId != voteId) {
                return result(false, "END_VOTE_TIMEOUT", newId(),
                        "END_VOTE_NOT_ACTIVE", "Biểu quyết không còn hiệu lực.",
                        null, turnId);
            }

            List<String> eligibleIds = getEligibleEndVoterIds();
            int totalVoters = eligibleIds.size();
            endVoteYesIds.retainAll(eligibleIds);
            endVoteNoIds.retainAll(eligibleIds);
            int yesCount = endVoteYesIds.size();
            int noCount = endVoteNoIds.size();

            endVoteCooldownUntilRound = room.getCompletedRounds() + END_VOTE_COOLDOWN_ROUNDS;
            Map<String, String> failData = buildEndVoteEventData(yesCount, noCount, totalVoters);
            failData.put("reason", "TIMEOUT");
            failData.put("cooldownUntilRound", String.valueOf(endVoteCooldownUntilRound));

            endVoteActive = false;
            endVoteDeadlineEpochMs = 0L;

            emit(
                    EngineEvent.Type.END_VOTE_FAILED,
                    findPlayerById(endVoteInitiatorId),
                    turnId,
                    failData
            );

            return result(true, "END_VOTE_TIMEOUT", newId(),
                    "OK", "Biểu quyết đã hết thời gian.",
                    null, turnId);
        }
    }

    public EndVoteSnapshot getEndVoteSnapshot() {
        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING || !room.getSettings().isEndlessMode()) {
                return null;
            }
            List<String> eligibleIds = getEligibleEndVoterIds();
            endVoteYesIds.retainAll(eligibleIds);
            endVoteNoIds.retainAll(eligibleIds);
            int cooldownRoundsRemaining = Math.max(0, endVoteCooldownUntilRound - room.getCompletedRounds());
            return new EndVoteSnapshot(
                    endVoteActive,
                    endVoteId,
                    endVoteInitiatorId == null ? "" : endVoteInitiatorId,
                    eligibleIds.size(),
                    endVoteYesIds.size(),
                    endVoteNoIds.size(),
                    new ArrayList<>(endVoteYesIds),
                    new ArrayList<>(endVoteNoIds),
                    cooldownRoundsRemaining,
                    endVoteCooldownUntilRound,
                    endVoteDeadlineEpochMs
            );
        }
    }

    // ================= SURRENDER =================

    public ActionResult surrenderPlayer(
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
            clearAllHauntsByGhost(target.getId());

            emit(
                    EngineEvent.Type.PLAYER_SURRENDERED,
                    target,
                    turnId,
                    Collections.emptyMap()
            );

            if (!checkGameFinished()) {
                String targetId = target.getId();
                if (endVoteActive) {
                    endVoteYesIds.remove(targetId);
                    endVoteNoIds.remove(targetId);
                    evaluateEndVoteIfActive();
                }
                if (room.getStatus() == RoomStatus.PLAYING) {
                    if (currentPhase == TurnPhase.ORDER_ROLLING) {
                        activeOrderRollPlayerIds.remove(targetId);
                        orderRollRecords.remove(targetId);
                        orderRollBuckets.forEach(bucket -> bucket.remove(targetId));
                        orderRollBuckets.removeIf(List::isEmpty);
                        if (allActiveOrderRollersSubmitted()) {
                            finalizeOrderRollRound();
                        }
                    } else if (getActionPhase() == TurnPhase.AWAITING_GHOST_INTERRUPT && pendingGhostInterrupt != null) {
                        if (targetId.equals(pendingGhostInterrupt.rollerId)) {
                            pendingGhostInterrupt = null;
                            advanceTurn(target, turnId);
                        } else if (pendingGhostInterrupt.eligibleGhostIds.remove(targetId)) {
                            pendingGhostInterrupt.passedGhostIds.remove(targetId);
                            if (pendingGhostInterrupt.passedGhostIds.containsAll(pendingGhostInterrupt.eligibleGhostIds)) {
                                PendingGhostInterrupt pending = pendingGhostInterrupt;
                                pendingGhostInterrupt = null;
                                completeLivingPlayerRoll(pending, "ROLL_DICE", pending.actionId);
                            }
                        }
                    } else if (isCurrent) {
                        advanceTurn(target, turnId);
                    }
                }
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
    public boolean endTurn(String playerId, int turnId) {

        return endTurnInternal(
                room.getId(), playerId, turnId, newId(), false
        ).isSuccess();
    }

    public ActionResult endTurn(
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
                player.resetConsecutiveAfkTurns();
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
            if (player.isInsolvent()) {
                resolveInsolvency(player, player.getPendingBankruptcyCreditor(), turnId);
            } else if (player.getStatus() == PlayerStatus.BANKRUPT) {
                emit(EngineEvent.Type.PLAYER_BANKRUPT, player, turnId,
                        Map.of("creditorId", "", "becameGhost", "false", "nemesisId", ""));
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
            isBonusRoll = true;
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

        if (previousPlayer != null) {
            for (PropertyTile pt : previousPlayer.getOwnedProperties()) {
                pt.tickHaunt();
            }
        }

        RoomSettings settings = room.getSettings();
        if (!settings.isEndlessMode()
                && settings.isWinTurnLimit()
                && room.getTurnId() >= settings.getMaxTurns()) {
            Player richest = findRichestActivePlayer();
            finishGameWithWinner(
                    richest,
                    "TURN_LIMIT_NET_WORTH",
                    "Dẫn đầu tổng tài sản sau " + settings.getMaxTurns() + " lượt",
                    countLivingPlayers()
            );
            return;
        }

        clearBotControl();

        room.nextTurn();
        evaluateEndVoteIfActive();
        if (room.getStatus() != RoomStatus.PLAYING) {
            return;
        }

        consecutiveDoubles = 0;
        swappedPositionThisTurn = false;
        landedTileIndex = -1;
        landedHouseCount = 0;
        landedOwnedAtArrival = false;
        upgradesCountThisVisit = 0;
        upgradedThisTurn = false;
        isBonusRoll = false;
        afkCountedThisTurn = false;
        lastManipulatedByGhostId = null;
        pendingGhostInterrupt = null;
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

        if (room.getStatus() == RoomStatus.PLAYING && nextPlayer != null && nextPlayer.isGhost()) {
            nextPlayer.addGrudgePoints(Player.GHOST_GRUDGE_PER_TURN);
            emit(
                    EngineEvent.Type.GHOST_GRUDGE_GAINED,
                    nextPlayer,
                    room.getTurnId(),
                    Map.of(
                            "grudgePoints", String.valueOf(nextPlayer.getGrudgePoints()),
                            "delta", String.valueOf(Player.GHOST_GRUDGE_PER_TURN)
                    )
            );
        }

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

    public boolean sellProperty(String playerId, int turnId, int tileIndex) {
        return sellPropertyInternal(room.getId(), playerId, turnId, tileIndex, newId(), false).isSuccess();
    }

    public ActionResult sellProperty(
            String roomId, String playerId, int turnId, int tileIndex, String actionId) {
        return sellPropertyInternal(roomId, playerId, turnId, tileIndex, actionId, true);
    }

    private ActionResult sellPropertyInternal(
            String roomId, String playerId, int turnId, int tileIndex, String actionId, boolean humanAction) {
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
            if (humanAction && !player.isBot()) {
                reclaimHumanControl(player, turnId);
                player.resetConsecutiveAfkTurns();
            }

            int refund = computePropertyRefund(property);
            resetPropertyToBank(property);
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

    public ActionResult autoSettleDebt(String playerId, int turnId) {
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
                sellPropertyInternal(room.getId(), playerId, turnId, p.getIndex(), newId(), false);
            }
            return result(true, "AUTO_SETTLE_DEBT", newId(),
                    "OK", "Đã tự động bán tài sản trả nợ.",
                    playerId, turnId);
        }
    }

    public ActionResult handleTimeout(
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

            if (!player.isBot() && !isBonusRoll && !afkCountedThisTurn) {
                player.incrementConsecutiveAfkTurns();
                afkCountedThisTurn = true;
            }

            if (player.getConsecutiveAfkTurns() >= Player.MAX_CONSECUTIVE_AFK_TURNS) {
                player.declareBankruptcy(null);
                clearBotControl();
                emit(
                        EngineEvent.Type.PLAYER_SURRENDERED,
                        player,
                        turnId,
                        Map.of(
                                "reason", "AFK_LIMIT",
                                "afkTurns", String.valueOf(Player.MAX_CONSECUTIVE_AFK_TURNS)
                        )
                );
                if (!checkGameFinished()) {
                    advanceTurn(player, turnId);
                }
                return save(result(true, "TIMEOUT", actionId,
                        "AFK_SURRENDER",
                        "Người chơi đã tự động đầu hàng do AFK " + Player.MAX_CONSECUTIVE_AFK_TURNS + " lượt liên tiếp.",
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
    public boolean isBotTurnActive(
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
    public TurnPhase getBotActionPhase(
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

    private int countLivingPlayers() {
        int count = 0;
        for (Player player : room.getPlayers()) {
            if (player.isLiving()) {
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
            if (!player.isLiving()) {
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
        endVoteActive = false;
        endVoteDeadlineEpochMs = 0L;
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
        if (player == null || !player.isLiving()) {
            return false;
        }
        RoomSettings settings = room.getSettings();
        if (settings.isWinTwoHotelMonopolies()
                && room.getBoard().countFullHotelMonopolies(player) >= 2) {
            finishGameWithWinner(player, "TWO_HOTEL_MONOPOLIES", "Đạt 2 Bộ màu toàn Khách sạn", activePlayers);
            return true;
        }
        if (settings.isWinThreeRailroads()
                && player.getRailroadCount() >= 3) {
            finishGameWithWinner(player, "THREE_RAILROADS", "Chiếm lĩnh 3 Nhà ga", activePlayers);
            return true;
        }
        if (settings.isWinThreeColorMonopolies()
                && room.getBoard().countColorMonopolies(player) >= 3) {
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
            if (player.isLiving()) {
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

    private void resolveInsolvency(Player victim, Player creditor, int turnId) {
        if (victim == null) {
            return;
        }
        victim.clearInsolvent();
        victim.clearDebt();

        Player revivingGhost = findRevivingGhost(victim);
        List<PropertyTile> victimProps = new ArrayList<>(victim.getOwnedProperties());
        int victimCash = victim.getMoney();

        if (revivingGhost != null && revivingGhost.isGhost() && revivingGhost != victim) {
            int ghostPropCount = (victimProps.size() + 1) / 2;
            for (int i = 0; i < ghostPropCount && i < victimProps.size(); i++) {
                PropertyTile prop = victimProps.get(i);
                prop.clearHaunt();
                victim.transferProperty(prop, revivingGhost);
            }
            for (int i = ghostPropCount; i < victimProps.size(); i++) {
                PropertyTile prop = victimProps.get(i);
                prop.clearHaunt();
                if (creditor != null && creditor != victim) {
                    victim.transferProperty(prop, creditor);
                } else {
                    resetPropertyToBank(prop);
                    victim.transferProperty(prop, null);
                }
            }

            int revivalCash = Math.max(Player.GHOST_REVIVAL_MIN_CASH, victimCash / 2);
            int remainingCash = Math.max(0, victimCash - revivalCash);
            if (victimCash > 0) {
                victim.deductMoney(victimCash);
            }
            if (remainingCash > 0) {
                if (creditor != null && creditor != victim) {
                    creditor.addMoney(remainingCash);
                } else {
                    room.addJackpot(remainingCash);
                }
            }

            revivingGhost.reviveFromGhost(revivalCash);
            clearAllHauntsByGhost(revivingGhost.getId());

            Map<String, String> revData = new LinkedHashMap<>();
            revData.put("ghostId", revivingGhost.getId());
            revData.put("victimId", victim.getId());
            revData.put("cashAwarded", String.valueOf(revivalCash));
            revData.put("propertiesAwarded", String.valueOf(ghostPropCount));
            emit(EngineEvent.Type.GHOST_REVIVED, revivingGhost, turnId, revData);
        } else if (creditor == null && victimCash > 0) {
            victim.deductMoney(victimCash);
            room.addJackpot(victimCash);
        }

        int remainingLiving = 0;
        for (Player p : room.getPlayers()) {
            if (p != victim && p.isLiving()) {
                remainingLiving++;
            }
        }

        boolean becameGhost = remainingLiving >= 2;
        if (becameGhost) {
            victim.enterGhostMode(creditor);
        } else {
            victim.declareBankruptcy(creditor);
        }

        Map<String, String> bankData = new LinkedHashMap<>();
        bankData.put("creditorId", creditor == null ? "" : creditor.getId());
        bankData.put("becameGhost", String.valueOf(becameGhost));
        bankData.put("nemesisId", victim.getNemesisId() == null ? "" : victim.getNemesisId());
        emit(EngineEvent.Type.PLAYER_BANKRUPT, victim, turnId, bankData);
    }

    private Player findRevivingGhost(Player victim) {
        if (lastManipulatedByGhostId != null) {
            Player g = findPlayerById(lastManipulatedByGhostId);
            if (g != null && g.isGhost() && g != victim) {
                return g;
            }
        }
        for (PropertyTile prop : victim.getOwnedProperties()) {
            if (prop.isHaunted() && prop.getHauntedByGhostId() != null) {
                Player g = findPlayerById(prop.getHauntedByGhostId());
                if (g != null && g.isGhost() && g != victim) {
                    return g;
                }
            }
        }
        if (victim.getLastHauntedByGhostId() != null) {
            Player g = findPlayerById(victim.getLastHauntedByGhostId());
            if (g != null && g.isGhost() && g != victim) {
                return g;
            }
        }
        return null;
    }

    private void clearAllHauntsByGhost(String ghostId) {
        if (ghostId == null) {
            return;
        }
        for (Tile t : room.getBoard().getTiles()) {
            if (t instanceof PropertyTile) {
                PropertyTile pt = (PropertyTile) t;
                if (ghostId.equals(pt.getHauntedByGhostId())) {
                    pt.clearHaunt();
                }
            }
        }
        for (Player p : room.getPlayers()) {
            if (ghostId.equals(p.getLastHauntedByGhostId())) {
                p.setLastHauntedByGhostId(null);
            }
        }
    }

    private void resetPropertyToBank(PropertyTile property) {
        if (property == null) {
            return;
        }
        if (property instanceof StreetProperty) {
            StreetProperty sp = (StreetProperty) property;
            sp.setHouseCount(0);
            sp.setHasHotel(false);
        } else if (property instanceof RailroadProperty) {
            ((RailroadProperty) property).setUpgradeLevel(0);
        }
        property.setMortgaged(false);
        property.clearHaunt();
    }

    private int predictFinalPosition(int startPos) {
        int pos = ((startPos % 40) + 40) % 40;
        Tile t = room.getBoard().getTile(pos);
        int hops = 0;
        while (t != null && t.isFrozen() && hops < 5) {
            hops++;
            pos = (pos + 2) % 40;
            t = room.getBoard().getTile(pos);
        }
        return pos;
    }

    private String tileName(int index) {
        Tile t = room.getBoard().getTile(index);
        return (t != null && t.getName() != null) ? t.getName() : ("Ô #" + index);
    }

    private Player findPlayerById(String playerId) {
        if (playerId == null) {
            return null;
        }
        for (Player p : room.getPlayers()) {
            if (playerId.equals(p.getId())) {
                return p;
            }
        }
        return null;
    }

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
            ORDER_ROLL_STARTED,
            ORDER_ROLL_SUBMITTED,
            ORDER_ROLL_TIEBREAKER,
            ORDER_ROLL_COMPLETED,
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
            CARD_DRAWN,
            TILE_HAUNTED,
            GHOST_CURSE_SELECTED,
            GHOST_INTERRUPT_OPENED,
            GHOST_DICE_MANIPULATED,
            GHOST_REVIVED,
            GHOST_GRUDGE_GAINED,
            END_VOTE_STARTED,
            END_VOTE_UPDATED,
            END_VOTE_PASSED,
            END_VOTE_FAILED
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

    // =================================================
    // SNAPSHOT DTOs (ORDER ROLL & GHOST INTERRUPT)
    // =================================================

    public static final class OrderRollEntry {
        private final String playerId;
        private final boolean rolled;
        private final int dice1;
        private final int dice2;
        private final int bonus;
        private final int penalty;
        private final int finalScore;
        private final boolean autoRolled;
        private final long rolledSeq;
        private final boolean tied;

        public OrderRollEntry(
                String playerId,
                boolean rolled,
                int dice1,
                int dice2,
                int bonus,
                int penalty,
                int finalScore,
                boolean autoRolled,
                long rolledSeq,
                boolean tied) {
            this.playerId = playerId;
            this.rolled = rolled;
            this.dice1 = dice1;
            this.dice2 = dice2;
            this.bonus = bonus;
            this.penalty = penalty;
            this.finalScore = finalScore;
            this.autoRolled = autoRolled;
            this.rolledSeq = rolledSeq;
            this.tied = tied;
        }

        public String getPlayerId() {
            return playerId;
        }

        public boolean isRolled() {
            return rolled;
        }

        public int getDice1() {
            return dice1;
        }

        public int getDice2() {
            return dice2;
        }

        public int getBonus() {
            return bonus;
        }

        public int getPenalty() {
            return penalty;
        }

        public int getFinalScore() {
            return finalScore;
        }

        public boolean isAutoRolled() {
            return autoRolled;
        }

        public long getRolledSeq() {
            return rolledSeq;
        }

        public boolean isTied() {
            return tied;
        }
    }

    public static final class OrderRollSnapshot {
        private final int round;
        private final int timeoutSeconds;
        private final List<String> activePlayerIds;
        private final List<OrderRollEntry> entries;

        public OrderRollSnapshot(
                int round,
                int timeoutSeconds,
                List<String> activePlayerIds,
                List<OrderRollEntry> entries) {
            this.round = round;
            this.timeoutSeconds = timeoutSeconds;
            this.activePlayerIds = Collections.unmodifiableList(new ArrayList<>(activePlayerIds));
            this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
        }

        public int getRound() {
            return round;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public List<String> getActivePlayerIds() {
            return activePlayerIds;
        }

        public List<OrderRollEntry> getEntries() {
            return entries;
        }
    }

    public static final class GhostInterruptSnapshot {
        private final int turnId;
        private final String rollerId;
        private final int dice1;
        private final int dice2;
        private final int total;
        private final int fromPosition;
        private final boolean canDecrease;
        private final boolean canIncrease;
        private final int timeoutSeconds;
        private final List<String> eligibleGhostIds;
        private final List<String> passedGhostIds;

        public GhostInterruptSnapshot(
                int turnId,
                String rollerId,
                int dice1,
                int dice2,
                int total,
                int fromPosition,
                boolean canDecrease,
                boolean canIncrease,
                int timeoutSeconds,
                List<String> eligibleGhostIds,
                List<String> passedGhostIds) {
            this.turnId = turnId;
            this.rollerId = rollerId;
            this.dice1 = dice1;
            this.dice2 = dice2;
            this.total = total;
            this.fromPosition = fromPosition;
            this.canDecrease = canDecrease;
            this.canIncrease = canIncrease;
            this.timeoutSeconds = timeoutSeconds;
            this.eligibleGhostIds = Collections.unmodifiableList(new ArrayList<>(eligibleGhostIds));
            this.passedGhostIds = Collections.unmodifiableList(new ArrayList<>(passedGhostIds));
        }

        public int getTurnId() {
            return turnId;
        }

        public String getRollerId() {
            return rollerId;
        }

        public int getDice1() {
            return dice1;
        }

        public int getDice2() {
            return dice2;
        }

        public int getTotal() {
            return total;
        }

        public int getFromPosition() {
            return fromPosition;
        }

        public boolean isCanDecrease() {
            return canDecrease;
        }

        public boolean isCanIncrease() {
            return canIncrease;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public List<String> getEligibleGhostIds() {
            return eligibleGhostIds;
        }

        public List<String> getPassedGhostIds() {
            return passedGhostIds;
        }
    }

    public static final class EndVoteSnapshot {
        private final boolean active;
        private final long voteId;
        private final String initiatorId;
        private final int totalVoters;
        private final int yesCount;
        private final int noCount;
        private final List<String> yesVoterIds;
        private final List<String> noVoterIds;
        private final int cooldownRoundsRemaining;
        private final int cooldownUntilRound;
        private final long deadlineEpochMs;

        public EndVoteSnapshot(
                boolean active,
                long voteId,
                String initiatorId,
                int totalVoters,
                int yesCount,
                int noCount,
                List<String> yesVoterIds,
                List<String> noVoterIds,
                int cooldownRoundsRemaining,
                int cooldownUntilRound,
                long deadlineEpochMs) {
            this.active = active;
            this.voteId = voteId;
            this.initiatorId = initiatorId == null ? "" : initiatorId;
            this.totalVoters = totalVoters;
            this.yesCount = yesCount;
            this.noCount = noCount;
            this.yesVoterIds = Collections.unmodifiableList(new ArrayList<>(yesVoterIds));
            this.noVoterIds = Collections.unmodifiableList(new ArrayList<>(noVoterIds));
            this.cooldownRoundsRemaining = cooldownRoundsRemaining;
            this.cooldownUntilRound = cooldownUntilRound;
            this.deadlineEpochMs = deadlineEpochMs;
        }

        public boolean isActive() {
            return active;
        }

        public long getVoteId() {
            return voteId;
        }

        public String getInitiatorId() {
            return initiatorId;
        }

        public int getTotalVoters() {
            return totalVoters;
        }

        public int getYesCount() {
            return yesCount;
        }

        public int getNoCount() {
            return noCount;
        }

        public List<String> getYesVoterIds() {
            return yesVoterIds;
        }

        public List<String> getNoVoterIds() {
            return noVoterIds;
        }

        public int getCooldownRoundsRemaining() {
            return cooldownRoundsRemaining;
        }

        public int getCooldownUntilRound() {
            return cooldownUntilRound;
        }

        public long getDeadlineEpochMs() {
            return deadlineEpochMs;
        }
    }

    private static final class OrderRollRecord {
        final String playerId;
        final int dice1;
        final int dice2;
        final int bonus;
        final int penalty;
        final int finalScore;
        final boolean autoRolled;
        final long rolledSeq;

        OrderRollRecord(
                String playerId,
                int dice1,
                int dice2,
                int bonus,
                int penalty,
                int finalScore,
                boolean autoRolled,
                long rolledSeq) {
            this.playerId = playerId;
            this.dice1 = dice1;
            this.dice2 = dice2;
            this.bonus = bonus;
            this.penalty = penalty;
            this.finalScore = finalScore;
            this.autoRolled = autoRolled;
            this.rolledSeq = rolledSeq;
        }
    }

    private static final class PendingGhostInterrupt {
        final int turnId;
        final String rollerId;
        final String actionId;
        final boolean wasInJail;
        final Dice dice;
        final int fromPosition;
        final List<String> eligibleGhostIds = new ArrayList<>();
        final Set<String> passedGhostIds = new LinkedHashSet<>();

        PendingGhostInterrupt(
                int turnId,
                String rollerId,
                String actionId,
                boolean wasInJail,
                Dice dice,
                int fromPosition) {
            this.turnId = turnId;
            this.rollerId = rollerId;
            this.actionId = actionId;
            this.wasInJail = wasInJail;
            this.dice = dice;
            this.fromPosition = fromPosition;
        }
    }
}
