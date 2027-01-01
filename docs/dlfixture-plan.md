# X8 DL Fixture — khảo sát dynamic linking bằng mã synthetic

Cập nhật: 2026-12-31. Build/kiểm tra offline hoàn tất; sau đó người dùng đã cho phép cài và chạy **riêng fixture synthetic này** trên Sony. Kết quả thực tế ở mục 3b. Không dùng ROM, firmware, APEX, `ld.config.txt` trial, Shell/Binder hay bất kỳ thư viện ROM nào.

## 1. Mục tiêu và thiết kế

Fixture đo hai cơ chế độc lập của dynamic linker bằng thư viện/executable do dự án tự viết:

1. **Liên kết trực tiếp:** `libdlfixture_direct.so` có `DT_NEEDED libdlfixture_dep.so` và `DT_RUNPATH $ORIGIN`, gọi hai ký hiệu xuất của thư viện phụ.
2. **Tải động:** `libdlfixture_dlopen.so` không có `DT_NEEDED` tới thư viện phụ. Nó thử `dlopen("libdlfixture_dep.so")` theo SONAME/namespace; nếu thất bại, thử lại bằng đường dẫn tuyệt đối cùng thư mục với chính executable và ghi rõ `dlerror()`.

Thư viện phụ `libdlfixture_dep.so` chỉ trả về hằng số `0x584c4446` và tên `x8lab-dlfixture-dep-1`. Không có mã OPPO/ROM.

Mã nguồn:

- `dlfixture/native/dlfixture_dep.c`
- `dlfixture/native/dlfixture_direct.c`
- `dlfixture/native/dlfixture_dlopen.c`
- `dlfixture-app/src/main/java/org/x8lab/dlfixture/DlFixtureActivity.java`
- `dlfixture-app/src/main/AndroidManifest.xml`
- `build-dlfixture.sh`
- `tests/dlfixture-host.sh`

Activity dùng lại `SmRunner` thuần Java: mỗi probe có timeout **3.000 ms**, grace **1.000 ms**, sau đó mới cưỡng bức. Nó không có quyền, asset, ROM, `tawcroot` hay `binderd`.

## 2. Artifact Android (đã build, chưa cài)

- APK: `build/X8-DL-Fixture-debug.apk`
- Kích thước: 33.567 byte
- SHA-256: `a1dd04c11963e22a06b7f811499b9d75f2e570e317523349f75d2b317476fd7d`
- Package ID: **`org.x8lab.dlfixture`** (mới, không phải `org.x8lab` hoặc `org.x8lab.smrunner`)
- Label: `X8 DL Fixture`; versionCode 1, versionName `0.1.0-dlfixture`, minSdk 29, targetSdk 36, ARM64-v8a.
- Ký APK Signature Scheme v3 bằng khóa thử hiện có `CN=X8 Lab local test`; manifest không bật `android:debuggable`.
- **Không có permission nào**; không có asset/thư viện ROM/tawcroot/SmRunner native probe cũ.

Ba native library trong APK/native output `build/dlfixture-native/arm64-v8a/`:

| Tệp | Byte | SHA-256 | ELF / liên kết |
|---|---:|---|---|
| `libdlfixture_dep.so` | 5.432 | `bf00d24df4fb87f417c6c47ae63b13b5f6581f2bab673db398035f43c956b081` | ELF64 AArch64 DYN; SONAME `libdlfixture_dep.so`; xuất `dlfixture_dep_value`, `dlfixture_dep_name` |
| `libdlfixture_direct.so` | 6.952 | `eee533dcbd901d30d4b69eaa002b7c73bd4f44c06b0021b73021178f62c8db97` | PIE `/system/bin/linker64`; NEEDED `libdlfixture_dep.so`,`libdl.so`,`libc.so`; RUNPATH `[$ORIGIN]` |
| `libdlfixture_dlopen.so` | 8.808 | `209c3cbee844c2216272ca8eaa7626cd3c74c7e1b4e61edc85ab2087e3e72e9a` | PIE `/system/bin/linker64`; NEEDED `libdl.so`,`libc.so`; không phụ thuộc quy định vào thư viện phụ |

