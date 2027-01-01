# Cổng runtime trong Java và đường khởi chạy dịch vụ

Cập nhật: 2026-12-31. Phạm vi: thay đổi mã + kiểm thử synthetic thuần Java; không có tiến trình thật nào được khởi chạy, không dùng thiết bị/ADB/mạng/ROM binary, không tạo hay xoá tệp tạm.

## Lý do và điểm tích hợp

Đã đọc `SmRunner.java`, `Probe.java`, `SyntheticActivity.java`, `DlFixtureActivity.java` và `tools/sm_runtime_gate.py`. Các caller hiện có của `SmRunner.run` đều là fixture **synthetic-only**:

- `Probe.syntheticRunner()` chạy `/lab/libsm_runner_probe.so`;
- `SyntheticActivity` chạy `libsm_runner_probe.so`;
- `DlFixtureActivity` chạy `libsm_runner_direct/dlopen.so`.

Không có runner Android nào khởi chạy `/system/bin/servicemanager` thật. Gắn cổng runtime trực tiếp vào `SmRunner.run` sẽ chặn sai các fixture synthetic hoặc tạo cảm giác an toàn giả; vì vậy không hồi tố thay đổi các app đã cài/đã test.

Thay đổi có chủ đích:

- `app/src/main/java/org/x8lab/RuntimeLaunchGate.java`: bản Java của chính sách `sm_runtime_gate.py`, chín capability và bốn mức evidence `RUNTIME/SYNTHETIC/TRIAL/STATIC/NONE`. Snapshot `repositoryBaseline()` là bản sao ngày 2026-12-31 của `REPOSITORY_BASELINE` Python: chỉ `elf_closure` `PASS/STATIC`; còn lại 8 blocker.
- `app/src/main/java/org/x8lab/GatedServiceRunner.java`: API khởi chạy dịch vụ được thiết kế để tương lai dùng. `launch(evidence, command, ...)` **đánh giá gate trước**, chỉ được gọi `SmRunner.run` khi `allowLaunch=true`. Nhánh DENY trả `Outcome(launchAttempted=false, result=null)` mà không kiểm tra command/log/launcher; không tạo thư mục hay tệp log.
- `tests/GatedServiceRunnerTest.java`: kiểm thử launcher giả trong bộ nhớ.
- `tests/GatedServiceRunnerProductionDenyTest.java`: gọi overload production (không inject launcher) trên nhánh DENY với command không tồn tại; nếu cổng hở sẽ phát IOException, nhưng không có tiến trình nào được chạy.

## Trạng thái tích hợp thực tế

- `GatedServiceRunner` hiện là API có cổng cho runner dịch vụ tương lai, nhưng **chưa có caller Android nào gọi nó** và chưa build/cài APK mới. Không có tuyên bố đã enforce trên thiết bị.
- Các app `org.x8lab`, `org.x8lab.smrunner`, `org.x8lab.dlfixture` không bị sửa hay build lại. Chúng vẫn là synthetic-only; không app nào được dùng để chạy binary ROM.
- Khi có runner Android thật, đường đó phải gọi duy nhất `GatedServiceRunner.launch(evidence, ...)`; không được gọi trực tiếp `SmRunner.run` cho `servicemanager` và không được thay snapshot bằng trial/static/synthetic. Hiện `REPOSITORY_BASELINE` vẫn DENY 1/9 để phản ánh đúng trạng thái bằng chứng.

## Kiểm thử đã chạy

```sh
javac --release 11 -encoding UTF-8 -d build/runtime-gate-java-20261231/classes \
  app/src/main/java/org/x8lab/SmRunner.java \
  app/src/main/java/org/x8lab/RuntimeLaunchGate.java \
  app/src/main/java/org/x8lab/GatedServiceRunner.java \
  tests/GatedServiceRunnerTest.java
java -Xmx96m -cp build/runtime-gate-java-20261231/classes org.x8lab.GatedServiceRunnerTest
# Biên dịch tương tự vào build/runtime-gate-java-20261231-r2/classes với
# tests/GatedServiceRunnerProductionDenyTest.java rồi chạy lớp đó.
```

Kết quả:

- `javac_exit=0`, `java_exit=0`; log mới `build/diagnostics/runtime-gate-java-tests-20261231.log` và `build/diagnostics/runtime-gate-java-production-deny-20261231.log`.
- Baseline DENY: `launchCalls=0`, `launchAttempted=false`, log âm tính không được tạo.
- Fixture đầy đủ nhưng `linker_config_accepted=TRIAL`, `dev_kmsg_ready=SYNTHETIC`, `selinux_policy_ready=STATIC`: DENY, 3 blocker `insufficient evidence`, `launchCalls=0`.
- Thiếu `dev_binder_ready`: DENY, blocker `missing capability record`, `launchCalls=0`.
- Fixture synthetic đầy đủ duy nhất cho ALLOW: launcher giả được gọi đúng 1 lần, command object được chuyển nguyên, result giả exit 0. **Không phải bằng chứng runtime Android.**
- Overload production trên baseline DENY với command không tồn tại: trả DENY, không IOException (không hề gọi ProcessBuilder), `launchAttempted=false`, log không được tạo.
- Mã nguồn Java/không có file ngoài thư mục lớp mới `build/runtime-gate-java-20261231*/classes`; ba đường dẫn log âm tính đều được kiểm tra chưa tồn tại trước rồi xác nhận vẫn vắng sau test.

## Giới hạn

- Kiểm thử ALLOW dùng launcher giả; không có tiến trình OS thật nào chạy trong cả hai bộ test. Vì vậy không chứng minh `SmRunner.run` hay Android kernel/linker/SELinux chấp nhận `servicemanager`.
- Chưa có Android caller/dịch vụ runner thật nên cổng chưa nằm trên đường thực thi của bất kỳ app cài sẵn nào; chỉ là điều kiện thiết kế/API cho runner tương lai.
- Java gate có thể bị lập trình viên tương lai bỏ qua nếu gọi `SmRunner.run` trực tiếp; cần review code và khi làm runner thật nên giới hạn visibility/entry point.
- Không thay đổi/chạy binary ROM/firmware, không dùng ADB/thiết bị, mạng, tải/cài, root/flash hay xoá tệp. Không suy ra `servicemanager`, framework hay GUI ColorOS đã chạy.
