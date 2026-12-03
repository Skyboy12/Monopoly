# BÁO CÁO BÀI TẬP LỚN HỌC PHẦN LẬP TRÌNH HƯỚNG ĐỐI TƯỢNG

<div align="center">

**HỌC VIỆN CÔNG NGHỆ BƯU CHÍNH VIỄN THÔNG (PTIT)**  
**KHOA CÔNG NGHỆ THÔNG TIN**

![Logo PTIT](docs/report-diagrams/00-ptit-logo.jpeg)

---

### ĐỀ TÀI
# XÂY DỰNG HỆ THỐNG WEBGAME CỜ TỶ PHÚ TRỰC TUYẾN ĐA NGƯỜI CHƠI (MONOPOLY PARTY ONLINE) THEO KIẾN TRÚC AUTHORITATIVE SERVER

**Ngôn ngữ chính**: Java SE (JDK 21+) · React 19 · TypeScript · MySQL/MariaDB  
**Kho mã nguồn**: [github.com/Skyboy12/Monopoly](https://github.com/Skyboy12/Monopoly)

</div>

---

## LỜI CẢM ƠN

Trong suốt quá trình học tập và thực hiện bài tập lớn học phần Lập trình Hướng đối tượng, nhóm chúng em xin gửi lời cảm ơn sâu sắc nhất tới thầy **Nguyễn Mạnh Sơn** đã tận tình hướng dẫn, hỗ trợ chúng em trong học tập.

Nhờ sự giảng dạy và chỉ bảo tận tâm của thầy, nhóm đã nắm vững kiến thức nền tảng và nâng cao về Lập trình Hướng đối tượng, hiểu rõ cách ứng dụng các khái niệm như lớp (class), đối tượng (object), đóng gói (encapsulation), trừu tượng (abstraction), kế thừa (inheritance), đa hình (polymorphism), các nguyên lý SOLID và các mẫu thiết kế (Design Patterns) vào việc xây dựng một hệ thống phần mềm thực tế.

Đề tài **“Xây dựng hệ thống Webgame Cờ Tỷ Phú trực tuyến đa người chơi (Monopoly Party Online) theo kiến trúc Authoritative Server”** giúp chúng em vận dụng lý thuyết vào thực hành, rèn luyện kỹ năng lập trình, tư duy thiết kế kiến trúc, xử lý đồng thời và làm việc nhóm theo quy trình GitHub Pull Request chuyên nghiệp.

Do hạn chế về thời gian và kinh nghiệm, bài làm chắc chắn không tránh khỏi thiếu sót. Nhóm rất mong nhận được ý kiến đóng góp của thầy để hoàn thiện hơn.

---

## THÔNG TIN NHÓM THỰC HIỆN & QUY MÔ DỰ ÁN

### 1. Bảng phân công thành viên nhóm (theo lịch sử Branch & Pull Request)

> **Nguyên tắc quy chủ mã nguồn**: Phân công dựa trên lịch sử branch và commit khởi tạo đầu tiên (`PR-1` đến `PR-4` tương ứng Thành viên 2 đến Thành viên 5; các phần việc mở rộng, tích hợp, giao thức mạng thuần JDK, vật phẩm, sự kiện, thẻ bài, bảo mật, Replay và kiểm thử do `Skyboy12` triển khai mới thuộc Thành viên 1; mọi chỉnh sửa/nâng cấp của Thành viên 1 trên các tệp đã do Thành viên 2–5 commit trước đó đều được tính công cho người đầu tiên đã commit phần đó).

| STT | Họ và tên | Mã sinh viên | Vai trò & Phân hệ phụ trách | Tài liệu & Gói mã nguồn chính |
| :-: | :--- | :---: | :--- | :--- |
| **1** | Nguyễn Đức Tài | B24DCCN510 | **Nhóm trưởng**: Phân tích thiết kế UML & hợp đồng API/STOMP; Hệ thống Vật phẩm & Sự kiện (Events & Items); Pure-JDK HTTP/WebSocket STOMP Gateway; Cơ sở dữ liệu MySQL; Tường lửa biên Cloudflare Edge & Kiểm thử toàn hệ thống | `docs/`, `network/`, `model/item/`, `model/event/`, `server/gateway/`, `server/database/`, `cloudflare-firewall/`, `test/` |
| **2** | Trần Tiến Anh | B24DCCN048 | **Core Domain OOP nền tảng & Hệ thống Ô cờ đa hình**: Các thực thể gốc (`Player`, `GameRoom`, `Board`, `Dice`) và cây kế thừa ô cờ cốt lõi (bao gồm toàn bộ mở rộng về Ghost status, Debt/Liquidation, Buyout, Tax động, Multi-factor Rent trên các lớp này) | `model/Board.java`, `model/Dice.java`, `model/GameRoom.java`, `model/Player.java`, `model/tile/` (`PropertyTile`, `StreetProperty`, `RailroadProperty`, `UtilityProperty`, `GoTile`, `JailTile`, `GoToJailTile`, `TaxTile`, `FreeParkingTile`) |
| **3** | Lê Minh Đức | B24DCCN136 | **Authoritative Game Engine & Bot AI**: Máy trạng thái lượt chơi 8 pha (`TurnPhase`), luồng điều phối chống gian lận, xử lý phá sản/nợ/Ghost/OrderRoll/EndVote trong `GameEngine`, khung `BotController`/`BotStrategy` & bộ hẹn giờ `TurnTimerService` | `engine/GameEngine.java`, `engine/TurnPhase.java`, `engine/bot/BotController.java`, `engine/bot/BotStrategy.java`, `server/service/TurnTimerService.java` |
| **4** | Trần Hữu Huy | B24DCCN290 | **Backend Controllers, Bảo mật & Quản lý Phòng**: Điểm khởi chạy `Main`, các REST/WebSocket Controllers, `RoomManagerService`, bảo mật JWT/Password/Origin Filter, ngoại lệ tập trung & Persistence nền tảng | `Main.java`, `server/controller/` (`AuthRestController`, `RoomRestController`, `GameWebSocketController`), `server/service/RoomManagerService.java`, `server/security/` (`JwtTokenProvider`, `PasswordEncoderUtil`, `CloudflareOriginFilter`), `server/persistence/` (`UserAccount`, `UserRepository`), `server/dto/ApiErrorResponse.java`, `server/exception/GlobalExceptionHandler.java` |
| **5** | Vũ Việt Hoàng | B24DCCN246 | **Giao diện Web React Frontend nền tảng**: Docker hóa Frontend, cấu trúc ứng dụng React 19 + Vite, 5 trang cốt lõi (`Login`, `Register`, `Home`, `GameRoom`, `Finish`) — Thành viên 1 bổ sung thêm trang `ReplayPage` (`/replay`) nâng tổng ứng dụng lên 6 route — bàn cờ CSS Grid 11×11 & kết nối API/STOMP Client | `Monopoly/src/client/` (`package.json`, `vite.config.js`, `docker-compose.yml`, `main.jsx`, `App.css`, `index.css`, `pages/{LoginPage,RegisterPage,HomePage,GameRoomPage,FinishPage}/`, `components/{Board,CreateRoomModal,Logo,Topbar}/`, `data/gameData.js`, `plugins/{api,gameSocket}.js`) |

### 2. Thống kê quy mô mã nguồn thực tế (tại commit `9d7f885`)

| Phân hệ | Công nghệ sử dụng | Số lượng tệp | Quy mô dòng lệnh (LOC) | Đặc điểm kỹ thuật nổi bật |
| :--- | :--- | :---: | :---: | :--- |
| **Backend & Core OOP** | Java SE 21+ (Thuần JDK) | 72 tệp `.java` | 16.906 dòng | 16 gói + lớp `Main` (riêng `GameEngine.java` 4.136 dòng); tự cài đặt HTTP/1.1, JSON Parser, WebSocket RFC 6455, STOMP 1.2, JWT HS256 |
| **Hệ thống Kiểm thử** | Pure-JDK Test Runner | 1 tệp `.java` | 5.262 dòng | **9 Test Suites (A–I), 54/54 kịch bản PASS (3 lần chạy liên tiếp)**: Unit, Concurrency, Deadlock ABBA, TCP HTTP & STOMP thật |
| **Frontend Client** | React 19, Vite, STOMP.js | 25 tệp mã nguồn (`.jsx/.js/.css`) / tổng 27 tệp (gồm 2 `.svg`) | 10.228 dòng (phi-SVG) / 10.322 dòng (cả 2 `.svg`) | 6 route (gồm `/replay`), các component & plugin chuyên biệt, bù lệch đồng hồ thời gian thực, lưu cache nhật ký trận |
| **Edge Firewall** | Cloudflare Worker (TS) | 1 tệp `.ts` | 286 dòng | Lọc scanner/UA, Method/Path Whitelist, Payload $\le$ 100KB, JWT pre-validation (bao gồm `/api/v1/matches/*`), Origin Shielding, JSON Error Shielding (`502 CLOUDFLARE_EDGE_ERROR` khi upstream trả lỗi không phải JSON; backend Java trả `422/428` tránh HTML Cloudflare) |
| **Cơ sở dữ liệu** | MySQL / MariaDB (JDBC) | 1 `.sql` (67 dòng) + 5 lớp DB (`Connector`, `User` & 3 DAO) | 4 bảng quan hệ | `users`, `match_history`, `matches`, `match_participants`; cập nhật ELO theo Transaction `SELECT ... ORDER BY id ASC FOR UPDATE` |

*(Tổng quy mô mã nguồn đo theo số dòng vật lý `[System.IO.File]::ReadAllLines($path).Length`: `16.906 + 5.262 + 10.228 + 286 + 67 = 32.749` dòng mã nguồn thuần, hoặc `32.843` dòng nếu tính cả 2 tệp `.svg` giao diện).*

---

## MỤC LỤC

1. [Chương 1: Tổng quan đề tài & Phân tích yêu cầu](#chương-1-tổng-quan-đề-tài--phân-tích-yêu-cầu)
2. [Chương 2: Phân tích & Thiết kế Hướng đối tượng (Trọng tâm)](#chương-2-phân-tích--thiết-kế-hướng-đối-tượng-trọng-tâm)
3. [Chương 3: Kiến trúc hệ thống, Cơ chế đồng thời & Thuật toán nghiệp vụ](#chương-3-kiến-trúc-hệ-thống-cơ-chế-đồng-thời--thuật-toán-nghiệp-vụ)
4. [Chương 4: Thiết kế Cơ sở dữ liệu & Giao diện người dùng](#chương-4-thiết-kế-cơ-sở-dữ-liệu--giao-diện-người-dùng)
5. [Chương 5: Kiểm thử hệ thống & Đánh giá chất lượng](#chương-5-kiểm-thử-hệ-thống--đánh-giá-chất-lượng)
6. [Chương 6: Hướng dẫn cài đặt, Kết luận & Hướng phát triển](#chương-6-hướng-dẫn-cài-đặt-kết-luận--hướng-phát-triển)
7. [Tài liệu tham khảo](#tài-liệu-tham-khảo)
8. [Phụ lục](#phụ-lục)

---

## CHƯƠNG 1: TỔNG QUAN ĐỀ TÀI & PHÂN TÍCH YÊU CẦU

### 1.1. Đặt vấn đề và Lý do chọn đề tài

Trò chơi **Cờ Tỷ Phú (Monopoly)** là một bài toán mô phỏng kinh tế – chiến thuật kinh điển có độ phức tạp nghiệp vụ rất phù hợp để áp dụng toàn diện phương pháp **Phân tích và Thiết kế Hướng đối tượng (Object-Oriented Analysis and Design - OOAD)**:

1. **Sự đa dạng về thực thể và phân cấp hành vi**: Bàn cờ gồm 40 ô thuộc nhiều chủng loại khác nhau (đất xây dựng theo nhóm màu, nhà ga, công ty điện/nước, ô thuế lũy tiến động, ô xuất phát, nhà tù, ô rút thẻ Cơ hội/Khí vận, ô Quỹ Độc Đắc, bãi đỗ xe...). Nếu lập trình theo hướng thủ tục với các khối `if-else` / `switch-case` khổng lồ, mã nguồn sẽ nhanh chóng trở nên cứng nhắc, khó bảo trì và dễ phát sinh lỗi khi mở rộng thêm vật phẩm, thẻ bài hay sự kiện mới.
2. **Thách thức của môi trường trực tuyến đa người chơi (Multiplayer)**: Khi chuyển thể lên nền tảng Webgame thời gian thực cho 2–4 người chơi, hệ thống phải giải quyết triệt để vấn đề **chống gian lận (Anti-Cheat)**, **đồng bộ trạng thái tức thời**, **kiểm soát truy cập đồng thời (Concurrency & Deadlock-free)**, **xử lý mất kết nối / hết giờ (AFK/Timeout)** và **giới hạn một phiên đăng nhập duy nhất (Single-Session)**.

Xuất phát từ thực tế đó, nhóm lựa chọn xây dựng hệ thống **Monopoly Party Online** bằng ngôn ngữ **Java thuần (Pure JDK)** ở phía máy chủ kết hợp mô hình **Authoritative Server** (Máy chủ nắm quyền quyết định tuyệt đối), không phụ thuộc vào các framework hộp đen bên ngoài (như Spring Boot hay Netty) nhằm làm chủ hoàn toàn kiến trúc hướng đối tượng từ tầng Domain, Game Engine cho tới tầng giao thức mạng HTTP/WebSocket STOMP.

### 1.2. Mục tiêu của hệ thống

- **Mục tiêu học thuật (OOP)**: Thể hiện rõ ràng, sâu sắc 4 trụ cột của Lập trình Hướng đối tượng (**Đóng gói, Trừu tượng, Kế thừa, Đa hình**), 5 nguyên lý **SOLID** và **9 Mẫu thiết kế (Design Patterns)** chuẩn mực thông qua mô hình miền (`model`) tách biệt hoàn toàn khỏi giao diện và tầng mạng.
- **Mục tiêu kỹ thuật**:
  - Máy chủ là nguồn sự thật duy nhất (*Single Source of Truth*): Mọi kết quả xúc xắc (`SecureRandom`), biến động số dư, quyền sở hữu tài sản, thanh lý nợ, lời nguyền Bóng ma và chuyển pha lượt đi đều do máy chủ tính toán và kiểm chứng.
  - Phản hồi thời gian thực qua giao thức song công **WebSocket (RFC 6455) + STOMP 1.2** kết hợp **REST API** quản lý tài khoản, phòng chơi và lịch sử trận đấu.
  - Mở rộng lối chơi với **Party Mode**: 6 Vật phẩm chiến thuật (`Item`), 6 Sự kiện biến động bàn cờ (`GameEvent`), hệ thống Thẻ bài (`Card`), Quỹ Độc Đắc (`JackpotTile`), cơ chế Mua đứt (`Buyout`), và chế độ **Bóng ma báo thù (Ghost / Vengeance Mode)**.
  - Triển khai lớp bảo vệ biên mạng **Cloudflare Worker Edge Firewall** kết hợp cơ chế **Origin Shielding** và công cụ xem lại trận đấu phía trình duyệt (`/replay`).

### 1.3. Phân tích yêu cầu chức năng (Functional Requirements)

1. **Phân hệ Tài khoản, Phiên & Xếp hạng (`Auth, Session & ELO`)**:
   - Đăng ký tài khoản (hỗ trợ tên hiển thị tiếng Việt UTF-8; mật khẩu mới băm bằng **PBKDF2-HMAC-SHA256 (`PBKDF2WithHmacSHA256`, 65.536 vòng, khóa 256-bit, muối 16 byte)** định dạng `$pbkdf2$65536$...`, đồng thời hỗ trợ tương thích ngược định dạng kế thừa SHA-256 1.024 vòng `$2a$10$`).
   - Đăng nhập cấp phát **JWT (HS256)** kèm `sessionId` duy nhất; bảo vệ **Single-Session / Single-Tab** (trả `428 SESSION_CONFLICT` khi xung đột phiên, hỗ trợ `forceLogin` / `/api/v1/auth/takeover`).
   - Tự động tính toán ELO (hệ số $K = 32$, sàn $100$) và lưu lịch sử chi tiết từng trận đấu vào 2 bảng `matches` và `match_participants`.
2. **Phân hệ Sảnh chờ & Cấu hình Phòng chơi (`Lobby & Room Settings`)**:
   - Tạo phòng (2–4 người, vốn khởi điểm \$1.500.000/người, tùy chọn **mật khẩu phòng**, thêm **Bot AI** ngay trong phòng).
   - Chủ phòng (Host) tùy biến luật qua `RoomSettings` trước khi bắt đầu: bật/tắt **Endless Mode**, bật/tắt 4 điều kiện thắng và cấu hình giới hạn lượt (`20..500`, mặc định `80`).
   - Ràng buộc **1 phòng hoạt động / người chơi** (`422 ACTIVE_ROOM_LIMIT`); rời phòng khi đang `PLAYING` cho phép thoát ra sảnh (`ROOM_DETACHED`) để quay lại (`/api/v1/rooms/active`) mà không mất lượt, hoặc chủ động đầu hàng (`/surrender`).
3. **Phân hệ Luật chơi Cờ Tỷ Phú cốt lõi & Mở rộng (`Core & Extended Gameplay`)**:
   - **Tung xúc xắc phân thứ tự (`ORDER_ROLLING`)**: Cửa sổ 30 giây/vòng, gieo đôi cộng `+10` điểm, hòa ưu tiên người tung trước, quá giờ tự tung 3 lần chọn cao nhất phạt `-10`, tự mở vòng phụ nếu đồng điểm.
   - **Di chuyển & Xúc xắc đôi**: Thưởng \$200.000 khi đi qua hoặc đáp đúng ô `GO` (trừ khi ở tù hoặc đi lùi); gieo đôi được thêm lượt (`EXTRA_ROLL`); gieo đôi 3 lần liên tiếp vào tù (`THREE_DOUBLES`).
   - **Tài sản, Nâng cấp & Mua đứt (`Buyout`)**: Công thức thuê đa nhân tố (nhà/khách sạn, độc quyền nhóm màu, cộng hưởng tiện ích, cấp nâng cấp nhà ga); xây tối đa 3 nhà ngay khi mua/ghé, nâng Khách sạn bắt buộc quay lại ô đất (`HOTEL_REQUIRES_REVISIT`); cho phép mua đứt đất đối thủ chưa có Khách sạn với giá gấp đôi giá trị đất + nhà.
   - **Thuế Động & Quỹ Độc Đắc (`TaxTile` & `JackpotTile`)**: Thuế thu nhập & xa xỉ tính lũy tiến theo Tổng tài sản ròng (`NetWorth`), toàn bộ tiền thuế đổ vào Quỹ Độc Đắc ở ô `#30` (sàn \$100.000).
   - **Thanh lý Nợ (`AWAITING_DEBT_SETTLEMENT`) & Phá sản**: Khi thiếu tiền mặt nhưng tổng tiền + giá thanh lý 50% tài sản đủ trả nợ, người chơi chuyển sang pha bán tài sản (`/sell-property`) trước khi bị tuyên phá sản.
   - **Chế độ Bóng ma (`Ghost / Vengeance Mode`)**: Người chơi vỡ nợ khi ván còn $\ge 2$ người sống hóa `GHOST`, tích điểm Oán hận (`grudgePoints`), gieo lời nguyền lên ô đất (`RENT_HALVED` / `NO_UPGRADE`), can thiệp xúc xắc $\pm 1$ trong cửa sổ 6 giây (`AWAITING_GHOST_INTERRUPT`), và có cơ hội hồi sinh (`GHOST_REVIVED`) với \$400.000 nếu kẻ thù phá sản.
   - **4 Điều kiện Chiến thắng & Endless Vote-to-End**: Ngoài người sống sót cuối cùng (`LAST_STANDING`), hỗ trợ thắng ngay khi đạt **2 bộ màu toàn Khách sạn**, **3 Nhà ga**, **3 Bộ màu độc quyền**, **Dẫn đầu Net Worth tại giới hạn lượt**, hoặc **Biểu quyết kết thúc** trong chế độ Endless.
4. **Phân hệ Party Mode (`Items, Cards & Events`)**:
   - Túi đồ 5 ô (`Inventory`) với 6 Vật phẩm chiến thuật (`Item`), 6 ô Thẻ bài (`CardTile`: Cơ hội / Khí vận) và 6 Sự kiện bàn cờ (`GameEventManager`).
5. **Phân hệ Đếm ngược, Bot AI & AFK (`TurnTimer, Bot AI & AFK`)**:
   - Đếm ngược 30 giây/lượt; hết giờ chuyển pha `TIMEOUT` và `BotController` (dùng `DefaultBotStrategy`) tự động đánh thay; tự động đầu hàng nếu AFK **10 lượt liên tiếp** (`AFK_SURRENDER`); cho phép người chơi thật giành lại quyền điều khiển (`reclaimHumanControl`) tức thì.
   - Hỗ trợ xuất tệp nhật ký trận đấu và phát lại 100% ở phía trình duyệt tại trang `/replay`.

### 1.4. Sơ đồ Use Case tổng quát

![Sơ đồ Use Case tổng quát](docs/report-diagrams/01-use-case.png)

---

## CHƯƠNG 2: PHÂN TÍCH & THIẾT KẾ HƯỚNG ĐỐI TƯỢNG (TRỌNG TÂM)

Toàn bộ miền nghiệp vụ của dự án được đặt trong các gói `model.*` và `engine.*`, hoàn toàn độc lập với giao diện người dùng, cơ sở dữ liệu hay giao thức mạng. Dưới đây là phân tích chi tiết cách dự án hiện thực hóa 4 tính chất OOP, nguyên lý SOLID và 9 mẫu thiết kế phần mềm.

### 2.1. Hiện thực hóa 4 Tính chất Cốt lõi của Lập trình Hướng đối tượng

#### 2.1.1. Tính Đóng gói (Encapsulation) & Bảo toàn Bất biến miền (Domain Invariants)

Mọi lớp thực thể trong hệ thống đều che giấu trạng thái nội bộ bằng phạm vi truy cập `private` (kết hợp `final` cho các thuộc tính định danh bất biến và `synchronized` cho các thao tác đa luồng), ngăn chặn tuyệt đối việc các Controller bên ngoài can thiệp trực tiếp vào dữ liệu:

- **Lớp thực thể `Player`**:
  - Đóng gói kín các thuộc tính `money`, `position`, `status`, `ownedProperties`, `inventory`, `isBot`, `turnsInJail`, `rentShieldActive`, cùng nhóm thuộc tính nợ (`pendingDebt`, `pendingCreditor`, `pendingDebtIsBail`, `insolvent`) và nhóm thuộc tính Bóng ma/AFK (`nemesisId`, `grudgePoints`, `ghostCursePreference`, `consecutiveAfkTurns`).
  - **Bảo toàn bất biến tiền tệ**: Không tồn tại `setMoney()`. Mọi biến động số dư bắt buộc đi qua `addMoney(int amount)` (chỉ nhận số dương), `deductMoney(int amount)` (kiểm tra `money >= amount`), và `pay(int amount, Player receiver)` (khóa cục bộ trừ tiền người trả rồi mới cộng tiền người nhận).
  - **Bảo toàn bất biến vị trí bàn cờ**: `setPosition(int position)` chuẩn hóa tọa độ theo toán tử đồng dư vòng tròn 40 ô `((position % 40) + 40) % 40`. Phương thức `move(int steps)` tính chính xác số vòng đi qua ô `GO` để thưởng `200_000 * lapsPassed` (chỉ khi `steps > 0` và `status != IN_JAIL`).
  - **Đóng gói nghiệp vụ thanh lý, phá sản & hóa Bóng ma**: Cung cấp `getLiquidationValue()` (50% giá đất + công trình), `getNetWorth()`, và hàm nội bộ thống nhất `evacuateAssetsAndSetStatus(Player creditor, PlayerStatus targetStatus)` dùng chung cho cả `declareBankruptcy(creditor)` và `enterGhostMode(creditor)` — bảo đảm thu hồi sạch nhà/khách sạn/cấp nhà ga/thế chấp/lời nguyền khi trả đất về Ngân hàng, hoặc chuyển giao nguyên vẹn cho chủ nợ.

- **Aggregate Root `GameRoom`**:
  - Quản lý ranh giới nhất quán của một phòng chơi: `players`, `board`, `settings`, `passwordHash`, `currentTurnPlayerIndex`, `turnId`, `completedRounds`, `actedPlayerIdsThisRound`, `lastDice`, `forcedDiceValue`, `rentMultiplier`, `jackpotPool` (sàn `BASE_JACKPOT_POOL = 100_000`), `eventManager`.
  - `getPlayers()` trả về `Collections.unmodifiableList(this.players)`; mọi thay đổi danh sách phải qua `addPlayer()`, `removePlayer()`, `replaceBots()`, `reorderPlayers()` và `nextTurn()` (tự động đếm vòng hoàn thành `completedRounds` và bỏ qua người chơi `BANKRUPT`).

- **Lớp `PropertyTile`, `Inventory`, `Board` & `RoomSettings`**:
  - `PropertyTile` đóng gói trạng thái thế chấp (`mortgaged`) và trạng thái bị ám (`hauntedByGhostId`, `hauntEffect`, `hauntTurnsRemaining`) thông qua các phương thức đồng bộ `haunt()`, `tickHaunt()`, `clearHaunt()`.
  - `Inventory` giới hạn sức chứa `maxCapacity = 5` và trả về bản sao bảo vệ bất biến `Collections.unmodifiableList(new ArrayList<>(items))` trong `getItems()`.
  - `Board.getTiles()` khóa sửa đổi 40 ô cờ từ bên ngoài bằng `Collections.unmodifiableList(this.tiles)`.
  - `RoomSettings` tự kẹp giá trị `maxTurns` trong biên `[MIN_MAX_TURNS = 20, MAX_MAX_TURNS = 500]` và cung cấp `copy()` phòng thủ khi cập nhật cấu hình phòng.

- **Các Đối tượng Giá trị Bất biến (Immutable Value Objects) & Java `record`**:
  - `GameEngine.ActionResult`, `GameEngine.EngineEvent`, `GameEngine.OrderRollSnapshot`, `GameEngine.GhostInterruptSnapshot`, `GameEngine.EndVoteSnapshot` được khai báo `public static final class` với toàn bộ trường `private final`, bọc các tập hợp bằng `Collections.unmodifiableMap(...)` / `Collections.unmodifiableList(...)`.
  - Tận dụng Java `record` bất biến ở tầng bảo mật và dữ liệu: `SessionManager.ActiveSession`, `MatchHistoryDAO.MatchParticipantInput`, `ApiGatewayServer.RoomRoute`.

#### 2.1.2. Tính Trừu tượng (Abstraction)

Hệ thống tách biệt rõ **hợp đồng hành vi** khỏi **chi tiết cài đặt** tại 5 điểm trừu tượng cốt lõi:

1. **Trừu tượng hóa Ô cờ (`Tile` & `PropertyTile`)**:
   - `Tile` định nghĩa khuôn mẫu chung (`index`, `name`, `frozen`) cùng hợp đồng duy nhất:
     ```java
     public abstract void onLand(Player player, GameRoom room);
     ```
   - `PropertyTile` kế thừa `Tile`, trừu tượng hóa tài sản có thể sở hữu (`price`, `owner`, `mortgaged`, cơ chế bị ám) và khai báo phương thức trừu tượng tính tiền thuê:
     ```java
     public abstract int calculateRent(GameRoom room);
     ```
2. **Trừu tượng hóa Thẻ bài (`Card`)**: Khai báo `id`, `description` và hành vi trừu tượng `public abstract void apply(Player player, GameRoom room);`.
3. **Trừu tượng hóa Vật phẩm (`Item`)**: Gắn pha kích hoạt `ItemTriggerPhase` (`PRE_ROLL`, `ON_LAND`, `AWAITING_DECISION`, `PRE_ROLL_OR_DECISION`) cùng hai phương thức trừu tượng `canUse(Player, GameRoom, ItemTargetContext)` và `applyEffect(Player, GameRoom, ItemTargetContext)`.
4. **Trừu tượng hóa Sự kiện (`GameEvent`)**: Chuẩn hóa vòng đời mọi sự kiện thông qua `durationTurns`, `onTrigger(GameRoom)` và `onExpire(GameRoom)`.
5. **Trừu tượng hóa Chiến lược Bot (`BotStrategy`)**: Giao diện `public interface BotStrategy` chỉ định nghĩa `void playTurn(GameEngine engine, Player player);`, tách rời thuật toán AI khỏi `BotController` và `GameEngine`.

#### 2.1.3. Tính Kế thừa (Inheritance)

Dự án xây dựng **4 cây phân cấp kế thừa** chuẩn ngữ nghĩa *Is-A*, tái sử dụng tối đa mã nguồn chung thông qua `super(...)`:

1. **Cây phân cấp Ô cờ (`model.tile.*` — Kế thừa 3 tầng)**:
   - Tầng 1 (`Tile`) ➔ Tầng 2: `GoTile`, `JailTile`, `GoToJailTile`, `TaxTile`, `FreeParkingTile`, `CardTile`, `JackpotTile`, và lớp trừu tượng `PropertyTile`.
   - Tầng 2 (`PropertyTile`) ➔ Tầng 3: `StreetProperty` (bổ sung `colorGroup`, `baseRent`, `houseCount`, `hasHotel`), `RailroadProperty` (bổ sung `upgradeLevel` 0..3), `UtilityProperty`.
2. **Cây phân cấp Thẻ bài (`model.card.*` — Kế thừa 2 tầng)**:
   - `Card` ➔ `BonusCashCard` (thưởng tiền mặt), `ItemRewardCard` (thưởng vật phẩm ngẫu nhiên qua `ItemFactory`).
3. **Cây phân cấp Vật phẩm (`model.item.*` — Kế thừa 2 tầng)**:
   - `Item` ➔ `MagicDiceItem`, `RentShieldItem`, `HostileTakeoverItem`, `DynamiteItem`, `ArrestWarrantItem`, `FortuneSwapItem`.
4. **Cây phân cấp Sự kiện (`model.event.*` — Kế thừa 2 tầng)**:
   - `GameEvent` ➔ Sự kiện tức thời (`RichTaxEvent`, `ContinentalDriftEvent`, `StimulusDayEvent`, `EarthquakeEvent`) và Sự kiện kéo dài 3 lượt (`PropertyBoomEvent`, `FrozenTileEvent`).

#### 2.1.4. Tính Đa hình (Polymorphism — Động & Tĩnh)

1. **Đa hình động khi đáp ô cờ (`Tile.onLand`)**:
   Trong `GameEngine.completeLivingPlayerRoll()`, toàn bộ 40 ô trên bàn cờ (bao gồm tự động xử lý Khiên Hộ mệnh qua `landWithAutoShieldTracking(...)` và vòng lặp trượt băng tối đa 5 lần mỗi 2 bước khi ô bị đóng băng) được xử lý đồng nhất qua một lời gọi đa hình duy nhất:
   ```java
   Tile tile = room.getBoard().getTile(player.getPosition());
   if (tile != null) {
       landWithAutoShieldTracking(player, tile, turnId);

       int hops = 0;
       while (tile.isFrozen() && hops < 5 && player.getStatus() == PlayerStatus.ACTIVE) {
           hops++;
           player.move(2);
           Tile slidTile = room.getBoard().getTile(player.getPosition());
           if (slidTile == null) {
               break;
           }
           landWithAutoShieldTracking(player, slidTile, turnId);
           tile = slidTile;
       }
   }
   ```
   Tại thời điểm chạy (Runtime), JVM tự động *Dynamic Dispatch* tới đúng `onLand(player, room)` (được gọi bên trong `landWithAutoShieldTracking`) của `GoTile`, `TaxTile` (tính thuế động & nạp Quỹ Độc Đắc), `JackpotTile` (trao trọn Quỹ Độc Đắc), `CardTile` (rút thẻ và gọi tiếp đa hình `drawn.apply(player, room)`), `JailTile`, `GoToJailTile`, `FreeParkingTile` hoặc `PropertyTile`.
2. **Đa hình động khi tính tiền thuê (`PropertyTile.calculateRent`)**:
   Trong `PropertyTile.onLand()`, dòng `int rent = calculateRent(room) * multiplier;` tự động kích hoạt công thức riêng của `StreetProperty`, `RailroadProperty`, hoặc `UtilityProperty`.
3. **Đa hình động trong Vật phẩm, Sự kiện & Bot**:
   - `GameEngine.useItem()` chỉ giữ tham chiếu `Item` để gọi `item.canUse(...)` và `item.applyEffect(...)` cho cả 6 loại vật phẩm.
   - `GameEventManager` duyệt `activeEntries` gọi `event.onTrigger(room)` và `event.onExpire(room)` đồng nhất.
   - `BotController` ủy quyền thực thi cho `BotStrategy` (`DefaultBotStrategy`) thông qua đa hình giao diện.
4. **Đa hình tĩnh — Nạp chồng phương thức & hàm tạo (Overloading)**:
   - `GameEngine` nạp chồng các cặp hàm nội bộ (cho Bot) và hàm qua mạng (có `roomId`, `actionId` chống lặp lệnh): `startGame(...)`, `rollDice(...)`, `buyProperty(...)`, `buyoutProperty(...)`, `payBail(...)`, `upgradeProperty(...)`, `sellProperty(...)`, `endTurn(...)`, `selectGhostCurse(...)`, `ghostNudgeDice(...)`, `ghostPassInterrupt(...)`.
   - `TaxTile` nạp chồng 2 hàm tạo; `GameWebSocketController` nạp chồng `buildSnapshotMessage(...)` (5 phiên bản tham số từ tối giản đến đầy đủ deadline, log, timeout và danh sách phòng/sự kiện; còn thao tác dùng vật phẩm tách rõ hai tên hàm `handleUseItem(...)` và `handleUseItemWithContext(...)`); `RoomRestController` nạp chồng `createRoom(...)`.

### 2.2. Vận dụng Nguyên lý SOLID & 9 Mẫu Thiết kế (Design Patterns)

#### Bảng đối chiếu 5 Nguyên lý SOLID

| Nguyên lý | Cách áp dụng cụ thể trong mã nguồn dự án |
| :--- | :--- |
| **S — Single Responsibility** | Mỗi lớp đảm nhận một trách nhiệm duy nhất: `Dice` sinh xúc xắc `SecureRandom`; `GameEngine` điều phối luật & pha lượt; `TurnTimerService` quản lý lịch hẹn giờ; `SessionManager` quản lý phiên đơn; `HttpRequestParser` phân tích byte HTTP; `WebSocketStompBroker` xử lý RFC 6455 & STOMP 1.2; `EloDAO` tính ELO; `MatchHistoryDAO` lưu lịch sử trận. |
| **O — Open/Closed** | Khi bổ sung `CardTile`, `JackpotTile`, hoặc muốn thêm ô cờ, thẻ bài, vật phẩm, sự kiện mới, chỉ cần kế thừa `Tile` / `Card` / `Item` / `GameEvent` mà không phải sửa logic rẽ nhánh trong `GameEngine.completeLivingPlayerRoll()` hay `GameEventManager`. |
| **L — Liskov Substitution** | Mọi lớp con `StreetProperty`, `RailroadProperty`, `UtilityProperty`, `TaxTile`, `CardTile`, `JackpotTile`, `GoTile`... đều thay thế hoàn hảo cho `Tile` trong `Board` và `GameEngine` mà không phá vỡ bất biến tiền tệ hay vị trí của `Player`. |
| **I — Interface Segregation** | `BotStrategy` chỉ có 1 phương thức `playTurn(GameEngine, Player)`; cơ chế lắng nghe sự kiện dùng `@FunctionalInterface Consumer<EngineEvent>` gọn nhẹ thay vì ép cài đặt interface cồng kềnh. |
| **D — Dependency Inversion** | Tại `Main.java`, các thành phần hạ tầng và dịch vụ (`GatewayConfig`, `CloudflareOriginFilter`, `JwtTokenProvider`, `UserRepository`, `RoomManagerService`, `AuthRestController`, `RoomRestController`, `GameWebSocketController`) được khởi tạo và tiêm qua hàm tạo (*Constructor Injection*) vào `ApiGatewayServer`. Trong đó, `SessionManager` do `AuthRestController` sở hữu/quản lý và truyền vào `WebSocketStompBroker`, còn `MatchHistoryDAO` và `EloDAO` được `ApiGatewayServer` gọi khi truy vấn lịch sử trận (`/api/v1/matches/history`) hoặc lưu kết quả khi ván kết thúc. |

#### 9 Mẫu Thiết kế (Design Patterns) tiêu biểu trong dự án

1. **Template Method Pattern (`PropertyTile.onLand`)**: Cố định khung thuật toán 5 bước khi đáp ô tài sản: (1) Bỏ qua nếu `player.isGhost()` hoặc chưa có chủ -> (2) Bỏ qua nếu chính chủ / thế chấp / đóng băng -> (3) Kiểm tra & tự động tiêu hao Khiên Hộ mệnh `RENT_SHIELD` -> (4) Gọi bước biến thiên `calculateRent(room) * multiplier`, chia đôi nếu bị ám `RENT_HALVED` -> (5) Thanh toán `player.pay(rent, owner)`, hoặc kích hoạt `registerDebt` / `registerInsolvent` / `declareBankruptcy`.
2. **Observer / Event-Driven Pattern (`GameEngine` Listeners)**: `GameEngine` duy trì `CopyOnWriteArrayList<Consumer<EngineEvent>>` phát sự kiện bất biến `EngineEvent` (`GAME_STARTED`, `ORDER_ROLL_STARTED`, `DICE_ROLLED`, `GHOST_INTERRUPT_OPENED`, `DEBT_PENDING`, `PROPERTY_BOUGHT_OUT`, `END_VOTE_STARTED`, `GAME_FINISHED`...) để `RoomManagerService`, `TurnTimerService` và `ApiGatewayServer` tự động phản ứng.
3. **Finite State Machine / State Pattern (`RoomStatus` & `TurnPhase`)**: Ràng buộc chặt mọi hành động theo tổ hợp trạng thái phòng (`WAITING` ➔ `PLAYING` ➔ `FINISHED`) và 8 pha lượt đi (`ORDER_ROLLING`, `AWAITING_ROLL`, `AWAITING_GHOST_INTERRUPT`, `RESOLVING_ACTION`, `AWAITING_DECISION`, `AWAITING_DEBT_SETTLEMENT`, `TIMEOUT`, `FINISHED`).
4. **Aggregate Root Pattern (`GameRoom`)**: Đóng vai trò ranh giới nhất quán và đối tượng khóa đồng bộ (`synchronized (room)`) cho toàn bộ thực thể trong một ván đấu.
5. **Command & Idempotency Cache Pattern (`GameMessage` & `actionResults`)**: Lưu vết tối đa `MAX_ACTIONS = 1000` kết quả `ActionResult` gần nhất theo `actionId` trong `LinkedHashMap` để trả về kết quả cũ khi mạng gửi trùng (`Idempotent Retry`) hoặc từ chối tái sử dụng `actionId` cho hành động khác (`ACTION_ID_REUSED`).
6. **Strategy Pattern (`BotStrategy` & `DefaultBotStrategy`)**: Tách biệt chiến lược ra quyết định tự động (ưu tiên bảo toàn vốn `>= 3x` giá đất, tự trả nợ `autoSettleDebt`, chọn lời nguyền Ghost tối ưu `chooseGhostCurse`) khỏi `BotController` và `GameEngine`.
7. **Simple Factory Pattern (`ItemFactory` & `GameEventManager.createRandomEvent`)**: Đóng gói logic khởi tạo ngẫu nhiên 6 loại vật phẩm (`ItemFactory.createRandomItem()`) và 6 loại sự kiện (`createRandomEvent()`) dùng `SecureRandom`.
8. **Repository & DAO Pattern (`UserRepository`, `AuthDAO`, `EloDAO`, `MatchHistoryDAO`)**: Tách biệt tầng truy vấn SQL `PreparedStatement` khỏi nghiệp vụ, hỗ trợ chuyển đổi linh hoạt giữa lưu trữ RAM (`ConcurrentHashMap`) khi dev/test và MySQL khi vận hành.
9. **Static Factory Method Pattern**: `CloudflareOriginFilter.forEnvironment(mode, secret)`, `CloudflareOriginFilter.devMode()`, `CloudflareOriginFilter.prodMode(secret)`, `GatewayConfig.fromArgsAndEnv(args)`, `UserRepository.withMySql()`.

### 2.3. Hệ thống Sơ đồ Lớp UML (Class Diagrams)

#### 2.3.1. Sơ đồ Lớp Phân hệ Core Domain, Ô cờ & Thẻ bài (`model`, `model.tile`, `model.card`)

![Sơ đồ Lớp UML Core Domain, Ô cờ và Thẻ bài](docs/report-diagrams/02-uml-core-domain.png)

#### 2.3.2. Sơ đồ Lớp Phân hệ Vật phẩm (`model.item`) & Sự kiện Đặc biệt (`model.event`)

![Sơ đồ Lớp UML Vật phẩm và Sự kiện Đặc biệt](docs/report-diagrams/03-uml-item-event.png)

#### 2.3.3. Sơ đồ Lớp Phân hệ Game Engine, Services & Backend Gateway

![Sơ đồ Lớp UML Game Engine, Services và Backend Gateway](docs/report-diagrams/04-uml-engine-gateway.png)

### 2.4. Danh mục Đặc tả Toàn bộ Các Gói (Packages) trong Backend Java (72 Tệp)

| Gói (Package) | Số tệp | Các lớp / Interface / Enum tiêu biểu | Trách nhiệm chính |
| :--- | :---: | :--- | :--- |
| `(default)` | 1 | `Main` | Điểm khởi chạy hệ thống, nạp cấu hình, khởi tạo MySQL/In-memory và lắp ráp Dependency Injection. |
| `model` | 7 | `GameRoom`, `RoomSettings`, `Player`, `Board`, `Dice`, `PlayerStatus`, `RoomStatus` | Thực thể cốt lõi, luật phòng, tiền tệ, vị trí, trạng thái `ACTIVE`/`IN_JAIL`/`GHOST`/`BANKRUPT`. |
| `model.tile` | 12 | `Tile`, `PropertyTile`, `StreetProperty`, `RailroadProperty`, `UtilityProperty`, `GoTile`, `JailTile`, `GoToJailTile`, `TaxTile`, `FreeParkingTile`, `CardTile`, `JackpotTile` | Hệ thống phân cấp 40 ô bàn cờ, xử lý đa hình `onLand()` và `calculateRent()`. |
| `model.card` | 3 | `Card`, `BonusCashCard`, `ItemRewardCard` | Hệ thống thẻ Cơ hội / Khí vận rút tại `CardTile`. |
| `model.item` | 11 | `Item`, `Inventory`, `ItemFactory`, `ItemTargetContext`, `ItemTriggerPhase` & 6 lớp vật phẩm | Túi đồ 5 ô, Factory tạo ngẫu nhiên và 6 vật phẩm chiến thuật. |
| `model.event` | 8 | `GameEvent`, `GameEventManager` & 6 lớp sự kiện | Quản lý vòng đời kích hoạt và hết hạn 6 sự kiện bàn cờ. |
| `engine` & `engine.bot` | 5 | `GameEngine`, `TurnPhase`, `BotController`, `BotStrategy`, `DefaultBotStrategy` | Bộ máy trạng thái Authoritative 8 pha, chống gian lận và Bot AI tự động. |
| `network` | 1 | `GameMessage` | DTO gói tin chuẩn hóa (`type`, `senderId`, `roomId`, `turnId`, `payload`). |
| `server.gateway` | 6 | `ApiGatewayServer`, `WebSocketStompBroker`, `HttpRequestParser`, `HttpResponseWriter`, `SimpleJson`, `GatewayConfig` | Máy chủ TCP hợp nhất thuần JDK phục vụ HTTP/1.1 Keep-Alive, RFC 6455 & STOMP 1.2 cùng JSON Parser đệ quy. |
| `server.controller` | 3 | `AuthRestController`, `RoomRestController`, `GameWebSocketController` | Điều phối biên nhận REST/STOMP, xác thực ngữ cảnh và ánh xạ JSON Snapshot/Event. |
| `server.service` | 2 | `RoomManagerService`, `TurnTimerService` | Quản lý đa phòng RAM, lịch sử timeline, hẹn giờ lượt / OrderRoll / GhostInterrupt / EndVote. |
| `server.security` | 4 | `CloudflareOriginFilter`, `JwtTokenProvider`, `PasswordEncoderUtil`, `SessionManager` | Origin Shielding, JWT HS256, băm PBKDF2-HMAC-SHA256 65.536 vòng có muối 16 byte (tương thích ngược `$2a$10$`) và quản lý Single-Session. |
| `server.persistence` & `server.database` | 7 | `UserRepository`, `UserAccount`, `Connector`, `AuthDAO`, `EloDAO`, `MatchHistoryDAO`, `User` | Lưu trữ kép RAM / MySQL JDBC, tự động khởi tạo 4 bảng, giao dịch ELO & lịch sử trận đấu. |
| `server.dto` & `server.exception` | 2 | `ApiErrorResponse`, `GlobalExceptionHandler` | Chuẩn hóa phản hồi lỗi JSON và xử lý ngoại lệ tập trung. |

*(Lưu ý: tổng số tệp `.java` trong `Monopoly/src/` là $1 + 7 + 12 + 3 + 11 + 8 + 5 + 1 + 6 + 3 + 2 + 4 + 7 + 2 = 72$ tệp `.java` chính xác tuyệt đối).*

---

## CHƯƠNG 3: KIẾN TRÚC HỆ THỐNG, CƠ CHẾ ĐỒNG THỜI & THUẬT TOÁN NGHIỆP VỤ

### 3.1. Kiến trúc Tổng thể Đa tầng (Multi-tier Authoritative Architecture)

![Kiến trúc Tổng thể Đa tầng Authoritative Server](docs/report-diagrams/05-architecture.png)

**Điểm nhấn kiến trúc**: Thay vì dùng thư viện web có sẵn, dự án tự xây dựng `ApiGatewayServer` lắng nghe trên một cổng TCP duy nhất (mặc định `8080`), đọc luồng byte thô để phục vụ đồng thời HTTP/1.1 Keep-Alive và nâng cấp `101 Switching Protocols` sang WebSocket (RFC 6455) + STOMP 1.2 tại `/ws`. Mỗi kết nối socket chạy trên một **Java Virtual Thread** (`Executors.newVirtualThreadPerTaskExecutor()`), chịu tải hàng nghìn kết nối đồng thời với chi phí bộ nhớ tối thiểu.

### 3.2. Máy Trạng thái Lượt chơi 8 Pha (`TurnPhase`) & Sơ đồ Tuần tự

#### 3.2.1. Sơ đồ Chuyển trạng thái Lượt chơi (`TurnPhase`)

![Sơ đồ Chuyển trạng thái Lượt chơi 8 pha TurnPhase](docs/report-diagrams/06-turn-state-machine.png)

#### 3.2.2. Sơ đồ Tuần tự Luồng Gieo xúc xắc, Đa hình Ô cờ & Mua/Nâng cấp tài sản

![Sơ đồ Tuần tự Luồng Gieo xúc xắc, Đa hình Ô cờ và Mua tài sản](docs/report-diagrams/07-sequence-gameplay.png)

### 3.3. Thiết kế Chi tiết các Nghiệp vụ Xoay quanh Trò chơi

#### 3.3.1. Công thức Đa hình Tiền thuê Đa nhân tố, Nâng cấp & Mua đứt (`Buyout`)

Thang tiền tệ thống nhất của hệ thống là **đô la trong game với đơn vị nghìn** (vốn khởi điểm `DEFAULT_INITIAL_MONEY = $1.500.000`, qua ô `GO` thưởng `$200.000`, bảo lãnh tù `BAIL_AMOUNT = $50.000`). Khi đáp xuống `PropertyTile` có chủ khác (`!mortgaged && !frozen && !rentShieldActive`), tiền thuê thực tế là:

$$\text{Rent}_{\text{final}} = \text{calculateRent}(\text{room}) \times \text{rentMultiplier} \times \begin{cases} 0.5 & \text{nếu bị ám } \texttt{RENT\_HALVED} \\ 1 & \text{ngược lại} \end{cases}$$

| Lớp tài sản | Quy tắc cấp độ & Công thức `calculateRent(GameRoom)` | Cộng hưởng & Cơ chế nâng cấp / Mua đứt |
| :--- | :--- | :--- |
| **`StreetProperty`** | • Đất trống: `baseRent`<br>• $h \in [1..3]$ nhà: `baseRent * (1 + 2*h)`<br>• Khách sạn (`hasHotel`): `baseRent * 10` | • **Độc quyền màu (`hasColorMonopoly`)**: $\times 2$ nếu đất trống, $\times 1.4$ (làm tròn nghìn) nếu đã có công trình.<br>• **Cộng hưởng Tiện ích**: Chủ sở hữu $\ge 2$ công ty tiện ích tăng thêm $+15\%$ (làm tròn nghìn).<br>• **Nâng cấp**: Xây tối đa 3 nhà trong 1 lượt mua/ghé; nâng lên Khách sạn bắt buộc quay lại ô đất (`HOTEL_REQUIRES_REVISIT`).<br>• **Buyout**: `2 * (price + houseCount * buildingCost)` (miễn dịch nếu đã có Khách sạn hoặc bị đóng băng). |
| **`RailroadProperty`** | `BASE_RENT = 25.000` $\times 2^{n-1}$ với $n \in [1..4]$ nhà ga sở hữu, nhân theo bậc nâng cấp `level` $\in [0..3]$ (`100% / 160% / 220% / 300%`) | • Mỗi lần chủ sở hữu quay lại ô ga được nâng tối đa 1 cấp (`UPGRADE_COST = $100.000/cấp`, tối đa 3 cấp).<br>• Miễn dịch Buyout. |
| **`UtilityProperty`** | `diceTotal * multiplier` (`SINGLE = 4.000`, `DOUBLE = 10.000`) | • **Cộng hưởng Nhà ga**: Cộng thêm `+1.000 * railroadCount` vào `multiplier`. |

#### 3.3.2. Thuế Lũy tiến Động & Vòng tuần hoàn Quỹ Độc Đắc (`TaxTile` ➔ `JackpotTile`)

- **Ô Thuế Thu nhập (`INCOME_TAX`, `#4`, sàn `$75.000`)**:
  $$\text{Tax}_{\text{income}} = \max(75.000,\; \text{round1k}(0.10 \times \text{NetWorth} + 15.000 \times \text{propCount}))$$
- **Ô Thuế Xa xỉ (`LUXURY_TAX`, `#38`, sàn `$50.000`)**:
  $$\text{Tax}_{\text{luxury}} = \max(50.000,\; \text{round1k}(0.06 \times \text{NetWorth} + 25.000 \times \text{upgradeUnits} + 75.000 \times \text{hotelCount}))$$
- Toàn bộ tiền thuế thu được nạp trực tiếp vào `GameRoom.jackpotPool` (`addJackpot`). Bàn cờ chỉ giữ duy nhất 1 ô Nhà tù tại `#10`, còn góc `#30` là **`JackpotTile` ("Quỹ Độc Đắc")**: người chơi đáp vào nhận toàn bộ quỹ (tối thiểu `BASE_JACKPOT_POOL = $100.000`) và đưa quỹ về mức sàn.

#### 3.3.3. Thanh lý Nợ (`AWAITING_DEBT_SETTLEMENT`), Ghost Mode & Thứ tự Mở màn

1. **Thanh lý Nợ (`AWAITING_DEBT_SETTLEMENT`)**: Khi không đủ tiền mặt trả tiền thuê/thuế/bảo lãnh nhưng `money + getLiquidationValue() >= debt` (bán lại tài sản cho Ngân hàng hoàn 50% giá đất + công trình), Engine chuyển sang pha `AWAITING_DEBT_SETTLEMENT` để người chơi bán từng tài sản qua `/sell-property`. Nếu chọn bán đủ trả nợ, chuyển sang `DEBT_SETTLED`; nếu hết giờ hoặc Bot xử lý, `autoSettleDebt()` tự động thanh lý.
2. **Chế độ Bóng ma báo thù (`PlayerStatus.GHOST`)**:
   - Khi một người chơi phá sản mà ván đấu vẫn còn $\ge 2$ người chơi sống (`isLiving()`), họ chuyển sang `PlayerStatus.GHOST` thay vì bị loại hoàn toàn, gắn kẻ thù `nemesisId` (chủ nợ), nhận `GHOST_START_GRUDGE = 1` điểm Oán hận (`+1/lượt`, tối đa `GHOST_MAX_GRUDGE = 10`).
   - Đến lượt, Bóng ma chọn lời nguyền (`RENT_HALVED` giảm 50% tiền thuê hoặc `NO_UPGRADE` khóa nâng cấp trong 2 lượt) và di chuyển gieo lời nguyền lên ô đất đi qua/đáp xuống.
   - Khi người chơi sống tung xúc xắc có sự hiện diện của Bóng ma đủ `GHOST_NUDGE_COST = 2` điểm Oán hận, Engine mở cửa sổ **6 giây** `AWAITING_GHOST_INTERRUPT` cho phép Bóng ma bẻ xúc xắc $\pm 1$ (bảo toàn biên `[2..12]`).
   - **Hồi sinh (`GHOST_REVIVED`)**: Nếu người chơi sống phá sản dưới tác động lời nguyền/bẻ xúc xắc của Bóng ma, Bóng ma đầu tiên đủ điều kiện được hồi sinh thành `ACTIVE` với tối thiểu `GHOST_REVIVAL_MIN_CASH = $400.000`.
3. **Tung xúc xắc phân thứ tự (`ORDER_ROLLING`)**: Khi bắt đầu ván (có bật `withOrderRoll`), mọi người tung trong `ORDER_ROLL_TIMEOUT_SECONDS = 30s`; gieo đôi được thưởng `+10` điểm; hòa điểm ưu tiên người tung sớm hơn (`rolledSeq`); người hết giờ bị máy tung 3 lần lấy cao nhất nhưng phạt `-10` điểm; nếu vẫn hòa điểm cuối cùng, tự động mở vòng phụ *tie-breaker*.

#### 3.3.4. 4 Điều kiện Chiến thắng Tùy biến, Endless Vote-to-End & Giới hạn AFK

- Ngoài điều kiện truyền thống còn $\le 1$ người sống (`LAST_STANDING`), `RoomSettings` cho phép Host bật/tắt 4 điều kiện thắng tốc độ cao:
  1. `TWO_HOTEL_MONOPOLIES`: Sở hữu trọn vẹn 2 nhóm màu đều đã xây Khách sạn.
  2. `THREE_RAILROADS`: Sở hữu từ 3 Nhà ga (chưa thế chấp) trở lên.
  3. `THREE_COLOR_MONOPOLIES`: Độc quyền 3 nhóm màu bất kỳ (chưa thế chấp).
  4. `TURN_LIMIT_NET_WORTH`: Đạt giới hạn lượt (`maxTurns` từ 20–500, mặc định 80) ➔ người có `getNetWorth()` cao nhất thắng.
- **Chế độ `Endless` & Biểu quyết kết thúc**: Khi bật `endlessMode = true`, bỏ qua giới hạn lượt; người chơi có thể khởi tạo biểu quyết (`/start-end-vote`, cửa sổ `30s`) để cả phòng cùng bỏ phiếu (`/cast-end-vote`). Nếu thất bại, áp dụng thời gian hồi chiêu `END_VOTE_COOLDOWN_ROUNDS = 3` vòng.
- **Giới hạn AFK**: Người chơi hết giờ liên tiếp `MAX_CONSECUTIVE_AFK_TURNS = 10` lượt sẽ tự động bị xử đầu hàng (`AFK_SURRENDER`); mọi thao tác chủ động của người chơi thật đều reset bộ đếm AFK về `0`.

#### 3.3.5. Đặc tả 6 Vật phẩm Chiến thuật (`model.item.*`) & 6 Sự kiện Đặc biệt (`model.event.*`)

| Mã vật phẩm | Tên & Lớp cài đặt | Pha kích hoạt (`ItemTriggerPhase`) | Điều kiện & Hiệu ứng cốt lõi |
| :--- | :--- | :--- | :--- |
| `MAGIC_DICE` | Xúc xắc Thần kỳ (`MagicDiceItem`) | `PRE_ROLL` | Chọn trước tổng điểm $v \in [2..12]$; gán `forcedDiceValue` để lần tung kế tiếp sinh 2 viên xúc xắc khớp tổng $v$. |
| `RENT_SHIELD` | Khiên Hộ mệnh (`RentShieldItem`) | `ON_LAND` | Tự động kích hoạt trong `PropertyTile.onLand()` khi dẫm đất đối thủ chưa thế chấp, miễn 100% tiền thuê lượt đó. |
| `HOSTILE_TAKEOVER` | Cưỡng chế Thu mua (`HostileTakeoverItem`) | `PRE_ROLL_OR_DECISION` | Trả giá đất + toàn bộ giá trị nhà/khách sạn/cấp ga để mua đứt bất kỳ ô đất nào của đối thủ. |
| `DYNAMITE` | Thùng Thuốc nổ (`DynamiteItem`) | `PRE_ROLL_OR_DECISION` | Phá hủy toàn bộ nhà và khách sạn trên một ô `StreetProperty` của đối thủ (`houseCount = 0`, `hasHotel = false`). |
| `ARREST_WARRANT` | Lệnh Bắt Khẩn cấp (`ArrestWarrantItem`) | `PRE_ROLL_OR_DECISION` | Đưa một đối thủ `ACTIVE` vào Nhà tù (`index = 10`, trạng thái `IN_JAIL`). |
| `FORTUNE_SWAP` | Gậy Đổi Vận (`FortuneSwapItem`) | `PRE_ROLL_OR_DECISION` | Hoán đổi vị trí trên bàn cờ với đối thủ `ACTIVE` chỉ định hoặc người có `NetWorth` cao nhất. |

| Mã sự kiện | Tên & Lớp cài đặt | Thời hạn | Tác động `onTrigger(room)` & Hoàn tác `onExpire(room)` |
| :--- | :--- | :---: | :--- |
| `RICH_TAX` | Thuế Nhà Giàu (`RichTaxEvent`) | 0 lượt | Trừ 40% tiền mặt người giàu nhất chia đều cho các người chơi còn lại. |
| `PROPERTY_BOOM` | Cơn Điên BĐS (`PropertyBoomEvent`) | 3 lượt | `onTrigger`: `rentMultiplier = 3`; `onExpire`: khôi phục `rentMultiplier = 1`. |
| `CONTINENTAL_DRIFT` | Đảo Lộn Đất Đai (`ContinentalDriftEvent`) | 0 lượt | Chọn ngẫu nhiên 2 bất động sản khác chủ bằng `SecureRandom` và tráo đổi chủ sở hữu. |
| `STIMULUS_DAY` | Ngày Phát Tiền Cứu Trợ (`StimulusDayEvent`) | 0 lượt | Ngân hàng cộng thưởng `$500.000` cho mọi người chơi còn sống. |
| `EARTHQUAKE` | Động Đất Cục Bộ (`EarthquakeEvent`) | 0 lượt | Chọn ngẫu nhiên 1 nhóm màu có công trình; Khách sạn hạ xuống **3 nhà**, ô có nhà giảm 1 căn (`EarthquakeEvent.java`). |
| `FROZEN_TILE` | Mưa Bão Đóng Băng (`FrozenTileEvent`) | 3 lượt | Đóng băng 3 ô liên tiếp trong 3 lượt (miễn thuê và tự trượt thêm 2 bước); hết hạn tự rã băng. |

#### 3.3.6. Thuật toán Tính điểm Xếp hạng ELO (`EloDAO`)

Khi ván đấu kết thúc (`GAME_FINISHED`), `EloDAO` cập nhật điểm ELO giữa người thắng ($W$) và từng người thua ($L$) với hệ số $K = 32$ và mức sàn $100$:

$$E_W = \frac{1}{1 + 10^{(R_L - R_W)/400}}, \qquad R'_W = \max\!\left(100,\; \text{round}(R_W + 32(1 - E_W))\right)$$
$$E_L = \frac{1}{1 + 10^{(R_W - R_L)/400}}, \qquad R'_L = \max\!\left(100,\; \text{round}(R_L + 32(0 - E_L))\right)$$

Toàn bộ quá trình đọc điểm cũ, cập nhật thống kê (`elo`, `wins`, `losses`, `games_played`) và ghi `match_history` chạy trong Transaction tường minh (`SELECT id, elo FROM users WHERE id IN (?, ...) ORDER BY id ASC FOR UPDATE` ➔ `commit()` / `rollback()`), vừa chống *Lost Update* vừa khóa bản ghi theo thứ tự tăng dần `id` để tránh deadlock trong cơ sở dữ liệu.

### 3.4. Xử lý Đa luồng (Concurrency), An toàn Luồng & Phòng chống Deadlock ABBA

1. **Khóa phân mảnh thống nhất theo từng phòng (*Single Unified Per-Room Lock*)**: `RoomManagerService` quản lý danh sách phòng qua `ConcurrentHashMap`; trong `GameEngine`, mọi lệnh xử lý đều sử dụng duy nhất một khóa cục bộ trên từng đối tượng phòng `synchronized (room)` (không có phương thức `synchronized` nào khóa trên chính đối tượng `engine`). Nhờ đó các phòng khác nhau thực thi song song hoàn toàn mà vẫn bảo đảm tính nguyên tử trong nội bộ từng phòng.
2. **Loại bỏ Deadlock ABBA giữa `GameRoom`, `TurnTimerService` & `DefaultBotStrategy`**:
   - Các luồng nền (`TurnTimerService` khi kích hoạt timeout và `DefaultBotStrategy` khi chuẩn bị nước đi) đọc trạng thái nhanh bên trong `synchronized (room)`, **giải phóng hoàn toàn khóa `room`** trước khi gọi các lệnh vào `GameEngine` (và giữ bất biến không lồng ghép khóa chéo giữa nhiều phòng/thành phần), loại bỏ nguy cơ chu trình chờ khóa chéo (*ABBA Deadlock*).
3. **Ngăn phát trùng bản tin qua `ThreadLocal`**: `WebSocketStompBroker` dùng `ThreadLocal<Integer> DIRECT_COMMAND_DEPTH` (`runWithDirectSnapshotSuppressed`) để Controller phát kết quả trực tiếp một lần, tránh trùng lặp với hook sự kiện nền.
4. **Xác thực Kép bằng `AtomicReference<ScheduledFuture<?>>`**: `TurnTimerService` đối chiếu `roomTimers.get(roomId) == future` cùng `turnId`/`roundNumber`/`voteId` trước khi kích hoạt hết giờ, loại bỏ hoàn toàn *Race Condition* ở ranh giới mili-giây.

### 3.5. Tự hiện thực Giao thức Mạng Thuần JDK & Bảo mật Đa lớp

1. **Cloudflare Worker Edge Firewall (`cloudflare-firewall/src/index.ts`, 286 dòng)**: Chặn đường dẫn dò quét (`.php`, `.env`, `.git`, `wp-admin`, `../`), User-Agent công cụ tấn công (`sqlmap`, `nikto`, `nmap`, `gobuster`), phương thức lạ, gói tin $> 100\text{KB}$ (`413`), sai `Content-Type` (`415`), kiểm tra định dạng JWT trước tại biên cho các tuyến bảo vệ (bao gồm `/api/v1/rooms*`, `/api/v1/matches*`, `/api/matches*`, `/api/v1/auth/{me,logout,takeover}`), gắn khóa `X-Origin-Verify` (*Origin Shielding*) và thực hiện **JSON Error Shielding** (trả `502 CLOUDFLARE_EDGE_ERROR` dạng JSON chuẩn nếu phản hồi lỗi từ upstream không phải JSON, trong khi phía Backend Java chủ động dùng mã `422`/`428` cho lỗi nghiệp vụ để tránh Cloudflare tự động ghi đè trang lỗi HTML).
2. **Xác thực Hằng thời gian & Single-Session**: `CloudflareOriginFilter`, `JwtTokenProvider` (HMAC-SHA256) và `PasswordEncoderUtil` (**PBKDF2-HMAC-SHA256 65.536 vòng, khóa 256-bit, muối 16 byte** định dạng `$pbkdf2$65536$...`, kèm cơ chế tương thích ngược định dạng kế thừa SHA-256 1.024 vòng `$2a$10$`) đều sử dụng `MessageDigest.isEqual(...)` chống *Timing Attack*; `SessionManager` bảo đảm mỗi tài khoản chỉ giữ 1 `sessionId` hoạt động tại một thời điểm (đăng nhập mới hoặc `/takeover` thu hồi token/WS cũ).
3. **Bộ phân tích HTTP, JSON & WebSocket STOMP 1.2 thuần JDK**: `HttpRequestParser` (hỗ trợ `Content-Length` & `chunked`), `SimpleJson` (Recursive Descent Parser, Unicode `\uXXXX`, giới hạn độ sâu `MAX_DEPTH = 256` chống StackOverflow DoS), và `WebSocketStompBroker` (bắt tay SHA-1 RFC 6455, giải mask XOR, ghép mảnh continuation, `PING/PONG`, heartbeat STOMP 1.2, phân quyền kênh `/queue/player/{userId}/errors`).

### 3.6. Đặc tả Hợp đồng Giao tiếp REST API & WebSocket STOMP 1.2

#### 3.6.1. Danh mục REST API (`HTTP/1.1` — Chuẩn hóa qua `GameMessage`)

| Phương thức | Đường dẫn (Endpoint) | JWT | Chức năng chính |
| :---: | :--- | :---: | :--- |
| `GET` | `/health` | Không | Kiểm tra trạng thái Gateway, chế độ Origin và kết nối MySQL. |
| `POST` | `/api/v1/auth/register` | Không | Đăng ký tài khoản mới, băm mật khẩu, cấp JWT (`201` / `422 USERNAME_TAKEN`). |
| `POST` | `/api/v1/auth/login` | Không | Đăng nhập, kiểm tra Single-Session (`428 SESSION_CONFLICT` hoặc dùng `forceLogin: true` kèm mật khẩu để ghi đè phiên), cấp JWT. |
| `POST` | `/api/v1/auth/logout` · `/takeover` | **Có** | Cả hai đều yêu cầu JWT Bearer Token: đăng xuất hủy `sessionId` hiện tại hoặc cưỡng chế xoay vòng `sessionId` mới đá phiên cũ. |
| `GET` | `/api/v1/auth/me` | Có | Lấy hồ sơ người chơi & `ratingPoints` ELO. |
| `GET` | `/api/v1/matches/history` | Có | Truy vấn lịch sử các trận đấu gần nhất của người chơi từ `MatchHistoryDAO`. |
| `GET` | `/api/v1/rooms` · `/rooms/active` | Có | Lấy danh sách phòng hoặc phòng đang tham gia để khôi phục phiên. |
| `POST` | `/api/v1/rooms` | Có | Tạo phòng mới (2–4 người, tùy chọn `botCount`, `password`). |
| `GET` | `/api/v1/rooms/{roomId}` | Có | Truy xuất `GAME_STATE_SNAPSHOT` đầy đủ (hỗ trợ F5). |
| `POST` | `/api/v1/rooms/{roomId}/join` | Có | Tham gia phòng `WAITING` (kiểm tra mật khẩu phòng nếu có). |
| `POST` | `/api/v1/rooms/{roomId}/settings` | Có (Host) | Cập nhật `botCount` và `RoomSettings` (Endless, 4 điều kiện thắng, `maxTurns`). |
| `POST` | `/api/v1/rooms/{roomId}/leave` · `/surrender` | Có | Thoát tạm ra sảnh (`ROOM_DETACHED`) hoặc đầu hàng khi đang đấu. |
| `POST` | `/api/v1/rooms/{roomId}/start` | Có (Host) | Bắt đầu ván đấu khi đủ $\ge 2$ người chơi (mở pha `ORDER_ROLLING`). |

#### 3.6.2. Danh mục 14 Lệnh Thời gian thực WebSocket STOMP 1.2 (`/ws`)

- **Kênh nhận (`SUBSCRIBE`)**: `/topic/room/{roomId}` (tự động đẩy ngay `GAME_STATE_SNAPSHOT` khi vừa đăng ký) và `/queue/player/{userId}/errors` (hàng đợi lỗi riêng tư, kiểm tra đúng `session.userId`).
- **Lệnh điều khiển (`SEND /app/room/{roomId}/...`)**: `order-roll`, `roll-dice`, `buy-property`, `buyout-property`, `upgrade-property`, `sell-property`, `use-item`, `pay-bail`, `end-turn`, `ghost-nudge-dice`, `ghost-pass-interrupt`, `ghost-select-curse`, `start-end-vote`, `cast-end-vote`.

---

## CHƯƠNG 4: THIẾT KẾ CƠ SỞ DỮ LIỆU & GIAO DIỆN NGƯỜI DÙNG

### 4.1. Thiết kế Cơ sở dữ liệu Quan hệ (MySQL / MariaDB — 4 Bảng)

Hệ thống áp dụng chiến lược **Phân tách Trạng thái Lưu trữ**:
- **Trạng thái bền vững (*Persistent State*)**: Lưu trong MySQL/MariaDB gồm tài khoản (`users`), lịch sử ELO (`match_history`) và lịch sử trận đấu mở rộng (`matches`, `match_participants`).
- **Trạng thái thời gian thực (*Transient Real-time State*)**: Lưu tạm thời trên bộ nhớ RAM trong `GameRoom` để truy xuất với độ trễ thấp, tránh chi phí I/O đĩa ở từng lượt tung xúc xắc và đồng bộ STOMP. `Connector.initSchema()` tự động khởi tạo schema `utf8mb4` từ `schema.sql` (67 dòng); ở chế độ `--mode=dev` không cấu hình MySQL, hệ thống tự chuyển sang lưu trữ RAM qua `UserRepository`.

![Sơ đồ Thực thể Liên kết 4 bảng MySQL](docs/report-diagrams/08-er-database.png)

### 4.2. Thiết kế Giao diện React Frontend (Thin Authoritative Client)

Ứng dụng khách tại `Monopoly/src/client/` được xây dựng bằng **React 19, React Router v7, Axios và `@stomp/stompjs`**, gồm **6 màn hình chính** (5 trang cốt lõi + trang `/replay`):

1. **Đăng nhập (`LoginPage`) & Đăng ký (`RegisterPage`)**: Giao diện thẻ bài *Player Pass Card*, lưu JWT vào `localStorage`. Riêng `LoginPage` xử lý trực tiếp mã xung đột phiên `428 SESSION_CONFLICT` ngay trên biểu mẫu thông qua tham số `forceLogin` để chiếm lại phiên khi cần; trong khi hộp thoại `SessionGuardModal` và hook `useSingleTabGuard` được gắn tại các trang đã đăng nhập (`HomePage`, `GameRoomPage`, `FinishPage`) nhằm chặn mở đồng thời nhiều tab hoặc phát hiện mất phiên.
2. **Sảnh chờ (`HomePage`)**: Hiển thị hồ sơ cá nhân, huy hiệu ELO trên `Topbar`, hộp thoại tạo phòng `CreateRoomModal` (hỗ trợ mật khẩu & Bot), danh sách phòng tự làm mới 5 giây/lần, bảng lịch sử trận đấu lưu cục bộ qua `matchLogCache.js` (hỗ trợ xuất tệp `.txt` và mở trực tiếp trình xem lại `/replay` — song song với API máy chủ `GET /api/v1/matches/history` do `MatchHistoryDAO` phục vụ), và thanh khôi phục phòng đang chơi.
3. **Phòng đấu & Bàn cờ (`GameRoomPage`, `Board`, `TileInspector`, `BoardItemBar`)**:
   - Bàn cờ chuẩn 40 ô trên lưới **CSS Grid 11×11**, hiển thị dải màu, cấp nhà/khách sạn, cấp nhà ga, huy hiệu đóng băng (`frozen`) và lời nguyền Bóng ma (`hauntEffect`), thanh 5 ô túi đồ trên thẻ người chơi và thanh vật phẩm trực quan.
   - Mọi nút thao tác (`Roll`, `Buy`, `Buyout`, `Upgrade`, `Sell`, `PayBail`, `EndTurn`, `Ghost Nudge`, `EndVote`) đều khóa/mở theo trạng thái máy chủ gửi về.
   - **Bù độ lệch đồng hồ (`Clock-Skew Compensation`)**: Tính `skew = Date.now() - serverTimeEpochMs` đồng bộ chính xác đồng hồ 30s/6s; lưu cache nhật ký trận đấu (`matchLogCache.js`) không giới hạn độ dài để xuất tệp `.txt`.
4. **Tổng kết Vinh danh (`FinishPage`)**: Bục vinh danh Top 3 (*Podium*), lý do thắng (`winReasonLabel`), bảng thống kê tài sản ròng và nút mở xem lại trận đấu.
5. **Xem lại Trận đấu (`ReplayPage` — `/replay`)**: Công cụ 100% phía trình duyệt (`logReplayParser.js`), cho phép kéo-thả tệp `.txt` nhật ký hoặc chọn trận từ `matchLogCache` để tua tiến/lùi từng bước trên bàn cờ với tốc độ `0.5x – 4x`.

---

## CHƯƠNG 5: KIỂM THỬ HỆ THỐNG & ĐÁNH GIÁ CHẤT LƯỢNG

### 5.1. Kiến trúc Bộ Kiểm thử Tự động Toàn diện (`FullSystemTestRunner`)

Để bảo đảm tính đúng đắn ở mọi tầng mà không phụ thuộc thư viện ngoài, nhóm đã xây dựng lớp `FullSystemTestRunner` (**5.262 dòng mã Java thuần**) thực hiện kiểm thử tự động từ mức đơn vị (Unit Test), tranh chấp đa luồng & chống Deadlock ABBA cho tới việc khởi chạy `ApiGatewayServer` thật trên cổng động (`port = 0`) và mở kết nối TCP Socket thô kiểm thử HTTP/1.1, Origin Shielding và WebSocket RFC 6455 + STOMP 1.2.

### 5.2. Tổng hợp Kết quả Thực thi 9 Test Suites (54/54 Kịch bản PASS) & Kiểm chứng Thực tế

| Bộ kiểm thử | Số kịch bản | Trọng tâm xác minh cốt lõi | Kết quả |
| :--- | :---: | :--- | :---: |
| **Suite A** *(Domain OOP & Engine)* | 8 | Đóng gói `Player`, đa hình 40 ô `Tile.onLand`, công thức thuê `Street/Railroad/Utility`, `Inventory` & 6 `Item`, `GameEventManager`, chống gian lận `GameEngine`, đa luồng & `TurnTimerService`/`BotController`. | **8/8 PASS** |
| **Suite B** *(Origin Shielding)* | 2 | Chế độ `dev` bỏ qua `X-Origin-Verify`; chế độ `prod` chặn `403 FORBIDDEN_ORIGIN` trên cả HTTP & WS `/ws`. | **2/2 PASS** |
| **Suite C** *(REST & Security)* | 3 | HTTP `/health`, CORS `OPTIONS`, `405`, `413 >100KB`, `404`; vòng đời `register/login/me` UTF-8; vòng đời phòng chờ & phân quyền Host. | **3/3 PASS** |
| **Suite D** *(WS + STOMP 1.2)* | 3 | Từ chối STOMP `CONNECT` thiếu JWT (`1008`), đồng bộ 2 client thật (`roll/buy/end-turn`), chặn nghe trộm `/errors`, đồng bộ timeout/Bot. | **3/3 PASS** |
| **Suite E** *(Nâng cao & Timeline)* | 11 | Thưởng `GO` trực tiếp, `declareBankruptcy(null)` reset tài sản, tự bảo lãnh ở tù lượt 3, `STOMP /upgrade-property`, `POST /leave` tách phòng không đầu hàng, `/surrender`, heartbeat STOMP, Bot tức thì, `Timeline` đơn điệu, auto `RENT_SHIELD`. | **11/11 PASS** |
| **Suite F** *(Debt, Upgrades & Deadlock)* | 11 | Chu trình nợ `DEBT_PENDING` ➔ `/sell-property` ➔ `DEBT_SETTLED`, tự phá sản khi mất khả năng thanh toán, nâng 3 nhà & `HOTEL_REQUIRES_REVISIT`, vật phẩm `PRE_ROLL`, hoàn tiền 2 nhà khi bán, nhịp Bot `botStepDelayMs`, kiểm thử **Zero ABBA Deadlock**. | **11/11 PASS** |
| **Suite G** *(Buyout, Tax/Jackpot & 4 Win)* | 5 | `FORTUNE_SWAP` trước tung & `DYNAMITE`, nâng cấp nhà ga khi quay lại (tối đa 3 cấp), `Buyout` 200% đất+nhà, thuê đa nhân tố, thuế động đổ về `#30 JackpotTile`, và cả **4 điều kiện thắng mới**. | **5/5 PASS** |
| **Suite H** *(Ghost, OrderRoll, Session & AFK)* | 6 | Toàn bộ vòng đời **Ghost Mode** (ám `-50%`/`NO_UPGRADE`, `grudge`, bẻ xúc xắc $\pm 1$, hồi sinh), **Order Roll** (`+10` đôi, tie-breaker, phạt `-10`), thứ tự log chuẩn, giới hạn 1 phòng (`422`), **Single-Session** (`428`, `/takeover`, `/logout`), và **AFK 10 lượt** (`AFK_SURRENDER`). | **6/6 PASS** |
| **Suite I** *(Password, Settings, Endless & DB)* | 5 | Mật khẩu phòng (`422 INVALID_ROOM_PASSWORD`), Host cập nhật `RoomSettings`, tôn trọng bật/tắt điều kiện thắng, **Endless Vote-to-End** (cooldown 3 vòng, pass/fail), và kiểm tra biên dịch/schema `MatchHistoryDAO` & `schema.sql`. | **5/5 PASS** |

Trích xuất kết quả chạy thực tế `java "-Dfile.encoding=UTF-8" -cp "Monopoly\bin;Monopoly\lib\*" test.FullSystemTestRunner` (**đã xác minh ổn định qua 3 lần chạy liên tiếp đều đạt 54/54 PASS, 0 FAIL**, đồng thời `npm run build` trong `Monopoly\src\client` biên dịch thành công 2.235 module bằng `vite v8.3.8` trong 214ms):

```text
==================================================================
  MONOPOLY FULL SYSTEM TEST RUNNER (PURE JDK - SUITES A..I)
==================================================================
  Suite A    : 8 passed, 0 failed (total 8)
  Suite B    : 2 passed, 0 failed (total 2)
  Suite C    : 3 passed, 0 failed (total 3)
  Suite D    : 3 passed, 0 failed (total 3)
  Suite E    : 11 passed, 0 failed (total 11)
  Suite F    : 11 passed, 0 failed (total 11)
  Suite G    : 5 passed, 0 failed (total 5)
  Suite H    : 6 passed, 0 failed (total 6)
  Suite I    : 5 passed, 0 failed (total 5)
  TOTAL      : 54 passed, 0 failed (total 54)
==================================================================
```

#### Kết quả Kiểm chứng Vận hành Thực tế (Local Server & Production Server)

| Môi trường kiểm chứng | Đầu mối & Kịch bản kiểm tra | Kết quả thực tế quan sát được |
| :--- | :--- | :--- |
| **Local Server E2E** (`127.0.0.1:18088 --mode=dev`, `database: MEMORY`) | Chu trình đầy đủ Auth & Game: `/health`, `register` (2 tài khoản, `ratingPoints: 1000`), `login`, `/auth/me`, `/takeover` (xoay vòng JWT), `/matches/history`, `/logout` & đăng nhập lại; tạo phòng có mật khẩu + Bot (`201 ROOM_CREATED`), `/join` sai mật khẩu (`422 INVALID_ROOM_PASSWORD`) & đúng mật khẩu (`200`), `/start`, `GET /rooms/{roomId}` (`phase: ORDER_ROLLING`, 40 ô), `/surrender` (`200 PLAYER_SURRENDERED`). | Toàn bộ các bước hoàn tất với mã trạng thái và payload JSON `GameMessage` chính xác; máy chủ đóng sạch cổng sau kiểm thử. |
| **Production Server** (`monopoly.skylab.id.vn`, `monopoly-api.skylab.id.vn`, `monopoly-origin.skylab.id.vn`) | 1. Giao diện `GET https://monopoly.skylab.id.vn`<br>2. Edge Health `GET https://monopoly-api.skylab.id.vn/health`<br>3. Chặn truy cập trực tiếp Origin `GET https://monopoly-origin.skylab.id.vn/health`<br>4. Edge Firewall & WAF: `/wp-admin`, `/.env`, `User-Agent: sqlmap/1.7`, `/nonexistent-edge-test`, `DELETE /api/v1/rooms`, `/api/v1/auth/me` & `/api/v1/rooms` thiếu JWT, `Content-Type: text/plain`, `POST /api/v1/auth/login` sai tài khoản. | 1. `200 OK` (`MONOPOLY PARTY - Tabletop Edition`)<br>2. `200 OK` (`firewall: ACTIVE`, `originStatus: UP`)<br>3. `403 FORBIDDEN_ORIGIN` (`X-Monopoly-Origin: 1`)<br>4. Cloudflare WAF chặn `403` các đường dẫn/UA tấn công; Worker Firewall trả JSON chuẩn `404 ROUTE_NOT_FOUND`, `405 METHOD_NOT_ALLOWED`, `401 UNAUTHORIZED`, `415 UNSUPPORTED_MEDIA_TYPE`, và `401 INVALID_CREDENTIALS` (`X-Edge-Protected-By: Cloudflare-Worker-Firewall`). |

### 5.3. Quy trình Làm việc Nhóm & Kiểm soát Chất lượng Mã nguồn

Nhóm áp dụng quy trình **GitHub Fork – Feature Branch – Pull Request (PR)** được chuẩn hóa trong `workflow.md`. Mọi PR (từ `PR-1` đến `PR-4`) đều được review chéo, phát hiện lỗi biên dịch/logic sớm (như lỗi kiểu `Dice` trong `UtilityProperty` tại `PR-1`, thiếu package trong `TurnPhase` tại `PR-2`) và chạy lại toàn bộ 54 kịch bản kiểm thử tự động trước khi hợp nhất vào `main`.

---

## CHƯƠNG 6: HƯỚNG DẪN CÀI ĐẶT, KẾT LUẬN & HƯỚNG PHÁT TRIỂN

### 6.1. Hướng dẫn Biên dịch, Khởi chạy & Kiểm thử

- **Yêu cầu**: JDK 21+ (hỗ trợ Virtual Threads), Node.js 18+ & npm, MySQL 8.0+ / MariaDB 10.11+ (tùy chọn; chế độ `--mode=dev` tự dùng RAM nếu không cấu hình DB).
- **Bước 1 — Biên dịch & Chạy 54 kịch bản kiểm thử**:
  ```powershell
  $srcFiles = Get-ChildItem -Path "Monopoly\src","Monopoly\test" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
  javac -encoding UTF-8 -cp "Monopoly\lib\*" -d Monopoly\bin $srcFiles
  java "-Dfile.encoding=UTF-8" -cp "Monopoly\bin;Monopoly\lib\*" test.FullSystemTestRunner
  ```
- **Bước 2 — Khởi động Máy chủ Backend (Development)**:
  ```powershell
  java "-Dfile.encoding=UTF-8" -cp "Monopoly\bin;Monopoly\lib\*" Main --port=8080 --mode=dev
  ```
- **Bước 3 — Khởi động Giao diện React Frontend**:
  ```powershell
  cd Monopoly\src\client
  npm install
  npm run dev
  ```

### 6.2. Đánh giá Kết quả Đạt được & Giới hạn Hiện tại

- **Ưu điểm nổi bật**:
  1. **Kiến trúc OOP thuần khiết & mở rộng cao**: Tầng `model` và `engine` thể hiện trọn vẹn 4 trụ cột OOP, SOLID và 9 Design Patterns, tách biệt hoàn toàn khỏi giao thức mạng và CSDL.
  2. **Zero-Framework Pure-JDK Backend**: Tự cài đặt thành công HTTP/1.1, JSON Parser, WebSocket RFC 6455, STOMP 1.2, JWT HS256 và bộ kiểm thử 54 kịch bản.
  3. **An toàn đồng thời & Chống gian lận triệt để**: Virtual Threads, khóa thống nhất theo từng phòng (`synchronized (room)`), không deadlock ABBA, Single-Session Guard và Cloudflare Edge Firewall.
  4. **Chiều sâu nghiệp vụ phong phú**: Đầy đủ luật Cờ Tỷ Phú nâng cao (thuế động, Quỹ Độc Đắc, mua đứt, thanh lý nợ, 4 điều kiện thắng, Ghost Mode, Party Items/Events, ELO, Replay).
- **Giới hạn hiện tại**:
  1. Chưa hỗ trợ giao dịch/đấu giá tài sản trực tiếp (*Player-to-Player Trade & Auction*) giữa các người chơi trong ván.
  2. Trạng thái các ván đang diễn ra (`GameRoom`) lưu trên RAM nên nếu máy chủ vật lý khởi động lại đột ngột, các phòng đang `PLAYING` chưa tự khôi phục.
  3. Lớp điều phối `GameEngine.java` hiện tập trung khối lượng lớn mã nguồn (**4.136 dòng**), có thể tiếp tục tách nhỏ thành các *Command Handler* chuyên biệt theo từng pha lượt để giảm độ phức tạp đơn tệp.
  4. Lớp `GoToJailTile` vẫn được giữ lại trong cây kế thừa `model.tile` để bảo toàn tính đầy đủ của mô hình OOP, trong khi ô góc `#30` trên bàn cờ thực tế được cấu hình sử dụng `JackpotTile`.
  5. Phía Frontend lưu JWT trong `localStorage` nhằm duy trì trải nghiệm khôi phục phiên khi tải lại trang (F5), dẫn tới đánh đổi nhất định về bề mặt rủi ro XSS so với cơ chế `HttpOnly Cookie`.

### 6.3. Kết luận & Hướng phát triển Tương lai

Đề tài **Monopoly Party Online** đã hoàn thành xuất sắc mục tiêu học thuật của học phần Lập trình Hướng đối tượng và các tiêu chí kỹ thuật của một hệ thống Webgame thời gian thực an toàn, ổn định. Nhờ nền tảng kiến trúc tuân thủ *Open/Closed Principle*, hệ thống dễ dàng mở rộng trong tương lai với: (1) Cơ chế *Trade & Auction* song phương, (2) Tách nhỏ `GameEngine` thành các handler theo pha và mở rộng nhiều lớp `BotStrategy` theo độ khó (`AggressiveBotStrategy`, `CollectorBotStrategy`), và (3) Lưu trữ *Event Sourcing / Redis Snapshot* kết hợp cơ chế `HttpOnly Cookie` nâng cao bảo mật phiên.

---

## TÀI LIỆU THAM KHẢO

1. IETF, **RFC 6455: The WebSocket Protocol**, IETF Standards Track, 2011.
2. STOMP Project, **STOMP Protocol Specification, Version 1.2**, 2012.
3. IETF, **RFC 7519: JSON Web Token (JWT)**, IETF Standards Track, 2015.
4. IETF, **RFC 8018: PKCS #5: Password-Based Cryptography Specification Version 2.1 (PBKDF2)** & NIST **SP 800-132**, 2017.
5. Oracle Corporation, **Java Platform, Standard Edition 21 API Specification & Virtual Threads (JEP 444)**, 2023.
6. Erich Gamma, Richard Helm, Ralph Johnson, John Vlissides, **Design Patterns: Elements of Reusable Object-Oriented Software**, Addison-Wesley, 1994.
7. Robert C. Martin, **Clean Architecture: A Craftsman's Guide to Software Structure and Design**, Prentice Hall, 2017.
8. Meta Platforms, **React 19 Documentation** & **Vite Build Tool Documentation**, 2024–2025.
9. Oracle Corporation, **MySQL 8.0 Reference Manual (InnoDB Locking Reads & Transactions)**, 2024.

---

## PHỤ LỤC

### Phụ lục A: Bảng đặc tả Use Case chính

| Mã UC | Tên Use Case | Tác nhân | Tiền điều kiện | Luồng chính & Kết quả |
| :---: | :--- | :--- | :--- | :--- |
| **UC-01** | Đăng ký & Đăng nhập Single-Session | Người chơi | Chưa có phiên hoặc tài khoản hợp lệ | Đăng ký băm PBKDF2-HMAC-SHA256 (`201`); đăng nhập kiểm tra `SessionManager`, trả `428 SESSION_CONFLICT` nếu trùng phiên hoặc cấp JWT HS256 kèm `sessionId` duy nhất (`200`). |
| **UC-02** | Tạo, Tìm & Tham gia Phòng | Người chơi, Host | Đã xác thực JWT, chưa ở phòng hoạt động khác | Host tạo phòng 2–4 người (tùy chọn mật khẩu & Bot), tùy biến `RoomSettings`; người chơi khác nhập mật khẩu (nếu có) để vào phòng `WAITING`. |
| **UC-03** | Tung phân thứ tự & Bắt đầu ván | Host, Người chơi | Đủ $\ge 2$ người trong phòng | Host gọi `/start`; pha `ORDER_ROLLING` mở 30s xếp thứ tự lượt (cộng `+10` nếu tung đôi, tự tung 3 lần phạt `-10` nếu hết giờ). |
| **UC-04** | Gieo xúc xắc, Đa hình ô cờ & Tài sản | Người chơi, Bot AI | Đang ở pha `AWAITING_ROLL` / `AWAITING_DECISION` | Gửi lệnh STOMP `roll-dice`; `GameEngine` tính xúc xắc, xử lý Ghost Interrupt (6s nếu có Bóng ma), gọi đa hình `Tile.onLand`, xử lý mua/nâng cấp/mua đứt tài sản hoặc nộp thuế/nhận Jackpot. |
| **UC-05** | Thanh lý Nợ & Chế độ Bóng ma | Người chơi, Ghost | Phát sinh `pendingDebt` hoặc phá sản khi còn $\ge 2$ người sống | Bán tài sản hoàn 50% qua `/sell-property` để trả nợ; nếu vỡ nợ khi ván còn $\ge 2$ người sống, chuyển sang `GHOST`, tích Oán hận, gieo lời nguyền & bẻ xúc xắc $\pm 1$. |
| **UC-06** | Dùng Vật phẩm & Sự kiện Party | Người chơi | Có `Item` hợp lệ theo `ItemTriggerPhase` | Kích hoạt 1 trong 6 vật phẩm chiến thuật (`MAGIC_DICE`, `RENT_SHIELD`, `HOSTILE_TAKEOVER`, `DYNAMITE`, `ARREST_WARRANT`, `FORTUNE_SWAP`) và chịu tác động 6 sự kiện bàn cờ. |
| **UC-07** | Kết thúc ván, ELO & Xem lại | Hệ thống, Người chơi | Đạt 1 trong các điều kiện thắng hoặc Endless Vote đạt | Cập nhật ELO transaction `FOR UPDATE`, lưu bảng `matches` / `match_participants` / `match_history`, hiển thị bảng vinh danh và hỗ trợ xem lại tại `/replay`. |

### Phụ lục B: Yêu cầu phi chức năng (Non-Functional Requirements)

| Nhóm yêu cầu | Chỉ tiêu thiết kế | Cơ chế đáp ứng trong hệ thống |
| :--- | :--- | :--- |
| **Hiệu năng & Đồng thời** | Phục vụ nhiều phòng đấu song song với độ trễ phản hồi thấp | Mỗi kết nối TCP dùng **Java Virtual Thread**; khóa đồng bộ cô lập theo từng `GameRoom` (`synchronized (room)`); trạng thái ván lưu RAM. |
| **Tính toàn vẹn & Chống gian lận** | Không tin cậy dữ liệu tính toán từ client; chống gửi trùng | Kiến trúc **Authoritative Server** (`SecureRandom` trên server); Idempotency cache `MAX_ACTIONS = 1000` theo `actionId`; không có `setMoney()`. |
| **Bảo mật & Chống tấn công** | Chống truy cập thẳng Origin, Brute-force, Timing Attack, XSS/DoS | **Cloudflare Worker Edge Firewall** (`X-Origin-Verify`, WAF, Payload $\le 100\text{KB}$, JWT pre-validation); băm PBKDF2 65.536 vòng; `MessageDigest.isEqual`; giới hạn độ sâu JSON `MAX_DEPTH = 256`. |
| **Độ tin cậy & Khả năng phục hồi** | Chống kẹt lượt khi mất kết nối/AFK; chống Deadlock | Bộ đếm giờ `TurnTimerService` 30s/6s chuyển quyền `BotController`; tự đầu hàng sau 10 lượt AFK; khóa theo thứ tự tránh ABBA Deadlock; hỗ trợ F5 khôi phục qua `/rooms/active`. |
| **Khả năng bảo trì & Mở rộng** | Dễ thêm ô cờ, vật phẩm, sự kiện, chiến lược Bot | Phân tách miền OOP thuần theo 4 cây kế thừa (`Tile`, `Card`, `Item`, `GameEvent`), giao diện `BotStrategy`, và bộ kiểm thử hồi quy tự động 54 kịch bản. |

### Phụ lục C: Từ điển dữ liệu 4 bảng MySQL (`Monopoly/src/server/database/schema.sql`)

#### 1. Bảng `users` (Tài khoản & Chỉ số Xếp hạng)

| Cột | Kiểu dữ liệu | Ràng buộc | Mô tả |
| :--- | :--- | :--- | :--- |
| `id` | `INT` | `AUTO_INCREMENT PRIMARY KEY` | Khóa chính người chơi. |
| `username` | `VARCHAR(50)` | `NOT NULL UNIQUE` | Tên đăng nhập duy nhất. |
| `display_name` | `VARCHAR(100)` | `NULL` | Tên hiển thị hỗ trợ tiếng Việt UTF-8. |
| `password_hash` | `VARCHAR(128)` | `NOT NULL` | Chuỗi băm mật khẩu (`$pbkdf2$65536$...` hoặc legacy `$2a$10$`). |
| `elo` | `INT` | `NOT NULL DEFAULT 1000`, `INDEX idx_elo (elo DESC)` | Điểm xếp hạng ELO hiện tại (sàn 100). |
| `wins`, `losses`, `games_played` | `INT` | `NOT NULL DEFAULT 0` | Thống kê số trận thắng, thua và tổng số trận đã đấu. |
| `created_at`, `updated_at` | `TIMESTAMP` | `DEFAULT CURRENT_TIMESTAMP` | Thời điểm tạo và cập nhật gần nhất. |

#### 2. Bảng `match_history` (Lịch sử Biến động ELO Đối kháng)

| Cột | Kiểu dữ liệu | Ràng buộc | Mô tả |
| :--- | :--- | :--- | :--- |
| `id` | `INT` | `AUTO_INCREMENT PRIMARY KEY` | Khóa chính bản ghi biến động ELO. |
| `winner_id` | `INT` | `NOT NULL`, `FOREIGN KEY -> users(id) ON DELETE CASCADE` | Mã người thắng. |
| `loser_id` | `INT` | `NOT NULL`, `FOREIGN KEY -> users(id) ON DELETE CASCADE` | Mã người thua. |
| `winner_elo_before`, `winner_elo_after` | `INT` | `NOT NULL` | Điểm ELO trước và sau trận của người thắng. |
| `loser_elo_before`, `loser_elo_after` | `INT` | `NOT NULL` | Điểm ELO trước và sau trận của người thua. |
| `played_at` | `TIMESTAMP` | `DEFAULT CURRENT_TIMESTAMP` | Thời điểm ghi nhận kết quả. |

#### 3. Bảng `matches` (Thông tin Tổng quan Trận đấu)

| Cột | Kiểu dữ liệu | Ràng buộc | Mô tả |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | `AUTO_INCREMENT PRIMARY KEY` | Khóa chính trận đấu. |
| `room_id` | `VARCHAR(64)` | `NOT NULL`, `INDEX idx_matches_room_id` | Định danh phòng đấu. |
| `room_name` | `VARCHAR(100)` | `NOT NULL` | Tên phòng hiển thị. |
| `host_user_id` | `INT` | `NULL` | Mã người dùng chủ phòng. |
| `max_players`, `bot_count` | `TINYINT` | `NOT NULL` (`bot_count DEFAULT 0`) | Số người tối đa và số lượng Bot trong phòng. |
| `endless_mode`, `has_password` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` | Cờ bật chế độ Endless và cờ phòng có mật khẩu. |
| `win_conditions_json` | `TEXT` | `NULL` | Chuỗi JSON danh sách điều kiện thắng đã cấu hình. |
| `total_turns`, `total_rounds` | `INT` | `NOT NULL DEFAULT 0` | Tổng số lượt và số vòng hoàn thành. |
| `winner_user_id` | `INT` | `NULL`, `INDEX idx_matches_winner_user_id` | Mã người dùng thắng cuộc (`NULL` nếu Bot thắng). |
| `winner_name`, `win_reason`, `win_reason_label` | `VARCHAR(100/64/150)` | `NULL` | Tên người thắng, mã và nhãn lý do kết thúc trận. |
| `started_at`, `finished_at` | `TIMESTAMP` | `NULL` / `DEFAULT CURRENT_TIMESTAMP`, `INDEX idx_matches_finished_at` | Thời điểm bắt đầu và kết thúc trận. |

#### 4. Bảng `match_participants` (Chi tiết Người tham gia Từng trận)

| Cột | Kiểu dữ liệu | Ràng buộc | Mô tả |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | `AUTO_INCREMENT PRIMARY KEY` | Khóa chính bản ghi người tham gia. |
| `match_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY -> matches(id) ON DELETE CASCADE`, `INDEX idx_participants_match_id` | Liên kết tới trận đấu trong bảng `matches`. |
| `user_id` | `INT` | **Cho phép `NULL`, `INDEX idx_participants_user_id` (không FK)** | Mã tài khoản người chơi (`NULL` đối với Bot AI hoặc người chơi khách). |
| `player_name` | `VARCHAR(100)` | `NOT NULL` | Tên hiển thị trong ván đấu. |
| `is_bot` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` | Đánh dấu Bot AI hay người chơi thật. |
| `final_status` | `VARCHAR(24)` | `NOT NULL` | Trạng thái cuối trận (`ACTIVE`, `GHOST`, `BANKRUPT`...). |
| `final_money`, `final_net_worth` | `INT` | `NOT NULL DEFAULT 0` | Tiền mặt và tổng tài sản ròng lúc kết thúc. |
| `properties_count` | `INT` | `NOT NULL DEFAULT 0` | Số bất động sản sở hữu cuối trận. |
| `placement` | `TINYINT` | `NOT NULL` | Thứ hạng chung cuộc trong ván. |
| `elo_before`, `elo_after` | `INT` | `NULL` | Điểm ELO trước và sau trận của người chơi thật. |
