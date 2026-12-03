package model;

import model.item.Inventory;
import model.tile.PropertyTile;
import model.tile.RailroadProperty;
import model.tile.StreetProperty;
import model.tile.UtilityProperty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Thực thể người chơi trong ván cờ.
 *
 * HƯỚNG DẪN TRIỂN KHAI (ĐÓNG GÓI - ENCAPSULATION):
 * Tất cả các trường dữ liệu (tiền, vị trí, tài sản) phải là private.
 * Tuyệt đối không cho phép bên ngoài gán trực tiếp: player.money = ...
 * Mọi biến động tài sản/trạng thái phải thông qua các method nghiệp vụ xác thực.
 */
public class Player {
    public static final int BAIL_AMOUNT = 50_000;
    public static final int GHOST_START_GRUDGE = 1;
    public static final int GHOST_GRUDGE_PER_TURN = 1;
    public static final int GHOST_NUDGE_COST = 2;
    public static final int GHOST_MAX_GRUDGE = 10;
    public static final int GHOST_REVIVAL_MIN_CASH = 400_000;
    public static final int MAX_CONSECUTIVE_AFK_TURNS = 10;

    private final String id;
    private final String name;
    private int money;
    private int position;
    private PlayerStatus status;
    private final List<PropertyTile> ownedProperties;
    private final Inventory inventory;
    private boolean isBot;
    private int turnsInJail;
    private int pendingDebt;
    private Player pendingCreditor;
    private boolean pendingDebtIsBail;

    // Ghost / Vengeance & AFK tracking
    private String nemesisId;
    private int grudgePoints;
    private PropertyTile.HauntEffect ghostCursePreference = PropertyTile.HauntEffect.RENT_HALVED;
    private String lastHauntedByGhostId;
    private int consecutiveAfkTurns;
    private Player pendingBankruptcyCreditor;
    private boolean insolvent;

