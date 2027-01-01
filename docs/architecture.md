# Từ Droidmony đến thử nghiệm ColorOS

**Cập nhật 0.2.0-dev.** Xem [X8 Boot Lab](boot-lab.md) để biết tình trạng thực tế của từng dịch vụ. Đây là ứng dụng thử riêng với cấu hình cho PKB110 A.90. Lộ trình bên dưới mô tả mục tiêu ban đầu của bản 0.1.0.

## Kết luận

Điểm có thể áp dụng là mô hình ứng dụng quản lý tiến trình khách cùng kiến trúc CPU. Mục tiêu đầu tiên là chứng minh shell và thư viện Android thực sự chạy trong UID của ứng dụng. Để có màn hình chính cần thêm dịch vụ hệ thống, đường đồ họa và một môi trường phần cứng tương thích với ColorOS.

## Đối chiếu nguồn

Đã đọc [bản phát hành Droidmony v0.2.0](https://github.com/NarYuki/Droidmony/releases/tag/v0.2.0), commit `0cf79837cbbf22e7ff7d093abc5422316e1a81e4`, cùng [tài liệu kiến trúc tại tag](https://github.com/NarYuki/Droidmony/blob/v0.2.0/docs/how-it-works.md). Tệp Droidmony-main.zip được cung cấp có chú thích Git `3dc97e91fb07f2159f461c72d555a91045b23dce` và SHA-256 `cda10b52d05f4b7faa2a2b6ff9c7bc341b35800422b90982569dcd51b91402ab`. So sánh theo đường dẫn và nội dung có 84 tệp thay đổi, 36 tệp thêm, 0 tệp bỏ.

| Thành phần | Droidmony | Quyết định cho Find X8 |
|---|---|---|
| Nhập firmware | [Firmware.kt](https://github.com/NarYuki/Droidmony/blob/v0.2.0/shared/src/jvmMain/kotlin/Firmware.kt) xử lý cấu trúc cập nhật Huawei, giải ảnh phân vùng, thêm tệp tương thích và lưu bản gốc. | Đọc OTA A/B chứa payload.bin và chỉ mục theo [update_engine](https://android.googlesource.com/platform/system/update_engine/+/refs/heads/main/update_metadata.proto). Phân vùng my_manifest cho biết đúng model, trong khi system/build.prop chỉ nhận là ossi. |
| Lưu trữ | [image.cc của nhánh main đã kiểm tra](https://github.com/NarYuki/Droidmony/blob/3dc97e91fb07f2159f461c72d555a91045b23dce/native/image.cc) chuyển sang hai cửa sổ đọc 64 KiB. | Cả hai bản giới hạn cờ EROFS. Thử CLI main trên system.img báo “a newer kind of EROFS (3)”. Dùng dump.erofs cho lớp ngoài, dùng CLI độc lập của Droidmony cho ext4 trong runtime APEX. |
| Tiến trình | [runtime/main.cc](https://github.com/NarYuki/Droidmony/blob/v0.2.0/runtime/main.cc) chuẩn bị ELF, ngăn xếp và thư viện của HarmonyOS. [sys.cc](https://github.com/NarYuki/Droidmony/blob/v0.2.0/runtime/sys.cc) xử lý đường dẫn và lời gọi hệ thống. | Nạp ELF ARM64 bằng tawcroot của Wayondroid. Dùng linker64 và Bionic của ROM qua một cấu hình thư viện tối thiểu, trong UID thật của ứng dụng. |
| Binder | [runtime/binder.cc](https://github.com/NarYuki/Droidmony/blob/v0.2.0/runtime/binder.cc) phục vụ bộ dịch vụ HarmonyOS. | Chạy binderd riêng cho bài thử Binder Android, kiểm tra giao dịch giữa hai tiến trình. Chưa chạy trình quản lý dịch vụ của OPPO. |
| Hiển thị và nhập liệu | Driver HarmonyOS nối sang Surface, âm thanh và cảm ứng của Android. v0.2.0 ghi nhận thử Mali trên Xiaomi 15T Pro. | Cần HWC, bộ cấp phát đệm và đường nhận sự kiện tương thích Android. Việc hỗ trợ Mali trong Droidmony chưa chứng minh được ColorOS chạy trên GPU nào. |

## Các dự án liên quan

- **[Wayondroid](https://github.com/yoro1836/wayondroid/tree/99f64b19a62500f03ee3b82175fe06ebcf54299c)** gần mục tiêu nhất. [Nhật ký khởi động](https://github.com/yoro1836/wayondroid/blob/99f64b19a62500f03ee3b82175fe06ebcf54299c/docs/rootless-boot.md) mô tả LineageOS 20, Android 13, trên Galaxy S24. Dự án có máy chủ Wayland, âm thanh và mã Binder. Chỉ nhập src, include, binderd và bài kiểm thử Binder của tawcroot vào X8 Lab. Bài thử được liên kết động. X8 Lab đã bổ sung giới hạn vòng đời tiến trình trong binderd.c.
- **[Waydroid](https://github.com/waydroid/waydroid)** có ảnh Android dựng cho container Linux và HAL hiển thị. Dùng làm mẫu cho hệ thống khách. Cách chạy dựa trên namespace Linux cần được thay bằng cơ chế phù hợp quyền APK.
- **[Ananbox](https://github.com/Ananbox/ananbox)** dùng PRoot, có Binder và đồ họa. Nhóm tác giả ghi còn lỗi và thiếu một phần cách ly. Hữu ích để tham khảo quy trình nhập rootfs.
- **[VineOS](https://github.com/Hexadecinull/VineOS)** có tài liệu thiết kế đa kiến trúc. Bảng ROM của tác giả đánh dấu Android 7.1 đang phát triển và các bản 9–12 trong kế hoạch. Chưa có căn cứ ở đây để khẳng định hỗ trợ ColorOS 15.
- **[iDroid](https://github.com/tiann/iDroid)** là dự án được Droidmony ghi nhận là nguồn cảm hứng. Hệ khách chính là iOS. Định dạng chương trình và dịch vụ khác Android.

## Đường đi đã kiểm chứng

1. `tools/ota.py` đọc ZIP64, tiêu đề CrAU v2, manifest 291.366 byte và khối 4096 byte. [Danh sách 47 phân vùng](partitions.tsv) ghi SHA-256 do manifest khai báo. Bản thử đã dựng và kiểm tra system và my_manifest. Những hàng khác chỉ là thông tin từ manifest.
2. `tools/profile.py` định vị sh, hai build.prop và com.android.runtime.apex. [Android APEX](https://source.android.com/docs/core/ota/apex) chứa ảnh ext4 bên trong. Trình tạo lập bảng ánh xạ các đoạn dữ liệu của linker64 và thư viện theo từng trang. Tệp pkb110.map chỉ gồm vị trí, kích thước và SHA-256. Đổi phiên bản ROM cần lập lại chỉ mục.
3. Trên Android, Firmware.java đọc đúng bảy khối XZ bằng vị trí 64 bit, kiểm tra SHA-256 của từng khối, giải LZ4 của EROFS và dựng tám tệp thử nghiệm. Khối cao nhất bắt đầu ở byte 6.252.164.819. Gói .x8 là tám byte nhận diện và bảy khối theo thứ tự của bảng. App chỉ kiểm tra các khối được sử dụng, không đọc lại toàn bộ ZIP. Tên tệp và lệnh đều lấy từ APK. Từ thay đổi pipeline hướng tới servicemanager, bản thân runtime APEX đã xác minh cũng được ghi thành tệp thứ chín `system/apex/com.android.runtime.apex`; xem `docs/servicemanager-audit.md`.
4. Probe.java chạy sh qua tawcroot để đọc thuộc tính ROM, rồi khởi động binderd cục bộ. Chương trình kiểm thử biên dịch từ Wayondroid dùng thư viện của ROM để thử giao dịch, truyền mô tả tệp, gọi lồng nhau và thông báo khi tiến trình kết thúc. Mã thoát 42 là thành công theo bài thử gốc. Chương trình kiểm thử Binder không phải chương trình do OPPO cung cấp.
5. Hoàn tất kiểm tra thì app dừng broker. APK không chạy init, không tải driver MediaTek của điện thoại thật và không thay đổi cơ chế bảo vệ của máy chủ.

## Tạo lại chỉ mục khi nghiên cứu

Không cần chạy bước này để biên dịch APK từ chỉ mục có sẵn. Cần Python, dump.erofs (đã thử erofs-utils 1.9.4), trình biên dịch C++17 và tệp nguồn Droidmony đã nêu ở trên. [Droidmony dùng AGPLv3](https://github.com/NarYuki/Droidmony/blob/v0.2.0/LICENSE). Công cụ này chạy riêng trên máy tính và không được đóng gói vào ứng dụng.

```sh
mkdir -p build
unzip -p "$HOME/Downloads/Droidmony-main.zip" Droidmony-main/native/image.cc > build/image.cc
printf '%s  %s\n' b54a8e774d11c194d63239342e22033fb79c4a96a9252501ef68fe63eef25de5 build/image.cc | shasum -a 256 -c -
c++ -O2 -std=c++17 -DMAIN build/image.cc -o build/readimg
python3 tools/profile.py firmware/PKB110_15.0.0.860_CN01_A90.zip build/readimg
```

Trình lập chỉ mục khóa kích thước và mã băm phần đầu OTA. Công cụ chỉ chấp nhận XZ liên tục cho các khối mà app cần. Bộ trích ảnh trên máy tính còn đọc được REPLACE, REPLACE_BZ và ZERO của A.90. Cách bố trí thư viện trong bản thử rút gọn APEX vào /system/lib64. Bản chạy Android đầy đủ sẽ cần cấu hình namespace và dịch vụ APEX đúng chuẩn.

## Lộ trình đến giao diện ColorOS

| Mốc | Công việc | Bằng chứng cần có |
|---|---|---|
| 1. Môi trường tối thiểu | Shell và Bionic OPPO, Binder người dùng | Đạt trên máy ảo ARM64 và [Sony Xperia 5 V SO-53D](testing.md#sony-so-53d). Cần thử thêm thiết bị dùng trang 16 KiB. |
| 2. Dịch vụ Android | Dựng rootfs từ các [phân vùng Android](https://source.android.com/docs/core/architecture/partitions), giữ liên kết và quyền, chuẩn bị property service, cấu hình linker, APEX và servicemanager. Lập danh sách các dịch vụ phụ thuộc MediaTek theo init.rc và VINTF. | Hai tiến trình dùng libbinder thật đăng ký và tìm dịch vụ của khách. Khởi động và dừng lặp lại không còn tiến trình tồn dư. |
| 3. Android framework | Chuẩn bị init thích hợp cho container, ART, Zygote64 và system_server. Dùng AOSP cùng API 35 làm đối chứng cho lỗi framework so với lỗi riêng của OPPO. | Log nhận diện từng dịch vụ, system_server ổn định và Package Manager đọc được gói khách. |
| 4. Hình và cảm ứng | HAL hiển thị cho máy ảo, SurfaceFlinger, kết xuất phần mềm trước rồi thử GPU. Chuyển chạm và vuốt từ GuestDisplay qua dịch vụ nhập liệu của khách. | Khung hình thật từ khách và thao tác chạm thay đổi nội dung trên màn hình. |
| 5. ColorOS | Phối hợp system_ext, my_product, my_stock và các lớp tùy biến cần thiết. Kiểm tra SystemUI, launcher, Settings và lưu dữ liệu qua lần chạy lại. | Màn hình chính thao tác được trên máy ARM64 không root. |

[Boot Lab 0.2.0-dev](boot-lab.md) đã đạt mốc hiển thị màn hình chính từ Launcher của A.90 trên Sony SO-53D và máy ảo ARM64. Các thử nghiệm dùng danh sách dịch vụ riêng và kết xuất bằng CPU. Chưa xác minh tính ổn định lâu dài, Settings hoặc lưu dữ liệu sau khi khởi động lại.
