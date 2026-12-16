# Hướng dẫn triển khai và nghiệm thu

Tài liệu bàn giao cho AI Agent. [Phạm vi và quyền Windows](README.md) là ràng buộc sản phẩm; [giao thức v1](protocol.md) là contract trên mạng; [tiến trình](progress.md) ghi phần đã triển khai và kiểm chứng.

## Tổ chức và cấu hình

Một Maven project, JDK 21 (`release=21`), JavaFX nhánh 21 và JUnit 5. Khóa phiên bản JavaFX, plugin Maven và thư viện test ngay khi tạo `pom.xml`; dùng JavaFX Maven plugin để kéo đúng native libraries Windows. Không cần Spring, JavaFX FXML, dependency injection, database, module Maven tách riêng, DLL tự viết hay installer. Dùng package theo trách nhiệm, tên có thể điều chỉnh miễn không tách thêm lớp không cần:

| Package | Trách nhiệm |
| --- | --- |
| `rendezvous` | CLI, RMI registry, `RendezvousRemote`, client gọi qua stub, kho mã RAM và TTL/rate limit |
| `peer` | JavaFX app, listener TCP/TLS, điều phối vai trò và vòng đời phiên |
| `protocol` | Kiểu bản tin, codec, kiểm tra độ dài/chiều/trạng thái; không phụ thuộc UI hay Windows |
| `desktop` | Capture/encode JPEG, ánh xạ phím và tọa độ, gọi `Robot`, giải phóng input |

Cấu hình tường minh, không hardcode IP/mật khẩu. Server cần bind IPv4, cổng, đường dẫn key store server. Peer cần IPv4/cổng RMI của máy ghép nối, truststore S, bind IPv4, cổng chia sẻ và key store peer. Server tự tạo registry cùng cổng với service. Mật khẩu key store/truststore đọc từ biến môi trường, không dùng tham số CLI hoặc commit vào repo.

### Chứng chỉ cho hai máy demo

- Dùng `keytool` của JDK để tạo khóa/chứng chỉ TLS riêng của S ở `rendezvous.p12`; đặt IP bind vào SAN, ví dụ `ip:192.168.1.20` cho LAN hoặc `ip:127.0.0.1` cho loopback. Nếu cần cả hai trong cùng chứng chỉ, thêm cả hai SAN khi tạo. Không cài chứng chỉ demo vào truststore toàn hệ thống.
- Export **chứng chỉ công khai** của S, đối chiếu dấu vân tay qua kênh tin cậy rồi import vào `rendezvous-trust.p12` trên hai peer. Giữ file chứa khóa riêng của S tại máy chạy S. Mỗi máy tạo `peer.p12` riêng và chỉ dùng khóa của chính nó khi chạy vai chia sẻ; không sao chép khóa riêng giữa hai máy. Chứng chỉ peer tự ký được chấp nhận bằng pin qua S, không thêm nó vào truststore máy chủ.
- Chứng chỉ/key store phải được đọc lúc khởi động; sai đường dẫn, sai mật khẩu, thiếu private key, thiếu SAN phù hợp hoặc truststore không tin S thì báo lỗi. Không chuyển sang RMI/TCP plaintext. Không tái sử dụng chứng chỉ và mật khẩu của bài tham khảo.

### Chạy máy chủ ghép nối trên Windows (PowerShell)

Ví dụ loopback; để chạy LAN, thay `127.0.0.1` ở cả lệnh tạo chứng chỉ và lệnh chạy bằng IPv4 LAN của máy ghép nối. Tạo chứng chỉ ngoài thư mục dự án. Các lệnh `keytool` hỏi mật khẩu tương tác:
Nếu PowerShell không tìm thấy `keytool`, gọi `keytool.exe` bằng đường dẫn đầy đủ trong thư mục `bin` của JDK 21.

```powershell
keytool -genkeypair -alias rendezvous -keyalg RSA -keysize 2048 -validity 30 -dname "CN=LAN Rendezvous" -ext "SAN=IP:127.0.0.1" -storetype PKCS12 -keystore "$env:TEMP/rendezvous.p12"
keytool -exportcert -rfc -alias rendezvous -keystore "$env:TEMP/rendezvous.p12" -file "$env:TEMP/rendezvous.crt"
keytool -printcert -file "$env:TEMP/rendezvous.crt"
```

Sau khi đối chiếu dấu vân tay SHA-256 của chứng chỉ công khai, nhập vào truststore riêng của peer:

```powershell
keytool -importcert -alias rendezvous -storetype PKCS12 -keystore "$env:TEMP/rendezvous-trust.p12" -file "$env:TEMP/rendezvous.crt"
```

