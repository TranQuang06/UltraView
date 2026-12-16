# Cấu hình LAN Control trên máy Windows mới

Làm từng mục và kiểm tra kết quả trước khi sang mục sau. Hướng dẫn dùng **PowerShell** trừ đoạn ghi rõ CMD. Chạy ứng dụng bằng tài khoản thường trên desktop đang mở khóa. Máy mới có thể là máy vật lý hoặc VM Windows x64. [Kết quả đã chạy](progress.md) và [phiếu nghiệm thu hai máy](acceptance.md) ghi riêng phạm vi kiểm chứng.

## 1. Chuẩn bị mạng LAN

- **S**: máy chạy tiến trình ghép nối RMI/TLS, mặc định TCP `8443`. **A**: peer chia sẻ, lắng nghe TCP `9443` khi hiện mã. **B**: peer điều khiển, nhập mã rồi kết nối trực tiếp tới A. S có thể chạy cùng máy với một peer; không cần máy thứ ba. Hai peer dùng cùng bản ứng dụng và có thể đổi vai nếu cấu hình cổng cho cả hai.
- Máy vật lý nối cùng router bằng Wi-Fi hoặc Ethernet; không dùng hotspot do máy chủ VMware phát, VPN, mạng khách cách ly thiết bị hoặc IP `127.0.0.1` khi thử LAN.
- **Nếu dùng VMware:** trong wizard chọn **Use bridged networking**, không chọn NAT/Host-only. Với VM đã tạo: **VM → Settings → Network Adapter → Bridged**, bật **Connected** và **Connect at power on**. Nếu có **Edit → Virtual Network Editor → Change Settings**, chọn **VMnet0 → Bridged to** và trỏ thẳng tới card Wi-Fi/Ethernet đang nối router. Nếu tên phần cứng khác tên adapter, trên host dùng PowerShell như `Get-NetAdapter -Name 'Wi-Fi 2' | Select-Object Name, InterfaceDescription, Status`. Trong lần thử, `Wi-Fi 2` là **MediaTek Wi-Fi 6 MT7921 Wireless LAN Card #2**. VM vẫn có thể báo `Ethernet0` dù host dùng Wi-Fi.
- Để VM nhận IPv4 bằng DHCP. Chạy `ipconfig` trên từng máy, ghi IPv4, mask và gateway của adapter đang dùng. IP mỗi máy phải khác nhau và cùng mạng con cho bố trí thử này. Ví dụ đã dùng: host `192.168.100.46`, VM `192.168.100.117`, mask `255.255.255.0`, gateway `192.168.100.1`. Đây là **ví dụ thực tế, không gán cứng cho máy mới**. Nếu IP thay đổi, cập nhật bind; nếu **IP S** thay đổi và chứng chỉ không chứa IP mới, cấp chứng chỉ S phù hợp và phân phối lại truststore sau khi đối chiếu.
- Bài thử host–VM dùng hai môi trường Windows nhưng **không chứng minh đường truyền qua hai thiết bị vật lý**. Để nghiệm thu, cho máy vật lý khác host truy cập VM qua IP bridged hoặc chạy peer trên hai máy vật lý, tùy yêu cầu giảng viên.

## 2. Cài JDK 21 và Maven trên từng máy chạy ứng dụng

