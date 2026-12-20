# Theo dõi ảnh trong bảng nổi

Từ v0.13.85, nút ảnh trên bảng nổi mở hộp **Ảnh** cạnh bảng, đặt giống hộp danh sách việc: bên phải hay trái bảng nếu đủ chỗ, không thì dưới hay trên bảng. Hộp đi theo khi kéo bảng; bảng thu gọn thì hộp giữ chỗ cũ. × đóng hộp. Hộp tự cập nhật khoảng mỗi 0,75 giây và giữ chỗ đang cuộn.

Hộp hiện tối đa 30 ảnh gần nhất của lượt, mới nhất ở trên, hai ảnh một hàng (ba ảnh khi hộp rộng từ 420 dp). Dưới mỗi ảnh là tên dễ đọc như **violet-1, violet-2** và phần đã chụp; đầu hộp ghi tổng số ảnh của lượt. Không hiển thị URL hoặc đường dẫn lưu trữ. Tên được đánh số riêng theo tướng và lượt, lưu cố định trong nhật ký; xóa một ảnh không đổi số của ảnh sau. Đây là tên hiển thị trong hộp, giữ cấu trúc file gốc để tương thích thư viện và macro. Số thứ tự dùng chung cho ảnh chụp và ảnh gốc nhập từ Pictures, theo thứ tự bắt đầu ghi vào app. Ảnh Pictures có thể được nhập chậm hơn thao tác Sure; đây là thứ tự ghi thực tế, không phải ước tính tổng số quân.

Ảnh chưa xem được hiện chữ trạng thái thay cho ảnh:

- **Đang lưu**: đã bắt đầu ghi file, chưa xác nhận xong.
- **Đã lưu trong app**: file đã ghi và có dữ liệu; ảnh chụp được ghi qua file tạm rồi đổi tên.
- **Lưu thất bại / Lưu bị gián đoạn**: thao tác ghi lỗi hoặc dịch vụ trước bị ngắt.
- **File đã bị xóa hoặc di chuyển**: file từng lưu thành công không còn ở vị trí đã ghi.

Chân hộp có hai dòng cố định: việc lượt đang làm, ảnh gốc đã chép/đang chờ Pictures, tiến độ ghi ZIP và trạng thái Drive/ChatGPT của lượt. Thời gian chạy và còn lại nằm trên bảng nổi, không lặp ở hộp. Ghi ZIP và đọc lại thành công vẫn là **chờ Drive xác nhận**, chưa phải đã tải lên cloud.

Nhật ký lưu bền 120 mục gần nhất trong bộ nhớ riêng của app, bắt đầu từ phiên bản này; không quét và suy đoán thứ tự của các bộ ảnh cũ. Nhật ký không chứa tài khoản hoặc câu lệnh ChatGPT, không đưa vào ZIP xuất dữ liệu. Đọc nhật ký và tạo ảnh thu nhỏ chạy nền, giới hạn kích thước ảnh thu nhỏ. Cả hai bảng tự ẩn và không nhận chạm khi macro chạm game hoặc chụp màn hình. Về app/Đóng bảng điều khiển cũng đóng hộp ảnh. Mở hộp bên cạnh (danh sách việc, Cài đặt) thì hộp ảnh đóng, và ngược lại. Xoay màn hình đặt lại hộp cạnh bảng.

Kiểm thử Android gồm ghi ảnh thật bằng worker, kiểm tra file và dung lượng, thứ tự nhật ký, trạng thái lỗi/gián đoạn/file bị xóa, mở/đóng bảng, cập nhật trực tiếp, xoay màn hình và ẩn/hiện trong thao tác chạm game. Các tích hợp Drive/ChatGPT vẫn cần kiểm tra trên thiết bị thật như mô tả trong AFTER_RUN.md.

Từ v0.12.0, bấm ảnh thu nhỏ hoặc dòng ảnh đã lưu để mở khung xem lớn ngay trên game. Khung nạp bản lớn từ file gốc ở luồng nền, không phóng lớn bản thumbnail. Dùng icon phóng to/thu nhỏ, chụm hai ngón hoặc chạm đúp để phóng to (tối đa 6×), kéo để xem phần khác; × quay lại hộp ảnh. Từ v0.13.85 ảnh phủ cả màn hình, kể cả phần cạnh camera; các nút nằm trên ảnh, tránh camera và thanh hệ thống: thanh trên (×, "3 / 12", tên, thu nhỏ, phóng to, sao chép) trên một dải tối và ‹ › hai bên; chạm một lần vào ảnh để ẩn hay hiện các nút. ‹ › đi theo thứ tự trong hộp ảnh, mới nhất là ảnh 1. File không còn đọc được có thông báo riêng. Khung xem cũng tự ẩn khi macro chụp/chạm game; đóng cùng bảng hoặc khi xoay màn hình. Giới hạn giải mã ảnh 4096 px mỗi cạnh và khoảng 6 triệu pixel để tránh giữ ảnh quá lớn trong RAM.

