package server.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DAO lưu và truy vấn lịch sử trận đấu đầy đủ (bảng matches và match_participants).
 */
public class MatchHistoryDAO {

    public record MatchParticipantInput(
            Integer userId,
            String playerName,
            boolean isBot,
            String finalStatus,
            int finalMoney,
            int finalNetWorth,
            int propertiesCount,
            int placement,
            Integer eloBefore,
            Integer eloAfter
    ) {
    }

    public long recordFullMatch(
            String roomId,
            String roomName,
            Integer hostUserId,
            int maxPlayers,
            int botCount,
            boolean endlessMode,
            boolean hasPassword,
            String winConditionsJson,
            int totalTurns,
            int totalRounds,
            Integer winnerUserId,
            String winnerName,
            String winReason,
            String winReasonLabel,
            Timestamp startedAt,
            List<MatchParticipantInput> participants
    ) throws SQLException {
        String insertMatchSql = """
                INSERT INTO matches (
                    room_id, room_name, host_user_id, max_players, bot_count,
                    endless_mode, has_password, win_conditions_json,
                    total_turns, total_rounds, winner_user_id, winner_name,
                    win_reason, win_reason_label, started_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        String insertParticipantSql = """
                INSERT INTO match_participants (
                    match_id, user_id, player_name, is_bot, final_status,
                    final_money, final_net_worth, properties_count, placement,
                    elo_before, elo_after
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try (Connection conn = Connector.getConnection()) {
            conn.setAutoCommit(false);
            try {
                long matchId;
                try (PreparedStatement ps = conn.prepareStatement(insertMatchSql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, truncate(roomId, 64, ""));
                    ps.setString(2, truncate(roomName, 100, "Phòng Monopoly"));
                    setNullableInt(ps, 3, hostUserId);
                    ps.setInt(4, maxPlayers);
                    ps.setInt(5, Math.max(0, botCount));
                    ps.setBoolean(6, endlessMode);
                    ps.setBoolean(7, hasPassword);
                    if (winConditionsJson == null) {
                        ps.setNull(8, Types.VARCHAR);
                    } else {
                        ps.setString(8, winConditionsJson);
                    }
                    ps.setInt(9, Math.max(0, totalTurns));
                    ps.setInt(10, Math.max(0, totalRounds));
                    setNullableInt(ps, 11, winnerUserId);
                    if (winnerName == null) {
                        ps.setNull(12, Types.VARCHAR);
                    } else {
                        ps.setString(12, truncate(winnerName, 100, null));
                    }
                    if (winReason == null) {
                        ps.setNull(13, Types.VARCHAR);
                    } else {
                        ps.setString(13, truncate(winReason, 64, null));
                    }
                    if (winReasonLabel == null) {
                        ps.setNull(14, Types.VARCHAR);
                    } else {
                        ps.setString(14, truncate(winReasonLabel, 150, null));
                    }
                    if (startedAt == null) {
                        ps.setNull(15, Types.TIMESTAMP);
                    } else {
                        ps.setTimestamp(15, startedAt);
                    }
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) {
                            throw new SQLException("Failed to retrieve generated match id.");
                        }
                        matchId = keys.getLong(1);
                    }
                }

                if (participants != null && !participants.isEmpty()) {
                    try (PreparedStatement ps = conn.prepareStatement(insertParticipantSql)) {
                        for (MatchParticipantInput p : participants) {
                            ps.setLong(1, matchId);
                            setNullableInt(ps, 2, p.userId());
                            ps.setString(3, truncate(p.playerName(), 100, "Người chơi"));
                            ps.setBoolean(4, p.isBot());
                            ps.setString(5, truncate(p.finalStatus(), 24, "ACTIVE"));
                            ps.setInt(6, p.finalMoney());
                            ps.setInt(7, p.finalNetWorth());
                            ps.setInt(8, Math.max(0, p.propertiesCount()));
                            ps.setInt(9, Math.max(1, p.placement()));
                            setNullableInt(ps, 10, p.eloBefore());
                            setNullableInt(ps, 11, p.eloAfter());
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }

                conn.commit();
                return matchId;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<Map<String, Object>> getRecentMatchesForUser(int userId, int limit) throws SQLException {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        String selectMatchesSql = """
                SELECT m.id, m.room_id, m.room_name, m.host_user_id, m.max_players, m.bot_count,
                       m.endless_mode, m.has_password, m.win_conditions_json,
                       m.total_turns, m.total_rounds, m.winner_user_id, m.winner_name,
                       m.win_reason, m.win_reason_label, m.started_at, m.finished_at
                FROM matches m
                WHERE EXISTS (
                    SELECT 1 FROM match_participants mp
                    WHERE mp.match_id = m.id AND mp.user_id = ?
                )
                ORDER BY m.finished_at DESC, m.id DESC
                LIMIT ?
                """;

        List<Map<String, Object>> matches = new ArrayList<>();
        Map<Long, List<Map<String, Object>>> participantsByMatch = new LinkedHashMap<>();
        List<Long> matchIds = new ArrayList<>();

        try (Connection conn = Connector.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(selectMatchesSql)) {
                ps.setInt(1, userId);
                ps.setInt(2, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long matchId = rs.getLong("id");
                        matchIds.add(matchId);
                        List<Map<String, Object>> participantList = new ArrayList<>();
                        participantsByMatch.put(matchId, participantList);

                        Map<String, Object> matchMap = new LinkedHashMap<>();
                        matchMap.put("id", matchId);
                        matchMap.put("roomId", rs.getString("room_id"));
                        matchMap.put("roomName", rs.getString("room_name"));
                        matchMap.put("hostUserId", getNullableInt(rs, "host_user_id"));
                        matchMap.put("maxPlayers", rs.getInt("max_players"));
                        matchMap.put("botCount", rs.getInt("bot_count"));
                        matchMap.put("endlessMode", rs.getBoolean("endless_mode"));
                        matchMap.put("hasPassword", rs.getBoolean("has_password"));
                        matchMap.put("winConditionsJson", rs.getString("win_conditions_json"));
                        matchMap.put("totalTurns", rs.getInt("total_turns"));
                        matchMap.put("totalRounds", rs.getInt("total_rounds"));
                        matchMap.put("winnerUserId", getNullableInt(rs, "winner_user_id"));
                        matchMap.put("winnerName", rs.getString("winner_name"));
                        matchMap.put("winReason", rs.getString("win_reason"));
                        matchMap.put("winReasonLabel", rs.getString("win_reason_label"));
                        Timestamp startedAt = rs.getTimestamp("started_at");
                        Timestamp finishedAt = rs.getTimestamp("finished_at");
                        matchMap.put("startedAt", startedAt != null ? startedAt.toInstant().toString() : null);
                        matchMap.put("finishedAt", finishedAt != null ? finishedAt.toInstant().toString() : null);
                        matchMap.put("participants", participantList);
                        matches.add(matchMap);
                    }
                }
            }

            if (!matchIds.isEmpty()) {
                StringBuilder placeholders = new StringBuilder();
                for (int i = 0; i < matchIds.size(); i++) {
                    if (i > 0) {
                        placeholders.append(',');
                    }
                    placeholders.append('?');
                }
                String selectParticipantsSql = """
                        SELECT match_id, user_id, player_name, is_bot, final_status,
                               final_money, final_net_worth, properties_count, placement,
                               elo_before, elo_after
                        FROM match_participants
                        WHERE match_id IN (""" + placeholders + """
                        )
                        ORDER BY match_id ASC, placement ASC, id ASC
                        """;
                try (PreparedStatement ps = conn.prepareStatement(selectParticipantsSql)) {
                    for (int i = 0; i < matchIds.size(); i++) {
                        ps.setLong(i + 1, matchIds.get(i));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            long matchId = rs.getLong("match_id");
                            List<Map<String, Object>> list = participantsByMatch.get(matchId);
                            if (list == null) {
                                continue;
                            }
                            Map<String, Object> pMap = new LinkedHashMap<>();
                            pMap.put("userId", getNullableInt(rs, "user_id"));
                            pMap.put("playerName", rs.getString("player_name"));
                            pMap.put("isBot", rs.getBoolean("is_bot"));
                            pMap.put("finalStatus", rs.getString("final_status"));
                            pMap.put("finalMoney", rs.getInt("final_money"));
                            pMap.put("finalNetWorth", rs.getInt("final_net_worth"));
                            pMap.put("propertiesCount", rs.getInt("properties_count"));
                            pMap.put("placement", rs.getInt("placement"));
                            pMap.put("eloBefore", getNullableInt(rs, "elo_before"));
                            pMap.put("eloAfter", getNullableInt(rs, "elo_after"));
                            list.add(pMap);
                        }
                    }
                }
            }
        }

        return matches;
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? null : val;
    }

    private static String truncate(String val, int maxLen, String fallback) {
        if (val == null) {
            return fallback;
        }
        String trimmed = val.trim();
        if (trimmed.isEmpty()) {
            return fallback != null ? fallback : "";
        }
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }
}
