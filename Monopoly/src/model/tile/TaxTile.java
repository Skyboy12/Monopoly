package model.tile;

import model.GameRoom;
import model.Player;

/**
 * Ô đóng thuế linh hoạt (Income Tax, Luxury Tax).
 * Tính thuế lũy tiến dựa trên Tổng tài sản ròng (Net Worth) và quy mô bất động sản / công trình,
 * đồng thời tích lũy toàn bộ tiền thuế thu được vào Quỹ Độc Đắc (Jackpot) của bàn cờ.
 */
public class TaxTile extends Tile {
    public enum TaxType {
        INCOME_TAX,
        LUXURY_TAX
    }

    private final int baseTaxAmount;
    private final TaxType taxType;

    public TaxTile(int index, String name, int baseTaxAmount) {
        this(index, name, baseTaxAmount, index == 38 ? TaxType.LUXURY_TAX : TaxType.INCOME_TAX);
    }

    public TaxTile(int index, String name, int baseTaxAmount, TaxType taxType) {
        super(index, name);
        this.baseTaxAmount = baseTaxAmount;
        this.taxType = taxType == null ? TaxType.INCOME_TAX : taxType;
    }

    public int getTaxAmount() {
        return this.baseTaxAmount;
    }

    public TaxType getTaxType() {
        return this.taxType;
    }

    private static int roundToThousand(int amount) {
        return Math.max(1_000, ((amount + 500) / 1_000) * 1_000);
    }

    public int calculateTax(Player player, GameRoom room) {
        if (player == null) {
            return this.baseTaxAmount;
        }
        int netWorth = Math.max(0, player.getNetWorth());
        int propCount = player.getOwnedProperties().size();
        int upgradeUnits = 0;
        int hotelCount = 0;
        for (PropertyTile prop : player.getOwnedProperties()) {
            if (prop instanceof StreetProperty) {
                StreetProperty sp = (StreetProperty) prop;
                if (sp.isHasHotel()) {
                    hotelCount++;
                } else {
                    upgradeUnits += sp.getHouseCount();
                }
            } else if (prop instanceof RailroadProperty) {
                upgradeUnits += ((RailroadProperty) prop).getUpgradeLevel();
            }
        }

        int computed;
        if (this.taxType == TaxType.LUXURY_TAX) {
            computed = roundToThousand(Math.round(netWorth * 0.06f) + upgradeUnits * 25_000 + hotelCount * 75_000);
        } else {
            computed = roundToThousand(Math.round(netWorth * 0.10f) + propCount * 15_000);
        }
        return Math.max(this.baseTaxAmount, computed);
    }

    @Override
    public void onLand(Player player, GameRoom room) {
        if (player == null || isFrozen() || player.isGhost()) {
            return;
        }

        int dynamicTax = calculateTax(player, room);
        boolean success = player.deductMoney(dynamicTax);
        if (success) {
            if (room != null) {
                room.addJackpot(dynamicTax);
            }
        } else {
            if (player.getMoney() + player.getLiquidationValue() >= dynamicTax) {
                player.registerDebt(dynamicTax, null, false);
            } else if (room != null && room.isEngineManaged()) {
                player.registerInsolvent(null);
            } else {
                if (room != null && player.getMoney() > 0) {
                    room.addJackpot(player.getMoney());
                }
                player.declareBankruptcy(null);
            }
        }
    }
}