Trở lại thư mục dự án, build và chạy. Nhập đúng mật khẩu của `rendezvous.p12` khi PowerShell hỏi. Biến môi trường chỉ dành cho tiến trình chạy server, không ghi vào repo; `Ctrl+C` dừng server:

```powershell
mvn -B -ntp -DskipTests compile
$secret = Read-Host "Mat khau keystore" -AsSecureString
$env:RENDEZVOUS_KEYSTORE_PASSWORD = [System.Net.NetworkCredential]::new("", $secret).Password
try {
    java -cp target/classes vn.lancontrol.rendezvous.RendezvousMain 127.0.0.1 8443 "$env:TEMP/rendezvous.p12"
} finally {
    Remove-Item Env:\RENDEZVOUS_KEYSTORE_PASSWORD
    $secret.Dispose()
}
```

### Chạy ứng dụng JavaFX trên mỗi máy

Tạo **keystore riêng** cho mỗi máy. Cả hai máy cần `rendezvous-trust.p12` chứa chứng chỉ công khai của S đã đối chiếu ở trên, không chia sẻ khóa riêng của S hay của peer. Trên từng máy chạy PowerShell:

```powershell
keytool -genkeypair -alias peer -keyalg RSA -keysize 2048 -validity 30 -dname "CN=LAN Screen Peer" -storetype PKCS12 -keystore "$env:TEMP/peer.p12"

$server = "127.0.0.1"  # Khi chạy LAN: IP máy S
$bind = "127.0.0.1"    # Khi chạy LAN: IP của chính máy đang chạy peer
$trustSecret = Read-Host "Mat khau rendezvous-trust.p12" -AsSecureString
$peerSecret = Read-Host "Mat khau peer.p12" -AsSecureString
$env:RENDEZVOUS_TRUSTSTORE_PASSWORD = [System.Net.NetworkCredential]::new("", $trustSecret).Password
$env:PEER_KEYSTORE_PASSWORD = [System.Net.NetworkCredential]::new("", $peerSecret).Password
$launchArgs = "--server=$server --bind=$bind --truststore=`"$env:TEMP/rendezvous-trust.p12`" --keystore=`"$env:TEMP/peer.p12`""
try {
    mvn "-Djavafx.args=$launchArgs" javafx:run
} finally {
    Remove-Item Env:\RENDEZVOUS_TRUSTSTORE_PASSWORD, Env:\PEER_KEYSTORE_PASSWORD
    $trustSecret.Dispose()
    $peerSecret.Dispose()
}
```

Các tham số tùy chọn: `--server-port=8443`, `--share-port=9443`, `--target-fps=5`. Nếu đổi cổng, cập nhật cài đặt firewall tương ứng. Cùng ứng dụng chạy cả hai vai; muốn thử hai cửa sổ trên một máy có thể chạy lệnh hai lần, chỉ một cửa sổ lắng nghe cổng chia sẻ tại một thời điểm.

## Hành vi giao diện

- Màn hình rảnh có hai vùng **Chia sẻ máy này** và **Điều khiển máy khác**. Không thể khởi động vai còn lại khi một phiên đang chờ hoặc hoạt động. A: rảnh → đăng ký → chờ yêu cầu → chờ đồng ý → chia sẻ → rảnh. B: rảnh → tra cứu → kết nối → chờ chấp thuận → điều khiển → rảnh. Khi đăng ký xong mới hiển thị mã. Không tự động chấp thuận.
- A có thao tác **Hủy** lúc chờ, **Chấp nhận/Từ chối** ở lời mời, và cửa sổ gọn **Đang chia sẻ** có nút **Dừng chia sẻ** trong phiên; giữ hiển thị trên desktop, đóng cửa sổ cũng phải dừng. Ở màn hình chia sẻ đang hoạt động không hiển thị thao tác bắt đầu phiên mới. Đây không phải phím an toàn toàn cục hay cơ chế kiểm soát desktop bảo mật.
- B có ô nhập mã giữ được zero ở đầu và nút **Kết nối**, cửa sổ xem tự co giãn với nút **Ngắt kết nối** nằm ngoài vùng điều khiển. Chỉ nhận input khi vùng ảnh có focus; bắt đầu giữ focus bằng việc click trong ảnh. Khi xảy ra lỗi, hiển thị một lý do có thể hành động: không tìm thấy mã, không tới được peer (kiểm tra firewall/LAN), chứng chỉ không khớp, bị từ chối, hết thời gian chờ hoặc mất kết nối. Không đổ stack trace vào UI.
- UI chỉ cập nhật trên JavaFX Application Thread. Không chụp ảnh, encode/decode hay thực hiện I/O mạng trên UI thread. Có thể dùng virtual thread cho I/O blocking và một scheduler nhẹ cho deadline; không cần NIO selector. Giữ trạng thái liên quan đến phiên trong một đối tượng phiên; socket cũ không được cập nhật UI của phiên mới sau teardown.

## Thứ tự làm

1. **Kiểm tra Windows trước khi ghép toàn hệ thống.** Trên máy demo thực, thử khởi tạo `Robot`, chụp màn hình và click/gõ vào Notepad thường theo cách có người tại máy đồng ý; thử cửa sổ resize và mức DPI khác nhau. Kiểm tra cả hai máy có JavaFX/JDK đúng kiến trúc; LAN cho phép inbound đúng cổng trên S và A. Nếu thiết bị không đáp ứng, ghi nhận và thống nhất môi trường demo, không chữa bằng nâng quyền hay tắt bảo vệ.
2. **Làm codec và ghép nối RMI qua TLS.** Tạo codec thuần Java có kiểm thử đóng khung. Dùng registry để tìm stub, gọi `register` và `lookup` trên tiến trình S. Test chứng chỉ, mã và hết hạn trước khi đưa ảnh/Robot vào phần mạng.
3. **Làm phiên trực tiếp.** Tạo listener, xác thực chứng chỉ đã pin, vé JOIN, đồng ý và vòng đời socket. Chứng minh không có ảnh/input trước chấp thuận và không còn lệ thuộc S sau đó.
4. **Nối JavaFX với capture và input.** Hoàn thành ảnh JPEG, ACK và giới hạn tải trước; thêm tọa độ chuột và click rồi phím cơ bản. Bổ sung cleanup khi mất focus/mạng, thông báo lỗi và kiểm thử hai máy. Không ghi đè các quy tắc trên dây để làm demo trông có vẻ hoạt động.

### Điểm nối giữa phiên và giao diện

- A gọi `ShareOffer.publish` ở luồng nền, hiển thị `code()`, rồi gọi `await` với callback trả `CompletableFuture<Boolean>` từ hộp thoại JavaFX. Callback phải trả future ngay, không chờ người dùng trên luồng mạng. Bên A tải `PeerIdentity` từ keystore của chính máy mình; khởi tạo capture trong callback chuẩn bị chỉ sau khi đồng ý. Khi hủy hoặc dừng, đóng `ShareOffer` để đóng cả listener và phiên đang sở hữu.
- B tra cứu bằng `RendezvousClient`, sau đó gọi `DirectSession.connect` ở luồng nền. Mỗi bên đọc qua một reader `receive()`; phần UI cung cấp writer/queue và pacing đúng [giao thức v1](protocol.md). Viewer chỉ gửi ACK sau khi ảnh được đặt lên JavaFX; phía chia sẻ chỉ capture khung tiếp theo sau ACK. Phần ứng dụng quản lý phím/nút đã nhấn và nhả chúng khi phiên dừng, kể cả mất focus hay mất mạng.

## Kiểm thử và điều kiện nghiệm thu

| Kiểm thử | Tiêu chí đạt |
| --- | --- |
| Codec unit | Đọc đúng hai frame liền nhau khi stream chia nhỏ byte; loại/phiên bản sai, chiều sai, payload quá dài, header hoặc payload cụt phải bị từ chối; không cấp phát theo length chưa kiểm tra. |
| Rendezvous integration | Registry và lời gọi service chạy RMI qua cùng cổng, kể cả khi S là tiến trình riêng; mã zero đầu, trùng, hết hạn, tham số sai, bộ lọc mảng và rate limit được kiểm chứng. Dùng đồng hồ/nguồn mã kiểm soát được trong test. |
| TLS và đồng ý | Sai pin hoặc SAN IP của S thì không tra cứu registry/ghép nối. Fingerprint peer sai thì không gửi JOIN. Vé sai không hiện prompt. Chưa duyệt, từ chối và timeout đều không có `SCREEN` hay thao tác. |
| Ảnh, input, teardown | Không gửi frame thứ hai khi chưa ACK; ACK sai hoặc quá hạn đóng phiên. Bỏ focus và mất socket khi còn giữ phím/nút đều nhả input phía A. Dừng ở A không áp dụng thao tác đến sau thời điểm thu hồi. Kết nối đứt trong khi một bên đang bị chặn ghi vẫn đóng được. |
| Tọa độ và UI | Tính đúng góc/tâm khi cửa sổ bị resize, không click vùng đệm, nhả chuột khi kéo ra ngoài ảnh. Thử cả hai vai, các mức DPI thực tế của hai máy, gõ chữ/số ở Notepad US; quan sát chính UI JavaFX và màn hình thật, không chỉ dựa vào log. |
| Kiến trúc P2P lai | Sau khi bắt đầu điều khiển, tắt tiến trình S: ảnh và thao tác đang chạy vẫn hoạt động trực tiếp; tra cứu mới thất bại. Sau khi nối lại S, mở lần Share mới để dùng mã/vé mới. |

Khi triển khai, dùng các lớp test hẹp của codec, rendezvous và session tương ứng từng thay đổi (`mvn -Dtest=<TênTest> test`). Test giao thức/lifecycle được chạy loopback không cần `Robot`; dùng recorder kiểm tra tác động input và đồng hồ kiểm soát deadline khi phù hợp. Dùng cổng test do OS cấp, socket có hạn và đóng sau test. Loopback không thay được nghiệm thu hai máy Windows. Không báo đạt khi chưa chạy.

Smoke JavaFX dùng cửa sổ thật và `Robot` capture trên desktop Windows đang mở khóa. Nó ghép nối qua loopback, không gửi thao tác chuột/phím toàn hệ thống. Mặc định smoke được bỏ qua để test thông thường chạy được trên máy không có desktop. Muốn chạy riêng ca này, đặt `RENDEZVOUS_TRUSTSTORE_PASSWORD` và `PEER_KEYSTORE_PASSWORD` thành `local-test-only` cho tiến trình Maven rồi dùng `mvn '-Dlancontrol.fxSmoke=true' '-Dtest=DirectSessionTest#javaFxShowsLiveCaptureOnlyAfterConsentAndStopsOnRequest' test`; hai mật khẩu đó chỉ dành cho chứng chỉ tạm do test tạo.

## Kịch bản trình bày

1. Mở S trên một trong hai máy dưới dạng tiến trình riêng; mở cùng ứng dụng trên hai máy. Chỉ ra cổng RMI cho cả registry/dịch vụ; giải thích stub gọi `register` và `lookup`, còn ảnh/phím không đi qua RMI.
2. A chọn chia sẻ, đọc mã cho B; B nhập mã. Dừng vài giây ở prompt để thấy B chưa có ảnh. A đồng ý.
3. B thu nhỏ cửa sổ xem, bấm mở Notepad, gõ `HELLO 123`, thử cuộn. Giải thích bộ nhận đọc header và payload, ACK frame để không tích ảnh, tọa độ chuẩn hóa để click đúng.
4. Tắt riêng S. Tiếp tục gõ ở phiên đang chạy; thử tra cứu từ một tiến trình peer thứ hai trên B để thấy không ghép được phiên mới. A bấm **Dừng chia sẻ**; B mất hình phiên và không tiếp tục điều khiển.
5. Bật lại S và đổi vai. Khi báo cáo hiệu năng, ghi cấu hình hai máy, độ phân giải/DPI, mức `targetFps`, FPS hiển thị thực và dung lượng ảnh trung bình. Mặc định v1 là **5 FPS**; đây là giới hạn gửi, không phải mức đảm bảo trên mọi môi trường.

## Mục tiêu nâng tốc độ sau v1

- Bắt đầu ở mặc định 5 FPS. `targetFps` chỉ là cấu hình phía chia sẻ, không đổi giao thức và không thêm nút cấu hình vào giao diện v1. Mục tiêu sau khi baseline chạy ổn là **20 FPS hiển thị thực trên hai máy LAN**; có thể thử cao hơn nếu còn dư CPU/băng thông và thao tác phản hồi tốt.
- Đo baseline 5 FPS, sau đó thử `targetFps=20` trong cùng điều kiện: gõ liên tục, cuộn trang, kéo cửa sổ. Đo FPS thực, thời gian chụp/nén, thời gian gửi đến ACK, giải mã/cập nhật UI và độ trễ thấy thao tác. Với một khung chờ ACK, để duy trì 20 FPS thì nhịp tạo và xác nhận khung phải theo kịp khoảng 50 ms/khung.
- Chỉ tối ưu bước đo được là nút thắt. Nếu tăng cấu hình mà FPS thực không tăng, chưa thay JPEG hay cơ chế ACK cho đến khi có số đo chỉ ra nguyên nhân. Không đưa mục tiêu 20 FPS vào tiêu chí đạt của v1.

Các câu hỏi thảo luận sau khi có bản chạy: chất lượng JPEG/FPS có đủ nhìn chữ không, thao tác nào cần thêm cho kịch bản demo, và nếu đề cương bắt buộc ngoài LAN thì có cần đổi phạm vi hay không. Trước khi có yêu cầu mới, không thêm NAT traversal, relay hay bộ gõ vào v1.

Nguồn công cụ: [OpenJFX — JavaFX với Maven](https://openjfx.io/openjfx-docs/), [Oracle — keytool JDK 21](https://docs.oracle.com/en/java/javase/21/docs/specs/man/keytool.html).
