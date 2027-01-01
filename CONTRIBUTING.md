# Đóng góp cho X8 Lab

Vấn đề gần nhất là chạy được servicemanager và một dịch vụ mẫu qua libbinder trong môi trường khách Android 15. Các đầu việc độc lập khác gồm thử thêm điện thoại ARM64 có trang nhớ 16 KiB, đo bộ nhớ khi nhập OTA và lập danh sách dịch vụ khởi động cần phần cứng OPPO. Xem [lộ trình](docs/architecture.md).

- Gửi thay đổi nhỏ, nêu rõ máy chủ, ROM khách, bước tái hiện và tiêu chí thành công. Đánh dấu riêng kết quả chạy trên máy ảo và máy thật.
- Chạy `python3 tests/test_ota.py`, biên dịch APK và thử trên thiết bị phát triển khi có thể. Nếu sửa bộ đọc ảnh, kiểm tra cả gói hợp lệ và gói hỏng bằng [hướng dẫn](README.md).
- Phiên bản OTA khác cần hồ sơ riêng. Giữ kiểm tra mã băm của các khối và tệp đầu ra. Không suy ra tương thích chỉ từ tên máy.
- Chỉ chia sẻ mã, chỉ mục và nhật ký đã bỏ thông tin riêng. Không gửi firmware, .x8, tệp ứng dụng đã trích, ảnh phân vùng, khóa thử hoặc dữ liệu người dùng.
- Giữ thông báo bản quyền của các thành phần và ghi rõ thay đổi với mã bên thứ ba. Với lỗi liên quan đến dữ liệu riêng, tránh đưa tệp chứa thông tin thiết bị lên diễn đàn công khai.
