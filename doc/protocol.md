# Giao thức v1

[A] peer chia sẻ · [B] peer điều khiển · [S] máy chủ ghép nối. A và B gọi **Java RMI (JRMP qua TLS 1.3)** trên S, độc lập với kết nối TCP/TLS trực tiếp A–B. V1 chỉ dùng IPv4 loopback hoặc mạng riêng RFC 1918, không proxy hay NAT. Cổng mặc định S `8443` (RMI, không phải HTTPS), A `9443`, được cấu hình trước khi chạy. A lắng nghe trên IP đã chọn; kết nối đăng ký với S phải đi từ chính IP đó.

## 1. Thiết lập niềm tin

- S và mỗi máy có bộ khóa riêng PKCS#12. Chứng chỉ S phải có IP bind trong SAN. Truststore riêng cài ngoài băng chứa đúng chứng chỉ S; client pin SHA-256 của chứng chỉ lá, kiểm tra thời hạn và SAN IP trước khi gửi yêu cầu registry. Stub do registry đã xác thực trả về cũng dùng RMI socket factory TLS với pin của S. Không dùng trust-all hay kết nối plaintext dự phòng.
- A lấy SHA-256 của bytes DER chứng chỉ lá sẽ phục vụ trên socket trực tiếp và đăng ký dấu vân tay qua RMI. B nhận dấu vân tay từ S đã xác thực; kết nối trực tiếp yêu cầu chứng chỉ lá của A còn hạn và khớp **đúng** dấu vân tay trước khi TLS handshake hoàn tất. Dùng `SSLContext` riêng cho đường trực tiếp; không gửi JOIN rồi mới kiểm tra.
- S chỉ cấp thông tin định tuyến theo mã; không có tài khoản hay xác thực danh tính cá nhân. B tin S trả đúng endpoint và fingerprint. A kiểm tra cả vé ghép nối ngẫu nhiên lẫn đồng ý tại máy A; không hiển thị IP như danh tính đã xác thực. Người chia sẻ chỉ đưa mã cho người mình nhận ra. Ai có mã hợp lệ có thể yêu cầu ghép nối, chưa được quyền xem hoặc điều khiển.
- Không commit khóa riêng, truststore thực tế, mật khẩu hay log các mã/vé. Quản trị viên máy demo phân phối chứng chỉ S theo kênh tin cậy. Không mở cổng ra Internet.

## 2. Ghép nối tập trung qua Java RMI

`RendezvousMain` tạo registry trong cùng tiến trình. Registry và dịch vụ được export trên **cùng IP và cổng**, dùng chung RMI socket factories. Peer gọi `LocateRegistry.getRegistry(...)` → `lookup("LanControlRendezvousV1")` → gọi method trên stub `RendezvousRemote`. Không chạy `rmiregistry` riêng. Registry chỉ tìm dịch vụ; method nghiệp vụ thực sự chạy trên S.

| Method từ xa | Tham số | Thành công |
| --- | --- | --- |
| `register(int port, byte[] fingerprint, byte[] ticket)` từ A | Cổng listener `1..65535`; fingerprint SHA-256 gồm 32 byte; ticket ngẫu nhiên gồm 16 byte | `Registration(OK, code, observedIp)`; A đối chiếu `observedIp` với IP listener trước khi hiện mã |
| `lookup(byte[] code)` từ B | Đúng 8 byte số ASCII, giữ zero đầu | `Lookup(OK, ip, port, fingerprint, ticket)` |

