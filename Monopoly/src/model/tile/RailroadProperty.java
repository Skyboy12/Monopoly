package model.tile;

import model.GameRoom;

/**
 * Ô nhà ga / bến xe.
 * Hỗ trợ nâng cấp tối đa 3 cấp (chỉ được nâng 1 cấp mỗi lần chủ sở hữu quay lại ô ga).
 * Tiền thuê kết hợp giữa số lượng nhà ga sở hữu (1..4 ga) và cấp độ nâng cấp của nhà ga hiện tại.
 */
public class RailroadProperty extends PropertyTile {
    public static final int BASE_RENT = 25_000;
    public static final int UPGRADE_COST = 100_000;
    public static final int MAX_UPGRADE_LEVEL = 3;
    private static final int[] UPGRADE_MULTIPLIERS_PCT = {100, 160, 220, 300};

    private volatile int upgradeLevel;

    public RailroadProperty(int index, String name, int price) {
        super(index, name, price);
        this.upgradeLevel = 0;
    }

    public int getUpgradeLevel() {
        return this.upgradeLevel;
    }

    public void setUpgradeLevel(int upgradeLevel) {
        this.upgradeLevel = Math.max(0, Math.min(MAX_UPGRADE_LEVEL, upgradeLevel));
    }

    public int getBuildingCost() {
        return UPGRADE_COST;
    }

    public boolean canUpgrade() {
        return getOwner() != null && !isMortgaged() && this.upgradeLevel < MAX_UPGRADE_LEVEL;
    }

    public void upgradeStation() {
        if (!canUpgrade()) {
            return;
        }
        this.upgradeLevel++;
    }

    public static int rentForCount(int ownedCount) {
        if (ownedCount <= 0) {
            return 0;
        }
        int clamped = Math.min(ownedCount, 4);
        return BASE_RENT * (1 << (clamped - 1));
    }

    public static int rentForCountAndLevel(int ownedCount, int level) {
        int base = rentForCount(ownedCount);
        int clampedLevel = Math.max(0, Math.min(MAX_UPGRADE_LEVEL, level));
        return (base * UPGRADE_MULTIPLIERS_PCT[clampedLevel]) / 100;
    }

    public int[] getRentTable() {
        int lvl = this.upgradeLevel;
        return new int[]{
                rentForCountAndLevel(1, lvl),
                rentForCountAndLevel(2, lvl),
                rentForCountAndLevel(3, lvl),
                rentForCountAndLevel(4, lvl)
        };
    }

    @Override
    public int calculateRent(GameRoom room) {
        if (getOwner() == null || isMortgaged()) {
            return 0;
        }
        int ownedCount = getOwner().getRailroadCount();
        return rentForCountAndLevel(ownedCount, this.upgradeLevel);
    }
}