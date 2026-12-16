# Tiến trình triển khai

Mỗi phần có một cổng kiểm thử riêng. Ghi `PASS` vào lịch sử chỉ sau khi chạy kiểm thử và thấy kết quả đạt; ghi rõ những gì chưa được kiểm chứng. `PASS` một phần không có nghĩa là app đã chạy end-to-end.

## Các phần

| Phần | Trạng thái | Cổng kiểm thử |
| --- | --- | --- |
| 1. Maven/JDK và codec bản tin trực tiếp | **PASS** | Maven biên dịch Java 21; kiểm thử ranh giới frame, hướng, trạng thái và trường payload |
| 2. Máy chủ ghép nối Java RMI/TLS | **PASS trên loopback** | Registry và service cùng cổng; gọi đăng ký/tra cứu RMI, TTL, rate limit, pin chứng chỉ và kiểm tra tham số |
| 3. Phiên TCP/TLS trực tiếp giữa hai peer | **PASS trên loopback** | Pin chứng chỉ, vé JOIN, chấp thuận tại A, mất kết nối và timeout, ảnh/input dạng bản tin vẫn đi trực tiếp sau khi dừng RMI |
| 4. JavaFX, capture và điều khiển | **PASS trên một máy Windows** | Hai cửa sổ JavaFX ghép nối qua RMI, phát JPEG từ `Robot` sau chấp thuận, đổi kích thước và dừng phiên; kiểm thử ánh xạ và nhả input riêng |
| 5. Nghiệm thu trên LAN | **PASS luồng chính trên ba máy vật lý; chưa nghiệm thu đầy đủ** | B điều khiển A qua LAN; dừng S không ngắt phiên nhưng không cấp mã mới. Các mục chưa chạy ghi trong [phiếu nghiệm thu](acceptance.md). |

## Lịch sử

### Phần 1 — PASS

- Tạo Maven project nhắm JDK 21. `FrameCodec` đọc và ghi 9 loại bản tin nhị phân v1; kiểm tra header, hướng, độ dài và trạng thái được phiên truyền vào trước khi đọc payload. Kiểm tra các trường vô hướng theo hợp đồng. Phiên thực tế, kiểm tra JPEG và thứ tự ACK thuộc các phần sau.
- Kiểm chứng trên Windows với JDK 21.0.9 và Maven 3.9.11: `mvn -B -ntp -Dtest=FrameCodecTest test` chạy **19 ca, 0 lỗi, 0 thất bại, 0 bỏ qua**. Bao phủ hai frame liền nhau với đọc phân mảnh, wire bytes, EOF sạch so với frame cụt, độ dài không hợp lệ, frame sai hướng/trạng thái và payload sai miền giá trị.
- Maven chưa có trong `PATH` của máy; lượt kiểm chứng gọi `mvn.cmd` từ bản Maven tải tạm ngoài repo và đã đối chiếu SHA-512. Không cài toàn hệ thống.
- Chưa kiểm chứng HTTPS, kết nối hai máy, quyền `Robot`, UI hoặc FPS thực tế. Phần kế tiếp: rendezvous HTTPS, chưa ghép UI hay truyền ảnh.

### Phần 2 ban đầu — HTTPS PASS trên loopback (đã được thay thế)

