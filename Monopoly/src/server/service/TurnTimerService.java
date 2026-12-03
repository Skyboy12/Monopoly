package server.service;

import engine.GameEngine;
import engine.GameEngine.ActionResult;
import engine.TurnPhase;
import engine.bot.BotController;

import model.GameRoom;
import model.Player;
import model.RoomStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Service quản lý Turn Timer và cơ chế Timeout / AFK
 * cho các phòng chơi.
 */
public class TurnTimerService {

    private final ScheduledExecutorService scheduler;
    private final ConcurrentHashMap<String, ScheduledFuture<?>> roomTimers;
    private final ConcurrentHashMap<String, Long> roomDeadlines;
    private final ConcurrentHashMap<String, Integer> activeGhostInterruptTurns;
    private final ConcurrentHashMap<String, ScheduledFuture<?>> endVoteTimers;
    private final int turnTimeoutSeconds;

    public TurnTimerService(ScheduledExecutorService scheduler,
                            int turnTimeoutSeconds) {

        if (scheduler == null || turnTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("Tham số không hợp lệ.");
        }

        this.scheduler = scheduler;
        this.roomTimers = new ConcurrentHashMap<>();
        this.roomDeadlines = new ConcurrentHashMap<>();
        this.activeGhostInterruptTurns = new ConcurrentHashMap<>();
        this.endVoteTimers = new ConcurrentHashMap<>();
        this.turnTimeoutSeconds = turnTimeoutSeconds;
    }

    /**
     * Bắt đầu đếm ngược thời gian lượt chơi cho một phòng cờ.
     *
     * @param roomId Mã phòng chơi
     * @param turnId Số hiệu lượt đi hiện tại
     * @param engine GameEngine của phòng cờ
     */
    public void startTurnTimer(
            String roomId, int turnId, GameEngine engine) {

        if (roomId == null || engine == null
                || !roomId.equals(engine.getRoom().getId())) {
            return;
        }

        GameRoom room = engine.getRoom();

        synchronized (room) {

            // Kiểm tra phòng và turnId.
            if (room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId) {
                return;
            }
            TurnPhase effectivePhase = engine.getEffectivePhase();
            if (effectivePhase == TurnPhase.ORDER_ROLLING
                    || effectivePhase == TurnPhase.AWAITING_GHOST_INTERRUPT) {
                return;
            }

            Player player = room.getCurrentPlayer();

            if (player == null) {
                return;
            }

            String playerId = player.getId();

            if (scheduler.isShutdown()) {
                return;
            }

            // 1. Hủy timer cũ của phòng mà không xóa roomDeadlines để tránh nháy 0L.
            cancelFutureOnly(roomId);

            if (player.isBot()) {
                AtomicReference<ScheduledFuture<?>> reference = new AtomicReference<>();
                ScheduledFuture<?> future = scheduler.schedule(
                        () -> handleDedicatedBotTurn(roomId, playerId, turnId, engine, reference),
                        1,
                        TimeUnit.SECONDS
                );
                reference.set(future);
                roomTimers.put(roomId, future);
                roomDeadlines.put(roomId, System.currentTimeMillis() + 1000L);
                return;
            }

            /*
             * 2. Lên lịch timeout.
             * Dùng AtomicReference để kiểm tra timer này
             * có còn là timer hiện tại của phòng không.
             */
            AtomicReference<ScheduledFuture<?>> reference =
                    new AtomicReference<>();

            ScheduledFuture<?> future = scheduler.schedule(
                    () -> handleTimeout(
                            roomId, playerId, turnId, engine, reference
                    ),
                    turnTimeoutSeconds,
                    TimeUnit.SECONDS
            );

            reference.set(future);

            // 3. Lưu timer và deadline vào map.
            roomTimers.put(roomId, future);
            roomDeadlines.put(roomId, System.currentTimeMillis() + turnTimeoutSeconds * 1000L);
        }
    }

    /**
     * Hủy bỏ bộ đếm thời gian khi người chơi hoàn thành lượt đúng hạn.
     *
     * @param roomId Mã phòng chơi
     */
    public void cancelTurnTimer(String roomId) {

        if (roomId == null) {
            return;
        }

        roomDeadlines.remove(roomId);
        cancelFutureOnly(roomId);
        cancelEndVoteTimer(roomId);
    }

