package server.controller;

import engine.GameEngine;
import engine.GameEngine.ActionResult;
import model.GameRoom;
import model.Player;
import model.PlayerStatus;
import model.RoomSettings;
import model.RoomStatus;
import network.GameMessage;
import server.gateway.SimpleJson;
import server.security.PasswordEncoderUtil;
import server.service.RoomManagerService;

import java.util.List;
import java.util.UUID;

/**
 * Controller xử lý các REST API quản lý phòng chờ và sảnh game (Lobby Management).
 */
public class RoomRestController {
    private static final int DEFAULT_INITIAL_MONEY = 1_500_000;
    private final RoomManagerService roomManagerService;
    private final PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();

    public RoomRestController(RoomManagerService roomManagerService) {
        if (roomManagerService == null) {
            throw new IllegalArgumentException("RoomManagerService không được null.");
        }
        this.roomManagerService = roomManagerService;
    }

    /**
     * API 1: GET /api/v1/rooms - Lấy danh sách phòng chờ dưới dạng DTO JSON.
     */
    public GameMessage getRooms() {
        List<GameRoom> rooms = roomManagerService.getAllRooms();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < rooms.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(toRoomSummaryDtoJson(rooms.get(i)));
        }
        sb.append("]");
        return new GameMessage("ROOM_LIST", "SERVER", null, 0, sb.toString());
    }

    /**
     * API 2: POST /api/v1/rooms - Tạo phòng chơi mới và tự động thêm Host vào phòng.
     */
    public GameMessage createRoom(String roomName, int maxPlayers, String hostUserId) {
        return createRoom(roomName, maxPlayers, hostUserId, hostUserId);
    }

    /**
     * API 2 (Overload): Tạo phòng chơi mới với tên hiển thị của Host.
     */
    public GameMessage createRoom(String roomName, int maxPlayers, String hostUserId, String hostDisplayName) {
        return createRoom(roomName, maxPlayers, hostUserId, hostDisplayName, 0);
    }

    /**
     * API 2 (Overload): Tạo phòng chơi mới với tên hiển thị của Host và số lượng Bot.
     */
    public GameMessage createRoom(String roomName, int maxPlayers, String hostUserId, String hostDisplayName, int botCount) {
        return createRoom(roomName, maxPlayers, hostUserId, hostDisplayName, botCount, null);
    }

    /**
     * API 2 (Overload): Tạo phòng chơi mới với tên hiển thị của Host, số lượng Bot và mật khẩu tùy chọn.
     */
    public GameMessage createRoom(String roomName, int maxPlayers, String hostUserId, String hostDisplayName, int botCount, String password) {
        if (hostUserId == null || hostUserId.isBlank()) {
            return errorMessage(null, null, 0, "UNAUTHORIZED", "Thiếu thông tin người tạo phòng.");
        }
        String cleanRoomName = (roomName == null) ? "" : roomName.trim();
        if (cleanRoomName.isEmpty() || cleanRoomName.length() > 60) {
            return errorMessage(null, hostUserId, 0, "INVALID_ROOM_NAME", "Tên phòng phải có từ 1 đến 60 ký tự.");
        }
        if (maxPlayers < 2 || maxPlayers > 4) {
            return errorMessage(null, hostUserId, 0, "INVALID_MAX_PLAYERS", "Số người chơi tối đa phải từ 2 đến 4.");
        }

        GameRoom existingActive = roomManagerService.findActiveRoomForUser(hostUserId);
        if (existingActive != null) {
            return alreadyInAnotherRoomError(hostUserId, existingActive);
        }

        String roomId = "room-" + UUID.randomUUID().toString().substring(0, 8);
        GameRoom room = roomManagerService.createRoomWithHost(roomId, roomName.trim(), maxPlayers, hostUserId);
        if (password != null && !password.isBlank()) {
            room.setPasswordHash(passwordEncoder.encode(password));
        }

        String displayName = (hostDisplayName == null || hostDisplayName.isBlank())
                ? hostUserId
                : hostDisplayName.trim();
        Player hostPlayer = new Player(hostUserId, displayName, DEFAULT_INITIAL_MONEY);
        room.addPlayer(hostPlayer);

        int validBotCount = Math.max(0, Math.min(maxPlayers - 1, botCount));
        for (int i = 1; i <= validBotCount; i++) {
            Player bot = new Player("bot-" + roomId + "-" + i, "Bot #" + i, DEFAULT_INITIAL_MONEY);
            bot.setBot(true);
            room.addPlayer(bot);
        }

        return new GameMessage(
                "ROOM_CREATED",
                hostUserId,
                room.getId(),
                room.getTurnId(),
                toRoomSummaryDtoJson(room)
        );
    }

    /**
     * API 3: POST /api/v1/rooms/{roomId}/join - Tham gia vào phòng chơi.
     */
    public GameMessage joinRoom(String roomId, String userId, String userName) {
        return joinRoom(roomId, userId, userName, null);
    }

    /**
     * API 3 (Overload): Tham gia vào phòng chơi với mật khẩu tùy chọn.
     */
    public GameMessage joinRoom(String roomId, String userId, String userName, String password) {
        if (userId == null || userId.isBlank()) {
            return errorMessage(roomId, null, 0, "INVALID_USER", "userId không hợp lệ.");
        }
        GameRoom room = roomManagerService.getRoom(roomId);
        if (room == null) {
            return errorMessage(roomId, userId, 0, "ROOM_NOT_FOUND", "Không tìm thấy phòng chơi.");
        }

        GameRoom existingActive = roomManagerService.findActiveRoomForUser(userId);
        if (existingActive != null && !existingActive.getId().equals(roomId)) {
            return alreadyInAnotherRoomError(userId, existingActive);
        }

        synchronized (room) {
            Player existingMember = findPlayer(room, userId);
            if (existingMember != null) {
                if (room.getStatus() == RoomStatus.FINISHED) {
                    return errorMessage(roomId, userId, room.getTurnId(), "ROOM_NOT_WAITING", "Phòng đã kết thúc.");
                }
                if (existingMember.getStatus() == PlayerStatus.BANKRUPT) {
                    return errorMessage(roomId, userId, room.getTurnId(), "PLAYER_BANKRUPT", "Bạn đã phá sản hoặc đầu hàng trong phòng này.");
                }
                return new GameMessage(
                        "ROOM_JOINED",
                        userId,
                        room.getId(),
                        room.getTurnId(),
                        toRoomSummaryDtoJson(room)
                );
            }

            if (room.hasPassword()) {
                if (password == null || !passwordEncoder.matches(password, room.getPasswordHash())) {
                    return errorMessage(roomId, userId, room.getTurnId(), "INVALID_ROOM_PASSWORD", "Mật khẩu phòng không chính xác.");
                }
            }

            if (room.getStatus() != RoomStatus.WAITING) {
                return errorMessage(roomId, userId, room.getTurnId(), "ROOM_NOT_WAITING", "Phòng đã bắt đầu hoặc kết thúc.");
            }
            if (room.getPlayers().size() >= room.getMaxPlayers()) {
                return errorMessage(roomId, userId, room.getTurnId(), "ROOM_FULL", "Phòng đã đầy.");
            }

            String displayName = (userName == null || userName.isBlank()) ? userId : userName.trim();
            Player newPlayer = new Player(userId, displayName, DEFAULT_INITIAL_MONEY);
            boolean added = room.addPlayer(newPlayer);
            if (!added) {
                return errorMessage(roomId, userId, room.getTurnId(), "ALREADY_IN_ROOM", "Người chơi đã có trong phòng.");
            }

            if (roomManagerService.getHostUserId(roomId) == null) {
                roomManagerService.setHostUserId(roomId, userId);
            }

            return new GameMessage(
                    "ROOM_JOINED",
                    userId,
                    room.getId(),
                    room.getTurnId(),
                    toRoomSummaryDtoJson(room)
            );
        }
    }

    /**
     * API 4: POST /api/v1/rooms/{roomId}/leave - Rời khỏi phòng chơi (trong lúc PLAYING chỉ detach, không đầu hàng).
     */
    public GameMessage leaveRoom(String roomId, String userId) {
        GameRoom room = roomManagerService.getRoom(roomId);
        if (room == null) {
            return errorMessage(roomId, userId, 0, "ROOM_NOT_FOUND", "Không tìm thấy phòng chơi.");
        }

        synchronized (room) {
            Player member = findPlayer(room, userId);
            if (member == null) {
                return errorMessage(roomId, userId, room.getTurnId(), "PLAYER_NOT_IN_ROOM", "Người chơi không có trong phòng.");
            }

            RoomStatus status = room.getStatus();
            if (status == RoomStatus.PLAYING) {
                if (member.getStatus() == PlayerStatus.BANKRUPT) {
                    return new GameMessage(
                            "ROOM_LEFT",
                            userId,
                            room.getId(),
                            room.getTurnId(),
                            toRoomSummaryDtoJson(room)
                    );
                }
                roomManagerService.touchRoom(roomId);
                return new GameMessage(
                        "ROOM_DETACHED",
                        userId,
                        room.getId(),
                        room.getTurnId(),
                        toRoomSummaryDtoJson(room)
                );
            }

            if (status == RoomStatus.FINISHED) {
                return new GameMessage(
                        "ROOM_LEFT",
                        userId,
                        room.getId(),
                        room.getTurnId(),
                        toRoomSummaryDtoJson(room)
                );
            }

            boolean removed = room.removePlayer(userId);
            if (!removed) {
                return errorMessage(roomId, userId, room.getTurnId(), "PLAYER_NOT_IN_ROOM", "Người chơi không có trong phòng.");
            }
            roomManagerService.touchRoom(roomId);

            // Nếu phòng trống hoàn toàn -> xóa phòng khỏi bộ nhớ
            if (room.getPlayers().isEmpty()) {
                roomManagerService.deleteRoom(roomId);
                return new GameMessage("ROOM_DELETED", userId, roomId, 0, "{\"deleted\":true}");
            }

            // Nếu Host rời phòng -> nhượng quyền Host cho người kế tiếp
            String currentHost = roomManagerService.getHostUserId(roomId);
            if (userId != null && userId.equals(currentHost)) {
                String nextHost = room.getPlayers().get(0).getId();
                roomManagerService.setHostUserId(roomId, nextHost);
            }

            return new GameMessage(
                    "ROOM_LEFT",
                    userId,
                    room.getId(),
                    room.getTurnId(),
                    toRoomSummaryDtoJson(room)
            );
        }
    }

    /**
     * API 4b: POST /api/v1/rooms/{roomId}/surrender - Đầu hàng ván đấu đang diễn ra.
     */
    public GameMessage surrenderRoom(String roomId, String userId) {
        if (userId == null || userId.isBlank()) {
            return errorMessage(roomId, null, 0, "UNAUTHORIZED", "Thiếu thông tin người chơi.");
        }
        GameRoom room = roomManagerService.getRoom(roomId);
        GameEngine engine = roomManagerService.getEngine(roomId);
        if (room == null || engine == null) {
            return errorMessage(roomId, userId, 0, "ROOM_NOT_FOUND", "Không tìm thấy phòng chơi.");
        }

        synchronized (room) {
            if (room.getStatus() != RoomStatus.PLAYING) {
                return errorMessage(roomId, userId, room.getTurnId(), "ROOM_NOT_PLAYING", "Chỉ có thể đầu hàng khi ván đấu đang diễn ra.");
            }
        }

        ActionResult result = engine.surrenderPlayer(roomId, userId, "SURRENDER-" + UUID.randomUUID());
        if (!result.isSuccess()) {
            synchronized (room) {
                return errorMessage(roomId, userId, room.getTurnId(), result.getCode(), result.getMessage());
            }
        }

        roomManagerService.touchRoom(roomId);
        synchronized (room) {
            return new GameMessage(
                    "PLAYER_SURRENDERED",
                    userId,
                    room.getId(),
                    room.getTurnId(),
                    toRoomSummaryDtoJson(room)
            );
        }
    }

    /**
     * API 5: POST /api/v1/rooms/{roomId}/start - Bắt đầu ván đấu (Chỉ Host được gọi).
     */
    public GameMessage startGame(String roomId, String hostUserId) {
        GameRoom room = roomManagerService.getRoom(roomId);
        GameEngine engine = roomManagerService.getEngine(roomId);

        if (room == null || engine == null) {
            return errorMessage(roomId, hostUserId, 0, "ROOM_NOT_FOUND", "Không tìm thấy phòng chơi.");
        }

        synchronized (room) {
            String actualHost = roomManagerService.getHostUserId(roomId);
            // Nếu chưa gán host thì người đầu tiên trong danh sách là host
            if (actualHost == null && !room.getPlayers().isEmpty()) {
                actualHost = room.getPlayers().get(0).getId();
                roomManagerService.setHostUserId(roomId, actualHost);
            }

            if (hostUserId == null || !hostUserId.equals(actualHost)) {
                return errorMessage(roomId, hostUserId, room.getTurnId(),
                        "FORBIDDEN_NOT_HOST", "Chỉ chủ phòng mới có quyền bắt đầu ván đấu.");
            }
        }

        ActionResult result = engine.startGame(roomId, "START-" + UUID.randomUUID(), true);
        if (!result.isSuccess()) {
            synchronized (room) {
                return errorMessage(roomId, hostUserId, room.getTurnId(), result.getCode(), result.getMessage());
            }
        }

        synchronized (room) {
            return new GameMessage(
                    "GAME_STARTED",
                    hostUserId,
                    room.getId(),
                    room.getTurnId(),
                    toRoomSummaryDtoJson(room)
            );
        }
    }

    /**
     * API 5b: POST /api/v1/rooms/{roomId}/settings - Cập nhật thiết lập phòng trong lúc chờ (Chỉ Host).
     */
    public GameMessage updateRoomSettings(String roomId, String hostUserId, int botCount, RoomSettings newSettings) {
        if (hostUserId == null || hostUserId.isBlank()) {
            return errorMessage(roomId, null, 0, "UNAUTHORIZED", "Thiếu thông tin người chơi.");
        }
        GameRoom room = roomManagerService.getRoom(roomId);
        if (room == null) {
            return errorMessage(roomId, hostUserId, 0, "ROOM_NOT_FOUND", "Không tìm thấy phòng chơi.");
        }

        synchronized (room) {
            String actualHost = roomManagerService.getHostUserId(roomId);
            if (actualHost == null && !room.getPlayers().isEmpty()) {
                actualHost = room.getPlayers().get(0).getId();
                roomManagerService.setHostUserId(roomId, actualHost);
            }
            if (!hostUserId.equals(actualHost)) {
                return errorMessage(roomId, hostUserId, room.getTurnId(),
                        "FORBIDDEN_NOT_HOST", "Chỉ chủ phòng mới có quyền thay đổi thiết lập phòng.");
            }
            if (room.getStatus() != RoomStatus.WAITING) {
                return errorMessage(roomId, hostUserId, room.getTurnId(),
                        "ROOM_NOT_WAITING", "Chỉ có thể thay đổi thiết lập khi phòng đang ở trạng thái chờ.");
            }
            if (newSettings == null) {
                return errorMessage(roomId, hostUserId, room.getTurnId(),
                        "INVALID_SETTINGS", "Thiết lập phòng không hợp lệ.");
            }

            int humanCount = 0;
            for (Player p : room.getPlayers()) {
                if (!p.isBot()) {
                    humanCount++;
                }
            }
            int maxAllowedBots = Math.max(0, room.getMaxPlayers() - humanCount);
            int clampedBotCount = Math.max(0, Math.min(maxAllowedBots, botCount));
            room.replaceBots(clampedBotCount, roomId);
            room.setSettings(newSettings);
            roomManagerService.touchRoom(roomId);

            return new GameMessage(
                    "ROOM_SETTINGS_UPDATED",
                    hostUserId,
                    room.getId(),
                    room.getTurnId(),
                    toRoomSummaryDtoJson(room)
            );
        }
    }

    private String toRoomSummaryDtoJson(GameRoom room) {
        synchronized (room) {
            String hostId = roomManagerService.getHostUserId(room.getId());
            if (hostId == null && !room.getPlayers().isEmpty()) {
                hostId = room.getPlayers().get(0).getId();
            }
            String safeHostId = hostId == null ? "" : hostId;
            String hostName = safeHostId;
            int botCount = 0;
            for (Player player : room.getPlayers()) {
                if (player.getId().equals(safeHostId)) {
                    hostName = player.getName();
                }
                if (player.isBot()) {
                    botCount++;
                }
            }
            RoomSettings settings = room.getSettings();
            boolean endlessMode = settings != null && settings.isEndlessMode();
            return String.format(
                    "{\"roomId\":\"%s\",\"roomName\":\"%s\",\"status\":\"%s\",\"currentPlayers\":%d,\"maxPlayers\":%d,\"botCount\":%d,\"hasPassword\":%b,\"endlessMode\":%b,\"hostId\":\"%s\",\"hostName\":\"%s\",\"turnId\":%d}",
                    SimpleJson.escape(room.getId()),
                    SimpleJson.escape(room.getName()),
                    room.getStatus().name(),
                    room.getPlayers().size(),
                    room.getMaxPlayers(),
                    botCount,
                    room.hasPassword(),
                    endlessMode,
                    SimpleJson.escape(safeHostId),
                    SimpleJson.escape(hostName),
                    room.getTurnId()
            );
        }
    }

    private Player findPlayer(GameRoom room, String playerId) {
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

    private GameMessage alreadyInAnotherRoomError(String userId, GameRoom activeRoom) {
        String activeId = activeRoom.getId();
        String activeName = activeRoom.getName();
        String msg = String.format(
                "Bạn đang ở trong phòng \"%s\" (%s). Vui lòng quay lại phòng hoặc đầu hàng trước.",
                activeName, activeId
        );
        String payload = String.format(
                "{\"error\":\"ALREADY_IN_ANOTHER_ROOM\",\"activeRoomId\":\"%s\",\"activeRoomName\":\"%s\",\"message\":\"%s\"}",
                SimpleJson.escape(activeId),
                SimpleJson.escape(activeName),
                SimpleJson.escape(msg)
        );
        return new GameMessage("ERROR", userId, activeId, activeRoom.getTurnId(), payload);
    }

    private GameMessage errorMessage(String roomId, String senderId, int turnId, String code, String message) {
        String payload = String.format("{\"error\":\"%s\",\"message\":\"%s\"}", SimpleJson.escape(code), SimpleJson.escape(message));
        return new GameMessage("ERROR", senderId, roomId, turnId, payload);
    }
}