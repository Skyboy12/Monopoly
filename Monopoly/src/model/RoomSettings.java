package model;

/**
 * Cấu hình luật chơi và điều kiện thắng của một phòng chơi.
 */
public class RoomSettings {
    public static final int MIN_MAX_TURNS = 20;
    public static final int MAX_MAX_TURNS = 500;
    public static final int DEFAULT_MAX_TURNS = 80;

    private boolean endlessMode = false;
    private boolean winTwoHotelMonopolies = true;
    private boolean winThreeRailroads = true;
    private boolean winThreeColorMonopolies = true;
    private boolean winTurnLimit = true;
    private int maxTurns = DEFAULT_MAX_TURNS;

    public RoomSettings() {
    }

    public RoomSettings(RoomSettings other) {
        if (other == null) {
            return;
        }
        this.endlessMode = other.endlessMode;
        this.winTwoHotelMonopolies = other.winTwoHotelMonopolies;
        this.winThreeRailroads = other.winThreeRailroads;
        this.winThreeColorMonopolies = other.winThreeColorMonopolies;
        this.winTurnLimit = other.winTurnLimit;
        setMaxTurns(other.maxTurns);
    }

    public RoomSettings copy() {
        return new RoomSettings(this);
    }

    public boolean isEndlessMode() {
        return endlessMode;
    }

    public void setEndlessMode(boolean endlessMode) {
        this.endlessMode = endlessMode;
    }

    public boolean isWinTwoHotelMonopolies() {
        return winTwoHotelMonopolies;
    }

    public void setWinTwoHotelMonopolies(boolean winTwoHotelMonopolies) {
        this.winTwoHotelMonopolies = winTwoHotelMonopolies;
    }

    public boolean isWinThreeRailroads() {
        return winThreeRailroads;
    }

    public void setWinThreeRailroads(boolean winThreeRailroads) {
        this.winThreeRailroads = winThreeRailroads;
    }

    public boolean isWinThreeColorMonopolies() {
        return winThreeColorMonopolies;
    }

    public void setWinThreeColorMonopolies(boolean winThreeColorMonopolies) {
        this.winThreeColorMonopolies = winThreeColorMonopolies;
    }

    public boolean isWinTurnLimit() {
        return winTurnLimit;
    }

    public void setWinTurnLimit(boolean winTurnLimit) {
        this.winTurnLimit = winTurnLimit;
    }

    public int getMaxTurns() {
        return maxTurns;
    }

    public void setMaxTurns(int maxTurns) {
        this.maxTurns = Math.max(MIN_MAX_TURNS, Math.min(MAX_MAX_TURNS, maxTurns));
    }

    public boolean isTurnLimitEffective() {
        return !endlessMode && winTurnLimit;
    }
}