Ước lượng thời gian dùng lại RunTimes: chỉ học các lượt hoàn tất trọn vẹn, không bị dừng/tạm dừng/lỗi, theo đúng cấu hình macro (tướng/mục chọn/tốc độ/tải ảnh/mở game). Lưu tối đa 8 thời lượng gần đây cho mỗi cấu hình và trộn dần theo các lượt mới. Thời gian chạy đã có trong run.json; ước lượng lưu trong preferences để dùng lại sau khi mở app hoặc tạo lượt mới. Bảng nổi ghi tổng dự kiến trước khi chạy và thời gian còn lại khi chạy; cấu hình chưa có dữ liệu thì không ghi, không đoán tổng quân Cờ hay hiển thị phần trăm. Ước lượng này dành cho thao tác thu thập, không bao gồm chờ Pictures/Drive/ChatGPT sau lượt.

Kiểm thử bổ sung: tên violet-1/2/3 và số không đổi sau xóa ảnh, mở ảnh lớn và phóng to/thu nhỏ, đóng về bảng, ẩn khung xem trong screenshot, không lộ đường dẫn trong dòng lịch sử, lưu/đọc lại thời gian cho đúng cấu hình tác vụ và hiển thị ước lượng đã học.

Từ v0.13.0, popup chỉ đọc ảnh có đúng run ID của lượt đang chạy/đang tiếp tục. Không còn lấy ảnh lượt cũ làm mặc định khi chưa có lượt mới. Tạo lượt mới hoặc đổi tác vụ xóa nội dung/chọn ảnh của popup; ảnh cũ vẫn ở thư viện app. Chụp riêng khi chưa có lượt dùng một phiên riêng mới, không gom toàn bộ lịch sử chụp thủ công trước đó.

Khung xem lớn có **‹ ›** và bộ đếm; vuốt ngang khi ảnh ở mức vừa khung để đổi nhanh. Khi đang phóng to, thao tác kéo dùng để xem chi tiết. Ảnh trong khung chỉ thuộc lượt của popup lúc mở. Chuyển ảnh nhanh bỏ qua các yêu cầu giải mã đã cũ.

Icon **sao chép** tạo một bản ảnh trong cache riêng rồi đưa URI ảnh vào clipboard hệ thống để dán trong ứng dụng hỗ trợ dán ảnh. FileProvider không công khai thư mục ảnh riêng, chỉ cấp quyền đọc URI bản cache thông qua clipboard. Giữ nguyên bytes và loại ảnh, dọn bản cache quá 24 giờ khi sao chép tiếp. Chưa bảo đảm mọi ứng dụng nhận đều hỗ trợ dán ảnh; kiểm thử CI có ứng dụng nhận ở UID khác đọc và đối chiếu bytes.

**Chọn** hoặc nhấn giữ một ảnh bật chọn ảnh (đầu hộp ghi "Đã chọn N"), **Tất cả** chọn ảnh đang hiển thị, **Lưu ZIP** dùng lại MainActivity → bộ chọn nơi lưu → FileJob/ZipFiles. Tác vụ đang chạy được tạm dừng trước khi chọn nơi lưu; chờ thao tác chụp/ghi đang dở hoàn tất. ZIP chỉ gồm ảnh đã chọn, giữ đường dẫn thư viện; không tự thêm toàn bộ lượt hoặc ảnh các lượt trước. File mất/chưa lưu xong không chọn được. Đóng bảng kết thúc lựa chọn, xoay màn hình giữ lựa chọn trong cùng lượt.

Khắc phục tab văn bản Cờ bị kết thúc sớm: tăng vùng kiểm tra tới mép dưới và lấy mẫu dày hơn, đếm thay đổi cục bộ của chữ thay vì chỉ lấy trung bình màu nền; trừ biến thiên độ sáng đồng loạt để tránh lưu lặp do hiệu ứng. Kiểm thử từ ảnh Thắng & thua vòng đấu trong ZIP người dùng, mô phỏng dịch chữ nhẹ, và kiểm tra reader lưu trang 2 trước khi đánh dấu xong tab. ZIP được gửi chỉ có ba ảnh đầu của ba tab, không kèm log hoặc ảnh sau cuộn, nên cần chạy một lượt mới trên game thật để xác nhận phần cuối được chụp đủ.
