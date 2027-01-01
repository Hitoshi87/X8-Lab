# Kết quả kiểm thử X8 Lab 0.1.0

## Môi trường và phạm vi

- Build trên macOS Apple Silicon với JDK 17, Android SDK 36, Build Tools 36.0.0 và NDK r29. APK arm64-v8a, minSdk 29, targetSdk 36. Đã xác minh chữ ký APK v3 bằng apksigner. Đây là khóa thử cục bộ.
- Chạy trên máy ảo AOSP và điện thoại Sony Xperia 5 V SO-53D. Cả hai dùng Android 15 ARM64, API 35, trang nhớ 4096 byte và SELinux Enforcing. Ứng dụng chạy dưới UID ứng dụng thông thường. ADB phục vụ cài đặt, chép gói, điều khiển bài thử và đọc kết quả. X8 Lab không cần quyền ADB để chạy.
- Chưa thử Android khác API 35, trang 16 KiB hoặc dịch vụ tệp từ xa. ZIP 8,22 GB được kiểm tra bằng chính Firmware.java trên JVM. Trên Android đã thử gói .x8 qua trình chọn tệp.

## Sony SO-53D

Máy thật [Xperia 5 V SO-53D](https://www.docomo.ne.jp/binary/pdf/support/manual/SO-53D_J_syousai_13.pdf) báo SoC SM8550, kernel 5.15.189 và ABI arm64-v8a. Kiểm tra bằng APK 0.1.0 có SHA-256 `90ed6e2ac5c7643ab3e01bbbe0fd52e9df3e13b0ac1b1a5842277427f6c88db1`. Gói PKB110-A90.x8 trên điện thoại khớp SHA-256 với bản trên máy tính.

| Thao tác trên điện thoại | Kết quả |
|---|---|
| Cài mới, chọn PKB110-A90.x8 trong Tệp đã tải xuống | 1/1 đạt |
| Bấm Chạy thử lại liên tiếp | 3/3 đạt |
| Dừng hẳn X8 Lab, mở lại với tiến trình mới và chạy thử từ tệp đã nhập | 1/1 đạt, không phải chọn lại tệp |

Trong cả năm lần, app xác nhận shell của ROM và giao dịch Binder giữa hai tiến trình thử nghiệm. Nhật ký sau khi mở lại có `ro.product.device=OP5A3DL1`, `ro.build.display.id.show=PKB110_15.0.0.860(CN01)`, `ro.build.version.sdk=35` và `Binder check • exit 42`. Kiểm tra danh sách tiến trình sau khi chạy chỉ còn ứng dụng chính trong nhóm tiến trình thử. Không dùng root, không flash ROM. Bài thử chưa bao gồm khởi động framework hoặc màn hình chính ColorOS.

## Nhật ký máy ảo AOSP

[Ảnh kết quả](emulator.png) · [Ảnh nhật ký trong app](emulator-log.png)

| Kiểm tra | Kết quả |
|---|---|
| Tải OTA PKB110 CN A.90 | 8.212.243.836 byte. MD5 90de6ca1ce7dbbc15a1dc4c5fb98601b khớp máy chủ. |
| Cấu trúc OTA, mã thao tác và dữ liệu thật | 3 bài kiểm thử Python đạt. Có 47 phân vùng. |
| Tạo gói riêng từ 7 khối | 9.795.876 byte. SHA-256 cd686d9b08a5e9291e7037c22ca80d0060fb8ecd38b3914af4c01d82ecd5dc42. |
| Đọc ZIP và .x8 bằng lớp nhập liệu của app | Cả hai khớp SHA-256 của tám tệp được lưu, dùng heap JVM tối đa 96 MiB khi thử. |
| Đổi một byte trong khối cuối hoặc cắt cụt gói | Cả hai đều bị từ chối. |
| Chọn .x8 trên Android, chạy thử lại ba lần | Mỗi lần đều có kết quả shell và Binder đạt. Không thấy broker hoặc tiến trình thử còn lại sau khi xong. |
| Khởi động ColorOS, đồ họa, cuộc gọi, ứng dụng và HAL thật | Chưa triển khai. |

Phần trích từ kết quả thật của phiên kiểm thử

```text
shell=@(#)MIRBSD KSH R59 2020/10/31 Android
ro.product.device=OP5A3DL1
ro.build.display.id.show=PKB110_15.0.0.860(CN01)
ro.build.version.security_patch=2025-09-01
ro.build.version.sdk=35
Binder check • exit 42
```

Bài thử ban đầu có cảnh báo thiếu cấu hình linker và không đọc được liên kết tệp đang mở. Phiên bản cuối tạo cấu hình cho môi trường tối thiểu và ánh xạ chỉ đọc /proc/self/fd của chính tiến trình. Nhật ký cuối không còn hai cảnh báo.

## Thử lại trên thiết bị phát triển

Sau khi biên dịch theo README, chọn đúng thiết bị thử bằng ANDROID_SERIAL. Nếu chưa có gói riêng, tạo bằng công cụ ota.py.

```sh
adb -s "$ANDROID_SERIAL" install -r build/X8-Lab-debug.apk
adb -s "$ANDROID_SERIAL" push firmware/PKB110-A90.x8 /sdcard/Download/
adb -s "$ANDROID_SERIAL" shell am start -n org.x8lab/.MainActivity
```

Mở trình chọn tệp trong app, chọn Tải xuống và PKB110-A90.x8. Kiểm tra chuỗi build, SDK và Binder. Sau khi bấm **Chạy thử lại** phải xuất hiện cùng kết quả. Nếu có lỗi, ghi lại bước lỗi cùng model máy chủ, phiên bản Android, cỡ trang và thông báo trên màn hình. Không đưa tệp ROM, khóa ký hoặc thông tin riêng của thiết bị vào báo cáo.
