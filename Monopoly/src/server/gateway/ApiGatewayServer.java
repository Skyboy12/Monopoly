package server.gateway;

import engine.GameEngine;
import model.GameRoom;
import model.Player;
import model.RoomSettings;
import network.GameMessage;
import server.controller.AuthRestController;
import server.controller.GameWebSocketController;
import server.controller.RoomRestController;
import server.database.Connector;
import server.database.EloDAO;
import server.database.MatchHistoryDAO;
import server.exception.GlobalExceptionHandler;
import server.persistence.UserAccount;
import server.persistence.UserRepository;
import server.security.CloudflareOriginFilter;
import server.security.JwtTokenProvider;
import server.security.SessionManager;
import server.service.RoomManagerService;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * API Gateway hợp nhất thuần JDK phục vụ cả HTTP/1.1 REST API và WebSocket (RFC 6455) + STOMP 1.2 trên một cổng TCP.
 */
public class ApiGatewayServer {
    private static final int KEEP_ALIVE_TIMEOUT_MS = 30_000;

    private final GatewayConfig config;
    private final CloudflareOriginFilter originFilter;
    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;
    private final RoomManagerService roomManagerService;
    private final AuthRestController authController;
    private final RoomRestController roomController;
    private final GameWebSocketController wsController;
    private final WebSocketStompBroker stompBroker;

    private final Object lifecycleLock = new Object();
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();

    private volatile boolean running = false;
    private volatile int boundPort;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService workerPool;
    private ExecutorService broadcastPool;

    public ApiGatewayServer(GatewayConfig config,
                            CloudflareOriginFilter originFilter,
                            JwtTokenProvider jwtTokenProvider,
                            UserRepository userRepository,
                            RoomManagerService roomManagerService,
                            AuthRestController authController,
                            RoomRestController roomController,
                            GameWebSocketController wsController) {
        if (config == null || originFilter == null || jwtTokenProvider == null
                || userRepository == null || roomManagerService == null
                || authController == null || roomController == null || wsController == null) {
            throw new IllegalArgumentException("Các dependency của ApiGatewayServer không được null.");
        }
        this.config = config;
        this.originFilter = originFilter;
        this.jwtTokenProvider = jwtTokenProvider;
        this.userRepository = userRepository;
        this.roomManagerService = roomManagerService;
        this.authController = authController;
        this.roomController = roomController;
        this.wsController = wsController;
        SessionManager sessionManager = authController.getSessionManager();
        this.stompBroker = new WebSocketStompBroker(jwtTokenProvider, roomManagerService, wsController, sessionManager);
        this.authController.setOnSessionReplaced(userId ->
                this.stompBroker.kickUserSessions(userId, "Tài khoản đã đăng nhập ở tab hoặc thiết bị khác."));
        this.boundPort = config.getPort();
    }

    public ApiGatewayServer(int port,
                            CloudflareOriginFilter originFilter,
                            JwtTokenProvider jwtTokenProvider,
                            UserRepository userRepository,
                            RoomManagerService roomManagerService,
                            AuthRestController authController,
                            RoomRestController roomController,
                            GameWebSocketController wsController) {
        this(
                new GatewayConfig(
                        port,
                        originFilter != null && originFilter.isProtectionEnabled() ? "prod" : "dev",
                        originFilter != null ? originFilter.getExpectedSecretKey() : null,
                        GatewayConfig.DEFAULT_JWT_SECRET,
                        GatewayConfig.DEFAULT_JWT_VALIDITY_MS
                ),
                originFilter,
                jwtTokenProvider,
                userRepository,
                roomManagerService,
                authController,
                roomController,
                wsController
        );
    }

