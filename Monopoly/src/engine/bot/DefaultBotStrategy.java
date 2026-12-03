package engine.bot;

import engine.GameEngine;
import engine.TurnPhase;
import model.GameRoom;
import model.Player;
import model.PlayerStatus;
import model.RoomStatus;
import model.tile.PropertyTile;
import model.tile.RailroadProperty;
import model.tile.StreetProperty;
import model.tile.Tile;

/**
 * Chiến lược mặc định cho Bot và người chơi bị timeout.
 * Không giữ lock trên {@code room} khi gọi các phương thức {@code engine.*},
 * tránh deadlock ABBA giữa {@code room} và {@code engine}.
 */
public class DefaultBotStrategy implements BotStrategy {

    private final long botStepDelayMs = Long.getLong("monopoly.botStepDelayMs", 1200L);

    private boolean sleepQuietly(long ms) {
        if (ms <= 0) {
            return true;
        }
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void playTurn(GameEngine engine, Player initialPlayer) {
        if (engine == null || initialPlayer == null) {
            return;
        }

        GameRoom room = engine.getRoom();
        final String roomId;
        final String playerId = initialPlayer.getId();
        final int turnId;
        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING) {
                return;
            }
            roomId = room.getId();
            turnId = room.getTurnId();
        }

        try {
            while (engine.isBotTurnActive(roomId, playerId, turnId)) {
                Player player = room.getCurrentPlayer();
                if (player == null || !player.getId().equals(playerId)) {
                    return;
                }

                TurnPhase phase = engine.getBotActionPhase(roomId, playerId, turnId);
                if (phase == null) {
                    return;
                }

                if (phase == TurnPhase.ORDER_ROLLING || phase == TurnPhase.AWAITING_GHOST_INTERRUPT) {
                    return;
                }

                if (player.isGhost()) {
                    if (phase == TurnPhase.AWAITING_ROLL) {
                        if (!sleepQuietly(botStepDelayMs)) {
                            return;
                        }
                        PropertyTile.HauntEffect curse = chooseGhostCurse(room, player);
                        engine.selectGhostCurse(
                                roomId, playerId, curse,
                                java.util.UUID.randomUUID().toString(), false
                        );
                        engine.rollDice(playerId, turnId);
                    }
                    return;
                }

                if (phase == TurnPhase.AWAITING_ROLL) {
                    if (!sleepQuietly(botStepDelayMs)) {
                        return;
                    }
                    if (player.getStatus() == PlayerStatus.IN_JAIL) {
                        if (player.getMoney() >= 3L * Player.BAIL_AMOUNT) {
                            if (!engine.payBail(playerId, turnId)) {
                                engine.endTurn(playerId, turnId);
                                return;
                            }
                            continue;
                        } else {
                            if (!engine.rollDice(playerId, turnId)) {
                                engine.endTurn(playerId, turnId);
                                return;
                            }
                            int diceTotal = room.getLastDice() != null ? room.getLastDice().getTotal() : 0;
                            if (!sleepQuietly(botStepDelayMs + diceTotal * 110L)) {
                                return;
                            }
                            continue;
                        }
                    }

                    if (!engine.rollDice(playerId, turnId)) {
                        engine.endTurn(playerId, turnId);
                        return;
                    }
                    int diceTotal = room.getLastDice() != null ? room.getLastDice().getTotal() : 0;
                    if (!sleepQuietly(botStepDelayMs + diceTotal * 110L)) {
                        return;
                    }
                    continue;
                }

                if (phase == TurnPhase.AWAITING_DEBT_SETTLEMENT) {
                    engine.autoSettleDebt(playerId, turnId);
                    if (!sleepQuietly(botStepDelayMs)) {
                        return;
                    }
                    continue;
                }

                if (phase == TurnPhase.AWAITING_DECISION) {
                    Tile currentTile = room.getBoard().getTile(player.getPosition());
                    if (currentTile instanceof PropertyTile) {
                        PropertyTile property = (PropertyTile) currentTile;
                        boolean instantWinRailroad = (property instanceof RailroadProperty)
                                && player.getRailroadCount() >= 2
                                && player.getMoney() >= property.getPrice();
                        if (!property.hasOwner() && (instantWinRailroad || player.getMoney() >= 3L * property.getPrice())) {
                            if (engine.buyProperty(playerId, turnId)) {
                                if (room.getStatus() != RoomStatus.PLAYING) {
                                    return;
                                }
                                if (!sleepQuietly(botStepDelayMs)) {
                                    return;
                                }
                            }
                        } else if (property instanceof StreetProperty && engine.getBuyoutTileIndex() >= 0) {
                            StreetProperty street = (StreetProperty) property;
                            int buyoutPrice = street.getBuyoutPrice();
                            if (player.getMoney() >= 3L * buyoutPrice) {
                                if (engine.buyoutProperty(playerId, turnId)) {
                                    if (room.getStatus() != RoomStatus.PLAYING) {
                                        return;
                                    }
                                    if (!sleepQuietly(botStepDelayMs)) {
                                        return;
                                    }
                                }
                            }
                        }
                    }

                    int upgrades = 0;
                    int upgradeTileIndex;
                    while (upgrades < 3 && (upgradeTileIndex = engine.getUpgradeableTileIndex()) >= 0) {
                        Tile upgradeTile = room.getBoard().getTile(upgradeTileIndex);
                        if (upgradeTile instanceof StreetProperty) {
                            StreetProperty street = (StreetProperty) upgradeTile;
                            if (player.getMoney() < 4L * street.getBuildingCost()) {
                                break;
                            }
                            if (!engine.upgradeProperty(playerId, turnId, street.getIndex())) {
                                break;
                            }
                        } else if (upgradeTile instanceof RailroadProperty) {
                            RailroadProperty rr = (RailroadProperty) upgradeTile;
                            if (player.getMoney() < 3L * rr.getBuildingCost()) {
                                break;
                            }
                            if (!engine.upgradeProperty(playerId, turnId, rr.getIndex())) {
                                break;
                            }
                        } else {
                            break;
                        }
                        if (room.getStatus() != RoomStatus.PLAYING) {
                            return;
                        }
                        upgrades++;
                        if (!sleepQuietly(botStepDelayMs)) {
                            return;
                        }
                    }

                    if (!sleepQuietly(botStepDelayMs)) {
                        return;
                    }
                    if (!engine.endTurn(playerId, turnId)) {
                        return;
                    }

                    if (room.getTurnId() == turnId
                            && room.getCurrentPlayer() != null
                            && room.getCurrentPlayer().getId().equals(playerId)
                            && engine.getBotActionPhase(roomId, playerId, turnId) == TurnPhase.AWAITING_ROLL) {
                        continue;
                    }
                    return;
                }

                engine.endTurn(playerId, turnId);
                return;
            }
        } catch (RuntimeException e) {
            engine.endTurn(playerId, turnId);
        }
    }

    private PropertyTile.HauntEffect chooseGhostCurse(GameRoom room, Player ghost) {
        String nemesisId = ghost.getNemesisId();
        synchronized (room) {
            for (Tile t : room.getBoard().getTiles()) {
                if (t instanceof StreetProperty) {
                    StreetProperty sp = (StreetProperty) t;
                    Player owner = sp.getOwner();
                    if (owner != null && owner.isLiving() && !sp.isHasHotel()
                            && (nemesisId == null || nemesisId.equals(owner.getId()))) {
                        if (sp.getHouseCount() >= 2) {
                            return PropertyTile.HauntEffect.NO_UPGRADE;
                        }
                    }
                }
            }
        }
        return PropertyTile.HauntEffect.RENT_HALVED;
    }
}
