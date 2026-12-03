# Tài liệu Tính năng Hiện tại — Monopoly Party Online

Tài liệu này mô tả đầy đủ các tính năng đã hoàn thiện và đang hoạt động trong hệ thống **Monopoly Party Online** (Pure-JDK 21+ Authoritative Server + React 19 + MySQL/MariaDB + Cloudflare Edge Firewall).

---

## 1. Lối chơi Cờ Tỷ Phú Cốt lõi & Mở rộng (Core & Extended Gameplay)
- **Bàn cờ 40 ô đa hình**:
  - Ô Bắt đầu (`GoTile` `#0`, thưởng `$200.000` khi đi qua hoặc đáp trực tiếp khi đi tiến).
  - Đất ở (`StreetProperty`, 22 ô chia theo 8 nhóm màu; xây tối đa 3 nhà ngay khi mua/ghé, nâng Khách sạn bắt buộc quay lại ô ở lượt sau — `HOTEL_REQUIRES_REVISIT`).
  - Nhà ga (`RailroadProperty`, 4 ô; nâng cấp 0..3 cấp khi chủ sở hữu quay lại ô ga).
  - Công ty Tiện ích (`UtilityProperty`, 2 ô Điện/Nước; cộng hưởng thêm với số nhà ga sở hữu).
  - Ô Thuế động (`TaxTile` `#4` Thuế Thu nhập sàn `$75.000`, `#38` Thuế Xa xỉ sàn `$50.000`): tính lũy tiến theo `NetWorth` và quy mô tài sản/công trình; toàn bộ tiền thuế nạp trực tiếp vào Quỹ Độc Đắc.
  - Ô Quỹ Độc Đắc (`JackpotTile` `#30`): nhận toàn bộ quỹ tích lũy (sàn `$100.000`) và đặt lại quỹ về mức sàn; bàn cờ chỉ giữ duy nhất 1 ô Nhà tù tại `#10` (`JailTile`). *(Lớp `GoToJailTile` vẫn có trong cây kế thừa `model.tile`, chưa đặt trên bàn cờ mặc định).*
  - Ô Thẻ Cơ hội / Khí vận (`CardTile`, 6 ô) và Bãi đỗ xe (`FreeParkingTile` `#20`).
- **Authoritative Server (`GameEngine`)**:
  - Xúc xắc (`Dice`) sinh bằng `SecureRandom` trên server.
  - Máy trạng thái 8 pha (`TurnPhase`): `ORDER_ROLLING`, `AWAITING_ROLL`, `AWAITING_GHOST_INTERRUPT`, `RESOLVING_ACTION`, `AWAITING_DECISION`, `AWAITING_DEBT_SETTLEMENT`, `TIMEOUT`, `FINISHED`.
  - **Tung xúc xắc phân thứ tự (`ORDER_ROLLING`)**: Cửa sổ 30 giây/vòng, gieo đôi `+10` điểm, hòa ưu tiên người tung sớm hơn, hết giờ tự tung 3 lần chọn cao nhất phạt `-10` điểm, tự mở vòng phụ *tie-breaker* nếu vẫn hòa.
  - **Mua đứt tài sản (`Buyout`)**: Cho phép mua đứt `StreetProperty` của đối thủ (chưa có Khách sạn, không đóng băng) với giá `2 * (price + houseCount * buildingCost)`.
  - **Thanh lý nợ (`AWAITING_DEBT_SETTLEMENT`)**: Khi thiếu tiền mặt nhưng `money + getLiquidationValue() >= debt`, người chơi chuyển sang pha bán từng tài sản (`/sell-property`, hoàn 50% giá đất + công trình) trước khi bị tuyên phá sản.
  - **Chế độ Bóng ma báo thù (`PlayerStatus.GHOST`)**: Khi phá sản mà ván còn $\ge 2$ người sống, người chơi hóa `GHOST`, gắn `nemesisId`, tích điểm Oán hận (`1..10`), chọn lời nguyền (`RENT_HALVED` hoặc `NO_UPGRADE` trong 2 lượt), có cửa sổ 6 giây (`AWAITING_GHOST_INTERRUPT`) để bẻ xúc xắc $\pm 1$ (tốn 2 Oán hận), và được hồi sinh (`GHOST_REVIVED`) với tối thiểu `$400.000` nếu kẻ thù phá sản.
  - **4 Điều kiện Chiến thắng Tùy biến & Endless Vote-to-End**: Ngoài `LAST_STANDING`, hỗ trợ `TWO_HOTEL_MONOPOLIES`, `THREE_RAILROADS`, `THREE_COLOR_MONOPOLIES`, `TURN_LIMIT_NET_WORTH` (20..500 lượt, mặc định 80); chế độ `endlessMode` hỗ trợ biểu quyết kết thúc (`/start-end-vote`, `/cast-end-vote`, cửa sổ 30s, hồi chiêu 3 vòng nếu thất bại).
  - **AFK & Timeout**: Đếm ngược 30s/lượt (`TurnTimerService`); hết giờ chuyển `TIMEOUT` để Bot đánh thay (`reclaimHumanControl` giành lại quyền tức thì); tự động đầu hàng sau 10 lượt AFK liên tiếp (`AFK_SURRENDER`).

---