Tất cả đoạn `PT_LOAD` có căn lề `0x4000`. APK chứa đúng ba `.so` này; DEX chỉ có `SmRunner`, `DlFixtureActivity` và lambda/inner class của nó; không có `Firmware`, `Probe`, `MainActivity` hay `org.x8lab.smrunner`.

Log: `build/diagnostics/dlfixture-apk-build.log` (lần build đầu lỗi do truyền `-pie` vào bước build thư viện shared, log: `dlfixture-apk-build-attempt-01-failed.log`; đã tách cờ và build lại đạt); kiểm APK/ELF: `build/diagnostics/dlfixture-artifact-inspect.log`.

## 3. Kiểm thử offline đã chạy

Lệnh:

```sh
sh build-dlfixture.sh
sh tests/dlfixture-host.sh
```

- `dlfixture-host.sh` build cùng mã C bằng `/usr/bin/clang` cho macOS/host:
  - Direct: `DLFIXTURE_DIRECT_OK`.
  - `dlopen` theo tên với `DYLD_LIBRARY_PATH` của fixture: `DLFIXTURE_DLOPEN_OK mode=name`.
  - `dlopen` với thư viện chỉ có tên trong thư mục executable: `NAME_FAIL` → `ABS_TRY` → `ABS_OK` → `DLFIXTURE_DLOPEN_OK mode=absolute`.
- Kết quả macOS/host: **đạt logic fixture**. Đây là **dyld**, không phải bionic/Android; không dùng làm bằng chứng linker Android sẽ tìm thấy thư viện.

Log: `build/diagnostics/dlfixture-host-test.log` và `build/dlfixture-host/*.log`.

## 3b. Kết quả thực tế trên Sony (đã thực hiện)

- Preflight: hash APK khớp tài liệu, chữ ký v3 khớp fingerprint khóa thử; Sony SO-53D ADB `device`, đã Awake/unlocked; `org.x8lab.dlfixture` chưa tồn tại; `org.x8lab` 0.1.0 và `org.x8lab.smrunner` 0.1.0-synthetic còn nguyên. Cài duy nhất package mới đạt.
- Activity foreground; UI app-only ban đầu `Sẵn sàng — chưa chạy`; tap chạy lúc `05:37:11 +0700` exit 0.
- **Direct đạt:** `timedOut=false forced=false exited=true exit=0 elapsedMs=101`; log `DLFIXTURE_DIRECT READY`, `DLFIXTURE_DIRECT_DEP name=x8lab-dlfixture-dep-1 value=0x584c4446`, `DLFIXTURE_DIRECT_OK`.
- **Dlopen đạt qua fallback tuyệt đối:** `timedOut=false forced=false exited=true exit=0 elapsedMs=102`; `DLFIXTURE_DLOPEN_NAME_FAIL error=dlopen failed: library "libdlfixture_dep.so" not found`; `DLFIXTURE_DLOPEN_ABS_OK`; `DLFIXTURE_ABS_RESULT name=x8lab-dlfixture-dep-1 value=0x584c4446`; `DLFIXTURE_DLOPEN_OK mode=absolute`.
- Android/bionic tại môi trường này: `DT_RUNPATH=$ORIGIN` direct tìm được thư viện phụ cùng thư mục native; `dlopen` SONAME trần không tìm thấy; đường dẫn tuyệt đối cùng thư mục hoạt động. UI tổng xanh vì cả hai probe có đường thành công, nhưng **không phải SONAME lookup thành công**.
- Sau dừng: `pidof libdlfixture_direct.so` và `pidof libdlfixture_dlopen.so` rỗng; chỉ còn Activity `org.x8lab.dlfixture`; cả ba package vẫn cài, không gỡ app. Chỉ thu log app-only.
- Log: `build/diagnostics/dlfixture-sony-test/01-preflight.log`, `01b-preflight-normalized.log`, `02-install.log`, `03-postinstall.log`, `04-start.log`, `05-ui-app-only-idle.log`, `06-tap-run.log`, `07-ui-app-after.log`, `08-processes-after.log`.
- Đây là kết quả bionic thật nhưng **không chứng minh** `servicemanager`, APEX, trial `ld.config.txt`, namespace rootfs giả hay GUI ColorOS.