    public void startEndVoteTimer(String roomId, long voteId, GameEngine engine) {
        if (roomId == null || engine == null || scheduler.isShutdown()) {
            return;
        }
        cancelEndVoteTimer(roomId);
        AtomicReference<ScheduledFuture<?>> reference = new AtomicReference<>();
        ScheduledFuture<?> future = scheduler.schedule(() -> {
            endVoteTimers.remove(roomId, reference.get());
            try {
                engine.resolveEndVoteTimeout(roomId, voteId);
            } catch (Throwable ignored) {
            }
        }, GameEngine.END_VOTE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        reference.set(future);
        endVoteTimers.put(roomId, future);
    }

    public void cancelEndVoteTimer(String roomId) {
        if (roomId == null) {
            return;
        }
        ScheduledFuture<?> future = endVoteTimers.remove(roomId);
        if (future != null) {
            future.cancel(false);
        }
    }

    private void cancelFutureOnly(String roomId) {
        if (roomId == null) {
            return;
        }
        activeGhostInterruptTurns.remove(roomId);
        ScheduledFuture<?> future = roomTimers.remove(roomId);
        if (future != null) {
            future.cancel(true);
        }
    }

    /**
     * Bắt đầu bộ đếm 30 giây cho pha tung xúc xắc thứ tự lượt (hoặc tie-breaker) và tự động cho Bot tung sau ~1s.
     */
    public void startOrderRollTimer(String roomId, GameEngine engine) {
        if (roomId == null || engine == null || scheduler.isShutdown()) {
            return;
        }
        GameRoom room = engine.getRoom();
        if (!roomId.equals(room.getId())) {
            return;
        }

        int round;
        List<String> botIds = new ArrayList<>();
        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING
                    || engine.getCurrentPhase() != TurnPhase.ORDER_ROLLING) {
                return;
            }
            round = engine.getOrderRollRound();
            List<String> activeIds = engine.getActiveOrderRollPlayerIds();
            for (String pid : activeIds) {
                for (Player p : room.getPlayers()) {
                    if (pid.equals(p.getId()) && p.isBot()) {
                        botIds.add(pid);
                        break;
                    }
                }
            }

            cancelFutureOnly(roomId);

            AtomicReference<ScheduledFuture<?>> reference = new AtomicReference<>();
            ScheduledFuture<?> future = scheduler.schedule(
                    () -> handleOrderRollTimeout(roomId, round, engine, reference),
                    GameEngine.ORDER_ROLL_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            );
            reference.set(future);
            roomTimers.put(roomId, future);
            roomDeadlines.put(roomId, System.currentTimeMillis() + GameEngine.ORDER_ROLL_TIMEOUT_SECONDS * 1000L);
        }