## 2. Hệ thống Vật phẩm (Items & Inventory)
Mỗi người chơi sở hữu túi đồ `Inventory` (sức chứa tối đa 5 ô) với 6 vật phẩm chiến thuật:
- **Xúc xắc Thần kỳ (`MagicDiceItem` — `PRE_ROLL`)**: Chọn trước tổng số bước di chuyển từ 2 đến 12; `GameEngine` tiêu thụ `forcedDiceValue` để sinh cặp xúc xắc khớp tổng đã chọn.
- **Khiên Hộ mệnh (`RentShieldItem` — `ON_LAND`)**: Tự động kích hoạt khi dẫm vào ô đất của đối thủ (chưa thế chấp, không đóng băng), miễn 100% tiền thuê lượt đó và tiêu hao vật phẩm.
- **Cưỡng chế Thu mua (`HostileTakeoverItem` — `PRE_ROLL_OR_DECISION`)**: Trả giá đất cộng toàn bộ giá trị nhà/khách sạn/cấp ga để mua đứt 1 ô đất bất kỳ của đối thủ.
- **Thùng Thuốc nổ (`DynamiteItem` — `PRE_ROLL_OR_DECISION`)**: Phá hủy toàn bộ nhà và khách sạn trên một ô `StreetProperty` của đối thủ (`houseCount = 0`, `hasHotel = false`).
- **Lệnh Bắt Khẩn cấp (`ArrestWarrantItem` — `PRE_ROLL_OR_DECISION`)**: Đưa thẳng một đối thủ đang `ACTIVE` vào Nhà tù (ô `#10`, trạng thái `IN_JAIL`).
- **Gậy Đổi Vận (`FortuneSwapItem` — `PRE_ROLL_OR_DECISION`)**: Hoán đổi vị trí trên bàn cờ với đối thủ `ACTIVE` chỉ định (hoặc đối thủ có `NetWorth` cao nhất).

---

## 3. Hệ thống Sự kiện Đặc biệt (Party Mode Events)
`GameEventManager` được tích hợp vào `GameRoom` và cập nhật vòng đời theo từng lượt qua `onTurnStart`:
- **Thuế Nhà Giàu Siêu Cấp (`RichTaxEvent`, 0 lượt)**: Người chơi sống có nhiều tiền mặt nhất bị trừ 40% tiền mặt chia đều cho các người chơi còn lại.
- **Cơn Điên Bất Động Sản (`PropertyBoomEvent`, 3 lượt)**: Nhân 3 lần tiền thuê toàn bàn cờ (`rentMultiplier = 3`); hết hạn tự khôi phục về `1`.
- **Đảo Lộn Đất Đai (`ContinentalDriftEvent`, 0 lượt)**: Tráo đổi ngẫu nhiên quyền sở hữu 2 ô đất thuộc 2 chủ khác nhau.
- **Ngày Phát Tiền Cứu Trợ (`StimulusDayEvent`, 0 lượt)**: Ngân hàng phát `$500.000` cho mỗi người chơi còn sống.
- **Động Đất Cục Bộ (`EarthquakeEvent`, 0 lượt)**: Chọn ngẫu nhiên 1 nhóm màu có công trình; Khách sạn hạ xuống 3 nhà, ô có nhà giảm 1 căn.
- **Mưa Bão Đóng Băng (`FrozenTileEvent`, 3 lượt)**: Đóng băng 3 ô liên tiếp trong 3 lượt; người chơi đáp vào được miễn tiền thuê và tự động trượt thêm 2 bước (tối đa 5 lần liên tiếp); hết hạn tự rã băng.

---

## 4. Bot AI, Giao thức Mạng, Bảo mật & Giao diện
- **Bot AI (`engine/bot`: `BotController`, `BotStrategy`, `DefaultBotStrategy`)**: Tự động tung xúc xắc, xử lý trả nợ (`autoSettleDebt`), mua đất, buyout, nâng cấp, chọn lời nguyền Ghost và can thiệp xúc xắc (`processGhostInterruptBots`).
- **Pure-JDK Gateway (`ApiGatewayServer`, `WebSocketStompBroker`)**: Phục vụ REST API HTTP/1.1 và WebSocket RFC 6455 + STOMP 1.2 trên một cổng TCP với Java Virtual Threads, đồng bộ 14 lệnh STOMP và timeline sự kiện theo thời gian thực.
- **Phòng chờ & Bảo mật**:
  - Hỗ trợ phòng có mật khẩu (`422 INVALID_ROOM_PASSWORD`), tùy chỉnh `RoomSettings` trong phòng, giới hạn 1 phòng hoạt động (`422 ACTIVE_ROOM_LIMIT`), thoát tạm ra sảnh (`ROOM_DETACHED`) và quay lại ván đang đấu (`/api/v1/rooms/active`).
  - Mật khẩu mới băm **PBKDF2-HMAC-SHA256** (65.536 vòng, muối 16 byte; tương thích legacy `$2a$10$`), JWT HS256, **Single-Session / Single-Tab** (`428 SESSION_CONFLICT`, `/api/v1/auth/takeover`), và **Cloudflare Worker Edge Firewall** + `CloudflareOriginFilter`.
- **Cơ sở dữ liệu & Frontend**:
  - MySQL/MariaDB 4 bảng (`users`, `match_history`, `matches`, `match_participants`), tính ELO ($K = 32$, sàn 100) với Transaction `SELECT ... FOR UPDATE`, hỗ trợ In-Memory fallback ở chế độ `--mode=dev`.
  - React 19 + Vite (6 trang gồm `/replay`), bù lệch đồng hồ thời gian thực, lưu cache nhật ký trận đấu để xuất `.txt` và xem lại từng bước trên bàn cờ.
