# Nghiệm thu v1 trên hai máy Windows

**Trạng thái: luồng chính PASS trên ba máy vật lý; chưa nghiệm thu đầy đủ.** Người dùng xác nhận B ghép nối và gõ vào Notepad trên A. Tắt riêng S không ngắt thao tác trong phiên đang mở; A không lấy được mã mới khi S tắt. Chưa xác nhận đổi vai, mất kết nối khi giữ phím, đo FPS LAN hoặc tất cả các biến thể trong bảng. Xem [lịch sử](progress.md#phần-5--kiểm-thử-thủ-công-trên-ba-máy-vật-lý). Dùng desktop Windows mở khóa, bố cục bàn phím US, tài khoản thường và mạng LAN được phép thử.

## Chuẩn bị trước demo

1. Chọn một máy chạy tiến trình ghép nối S. A và B chạy cùng bản ứng dụng, mỗi máy có `peer.p12` riêng. Làm theo [sổ tay cấu hình máy mới](setup-windows.md): `--server` là IPv4 LAN của S, `--bind` là IPv4 **của máy đang chạy peer**. Cài chứng chỉ công khai của S vào cả hai truststore sau khi đối chiếu dấu vân tay. Chứng chỉ S có SAN đúng IP đang bind; không dùng `127.0.0.1` khi kiểm thử hai máy.
2. Cổng mặc định TCP `8443` cho RMI/TLS trên S và `9443` cho listener trực tiếp của máy đang chia sẻ. Chỉ dùng rule **Private / Local Subnet** khi được quản trị cho phép; không tắt firewall hoặc UAC. Cả A và B đều cần cổng chia sẻ được phép nếu muốn đổi vai. Không đặt cửa sổ thử trong chế độ quản trị.
3. Từ peer còn lại, kiểm tra các kết nối **sau khi** tiến trình/cửa sổ tương ứng đã lắng nghe. Mở Share trước khi thử cổng trực tiếp; mã có thời hạn 120 giây. Đăng ký lần mới nếu mã hết hạn. `TcpTestSucceeded=True` chỉ xác nhận đường TCP, không chứng minh RMI/TLS hoặc mã ghép nối đúng.

```powershell
$serverIp = Read-Host 'IPv4 LAN của S'
$sharerIp = Read-Host 'IPv4 LAN của máy đang chia sẻ'
Test-NetConnection -ComputerName $serverIp -Port 8443 -InformationLevel Quiet
Test-NetConnection -ComputerName $sharerIp -Port 9443 -InformationLevel Quiet
```

Nếu không tới được cổng: đối chiếu IP bind, trạng thái listener, firewall **đúng máy/đúng profile**, rồi kiểm tra Wi-Fi có cách ly giữa các máy hay không. Nếu TCP được nhưng chưa ghép nối, kiểm tra chứng chỉ/SAN và mã. Nếu thấy ảnh nhưng không nhập liệu được, kiểm tra focus của vùng ảnh và cửa sổ Notepad chạy quyền thường; không nâng quyền ứng dụng để chữa.

## Kịch bản và cổng PASS

| Bước | Thực hiện | Điều kiện PASS |
| --- | --- | --- |
| 1. Ghép nối và đồng ý | A chia sẻ; B nhập mã. A thử từ chối rồi tạo mã mới và thử lại. | B không nhận ảnh hoặc điều khiển trước khi A chấp nhận; từ chối kết thúc lần chia sẻ cũ. |
| 2. Ảnh và input thật | Khi đã duyệt, B thu nhỏ cửa sổ xem, bấm Notepad thường trên A, gõ `HELLO 123`, cuộn và kéo. Thử vùng đệm cạnh ảnh và nhả nút sau khi kéo ra ngoài ảnh. | Click đúng dù cửa sổ thay kích thước, không gửi click từ vùng đệm, nhập và cuộn đúng, chuột không kẹt sau thao tác kéo. |
| 3. Đo mặc định | Giữ `--target-fps=5`, không chỉnh chất lượng. Trên B, chờ thanh trạng thái hiện FPS và KiB/ảnh; ghi ít nhất ba cửa sổ đo liên tiếp khoảng hai giây trong lúc thao tác Notepad, đừng dùng số lúc chưa có ảnh. | Có số đo và bối cảnh máy/mạng để đối chiếu; **5 FPS là giới hạn gửi, không phải mức tối thiểu**. Không bắt buộc 20 FPS ở v1. |
| 4. Mất ghép nối, phiên vẫn chạy | Giữ phiên đang điều khiển, dừng **riêng tiến trình S**. Tiếp tục gõ và thử tra cứu mới từ một tiến trình peer riêng. | Ảnh và phím phiên đang chạy vẫn hoạt động; tra cứu mới không thành công. |
| 5. Dừng và mất kết nối | A bấm **Dừng chia sẻ**. Bật lại S, ghép phiên mới, thử mất focus rồi đóng bất ngờ tiến trình điều khiển lúc đang giữ phím `Shift`; kiểm tra nhập tại A với Caps Lock tắt. | Phiên dừng không còn áp dụng thao tác; phím/nút không bị giữ sau khi mất focus hoặc ngắt bất ngờ. |
| 6. Đổi vai | Sau khi S hoạt động lại, B đăng ký mã mới, A điều khiển B. Thử lại click/gõ khi DPI hoặc kích thước cửa sổ khác nhau. | Hai vai đều chạy trên cả hai máy; không tái sử dụng mã hoặc vé vừa kết thúc. |

## Mẫu ghi kết quả phần 5

- Máy A/B: CPU, RAM, Windows, phiên bản JDK, độ phân giải và DPI hoặc mức Scale; ghi đang dùng Wi-Fi hay Ethernet.
- Kết quả từng bước `1–6`: `PASS`, `FAIL` hoặc `Chưa chạy`, kèm biểu hiện quan sát. FPS/KiB mỗi chiều: ba mẫu ở cùng giới hạn FPS; chỉ lưu ảnh thanh trạng thái nếu cần, không lưu nội dung màn hình, mã ghép nối hoặc mật khẩu.
- Chỉ chuyển phần 5 thành `PASS` khi các bước chạy trên **hai máy riêng** đã đạt. Nếu bị chặn ở firewall hoặc chưa có máy B, ghi đúng bước bị chặn và môi trường đã thử.
