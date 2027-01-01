# X8 Boot Lab 0.2.2-dev

Mục tiêu là chạy ColorOS của Find X8 nội địa Trung Quốc bên trong một APK Android ARM64. Nhánh này chạy thử trên máy ảo AOSP API 35, trang nhớ 4 KiB, SELinux Enforcing. Tên gói là `org.x8lab.boot`. Ứng dụng có quyền INTERNET, ACCESS_NETWORK_STATE và khai báo CAMERA tùy chọn. Bản debug cho phép nhận dữ liệu qua `run-as`. Hãy dùng thiết bị thử nghiệm, không cài gói phát triển này làm ứng dụng hằng ngày.

## Những gì đã chạy được

- Boot Lab chạy `/system/bin/init second_stage` của PKB110 A.90 với danh sách dịch vụ thử nghiệm do dự án viết. `ro.product.model` là PKB110 và `ro.build.version.sdk` là 35. Dịch vụ thuộc tính, `servicemanager`, `hwservicemanager` và `logd` chạy trong thư mục riêng.
- ANGLE và SwiftShader chạy bằng CPU. `SurfaceFlinger`, `SurfaceFlingerAIDL` và `BootAnimService` xuất hiện trong danh sách Binder của máy khách. `dumpsys SurfaceFlinger --display-id` thấy màn hình 0. Máy chủ Wayland nhận khung hình 540 × 1080. Bản thử đầu tiên hiển thị được logo Find X đã nhận 115 khung hình.
- Chế độ `graphics` dừng ở hoạt ảnh Find X. Chế độ `framework` tiếp tục qua ART, Zygote64, system_server và SystemUI đến màn hình chính OplusLauncher gốc. Máy khách trên AVD và Sony Xperia 5 V SO-53D đã tự báo `sys.boot_completed=1`. Trên cả hai máy đã thấy đồng hồ, hai trang và các biểu tượng Đồng hồ, Lịch, Quản lý tệp và Máy tính khi vuốt sang trái.
- Sony SO-53D đã chạy các phiên thử với Settings, Máy tính và điều hướng đa nhiệm. Các gói cài sẵn gồm cả WebView, bàn phím và ứng dụng OPPO. Việc có APK trong gói chưa xác nhận mọi chức năng của ứng dụng.
- Xem [hướng dẫn sử dụng](../README.md#nhánh-thử-nghiệm-022-dev). Chế độ chẩn đoán có khoảng 60 giây từ khi chạy init. Giữ Launcher ở trước khi đo HOME. Chế độ toàn màn hình dùng chiều rộng 540 px và chiều cao tùy máy. Dữ liệu lưu tại `files/guest-data`, bộ đệm dùng `files/rootfs-v1`.
- Phiên toàn màn hình có cầu nối PCM đến AudioTrack và thử nghiệm mạng với ngăn xếp của máy chủ. Cấp quyền camera và bật riêng cho phiên tới mới cho phép cầu nối Camera2 đọc khung hình trong phiên. Chưa xác nhận camera của ColorOS đọc được những khung hình đó. Chỉ thử trên thiết bị chuyên dùng.
- Đường dẫn thư viện AppSearch cho Zygote cung cấp libicing của A.90. AppPowerHints nhận hai thông báo chuyển ứng dụng của MediaTek trong Binder riêng để tránh đợi phần cứng vắng mặt. Không kích hoạt chế độ tăng tốc trên điện thoại chủ. Một số lượt AVD bị Android dừng các tiến trình con do giới hạn số lượng.

## Kết nối, âm thanh và camera

Trong phiên toàn màn hình, chọn **More → Test network and audio → Test HTTPS and sound**. X8 Check chạy trong ColorOS, gửi một yêu cầu HTTPS tới example.com và phát âm 440 Hz trong nửa giây ở âm lượng đa phương tiện hiện tại. Kết quả hiển thị mã phản hồi và số khung âm thanh đã phát ở phía khách. Kiểm tra riêng loa bằng tai khi thử trên điện thoại.

Bản 0.2.2 theo dõi kết nối mặc định của Android chủ và dùng DNS của kết nối đó. Wayland và Binder chạy trong cùng dịch vụ riêng `:runtime` khi mở toàn màn hình. Dịch vụ gắn với phiên và dừng khi ứng dụng ngắt kết nối. ActivityManager bên trong ColorOS được yêu cầu giải phóng ứng dụng nền định kỳ, nên ứng dụng có thể tải lại khi chuyển tác vụ. Bàn phím X8 cơ bản thay Sogou, không có bộ gõ tiếng Trung hay tiếng Việt. Phiên này lược bỏ Smart Sidebar, Global Search, Wallpaper Chooser và Local Transport để giảm tải.

Chế độ toàn màn hình dùng DNS của Android chủ qua socket riêng cho yêu cầu `getaddrinfo` của Bionic. Ứng dụng kiểm tra trạng thái Wi-Fi, dịch vụ Google hoặc yêu cầu mạng đã xác thực trong ConnectivityManager vẫn có thể báo ngoại tuyến. Cầu nối không mô phỏng sóng di động, cuộc gọi hay modem. Không dùng cho dữ liệu cá nhân.

AudioFlinger dùng chính sách loa của ảnh AOSP thay cho cấu hình loa MediaTek. TinyALSA chuyển PCM 16 bit, stereo 48 kHz qua FIFO đến AudioTrack của máy chủ. Không thu micro. Kiểm tra bằng lệnh sau khi nạp đủ gói và cài APK mới.

```sh
python3 tools/boot_device.py "$SERIAL" framework --probe --log build/boot-local/test-bridges-01.log
```

Tùy chọn này yêu cầu mạng và tạo kết nối TCP đến `example.com:443` từ máy khách. Nó không gửi nội dung ứng dụng. Phép thử phát âm 440 Hz trong máy khách, tắt tiếng riêng AudioTrack nhận ở máy chủ và kiểm tra cả tín hiệu PCM lẫn tiến độ phát. Không thay đổi âm lượng máy chủ. Phép đo này không kiểm tra loa vật lý hoặc mọi ứng dụng.

Camera cần cấp quyền trong Boot Lab rồi bật **Enable camera for next session** mỗi phiên. Trong chế độ toàn màn hình, đợi Home rồi bấm **Cam** rồi chọn **Front camera** hoặc **Rear camera** để mở X8 Camera bên trong ColorOS. Nút **Take photo** lưu JPEG vào thư mục riêng của X8 Camera. **Last photo** mở ảnh gần nhất. Không tự chép vào thư viện máy chủ. Đây là cầu nối Camera2 640 × 480 cho camera trước và sau. Dùng **Cam → Close camera** để đóng luồng. Ứng dụng Camera gốc OPPO và ứng dụng bên thứ ba dùng HAL riêng chưa nhận luồng này. Các tiến trình trong máy khách dùng chung vùng chạy, chỉ bật camera khi tin cậy tất cả ứng dụng khách.

Để giảm số tiến trình, bộ nhận gợi ý bộ nhớ dùng một luồng trong dịch vụ volume. Các thuộc tính được truy vấn một lần rồi lọc. X8 Camera dùng trực tiếp luồng của máy chủ, không chạy thêm hai dịch vụ camera Ranchu. Nút Stop của phiên toàn màn hình bỏ qua loạt lệnh chẩn đoán cuối phiên. Giới hạn tiến trình của Android chủ vẫn áp dụng.

## Phạm vi và giới hạn

- Đây là môi trường tương thích trong một UID ứng dụng. Kernel và SELinux máy chủ không thay đổi. Máy khách dùng UID, chính sách lớp dịch vụ, cgroup, mount, thiết bị và Binder mô phỏng. Không có cách ly cấp máy ảo giữa các ứng dụng khách. Không dùng để chạy mã không tin cậy hoặc chứa thông tin đăng nhập.
- Chỉ bật các thay đổi trong tawcroot cho cấu hình biên dịch `X8_BOOT_LAB`. Thử nghiệm dùng init.rc tối giản, nạp sẵn APEX, mô phỏng thao tác chuyển bảng mount và khai báo màn hình phần mềm thay hai HAL đồ họa MediaTek. Không áp dụng cấu hình cho điện thoại thật. Cổng kiểm thử production của bản 0.1.0 không chứng nhận bản phát triển.
- SHA-256 cố định của ROM và các gói thử cho phép đối chiếu dữ liệu cục bộ. Chưa xác minh chữ ký phát hành bằng một khóa OPPO tin cậy độc lập. Không đưa ROM, tệp giải nén, ảnh vendor, khóa ký hoặc log thô lên kho cộng đồng.
- Chế độ chẩn đoán có thời hạn. Sau mỗi lượt app dừng tiến trình và dọn đúng thư mục cache của lần chạy. App giữ các ZIP trong thư mục files. Không cài đặt launcher hay SystemUI của OPPO lên hệ điều hành máy chủ.
- Chế độ framework dùng Zygote 64 bit của ROM. Máy khách để danh sách lớp tải trước rỗng và hoãn tạo GL để giữ bước đăng ký JNI của OPPO khi Zygote khởi tạo. `server_jni.c` báo PID qua socket riêng trước khi gọi `libandroid_servers.so` gốc. Binder kiểm tra PID của đầu kết nối và UID ảo. Bộ hẹn giờ dùng cùng cơ sở thời gian với Android nhưng không đánh thức máy chủ. Yêu cầu lập lịch thời gian thực của Oplus chỉ là gợi ý cho luồng cùng tiến trình. Không cấp quyền lập lịch trên máy chủ.
- Trong thử nghiệm đầu, `apexd` báo activated với số gói tự kích hoạt bằng 0. Bản hiện tại nạp sẵn thư mục APEX và dùng `ApexCatalog.java` để cung cấp thông tin hai mô-đun chứa tài nguyên mạng qua Binder. Cả hai tệp APEX gốc có mã phiên bản 352090000. Danh sách này chỉ cho phép đọc. Không có cập nhật APEX hay thiết bị khối trong máy khách.
- Máy khách dùng HAL âm thanh API 35 với cầu nối thử nghiệm và Gatekeeper phần mềm của AOSP với dữ liệu trống do ứng dụng tạo trong mỗi lượt thử. Không đưa đường dẫn đến phân vùng khối của máy OPPO vào cấu hình thiết bị ảo. Dịch vụ gợi ý bộ nhớ chỉ phản hồi qua socket riêng, không điều khiển việc dừng ứng dụng máy chủ.
- Cấu hình VINTF có khai báo kiểu thông báo ISupplicant AIDL v3 để OplusWifiSwitchStateMonitor có thể chọn giao diện khi Wi-Fi không hoạt động. Máy khách không điều khiển radio Wi-Fi vật lý. Các HAL còn lại chỉ dành cho máy khách. Cảm biến dùng Waydroid. Dịch vụ Health AIDL của A.90 đọc dữ liệu thử ở `sys/class/power_supply` trong thư mục tạm, với mức pin 75% và đang sạc. Giá trị này không mô tả pin máy thật.
- Khi dùng tập tin APEX đã giải nén, trình quản lý gói không tự thấy các APK bên trong. Bộ tạo gói đưa một số APK gốc như PermissionController, SdkSandbox và ExtServices vào đường dẫn quét của hệ thống khách. Không cần cài các APK đó bằng ADB.
- `VirtualVolumes.java` chỉ mô hình hóa thư mục tạm của người dùng 0. Không mở thiết bị khối, không định dạng ổ và không cung cấp lưu trữ phần cứng. Thao tác cắt bỏ khối trống trả về trạng thái không hỗ trợ. Không có checkpoint để ghi. `GuestUser.java` kiểm tra bí mật của người dùng 0 trong bộ nhớ theo từng phiên, không cung cấp mã hóa hệ thống tệp. Chính sách mô phỏng trong `x8_lab_policy.h` chỉ có một phần các quy tắc dành cho keystore2 của bản A.90. Không có kho khóa phần cứng, không làm việc với khóa hoặc tài khoản máy chủ.
- `OfflineNetwork.java` cung cấp giao diện Binder cho môi trường không có mạng. Các bảng và bộ đếm trong `offline_maps.c`, `offline_stats.c` chỉ tồn tại trong bộ nhớ tiến trình khách. Đây không phải tường lửa. Phiên toàn màn hình có thể kết nối mạng qua UID ứng dụng chủ. Kiểm thử riêng với JDK bằng `sh tests/test-offline.sh`. HAL thiết bị và danh sách tính năng chỉ dành cho cấu hình thử này.

## Tạo dữ liệu thử trên máy phát triển

Cần JDK 17, SDK Android 36 với Build Tools 36.0.0, NDK r29, ADB, Python 3.9+, công cụ `fsck.erofs` và chương trình `readimg` biên dịch từ `image.cc` của Droidmony. Tên tệp và môi trường cho bộ lệnh sau có thể thay đổi tùy máy. Dùng thư mục stage mới hoàn toàn. Dự trù tối thiểu 35 GB trống cho dữ liệu giải nén và bản sao riêng.

Đặt `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_NDK_HOME` và thêm `adb`, `fsck.erofs` vào PATH. Với bản mã nguồn [Droidmony](https://github.com/NarYuki/Droidmony) đã kiểm tra, tệp `native/image.cc` có SHA-256 `b54a8e774d11c194d63239342e22033fb79c4a96a9252501ef68fe63eef25de5`. Có thể biên dịch bằng `c++ -std=c++17 -O2 -DMAIN native/image.cc -o readimg` tại thư mục gốc của Droidmony. Chỉ dùng trình giải nén này trên bản thử cục bộ đã đối chiếu.

1. Chuẩn bị ZIP Find X8 PKB110 nội địa bản A.90 theo README. Bản này dùng Android 15. Lấy gói vendor từ [danh mục ARM64 của Waydroid](https://ota.waydro.id/vendor/waydroid_arm64/MAINLINE.json). Phiên bản thử nghiệm là [LineageOS 20 MAINLINE ngày 22/10/2026](https://sourceforge.net/projects/waydroid/files/images/vendor/waydroid_arm64/lineage-20.0-20261022-MAINLINE-waydroid_arm64-vendor.zip/download). Công cụ chặn nếu SHA-256 của vendor không khớp `89d5fb9a5c977adcc9fc7755483d3762c397b9c8579524f9d1df052b51c83fb3`.
2. Đặt biến `OTA`, `WAYDROID`, `READIMG`, `STAGE` và `SERIAL` tương ứng với các tệp trên, thư mục đích và mã thiết bị thử. Giữ riêng mã thiết bị. Dùng một máy ảo AOSP ARM64 không có dữ liệu riêng cho lần thử đầu.
3. Tạo gói cục bộ, sau đó cài ứng dụng và chạy thử. Các bước sau không cần flash hoặc root.

```sh
sh build-boot-lab.sh
python3 tools/stage_boot.py "$OTA" "$WAYDROID" "$READIMG" "$STAGE"
python3 tools/boot_bundle.py "$STAGE" "$STAGE/apex/com.android.runtime" build/boot-local/screen.zip
python3 tools/boot_device.py "$SERIAL" graphics --provision --log build/boot-local/graphics-01.log
```

Nhánh framework tùy chọn nên có ít nhất 10 GB dung lượng trống cho ZIP, bộ đệm và lần cập nhật tiếp theo trong phân vùng dữ liệu của máy thử. Gói riêng chứa các tệp framework, tài nguyên, thư viện ART, SystemUI và OplusLauncher. Thời gian giải nén mỗi lần phụ thuộc máy. Lệnh trả về mã 1 khi có tiêu chí chưa đạt. Giữ log cục bộ để đọc nguyên nhân.

```sh
python3 tools/zygote_bundle.py "$STAGE" build/boot-local/screen.zip build/boot-local/framework.zip
python3 tools/service_bundle.py "$STAGE" build/boot-local/services.zip
python3 tools/audio_bundle.py "$STAGE" "$ANDROID_HOME/system-images/android-35/default/arm64-v8a/vendor.img" "$READIMG" build/boot-local/audio.zip
python3 tools/boot_device.py "$SERIAL" framework --provision --log build/boot-local/framework-01.log
```

Các tệp được tạo từ 9 ảnh phân vùng, 32 APEX và bộ vendor Waydroid. Phần âm thanh dùng thêm ảnh AOSP của Android SDK `system-images;android-35;default;arm64-v8a` revision 2, SHA-256 của vendor.img là `43a41517c15237e7cefc58ec02012d531feb9aa825c731bcb23ed915485daeb8`. Bộ tạo gói dùng audioserver của A.90, HAL 7.1 và KeyMint phần mềm của AOSP. Tệp `kernel-ranchu` cùng thư mục có SHA-256 `a9dda2ae115395ea352bca2201294b4df0020a7f425cbfae879ee66a03a8f19f`. Máy khách chỉ đọc bản cấu hình IKCONFIG của kernel mẫu để Android tính bộ nhớ. Không khởi động kernel mẫu trong điện thoại. Các tệp được giữ riêng trên máy phát triển. Băm ZIP có thể phụ thuộc phiên bản zlib.

| Tên trong build/boot-local | Số byte | SHA-256 |
| --- | ---: | --- |
| screen.zip | 75114015 | `033f1f78e7d8179a6f20a5b4e6544d334639dff50108f2bc8e883bd614070b38` |
| framework.zip | 507469333 | `46f2930ae277106d2c4c4107cb9e0df06da276829545badcc9bbd2d43ba47e6a` |
| services.zip | 1500514746 | `421366e826b204894318ce745a46f013828d35a7483de2e2f4f69de96ca8c603` |
| audio.zip | 4175993 | `0bf810d40a815734df3915804ed038625056c68c44a0d46a07bf752b99c743f7` |

Chạy lại bằng cách bấm nút trong ứng dụng hoặc bỏ `--provision` và dùng tên log mới. Để kiểm tra dịch vụ không có đồ họa, chọn `services`. Nếu ZIP tạo trên máy khác có băm khác do phiên bản zlib hoặc dữ liệu trích xuất, cần kiểm tra nguồn và từng tệp. Công cụ không tự thay băm đã ghim. Khi chạy đồ họa, cần kiểm tra cả `Wayland frames`, màn hình ứng dụng và tình trạng tiến trình sau khi dừng.

## Nguồn và phần thích nghi

- [Droidmony v0.2.0](https://github.com/NarYuki/Droidmony/releases/tag/v0.2.0) gợi ý cách nhập firmware và cung cấp công cụ trích ext4 chạy ngoài ứng dụng.
- [Wayondroid](https://github.com/yoro1836/wayondroid/tree/99f64b19a62500f03ee3b82175fe06ebcf54299c) cung cấp tawcroot, binderd và máy chủ Wayland. Bản cục bộ thêm vòng đời hữu hạn, giới hạn mô phỏng cho máy khách, kiểm tra stride và xử lý RGB565. Tài liệu [rootless boot](https://github.com/yoro1836/wayondroid/blob/99f64b19a62500f03ee3b82175fe06ebcf54299c/docs/rootless-boot.md) mô tả hướng tích hợp với Waydroid.
- [Waydroid HWC](https://github.com/waydroid/android_hardware_waydroid/tree/a575cfcc12ab79a122844218f2c6df5bd208cca0/hwcomposer) sử dụng thông tin định dạng và số điểm ảnh trên một hàng từ phần mở rộng của Waydroid. `boot-lab/mapper.c` nối ABI của GraphicBufferMapper, HIDL và bổ sung dữ liệu thiếu cho đầu ra RGBA 540 × 1080. Chỉ dùng với đúng các phiên bản nhị phân trong bộ dữ liệu thử. Không thể suy ra trình điều khiển Mali trên Find X8 chạy trực tiếp trên Sony.