    public Player(String id, String name, int initialMoney) {
        this.id = id;
        this.name = name;
        this.money = initialMoney;
        this.position = 0;
        this.status = PlayerStatus.ACTIVE;
        this.ownedProperties = new ArrayList<>();
        this.inventory = new Inventory(5);
        this.isBot = false;
        this.turnsInJail = 0;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public synchronized int getMoney() {
        return this.money;
    }

    public synchronized int getPosition() {
        return this.position;
    }

    public synchronized void setPosition(int position) {
        // Chuẩn hóa vị trí luôn nằm trong khoảng 0 - 39
        this.position = ((position % 40) + 40) % 40;
    }

    public synchronized PlayerStatus getStatus() {
        return this.status;
    }

    public synchronized void setStatus(PlayerStatus status) {
        this.status = status;
    }

    public synchronized boolean isBot() {
        return this.isBot;
    }

    public synchronized void setBot(boolean bot) {
        this.isBot = bot;
    }

    public synchronized int getTurnsInJail() {
        return this.turnsInJail;
    }

    public synchronized void setTurnsInJail(int turnsInJail) {
        this.turnsInJail = Math.max(0, turnsInJail);
    }

    public synchronized void addMoney(int amount) {
        if (amount > 0) {
            this.money += amount;
        }
    }

    public synchronized boolean deductMoney(int amount) {
        if (amount > 0 && this.money >= amount) {
            this.money -= amount;
            return true;
        }
        return false;
    }

    public boolean pay(int amount, Player receiver) {
        if (amount <= 0) {
            return false;
        }
        boolean paid = false;
        synchronized (this) {
            if (this.money >= amount) {
                this.money -= amount;
                paid = true;
            }
        }
        if (paid && receiver != null) {
            receiver.addMoney(amount);
        }
        return paid;
    }

    public synchronized void receivePropertyInternal(PropertyTile prop) {
        if (prop == null) {
            return;
        }
        if (!this.ownedProperties.contains(prop)) {
            this.ownedProperties.add(prop);
        }
        prop.setOwner(this);
    }

    public synchronized void buyProperty(PropertyTile property) {
        if (property == null) return;
        if (property.getOwner() == null && deductMoney(property.getPrice())) {
            this.ownedProperties.add(property);
            property.setOwner(this);
        }
    }

    public void transferProperty(PropertyTile property, Player newOwner) {
        if (property == null) {
            return;
        }
        synchronized (this) {
            if (!this.ownedProperties.contains(property)) {
                return;
            }
            this.ownedProperties.remove(property);
            if (newOwner == null) {
                property.setOwner(null); // Trả lại về ngân hàng
                return;
            }
        }
        if (newOwner == this) {
            receivePropertyInternal(property);
        } else {
            newOwner.receivePropertyInternal(property);
        }
    }

    public void declareBankruptcy(Player creditor) {
        evacuateAssetsAndSetStatus(creditor, PlayerStatus.BANKRUPT);
    }

    public void enterGhostMode(Player creditor) {
        evacuateAssetsAndSetStatus(creditor, PlayerStatus.GHOST);
    }

    private void evacuateAssetsAndSetStatus(Player creditor, PlayerStatus targetStatus) {
        List<PropertyTile> propsToTransfer;
        int remainingMoney;
        synchronized (this) {
            this.status = targetStatus;
            this.turnsInJail = 0;
            this.rentShieldActive = false;
            this.pendingDebt = 0;
            this.pendingCreditor = null;
            this.pendingDebtIsBail = false;
            this.insolvent = false;
            this.pendingBankruptcyCreditor = null;

            if (targetStatus == PlayerStatus.GHOST) {
                this.nemesisId = (creditor != null && creditor != this) ? creditor.getId() : null;
                this.grudgePoints = GHOST_START_GRUDGE;
                if (this.ghostCursePreference == null || this.ghostCursePreference == PropertyTile.HauntEffect.NONE) {
                    this.ghostCursePreference = PropertyTile.HauntEffect.RENT_HALVED;
                }
            } else {
                this.nemesisId = null;
                this.grudgePoints = 0;
            }

            propsToTransfer = new ArrayList<>(this.ownedProperties);
            this.ownedProperties.clear();
            remainingMoney = this.money;
            this.money = 0;

            if (creditor == null || creditor == this) {
                for (PropertyTile prop : propsToTransfer) {
                    prop.setMortgaged(false);
                    prop.clearHaunt();
                    if (prop instanceof StreetProperty) {
                        StreetProperty sp = (StreetProperty) prop;
                        sp.setHouseCount(0);
                        sp.setHasHotel(false);
                    } else if (prop instanceof RailroadProperty) {
                        ((RailroadProperty) prop).setUpgradeLevel(0);
                    }
                    prop.setOwner(null);
                }
            }
        }

        if (creditor != null && creditor != this) {
            for (PropertyTile prop : propsToTransfer) {
                creditor.receivePropertyInternal(prop);
            }
            if (remainingMoney > 0) {
                creditor.addMoney(remainingMoney);
            }
        }
    }

    public synchronized boolean isLiving() {
        return this.status == PlayerStatus.ACTIVE || this.status == PlayerStatus.IN_JAIL;
    }

    public synchronized boolean isGhost() {
        return this.status == PlayerStatus.GHOST;
    }

    public synchronized void moveGhost(int steps) {
        setPosition(this.position + steps);
    }

    public synchronized void reviveFromGhost(int cashAmount) {
        this.status = PlayerStatus.ACTIVE;
        if (cashAmount > 0) {
            this.money += cashAmount;
        }
        this.nemesisId = null;
        this.grudgePoints = 0;
        this.consecutiveAfkTurns = 0;
        this.turnsInJail = 0;
        this.insolvent = false;
        this.pendingBankruptcyCreditor = null;
        clearDebt();
    }

    public synchronized String getNemesisId() {
        return this.nemesisId;
    }

    public synchronized void setNemesisId(String nemesisId) {
        this.nemesisId = nemesisId;
    }

    public synchronized int getGrudgePoints() {
        return this.grudgePoints;
    }

    public synchronized void setGrudgePoints(int grudgePoints) {
        this.grudgePoints = Math.max(0, Math.min(GHOST_MAX_GRUDGE, grudgePoints));
    }

    public synchronized void addGrudgePoints(int amount) {
        if (amount > 0) {
            this.grudgePoints = Math.min(GHOST_MAX_GRUDGE, this.grudgePoints + amount);
        }
    }

    public synchronized boolean deductGrudgePoints(int amount) {
        if (amount > 0 && this.grudgePoints >= amount) {
            this.grudgePoints -= amount;
            return true;
        }
        return false;
    }

    public synchronized PropertyTile.HauntEffect getGhostCursePreference() {
        return this.ghostCursePreference == null
                ? PropertyTile.HauntEffect.RENT_HALVED
                : this.ghostCursePreference;
    }

    public synchronized void setGhostCursePreference(PropertyTile.HauntEffect effect) {
        if (effect == null || effect == PropertyTile.HauntEffect.NONE) {
            this.ghostCursePreference = PropertyTile.HauntEffect.RENT_HALVED;
        } else {
            this.ghostCursePreference = effect;
        }
    }

    public synchronized String getLastHauntedByGhostId() {
        return this.lastHauntedByGhostId;
    }

    public synchronized void setLastHauntedByGhostId(String lastHauntedByGhostId) {
        this.lastHauntedByGhostId = lastHauntedByGhostId;
    }

    public synchronized int getConsecutiveAfkTurns() {
        return this.consecutiveAfkTurns;
    }

    public synchronized void setConsecutiveAfkTurns(int consecutiveAfkTurns) {
        this.consecutiveAfkTurns = Math.max(0, consecutiveAfkTurns);
    }

    public synchronized void incrementConsecutiveAfkTurns() {
        this.consecutiveAfkTurns++;
    }

    public synchronized void resetConsecutiveAfkTurns() {
        this.consecutiveAfkTurns = 0;
    }

    public synchronized void registerInsolvent(Player creditor) {
        this.insolvent = true;
        this.pendingBankruptcyCreditor = creditor;
    }

    public synchronized boolean isInsolvent() {
        return this.insolvent;
    }

    public synchronized Player getPendingBankruptcyCreditor() {
        return this.pendingBankruptcyCreditor;
    }

    public synchronized void clearInsolvent() {
        this.insolvent = false;
        this.pendingBankruptcyCreditor = null;
    }

    public synchronized int getRailroadCount() {
        int count = 0;
        for (PropertyTile prop : ownedProperties) {
            if (prop instanceof RailroadProperty && !prop.isMortgaged()) {
                count++;
            }
        }
        return count;
    }

    public synchronized int getUtilityCount() {
        int count = 0;
        for (PropertyTile prop : ownedProperties) {
            if (prop instanceof UtilityProperty && !prop.isMortgaged()) {
                count++;
            }
        }
        return count;
    }

    public synchronized List<PropertyTile> getOwnedProperties() {
        return Collections.unmodifiableList(new ArrayList<>(this.ownedProperties));
    }

    private boolean rentShieldActive = false;

    public Inventory getInventory() {
        return this.inventory;
    }

    public synchronized boolean isRentShieldActive() {
        return rentShieldActive;
    }

    public synchronized void setRentShieldActive(boolean rentShieldActive) {
        this.rentShieldActive = rentShieldActive;
    }

    // --- CÁC HÀM TIỆN ÍCH HỖ TRỢ NGHIỆP VỤ DI CHUYỂN & VÀO TÙ ---

    public synchronized void move(int steps) {
        int oldPosition = this.position;
        setPosition(this.position + steps);

        // Chỉ thưởng $200 khi đi tiến (steps > 0), không ở tù và thực sự đi qua GO
        if (steps > 0 && this.status != PlayerStatus.IN_JAIL) {
            int totalPos = oldPosition + steps;
            int lapsPassed = totalPos / 40;
            if (this.position == 0 && lapsPassed > 0) {
                lapsPassed--;
            }
            if (lapsPassed > 0) {
                addMoney(200_000 * lapsPassed);
            }
        }
    }

    public synchronized void sendToJail(int jailPosition) {
        setPosition(jailPosition);
        this.status = PlayerStatus.IN_JAIL;
        this.turnsInJail = 0;
    }

    public synchronized boolean payBail() {
        if (this.status == PlayerStatus.IN_JAIL && deductMoney(BAIL_AMOUNT)) {
            this.status = PlayerStatus.ACTIVE;
            this.turnsInJail = 0;
            return true;
        }
        return false;
    }

    public synchronized void registerDebt(int amount, Player creditor, boolean isBail) {
        this.pendingDebt = Math.max(0, amount);
        this.pendingCreditor = creditor;
        this.pendingDebtIsBail = isBail;
    }

    public synchronized boolean hasPendingDebt() {
        return this.pendingDebt > 0;
    }

    public synchronized int getPendingDebt() {
        return this.pendingDebt;
    }

    public synchronized Player getPendingCreditor() {
        return this.pendingCreditor;
    }

    public synchronized boolean isPendingDebtIsBail() {
        return this.pendingDebtIsBail;
    }

    public synchronized void clearDebt() {
        this.pendingDebt = 0;
        this.pendingCreditor = null;
        this.pendingDebtIsBail = false;
    }

    public synchronized int getLiquidationValue() {
        int total = 0;
        for (PropertyTile p : this.ownedProperties) {
            int buildingValue = 0;
            if (p instanceof StreetProperty) {
                StreetProperty sp = (StreetProperty) p;
                int cost = sp.getBuildingCost();
                buildingValue = sp.isHasHotel() ? 5 * cost : sp.getHouseCount() * cost;
            } else if (p instanceof RailroadProperty) {
                RailroadProperty rr = (RailroadProperty) p;
                buildingValue = rr.getUpgradeLevel() * rr.getBuildingCost();
            }
            total += (p.getPrice() + buildingValue) / 2;
        }
        return total;
    }

    public synchronized int getNetWorth() {
        int total = this.money;
        for (PropertyTile p : this.ownedProperties) {
            int propVal = p.isMortgaged() ? (p.getPrice() / 2) : p.getPrice();
            int buildingValue = 0;
            if (p instanceof StreetProperty) {
                StreetProperty sp = (StreetProperty) p;
                int cost = sp.getBuildingCost();
                buildingValue = sp.isHasHotel() ? 5 * cost : sp.getHouseCount() * cost;
            } else if (p instanceof RailroadProperty) {
                RailroadProperty rr = (RailroadProperty) p;
                buildingValue = rr.getUpgradeLevel() * rr.getBuildingCost();
            }
            total += propVal + buildingValue;
        }
        return total;
    }
}