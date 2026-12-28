# Checklist Nghiệm thu Cuối cùng — Ngày 15 (Bản hoàn chỉnh)

> **Ngày kiểm toán:** 28/12/2026 (Ngày 15)  
> **Dự án:** `com.example.facerecognition` (Kotlin, Jetpack Compose, CameraX `1.4.1`, Room `2.7.0`, OpenCV `4.14.0`, YuNet `2023mar`, SFace `2021dec`)  
> **Đối chiếu theo:** Mục 9 (*Tiêu chí nghiệm thu v2*) & Mục 11 (*Sản phẩm bàn giao*) trong `KeHoach_NhanDienKhuonMat.md`.

---

## 1. Bảng rà soát Tiêu chí Nghiệm thu (Mục 9)

| # | Hạng mục | Yêu cầu bắt buộc | Trạng thái | Bằng chứng thực tế trong repo |
| :-: | :--- | :--- | :-: | :--- |
| **1** | **License (`[TC1]`)** | Đủ `docs/licenses/` cho OpenCV, YuNet, SFace (`LICENSE` gốc, URL, phiên bản, ngày tải, SHA-256), `THIRD_PARTY_NOTICES.md`, màn hình license trong app | **ĐẠT** | `docs/licenses/{opencv-4.14.0,yunet,sface}/`, `LICENSE_REPORT.md`, `THIRD_PARTY_NOTICES.md`, `docs/licenses/THIRD_PARTY_NOTICES.md`, `LicenseDialog.kt` (nút **License** trên thanh dock). Kiểm tra SHA-256 thực tế khớp **100%**. |
| **2** | **On-device (`[TC2]`)** | Log bằng chứng G1/G2/G3 trên **emulator + điện thoại thật**; inference chạy 100% trên Android, không chạy trên PC | **ĐẠT** | `docs/smoke-test.md` + ảnh chụp `docs/eval/g1_*.png`, `g2_*.png`, `g3_*.png`, `day3_camx_*.png` cho cả **Pixel 7 AVD (`emulator-5554`)** và **OPPO CPH2325**. |
| **3** | **Đánh giá (`[TC3]`)** | Dataset + cỡ mẫu + điều kiện; detection rate; top-1 (e2e & conditional); TAR/FAR/FRR/TRR theo ngưỡng; quy trình chọn `T/M`; phân bố similarity; hạn chế | **ĐẠT** | `docs/evaluation-report.md` (`n = 1.056` frame từ `docs/eval/eval_log_day10.csv`), `docs/eval/roc_curve.png`, `similarity_dist.png`, `docs/eval/baseline-v0.md`, `docs/eval/day11-threshold-and-errors.md`, script tái lập `scripts/eval_day11_roc.py` & `eval_day13_report.py`. |
| **4** | **Kịch bản thực tế (`[TC5]`)** | Thực hiện và ghi kết quả C1–C7 (tối thiểu C1, C2, C3, C4, C5, C7), kèm C8–C10 nếu đủ thời gian | **ĐẠT (ghi rõ hạn chế C2/C3)** | Kết quả định lượng đầy đủ **C1, C4 (gần/TB/xa), C5, C6, C7 (FP `0.0%`), C8, C9, C10 (12 phút)** trong `docs/evaluation-report.md`; `C2` & `C3` đã kiểm chứng định tính ở Ngày 8/11 và ghi nhận trung thực là chưa có log CSV lớn tách riêng. |
| **5** | **Hiển thị điểm (`[TC4]`)** | Không hiển thị `%` / `"xác suất"` / `"độ chính xác"` cho similarity khi chưa calibration; nhãn đúng `"Tương đồng (cosine)"` hoặc tên/`Unknown` | **ĐẠT** | Rà soát toàn bộ `app/src/main/java/`: **0 vi phạm TC4**. `RecognitionOverlayPanel.kt` hiển thị đúng `"Tương đồng (cosine): %.3f (ngưỡng %.3f)"`, có nút bật/tắt Debug HUD. |
| **6** | **Hiệu năng (`[TC3]`)** | Số đo trên điện thoại thật bản `release`: latency p50/p95, FPS, RAM, chạy bền 10+ phút; ghi rõ máy đo | **ĐẠT** | **OPPO CPH2325** (`MT6765G`, Android 13, RAM `3.7 GB`, bản `release`): tối ưu `2.78 → 5.89 FPS` (`+112%`), `total_ms` p50 `324.0 → 67.4 ms` / p95 `300.5 ms`, CPU `-50%`, chạy bền **12 phút C10** ổn định (`RAM 235.7–284.8 MB`, nhiệt `43.9–44.4°C`, pin `-1%`). Chi tiết tại `docs/eval/day12-performance.md`, `perf_before_after.png`, `c10_endurance.png`. |
| **7** | **Báo cáo trung thực giả thuyết** | Nêu rõ số đo thực tế đạt / chưa đạt so với giả thuyết ban đầu (`≥10 FPS`, `top-1 ≥85%`, `TRR ≥90%`) và lý do | **ĐẠT** | Mục 7 & Mục 9 của `docs/evaluation-report.md` nêu rõ: `TRR 95.2%` (**Đạt**), `C7 FP 0.0%` (**Đạt**), `TAR_det 86.3%` (**Đạt trên frame detect** / `84.4%` e2e), `5.89 FPS` (**Chưa đạt giả thuyết ≥10 FPS** do CPU `MT6765G` chạy ONNX FP32 thuần). |
| **8** | **Demo & Bàn giao** | App chạy trên emulator (webcam laptop) + điện thoại thật; đăng ký + nhận diện + Unknown; APK; slide; video demo | **SẴN SÀNG QUAY DEMO** | APK `debug` & `release` đã build sạch, unit test `8/8 PASS`, slide 10 trang `docs/FaceRecognition_Presentation.pptx` + kịch bản quay `docs/demo-guide.md` đã sẵn sàng — chỉ còn bước người dùng tự quay video demo trực tiếp. |

