# Changelog

## 4.0.3.PRE — Bản vá code 128
- Sửa kiểm tra chữ ký V4 và lịch sử signer trên thiết bị dùng chữ ký xoay vòng.

## 4.0.3.PRE — Turbo Sound
- Nâng PiperOS Tool lên versionCode 128; SDK và Services lên 1.0.5.PRE, versionCode 105.
- Thêm Turbo Sound trong Beta: preset, EQ 10 dải, bass boost và virtualizer.
- Các lệnh Turbo Sound được SDK cấp quyền theo từng thao tác và Services thực thi bằng Android AudioEffect; giữ nguyên API cũ và không báo hỗ trợ giả khi ROM không cho phép global audio effects.

## 4.0.2 — Bản chính thức
- Nâng PiperOS Tool lên versionCode 126; SDK và Services lên 1.0.4, versionCode 104.
- Sửa kiểm tra signer/lineage của APK cập nhật trên Android 16 và ROM OEM: đối chiếu lịch sử chứng chỉ do PackageManager đọc từ APK đích với bản đang cài.
- Sửa cập nhật từ Preview/Beta sang Stable: chọn bản ổn định ngay cả khi tên phiên bản thấp hơn, sau đó xác thực versionCode thực trong APK trước khi cho cài.
- Không ẩn nút cài sau khi tải chỉ vì tên kênh Stable thấp hơn tên Preview/Beta; vẫn chặn APK có versionCode thấp hơn.
- Cho phép chuyển kênh khi versionCode bằng nhau nhưng tên bản khác, đồng thời giữ xác minh package và signer/lineage.
- Giới hạn chiều cao khung LOG trong SDK và Services; log tự làm mới và cuộn riêng bên trong khung.

## 4.0.1.PRE — IPC/WorkManager
- Nâng PiperOS Tool lên versionCode 125; SDK và Services lên 1.0.3.PRE, versionCode 103.
- Nối IPiperOSTool vào Binder của Tool và Services; root API trả các sub-interface có phạm vi riêng cho Authentication, Browser, QR, Media, 2FA, Fake Map GPS, View Remote, ADB, Tệp tin và Trợ lý điện thoại.
- Chuyển các yêu cầu trạng thái/làm mới Trợ lý điện thoại qua IPiperPhoneAssistant; kiểm tra caller và signer ở broker lẫn host. Hành động chưa có backend bị từ chối rõ ràng.
- Thêm kiểm tra cục bộ định kỳ cho danh tính/chữ ký các thành phần qua WorkManager; Tool tiếp tục dùng WorkManager cho kiểm tra và tải cập nhật.
- WorkManager ghi nhận lỗi tạm thời và thử lại có giới hạn; không tự sửa mã nguồn, cài APK hoặc thay đổi dữ liệu ứng dụng.
- Giữ tác vụ nhắc giờ chính xác ngoài WorkManager vì lịch WorkManager không đảm bảo chạy đúng phút.

## 4.0.0 — Bản chính thức
- Thêm kiểm tra và xác minh chữ ký APK V4 cùng tệp `.idsig`; bộ cập nhật giữ xác minh V1/V2/V3/V3.1/V3.2 theo Android và signer lineage tương ứng.
- Đưa PiperOS SDK và PiperOS Services thành hai thành phần runtime bắt buộc cho Fake Map GPS, View Remote, ADB, Media, 2FA và Trợ lý điện thoại.
- Thêm dashboard SDK/Services, hiển thị health check, độ trễ, quyền hệ thống và log runtime; mở từ Cài đặt → Hệ thống, không tạo icon launcher.
- Đồng bộ các tab thường, lịch sử và tùy chọn trình duyệt cho tài khoản PiperOS có liên kết Google; hỗ trợ WebAuthn/passkey của WebView khi trình duyệt và website cho phép.
- Thêm liên kết kho SDK và Services trong trang Thông tin; bỏ mục Module PiperOS Tool.
- Hỗ trợ từ Android 11 (API 30); biên dịch theo Android 17 QPR2 (API 37.2).
- Nâng versionCode PiperOS Tool lên 124.

