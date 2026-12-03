# Monopoly Party Online — Game Cờ Tỷ Phú Đa Người Chơi

Dự án Bài tập lớn Lập trình Hướng đối tượng (OOP - PTIT): Xây dựng hệ thống game **Cờ Tỷ Phú (Monopoly Party Online)** trực tuyến theo kiến trúc **Authoritative Server** sử dụng **Java SE 21+ thuần (Pure JDK)** (tự cài đặt HTTP/1.1, JSON Parser, WebSocket RFC 6455, STOMP 1.2, JWT HS256), kết hợp **React 19 + Vite Frontend**, **MySQL/MariaDB (JDBC)** và lớp bảo vệ biên **Cloudflare Worker Edge Firewall**.

---

## 1. Các đặc điểm Lập trình Hướng đối tượng (OOP) trong dự án

Dự án được thiết kế và cài đặt bám sát 4 tính chất cốt lõi của Lập trình Hướng đối tượng:

### 1.1. Tính Trừu tượng (Abstraction)
- **Hệ thống Ô cờ (`Tile` & `PropertyTile`)**: Lớp trừu tượng `Tile` định nghĩa khuôn mẫu chung cho mọi ô trên bàn cờ (`index`, `name`, `frozen`) và phương thức trừu tượng `onLand(Player, GameRoom)`. Lớp `PropertyTile` kế thừa `Tile` và tiếp tục trừu tượng hóa `calculateRent(GameRoom)` để các loại tài sản cụ thể tự định nghĩa công thức tiền thuê.
- **Hệ thống Sự kiện (`GameEvent`)**: Lớp trừu tượng `GameEvent` định nghĩa vòng đời của một sự kiện đặc biệt thông qua `onTrigger(GameRoom)` và `onExpire(GameRoom)`, giúp `GameEventManager` quản lý thời hạn hiệu lực đồng nhất.
- **Hệ thống Vật phẩm (`Item`)**: Lớp trừu tượng `Item` quy định chuẩn `canUse(Player, GameRoom, ItemTargetContext)` và `applyEffect(Player, GameRoom, ItemTargetContext)` gắn với `ItemTriggerPhase` (`PRE_ROLL`, `ON_LAND`, `AWAITING_DECISION`, `PRE_ROLL_OR_DECISION`).
- **Hệ thống Thẻ bài (`Card`) & Bot AI (`BotStrategy`)**: Tách biệt hợp đồng hành vi (`apply(Player, GameRoom)` cho thẻ Cơ hội/Khí vận, `playTurn(GameEngine, Player)` cho chiến lược Bot) khỏi phần thực thi cụ thể.

### 1.2. Tính Kế thừa (Inheritance)
- **Phân cấp Ô cờ (`model.tile.*` — 3 tầng)**:
  - `Tile` ➔ `GoTile`, `JailTile`, `GoToJailTile`, `TaxTile`, `CardTile`, `FreeParkingTile`, `JackpotTile`, `PropertyTile`
  - `PropertyTile` ➔ `StreetProperty` (đất ở theo nhóm màu, tối đa 3 nhà + Khách sạn), `RailroadProperty` (nhà ga nâng cấp 0..3 cấp), `UtilityProperty` (công ty Điện/Nước).
- **Phân cấp Thẻ bài (`model.card.*` — 2 tầng)**:
  - `Card` ➔ `BonusCashCard`, `ItemRewardCard`.
- **Phân cấp Sự kiện (`model.event.*` — 2 tầng)**:
  - `GameEvent` ➔ `RichTaxEvent`, `PropertyBoomEvent`, `ContinentalDriftEvent`, `StimulusDayEvent`, `EarthquakeEvent`, `FrozenTileEvent`.
- **Phân cấp Vật phẩm (`model.item.*` — 2 tầng)**:
  - `Item` ➔ `MagicDiceItem`, `RentShieldItem`, `HostileTakeoverItem`, `DynamiteItem`, `ArrestWarrantItem`, `FortuneSwapItem`.

### 1.3. Tính Đa hình (Polymorphism)
- **Đa hình khi đáp ô (`Tile.onLand`)**: Trong `GameEngine.completeLivingPlayerRoll()`, engine gọi qua `landWithAutoShieldTracking(player, tile, turnId)` để kích hoạt `tile.onLand(player, room)` đồng nhất cho mọi ô trên bàn cờ 40 ô (bao gồm vòng lặp `while (tile.isFrozen() && hops < 5 && ...)` trượt thêm 2 bước khi ô bị đóng băng), không dùng `if/else` phân loại ô.
- **Đa hình khi tính tiền thuê (`PropertyTile.calculateRent`)**: `PropertyTile.onLand()` gọi `calculateRent(room)` — `StreetProperty` tính theo nhà/khách sạn, độc quyền màu & cộng hưởng tiện ích; `RailroadProperty` tính theo số ga sở hữu (1..4) và cấp nâng cấp (0..3); `UtilityProperty` tính theo tổng xúc xắc và cộng hưởng nhà ga.
- **Đa hình Sự kiện, Vật phẩm & Bot**: `GameEventManager` gọi `event.onTrigger(room)` và `event.onExpire(room)`; `GameEngine` gọi `item.canUse(...)` và `item.applyEffect(...)`; `BotController` ủy quyền cho `BotStrategy` (`DefaultBotStrategy`).

