package test;

import engine.GameEngine;
import engine.GameEngine.ActionResult;
import engine.GameEngine.EngineEvent;
import engine.TurnPhase;
import engine.bot.BotController;
import model.Board;
import model.Dice;
import model.GameRoom;
import model.Player;
import model.PlayerStatus;
import model.RoomSettings;
import model.RoomStatus;
import model.event.ContinentalDriftEvent;
import model.event.EarthquakeEvent;
import model.event.FrozenTileEvent;
import model.event.GameEventManager;
import model.event.PropertyBoomEvent;
import model.event.RichTaxEvent;
import model.event.StimulusDayEvent;
import model.item.ArrestWarrantItem;
import model.item.DynamiteItem;
import model.item.FortuneSwapItem;
import model.item.HostileTakeoverItem;
import model.item.Inventory;
import model.item.Item;
import model.item.ItemTargetContext;
import model.item.MagicDiceItem;
import model.item.RentShieldItem;
import model.tile.FreeParkingTile;
import model.tile.GoTile;
import model.tile.GoToJailTile;
import model.tile.JackpotTile;
import model.tile.JailTile;
import model.tile.PropertyTile;
import model.tile.RailroadProperty;
import model.tile.StreetProperty;
import model.tile.TaxTile;
import model.tile.Tile;
import model.tile.UtilityProperty;
import server.controller.AuthRestController;
import server.controller.GameWebSocketController;
import server.controller.RoomRestController;
import server.database.MatchHistoryDAO;
import server.gateway.ApiGatewayServer;
import server.gateway.GatewayConfig;
import server.persistence.UserRepository;
import server.security.CloudflareOriginFilter;
import server.security.JwtTokenProvider;
import server.security.PasswordEncoderUtil;
import server.service.RoomManagerService;
import server.service.TurnTimerService;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Pure-JDK Full System Verification Runner (Suites A - D).
 * Zero external JAR dependencies.
 */
public class FullSystemTestRunner {

    private static final String TEST_JWT_SECRET = "TestSuiteJwtSecretKey2026PtitOopProjectLongEnough";
    private static final String PROD_ORIGIN_SECRET = "test-prod-secret-key";

    private final List<String> failures = new ArrayList<>();
    private final Map<String, int[]> suiteCounts = new LinkedHashMap<>();

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    public static void main(String[] args) {
        System.setProperty("monopoly.botStepDelayMs", "0");
        FullSystemTestRunner runner = new FullSystemTestRunner();
        runner.runAll();
    }

    private void runAll() {
        System.out.println("==================================================================");
        System.out.println("  MONOPOLY FULL SYSTEM TEST RUNNER (PURE JDK - SUITES A..I)");
        System.out.println("==================================================================");

        // Suite A — Core Domain OOP & Engine
        runTest("Suite A", "Player encapsulation, money, jail, bail & bankruptcy",
                this::testPlayerEncapsulationMoneyJailBankruptcy);
        runTest("Suite A", "Board 40 tiles & Tile.onLand polymorphism",
                this::testBoardAndTilePolymorphism);
        runTest("Suite A", "StreetProperty, RailroadProperty, UtilityProperty & PropertyTile rent",
                this::testPropertyRentAndModifiers);
        runTest("Suite A", "Inventory capacity/immutability & all 6 Item effects",
                this::testInventoryAndItemEffects);
        runTest("Suite A", "GameEventManager instant & timed events",
                this::testGameEventManager);
        runTest("Suite A", "GameEngine authoritative validation & anti-cheat",
                this::testGameEngineValidationAndAntiCheat);
        runTest("Suite A", "GameEngine multi-thread concurrency safety",
                this::testGameEngineConcurrency);
        runTest("Suite A", "BotController & TurnTimerService timeout/takeover",
                this::testBotControllerAndTurnTimerService);

        // Suite B — Cloudflare Dev/Prod Origin Protection via Live API Gateway
        runTest("Suite B", "DEV mode bypasses X-Origin-Verify for HTTP and WebSocket /ws",
                this::testCloudflareDevModeOriginBypass);
        runTest("Suite B", "PROD mode enforces X-Origin-Verify for HTTP and WebSocket /ws",
                this::testCloudflareProdModeOriginShield);

        // Suite C — Full REST API & Security Hardening over Real TCP HTTP
        runTest("Suite C", "HTTP health, CORS OPTIONS, 405 method whitelist, 413 >100KB, 404 unknown path",
                this::testRestSecurityHardening);
        runTest("Suite C", "Auth register/login/me lifecycle, UTF-8 Vietnamese, duplicate/weak/unauthorized",
                this::testRestAuthLifecycle);
        runTest("Suite C", "Room create/list/snapshot/join/non-host start 422/host start 200/leave",
                this::testRestRoomLifecycle);

        // Suite D — Real WebSocket (RFC 6455) + STOMP 1.2 Multiplayer & Anti-Cheat
        runTest("Suite D", "Unauthorized STOMP CONNECT rejected with STOMP ERROR",
                this::testStompUnauthorizedConnect);
        runTest("Suite D", "Real WS + STOMP 1.2 multiplayer, anti-cheat, roll, buy & end-turn sync",
                this::testStompMultiplayerAndAntiCheat);
        runTest("Suite D", "Snapshot timer/logs sync, ROOM_JOINED/ROOM_LEFT & Timeout/Bot broadcasts",
                this::testStompRoomLeaveTimeoutAndBotBroadcasts);

        // Suite E — Regression Suite (GO/Bankruptcy, Jail, Bot Concurrency, Upgrade, Leave, WS Heartbeat/Reconnect/Auth, Prod JWT)
        runTest("Suite E", "Direct GO landing (35+5->0) awards $200 & negative steps award $0",
                this::testSuiteE_GoLandingAndNegativeSteps);
        runTest("Suite E", "declareBankruptcy(null) resets houses/hotel/mortgaged & getOwnedProperties unmodifiable",
                this::testSuiteE_BankruptcyNullResetAndUnmodifiableOwnedProps);
        runTest("Suite E", "Jail roll/skip 3 turns auto-bail/bankruptcy, Bot in Jail & payBail reclaims TIMEOUT",
                this::testSuiteE_JailMechanicsAndPayBailReclaim);
        runTest("Suite E", "Concurrent BotController.processBotTurn + human actions/snapshot zero deadlock",
                this::testSuiteE_ConcurrentBotAndHumanNoDeadlock);
        runTest("Suite E", "StreetProperty upgrade via STOMP /upgrade-property -> PROPERTY_UPGRADED + houseCount",
                this::testSuiteE_StompUpgradeProperty);
        runTest("Suite E", "Mid-game POST /leave detaches without surrendering, POST /surrender finishes 2-player match",
                this::testSuiteE_MidGameLeaveSurrenderAndFinish);
        runTest("Suite E", "STOMP heartbeat negotiation, WS reconnect snapshot, non-member subscribe ERROR & PROD JWT_SECRET",
                this::testSuiteE_StompHeartbeatReconnectAuthAndProdJwt);
        runTest("Suite E", "Timeout during AWAITING_DECISION (doubles/unowned), actionPhase & ensureBotTurnResolved",
                this::testSuiteE_TimeoutInAwaitingDecisionAndEnsureBotResolved);
        runTest("Suite E", "Dedicated player.isBot() auto-plays without 30s wait or BOT_ALREADY_ACTIVE",
                this::testSuiteE_DedicatedBotAutoPlaysWithoutWaiting30s);
        runTest("Suite E", "Timeline monotonic id/ts, TIMELINE_APPENDED, Asia/Ho_Chi_Minh logs, rentTable & Bot newPosition",
                this::testSuiteE_TimelineRentTableAndBotPositionSync);
        runTest("Suite E", "Auto RENT_SHIELD -> ITEM_USED auto=true STOMP broadcast + exactly one log line",
                this::testSuiteE_AutoRentShieldStompAndSingleLog);

        // Suite F — Debt Settlement, Upgrade Rules, Pre-Roll Items, Bot Pacing & Broadcasts
        runTest("Suite F", "Rent debt -> DEBT_PENDING -> sellProperty -> DEBT_SETTLED & oversell INVALID_PHASE",
                this::testSuiteF_RentDebtSellAndOversellRejected);
        runTest("Suite F", "Auto-bankruptcy when money + liquidationValue < debt",
                this::testSuiteF_AutoBankruptcyWhenInsufficientLiquidation);
        runTest("Suite F", "Tax debt (TaxTile) & jail bail debt (JailTile 3rd turn)",
                this::testSuiteF_TaxAndJailBailDebt);
        runTest("Suite F", "Upgrade rules: NOT_ON_TILE, up to 3 houses immediately, HOTEL_REQUIRES_REVISIT, bonus roll & swap block",
                this::testSuiteF_UpgradeRulesAndSwapBlock);
        runTest("Suite F", "Pre-roll items succeed at AWAITING_ROLL & double MAGIC_DICE rejected",
                this::testSuiteF_PreRollItemsAndDoubleMagicDiceRejected);
        runTest("Suite F", "STOMP /sell-property -> PROPERTY_SOLD & new snapshot fields",
                this::testSuiteF_StompSellPropertyAndSnapshotFields);
        runTest("Suite F", "RENT_PAID & TAX_PAID STOMP broadcasts",
                this::testSuiteF_RentPaidAndTaxPaidStompBroadcasts);
        runTest("Suite F", "Bot pacing: monopoly.botStepDelayMs=300 takes >= 600ms",
                this::testSuiteF_BotPacingDelay);
        runTest("Suite F", "No ABBA deadlock under concurrent snapshot + turn #16 event + actions",
                this::testSuiteF_NoAbbaDeadlockSnapshotAndTurn16);
        runTest("Suite F", "STOMP /sell-property building refund (2 houses) & single log line",
                this::testSuiteF_SellPropertyBuildingRefundAndSingleLog);
        runTest("Suite F", "CARD_DRAWN description & PROPERTY_BOUGHT tileIndex",
                this::testSuiteF_CardDrawnDescriptionAndPropertyBoughtTileIndex);

        // Suite G — FortuneSwap Pre-Roll, Dynamite Enemy-Only, Railroad Revisit Upgrade, Buyout, Jackpot/Tax/Rent & Win Conditions
        runTest("Suite G", "FORTUNE_SWAP works pre-roll when user is richest & DYNAMITE rejects own property",
                this::testSuiteG_FortuneSwapPreRollAndDynamiteEnemyOnly);
        runTest("Suite G", "Railroad revisit upgrade (1 level per revisit, max 3) & station rent scaling",
                this::testSuiteG_RailroadRevisitUpgradeAndRent);
        runTest("Suite G", "Property Buyout (200% street+houses, hotel/railroad immune) & STOMP /buyout-property",
                this::testSuiteG_PropertyBuyoutAndStompBroadcast);
        runTest("Suite G", "Multi-factor Street/Utility rent, dynamic Tax -> #30 JackpotTile & single Jail corner",
                this::testSuiteG_MultiFactorRentDynamicTaxAndJackpotCorner);
        runTest("Suite G", "All 4 new Win Conditions: 2 Hotel Monopolies, 3 Railroads, 3 Color Monopolies, Turn 80 NetWorth",
                this::testSuiteG_AllFourVictoryConditions);

        // Suite H — Vengeance/Ghost Mode, Opening Order Roll, Chronological Logs, Leave/Surrender, Single-Session & AFK
        runTest("Suite H", "Ghost Mode: bankruptcy->GHOST, haunt -50% rent & NO_UPGRADE 2 turns, grudge, nudge±1/bounds, revival & win ignore GHOST",
                this::testSuiteH_GhostModeFullLifecycle);
        runTest("Suite H", "Opening Order Roll: double +10, earlier tie-break, 30s timeout 3x best -10 & auto-roll tie-breaker round",
                this::testSuiteH_OpeningOrderRollAndTieBreaker);
        runTest("Suite H", "Chronological log order: DICE_ROLLED strictly before RENT_PAID, TAX_PAID, CARD_DRAWN & TILE_HAUNTED",
                this::testSuiteH_ChronologicalLogOrdering);
        runTest("Suite H", "1 Active Room Limit (422), PLAYING leave->ROOM_DETACHED, /rooms/active & /surrender->BANKRUPT",
                this::testSuiteH_LeaveDetachActiveRoomAndSurrender);
        runTest("Suite H", "Single-Session: 428 SESSION_CONFLICT, forceLogin revokes old token/WS, /auth/takeover & /auth/logout",
                this::testSuiteH_SingleSessionConflictTakeoverAndLogout);
        runTest("Suite H", "AFK 10 consecutive turns -> AFK_SURRENDER, bonus roll exemption & manual action resets AFK to 0",
                this::testSuiteH_Afk10TurnsAndBonusRollExemption);

        // Suite I — Room Password, In-Room Settings, Win Conditions, Endless Vote-to-End & MatchHistoryDAO
        runTest("Suite I", "Room password: hasPassword=true, wrong/missing -> 422 INVALID_ROOM_PASSWORD, right -> 200",
                this::testSuiteI_RoomPasswordCreateAndJoin);
        runTest("Suite I", "In-room settings: non-host 422, host updates bots/win conditions/endlessMode, PLAYING rejected",
                this::testSuiteI_InRoomSettingsRestAndPlayingReject);
        runTest("Suite I", "Win conditions respected: disabled THREE_RAILROADS & endlessMode skips turn 80",
                this::testSuiteI_WinConditionsAndEndlessTurnLimit);
        runTest("Suite I", "Endless Vote-to-End: 2-human fail/cooldown 3 rounds/pass & 1-human+bot instant pass",
                this::testSuiteI_EndlessVoteToEndLifecycle);
        runTest("Suite I", "MatchHistoryDAO & schema.sql compile and schema verification",
                this::testSuiteI_MatchHistoryDaoAndSchema);

        printSummaryAndExit();
    }

    private void runTest(String suite, String name, ThrowingRunnable test) {
        int[] counts = suiteCounts.computeIfAbsent(suite, k -> new int[2]);
        try {
            test.run();
            counts[0]++;
            System.out.printf("[PASS] [%s] %s%n", suite, name);
        } catch (Throwable t) {
            counts[1]++;
            String msg = String.format("[%s] %s -> %s: %s",
                    suite, name, t.getClass().getSimpleName(), t.getMessage());
            failures.add(msg);
            System.out.printf("[FAIL] %s%n", msg);
            t.printStackTrace(System.out);
        }
    }

    private void printSummaryAndExit() {
        System.out.println("------------------------------------------------------------------");
        int totalPass = 0;
        int totalFail = 0;
        for (Map.Entry<String, int[]> e : suiteCounts.entrySet()) {
            int p = e.getValue()[0];
            int f = e.getValue()[1];
            totalPass += p;
            totalFail += f;
            System.out.printf("  %-10s : %d passed, %d failed (total %d)%n", e.getKey(), p, f, p + f);
        }
        System.out.printf("  TOTAL      : %d passed, %d failed (total %d)%n",
                totalPass, totalFail, totalPass + totalFail);
        System.out.println("==================================================================");
        if (totalFail > 0) {
            System.err.println("FAILURES:");
            for (String f : failures) {
                System.err.println("  - " + f);
            }
            System.exit(1);
        }
    }

    // =========================================================================
    // SUITE A: CORE DOMAIN OOP & ENGINE
    // =========================================================================

    private void testPlayerEncapsulationMoneyJailBankruptcy() {
        Player p1 = new Player("u1", "Người chơi 1", 1_500_000);
        Player p2 = new Player("u2", "Người chơi 2", 1_000_000);

        assertEquals(0, p1.getPosition(), "Initial position");
        assertEquals(1_500_000, p1.getMoney(), "Initial money");
        assertEquals(PlayerStatus.ACTIVE, p1.getStatus(), "Initial status");
        assertEquals(5, p1.getInventory().getMaxCapacity(), "Default inventory capacity");

        p1.setPosition(-1);
        assertEquals(39, p1.getPosition(), "Negative position wraps to 39");
        p1.setPosition(43);
        assertEquals(3, p1.getPosition(), "Position >= 40 wraps modulo 40");

        p1.addMoney(-100_000);
        assertEquals(1_500_000, p1.getMoney(), "Negative addMoney ignored");
        p1.addMoney(250_000);
        assertEquals(1_750_000, p1.getMoney(), "Positive addMoney applied");

        assertFalse(p1.deductMoney(0), "Zero deduct returns false");
        assertFalse(p1.deductMoney(5_000_000), "Insufficient deduct returns false");
        assertEquals(1_750_000, p1.getMoney(), "Money unchanged on failed deduct");
        assertTrue(p1.deductMoney(250_000), "Valid deduct returns true");
        assertEquals(1_500_000, p1.getMoney(), "Money reduced after deduct");

        assertFalse(p1.pay(2_000_000, p2), "Insufficient pay fails");
        assertEquals(1_000_000, p2.getMoney(), "Receiver unchanged on failed pay");
        assertTrue(p1.pay(300_000, p2), "Valid pay succeeds");
        assertEquals(1_200_000, p1.getMoney(), "Payer balance after pay");
        assertEquals(1_300_000, p2.getMoney(), "Receiver balance after pay");

        // Move across GO while ACTIVE grants +$200,000
        p1.setPosition(35);
        p1.move(7);
        assertEquals(2, p1.getPosition(), "Position after move across GO");
        assertEquals(1_400_000, p1.getMoney(), "Passed GO bonus +$200,000");

        // Jail & bail
        p1.sendToJail(10);
        assertEquals(10, p1.getPosition(), "Jail position");
        assertEquals(PlayerStatus.IN_JAIL, p1.getStatus(), "Status IN_JAIL");
        p1.setPosition(38);
        p1.move(4); // Crossing GO while IN_JAIL must NOT award $200,000
        assertEquals(1_400_000, p1.getMoney(), "No GO bonus while IN_JAIL");

        assertTrue(p1.payBail(), "Pay bail $50,000 succeeds");
        assertEquals(PlayerStatus.ACTIVE, p1.getStatus(), "Active after bail");
        assertEquals(1_350_000, p1.getMoney(), "Money after $50,000 bail");
        assertFalse(p1.payBail(), "Pay bail when ACTIVE returns false");

        // Buy, transfer & bankruptcy
        StreetProperty street1 = new StreetProperty(1, "Phố Huế", 60_000, "BROWN", 10_000);
        StreetProperty street2 = new StreetProperty(3, "Hàng Bài", 80_000, "BROWN", 12_000);
        p1.buyProperty(street1);
        p1.buyProperty(street2);
        assertEquals(p1, street1.getOwner(), "p1 owns street1");
        assertEquals(2, p1.getOwnedProperties().size(), "p1 owns 2 properties");

        p1.transferProperty(street1, p2);
        assertEquals(p2, street1.getOwner(), "street1 transferred to p2");
        assertEquals(1, p1.getOwnedProperties().size(), "p1 owns 1 property");

        int p2BeforeBankruptcy = p2.getMoney();
        int p1Cash = p1.getMoney();
        p1.declareBankruptcy(p2);
        assertEquals(PlayerStatus.BANKRUPT, p1.getStatus(), "p1 status BANKRUPT");
        assertEquals(0, p1.getMoney(), "p1 money zeroed");
        assertEquals(0, p1.getOwnedProperties().size(), "p1 properties cleared");
        assertEquals(p2, street2.getOwner(), "Creditor inherits street2");
        assertEquals(p2BeforeBankruptcy + p1Cash, p2.getMoney(), "Creditor receives remaining cash");

        // Bankruptcy to bank (null creditor) clears ownership
        p2.declareBankruptcy(null);
        assertNull(street1.getOwner(), "Bank bankruptcy resets street1 owner");
        assertNull(street2.getOwner(), "Bank bankruptcy resets street2 owner");
    }

    private void testBoardAndTilePolymorphism() {
        Board board = new Board();
        assertEquals(40, board.getTiles().size(), "Board has 40 tiles");
        assertThrows(UnsupportedOperationException.class, () -> board.getTiles().add(new FreeParkingTile(99, "X")),
                "Board.getTiles() must be unmodifiable");
        assertEquals("GO", board.getTile(0).getName(), "Tile 0 is GO");
        assertEquals("GO", board.getTile(40).getName(), "Tile 40 wraps to GO");
        assertEquals(39, board.getTile(-1).getIndex(), "Tile -1 wraps to 39");

        GameRoom room = new GameRoom("r1", "Test", 2);
        Player p = new Player("p1", "Tester", 500_000);
        room.addPlayer(p);

        Tile go = board.getTile(0);
        assertTrue(go instanceof GoTile, "Tile 0 is GoTile");
        go.onLand(p, room);
        assertEquals(700_000, p.getMoney(), "GoTile awards $200,000");

        Tile parking = board.getTile(20);
        assertTrue(parking instanceof FreeParkingTile, "Tile 20 is FreeParkingTile");
        parking.onLand(p, room);
        assertEquals(700_000, p.getMoney(), "FreeParkingTile keeps money unchanged");

        Tile tax = board.getTile(4);
        assertTrue(tax instanceof TaxTile, "Tile 4 is TaxTile");
        int expectedIncomeTax = ((TaxTile) tax).calculateTax(p, room);
        int jackpotBeforeTax = room.getJackpotPool();
        tax.onLand(p, room);
        assertEquals(700_000 - expectedIncomeTax, p.getMoney(), "TaxTile deducts dynamic tax");
        assertEquals(jackpotBeforeTax + expectedIncomeTax, room.getJackpotPool(), "Tax accumulates into Jackpot pool");

        Tile jackpot = board.getTile(30);
        assertTrue(jackpot instanceof JackpotTile, "Tile 30 is JackpotTile (single Jail corner at #10)");
        int moneyBeforeJackpot = p.getMoney();
        int expectedReward = room.getJackpotPool();
        jackpot.onLand(p, room);
        assertEquals(moneyBeforeJackpot + expectedReward, p.getMoney(), "JackpotTile awards accumulated pool");
        assertEquals(GameRoom.BASE_JACKPOT_POOL, room.getJackpotPool(), "Jackpot pool resets to base $100,000");

        // Standalone GoToJailTile polymorphism still works as a class
        GoToJailTile goToJail = new GoToJailTile(30, "Go To Jail");
        p.setPosition(30);
        int moneyBeforeJail = p.getMoney();
        goToJail.onLand(p, room);
        assertEquals(10, p.getPosition(), "GoToJail sends player to index 10");
        assertEquals(PlayerStatus.IN_JAIL, p.getStatus(), "GoToJail sets IN_JAIL");
        assertEquals(moneyBeforeJail, p.getMoney(), "GoToJail does NOT grant GO money");

        Tile jail = board.getTile(10);
        assertTrue(jail instanceof JailTile, "Tile 10 is JailTile");
        // 3 turns in jail triggers mandatory $50,000 bail
        jail.onLand(p, room);
        assertEquals(PlayerStatus.IN_JAIL, p.getStatus(), "Still in jail after turn 1");
        jail.onLand(p, room);
        assertEquals(PlayerStatus.IN_JAIL, p.getStatus(), "Still in jail after turn 2");
        jail.onLand(p, room);
        assertEquals(PlayerStatus.ACTIVE, p.getStatus(), "Released on 3rd turn via bail");
        assertEquals(moneyBeforeJail - 50_000, p.getMoney(), "$50,000 bail deducted on 3rd jail turn");

        // Just visiting when ACTIVE
        jail.onLand(p, room);
        assertEquals(PlayerStatus.ACTIVE, p.getStatus(), "Just Visiting stays ACTIVE");
        assertEquals(moneyBeforeJail - 50_000, p.getMoney(), "Just Visiting costs $0");

        // Tax bankruptcy
        Player broke = new Player("broke", "Broke", 50_000);
        tax.onLand(broke, room);
        assertEquals(PlayerStatus.BANKRUPT, broke.getStatus(), "Tax ($75k min) > cash ($50k) causes BANKRUPT");
    }

    private void testPropertyRentAndModifiers() {
        GameRoom room = new GameRoom("r-rent", "Rent Room", 2);
        Player owner = new Player("owner", "Owner", 5_000_000);
        Player guest = new Player("guest", "Guest", 2_000_000);
        room.addPlayer(owner);
        room.addPlayer(guest);

        // StreetProperty rent progression
        StreetProperty street = new StreetProperty(1, "Street", 100_000, "BROWN", 10_000);
        assertEquals(0, street.calculateRent(room), "Unowned street rent = 0");
        owner.buyProperty(street);
        assertEquals(10_000, street.calculateRent(room), "Base street rent");
        street.setHouseCount(2);
        assertEquals(50_000, street.calculateRent(room), "2 houses rent = base * (1 + 2*2) = 50,000");
        street.setHasHotel(true);
        assertEquals(100_000, street.calculateRent(room), "Hotel rent = base * 10 = 100,000");

        // RailroadProperty rent progression
        RailroadProperty rr1 = new RailroadProperty(5, "RR1", 200_000);
        RailroadProperty rr2 = new RailroadProperty(15, "RR2", 200_000);
        RailroadProperty rr3 = new RailroadProperty(25, "RR3", 200_000);
        RailroadProperty rr4 = new RailroadProperty(35, "RR4", 200_000);
        owner.buyProperty(rr1);
        assertEquals(25_000, rr1.calculateRent(room), "1 railroad rent = 25,000");
        owner.buyProperty(rr2);
        assertEquals(50_000, rr1.calculateRent(room), "2 railroads rent = 50,000");
        owner.buyProperty(rr3);
        assertEquals(100_000, rr1.calculateRent(room), "3 railroads rent = 100,000");
        owner.buyProperty(rr4);
        assertEquals(200_000, rr1.calculateRent(room), "4 railroads rent = 200,000");

        // UtilityProperty rent calculation
        UtilityProperty u1 = new UtilityProperty(12, "Electric", 150_000);
        UtilityProperty u2 = new UtilityProperty(28, "Water", 150_000);
        owner.buyProperty(u1);
        Dice d = new Dice();
        d.roll();
        room.setLastDice(d);
        assertEquals(d.getTotal() * 4_000, u1.calculateRent(room), "1 utility rent = dice * 4,000");
        owner.buyProperty(u2);
        assertEquals(d.getTotal() * 10_000, u1.calculateRent(room), "2 utilities rent = dice * 10,000");

        // PropertyTile.onLand modifiers: shield, frozen, mortgaged, multiplier, bankruptcy
        int guestBefore = guest.getMoney();
        int ownerBefore = owner.getMoney();
        guest.setRentShieldActive(true);
        street.onLand(guest, room);
        assertFalse(guest.isRentShieldActive(), "Rent shield consumed on land");
        assertEquals(guestBefore, guest.getMoney(), "Rent shield waives rent");

        street.setFrozen(true);
        street.onLand(guest, room);
        assertEquals(guestBefore, guest.getMoney(), "Frozen property waives rent");
        street.setFrozen(false);

        street.setMortgaged(true);
        street.onLand(guest, room);
        assertEquals(guestBefore, guest.getMoney(), "Mortgaged property waives rent");
        street.setMortgaged(false);

        room.setRentMultiplier(3);
        street.onLand(guest, room);
        assertEquals(guestBefore - 300_000, guest.getMoney(), "3x multiplier rent deducted from guest");
        assertEquals(ownerBefore + 300_000, owner.getMoney(), "3x multiplier rent credited to owner");
        room.setRentMultiplier(1);

        // Insufficient rent triggers bankruptcy to owner
        Player poor = new Player("poor", "Poor", 50_000);
        street.onLand(poor, room);
        assertEquals(PlayerStatus.BANKRUPT, poor.getStatus(), "Insufficient rent causes bankruptcy");
    }

    private void testInventoryAndItemEffects() {
        Inventory inv = new Inventory(3);
        assertEquals(3, inv.getMaxCapacity(), "Inventory max capacity");
        assertNotNull(inv.getItems(), "Inventory.getItems() must never return null");
        assertThrows(UnsupportedOperationException.class, () -> inv.getItems().add(new MagicDiceItem()),
                "Inventory.getItems() must be unmodifiable");

        Item magic = new MagicDiceItem();
        Item shield = new RentShieldItem();
        Item dynamite = new DynamiteItem();
        Item warrant = new ArrestWarrantItem();
        assertTrue(inv.addItem(magic), "Add item 1");
        assertTrue(inv.addItem(shield), "Add item 2");
        assertTrue(inv.addItem(dynamite), "Add item 3");
        assertFalse(inv.addItem(warrant), "4th item rejected when capacity=3");
        assertTrue(inv.hasItem("MAGIC_DICE"), "hasItem MAGIC_DICE");
        assertNotNull(inv.getItemById("RENT_SHIELD"), "getItemById RENT_SHIELD");
        assertNotNull(inv.removeItem("DYNAMITE"), "removeItem DYNAMITE");
        assertFalse(inv.hasItem("DYNAMITE"), "DYNAMITE removed");
        assertNull(inv.removeItem("NON_EXISTENT"), "remove unknown returns null");

        GameRoom room = new GameRoom("r-items", "Item Room", 2);
        Player u1 = new Player("u1", "User1", 1_000_000);
        Player u2 = new Player("u2", "User2", 2_000_000);
        room.addPlayer(u1);
        room.addPlayer(u2);

        // MagicDiceItem
        assertFalse(magic.canUse(u1, room, new ItemTargetContext(null, null, 1)), "Dice 1 invalid");
        assertFalse(magic.canUse(u1, room, new ItemTargetContext(null, null, 13)), "Dice 13 invalid");
        assertTrue(magic.applyEffect(u1, room, new ItemTargetContext(null, null, 8)), "Dice 8 applied");
        assertEquals(Integer.valueOf(8), room.getForcedDiceValue(), "forcedDiceValue = 8");

        // RentShieldItem + HostileTakeoverItem + DynamiteItem
        StreetProperty u2Prop = (StreetProperty) room.getBoard().getTile(3);
        u2.buyProperty(u2Prop);
        u2Prop.setHouseCount(2);
        u1.setPosition(3);

        assertTrue(shield.applyEffect(u1, room, new ItemTargetContext()), "RentShield applied on opponent tile");
        assertTrue(u1.isRentShieldActive(), "RentShield flag active");
        u2Prop.onLand(u1, room);
        assertEquals(1_000_000, u1.getMoney(), "RentShield blocks rent");

        assertTrue(dynamite.applyEffect(u1, room, new ItemTargetContext(null, 3, null)), "Dynamite applied");
        assertEquals(0, u2Prop.getHouseCount(), "Dynamite destroyed houses");

        HostileTakeoverItem takeover = new HostileTakeoverItem();
        int u2MoneyBefore = u2.getMoney();
        assertTrue(takeover.applyEffect(u1, room, new ItemTargetContext(null, 3, null)), "HostileTakeover applied");
        assertEquals(u1, u2Prop.getOwner(), "HostileTakeover transferred ownership to u1");
        assertEquals(1_000_000 - u2Prop.getPrice(), u1.getMoney(), "HostileTakeover deducted price");
        assertEquals(u2MoneyBefore + u2Prop.getPrice(), u2.getMoney(), "HostileTakeover paid old owner");

        // FortuneSwapItem
        u1.setPosition(3);
        u2.setPosition(24);
        FortuneSwapItem swap = new FortuneSwapItem();
        assertTrue(swap.applyEffect(u1, room, new ItemTargetContext()), "FortuneSwap applied");
        assertEquals(24, u1.getPosition(), "u1 swapped to u2 position");
        assertEquals(3, u2.getPosition(), "u2 swapped to u1 position");

        // ArrestWarrantItem
        assertTrue(warrant.applyEffect(u1, room, new ItemTargetContext(u2.getId(), null, null)), "ArrestWarrant applied");
        assertEquals(10, u2.getPosition(), "u2 sent to jail pos 10");
        assertEquals(PlayerStatus.IN_JAIL, u2.getStatus(), "u2 IN_JAIL");
    }

    private void testGameEventManager() {
        GameRoom room = new GameRoom("r-ev", "Event Room", 2);
        Player p1 = new Player("p1", "P1", 1_000_000);
        Player p2 = new Player("p2", "P2", 2_000_000);
        room.addPlayer(p1);
        room.addPlayer(p2);

        GameEventManager manager = new GameEventManager();

        // StimulusDayEvent (+500,000)
        manager.triggerEvent(new StimulusDayEvent(), room);
        assertEquals(1_500_000, p1.getMoney(), "StimulusDay +500,000 p1");
        assertEquals(2_500_000, p2.getMoney(), "StimulusDay +500,000 p2");
        assertEquals(0, manager.getActiveEvents().size(), "Instant event not retained");

        // RichTaxEvent (40% of richest 2,500,000 = 1,000,000 -> to p1)
        manager.triggerEvent(new RichTaxEvent(), room);
        assertEquals(1_500_000, p2.getMoney(), "RichTax deducted 40%");
        assertEquals(2_500_000, p1.getMoney(), "RichTax transferred to other player");

        // EarthquakeEvent
        StreetProperty s1 = (StreetProperty) room.getBoard().getTile(1);
        p1.buyProperty(s1);
        s1.setHasHotel(true);
        manager.triggerEvent(new EarthquakeEvent(), room);
        assertFalse(s1.isHasHotel(), "Earthquake collapsed hotel");
        assertEquals(3, s1.getHouseCount(), "Hotel became 3 houses");

        // ContinentalDriftEvent
        StreetProperty s2 = (StreetProperty) room.getBoard().getTile(3);
        p2.buyProperty(s2);
        manager.triggerEvent(new ContinentalDriftEvent(), room);
        assertEquals(p2, s1.getOwner(), "ContinentalDrift swapped s1 to p2");
        assertEquals(p1, s2.getOwner(), "ContinentalDrift swapped s2 to p1");

        // Timed events: PropertyBoomEvent & FrozenTileEvent (duration 3)
        FrozenTileEvent frozen = new FrozenTileEvent();
        manager.triggerEvent(new PropertyBoomEvent(), room);
        manager.triggerEvent(frozen, room);
        assertEquals(3, room.getRentMultiplier(), "PropertyBoom sets 3x rent");
        assertEquals(3, frozen.getFrozenTileIndices().size(), "FrozenTile froze 3 tiles");
        assertEquals(2, manager.getActiveEvents().size(), "2 active timed events");

        manager.onTurnStart(room, p1);
        manager.onTurnStart(room, p2);
        assertEquals(3, room.getRentMultiplier(), "Still active on turn 2");
        manager.onTurnStart(room, p1);
        assertEquals(1, room.getRentMultiplier(), "PropertyBoom expired after 3 turns");
        assertEquals(0, manager.getActiveEvents().size(), "All timed events expired");
        for (Tile t : room.getBoard().getTiles()) {
            assertFalse(t.isFrozen(), "All tiles unfrozen after expire");
        }
    }

