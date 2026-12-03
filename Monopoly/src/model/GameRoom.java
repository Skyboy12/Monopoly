package model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Aggregate Root quản lý trạng thái và vòng đời của ván chơi.
 *
 * HƯỚNG DẪN TRIỂN KHAI (AGGREGATE ROOT):
 * Quản lý danh sách người chơi, trạng thái phòng (WAITING, PLAYING, FINISHED).
 * Quản lý turnId và xoay vòng lượt chơi (nextTurn).
 * Mọi thao tác đổi lượt chỉ được điều phối từ GameRoom.
 */
public class GameRoom {
    public static final int BASE_JACKPOT_POOL = 100_000;
    public static final int DEFAULT_INITIAL_MONEY = 1_500_000;

    private final String id;
    private final String name;
    private final int maxPlayers;
    private String passwordHash;
    private RoomSettings settings;
    private RoomStatus status;
    private final List<Player> players;
    private final Board board;
    private int currentTurnPlayerIndex;
    private int turnId;
    private int completedRounds = 0;
    private final Set<String> actedPlayerIdsThisRound = new LinkedHashSet<>();
    private Dice lastDice;
    private Integer forcedDiceValue;
    private int rentMultiplier = 1;
    private int jackpotPool = BASE_JACKPOT_POOL;
    private String winnerId = "";
    private String winReason = "";
    private String winReasonLabel = "";
    private final model.event.GameEventManager eventManager;
    private volatile boolean engineManaged = false;