## 4. Kế hoạch/tiêu chí test trên Sony đã áp dụng

Người dùng đã cho phép cài/chạy riêng fixture này; tiêu chí dưới đây được giữ để tham chiếu. Không tự động áp dụng cho lần/package khác.

### Điều kiện trước

1. Xác nhận APK đúng hash và chữ ký; `pm path org.x8lab.dlfixture` phải **rỗng**; `org.x8lab` và `org.x8lab.smrunner` không bị thay đổi.
2. Xác nhận đúng thiết bị Sony, ADB được phép; nếu màn hình khóa, dừng và chờ người dùng mở khóa (không đoán PIN, không đọc thông báo).
3. Cài duy nhất package mới nếu được phép; không gỡ sau test nếu không được yêu cầu.

### Chạy và giới hạn

- Mở `org.x8lab.dlfixture/.DlFixtureActivity`, bấm **Chạy fixture dynamic-linking**.
- Mỗi probe chờ tối đa 3.000 ms; dừng mềm 1.000 ms; cưỡng bức tối đa thêm 1.000 ms. Bọc thao tác/đọc UI trong 30–60 giây.
- Chỉ dùng log app-only; không lấy thông báo hay dữ liệu riêng.

### Cách đọc kết quả

- **Direct đạt:** log có `DLFIXTURE_DIRECT READY`, `DLFIXTURE_DIRECT_DEP name=x8lab-dlfixture-dep-1 value=0x584c4446`, `DLFIXTURE_DIRECT_OK`; exit 0, không forced/timeout. Điều này mới chứng minh linker trong môi trường đó phân giải được thư viện phụ theo `$ORIGIN`/cùng thư mục.
- **Direct bị linker từ chối:** tiến trình có thể thoát trước khi in READY, exit khác 0, log có lỗi linker (ví dụ không tìm thấy `libdlfixture_dep.so`). Ghi nhận là **kết quả** về hạn chế `$ORIGIN`/namespace, không phải thành công; UI sẽ là trạng thái vàng “có linker từ chối”.
- **Dlopen đạt theo tên:** `DLFIXTURE_DLOPEN_NAME_OK`, `DLFIXTURE_NAME_RESULT …`, `DLFIXTURE_DLOPEN_OK mode=name`, exit 0.
- **Chỉ đường dẫn tuyệt đối đạt:** `DLFIXTURE_DLOPEN_NAME_FAIL` → `DLFIXTURE_DLOPEN_ABS_TRY path=…/libdlfixture_dep.so` → `DLFIXTURE_DLOPEN_ABS_OK` → `mode=absolute`, exit 0. Khi đó SONAME lookup đơn thuần không đủ, nhưng đường dẫn tuyệt đối cùng thư mục hoạt động.
- **Cả hai thất bại:** direct fail và/hoặc dlopen `ABS_FAIL`, exit khác 0; vẫn ghi log, không suy diễn thành công.
- **Không đạt runner:** bất kỳ probe `timedOut=true` hoặc `forced=true` hoặc UI không hoàn tất; ghi log và dừng, không thử vô hạn.
- Sau khi xong: xác nhận không còn tiến trình `libdlfixture_*`; Activity app có thể còn sống bình thường.

## 5. Giới hạn

- Chưa có kết quả Android bionic cho fixture; mọi kết luận về `$ORIGIN`, SONAME search hay namespace app trên Android phải chờ test thiết bị được phép.
- Host macOS dùng dyld và extension `.dylib`, khác Android/bionic và `.so`.
- Direct probe chỉ thử một quy ước (`$ORIGIN`); nếu Android bỏ qua hoặc hạn chế nó từ `nativeLibraryDir`, log lỗi mới là dữ liệu cần thu.
- Fixture không kiểm tra `servicemanager`, `/linkerconfig/ld.config.txt` trial, linker namespaces của ROM, VINTF, SELinux, APEX activation, root/UID hay GUI.
- Không có thay đổi firmware, ROM, ứng dụng/package đã thử trên Sony hay dữ liệu người dùng. Không có ADB/thiết bị nào được gọi trong bước build/kiểm tra này.
