package model.item;

import model.GameRoom;
import model.Player;
import model.PlayerStatus;

/**
 * Gậy Đổi Vận (Fortune Swap):
 * Hoán đổi vị trí trên bàn cờ với một đối thủ đang hoạt động (ưu tiên đối thủ chỉ định
 * hoặc người chơi có tổng tài sản cao nhất trong các đối thủ đang tự do).
 * Sử dụng được cả trước khi gieo xúc xắc (AWAITING_ROLL) lẫn sau khi gieo (AWAITING_DECISION).
 */
public class FortuneSwapItem extends Item {

    public FortuneSwapItem() {
        super(
                "FORTUNE_SWAP",
                "Gậy Đổi Vận",
                "Hoán đổi vị trí trên bàn cờ với đối thủ đang hoạt động (dùng trước hoặc sau khi gieo xúc xắc).",
                ItemTriggerPhase.PRE_ROLL_OR_DECISION
        );
    }

    public Player resolveTargetOpponent(Player user, GameRoom room, ItemTargetContext context) {
        if (user == null || room == null) {
            return null;
        }
        if (context != null && context.getTargetPlayerId() != null && !context.getTargetPlayerId().isBlank()) {
            String targetId = context.getTargetPlayerId();
            for (Player p : room.getPlayers()) {
                if (p != user && p.getStatus() == PlayerStatus.ACTIVE && targetId.equals(p.getId())) {
                    return p;
                }
            }
            return null;
        }
        Player richest = null;
        int maxWealth = Integer.MIN_VALUE;
        for (Player p : room.getPlayers()) {
            if (p == user || p.getStatus() != PlayerStatus.ACTIVE) {
                continue;
            }
            int wealth = p.getNetWorth();
            if (wealth > maxWealth) {
                maxWealth = wealth;
                richest = p;
            }
        }
        return richest;
    }

    @Override
    public boolean canUse(Player user, GameRoom room, ItemTargetContext context) {
        if (user == null || room == null || user.getStatus() != PlayerStatus.ACTIVE) {
            return false;
        }
        return resolveTargetOpponent(user, room, context) != null;
    }

    @Override
    public boolean applyEffect(Player user, GameRoom room, ItemTargetContext context) {
        Player target = resolveTargetOpponent(user, room, context);
        if (target == null) {
            return false;
        }
        int userPos = user.getPosition();
        user.setPosition(target.getPosition());
        target.setPosition(userPos);
        return true;
    }
}