    public GameRoom(String id, String name, int maxPlayers) {
        this.id = id;
        this.name = name;
        this.maxPlayers = maxPlayers;
        this.passwordHash = null;
        this.settings = new RoomSettings();
        this.status = RoomStatus.WAITING;
        this.players = new ArrayList<>();
        this.board = new Board();
        this.currentTurnPlayerIndex = 0;
        this.turnId = 1;
        this.lastDice = null;
        this.eventManager = new model.event.GameEventManager();
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getMaxPlayers() {
        return maxPlayers;
    }

    public synchronized String getPasswordHash() {
        return passwordHash;
    }

    public synchronized void setPasswordHash(String passwordHash) {
        this.passwordHash = (passwordHash == null || passwordHash.isBlank()) ? null : passwordHash;
    }

    public synchronized boolean hasPassword() {
        return passwordHash != null && !passwordHash.isBlank();
    }

    public synchronized RoomSettings getSettings() {
        return settings;
    }

    public synchronized void setSettings(RoomSettings settings) {
        this.settings = (settings == null) ? new RoomSettings() : new RoomSettings(settings);
    }

    public synchronized int getCompletedRounds() {
        return completedRounds;
    }

    public synchronized RoomStatus getStatus() {
        return this.status;
    }

    public synchronized void setStatus(RoomStatus status) {
        this.status = status;
    }

    public synchronized Board getBoard() {
        return this.board;
    }

    public synchronized Integer getForcedDiceValue() {
        return forcedDiceValue;
    }

    public synchronized void setForcedDiceValue(Integer forcedDiceValue) {
        this.forcedDiceValue = forcedDiceValue;
    }

    public synchronized int getRentMultiplier() {
        return rentMultiplier;
    }

    public synchronized void setRentMultiplier(int rentMultiplier) {
        this.rentMultiplier = rentMultiplier;
    }

    public synchronized int getJackpotPool() {
        return jackpotPool;
    }

    public synchronized void addJackpot(int amount) {
        if (amount > 0) {
            this.jackpotPool += amount;
        }
    }

    public synchronized int claimJackpot() {
        int reward = Math.max(BASE_JACKPOT_POOL, this.jackpotPool);
        this.jackpotPool = BASE_JACKPOT_POOL;
        return reward;
    }

    public synchronized String getWinnerId() {
        return winnerId == null ? "" : winnerId;
    }

    public synchronized String getWinReason() {
        return winReason == null ? "" : winReason;
    }

    public synchronized String getWinReasonLabel() {
        return winReasonLabel == null ? "" : winReasonLabel;
    }

    public synchronized void setWinOutcome(String winnerId, String winReason, String winReasonLabel) {
        this.winnerId = winnerId == null ? "" : winnerId;
        this.winReason = winReason == null ? "" : winReason;
        this.winReasonLabel = winReasonLabel == null ? "" : winReasonLabel;
    }

    public model.event.GameEventManager getEventManager() {
        return eventManager;
    }

    public boolean isEngineManaged() {
        return engineManaged;
    }

    public void setEngineManaged(boolean engineManaged) {
        this.engineManaged = engineManaged;
    }

    public synchronized void reorderPlayers(List<Player> ordered) {
        if (ordered == null || ordered.isEmpty()) {
            return;
        }
        this.players.clear();
        this.players.addAll(ordered);
        this.currentTurnPlayerIndex = 0;
        this.actedPlayerIdsThisRound.clear();
    }

    public synchronized int getTurnId() {
        return this.turnId;
    }

    public synchronized Dice getLastDice() {
        return this.lastDice;
    }

    public synchronized void setLastDice(Dice lastDice) {
        this.lastDice = lastDice;
    }

    public synchronized boolean addPlayer(Player player) {
        if (player == null) {
            return false;
        }
        if (this.status == RoomStatus.WAITING && this.players.size() < this.maxPlayers) {
            // Tránh thêm trùng id người chơi
            for (Player p : this.players) {
                if (p.getId().equals(player.getId())) {
                    return false;
                }
            }
            return this.players.add(player);
        }
        return false;
    }

    public synchronized boolean removePlayer(String playerId) {
        if (playerId == null || this.players.isEmpty()) {
            return false;
        }
        return this.players.removeIf(p -> p.getId().equals(playerId));
    }

    public synchronized boolean replaceBots(int desiredBotCount, String roomId) {
        if (this.status != RoomStatus.WAITING) {
            return false;
        }
        this.players.removeIf(Player::isBot);
        int humanCount = this.players.size();
        int maxBots = Math.max(0, this.maxPlayers - humanCount);
        int clampedBotCount = Math.max(0, Math.min(maxBots, desiredBotCount));
        String effectiveRoomId = (roomId != null && !roomId.isBlank()) ? roomId : this.id;
        for (int i = 1; i <= clampedBotCount; i++) {
            Player bot = new Player("bot-" + effectiveRoomId + "-" + i, "Bot #" + i, DEFAULT_INITIAL_MONEY);
            bot.setBot(true);
            this.players.add(bot);
        }
        return true;
    }

    public synchronized Player getCurrentPlayer() {
        if (this.players.isEmpty()) {
            return null;
        }
        int index = ((this.currentTurnPlayerIndex % this.players.size()) + this.players.size()) % this.players.size();
        return this.players.get(index);
    }

    public synchronized void nextTurn() {
        if (this.players.isEmpty()) {
            return;
        }

        Player finishingPlayer = getCurrentPlayer();
        if (finishingPlayer != null && finishingPlayer.getStatus() != PlayerStatus.BANKRUPT) {
            this.actedPlayerIdsThisRound.add(finishingPlayer.getId());
        }

        boolean hasNonBankrupt = false;
        boolean allNonBankruptActed = true;
        for (Player p : this.players) {
            if (p.getStatus() != PlayerStatus.BANKRUPT) {
                hasNonBankrupt = true;
                if (!this.actedPlayerIdsThisRound.contains(p.getId())) {
                    allNonBankruptActed = false;
                    break;
                }
            }
        }
        if (hasNonBankrupt && allNonBankruptActed) {
            this.completedRounds++;
            this.actedPlayerIdsThisRound.clear();
        }

        // Tăng turnId
        this.turnId++;

        // Tìm người chơi tiếp theo còn hoạt động (ACTIVE hoặc IN_JAIL, bỏ qua BANKRUPT)
        int initialIndex = this.currentTurnPlayerIndex;
        int size = this.players.size();

        do {
            this.currentTurnPlayerIndex = (this.currentTurnPlayerIndex + 1) % size;
            Player nextPlayer = this.players.get(this.currentTurnPlayerIndex);
            if (nextPlayer.getStatus() != PlayerStatus.BANKRUPT) {
                break;
            }
        } while (this.currentTurnPlayerIndex != initialIndex);
    }

    public synchronized List<Player> getPlayers() {
        return Collections.unmodifiableList(this.players);
    }
}