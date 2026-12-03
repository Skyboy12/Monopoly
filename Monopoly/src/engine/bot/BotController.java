package engine.bot;

import engine.GameEngine;
import engine.TurnPhase;
import model.GameRoom;
import model.Player;
import model.RoomStatus;
import model.tile.PropertyTile;
import model.tile.TaxTile;
import model.tile.Tile;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Controller tự động cho người chơi bot hoặc khi người chơi timeout.
 * Ủy quyền toàn bộ quyết định cho {@link BotStrategy} mà không giữ lock {@code room}.
 */
public class BotController {

    private static final BotStrategy DEFAULT_STRATEGY = new DefaultBotStrategy();

    public static void processBotTurn(GameEngine engine) {
        if (engine == null) {
            return;
        }

        GameRoom room = engine.getRoom();
        if (room.getStatus() != RoomStatus.PLAYING) {
            return;
        }

        Player player = room.getCurrentPlayer();
        if (player == null) {
            return;
        }

        DEFAULT_STRATEGY.playTurn(engine, player);
    }

    /**
     * Xử lý can thiệp xúc xắc tự động cho các Bóng ma là Bot trong pha AWAITING_GHOST_INTERRUPT.
     * Không giữ lock {@code room} khi gọi các command của {@link GameEngine}.
     */
    public static void processGhostInterruptBots(GameEngine engine) {
        if (engine == null) {
            return;
        }
        GameRoom room = engine.getRoom();
        if (room.getStatus() != RoomStatus.PLAYING
                || engine.getEffectivePhase() != TurnPhase.AWAITING_GHOST_INTERRUPT) {
            return;
        }

        GameEngine.GhostInterruptSnapshot snapshot = engine.getGhostInterruptSnapshot();
        if (snapshot == null) {
            return;
        }

        List<String> botGhostIds = new ArrayList<>();
        synchronized (room) {
            for (String ghostId : snapshot.getEligibleGhostIds()) {
                if (snapshot.getPassedGhostIds().contains(ghostId)) {
                    continue;
                }
                for (Player p : room.getPlayers()) {
                    if (p.getId().equals(ghostId) && p.isBot() && p.isGhost()) {
                        botGhostIds.add(ghostId);
                        break;
                    }
                }
            }
        }

        for (String ghostId : botGhostIds) {
            GameEngine.GhostInterruptSnapshot current = engine.getGhostInterruptSnapshot();
            if (current == null || engine.getEffectivePhase() != TurnPhase.AWAITING_GHOST_INTERRUPT) {
                return;
            }
            int chosenDelta = evaluateNudgeDelta(room, ghostId, current);
            if (chosenDelta != 0) {
                GameEngine.ActionResult res = engine.ghostNudgeDice(
                        room.getId(), ghostId, current.getTurnId(), chosenDelta,
                        UUID.randomUUID().toString(), false
                );
                if (res.isSuccess()) {
                    return;
                }
            }
            engine.ghostPassInterrupt(
                    room.getId(), ghostId, current.getTurnId(),
                    UUID.randomUUID().toString(), false
            );
        }
    }

    private static int evaluateNudgeDelta(
            GameRoom room, String ghostId, GameEngine.GhostInterruptSnapshot snap) {
        synchronized (room) {
            Player roller = null;
            Player ghost = null;
            for (Player p : room.getPlayers()) {
                if (p.getId().equals(snap.getRollerId())) {
                    roller = p;
                } else if (p.getId().equals(ghostId)) {
                    ghost = p;
                }
            }
            if (roller == null || ghost == null || ghost.getGrudgePoints() < Player.GHOST_NUDGE_COST) {
                return 0;
            }
            int basePos = snap.getFromPosition() + snap.getTotal();
            int baseDanger = tileDangerForRoller(room, roller, basePos);
            int minusDanger = snap.isCanDecrease()
                    ? tileDangerForRoller(room, roller, basePos - 1)
                    : Integer.MIN_VALUE;
            int plusDanger = snap.isCanIncrease()
                    ? tileDangerForRoller(room, roller, basePos + 1)
                    : Integer.MIN_VALUE;

            int bestDelta = 0;
            int bestDanger = baseDanger;
            if (minusDanger > bestDanger) {
                bestDanger = minusDanger;
                bestDelta = -1;
            }
            if (plusDanger > bestDanger) {
                bestDanger = plusDanger;
                bestDelta = 1;
            }
            return bestDanger > baseDanger ? bestDelta : 0;
        }
    }

    private static int tileDangerForRoller(GameRoom room, Player roller, int rawIndex) {
        int idx = ((rawIndex % 40) + 40) % 40;
        Tile t = room.getBoard().getTile(idx);
        if (t instanceof PropertyTile) {
            PropertyTile pt = (PropertyTile) t;
            if (pt.hasOwner() && pt.getOwner() != roller && !pt.isMortgaged() && !pt.isFrozen()) {
                int rent = pt.calculateRent(room) * Math.max(1, room.getRentMultiplier());
                if (pt.isRentHalvedByHaunt()) {
                    rent /= 2;
                }
                return rent;
            }
        } else if (t instanceof TaxTile) {
            return ((TaxTile) t).calculateTax(roller, room);
        }
        return 0;
    }
}