    public void start() throws IOException {
        synchronized (lifecycleLock) {
            if (running) {
                return;
            }
            ServerSocket ss = new ServerSocket(config.getPort());
            ss.setReuseAddress(true);
            this.serverSocket = ss;
            this.boundPort = ss.getLocalPort();
            this.workerPool = Executors.newVirtualThreadPerTaskExecutor();
            this.broadcastPool = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "monopoly-snapshot-broadcaster");
                t.setDaemon(true);
                return t;
            });
            this.running = true;

            this.stompBroker.setEngineBroadcastManaged(true);
            this.stompBroker.setSnapshotEnqueueCallback(roomId -> {
                ExecutorService pool = this.broadcastPool;
                if (pool != null && !pool.isShutdown() && running) {
                    pool.execute(() -> {
                        if (running) {
                            stompBroker.broadcastRoomSnapshot(roomId);
                        }
                    });
                }
            });

            registerEngineSnapshotHook();

            this.acceptThread = new Thread(this::acceptLoop, "monopoly-gateway-accept");
            this.acceptThread.setDaemon(false);
            this.acceptThread.start();
        }
    }

    public void stop() {
        Thread threadToJoin;
        synchronized (lifecycleLock) {
            if (!running && serverSocket == null) {
                return;
            }
            running = false;
            roomManagerService.setGlobalEngineEventListener(null);
            stompBroker.setSnapshotEnqueueCallback(null);

            if (serverSocket != null) {
                try {
                    serverSocket.close();
                } catch (IOException ignored) {
                }
                serverSocket = null;
            }

            stompBroker.closeAll();

            for (Socket socket : activeSockets) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
            activeSockets.clear();

            if (workerPool != null) {
                workerPool.shutdownNow();
                workerPool = null;
            }
            if (broadcastPool != null) {
                broadcastPool.shutdownNow();
                broadcastPool = null;
            }
            threadToJoin = acceptThread;
            acceptThread = null;
        }

        if (threadToJoin != null && Thread.currentThread() != threadToJoin) {
            try {
                threadToJoin.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public int getPort() {
        ServerSocket ss = this.serverSocket;
        if (ss != null && ss.getLocalPort() > 0) {
            return ss.getLocalPort();
        }
        return boundPort;
    }

    public boolean isRunning() {
        return running;
    }

    public WebSocketStompBroker getStompBroker() {
        return stompBroker;
    }

    private void registerEngineSnapshotHook() {
        roomManagerService.setGlobalEngineEventListener((room, event) -> {
            if (room == null || event == null) {
                return;
            }
            GameEngine.EngineEvent.Type type = event.getType();
            Map<String, String> data = event.getData();
            String roomId = room.getId();
            String playerId = event.getPlayerId() != null ? event.getPlayerId() : "";
            int turnId = event.getTurnId();
            String actorName = resolveRoomPlayerName(room, playerId);
            GameEngine engineRef = roomManagerService.getEngine(roomId);
            boolean actorIsBot = "true".equalsIgnoreCase(data.get("bot"))
                    || isActorBotOrControlled(room, engineRef, playerId);

            // 1. Ghi log đồng bộ ngay khi Engine phát sự kiện để id phản ánh đúng thứ tự nhân quả tuyệt đối
            String syncLog = buildChronologicalLogMessage(room, type, data, playerId, actorName, actorIsBot, turnId);
            if (syncLog != null && !syncLog.isBlank()) {
                roomManagerService.appendRoomLog(roomId, syncLog);
            }

            ExecutorService pool = this.broadcastPool;
            if (pool == null || pool.isShutdown() || !running) {
                return;
            }

            // 2. Phát sự kiện WS + snapshot qua single-threaded broadcastPool theo đúng thứ tự FIFO
            pool.execute(() -> {
                if (!running) {
                    return;
                }
                dispatchEngineEventBroadcast(room, type, data, playerId, actorName, actorIsBot, turnId);
            });
        });
    }

    private static boolean isActorBotOrControlled(GameRoom room, GameEngine engine, String playerId) {
        if (engine != null && engine.isBotControlActive()) {
            return true;
        }
        if (room != null && playerId != null && !playerId.isBlank()) {
            synchronized (room) {
                Player p = findPlayerInRoom(room, playerId);
                return p != null && p.isBot();
            }
        }
        return false;
    }

    private String buildChronologicalLogMessage(
            GameRoom room,
            GameEngine.EngineEvent.Type type,
            Map<String, String> data,
            String playerId,
            String actorName,
            boolean actorIsBot,
            int turnId) {
        String botPrefix = actorIsBot ? "[Bot] " : "";
        return switch (type) {
            case GAME_STARTED -> "Ván đấu đã bắt đầu!";
            case ORDER_ROLL_STARTED -> {
                int round = parseIntSafe(data.get("round"), 1);
                int timeoutSec = parseIntSafe(data.get("timeoutSeconds"), GameEngine.ORDER_ROLL_TIMEOUT_SECONDS);
                yield String.format(Locale.US,
                        "Ván đấu bắt đầu — Tung xúc xắc quyết định thứ tự lượt (vòng %d, %ds)!",
                        round, timeoutSec);
            }
            case ORDER_ROLL_SUBMITTED -> {
                int d1 = parseIntSafe(data.get("dice1"), 0);
                int d2 = parseIntSafe(data.get("dice2"), 0);
                int bonus = parseIntSafe(data.get("bonus"), 0);
                int penalty = parseIntSafe(data.get("penalty"), 0);
                int finalScore = parseIntSafe(data.get("finalScore"), d1 + d2 + bonus + penalty);
                boolean autoRolled = "true".equalsIgnoreCase(data.get("autoRolled"));
                boolean isDouble = "true".equalsIgnoreCase(data.get("isDouble"));
                if (autoRolled) {
                    yield String.format(Locale.US,
                            "%s hết giờ tung thứ tự -> hệ thống tự tung (%d + %d%s, phạt %d) = %d điểm.",
                            actorName, d1, d2, bonus > 0 ? (" +" + bonus + " Đôi") : "", penalty, finalScore);
                }
                yield String.format(Locale.US,
                        "%s tung thứ tự: %d + %d%s = %d điểm.",
                        actorName, d1, d2, isDouble ? " (Đôi +10)" : "", finalScore);
            }
            case ORDER_ROLL_TIEBREAKER -> {
                int round = parseIntSafe(data.get("round"), 2);
                int timeoutSec = parseIntSafe(data.get("timeoutSeconds"), GameEngine.ORDER_ROLL_TIMEOUT_SECONDS);
                yield String.format(Locale.US,
                        "Hòa điểm thứ tự! Bắt đầu vòng phân định #%d (%ds).",
                        round, timeoutSec);
            }
            case ORDER_ROLL_COMPLETED -> {
                String firstId = data.getOrDefault("firstPlayerId", "");
                String firstName = firstId.isEmpty() ? "" : resolveRoomPlayerName(room, firstId);
                yield firstName.isEmpty()
                        ? "Hoàn tất phân thứ tự lượt!"
                        : String.format("Hoàn tất phân thứ tự lượt! %s đi đầu tiên.", firstName);
            }
            case TURN_TIMED_OUT -> actorName + " hết giờ lượt #" + turnId + " — Bot đang tiếp quản!";
            case BOT_TAKEOVER -> "[Bot] Tiếp quản lượt của " + actorName + ".";
            case DICE_ROLLED -> {
                int d1 = parseIntSafe(data.get("dice1"), 0);
                int d2 = parseIntSafe(data.get("dice2"), 0);
                int total = parseIntSafe(data.get("total"), d1 + d2);
                int fromPos = parseIntSafe(data.get("fromPosition"), 0);
                int newPos = parseIntSafe(data.get("newPosition"), 0);
                int finalPos = parseIntSafe(data.get("finalPosition"), newPos);
                boolean isGhost = "true".equalsIgnoreCase(data.get("isGhost"));
                String fromName = resolveEventTileName(room, data.get("fromTileName"), fromPos);
                String toName = resolveEventTileName(room, data.get("toTileName"), newPos);
                String finalName = resolveEventTileName(room, data.get("finalTileName"), finalPos);
                StringBuilder route = new StringBuilder();
                route.append('#').append(fromPos).append(' ').append(fromName)
                        .append(" → #").append(newPos).append(' ').append(toName);
                if (finalPos != newPos) {
                    route.append(" → #").append(finalPos).append(' ').append(finalName);
                }
                String ghostTag = isGhost ? " (Bóng ma)" : "";
                yield String.format(Locale.US, "%s%s%s gieo %d + %d = %d (%s)",
                        botPrefix, actorName, ghostTag, d1, d2, total, route);
            }
            case PROPERTY_BOUGHT -> {
                String tileName = data.getOrDefault("tile", "tài sản");
                int price = parseIntSafe(data.get("price"), 0);
                yield String.format(Locale.US, "%s%s đã mua %s với giá $%,d.",
                        botPrefix, actorName, tileName, price);
            }
            case PROPERTY_BOUGHT_OUT -> {
                String tileName = data.getOrDefault("tileName", "ô đất");
                int price = parseIntSafe(data.get("price"), 0);
                String previousOwnerId = data.getOrDefault("previousOwnerId", "");
                String prevName = previousOwnerId.isEmpty() ? "đối thủ" : resolveRoomPlayerName(room, previousOwnerId);
                yield String.format(Locale.US, "%s%s đã mua đứt %s từ %s với giá $%,d!",
                        botPrefix, actorName, tileName, prevName, price);
            }
            case PROPERTY_SOLD -> {
                String tileName = data.getOrDefault("tileName", "tài sản");
                int refund = parseIntSafe(data.get("refund"), 0);
                yield String.format(Locale.US, "%s%s đã bán %s thu về $%,d.",
                        botPrefix, actorName, tileName, refund);
            }
            case PROPERTY_UPGRADED -> {
                String tileName = data.getOrDefault("tileName", "ô đất");
                String tileType = data.getOrDefault("tileType", "STREET");
                int cost = parseIntSafe(data.get("cost"), 0);
                int houseCount = parseIntSafe(data.get("houseCount"), 0);
                int upgradeLevel = parseIntSafe(data.get("upgradeLevel"), 0);
                boolean hasHotel = Boolean.parseBoolean(data.getOrDefault("hasHotel", "false"));
                String levelLabel = "RAILROAD".equals(tileType)
                        ? ("ga cấp " + upgradeLevel)
                        : (hasHotel ? "khách sạn" : ("nhà cấp " + houseCount));
                yield String.format(Locale.US, "%s%s đã nâng cấp %s lên %s ($%,d).",
                        botPrefix, actorName, tileName, levelLabel, cost);
            }
            case ITEM_USED -> {
                String itemName = data.getOrDefault("itemName", data.getOrDefault("itemId", "vật phẩm"));
                boolean auto = "true".equalsIgnoreCase(data.get("auto"));
                if (auto) {
                    int tileIdx = parseIntSafe(data.get("tileIndex"), -1);
                    String shieldTileName = (tileIdx >= 0) ? resolveEventTileName(room, null, tileIdx) : "ô đất";
                    yield String.format("%s tự động kích hoạt %s, miễn tiền thuê tại %s.",
                            actorName, itemName, shieldTileName);
                }
                yield String.format("%s%s đã kích hoạt vật phẩm %s.", botPrefix, actorName, itemName);
            }
            case BAIL_PAID -> {
                int amount = parseIntSafe(data.get("amount"), model.Player.BAIL_AMOUNT);
                yield String.format(Locale.US, "%s%s đã nộp $%,d bảo lãnh ra tù.", botPrefix, actorName, amount);
            }
            case RENT_PAID -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                String ownerId = data.getOrDefault("ownerId", "");
                String tileName = data.getOrDefault("tileName", "ô đất");
                String ownerName = ownerId.isEmpty() ? "chủ đất" : resolveRoomPlayerName(room, ownerId);
                yield String.format(Locale.US, "%s trả $%,d tiền thuê %s cho %s.",
                        actorName, amount, tileName, ownerName);
            }
            case TAX_PAID -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                int jackpotPool = parseIntSafe(data.get("jackpotPool"), model.GameRoom.BASE_JACKPOT_POOL);
                String tileName = data.getOrDefault("tileName", "thuế");
                yield String.format(Locale.US, "%s nộp $%,d tiền %s (Quỹ Độc Đắc: $%,d).",
                        actorName, amount, tileName, jackpotPool);
            }
            case JACKPOT_CLAIMED -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                String tileName = data.getOrDefault("tileName", "Quỹ Độc Đắc");
                yield String.format(Locale.US, "%s trúng %s, nhận thưởng $%,d!", actorName, tileName, amount);
            }
            case CARD_DRAWN -> {
                String deck = data.getOrDefault("deck", "");
                String description = data.getOrDefault("description", "Thẻ sự kiện");
                String deckLabel = "CHANCE".equals(deck)
                        ? "Cơ hội"
                        : ("COMMUNITY_CHEST".equals(deck) ? "Khí vận" : "Thẻ");
                yield String.format(Locale.US, "%s rút thẻ %s: %s", actorName, deckLabel, description);
            }
            case DEBT_PENDING -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                yield String.format(Locale.US, "%s đang nợ $%,d và cần bán tài sản để thanh toán.", actorName, amount);
            }
            case DEBT_SETTLED -> String.format(Locale.US, "%s đã thanh toán xong khoản nợ.", actorName);
            case PLAYER_BANKRUPT -> {
                boolean becameGhost = "true".equalsIgnoreCase(data.get("becameGhost"));
                String nemesisId = data.getOrDefault("nemesisId", "");
                String nemesisName = nemesisId.isEmpty() ? "" : resolveRoomPlayerName(room, nemesisId);
                if (becameGhost) {
                    yield String.format("👻 %s phá sản và hóa thành Bóng ma Báo thù%s!",
                            actorName, nemesisName.isEmpty() ? "" : (" (Kẻ thù: " + nemesisName + ")"));
                }
                yield String.format("%s đã phá sản!", actorName);
            }
            case PLAYER_SURRENDERED -> {
                String reason = data.getOrDefault("reason", "");
                String afkTurns = data.getOrDefault("afkTurns", "10");
                if ("AFK_LIMIT".equals(reason)) {
                    yield String.format("%s bị xử thua do AFK %s lượt liên tiếp!", actorName, afkTurns);
                }
                yield String.format("%s đã đầu hàng!", actorName);
            }
            case TILE_HAUNTED -> {
                String tileName = data.getOrDefault("tileName", "ô đất");
                String ownerId = data.getOrDefault("ownerId", "");
                String ownerName = ownerId.isEmpty() ? "đối thủ" : resolveRoomPlayerName(room, ownerId);
                String effect = data.getOrDefault("effect", "RENT_HALVED");
                int turns = parseIntSafe(data.get("turns"), 2);
                String effectLabel = "NO_UPGRADE".equals(effect) ? "Khóa nâng cấp" : "Giảm 50% thuê";
                yield String.format(Locale.US, "%s👻 %s ám %s của %s (%s, %d lượt)!",
                        botPrefix, actorName, tileName, ownerName, effectLabel, turns);
            }
            case GHOST_CURSE_SELECTED -> {
                String effect = data.getOrDefault("effect", "RENT_HALVED");
                String effectLabel = "NO_UPGRADE".equals(effect) ? "Khóa nâng cấp nhà" : "Giảm 50% tiền thuê";
                yield String.format("%s👻 %s chọn lời nguyền: %s.", botPrefix, actorName, effectLabel);
            }
            case GHOST_INTERRUPT_OPENED -> {
                String rollerId = data.getOrDefault("rollerId", "");
                String rollerName = rollerId.isEmpty() ? "người chơi" : resolveRoomPlayerName(room, rollerId);
                int d1 = parseIntSafe(data.get("dice1"), 0);
                int d2 = parseIntSafe(data.get("dice2"), 0);
                int total = parseIntSafe(data.get("total"), d1 + d2);
                int timeoutSec = parseIntSafe(data.get("timeoutSeconds"), GameEngine.GHOST_INTERRUPT_TIMEOUT_SECONDS);
                yield String.format(Locale.US, "👻 Cửa sổ Bóng ma can thiệp xúc xắc của %s (%d + %d = %d, %ds)!",
                        rollerName, d1, d2, total, timeoutSec);
            }
            case GHOST_DICE_MANIPULATED -> {
                String rollerId = data.getOrDefault("rollerId", "");
                String rollerName = rollerId.isEmpty() ? "người chơi" : resolveRoomPlayerName(room, rollerId);
                int delta = parseIntSafe(data.get("delta"), 0);
                int oldTotal = parseIntSafe(data.get("oldTotal"), 0);
                int newTotal = parseIntSafe(data.get("newTotal"), 0);
                int grudgeRem = parseIntSafe(data.get("grudgeRemaining"), 0);
                String deltaStr = delta > 0 ? ("+" + delta) : String.valueOf(delta);
                yield String.format(Locale.US, "%s👻 %s bẻ xúc xắc của %s (%s): %d → %d (còn %d Oán hận).",
                        botPrefix, actorName, rollerName, deltaStr, oldTotal, newTotal, grudgeRem);
            }
            case GHOST_REVIVED -> {
                String victimId = data.getOrDefault("victimId", "");
                String victimName = victimId.isEmpty() ? "đối thủ" : resolveRoomPlayerName(room, victimId);
                int cashAwarded = parseIntSafe(data.get("cashAwarded"), 0);
                int propsAwarded = parseIntSafe(data.get("propertiesAwarded"), 0);
                yield String.format(Locale.US, "✨ %s hồi sinh từ Bóng ma nhờ %s phá sản! Nhận $%,d và %d đất.",
                        actorName, victimName, cashAwarded, propsAwarded);
            }
            case GHOST_GRUDGE_GAINED -> {
                int delta = parseIntSafe(data.get("delta"), 1);
                int grudge = parseIntSafe(data.get("grudgePoints"), 0);
                yield String.format(Locale.US, "👻 %s nhận +%d Oán hận (%d/%d).",
                        actorName, delta, grudge, model.Player.GHOST_MAX_GRUDGE);
            }
            case SPECIAL_EVENT_TRIGGERED -> {
                String eventName = data.getOrDefault("eventName", data.getOrDefault("eventId", "Sự kiện"));
                String description = data.getOrDefault("description", "");
                yield String.format("Sự kiện đặc biệt: %s — %s", eventName, description);
            }
            case EXTRA_ROLL_GRANTED -> botPrefix + actorName + " gieo đôi và được tung thêm lượt!";
            case TURN_ENDED -> {
                String nextPlayerId = data.getOrDefault("nextPlayerId", "");
                int nextTurnId = parseIntSafe(data.get("nextTurnId"), turnId + 1);
                String nextName = resolveRoomPlayerName(room, nextPlayerId);
                yield String.format(Locale.US, "Chuyển lượt sang %s (Turn #%d).", nextName, nextTurnId);
            }
            case GAME_FINISHED -> {
                String winnerId = data.getOrDefault("winnerId", "");
                String winReasonLabel = data.getOrDefault("winReasonLabel", "");
                String winnerName = winnerId.isEmpty() ? "" : resolveRoomPlayerName(room, winnerId);
                yield (!winnerName.isEmpty() && !winReasonLabel.isEmpty())
                        ? String.format("Ván đấu kết thúc! %s chiến thắng (%s).", winnerName, winReasonLabel)
                        : "Ván đấu đã kết thúc!";
            }
            case END_VOTE_STARTED -> actorName + " đã khởi tạo bỏ phiếu kết thúc ván đấu (cần > 50% đồng ý).";
            case END_VOTE_UPDATED -> {
                boolean agree = "true".equalsIgnoreCase(data.getOrDefault("agree", "false"));
                yield actorName + (agree
                        ? " đã bỏ phiếu ĐỒNG Ý kết thúc ván đấu."
                        : " đã bỏ phiếu KHÔNG đồng ý kết thúc ván đấu.");
            }
            case END_VOTE_PASSED -> "Bỏ phiếu kết thúc ván đấu thành công (> 50% đồng ý)!";
            case END_VOTE_FAILED -> "Bỏ phiếu kết thúc ván đấu thất bại. Chờ đủ 3 vòng để bỏ phiếu lại.";
            default -> null;
        };
    }

    private void dispatchEngineEventBroadcast(
            GameRoom room,
            GameEngine.EngineEvent.Type type,
            Map<String, String> data,
            String playerId,
            String actorName,
            boolean actorIsBot,
            int turnId) {
        String roomId = room.getId();
        switch (type) {
            case GAME_STARTED -> stompBroker.broadcastRoomSnapshot(roomId);
            case ORDER_ROLL_STARTED -> {
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("round", parseIntSafe(data.get("round"), 1));
                payload.put("timeoutSeconds", parseIntSafe(data.get("timeoutSeconds"), GameEngine.ORDER_ROLL_TIMEOUT_SECONDS));
                payload.put("activePlayerIds", splitCsvList(data.get("activePlayerIds")));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "ORDER_ROLL_STARTED", "SERVER", roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case ORDER_ROLL_SUBMITTED -> {
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("playerId", playerId);
                payload.put("playerName", actorName);
                payload.put("round", parseIntSafe(data.get("round"), 1));
                payload.put("dice1", parseIntSafe(data.get("dice1"), 0));
                payload.put("dice2", parseIntSafe(data.get("dice2"), 0));
                payload.put("bonus", parseIntSafe(data.get("bonus"), 0));
                payload.put("penalty", parseIntSafe(data.get("penalty"), 0));
                payload.put("finalScore", parseIntSafe(data.get("finalScore"), 0));
                payload.put("autoRolled", "true".equalsIgnoreCase(data.get("autoRolled")));
                payload.put("isDouble", "true".equalsIgnoreCase(data.get("isDouble")));
                payload.put("rolledSeq", parseLongSafe(data.get("rolledSeq"), 0L));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "ORDER_ROLL_SUBMITTED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case ORDER_ROLL_TIEBREAKER -> {
                java.util.List<String> tiedIds = splitCsvList(data.get("tiedPlayerIds"));
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("round", parseIntSafe(data.get("round"), 2));
                payload.put("timeoutSeconds", parseIntSafe(data.get("timeoutSeconds"), GameEngine.ORDER_ROLL_TIMEOUT_SECONDS));
                payload.put("tiedPlayerIds", tiedIds);
                payload.put("activePlayerIds", tiedIds);
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "ORDER_ROLL_TIEBREAKER", "SERVER", roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case ORDER_ROLL_COMPLETED -> {
                String firstId = data.getOrDefault("firstPlayerId", "");
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("round", parseIntSafe(data.get("round"), 1));
                payload.put("order", splitCsvList(data.get("order")));
                payload.put("firstPlayerId", firstId);
                payload.put("firstPlayerName", firstId.isEmpty() ? "" : resolveRoomPlayerName(room, firstId));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "ORDER_ROLL_COMPLETED", firstId.isEmpty() ? "SERVER" : firstId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case TURN_TIMED_OUT -> {
                GameEngine engine = roomManagerService.getEngine(roomId);
                String actionPhase = (engine != null) ? engine.getEffectivePhase().name() : "AWAITING_ROLL";
                int currentTurnId;
                synchronized (room) {
                    currentTurnId = room.getTurnId();
                }
                String payload = String.format(
                        "{\"playerId\":\"%s\",\"playerName\":\"%s\",\"reason\":\"TIMEOUT\",\"turnId\":%d,\"actionPhase\":\"%s\"}",
                        SimpleJson.escape(playerId),
                        SimpleJson.escape(actorName),
                        turnId,
                        SimpleJson.escape(actionPhase)
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "TURN_TIMED_OUT", playerId, roomId, turnId, payload
                ));
                if (currentTurnId == turnId) {
                    stompBroker.broadcastRoomSnapshot(roomId);
                }
            }
            case BOT_TAKEOVER -> {
                GameEngine engine = roomManagerService.getEngine(roomId);
                String actionPhase = (engine != null) ? engine.getEffectivePhase().name() : "AWAITING_ROLL";
                String payload = String.format(
                        "{\"playerId\":\"%s\",\"playerName\":\"%s\",\"turnId\":%d,\"actionPhase\":\"%s\"}",
                        SimpleJson.escape(playerId),
                        SimpleJson.escape(actorName),
                        turnId,
                        SimpleJson.escape(actionPhase)
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "BOT_TAKEOVER", playerId, roomId, turnId, payload
                ));
            }
            case DICE_ROLLED -> {
                int d1 = parseIntSafe(data.get("dice1"), 0);
                int d2 = parseIntSafe(data.get("dice2"), 0);
                int total = parseIntSafe(data.get("total"), d1 + d2);
                int fromPosition = parseIntSafe(data.get("fromPosition"), 0);
                int newPosition = parseIntSafe(data.get("newPosition"), 0);
                int finalPosition = parseIntSafe(data.get("finalPosition"), newPosition);
                boolean isGhost = "true".equalsIgnoreCase(data.get("isGhost"));
                String fromTileName = resolveEventTileName(room, data.get("fromTileName"), fromPosition);
                String toTileName = resolveEventTileName(room, data.get("toTileName"), newPosition);
                String finalTileName = resolveEventTileName(room, data.get("finalTileName"), finalPosition);
                GameEngine engine = roomManagerService.getEngine(roomId);
                String enginePhase = (engine != null) ? engine.getEffectivePhase().name() : "AWAITING_DECISION";
                String phase = "AWAITING_DECISION";
                int playerMoney = 0;
                synchronized (room) {
                    Player p = findPlayerInRoom(room, playerId);
                    if (p != null) {
                        finalPosition = p.getPosition();
                        playerMoney = p.getMoney();
                        finalTileName = resolveEventTileName(room, null, finalPosition);
                    }
                    if (room.getTurnId() == turnId) {
                        phase = enginePhase;
                    }
                }
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("bot", actorIsBot);
                payload.put("isGhost", isGhost);
                payload.put("code", isGhost ? "GHOST_MOVED" : (actorIsBot ? "BOT_ROLL" : "OK"));
                payload.put("playerId", playerId);
                payload.put("playerName", actorName);
                payload.put("dice1", d1);
                payload.put("dice2", d2);
                payload.put("total", total);
                payload.put("fromPosition", fromPosition);
                payload.put("fromTileName", fromTileName);
                payload.put("newPosition", newPosition);
                payload.put("toTileName", toTileName);
                payload.put("finalPosition", finalPosition);
                payload.put("finalTileName", finalTileName);
                payload.put("playerMoney", playerMoney);
                payload.put("phase", phase);
                payload.put("currentTurnId", turnId);
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "DICE_ROLLED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case PROPERTY_BOUGHT -> {
                int tileIndex = parseIntSafe(data.get("tileIndex"), -1);
                String tileName = data.getOrDefault("tile", "");
                int price = parseIntSafe(data.get("price"), 0);
                String payload = String.format(
                        "{\"bot\":%b,\"ownerId\":\"%s\",\"tileIndex\":%d,\"tileName\":\"%s\",\"price\":%d}",
                        actorIsBot,
                        SimpleJson.escape(playerId),
                        tileIndex,
                        SimpleJson.escape(tileName),
                        price
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "PROPERTY_BOUGHT", playerId, roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case PROPERTY_BOUGHT_OUT -> {
                int tileIndex = parseIntSafe(data.get("tileIndex"), -1);
                String tileName = data.getOrDefault("tileName", "");
                int price = parseIntSafe(data.get("price"), 0);
                String previousOwnerId = data.getOrDefault("previousOwnerId", "");
                String payload = String.format(
                        "{\"bot\":%b,\"ownerId\":\"%s\",\"previousOwnerId\":\"%s\",\"tileIndex\":%d,\"tileName\":\"%s\",\"price\":%d}",
                        actorIsBot,
                        SimpleJson.escape(playerId),
                        SimpleJson.escape(previousOwnerId),
                        tileIndex,
                        SimpleJson.escape(tileName),
                        price
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "PROPERTY_BOUGHT_OUT", playerId, roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case DEBT_PENDING -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                String creditorId = data.getOrDefault("creditorId", "");
                int liquidationValue = parseIntSafe(data.get("liquidationValue"), 0);
                String creditorJson = creditorId.isEmpty() ? "null" : ("\"" + SimpleJson.escape(creditorId) + "\"");
                String payload = String.format(
                        "{\"playerId\":\"%s\",\"amount\":%d,\"creditorId\":%s,\"liquidationValue\":%d}",
                        SimpleJson.escape(playerId), amount, creditorJson, liquidationValue
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "DEBT_PENDING", playerId, roomId, turnId, payload
                ));
            }
            case PROPERTY_SOLD -> {
                int tileIndex = parseIntSafe(data.get("tileIndex"), -1);
                String tileName = data.getOrDefault("tileName", "");
                int refund = parseIntSafe(data.get("refund"), 0);
                int remainingDebt = parseIntSafe(data.get("remainingDebt"), 0);
                String payload = String.format(
                        "{\"sellerId\":\"%s\",\"tileIndex\":%d,\"tileName\":\"%s\",\"refund\":%d,\"remainingDebt\":%d}",
                        SimpleJson.escape(playerId), tileIndex, SimpleJson.escape(tileName), refund, remainingDebt
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "PROPERTY_SOLD", playerId, roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case DEBT_SETTLED -> {
                String payload = String.format("{\"playerId\":\"%s\"}", SimpleJson.escape(playerId));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "DEBT_SETTLED", playerId, roomId, turnId, payload
                ));
            }
            case PLAYER_BANKRUPT -> {
                String creditorId = data.getOrDefault("creditorId", "");
                boolean becameGhost = "true".equalsIgnoreCase(data.get("becameGhost"));
                String nemesisId = data.getOrDefault("nemesisId", "");
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("playerId", playerId);
                payload.put("creditorId", creditorId.isEmpty() ? null : creditorId);
                payload.put("becameGhost", becameGhost);
                payload.put("nemesisId", nemesisId.isEmpty() ? null : nemesisId);
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "PLAYER_BANKRUPT", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case PLAYER_SURRENDERED -> {
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("playerId", playerId);
                payload.put("playerName", actorName);
                String reason = data.getOrDefault("reason", "");
                if (!reason.isEmpty()) {
                    payload.put("reason", reason);
                }
                if (data.containsKey("afkTurns")) {
                    payload.put("afkTurns", parseIntSafe(data.get("afkTurns"), 10));
                }
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "PLAYER_SURRENDERED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case RENT_PAID -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                String ownerId = data.getOrDefault("ownerId", "");
                String tileName = data.getOrDefault("tileName", "");
                String payload = String.format(
                        "{\"payerId\":\"%s\",\"ownerId\":\"%s\",\"tileName\":\"%s\",\"amount\":%d}",
                        SimpleJson.escape(playerId), SimpleJson.escape(ownerId), SimpleJson.escape(tileName), amount
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "RENT_PAID", playerId, roomId, turnId, payload
                ));
            }
            case TAX_PAID -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                int jackpotPool = parseIntSafe(data.get("jackpotPool"), model.GameRoom.BASE_JACKPOT_POOL);
                String tileName = data.getOrDefault("tileName", "thuế");
                String payload = String.format(
                        "{\"playerId\":\"%s\",\"tileName\":\"%s\",\"amount\":%d,\"jackpotPool\":%d}",
                        SimpleJson.escape(playerId), SimpleJson.escape(tileName), amount, jackpotPool
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "TAX_PAID", playerId, roomId, turnId, payload
                ));
            }
            case JACKPOT_CLAIMED -> {
                int amount = parseIntSafe(data.get("amount"), 0);
                int jackpotPool = parseIntSafe(data.get("jackpotPool"), model.GameRoom.BASE_JACKPOT_POOL);
                String tileName = data.getOrDefault("tileName", "Quỹ Độc Đắc");
                String payload = String.format(
                        "{\"playerId\":\"%s\",\"tileName\":\"%s\",\"amount\":%d,\"jackpotPool\":%d}",
                        SimpleJson.escape(playerId), SimpleJson.escape(tileName), amount, jackpotPool
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "JACKPOT_CLAIMED", playerId, roomId, turnId, payload
                ));
            }
            case CARD_DRAWN -> {
                String deck = data.getOrDefault("deck", "");
                String description = data.getOrDefault("description", "Thẻ sự kiện");
                int moneyDelta = parseIntSafe(data.get("moneyDelta"), 0);
                String deckLabel = "CHANCE".equals(deck)
                        ? "Cơ hội"
                        : ("COMMUNITY_CHEST".equals(deck) ? "Khí vận" : "Thẻ");
                String payload = String.format(
                        "{\"playerId\":\"%s\",\"deck\":\"%s\",\"title\":\"%s\",\"description\":\"%s\",\"moneyDelta\":%d}",
                        SimpleJson.escape(playerId),
                        SimpleJson.escape(deck),
                        SimpleJson.escape(deckLabel),
                        SimpleJson.escape(description),
                        moneyDelta
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "CARD_DRAWN", playerId, roomId, turnId, payload
                ));
            }
            case PROPERTY_UPGRADED -> {
                int tileIndex = parseIntSafe(data.get("tileIndex"), -1);
                String tileName = data.getOrDefault("tileName", "");
                String tileType = data.getOrDefault("tileType", "STREET");
                int cost = parseIntSafe(data.get("cost"), 0);
                int houseCount = parseIntSafe(data.get("houseCount"), 0);
                int upgradeLevel = parseIntSafe(data.get("upgradeLevel"), 0);
                boolean hasHotel = Boolean.parseBoolean(data.getOrDefault("hasHotel", "false"));
                String payload = String.format(
                        "{\"bot\":%b,\"tileIndex\":%d,\"tileName\":\"%s\",\"tileType\":\"%s\",\"cost\":%d,\"ownerId\":\"%s\",\"houseCount\":%d,\"hasHotel\":%b,\"upgradeLevel\":%d}",
                        actorIsBot,
                        tileIndex,
                        SimpleJson.escape(tileName),
                        SimpleJson.escape(tileType),
                        cost,
                        SimpleJson.escape(playerId),
                        houseCount,
                        hasHotel,
                        upgradeLevel
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "PROPERTY_UPGRADED", playerId, roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case ITEM_USED -> {
                String itemId = data.getOrDefault("itemId", "");
                String itemName = data.getOrDefault("itemName", itemId);
                boolean auto = "true".equalsIgnoreCase(data.get("auto"));
                String targetPlayerId = data.get("targetPlayerId");
                Integer targetTileIndex = data.containsKey("targetTileIndex")
                        ? parseIntSafe(data.get("targetTileIndex"), -1) : null;
                Integer desiredDiceValue = data.containsKey("desiredDiceValue")
                        ? parseIntSafe(data.get("desiredDiceValue"), -1) : null;
                Integer tileIndex = data.containsKey("tileIndex")
                        ? parseIntSafe(data.get("tileIndex"), -1) : null;

                Map<String, Object> payloadMap = new java.util.LinkedHashMap<>();
                payloadMap.put("itemId", itemId);
                payloadMap.put("itemName", itemName);
                payloadMap.put("actorId", playerId);
                payloadMap.put("auto", auto);
                payloadMap.put("targetPlayerId", targetPlayerId);
                payloadMap.put("targetTileIndex", targetTileIndex);
                payloadMap.put("desiredDiceValue", desiredDiceValue);
                payloadMap.put("tileIndex", tileIndex);
                payloadMap.put("bot", !auto && actorIsBot);
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "ITEM_USED", playerId, roomId, turnId, SimpleJson.stringify(payloadMap)
                ));
                if (!auto) {
                    stompBroker.broadcastRoomSnapshot(roomId);
                }
            }
            case BAIL_PAID -> {
                int amount = parseIntSafe(data.get("amount"), model.Player.BAIL_AMOUNT);
                String payload = String.format(
                        "{\"bot\":%b,\"playerId\":\"%s\",\"amount\":%d}",
                        actorIsBot,
                        SimpleJson.escape(playerId),
                        amount
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "BAIL_PAID", playerId, roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case TILE_HAUNTED -> {
                String ownerId = data.getOrDefault("ownerId", "");
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("ghostId", data.getOrDefault("ghostId", playerId));
                payload.put("ghostName", actorName);
                payload.put("tileIndex", parseIntSafe(data.get("tileIndex"), -1));
                payload.put("tileName", data.getOrDefault("tileName", ""));
                payload.put("ownerId", ownerId);
                payload.put("ownerName", ownerId.isEmpty() ? "" : resolveRoomPlayerName(room, ownerId));
                payload.put("effect", data.getOrDefault("effect", "RENT_HALVED"));
                payload.put("turns", parseIntSafe(data.get("turns"), 2));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "TILE_HAUNTED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case GHOST_CURSE_SELECTED -> {
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("ghostId", data.getOrDefault("ghostId", playerId));
                payload.put("effect", data.getOrDefault("effect", "RENT_HALVED"));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "GHOST_CURSE_SELECTED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case GHOST_INTERRUPT_OPENED -> {
                String rollerId = data.getOrDefault("rollerId", "");
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("turnId", turnId);
                payload.put("rollerId", rollerId);
                payload.put("rollerName", rollerId.isEmpty() ? "" : resolveRoomPlayerName(room, rollerId));
                payload.put("dice1", parseIntSafe(data.get("dice1"), 0));
                payload.put("dice2", parseIntSafe(data.get("dice2"), 0));
                payload.put("total", parseIntSafe(data.get("total"), 0));
                payload.put("fromPosition", parseIntSafe(data.get("fromPosition"), 0));
                payload.put("eligibleGhostIds", splitCsvList(data.get("eligibleGhostIds")));
                payload.put("timeoutSeconds", parseIntSafe(data.get("timeoutSeconds"), GameEngine.GHOST_INTERRUPT_TIMEOUT_SECONDS));
                payload.put("canDecrease", "true".equalsIgnoreCase(data.get("canDecrease")));
                payload.put("canIncrease", "true".equalsIgnoreCase(data.get("canIncrease")));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "GHOST_INTERRUPT_OPENED", rollerId.isEmpty() ? playerId : rollerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case GHOST_DICE_MANIPULATED -> {
                String rollerId = data.getOrDefault("rollerId", "");
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("ghostId", data.getOrDefault("ghostId", playerId));
                payload.put("ghostName", actorName);
                payload.put("rollerId", rollerId);
                payload.put("rollerName", rollerId.isEmpty() ? "" : resolveRoomPlayerName(room, rollerId));
                payload.put("delta", parseIntSafe(data.get("delta"), 0));
                payload.put("oldTotal", parseIntSafe(data.get("oldTotal"), 0));
                payload.put("newTotal", parseIntSafe(data.get("newTotal"), 0));
                payload.put("dice1", parseIntSafe(data.get("dice1"), 0));
                payload.put("dice2", parseIntSafe(data.get("dice2"), 0));
                payload.put("grudgeRemaining", parseIntSafe(data.get("grudgeRemaining"), 0));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "GHOST_DICE_MANIPULATED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case GHOST_REVIVED -> {
                String victimId = data.getOrDefault("victimId", "");
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("ghostId", data.getOrDefault("ghostId", playerId));
                payload.put("ghostName", actorName);
                payload.put("victimId", victimId);
                payload.put("victimName", victimId.isEmpty() ? "" : resolveRoomPlayerName(room, victimId));
                payload.put("cashAwarded", parseIntSafe(data.get("cashAwarded"), 0));
                payload.put("propertiesAwarded", parseIntSafe(data.get("propertiesAwarded"), 0));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "GHOST_REVIVED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case GHOST_GRUDGE_GAINED -> {
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("ghostId", playerId);
                payload.put("grudgePoints", parseIntSafe(data.get("grudgePoints"), 0));
                payload.put("delta", parseIntSafe(data.get("delta"), 1));
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "GHOST_GRUDGE_GAINED", playerId, roomId, turnId, SimpleJson.stringify(payload)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case SPECIAL_EVENT_TRIGGERED -> {
                String eventId = data.getOrDefault("eventId", "");
                String eventName = data.getOrDefault("eventName", eventId);
                String description = data.getOrDefault("description", "");
                int durationTurns = parseIntSafe(data.get("durationTurns"), 1);
                String payload = String.format(
                        "{\"eventId\":\"%s\",\"eventName\":\"%s\",\"description\":\"%s\",\"durationTurns\":%d}",
                        SimpleJson.escape(eventId),
                        SimpleJson.escape(eventName),
                        SimpleJson.escape(description),
                        durationTurns
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "SPECIAL_EVENT_TRIGGERED", "SERVER", roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case EXTRA_ROLL_GRANTED -> {
                GameEngine engine = roomManagerService.getEngine(roomId);
                String phase = (engine != null) ? engine.getEffectivePhase().name() : "AWAITING_ROLL";
                String roomStatus;
                int currentTurnId;
                synchronized (room) {
                    roomStatus = room.getStatus().name();
                    currentTurnId = room.getTurnId();
                }
                String payload = String.format(
                        "{\"code\":\"EXTRA_ROLL\",\"previousPlayerId\":\"%s\",\"currentPlayerId\":\"%s\",\"newTurnId\":%d,\"phase\":\"%s\",\"roomStatus\":\"%s\"}",
                        SimpleJson.escape(playerId),
                        SimpleJson.escape(playerId),
                        currentTurnId,
                        SimpleJson.escape(phase),
                        SimpleJson.escape(roomStatus)
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "TURN_CHANGED", playerId, roomId, currentTurnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case TURN_ENDED -> {
                String nextPlayerId = data.getOrDefault("nextPlayerId", "");
                int nextTurnId = parseIntSafe(data.get("nextTurnId"), turnId + 1);
                GameEngine engine = roomManagerService.getEngine(roomId);
                String phase = (engine != null) ? engine.getEffectivePhase().name() : "AWAITING_ROLL";
                String roomStatus;
                synchronized (room) {
                    roomStatus = room.getStatus().name();
                }
                String payload = String.format(
                        "{\"code\":\"OK\",\"previousPlayerId\":\"%s\",\"currentPlayerId\":\"%s\",\"newTurnId\":%d,\"phase\":\"%s\",\"roomStatus\":\"%s\"}",
                        SimpleJson.escape(playerId),
                        SimpleJson.escape(nextPlayerId),
                        nextTurnId,
                        SimpleJson.escape(phase),
                        SimpleJson.escape(roomStatus)
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "TURN_CHANGED", playerId, roomId, nextTurnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case GAME_FINISHED -> {
                String winnerId = data.getOrDefault("winnerId", "");
                String winReason = data.getOrDefault("winReason", "");
                String winReasonLabel = data.getOrDefault("winReasonLabel", "");
                recordFinishedMatchElo(room);
                String remainingPlayers = data.getOrDefault("remainingPlayers", "0");
                String senderId = playerId.isEmpty() ? "SERVER" : playerId;
                String payload = String.format(
                        "{\"roomStatus\":\"FINISHED\",\"remainingPlayers\":\"%s\",\"winnerId\":\"%s\",\"winReason\":\"%s\",\"winReasonLabel\":\"%s\"}",
                        SimpleJson.escape(remainingPlayers),
                        SimpleJson.escape(winnerId),
                        SimpleJson.escape(winReason),
                        SimpleJson.escape(winReasonLabel)
                );
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        "GAME_FINISHED", senderId, roomId, turnId, payload
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            case END_VOTE_STARTED, END_VOTE_UPDATED, END_VOTE_PASSED, END_VOTE_FAILED -> {
                GameEngine engine = roomManagerService.getEngine(roomId);
                GameEngine.EndVoteSnapshot snap = engine != null ? engine.getEndVoteSnapshot() : null;
                Map<String, Object> payloadMap = new java.util.LinkedHashMap<>();
                if (snap != null) {
                    payloadMap.put("active", snap.isActive());
                    payloadMap.put("voteId", snap.getVoteId());
                    payloadMap.put("initiatorId", snap.getInitiatorId());
                    payloadMap.put("totalVoters", snap.getTotalVoters());
                    payloadMap.put("yesCount", snap.getYesCount());
                    payloadMap.put("noCount", snap.getNoCount());
                    payloadMap.put("yesVoterIds", snap.getYesVoterIds());
                    payloadMap.put("noVoterIds", snap.getNoVoterIds());
                    payloadMap.put("cooldownRoundsRemaining", snap.getCooldownRoundsRemaining());
                    payloadMap.put("cooldownUntilRound", snap.getCooldownUntilRound());
                    payloadMap.put("deadlineEpochMs", snap.getDeadlineEpochMs());
                } else if (data != null) {
                    payloadMap.putAll(data);
                }
                String senderId = playerId.isEmpty() ? "SERVER" : playerId;
                stompBroker.broadcastToRoom(roomId, new GameMessage(
                        type.name(), senderId, roomId, turnId, SimpleJson.stringify(payloadMap)
                ));
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            default -> {
            }
        }
    }

    private static String resolveEventTileName(GameRoom room, String explicitName, int pos) {
        if (explicitName != null && !explicitName.isBlank()) {
            return explicitName;
        }
        if (room != null && pos >= 0 && pos < 40) {
            synchronized (room) {
                model.tile.Tile t = room.getBoard().getTile(pos);
                if (t != null && t.getName() != null && !t.getName().isBlank()) {
                    return t.getName();
                }
            }
        }
        return "Ô #" + pos;
    }

    private static java.util.List<String> splitCsvList(String raw) {
        java.util.List<String> list = new java.util.ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return list;
        }
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                list.add(trimmed);
            }
        }
        return list;
    }

    private static long parseLongSafe(String raw, long fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void acceptLoop() {
        while (running) {
            ServerSocket ss = this.serverSocket;
            if (ss == null || ss.isClosed()) {
                break;
            }
            try {
                Socket client = ss.accept();
                if (!running) {
                    client.close();
                    break;
                }
                ExecutorService pool = this.workerPool;
                if (pool == null || pool.isShutdown()) {
                    client.close();
                    break;
                }
                pool.execute(() -> handleConnection(client));
            } catch (SocketException e) {
                if (!running) {
                    break;
                }
            } catch (IOException ignored) {
                if (!running) {
                    break;
                }
            }
        }
    }

    private void handleConnection(Socket socket) {
        activeSockets.add(socket);
        try {
            socket.setTcpNoDelay(true);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), 8192);
            OutputStream out = socket.getOutputStream();

            while (running && !socket.isClosed()) {
                socket.setSoTimeout(KEEP_ALIVE_TIMEOUT_MS);
                HttpRequestParser.HttpRequest request;
                try {
                    request = HttpRequestParser.parse(in);
                } catch (HttpRequestParser.HttpParseException parseEx) {
                    GameMessage err = new GameMessage(
                            "ERROR", null, null, 0,
                            String.format("{\"error\":\"%s\",\"message\":\"%s\"}",
                                    SimpleJson.escape(parseEx.getErrorCode()),
                                    SimpleJson.escape(parseEx.getMessage()))
                    );
                    HttpResponseWriter.writeGameMessage(out, parseEx.getStatusCode(), err, false);
                    break;
                } catch (SocketTimeoutException | EOFException | SocketException e) {
                    break;
                }

                if (request == null) {
                    break;
                }

                boolean keepAlive = request.isKeepAlive();
                String method = request.getMethod();
                String path = request.getPath();

                // 1. CORS preflight (OPTIONS)
                if ("OPTIONS".equals(method)) {
                    HttpResponseWriter.writeNoContent(out, keepAlive);
                    if (!keepAlive) break;
                    continue;
                }

                // 2. Cloudflare Origin Shielding trên mọi HTTP request non-OPTIONS & mọi /ws upgrade
                if (!originFilter.verifyOriginHeader(request.getHeader("x-origin-verify"))) {
                    GameMessage forbidden = new GameMessage(
                            "ERROR",
                            null,
                            null,
                            0,
                            "{\"error\":\"FORBIDDEN_ORIGIN\",\"message\":\"Truy cập trực tiếp bị từ chối. Yêu cầu đi qua Cloudflare.\"}"
                    );
                    HttpResponseWriter.writeGameMessage(out, 403, forbidden, false);
                    break;
                }

                // 3. Whitelist HTTP Method
                if (!"GET".equals(method) && !"POST".equals(method)) {
                    HttpResponseWriter.writeMethodNotAllowed(out, keepAlive);
                    if (!keepAlive) break;
                    continue;
                }

                // 4. WebSocket STOMP endpoint (/ws)
                if ("/ws".equals(path) || path.startsWith("/ws/")) {
                    if (WebSocketStompBroker.isWebSocketUpgrade(request)) {
                        stompBroker.handleUpgrade(socket, in, out, request);
                        break;
                    }
                    GameMessage upgradeErr = new GameMessage(
                            "ERROR", null, null, 0,
                            "{\"error\":\"UPGRADE_REQUIRED\",\"message\":\"Endpoint /ws yêu cầu nâng cấp kết nối WebSocket.\"}"
                    );
                    HttpResponseWriter.writeGameMessage(out, 426, upgradeErr, false);
                    break;
                }

                // 5. Chặn path traversal nếu có
                if (path.contains("..")) {
                    GameMessage notFound = new GameMessage(
                            "ERROR", null, null, 0,
                            "{\"error\":\"NOT_FOUND\",\"message\":\"Không tìm thấy đường dẫn API.\"}"
                    );
                    HttpResponseWriter.writeGameMessage(out, 404, notFound, keepAlive);
                    if (!keepAlive) break;
                    continue;
                }

                // 6. Kiểm tra Content-Type cho POST nếu có khai báo khác application/json
                if ("POST".equals(method)) {
                    String contentType = request.getHeader("content-type");
                    if (contentType != null && !contentType.isBlank()
                            && !contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
                        GameMessage mediaErr = new GameMessage(
                                "ERROR", null, null, 0,
                                "{\"error\":\"UNSUPPORTED_MEDIA_TYPE\",\"message\":\"Content-Type phải là application/json.\"}"
                        );
                        HttpResponseWriter.writeGameMessage(out, 415, mediaErr, keepAlive);
                        if (!keepAlive) break;
                        continue;
                    }
                }

                // 7. Điều phối REST API
                dispatchHttpRoute(request, out, keepAlive);
                if (!keepAlive) {
                    break;
                }
            }
        } catch (IOException ignored) {
            // Đóng kết nối phía client
        } finally {
            activeSockets.remove(socket);
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void dispatchHttpRoute(HttpRequestParser.HttpRequest request,
                                   OutputStream out,
                                   boolean keepAlive) throws IOException {
        String method = request.getMethod();
        String path = request.getPath();
        String authHeader = request.getHeader("authorization");

        try {
            // GET /health
            if ("GET".equals(method) && "/health".equals(path)) {
                String dbStatus = userRepository.isDatabaseEnabled()
                        ? (Connector.testConnection() ? "UP" : "DOWN")
                        : "MEMORY";
                String healthJson = String.format(
                        "{\"status\":\"UP\",\"mode\":\"%s\",\"cloudflareProtectionEnabled\":%b,\"database\":\"%s\",\"timestamp\":%d}",
                        SimpleJson.escape(config.getMode()),
                        originFilter.isProtectionEnabled(),
                        dbStatus,
                        System.currentTimeMillis()
                );
                HttpResponseWriter.writeJson(out, 200, healthJson, keepAlive);
                return;
            }

            // POST /api/v1/auth/register | /api/auth/register
            if ("POST".equals(method) && ("/api/v1/auth/register".equals(path) || "/api/auth/register".equals(path))) {
                Map<String, Object> body = parseJsonBody(request, out, keepAlive);
                if (body == null) return;
                String username = SimpleJson.getString(body, "username");
                String password = SimpleJson.getString(body, "password");
                String displayName = SimpleJson.getString(body, "displayName");
                GameMessage res = authController.register(username, password, displayName);
                int status = "ERROR".equals(res.getType()) ? HttpResponseWriter.mapErrorStatus(res) : 201;
                HttpResponseWriter.writeGameMessage(out, status, res, keepAlive);
                return;
            }

            // POST /api/v1/auth/login | /api/auth/login
            if ("POST".equals(method) && ("/api/v1/auth/login".equals(path) || "/api/auth/login".equals(path))) {
                Map<String, Object> body = parseJsonBody(request, out, keepAlive);
                if (body == null) return;
                String username = SimpleJson.getString(body, "username");
                String password = SimpleJson.getString(body, "password");
                boolean forceLogin = Boolean.TRUE.equals(SimpleJson.getBoolean(body, "forceLogin"));
                GameMessage res = authController.login(username, password, forceLogin);
                int status = "ERROR".equals(res.getType()) ? HttpResponseWriter.mapErrorStatus(res) : 200;
                HttpResponseWriter.writeGameMessage(out, status, res, keepAlive);
                return;
            }

            // POST /api/v1/auth/logout | /api/auth/logout
            if ("POST".equals(method) && ("/api/v1/auth/logout".equals(path) || "/api/auth/logout".equals(path))) {
                GameMessage res = authController.logout(authHeader);
                int status = "ERROR".equals(res.getType()) ? HttpResponseWriter.mapErrorStatus(res) : 200;
                HttpResponseWriter.writeGameMessage(out, status, res, keepAlive);
                return;
            }

            // POST /api/v1/auth/takeover | /api/auth/takeover
            if ("POST".equals(method) && ("/api/v1/auth/takeover".equals(path) || "/api/auth/takeover".equals(path))) {
                GameMessage res = authController.takeover(authHeader);
                int status = "ERROR".equals(res.getType()) ? HttpResponseWriter.mapErrorStatus(res) : 200;
                HttpResponseWriter.writeGameMessage(out, status, res, keepAlive);
                return;
            }

            // GET /api/v1/auth/me | /api/auth/me | /api/v1/users/me
            if ("GET".equals(method) && ("/api/v1/auth/me".equals(path)
                    || "/api/auth/me".equals(path)
                    || "/api/v1/users/me".equals(path))) {
                GameMessage res = authController.getCurrentUserProfile(authHeader);
                if ("ERROR".equals(res.getType())) {
                    HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(res), res, keepAlive);
                    return;
                }
                Map<String, Object> profileMap = new java.util.LinkedHashMap<>(SimpleJson.parseObject(res.getPayload()));
                profileMap.put("activeRoom", buildActiveRoomDto(res.getSenderId()));
                GameMessage enriched = new GameMessage("USER_PROFILE", res.getSenderId(), null, 0, SimpleJson.stringify(profileMap));
                HttpResponseWriter.writeGameMessage(out, 200, enriched, keepAlive);
                return;
            }

            // GET /api/v1/rooms/active | /api/rooms/active (placed before parseRoomRoute)
            if ("GET".equals(method) && ("/api/v1/rooms/active".equals(path) || "/api/rooms/active".equals(path))) {
                String userId = requireAuthenticatedUserId(authHeader, null, out, keepAlive);
                if (userId == null) return;
                Map<String, Object> activePayload = new java.util.LinkedHashMap<>();
                activePayload.put("activeRoom", buildActiveRoomDto(userId));
                GameMessage res = new GameMessage("ACTIVE_ROOM", userId, null, 0, SimpleJson.stringify(activePayload));
                HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
                return;
            }

            // GET /api/v1/rooms | /api/rooms (JWT required)
            if ("GET".equals(method) && ("/api/v1/rooms".equals(path) || "/api/rooms".equals(path))) {
                String userId = requireAuthenticatedUserId(authHeader, null, out, keepAlive);
                if (userId == null) return;
                GameMessage res = roomController.getRooms();
                int status = "ERROR".equals(res.getType()) ? HttpResponseWriter.mapErrorStatus(res) : 200;
                HttpResponseWriter.writeGameMessage(out, status, res, keepAlive);
                return;
            }

            // GET /api/v1/matches/history | /api/matches/history (JWT required)
            if ("GET".equals(method) && ("/api/v1/matches/history".equals(path) || "/api/matches/history".equals(path))) {
                String userId = requireAuthenticatedUserId(authHeader, null, out, keepAlive);
                if (userId == null) return;

                String jsonPayload = "[]";
                if (Connector.isConfigured()) {
                    try {
                        int numericUserId = Integer.parseInt(userId);
                        int limit = 20;
                        String rawLimit = request.getQueryParams().get("limit");
                        if (rawLimit != null && !rawLimit.isBlank()) {
                            limit = Integer.parseInt(rawLimit.trim());
                        }
                        java.util.List<Map<String, Object>> matches =
                                new MatchHistoryDAO().getRecentMatchesForUser(numericUserId, limit);
                        jsonPayload = SimpleJson.stringify(matches);
                    } catch (Exception ignored) {
                        jsonPayload = "[]";
                    }
                }
                GameMessage res = new GameMessage("MATCH_HISTORY", userId, null, 0, jsonPayload);
                HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
                return;
            }

            // POST /api/v1/rooms | /api/rooms (JWT required)
            if ("POST".equals(method) && ("/api/v1/rooms".equals(path) || "/api/rooms".equals(path))) {
                String hostUserId = requireAuthenticatedUserId(authHeader, null, out, keepAlive);
                if (hostUserId == null) return;
                Map<String, Object> body = parseJsonBody(request, out, keepAlive);
                if (body == null) return;

                String roomName = SimpleJson.getString(body, "roomName");
                int maxPlayers = 4;
                if (body.containsKey("maxPlayers")) {
                    Integer parsedMax = SimpleJson.getInteger(body, "maxPlayers");
                    maxPlayers = (parsedMax != null) ? parsedMax : -1;
                }
                int botCount = SimpleJson.getInt(body, "botCount", 0);
                String password = SimpleJson.getString(body, "password");
                String hostDisplayName = resolveDisplayName(hostUserId, authHeader, null);

                GameMessage res = roomController.createRoom(roomName, maxPlayers, hostUserId, hostDisplayName, botCount, password);
                int status = "ERROR".equals(res.getType()) ? HttpResponseWriter.mapErrorStatus(res) : 201;
                HttpResponseWriter.writeGameMessage(out, status, res, keepAlive);
                return;
            }

            // Room routes: /api/v1/rooms/{roomId}[/action] hoặc /api/rooms/{roomId}[/action]
            RoomRoute roomRoute = parseRoomRoute(path);
            if (roomRoute != null) {
                handleRoomRoute(roomRoute, method, authHeader, request, out, keepAlive);
                return;
            }

            GameMessage notFound = new GameMessage(
                    "ERROR", null, null, 0,
                    "{\"error\":\"NOT_FOUND\",\"message\":\"Không tìm thấy đường dẫn API.\"}"
            );
            HttpResponseWriter.writeGameMessage(out, 404, notFound, keepAlive);
        } catch (Throwable ex) {
            GameMessage err = GlobalExceptionHandler.handleException(null, null, 0, ex);
            HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(err), err, keepAlive);
        }
    }

    private void handleRoomRoute(RoomRoute route,
                                 String method,
                                 String authHeader,
                                 HttpRequestParser.HttpRequest request,
                                 OutputStream out,
                                 boolean keepAlive) throws IOException {
        String roomId = route.roomId();
        String action = route.action();

        if ("GET".equals(method) && (action == null || "snapshot".equals(action))) {
            String userId = requireAuthenticatedUserId(authHeader, roomId, out, keepAlive);
            if (userId == null) return;

            GameEngine engine = roomManagerService.getEngine(roomId);
            if (engine == null) {
                GameMessage err = new GameMessage(
                        "ERROR", userId, roomId, 0,
                        "{\"error\":\"ROOM_NOT_FOUND\",\"message\":\"Không tìm thấy phòng chơi.\"}"
                );
                HttpResponseWriter.writeGameMessage(out, 404, err, keepAlive);
                return;
            }
            GameRoom room = engine.getRoom();
            boolean isMember = false;
            synchronized (room) {
                for (Player p : room.getPlayers()) {
                    if (userId.equals(p.getId())) {
                        isMember = true;
                        break;
                    }
                }
            }
            if (!isMember) {
                GameMessage err = new GameMessage(
                        "ERROR", userId, roomId, 0,
                        "{\"error\":\"FORBIDDEN_NOT_IN_ROOM\",\"message\":\"Bạn không phải thành viên của phòng chơi này.\"}"
                );
                HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(err), err, keepAlive);
                return;
            }
            GameMessage snapshot = wsController.buildSnapshotMessage(
                    engine,
                    roomManagerService.getHostUserId(roomId),
                    roomManagerService.getTurnDeadlineEpochMs(roomId),
                    roomManagerService.getRoomLogs(roomId),
                    roomManagerService.getTurnTimeoutSeconds(),
                    roomManagerService.getRoomTimeline(roomId)
            );
            HttpResponseWriter.writeGameMessage(out, 200, snapshot, keepAlive);
            return;
        }

        if ("POST".equals(method) && "join".equals(action)) {
            String userId = requireAuthenticatedUserId(authHeader, roomId, out, keepAlive);
            if (userId == null) return;

            Map<String, Object> body = parseJsonBody(request, out, keepAlive);
            if (body == null) return;
            String requestedName = SimpleJson.getString(body, "userName");
            String password = SimpleJson.getString(body, "password");
            String resolvedName = resolveDisplayName(userId, authHeader, requestedName);

            GameMessage res = roomController.joinRoom(roomId, userId, resolvedName, password);
            if ("ERROR".equals(res.getType())) {
                HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(res), res, keepAlive);
                return;
            }
            roomManagerService.appendRoomLog(roomId, resolvedName + " đã tham gia phòng.");
            stompBroker.broadcastToRoom(roomId, res);
            stompBroker.broadcastRoomSnapshot(roomId);
            HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
            return;
        }

        if ("POST".equals(method) && "settings".equals(action)) {
            String userId = requireAuthenticatedUserId(authHeader, roomId, out, keepAlive);
            if (userId == null) return;

            Map<String, Object> body = parseJsonBody(request, out, keepAlive);
            if (body == null) return;
            int botCount = SimpleJson.getInt(body, "botCount", 0);
            Map<String, Object> settingsMap = SimpleJson.getObject(body, "settings");
            RoomSettings newSettings = new RoomSettings();
            if (settingsMap != null) {
                Boolean endlessMode = SimpleJson.getBoolean(settingsMap, "endlessMode");
                if (endlessMode != null) newSettings.setEndlessMode(endlessMode);
                Boolean winTwoHotels = SimpleJson.getBoolean(settingsMap, "winTwoHotelMonopolies");
                if (winTwoHotels != null) newSettings.setWinTwoHotelMonopolies(winTwoHotels);
                Boolean winThreeRailroads = SimpleJson.getBoolean(settingsMap, "winThreeRailroads");
                if (winThreeRailroads != null) newSettings.setWinThreeRailroads(winThreeRailroads);
                Boolean winThreeColors = SimpleJson.getBoolean(settingsMap, "winThreeColorMonopolies");
                if (winThreeColors != null) newSettings.setWinThreeColorMonopolies(winThreeColors);
                Boolean winTurnLimit = SimpleJson.getBoolean(settingsMap, "winTurnLimit");
                if (winTurnLimit != null) newSettings.setWinTurnLimit(winTurnLimit);
                Integer maxTurns = SimpleJson.getInteger(settingsMap, "maxTurns");
                if (maxTurns != null) newSettings.setMaxTurns(maxTurns);
            }

            GameMessage res = roomController.updateRoomSettings(roomId, userId, botCount, newSettings);
            if ("ERROR".equals(res.getType())) {
                HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(res), res, keepAlive);
                return;
            }
            stompBroker.broadcastToRoom(roomId, res);
            stompBroker.broadcastRoomSnapshot(roomId);
            HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
            return;
        }

        if ("POST".equals(method) && "leave".equals(action)) {
            String userId = requireAuthenticatedUserId(authHeader, roomId, out, keepAlive);
            if (userId == null) return;

            String leavingName = resolvePlayerDisplayNameInRoom(roomId, userId, authHeader);
            GameMessage res = roomController.leaveRoom(roomId, userId);
            if ("ERROR".equals(res.getType())) {
                HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(res), res, keepAlive);
                return;
            }
            if ("ROOM_LEFT".equals(res.getType())) {
                roomManagerService.appendRoomLog(roomId, leavingName + " đã rời phòng.");
                stompBroker.broadcastToRoom(roomId, res);
                stompBroker.broadcastRoomSnapshot(roomId);
            } else if ("ROOM_DETACHED".equals(res.getType())) {
                roomManagerService.appendRoomLog(roomId, leavingName + " đã thoát ra sảnh (có thể quay lại).");
            } else if ("ROOM_DELETED".equals(res.getType())) {
                stompBroker.broadcastToRoom(roomId, res);
            }
            HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
            return;
        }

        if ("POST".equals(method) && "surrender".equals(action)) {
            String userId = requireAuthenticatedUserId(authHeader, roomId, out, keepAlive);
            if (userId == null) return;

            GameMessage res = WebSocketStompBroker.runWithDirectSnapshotSuppressed(
                    () -> roomController.surrenderRoom(roomId, userId)
            );
            if ("ERROR".equals(res.getType())) {
                HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(res), res, keepAlive);
                return;
            }
            HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
            return;
        }

        if ("POST".equals(method) && "start".equals(action)) {
            String hostUserId = requireAuthenticatedUserId(authHeader, roomId, out, keepAlive);
            if (hostUserId == null) return;

            GameMessage res = WebSocketStompBroker.runWithDirectSnapshotSuppressed(
                    () -> roomController.startGame(roomId, hostUserId)
            );
            if ("ERROR".equals(res.getType())) {
                HttpResponseWriter.writeGameMessage(out, HttpResponseWriter.mapErrorStatus(res), res, keepAlive);
                return;
            }
            ExecutorService pool = this.broadcastPool;
            if (pool != null && !pool.isShutdown() && running) {
                pool.execute(() -> {
                    if (running) {
                        stompBroker.broadcastToRoom(roomId, res);
                        stompBroker.broadcastRoomSnapshot(roomId);
                    }
                });
            } else {
                stompBroker.broadcastToRoom(roomId, res);
                stompBroker.broadcastRoomSnapshot(roomId);
            }
            HttpResponseWriter.writeGameMessage(out, 200, res, keepAlive);
            return;
        }

        GameMessage notFound = new GameMessage(
                "ERROR", null, roomId, 0,
                "{\"error\":\"NOT_FOUND\",\"message\":\"Không tìm thấy đường dẫn API.\"}"
        );
        HttpResponseWriter.writeGameMessage(out, 404, notFound, keepAlive);
    }

    private String requireAuthenticatedUserId(String authHeader,
                                              String roomId,
                                              OutputStream out,
                                              boolean keepAlive) throws IOException {
        if (authHeader == null || !jwtTokenProvider.validateToken(authHeader)) {
            GameMessage err = new GameMessage(
                    "ERROR", null, roomId, 0,
                    "{\"error\":\"UNAUTHORIZED\",\"message\":\"Token không hợp lệ hoặc đã hết hạn.\"}"
            );
            HttpResponseWriter.writeGameMessage(out, 401, err, keepAlive);
            return null;
        }
        String userId = jwtTokenProvider.extractUserId(authHeader);
        if (userId == null || userId.isBlank()) {
            GameMessage err = new GameMessage(
                    "ERROR", null, roomId, 0,
                    "{\"error\":\"UNAUTHORIZED\",\"message\":\"Token thiếu thông tin người dùng.\"}"
            );
            HttpResponseWriter.writeGameMessage(out, 401, err, keepAlive);
            return null;
        }
        String sid = jwtTokenProvider.extractSessionId(authHeader);
        SessionManager sessionManager = authController.getSessionManager();
        if (sessionManager != null && !sessionManager.isSessionValid(userId, sid)) {
            GameMessage err = new GameMessage(
                    "ERROR", userId, roomId, 0,
                    "{\"error\":\"SESSION_REVOKED\",\"message\":\"Phiên đăng nhập đã bị thu hồi hoặc đăng nhập ở thiết bị khác.\"}"
            );
            HttpResponseWriter.writeGameMessage(out, 401, err, keepAlive);
            return null;
        }
        return userId;
    }

    private Map<String, Object> buildActiveRoomDto(String userId) {
        GameRoom active = roomManagerService.findActiveRoomForUser(userId);
        if (active == null) {
            return null;
        }
        synchronized (active) {
            if (active.getStatus() == model.RoomStatus.FINISHED) {
                return null;
            }
            String playerStatus = null;
            for (Player p : active.getPlayers()) {
                if (userId.equals(p.getId())) {
                    playerStatus = p.getStatus().name();
                    break;
                }
            }
            if (playerStatus == null || "BANKRUPT".equals(playerStatus)) {
                return null;
            }
            Map<String, Object> dto = new java.util.LinkedHashMap<>();
            dto.put("roomId", active.getId());
            dto.put("roomName", active.getName());
            dto.put("status", active.getStatus().name());
            dto.put("playerStatus", playerStatus);
            return dto;
        }
    }

    private String resolveDisplayName(String userId, String authHeader, String preferredName) {
        if (preferredName != null && !preferredName.isBlank()) {
            return preferredName.trim();
        }
        Optional<UserAccount> account = userRepository.findById(userId);
        if (account.isPresent()) {
            String displayName = account.get().getDisplayName();
            if (displayName != null && !displayName.isBlank()) {
                return displayName;
            }
            return account.get().getUsername();
        }
        String jwtUsername = jwtTokenProvider.extractUsername(authHeader);
        return (jwtUsername != null && !jwtUsername.isBlank()) ? jwtUsername : userId;
    }

    private String resolvePlayerDisplayNameInRoom(String roomId, String userId, String authHeader) {
        GameRoom room = roomManagerService.getRoom(roomId);
        if (room != null && userId != null) {
            synchronized (room) {
                Player p = findPlayerInRoom(room, userId);
                if (p != null && p.getName() != null && !p.getName().isBlank()) {
                    return p.getName();
                }
            }
        }
        return resolveDisplayName(userId, authHeader, null);
    }

    private void recordFinishedMatchElo(GameRoom room) {
        if (room == null) {
            return;
        }
        String winnerIdStr = null;
        java.util.List<String> loserIds = new java.util.ArrayList<>();
        synchronized (room) {
            String explicitWinner = room.getWinnerId();
            if (explicitWinner != null && !explicitWinner.isBlank()) {
                winnerIdStr = explicitWinner;
                for (Player p : room.getPlayers()) {
                    if (!explicitWinner.equals(p.getId())) {
                        loserIds.add(p.getId());
                    }
                }
            } else {
                for (Player p : room.getPlayers()) {
                    if (p.getStatus() != model.PlayerStatus.BANKRUPT && winnerIdStr == null) {
                        winnerIdStr = p.getId();
                    } else {
                        loserIds.add(p.getId());
                    }
                }
            }
        }
        if (winnerIdStr == null || loserIds.isEmpty()) {
            return;
        }
        if (!userRepository.isDatabaseEnabled()) {
            Optional<UserAccount> winnerOpt = userRepository.findById(winnerIdStr);
            if (winnerOpt.isPresent()) {
                UserAccount winner = winnerOpt.get();
                int winnerElo = winner.getRatingPoints();
                int currentWinnerElo = winnerElo;
                for (String loserIdStr : loserIds) {
                    if (winnerIdStr.equals(loserIdStr)) {
                        continue;
                    }
                    Optional<UserAccount> loserOpt = userRepository.findById(loserIdStr);
                    if (loserOpt.isPresent()) {
                        UserAccount loser = loserOpt.get();
                        int loserElo = loser.getRatingPoints();
                        double expectedWin = EloDAO.expectedScore(winnerElo, loserElo);
                        double expectedLose = EloDAO.expectedScore(loserElo, winnerElo);
                        int winnerDelta = (int) Math.round(32 * (1.0 - expectedWin));
                        currentWinnerElo = Math.max(100, currentWinnerElo + winnerDelta);
                        int newLoserElo = Math.max(100, (int) Math.round(loserElo + 32 * (0.0 - expectedLose)));
                        loser.setRatingPoints(newLoserElo);
                        userRepository.save(loser);
                    }
                }
                winner.setRatingPoints(currentWinnerElo);
                userRepository.save(winner);
            }
            return;
        }
        try {
            int winnerId = Integer.parseInt(winnerIdStr);
            java.util.List<Integer> numericLosers = new java.util.ArrayList<>();
            for (String loserStr : loserIds) {
                try {
                    int loserId = Integer.parseInt(loserStr);
                    if (winnerId != loserId) {
                        numericLosers.add(loserId);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            if (!numericLosers.isEmpty()) {
                new EloDAO().recordMultiplayerMatch(winnerId, numericLosers);
            }
        } catch (Exception ignored) {
        }
        recordFullMatchToDatabase(room, winnerIdStr);
    }

    private void recordFullMatchToDatabase(GameRoom room, String winnerIdStr) {
        if (room == null || !Connector.isConfigured()) {
            return;
        }
        try {
            String roomId;
            String roomName;
            Integer hostUserId = parseNullableInt(roomManagerService.getHostUserId(room.getId()));
            int maxPlayers;
            int botCount = 0;
            boolean endlessMode = false;
            boolean hasPassword;
            String winConditionsJson;
            int totalTurns;
            int totalRounds;
            Integer winnerUserId = parseNullableInt(winnerIdStr);
            String winnerName = null;
            String winReason;
            String winReasonLabel;
            java.util.List<Player> snapshotPlayers;

            synchronized (room) {
                roomId = room.getId();
                roomName = room.getName();
                maxPlayers = room.getMaxPlayers();
                hasPassword = room.hasPassword();
                totalTurns = room.getTurnId();
                totalRounds = room.getCompletedRounds();
                winReason = room.getWinReason();
                winReasonLabel = room.getWinReasonLabel();
                RoomSettings s = room.getSettings();
                if (s != null) {
                    endlessMode = s.isEndlessMode();
                    Map<String, Object> conds = new java.util.LinkedHashMap<>();
                    conds.put("endlessMode", s.isEndlessMode());
                    conds.put("winTwoHotelMonopolies", s.isWinTwoHotelMonopolies());
                    conds.put("winThreeRailroads", s.isWinThreeRailroads());
                    conds.put("winThreeColorMonopolies", s.isWinThreeColorMonopolies());
                    conds.put("winTurnLimit", s.isWinTurnLimit());
                    conds.put("maxTurns", s.getMaxTurns());
                    winConditionsJson = SimpleJson.stringify(conds);
                } else {
                    winConditionsJson = null;
                }
                snapshotPlayers = new java.util.ArrayList<>(room.getPlayers());
                for (Player p : snapshotPlayers) {
                    if (p.isBot()) {
                        botCount++;
                    }
                    if (winnerIdStr != null && winnerIdStr.equals(p.getId())) {
                        winnerName = p.getName();
                    }
                }
            }

            snapshotPlayers.sort((a, b) -> {
                boolean aWin = winnerIdStr != null && winnerIdStr.equals(a.getId());
                boolean bWin = winnerIdStr != null && winnerIdStr.equals(b.getId());
                if (aWin != bWin) return aWin ? -1 : 1;
                boolean aBankrupt = a.getStatus() == model.PlayerStatus.BANKRUPT;
                boolean bBankrupt = b.getStatus() == model.PlayerStatus.BANKRUPT;
                if (aBankrupt != bBankrupt) return aBankrupt ? 1 : -1;
                return Integer.compare(b.getNetWorth(), a.getNetWorth());
            });

            java.util.List<MatchHistoryDAO.MatchParticipantInput> participants = new java.util.ArrayList<>();
            for (int i = 0; i < snapshotPlayers.size(); i++) {
                Player p = snapshotPlayers.get(i);
                Integer pUserId = p.isBot() ? null : parseNullableInt(p.getId());
                participants.add(new MatchHistoryDAO.MatchParticipantInput(
                        pUserId,
                        p.getName(),
                        p.isBot(),
                        p.getStatus() != null ? p.getStatus().name() : "ACTIVE",
                        p.getMoney(),
                        p.getNetWorth(),
                        p.getOwnedProperties() != null ? p.getOwnedProperties().size() : 0,
                        i + 1,
                        null,
                        null
                ));
            }

            new MatchHistoryDAO().recordFullMatch(
                    roomId, roomName, hostUserId, maxPlayers, botCount,
                    endlessMode, hasPassword, winConditionsJson,
                    totalTurns, totalRounds, winnerUserId, winnerName,
                    winReason, winReasonLabel, null, participants
            );
        } catch (Exception ignored) {
        }
    }

    private static Integer parseNullableInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String resolveRoomPlayerName(GameRoom room, String playerId) {
        if (playerId == null || playerId.isBlank()) {
            return "Hệ thống";
        }
        if (room != null) {
            synchronized (room) {
                Player p = findPlayerInRoom(room, playerId);
                if (p != null && p.getName() != null && !p.getName().isBlank()) {
                    return p.getName();
                }
            }
        }
        return playerId;
    }

    private static Player findPlayerInRoom(GameRoom room, String playerId) {
        if (room == null || playerId == null) {
            return null;
        }
        for (Player p : room.getPlayers()) {
            if (playerId.equals(p.getId())) {
                return p;
            }
        }
        return null;
    }

    private static int parseIntSafe(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private Map<String, Object> parseJsonBody(HttpRequestParser.HttpRequest request,
                                              OutputStream out,
                                              boolean keepAlive) throws IOException {
        String bodyStr = request.getBodyString();
        if (bodyStr == null || bodyStr.isBlank()) {
            return Map.of();
        }
        try {
            return SimpleJson.parseObject(bodyStr);
        } catch (IllegalArgumentException e) {
            GameMessage err = new GameMessage(
                    "ERROR", null, null, 0,
                    "{\"error\":\"INVALID_JSON\",\"message\":\"Request body không phải JSON hợp lệ.\"}"
            );
            HttpResponseWriter.writeGameMessage(out, 400, err, keepAlive);
            return null;
        }
    }

    private static RoomRoute parseRoomRoute(String path) {
        String prefix;
        if (path.startsWith("/api/v1/rooms/")) {
            prefix = "/api/v1/rooms/";
        } else if (path.startsWith("/api/rooms/")) {
            prefix = "/api/rooms/";
        } else {
            return null;
        }

        String rest = path.substring(prefix.length());
        if (rest.isEmpty()) {
            return null;
        }
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return new RoomRoute(rest, null);
        }
        String roomId = rest.substring(0, slash);
        String action = rest.substring(slash + 1);
        if (roomId.isEmpty() || action.isEmpty() || action.contains("/")) {
            return null;
        }
        return new RoomRoute(roomId, action);
    }

    private record RoomRoute(String roomId, String action) {
    }
}