- A sinh ticket bằng `SecureRandom` cho từng lần Share; S sinh mã bằng `SecureRandom` và không cấp mã trùng bản ghi còn hạn. IP trả về do S quan sát từ kết nối RMI (`RemoteServer.getClientHost()`), không phải tham số client khai.
- Bản ghi `{ip, port, fingerprint, ticket, expiresAt}` giữ trong RAM và hết hạn sau 120 giây. Tối đa 128 bản ghi còn hạn. Mỗi IP nguồn: tối đa 6 đăng ký và 20 tra cứu theo các cửa sổ 60 giây riêng; tối đa 256 IP đang được theo dõi. Cấp mã và truy cập kho được đồng bộ.
- Kết quả nghiệp vụ: `OK`, `BAD_REQUEST` (trường sai hoặc nguồn ngoài phạm vi), `NOT_FOUND` (mã không tồn tại/hết hạn), `RATE_LIMIT` (lượt gọi hoặc số IP vượt giới hạn), `CAPACITY` (đầy bản ghi). Lỗi kết nối/giải tuần tự thuộc `RemoteException`, không gán thành lỗi nghiệp vụ. Không tự retry đăng ký.
- Filter tách riêng cho remote service: tham số nghiệp vụ chỉ có `int` và `byte[]`, mỗi mảng tối đa 32 byte trước giải tuần tự; nghiệp vụ kiểm tra lại kích thước đúng theo method. Registry và DGC dùng cơ chế của JDK. Socket factory giới hạn kết nối và chờ đọc bằng timeout 5 giây; không coi đó là hạn chót tuyệt đối cho toàn bộ lời gọi RMI. Dịch vụ chỉ chạy trong LAN, không bật tải lớp từ xa.
- Tra cứu không tiêu thụ mã. A chỉ nhận **một JOIN có vé đúng** trong mỗi lần Share; đóng listener ngay khi giữ slot chờ đồng ý. Kết thúc lần Share nếu từ chối, hết hạn hoặc đã kết thúc phiên; muốn kết nối lại, A mở Share mới và lấy mã/vé mới. Bản ghi cũ có thể còn tra được đến TTL nhưng không mở được phiên vì listener đã đóng hoặc vé không còn khớp. Không có API xóa hay gia hạn mã v1.

## 3. Đường trực tiếp A–B

Một socket TCP với TLS 1.3, hai hướng độc lập. Mỗi frame dùng big-endian. Header đúng 8 byte:

| Offset | Kiểu | Giá trị |
| --- | --- | --- |
| 0 | `u16` | magic `0x5253` (ASCII `RS`) |
| 2 | `u8` | version `1` |
| 3 | `u8` | type |
| 4 | `u32` | số byte payload ngay sau header |

`u8/u16/u32` là số không dấu; `i8` là số có dấu. Payload dùng số nguyên nhị phân, không dùng Java object serialization. Đọc đủ header rồi đủ payload (`readFully` hoặc tương đương); EOF giữa frame là lỗi giao thức. Kiểm tra magic, version, loại, độ dài theo loại và trạng thái **trước** cấp phát buffer payload. Trường/chiều/trạng thái sai hoặc kiểu không biết → đóng kết nối, không cố đọc lại cho đồng bộ. Close socket (có thể EOF) kết thúc phiên; v1 không bắt buộc bản tin CLOSE.

| Type | Tên | Hướng | Payload |
| --- | --- | --- | --- |
| `0x01` | `JOIN` | B → A | 16 byte ticket nguyên bản (giải mã hex từ lookup) |
| `0x02` | `JOIN_RESULT` | A → B | `u8 status`: `0=accepted`, `1=declined`, `2=consent timeout`, `3=capture unavailable` |
| `0x10` | `SCREEN` | A → B | `u32 seq`, `u16 width`, `u16 height`, rồi ảnh JPEG không rỗng; cả payload tối đa 2 MiB |
| `0x11` | `FRAME_ACK` | B → A | `u32 seq` của frame đã đưa vào khung nhìn |
| `0x20` | `POINTER_MOVE` | B → A | `u16 x`, `u16 y` |
| `0x21` | `POINTER_BUTTON` | B → A | `u16 x`, `u16 y`, `u8 button` (`1=trái`, `2=phải`), `u8 down` (`0/1`) |
| `0x22` | `WHEEL` | B → A | `u16 x`, `u16 y`, `i8 steps` trong `[-3,-1] ∪ [1,3]`; dương cuộn xuống |
| `0x23` | `KEY` | B → A | `u8 key`, `u8 down` (`0/1`) theo bảng dưới |
| `0x24` | `RELEASE_ALL` | B → A | Rỗng; nhả mọi phím/nút đang giữ bởi phiên từ xa |

