package model.tile;

import model.GameRoom;
import model.Player;

/**
 * Lớp trừu tượng cho các ô có thể sở hữu/mua bán/cầm cố (Street, Railroad, Utility).
 * Thể hiện tính Inheritance và Encapsulation.
 *
 * HƯỚNG DẪN TRIỂN KHAI:
 * Lưu giữ giá tiền, chủ sở hữu (owner) và trạng thái thế chấp (mortgaged).
 * Cài đặt onLand(): nếu ô đã có chủ khác và không thế chấp -> trừ tiền người chơi trả cho chủ đất.
 * calculateRent(): phương thức trừu tượng để từng loại con tự tính tiền thuê.
 */
public abstract class PropertyTile extends Tile {
    public enum HauntEffect {
        NONE,
        RENT_HALVED,
        NO_UPGRADE
    }

    private final int price;
    private volatile Player owner;
    private volatile boolean mortgaged;
    private volatile String hauntedByGhostId;
    private volatile HauntEffect hauntEffect = HauntEffect.NONE;
    private volatile int hauntTurnsRemaining = 0;

    public PropertyTile(int index, String name, int price) {
        super(index, name);
        this.price = price;
        this.owner = null;
        this.mortgaged = false;
    }

    public int getPrice() {
        return this.price;
    }

    public Player getOwner() {
        return this.owner;
    }

    public void setOwner(Player owner) {
        this.owner = owner;
    }

    public boolean isMortgaged() {
        return this.mortgaged;
    }

    public void setMortgaged(boolean mortgaged) {
        this.mortgaged = mortgaged;
    }

    public boolean hasOwner() {
        return this.owner != null;
    }

    public synchronized void haunt(String ghostId, HauntEffect effect, int turns) {
        if (ghostId == null || ghostId.isBlank() || effect == null || effect == HauntEffect.NONE || turns <= 0) {
            clearHaunt();
            return;
        }
        this.hauntedByGhostId = ghostId;
        this.hauntEffect = effect;
        this.hauntTurnsRemaining = turns;
    }

    public synchronized void tickHaunt() {
        if (this.hauntTurnsRemaining > 0) {
            this.hauntTurnsRemaining--;
            if (this.hauntTurnsRemaining <= 0) {
                clearHaunt();
            }
        }
    }

    public synchronized void clearHaunt() {
        this.hauntedByGhostId = null;
        this.hauntEffect = HauntEffect.NONE;
        this.hauntTurnsRemaining = 0;
    }

    public boolean isHaunted() {
        return this.hauntEffect != HauntEffect.NONE
                && this.hauntTurnsRemaining > 0
                && this.hauntedByGhostId != null;
    }

    public boolean isRentHalvedByHaunt() {
        return isHaunted() && this.hauntEffect == HauntEffect.RENT_HALVED;
    }

    public boolean isUpgradeBlockedByHaunt() {
        return isHaunted() && this.hauntEffect == HauntEffect.NO_UPGRADE;
    }

    public String getHauntedByGhostId() {
        return this.hauntedByGhostId;
    }

    public HauntEffect getHauntEffect() {
        return this.hauntEffect;
    }

    public int getHauntTurnsRemaining() {
        return this.hauntTurnsRemaining;
    }

    /**
     * Phương thức đa hình tính tiền thuê dựa theo từng loại tài sản cụ thể.
     */
    public abstract int calculateRent(GameRoom room);

    @Override
    public void onLand(Player player, GameRoom room) {
        if (player == null || player.isGhost()) {
            return;
        }

        // 1. Nếu chưa có chủ -> Game Engine sẽ xử lý mở phase quyết định mua hay không
        if (!hasOwner()) {
            return;
        }

        // 2. Nếu chủ sở hữu chính là người chơi hiện tại, đất đang thế chấp, hoặc ô đang đóng băng -> bỏ qua
        if (this.owner == player || this.mortgaged || isFrozen()) {
            return;
        }

        // 2b. Nếu người chơi có Khiên Hộ mệnh (hoặc đang sở hữu trong túi đồ ở pha ON_LAND) -> kích hoạt & miễn tiền thuê
        if (!player.isRentShieldActive() && player.getInventory() != null) {
            model.item.Item shield = player.getInventory().getItemById("RENT_SHIELD");
            if (shield != null && shield.canUse(player, room, null)) {
                if (shield.applyEffect(player, room, null)) {
                    player.getInventory().removeItem("RENT_SHIELD");
                }
            }
        }
        if (player.isRentShieldActive()) {
            player.setRentShieldActive(false);
            return;
        }

        // 3. Nếu đã có chủ khác -> tính tiền thuê đa hình (nhân hệ số sự kiện nếu có) và yêu cầu player trả tiền cho chủ đất
        int multiplier = (room != null) ? room.getRentMultiplier() : 1;
        int rent = calculateRent(room) * multiplier;
        if (isRentHalvedByHaunt()) {
            rent = rent / 2;
        }
        if (rent > 0) {
            boolean success = player.pay(rent, this.owner);
            if (!success) {
                if (player.getMoney() + player.getLiquidationValue() >= rent) {
                    player.registerDebt(rent, this.owner, false);
                } else if (room != null && room.isEngineManaged()) {
                    player.registerInsolvent(this.owner);
                } else {
                    // Người chơi không đủ tiền trả nợ -> Tuyên bố phá sản trước chủ nợ (owner)
                    player.declareBankruptcy(this.owner);
                }
            }
        }
    }
}