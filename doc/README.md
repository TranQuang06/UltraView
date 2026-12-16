# Điều khiển màn hình từ xa trong LAN — P2P lai bằng Java

**Trạng thái:** Đã chốt phạm vi v1; triển khai theo từng phần, xem [tiến trình](progress.md). Giao thức v1 là contract dùng khi triển khai; thay đổi phải cập nhật tài liệu và kiểm thử cùng lúc. Không coi mục tiêu là kết quả đã đo.

## Đọc trước khi triển khai

- File này: mục tiêu học phần, kiến trúc, phạm vi, quyền Windows.
- [Giao thức v1](protocol.md): contract giữa ba tiến trình, bảo mật, ảnh và thao tác.
- [Triển khai và nghiệm thu](implementation.md): tổ chức mã, thứ tự làm, kiểm thử và demo.
- [Tiến trình và lịch sử kiểm thử](progress.md): trạng thái từng phần và bằng chứng khi một phần đạt.
- [Cấu hình máy Windows mới](setup-windows.md): VMware Bridged, JDK/Maven, chứng chỉ, RMI, JavaFX và lỗi thường gặp.
- [Phiếu nghiệm thu hai máy Windows](acceptance.md): kiểm tra cổng, điều khiển thật, đổi vai và ghi số đo.
- `../ThamKhao/RAS-main/` chỉ để học cách đóng khung bản tin và demo protocol-first. Không chép chức năng quản trị, mô hình relay, mã hay cấu hình chứng chỉ từ đó; không sửa thư mục tham khảo.

## Lựa chọn đã xác nhận

| Hạng mục | Quyết định |
| --- | --- |
| Kiến trúc | P2P lai trong LAN: ghép nối tập trung bằng Java RMI qua TLS 1.3; màn hình và thao tác truyền trực tiếp |
| Công nghệ | JDK 21, Maven, JavaFX cho ứng dụng peer; máy chủ ghép nối chạy dòng lệnh |
| Môi trường | Hai máy Windows trong cùng LAN; người dùng xác nhận có thể cho phép cổng TCP trên mạng Private. Vẫn phải kiểm tra kết nối thực trước demo |
| Niềm tin | Peer tin chứng chỉ máy chủ ghép nối đã cấu hình. Máy chủ cung cấp dấu vân tay chứng chỉ của peer chia sẻ để bên điều khiển xác thực kết nối trực tiếp |
| Phạm vi thao tác | Màn hình chính, chuột, cuộn, phím cơ bản với bàn phím US; không bộ gõ tiếng Việt, clipboard, âm thanh |
| Lưu trữ | Không database, không lưu ảnh; máy chủ giữ thông tin ghép nối trong RAM |

## Bài toán và phân vai

Một người chia sẻ màn hình đang mở khóa trên máy A. Người ở máy B nhập mã nhận từ A. Chỉ sau khi người tại A bấm **Chấp nhận**, B mới xem màn hình và điều khiển chuột/phím. Cả hai máy chạy cùng một ứng dụng; A và B có thể đổi vai ở phiên sau. Máy chia sẻ luôn có trạng thái đang chia sẻ và nút **Dừng chia sẻ**. Không có chế độ không người giám sát.

```mermaid
flowchart LR
    A[Peer chia sẻ] -->|RMI register: đăng ký và nhận mã| S[Máy chủ ghép nối]
    B[Peer điều khiển] -->|RMI lookup: tra cứu theo mã| S
    A -->|Ảnh JPEG qua TLS trực tiếp| B
    B -->|Chuột và bàn phím qua cùng kết nối| A
```

Đây là **P2P lai** vì có hai đường đi với hai chức năng khác nhau. Máy chủ ghép nối là điểm tập trung cho **tìm peer**, không phải trung gian **truyền dữ liệu phiên**. Ở tầng TCP, trong từng phiên vẫn có một socket lắng nghe và một socket khởi tạo kết nối. Khi dừng tiến trình ghép nối, phiên đã thiết lập vẫn chạy; ghép nối phiên mới không chạy.

**Từ khóa khi thuyết trình:** RMI gọi method Java trên máy khác qua một *stub*. Registry tìm stub; `register` và `lookup` trên stub thực hiện ghép nối. Sau đó TCP truyền byte giữa hai peer; `length` xác định ranh giới bản tin, TLS xác thực và mã hóa. Mã chỉ dùng để tìm và yêu cầu phiên, không cấp quyền điều khiển; người tại A vẫn phải đồng ý.

## Quyền và giới hạn Windows

- Ứng dụng chạy như chương trình desktop của người dùng đang đăng nhập, không yêu cầu **Run as administrator** cho luồng bình thường. JavaFX hiển thị và nhận thao tác; `java.awt.Robot` chụp màn hình và tạo thao tác trên máy chia sẻ. Oracle lưu ý việc capture/input có thể bị chính sách nền tảng giới hạn; phải chạy thử trên chính hai máy demo.
- **Quyền mở cổng khác quyền chạy ứng dụng.** Thiết lập mặc định dự kiến: máy chủ ghép nối nhận TCP `8443`, peer chia sẻ nhận TCP `9443`; phía điều khiển chỉ mở kết nối đi. Nếu đổi vai, máy mới chia sẻ cũng cần cho phép cổng vào. Khi cần, người được phép cấu hình rule inbound đúng cổng, profile **Private** và giới hạn **Local Subnet**; không tắt firewall, không mở rộng sang profile Public. Không tự đổi profile của mạng không tin cậy. Wi-Fi có client isolation có thể chặn kết nối trực tiếp dù cùng SSID.
- Chỉ nghiệm thu trên desktop người dùng đang mở khóa, thử với cửa sổ bình thường như Notepad. Không hỗ trợ màn hình khóa/đăng nhập, UAC secure desktop, cửa sổ quyền cao hay nội dung được bảo vệ. Không tắt UAC, không nâng quyền, không dùng service Windows, hook toàn cục, driver hay JNI. Không khẳng định v1 tự phát hiện chuyển sang secure desktop hoặc khóa máy; dừng chia sẻ trước khi khóa, chuyển user hay thao tác quản trị.
- Nếu môi trường chặn `Robot` khi khởi tạo hoặc báo lỗi capture, báo lỗi tại A và không bắt đầu/tiếp tục phiên. Nếu Windows bỏ qua input do giới hạn quyền, không có cơ chế né giới hạn; chuyển về đúng loại cửa sổ được hỗ trợ.

**Ngoài phạm vi v1:** WAN, NAT traversal, relay dự phòng, IPv6, nhiều người điều khiển, nhiều màn hình, clipboard, truyền tệp, audio, bộ gõ/IME, khôi phục phiên tự động, chạy nền không giám sát. Không tự thêm các mục này để đủ số lượng tính năng. Nếu đề cương có tiêu chí khác sau này, chốt với người dùng trước khi sửa phạm vi.

Nguồn: [Oracle — Java 21 Robot](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/Robot.html), [Microsoft — UAC và secure desktop](https://learn.microsoft.com/en-us/windows/security/application-security/application-control/user-account-control/how-it-works), [Microsoft — giới hạn input theo integrity level](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-sendinput), [Microsoft — Windows Firewall rules](https://learn.microsoft.com/en-us/windows/security/operating-system-security/network-security/windows-firewall/rules).