1. Trong trình duyệt của **chính máy đang cấu hình**, mở [Eclipse Temurin](https://adoptium.net/temurin/releases/?version=21), chọn **Windows x64 / JDK 21 LTS / MSI**. Không chọn JRE. Trong *Custom Setup*, bật **Add to PATH** và **Set JAVA_HOME** nếu có. Có IntelliJ không có nghĩa terminal đã nhận đủ công cụ.
2. Mở **terminal mới** rồi chạy `java -version` và `javac -version`; cả hai phải là 21. Nếu cần lấy thư mục thật của JDK, trong PowerShell chạy `java -XshowSettings:properties -version 2>&1 | Select-String 'java\.home'`. Trong **Edit environment variables for your account → User variables**, đặt `JAVA_HOME` bằng đường dẫn sau dấu `=`; **không có `\bin` và không có dấu ngoặc kép**. Nếu Java chưa có trong Path, thêm thư mục `bin` của JDK vào **User Path**, không xóa các mục có sẵn. Đóng terminal và mở lại.
3. Mở [Apache Maven Downloads](https://maven.apache.org/download.cgi), lấy **Maven 3.9.x Binary zip archive**, không lấy Source hoặc bản thử nghiệm. Giải nén và thêm **thư mục chứa `mvn.cmd`** vào User Path. Ví dụ đã dùng trong VM: `C:\Users\TranQuang\tool\maven\bin`. Đường dẫn máy mới có thể khác. Mở terminal mới, chạy `where.exe mvn` rồi `mvn -version`. Maven phải báo **Java 21**.
4. Chép **cùng phiên bản mã nguồn** vào từng máy chạy S hoặc peer. Mở thư mục có `pom.xml` trong File Explorer, gõ `powershell` vào thanh địa chỉ rồi Enter. Chạy `mvn -B -ntp -DskipTests compile`, đợi `BUILD SUCCESS`. Lần đầu cần mạng tải dependency. Build trong VM không tạo `target\classes` trên host, và build thành công không chứng minh kết nối LAN.

## 3. Trên S: tạo chứng chỉ RMI rồi chạy server

Dùng PowerShell trên **máy chạy S**, tại thư mục chứa `pom.xml`. Ở dòng đầu, **sau khi PowerShell hỏi**, nhập IPv4 của card LAN trên máy S rồi nhấn Enter. Không nhập IP của VMnet8, cũng không gõ IP ngay sau từ `Read-Host` để gán biến.

```powershell
$serverIp = Read-Host 'Nhap IPv4 LAN cua may S'
$certDir = "$env:USERPROFILE\lan-control-certs"
New-Item -ItemType Directory -Force $certDir | Out-Null
$keytool = "$env:JAVA_HOME\bin\keytool.exe"
& $keytool -genkeypair -alias rendezvous -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=LAN Rendezvous' -ext "SAN=IP:$serverIp" -storetype PKCS12 -keystore "$certDir\rendezvous.p12"
```

Đặt mật khẩu ít nhất 6 ký tự và nhập lại; terminal không hiện ký tự khi gõ là bình thường. Chỉ tạo một lần cho đến khi phải thay chứng chỉ; nếu alias đã tồn tại, kiểm tra keystore đang có, không xóa bừa. Khi tạo thành công, chạy tiếp:

```powershell
& $keytool -exportcert -rfc -alias rendezvous -keystore "$certDir\rendezvous.p12" -file "$certDir\rendezvous.crt"
& $keytool -printcert -file "$certDir\rendezvous.crt"
```

Kiểm tra `IPAddress` khớp `$serverIp`, ghi lại dấu vân tay `SHA256` để đối chiếu qua kênh tin cậy. **`rendezvous.p12` chứa khóa riêng và chỉ ở S. Chỉ chép `rendezvous.crt` sang các peer.** Không nhập chứng chỉ vào kho toàn hệ thống, không lưu keystore hay mật khẩu trong repo.

Trong cùng cửa sổ PowerShell, sau khi đã build thành công:

```powershell
$secret = Read-Host 'Mat khau rendezvous.p12' -AsSecureString
$env:RENDEZVOUS_KEYSTORE_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
try {
    java -cp target/classes vn.lancontrol.rendezvous.RendezvousMain $serverIp 8443 "$certDir\rendezvous.p12"
} finally {
    Remove-Item Env:\RENDEZVOUS_KEYSTORE_PASSWORD
    $secret.Dispose()
}
```

Đợi `Rendezvous RMI/TLS listening ...:8443 as LanControlRendezvousV1` và giữ cửa sổ mở. **Không chạy `rmiregistry` riêng**: registry và service dùng chung cổng. Để dừng riêng RMI, nhấn `Ctrl+C` ở cửa sổ này, không đóng cửa sổ ứng dụng peer. Trên mỗi peer, sau khi S lắng nghe, dùng `Test-NetConnection -ComputerName <IP-S> -Port 8443` (thay cả `<IP-S>` bằng IP thật). `TcpTestSucceeded : True` chỉ xác nhận TCP, chưa xác thực TLS.

## 4. Trên mỗi máy peer: tạo truststore và danh tính riêng

Chép `rendezvous.crt` vào Downloads của peer. Mở PowerShell trên **chính peer**, rồi chạy:

```powershell
$keytool = "$env:JAVA_HOME\bin\keytool.exe"
$crt = "$env:USERPROFILE\Downloads\rendezvous.crt"
$certDir = "$env:USERPROFILE\lan-control-certs"
& $keytool -printcert -file $crt
```

Chỉ nhập nếu **toàn bộ SHA256** khớp với bản trên S và `IPAddress` đúng IP S. Cách chạy JavaFX bên dưới dùng đường dẫn chứng chỉ **không có khoảng trắng**. Nếu thư mục hồ sơ Windows có khoảng trắng, đặt `$certDir` thành một thư mục riêng không có khoảng trắng mà tài khoản có quyền ghi, ngoài repo; dùng cùng giá trị cho cả hai khối lệnh.

```powershell
New-Item -ItemType Directory -Force $certDir | Out-Null
& $keytool -importcert -alias rendezvous -storetype PKCS12 -keystore "$certDir\rendezvous-trust.p12" -file $crt
```

Đặt mật khẩu cho truststore, nhập `yes` sau khi đã đối chiếu. Đợi `Certificate was added to keystore`, rồi chạy:

```powershell
& $keytool -genkeypair -alias peer -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=LAN Screen Peer' -storetype PKCS12 -keystore "$certDir\peer.p12"
```

Đặt mật khẩu cho `peer.p12`. Mỗi peer tự tạo khóa, không sao chép `peer.p12` từ máy khác. Không cần SAN IP cho chứng chỉ peer: chứng chỉ đường trực tiếp được đối chiếu theo fingerprint từ RMI. Nếu S cũng chạy vai peer, vẫn tạo hai file peer nói trên, không dùng `rendezvous.p12` làm `peer.p12`.

## 5. Mở JavaFX và kết nối

Chạy từ thư mục có `pom.xml` trên **mỗi peer**. `$server` là IP **máy S**, `$bind` là IP **của chính máy đang chạy lệnh**. Ví dụ ở VM, nhập `192.168.100.46` cho `$server` và `192.168.100.117` cho `$bind`; máy điều khiển phải dùng IP của nó. Hai mật khẩu dưới đây là mật khẩu của các file **trên peer**, không phải mật khẩu `rendezvous.p12` của S.

```powershell
$server = Read-Host 'Nhap IPv4 LAN cua S'
$bind = Read-Host 'Nhap IPv4 LAN cua may peer nay'
$certDir = "$env:USERPROFILE\lan-control-certs" # Nếu đã chọn thư mục khác ở bước 4, điền lại đúng đường dẫn đó.
$trustSecret = Read-Host 'Mat khau rendezvous-trust.p12' -AsSecureString
$peerSecret = Read-Host 'Mat khau peer.p12' -AsSecureString
$env:RENDEZVOUS_TRUSTSTORE_PASSWORD = [System.Net.NetworkCredential]::new('', $trustSecret).Password
$env:PEER_KEYSTORE_PASSWORD = [System.Net.NetworkCredential]::new('', $peerSecret).Password
$launchArgs = "--server=$server --bind=$bind --truststore=$certDir\rendezvous-trust.p12 --keystore=$certDir\peer.p12"
try {
    mvn "-Djavafx.args=$launchArgs" javafx:run
} finally {
    Remove-Item Env:\RENDEZVOUS_TRUSTSTORE_PASSWORD, Env:\PEER_KEYSTORE_PASSWORD
    $trustSecret.Dispose()
    $peerSecret.Dispose()
}
```

Nếu gọi Maven bằng đường dẫn đầy đủ, thay dòng `mvn ...` bằng `& $mvn ...`. Mặc định dùng `8443` cho RMI, `9443` cho kết nối trực tiếp, trần 5 FPS. Giữ nguyên khi chạy lần đầu.

1. Trên A, bấm **Chia sẻ màn hình**. Nếu hiện mã 8 chữ số, A đã xác thực và đăng ký được với S. Mã có hạn **120 giây**.
2. **Trong lúc A đang hiện mã**, trên B chạy `Test-NetConnection -ComputerName <IP-A> -Port 9443`, thay `<IP-A>` bằng IPv4 LAN của A. Thử trước khi A mở chia sẻ không xác nhận được gì về đường LAN. Nếu `False` dù listener đang mở, kiểm tra IP, bridge và firewall. Nếu mã hết hạn khi đang kiểm tra, tạo mã mới.
3. Trên B, nhập mã hiện tại và bấm **Kết nối**. Trên A bấm **Chấp nhận**. B bấm vào vùng ảnh, mở Notepad thường trên A và gõ `HELLO 123`. Dùng bố cục bàn phím US. Không bật quyền quản trị hay tắt UAC để thử input.
4. Giữ phiên mở, dừng **riêng RMI** bằng `Ctrl+C`. B bấm lại vùng ảnh để lấy focus, gõ `RMI OFF 123`; phiên đang chạy phải tiếp tục. Sau đó dừng chia sẻ và thử mở lại: khi RMI tắt, không ghép nối mới được. Bật lại RMI để thử tiếp. Dùng [phiếu nghiệm thu](acceptance.md) cho các bước đổi vai, mất kết nối khi còn giữ phím, DPI và đo FPS.

## 6. Lỗi đã gặp và cách xử lý

| Dấu hiệu | Xử lý |
| --- | --- |
| Dán URL vào CMD, báo `'https:' is not recognized` | Mở URL trong Edge hoặc trình duyệt, không chạy nó như lệnh CMD. |
| `java`, `javac` hoặc `mvn` báo `is not recognized` | Cài/đặt biến môi trường **trên máy đang báo lỗi**, rồi mở terminal mới. Cài trong VM không cấu hình host. Kiểm tra `where.exe java`, `where.exe mvn` và `mvn -version`. |
| CMD in nguyên `%JAVA_HOME%`; PowerShell gọi `\bin\keytool.exe` | `JAVA_HOME` chưa có ở terminal đó. Lấy `java.home`, cấu hình lại rồi mở PowerShell mới. Hoặc đặt `$keytool` bằng đường dẫn tuyệt đối tới `bin\keytool.exe` và kiểm tra bằng `Test-Path -LiteralPath $keytool -PathType Leaf`. Gọi file bằng `& $keytool`. |
| `keytool` không nhận dù Java chạy được | `java.exe` có thể đã vào Path nhưng `keytool.exe` chưa vào. Dùng đường dẫn đầy đủ. Host thử nghiệm đã dùng `C:\Program Files\Java\jdk-21\bin\keytool.exe`; không mặc định máy khác có cùng đường dẫn. |
| `mvn` thường thất bại nhưng `& $mvn ...` đã báo `BUILD SUCCESS` | Bản Maven gọi bằng đường dẫn đã build xong; gọi lại tên `mvn` vẫn lỗi nếu chưa vào Path. Host thử nghiệm có bản tạm ở `$env:TEMP\lan-control-tools\apache-maven-3.9.11\bin\mvn.cmd`; kiểm tra nó còn tồn tại trước khi dùng, không trông chờ thư mục tạm trên máy mới. |
| Gõ `$serverIp = Read-Host 192.168.211.1`, terminal chờ hoặc lưu chữ `a` | `Read-Host` chỉ hiện lời nhắc; nhấn `Ctrl+C` để thoát nếu đang chờ, rồi nhập IP **ở dòng trả lời**, hoặc gán trực tiếp như `$serverIp = '192.168.100.46'` nếu đã xác nhận đúng IP S. `192.168.211.1` lần thử là VMnet8/NAT; `192.168.119.1` là VMnet1/Host-only, không dùng để bind LAN. |
| VM ping `Request timed out` nhưng IPv4/mask/gateway phù hợp | Ping dùng ICMP; timeout không chứng minh bridge hỏng. Xác nhận VMnet0 trỏ đúng card vật lý rồi thử TCP **sau khi** S hoặc A mở cổng. Nếu VM có `169.254.x.x` hoặc thiếu gateway, kiểm tra DHCP, trạng thái Connected và bridge. |
| TCP `False` dù đã mở đúng vai | Xem đúng IP bind, cổng đang lắng nghe và Wi-Fi có cách ly thiết bị không. Nếu được phép, cấu hình rule inbound TCP `8443` trên S hoặc `9443` trên A (cả hai peer nếu đổi vai), chỉ **Private / Local Subnet** trên LAN tin cậy. Không tắt firewall, không mở port forwarding. Ethernet cùng router là lựa chọn thử khác khi Wi-Fi không cho phép bridge hoặc liên lạc ngang. |
| TCP `True` nhưng chứng chỉ không khớp hoặc không ghép được | TCP không kiểm chứng RMI/TLS. Kiểm tra SAN của S khớp IP hiện tại, truststore trên mỗi peer chứa đúng `rendezvous.crt`, và hai mật khẩu đúng file. Kiểm tra `--bind` là IP của peer, không phải IP S. Không bỏ kiểm tra TLS. |
| Sau khi dừng RMI, ứng dụng báo không kết nối được khi tạo/tra mã mới | Đây là hành vi **đúng** nếu phiên cũ vẫn truyền ảnh và điều khiển được. Chạy lại S để mở phiên mới. Nếu vẫn lỗi khi S đã lên, thử lại cổng `8443` và lấy mã mới. |
