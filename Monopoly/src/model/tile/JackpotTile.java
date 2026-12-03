package model.tile;

import model.GameRoom;
import model.Player;

/**
 * Ô Quỹ Phúc Lợi / Độc Đắc (Jackpot) ở góc bàn cờ (#30).
 * Toàn bộ tiền thuế thu được trên bàn cờ sẽ cộng dồn vào quỹ của GameRoom.
 * Người chơi đáp vào ô này nhận toàn bộ quỹ hiện tại (tối thiểu $100,000),
 * sau đó quỹ tự khởi tạo lại mức sàn $100,000.
 */
public class JackpotTile extends Tile {
    private volatile int lastClaimedAmount;

    public JackpotTile(int index, String name) {
        super(index, name);
        this.lastClaimedAmount = 0;
    }

    public int getLastClaimedAmount() {
        return lastClaimedAmount;
    }

    @Override
    public void onLand(Player player, GameRoom room) {
        if (player == null || isFrozen()) {
            this.lastClaimedAmount = 0;
            return;
        }
        int reward = (room != null) ? room.claimJackpot() : GameRoom.BASE_JACKPOT_POOL;
        this.lastClaimedAmount = reward;
        player.addMoney(reward);
    }
}
