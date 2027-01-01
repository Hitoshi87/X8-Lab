# Cổng điều kiện runtime cho `servicemanager`

Cập nhật: 2026-12-31. Đây là công cụ **chính sách bằng chứng offline**, không phải runner, không đọc thiết bị, không chạy binary ROM.

## Nút thắt được chọn

Trước bước này đã có: ELF audit tĩnh đạt, runner synthetic chạy thật trên Sony, dynamic-linking fixture chạy thật, trial `ld.config.txt` offline và provenance nội bộ đủ. Khoảng trống còn lại là **chưa có cổng fail-closed để ngăn bằng chứng tĩnh/synthetic/trial bị dùng thay cho bằng chứng runtime** khi tiến gần `servicemanager`.

## Thay đổi

- `tools/sm_runtime_gate.py`: đánh giá JSON capability hoặc snapshot bằng chứng kho lưu ngày 2026-12-31.
- `tests/test_sm_runtime_gate.py`: 5 kiểm thử thuần trong bộ nhớ bằng `StringIO`/`mock`, không dùng thư mục/tệp tạm, không cần dữ liệu ROM/thiết bị.

## Quy tắc bằng chứng

Mỗi capability có `state` thuộc `pass|fail|missing|not_run` và `evidence` thuộc `runtime|synthetic|trial|static|none`. Công cụ chỉ cho phép khi mọi capability `pass` và loại bằng chứng nằm trong danh sách chấp nhận:

| Capability | Bằng chứng chấp nhận | Ý nghĩa |
|---|---|---|
| `binary_source_verified` | static/runtime | Provenance binary theo chính sách, không chỉ khớp hash nội bộ |
| `elf_closure` | static/runtime | Closure ELF/ABI đã kiểm tra |
| `linker_config_accepted` | **runtime** | Linker Android thực tế nạp/chấp nhận cấu hình; trial không đủ |
| `dev_binder_ready` | **runtime** | Binder truy cập được lúc chạy |
| `dev_kmsg_ready` | **runtime** | `/dev/kmsg` theo quyền dịch vụ |
| `property_service_ready` | **runtime** | Property service hoạt động |
| `service_identity_ready` | **runtime** | UID/GID `system`/`readproc` hoặc mô phỏng tương đương |
| `selinux_policy_ready` | **runtime** | Domain/chính sách SELinux kiểm chứng lúc chạy |
| `launch_harness_ready` | **runtime** | Runner Android cho `servicemanager` đã chạy/dừng sạch |

Mã thoát CLI: `0` = ALLOW, `1` = DENY, `2` = JSON/usage không hợp lệ. Công cụ chỉ đọc stdin hoặc tệp JSON được chỉ định và in stdout; không tự ghi tệp.

## Kết quả kiểm thử

```sh
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest -v tests/test_sm_runtime_gate.py
PYTHONDONTWRITEBYTECODE=1 python3 tools/sm_runtime_gate.py --repository-baseline
```

- Unit test bằng fixture synthetic trong bộ nhớ: **5/5 đạt**. Log mới:
  `build/diagnostics/sm-runtime-gate-tests-20261231.log`.
- Snapshot bằng chứng kho hiện tại: **DENY 1/9** (mã thoát 1 đúng thiết kế).
  - Chấp nhận duy nhất `elf_closure` dạng `static`.
  - `binary_source_verified`: `missing/none`.
  - `linker_config_accepted`: `not_run/trial` — trial đường dẫn không được tính là linker đã chấp nhận.
  - Binder, `/dev/kmsg`, property, identity, SELinux, launch harness đều `not_run/none`.
  - Log: `build/diagnostics/sm-runtime-gate-current-20261231.log`.
- Fixture synthetic “mọi capability pass” cho ALLOW chỉ để kiểm tra logic cổng; nó **không phải** dữ liệu runtime quan sát được từ Android/Sony.

## Giới hạn

- Snapshot kho lưu là dữ liệu tĩnh có ngày, không tự thăm dò thiết bị/ROM/rootfs. Khi có bằng chứng runtime mới phải cập nhật snapshot và log có chủ đích.
- Cổng không chứng minh cú pháp `ld.config.txt` được bionic chấp nhận, không kiểm chứng Binder/property/SELinux thực tế và không tạo rootfs chạy được.
- Không có thay đổi với `servicemanager`, framework hay GUI ColorOS; chưa chạy bất kỳ binary ROM/firmware nào.
- Bước này không tạo/xoá tệp tạm. Hai log mới được tạo với `set -C` sau khi kiểm tra chưa tồn tại; không ghi đè tệp cũ. Chỉ `docs/HANDOFF-CODEX.md` được cập nhật có chủ đích.