Mã `KEY`: ASCII `0x41–0x5A` (`A–Z`), `0x30–0x39` (`0–9`), `0x20` (Space), `0x08` (Backspace), `0x0D` (Enter), `0x80` (Shift), `0x81/82/83/84` (Left/Up/Right/Down). Dùng bảng chuyển JavaFX `KeyCode` ↔ wire ↔ AWT `KeyEvent.VK_*`, không gửi ordinal JavaFX hoặc ký tự do IME sinh. Chỉ hỗ trợ bố cục US; không gửi Ctrl/Alt/Win hay phím ngoài bảng. B không gửi lặp sự kiện down nếu phím/nút đã xuống; A bỏ qua down lặp và up không có down tương ứng. B gửi `RELEASE_ALL` khi vùng điều khiển mất focus; lúc đó không gửi thêm chuột/phím đến khi vùng lấy lại focus. A chỉ nhả các phím/nút nó đã nhấn thay B.

### Trình tự và deadline

1. A mở listener và bắt đầu đăng ký tại S. Thời gian chờ bắt đầu từ lúc A gửi đăng ký, tối đa 120 giây. Khi hết hạn mà chưa có JOIN hợp lệ, A đóng listener, thoát về rảnh. TCP connect, TLS handshake và nhận JOIN có deadline riêng tối đa 5 giây mỗi bước, không kéo dài thời hạn chờ của A. Sau TLS, JOIN phải là frame duy nhất trước khi được duyệt. JOIN sai vé/không đúng định dạng: đóng kết nối đó, không hiện prompt, chưa tiêu thụ lần Share. A chỉ xử lý một kết nối ứng viên tại một thời điểm; đây là demo trong LAN tin cậy, không phải dịch vụ công cộng.
2. JOIN hợp lệ: A so vé với giá trị của lần Share, đóng listener, hiển thị yêu cầu với IP của B. A có 30 giây cho đồng ý. B đợi tối đa 35 giây kể từ khi gửi JOIN. A chỉ chuẩn bị capture sau khi được đồng ý; nếu không khởi tạo được thì trả `3`. Khi A gửi `JOIN_RESULT=0`, hai bên chuyển sang Active; với giá trị khác, A gửi kết quả và đóng socket. Mã ghép nối hết hạn hoặc S dừng không hủy một JOIN đã được duyệt vào bước này.
3. Active: `seq` bắt đầu `1`, A tăng đúng một mỗi ảnh và không quay vòng; nếu đã dùng hết `u32`, đóng phiên. B chỉ gửi input sau khi đã nhận và hiển thị `SCREEN` đầu tiên (đã gửi ACK tương ứng). A kiểm tra thứ tự này trước khi gọi `Robot`. Không có dữ liệu phiên qua S.
4. A theo dõi thời hạn của ACK đang chờ, tối đa 10 giây từ khi bắt đầu ghi frame. B theo dõi deadline ảnh hợp lệ đưa lên UI: tối đa 10 giây từ `JOIN_RESULT=0` hoặc ảnh đã đưa lên UI trước đó. Timeout phải đóng được socket ngay cả khi thread đang kẹt đọc/ghi (watchdog độc lập, đo thời gian monotonic). Không tính chuột/phím là ACK, không cần thêm heartbeat. Khi peer đóng, timeout, lỗi đọc/ghi, hoặc người dùng dừng, kết thúc đúng một lần. Không tự ghép lại.

### Ảnh, luồng và tọa độ