## 3.9.9.PRE — Bản xem trước (bản vá)
- Sửa luồng cài PiperOS SDK và PiperOS Services theo đúng thứ tự: sau khi cài SDK, kiểm tra lại rồi mới yêu cầu tải hoặc thiết lập Services nếu còn thiếu.
- Không hiển thị nút mở quyền/Tự khởi động nền cho thành phần chưa được cài đặt; chỉ hướng dẫn bật quyền cho dịch vụ đang được kiểm tra.
- Nâng versionCode lên 123.

## 3.9.8 — Bản chính thức
- Thêm Trợ lý điện thoại trong Beta: theo dõi ứng dụng người dùng chọn, cuộc gọi nhỡ, tin nhắn, lịch và thông báo.
- Bổ sung giờ nghỉ yên lặng, hàng đợi nhắc trong giờ nghỉ, thông báo thử, âm thanh và mẫu nhắc tùy chỉnh.
- Đồng bộ hồ sơ tài khoản PiperOS một lần để cá nhân hóa lời nhắc; tuổi được tính từ ngày sinh trên thiết bị.
- Sửa kiểm tra quyền thông báo để tính năng không gửi khi chưa được cấp quyền; khai báo phần cứng điện thoại là tùy chọn.
- Nâng versionCode lên 121.

## 3.9.7.PRE — Bản xem trước
- Sửa xác minh chữ ký cập nhật trên Android 17: kiểm tra lineage V3.2 classical và ML-DSA riêng, đồng thời vẫn buộc chúng nối với lineage signer chính của ứng dụng.
- Thêm mục tải lại APK phiên bản hiện tại từ GitHub, xóa bản lưu cũ và cho phép cài đè sau khi xác minh.
- Nâng versionCode bản vá lên 118 để người dùng 3.9.6.PRE và bản 3.9.7.PRE code 117 có thể cài phiên bản đã vá.
- Nếu bản 3.9.6.PRE trên Android 17 vẫn báo lineage mismatch trong updater cũ, cài APK này thủ công một lần; các lần cập nhật sau sẽ dùng bộ kiểm tra đã sửa.
- Cải tiến PiperOS Fake Map GPS: xác nhận trước khi chuyển khỏi tác vụ đang chạy, hiện tuyến dự kiến ngay, giới hạn 5 điểm qua và thêm lớp bản đồ Bình thường/Vệ tinh/Địa hình.
- Dùng Android Fused Location độ chính xác cao cho nút lấy vị trí hiện tại; tăng khả năng tương thích đầu ra mock GPS/Network/Fused cho ứng dụng nhận vị trí mô phỏng.
- Cập nhật giao diện Home và Thông tin với nền Aurora, thẻ liên hệ và biểu tượng mới; đồng bộ màu chủ đề, màu nhấn và cửa sổ nổi.
- Loại bỏ đăng nhập/liên kết số điện thoại và các font VT323/Silkscreen; sửa kiểm tra chứng chỉ và nhận diện quảng cáo/mua trong ứng dụng trong phần phân tích APK.
- Nâng versionCode lên 117.

## 3.9.6.PRE — Bản xem trước
- Sửa luồng đăng nhập sau cập nhật và tách riêng kiểm tra cập nhật ổn định khỏi BETA/PREVIEW.
- Bổ sung kiểm tra chữ ký APK V1, V2, V3, V3.1 và V3.2 lai cho Android 17; tiếp tục xác minh fallback phù hợp trên Android cũ.
- Làm mới trang Thông tin với nền màu chuyển động trên HomeActivity, thẻ phù hợp chủ đề sáng/tối và tiêu đề nằm trong cùng luồng cuộn để vuốt nhanh cũng cuộn tiêu đề tự nhiên.
- Hiển thị trạng thái tải khi kiểm tra cập nhật GitHub và đồng bộ màu chữ/trạng thái theo chủ đề.
- Nâng versionCode lên 116.

## 3.9.4.PRE — Bản xem trước
- Nâng versionCode lên 112.

