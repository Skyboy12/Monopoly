package model.tile;

import model.GameRoom;

/**
 * Ô đất thông thường trên bàn cờ.
 *
 * HƯỚNG DẪN TRIỂN KHAI:
 * Thuộc nhóm màu (colorGroup), có số nhà (houseCount) và cờ khách sạn (hasHotel).
 * Cài đặt calculateRent(): tính tiền thuê cơ bản nhân theo số lượng nhà hoặc khách sạn.
 */
public class StreetProperty extends PropertyTile {
    private final String colorGroup;
    private final int baseRent;
    private volatile int houseCount;
    private volatile boolean hasHotel;

    public StreetProperty(int index, String name, int price, String colorGroup, int baseRent) {
        super(index, name, price);
        this.colorGroup = colorGroup;
        this.baseRent = baseRent;
        this.houseCount = 0;
        this.hasHotel = false;
    }

    public String getColorGroup() {
        return this.colorGroup;
    }

    public int getHouseCount() {
        return this.houseCount;
    }

    public void setHouseCount(int houseCount) {
        this.houseCount = Math.max(0, houseCount);
    }

    public boolean isHasHotel() {
        return this.hasHotel;
    }

    public void setHasHotel(boolean hasHotel) {
        this.hasHotel = hasHotel;
    }

    public int getBaseRent() {
        return this.baseRent;
    }

    public int getBuildingCost() {
        if (this.colorGroup == null) {
            return 100_000;
        }
        switch (this.colorGroup.toUpperCase()) {
            case "BROWN":
            case "LIGHT_BLUE":
                return 50_000;
            case "PINK":
            case "ORANGE":
                return 100_000;
            case "RED":
            case "YELLOW":
                return 150_000;
            case "GREEN":
            case "DARK_BLUE":
                return 200_000;
            default:
                return 100_000;
        }
    }

    public int[] getRentTable() {
        return new int[]{
                this.baseRent,
                this.baseRent * 3,
                this.baseRent * 5,
                this.baseRent * 7,
                this.baseRent * 10
        };
    }

    public boolean canUpgrade() {
        return getOwner() != null && !isMortgaged() && !this.hasHotel;
    }

    public void upgradeBuilding() {
        if (!canUpgrade()) {
            return;
        }
        this.houseCount++;
        if (this.houseCount >= 4) {
            this.houseCount = 0;
            this.hasHotel = true;
        }
    }

    public int getBuyoutPrice() {
        int currentAssetValue = getPrice() + (this.houseCount * getBuildingCost());
        return currentAssetValue * 2;
    }

    public boolean canBeBoughtOutBy(model.Player buyer) {
        return buyer != null
                && hasOwner()
                && getOwner() != buyer
                && !this.hasHotel
                && !isFrozen();
    }

    private static int roundToThousand(int value) {
        return Math.max(1_000, ((value + 500) / 1_000) * 1_000);
    }

    @Override
    public int calculateRent(GameRoom room) {
        if (getOwner() == null || isMortgaged()) {
            return 0;
        }

        int rent;
        if (this.hasHotel) {
            rent = this.baseRent * 10;
        } else if (this.houseCount > 0) {
            rent = this.baseRent * (1 + this.houseCount * 2);
        } else {
            rent = this.baseRent;
        }

        boolean onRoomBoard = (room != null
                && room.getBoard() != null
                && room.getBoard().getTile(getIndex()) == this);

        if (onRoomBoard) {
            boolean monopoly = room.getBoard().hasColorMonopoly(getOwner(), this.colorGroup);
            if (monopoly) {
                if (!this.hasHotel && this.houseCount == 0) {
                    rent = rent * 2;
                } else {
                    rent = roundToThousand(Math.round(rent * 1.4f));
                }
            }
            if (getOwner().getUtilityCount() >= 2) {
                rent = roundToThousand(Math.round(rent * 1.15f));
            }
        }

        return rent;
    }
}