---

## 2. Hạng mục nâng cấp P1 đã hoàn thành (Ngày 15)

- [x] **Hiển thị FPS thời gian thực trên HUD** (`liveFps` trong `CameraPreviewScreen.kt` & `RecognitionOverlayPanel.kt`).
- [x] **Nút xóa & đổi tên người dùng trong Danh bạ** (`PersonListDialog` trong `EnrollAndListDialogs.kt`).
- [x] **Đăng ký 5 mẫu có hướng dẫn theo 5 góc mặt** (`Nhìn thẳng · Quay trái · Quay phải · Ngẩng lên · Cúi xuống`) kèm 5 thẻ tiến độ + nút **Hủy**.
- [x] **So khớp đa mẫu (`Multi-template Max Cosine`):** Lưu riêng cả 5 vector L2 trong Room DB (`EmbeddingConverter.toByteArrayList` / `toTemplates`, tương thích ngược 100% với bản ghi 1 vector cũ) và lấy điểm `max` trong 5 mẫu của từng người khi so khớp (`FaceMatcher.kt`), giúp ổn định hơn khi thay đổi góc mặt hoặc biểu cảm nhẹ mà vẫn giữ chặt `T = 0.60, M = 0.05`.
- [x] **Kiểm tra vệ sinh mã nguồn & Unit Test:** `0` dòng `TODO`/`FIXME` tồn đọng trong `app/src/main/java/`; **8/8 unit tests PASS** (`FaceMatcherTest.kt`, `ExampleUnitTest.kt`).

---

## 3. Danh mục Sản phẩm Bàn giao (Mục 11)

1. **Source code Kotlin + lịch sử commit theo ngày:** Repo Git `facerecognition` (Ngày 1 → Ngày 15).
2. **APK cài đặt trực tiếp:**
   - Debug: `app/build/outputs/apk/debug/app-debug.apk`
   - Release: `app/build/outputs/apk/release/app-release.apk`
3. **Hồ sơ License:** `LICENSE_REPORT.md`, `THIRD_PARTY_NOTICES.md`, `docs/licenses/` và màn hình `LicenseDialog.kt` trong ứng dụng.
4. **Bằng chứng On-device (`G1–G3`):** `docs/smoke-test.md` và ảnh minh chứng trong `docs/eval/`.
5. **Báo cáo Đánh giá & Dữ liệu tái lập:** `docs/evaluation-report.md`, `docs/eval/*.csv`, `docs/eval/*.png`, `scripts/*.py`, `scripts/c10_monitor.ps1`.
6. **Hướng dẫn sử dụng & Cài đặt:** `README.md`.
7. **Slide thuyết trình & Kịch bản Demo:** `docs/FaceRecognition_Presentation.pptx` (10 slide) & `docs/demo-guide.md`.
8. **Checklist nghiệm thu cuối:** `docs/acceptance-checklist.md` (tệp này).
9. **Video Demo:** *(Người dùng tự quay theo `docs/demo-guide.md` trên OPPO CPH2325 và Pixel 7 AVD webcam).*