## 3.9.3.PRE — Bản xem trước
- Gỡ hoàn toàn PiperOS SetEdit và PiperOS Data Transfer khỏi ứng dụng, gồm màn hình, thẻ Beta, khai báo, chuỗi dịch và mã phụ trợ không còn sử dụng.
- Nâng versionCode lên 111.

## 3.9.2.PRE — Bản xem trước
- Mặc định dùng ngôn ngữ thiết bị; vẫn có thể chọn Tiếng Việt hoặc English trong Cài đặt.
- Tự xóa thông báo ADB đã kết nối khi người dùng tắt PiperOS ADB.
- Thêm kiểm tra trạng thái Dịch vụ Google Play trong trang Info.
- Tạm đóng PiperOS SetEdit và PiperOS Data Transfer trong Beta; thêm hai tab App/Game có thể vuốt chuyển.
- Đồng bộ màu tab Beta và thông báo Game theo giao diện sáng/tối; cập nhật biểu tượng và màu PiperOS View Remote.
## 3.9.1.PRE — Bản xem trước
- Cập nhật thông tin liên hệ Facebook theo nội dung mới từ dự án Preview.
- Thay biểu tượng phát ngẫu nhiên trong PiperOS Media bằng `random.png` đã chọn ở dự án Preview.
- Chuyển PiperOS View Remote và PiperOS ADB từ trang Beta sang trang chủ.
- Thêm thẻ thông báo V4.0.0.PRE NEW trong cửa sổ Window; chạm thẻ để xem nội dung thay đổi dự kiến.
- Rút gọn lịch sử offline của trang Có gì mới, chỉ giữ từ 3.8.3.PRE — phiên bản cũ nhất còn trên trang Releases — đến hiện tại.
- Nâng versionCode lên 109.

## 3.9.0.BETA — Bản thử nghiệm
- Chuyển các thay đổi giao diện và điều hướng từ dự án Preview sang bản chính: tiêu đề theo từng trang nằm ở Activity Home, cửa sổ Window dùng menu cấu hình, và cập nhật các trang Home, Apps, Beta, Settings, Info.
- Tích hợp đầy đủ xử lý JSON cho Welcome, đăng nhập, đăng ký, khóa bảo mật, quên mật khẩu và xác thực điện thoại; giữ các activity Kotlin và renderer cần thiết.
- Đưa `auth.json`, JSON màn hình và `window.json` vào nhánh chính; app lấy cấu hình từ repo chính thức `Phi574/PiperOSTool-Android`.
- Chuyển phần lịch sử thiết bị, đổi mật khẩu và quản lý liên kết vào menu bảo mật theo cấu hình Window.
- Nâng versionCode lên 108.

## 3.9.0.PRE — Bản xem trước
- Chuyển Welcome, đăng nhập, đăng ký, khóa bảo mật, quên mật khẩu và xác thực điện thoại sang giao diện JSON do `config/auth.json` và từng file màn hình quản lý.
- Tải cấu hình từ GitHub, lưu cache và dùng JSON đóng gói trong app khi offline hoặc GitHub không phản hồi; giữ nguyên xử lý Firebase trong Kotlin.
- Tài khoản đã đăng nhập tiếp tục dùng luồng phiên và khóa cục bộ khi offline. Khách chưa đăng nhập gặp màn hình PiperOS có dấu chấm than và thông báo kiểm tra mạng.
- Nâng versionCode lên 107.