    private void testGameEngineValidationAndAntiCheat() {
        GameRoom room = new GameRoom("r-eng", "Engine Room", 2);
        Player p1 = new Player("p1", "P1", 1_500_000);
        Player p2 = new Player("p2", "P2", 1_500_000);
        room.addPlayer(p1);
        GameEngine engine = new GameEngine(room);

        // Cannot start with 1 player
        ActionResult failStart = engine.startGame("r-eng", "a1");
        assertFalse(failStart.isSuccess(), "Start with 1 player fails");
        assertEquals("NOT_ENOUGH_PLAYERS", failStart.getCode(), "Error code NOT_ENOUGH_PLAYERS");

        room.addPlayer(p2);
        ActionResult okStart = engine.startGame("r-eng", "a2");
        assertTrue(okStart.isSuccess(), "Start with 2 players succeeds");
        assertEquals(RoomStatus.PLAYING, room.getStatus(), "Room status PLAYING");

        // Anti-cheat validations
        assertEquals("INVALID_ROOM", engine.rollDice("wrong", "p1", 1, "a3").getCode(), "Invalid room");
        assertEquals("INVALID_ACTION_ID", engine.rollDice("r-eng", "p1", 1, "  ").getCode(), "Blank actionId");
        assertEquals("NOT_YOUR_TURN", engine.rollDice("r-eng", "p2", 1, "a4").getCode(), "Out-of-turn rejected");
        assertEquals("STALE_TURN", engine.rollDice("r-eng", "p1", 99, "a5").getCode(), "Stale turn rejected");

        // Valid roll & idempotent duplicate actionId
        ActionResult r1 = engine.rollDice("r-eng", "p1", 1, "roll-1");
        assertTrue(r1.isSuccess(), "p1 roll succeeds");
        ActionResult r1Dup = engine.rollDice("r-eng", "p1", 1, "roll-1");
        assertEquals(r1.getCode(), r1Dup.getCode(), "Duplicate actionId returns cached result");
        assertEquals("ACTION_ID_REUSED", engine.endTurn("r-eng", "p1", 1, "roll-1").getCode(),
                "Reused actionId for different action rejected");

        // Verify dice range and phase
        assertNotNull(room.getLastDice(), "LastDice recorded");
        assertTrue(room.getLastDice().getDice1() >= 1 && room.getLastDice().getDice1() <= 6, "dice1 1..6");
        assertTrue(room.getLastDice().getDice2() >= 1 && room.getLastDice().getDice2() <= 6, "dice2 1..6");

        if (room.getStatus() == RoomStatus.PLAYING && room.getCurrentPlayer().getId().equals("p1")) {
            assertEquals("INVALID_PHASE", engine.rollDice("r-eng", "p1", 1, "roll-again").getCode(),
                    "Double roll in AWAITING_DECISION rejected");
            ActionResult endRes = engine.endTurn("r-eng", "p1", 1, "end-1");
            assertTrue(endRes.isSuccess(), "endTurn succeeds");
        }
    }