- Đã có `RendezvousMain` để chạy máy chủ, `RendezvousClient` cho hai peer, cùng kho mã RAM có TTL và giới hạn theo IP. Registration trả địa chỉ nguồn S quan sát; client kiểm tra nó trùng địa chỉ listener trước khi trả mã cho ứng dụng. Không dùng header khai IP thay thế.
- `mvn -B -ntp -Dtest=PairingDirectoryTest,RendezvousHttpsTest test`: **11 ca đạt, 0 lỗi, 0 thất bại, 0 bỏ qua**. Kiểm tra mã có zero đầu và trùng mã, TTL đúng biên, cửa sổ rate limit/sức chứa, chứng chỉ hoặc hostname sai, body quá lớn/sai định dạng và kết nối gửi body không hoàn tất.
- Smoke test tiến trình `RendezvousMain` qua TLS 1.3: đăng ký nhận `201`, tra cứu nhận `200` với đúng endpoint, fingerprint và vé. Chứng chỉ thử tạo tạm ngoài repo. Lệnh chuẩn bị chứng chỉ và chạy server nằm trong [hướng dẫn triển khai](implementation.md#chạy-máy-chủ-ghép-nối-trên-windows-powershell).
- Chưa kiểm thử qua hai máy trong LAN. Chuẩn bị phần 3: chỉ dùng kết quả HTTPS để mở phiên trực tiếp, pin chứng chỉ peer, kiểm tra vé JOIN và xin đồng ý tại máy chia sẻ.

### Cập nhật tiêu chí học phần — Phần 2 RMI PASS trên loopback

- Thay HTTPS bằng **Java RMI/JRMP qua TLS 1.3** cho ghép nối. Registry tìm stub `LanControlRendezvousV1`; hai method từ xa `register` và `lookup` chạy trên tiến trình ghép nối. Dùng cùng một cổng cho registry và service. Không giữ đường HTTP song song. Codec khung trực tiếp và phạm vi JavaFX/FPS không đổi.
- `mvn -B -ntp -Dtest=FrameCodecTest,PairingDirectoryTest,RendezvousRmiTest clean test`: **28 ca đạt, 0 lỗi, 0 thất bại, 0 bỏ qua** (19 codec, 4 kho mã, 5 RMI). Kiểm thử gọi RMI từ tiến trình khác qua đúng một cổng; từ chối chứng chỉ không khớp, IP SAN sai và mảng vượt kích thước; kiểm tra TTL và rate limit.
- Chưa chạy qua hai máy LAN. Phần 3 dùng `RendezvousClient` đã chuyển sang RMI để lấy endpoint, fingerprint và vé, sau đó mở đường TCP/TLS trực tiếp. Không gửi ảnh hoặc phím qua RMI.

### Phần 3 — PASS trên loopback

- Máy chia sẻ mở listener `ShareOffer`, công bố endpoint và vé qua RMI. Máy điều khiển tra cứu, dùng fingerprint để xác thực TLS 1.3 trước khi gửi JOIN. Vé sai không mở prompt hoặc tiêu thụ offer; vé đúng khóa listener để chỉ chờ duyệt một phiên. Capture chỉ được chuẩn bị sau khi bên chia sẻ đồng ý.
- `DirectSession` trao đổi khung trực tiếp, kiểm tra thứ tự `SCREEN`/`FRAME_ACK`, chặn input trước ACK đầu tiên và đóng TCP khi hết deadline, kể cả khi đọc hoặc ghi đang bị chặn.
- `mvn -B -ntp -Dtest=DirectSessionTest,RendezvousRmiTest,FrameCodecTest test`: **33 ca đạt, 0 lỗi, 0 thất bại, 0 bỏ qua** (9 phiên trực tiếp, 5 RMI, 19 codec). Test tắt tiến trình RMI và xác nhận tra cứu mới thất bại trong khi hai peer vẫn gửi/nhận được JPEG thử nghiệm, ACK và bản tin phím.
- Chưa có JavaFX hay `Robot` trong phiên. Các ca kiểm tra JPEG/input dùng dữ liệu thử nghiệm, không chụp hay điều khiển desktop. Chưa kiểm thử hai máy Windows/LAN hoặc đo 5 FPS thực. Phần 4 nối UI, capture, hiển thị và áp dụng chuột/phím lên các điểm tích hợp này.

### Phần 4 — PASS trên một máy Windows

- Hai vai dùng cùng ứng dụng JavaFX. Máy chia sẻ hiển thị mã, chờ chấp thuận rồi chụp màn hình chính bằng `Robot`. Máy điều khiển xem JPEG, gửi ACK sau khi đặt ảnh lên JavaFX và nhận chuột/phím trong vùng ảnh có focus. Bên chia sẻ nhả các phím/nút mà phiên đang giữ trước khi dừng. Mặc định giới hạn gửi 5 FPS; `--target-fps` đổi giới hạn cấu hình, không đổi giao thức.
- `mvn -B -ntp -Dlancontrol.fxSmoke=true -Dtest=DesktopPipelineTest,ViewerInputTest,DirectSessionTest,FrameCodecTest test` với hai mật khẩu fixture: **36 ca đạt, 0 lỗi, 0 thất bại, 0 bỏ qua** (3 desktop/JPEG, 4 input, 10 phiên trực tiếp và JavaFX, 19 codec). Smoke mở hai cửa sổ thật trên một desktop Windows, ghép nối qua tiến trình RMI riêng, xác nhận chưa có ảnh trước khi duyệt, hiển thị ảnh `Robot` sau khi duyệt, đổi kích thước viewer mà ảnh vẫn tiếp tục và xác nhận nút dừng kết thúc phiên. Đã xem ảnh chụp giao diện JavaFX.
- Thao tác chuột/phím và nhả input được kiểm bằng recorder, chưa gõ/click vào Notepad thật giữa hai máy. Chưa kiểm tra firewall LAN, đổi vai trên hai máy, DPI thực tế từng máy hoặc đo FPS. Các mục này thuộc [nghiệm thu hai máy](implementation.md#kịch-bản-trình-bày).

### Phần 5 — Loopback PASS, chưa xác nhận LAN

- Thanh viewer hiển thị FPS từ số ảnh đã đặt lên `ImageView` và kích thước JPEG trung bình trong cửa sổ khoảng 2 giây. Đây không phải tốc độ làm tươi màn hình hay tốc độ bắt buộc đạt. Không đổi giới hạn gửi mặc định 5 FPS.
- `mvn -B -ntp -Dlancontrol.fxSmoke=true -Dtest=FrameStatsTest,ViewerInputTest,DesktopPipelineTest,DirectSessionTest test` với hai mật khẩu fixture: **18 ca đạt, 0 lỗi, 0 thất bại, 0 bỏ qua**. Smoke hai cửa sổ đổi được vai; dừng tiến trình RMI làm tra cứu mới thất bại nhưng ảnh trong phiên đang mở vẫn cập nhật. Đã xem ảnh chụp thanh viewer có số đo.
- Hai mẫu dưới đây đo ở cùng một desktop Windows qua loopback: Intel Core i5-10300H, RAM 15,8 GiB, màn hình chính 1920×1080, DPI hệ thống báo 96, JDK 21. Giới hạn gửi 5 FPS; nội dung chụp là các cửa sổ thử, không phải tải chuẩn hóa.

| Phiên loopback | FPS hiển thị | JPEG trung bình |
| --- | ---: | ---: |
| A chia sẻ → B xem | 3,9 | 92,9 KiB/ảnh |
| B chia sẻ → A xem; phiên tiếp tục khi tắt RMI | 3,8 | 94,6 KiB/ảnh |

- Môi trường công cụ chỉ có một máy Windows và không có host thứ hai được cấu hình. Chưa thử firewall LAN, click/gõ thật vào Notepad giữa hai máy, mất kết nối đang giữ phím giữa hai máy hay đo FPS LAN. Các bước đó vẫn **chưa chạy** và không tính là PASS hai máy.

### Phần 5 — Bổ sung kiểm thử thủ công host–VM

- Bố trí: host Windows dùng Wi-Fi LAN `192.168.100.46`, chạy S và peer điều khiển; VM Windows 10 dùng VMware Bridged (`VMnet0` → card `Wi-Fi 2` của host), IP `192.168.100.117`, chia sẻ màn hình. Hai bên cùng mạng `/24`, gateway `192.168.100.1`; không sử dụng VMnet8/NAT hay VMnet1/Host-only.
- Người dùng xác nhận Maven build thành công, RMI/TLS lắng nghe `192.168.100.46:8443`; kiểm tra thủ công hai đường TCP `8443` và `9443` đều trả `True` trong bố trí thử. VM tạo mã, host kết nối, người dùng gõ được vào Notepad trong VM.
- Người dùng xác nhận sau khi dừng **riêng RMI**, phiên hiện tại vẫn gõ được nhưng không ghép nối mới được. Đây là kiểm chứng thủ công về việc tách ghép nối khỏi phiên trực tiếp trong bố trí host–VM, không phải kết quả từ máy vật lý tách biệt.
- Chưa có máy vật lý khác để lặp lại toàn bộ kịch bản. Chưa xác nhận đổi vai, nhả phím lúc mất mạng hay FPS trên LAN hai máy; số FPS ở mục trước là loopback, không dùng làm số đo host–VM hoặc LAN. Các bước cài đặt và lỗi gặp thực tế được ghi trong [sổ tay Windows](setup-windows.md).

### Tối ưu nhịp gửi — PASS trên loopback

- Sau ACK, lịch gửi chừa thời gian chụp/nén trước mốc gửi dựa trên khung trước; vẫn giữ trần mặc định 5 FPS và một khung chờ ACK. Không đổi RMI, TCP/TLS hoặc định dạng bản tin.
- `mvn -B -ntp -Dlancontrol.fxSmoke=true -Dlancontrol.fxReverseFps=20 -Dtest=DirectSessionTest,FrameCodecTest test` với mật khẩu fixture: **29 ca đạt, 0 lỗi, 0 bỏ qua**. Smoke JavaFX dùng 5 FPS cho chiều đầu và thử 20 FPS sau khi đổi vai, đồng thời xác nhận phiên trực tiếp vẫn cập nhật ảnh sau khi tắt RMI.
- Hai mẫu ngắn trên desktop Windows qua loopback: cấu hình 5 FPS hiển thị **5,0 FPS / 82,3 KiB mỗi ảnh**; cấu hình 20 FPS hiển thị **14,3 FPS / 88,5 KiB mỗi ảnh**. Không phải phép đo trước/sau có đối chứng: nội dung và chiều phiên khác nhau. Chưa đo riêng thời gian từng công đoạn hoặc lặp thử trên hai máy LAN; chưa đạt mục tiêu 20 FPS hiển thị.

### Phần 5 — Kiểm thử thủ công trên ba máy vật lý

- Người dùng xác nhận S (`192.168.100.55:8443`) chạy riêng tiến trình RMI/TLS; A (`192.168.100.46`) chia sẻ màn hình; B là máy vật lý riêng điều khiển. A và B đều kiểm tra được TCP tới cổng `8443` của S. Trước khi A chia sẻ, B thử tra mã không tồn tại và nhận thông báo “Mã sai hoặc đã hết hạn”.
- A tạo mã và chấp nhận kết nối. B xem được màn hình và gõ vào Notepad trên A. Khi dừng riêng RMI trên S, B vẫn gõ được trong phiên đang chạy; khi A thử chia sẻ lại lúc S vẫn tắt, A không được cấp mã mới.
- Kết quả: **PASS luồng ghép nối, điều khiển trực tiếp và tách biệt với RMI trên ba máy**. Chưa chạy đổi vai, mất kết nối khi đang giữ phím, đo FPS qua LAN hoặc toàn bộ các biến thể trong phiếu nghiệm thu. Không dùng số FPS loopback làm kết quả LAN.