## 3.8.9 — Bản chính thức
- Phát hành ổn định các cải tiến PiperOS Data Transfer, PiperOS Media và PiperOS 2FA đã được kiểm tra ở bản 3.8.9.beta.
- Nâng versionCode lên 106 để nâng cấp tuần tự từ 3.8.9.beta.
## 3.8.9.beta — Bản thử nghiệm (BETA)
- Làm mới PiperOS Data Transfer theo giao diện hiện đại, tách màn hình tiến trình truyền và màn hình quản lý dữ liệu đã nhận.
- Dùng Photo Picker để chọn ảnh/video từ album; giữ nguyên lựa chọn trước khi mở bộ chọn khác, đồng thời cho xem trước và bỏ từng mục trước khi gửi.
- Hiển thị icon ứng dụng cùng tên gói và dung lượng APK trong bộ chọn ứng dụng; màn dữ liệu nhận chia nhóm ứng dụng, ảnh, video và tệp khác.
- Tiến trình truyền hiển thị trạng thái, phần trăm và dung lượng theo từng mục lẫn toàn phiên; sau 10 giây không chạm chỉ còn chữ PiperOS Data Transfer trên nền đen.
- Thiết kế lại PiperOS Media theo giao diện PiperOS hiện đại, hỗ trợ màu sáng/tối đồng nhất, bố cục thẻ mới và thanh điều khiển rõ ràng hơn; màn xem ảnh/video cũng dùng thanh tiêu đề và màu hệ thống đồng bộ.
- Chuyển PiperOS 2FA sang layout XML riêng, thêm thanh tiêu đề an toàn theo vùng status bar, thẻ giới thiệu, nhóm nút nhập/xuất và nút thêm nổi.
- Làm mới thẻ mã OTP với bố cục phân cấp, hiển thị thuật toán/số chữ số/chu kỳ, mã dễ đọc và thao tác làm mới/xóa gọn hơn; giữ nguyên đồng bộ Firebase, TOTP/HOTP/Steam, quét QR, nhập/xuất QR và JSON.
- Nâng versionCode lên 105.

## 3.8.8.PRE — Bản xem trước
- Thêm PiperOS Data Transfer vào trang Beta và mục Công cụ PiperOS trong Info.
- Chuyển nhiều tệp, ảnh, video, tài liệu và APK qua cùng mạng; hỗ trợ quét thiết bị, ghép bằng QR có khóa ngẫu nhiên hoặc nhập IP rồi xác nhận cùng mã sáu số.
- Có thể chọn ứng dụng đã cài có một APK cơ sở để gửi dưới dạng APK; ứng dụng dùng split APK cần cả bộ và chưa được đóng gói trong bản này.
- Thêm tạo điểm phát Wi‑Fi cục bộ, Turbo điều chỉnh khối truyền, tiến trình làm mờ màn hình sau 10 giây và trở lại giao diện sáng khi chạm.
- Mã hóa phiên bằng ECDH P‑256, HKDF‑SHA256 và AES‑GCM; tệp nhận được giữ trong vùng chờ riêng, chỉ nhập sau khi hoàn tất và được người dùng chọn thư mục đích.
- Hỗ trợ mở trình cài Android cho APK đã nhận, cài lần lượt hoặc chọn từng APK, rồi kiểm tra phiên bản gói đã cài.
- Giới hạn Android: chưa hỗ trợ cáp USB‑C trực tiếp, dữ liệu riêng app khác, mật khẩu Wi‑Fi lưu, SMS/lịch sử gọi tự động, danh bạ/lịch tự động. Những mục này cần API/vai trò hệ thống riêng; ứng dụng không xin quyền rộng để giả lập khả năng đó.
- Nâng versionCode lên 103.

## 3.8.7.PRE — Bản xem trước
- Thiết kế lại PiperOS SetEdit thành một danh sách cuộn duy nhất; chọn System, Secure, Global Settings hoặc nhóm thuộc tính từ menu gọn.
- Tạo và quản lý nhiều mốc sao lưu Settings, xem chi tiết hoặc xóa từng mốc; khôi phục bằng cách so sánh và chỉ hoàn tác các khóa khác biệt, đồng thời tự lưu trạng thái hiện tại trước khi khôi phục.
- Kiểm tra lại các quyền còn thiếu mỗi lần mở ứng dụng; bổ sung Quản trị viên thiết bị và điều hướng từng quyền đỏ tới đúng màn hình cấp quyền của Android.
- Gỡ PiperOS Family khỏi trang Beta.
- Sửa khai báo AccessibilityService để Android bind được dịch vụ điều khiển; giữ đăng ký sự kiện trợ năng tối thiểu thay vì đặt về 0 khi chạy.
- Tính tọa độ chạm theo kích thước màn hình thật và giới hạn điểm chạm trong vùng hiển thị, giúp cử chỉ từ xa khớp trên các thiết bị và hướng màn hình.
- Nâng versionCode lên 102.