    private void testGameEngineConcurrency() throws Exception {
        GameRoom room = new GameRoom("r-conc", "Concurrency Room", 2);
        Player p1 = new Player("p1", "P1", 1_500_000);
        Player p2 = new Player("p2", "P2", 1_500_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        GameEngine engine = new GameEngine(room);
        assertTrue(engine.startGame("r-conc", "start-1").isSuccess(), "Game started");

        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger successCount = new AtomicInteger();
        List<Throwable> errors = new CopyOnWriteArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            String actor = (idx % 2 == 0) ? "p1" : "p2";
            new Thread(() -> {
                ready.countDown();
                try {
                    go.await(3, TimeUnit.SECONDS);
                    ActionResult res = engine.rollDice("r-conc", actor, 1, "conc-" + idx);
                    if (res.isSuccess()) {
                        successCount.incrementAndGet();
                    }
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    done.countDown();
                }
            }).start();
        }

        assertTrue(ready.await(3, TimeUnit.SECONDS), "All threads ready");
        go.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS), "All threads finished");
        assertEquals(0, errors.size(), "Zero uncaught exceptions under concurrent rollDice");
        assertEquals(1, successCount.get(), "Exactly ONE rollDice call may succeed per turn");
    }

    private void testBotControllerAndTurnTimerService() throws Exception {
        // 1. Direct BotController turn
        GameRoom botRoom = new GameRoom("r-bot", "Bot Room", 2);
        Player bot = new Player("bot1", "Bot", 2_000_000);
        bot.setBot(true);
        Player human = new Player("h1", "Human", 1_500_000);
        botRoom.addPlayer(bot);
        botRoom.addPlayer(human);

        GameEngine botEngine = new GameEngine(botRoom);
        assertTrue(botEngine.startGame("r-bot", "s1").isSuccess(), "Bot room started");
        BotController.processBotTurn(botEngine);
        assertEquals("h1", botRoom.getCurrentPlayer().getId(), "Bot completed turn and passed to human");
        assertEquals(2, botRoom.getTurnId(), "TurnId incremented after bot turn");

        // 2. TurnTimerService 1-second timeout + cancel + shutdown
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        TurnTimerService timerService = new TurnTimerService(scheduler, 1);
        try {
            GameRoom timerRoom = new GameRoom("r-timer", "Timer Room", 2);
            Player p1 = new Player("p1", "P1", 1_500_000);
            Player p2 = new Player("p2", "P2", 1_500_000);
            timerRoom.addPlayer(p1);
            timerRoom.addPlayer(p2);
            GameEngine timerEngine = new GameEngine(timerRoom);

            CountDownLatch timeoutFired = new CountDownLatch(1);
            timerEngine.addEventListener((EngineEvent ev) -> {
                if (ev.getType() == EngineEvent.Type.TURN_TIMED_OUT) {
                    timeoutFired.countDown();
                }
            });

            assertTrue(timerEngine.startGame("r-timer", "s2").isSuccess(), "Timer room started");
            timerService.startTurnTimer("r-timer", timerRoom.getTurnId(), timerEngine);
            assertTrue(timeoutFired.await(4, TimeUnit.SECONDS), "TurnTimerService fired timeout within 4s");

            // Wait briefly for BotController takeover + turn advance (bot rolls sleep diceTotal * 110ms per roll)
            long deadline = System.currentTimeMillis() + 8000;
            while (System.currentTimeMillis() < deadline && timerRoom.getTurnId() == 1) {
                Thread.sleep(50);
            }
            assertTrue(timerRoom.getTurnId() >= 2, "BotController advanced turn after timeout");
            assertEquals("p2", timerRoom.getCurrentPlayer().getId(), "Current player switched to p2");

            // Cancel timer prevents firing
            timerService.cancelTurnTimer("r-timer");
        } finally {
            timerService.shutdown();
        }
    }

    // =========================================================================
    // SUITE B: CLOUDFLARE DEV/PROD ORIGIN PROTECTION VIA LIVE API GATEWAY
    // =========================================================================

    private void testCloudflareDevModeOriginBypass() throws Exception {
        // Verify GatewayConfig defaults to dev (Cloudflare bypass) even when ORIGIN_SECRET_KEY is set without APP_ENV/MONOPOLY_ENV
        GatewayConfig defaultCfg = GatewayConfig.fromArgsAndEnv(
                new String[0],
                Map.of("ORIGIN_SECRET_KEY", "some-env-secret"),
                null
        );
        assertEquals("dev", defaultCfg.getMode(), "Default mode without APP_ENV/MONOPOLY_ENV must be dev");
        assertFalse(defaultCfg.createOriginFilter().isProtectionEnabled(),
                "Default dev mode must bypass Cloudflare even when ORIGIN_SECRET_KEY is present");

        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;

            // HTTP GET /health without X-Origin-Verify -> 200
            HttpResponse health = RawHttpClient.request("127.0.0.1", port, "GET", "/health", null, null);
            assertEquals(200, health.statusCode, "DEV /health without X-Origin-Verify returns 200");
            Map<String, Object> hJson = MiniJson.parseObject(health.body);
            assertEquals("UP", hJson.get("status"), "/health status UP");
            assertEquals("dev", hJson.get("mode"), "/health mode dev");
            assertEquals(Boolean.FALSE, hJson.get("cloudflareProtectionEnabled"), "CF disabled in dev");

            // HTTP POST /api/v1/auth/register without X-Origin-Verify -> 201
            String regBody = "{\"username\":\"devuser1\",\"password\":\"secret123\",\"displayName\":\"Dev User\"}";
            HttpResponse reg = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register", null, regBody);
            assertEquals(201, reg.statusCode, "DEV register without X-Origin-Verify returns 201");

            // WebSocket /ws upgrade without X-Origin-Verify -> 101
            WsUpgradeResult ws = StompWsClient.upgradeOnly("127.0.0.1", port, "/ws", null);
            try {
                assertEquals(101, ws.statusCode, "DEV /ws without X-Origin-Verify returns 101");
                assertEquals(ws.expectedAccept, ws.headers.get("sec-websocket-accept"),
                        "Valid RFC 6455 Sec-WebSocket-Accept");
            } finally {
                ws.closeQuietly();
            }
        }
    }

    private void testCloudflareProdModeOriginShield() throws Exception {
        try (GatewayHarness gw = startGateway("prod", PROD_ORIGIN_SECRET)) {
            int port = gw.port;

            // 1. HTTP without X-Origin-Verify -> 403 FORBIDDEN_ORIGIN
            HttpResponse noHeader = RawHttpClient.request("127.0.0.1", port, "GET", "/health", null, null);
            assertEquals(403, noHeader.statusCode, "PROD /health without header returns 403");
            assertEquals("FORBIDDEN_ORIGIN", extractErrorCode(noHeader.body), "Error code FORBIDDEN_ORIGIN");

            // 2. HTTP with wrong X-Origin-Verify -> 403 FORBIDDEN_ORIGIN
            Map<String, String> wrongHdr = Map.of("X-Origin-Verify", "wrong-secret");
            HttpResponse wrongRes = RawHttpClient.request("127.0.0.1", port, "GET", "/health", wrongHdr, null);
            assertEquals(403, wrongRes.statusCode, "PROD /health wrong header returns 403");
            assertEquals("FORBIDDEN_ORIGIN", extractErrorCode(wrongRes.body), "Error code FORBIDDEN_ORIGIN on wrong key");

            // 3. CORS preflight OPTIONS works even without origin header -> 204
            HttpResponse opt = RawHttpClient.request("127.0.0.1", port, "OPTIONS", "/api/v1/rooms", null, null);
            assertEquals(204, opt.statusCode, "PROD OPTIONS preflight returns 204");

            // 4. WebSocket /ws without X-Origin-Verify -> 403
            WsUpgradeResult wsMissing = StompWsClient.upgradeOnly("127.0.0.1", port, "/ws", null);
            try {
                assertEquals(403, wsMissing.statusCode, "PROD /ws without header returns 403");
            } finally {
                wsMissing.closeQuietly();
            }

            // 5. WebSocket /ws with wrong X-Origin-Verify -> 403
            WsUpgradeResult wsWrong = StompWsClient.upgradeOnly("127.0.0.1", port, "/ws", wrongHdr);
            try {
                assertEquals(403, wsWrong.statusCode, "PROD /ws wrong header returns 403");
            } finally {
                wsWrong.closeQuietly();
            }

            // 6. Valid X-Origin-Verify SUCCEEDS for HTTP & WebSocket
            Map<String, String> validHdr = Map.of("X-Origin-Verify", PROD_ORIGIN_SECRET);
            HttpResponse okHealth = RawHttpClient.request("127.0.0.1", port, "GET", "/health", validHdr, null);
            assertEquals(200, okHealth.statusCode, "PROD /health valid header returns 200");
            Map<String, Object> hJson = MiniJson.parseObject(okHealth.body);
            assertEquals("prod", hJson.get("mode"), "/health mode prod");
            assertEquals(Boolean.TRUE, hJson.get("cloudflareProtectionEnabled"), "CF enabled in prod");

            HttpResponse okReg = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register",
                    validHdr, "{\"username\":\"produser\",\"password\":\"secret123\",\"displayName\":\"Prod User\"}");
            assertEquals(201, okReg.statusCode, "PROD register valid header returns 201");

            WsUpgradeResult wsValid = StompWsClient.upgradeOnly("127.0.0.1", port, "/ws", validHdr);
            try {
                assertEquals(101, wsValid.statusCode, "PROD /ws valid header returns 101");
                assertEquals(wsValid.expectedAccept, wsValid.headers.get("sec-websocket-accept"),
                        "Valid WS accept in PROD");
            } finally {
                wsValid.closeQuietly();
            }
        }
    }

    // =========================================================================
    // SUITE C: FULL REST API & SECURITY HARDENING OVER REAL TCP HTTP
    // =========================================================================

    private void testRestSecurityHardening() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;

            // GET /health
            HttpResponse health = RawHttpClient.request("127.0.0.1", port, "GET", "/health", null, null);
            assertEquals(200, health.statusCode, "GET /health 200");
            Map<String, Object> healthJson = MiniJson.parseObject(health.body);
            assertEquals("dev", healthJson.get("mode"), "Suite C runs in dev mode");
            assertEquals(Boolean.FALSE, healthJson.get("cloudflareProtectionEnabled"),
                    "Suite C /health confirms cloudflareProtectionEnabled=false");

            // OPTIONS CORS preflight
            HttpResponse opt = RawHttpClient.request("127.0.0.1", port, "OPTIONS", "/api/v1/rooms", null, null);
            assertEquals(204, opt.statusCode, "OPTIONS returns 204");
            assertEquals("*", opt.headers.get("access-control-allow-origin"), "CORS Allow-Origin *");
            assertTrue(opt.headers.getOrDefault("access-control-allow-methods", "").contains("POST"),
                    "CORS Allow-Methods contains POST");
            assertTrue(opt.headers.getOrDefault("access-control-allow-headers", "").toLowerCase(Locale.ROOT)
                    .contains("authorization"), "CORS Allow-Headers contains Authorization");

            // 405 on DELETE and PUT
            HttpResponse del = RawHttpClient.request("127.0.0.1", port, "DELETE", "/api/v1/rooms", null, null);
            assertEquals(405, del.statusCode, "DELETE returns 405");
            HttpResponse put = RawHttpClient.request("127.0.0.1", port, "PUT", "/api/v1/rooms", null, "{}");
            assertEquals(405, put.statusCode, "PUT returns 405");

            // 413 on >100KB payload
            String big = "{\"data\":\"" + "A".repeat(105_000) + "\"}";
            HttpResponse tooBig = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null, big);
            assertEquals(413, tooBig.statusCode, "Payload >100KB returns 413");

            // 404 on unknown path
            HttpResponse notFound = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/no-such-route", null, null);
            assertEquals(404, notFound.statusCode, "Unknown path returns 404");

            // 415 on non-JSON Content-Type for POST
            HttpResponse badMedia = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login",
                    Map.of("Content-Type", "text/plain"), "hello");
            assertEquals(415, badMedia.statusCode, "Non-JSON POST Content-Type returns 415");

            // 401 on protected /api/v1/rooms without JWT
            HttpResponse unauthRooms = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms", null, null);
            assertEquals(401, unauthRooms.statusCode, "GET /api/v1/rooms without JWT returns 401");
        }
    }

    private void testRestAuthLifecycle() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;

            // Register user 1 with UTF-8 Vietnamese displayName
            String reg1Body = "{\"username\":\"alice99\",\"password\":\"pass1234\",\"displayName\":\"Nguyễn Ánh\"}";
            HttpResponse reg1 = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register", null, reg1Body);
            assertEquals(201, reg1.statusCode, "Register alice99 -> 201");
            Map<String, Object> msg1 = MiniJson.parseObject(reg1.body);
            assertEquals("AUTH_REGISTERED", msg1.get("type"), "Type AUTH_REGISTERED");
            Map<String, Object> p1 = MiniJson.parseObject((String) msg1.get("payload"));
            assertNotNull(p1.get("accessToken"), "Register returns accessToken");
            assertEquals("Nguyễn Ánh", p1.get("displayName"), "UTF-8 displayName preserved");

            // Register user 2
            String reg2Body = "{\"username\":\"bob99\",\"password\":\"pass5678\",\"displayName\":\"Trần Bảo\"}";
            HttpResponse reg2 = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register", null, reg2Body);
            assertEquals(201, reg2.statusCode, "Register bob99 -> 201");

            // Duplicate username -> 422
            HttpResponse dup = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register", null, reg1Body);
            assertEquals(422, dup.statusCode, "Duplicate username returns 422");
            assertEquals("USERNAME_TAKEN", extractErrorCode(dup.body), "Error USERNAME_TAKEN");

            // Weak password -> 400
            HttpResponse weak = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register", null,
                    "{\"username\":\"charlie\",\"password\":\"123\",\"displayName\":\"Charlie\"}");
            assertEquals(400, weak.statusCode, "Weak password returns 400");
            assertEquals("WEAK_PASSWORD", extractErrorCode(weak.body), "Error WEAK_PASSWORD");

            // Login success -> 200
            HttpResponse loginOk = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null,
                    "{\"username\":\"alice99\",\"password\":\"pass1234\"}");
            assertEquals(200, loginOk.statusCode, "Login valid -> 200");
            Map<String, Object> loginPayload = MiniJson.parseObject((String) MiniJson.parseObject(loginOk.body).get("payload"));
            String token = (String) loginPayload.get("accessToken");
            assertNotNull(token, "Login returns accessToken");

            // Wrong password -> 401
            HttpResponse loginFail = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null,
                    "{\"username\":\"alice99\",\"password\":\"wrongpass\"}");
            assertEquals(401, loginFail.statusCode, "Wrong password returns 401");
            assertEquals("INVALID_CREDENTIALS", extractErrorCode(loginFail.body), "Error INVALID_CREDENTIALS");

            // /api/v1/auth/me with valid JWT -> 200
            HttpResponse meOk = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me",
                    Map.of("Authorization", "Bearer " + token), null);
            assertEquals(200, meOk.statusCode, "/auth/me valid JWT -> 200");
            Map<String, Object> mePayload = MiniJson.parseObject((String) MiniJson.parseObject(meOk.body).get("payload"));
            assertEquals("alice99", mePayload.get("username"), "/auth/me returns alice99");
            assertEquals("Nguyễn Ánh", mePayload.get("displayName"), "/auth/me UTF-8 displayName");

            // /api/v1/auth/me without JWT -> 401
            HttpResponse meMissing = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me", null, null);
            assertEquals(401, meMissing.statusCode, "/auth/me missing JWT -> 401");

            // /api/v1/auth/me with invalid JWT -> 401
            HttpResponse meBad = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me",
                    Map.of("Authorization", "Bearer invalid.jwt.token"), null);
            assertEquals(401, meBad.statusCode, "/auth/me invalid JWT -> 401");
        }
    }

    private void testRestRoomLifecycle() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;

            AuthUser u1 = registerViaRest(port, "hostUser", "pass1234", "Chủ Phòng");
            AuthUser u2 = registerViaRest(port, "guestUser", "pass1234", "Khách Mời");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);

            // Create room (also pass spoofed hostUserId to confirm authoritative JWT enforcement)
            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Bàn Hà Nội\",\"maxPlayers\":4,\"hostUserId\":\"spoofed-id\"}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            Map<String, Object> createMsg = MiniJson.parseObject(createRes.body);
            assertEquals("ROOM_CREATED", createMsg.get("type"), "Type ROOM_CREATED");
            Map<String, Object> roomSummary = MiniJson.parseObject((String) createMsg.get("payload"));
            String roomId = (String) roomSummary.get("roomId");
            assertNotNull(roomId, "roomId present");
            assertEquals(u1.userId, roomSummary.get("hostId"), "Authoritative hostId from JWT");
            assertEquals(1L, ((Number) roomSummary.get("currentPlayers")).longValue(), "1 player in new room");

            // List rooms
            HttpResponse listRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms", h1, null);
            assertEquals(200, listRes.statusCode, "List rooms -> 200");
            List<Object> rooms = MiniJson.parseArray((String) MiniJson.parseObject(listRes.body).get("payload"));
            assertEquals(1, rooms.size(), "1 room in list");

            // Get snapshot
            HttpResponse snapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", h1, null);
            assertEquals(200, snapRes.statusCode, "Get snapshot -> 200");
            Map<String, Object> snap = MiniJson.parseObject((String) MiniJson.parseObject(snapRes.body).get("payload"));
            assertEquals("WAITING", snap.get("roomStatus"), "Snapshot roomStatus WAITING");
            assertEquals(40, ((List<?>) snap.get("tiles")).size(), "Snapshot contains 40 tiles");

            // User 2 joins
            HttpResponse joinRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            assertEquals(200, joinRes.statusCode, "User 2 joins -> 200");
            Map<String, Object> joinSummary = MiniJson.parseObject((String) MiniJson.parseObject(joinRes.body).get("payload"));
            assertEquals(2L, ((Number) joinSummary.get("currentPlayers")).longValue(), "2 players after join");

            // Non-host start rejected 422 FORBIDDEN_NOT_HOST
            HttpResponse badStart = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h2, "{}");
            assertEquals(422, badStart.statusCode, "Non-host start -> 422");
            assertEquals("FORBIDDEN_NOT_HOST", extractErrorCode(badStart.body), "Error FORBIDDEN_NOT_HOST");

            // Host start succeeds 200 GAME_STARTED
            HttpResponse okStart = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");
            assertEquals(200, okStart.statusCode, "Host start -> 200");
            assertEquals("GAME_STARTED", MiniJson.parseObject(okStart.body).get("type"), "Type GAME_STARTED");

            // 1 Active Room Limit: creating a 2nd room while in active room -> 422 ALREADY_IN_ANOTHER_ROOM
            HttpResponse conflictCreate = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Blocked Room\",\"maxPlayers\":3}");
            assertEquals(422, conflictCreate.statusCode, "Create room 2 while active -> 422");
            assertEquals("ALREADY_IN_ANOTHER_ROOM", extractErrorCode(conflictCreate.body), "Error ALREADY_IN_ANOTHER_ROOM");

            // Leave room test on a second waiting room with fresh users
            AuthUser u3 = registerViaRest(port, "hostUser3", "pass1234", "Chủ Phòng 3");
            AuthUser u4 = registerViaRest(port, "guestUser4", "pass1234", "Khách Mời 4");
            Map<String, String> h3 = Map.of("Authorization", "Bearer " + u3.token);
            Map<String, String> h4 = Map.of("Authorization", "Bearer " + u4.token);
            HttpResponse r2Res = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h3,
                    "{\"roomName\":\"Leave Room\",\"maxPlayers\":3}");
            assertEquals(201, r2Res.statusCode, "Create room 2 -> 201");
            String r2Id = (String) MiniJson.parseObject((String) MiniJson.parseObject(r2Res.body).get("payload")).get("roomId");

            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + r2Id + "/join", h4, "{}").statusCode,
                    "u4 joins room 2");
            HttpResponse leave2 = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + r2Id + "/leave", h4, "{}");
            assertEquals(200, leave2.statusCode, "u4 leaves room 2 -> 200");
            assertEquals("ROOM_LEFT", MiniJson.parseObject(leave2.body).get("type"), "Type ROOM_LEFT");

            HttpResponse leave1 = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + r2Id + "/leave", h3, "{}");
            assertEquals(200, leave1.statusCode, "Last player leaves room 2 -> 200");
            assertEquals("ROOM_DELETED", MiniJson.parseObject(leave1.body).get("type"), "Type ROOM_DELETED");
            assertEquals(404, RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + r2Id, h3, null).statusCode,
                    "Deleted room returns 404");
        }
    }

    // =========================================================================
    // SUITE D: REAL WEBSOCKET (RFC 6455) + STOMP 1.2 MULTIPLAYER & ANTI-CHEAT
    // =========================================================================

    private void testStompUnauthorizedConnect() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;

            // Missing Authorization header
            try (StompWsClient unauth = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                StompFrame reply = unauth.connectAndExpectFrame(null, 4000);
                assertNotNull(reply, "Server must reply before closing");
                assertEquals("ERROR", reply.command, "Missing token rejected with STOMP ERROR");
            }

            // Invalid Bearer token
            try (StompWsClient bad = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                StompFrame reply = bad.connectAndExpectFrame("Bearer bad.jwt.token", 4000);
                assertNotNull(reply, "Server must reply to invalid token");
                assertEquals("ERROR", reply.command, "Invalid token rejected with STOMP ERROR");
            }
        }
    }

    private void testStompMultiplayerAndAntiCheat() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;

            AuthUser p1 = registerViaRest(port, "stompP1", "pass1234", "Player 1");
            AuthUser p2 = registerViaRest(port, "stompP2", "pass1234", "Player 2");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            // Create, join, start room via REST
            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"STOMP Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");

            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "p2 joins");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                    "p1 starts");

            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null);
                 StompWsClient c2 = new StompWsClient("127.0.0.1", port, "/ws", null)) {

                StompFrame conn1 = c1.connectAndExpectFrame("Bearer " + p1.token, 4000);
                assertEquals("CONNECTED", conn1.command, "p1 CONNECTED");
                StompFrame conn2 = c2.connectAndExpectFrame("Bearer " + p2.token, 4000);
                assertEquals("CONNECTED", conn2.command, "p2 CONNECTED");

                String topicDest = "/topic/room/" + roomId;
                String err1Dest = "/queue/player/" + p1.userId + "/errors";
                String err2Dest = "/queue/player/" + p2.userId + "/errors";

                c1.subscribe("sub-room-1", topicDest);
                Map<String, Object> snap1 = awaitGameSnapshot(c1, topicDest, 8000);
                c1.subscribe("sub-err-1", err1Dest);
                c2.subscribe("sub-room-2", topicDest);
                Map<String, Object> snap2 = awaitGameSnapshot(c2, topicDest, 8000);
                c2.subscribe("sub-err-2", err2Dest);
                assertEquals("ORDER_ROLLING", snap1.get("phase"), "Starts in ORDER_ROLLING");
                List<Map<String, Object>> postOrderSnaps = completeOrderRoll(roomId, topicDest, List.of(c1, c2), List.of(c1, c2));
                snap1 = postOrderSnaps.get(0);
                snap2 = postOrderSnaps.get(1);
                assertEquals("PLAYING", snap1.get("roomStatus"), "c1 snapshot PLAYING");
                assertEquals("PLAYING", snap2.get("roomStatus"), "c2 snapshot PLAYING");
                assertTrue(((Number) snap1.get("turnDeadlineEpochMs")).longValue() > 0L,
                        "Snapshot turnDeadlineEpochMs > 0");
                assertTrue(((Number) snap1.get("serverTimeEpochMs")).longValue() > 0L,
                        "Snapshot serverTimeEpochMs > 0");
                assertTrue(snap1.get("logs") instanceof List<?> && !((List<?>) snap1.get("logs")).isEmpty(),
                        "Snapshot logs list present and non-empty");

                String activeId = (String) snap1.get("currentPlayerId");
                int turnId = ((Number) snap1.get("turnId")).intValue();
                assertEquals(activeId, snap2.get("currentPlayerId"), "Both clients agree on currentPlayerId");

                StompWsClient activeClient = activeId.equals(p1.userId) ? c1 : c2;
                String activeErrDest = activeId.equals(p1.userId) ? err1Dest : err2Dest;
                StompWsClient otherClient = activeId.equals(p1.userId) ? c2 : c1;
                String otherErrDest = activeId.equals(p1.userId) ? err2Dest : err1Dest;

                // 1. Out-of-turn roll-dice -> NOT_YOUR_TURN on /queue/player/{other}/errors
                otherClient.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + turnId + "}");
                Map<String, Object> outTurnErr = awaitGameError(otherClient, otherErrDest, 4000);
                assertEquals("NOT_YOUR_TURN", outTurnErr.get("error"), "Out-of-turn rejected with NOT_YOUR_TURN");

                // 2. Spoofed playerId overridden by JWT session.userId -> NOT_YOUR_TURN
                otherClient.send("/app/room/" + roomId + "/roll-dice",
                        "{\"playerId\":\"" + activeId + "\",\"turnId\":" + turnId + "}");
                Map<String, Object> spoofErr = awaitGameError(otherClient, otherErrDest, 4000);
                assertEquals("NOT_YOUR_TURN", spoofErr.get("error"), "Spoofed playerId overridden and rejected");

                // 3. Stale turnId -> STALE_TURN
                activeClient.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + (turnId + 99) + "}");
                Map<String, Object> staleErr = awaitGameError(activeClient, activeErrDest, 4000);
                assertEquals("STALE_TURN", staleErr.get("error"), "Stale turnId rejected with STALE_TURN");

                // 3b. Pay bail while ACTIVE -> PLAYER_NOT_IN_JAIL
                activeClient.send("/app/room/" + roomId + "/pay-bail", "{\"turnId\":" + turnId + "}");
                Map<String, Object> bailErr = awaitGameError(activeClient, activeErrDest, 4000);
                assertEquals("PLAYER_NOT_IN_JAIL", bailErr.get("error"), "Pay bail when ACTIVE rejected with PLAYER_NOT_IN_JAIL");

                // 3c. Forbidden subscribe to another player's error queue -> STOMP ERROR (use separate user p3 so c1/c2 are not kicked)
                String otherUserId = activeId.equals(p1.userId) ? p2.userId : p1.userId;
                AuthUser p3 = registerViaRest(port, "stompSnooper", "pass1234", "Snooper");
                try (StompWsClient snooper = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                    assertEquals("CONNECTED", snooper.connectAndExpectFrame("Bearer " + p3.token, 4000).command,
                            "Snooper CONNECTED");
                    snooper.subscribe("sub-bad", "/queue/player/" + otherUserId + "/errors");
                    StompFrame subErr = snooper.awaitAndConsume(f -> "ERROR".equals(f.command), 4000);
                    assertNotNull(subErr, "Subscribing to another player's error queue returns STOMP ERROR");
                }

                // 4. Valid roll -> DICE_ROLLED + consistent GAME_STATE_SNAPSHOT on BOTH clients,
                // plus buy-property (TILE_MISMATCH + valid buy when on unowned property) & end-turn
                boolean testedBuyProperty = false;
                boolean testedEndTurn = false;

                for (int step = 0; step < 16 && !(testedBuyProperty && testedEndTurn); step++) {
                    String curPlayerId = (String) snap1.get("currentPlayerId");
                    int curTurnId = ((Number) snap1.get("turnId")).intValue();
                    String curPhase = (String) snap1.get("phase");
                    StompWsClient curClient = curPlayerId.equals(p1.userId) ? c1 : c2;
                    String curErrDest = curPlayerId.equals(p1.userId) ? err1Dest : err2Dest;

                    Map<String, Object> curPlayerObj = findPlayerInSnapshot(snap1, curPlayerId);
                    String curStatus = (String) curPlayerObj.get("status");

                    if ("IN_JAIL".equals(curStatus)) {
                        curClient.send("/app/room/" + roomId + "/pay-bail", "{\"turnId\":" + curTurnId + "}");
                        snap1 = awaitGameSnapshot(c1, topicDest, 4000);
                        snap2 = awaitGameSnapshot(c2, topicDest, 4000);
                        assertSnapshotsConsistent(snap1, snap2);
                        continue;
                    }

                    if ("AWAITING_ROLL".equals(curPhase)) {
                        final int rollTurnId = curTurnId;
                        curClient.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + curTurnId + "}");

                        Map<String, Object> r1 = awaitTopicMessageOfType(c1, topicDest, "DICE_ROLLED", 4000);
                        Map<String, Object> r2 = awaitTopicMessageOfType(c2, topicDest, "DICE_ROLLED", 4000);
                        assertEquals(r1.get("payload"), r2.get("payload"), "Both clients receive identical DICE_ROLLED");

                        snap1 = awaitSnapshotMatching(c1, topicDest,
                                s -> !"AWAITING_ROLL".equals(s.get("phase"))
                                        || ((Number) s.get("turnId")).intValue() > rollTurnId
                                        || "FINISHED".equals(s.get("roomStatus")), 4000);
                        snap2 = awaitSnapshotMatching(c2, topicDest,
                                s -> !"AWAITING_ROLL".equals(s.get("phase"))
                                        || ((Number) s.get("turnId")).intValue() > rollTurnId
                                        || "FINISHED".equals(s.get("roomStatus")), 4000);
                        assertSnapshotsConsistent(snap1, snap2);
                        if ("FINISHED".equals(snap1.get("roomStatus"))) {
                            break;
                        }
                    }

                    // Check if current player landed in AWAITING_DECISION on an unowned property
                    curPhase = (String) snap1.get("phase");
                    curPlayerId = (String) snap1.get("currentPlayerId");
                    curTurnId = ((Number) snap1.get("turnId")).intValue();
                    curClient = curPlayerId.equals(p1.userId) ? c1 : c2;
                    curErrDest = curPlayerId.equals(p1.userId) ? err1Dest : err2Dest;

                    if ("AWAITING_DECISION".equals(curPhase)) {
                        curPlayerObj = findPlayerInSnapshot(snap1, curPlayerId);
                        int pos = ((Number) curPlayerObj.get("position")).intValue();
                        long money = ((Number) curPlayerObj.get("money")).longValue();
                        Map<String, Object> tileObj = findTileInSnapshot(snap1, pos);
                        long price = tileObj.get("price") instanceof Number ? ((Number) tileObj.get("price")).longValue() : 0L;
                        Object ownerId = tileObj.get("ownerId");

                        if (!testedBuyProperty && price > 0 && (ownerId == null || "".equals(ownerId)) && money >= price) {
                            // Wrong tileIndex -> TILE_MISMATCH
                            int wrongTile = (pos + 1) % 40;
                            curClient.send("/app/room/" + roomId + "/buy-property",
                                    "{\"turnId\":" + curTurnId + ",\"tileIndex\":" + wrongTile + "}");
                            Map<String, Object> mismatchErr = awaitGameError(curClient, curErrDest, 4000);
                            assertEquals("TILE_MISMATCH", mismatchErr.get("error"), "Wrong tileIndex rejected TILE_MISMATCH");

                            // Valid tileIndex -> PROPERTY_BOUGHT + snapshot
                            curClient.send("/app/room/" + roomId + "/buy-property",
                                    "{\"turnId\":" + curTurnId + ",\"tileIndex\":" + pos + "}");
                            Map<String, Object> bought1 = awaitTopicMessageOfType(c1, topicDest, "PROPERTY_BOUGHT", 4000);
                            Map<String, Object> bought2 = awaitTopicMessageOfType(c2, topicDest, "PROPERTY_BOUGHT", 4000);
                            assertEquals(bought1.get("payload"), bought2.get("payload"), "Both clients receive PROPERTY_BOUGHT");

                            final String buyerId = curPlayerId;
                            snap1 = awaitSnapshotMatching(c1, topicDest,
                                    s -> buyerId.equals(findTileInSnapshot(s, pos).get("ownerId")), 4000);
                            snap2 = awaitSnapshotMatching(c2, topicDest,
                                    s -> buyerId.equals(findTileInSnapshot(s, pos).get("ownerId")), 4000);
                            assertSnapshotsConsistent(snap1, snap2);

                            Map<String, Object> updatedTile = findTileInSnapshot(snap1, pos);
                            assertEquals(curPlayerId, updatedTile.get("ownerId"), "Tile ownerId updated to buyer");
                            testedBuyProperty = true;
                        }

                        // End turn (handles EXTRA_ROLL if doubles!)
                        String prevPlayer = curPlayerId;
                        int prevTurn = curTurnId;
                        curClient.send("/app/room/" + roomId + "/end-turn", "{\"turnId\":" + curTurnId + "}");
                        Map<String, Object> tc1 = awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 4000);
                        Map<String, Object> tc2 = awaitTopicMessageOfType(c2, topicDest, "TURN_CHANGED", 4000);
                        assertEquals(tc1.get("payload"), tc2.get("payload"), "Both clients receive TURN_CHANGED");

                        snap1 = awaitSnapshotMatching(c1, topicDest,
                                s -> "AWAITING_ROLL".equals(s.get("phase")) || "FINISHED".equals(s.get("roomStatus")), 4000);
                        snap2 = awaitSnapshotMatching(c2, topicDest,
                                s -> "AWAITING_ROLL".equals(s.get("phase")) || "FINISHED".equals(s.get("roomStatus")), 4000);
                        assertSnapshotsConsistent(snap1, snap2);

                        Map<String, Object> tcPayload = MiniJson.parseObject((String) tc1.get("payload"));
                        if ("EXTRA_ROLL".equals(tcPayload.get("code"))) {
                            assertEquals(prevPlayer, snap1.get("currentPlayerId"), "Extra roll keeps same player");
                            assertEquals("AWAITING_ROLL", snap1.get("phase"), "Extra roll resets phase to AWAITING_ROLL");
                        } else {
                            assertEquals(prevTurn + 1, ((Number) snap1.get("turnId")).intValue(), "turnId incremented");
                            assertEquals("AWAITING_ROLL", snap1.get("phase"), "New turn starts AWAITING_ROLL");
                            testedEndTurn = true;
                        }
                    }
                }

                assertTrue(testedBuyProperty, "Successfully verified TILE_MISMATCH and PROPERTY_BOUGHT over STOMP");
                assertTrue(testedEndTurn, "Successfully verified end-turn advancement and snapshot sync");
                assertTrue(((Number) snap1.get("turnDeadlineEpochMs")).longValue() > 0L,
                        "Post-turn snapshot turnDeadlineEpochMs > 0");
                assertTrue(((Number) snap1.get("serverTimeEpochMs")).longValue() > 0L,
                        "Post-turn snapshot serverTimeEpochMs > 0");
                @SuppressWarnings("unchecked")
                List<Object> postLogs = (List<Object>) snap1.get("logs");
                assertTrue(postLogs != null && postLogs.size() >= 3,
                        "Snapshot logs accumulated across room actions");
            }
        }
    }

    private void testStompRoomLeaveTimeoutAndBotBroadcasts() throws Exception {
        try (GatewayHarness gw = startGatewayWithTurnTimeout("dev", null, 1)) {
            int port = gw.port;

            AuthUser p1 = registerViaRest(port, "botP1", "pass1234", "An Host");
            AuthUser p2 = registerViaRest(port, "botP2", "pass1234", "Bình Guest");
            AuthUser p3 = registerViaRest(port, "botP3", "pass1234", "Chi Visitor");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);
            Map<String, String> h3 = Map.of("Authorization", "Bearer " + p3.token);

            // Part 1: Verify ROOM_JOINED / ROOM_LEFT broadcasts + REST snapshot timer/logs
            HttpResponse createLobby = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Timer & Bot Arena\",\"maxPlayers\":3}");
            assertEquals(201, createLobby.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createLobby.body).get("payload")).get("roomId");
            String topicDest = "/topic/room/" + roomId;

            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", c1.connectAndExpectFrame("Bearer " + p1.token, 4000).command, "c1 CONNECTED");
                c1.subscribe("sub-room-1", topicDest);
                Map<String, Object> initSnap = awaitGameSnapshot(c1, topicDest, 4000);
                assertEquals(0L, ((Number) initSnap.get("turnDeadlineEpochMs")).longValue(),
                        "WAITING room turnDeadlineEpochMs == 0");
                assertTrue(((Number) initSnap.get("serverTimeEpochMs")).longValue() > 0L,
                        "WAITING room serverTimeEpochMs > 0");

                // p2 & p3 join -> ROOM_JOINED broadcast
                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                        "p2 joins");
                Map<String, Object> join2Msg = awaitTopicMessageOfType(c1, topicDest, "ROOM_JOINED", 4000);
                assertEquals(p2.userId, join2Msg.get("senderId"), "ROOM_JOINED senderId matches p2");
                awaitGameSnapshot(c1, topicDest, 4000);

                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h3, "{}").statusCode,
                        "p3 joins");
                awaitTopicMessageOfType(c1, topicDest, "ROOM_JOINED", 4000);
                awaitGameSnapshot(c1, topicDest, 4000);

                // p3 leaves -> ROOM_LEFT broadcast + snapshot log includes display name
                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/leave", h3, "{}").statusCode,
                        "p3 leaves");
                Map<String, Object> leftMsg = awaitTopicMessageOfType(c1, topicDest, "ROOM_LEFT", 4000);
                assertEquals(p3.userId, leftMsg.get("senderId"), "ROOM_LEFT senderId matches p3");
                Map<String, Object> afterLeaveSnap = awaitGameSnapshot(c1, topicDest, 4000);
                @SuppressWarnings("unchecked")
                List<Object> leaveLogs = (List<Object>) afterLeaveSnap.get("logs");
                assertTrue(leaveLogs.stream().anyMatch(l -> String.valueOf(l).contains("Chi Visitor đã rời phòng.")),
                        "Snapshot logs record player display name on leave");

                // Start game -> ORDER_ROLLING -> complete order roll -> TurnTimerService 1s countdown starts
                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                        "p1 starts");
                awaitTopicMessageOfType(c1, topicDest, "GAME_STARTED", 4000);
                awaitGameSnapshot(c1, topicDest, 4000);
                try (StompWsClient c2Tmp = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                    assertEquals("CONNECTED", c2Tmp.connectAndExpectFrame("Bearer " + p2.token, 4000).command, "c2Tmp CONNECTED");
                    completeOrderRoll(roomId, topicDest, List.of(c1, c2Tmp), List.of(c1));
                }

                // Verify REST snapshot restores turnDeadlineEpochMs > 0, serverTimeEpochMs > 0, and logs
                HttpResponse restSnapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", h1, null);
                assertEquals(200, restSnapRes.statusCode, "GET snapshot -> 200");
                Map<String, Object> restSnap = MiniJson.parseObject((String) MiniJson.parseObject(restSnapRes.body).get("payload"));
                assertTrue(((Number) restSnap.get("turnDeadlineEpochMs")).longValue() > 0L,
                        "REST snapshot turnDeadlineEpochMs > 0");
                assertTrue(((Number) restSnap.get("serverTimeEpochMs")).longValue() > 0L,
                        "REST snapshot serverTimeEpochMs > 0");
                assertTrue(restSnap.get("logs") instanceof List<?> && !((List<?>) restSnap.get("logs")).isEmpty(),
                        "REST snapshot contains server logs");

                // Wait for 1s timeout + Bot turn broadcasts
                Map<String, Object> timeoutMsg = awaitTopicMessageOfType(c1, topicDest, "TURN_TIMED_OUT", 5000);
                Map<String, Object> timeoutPayload = MiniJson.parseObject((String) timeoutMsg.get("payload"));
                assertEquals("TIMEOUT", timeoutPayload.get("reason"), "TURN_TIMED_OUT reason TIMEOUT");

                Map<String, Object> takeoverMsg = awaitTopicMessageOfType(c1, topicDest, "BOT_TAKEOVER", 5000);
                Map<String, Object> takeoverPayload = MiniJson.parseObject((String) takeoverMsg.get("payload"));
                assertNotNull(takeoverPayload.get("playerId"), "BOT_TAKEOVER has playerId");

                Map<String, Object> botDiceMsg = awaitTopicMessageOfType(c1, topicDest, "DICE_ROLLED", 5000);
                Map<String, Object> botDicePayload = MiniJson.parseObject((String) botDiceMsg.get("payload"));
                assertEquals(Boolean.TRUE, botDicePayload.get("bot"), "Bot DICE_ROLLED has bot=true");
                assertEquals("BOT_ROLL", botDicePayload.get("code"), "Bot DICE_ROLLED has code=BOT_ROLL");

                Map<String, Object> turnChangedMsg = awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 5000);
                assertNotNull(turnChangedMsg.get("payload"), "Bot TURN_CHANGED received");

                // Verify latest snapshot after bot turn has fresh deadline & [Bot] log
                Map<String, Object> postBotPayload = awaitSnapshotMatching(c1, topicDest, s -> {
                    Object logsObj = s.get("logs");
                    if (!(logsObj instanceof List<?> curLogs)) {
                        return false;
                    }
                    boolean hasBotLog = curLogs.stream().anyMatch(l -> String.valueOf(l).contains("[Bot]"));
                    long deadline = ((Number) s.get("turnDeadlineEpochMs")).longValue();
                    return hasBotLog && deadline > 0L;
                }, 8000);
                assertTrue(((Number) postBotPayload.get("turnDeadlineEpochMs")).longValue() > 0L,
                        "Post-bot snapshot turnDeadlineEpochMs > 0 (got=" + postBotPayload.get("turnDeadlineEpochMs")
                                + ", phase=" + postBotPayload.get("phase")
                                + ", turnId=" + postBotPayload.get("turnId")
                                + ", roomStatus=" + postBotPayload.get("roomStatus") + ")");
                @SuppressWarnings("unchecked")
                List<Object> botLogs = (List<Object>) postBotPayload.get("logs");
                assertTrue(botLogs.stream().anyMatch(l -> String.valueOf(l).contains("hết giờ lượt #")),
                        "Snapshot logs contain timeout entry");
                assertTrue(botLogs.stream().anyMatch(l -> String.valueOf(l).contains("[Bot]")),
                        "Snapshot logs contain [Bot] entry");
            }
        }
    }

    // =========================================================================
    // SUITE E: REGRESSION SUITE (GO, JAIL, BOT CONCURRENCY, UPGRADE, LEAVE, WS)
    // =========================================================================

    private void testSuiteE_GoLandingAndNegativeSteps() {
        GameRoom room = new GameRoom("suite-e-go", "GO Room", 2);
        Player p = new Player("e-go-1", "GO Tester", 1_500_000);

        // 35 + 5 -> 0: move() must NOT award $200,000; GoTile.onLand() awards $200,000 once.
        p.setPosition(35);
        p.move(5);
        assertEquals(0, p.getPosition(), "35 + 5 wraps to 0");
        assertEquals(1_500_000, p.getMoney(), "Landing directly on GO does not award $200,000 inside move()");
        new GoTile(0, "GO").onLand(p, room);
        assertEquals(1_700_000, p.getMoney(), "Total GO reward on 35+5->0 is $200,000 (not $400,000)");

        // 35 + 7 -> 2: passing GO strictly awards +$200,000 in move()
        p.setPosition(35);
        p.move(7);
        assertEquals(2, p.getPosition(), "35 + 7 wraps to 2");
        assertEquals(1_900_000, p.getMoney(), "Passing GO (35+7->2) awards +$200,000");

        // Negative steps must award $0
        p.setPosition(5);
        p.move(-10);
        assertEquals(35, p.getPosition(), "5 - 10 wraps to 35");
        assertEquals(1_900_000, p.getMoney(), "Negative steps award $0");

        // IN_JAIL player moving must not receive GO bonus
        p.sendToJail(10);
        p.move(35);
        assertEquals(1_900_000, p.getMoney(), "IN_JAIL move awards $0 GO bonus");
    }

    private void testSuiteE_BankruptcyNullResetAndUnmodifiableOwnedProps() {
        Player p = new Player("e-bk-1", "Bankrupt Tester", 1_500_000);
        StreetProperty s1 = new StreetProperty(1, "Phố Huế", 60_000, "BROWN", 10_000);
        StreetProperty s2 = new StreetProperty(3, "Hàng Bài", 60_000, "BROWN", 12_000);
        p.buyProperty(s1);
        p.buyProperty(s2);

        s1.setHouseCount(2);
        s1.setMortgaged(true);
        s2.setHasHotel(true);
        s2.setMortgaged(false);

        boolean threwUnsupported = false;
        try {
            p.getOwnedProperties().add(s1);
        } catch (UnsupportedOperationException expected) {
            threwUnsupported = true;
        }
        assertTrue(threwUnsupported, "Player.getOwnedProperties() must be unmodifiable");

        p.declareBankruptcy(null);
        assertEquals(PlayerStatus.BANKRUPT, p.getStatus(), "Player becomes BANKRUPT");
        assertTrue(p.getOwnedProperties().isEmpty(), "Owned properties cleared on bankruptcy");

        assertTrue(s1.getOwner() == null, "s1 owner cleared");
        assertFalse(s1.isMortgaged(), "s1 mortgaged flag reset");
        assertEquals(0, s1.getHouseCount(), "s1 houseCount reset to 0");
        assertFalse(s1.isHasHotel(), "s1 hasHotel reset to false");

        assertTrue(s2.getOwner() == null, "s2 owner cleared");
        assertFalse(s2.isMortgaged(), "s2 mortgaged flag reset");
        assertEquals(0, s2.getHouseCount(), "s2 houseCount reset to 0");
        assertFalse(s2.isHasHotel(), "s2 hasHotel reset to false");
    }

    private void testSuiteE_JailMechanicsAndPayBailReclaim() {
        // 1. Rolling in Jail for 3 turns -> auto-bail ($50,000) on 3rd turn
        GameRoom r1 = new GameRoom("e-jail-1", "Jail Roll Room", 2);
        Player p1 = new Player("j1", "Prisoner 1", 1_500_000);
        Player p2 = new Player("j2", "Guard 2", 1_500_000);
        r1.addPlayer(p1);
        r1.addPlayer(p2);
        GameEngine e1 = new GameEngine(r1);
        assertTrue(e1.startGame(), "Start r1");

        p1.sendToJail(10);
        for (int i = 1; i <= 2; i++) {
            assertEquals(p1, r1.getCurrentPlayer(), "p1 turn " + i);
            r1.setForcedDiceValue(3); // forced -> isDouble() == false
            assertTrue(e1.rollDice("e-jail-1", p1.getId(), r1.getTurnId(), "jr-" + i).isSuccess(), "p1 jail roll " + i);
            assertEquals(PlayerStatus.IN_JAIL, p1.getStatus(), "p1 stays IN_JAIL after roll " + i);

            assertEquals(p2, r1.getCurrentPlayer(), "p2 turn " + i);
            r1.setForcedDiceValue(3);
            assertTrue(e1.rollDice("e-jail-1", p2.getId(), r1.getTurnId(), "p2r-" + i).isSuccess(), "p2 roll " + i);
            assertTrue(e1.endTurn("e-jail-1", p2.getId(), r1.getTurnId(), "p2e-" + i).isSuccess(), "p2 end " + i);
        }
        assertEquals(p1, r1.getCurrentPlayer(), "p1 turn 3");
        r1.setForcedDiceValue(3); // lands on index 13 (StreetProperty, unowned)
        assertTrue(e1.rollDice("e-jail-1", p1.getId(), r1.getTurnId(), "jr-3").isSuccess(), "p1 jail roll 3");
        assertEquals(PlayerStatus.ACTIVE, p1.getStatus(), "p1 auto-bailed on 3rd jail roll");
        assertEquals(1_450_000, p1.getMoney(), "p1 paid $50,000 auto-bail on 3rd jail roll");

        // 2. Skipping 3 turns in Jail -> auto-bail ($50,000) on 3rd skip
        GameRoom r2 = new GameRoom("e-jail-2", "Jail Skip Room", 2);
        Player s1 = new Player("js1", "Skipper 1", 1_500_000);
        Player s2 = new Player("js2", "Other 2", 1_500_000);
        r2.addPlayer(s1);
        r2.addPlayer(s2);
        GameEngine e2 = new GameEngine(r2);
        assertTrue(e2.startGame(), "Start r2");

        s1.sendToJail(10);
        for (int i = 1; i <= 2; i++) {
            assertTrue(e2.endTurn("e-jail-2", s1.getId(), r2.getTurnId(), "skip-" + i).isSuccess(), "s1 skip " + i);
            assertEquals(PlayerStatus.IN_JAIL, s1.getStatus(), "s1 stays IN_JAIL after skip " + i);
            r2.setForcedDiceValue(3);
            assertTrue(e2.rollDice("e-jail-2", s2.getId(), r2.getTurnId(), "s2r-" + i).isSuccess(), "s2 roll " + i);
            assertTrue(e2.endTurn("e-jail-2", s2.getId(), r2.getTurnId(), "s2e-" + i).isSuccess(), "s2 end " + i);
        }
        assertTrue(e2.endTurn("e-jail-2", s1.getId(), r2.getTurnId(), "skip-3").isSuccess(), "s1 skip 3");
        assertEquals(PlayerStatus.ACTIVE, s1.getStatus(), "s1 auto-bailed on 3rd skip");
        assertEquals(1_450_000, s1.getMoney(), "s1 paid $50,000 auto-bail on 3rd skip");

        // 2b. Skipping 3 turns in Jail with < $50,000 -> BANKRUPT (s2 is current player after s1's 3rd skip)
        s2.deductMoney(s2.getMoney() - 20_000);
        s2.sendToJail(10);
        for (int i = 1; i <= 2; i++) {
            assertTrue(e2.endTurn("e-jail-2", s2.getId(), r2.getTurnId(), "s2skip-" + i).isSuccess(), "s2 skip " + i);
            r2.setForcedDiceValue(3);
            assertTrue(e2.rollDice("e-jail-2", s1.getId(), r2.getTurnId(), "s1r-" + i).isSuccess(), "s1 roll " + i);
            assertTrue(e2.endTurn("e-jail-2", s1.getId(), r2.getTurnId(), "s1e-" + i).isSuccess(), "s1 end " + i);
        }
        assertTrue(e2.endTurn("e-jail-2", s2.getId(), r2.getTurnId(), "s2skip-3").isSuccess(), "s2 skip 3");
        assertEquals(PlayerStatus.BANKRUPT, s2.getStatus(), "s2 bankrupt when unable to pay 3rd-turn auto-bail");
        assertEquals(RoomStatus.FINISHED, r2.getStatus(), "r2 finished after s2 bankruptcy");

        // 3. Bot in Jail escapes/advances without getting stuck
        GameRoom r3 = new GameRoom("e-jail-3", "Bot Jail Room", 2);
        Player b1 = new Player("jb1", "Bot Prisoner", 1_500_000);
        Player b2 = new Player("jb2", "Human Peer", 1_500_000);
        b1.setBot(true);
        r3.addPlayer(b1);
        r3.addPlayer(b2);
        GameEngine e3 = new GameEngine(r3);
        assertTrue(e3.startGame(), "Start r3");
        b1.sendToJail(10);
        int turnBeforeBot = r3.getTurnId();
        BotController.processBotTurn(e3);
        assertTrue(r3.getTurnId() > turnBeforeBot, "Bot in Jail advances turn instead of getting stuck");
        assertEquals(b2, r3.getCurrentPlayer(), "Turn passes to b2 after bot jail turn");

        // 4. payBail reclaims human control from TIMEOUT
        GameRoom r4 = new GameRoom("e-jail-4", "Bail Timeout Room", 2);
        Player h1 = new Player("jh1", "Timed Out Prisoner", 1_500_000);
        Player h2 = new Player("jh2", "Peer", 1_500_000);
        r4.addPlayer(h1);
        r4.addPlayer(h2);
        GameEngine e4 = new GameEngine(r4);
        assertTrue(e4.startGame(), "Start r4");
        h1.sendToJail(10);
        int tid = r4.getTurnId();
        assertTrue(e4.handleTimeout("e-jail-4", h1.getId(), tid, "to-jail").isSuccess(), "Timeout triggered");
        assertTrue(e4.isBotTurnActive("e-jail-4", h1.getId(), tid), "Bot control active during TIMEOUT");
        ActionResult bailRes = e4.payBail("e-jail-4", h1.getId(), tid, "bail-reclaim");
        assertTrue(bailRes.isSuccess(), "payBail succeeds during TIMEOUT");
        assertFalse(e4.isBotTurnActive("e-jail-4", h1.getId(), tid), "payBail reclaims human control from TIMEOUT");
        assertEquals(PlayerStatus.ACTIVE, h1.getStatus(), "h1 is ACTIVE after payBail");
        assertEquals(1_450_000, h1.getMoney(), "h1 paid $50,000 bail");
    }

    private void testSuiteE_ConcurrentBotAndHumanNoDeadlock() throws Exception {
        GameRoom room = new GameRoom("e-conc", "Concurrency Room", 2);
        Player bot = new Player("c-bot", "Bot", 1_500_000);
        bot.setBot(true);
        Player human = new Player("c-hum", "Human", 1_500_000);
        room.addPlayer(bot);
        room.addPlayer(human);
        GameEngine engine = new GameEngine(room);
        assertTrue(engine.startGame(), "Start concurrency room");

        List<Throwable> errors = new CopyOnWriteArrayList<>();
        Thread botThread = new Thread(() -> {
            try {
                for (int i = 0; i < 120 && room.getStatus() == RoomStatus.PLAYING; i++) {
                    BotController.processBotTurn(engine);
                    Thread.yield();
                }
            } catch (Throwable t) {
                errors.add(t);
            }
        }, "test-bot-thread");

        Thread humanThread = new Thread(() -> {
            try {
                for (int i = 0; i < 120 && room.getStatus() == RoomStatus.PLAYING; i++) {
                    int tid = room.getTurnId();
                    engine.rollDice("e-conc", human.getId(), tid, "hr-" + i);
                    engine.buyProperty("e-conc", human.getId(), tid, "hb-" + i);
                    engine.endTurn("e-conc", human.getId(), tid, "he-" + i);
                    // Concurrent snapshot-style reads on room/board
                    room.getPlayers();
                    room.getCurrentPlayer();
                    room.getBoard().getTiles();
                    Thread.yield();
                }
            } catch (Throwable t) {
                errors.add(t);
            }
        }, "test-human-thread");

        botThread.start();
        humanThread.start();
        botThread.join(5000);
        humanThread.join(5000);

        assertFalse(botThread.isAlive(), "Bot thread finished without deadlock");
        assertFalse(humanThread.isAlive(), "Human thread finished without deadlock");
        assertTrue(errors.isEmpty(), "No exceptions during concurrent Bot + human execution");
    }

    private void testSuiteE_StompUpgradeProperty() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser p1 = registerViaRest(port, "upgP1", "pass1234", "Upgrade Host");
            AuthUser p2 = registerViaRest(port, "upgP2", "pass1234", "Upgrade Guest");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Upgrade Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "p2 joins");

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null);
                 StompWsClient c2 = new StompWsClient("127.0.0.1", port, "/ws", null)) {

                assertEquals("CONNECTED", c1.connectAndExpectFrame("Bearer " + p1.token, 4000).command, "c1 CONNECTED");
                assertEquals("CONNECTED", c2.connectAndExpectFrame("Bearer " + p2.token, 4000).command, "c2 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                awaitGameSnapshot(c1, topicDest, 8000);
                c2.subscribe("sub-2", topicDest);
                awaitGameSnapshot(c2, topicDest, 8000);

                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                        "Start -> 200");
                awaitTopicMessageOfType(c1, topicDest, "GAME_STARTED", 4000);
                awaitGameSnapshot(c1, topicDest, 4000);
                awaitTopicMessageOfType(c2, topicDest, "GAME_STARTED", 4000);
                awaitGameSnapshot(c2, topicDest, 4000);
                Map<String, Object> snap = completeOrderRoll(roomId, topicDest, List.of(c1, c2), List.of(c1, c2)).get(0);

                boolean upgraded = false;
                for (int step = 0; step < 24 && !upgraded; step++) {
                    String curId = (String) snap.get("currentPlayerId");
                    int tid = ((Number) snap.get("turnId")).intValue();
                    StompWsClient activeClient = p1.userId.equals(curId) ? c1 : c2;

                    Map<String, Object> curPlayerObj = findPlayerInSnapshot(snap, curId);
                    if ("IN_JAIL".equals(curPlayerObj.get("status"))) {
                        activeClient.send("/app/room/" + roomId + "/pay-bail", "{\"turnId\":" + tid + "}");
                        snap = awaitSnapshotMatching(c1, topicDest,
                                s -> !"IN_JAIL".equals(findPlayerInSnapshot(s, curId).get("status")), 4000);
                    }

                    final int rollTid = tid;
                    activeClient.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + tid + "}");
                    snap = awaitSnapshotMatching(c1, topicDest,
                            s -> !"AWAITING_ROLL".equals(s.get("phase"))
                                    || ((Number) s.get("turnId")).intValue() > rollTid
                                    || "FINISHED".equals(s.get("roomStatus")), 4000);
                    if (!"AWAITING_DECISION".equals(snap.get("phase"))) {
                        continue;
                    }

                    int pos = findPlayerPosition(snap, curId);
                    Map<String, Object> tile = findTile(snap, pos);
                    Object ownerId = tile.get("ownerId");
                    long price = tile.get("price") instanceof Number ? ((Number) tile.get("price")).longValue() : 0L;
                    long money = ((Number) findPlayerInSnapshot(snap, curId).get("money")).longValue();
                    if ("STREET".equals(tile.get("type"))
                            && (ownerId == null || "".equals(ownerId))
                            && price > 0 && money >= price) {
                        activeClient.send("/app/room/" + roomId + "/buy-property",
                                "{\"turnId\":" + tid + ",\"tileIndex\":" + pos + "}");
                        awaitTopicMessageOfType(c1, topicDest, "PROPERTY_BOUGHT", 4000);
                        snap = awaitSnapshotMatching(c1, topicDest,
                                s -> curId.equals(findTile(s, pos).get("ownerId")), 4000);

                        activeClient.send("/app/room/" + roomId + "/upgrade-property",
                                "{\"turnId\":" + tid + ",\"tileIndex\":" + pos + "}");
                        Map<String, Object> upgMsg = awaitTopicMessageOfType(c1, topicDest, "PROPERTY_UPGRADED", 4000);
                        Map<String, Object> upgPayload = MiniJson.parseObject((String) upgMsg.get("payload"));
                        assertEquals(1, ((Number) upgPayload.get("houseCount")).intValue(), "PROPERTY_UPGRADED houseCount == 1");

                        snap = awaitSnapshotMatching(c1, topicDest,
                                s -> ((Number) findTile(s, pos).get("houseCount")).intValue() == 1, 4000);
                        Map<String, Object> upgradedTile = findTile(snap, pos);
                        assertEquals(1, ((Number) upgradedTile.get("houseCount")).intValue(),
                                "Snapshot tile houseCount == 1 after upgrade");
                        upgraded = true;
                        break;
                    }

                    activeClient.send("/app/room/" + roomId + "/end-turn", "{\"turnId\":" + tid + "}");
                    snap = awaitSnapshotMatching(c1, topicDest,
                            s -> "AWAITING_ROLL".equals(s.get("phase")) || "FINISHED".equals(s.get("roomStatus")), 4000);
                }
                assertTrue(upgraded, "Successfully landed on, bought, and upgraded a StreetProperty via STOMP");
            }
        }
    }

    private void testSuiteE_MidGameLeaveSurrenderAndFinish() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser p1 = registerViaRest(port, "lvP1", "pass1234", "Leave Host");
            AuthUser p2 = registerViaRest(port, "lvP2", "pass1234", "Leave Guest");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Surrender Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "p2 joins");

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null);
                 StompWsClient c2 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", c1.connectAndExpectFrame("Bearer " + p1.token, 4000).command, "c1 CONNECTED");
                assertEquals("CONNECTED", c2.connectAndExpectFrame("Bearer " + p2.token, 4000).command, "c2 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                awaitGameSnapshot(c1, topicDest, 4000);

                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                        "Start -> 200");
                awaitTopicMessageOfType(c1, topicDest, "GAME_STARTED", 4000);
                awaitGameSnapshot(c1, topicDest, 4000);
                Map<String, Object> snap = completeOrderRoll(roomId, topicDest, List.of(c1, c2), List.of(c1)).get(0);

                // Have current player buy a property if possible before p1 detaches & surrenders
                Integer boughtTileIdx = null;
                String curId = (String) snap.get("currentPlayerId");
                StompWsClient curClient = p1.userId.equals(curId) ? c1 : c2;
                int tid = ((Number) snap.get("turnId")).intValue();
                curClient.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + tid + "}");
                snap = awaitGameSnapshot(c1, topicDest, 4000);
                if ("AWAITING_DECISION".equals(snap.get("phase")) && p1.userId.equals(curId)) {
                    int pos = findPlayerPosition(snap, p1.userId);
                    Map<String, Object> tile = findTile(snap, pos);
                    if (tile.get("ownerId") == null && tile.get("price") instanceof Number
                            && ((Number) tile.get("price")).intValue() > 0) {
                        c1.send("/app/room/" + roomId + "/buy-property",
                                "{\"turnId\":" + tid + ",\"tileIndex\":" + pos + "}");
                        awaitTopicMessageOfType(c1, topicDest, "PROPERTY_BOUGHT", 4000);
                        awaitGameSnapshot(c1, topicDest, 4000);
                        boughtTileIdx = pos;
                    }
                }

                // Mid-game POST /leave by p1 detaches WITHOUT surrendering
                HttpResponse leaveRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/leave", h1, "{}");
                assertEquals(200, leaveRes.statusCode, "Mid-game leave -> 200");
                assertEquals("ROOM_DETACHED", MiniJson.parseObject(leaveRes.body).get("type"), "Mid-game leave returns ROOM_DETACHED");

                HttpResponse stillPlayingSnapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", h2, null);
                assertEquals(200, stillPlayingSnapRes.statusCode, "Still playing snapshot -> 200");
                Map<String, Object> stillPlayingSnap = MiniJson.parseObject((String) MiniJson.parseObject(stillPlayingSnapRes.body).get("payload"));
                assertEquals("PLAYING", stillPlayingSnap.get("roomStatus"), "Room remains PLAYING after detach");

                // Mid-game POST /surrender by p1 surrenders p1 and finishes the 2-player match
                HttpResponse surrRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/surrender", h1, "{}");
                assertEquals(200, surrRes.statusCode, "Mid-game surrender -> 200");
                assertEquals("PLAYER_SURRENDERED", MiniJson.parseObject(surrRes.body).get("type"), "Surrender returns PLAYER_SURRENDERED");

                awaitTopicMessageOfType(c1, topicDest, "GAME_FINISHED", 4000);

                HttpResponse finalSnapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", h2, null);
                assertEquals(200, finalSnapRes.statusCode, "Final snapshot -> 200");
                Map<String, Object> finalSnap = MiniJson.parseObject((String) MiniJson.parseObject(finalSnapRes.body).get("payload"));
                assertEquals("FINISHED", finalSnap.get("roomStatus"), "Room status is FINISHED after 2-player surrender");

                if (boughtTileIdx != null) {
                    Map<String, Object> clearedTile = findTile(finalSnap, boughtTileIdx);
                    assertTrue(clearedTile.get("ownerId") == null, "Surrendered player's property ownership cleared");
                }
            }
        }
    }

    private void testSuiteE_StompHeartbeatReconnectAuthAndProdJwt() throws Exception {
        // 1. PROD GatewayConfig rejects missing or default JWT_SECRET
        boolean threwMissingJwt = false;
        try {
            GatewayConfig.fromArgsAndEnv(new String[]{"--mode=prod", "--secret=prod-origin-secret"}, Map.of(), null);
        } catch (IllegalArgumentException expected) {
            threwMissingJwt = true;
        }
        assertTrue(threwMissingJwt, "PROD GatewayConfig rejects missing JWT_SECRET");

        boolean threwDefaultJwt = false;
        try {
            GatewayConfig.fromArgsAndEnv(
                    new String[]{"--mode=prod", "--secret=prod-origin-secret", "--jwt-secret=" + GatewayConfig.DEFAULT_JWT_SECRET},
                    Map.of(),
                    null);
        } catch (IllegalArgumentException expected) {
            threwDefaultJwt = true;
        }
        assertTrue(threwDefaultJwt, "PROD GatewayConfig rejects default JWT_SECRET");

        GatewayConfig validProd = GatewayConfig.fromArgsAndEnv(
                new String[]{"--mode=prod", "--secret=prod-origin-secret", "--jwt-secret=CustomProdJwtSecretKey2026Strong"},
                Map.of(),
                null);
        assertEquals("prod", validProd.getMode(), "Valid PROD GatewayConfig accepted");

        // 2. STOMP Heartbeat negotiation, non-member subscribe ERROR, and WS disconnect/reconnect snapshot recovery
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser p1 = registerViaRest(port, "hbP1", "pass1234", "HB Host");
            AuthUser p2 = registerViaRest(port, "hbP2", "pass1234", "HB Guest");
            AuthUser p3 = registerViaRest(port, "hbP3", "pass1234", "HB Outsider");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"WS Resilience Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "p2 joins");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                    "Start -> 200");

            String topicDest = "/topic/room/" + roomId;

            // Non-member subscribe rejected with STOMP ERROR
            try (StompWsClient outsider = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                StompFrame conn = outsider.connectAndExpectFrame("Bearer " + p3.token, "10000,10000", 4000);
                assertEquals("CONNECTED", conn.command, "Outsider CONNECTED");
                String hb = conn.headers.get("heart-beat");
                assertNotNull(hb, "CONNECTED includes heart-beat header");
                assertFalse("0,0".equals(hb), "Negotiated heart-beat is non-zero for 10000,10000: " + hb);

                outsider.subscribe("sub-outsider", topicDest);
                StompFrame err = outsider.awaitAndConsume(f -> "ERROR".equals(f.command), 4000);
                assertNotNull(err, "Non-member subscribe receives STOMP ERROR");
                assertTrue(err.body != null && err.body.contains("FORBIDDEN_SUBSCRIPTION"),
                        "STOMP ERROR body indicates FORBIDDEN_SUBSCRIPTION");
            }

            // Mid-game WS disconnect & reconnect with snapshot recovery
            int initialTurnId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                StompFrame conn1 = c1.connectAndExpectFrame("Bearer " + p1.token, "10000,10000", 4000);
                assertEquals("CONNECTED", conn1.command, "c1 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                Map<String, Object> snap1 = awaitGameSnapshot(c1, topicDest, 4000);
                initialTurnId = ((Number) snap1.get("turnId")).intValue();
            } // c1 disconnects here

            try (StompWsClient c1Reconnect = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                StompFrame conn2 = c1Reconnect.connectAndExpectFrame("Bearer " + p1.token, "10000,10000", 4000);
                assertEquals("CONNECTED", conn2.command, "c1Reconnect CONNECTED");
                c1Reconnect.subscribe("sub-rec", topicDest);
                Map<String, Object> recoveredSnap = awaitGameSnapshot(c1Reconnect, topicDest, 4000);
                assertEquals(roomId, recoveredSnap.get("roomId"), "Reconnected snapshot roomId matches");
                assertEquals(initialTurnId, ((Number) recoveredSnap.get("turnId")).intValue(),
                        "Reconnected snapshot turnId matches");
                assertEquals("PLAYING", recoveredSnap.get("roomStatus"), "Reconnected snapshot status is PLAYING");
            }
        }
    }

    private void testSuiteE_TimeoutInAwaitingDecisionAndEnsureBotResolved() throws Exception {
        // 1. Engine-level: timeout in AWAITING_DECISION (unowned property & doubles) + ensureBotTurnResolved
        GameRoom room = new GameRoom("e-to-dec", "Timeout Decision Room", 2);
        Player p1 = new Player("td1", "Human 1", 1_500_000);
        Player p2 = new Player("td2", "Human 2", 1_500_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        GameEngine engine = new GameEngine(room);
        assertTrue(engine.startGame(), "Start timeout-decision room");

        // Land on unowned property (index 3) -> AWAITING_DECISION
        room.setForcedDiceValue(3);
        int turn1 = room.getTurnId();
        assertTrue(engine.rollDice("e-to-dec", p1.getId(), turn1, "td-r1").isSuccess(), "Roll into AWAITING_DECISION");
        assertEquals("AWAITING_DECISION", engine.getEffectivePhase().name(),
                "Effective phase is AWAITING_DECISION");

        // Timeout while in AWAITING_DECISION
        assertTrue(engine.handleTimeout("e-to-dec", p1.getId(), turn1, "td-to1").isSuccess(),
                "Timeout succeeds in AWAITING_DECISION");
        assertEquals("TIMEOUT", engine.getCurrentPhase().name(), "Current phase is TIMEOUT");
        assertTrue(engine.isBotControlActive(), "Bot control active after timeout");
        assertEquals("AWAITING_DECISION", engine.getEffectivePhase().name(),
                "getEffectivePhase() preserves AWAITING_DECISION (never TIMEOUT)");

        BotController.processBotTurn(engine);
        assertEquals(p2, room.getCurrentPlayer(), "Bot completes decision and advances turn to p2");
        assertFalse(engine.isBotControlActive(), "Bot control cleared after turn advance");

        // Trigger timeout on p2 and verify ensureBotTurnResolved recovers stuck turn
        int turn2 = room.getTurnId();
        assertTrue(engine.handleTimeout("e-to-dec", p2.getId(), turn2, "td-to2").isSuccess(), "Timeout on p2");
        assertTrue(engine.ensureBotTurnResolved("e-to-dec", turn2), "ensureBotTurnResolved recovers stuck turn");
        assertEquals(p1, room.getCurrentPlayer(), "Turn recovered back to p1");
        assertFalse(engine.isBotControlActive(), "Bot control cleared after ensureBotTurnResolved");

        // 2. Live Gateway + STOMP: timeout during AWAITING_DECISION reports valid actionPhase (never TIMEOUT)
        try (GatewayHarness gw = startGatewayWithTurnTimeout("dev", null, 1)) {
            int port = gw.port;
            AuthUser u1 = registerViaRest(port, "tdWs1", "pass1234", "TD Host");
            AuthUser u2 = registerViaRest(port, "tdWs2", "pass1234", "TD Guest");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"TD WS Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "u2 joins");

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", c1.connectAndExpectFrame("Bearer " + u1.token, 4000).command, "c1 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                awaitGameSnapshot(c1, topicDest, 4000);

                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                        "Start -> 200");
                awaitTopicMessageOfType(c1, topicDest, "GAME_STARTED", 4000);
                awaitGameSnapshot(c1, topicDest, 4000);
                Map<String, Object> snap;
                try (StompWsClient c2Tmp = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                    assertEquals("CONNECTED", c2Tmp.connectAndExpectFrame("Bearer " + u2.token, 4000).command, "c2Tmp CONNECTED");
                    snap = completeOrderRoll(roomId, topicDest, List.of(c1, c2Tmp), List.of(c1)).get(0);
                }

                // Roll until we reach AWAITING_DECISION (or timeout triggers on AWAITING_ROLL and advances)
                boolean testedDecisionTimeout = false;
                for (int i = 0; i < 12 && !testedDecisionTimeout; i++) {
                    String curId = (String) snap.get("currentPlayerId");
                    int tid = ((Number) snap.get("turnId")).intValue();
                    if (u1.userId.equals(curId)) {
                        final int rollTid = tid;
                        c1.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + tid + "}");
                        snap = awaitSnapshotMatching(c1, topicDest,
                                s -> !"AWAITING_ROLL".equals(s.get("phase"))
                                        || ((Number) s.get("turnId")).intValue() > rollTid, 4000);
                    }
                    if ("AWAITING_DECISION".equals(snap.get("actionPhase"))) {
                        int decisionTid = ((Number) snap.get("turnId")).intValue();
                        // Let 1s timer expire in AWAITING_DECISION
                        Map<String, Object> toMsg = awaitTopicMessageOfType(c1, topicDest, "TURN_TIMED_OUT", 5000);
                        Map<String, Object> toPayload = MiniJson.parseObject((String) toMsg.get("payload"));
                        assertNotNull(toPayload.get("actionPhase"), "TURN_TIMED_OUT includes actionPhase");
                        assertFalse("TIMEOUT".equals(toPayload.get("actionPhase")),
                                "TURN_TIMED_OUT actionPhase is never TIMEOUT");

                        Map<String, Object> tcMsg = awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 5000);
                        Map<String, Object> tcPayload = MiniJson.parseObject((String) tcMsg.get("payload"));
                        int extraRolls = 0;
                        while ("EXTRA_ROLL".equals(tcPayload.get("code")) && extraRolls++ < 3) {
                            tcMsg = awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 5000);
                            tcPayload = MiniJson.parseObject((String) tcMsg.get("payload"));
                        }
                        int newTid = ((Number) tcPayload.get("newTurnId")).intValue();
                        assertTrue(newTid > decisionTid,
                                "Bot advances turn after AWAITING_DECISION timeout");
                        assertFalse("TIMEOUT".equals(tcPayload.get("phase")),
                                "TURN_CHANGED phase is never TIMEOUT");

                        Map<String, Object> postPayload = awaitSnapshotMatching(c1, topicDest,
                                s -> ((Number) s.get("turnId")).intValue() >= newTid, 5000);
                        assertFalse("TIMEOUT".equals(postPayload.get("actionPhase")),
                                "Snapshot actionPhase is never TIMEOUT");
                        testedDecisionTimeout = true;
                        break;
                    } else {
                        // Wait for turn to advance
                        Map<String, Object> tcMsg = awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 5000);
                        Map<String, Object> tcPayload = MiniJson.parseObject((String) tcMsg.get("payload"));
                        int nextTid = ((Number) tcPayload.get("newTurnId")).intValue();
                        snap = awaitSnapshotMatching(c1, topicDest,
                                s -> ((Number) s.get("turnId")).intValue() >= nextTid
                                        && "AWAITING_ROLL".equals(s.get("phase")), 5000);
                    }
                }
                assertTrue(testedDecisionTimeout, "Verified live STOMP timeout during AWAITING_DECISION");
            }
        }
    }

    private void testSuiteE_DedicatedBotAutoPlaysWithoutWaiting30s() throws Exception {
        GameRoom room = new GameRoom("e-ded-bot", "Dedicated Bot Room", 2);
        Player human = new Player("db-hum", "Human", 1_500_000);
        Player bot = new Player("db-bot", "AI Bot", 1_500_000);
        bot.setBot(true);
        room.addPlayer(human);
        room.addPlayer(bot);

        GameEngine engine = new GameEngine(room);
        assertTrue(engine.startGame(), "Start dedicated bot room");

        List<String> eventTypes = new CopyOnWriteArrayList<>();
        CountDownLatch botTurnDone = new CountDownLatch(1);
        engine.addEventListener(evt -> {
            eventTypes.add(evt.getType().name());
            if (evt.getType() == EngineEvent.Type.TURN_ENDED && bot.getId().equals(evt.getPlayerId())) {
                botTurnDone.countDown();
            }
        });

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "test-dedicated-bot-timer");
            t.setDaemon(true);
            return t;
        });
        try {
            TurnTimerService timerService = new TurnTimerService(scheduler, 30);

            // Human plays turn 1 and ends turn -> now it is bot's turn
            int t1 = room.getTurnId();
            room.setForcedDiceValue(3);
            assertTrue(engine.rollDice("e-ded-bot", human.getId(), t1, "h-r1").isSuccess(), "Human rolls");
            assertTrue(engine.endTurn("e-ded-bot", human.getId(), t1, "h-e1").isSuccess(), "Human ends turn");
            assertEquals(bot, room.getCurrentPlayer(), "Now bot's turn");

            long startMs = System.currentTimeMillis();
            timerService.startTurnTimer("e-ded-bot", room.getTurnId(), engine);
            boolean completed = botTurnDone.await(5, TimeUnit.SECONDS);
            long elapsedMs = System.currentTimeMillis() - startMs;

            assertTrue(completed, "Dedicated bot auto-played without waiting 30s (elapsed=" + elapsedMs + "ms)");
            assertTrue(elapsedMs < 5000, "Dedicated bot completed in < 5s despite 30s timeout");
            assertFalse(eventTypes.contains("TURN_TIMED_OUT"), "Dedicated bot did not trigger TURN_TIMED_OUT");
            assertFalse(eventTypes.contains("BOT_TAKEOVER"), "Dedicated bot did not trigger BOT_TAKEOVER");
            assertEquals(human, room.getCurrentPlayer(), "Turn returned to human after dedicated bot turn");
        } finally {
            scheduler.shutdownNow();
        }
    }

    @SuppressWarnings("unchecked")
    private void testSuiteE_TimelineRentTableAndBotPositionSync() throws Exception {
        try (GatewayHarness gw = startGatewayWithTurnTimeout("dev", null, 1)) {
            int port = gw.port;
            AuthUser p1 = registerViaRest(port, "tlP1", "pass1234", "TL Host");
            AuthUser p2 = registerViaRest(port, "tlP2", "pass1234", "TL Guest");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Timeline Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");
            String topicDest = "/topic/room/" + roomId;

            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", c1.connectAndExpectFrame("Bearer " + p1.token, 4000).command, "c1 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                awaitGameSnapshot(c1, topicDest, 4000);

                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                        "p2 joins");
                assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                        "Start -> 200");
                awaitTopicMessageOfType(c1, topicDest, "GAME_STARTED", 4000);
                awaitGameSnapshot(c1, topicDest, 4000);
                try (StompWsClient c2Tmp = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                    assertEquals("CONNECTED", c2Tmp.connectAndExpectFrame("Bearer " + p2.token, 4000).command, "c2Tmp CONNECTED");
                    completeOrderRoll(roomId, topicDest, List.of(c1, c2Tmp), List.of(c1));
                }

                // Wait for 1s timeout -> Bot takes over and rolls
                Map<String, Object> botDiceMsg = awaitTopicMessageOfType(c1, topicDest, "DICE_ROLLED", 5000);
                Map<String, Object> botDice = MiniJson.parseObject((String) botDiceMsg.get("payload"));
                assertEquals(Boolean.TRUE, botDice.get("bot"), "Bot DICE_ROLLED has bot=true");
                assertNotNull(botDice.get("fromPosition"), "DICE_ROLLED has fromPosition");
                assertNotNull(botDice.get("newPosition"), "DICE_ROLLED has newPosition");
                assertNotNull(botDice.get("finalPosition"), "DICE_ROLLED has finalPosition");
                int newPos = ((Number) botDice.get("newPosition")).intValue();

                awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 5000);

                // Verify TIMELINE_APPENDED broadcasts
                List<Map<String, Object>> appended = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    Map<String, Object> msg = awaitTopicMessageOfTypeOrNull(c1, topicDest, "TIMELINE_APPENDED", 400);
                    if (msg == null) break;
                    appended.add(MiniJson.parseObject((String) msg.get("payload")));
                }
                assertTrue(appended.size() >= 3, "Received TIMELINE_APPENDED broadcasts (got " + appended.size() + ")");
                long prevId = -1;
                long prevTs = -1;
                for (Map<String, Object> entry : appended) {
                    long id = ((Number) entry.get("id")).longValue();
                    long ts = ((Number) entry.get("ts")).longValue();
                    assertTrue(id > prevId, "TIMELINE_APPENDED id strictly increasing");
                    assertTrue(ts >= prevTs, "TIMELINE_APPENDED ts monotonic");
                    prevId = id;
                    prevTs = ts;
                }

                // Verify REST snapshot timeline, Asia/Ho_Chi_Minh legacy logs, Bot dice log & rentTable
                HttpResponse snapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", h1, null);
                assertEquals(200, snapRes.statusCode, "GET snapshot -> 200");
                Map<String, Object> snap = MiniJson.parseObject((String) MiniJson.parseObject(snapRes.body).get("payload"));

                List<Object> timeline = (List<Object>) snap.get("timeline");
                assertNotNull(timeline, "Snapshot includes timeline");
                assertTrue(timeline.size() >= 4, "Timeline has >= 4 entries");
                long tlPrevId = Long.MAX_VALUE;
                long tlPrevTs = Long.MAX_VALUE;
                int botRollLogCount = 0;
                int takeoverLogCount = 0;
                for (Object obj : timeline) {
                    Map<String, Object> e = (Map<String, Object>) obj;
                    long id = ((Number) e.get("id")).longValue();
                    long ts = ((Number) e.get("ts")).longValue();
                    String msg = String.valueOf(e.get("message"));
                    assertTrue(id < tlPrevId, "Snapshot timeline sorted newest-first (strictly decreasing id)");
                    assertTrue(ts <= tlPrevTs, "Snapshot timeline ts monotonic");
                    tlPrevId = id;
                    tlPrevTs = ts;
                    if (msg.contains("gieo ") && msg.contains("→ #" + newPos)) {
                        botRollLogCount++;
                        assertTrue(msg.startsWith("[Bot] "), "Bot roll log has [Bot] prefix: " + msg);
                    }
                    if (msg.startsWith("[Bot] Tiếp quản lượt")) {
                        takeoverLogCount++;
                    }
                }
                assertTrue(botRollLogCount >= 1, "Bot roll log matches newPosition Ô #" + newPos);
                assertEquals(1, takeoverLogCount, "Exactly 1 canonical BOT_TAKEOVER log for turn 1");

                // Verify legacy logs have [HH:mm:ss] in Asia/Ho_Chi_Minh
                List<Object> logs = (List<Object>) snap.get("logs");
                assertNotNull(logs, "Snapshot includes legacy logs");
                String vnHour = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                        .format(java.time.format.DateTimeFormatter.ofPattern("HH:"));
                assertTrue(String.valueOf(logs.get(0)).startsWith("[" + vnHour),
                        "Legacy logs formatted in Asia/Ho_Chi_Minh (" + logs.get(0) + ")");

                // Verify snapshot rentTable & taxAmount
                Map<String, Object> street1 = findTile(snap, 1);
                List<Object> streetRentTable = (List<Object>) street1.get("rentTable");
                assertNotNull(streetRentTable, "Street tile has rentTable");
                assertEquals(5, streetRentTable.size(), "Street rentTable has 5 entries");
                assertEquals(50_000, ((Number) street1.get("buildingCost")).intValue(), "Street 1 buildingCost == 50,000");

                Map<String, Object> rr5 = findTile(snap, 5);
                List<Object> rrTable = (List<Object>) rr5.get("rentTable");
                assertEquals(List.of(25_000L, 50_000L, 100_000L, 200_000L),
                        rrTable.stream().map(n -> ((Number) n).longValue()).toList(),
                        "Railroad rentTable == [25000, 50000, 100000, 200000]");

                Map<String, Object> util12 = findTile(snap, 12);
                List<Object> utilTable = (List<Object>) util12.get("rentTable");
                assertEquals(List.of(4_000L, 10_000L),
                        utilTable.stream().map(n -> ((Number) n).longValue()).toList(),
                        "Utility rentTable == [4000, 10000]");

                Map<String, Object> tax4 = findTile(snap, 4);
                assertTrue(((Number) tax4.get("taxAmount")).intValue() >= 75_000,
                        "Dynamic Income Tax >= $75,000 floor");
                Map<String, Object> tax38 = findTile(snap, 38);
                assertTrue(((Number) tax38.get("taxAmount")).intValue() >= 50_000,
                        "Dynamic Luxury Tax >= $50,000 floor");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void testSuiteE_AutoRentShieldStompAndSingleLog() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        TurnTimerService timerService = new TurnTimerService(
                Executors.newScheduledThreadPool(2, r -> {
                    Thread t = new Thread(r, "test-shield-timer");
                    t.setDaemon(true);
                    return t;
                }),
                30
        );
        RoomManagerService roomManager = new RoomManagerService(timerService);
        AuthRestController authController = new AuthRestController(userRepository, passwordEncoder, jwtProvider);
        RoomRestController roomController = new RoomRestController(roomManager);
        GameWebSocketController wsController = new GameWebSocketController();

        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository,
                roomManager, authController, roomController, wsController);
        server.start();
        try {
            int port = server.getPort();
            AuthUser p1 = registerViaRest(port, "shP1", "pass1234", "Shield User");
            AuthUser p2 = registerViaRest(port, "shP2", "pass1234", "Owner User");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                    "{\"roomName\":\"Shield Arena\",\"maxPlayers\":2}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "p2 joins");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                    "Start -> 200");

            GameRoom room = roomManager.getRoom(roomId);
            GameEngine engine = roomManager.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);
            Player firstPlayer = room.getCurrentPlayer();
            Player secondPlayer = room.getPlayers().stream()
                    .filter(p -> !p.getId().equals(firstPlayer.getId())).findFirst().orElseThrow();
            String firstToken = firstPlayer.getId().equals(p1.userId) ? p1.token : p2.token;
            String firstAuth = "Bearer " + firstToken;

            StreetProperty tile3 = (StreetProperty) room.getBoard().getTile(3);
            secondPlayer.buyProperty(tile3);
            firstPlayer.getInventory().addItem(new RentShieldItem());
            room.setForcedDiceValue(3); // firstPlayer lands on tile 3 owned by secondPlayer -> auto-consumes RENT_SHIELD

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", c1.connectAndExpectFrame(firstAuth, 4000).command, "c1 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                awaitGameSnapshot(c1, topicDest, 4000);

                c1.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + room.getTurnId() + "}");

                Map<String, Object> itemMsg = awaitTopicMessageOfType(c1, topicDest, "ITEM_USED", 4000);
                Map<String, Object> itemPayload = MiniJson.parseObject((String) itemMsg.get("payload"));
                assertEquals("RENT_SHIELD", itemPayload.get("itemId"), "ITEM_USED itemId == RENT_SHIELD");
                assertEquals(Boolean.TRUE, itemPayload.get("auto"), "ITEM_USED auto == true");
                assertEquals(3, ((Number) itemPayload.get("tileIndex")).intValue(), "ITEM_USED tileIndex == 3");
                assertEquals(1_500_000, firstPlayer.getMoney(), "Auto RENT_SHIELD blocked rent deduction");

                // Verify exactly 1 canonical log line for auto RENT_SHIELD in timeline
                HttpResponse snapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", h1, null);
                Map<String, Object> snap = MiniJson.parseObject((String) MiniJson.parseObject(snapRes.body).get("payload"));
                List<Object> timeline = (List<Object>) snap.get("timeline");
                long shieldLogs = timeline.stream()
                        .map(o -> String.valueOf(((Map<String, Object>) o).get("message")))
                        .filter(m -> m.contains("Khiên Hộ mệnh"))
                        .count();
                assertEquals(1L, shieldLogs, "Exactly 1 canonical log line for auto RENT_SHIELD");
            }
        } finally {
            server.stop();
            roomManager.shutdown();
        }
    }

    // =========================================================================
    // SUITE F: DEBT SETTLEMENT, UPGRADE RULES, PRE-ROLL ITEMS & BOT PACING
    // =========================================================================

    private void testSuiteF_RentDebtSellAndOversellRejected() {
        GameRoom room = new GameRoom("suite-f-rent", "Rent Debt Room", 2);
        Player p1 = new Player("f-p1", "Debtor", 1_500_000);
        Player p2 = new Player("f-p2", "Creditor", 1_500_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        room.setStatus(RoomStatus.PLAYING);

        StreetProperty tile1 = (StreetProperty) room.getBoard().getTile(1); // price 60k -> refund 30k
        p1.buyProperty(tile1);
        p1.deductMoney(p1.getMoney());
        p1.addMoney(10_000); // cash = 10k, liquidation = 30k, total = 40k
        StreetProperty tile3 = (StreetProperty) room.getBoard().getTile(3);
        p2.buyProperty(tile3);
        tile3.setHouseCount(1); // rent = 20_000

        GameEngine engine = new GameEngine(room);
        room.setForcedDiceValue(3);
        ActionResult rollRes = engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "act-1");
        assertEquals("DEBT_PENDING", rollRes.getCode(), "Insufficient cash with enough liquidation -> DEBT_PENDING");
        assertTrue(p1.hasPendingDebt(), "Player has pending debt");

        ActionResult endRes = engine.endTurn(room.getId(), p1.getId(), room.getTurnId(), "act-2");
        assertFalse(endRes.isSuccess(), "endTurn blocked during AWAITING_DEBT_SETTLEMENT");

        ActionResult sellRes = engine.sellProperty(room.getId(), p1.getId(), room.getTurnId(), 1, "act-3");
        assertTrue(sellRes.isSuccess(), "sellProperty succeeds: " + sellRes.getMessage());
        assertFalse(p1.hasPendingDebt(), "Debt cleared after selling");
        assertEquals(28_000, p1.getMoney(), "Debtor has 10k + 30k - 12k = 28k");

        ActionResult oversell = engine.sellProperty(room.getId(), p1.getId(), room.getTurnId(), 1, "act-4");
        assertFalse(oversell.isSuccess(), "Oversell rejected");
        assertEquals("INVALID_PHASE", oversell.getCode(), "Oversell returns INVALID_PHASE");
    }

    private void testSuiteF_AutoBankruptcyWhenInsufficientLiquidation() {
        GameRoom room = new GameRoom("suite-f-bankrupt", "Bankrupt Room", 2);
        Player p1 = new Player("f-b1", "Poor", 5_000);
        Player p2 = new Player("f-b2", "Rich", 1_500_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        room.setStatus(RoomStatus.PLAYING);

        StreetProperty tile3 = (StreetProperty) room.getBoard().getTile(3);
        p2.buyProperty(tile3);
        tile3.setHouseCount(1); // rent 20_000 > p1's 5_000 + 0 liquidation

        GameEngine engine = new GameEngine(room);
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "act-b1");
        assertEquals(PlayerStatus.BANKRUPT, p1.getStatus(), "p1 becomes BANKRUPT immediately when cash+liquidation < debt");
    }

    private void testSuiteF_TaxAndJailBailDebt() {
        GameRoom room1 = new GameRoom("suite-f-tax", "Tax Debt Room", 2);
        Player p1 = new Player("f-t1", "TaxDebtor", 1_500_000);
        Player p2 = new Player("f-t2", "Other", 1_500_000);
        room1.addPlayer(p1);
        room1.addPlayer(p2);
        room1.setStatus(RoomStatus.PLAYING);
        StreetProperty tile1 = (StreetProperty) room1.getBoard().getTile(1);
        p1.buyProperty(tile1); // refund 30k
        p1.deductMoney(p1.getMoney());
        p1.addMoney(60_000); // 60k cash + 30k refund = 90k >= 75k dynamic min tax
        GameEngine engine1 = new GameEngine(room1);
        room1.setForcedDiceValue(4); // Income Tax tile 4 (min $75,000)
        ActionResult taxRes = engine1.rollDice(room1.getId(), p1.getId(), room1.getTurnId(), "act-t1");
        assertEquals("DEBT_PENDING", taxRes.getCode(), "TaxTile insufficient cash -> DEBT_PENDING");
        assertTrue(p1.hasPendingDebt(), "Player has pending tax debt");
        assertEquals(75_000, p1.getPendingDebt(), "Pending debt is 75k min dynamic tax");

        GameRoom room2 = new GameRoom("suite-f-jail", "Jail Debt Room", 2);
        Player j1 = new Player("f-j1", "JailDebtor", 1_500_000);
        Player j2 = new Player("f-j2", "Other2", 1_500_000);
        room2.addPlayer(j1);
        room2.addPlayer(j2);
        room2.setStatus(RoomStatus.PLAYING);
        StreetProperty jTile1 = (StreetProperty) room2.getBoard().getTile(1);
        j1.buyProperty(jTile1); // refund 30k
        j1.deductMoney(j1.getMoney());
        j1.addMoney(30_000); // 30k + 30k = 60k >= 50k bail
        j1.sendToJail(10);
        j1.setTurnsInJail(2);
        GameEngine engine2 = new GameEngine(room2);
        room2.setForcedDiceValue(3); // non-double (1+2)
        ActionResult jailRes = engine2.rollDice(room2.getId(), j1.getId(), room2.getTurnId(), "act-j1");
        assertEquals("DEBT_PENDING", jailRes.getCode(), "Jail 3rd turn forced bail with insufficient cash -> DEBT_PENDING");
        assertTrue(j1.isPendingDebtIsBail(), "Pending debt is marked as bail");
    }

    private void testSuiteF_UpgradeRulesAndSwapBlock() {
        GameRoom room = new GameRoom("suite-f-upg", "Upgrade Rules Room", 2);
        Player p1 = new Player("f-u1", "Upgrader", 2_000_000);
        Player p2 = new Player("f-u2", "Other", 2_000_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        room.setStatus(RoomStatus.PLAYING);

        StreetProperty tile1 = (StreetProperty) room.getBoard().getTile(1);
        p1.buyProperty(tile1);

        GameEngine engine = new GameEngine(room);
        // Land on unowned tile #3 Baltic Avenue, buy it, and upgrade 3 levels (0->1->2->3) immediately
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "act-u1");

        ActionResult notOnTile = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 1, "act-u2");
        assertEquals("NOT_ON_TILE", notOnTile.getCode(), "Upgrading tile 1 while on tile 3 -> NOT_ON_TILE");

        StreetProperty tile3 = (StreetProperty) room.getBoard().getTile(3);
        assertTrue(engine.buyProperty(room.getId(), p1.getId(), room.getTurnId(), "act-u-buy3").isSuccess(), "Buy tile 3");
        assertEquals(3, engine.getUpgradeableTileIndex(), "getUpgradeableTileIndex is 3 right after buying");

        ActionResult upg1 = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 3, "act-u3");
        assertTrue(upg1.isSuccess(), "Upgrade 0->1 succeeds");
        assertEquals(1, tile3.getHouseCount(), "tile3 has 1 house");
        assertEquals(3, engine.getUpgradeableTileIndex(), "Still upgradeable at 1 house");

        ActionResult upg2 = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 3, "act-u4");
        assertTrue(upg2.isSuccess(), "Upgrade 1->2 succeeds");
        assertEquals(2, tile3.getHouseCount(), "tile3 has 2 houses");
        assertEquals(3, engine.getUpgradeableTileIndex(), "Still upgradeable at 2 houses");

        ActionResult upg3 = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 3, "act-u4b");
        assertTrue(upg3.isSuccess(), "Upgrade 2->3 succeeds");
        assertEquals(3, tile3.getHouseCount(), "tile3 has 3 houses");
        assertFalse(tile3.isHasHotel(), "tile3 does not have hotel yet");
        assertEquals(-1, engine.getUpgradeableTileIndex(), "Capped at 3 houses before revisit (-1)");

        ActionResult upgHotelTooEarly = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 3, "act-u4c");
        assertEquals("HOTEL_REQUIRES_REVISIT", upgHotelTooEarly.getCode(), "4th upgrade in same visit -> HOTEL_REQUIRES_REVISIT");

        // Advance to p2, then back to p1; p1 revisits tile #3 -> upgrades 3->Hotel -> MAX_LEVEL
        engine.endTurn(room.getId(), p1.getId(), room.getTurnId(), "act-u5");
        room.setForcedDiceValue(5);
        engine.rollDice(room.getId(), p2.getId(), room.getTurnId(), "act-u6");
        engine.endTurn(room.getId(), p2.getId(), room.getTurnId(), "act-u7");

        p1.setPosition(0);
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "act-u7b");
        assertEquals(3, engine.getUpgradeableTileIndex(), "Revisit 3-house tile allows Hotel upgrade");
        ActionResult upgHotel = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 3, "act-u7c");
        assertTrue(upgHotel.isSuccess(), "Revisit 3->Hotel succeeds");
        assertTrue(tile3.isHasHotel(), "tile3 now has hotel");
        assertEquals(0, tile3.getHouseCount(), "houseCount reset to 0 on hotel");
        assertEquals(-1, engine.getUpgradeableTileIndex(), "Max level -> -1");
        ActionResult upgPastHotel = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 3, "act-u7d");
        assertEquals("MAX_LEVEL", upgPastHotel.getCode(), "Upgrade past hotel -> MAX_LEVEL");

        // Test bonus roll (EXTRA_ROLL on doubles): roll until p1 gets doubles on a Street, buy+upgrade, then bonus roll buy+upgrade!
        GameRoom bonusRoom = new GameRoom("suite-f-bonus", "Bonus Roll Upgrade", 2);
        Player bp1 = new Player("b-u1", "BonusP1", 5_000_000);
        Player bp2 = new Player("b-u2", "BonusP2", 5_000_000);
        bonusRoom.addPlayer(bp1);
        bonusRoom.addPlayer(bp2);
        bonusRoom.setStatus(RoomStatus.PLAYING);
        GameEngine bonusEngine = new GameEngine(bonusRoom);
        boolean verifiedBonusUpgrade = false;
        for (int attempt = 0; attempt < 80 && !verifiedBonusUpgrade; attempt++) {
            Player cur = bonusRoom.getCurrentPlayer();
            int tid = bonusRoom.getTurnId();
            if (cur == bp1) {
                // Position bp1 at #4 so any double (2->#6, 4->#8, 10->#14, 12->#16) lands on a Street!
                bp1.setPosition(4);
                bonusEngine.rollDice(bp1.getId(), tid);
                if (bonusRoom.getLastDice() != null && bonusRoom.getLastDice().isDouble()
                        && bonusEngine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                    Tile firstLand = bonusRoom.getBoard().getTile(bp1.getPosition());
                    if (firstLand instanceof StreetProperty spFirst) {
                        if (!spFirst.hasOwner()) {
                            bonusEngine.buyProperty(bp1.getId(), tid);
                        }
                        if (spFirst.getOwner() == bp1 && !spFirst.isHasHotel() && bonusEngine.getUpgradeableTileIndex() == spFirst.getIndex()) {
                            assertTrue(bonusEngine.upgradeProperty(bp1.getId(), tid, spFirst.getIndex()),
                                    "Upgrade on first roll before bonus roll");
                        }
                    }
                    ActionResult endRes = bonusEngine.endTurn(bonusRoom.getId(), bp1.getId(), tid, "bonus-end-" + attempt);
                    assertEquals("EXTRA_ROLL", endRes.getCode(), "Doubles grants EXTRA_ROLL");
                    assertEquals(tid, bonusRoom.getTurnId(), "Same turnId on EXTRA_ROLL");

                    // Now on bonus roll, force landing on unowned #29 Marvin Gardens!
                    bp1.setPosition(21);
                    bonusRoom.setForcedDiceValue(8); // 21 + 8 = 29 (Marvin Gardens)
                    StreetProperty marvin = (StreetProperty) bonusRoom.getBoard().getTile(29);
                    marvin.setOwner(null);
                    marvin.setHouseCount(0);
                    marvin.setHasHotel(false);
                    bonusEngine.rollDice(bp1.getId(), tid);
                    assertTrue(bonusEngine.buyProperty(bp1.getId(), tid), "Buy Marvin Gardens on bonus roll");
                    assertEquals(29, bonusEngine.getUpgradeableTileIndex(), "upgradeTileIndex is 29 on bonus roll!");
                    assertTrue(bonusEngine.upgradeProperty(bp1.getId(), tid, 29), "Upgrade 1/3 on bonus roll succeeds!");
                    assertTrue(bonusEngine.upgradeProperty(bp1.getId(), tid, 29), "Upgrade 2/3 on bonus roll succeeds!");
                    assertTrue(bonusEngine.upgradeProperty(bp1.getId(), tid, 29), "Upgrade 3/3 on bonus roll succeeds!");
                    assertEquals(3, marvin.getHouseCount(), "Marvin Gardens upgraded to 3 houses on bonus roll");
                    verifiedBonusUpgrade = true;
                    break;
                }
            } else {
                bonusRoom.setForcedDiceValue(3);
                bonusEngine.rollDice(cur.getId(), tid);
            }
            if (bonusEngine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                bonusEngine.endTurn(cur.getId(), tid);
            }
        }
        assertTrue(verifiedBonusUpgrade, "Verified buying & upgrading up to 3 houses on EXTRA_ROLL bonus turn");

        // Advance to p1's next turn and test swap blocking upgrade
        engine.endTurn(room.getId(), p1.getId(), room.getTurnId(), "act-u8a");
        room.setForcedDiceValue(5);
        engine.rollDice(room.getId(), p2.getId(), room.getTurnId(), "act-u8b");
        engine.endTurn(room.getId(), p2.getId(), room.getTurnId(), "act-u8c");

        p2.setPosition(5);
        p2.addMoney(2_000_000);
        p1.getInventory().addItem(new FortuneSwapItem());
        ActionResult swapRes = engine.useItem(room.getId(), p1.getId(), room.getTurnId(), "FORTUNE_SWAP",
                new ItemTargetContext(null, -1, -1), "act-u8");
        assertTrue(swapRes.isSuccess(), "FORTUNE_SWAP succeeds at AWAITING_ROLL: " + swapRes.getCode() + " " + swapRes.getMessage());
        assertEquals(-1, engine.getUpgradeableTileIndex(), "getUpgradeableTileIndex is -1 after swap");
    }

    private void testSuiteF_PreRollItemsAndDoubleMagicDiceRejected() {
        GameRoom room = new GameRoom("suite-f-items", "Pre-Roll Items Room", 2);
        Player p1 = new Player("f-i1", "ItemUser", 1_500_000);
        Player p2 = new Player("f-i2", "Target", 1_500_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        room.setStatus(RoomStatus.PLAYING);

        StreetProperty tile1 = (StreetProperty) room.getBoard().getTile(1);
        p2.buyProperty(tile1);
        tile1.setHouseCount(2);

        p1.getInventory().addItem(new DynamiteItem());
        p1.getInventory().addItem(new HostileTakeoverItem());
        p1.getInventory().addItem(new ArrestWarrantItem());
        p1.getInventory().addItem(new MagicDiceItem());
        p1.getInventory().addItem(new MagicDiceItem());

        GameEngine engine = new GameEngine(room);

        assertTrue(engine.useItem(room.getId(), p1.getId(), room.getTurnId(), "DYNAMITE",
                new ItemTargetContext(null, 1, -1), "act-i1").isSuccess(), "DYNAMITE succeeds at AWAITING_ROLL");
        assertTrue(engine.useItem(room.getId(), p1.getId(), room.getTurnId(), "HOSTILE_TAKEOVER",
                new ItemTargetContext(null, 1, -1), "act-i2").isSuccess(), "HOSTILE_TAKEOVER succeeds at AWAITING_ROLL");
        assertTrue(engine.useItem(room.getId(), p1.getId(), room.getTurnId(), "ARREST_WARRANT",
                new ItemTargetContext(p2.getId(), -1, -1), "act-i3").isSuccess(), "ARREST_WARRANT succeeds at AWAITING_ROLL");

        assertTrue(engine.useItem(room.getId(), p1.getId(), room.getTurnId(), "MAGIC_DICE",
                new ItemTargetContext(null, -1, 6), "act-i4").isSuccess(), "First MAGIC_DICE succeeds");
        assertFalse(engine.useItem(room.getId(), p1.getId(), room.getTurnId(), "MAGIC_DICE",
                new ItemTargetContext(null, -1, 4), "act-i5").isSuccess(), "Double MAGIC_DICE rejected");
    }

    private void testSuiteF_StompSellPropertyAndSnapshotFields() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        TurnTimerService timerService = new TurnTimerService(
                Executors.newScheduledThreadPool(2, r -> {
                    Thread t = new Thread(r, "test-sell-timer");
                    t.setDaemon(true);
                    return t;
                }), 30);
        RoomManagerService roomManager = new RoomManagerService(timerService);
        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository,
                roomManager,
                new AuthRestController(userRepository, passwordEncoder, jwtProvider),
                new RoomRestController(roomManager),
                new GameWebSocketController());
        server.start();
        int port = server.getPort();
        try {
            AuthUser p1 = registerViaRest(port, "f_stomp1", "Pass1234!", "Sell1");
            AuthUser p2 = registerViaRest(port, "f_stomp2", "Pass1234!", "Sell2");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"Sell Room\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");

            GameRoom room = roomManager.getRoom(roomId);
            GameEngine engine = roomManager.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);
            Player player1 = room.getCurrentPlayer();
            Player player2 = room.getPlayers().stream().filter(p -> !p.getId().equals(player1.getId())).findFirst().orElseThrow();
            String firstToken = player1.getId().equals(p1.userId) ? p1.token : p2.token;
            StreetProperty tile1 = (StreetProperty) room.getBoard().getTile(1);
            player1.buyProperty(tile1);
            player1.deductMoney(player1.getMoney());
            player1.addMoney(10_000);
            StreetProperty tile3 = (StreetProperty) room.getBoard().getTile(3);
            player2.buyProperty(tile3);
            tile3.setHouseCount(1);
            room.setForcedDiceValue(3);

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                c1.connectAndExpectFrame("Bearer " + firstToken, 4000);
                c1.subscribe("sub-1", topicDest);
                Map<String, Object> initSnap = awaitGameSnapshot(c1, topicDest, 4000);
                assertTrue(initSnap.containsKey("upgradeTileIndex"), "Snapshot has upgradeTileIndex");
                assertTrue(initSnap.containsKey("upgradedThisTurn"), "Snapshot has upgradedThisTurn");
                assertTrue(initSnap.containsKey("forcedDiceValue"), "Snapshot has forcedDiceValue");

                c1.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + room.getTurnId() + "}");
                Map<String, Object> debtSnap = awaitSnapshotMatching(c1, topicDest,
                        s -> "AWAITING_DEBT_SETTLEMENT".equals(s.get("phase")), 4000);
                assertEquals("AWAITING_DEBT_SETTLEMENT", debtSnap.get("phase"), "Phase is AWAITING_DEBT_SETTLEMENT");

                c1.send("/app/room/" + roomId + "/sell-property",
                        "{\"turnId\":" + room.getTurnId() + ",\"tileIndex\":1}");
                Map<String, Object> soldMsg = awaitTopicMessageOfType(c1, topicDest, "PROPERTY_SOLD", 4000);
                assertNotNull(soldMsg, "PROPERTY_SOLD STOMP broadcast received");
            }
        } finally {
            server.stop();
            roomManager.shutdown();
        }
    }

    private void testSuiteF_RentPaidAndTaxPaidStompBroadcasts() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        TurnTimerService timerService = new TurnTimerService(
                Executors.newScheduledThreadPool(2, r -> {
                    Thread t = new Thread(r, "test-bc-timer");
                    t.setDaemon(true);
                    return t;
                }), 30);
        RoomManagerService roomManager = new RoomManagerService(timerService);
        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository,
                roomManager,
                new AuthRestController(userRepository, passwordEncoder, jwtProvider),
                new RoomRestController(roomManager),
                new GameWebSocketController());
        server.start();
        int port = server.getPort();
        try {
            AuthUser p1 = registerViaRest(port, "f_bc1", "Pass1234!", "BC1");
            AuthUser p2 = registerViaRest(port, "f_bc2", "Pass1234!", "BC2");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + p1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + p2.token);

            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"Broadcast Room\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");

            GameRoom room = roomManager.getRoom(roomId);
            GameEngine engine = roomManager.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);
            Player firstPlayer = room.getCurrentPlayer();
            Player secondPlayer = room.getPlayers().stream().filter(p -> !p.getId().equals(firstPlayer.getId())).findFirst().orElseThrow();
            String firstToken = firstPlayer.getId().equals(p1.userId) ? p1.token : p2.token;
            String secondToken = secondPlayer.getId().equals(p1.userId) ? p1.token : p2.token;
            secondPlayer.buyProperty((StreetProperty) room.getBoard().getTile(3));

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                c1.connectAndExpectFrame("Bearer " + firstToken, 4000);
                c1.subscribe("sub-1", topicDest);
                awaitGameSnapshot(c1, topicDest, 4000);

                room.setForcedDiceValue(3);
                c1.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + room.getTurnId() + "}");
                assertNotNull(awaitTopicMessageOfType(c1, topicDest, "RENT_PAID", 4000), "RENT_PAID broadcast received");
                c1.send("/app/room/" + roomId + "/end-turn", "{\"turnId\":" + room.getTurnId() + "}");
                awaitTopicMessageOfType(c1, topicDest, "TURN_CHANGED", 4000);

                room.setForcedDiceValue(4);
                try (StompWsClient c2 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                    c2.connectAndExpectFrame("Bearer " + secondToken, 4000);
                    c2.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + room.getTurnId() + "}");
                    assertNotNull(awaitTopicMessageOfType(c1, topicDest, "TAX_PAID", 4000), "TAX_PAID broadcast received");
                }
            }
        } finally {
            server.stop();
            roomManager.shutdown();
        }
    }

    private void testSuiteF_BotPacingDelay() {
        String prev = System.getProperty("monopoly.botStepDelayMs");
        System.setProperty("monopoly.botStepDelayMs", "300");
        try {
            GameRoom room = new GameRoom("suite-f-pace", "Pacing Room", 2);
            Player bot = new Player("f-bot", "PacedBot", 1_500_000);
            bot.setBot(true);
            Player human = new Player("f-hum", "Human", 1_500_000);
            room.addPlayer(bot);
            room.addPlayer(human);
            room.setStatus(RoomStatus.PLAYING);

            GameEngine engine = new GameEngine(room);
            room.setForcedDiceValue(6);
            long t0 = System.currentTimeMillis();
            BotController.processBotTurn(engine);
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(elapsed >= 600L, "Bot turn with botStepDelayMs=300 took >= 600ms (was " + elapsed + "ms)");
        } finally {
            if (prev == null) {
                System.clearProperty("monopoly.botStepDelayMs");
            } else {
                System.setProperty("monopoly.botStepDelayMs", prev);
            }
        }
    }

    private void testSuiteF_NoAbbaDeadlockSnapshotAndTurn16() throws Exception {
        GameRoom room = new GameRoom("suite-f-deadlock", "Deadlock Room", 2);
        Player p1 = new Player("dl-p1", "P1", 1_500_000);
        Player p2 = new Player("dl-p2", "P2", 1_500_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        GameEngine engine = new GameEngine(room);
        engine.startGame();
        GameWebSocketController wsController = new GameWebSocketController();

        CountDownLatch done = new CountDownLatch(3);
        java.util.concurrent.atomic.AtomicReference<Throwable> err = new java.util.concurrent.atomic.AtomicReference<>();

        Thread tSnap = new Thread(() -> {
            try {
                for (int i = 0; i < 200; i++) {
                    wsController.buildSnapshotMessage(engine, "dl-p1", 0L, List.of(), 30, List.of());
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            } finally {
                done.countDown();
            }
        });

        Thread tTurns = new Thread(() -> {
            try {
                for (int i = 0; i < 20; i++) {
                    Player cur = room.getCurrentPlayer();
                    int tid = room.getTurnId();
                    room.setForcedDiceValue(4);
                    engine.rollDice(cur.getId(), tid);
                    engine.upgradeProperty(cur.getId(), tid, cur.getPosition());
                    engine.endTurn(cur.getId(), tid);
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            } finally {
                done.countDown();
            }
        });

        Thread tSell = new Thread(() -> {
            try {
                for (int i = 0; i < 100; i++) {
                    Player cur = room.getCurrentPlayer();
                    wsController.handleSellProperty(room.getId(), cur.getId(), room.getTurnId(), 1, engine);
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            } finally {
                done.countDown();
            }
        });

        tSnap.start();
        tTurns.start();
        tSell.start();
        boolean finished = done.await(10, TimeUnit.SECONDS);
        assertTrue(finished, "Concurrent snapshot + turn #16 + sellProperty must not ABBA-deadlock");
        if (err.get() != null) {
            throw new AssertionError("Concurrent thread threw exception", err.get());
        }
    }

    private void testSuiteF_SellPropertyBuildingRefundAndSingleLog() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        RoomManagerService rms = new RoomManagerService();
        GameWebSocketController wsCtrl = new GameWebSocketController();
        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository, rms,
                new AuthRestController(userRepository, passwordEncoder, jwtProvider),
                new RoomRestController(rms), wsCtrl);
        server.start();
        try {
            int port = server.getPort();
            AuthUser u1 = registerViaRest(port, "sellref1", "Pass123!", "SellRef1");
            AuthUser u2 = registerViaRest(port, "sellref2", "Pass123!", "SellRef2");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"SellRefundRoom\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");

            GameRoom freshRoom = new GameRoom("r-sell-ref", "Fresh", 2);
            Player fp1 = new Player(u1.userId, "SellRef1", 150_000);
            Player fp2 = new Player("other", "Other", 500_000);
            freshRoom.addPlayer(fp1);
            freshRoom.addPlayer(fp2);
            GameEngine freshEngine = new GameEngine(freshRoom);
            freshEngine.startGame();
            StreetProperty fProp = (StreetProperty) freshRoom.getBoard().getTile(1);
            fp1.buyProperty(fProp); // money 90_000
            fProp.setHouseCount(2); // refund = (60k + 100k)/2 = 80_000
            int expectedRefund = (fProp.getPrice() + 2 * fProp.getBuildingCost()) / 2;
            fp1.deductMoney(fp1.getMoney());
            fp1.addMoney(30_000); // 30_000 < 75_000 min tax, 30_000 + 80_000 >= 75_000
            freshRoom.setForcedDiceValue(4); // Income Tax (#4) -> DEBT_PENDING
            freshEngine.rollDice(fp1.getId(), freshRoom.getTurnId());
            assertEquals(engine.TurnPhase.AWAITING_DEBT_SETTLEMENT, freshEngine.getEffectivePhase(), "In debt settlement");
            network.GameMessage soldMsg = wsCtrl.handleSellProperty(freshRoom.getId(), fp1.getId(), freshRoom.getTurnId(), 1, freshEngine);
            assertEquals("PROPERTY_SOLD", soldMsg.getType(), "handleSellProperty returns PROPERTY_SOLD");
            Map<String, Object> soldPayload = MiniJson.parseObject(soldMsg.getPayload());
            assertEquals(expectedRefund, ((Number) soldPayload.get("refund")).intValue(),
                    "Refund includes 2 houses: (60k + 100k)/2 = 80k");

            // Also verify STOMP /sell-property logs exactly once
            GameRoom room = rms.getRoom(roomId);
            GameEngine engine = rms.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);
            Player p1 = room.getCurrentPlayer();
            String firstToken = p1.getId().equals(u1.userId) ? u1.token : u2.token;
            StreetProperty prop = (StreetProperty) room.getBoard().getTile(1);
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                c1.connectAndExpectFrame("Bearer " + firstToken, 4000);
                String topicDest = "/topic/room/" + roomId;
                c1.subscribe("sub-room-sr", topicDest);
                awaitGameSnapshot(c1, topicDest, 3000);

                p1.receivePropertyInternal(prop);
                prop.setHouseCount(2);
                p1.deductMoney(p1.getMoney());
                p1.addMoney(30_000);
                p1.setPosition(0);
                room.setForcedDiceValue(4);
                engine.rollDice(p1.getId(), room.getTurnId());

                c1.send("/app/room/" + roomId + "/sell-property",
                        "{\"turnId\":" + room.getTurnId() + ",\"tileIndex\":1}");
                Map<String, Object> stompSold = awaitTopicMessageOfType(c1, topicDest, "PROPERTY_SOLD", 3000);
                assertNotNull(stompSold, "STOMP PROPERTY_SOLD received");
                Thread.sleep(200);
                List<String> logs = rms.getRoomLogs(roomId);
                long sellLogCount = logs.stream().filter(l -> l.contains("đã bán Mediterranean Avenue")).count();
                assertEquals(1L, sellLogCount, "PROPERTY_SOLD logged exactly once (no duplicate)");
            }
        } finally {
            server.stop();
            rms.shutdown();
        }
    }

    private void testSuiteF_CardDrawnDescriptionAndPropertyBoughtTileIndex() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        RoomManagerService rms = new RoomManagerService();
        GameWebSocketController wsCtrl = new GameWebSocketController();
        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository, rms,
                new AuthRestController(userRepository, passwordEncoder, jwtProvider),
                new RoomRestController(rms), wsCtrl);
        server.start();
        try {
            int port = server.getPort();
            AuthUser u1 = registerViaRest(port, "evtest1", "Pass123!", "EvTest1");
            AuthUser u2 = registerViaRest(port, "evtest2", "Pass123!", "EvTest2");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"EventRoom\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");

            GameRoom room = rms.getRoom(roomId);
            GameEngine engine = rms.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);
            List<EngineEvent> captured = new CopyOnWriteArrayList<>();
            engine.addEventListener(captured::add);

            // Roll 3 -> tile #3 Baltic Avenue, buy -> check tileIndex in PROPERTY_BOUGHT
            Player p1 = room.getCurrentPlayer();
            room.setForcedDiceValue(3);
            engine.rollDice(p1.getId(), room.getTurnId());
            engine.buyProperty(p1.getId(), room.getTurnId());
            EngineEvent boughtEv = captured.stream()
                    .filter(e -> e.getType() == EngineEvent.Type.PROPERTY_BOUGHT)
                    .findFirst().orElse(null);
            assertNotNull(boughtEv, "PROPERTY_BOUGHT emitted");
            assertEquals("3", boughtEv.getData().get("tileIndex"), "PROPERTY_BOUGHT contains tileIndex");
            engine.endTurn(p1.getId(), room.getTurnId());

            // Player 2 rolls 2 -> tile #2 Community Chest 1 -> CARD_DRAWN logged with actual description
            Player p2 = room.getCurrentPlayer();
            room.setForcedDiceValue(2);
            engine.rollDice(p2.getId(), room.getTurnId());
            Thread.sleep(200);
            List<String> logs = rms.getRoomLogs(roomId);
            boolean hasCardLog = logs.stream().anyMatch(l -> l.contains("rút thẻ Khí vận:") && !l.endsWith("Thẻ sự kiện"));
            assertTrue(hasCardLog, "CARD_DRAWN log contains actual card description, logs=" + logs);
        } finally {
            server.stop();
            rms.shutdown();
        }
    }

    // =========================================================================
    // SUITE G: FORTUNE SWAP, DYNAMITE, RAILROAD UPGRADE, BUYOUT, JACKPOT & WINS
    // =========================================================================

    private void testSuiteG_FortuneSwapPreRollAndDynamiteEnemyOnly() {
        GameRoom room = new GameRoom("suite-g-items", "Suite G Items", 2);
        // p1 is RICHER than p2 ($3,000,000 vs $1,000,000) — previously blocked FortuneSwap!
        Player p1 = new Player("g-p1", "RichPlayer", 3_000_000);
        Player p2 = new Player("g-p2", "PoorOpponent", 1_000_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        GameEngine engine = new GameEngine(room);
        engine.startGame();

        p1.setPosition(2);
        p2.setPosition(18);
        p1.getInventory().addItem(new FortuneSwapItem());

        // 1. Use FORTUNE_SWAP BEFORE rolling (AWAITING_ROLL) even when p1 is richer than p2
        assertEquals(TurnPhase.AWAITING_ROLL, engine.getEffectivePhase(), "Starts in AWAITING_ROLL");
        ActionResult swapRes = engine.useItem(
                room.getId(), p1.getId(), room.getTurnId(), "FORTUNE_SWAP", new ItemTargetContext(), "g-swap-pre"
        );
        assertTrue(swapRes.isSuccess(), "FORTUNE_SWAP succeeds pre-roll even when user is richest");
        assertEquals(18, p1.getPosition(), "p1 swapped to tile 18 before rolling");
        assertEquals(2, p2.getPosition(), "p2 swapped to tile 2");

        // Rolling after pre-roll FORTUNE_SWAP moves from 18 -> 21 and still allows buying!
        room.setForcedDiceValue(3);
        assertTrue(engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "g-roll-1").isSuccess(), "Roll from swapped pos");
        assertEquals(21, p1.getPosition(), "Moved from 18 + 3 -> 21 Kentucky Avenue");
        assertTrue(engine.buyProperty(room.getId(), p1.getId(), room.getTurnId(), "g-buy-21").isSuccess(),
                "Pre-roll swap does NOT block buying landed tile after rolling");

        // 2. DYNAMITE rejects targeting user's own houses/hotel, allows enemy houses
        StreetProperty ownStreet = (StreetProperty) room.getBoard().getTile(21);
        assertTrue(engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 21, "g-upg-21").isSuccess(), "Build house on 21");
        assertEquals(1, ownStreet.getHouseCount(), "Own street has 1 house");

        p1.getInventory().addItem(new DynamiteItem());
        ActionResult dynOwn = engine.useItem(
                room.getId(), p1.getId(), room.getTurnId(), "DYNAMITE",
                new ItemTargetContext(null, 21, null), "g-dyn-own"
        );
        assertFalse(dynOwn.isSuccess(), "DYNAMITE must reject player's own built property");
        assertEquals(1, ownStreet.getHouseCount(), "Own house untouched");
        assertTrue(p1.getInventory().hasItem("DYNAMITE"), "DYNAMITE retained when rejected");

        StreetProperty enemyStreet = (StreetProperty) room.getBoard().getTile(6);
        p2.receivePropertyInternal(enemyStreet);
        enemyStreet.setHouseCount(2);
        ActionResult dynEnemy = engine.useItem(
                room.getId(), p1.getId(), room.getTurnId(), "DYNAMITE",
                new ItemTargetContext(null, 6, null), "g-dyn-enemy"
        );
        assertTrue(dynEnemy.isSuccess(), "DYNAMITE succeeds against opponent's built property");
        assertEquals(0, enemyStreet.getHouseCount(), "Opponent houses destroyed");
    }

    private void testSuiteG_RailroadRevisitUpgradeAndRent() {
        GameRoom room = new GameRoom("suite-g-rr", "Railroad Upgrade Room", 2);
        Player p1 = new Player("g-rr1", "StationMaster", 3_000_000);
        Player p2 = new Player("g-rr2", "Traveler", 3_000_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        GameEngine engine = new GameEngine(room);
        engine.startGame();

        // Turn 1: p1 lands on #5 Reading Railroad and buys it -> CANNOT upgrade on buy turn
        room.setForcedDiceValue(5);
        engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "rr-r1");
        assertTrue(engine.buyProperty(room.getId(), p1.getId(), room.getTurnId(), "rr-b1").isSuccess(), "Buy Reading Railroad");
        assertEquals(-1, engine.getUpgradeableTileIndex(), "Railroad not upgradeable on purchase visit");
        ActionResult upgOnBuy = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 5, "rr-u-early");
        assertEquals("RAILROAD_REQUIRES_REVISIT", upgOnBuy.getCode(), "Upgrade rejected on purchase visit");
        RailroadProperty rr5 = (RailroadProperty) room.getBoard().getTile(5);
        assertEquals(25_000, rr5.calculateRent(room), "Level 0 single railroad rent = $25,000");
        engine.endTurn(room.getId(), p1.getId(), room.getTurnId(), "rr-e1");

        // Turn 2: p2 turn
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), p2.getId(), room.getTurnId(), "rr-r2");
        engine.endTurn(room.getId(), p2.getId(), room.getTurnId(), "rr-e2");

        // Turn 3: p1 revisits #5 Reading Railroad (from 2 -> +3 -> 5) -> upgrades ONCE, 2nd rejected
        p1.setPosition(2);
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "rr-r3");
        assertEquals(5, engine.getUpgradeableTileIndex(), "Railroad upgradeable on revisit");
        ActionResult upgVisit1 = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 5, "rr-u1");
        assertTrue(upgVisit1.isSuccess(), "1st upgrade on revisit succeeds");
        assertEquals(1, rr5.getUpgradeLevel(), "Railroad upgraded to level 1");
        assertEquals(40_000, rr5.calculateRent(room), "Level 1 single railroad rent = 25k * 1.6 = $40,000");
        assertEquals(-1, engine.getUpgradeableTileIndex(), "No 2nd upgrade in same revisit");
        ActionResult upgSecondSameVisit = engine.upgradeProperty(room.getId(), p1.getId(), room.getTurnId(), 5, "rr-u1b");
        assertEquals("RAILROAD_ONE_UPGRADE_PER_VISIT", upgSecondSameVisit.getCode(), "2nd upgrade in same visit rejected");
    }

    private void testSuiteG_PropertyBuyoutAndStompBroadcast() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        RoomManagerService rms = new RoomManagerService();
        GameWebSocketController wsCtrl = new GameWebSocketController();
        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository, rms,
                new AuthRestController(userRepository, passwordEncoder, jwtProvider),
                new RoomRestController(rms), wsCtrl);
        server.start();
        try {
            int port = server.getPort();
            AuthUser u1 = registerViaRest(port, "buyout_u1", "Pass1234!", "Buyer");
            AuthUser u2 = registerViaRest(port, "buyout_u2", "Pass1234!", "Seller");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);

            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"BuyoutRoom\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");

            GameRoom room = rms.getRoom(roomId);
            GameEngine engine = rms.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);
            Player p1 = room.getPlayers().get(0);
            Player p2 = room.getPlayers().get(1);
            String firstToken = p1.getId().equals(u1.userId) ? u1.token : u2.token;
            p1.addMoney(2_000_000);

            // Give p2 Oriental Avenue (#6: price $100k, buildingCost $50k) with 2 houses -> value $200k -> buyout $400k
            StreetProperty tile6 = (StreetProperty) room.getBoard().getTile(6);
            p2.receivePropertyInternal(tile6);
            tile6.setHouseCount(2);
            assertEquals(400_000, tile6.getBuyoutPrice(), "Buyout price = 200% * ($100k + 2*$50k) = $400,000");

            // Give p2 Vermont Avenue (#8) WITH Hotel -> buyout must be rejected (hotel protected)
            StreetProperty tile8 = (StreetProperty) room.getBoard().getTile(8);
            p2.receivePropertyInternal(tile8);
            tile8.setHasHotel(true);

            // Give p2 Reading Railroad (#5) -> buyout must be rejected (railroads immune)
            RailroadProperty tile5 = (RailroadProperty) room.getBoard().getTile(5);
            p2.receivePropertyInternal(tile5);

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                c1.connectAndExpectFrame("Bearer " + firstToken, 4000);
                c1.subscribe("sub-bo", topicDest);
                awaitGameSnapshot(c1, topicDest, 4000);

                // 1. Land on #6 -> pay rent -> buyout via STOMP /buyout-property
                room.setForcedDiceValue(6);
                c1.send("/app/room/" + roomId + "/roll-dice", "{\"turnId\":" + room.getTurnId() + "}");
                awaitTopicMessageOfType(c1, topicDest, "DICE_ROLLED", 4000);
                assertEquals(6, engine.getBuyoutTileIndex(), "Tile 6 is eligible for buyout");

                int p2BeforeBuyout = p2.getMoney();
                c1.send("/app/room/" + roomId + "/buyout-property",
                        "{\"turnId\":" + room.getTurnId() + ",\"tileIndex\":6}");
                Map<String, Object> boMsg = awaitTopicMessageOfType(c1, topicDest, "PROPERTY_BOUGHT_OUT", 4000);
                assertNotNull(boMsg, "PROPERTY_BOUGHT_OUT broadcast received");
                assertEquals(p1, tile6.getOwner(), "Ownership of #6 transferred to p1");
                assertEquals(2, tile6.getHouseCount(), "Existing 2 houses preserved after buyout");
                assertEquals(p2BeforeBuyout + 400_000, p2.getMoney(), "Seller received $400,000 buyout payment");

                // 2. Verify Hotel (#8) and Railroad (#5) reject buyout
                p1.setPosition(5);
                room.setForcedDiceValue(3); // 5 + 3 -> 8 (Hotel)
                engine.endTurn(room.getId(), p1.getId(), room.getTurnId(), "bo-end1");
                room.setForcedDiceValue(2);
                engine.rollDice(room.getId(), p2.getId(), room.getTurnId(), "bo-p2-r");
                engine.endTurn(room.getId(), p2.getId(), room.getTurnId(), "bo-p2-e");

                p1.setPosition(5);
                room.setForcedDiceValue(3); // -> #8 Hotel
                engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "bo-r-hotel");
                assertEquals(-1, engine.getBuyoutTileIndex(), "Hotel tile is immune to buyout");
                assertEquals("CANNOT_BUYOUT_HOTEL",
                        engine.buyoutProperty(room.getId(), p1.getId(), room.getTurnId(), "bo-try-hotel").getCode(),
                        "CANNOT_BUYOUT_HOTEL returned");
            }
        } finally {
            server.stop();
            rms.shutdown();
        }
    }

    private void testSuiteG_MultiFactorRentDynamicTaxAndJackpotCorner() {
        GameRoom room = new GameRoom("suite-g-econ", "Economy Room", 2);
        Player owner = new Player("g-ec1", "Magnate", 2_000_000);
        Player guest = new Player("g-ec2", "Visitor", 2_000_000);
        room.addPlayer(owner);
        room.addPlayer(guest);
        GameEngine engine = new GameEngine(room);
        engine.startGame();

        // 1. Verify ONLY 1 Jail tile (#10) exists on the 40-tile board, and #30 is JackpotTile
        int jailTileCount = 0;
        for (Tile t : room.getBoard().getTiles()) {
            if (t instanceof JailTile || t instanceof GoToJailTile) {
                jailTileCount++;
            }
        }
        assertEquals(1, jailTileCount, "Board has strictly 1 prison tile (#10)");
        assertTrue(room.getBoard().getTile(30) instanceof JackpotTile, "Corner #30 is JackpotTile");

        // 2. Multi-factor Street rent: BROWN (#1 base 2k, #3 base 4k)
        StreetProperty b1 = (StreetProperty) room.getBoard().getTile(1);
        StreetProperty b3 = (StreetProperty) room.getBoard().getTile(3);
        owner.receivePropertyInternal(b3);
        assertEquals(4_000, b3.calculateRent(room), "Without monopoly: base rent $4,000");

        owner.receivePropertyInternal(b1); // Full BROWN monopoly!
        assertEquals(8_000, b3.calculateRent(room), "With unimproved color monopoly: 2x -> $8,000");

        b3.setHouseCount(2); // base * 5 = 20_000, with 1.4x monopoly -> 28_000
        assertEquals(28_000, b3.calculateRent(room), "With 2 houses + color monopoly: 20k * 1.4 = $28,000");

        // Add both Utilities (#12 & #28) -> +15% infrastructure grid bonus: round1k(28_000 * 1.15) = 32_000
        owner.receivePropertyInternal((PropertyTile) room.getBoard().getTile(12));
        owner.receivePropertyInternal((PropertyTile) room.getBoard().getTile(28));
        assertEquals(32_000, b3.calculateRent(room), "With monopoly + 2 utilities: round1k(28k * 1.15) = $32,000");

        // 3. Dynamic Tax -> feeds Jackpot -> #30 claims full Jackpot
        assertEquals(100_000, room.getJackpotPool(), "Initial Jackpot pool = $100,000");
        owner.setPosition(0);
        room.setForcedDiceValue(4); // Land on #4 Income Tax
        int moneyBeforeTax = owner.getMoney();
        engine.rollDice(room.getId(), owner.getId(), room.getTurnId(), "ec-tax-roll");
        int paidTax = moneyBeforeTax - owner.getMoney();
        assertTrue(paidTax > 200_000, "Wealthy multi-property owner pays progressive tax > $200,000 (was " + paidTax + ")");
        assertEquals(100_000 + paidTax, room.getJackpotPool(), "Jackpot pool grew by exact tax paid");
        engine.endTurn(room.getId(), owner.getId(), room.getTurnId(), "ec-tax-end");

        // Guest lands on #30 JackpotTile and claims entire pot!
        guest.setPosition(25);
        int guestBeforeJp = guest.getMoney();
        int expectedPot = room.getJackpotPool();
        room.setForcedDiceValue(5); // 25 + 5 -> 30 JackpotTile
        engine.rollDice(room.getId(), guest.getId(), room.getTurnId(), "ec-jp-roll");
        assertEquals(guestBeforeJp + expectedPot, guest.getMoney(), "Guest received full Jackpot pool");
        assertEquals(100_000, room.getJackpotPool(), "Jackpot pool reset to $100,000 base");
    }

    private void testSuiteG_AllFourVictoryConditions() {
        // 1. THREE_RAILROADS: owning 3 railroads wins immediately on buyProperty
        {
            GameRoom r1 = new GameRoom("win-rr", "Win 3 RR", 2);
            Player p1 = new Player("w1", "RailKing", 2_000_000);
            Player p2 = new Player("w2", "Other", 5_000_000); // p2 even has more cash!
            r1.addPlayer(p1);
            r1.addPlayer(p2);
            GameEngine e1 = new GameEngine(r1);
            e1.startGame();
            p1.receivePropertyInternal((PropertyTile) r1.getBoard().getTile(5));
            p1.receivePropertyInternal((PropertyTile) r1.getBoard().getTile(15));
            p1.setPosition(20);
            r1.setForcedDiceValue(5); // -> #25 B&O Railroad
            e1.rollDice(r1.getId(), p1.getId(), r1.getTurnId(), "w-rr-roll");
            ActionResult buy3rd = e1.buyProperty(r1.getId(), p1.getId(), r1.getTurnId(), "w-rr-buy");
            assertTrue(buy3rd.isSuccess(), "Buying 3rd railroad succeeds");
            assertEquals(RoomStatus.FINISHED, r1.getStatus(), "Game finishes immediately on 3rd railroad");
            assertEquals("w1", r1.getWinnerId(), "w1 wins despite lower cash");
            assertEquals("THREE_RAILROADS", r1.getWinReason(), "Win reason is THREE_RAILROADS");
        }

        // 2. TWO_HOTEL_MONOPOLIES: 2 full color groups with Hotels on every tile
        {
            GameRoom r2 = new GameRoom("win-hotel", "Win 2 Hotel Monopolies", 2);
            Player p1 = new Player("h1", "HotelTycoon", 3_000_000);
            Player p2 = new Player("h2", "Other", 3_000_000);
            r2.addPlayer(p1);
            r2.addPlayer(p2);
            GameEngine e2 = new GameEngine(r2);
            e2.startGame();
            // BROWN (#1, #3) already has hotels; DARK_BLUE (#37 has hotel, #39 has 3 houses)
            StreetProperty s1 = (StreetProperty) r2.getBoard().getTile(1);
            StreetProperty s3 = (StreetProperty) r2.getBoard().getTile(3);
            StreetProperty s37 = (StreetProperty) r2.getBoard().getTile(37);
            StreetProperty s39 = (StreetProperty) r2.getBoard().getTile(39);
            p1.receivePropertyInternal(s1); s1.setHasHotel(true);
            p1.receivePropertyInternal(s3); s3.setHasHotel(true);
            p1.receivePropertyInternal(s37); s37.setHasHotel(true);
            p1.receivePropertyInternal(s39); s39.setHouseCount(3);

            p1.setPosition(36);
            r2.setForcedDiceValue(3); // -> #39 Boardwalk (revisit with 3 houses!)
            e2.rollDice(r2.getId(), p1.getId(), r2.getTurnId(), "w-ht-roll");
            ActionResult upgHotel = e2.upgradeProperty(r2.getId(), p1.getId(), r2.getTurnId(), 39, "w-ht-upg");
            assertTrue(upgHotel.isSuccess(), "Upgrading #39 to Hotel succeeds");
            assertEquals(RoomStatus.FINISHED, r2.getStatus(), "Game finishes immediately on 2nd Hotel Monopoly");
            assertEquals("h1", r2.getWinnerId(), "h1 wins");
            assertEquals("TWO_HOTEL_MONOPOLIES", r2.getWinReason(), "Win reason is TWO_HOTEL_MONOPOLIES");
        }

        // 3. THREE_COLOR_MONOPOLIES: completing 3rd full color monopoly
        {
            GameRoom r3 = new GameRoom("win-3mono", "Win 3 Monopolies", 2);
            Player p1 = new Player("m1", "MonopolyBaron", 3_000_000);
            Player p2 = new Player("m2", "Other", 3_000_000);
            r3.addPlayer(p1);
            r3.addPlayer(p2);
            GameEngine e3 = new GameEngine(r3);
            e3.startGame();
            // Own BROWN (#1, #3), DARK_BLUE (#37, #39), and #6, #8 of LIGHT_BLUE
            for (int idx : new int[]{1, 3, 37, 39, 6, 8}) {
                p1.receivePropertyInternal((PropertyTile) r3.getBoard().getTile(idx));
            }
            p1.setPosition(6);
            r3.setForcedDiceValue(3); // -> #9 Connecticut Avenue (completes 3rd monopoly!)
            e3.rollDice(r3.getId(), p1.getId(), r3.getTurnId(), "w-3m-roll");
            e3.buyProperty(r3.getId(), p1.getId(), r3.getTurnId(), "w-3m-buy");
            assertEquals(RoomStatus.FINISHED, r3.getStatus(), "Game finishes immediately on 3rd Color Monopoly");
            assertEquals("m1", r3.getWinnerId(), "m1 wins");
            assertEquals("THREE_COLOR_MONOPOLIES", r3.getWinReason(), "Win reason is THREE_COLOR_MONOPOLIES");
        }

        // 4. TURN_LIMIT_NET_WORTH: finishing turn #80 crowns richest player by Net Worth
        {
            GameRoom r4 = new GameRoom("win-80", "Win Turn 80", 2);
            Player p1 = new Player("t1", "Starter", 1_000_000);
            Player p2 = new Player("t2", "RichestAt80", 4_500_000);
            r4.addPlayer(p1);
            r4.addPlayer(p2);
            while (r4.getTurnId() < GameEngine.MAX_TURNS) {
                r4.nextTurn();
            }
            assertEquals(80, r4.getTurnId(), "At turn #80");
            GameEngine e4 = new GameEngine(r4);
            e4.startGame();
            Player currentAt80 = r4.getCurrentPlayer();
            r4.setForcedDiceValue(3); // non-double (1+2)
            e4.rollDice(r4.getId(), currentAt80.getId(), r4.getTurnId(), "w-80-roll");
            e4.endTurn(r4.getId(), currentAt80.getId(), r4.getTurnId(), "w-80-end");
            assertEquals(RoomStatus.FINISHED, r4.getStatus(), "Game finishes after turn #80 completes");
            assertEquals("t2", r4.getWinnerId(), "Richest player t2 wins at turn #80");
            assertEquals("TURN_LIMIT_NET_WORTH", r4.getWinReason(), "Win reason is TURN_LIMIT_NET_WORTH");
        }
    }

    // =========================================================================
    // SUITE H: GHOST MODE, ORDER ROLL, LOG ORDER, LEAVE/SURRENDER, SESSION & AFK
    // =========================================================================

    private void testSuiteH_GhostModeFullLifecycle() {
        GameRoom room = new GameRoom("suite-h-ghost", "Ghost Arena", 3);
        Player g1 = new Player("gh-1", "Vengeful", 5_000);
        Player g2 = new Player("gh-2", "Nemesis", 2_000_000);
        Player g3 = new Player("gh-3", "Bystander", 2_000_000);
        room.addPlayer(g1);
        room.addPlayer(g2);
        room.addPlayer(g3);

        GameEngine engine = new GameEngine(room);
        List<EngineEvent> events = new CopyOnWriteArrayList<>();
        engine.addEventListener(events::add);
        assertTrue(engine.startGame(), "Start 3-player Ghost Arena");

        // Give g1 one cheap street (#1) so liquidation (30k) + cash (5k) = 35k < Baltic (#3) hotel rent (450k)
        StreetProperty tile1 = (StreetProperty) room.getBoard().getTile(1);
        g1.receivePropertyInternal(tile1);
        StreetProperty tile3 = (StreetProperty) room.getBoard().getTile(3);
        g2.receivePropertyInternal(tile3);
        tile3.setHasHotel(true);

        // 1. Bankruptcy with 2 other living players -> GHOST mode
        room.setForcedDiceValue(3);
        ActionResult bankruptRoll = engine.rollDice(room.getId(), g1.getId(), room.getTurnId(), "gh-r1");
        assertEquals("BANKRUPT", bankruptRoll.getCode(), "Insolvent g1 enters Ghost mode");
        assertEquals(PlayerStatus.GHOST, g1.getStatus(), "g1 status is GHOST");
        assertEquals(g2.getId(), g1.getNemesisId(), "g1 nemesis is creditor g2");
        assertEquals(Player.GHOST_START_GRUDGE, g1.getGrudgePoints(), "g1 starts with GHOST_START_GRUDGE=1");
        assertEquals(g2, tile1.getOwner(), "g1 property transferred to creditor g2");
        assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.PLAYER_BANKRUPT
                && "true".equals(e.getData().get("becameGhost"))
                && g2.getId().equals(e.getData().get("nemesisId"))),
                "PLAYER_BANKRUPT emitted with becameGhost=true");

        // 2. Ghost is NOT skipped in turn rotation and gains +1 grudge per own turn
        assertEquals(g2, room.getCurrentPlayer(), "Turn advanced to g2");
        room.setForcedDiceValue(2); // community chest #2 (non-double: wait 2 could be 1+1, use 3!)
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-r1");
        engine.endTurn(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-e1");

        assertEquals(g3, room.getCurrentPlayer(), "Turn advanced to g3");
        room.setForcedDiceValue(3);
        engine.rollDice(room.getId(), g3.getId(), room.getTurnId(), "gh-g3-r1");
        engine.endTurn(room.getId(), g3.getId(), room.getTurnId(), "gh-g3-e1");

        assertEquals(g1, room.getCurrentPlayer(), "GHOST g1 is NOT skipped in turn rotation");
        assertEquals(Player.GHOST_START_GRUDGE + Player.GHOST_GRUDGE_PER_TURN, g1.getGrudgePoints(),
                "GHOST gained +1 grudge on turn start");
        assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.GHOST_GRUDGE_GAINED),
                "GHOST_GRUDGE_GAINED emitted");

        // 3. Ghost moveGhost: passes GO without $200, haunts nemesis properties for 2 turns (-50% rent & NO_UPGRADE)
        g1.setPosition(39);
        int g1CashBeforePassGo = g1.getMoney();
        engine.rollDice(room.getId(), g1.getId(), room.getTurnId(), "gh-ghost-passgo");
        assertEquals(g1CashBeforePassGo, g1.getMoney(), "Ghost passing GO receives NO $200 salary");

        // Advance back to g1, place g2 properties across tiles 1..12 and haunt from 0 with RENT_HALVED
        room.setForcedDiceValue(3);
        assertTrue(engine.rollDice(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-r2").isSuccess(), "g2 rolls 2");
        if (engine.getEffectivePhase() == TurnPhase.AWAITING_GHOST_INTERRUPT) {
            assertTrue(engine.ghostPassInterrupt(room.getId(), g1.getId(), room.getTurnId(), "gh-pass-g2-2").isSuccess(), "pass g2 interrupt");
        }
        assertTrue(engine.endTurn(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-e2").isSuccess(), "g2 ends turn 2");
        room.setForcedDiceValue(3);
        assertTrue(engine.rollDice(room.getId(), g3.getId(), room.getTurnId(), "gh-g3-r2").isSuccess(), "g3 rolls 2");
        if (engine.getEffectivePhase() == TurnPhase.AWAITING_GHOST_INTERRUPT) {
            assertTrue(engine.ghostPassInterrupt(room.getId(), g1.getId(), room.getTurnId(), "gh-pass-g3-2").isSuccess(), "pass g3 interrupt");
        }
        assertTrue(engine.endTurn(room.getId(), g3.getId(), room.getTurnId(), "gh-g3-e2").isSuccess(), "g3 ends turn 2");

        for (int idx : new int[]{1, 5, 6, 8, 9, 11, 12}) {
            Tile t = room.getBoard().getTile(idx);
            if (t instanceof PropertyTile pt && pt.getOwner() == null) {
                g2.receivePropertyInternal(pt);
            }
        }
        g1.setPosition(0);
        ActionResult selectHalved = engine.selectGhostCurse(room.getId(), g1.getId(), PropertyTile.HauntEffect.RENT_HALVED, "gh-c1");
        assertTrue(selectHalved.isSuccess(), "selectGhostCurse RENT_HALVED succeeds");
        int eventsBeforeHaunt = events.size();
        assertTrue(engine.rollDice(room.getId(), g1.getId(), room.getTurnId(), "gh-ghost-haunt1").isSuccess(), "g1 ghost roll succeeds");
        List<EngineEvent> hauntEvents = events.subList(eventsBeforeHaunt, events.size()).stream()
                .filter(e -> e.getType() == EngineEvent.Type.TILE_HAUNTED)
                .toList();
        assertTrue(!hauntEvents.isEmpty(), "Ghost roll emitted TILE_HAUNTED on nemesis tiles");
        int hauntedTileIdx = Integer.parseInt(hauntEvents.get(0).getData().get("tileIndex"));
        PropertyTile hauntedProp = (PropertyTile) room.getBoard().getTile(hauntedTileIdx);
        assertTrue(hauntedProp.isRentHalvedByHaunt(), "Haunted property has RENT_HALVED");
        assertEquals(2, hauntedProp.getHauntTurnsRemaining(), "Haunt lasts 2 owner turns");
        int normalRent = hauntedProp.calculateRent(room);
        int g3BeforeHauntLand = g3.getMoney();
        hauntedProp.onLand(g3, room);
        int actualHauntedRentPaid = g3BeforeHauntLand - g3.getMoney();
        assertEquals(normalRent / 2, actualHauntedRentPaid, "Haunted onLand rent charged is exactly 50% of normal rent");

        // Switch curse to NO_UPGRADE and verify upgrade block + 2-turn tickHaunt expiry
        assertTrue(engine.selectGhostCurse(room.getId(), g1.getId(), PropertyTile.HauntEffect.NO_UPGRADE, "gh-c2").isSuccess(),
                "selectGhostCurse NO_UPGRADE succeeds");
        StreetProperty tile6 = (StreetProperty) room.getBoard().getTile(6);
        tile6.haunt(g1.getId(), PropertyTile.HauntEffect.NO_UPGRADE, 2);
        assertTrue(tile6.isUpgradeBlockedByHaunt(), "Tile 6 upgrade blocked by haunt");

        // 4. Ghost Interrupt: bounds 2/12 rejection & ±1 manipulation costing 2 grudge
        g1.addGrudgePoints(5); // plenty of grudge
        g2.setPosition(0);
        room.setForcedDiceValue(2); // total = 2 (cannot -1)
        ActionResult openMin = engine.rollDice(room.getId(), g2.getId(), room.getTurnId(), "gh-int-min");
        assertEquals("AWAITING_GHOST_INTERRUPT", openMin.getCode(), "Opens AWAITING_GHOST_INTERRUPT");
        assertEquals(TurnPhase.AWAITING_GHOST_INTERRUPT, engine.getEffectivePhase(), "Phase is AWAITING_GHOST_INTERRUPT");

        int intTurn1 = room.getTurnId();
        ActionResult badMinus = engine.ghostNudgeDice(room.getId(), g1.getId(), intTurn1, -1, "gh-nudge-bad-min");
        assertEquals("DICE_LIMIT_REACHED", badMinus.getCode(), "Nudge -1 at total=2 rejected with DICE_LIMIT_REACHED");

        int grudgeBefore = g1.getGrudgePoints();
        ActionResult okPlus = engine.ghostNudgeDice(room.getId(), g1.getId(), intTurn1, 1, "gh-nudge-plus");
        assertTrue(okPlus.isSuccess(), "Nudge +1 at total=2 succeeds");
        assertEquals(grudgeBefore - Player.GHOST_NUDGE_COST, g1.getGrudgePoints(), "Deducted 2 grudge points");
        assertEquals(3, room.getLastDice().getTotal(), "Dice total updated from 2 to 3");
        assertEquals(3, g2.getPosition(), "g2 moved 3 steps to tile #3 after +1 nudge");

        // g2 ends turn #1 -> tile6 haunt turns decrement 2 -> 1
        engine.endTurn(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-end-tick1");
        assertEquals(1, tile6.getHauntTurnsRemaining(), "Haunt turns decremented to 1 after g2's 1st turn");

        // g3 rolls 12 -> test +1 at 12 rejected & -1 at 12 accepted
        g3.setPosition(0);
        room.setForcedDiceValue(12);
        ActionResult openMax = engine.rollDice(room.getId(), g3.getId(), room.getTurnId(), "gh-int-max");
        assertEquals("AWAITING_GHOST_INTERRUPT", openMax.getCode(), "Opens interrupt on g3 roll 12");
        int intTurnMax = room.getTurnId();
        assertEquals("DICE_LIMIT_REACHED",
                engine.ghostNudgeDice(room.getId(), g1.getId(), intTurnMax, 1, "gh-nudge-bad-max").getCode(),
                "Nudge +1 at total=12 rejected with DICE_LIMIT_REACHED");
        assertTrue(engine.ghostNudgeDice(room.getId(), g1.getId(), intTurnMax, -1, "gh-nudge-minus").isSuccess(),
                "Nudge -1 at total=12 succeeds");
        assertEquals(11, room.getLastDice().getTotal(), "Dice total updated 12 -> 11");
        assertEquals(11, g3.getPosition(), "g3 moved 11 steps");
        engine.endTurn(room.getId(), g3.getId(), room.getTurnId(), "gh-g3-end-max");

        // g1 passes turn, g2 revisits tile 6 while still haunted (1 turn left) -> NO_UPGRADE rejected!
        g1.setPosition(15);
        engine.rollDice(room.getId(), g1.getId(), room.getTurnId(), "gh-g1-skip");
        // Verify passInterrupt works on g2 turn too
        g2.setPosition(3);
        room.setForcedDiceValue(3); // 3 + 3 = 6 (tile 6 haunted NO_UPGRADE)
        engine.rollDice(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-revisit6");
        if (engine.getEffectivePhase() == TurnPhase.AWAITING_GHOST_INTERRUPT) {
            engine.ghostPassInterrupt(room.getId(), g1.getId(), room.getTurnId(), "gh-pass-6");
        }
        assertEquals(6, g2.getPosition(), "g2 landed on tile 6");
        ActionResult blockedUpg = engine.upgradeProperty(room.getId(), g2.getId(), room.getTurnId(), 6, "gh-upg-blocked");
        assertEquals("TILE_HAUNTED_NO_UPGRADE", blockedUpg.getCode(), "Upgrade rejected with TILE_HAUNTED_NO_UPGRADE");
        engine.endTurn(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-end-tick2");
        assertFalse(tile6.isHaunted(), "Haunt expired after 2nd owner turn");

        // 5. Ghost Revival: g1 manipulates g3 onto g2's Boardwalk (#39) hotel causing g3 insolvency -> g1 revives!
        StreetProperty boardwalk = (StreetProperty) room.getBoard().getTile(39);
        g2.receivePropertyInternal(boardwalk);
        boardwalk.setHasHotel(true); // rent >= 500_000 > g3 cash(20k) + liquidation(170k) = 190k
        StreetProperty g3Prop1 = (StreetProperty) room.getBoard().getTile(14);
        StreetProperty g3Prop2 = (StreetProperty) room.getBoard().getTile(16);
        g3.receivePropertyInternal(g3Prop1);
        g3.receivePropertyInternal(g3Prop2);
        g3.deductMoney(g3.getMoney());
        g3.addMoney(20_000);
        g3.setPosition(36); // roll 4 -> nudge -1 -> 3 => 36 + 3 = 39 (Boardwalk)
        g1.addGrudgePoints(4);
        room.setForcedDiceValue(4);
        assertTrue(engine.rollDice(room.getId(), g3.getId(), room.getTurnId(), "gh-g3-fatal-roll").isSuccess(), "g3 fatal roll");
        assertEquals(TurnPhase.AWAITING_GHOST_INTERRUPT, engine.getEffectivePhase(), "Interrupt open on g3 roll");
        assertTrue(engine.ghostNudgeDice(room.getId(), g1.getId(), room.getTurnId(), -1, "gh-g1-fatal-nudge").isSuccess(), "g1 fatal nudge");

        assertEquals(PlayerStatus.ACTIVE, g1.getStatus(), "g1 revived back to ACTIVE");
        assertTrue(g1.getMoney() >= Player.GHOST_REVIVAL_MIN_CASH, "g1 received at least GHOST_REVIVAL_MIN_CASH (400k)");
        assertNull(g1.getNemesisId(), "g1 nemesisId cleared on revival");
        assertEquals(0, g1.getGrudgePoints(), "g1 grudgePoints reset on revival");
        assertEquals(1, g1.getOwnedProperties().size(), "g1 received (2+1)/2 = 1 property from victim g3");
        assertEquals(PlayerStatus.GHOST, g3.getStatus(), "Victim g3 became GHOST while 2 living remain (g1, g2)");
        assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.GHOST_REVIVED), "GHOST_REVIVED emitted");

        // 6. Win condition ignores GHOST: bankrupt g2 while g3 is GHOST -> g1 wins LAST_PLAYER_STANDING
        g2.deductMoney(g2.getMoney());
        g2.addMoney(1_000);
        for (PropertyTile pt : new ArrayList<>(g2.getOwnedProperties())) {
            g2.transferProperty(pt, g1);
        }
        StreetProperty g1Hotel = (StreetProperty) room.getBoard().getTile(3);
        g1Hotel.setHasHotel(true);
        // Advance to g2's turn
        while (room.getStatus() == RoomStatus.PLAYING && room.getCurrentPlayer() != g2) {
            Player cur = room.getCurrentPlayer();
            if (cur == g3) {
                engine.rollDice(room.getId(), g3.getId(), room.getTurnId(), "gh-skip-g3-" + room.getTurnId());
            } else {
                room.setForcedDiceValue(3);
                engine.rollDice(room.getId(), cur.getId(), room.getTurnId(), "gh-skip-r-" + room.getTurnId());
                if (engine.getEffectivePhase() == TurnPhase.AWAITING_GHOST_INTERRUPT) {
                    engine.resolveGhostInterruptTimeout(room.getId(), room.getTurnId());
                }
                if (engine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                    engine.endTurn(room.getId(), cur.getId(), room.getTurnId(), "gh-skip-e-" + room.getTurnId());
                }
            }
        }
        g2.setPosition(36);
        room.setForcedDiceValue(3); // 36 + 3 = 39 (g1's Boardwalk hotel if transferred!)
        engine.rollDice(room.getId(), g2.getId(), room.getTurnId(), "gh-g2-die");
        if (engine.getEffectivePhase() == TurnPhase.AWAITING_GHOST_INTERRUPT) {
            engine.resolveGhostInterruptTimeout(room.getId(), room.getTurnId());
        }
        assertEquals(PlayerStatus.BANKRUPT, g2.getStatus(), "Last defeated opponent becomes BANKRUPT (not GHOST)");
        assertEquals(RoomStatus.FINISHED, room.getStatus(), "Game finishes ignoring GHOST g3");
        assertEquals(g1.getId(), room.getWinnerId(), "Living player g1 wins");
        assertEquals("LAST_PLAYER_STANDING", room.getWinReason(), "Win reason is LAST_PLAYER_STANDING");
    }

    @SuppressWarnings("unchecked")
    private void testSuiteH_OpeningOrderRollAndTieBreaker() throws Exception {
        // 1. Engine-level: double +10, earlier-roller tie-break, 30s timeout auto-roll 3x best -10, auto-roll tie-breaker round
        boolean observedDoubleBonus = false;
        boolean observedManualTieEarlierWins = false;
        for (int trial = 0; trial < 80 && !(observedDoubleBonus && observedManualTieEarlierWins); trial++) {
            GameRoom r = new GameRoom("ord-" + trial, "Order Room", 2);
            Player a = new Player("ord-a", "Alpha", 1_500_000);
            Player b = new Player("ord-b", "Beta", 1_500_000);
            r.addPlayer(a);
            r.addPlayer(b);
            GameEngine eng = new GameEngine(r);
            List<EngineEvent> evs = new CopyOnWriteArrayList<>();
            eng.addEventListener(evs::add);

            ActionResult startRes = eng.startGame(r.getId(), "ord-start-" + trial, true);
            assertEquals("ORDER_ROLLING", startRes.getCode(), "startGame(..., true) starts in ORDER_ROLLING");
            assertEquals(TurnPhase.ORDER_ROLLING, eng.getCurrentPhase(), "Phase is ORDER_ROLLING");
            assertTrue(evs.stream().anyMatch(e -> e.getType() == EngineEvent.Type.ORDER_ROLL_STARTED), "ORDER_ROLL_STARTED emitted");

            assertTrue(eng.submitOrderRoll(r.getId(), a.getId(), "ord-ra-" + trial).isSuccess(), "a rolls order");
            assertTrue(eng.submitOrderRoll(r.getId(), b.getId(), "ord-rb-" + trial).isSuccess(), "b rolls order");

            assertEquals(TurnPhase.AWAITING_ROLL, eng.getCurrentPhase(), "Manual rollers never enter tie-breaker; immediately AWAITING_ROLL");
            assertFalse(evs.stream().anyMatch(e -> e.getType() == EngineEvent.Type.ORDER_ROLL_TIEBREAKER),
                    "Manual tie uses earlier-roller tie-break (no ORDER_ROLL_TIEBREAKER)");

            List<EngineEvent> subs = evs.stream().filter(e -> e.getType() == EngineEvent.Type.ORDER_ROLL_SUBMITTED).toList();
            assertEquals(2, subs.size(), "2 ORDER_ROLL_SUBMITTED events");
            Map<String, String> dA = subs.get(0).getData();
            Map<String, String> dB = subs.get(1).getData();
            int bonusA = Integer.parseInt(dA.get("bonus"));
            int scoreA = Integer.parseInt(dA.get("finalScore"));
            int scoreB = Integer.parseInt(dB.get("finalScore"));
            if ("true".equals(dA.get("isDouble"))) {
                assertEquals(10, bonusA, "Double grants +10 bonus");
                observedDoubleBonus = true;
            }
            if (scoreA == scoreB) {
                assertEquals(a, r.getCurrentPlayer(), "Earlier roller Alpha wins manual tie");
                observedManualTieEarlierWins = true;
            }
        }
        assertTrue(observedDoubleBonus, "Observed double +10 bonus in Order Roll");
        assertTrue(observedManualTieEarlierWins, "Observed earlier-roller tie-break in Order Roll");

        // 2. Timeout auto-roll (3x best -10) and auto-roll tie-breaker round
        boolean observedAutoTieBreaker = false;
        for (int trial = 0; trial < 120 && !observedAutoTieBreaker; trial++) {
            GameRoom r = new GameRoom("ord-to-" + trial, "Order Timeout", 2);
            Player a = new Player("ot-a", "AutoA", 1_500_000);
            Player b = new Player("ot-b", "AutoB", 1_500_000);
            r.addPlayer(a);
            r.addPlayer(b);
            GameEngine eng = new GameEngine(r);
            List<EngineEvent> evs = new CopyOnWriteArrayList<>();
            eng.addEventListener(evs::add);

            eng.startGame(r.getId(), "ot-start-" + trial, true);
            ActionResult toRes = eng.resolveOrderRollTimeout(r.getId(), 1);
            assertTrue(toRes.isSuccess(), "resolveOrderRollTimeout succeeds");

            List<EngineEvent> subs = evs.stream().filter(e -> e.getType() == EngineEvent.Type.ORDER_ROLL_SUBMITTED).toList();
            assertEquals(2, subs.size(), "Both non-rollers auto-rolled");
            for (EngineEvent sub : subs) {
                assertEquals("true", sub.getData().get("autoRolled"), "Marked autoRolled=true");
                assertEquals("-10", sub.getData().get("penalty"), "Auto-roll applies -10 penalty");
            }

            if (eng.getCurrentPhase() == TurnPhase.ORDER_ROLLING && eng.getOrderRollRound() == 2) {
                observedAutoTieBreaker = true;
                assertTrue(evs.stream().anyMatch(e -> e.getType() == EngineEvent.Type.ORDER_ROLL_TIEBREAKER),
                        "ORDER_ROLL_TIEBREAKER emitted on tied auto-roll scores");
                assertEquals(2, eng.getActiveOrderRollPlayerIds().size(), "Both tied auto-rollers in round 2");
                // Resolve round 2 manually
                eng.submitOrderRoll(r.getId(), a.getId(), "ot-r2a-" + trial);
                eng.submitOrderRoll(r.getId(), b.getId(), "ot-r2b-" + trial);
                assertEquals(TurnPhase.AWAITING_ROLL, eng.getCurrentPhase(), "Round 2 finishes into AWAITING_ROLL");
            }
        }
        assertTrue(observedAutoTieBreaker, "Observed auto-roll tie-breaker round");

        // 3. STOMP /order-roll + orderRoll snapshot DTO check
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser u1 = registerViaRest(port, "ordWs1", "pass1234", "Ord1");
            AuthUser u2 = registerViaRest(port, "ordWs2", "pass1234", "Ord2");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"Order WS\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}").statusCode,
                    "u2 joins order ws");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}").statusCode,
                    "u1 starts order ws");

            String topicDest = "/topic/room/" + roomId;
            try (StompWsClient c1 = new StompWsClient("127.0.0.1", port, "/ws", null);
                 StompWsClient c2 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", c1.connectAndExpectFrame("Bearer " + u1.token, 4000).command, "c1 CONNECTED");
                assertEquals("CONNECTED", c2.connectAndExpectFrame("Bearer " + u2.token, 4000).command, "c2 CONNECTED");
                c1.subscribe("sub-1", topicDest);
                c2.subscribe("sub-2", topicDest);
                Map<String, Object> ordSnap = awaitGameSnapshot(c1, topicDest, 4000);
                awaitGameSnapshot(c2, topicDest, 4000);
                assertEquals("ORDER_ROLLING", ordSnap.get("phase"), "Snapshot phase is ORDER_ROLLING");
                Map<String, Object> orderRollObj = (Map<String, Object>) ordSnap.get("orderRoll");
                assertNotNull(orderRollObj, "Snapshot contains orderRoll object");
                assertEquals(1, ((Number) orderRollObj.get("round")).intValue(), "orderRoll.round == 1");
                assertEquals(30, ((Number) orderRollObj.get("timeoutSeconds")).intValue(), "orderRoll.timeoutSeconds == 30");

                Map<String, Object> finalSnap = completeOrderRoll(roomId, topicDest, List.of(c1, c2), List.of(c1, c2)).get(0);
                assertEquals("AWAITING_ROLL", finalSnap.get("phase"), "After /order-roll phase is AWAITING_ROLL");
            }
        }
    }

    private void testSuiteH_ChronologicalLogOrdering() throws Exception {
        GatewayConfig config = new GatewayConfig(0, "dev", null, TEST_JWT_SECRET, 3600_000L);
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        RoomManagerService rms = new RoomManagerService();
        ApiGatewayServer server = new ApiGatewayServer(
                config, originFilter, jwtProvider, userRepository, rms,
                new AuthRestController(userRepository, passwordEncoder, jwtProvider),
                new RoomRestController(rms),
                new GameWebSocketController());
        server.start();
        try {
            int port = server.getPort();
            AuthUser u1 = registerViaRest(port, "logU1", "pass1234", "LogOne");
            AuthUser u2 = registerViaRest(port, "logU2", "pass1234", "LogTwo");
            AuthUser u3 = registerViaRest(port, "logU3", "pass1234", "LogThree");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);
            Map<String, String> h3 = Map.of("Authorization", "Bearer " + u3.token);

            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"Log Order Room\",\"maxPlayers\":3}").body).get("payload")).get("roomId");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", h3, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", h1, "{}");

            GameRoom room = rms.getRoom(roomId);
            GameEngine engine = rms.getEngine(roomId);
            completeOrderRollDirect(engine, roomId);

            Player p1 = room.getPlayers().get(0);
            Player p2 = room.getPlayers().get(1);
            Player p3 = room.getPlayers().get(2);

            // Give p2 tile #3 so p1 pays rent on roll 3
            p2.receivePropertyInternal((StreetProperty) room.getBoard().getTile(3));
            room.setForcedDiceValue(3);
            engine.rollDice(roomId, p1.getId(), room.getTurnId(), "log-rent");
            engine.endTurn(roomId, p1.getId(), room.getTurnId(), "log-e1");

            // p2 rolls 4 -> TaxTile -> TAX_PAID
            room.setForcedDiceValue(4);
            engine.rollDice(roomId, p2.getId(), room.getTurnId(), "log-tax");
            engine.endTurn(roomId, p2.getId(), room.getTurnId(), "log-e2");

            // p3 rolls 2 -> Community Chest #2 -> CARD_DRAWN
            room.setForcedDiceValue(2);
            engine.rollDice(roomId, p3.getId(), room.getTurnId(), "log-card");
            engine.endTurn(roomId, p3.getId(), room.getTurnId(), "log-e3");

            // Make p1 a ghost of p2, give p2 tiles 1..12, ghost rolls -> DICE_ROLLED before TILE_HAUNTED
            p1.enterGhostMode(p2);
            for (int idx : new int[]{1, 5, 6, 8, 9, 11, 12}) {
                Tile t = room.getBoard().getTile(idx);
                if (t instanceof PropertyTile pt && pt.getOwner() == null) {
                    p2.receivePropertyInternal(pt);
                }
            }
            p1.setPosition(0);
            engine.rollDice(roomId, p1.getId(), room.getTurnId(), "log-ghost");

            // Timeline is newest-first; reverse to oldest-first and verify causal id order
            List<RoomManagerService.RoomLogEntry> chronological = new ArrayList<>(rms.getRoomTimeline(roomId));
            java.util.Collections.reverse(chronological);

            long rentDiceId = findLogId(chronological, p1.getName() + " gieo ", "#3");
            long rentPaidId = findLogId(chronological, p1.getName() + " trả $", "tiền thuê");
            assertTrue(rentDiceId > 0 && rentPaidId > rentDiceId,
                    "DICE_ROLLED logged strictly before RENT_PAID (" + rentDiceId + " < " + rentPaidId + ")");

            long taxDiceId = findLogId(chronological, p2.getName() + " gieo ", "#4");
            long taxPaidId = findLogId(chronological, p2.getName() + " nộp $", null);
            assertTrue(taxDiceId > 0 && taxPaidId > taxDiceId,
                    "DICE_ROLLED logged strictly before TAX_PAID (" + taxDiceId + " < " + taxPaidId + ")");

            long cardDiceId = findLogId(chronological, p3.getName() + " gieo ", "#2");
            long cardDrawnId = findLogId(chronological, p3.getName() + " rút thẻ ", null);
            assertTrue(cardDiceId > 0 && cardDrawnId > cardDiceId,
                    "DICE_ROLLED logged strictly before CARD_DRAWN (" + cardDiceId + " < " + cardDrawnId + ")");

            long ghostDiceId = findLogId(chronological, p1.getName() + " (Bóng ma) gieo ", null);
            long hauntedId = findLogId(chronological, p1.getName() + " ám ", null);
            assertTrue(ghostDiceId > 0 && hauntedId > ghostDiceId,
                    "Ghost DICE_ROLLED logged strictly before TILE_HAUNTED (" + ghostDiceId + " < " + hauntedId + ")");
        } finally {
            server.stop();
            rms.shutdown();
        }
    }

    private static long findLogId(List<RoomManagerService.RoomLogEntry> chronological, String part1, String part2) {
        for (RoomManagerService.RoomLogEntry e : chronological) {
            if (e.message().contains(part1) && (part2 == null || e.message().contains(part2))) {
                return e.id();
            }
        }
        return -1L;
    }

    @SuppressWarnings("unchecked")
    private void testSuiteH_LeaveDetachActiveRoomAndSurrender() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser u1 = registerViaRest(port, "detU1", "pass1234", "Detach Host");
            AuthUser u2 = registerViaRest(port, "detU2", "pass1234", "Detach Guest");
            AuthUser u3 = registerViaRest(port, "detU3", "pass1234", "Other Host");
            Map<String, String> h1 = Map.of("Authorization", "Bearer " + u1.token);
            Map<String, String> h2 = Map.of("Authorization", "Bearer " + u2.token);
            Map<String, String> h3 = Map.of("Authorization", "Bearer " + u3.token);

            // Create room1 + room2 (u3)
            String room1 = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h1,
                            "{\"roomName\":\"Active Arena\",\"maxPlayers\":2}").body).get("payload")).get("roomId");
            String room2 = (String) MiniJson.parseObject((String) MiniJson.parseObject(
                    RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", h3,
                            "{\"roomName\":\"Other Arena\",\"maxPlayers\":2}").body).get("payload")).get("roomId");

            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + room1 + "/join", h2, "{}");
            RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + room1 + "/start", h1, "{}");

            // 1. /api/v1/rooms/active & /api/v1/auth/me include activeRoom
            HttpResponse activeRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/active", h1, null);
            assertEquals(200, activeRes.statusCode, "GET /rooms/active -> 200");
            Map<String, Object> activePayload = MiniJson.parseObject((String) MiniJson.parseObject(activeRes.body).get("payload"));
            Map<String, Object> activeRoom = (Map<String, Object>) activePayload.get("activeRoom");
            assertNotNull(activeRoom, "activeRoom is non-null");
            assertEquals(room1, activeRoom.get("roomId"), "activeRoom.roomId matches room1");
            assertEquals("PLAYING", activeRoom.get("status"), "activeRoom.status is PLAYING");

            HttpResponse meRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me", h1, null);
            Map<String, Object> mePayload = MiniJson.parseObject((String) MiniJson.parseObject(meRes.body).get("payload"));
            assertNotNull(mePayload.get("activeRoom"), "/auth/me includes activeRoom");

            // 2. 1 Active Room Limit: joining room2 while in room1 -> 422 ALREADY_IN_ANOTHER_ROOM
            HttpResponse joinConflict = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + room2 + "/join", h1, "{}");
            assertEquals(422, joinConflict.statusCode, "Join another room while active -> 422");
            assertEquals("ALREADY_IN_ANOTHER_ROOM", extractErrorCode(joinConflict.body), "Error ALREADY_IN_ANOTHER_ROOM");

            // 3. POST /leave in PLAYING returns ROOM_DETACHED without surrendering
            HttpResponse leavePlaying = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + room1 + "/leave", h1, "{}");
            assertEquals(200, leavePlaying.statusCode, "Leave in PLAYING -> 200");
            assertEquals("ROOM_DETACHED", MiniJson.parseObject(leavePlaying.body).get("type"), "Type ROOM_DETACHED");

            // Still has activeRoom and still blocked from joining room2
            HttpResponse stillActive = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/active", h1, null);
            Map<String, Object> stillActiveObj = (Map<String, Object>) MiniJson.parseObject(
                    (String) MiniJson.parseObject(stillActive.body).get("payload")).get("activeRoom");
            assertEquals(room1, stillActiveObj.get("roomId"), "Still attached to room1 after ROOM_DETACHED");
            assertEquals(422, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + room2 + "/join", h1, "{}").statusCode,
                    "Still blocked from room2 after detach");

            // 4. POST /surrender sets BANKRUPT, finishes 2-player match, and clears activeRoom
            HttpResponse surrRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + room1 + "/surrender", h1, "{}");
            assertEquals(200, surrRes.statusCode, "POST /surrender -> 200");
            assertEquals("PLAYER_SURRENDERED", MiniJson.parseObject(surrRes.body).get("type"), "Type PLAYER_SURRENDERED");

            HttpResponse snapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + room1 + "/snapshot", h2, null);
            Map<String, Object> snap = MiniJson.parseObject((String) MiniJson.parseObject(snapRes.body).get("payload"));
            assertEquals("FINISHED", snap.get("roomStatus"), "Room finished after surrender");
            assertEquals("BANKRUPT", findPlayerInSnapshot(snap, u1.userId).get("status"), "Surrendering player status is BANKRUPT");

            HttpResponse clearedActive = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/active", h1, null);
            Map<String, Object> clearedPayload = MiniJson.parseObject((String) MiniJson.parseObject(clearedActive.body).get("payload"));
            assertNull(clearedPayload.get("activeRoom"), "activeRoom is null after surrender");
        }
    }

    private void testSuiteH_SingleSessionConflictTakeoverAndLogout() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            registerViaRest(port, "sessUser", "pass1234", "Session User");

            // 1. Initial login -> 200
            HttpResponse login1 = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null,
                    "{\"username\":\"sessUser\",\"password\":\"pass1234\"}");
            assertEquals(200, login1.statusCode, "Initial login -> 200");
            Map<String, Object> p1 = MiniJson.parseObject((String) MiniJson.parseObject(login1.body).get("payload"));
            String tok1 = (String) p1.get("accessToken");
            assertNotNull(p1.get("sessionId"), "Login payload includes sessionId");

            // 2. Second login without forceLogin -> 428 SESSION_CONFLICT (and tok1 remains valid)
            HttpResponse conflict = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null,
                    "{\"username\":\"sessUser\",\"password\":\"pass1234\"}");
            assertEquals(428, conflict.statusCode, "Second login without forceLogin -> 428");
            assertEquals("SESSION_CONFLICT", extractErrorCode(conflict.body), "Error is SESSION_CONFLICT");
            assertEquals("1", conflict.headers.get("x-monopoly-origin"), "X-Monopoly-Origin header == 1");
            assertTrue(conflict.headers.getOrDefault("cache-control", "").contains("no-store"), "Cache-Control contains no-store");
            assertEquals("SESSION_CONFLICT", conflict.headers.get("x-app-error-code"), "X-App-Error-Code == SESSION_CONFLICT");
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me",
                    Map.of("Authorization", "Bearer " + tok1), null).statusCode, "tok1 stays valid after 428");

            // 3. Connect WS with tok1, then forceLogin -> old token gets 401 SESSION_REVOKED & old WS receives ERROR and closes
            try (StompWsClient ws1 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                assertEquals("CONNECTED", ws1.connectAndExpectFrame("Bearer " + tok1, 4000).command, "ws1 CONNECTED");

                HttpResponse forceRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null,
                        "{\"username\":\"sessUser\",\"password\":\"pass1234\",\"forceLogin\":true}");
                assertEquals(200, forceRes.statusCode, "forceLogin -> 200");
                String tok2 = (String) MiniJson.parseObject((String) MiniJson.parseObject(forceRes.body).get("payload")).get("accessToken");

                // Old token REST -> 401 SESSION_REVOKED
                HttpResponse revokedMe = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me",
                        Map.of("Authorization", "Bearer " + tok1), null);
                assertEquals(401, revokedMe.statusCode, "Old token /auth/me -> 401");
                assertEquals("SESSION_REVOKED", extractErrorCode(revokedMe.body), "Error is SESSION_REVOKED");

                // Old WS -> STOMP ERROR SESSION_REVOKED
                StompFrame ws1Err = ws1.awaitAndConsume(f -> "ERROR".equals(f.command), 4000);
                assertNotNull(ws1Err, "Old WS received STOMP ERROR on session replacement");
                assertTrue(ws1Err.body != null && ws1Err.body.contains("SESSION_REVOKED"),
                        "Old WS ERROR mentions SESSION_REVOKED");

                // 4. /auth/takeover revokes tok2 and returns new tok3
                try (StompWsClient ws2 = new StompWsClient("127.0.0.1", port, "/ws", null)) {
                    assertEquals("CONNECTED", ws2.connectAndExpectFrame("Bearer " + tok2, 4000).command, "ws2 CONNECTED");

                    HttpResponse takeRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/takeover",
                            Map.of("Authorization", "Bearer " + tok2), "{}");
                    assertEquals(200, takeRes.statusCode, "POST /auth/takeover -> 200");
                    assertEquals("AUTH_TAKEN_OVER", MiniJson.parseObject(takeRes.body).get("type"), "Type AUTH_TAKEN_OVER");
                    String tok3 = (String) MiniJson.parseObject((String) MiniJson.parseObject(takeRes.body).get("payload")).get("accessToken");

                    HttpResponse rev2 = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/auth/me",
                            Map.of("Authorization", "Bearer " + tok2), null);
                    assertEquals(401, rev2.statusCode, "tok2 revoked after takeover");
                    assertEquals("SESSION_REVOKED", extractErrorCode(rev2.body), "tok2 error SESSION_REVOKED");

                    StompFrame ws2Err = ws2.awaitAndConsume(f -> "ERROR".equals(f.command), 4000);
                    assertNotNull(ws2Err, "ws2 kicked on takeover");

                    // 5. /auth/logout clears session so normal login succeeds without 409
                    HttpResponse outRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/logout",
                            Map.of("Authorization", "Bearer " + tok3), "{}");
                    assertEquals(200, outRes.statusCode, "POST /auth/logout -> 200");
                    assertEquals("AUTH_LOGGED_OUT", MiniJson.parseObject(outRes.body).get("type"), "Type AUTH_LOGGED_OUT");

                    HttpResponse loginAfterLogout = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/login", null,
                            "{\"username\":\"sessUser\",\"password\":\"pass1234\"}");
                    assertEquals(200, loginAfterLogout.statusCode, "Login after logout succeeds without 409");
                }
            }
        }
    }

    private void testSuiteH_Afk10TurnsAndBonusRollExemption() {
        // 1. Bonus roll timeout does NOT increment AFK a second time in the same turn (dedicated room)
        GameRoom bonusRoom = new GameRoom("suite-h-afk-bonus", "AFK Bonus Room", 2);
        Player bp1 = new Player("afkb-1", "BonusAfk", 2_000_000);
        Player bp2 = new Player("afkb-2", "BonusOther", 2_000_000);
        bonusRoom.addPlayer(bp1);
        bonusRoom.addPlayer(bp2);
        GameEngine bonusEngine = new GameEngine(bonusRoom);
        assertTrue(bonusEngine.startGame(), "Start AFK bonus room");

        boolean verifiedBonus = false;
        for (int attempt = 0; attempt < 60 && bonusRoom.getStatus() == RoomStatus.PLAYING; attempt++) {
            while (bonusRoom.getStatus() == RoomStatus.PLAYING && bonusRoom.getCurrentPlayer() != bp1) {
                Player cur = bonusRoom.getCurrentPlayer();
                int t = bonusRoom.getTurnId();
                bonusRoom.setForcedDiceValue(3);
                bonusEngine.rollDice(bonusRoom.getId(), cur.getId(), t, "afkb-skip-r-" + attempt + "-" + t);
                if (bonusEngine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                    bonusEngine.endTurn(bonusRoom.getId(), cur.getId(), t, "afkb-skip-e-" + attempt + "-" + t);
                }
            }
            if (bonusRoom.getStatus() != RoomStatus.PLAYING) break;
            bp1.setPosition(0);
            int tid = bonusRoom.getTurnId();
            bonusEngine.rollDice(bonusRoom.getId(), bp1.getId(), tid, "afkb-dbl-r-" + attempt);
            if (bonusRoom.getLastDice() != null && bonusRoom.getLastDice().isDouble()
                    && bonusEngine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                ActionResult er = bonusEngine.endTurn(bonusRoom.getId(), bp1.getId(), tid, "afkb-dbl-e-" + attempt);
                assertEquals("EXTRA_ROLL", er.getCode(), "Got EXTRA_ROLL on doubles");
                ActionResult toBonus = bonusEngine.handleTimeout(bonusRoom.getId(), bp1.getId(), tid, "afkb-to-bonus");
                assertTrue(toBonus.isSuccess(), "Timeout on bonus roll succeeds");
                assertEquals(0, bp1.getConsecutiveAfkTurns(), "Bonus roll timeout did NOT increment AFK");
                verifiedBonus = true;
                break;
            }
            if (bonusEngine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                bonusEngine.endTurn(bonusRoom.getId(), bp1.getId(), tid, "afkb-norm-e-" + attempt);
            }
        }
        assertTrue(verifiedBonus, "Verified bonus roll timeout does not increment AFK");

        // 2 & 3. Fresh room for 3 timeouts -> manual reset to 0 -> 10 consecutive timeouts -> AFK_SURRENDER
        GameRoom room = new GameRoom("suite-h-afk", "AFK Room", 3);
        room.getSettings().setWinTwoHotelMonopolies(false);
        room.getSettings().setWinThreeRailroads(false);
        room.getSettings().setWinThreeColorMonopolies(false);
        room.getSettings().setWinTurnLimit(false);
        Player p1 = new Player("afk-1", "AfkUser", 2_000_000);
        Player p2 = new Player("afk-2", "Active2", 2_000_000);
        Player p3 = new Player("afk-3", "Active3", 2_000_000);
        room.addPlayer(p1);
        room.addPlayer(p2);
        room.addPlayer(p3);
        GameEngine engine = new GameEngine(room);
        List<EngineEvent> events = new CopyOnWriteArrayList<>();
        engine.addEventListener(events::add);
        assertTrue(engine.startGame(), "Start 3-player AFK room");

        // 2. 3 timeouts -> AFK=3, then manual action resets AFK to 0
        for (int k = 1; k <= 3; k++) {
            int tid = room.getTurnId();
            ActionResult to = engine.handleTimeout(room.getId(), p1.getId(), tid, "afk-pre-" + k);
            assertEquals("OK", to.getCode(), "Timeout #" + k + " OK");
            assertEquals(k, p1.getConsecutiveAfkTurns(), "AFK count == " + k);
            room.setForcedDiceValue(3);
            BotController.processBotTurn(engine);
            while (room.getCurrentPlayer() != p1) {
                Player cur = room.getCurrentPlayer();
                int t = room.getTurnId();
                room.setForcedDiceValue(3);
                engine.rollDice(room.getId(), cur.getId(), t, "afk-adv-r-" + k + "-" + t);
                if (engine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                    engine.endTurn(room.getId(), cur.getId(), t, "afk-adv-e-" + k + "-" + t);
                }
            }
        }
        // Manual roll resets AFK to 0
        int manualTid = room.getTurnId();
        room.setForcedDiceValue(3);
        assertTrue(engine.rollDice(room.getId(), p1.getId(), manualTid, "afk-manual-reset").isSuccess(), "Manual roll succeeds");
        assertEquals(0, p1.getConsecutiveAfkTurns(), "Manual action resets AFK to 0");
        if (engine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
            engine.endTurn(room.getId(), p1.getId(), manualTid, "afk-manual-end");
        }

        // 3. 10 consecutive timeouts -> 10th triggers AFK_SURRENDER (BANKRUPT)
        for (int k = 1; k <= 10; k++) {
            while (room.getCurrentPlayer() != p1) {
                Player cur = room.getCurrentPlayer();
                int t = room.getTurnId();
                room.setForcedDiceValue(3);
                engine.rollDice(room.getId(), cur.getId(), t, "afk10-adv-r-" + k + "-" + t);
                if (engine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                    engine.endTurn(room.getId(), cur.getId(), t, "afk10-adv-e-" + k + "-" + t);
                }
            }
            int tid = room.getTurnId();
            ActionResult to = engine.handleTimeout(room.getId(), p1.getId(), tid, "afk10-to-" + k);
            if (k < 10) {
                assertEquals("OK", to.getCode(), "Timeout #" + k + " does not surrender yet");
                assertEquals(k, p1.getConsecutiveAfkTurns(), "AFK count == " + k);
                assertTrue(p1.isLiving(), "Still living at AFK " + k);
                room.setForcedDiceValue(3);
                BotController.processBotTurn(engine);
            } else {
                assertEquals("AFK_SURRENDER", to.getCode(), "10th consecutive timeout triggers AFK_SURRENDER");
                assertEquals(PlayerStatus.BANKRUPT, p1.getStatus(), "p1 set to BANKRUPT (not GHOST) on AFK_SURRENDER");
                    assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.PLAYER_SURRENDERED
                        && "AFK_LIMIT".equals(e.getData().get("reason"))),
                        "PLAYER_SURRENDERED emitted with reason=AFK_LIMIT");
            }
        }
    }

    // =========================================================================
    // SUITE I: ROOM PASSWORD, IN-ROOM SETTINGS, WIN CONDITIONS, ENDLESS VOTE & DB
    // =========================================================================

    private void testSuiteI_RoomPasswordCreateAndJoin() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser host = registerViaRest(port, "pwHost", "pass1234", "PW Host");
            AuthUser guest = registerViaRest(port, "pwGuest", "pass1234", "PW Guest");
            Map<String, String> hHost = Map.of("Authorization", "Bearer " + host.token);
            Map<String, String> hGuest = Map.of("Authorization", "Bearer " + guest.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", hHost,
                    "{\"roomName\":\"Private Room\",\"maxPlayers\":4,\"password\":\"secret99\"}");
            assertEquals(201, createRes.statusCode, "Create password room -> 201");
            Map<String, Object> summary = MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload"));
            String roomId = (String) summary.get("roomId");
            assertEquals(Boolean.TRUE, summary.get("hasPassword"), "Summary hasPassword == true");

            HttpResponse listRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms", hGuest, null);
            assertEquals(200, listRes.statusCode, "List rooms -> 200");
            List<Object> rooms = MiniJson.parseArray((String) MiniJson.parseObject(listRes.body).get("payload"));
            assertEquals(1, rooms.size(), "1 room in list");
            assertEquals(Boolean.TRUE, ((Map<?, ?>) rooms.get(0)).get("hasPassword"), "List item hasPassword == true");

            // Join without password -> 422 INVALID_ROOM_PASSWORD
            HttpResponse missingPw = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", hGuest, "{}");
            assertEquals(422, missingPw.statusCode, "Join without password -> 422");
            assertEquals("INVALID_ROOM_PASSWORD", extractErrorCode(missingPw.body), "Error code INVALID_ROOM_PASSWORD (missing)");

            // Join with wrong password -> 422 INVALID_ROOM_PASSWORD
            HttpResponse wrongPw = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", hGuest,
                    "{\"password\":\"wrongpass\"}");
            assertEquals(422, wrongPw.statusCode, "Join with wrong password -> 422");
            assertEquals("INVALID_ROOM_PASSWORD", extractErrorCode(wrongPw.body), "Error code INVALID_ROOM_PASSWORD (wrong)");

            // Join with right password -> 200
            HttpResponse rightPw = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", hGuest,
                    "{\"password\":\"secret99\"}");
            assertEquals(200, rightPw.statusCode, "Join with right password -> 200");
            Map<String, Object> joinedSummary = MiniJson.parseObject((String) MiniJson.parseObject(rightPw.body).get("payload"));
            assertEquals(2L, ((Number) joinedSummary.get("currentPlayers")).longValue(), "2 players after joining with right password");
        }
    }

    @SuppressWarnings("unchecked")
    private void testSuiteI_InRoomSettingsRestAndPlayingReject() throws Exception {
        try (GatewayHarness gw = startGateway("dev", null)) {
            int port = gw.port;
            AuthUser host = registerViaRest(port, "setHost", "pass1234", "Settings Host");
            AuthUser guest = registerViaRest(port, "setGuest", "pass1234", "Settings Guest");
            Map<String, String> hHost = Map.of("Authorization", "Bearer " + host.token);
            Map<String, String> hGuest = Map.of("Authorization", "Bearer " + guest.token);

            HttpResponse createRes = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms", hHost,
                    "{\"roomName\":\"Settings Room\",\"maxPlayers\":4}");
            assertEquals(201, createRes.statusCode, "Create room -> 201");
            String roomId = (String) MiniJson.parseObject((String) MiniJson.parseObject(createRes.body).get("payload")).get("roomId");

            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/join", hGuest, "{}").statusCode,
                    "Guest joins");

            String settingsBody = "{\"botCount\":2,\"settings\":{\"endlessMode\":true,\"winTwoHotelMonopolies\":false,"
                    + "\"winThreeRailroads\":false,\"winThreeColorMonopolies\":true,\"winTurnLimit\":false,\"maxTurns\":120}}";

            // Non-host rejected 422
            HttpResponse nonHostRes = RawHttpClient.request("127.0.0.1", port, "POST",
                    "/api/v1/rooms/" + roomId + "/settings", hGuest, settingsBody);
            assertEquals(422, nonHostRes.statusCode, "Non-host settings update -> 422");

            // Host updates bots + win conditions + endlessMode -> 200
            HttpResponse hostRes = RawHttpClient.request("127.0.0.1", port, "POST",
                    "/api/v1/rooms/" + roomId + "/settings", hHost, settingsBody);
            assertEquals(200, hostRes.statusCode, "Host settings update -> 200");
            assertEquals("ROOM_SETTINGS_UPDATED", MiniJson.parseObject(hostRes.body).get("type"), "Type ROOM_SETTINGS_UPDATED");

            HttpResponse snapRes = RawHttpClient.request("127.0.0.1", port, "GET", "/api/v1/rooms/" + roomId + "/snapshot", hHost, null);
            assertEquals(200, snapRes.statusCode, "Get snapshot -> 200");
            Map<String, Object> snap = MiniJson.parseObject((String) MiniJson.parseObject(snapRes.body).get("payload"));
            List<?> players = (List<?>) snap.get("players");
            assertEquals(4, players.size(), "2 humans + 2 bots = 4 players");
            Map<String, Object> settings = (Map<String, Object>) snap.get("settings");
            assertNotNull(settings, "Snapshot contains settings");
            assertEquals(Boolean.TRUE, settings.get("endlessMode"), "endlessMode == true");
            assertEquals(Boolean.FALSE, settings.get("winTwoHotelMonopolies"), "winTwoHotelMonopolies == false");
            assertEquals(Boolean.FALSE, settings.get("winThreeRailroads"), "winThreeRailroads == false");
            assertEquals(Boolean.TRUE, settings.get("winThreeColorMonopolies"), "winThreeColorMonopolies == true");

            // Start game -> settings update rejected 422 when PLAYING
            assertEquals(200, RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/rooms/" + roomId + "/start", hHost, "{}").statusCode,
                    "Host starts game -> 200");
            HttpResponse playingRes = RawHttpClient.request("127.0.0.1", port, "POST",
                    "/api/v1/rooms/" + roomId + "/settings", hHost, "{\"botCount\":0,\"endlessMode\":false}");
            assertEquals(422, playingRes.statusCode, "Settings update when PLAYING -> 422");
        }
    }

    private void testSuiteI_WinConditionsAndEndlessTurnLimit() {
        // 1. Disabling THREE_RAILROADS prevents 3-railroad instant win
        {
            GameRoom room = new GameRoom("suite-i-no-rr", "No 3RR Win", 2);
            RoomSettings s = new RoomSettings();
            s.setWinThreeRailroads(false);
            room.setSettings(s);

            Player p1 = new Player("irr-1", "RailUser", 2_000_000);
            Player p2 = new Player("irr-2", "Other", 2_000_000);
            room.addPlayer(p1);
            room.addPlayer(p2);
            GameEngine engine = new GameEngine(room);
            assertTrue(engine.startGame(), "Start game with winThreeRailroads=false");

            p1.receivePropertyInternal((PropertyTile) room.getBoard().getTile(5));
            p1.receivePropertyInternal((PropertyTile) room.getBoard().getTile(15));
            p1.setPosition(20);
            room.setForcedDiceValue(5); // -> #25 B&O Railroad
            engine.rollDice(room.getId(), p1.getId(), room.getTurnId(), "i-rr-roll");
            ActionResult buy3rd = engine.buyProperty(room.getId(), p1.getId(), room.getTurnId(), "i-rr-buy");
            assertTrue(buy3rd.isSuccess(), "Buying 3rd railroad succeeds");
            assertEquals(RoomStatus.PLAYING, room.getStatus(), "Game stays PLAYING when THREE_RAILROADS disabled");
            assertTrue(room.getWinnerId() == null || room.getWinnerId().isEmpty(),
                    "No winner when THREE_RAILROADS disabled");
        }

        // 2. endlessMode=true does not end at turn 80
        {
            GameRoom room = new GameRoom("suite-i-endless-80", "Endless 80", 2);
            RoomSettings s = new RoomSettings();
            s.setEndlessMode(true);
            s.setWinTurnLimit(true);
            s.setMaxTurns(80);
            room.setSettings(s);

            Player p1 = new Player("ie-1", "P1", 1_000_000);
            Player p2 = new Player("ie-2", "P2", 4_500_000);
            room.addPlayer(p1);
            room.addPlayer(p2);
            while (room.getTurnId() < 80) {
                room.nextTurn();
            }
            assertEquals(80, room.getTurnId(), "At turn #80");
            GameEngine engine = new GameEngine(room);
            assertTrue(engine.startGame(), "Start endless game at turn 80");
            Player cur = room.getCurrentPlayer();
            room.setForcedDiceValue(3);
            engine.rollDice(room.getId(), cur.getId(), room.getTurnId(), "i-80-roll");
            ActionResult end = engine.endTurn(room.getId(), cur.getId(), room.getTurnId(), "i-80-end");
            assertTrue(end.isSuccess(), "endTurn at turn 80 succeeds");
            assertEquals(RoomStatus.PLAYING, room.getStatus(), "endlessMode=true does not end at turn 80");
            assertTrue(room.getTurnId() >= 81, "Turn advances past 80 in endlessMode");
        }
    }

    private void testSuiteI_EndlessVoteToEndLifecycle() {
        // Part A: 2-human room -> 1st YES (50%), 2nd NO -> END_VOTE_FAILED + cooldown 3 rounds -> 3 complete rounds -> 2/2 YES -> ENDLESS_VOTE_ENDED
        {
            GameRoom room = new GameRoom("suite-i-vote-2h", "Endless 2H", 2);
            RoomSettings s = new RoomSettings();
            s.setEndlessMode(true);
            room.setSettings(s);

            Player p1 = new Player("ev-1", "Human1", 2_500_000);
            Player p2 = new Player("ev-2", "Human2", 1_500_000);
            room.addPlayer(p1);
            room.addPlayer(p2);

            GameEngine engine = new GameEngine(room);
            List<EngineEvent> events = new CopyOnWriteArrayList<>();
            engine.addEventListener(events::add);
            assertTrue(engine.startGame(), "Start 2-human endless room");

            // 1st YES (1/2 = 50%, not >50%)
            ActionResult startVote = engine.startEndVote(room.getId(), p1.getId(), "ev-start-1");
            assertTrue(startVote.isSuccess(), "startEndVote succeeds");
            assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.END_VOTE_STARTED), "END_VOTE_STARTED emitted");
            assertEquals(RoomStatus.PLAYING, room.getStatus(), "Still PLAYING at 1/2 YES (50%)");

            // 2nd NO -> END_VOTE_FAILED + cooldownRoundsRemaining == 3
            ActionResult voteNo = engine.castEndVote(room.getId(), p2.getId(), false, "ev-no-1");
            assertTrue(voteNo.isSuccess(), "castEndVote(false) succeeds");
            assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.END_VOTE_FAILED), "END_VOTE_FAILED emitted");
            GameEngine.EndVoteSnapshot snapAfterFail = engine.getEndVoteSnapshot();
            assertNotNull(snapAfterFail, "EndVoteSnapshot present in endless PLAYING");
            assertFalse(snapAfterFail.isActive(), "Vote no longer active after failure");
            assertEquals(3, snapAfterFail.getCooldownRoundsRemaining(), "cooldownRoundsRemaining == 3");

            // Attempting vote before 3 complete rounds -> END_VOTE_COOLDOWN
            ActionResult cooldownReject = engine.startEndVote(room.getId(), p1.getId(), "ev-cd-0");
            assertFalse(cooldownReject.isSuccess(), "Vote during cooldown rejected");
            assertEquals("END_VOTE_COOLDOWN", cooldownReject.getCode(), "Code END_VOTE_COOLDOWN");

            // Advance 2 complete rounds (still in cooldown: 3 - 2 = 1)
            for (int r = 0; r < 2; r++) {
                for (int t = 0; t < 2; t++) {
                    Player cur = room.getCurrentPlayer();
                    int tid = room.getTurnId();
                    room.setForcedDiceValue(3); // 1+2 non-double
                    engine.rollDice(room.getId(), cur.getId(), tid, "ev-adv-" + r + "-" + t + "-r");
                    if (engine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                        engine.endTurn(room.getId(), cur.getId(), tid, "ev-adv-" + r + "-" + t + "-e");
                    }
                }
            }
            assertEquals(2, room.getCompletedRounds(), "2 completed rounds after 2x2 turns");
            assertEquals(1, engine.getEndVoteSnapshot().getCooldownRoundsRemaining(), "cooldownRoundsRemaining == 1 after 2 rounds");
            assertEquals("END_VOTE_COOLDOWN", engine.startEndVote(room.getId(), p1.getId(), "ev-cd-2").getCode(),
                    "Still rejected at 2 completed rounds");

            // Advance 3rd complete round -> clears cooldown
            for (int t = 0; t < 2; t++) {
                Player cur = room.getCurrentPlayer();
                int tid = room.getTurnId();
                room.setForcedDiceValue(3);
                engine.rollDice(room.getId(), cur.getId(), tid, "ev-adv3-" + t + "-r");
                if (engine.getEffectivePhase() == TurnPhase.AWAITING_DECISION) {
                    engine.endTurn(room.getId(), cur.getId(), tid, "ev-adv3-" + t + "-e");
                }
            }
            assertEquals(3, room.getCompletedRounds(), "3 completed rounds");
            assertEquals(0, engine.getEndVoteSnapshot().getCooldownRoundsRemaining(), "Cooldown cleared at 3 complete rounds");

            // 2/2 YES (>50%) -> GAME_FINISHED with ENDLESS_VOTE_ENDED
            assertTrue(engine.startEndVote(room.getId(), p1.getId(), "ev-start-2").isSuccess(), "2nd vote starts");
            assertTrue(engine.castEndVote(room.getId(), p2.getId(), true, "ev-yes-2").isSuccess(), "2nd player votes YES");
            assertEquals(RoomStatus.FINISHED, room.getStatus(), "Room FINISHED after 2/2 YES");
            assertEquals("ENDLESS_VOTE_ENDED", room.getWinReason(), "Win reason is ENDLESS_VOTE_ENDED");
            assertEquals("ev-1", room.getWinnerId(), "Richest active player wins");
            assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.END_VOTE_PASSED), "END_VOTE_PASSED emitted");
            assertTrue(events.stream().anyMatch(e -> e.getType() == EngineEvent.Type.GAME_FINISHED), "GAME_FINISHED emitted");
        }

        // Part B: 1-human + bot room passes immediately (1/1 > 50%)
        {
            GameRoom room = new GameRoom("suite-i-vote-1hb", "Endless 1H+Bot", 2);
            RoomSettings s = new RoomSettings();
            s.setEndlessMode(true);
            room.setSettings(s);

            Player human = new Player("evb-h", "SoloHuman", 2_000_000);
            Player bot = new Player("evb-b", "Bot1", 3_000_000);
            bot.setBot(true);
            room.addPlayer(human);
            room.addPlayer(bot);

            GameEngine engine = new GameEngine(room);
            assertTrue(engine.startGame(), "Start 1-human + bot endless room");

            ActionResult voteRes = engine.startEndVote(room.getId(), human.getId(), "evb-start");
            assertTrue(voteRes.isSuccess(), "1-human startEndVote passes immediately");
            assertEquals(RoomStatus.FINISHED, room.getStatus(), "1/1 > 50% finishes immediately");
            assertEquals("ENDLESS_VOTE_ENDED", room.getWinReason(), "Win reason is ENDLESS_VOTE_ENDED");
        }
    }

    private void testSuiteI_MatchHistoryDaoAndSchema() throws Exception {
        MatchHistoryDAO dao = new MatchHistoryDAO();
        assertNotNull(dao, "MatchHistoryDAO instantiated");
        MatchHistoryDAO.MatchParticipantInput sample = new MatchHistoryDAO.MatchParticipantInput(
                1, "PlayerOne", false, "ACTIVE", 2_000_000, 3_500_000, 4, 1, 1000, 1025);
        assertEquals("PlayerOne", sample.playerName(), "MatchParticipantInput record accessible");

        assertNotNull(MatchHistoryDAO.class.getMethod("recordFullMatch",
                String.class, String.class, Integer.class, int.class, int.class,
                boolean.class, boolean.class, String.class, int.class, int.class,
                Integer.class, String.class, String.class, String.class,
                java.sql.Timestamp.class, List.class), "recordFullMatch signature present");
        assertNotNull(MatchHistoryDAO.class.getMethod("getRecentMatchesForUser", int.class, int.class),
                "getRecentMatchesForUser signature present");

        Path schemaPath = Path.of("Monopoly", "src", "server", "database", "schema.sql");
        if (!Files.exists(schemaPath)) {
            schemaPath = Path.of("src", "server", "database", "schema.sql");
        }
        assertTrue(Files.exists(schemaPath), "schema.sql exists at " + schemaPath);
        String sql = Files.readString(schemaPath, StandardCharsets.UTF_8);
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS matches"), "schema.sql defines matches table");
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS match_participants"), "schema.sql defines match_participants table");
        assertTrue(sql.contains("endless_mode"), "matches table has endless_mode");
        assertTrue(sql.contains("has_password"), "matches table has has_password");
        assertTrue(sql.contains("win_conditions_json"), "matches table has win_conditions_json");
        assertTrue(sql.contains("total_rounds"), "matches table has total_rounds");
        assertTrue(sql.contains("win_reason"), "matches table has win_reason");
    }

    private static List<Map<String, Object>> completeOrderRoll(
            String roomId,
            String topicDest,
            List<StompWsClient> rollerClients,
            List<StompWsClient> subscribedClients) throws Exception {
        for (StompWsClient rc : rollerClients) {
            rc.send("/app/room/" + roomId + "/order-roll", "{}");
            Thread.sleep(25);
        }
        List<Map<String, Object>> snaps = new ArrayList<>();
        for (StompWsClient sc : subscribedClients) {
            Map<String, Object> completed = awaitTopicMessageOfTypeOrNull(sc, topicDest, "ORDER_ROLL_COMPLETED", 4000);
            if (completed == null) {
                List<String> seen = new ArrayList<>();
                synchronized (sc.inbox) {
                    for (StompFrame f : sc.inbox) {
                        seen.add(f.command + ":" + f.headers.get("destination") + ":" + (f.body != null && f.body.length() > 120 ? f.body.substring(0, 120) : f.body));
                    }
                }
                StringBuilder stacks = new StringBuilder();
                for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                    String tn = e.getKey().getName();
                    if (tn.contains("broadcaster") || tn.contains("monopoly") || tn.contains("Virtual") || tn.contains("main")) {
                        stacks.append("\n  Thread ").append(tn).append(" (").append(e.getKey().getState()).append("):");
                        for (StackTraceElement ste : e.getValue()) {
                            stacks.append("\n    at ").append(ste);
                        }
                    }
                }
                throw new AssertionError("ORDER_ROLL_COMPLETED null on " + topicDest + " closed=" + sc.closed + " inbox=" + seen + stacks);
            }
            Map<String, Object> postSnap = null;
            for (int i = 0; i < 6; i++) {
                Map<String, Object> candidate = awaitGameSnapshot(sc, topicDest, 4000);
                if (!"ORDER_ROLLING".equals(candidate.get("phase"))) {
                    postSnap = candidate;
                    break;
                }
            }
            assertNotNull(postSnap, "Post-ORDER_ROLL_COMPLETED snapshot");
            snaps.add(postSnap);
        }
        return snaps;
    }

    private static void completeOrderRollDirect(GameEngine engine, String roomId) {
        for (int round = 0; round < 10 && engine.getCurrentPhase() == TurnPhase.ORDER_ROLLING; round++) {
            for (String pid : engine.getActiveOrderRollPlayerIds()) {
                if (engine.getCurrentPhase() != TurnPhase.ORDER_ROLLING) {
                    break;
                }
                engine.submitOrderRoll(roomId, pid, "ord-auto-" + UUID.randomUUID());
            }
        }
        assertFalse(engine.getCurrentPhase() == TurnPhase.ORDER_ROLLING,
                "Order roll did not complete within 10 rounds");
    }

    private static Map<String, Object> awaitSnapshotMatching(
            StompWsClient client, String dest, Predicate<Map<String, Object>> pred, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        Map<String, Object> last = null;
        while (System.currentTimeMillis() < deadline) {
            long rem = Math.max(50L, deadline - System.currentTimeMillis());
            Map<String, Object> msg = awaitTopicMessageOfType(client, dest, "GAME_STATE_SNAPSHOT", rem);
            Map<String, Object> snap = MiniJson.parseObject((String) msg.get("payload"));
            last = snap;
            if (pred.test(snap)) {
                return snap;
            }
        }
        throw new AssertionError("No matching GAME_STATE_SNAPSHOT within " + timeoutMs + "ms (last=" + last + ")");
    }

    private static Map<String, Object> awaitTopicMessageOfTypeOrNull(
            StompWsClient client, String dest, String expectedType, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long rem = Math.max(10L, deadline - System.currentTimeMillis());
            StompFrame frame = client.awaitAndConsume(f -> {
                if (!"MESSAGE".equals(f.command) || !dest.equals(f.headers.get("destination"))) {
                    return false;
                }
                Map<String, Object> msg = MiniJson.parseObject(f.body);
                return expectedType.equals(msg.get("type"));
            }, rem);
            if (frame != null) {
                return MiniJson.parseObject(frame.body);
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static int findPlayerPosition(Map<String, Object> snapshot, String playerId) {
        List<Object> players = (List<Object>) snapshot.get("players");
        for (Object obj : players) {
            Map<String, Object> p = (Map<String, Object>) obj;
            if (playerId.equals(p.get("id"))) {
                return ((Number) p.get("position")).intValue();
            }
        }
        throw new AssertionError("Player not found in snapshot: " + playerId);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findTile(Map<String, Object> snapshot, int index) {
        List<Object> tiles = (List<Object>) snapshot.get("tiles");
        for (Object obj : tiles) {
            Map<String, Object> t = (Map<String, Object>) obj;
            if (((Number) t.get("index")).intValue() == index) {
                return t;
            }
        }
        throw new AssertionError("Tile not found in snapshot: " + index);
    }

    // =========================================================================
    // SERVER HARNESS & TEST HELPERS
    // =========================================================================

    private GatewayHarness startGateway(String mode, String originSecret) throws Exception {
        return startGatewayWithTurnTimeout(mode, originSecret, 30);
    }

    private GatewayHarness startGatewayWithTurnTimeout(String mode, String originSecret, int turnTimeoutSeconds) throws Exception {
        GatewayConfig config = new GatewayConfig(
                0,
                mode,
                originSecret,
                TEST_JWT_SECRET,
                3600_000L
        );
        CloudflareOriginFilter originFilter = config.createOriginFilter();
        JwtTokenProvider jwtProvider = new JwtTokenProvider(config.getJwtSecret(), config.getJwtValidityMs());
        PasswordEncoderUtil passwordEncoder = new PasswordEncoderUtil();
        UserRepository userRepository = new UserRepository();
        TurnTimerService timerService = new TurnTimerService(
                Executors.newScheduledThreadPool(2, r -> {
                    Thread t = new Thread(r, "test-turn-timer");
                    t.setDaemon(true);
                    return t;
                }),
                turnTimeoutSeconds
        );
        RoomManagerService roomManager = new RoomManagerService(timerService);
        AuthRestController authController = new AuthRestController(userRepository, passwordEncoder, jwtProvider);
        RoomRestController roomController = new RoomRestController(roomManager);
        GameWebSocketController wsController = new GameWebSocketController();

        ApiGatewayServer server = new ApiGatewayServer(
                config,
                originFilter,
                jwtProvider,
                userRepository,
                roomManager,
                authController,
                roomController,
                wsController
        );
        server.start();
        assertTrue(server.isRunning(), "ApiGatewayServer running");
        assertTrue(server.getPort() > 0, "Ephemeral port bound > 0");
        return new GatewayHarness(server.getPort(), () -> {
            server.stop();
            roomManager.shutdown();
            assertFalse(server.isRunning(), "ApiGatewayServer stopped cleanly");
        });
    }

    private static final class GatewayHarness implements AutoCloseable {
        final int port;
        private final ThrowingRunnable closer;

        GatewayHarness(int port, ThrowingRunnable closer) {
            this.port = port;
            this.closer = closer;
        }

        @Override
        public void close() {
            try {
                closer.run();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException("Failed to close GatewayHarness", e);
            }
        }
    }

    private static final class AuthUser {
        final String userId;
        final String username;
        final String token;

        AuthUser(String userId, String username, String token) {
            this.userId = userId;
            this.username = username;
            this.token = token;
        }
    }

    private AuthUser registerViaRest(int port, String username, String password, String displayName) throws Exception {
        String body = String.format("{\"username\":\"%s\",\"password\":\"%s\",\"displayName\":\"%s\"}",
                MiniJson.escape(username), MiniJson.escape(password), MiniJson.escape(displayName));
        HttpResponse res = RawHttpClient.request("127.0.0.1", port, "POST", "/api/v1/auth/register", null, body);
        assertEquals(201, res.statusCode, "Register " + username + " failed: " + res.body);
        Map<String, Object> msg = MiniJson.parseObject(res.body);
        Map<String, Object> payload = MiniJson.parseObject((String) msg.get("payload"));
        return new AuthUser((String) payload.get("userId"), username, (String) payload.get("accessToken"));
    }

    private static String extractErrorCode(String responseBody) {
        Map<String, Object> outer = MiniJson.parseObject(responseBody);
        if (outer.get("payload") instanceof String) {
            Map<String, Object> inner = MiniJson.parseObject((String) outer.get("payload"));
            if (inner.get("error") != null) {
                return String.valueOf(inner.get("error"));
            }
        }
        return outer.get("error") == null ? null : String.valueOf(outer.get("error"));
    }

    private static Map<String, Object> awaitTopicMessageOfType(
            StompWsClient client, String dest, String expectedType, long timeoutMs) throws Exception {
        StompFrame frame = client.awaitAndConsume(f -> {
            if (!"MESSAGE".equals(f.command) || !dest.equals(f.headers.get("destination"))) {
                return false;
            }
            Map<String, Object> json = MiniJson.parseObject(f.body);
            return expectedType.equals(json.get("type"));
        }, timeoutMs);
        assertNotNull(frame, "Expected STOMP MESSAGE type=" + expectedType + " on " + dest);
        return MiniJson.parseObject(frame.body);
    }

    private static Map<String, Object> awaitGameSnapshot(
            StompWsClient client, String dest, long timeoutMs) throws Exception {
        Map<String, Object> msg = awaitTopicMessageOfType(client, dest, "GAME_STATE_SNAPSHOT", timeoutMs);
        return MiniJson.parseObject((String) msg.get("payload"));
    }

    private static Map<String, Object> awaitGameError(
            StompWsClient client, String errDest, long timeoutMs) throws Exception {
        StompFrame frame = client.awaitAndConsume(
                f -> "MESSAGE".equals(f.command) && errDest.equals(f.headers.get("destination")),
                timeoutMs
        );
        assertNotNull(frame, "Expected error MESSAGE on " + errDest);
        Map<String, Object> msg = MiniJson.parseObject(frame.body);
        assertEquals("ERROR", msg.get("type"), "Error frame type ERROR");
        return MiniJson.parseObject((String) msg.get("payload"));
    }

    private static void assertSnapshotsConsistent(Map<String, Object> s1, Map<String, Object> s2) {
        assertEquals(s1.get("roomStatus"), s2.get("roomStatus"), "Snapshot roomStatus consistent");
        assertEquals(s1.get("turnId"), s2.get("turnId"), "Snapshot turnId consistent");
        assertEquals(s1.get("phase"), s2.get("phase"), "Snapshot phase consistent");
        assertEquals(s1.get("currentPlayerId"), s2.get("currentPlayerId"), "Snapshot currentPlayerId consistent");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findPlayerInSnapshot(Map<String, Object> snap, String playerId) {
        List<Object> players = (List<Object>) snap.get("players");
        for (Object o : players) {
            Map<String, Object> p = (Map<String, Object>) o;
            if (playerId.equals(p.get("id"))) {
                return p;
            }
        }
        throw new AssertionError("Player " + playerId + " not found in snapshot");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findTileInSnapshot(Map<String, Object> snap, int index) {
        List<Object> tiles = (List<Object>) snap.get("tiles");
        for (Object o : tiles) {
            Map<String, Object> t = (Map<String, Object>) o;
            if (((Number) t.get("index")).intValue() == index) {
                return t;
            }
        }
        throw new AssertionError("Tile " + index + " not found in snapshot");
    }

    // =========================================================================
    // ASSERTION HELPERS
    // =========================================================================

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError(msg);
    }

    private static void assertNotNull(Object obj, String msg) {
        if (obj == null) throw new AssertionError(msg + " (was null)");
    }

    private static void assertNull(Object obj, String msg) {
        if (obj != null) throw new AssertionError(msg + " (expected null, got " + obj + ")");
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " (expected <" + expected + "> but got <" + actual + ">)");
        }
    }

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + " (expected <" + expected + "> but got <" + actual + ">)");
        }
    }

    private static void assertEquals(long expected, long actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + " (expected <" + expected + "> but got <" + actual + ">)");
        }
    }

    private static void assertThrows(Class<? extends Throwable> exType, Runnable r, String msg) {
        try {
            r.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) {
                return;
            }
            throw new AssertionError(msg + " (wrong exception " + t.getClass().getName() + ")", t);
        }
        throw new AssertionError(msg + " (expected " + exType.getSimpleName() + " but no exception thrown)");
    }

    // =========================================================================
    // RAW TCP HTTP/1.1 CLIENT
    // =========================================================================

    private static final class HttpResponse {
        final int statusCode;
        final String statusLine;
        final Map<String, String> headers;
        final String body;

        HttpResponse(int statusCode, String statusLine, Map<String, String> headers, String body) {
            this.statusCode = statusCode;
            this.statusLine = statusLine;
            this.headers = headers;
            this.body = body;
        }
    }

    private static final class RawHttpClient {
        static HttpResponse request(String host, int port, String method, String path,
                                    Map<String, String> headers, String body) throws IOException {
            try (Socket socket = new Socket(host, port)) {
                socket.setSoTimeout(10_000);
                OutputStream out = socket.getOutputStream();
                InputStream in = socket.getInputStream();

                byte[] bodyBytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
                StringBuilder req = new StringBuilder();
                req.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
                req.append("Host: ").append(host).append(':').append(port).append("\r\n");
                req.append("Connection: close\r\n");
                if (headers != null) {
                    for (Map.Entry<String, String> h : headers.entrySet()) {
                        req.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
                    }
                }
                if (bodyBytes != null) {
                    boolean hasContentType = headers != null && headers.keySet().stream()
                            .anyMatch(k -> k.equalsIgnoreCase("Content-Type"));
                    if (!hasContentType) {
                        req.append("Content-Type: application/json; charset=utf-8\r\n");
                    }
                    req.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
                }
                req.append("\r\n");

                try {
                    out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
                    if (bodyBytes != null) {
                        out.write(bodyBytes);
                    }
                    out.flush();
                } catch (IOException ignoredOnEarlyReject) {
                    // Server may respond (e.g. 413) and close before draining >100KB body
                }

                String headerBlock = readHeaderBlock(in);
                if (headerBlock == null || headerBlock.isEmpty()) {
                    throw new IOException("Empty HTTP response from server");
                }
                String[] lines = headerBlock.split("\r\n");
                String statusLine = lines[0];
                String[] parts = statusLine.split("\\s+", 3);
                int statusCode = Integer.parseInt(parts[1]);

                Map<String, String> respHeaders = new LinkedHashMap<>();
                for (int i = 1; i < lines.length; i++) {
                    int idx = lines[i].indexOf(':');
                    if (idx > 0) {
                        String k = lines[i].substring(0, idx).trim().toLowerCase(Locale.ROOT);
                        String v = lines[i].substring(idx + 1).trim();
                        respHeaders.put(k, v);
                    }
                }

                byte[] respBytes;
                String te = respHeaders.getOrDefault("transfer-encoding", "");
                if (te.toLowerCase(Locale.ROOT).contains("chunked")) {
                    respBytes = readChunked(in);
                } else if (respHeaders.containsKey("content-length")) {
                    int len = Integer.parseInt(respHeaders.get("content-length"));
                    respBytes = readExactOrEof(in, len);
                } else if (statusCode == 204 || statusCode == 304) {
                    respBytes = new byte[0];
                } else {
                    respBytes = in.readAllBytes();
                }

                return new HttpResponse(statusCode, statusLine, respHeaders,
                        new String(respBytes, StandardCharsets.UTF_8));
            }
        }

        static String readHeaderBlock(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int prev3 = -1, prev2 = -1, prev1 = -1, b;
            while ((b = in.read()) != -1) {
                buf.write(b);
                if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                    byte[] arr = buf.toByteArray();
                    return new String(arr, 0, arr.length - 4, StandardCharsets.ISO_8859_1);
                }
                prev3 = prev2;
                prev2 = prev1;
                prev1 = b;
            }
            return buf.toString(StandardCharsets.ISO_8859_1);
        }

        private static byte[] readExactOrEof(InputStream in, int len) throws IOException {
            if (len <= 0) return new byte[0];
            byte[] out = new byte[len];
            int off = 0;
            while (off < len) {
                int r = in.read(out, off, len - off);
                if (r == -1) break;
                off += r;
            }
            return off == len ? out : Arrays.copyOf(out, off);
        }

        private static byte[] readChunked(InputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (true) {
                String line = readLineCrLf(in);
                if (line == null) break;
                int semi = line.indexOf(';');
                if (semi >= 0) line = line.substring(0, semi);
                int size = Integer.parseInt(line.trim(), 16);
                if (size == 0) break;
                byte[] chunk = in.readNBytes(size);
                out.write(chunk);
                readLineCrLf(in);
            }
            return out.toByteArray();
        }

        private static String readLineCrLf(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int prev = -1, b;
            while ((b = in.read()) != -1) {
                if (prev == '\r' && b == '\n') {
                    byte[] arr = buf.toByteArray();
                    return new String(arr, 0, arr.length - 1, StandardCharsets.ISO_8859_1);
                }
                buf.write(b);
                prev = b;
            }
            return buf.size() == 0 ? null : buf.toString(StandardCharsets.ISO_8859_1);
        }
    }

    // =========================================================================
    // RFC 6455 WEBSOCKET + STOMP 1.2 CLIENT
    // =========================================================================

    private static final class WsUpgradeResult {
        final int statusCode;
        final Map<String, String> headers;
        final String expectedAccept;
        final Socket socket;
        final InputStream in;
        final OutputStream out;

        WsUpgradeResult(int statusCode, Map<String, String> headers, String expectedAccept,
                        Socket socket, InputStream in, OutputStream out) {
            this.statusCode = statusCode;
            this.headers = headers;
            this.expectedAccept = expectedAccept;
            this.socket = socket;
            this.in = in;
            this.out = out;
        }

        void closeQuietly() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static final class StompFrame {
        final String command;
        final Map<String, String> headers;
        final String body;

        StompFrame(String command, Map<String, String> headers, String body) {
            this.command = command;
            this.headers = headers;
            this.body = body;
        }
    }

    private static final class StompWsClient implements AutoCloseable {
        private static final SecureRandom RNG = new SecureRandom();
        private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;
        private final List<StompFrame> inbox = new ArrayList<>();
        private volatile boolean closed = false;
        private final Thread readerThread;

        StompWsClient(String host, int port, String path, Map<String, String> extraHeaders) throws Exception {
            WsUpgradeResult up = upgradeOnly(host, port, path, extraHeaders);
            if (up.statusCode != 101) {
                up.closeQuietly();
                throw new IOException("WebSocket upgrade failed with status " + up.statusCode);
            }
            if (!up.expectedAccept.equals(up.headers.get("sec-websocket-accept"))) {
                up.closeQuietly();
                throw new IOException("Invalid Sec-WebSocket-Accept header");
            }
            this.socket = up.socket;
            this.socket.setSoTimeout(0);
            this.in = up.in;
            this.out = up.out;
            this.readerThread = new Thread(this::readLoop, "ws-stomp-reader");
            this.readerThread.setDaemon(true);
            this.readerThread.start();
        }

        static WsUpgradeResult upgradeOnly(String host, int port, String path,
                                           Map<String, String> extraHeaders) throws Exception {
            byte[] nonce = new byte[16];
            RNG.nextBytes(nonce);
            String wsKey = Base64.getEncoder().encodeToString(nonce);
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            String expectedAccept = Base64.getEncoder().encodeToString(
                    sha1.digest((wsKey + WS_GUID).getBytes(StandardCharsets.US_ASCII)));

            Socket sock = new Socket(host, port);
            sock.setSoTimeout(10_000);
            OutputStream out = sock.getOutputStream();
            InputStream in = sock.getInputStream();

            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append(':').append(port).append("\r\n");
            req.append("Upgrade: websocket\r\n");
            req.append("Connection: Upgrade\r\n");
            req.append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n");
            req.append("Sec-WebSocket-Version: 13\r\n");
            req.append("Sec-WebSocket-Protocol: v12.stomp, v11.stomp, v10.stomp\r\n");
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                    req.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
            req.append("\r\n");
            out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            String headerBlock = RawHttpClient.readHeaderBlock(in);
            String[] lines = headerBlock.split("\r\n");
            int status = Integer.parseInt(lines[0].split("\\s+", 3)[1]);
            Map<String, String> respHeaders = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int idx = lines[i].indexOf(':');
                if (idx > 0) {
                    respHeaders.put(lines[i].substring(0, idx).trim().toLowerCase(Locale.ROOT),
                            lines[i].substring(idx + 1).trim());
                }
            }
            return new WsUpgradeResult(status, respHeaders, expectedAccept, sock, in, out);
        }

        StompFrame connectAndExpectFrame(String authorizationHeader, long timeoutMs) throws Exception {
            return connectAndExpectFrame(authorizationHeader, "0,0", timeoutMs);
        }

        StompFrame connectAndExpectFrame(String authorizationHeader, String heartBeatHeader, long timeoutMs) throws Exception {
            StringBuilder frame = new StringBuilder();
            frame.append("CONNECT\n");
            frame.append("accept-version:1.2,1.1,1.0\n");
            frame.append("host:localhost\n");
            frame.append("heart-beat:").append(heartBeatHeader == null ? "0,0" : heartBeatHeader).append('\n');
            if (authorizationHeader != null) {
                frame.append("Authorization:").append(authorizationHeader).append('\n');
            }
            frame.append('\n').append('\0');
            sendWsText(frame.toString());
            return awaitAndConsume(f -> "CONNECTED".equals(f.command) || "ERROR".equals(f.command), timeoutMs);
        }

        void subscribe(String id, String destination) throws IOException {
            String frame = "SUBSCRIBE\n"
                    + "id:" + id + "\n"
                    + "destination:" + destination + "\n"
                    + "\n\0";
            sendWsText(frame);
        }

        void send(String destination, String jsonBody) throws IOException {
            String frame = "SEND\n"
                    + "destination:" + destination + "\n"
                    + "content-type:application/json\n"
                    + "\n"
                    + (jsonBody == null ? "" : jsonBody)
                    + "\0";
            sendWsText(frame);
        }

        StompFrame awaitAndConsume(Predicate<StompFrame> pred, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            synchronized (inbox) {
                while (true) {
                    for (int i = 0; i < inbox.size(); i++) {
                        StompFrame f = inbox.get(i);
                        if (pred.test(f)) {
                            inbox.remove(i);
                            return f;
                        }
                    }
                    if (closed) {
                        return null;
                    }
                    long rem = deadline - System.currentTimeMillis();
                    if (rem <= 0) {
                        return null;
                    }
                    inbox.wait(rem);
                }
            }
        }

        private synchronized void sendWsText(String text) throws IOException {
            sendWsFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        }

        private synchronized void sendWsFrame(int opcode, byte[] payload) throws IOException {
            byte[] mask = new byte[4];
            RNG.nextBytes(mask);
            ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
            outBuf.write(0x80 | (opcode & 0x0F));
            int len = payload.length;
            if (len <= 125) {
                outBuf.write(0x80 | len);
            } else if (len <= 65535) {
                outBuf.write(0x80 | 126);
                outBuf.write((len >> 8) & 0xFF);
                outBuf.write(len & 0xFF);
            } else {
                outBuf.write(0x80 | 127);
                long l = len;
                for (int shift = 56; shift >= 0; shift -= 8) {
                    outBuf.write((int) ((l >> shift) & 0xFF));
                }
            }
            outBuf.write(mask);
            for (int i = 0; i < len; i++) {
                outBuf.write(payload[i] ^ mask[i % 4]);
            }
            out.write(outBuf.toByteArray());
            out.flush();
        }

        private void readLoop() {
            StringBuilder stompBuffer = new StringBuilder();
            ByteArrayOutputStream fragBuf = new ByteArrayOutputStream();
            int fragOpcode = -1;
            try {
                while (!closed) {
                    int b0 = in.read();
                    if (b0 == -1) break;
                    int b1 = in.read();
                    if (b1 == -1) break;

                    boolean fin = (b0 & 0x80) != 0;
                    int opcode = b0 & 0x0F;
                    boolean masked = (b1 & 0x80) != 0;
                    long len = b1 & 0x7F;
                    if (len == 126) {
                        int hi = in.read(), lo = in.read();
                        if (hi == -1 || lo == -1) break;
                        len = ((hi & 0xFF) << 8) | (lo & 0xFF);
                    } else if (len == 127) {
                        len = 0;
                        for (int i = 0; i < 8; i++) {
                            int x = in.read();
                            if (x == -1) throw new EOFException();
                            len = (len << 8) | (x & 0xFF);
                        }
                    }
                    byte[] mask = null;
                    if (masked) {
                        mask = in.readNBytes(4);
                        if (mask.length < 4) break;
                    }
                    byte[] payload = in.readNBytes((int) len);
                    if (payload.length < len) break;
                    if (masked && mask != null) {
                        for (int i = 0; i < payload.length; i++) {
                            payload[i] ^= mask[i % 4];
                        }
                    }

                    if (opcode == 0x8) { // CLOSE
                        try {
                            sendWsFrame(0x8, new byte[0]);
                        } catch (IOException ignored) {
                        }
                        break;
                    } else if (opcode == 0x9) { // PING -> PONG
                        sendWsFrame(0xA, payload);
                        continue;
                    } else if (opcode == 0xA) { // PONG
                        continue;
                    }

                    if (opcode != 0x0) {
                        fragOpcode = opcode;
                        fragBuf.reset();
                    }
                    fragBuf.write(payload);
                    if (fin && fragOpcode == 0x1) {
                        String text = fragBuf.toString(StandardCharsets.UTF_8);
                        fragBuf.reset();
                        fragOpcode = -1;
                        stompBuffer.append(text);
                        drainStompFrames(stompBuffer);
                    }
                }
            } catch (IOException ignored) {
            } finally {
                closed = true;
                synchronized (inbox) {
                    inbox.notifyAll();
                }
            }
        }

        private void drainStompFrames(StringBuilder buf) {
            while (true) {
                // Trim leading heartbeat newlines
                while (buf.length() > 0 && (buf.charAt(0) == '\n' || buf.charAt(0) == '\r')) {
                    buf.deleteCharAt(0);
                }
                int nulIdx = buf.indexOf("\0");
                if (nulIdx < 0) {
                    return;
                }
                String raw = buf.substring(0, nulIdx);
                buf.delete(0, nulIdx + 1);
                StompFrame parsed = parseStompFrame(raw);
                if (parsed != null) {
                    synchronized (inbox) {
                        inbox.add(parsed);
                        inbox.notifyAll();
                    }
                }
            }
        }

        private static StompFrame parseStompFrame(String raw) {
            String normalized = raw.replace("\r\n", "\n");
            int split = normalized.indexOf("\n\n");
            String headerPart = split >= 0 ? normalized.substring(0, split) : normalized;
            String body = split >= 0 ? normalized.substring(split + 2) : "";
            String[] lines = headerPart.split("\n");
            if (lines.length == 0 || lines[0].isBlank()) {
                return null;
            }
            String cmd = lines[0].trim();
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    String k = lines[i].substring(0, colon);
                    String v = lines[i].substring(colon + 1);
                    headers.put(k, v);
                }
            }
            return new StompFrame(cmd, headers, body);
        }

        @Override
        public void close() {
            closed = true;
            try {
                sendWsText("DISCONNECT\n\n\0");
                sendWsFrame(0x8, new byte[0]);
            } catch (IOException ignored) {
            }
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            synchronized (inbox) {
                inbox.notifyAll();
            }
        }
    }

    // =========================================================================
    // PURE-JDK MINIMAL JSON PARSER
    // =========================================================================

    private static final class MiniJson {
        private final String s;
        private int pos;

        private MiniJson(String s) {
            this.s = s;
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> parseObject(String json) {
            Object val = parse(json);
            if (!(val instanceof Map)) {
                throw new IllegalArgumentException("Expected JSON object, got: " + json);
            }
            return (Map<String, Object>) val;
        }

        @SuppressWarnings("unchecked")
        static List<Object> parseArray(String json) {
            Object val = parse(json);
            if (!(val instanceof List)) {
                throw new IllegalArgumentException("Expected JSON array, got: " + json);
            }
            return (List<Object>) val;
        }

        static Object parse(String json) {
            if (json == null) throw new IllegalArgumentException("JSON is null");
            MiniJson p = new MiniJson(json);
            Object v = p.readValue();
            p.skipWs();
            return v;
        }

        static String escape(String text) {
            if (text == null) return "";
            StringBuilder sb = new StringBuilder(text.length());
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                        else sb.append(c);
                    }
                }
            }
            return sb.toString();
        }

        private Object readValue() {
            skipWs();
            if (pos >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (pos < s.length()) {
                skipWs();
                String key = readString();
                skipWs();
                expect(':');
                Object val = readValue();
                map.put(key, val);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else {
                    break;
                }
            }
            skipWs();
            expect('}');
            return map;
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (pos < s.length()) {
                list.add(readValue());
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else {
                    break;
                }
            }
            skipWs();
            expect(']');
            return list;
        }

        private String readString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                        }
                        default -> throw new IllegalArgumentException("Bad escape: \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private Object readLiteral(String lit, Object val) {
            if (!s.startsWith(lit, pos)) {
                throw new IllegalArgumentException("Expected " + lit + " at pos " + pos);
            }
            pos += lit.length();
            return val;
        }

        private Number readNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            boolean isFloat = false;
            if (pos < s.length() && s.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            String num = s.substring(start, pos);
            return isFloat ? Double.parseDouble(num) : Long.parseLong(num);
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        private void expect(char expected) {
            if (pos >= s.length() || s.charAt(pos) != expected) {
                throw new IllegalArgumentException("Expected '" + expected + "' at pos " + pos);
            }
            pos++;
        }
    }
}
