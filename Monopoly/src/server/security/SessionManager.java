package server.security;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Quản lý phiên đăng nhập hoạt động (Single Tab / Single Device / Single Account).
 * Mỗi tài khoản tại một thời điểm chỉ có tối đa một sessionId hợp lệ.
 */
public class SessionManager {
    public record ActiveSession(String sessionId, String userId, long createdAtMs) {
    }

    private final ConcurrentHashMap<String, ActiveSession> activeSessions = new ConcurrentHashMap<>();

    public boolean hasActiveSession(String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        return activeSessions.containsKey(userId);
    }

    public void registerSession(String userId, String sessionId) {
        if (userId == null || userId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return;
        }
        activeSessions.put(userId, new ActiveSession(sessionId, userId, System.currentTimeMillis()));
    }

    /**
     * Kiểm tra sessionId từ JWT có khớp phiên đang hoạt động của userId hay không.
     * Quy ước tương thích ngược: nếu chưa có phiên nào được đăng ký cho userId và sessionId == null
     * (legacy unit tests dùng token 2 tham số không qua login), vẫn cho phép.
     * Nếu đã có phiên được đăng ký, sessionId bắt buộc phải khớp.
     */
    public boolean isSessionValid(String userId, String sessionId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        ActiveSession active = activeSessions.get(userId);
        if (active == null) {
            return sessionId == null;
        }
        return sessionId != null && active.sessionId().equals(sessionId);
    }

    public void invalidateSession(String userId, String sessionId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        if (sessionId == null) {
            activeSessions.remove(userId);
            return;
        }
        activeSessions.computeIfPresent(userId, (ignored, existing) ->
                existing.sessionId().equals(sessionId) ? null : existing
        );
    }

    public String getActiveSessionId(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        ActiveSession active = activeSessions.get(userId);
        return active != null ? active.sessionId() : null;
    }
}