### 1.4. Tính Đóng gói (Encapsulation)
- **Aggregate Root `GameRoom`**: Toàn bộ trạng thái ván đấu (`players`, `board`, `settings`, `passwordHash`, `turnId`, `completedRounds`, `status`, `forcedDiceValue`, `rentMultiplier`, `jackpotPool`, `eventManager`) được đóng gói với `private` fields và đồng bộ hóa (`synchronized (room)`) qua `addPlayer()`, `replaceBots()`, `reorderPlayers()`, `nextTurn()`, `addJackpot()`, `claimJackpot()`.
- **Túi đồ `Inventory`**: Danh sách `items` (tối đa 5 ô) được bảo vệ hoàn toàn bên trong `Inventory`, chỉ thao tác qua `addItem()`, `removeItem()`, `hasItem()`, và trả về `Collections.unmodifiableList(...)` ở `getItems()`.
- **Người chơi `Player`**: Không có `setMoney()`; số dư, vị trí, nợ và trạng thái (`ACTIVE`, `IN_JAIL`, `GHOST`, `BANKRUPT`) chỉ thay đổi qua các phương thức nghiệp vụ hợp lệ (`addMoney()`, `deductMoney()`, `pay()`, `move()`, `registerDebt()`, `declareBankruptcy()`, `enterGhostMode()`, `reviveFromGhost()`, `getLiquidationValue()`, `getNetWorth()`).

---

## 2. Cấu trúc thư mục

```text
OOP_BTL/
├── Monopoly/
│   ├── src/
│   │   ├── Main.java        # Entry point & Dependency Injection
│   │   ├── model/           # Domain Layer (GameRoom, Player, Board, Dice, RoomSettings, Tile, Event, Item, Card)
│   │   ├── engine/          # GameEngine, TurnPhase (8 pha) & engine/bot (BotController, BotStrategy, DefaultBotStrategy)
│   │   ├── network/         # GameMessage DTO
│   │   ├── server/          # Pure-JDK Gateway (HTTP/1.1, WS RFC 6455, STOMP 1.2), Controllers, Services, Security, DB DAOs
│   │   └── client/          # React 19 + Vite Frontend (6 trang gồm /replay, 7 components, 6 plugins, Docker)
│   ├── test/                # FullSystemTestRunner (9 Test Suites A–I, 54 kịch bản)
│   └── lib/                 # MySQL Connector/J 9.1.0
├── cloudflare-firewall/     # Cloudflare Worker Edge Firewall (TypeScript)
├── docs/
│   ├── features.md          # Tài liệu mô tả đầy đủ tính năng hiện tại
│   └── development-docs/    # Tài liệu thiết kế giai đoạn đầu (Lưu trữ)
├── REPORT.MD                # Báo cáo chi tiết Bài tập lớn OOP
├── workflow.md              # Quy trình GitHub Fork & Pull Request
└── README.md
```

---

## 3. Hướng dẫn biên dịch, chạy và kiểm thử

### 3.1. Backend (Java — Pure JDK)
Yêu cầu: **JDK 21+** (bắt buộc cho Virtual Threads `Executors.newVirtualThreadPerTaskExecutor()`).

```powershell
# 1. Biên dịch toàn bộ backend và bộ kiểm thử
$srcFiles = Get-ChildItem -Path "Monopoly\src","Monopoly\test" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
javac -encoding UTF-8 -cp "Monopoly\lib\*" -d Monopoly\bin $srcFiles

# 2. Chạy bộ kiểm thử toàn hệ thống (9 Suites A–I, 54 kịch bản)
java "-Dfile.encoding=UTF-8" -cp "Monopoly\bin;Monopoly\lib\*" test.FullSystemTestRunner

# 3. Khởi chạy server chế độ dev (bypass Cloudflare Origin Shielding, dùng RAM nếu chưa cấu hình MySQL)
java "-Dfile.encoding=UTF-8" -cp "Monopoly\bin;Monopoly\lib\*" Main --port=8080 --mode=dev
```

### 3.2. Frontend (React 19 + Vite)
Yêu cầu: **Node.js 18+** & `npm`.
```powershell
cd Monopoly\src\client
npm install
npm run dev
```

---

## 4. Tài liệu tham khảo
- [Báo cáo chi tiết Bài tập lớn OOP](REPORT.MD)
- [Tài liệu các tính năng hiện tại](docs/features.md)
- [Quy trình Git & Hợp đồng API/STOMP](workflow.md)
- [Tài liệu thiết kế giai đoạn đầu (Lưu trữ)](docs/development-docs/plan-summary.md)
