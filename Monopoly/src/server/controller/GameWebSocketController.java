package server.controller;

import engine.GameEngine;
import engine.GameEngine.ActionResult;
import engine.TurnPhase;
import model.Dice;
import model.GameRoom;
import model.Player;
import model.PlayerStatus;
import model.RoomSettings;
import model.RoomStatus;
import model.item.Inventory;
import model.item.Item;
import model.item.ItemTargetContext;
import model.event.GameEvent;
import model.event.GameEventManager;
import model.tile.CardTile;
import model.tile.FreeParkingTile;
import model.tile.GoTile;
import model.tile.GoToJailTile;
import model.tile.JackpotTile;
import model.tile.JailTile;
import model.tile.PropertyTile;
import model.tile.RailroadProperty;
import model.tile.StreetProperty;
import model.tile.TaxTile;
import model.tile.Tile;
import model.tile.UtilityProperty;
import network.GameMessage;
import server.gateway.SimpleJson;
import server.service.RoomManagerService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Controller tiếp nhận và xử lý các WebSocket / STOMP command từ Client.
 * Server Authoritative: Mọi thay đổi trạng thái ủy quyền qua GameEngine và Domain.
 */
public class GameWebSocketController {

    /**
     * Endpoint: /app/room/{roomId}/roll-dice
     */
    public GameMessage handleRollDice(String roomId, String playerId, int turnId, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        GameRoom room = engine.getRoom();
        int fromPosition = 0;
        boolean wasInJail = false;
        synchronized (room) {
            Player prePlayer = findPlayer(room, playerId);
            if (prePlayer != null) {
                fromPosition = prePlayer.getPosition();
                wasInJail = prePlayer.getStatus() == PlayerStatus.IN_JAIL;
            }
        }

        ActionResult result = engine.rollDice(roomId, playerId, turnId, "ROLL-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        int upgradeTileIndex = engine.getUpgradeableTileIndex();
        int buyoutTileIndex = engine.getBuyoutTileIndex();
        synchronized (room) {
            Dice dice = room.getLastDice();
            Player player = findPlayer(room, playerId);
            int d1 = (dice != null) ? dice.getDice1() : 0;
            int d2 = (dice != null) ? dice.getDice2() : 0;
            int total = (dice != null) ? dice.getTotal() : 0;
            int finalPos = (player != null) ? player.getPosition() : 0;
            int newPos = finalPos;
            if (!"THREE_DOUBLES".equals(result.getCode()) && (!wasInJail || (player != null && player.getStatus() != PlayerStatus.IN_JAIL))) {
                newPos = (fromPosition + total) % 40;
            }
            int money = (player != null) ? player.getMoney() : 0;

            String payload = String.format(
                    "{\"code\":\"%s\",\"playerId\":\"%s\",\"dice1\":%d,\"dice2\":%d,\"total\":%d,\"fromPosition\":%d,\"newPosition\":%d,\"finalPosition\":%d,\"playerMoney\":%d,\"upgradeTileIndex\":%d,\"buyoutTileIndex\":%d,\"jackpotPool\":%d,\"phase\":\"%s\",\"roomStatus\":\"%s\",\"currentTurnId\":%d}",
                    result.getCode(), SimpleJson.escape(playerId), d1, d2, total, fromPosition, newPos, finalPos, money, upgradeTileIndex, buyoutTileIndex, room.getJackpotPool(), phaseName, room.getStatus().name(), room.getTurnId()
            );
            return new GameMessage("DICE_ROLLED", playerId, room.getId(), room.getTurnId(), payload);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/buy-property
     */
    public GameMessage handleBuyProperty(String roomId, String playerId, int turnId, int tileIndex, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        GameRoom room = engine.getRoom();
        synchronized (room) {
            Player currentPlayer = room.getCurrentPlayer();
            if (currentPlayer != null && currentPlayer.getId().equals(playerId)) {
                if (currentPlayer.getPosition() != tileIndex) {
                    return buildError(roomId, playerId, turnId,
                            "TILE_MISMATCH", "Vị trí ô đất yêu cầu mua không khớp vị trí hiện tại của người chơi trên Server.");
                }
            }
        }

        ActionResult result = engine.buyProperty(roomId, playerId, turnId, "BUY-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        int upgradeTileIndex = engine.getUpgradeableTileIndex();
        int buyoutTileIndex = engine.getBuyoutTileIndex();
        boolean upgradedThisTurn = engine.isUpgradedThisTurn();
        synchronized (room) {
            Player currentPlayer = findPlayer(room, playerId);
            if (currentPlayer == null) {
                currentPlayer = room.getCurrentPlayer();
            }
            if (currentPlayer == null) {
                return buildError(roomId, playerId, turnId, "PLAYER_NOT_FOUND", "Không tìm thấy người chơi hiện tại.");
            }
            Tile tile = room.getBoard().getTile(currentPlayer.getPosition());
            PropertyTile property = (PropertyTile) tile;

            String payload = String.format(
                    "{\"tileIndex\":%d,\"tileName\":\"%s\",\"price\":%d,\"ownerId\":\"%s\",\"remainingMoney\":%d,\"upgradeTileIndex\":%d,\"buyoutTileIndex\":%d,\"upgradedThisTurn\":%b,\"phase\":\"%s\",\"roomStatus\":\"%s\",\"winnerId\":\"%s\",\"winReason\":\"%s\",\"winReasonLabel\":\"%s\"}",
                    property.getIndex(),
                    SimpleJson.escape(property.getName()),
                    property.getPrice(),
                    SimpleJson.escape(playerId),
                    currentPlayer.getMoney(),
                    upgradeTileIndex,
                    buyoutTileIndex,
                    upgradedThisTurn,
                    phaseName,
                    room.getStatus().name(),
                    SimpleJson.escape(room.getWinnerId()),
                    SimpleJson.escape(room.getWinReason()),
                    SimpleJson.escape(room.getWinReasonLabel())
            );
            return new GameMessage("PROPERTY_BOUGHT", playerId, room.getId(), room.getTurnId(), payload);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/buyout-property
     */
    public GameMessage handleBuyoutProperty(String roomId, String playerId, int turnId, int tileIndex, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        GameRoom room = engine.getRoom();
        String previousOwnerId = "";
        int buyoutPrice = 0;
        synchronized (room) {
            Player currentPlayer = room.getCurrentPlayer();
            if (currentPlayer != null && currentPlayer.getId().equals(playerId) && tileIndex >= 0) {
                if (currentPlayer.getPosition() != tileIndex) {
                    return buildError(roomId, playerId, turnId,
                            "TILE_MISMATCH", "Vị trí ô đất yêu cầu mua lại không khớp vị trí hiện tại trên Server.");
                }
            }
            Tile preTile = room.getBoard().getTile(currentPlayer != null ? currentPlayer.getPosition() : tileIndex);
            if (preTile instanceof StreetProperty sp) {
                if (sp.getOwner() != null) {
                    previousOwnerId = sp.getOwner().getId();
                }
                buyoutPrice = sp.getBuyoutPrice();
            }
        }

        ActionResult result = engine.buyoutProperty(roomId, playerId, turnId, "BUYOUT-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        int upgradeTileIndex = engine.getUpgradeableTileIndex();
        int buyoutTileIndex = engine.getBuyoutTileIndex();
        boolean upgradedThisTurn = engine.isUpgradedThisTurn();
        synchronized (room) {
            Player buyer = findPlayer(room, playerId);
            Player prevOwner = previousOwnerId.isEmpty() ? null : findPlayer(room, previousOwnerId);
            Tile tile = room.getBoard().getTile(buyer != null ? buyer.getPosition() : tileIndex);
            StreetProperty street = (StreetProperty) tile;

            String payload = String.format(
                    "{\"tileIndex\":%d,\"tileName\":\"%s\",\"price\":%d,\"ownerId\":\"%s\",\"previousOwnerId\":\"%s\",\"previousOwnerMoney\":%d,\"remainingMoney\":%d,\"houseCount\":%d,\"upgradeTileIndex\":%d,\"buyoutTileIndex\":%d,\"upgradedThisTurn\":%b,\"phase\":\"%s\",\"roomStatus\":\"%s\",\"winnerId\":\"%s\",\"winReason\":\"%s\",\"winReasonLabel\":\"%s\"}",
                    street.getIndex(),
                    SimpleJson.escape(street.getName()),
                    buyoutPrice,
                    SimpleJson.escape(playerId),
                    SimpleJson.escape(previousOwnerId),
                    prevOwner != null ? prevOwner.getMoney() : 0,
                    buyer != null ? buyer.getMoney() : 0,
                    street.getHouseCount(),
                    upgradeTileIndex,
                    buyoutTileIndex,
                    upgradedThisTurn,
                    phaseName,
                    room.getStatus().name(),
                    SimpleJson.escape(room.getWinnerId()),
                    SimpleJson.escape(room.getWinReason()),
                    SimpleJson.escape(room.getWinReasonLabel())
            );
            return new GameMessage("PROPERTY_BOUGHT_OUT", playerId, room.getId(), room.getTurnId(), payload);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/sell-property
     */
    public GameMessage handleSellProperty(String roomId, String playerId, int turnId, int tileIndex, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        GameRoom room = engine.getRoom();
        String preTileName = "Ô #" + tileIndex;
        int preRefund = 0;
        synchronized (room) {
            Tile tile = room.getBoard().getTile(tileIndex);
            if (tile != null && tile.getName() != null) {
                preTileName = tile.getName();
            }
            if (tile instanceof PropertyTile prop) {
                int buildingValue = 0;
                if (prop instanceof StreetProperty sp) {
                    buildingValue = sp.isHasHotel()
                            ? 5 * sp.getBuildingCost()
                            : sp.getHouseCount() * sp.getBuildingCost();
                } else if (prop instanceof RailroadProperty rr) {
                    buildingValue = rr.getUpgradeLevel() * rr.getBuildingCost();
                }
                preRefund = (prop.getPrice() + buildingValue) / 2;
            }
        }

        ActionResult result = engine.sellProperty(roomId, playerId, turnId, tileIndex, "SELL-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        synchronized (room) {
            Player seller = room.getCurrentPlayer();
            if (seller == null || !seller.getId().equals(playerId)) {
                for (Player p : room.getPlayers()) {
                    if (p.getId().equals(playerId)) {
                        seller = p;
                        break;
                    }
                }
            }
            if (seller == null) {
                return buildError(roomId, playerId, turnId, "PLAYER_NOT_FOUND", "Không tìm thấy người chơi.");
            }
            int debt = seller.getPendingDebt();
            boolean settled = !seller.hasPendingDebt();

            String payload = String.format(
                    "{\"sellerId\":\"%s\",\"tileIndex\":%d,\"tileName\":\"%s\",\"refund\":%d,\"remainingMoney\":%d,\"debt\":%d,\"settled\":%b,\"phase\":\"%s\"}",
                    SimpleJson.escape(playerId),
                    tileIndex,
                    SimpleJson.escape(preTileName),
                    preRefund,
                    seller.getMoney(),
                    debt,
                    settled,
                    SimpleJson.escape(phaseName)
            );
            return new GameMessage("PROPERTY_SOLD", playerId, room.getId(), room.getTurnId(), payload);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/upgrade-property
     */
    public GameMessage handleUpgradeProperty(String roomId, String playerId, int turnId, int tileIndex, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        ActionResult result = engine.upgradeProperty(roomId, playerId, turnId, tileIndex, "UPGRADE-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        int upgradeTileIndex = engine.getUpgradeableTileIndex();
        boolean upgradedThisTurn = engine.isUpgradedThisTurn();
        GameRoom room = engine.getRoom();
        synchronized (room) {
            Tile tile = room.getBoard().getTile(tileIndex);
            if (tile instanceof StreetProperty street) {
                Player owner = street.getOwner();
                String ownerId = (owner != null) ? owner.getId() : playerId;
                int remainingMoney = (owner != null) ? owner.getMoney() : 0;
                String payload = String.format(
                        "{\"tileIndex\":%d,\"tileName\":\"%s\",\"tileType\":\"STREET\",\"cost\":%d,\"ownerId\":\"%s\",\"houseCount\":%d,\"hasHotel\":%b,\"upgradeLevel\":0,\"remainingMoney\":%d,\"upgradeTileIndex\":%d,\"upgradedThisTurn\":%b,\"phase\":\"%s\",\"roomStatus\":\"%s\",\"winnerId\":\"%s\",\"winReason\":\"%s\",\"winReasonLabel\":\"%s\"}",
                        street.getIndex(),
                        SimpleJson.escape(street.getName()),
                        street.getBuildingCost(),
                        SimpleJson.escape(ownerId),
                        street.getHouseCount(),
                        street.isHasHotel(),
                        remainingMoney,
                        upgradeTileIndex,
                        upgradedThisTurn,
                        phaseName,
                        room.getStatus().name(),
                        SimpleJson.escape(room.getWinnerId()),
                        SimpleJson.escape(room.getWinReason()),
                        SimpleJson.escape(room.getWinReasonLabel())
                );
                return new GameMessage("PROPERTY_UPGRADED", playerId, room.getId(), room.getTurnId(), payload);
            }
            if (tile instanceof RailroadProperty rr) {
                Player owner = rr.getOwner();
                String ownerId = (owner != null) ? owner.getId() : playerId;
                int remainingMoney = (owner != null) ? owner.getMoney() : 0;
                String payload = String.format(
                        "{\"tileIndex\":%d,\"tileName\":\"%s\",\"tileType\":\"RAILROAD\",\"cost\":%d,\"ownerId\":\"%s\",\"houseCount\":0,\"hasHotel\":false,\"upgradeLevel\":%d,\"remainingMoney\":%d,\"upgradeTileIndex\":%d,\"upgradedThisTurn\":%b,\"phase\":\"%s\",\"roomStatus\":\"%s\",\"winnerId\":\"%s\",\"winReason\":\"%s\",\"winReasonLabel\":\"%s\"}",
                        rr.getIndex(),
                        SimpleJson.escape(rr.getName()),
                        rr.getBuildingCost(),
                        SimpleJson.escape(ownerId),
                        rr.getUpgradeLevel(),
                        remainingMoney,
                        upgradeTileIndex,
                        upgradedThisTurn,
                        phaseName,
                        room.getStatus().name(),
                        SimpleJson.escape(room.getWinnerId()),
                        SimpleJson.escape(room.getWinReason()),
                        SimpleJson.escape(room.getWinReasonLabel())
                );
                return new GameMessage("PROPERTY_UPGRADED", playerId, room.getId(), room.getTurnId(), payload);
            }
            return buildError(roomId, playerId, turnId, "NOT_UPGRADEABLE_PROPERTY", "Ô chỉ định không hỗ trợ nâng cấp.");
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/use-item
     */
    public GameMessage handleUseItem(String roomId, String playerId, int turnId, String itemId, GameEngine engine) {
        return handleUseItemWithContext(roomId, playerId, turnId, itemId, new ItemTargetContext(), engine);
    }

    /**
     * Hỗ trợ truyền thêm ItemTargetContext khi dùng vật phẩm có mục tiêu (Dynamite, ArrestWarrant, MagicDice).
     */
    public GameMessage handleUseItemWithContext(
            String roomId,
            String playerId,
            int turnId,
            String itemId,
            ItemTargetContext context,
            GameEngine engine) {

        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        if (itemId == null || itemId.isBlank()) {
            return buildError(roomId, playerId, turnId, "INVALID_ITEM_ID", "itemId không được để trống.");
        }

        GameRoom room = engine.getRoom();
        String itemName = itemId;
        String preResolvedTargetPlayerId = (context != null) ? context.getTargetPlayerId() : null;
        synchronized (room) {
            Player targetPlayer = findPlayer(room, playerId);
            if (targetPlayer != null && targetPlayer.getInventory() != null) {
                Item found = targetPlayer.getInventory().getItemById(itemId);
                if (found != null && found.getName() != null && !found.getName().isBlank()) {
                    itemName = found.getName();
                }
                if (found instanceof model.item.FortuneSwapItem swapItem) {
                    Player swapTarget = swapItem.resolveTargetOpponent(targetPlayer, room, context);
                    if (swapTarget != null) {
                        preResolvedTargetPlayerId = swapTarget.getId();
                    }
                }
            }
        }

        ItemTargetContext safeContext = (context != null) ? context : new ItemTargetContext();
        ActionResult result = engine.useItem(roomId, playerId, turnId, itemId, safeContext, "ITEM-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        int upgradeTileIndex = engine.getUpgradeableTileIndex();
        int buyoutTileIndex = engine.getBuyoutTileIndex();
        synchronized (room) {
            Map<String, Object> payloadMap = new LinkedHashMap<>();
            payloadMap.put("itemId", itemId);
            payloadMap.put("itemName", itemName);
            payloadMap.put("actorId", playerId);
            payloadMap.put("auto", false);
            payloadMap.put("targetPlayerId", preResolvedTargetPlayerId);
            payloadMap.put("targetTileIndex", safeContext.getTargetTileIndex());
            payloadMap.put("desiredDiceValue", safeContext.getDesiredDiceValue());
            payloadMap.put("tileIndex", null);
            payloadMap.put("bot", false);
            payloadMap.put("phase", phaseName);
            payloadMap.put("upgradeTileIndex", upgradeTileIndex);
            payloadMap.put("buyoutTileIndex", buyoutTileIndex);
            payloadMap.put("roomStatus", room.getStatus().name());
            payloadMap.put("winnerId", room.getWinnerId());
            payloadMap.put("winReason", room.getWinReason());
            payloadMap.put("winReasonLabel", room.getWinReasonLabel());
            return new GameMessage("ITEM_USED", playerId, room.getId(), room.getTurnId(), SimpleJson.stringify(payloadMap));
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/end-turn
     */
    public GameMessage handleEndTurn(String roomId, String playerId, int turnId, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        ActionResult result = engine.endTurn(roomId, playerId, turnId, "END-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        GameRoom room = engine.getRoom();
        synchronized (room) {
            Player nextPlayer = room.getCurrentPlayer();
            String nextPlayerId = (nextPlayer != null) ? nextPlayer.getId() : "";
            String payload = String.format(
                    "{\"code\":\"%s\",\"previousPlayerId\":\"%s\",\"currentPlayerId\":\"%s\",\"newTurnId\":%d,\"phase\":\"%s\",\"roomStatus\":\"%s\"}",
                    result.getCode(),
                    SimpleJson.escape(playerId),
                    SimpleJson.escape(nextPlayerId),
                    room.getTurnId(),
                    phaseName,
                    room.getStatus().name()
            );
            return new GameMessage("TURN_CHANGED", playerId, room.getId(), room.getTurnId(), payload);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/pay-bail
     */
    public GameMessage handlePayBail(String roomId, String playerId, int turnId, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }

        ActionResult result = engine.payBail(roomId, playerId, turnId, "BAIL-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }

        String phaseName = engine.getEffectivePhase().name();
        GameRoom room = engine.getRoom();
        synchronized (room) {
            Player currentPlayer = findPlayer(room, playerId);
            int money = (currentPlayer != null) ? currentPlayer.getMoney() : 0;
            String status = (currentPlayer != null) ? currentPlayer.getStatus().name() : PlayerStatus.ACTIVE.name();
            String payload = String.format(
                    "{\"playerId\":\"%s\",\"amount\":50000,\"money\":%d,\"status\":\"%s\",\"turnId\":%d,\"phase\":\"%s\"}",
                    SimpleJson.escape(playerId),
                    money,
                    status,
                    room.getTurnId(),
                    phaseName
            );
            return new GameMessage("BAIL_PAID", playerId, room.getId(), room.getTurnId(), payload);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/order-roll
     */
    public GameMessage handleOrderRoll(String roomId, String playerId, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, 0, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        ActionResult result = engine.submitOrderRoll(roomId, playerId, "ORDER-" + UUID.randomUUID(), true);
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, 0, result.getCode(), result.getMessage());
        }
        int orderRollRound = engine.getOrderRollRound();
        GameRoom room = engine.getRoom();
        synchronized (room) {
            return new GameMessage("ORDER_ROLL_SUBMITTED", playerId, room.getId(), room.getTurnId(),
                    "{\"playerId\":\"" + SimpleJson.escape(playerId) + "\",\"round\":" + orderRollRound + "}");
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/ghost-nudge-dice
     */
    public GameMessage handleGhostNudgeDice(String roomId, String playerId, int turnId, int delta, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        ActionResult result = engine.ghostNudgeDice(roomId, playerId, turnId, delta, "NUDGE-" + UUID.randomUUID(), true);
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }
        GameRoom room = engine.getRoom();
        synchronized (room) {
            return new GameMessage("GHOST_DICE_MANIPULATED", playerId, room.getId(), room.getTurnId(),
                    "{\"ghostId\":\"" + SimpleJson.escape(playerId) + "\",\"delta\":" + delta + "}");
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/ghost-pass-interrupt
     */
    public GameMessage handleGhostPassInterrupt(String roomId, String playerId, int turnId, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, turnId, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        ActionResult result = engine.ghostPassInterrupt(roomId, playerId, turnId, "GPASS-" + UUID.randomUUID(), true);
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }
        GameRoom room = engine.getRoom();
        synchronized (room) {
            return new GameMessage("GHOST_INTERRUPT_PASSED", playerId, room.getId(), room.getTurnId(),
                    "{\"ghostId\":\"" + SimpleJson.escape(playerId) + "\",\"turnId\":" + turnId + "}");
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/ghost-select-curse
     */
    public GameMessage handleGhostSelectCurse(String roomId, String playerId, String effectName, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, 0, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        if (effectName == null || effectName.isBlank()) {
            return buildError(roomId, playerId, 0, "INVALID_CURSE_EFFECT", "Thiếu hiệu ứng lời nguyền.");
        }
        PropertyTile.HauntEffect effect;
        try {
            effect = PropertyTile.HauntEffect.valueOf(effectName.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return buildError(roomId, playerId, 0, "INVALID_CURSE_EFFECT", "Hiệu ứng lời nguyền không hợp lệ.");
        }
        ActionResult result = engine.selectGhostCurse(roomId, playerId, effect, "CURSE-" + UUID.randomUUID(), true);
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, 0, result.getCode(), result.getMessage());
        }
        GameRoom room = engine.getRoom();
        synchronized (room) {
            return new GameMessage("GHOST_CURSE_SELECTED", playerId, room.getId(), room.getTurnId(),
                    "{\"ghostId\":\"" + SimpleJson.escape(playerId) + "\",\"effect\":\"" + effect.name() + "\"}");
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/start-end-vote
     */
    public GameMessage handleStartEndVote(String roomId, String playerId, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, 0, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        GameRoom room = engine.getRoom();
        int turnId;
        synchronized (room) {
            turnId = room.getTurnId();
        }
        ActionResult result = engine.startEndVote(roomId, playerId, "ENDVOTE-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }
        String voteJson = buildEndVoteJson(engine.getEndVoteSnapshot());
        synchronized (room) {
            return new GameMessage("END_VOTE_STARTED", playerId, room.getId(), room.getTurnId(), voteJson);
        }
    }

    /**
     * Endpoint: /app/room/{roomId}/cast-end-vote
     */
    public GameMessage handleCastEndVote(String roomId, String playerId, boolean agree, GameEngine engine) {
        if (engine == null) {
            return buildError(roomId, playerId, 0, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        GameRoom room = engine.getRoom();
        int turnId;
        synchronized (room) {
            turnId = room.getTurnId();
        }
        ActionResult result = engine.castEndVote(roomId, playerId, agree, "CASTVOTE-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            return buildError(roomId, playerId, turnId, result.getCode(), result.getMessage());
        }
        GameEngine.EndVoteSnapshot snap = engine.getEndVoteSnapshot();
        String voteJson = buildEndVoteJson(snap);
        synchronized (room) {
            String msgType;
            if ("END_VOTE_PASSED".equals(result.getCode()) || room.getStatus() == RoomStatus.FINISHED) {
                msgType = "END_VOTE_PASSED";
            } else if ("END_VOTE_FAILED".equals(result.getCode()) || (snap != null && !snap.isActive())) {
                msgType = "END_VOTE_FAILED";
            } else {
                msgType = "END_VOTE_UPDATED";
            }
            return new GameMessage(msgType, playerId, room.getId(), room.getTurnId(), voteJson);
        }
    }

    /**
     * Tạo bản chụp trạng thái phòng chơi (Snapshot DTO JSON) để đồng bộ cho toàn bộ Client hoặc khi Reconnect.
     */
    public GameMessage buildSnapshotMessage(GameEngine engine) {
        return buildSnapshotMessage(engine, null);
    }

    /**
     * Tạo bản chụp trạng thái phòng chơi kèm thông tin hostId đầy đủ cho client.
     */
    public GameMessage buildSnapshotMessage(GameEngine engine, String hostId) {
        return buildSnapshotMessage(engine, hostId, 0L, List.of());
    }

    /**
     * Tạo bản chụp trạng thái phòng chơi đầy đủ kèm deadline lượt chơi từ Server và nhật ký ván đấu gần nhất.
     */
    public GameMessage buildSnapshotMessage(
            GameEngine engine,
            String hostId,
            long turnDeadlineEpochMs,
            List<String> recentLogs) {
        return buildSnapshotMessage(engine, hostId, turnDeadlineEpochMs, recentLogs, 30);
    }

    public GameMessage buildSnapshotMessage(
            GameEngine engine,
            String hostId,
            long turnDeadlineEpochMs,
            List<String> recentLogs,
            int turnTimeoutSeconds) {
        return buildSnapshotMessage(engine, hostId, turnDeadlineEpochMs, recentLogs, turnTimeoutSeconds, List.of());
    }

    public GameMessage buildSnapshotMessage(
            GameEngine engine,
            String hostId,
            long turnDeadlineEpochMs,
            List<String> recentLogs,
            int turnTimeoutSeconds,
            List<RoomManagerService.RoomLogEntry> timelineEntries) {
        if (engine == null) {
            return buildError(null, "SERVER", 0, "ENGINE_NOT_FOUND", "Không tìm thấy GameEngine.");
        }
        String phaseName = engine.getCurrentPhase().name();
        String actionPhaseName = engine.getEffectivePhase().name();
        boolean botControl = engine.isBotControlActive();
        int upgradeTileIndex = engine.getUpgradeableTileIndex();
        int buyoutTileIndex = engine.getBuyoutTileIndex();
        boolean upgradedThisTurn = engine.isUpgradedThisTurn();
        GameEngine.OrderRollSnapshot orderRollSnap = engine.getOrderRollSnapshot();
        GameEngine.GhostInterruptSnapshot ghostInterruptSnap = engine.getGhostInterruptSnapshot();
        GameEngine.EndVoteSnapshot endVoteSnap = engine.getEndVoteSnapshot();
        GameRoom room = engine.getRoom();
        synchronized (room) {
            String resolvedHostId = hostId;
            if ((resolvedHostId == null || resolvedHostId.isBlank()) && !room.getPlayers().isEmpty()) {
                resolvedHostId = room.getPlayers().get(0).getId();
            }

            Player current = room.getCurrentPlayer();

            StringBuilder playersJson = new StringBuilder("[");
            List<Player> players = room.getPlayers();
            for (int i = 0; i < players.size(); i++) {
                Player p = players.get(i);
                if (i > 0) playersJson.append(",");

                StringBuilder ownedTilesJson = new StringBuilder("[");
                List<PropertyTile> ownedProps = p.getOwnedProperties();
                for (int j = 0; j < ownedProps.size(); j++) {
                    if (j > 0) ownedTilesJson.append(",");
                    ownedTilesJson.append(ownedProps.get(j).getIndex());
                }
                ownedTilesJson.append("]");

                StringBuilder itemsJson = new StringBuilder("[");
                Inventory inventory = p.getInventory();
                if (inventory != null && inventory.getItems() != null) {
                    List<Item> items = inventory.getItems();
                    for (int j = 0; j < items.size(); j++) {
                        Item item = items.get(j);
                        if (j > 0) itemsJson.append(",");
                        itemsJson.append(String.format(
                                "{\"id\":\"%s\",\"name\":\"%s\",\"description\":\"%s\",\"triggerPhase\":\"%s\"}",
                                SimpleJson.escape(item.getId()),
                                SimpleJson.escape(item.getName()),
                                SimpleJson.escape(item.getDescription()),
                                item.getTriggerPhase() != null ? item.getTriggerPhase().name() : ""
                        ));
                    }
                }
                itemsJson.append("]");

                String debtCreditorIdJson = (p.getPendingCreditor() != null)
                        ? "\"" + SimpleJson.escape(p.getPendingCreditor().getId()) + "\""
                        : "null";
                String nemesisIdJson = (p.getNemesisId() != null && !p.getNemesisId().isBlank())
                        ? "\"" + SimpleJson.escape(p.getNemesisId()) + "\""
                        : "null";
                String cursePref = (p.getGhostCursePreference() != null)
                        ? p.getGhostCursePreference().name()
                        : PropertyTile.HauntEffect.RENT_HALVED.name();
                playersJson.append(String.format(
                        "{\"id\":\"%s\",\"name\":\"%s\",\"money\":%d,\"position\":%d,\"status\":\"%s\",\"turnsInJail\":%d,\"rentShieldActive\":%b,\"ownedCount\":%d,\"isBot\":%b,\"debt\":%d,\"debtCreditorId\":%s,\"nemesisId\":%s,\"grudgePoints\":%d,\"ghostCursePreference\":\"%s\",\"consecutiveAfkTurns\":%d,\"ownedTiles\":%s,\"items\":%s}",
                        SimpleJson.escape(p.getId()),
                        SimpleJson.escape(p.getName()),
                        p.getMoney(),
                        p.getPosition(),
                        p.getStatus().name(),
                        p.getTurnsInJail(),
                        p.isRentShieldActive(),
                        ownedProps.size(),
                        p.isBot(),
                        p.getPendingDebt(),
                        debtCreditorIdJson,
                        nemesisIdJson,
                        p.getGrudgePoints(),
                        SimpleJson.escape(cursePref),
                        p.getConsecutiveAfkTurns(),
                        ownedTilesJson,
                        itemsJson
                ));
            }
            playersJson.append("]");

            StringBuilder tilesJson = new StringBuilder("[");
            List<Tile> tiles = room.getBoard().getTiles();
            for (int i = 0; i < tiles.size(); i++) {
                Tile tile = tiles.get(i);
                if (i > 0) tilesJson.append(",");
                String tileType = resolveTileType(tile);
                int price = (tile instanceof PropertyTile prop) ? prop.getPrice() : 0;
                String ownerIdJson = "null";
                if (tile instanceof PropertyTile prop && prop.getOwner() != null) {
                    ownerIdJson = "\"" + SimpleJson.escape(prop.getOwner().getId()) + "\"";
                }
                boolean mortgaged = (tile instanceof PropertyTile prop) && prop.isMortgaged();
                int houseCount = (tile instanceof StreetProperty sp) ? sp.getHouseCount() : 0;
                boolean hasHotel = (tile instanceof StreetProperty sp) && sp.isHasHotel();
                int upgradeLevel = (tile instanceof RailroadProperty rr) ? rr.getUpgradeLevel() : 0;
                int buildingCost = (tile instanceof StreetProperty sp)
                        ? sp.getBuildingCost()
                        : ((tile instanceof RailroadProperty rr) ? rr.getBuildingCost() : 0);
                int buyoutPrice = (tile instanceof StreetProperty sp && sp.hasOwner() && !sp.isHasHotel())
                        ? sp.getBuyoutPrice()
                        : 0;
                String colorGroupJson = (tile instanceof StreetProperty sp && sp.getColorGroup() != null)
                        ? "\"" + SimpleJson.escape(sp.getColorGroup()) + "\""
                        : "null";
                int rent = 0;
                if (tile instanceof PropertyTile prop
                        && prop.getOwner() != null
                        && !prop.isMortgaged()
                        && !tile.isFrozen()) {
                    rent = prop.calculateRent(room) * Math.max(1, room.getRentMultiplier());
                    if (prop.isRentHalvedByHaunt()) {
                        rent = rent / 2;
                    }
                }
                String hauntedByGhostIdJson = "null";
                String hauntEffectName = PropertyTile.HauntEffect.NONE.name();
                int hauntTurnsRemaining = 0;
                if (tile instanceof PropertyTile prop && prop.isHaunted()) {
                    hauntedByGhostIdJson = "\"" + SimpleJson.escape(prop.getHauntedByGhostId()) + "\"";
                    hauntEffectName = prop.getHauntEffect().name();
                    hauntTurnsRemaining = prop.getHauntTurnsRemaining();
                }
                int baseRent = 0;
                String rentTableJson = "[]";
                if (tile instanceof StreetProperty sp) {
                    baseRent = sp.getBaseRent();
                    int[] rt = sp.getRentTable();
                    StringBuilder rtb = new StringBuilder("[");
                    for (int r = 0; r < rt.length; r++) {
                        if (r > 0) rtb.append(",");
                        rtb.append(rt[r]);
                    }
                    rtb.append("]");
                    rentTableJson = rtb.toString();
                } else if (tile instanceof RailroadProperty rr) {
                    baseRent = RailroadProperty.BASE_RENT;
                    int[] rt = rr.getRentTable();
                    rentTableJson = "[" + rt[0] + "," + rt[1] + "," + rt[2] + "," + rt[3] + "]";
                } else if (tile instanceof UtilityProperty) {
                    baseRent = UtilityProperty.SINGLE_MULTIPLIER;
                    rentTableJson = "[" + UtilityProperty.SINGLE_MULTIPLIER + ","
                            + UtilityProperty.DOUBLE_MULTIPLIER + "]";
                }
                Player taxRefPlayer = current != null ? current : (players.isEmpty() ? null : players.get(0));
                int taxAmount = (tile instanceof TaxTile tax) ? tax.calculateTax(taxRefPlayer, room) : 0;

                tilesJson.append(String.format(
                        "{\"index\":%d,\"name\":\"%s\",\"type\":\"%s\",\"price\":%d,\"ownerId\":%s,\"frozen\":%b,\"hauntedByGhostId\":%s,\"hauntEffect\":\"%s\",\"hauntTurnsRemaining\":%d,\"houseCount\":%d,\"hasHotel\":%b,\"upgradeLevel\":%d,\"buyoutPrice\":%d,\"mortgaged\":%b,\"buildingCost\":%d,\"colorGroup\":%s,\"rent\":%d,\"baseRent\":%d,\"rentTable\":%s,\"taxAmount\":%d}",
                        tile.getIndex(),
                        SimpleJson.escape(tile.getName()),
                        tileType,
                        price,
                        ownerIdJson,
                        tile.isFrozen(),
                        hauntedByGhostIdJson,
                        SimpleJson.escape(hauntEffectName),
                        hauntTurnsRemaining,
                        houseCount,
                        hasHotel,
                        upgradeLevel,
                        buyoutPrice,
                        mortgaged,
                        buildingCost,
                        colorGroupJson,
                        rent,
                        baseRent,
                        rentTableJson,
                        taxAmount
                ));
            }
            tilesJson.append("]");

            StringBuilder activeEventsJson = new StringBuilder("[");
            GameEventManager eventManager = room.getEventManager();
            if (eventManager != null) {
                List<GameEvent> activeEvents = eventManager.getActiveEvents();
                for (int i = 0; i < activeEvents.size(); i++) {
                    GameEvent ev = activeEvents.get(i);
                    if (i > 0) activeEventsJson.append(",");
                    activeEventsJson.append(String.format(
                            "{\"id\":\"%s\",\"name\":\"%s\",\"description\":\"%s\",\"remainingTurns\":%d}",
                            SimpleJson.escape(ev.getId()),
                            SimpleJson.escape(ev.getName()),
                            SimpleJson.escape(ev.getDescription()),
                            eventManager.getRemainingTurns(ev)
                    ));
                }
            }
            activeEventsJson.append("]");

            StringBuilder logsJson = new StringBuilder("[");
            if (recentLogs != null) {
                boolean first = true;
                for (String entry : recentLogs) {
                    if (entry == null) {
                        continue;
                    }
                    if (!first) {
                        logsJson.append(",");
                    }
                    first = false;
                    logsJson.append("\"").append(SimpleJson.escape(entry)).append("\"");
                }
            }
            logsJson.append("]");

            StringBuilder timelineJson = new StringBuilder("[");
            if (timelineEntries != null) {
                boolean first = true;
                for (RoomManagerService.RoomLogEntry entry : timelineEntries) {
                    if (entry == null) {
                        continue;
                    }
                    if (!first) {
                        timelineJson.append(",");
                    }
                    first = false;
                    timelineJson.append(String.format(
                            "{\"id\":%d,\"ts\":%d,\"message\":\"%s\"}",
                            entry.id(),
                            entry.ts(),
                            SimpleJson.escape(entry.message())
                    ));
                }
            }
            timelineJson.append("]");

            Dice lastDice = room.getLastDice();
            String lastDiceJson = (lastDice == null)
                    ? "null"
                    : String.format("{\"dice1\":%d,\"dice2\":%d,\"total\":%d}",
                    lastDice.getDice1(), lastDice.getDice2(), lastDice.getTotal());

            long serverTimeEpochMs = System.currentTimeMillis();
            long safeDeadline = Math.max(0L, turnDeadlineEpochMs);

            Integer forcedDice = room.getForcedDiceValue();
            String forcedDiceJson = (forcedDice == null) ? "null" : String.valueOf(forcedDice);

            String orderRollJson = buildOrderRollJson(orderRollSnap, safeDeadline);
            String ghostInterruptJson = buildGhostInterruptJson(ghostInterruptSnap, safeDeadline);
            String settingsJson = buildSettingsJson(room.getSettings());
            String endVoteJson = buildEndVoteJson(endVoteSnap);
            RoomSettings settings = room.getSettings();
            int effectiveMaxTurns = (settings != null) ? settings.getMaxTurns() : GameEngine.MAX_TURNS;
            int effectiveTimeoutSeconds = Math.max(1, turnTimeoutSeconds);
            if ("AWAITING_GHOST_INTERRUPT".equals(actionPhaseName) && ghostInterruptSnap != null) {
                effectiveTimeoutSeconds = ghostInterruptSnap.getTimeoutSeconds();
            } else if ("ORDER_ROLLING".equals(phaseName) && orderRollSnap != null) {
                effectiveTimeoutSeconds = orderRollSnap.getTimeoutSeconds();
            }

            String payload = String.format(
                    "{\"roomId\":\"%s\",\"roomName\":\"%s\",\"hostId\":\"%s\",\"roomStatus\":\"%s\",\"hasPassword\":%b,\"maxPlayers\":%d,\"turnId\":%d,\"completedRounds\":%d,\"maxTurns\":%d,\"phase\":\"%s\",\"actionPhase\":\"%s\",\"botControl\":%b,\"currentPlayerId\":\"%s\",\"turnDeadlineEpochMs\":%d,\"serverTimeEpochMs\":%d,\"turnTimeoutSeconds\":%d,\"rentMultiplier\":%d,\"jackpotPool\":%d,\"forcedDiceValue\":%s,\"upgradeTileIndex\":%d,\"buyoutTileIndex\":%d,\"upgradedThisTurn\":%b,\"winnerId\":\"%s\",\"winReason\":\"%s\",\"winReasonLabel\":\"%s\",\"settings\":%s,\"endVote\":%s,\"orderRoll\":%s,\"ghostInterrupt\":%s,\"activeEvents\":%s,\"lastDice\":%s,\"players\":%s,\"tiles\":%s,\"logs\":%s,\"timeline\":%s}",
                    SimpleJson.escape(room.getId()),
                    SimpleJson.escape(room.getName()),
                    SimpleJson.escape(resolvedHostId == null ? "" : resolvedHostId),
                    room.getStatus().name(),
                    room.hasPassword(),
                    room.getMaxPlayers(),
                    room.getTurnId(),
                    room.getCompletedRounds(),
                    effectiveMaxTurns,
                    phaseName,
                    actionPhaseName,
                    botControl,
                    SimpleJson.escape(current != null ? current.getId() : ""),
                    safeDeadline,
                    serverTimeEpochMs,
                    effectiveTimeoutSeconds,
                    room.getRentMultiplier(),
                    room.getJackpotPool(),
                    forcedDiceJson,
                    upgradeTileIndex,
                    buyoutTileIndex,
                    upgradedThisTurn,
                    SimpleJson.escape(room.getWinnerId()),
                    SimpleJson.escape(room.getWinReason()),
                    SimpleJson.escape(room.getWinReasonLabel()),
                    settingsJson,
                    endVoteJson,
                    orderRollJson,
                    ghostInterruptJson,
                    activeEventsJson,
                    lastDiceJson,
                    playersJson,
                    tilesJson,
                    logsJson,
                    timelineJson
            );
            return new GameMessage("GAME_STATE_SNAPSHOT", "SERVER", room.getId(), room.getTurnId(), payload);
        }
    }

    private static String buildOrderRollJson(GameEngine.OrderRollSnapshot snap, long deadlineEpochMs) {
        if (snap == null) {
            return "null";
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("round", snap.getRound());
        root.put("timeoutSeconds", snap.getTimeoutSeconds());
        root.put("deadlineEpochMs", deadlineEpochMs);
        root.put("activePlayerIds", snap.getActivePlayerIds());
        java.util.List<Map<String, Object>> entryList = new java.util.ArrayList<>();
        for (GameEngine.OrderRollEntry e : snap.getEntries()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("playerId", e.getPlayerId());
            row.put("rolled", e.isRolled());
            row.put("dice1", e.getDice1());
            row.put("dice2", e.getDice2());
            row.put("bonus", e.getBonus());
            row.put("penalty", e.getPenalty());
            row.put("finalScore", e.getFinalScore());
            row.put("autoRolled", e.isAutoRolled());
            row.put("rolledSeq", e.getRolledSeq());
            row.put("tied", e.isTied());
            entryList.add(row);
        }
        root.put("entries", entryList);
        return SimpleJson.stringify(root);
    }

    private static String buildGhostInterruptJson(GameEngine.GhostInterruptSnapshot snap, long deadlineEpochMs) {
        if (snap == null) {
            return "null";
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("turnId", snap.getTurnId());
        root.put("rollerId", snap.getRollerId());
        root.put("dice1", snap.getDice1());
        root.put("dice2", snap.getDice2());
        root.put("total", snap.getTotal());
        root.put("fromPosition", snap.getFromPosition());
        root.put("canDecrease", snap.isCanDecrease());
        root.put("canIncrease", snap.isCanIncrease());
        root.put("timeoutSeconds", snap.getTimeoutSeconds());
        root.put("deadlineEpochMs", deadlineEpochMs);
        root.put("eligibleGhostIds", snap.getEligibleGhostIds());
        root.put("passedGhostIds", snap.getPassedGhostIds());
        return SimpleJson.stringify(root);
    }

    private static String buildSettingsJson(RoomSettings settings) {
        RoomSettings safe = (settings != null) ? settings : new RoomSettings();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("endlessMode", safe.isEndlessMode());
        root.put("winTwoHotelMonopolies", safe.isWinTwoHotelMonopolies());
        root.put("winThreeRailroads", safe.isWinThreeRailroads());
        root.put("winThreeColorMonopolies", safe.isWinThreeColorMonopolies());
        root.put("winTurnLimit", safe.isWinTurnLimit());
        root.put("maxTurns", safe.getMaxTurns());
        return SimpleJson.stringify(root);
    }

    private static String buildEndVoteJson(GameEngine.EndVoteSnapshot snap) {
        if (snap == null) {
            return "null";
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("active", snap.isActive());
        root.put("voteId", snap.getVoteId());
        root.put("initiatorId", snap.getInitiatorId());
        root.put("totalVoters", snap.getTotalVoters());
        root.put("yesCount", snap.getYesCount());
        root.put("noCount", snap.getNoCount());
        root.put("yesVoterIds", snap.getYesVoterIds());
        root.put("noVoterIds", snap.getNoVoterIds());
        root.put("cooldownRoundsRemaining", snap.getCooldownRoundsRemaining());
        root.put("cooldownUntilRound", snap.getCooldownUntilRound());
        root.put("deadlineEpochMs", snap.getDeadlineEpochMs());
        return SimpleJson.stringify(root);
    }

    private static String resolveTileType(Tile tile) {
        if (tile instanceof GoTile) return "GO";
        if (tile instanceof StreetProperty) return "STREET";
        if (tile instanceof RailroadProperty) return "RAILROAD";
        if (tile instanceof UtilityProperty) return "UTILITY";
        if (tile instanceof TaxTile) return "TAX";
        if (tile instanceof JailTile) return "JAIL";
        if (tile instanceof JackpotTile) return "JACKPOT";
        if (tile instanceof GoToJailTile) return "GO_TO_JAIL";
        if (tile instanceof CardTile cardTile) {
            return cardTile.getDeckType() == CardTile.DeckType.CHANCE ? "CHANCE" : "COMMUNITY_CHEST";
        }
        if (tile instanceof FreeParkingTile) return "FREE_PARKING";
        return "FREE_PARKING";
    }

    private Player findPlayer(GameRoom room, String playerId) {
        for (Player p : room.getPlayers()) {
            if (p.getId().equals(playerId)) {
                return p;
            }
        }
        return null;
    }

    private GameMessage buildError(String roomId, String playerId, int turnId, String errorCode, String message) {
        String payload = String.format("{\"error\":\"%s\",\"message\":\"%s\"}",
                SimpleJson.escape(errorCode), SimpleJson.escape(message));
        return new GameMessage("ERROR", playerId, roomId, turnId, payload);
    }
}