        if (!botIds.isEmpty() && !scheduler.isShutdown()) {
            scheduler.schedule(() -> {
                for (String botId : botIds) {
                    try {
                        if (room.getStatus() == RoomStatus.PLAYING
                                && engine.getCurrentPhase() == TurnPhase.ORDER_ROLLING
                                && engine.getOrderRollRound() == round) {
                            engine.submitOrderRoll(roomId, botId, "BOT-ORD-" + UUID.randomUUID(), false);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, 900, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Bắt đầu cửa sổ 6 giây cho Bóng ma can thiệp xúc xắc và lên lịch cho Bot Bóng ma sau ~1s.
     */
    public void startGhostInterruptTimer(String roomId, int turnId, GameEngine engine) {
        if (roomId == null || engine == null || scheduler.isShutdown()) {
            return;
        }
        GameRoom room = engine.getRoom();
        if (!roomId.equals(room.getId())) {
            return;
        }

        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId
                    || engine.getEffectivePhase() != TurnPhase.AWAITING_GHOST_INTERRUPT) {
                return;
            }

            cancelFutureOnly(roomId);

            AtomicReference<ScheduledFuture<?>> reference = new AtomicReference<>();
            ScheduledFuture<?> future = scheduler.schedule(
                    () -> handleGhostInterruptTimeout(roomId, turnId, engine, reference),
                    GameEngine.GHOST_INTERRUPT_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            );
            reference.set(future);
            roomTimers.put(roomId, future);
            roomDeadlines.put(roomId, System.currentTimeMillis() + GameEngine.GHOST_INTERRUPT_TIMEOUT_SECONDS * 1000L);
            activeGhostInterruptTurns.put(roomId, turnId);
        }

        if (!scheduler.isShutdown()) {
            scheduler.schedule(() -> {
                try {
                    if (room.getStatus() == RoomStatus.PLAYING
                            && room.getTurnId() == turnId
                            && engine.getEffectivePhase() == TurnPhase.AWAITING_GHOST_INTERRUPT) {
                        BotController.processGhostInterruptBots(engine);
                    }
                } catch (Throwable ignored) {
                }
            }, 900, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Được gọi khi DICE_ROLLED phát sinh sau pha AWAITING_GHOST_INTERRUPT để hủy timer 6s và tiếp tục bot/timer lượt.
     */
    public void onDiceRolledPostInterruptCheck(String roomId, int turnId, GameEngine engine) {
        if (roomId == null || engine == null) {
            return;
        }
        Integer trackedTurn = activeGhostInterruptTurns.get(roomId);
        if (trackedTurn == null || trackedTurn != turnId) {
            return;
        }
        if (!activeGhostInterruptTurns.remove(roomId, trackedTurn)) {
            return;
        }
        ScheduledFuture<?> future = roomTimers.remove(roomId);
        roomDeadlines.remove(roomId);
        if (future != null) {
            future.cancel(false);
        }
        if (!scheduler.isShutdown()) {
            scheduler.schedule(() -> continueAfterGhostInterruptResolved(roomId, turnId, engine),
                    100, TimeUnit.MILLISECONDS);
        }
    }

    private void handleOrderRollTimeout(
            String roomId,
            int round,
            GameEngine engine,
            AtomicReference<ScheduledFuture<?>> reference) {
        GameRoom room = engine.getRoom();
        synchronized (room) {
            ScheduledFuture<?> future = reference.get();
            if (roomTimers.get(roomId) != future) {
                return;
            }
            if (roomTimers.remove(roomId, future)) {
                roomDeadlines.remove(roomId);
            }
            if (room.getStatus() != RoomStatus.PLAYING
                    || engine.getCurrentPhase() != TurnPhase.ORDER_ROLLING
                    || engine.getOrderRollRound() != round) {
                return;
            }
        }
        try {
            engine.resolveOrderRollTimeout(roomId, round);
        } catch (Throwable ignored) {
        }
    }

    private void handleGhostInterruptTimeout(
            String roomId,
            int turnId,
            GameEngine engine,
            AtomicReference<ScheduledFuture<?>> reference) {
        GameRoom room = engine.getRoom();
        synchronized (room) {
            ScheduledFuture<?> future = reference.get();
            if (roomTimers.get(roomId) != future) {
                return;
            }
            if (roomTimers.remove(roomId, future)) {
                roomDeadlines.remove(roomId);
            }
            activeGhostInterruptTurns.remove(roomId, turnId);
            if (room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId
                    || engine.getEffectivePhase() != TurnPhase.AWAITING_GHOST_INTERRUPT) {
                return;
            }
        }
        try {
            ActionResult res = engine.resolveGhostInterruptTimeout(roomId, turnId);
            if (res.isSuccess()) {
                continueAfterGhostInterruptResolved(roomId, turnId, engine);
            }
        } catch (Throwable ignored) {
        }
    }

    private void continueAfterGhostInterruptResolved(String roomId, int turnId, GameEngine engine) {
        GameRoom room = engine.getRoom();
        if (room.getStatus() != RoomStatus.PLAYING) {
            return;
        }
        Player currentPlayer;
        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING || room.getTurnId() != turnId) {
                if (room.getStatus() == RoomStatus.PLAYING) {
                    startTurnTimer(roomId, room.getTurnId(), engine);
                }
                return;
            }
            currentPlayer = room.getCurrentPlayer();
        }
        if (currentPlayer != null && (currentPlayer.isBot() || engine.isBotControlActive())) {
            TurnPhase phase = engine.getEffectivePhase();
            if (phase == TurnPhase.AWAITING_DECISION || phase == TurnPhase.AWAITING_DEBT_SETTLEMENT) {
                try {
                    BotController.processBotTurn(engine);
                } catch (Throwable ignored) {
                } finally {
                    engine.ensureBotTurnResolved(roomId, turnId);
                }
            }
        }
        if (room.getStatus() == RoomStatus.PLAYING) {
            startTurnTimer(roomId, room.getTurnId(), engine);
        }
    }

    /**
     * Lấy mốc thời gian hết hạn lượt hiện tại (epoch milliseconds) của phòng.
     *
     * @param roomId Mã phòng chơi
     * @return Epoch ms hoặc 0L nếu không có bộ đếm đang chạy
     */
    public long getTurnDeadlineEpochMs(String roomId) {
        if (roomId == null) {
            return 0L;
        }
        Long deadline = roomDeadlines.get(roomId);
        return deadline != null ? deadline : 0L;
    }

    /**
     * Trả về thời lượng tối đa mỗi lượt (giây).
     */
    public int getTurnTimeoutSeconds() {
        return turnTimeoutSeconds;
    }

    /**
     * Hủy toàn bộ bộ đếm đang chạy và dừng scheduler khi tắt server.
     */
    public synchronized void shutdown() {
        for (ScheduledFuture<?> future : roomTimers.values()) {
            if (future != null) {
                future.cancel(true);
            }
        }
        roomTimers.clear();
        roomDeadlines.clear();
        activeGhostInterruptTurns.clear();
        scheduler.shutdownNow();
    }

    /**
     * Xử lý khi người chơi hết thời gian.
     */
    private void handleTimeout(
            String roomId,
            String playerId,
            int turnId,
            GameEngine engine,
            AtomicReference<ScheduledFuture<?>> reference) {

        GameRoom room = engine.getRoom();

        boolean timeoutAccepted = false;

        synchronized (room) {

            ScheduledFuture<?> future = reference.get();

            // Kiểm tra timer có còn hợp lệ không.
            if (roomTimers.get(roomId) != future) {
                return;
            }

            Player currentPlayer = room.getCurrentPlayer();

            // Kiểm tra phòng, người chơi và turnId.
            if (room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId
                    || currentPlayer == null
                    || !currentPlayer.getId().equals(playerId)) {

                if (roomTimers.remove(roomId, future)) {
                    roomDeadlines.remove(roomId);
                }
                return;
            }

            // Xóa timer đã hết hạn trước khi gọi engine ngoài synchronized (room).
            if (roomTimers.remove(roomId, future)) {
                roomDeadlines.remove(roomId);
            }
        }

        // Chuyển trạng thái lượt sang TIMEOUT (không giữ khóa room khi gọi engine để tránh đảo ngược khóa).
        ActionResult result = engine.handleTimeout(
                roomId,
                playerId,
                turnId,
                "TIMEOUT-" + UUID.randomUUID()
        );
        timeoutAccepted = result.isSuccess();

        if (timeoutAccepted && "AFK_SURRENDER".equals(result.getCode())) {
            if (room.getStatus() == RoomStatus.PLAYING) {
                startTurnTimer(roomId, room.getTurnId(), engine);
            }
            return;
        }

        /*
         * 4. Chỉ gọi Bot khi timeout hợp lệ.
         * Không giữ khóa GameRoom trong lúc Bot chạy,
         * để người chơi thật vẫn có thể giành lại quyền.
         */
        if (timeoutAccepted) {
            try {
                BotController.processBotTurn(engine);
            } catch (Throwable ignored) {
            } finally {
                TurnPhase phaseAfter = engine.getEffectivePhase();
                if (phaseAfter != TurnPhase.AWAITING_GHOST_INTERRUPT
                        && phaseAfter != TurnPhase.ORDER_ROLLING) {
                    engine.ensureBotTurnResolved(roomId, turnId);
                    if (room.getStatus() == RoomStatus.PLAYING && roomTimers.get(roomId) == null) {
                        startTurnTimer(
                                roomId,
                                room.getTurnId(),
                                engine
                        );
                    }
                }
            }
        }
    }

    private void handleDedicatedBotTurn(
            String roomId,
            String playerId,
            int turnId,
            GameEngine engine,
            AtomicReference<ScheduledFuture<?>> reference) {
        GameRoom room = engine.getRoom();
        synchronized (room) {
            ScheduledFuture<?> future = reference.get();
            if (roomTimers.get(roomId) != future) {
                return;
            }
            Player currentPlayer = room.getCurrentPlayer();
            if (room.getStatus() != RoomStatus.PLAYING
                    || room.getTurnId() != turnId
                    || currentPlayer == null
                    || !currentPlayer.getId().equals(playerId)
                    || !currentPlayer.isBot()) {
                if (roomTimers.remove(roomId, future)) {
                    roomDeadlines.remove(roomId);
                }
                return;
            }
            if (roomTimers.remove(roomId, future)) {
                roomDeadlines.remove(roomId);
            }
        }
        try {
            BotController.processBotTurn(engine);
        } catch (Throwable ignored) {
        } finally {
            TurnPhase phaseAfter = engine.getEffectivePhase();
            if (phaseAfter != TurnPhase.AWAITING_GHOST_INTERRUPT
                    && phaseAfter != TurnPhase.ORDER_ROLLING) {
                engine.ensureBotTurnResolved(roomId, turnId);
                if (room.getStatus() == RoomStatus.PLAYING && roomTimers.get(roomId) == null) {
                    startTurnTimer(roomId, room.getTurnId(), engine);
                }
            }
        }
    }
}