- Capture toàn màn hình chính bằng AWT `Robot`. V1 không gửi thay đổi cấu hình màn hình giữa phiên: nếu phát hiện kích thước/bounds thay đổi, dừng và yêu cầu mở phiên mới. Resize giữ tỷ lệ, không upscale, vừa trong tối đa `1280×720`; JPEG `ImageIO`, chất lượng mặc định đề xuất `0.65`. Nếu ảnh vượt giới hạn payload hoặc không encode được, kết thúc phiên với lỗi cục bộ. B dùng `ImageReader` kiểm tra JPEG và kích thước trước khi decode toàn ảnh: `1..1280`, `1..720`, phải bằng hai trường trong payload.
- A giới hạn tốc độ gửi theo `targetFps` cục bộ; mặc định v1 là **5 FPS** (ít nhất 200 ms giữa hai lần bắt đầu gửi). Sau ACK đúng `seq`, A dùng thời gian chụp/nén khung trước để bắt đầu chuẩn bị khung mới trước mốc gửi nếu còn thời gian. Nếu chuẩn bị xong sớm thì đợi tới mốc gửi; nếu xong muộn thì gửi ngay và tính mốc tiếp theo từ thời điểm gửi đó. Không gửi dồn để bù nhịp. `targetFps` không đi trên dây và không phải tốc độ đo được. B gửi `FRAME_ACK` sau khi đặt ảnh vào `ImageView`, không đợi màn hình vật lý vẽ xong. Tối đa một khung chờ ACK, không tích hàng đợi ảnh. Viewer đọc/giải mã ngoài UI thread.
- B vẽ ImageView giữ tỷ lệ. Tính tọa độ từ **hình chữ nhật ảnh thực tế** trong viewer, không từ cả cửa sổ. Bỏ qua click ở dải trống. Mỗi trục: với vị trí nằm trong ảnh, `coord = round(65535 × clamp((position − imageStart) / (imageSize − 1), 0, 1))`; nếu ảnh chỉ chiếm ≤1 đơn vị màn hình thì dùng `0`. Với nút đã nhấn và được nhả ngoài ảnh, gửi sự kiện nhả tại tọa độ hợp lệ cuối cùng để tránh kẹt nút. Giới hạn move thông thường tối đa 30 sự kiện/giây, gộp move liên tiếp; không đổi thứ tự press/release hay gộp chúng qua nhau.
- A dùng bounds màn hình chính trong **hệ tọa độ AWT của `Robot`**, không dùng kích thước JPEG để click. Mỗi trục: `desktop = origin + round(coord × (size − 1) / 65535)`. Với button hoặc wheel, di chuyển tới tọa độ của chính bản tin trước khi thực hiện. Kiểm thử DPI Windows và viewer resize trên máy thật, không suy ra chỉ từ kích thước JPEG.
- Một writer cho socket mỗi bên; mọi frame được ghi nguyên vẹn. Ở B, các frame ACK và input đi qua cùng writer. Hàng đợi outbound giới hạn 64 frame nhỏ, có thể thay move đuôi bằng move mới; nếu không thể nhận một sự kiện không được bỏ, kết thúc phiên thay vì bỏ sự kiện nhả phím/nút. Không ghi mạng trên UI thread. Ở A, luồng đọc input và luồng capture/ghi độc lập; không giữ lock phiên trong khi đọc/ghi mạng.
- Dừng cục bộ ở A thu hồi quyền ngay tại A trước khi đóng socket: kiểm tra Active và thực hiện mỗi thao tác `Robot` dưới cùng cổng đồng bộ ngắn với việc đổi trạng thái. Không nhận lệnh mới sau khi đã thu hồi; thao tác đã được hệ điều hành tiếp nhận trước đó không thể hoàn tác. Dùng chung một đường teardown để đóng socket, ngừng capture và nhả trạng thái input do phiên giữ, kể cả khi mất kết nối lúc đang giữ chuột/phím.