## 3.8.6.PRE — Bản xem trước
- Thêm PiperOS SetEdit để tìm kiếm, thêm, sửa, xóa và sao lưu/hoàn tác System, Secure, Global Settings; danh sách hiển thị gọn theo hai cột tên khóa và giá trị. Android Properties, Java Properties và Linux Environment được hiển thị chỉ đọc.
- Thêm trạng thái và công tắc cấp quyền `shell_commands` trong PiperOS ADB, kèm cảnh báo rủi ro cho Secure/Global Settings và xác nhận trước khi khôi phục toàn bảng.
- Thêm xác nhận lưu theo giao diện PiperOS và chức năng khôi phục các khóa SetEdit đã chỉnh về giá trị trước lần sửa đầu tiên.
- Sửa thông báo ghép đôi PiperOS ADB để dọn trạng thái xác minh/loading khi Android đã cấp quyền; bổ sung PiperOS 2FA và PiperOS SetEdit vào Công cụ PiperOS trong trang Info.
- Bật quản lý liên kết đăng nhập Firebase: xem provider đang liên kết và thêm Google vào tài khoản email.
- Sửa khoảng đệm vùng an toàn trên trang Đổi mật khẩu để nội dung không chạm thanh trạng thái.
- Nâng versionCode lên 101.

## 3.8.5.PRE — Bản xem trước
- Tích hợp Firebase Cloud Messaging để nhận thông báo từ Firebase khi app chạy nền và xử lý thông báo/tải trọng dữ liệu khi app đang mở.
- Thêm Firebase In-App Messaging để hiển thị chiến dịch trong ứng dụng dựa trên Analytics.
- Bật Firebase Performance Monitoring để đo thời gian khởi động, hiển thị màn hình và yêu cầu mạng HTTP/S.
- Tự đăng ký và cập nhật Firebase Installation ID (FID) theo API FCM hiện hành; tiếp tục dùng quyền thông báo hiện có trên Android 13 trở lên.
- Nâng versionCode lên 100.

## 3.8.4 — Bản chính thức
- Cập nhật icon ứng dụng theo thiết kế mới, thu nhỏ và căn giữa hình trong nền launcher để hiển thị cân đối hơn.
- Bổ sung biểu tượng đơn sắc cho themed icons trên Android hỗ trợ.
- Nâng versionCode lên 99 để cập nhật trực tiếp từ bản 3.8.3.

## 3.8.3 — Bản chính thức
- Phát hành ổn định các cải tiến và bản vá đã có trong 3.8.3.Beta.
- Cập nhật icon ứng dụng PiperOS Tool.
- Nâng versionCode lên 98 để cập nhật từ 3.8.3.Beta.


## 3.8.3.Beta — Bản Beta
- Gồm các bản vá 3.8.3.PRE: mô tả thẻ tính năng, lịch sử thiết bị đăng nhập riêng và đổi mật khẩu Firebase.
- Cập nhật giới hạn gửi email đặt lại mật khẩu: tối đa 3 email trong 24 giờ cho mỗi tài khoản trên thiết bị.
- Nâng versionCode lên 97 để cập nhật từ 3.8.3.PRE.

## 3.8.3.PRE — Bản xem trước
- Thêm mô tả ngắn cho PiperOS Browser, PiperOS Fake Map GPS và PiperOS QR trên trang chủ.
- Tách lịch sử thiết bị thành thẻ riêng trong trang Mật khẩu bảo mật.
- Bổ sung luồng đổi mật khẩu qua Firebase Auth, xác minh mật khẩu hiện tại và kiểm tra đủ chính sách mật khẩu Firebase.
- Thêm gửi email đặt lại mật khẩu cho tài khoản đang đăng nhập, giới hạn tối đa 3 lần trong 24 giờ trên thiết bị.
- Nâng versionCode lên 96 để cập nhật từ 3.8.2.
