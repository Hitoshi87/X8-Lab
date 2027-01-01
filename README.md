# X8 Lab

## Cài bản 0.2.1 có sẵn ColorOS

**[Tải APK ARM64 từ GitHub Releases](https://github.com/Hitoshi87/X8-Lab/releases/download/v0.2.1/X8-Lab-0.2.1-arm64.apk)** · [Thông tin bản thử và SHA-256](https://github.com/Hitoshi87/X8-Lab/releases/tag/v0.2.1)

Tải một APK khoảng 2,09 GB, cài đặt, mở **X8 Boot Lab** và chọn **Launch OPPO Find X8 (Fullscreen)**. Bản này đã tích hợp bốn gói A.90, không cần ADB, root hay chép thêm ROM. Nên còn ít nhất 10 GB trống. Lần đầu app kiểm tra và giải nén dữ liệu. Đã thử trên máy ảo Android 15 ARM64 với trang nhớ 4 KiB. Đây là môi trường thử nghiệm trong một UID, chỉ dùng dữ liệu thử. Không thay thế hệ điều hành điện thoại.

Để tự tạo APK gộp, chuẩn bị bốn gói theo [hướng dẫn](docs/boot-lab.md) và chạy `sh build-boot-lab.sh --standalone`. Lệnh mặc định vẫn tạo bản debug không kèm firmware. Các tệp nhị phân của bên thứ ba trong bản gộp chịu điều khoản riêng.

Bản thử mã nguồn mở chạy một phần ColorOS của OPPO Find X8 nội địa Trung Quốc trong ứng dụng Android ARM64. Phiên bản 0.1.0 chạy shell thật của ROM, đọc hai tệp thuộc tính và kiểm tra Binder riêng giữa hai tiến trình. Để thử màn hình chính, dùng ứng dụng riêng **[X8 Boot Lab 0.2.0-dev](docs/boot-lab.md)**.

[Phân tích Droidmony và thiết kế](docs/architecture.md) · [Kết quả kiểm thử](docs/testing.md) · [47 phân vùng](docs/partitions.tsv) · [Đóng góp](CONTRIBUTING.md)

<img src="docs/emulator.png" alt="X8 Lab trên trình giả lập Android 15, shell và Binder đã chạy" width="315">

## Nhánh thử nghiệm 0.2.0-dev

[X8 Boot Lab](docs/boot-lab.md) đã vào **màn hình chính ColorOS 15 của Find X8 PKB110 bản Trung Quốc** trên Sony Xperia 5 V (SO-53D) và máy ảo ARM64, cùng chạy Android 15, trang nhớ 4 KiB. Máy khách tự báo `sys.boot_completed=1`. Ứng dụng dùng các thành phần chọn lọc từ A.90 cùng đồ họa phần mềm. Một số dịch vụ phần cứng được mô phỏng.

1. [Biên dịch và chuẩn bị dữ liệu](docs/boot-lab.md#tạo-dữ-liệu-thử-trên-máy-phát-triển) từ firmware của bạn. Chọn **Import ROM Bundles (No ADB)** với bốn tệp `screen.zip`, `framework.zip`, `services.zip`, `audio.zip` hoặc dùng công cụ ADB. Bản này chưa nhập trực tiếp OTA 8 GB.
2. Dùng **Run 60s Diagnostic Trial** để kiểm tra khởi động với dữ liệu tạm. Dùng **Launch OPPO Find X8 (Fullscreen)** để giữ dữ liệu khách giữa các lần chạy. Dừng phiên bằng nút Stop trước khi thoát.
3. **First-Time Setup** yêu cầu vùng dữ liệu khách trống. **Reset Guest Data** xóa ứng dụng, tệp và cài đặt đã lưu trong ColorOS sau khi bạn xác nhận.

Đây là bản phát triển có quyền mạng. Các tiến trình khách dùng chung UID ứng dụng trên máy chủ. Chỉ thử với dữ liệu giả và APK tin cậy. Không nhập tài khoản cá nhân. Để thử camera sau, cấp quyền cho X8 Boot Lab, bật **Enable camera for next session**, mở toàn màn hình rồi bấm **Cam** ở thanh điều hướng. X8 Camera là ứng dụng riêng chạy trong ColorOS. Mạng và âm thanh còn thử nghiệm. Xem [phạm vi và cách kiểm tra](docs/boot-lab.md#kết-nối-âm-thanh-và-camera). Gói mã nguồn không kèm firmware, ảnh vendor, log riêng hay khóa ký. Không flash các tệp này lên điện thoại.

## Thử bản 0.1.0 trên điện thoại

1. Dùng Android ARM64. APK đặt phiên bản tối thiểu Android 10. Shell và Binder đã chạy trên Sony Xperia 5 V (SO-53D) và máy ảo AOSP, cùng dùng Android 15 và trang nhớ 4 KiB. Xem [phạm vi kiểm thử](docs/testing.md).
2. Cài `build/X8-Lab-debug.apk` do bạn tự biên dịch hoặc dùng bản thử cục bộ. Chép **một** trong hai tệp vào thư mục Tải xuống của điện thoại.
   - `firmware/PKB110-A90.x8` khoảng 9,8 MB, tiện nhất để thử. Đây là dữ liệu trích từ firmware, chỉ dùng cục bộ.
   - `firmware/PKB110_15.0.0.860_CN01_A90.zip` khoảng 8,22 GB. Cần lưu dưới dạng tệp có thể đọc tại vị trí bất kỳ. Một số dịch vụ đám mây chỉ cung cấp luồng tuần tự.
3. Mở **X8 Lab → Chọn tệp ROM**. Đợi kết quả, rồi bấm **Xem nhật ký**. Khi chạy lại, app kiểm tra các tệp đã lưu trong thư mục riêng. Dùng chức năng xóa dữ liệu ứng dụng của Android nếu muốn dọn bộ tệp thử.

App không xin quyền mạng, không yêu cầu root và không ghi phân vùng. Chỉ mở ROM bằng trình chọn tệp trong X8 Lab. Không đưa gói vào công cụ cập nhật hoặc flash điện thoại. Hãy sử dụng firmware có nguồn gốc rõ ràng. Runtime là lớp tương thích trong quyền ứng dụng, không phải ranh giới cách ly cho mã không tin cậy.

## ROM thử nghiệm

Chỉ có hồ sơ cho **PKB110_15.0.0.860(CN01)**, A.90, OP5A3DL1, Android 15 / SDK 35. Model [Find X8 bản Trung Quốc](https://www.oppo.com/cn/smartphones/series-find-x/find-x8/specs/) khác [CPH2651 quốc tế](https://www.oppo.com/en/smartphones/series-find-x/find-x8/specs/). Mã máy này chỉ ROM khách. Điện thoại chạy X8 Lab không bắt buộc là OPPO.

- [Danh mục PKB110](https://findmyrom.com/devices/oppo-op5a3dl1) và [trang A.90](https://yun.daxiaamu.com/OPPO_Roms/OPPO%20Find%20X8/ColorOS%20PKB110_15.0.0.860%28CN01%29%20A.90/).
- [Địa chỉ CDN đã dùng để lấy OTA](https://gauss-componentotacostmanual-cn.allawnfs.com/remove-76a62ebc1bbc206bffe0fa1dd730d204/component-ota/25/08/27/f5ad8b9d46464d0bbd1fdeae246d025e.zip). Liên kết của nhà cung cấp có thể thay đổi.
- ZIP có 8.212.243.836 byte. SHA-256 tính cục bộ là `314bbbd4f7de8c8505f05c0f71f19b58875a4415b666500dadd4c8026343210a`. MD5 khớp trường `x-amz-meta-filemd5` của máy chủ. Đây là phép đối chiếu dữ liệu, chưa xác minh độc lập chữ ký phát hành của OPPO.

## Biên dịch

Cần macOS hoặc Linux x86-64, JDK 17, Python 3.9+, Android SDK Platform 36, Build Tools 36.0.0 và NDK r29. Cần thêm curl, shasum, zip và unzip. Đặt `JAVA_HOME`, `ANDROID_HOME` và `ANDROID_NDK_HOME` trỏ đến các thư mục tương ứng. Các biến cũng có thể đặt bằng lệnh export trong tệp `local.env` riêng.

```sh
sh build.sh
```

Script dùng trực tiếp Android SDK. Lần đầu sẽ lấy XZ for Java 1.10 từ Maven Central và đối chiếu SHA-256 trước khi biên dịch. Khóa thử được tạo ở `build/debug.jks`. Dùng khóa riêng cho bản phát hành chính thức. Không chia sẻ khóa hoặc tệp local.env.

## Chuẩn bị gói thử từ ZIP riêng

Đặt ZIP A.90 ở đường dẫn dưới đây. Lệnh đầu kiểm tra SHA-256 toàn tệp nên có thể mất vài phút trên ổ ngoài. Chỉ dùng `--pack` khi đích chưa tồn tại.

```sh
ROM=firmware/PKB110_15.0.0.860_CN01_A90.zip
python3 tools/ota.py "$ROM" --pack firmware/PKB110-A90.x8
sh tests/import.sh "$ROM" firmware/PKB110-A90.x8
X8_OTA="$ROM" python3 tests/test_ota.py -v
```

Dùng `python3 tools/ota.py "$ROM" --extract system my_manifest` nếu cần hai ảnh phân vùng. Trong thư mục làm việc đã có sẵn hai ảnh này. Mỗi ảnh được kiểm tra bằng SHA-256 trong manifest. Xem cách tạo lại chỉ mục ở [tài liệu kỹ thuật](docs/architecture.md).

## Phạm vi chia sẻ

Mã X8 Lab dùng GPL-3.0-only, xem [LICENSE](LICENSE) và [thông tin thành phần](app/src/main/assets/NOTICE.txt). Mã tawcroot bắt nguồn từ TAWC, giữ [thông báo MIT](native/tawcroot/LICENSE.MIT). APK và gói mã nguồn cộng đồng chỉ có chương trình, tài liệu và chỉ mục kích thước, vị trí, mã băm. Thư mục firmware, gói .x8 và khóa ký nằm ngoài gói mã nguồn. X8 Lab là dự án độc lập, không đại diện cho OPPO, Google hay Huawei.
