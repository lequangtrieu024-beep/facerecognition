# Ứng dụng Android Nhận diện Khuôn mặt On-Device (OpenCV + YuNet + SFace)

Ứng dụng Android viết bằng **Kotlin + Jetpack Compose + CameraX + Room** thực hiện phát hiện khuôn mặt, trích xuất đặc trưng và nhận diện 1:N **100% trực tiếp trên thiết bị (on-device)** bằng **OpenCV Android SDK 4.14.0**, **YuNet** và **SFace** — không gửi ảnh hay vector khuôn mặt lên máy chủ.

---

## 1. Tính năng chính & Kiến trúc On-Device

- **Đa nguồn đầu vào thời gian thực (`FaceRecognitionPipeline` hợp nhất):**
  - **CameraX `1.4.1`** (`PreviewView` + `ImageAnalysis` `480×640`, xử lý `YUV_420_888` chuẩn `rowStride`/`pixelStride`, nút đảo **Cam trước ↔ Cam sau**).
  - **Chế độ Video (`Chọn Video`)** dùng `MediaPlayer` + `TextureView` và **Mẫu từ ảnh** (`GetMultipleContents`, trích xuất ngay mẫu + ảnh đại diện không cần camera).
  - **Chế độ `Cam PC` (`adb reverse` loopback `127.0.0.1:8080`)** qua [pc_webcam_bridge.py](scripts/pc_webcam_bridge.py) cho thiết bị không có camera như board HDMI `XVN`.
- **Phát hiện đa khuôn mặt (`YuNet`):** `face_detection_yunet_2023mar.onnx` qua OpenCV `FaceDetectorYN` (`maxInputSide = 416`, sắp xếp khuôn mặt lớn nhất lên đầu), hỗ trợ **nhận diện đồng thời 1–3 người trong cùng khung hình** kèm nhãn tên + điểm cosine trực tiếp trên từng khung mặt.
- **Lọc chất lượng & chống nháy (`MatchQualityGate` + `MatchTemporalSmoother`):** Chặn mặt quá xa (`minFaceWidthPx` tùy chỉnh) hoặc `score` thấp trước khi chạy SFace; yêu cầu `2/3` frame cùng ID cho điểm sát ngưỡng `[T, T+0.10)`, xác nhận ngay khi điểm cao `>= T+0.10`, kèm hysteresis chống nháy về `Unknown`.
- **Chống giả mạo thụ động (`MiniFASNetV2 + V1SE`):** Kết hợp 2 mô hình ONNX (`2.7_80x80_MiniFASNetV2.onnx`, `scale=2.7` và `4_0_0_80x80_MiniFASNetV1SE.onnx`, `scale=4.0`) + làm mượt 3 frame (`2/3` vote) + cache nhịp 2–3 frame khi mặt đứng yên. Chặn ảnh in / màn hình, bỏ qua SFace để giảm tải CPU và chặn đăng ký giả mạo.
- **Trích xuất embedding (`SFace` FP32 & INT8 + ONNX Runtime `1.32.0`):** `face_recognition_sface_2021dec.onnx` (`38.7 MB`) và bản lượng tử hóa **`face_recognition_sface_2021dec_int8.onnx` (`9.9 MB`, cosine `0.953` so với FP32)** dùng OpenCV `alignCrop` + suy luận qua **ONNX Runtime Android (`ORT-XNNPACK` mặc định)**, chuyển trực tiếp **FP32 ↔ INT8** và **CPU ↔ GPU/NNAPI (FP16)**.
- **Xác thực chủ động (*Active Liveness*) & Chống giả mạo thụ động:** Kết hợp `MiniFASNetV2+V1SE` với tùy chọn **Xác thực chủ động** (yêu cầu ngẫu nhiên 1 động tác *quay trái / quay phải / ngẩng lên* bằng 5 landmarks YuNet) và xoay dựng thẳng khung hình bằng `OrientationEventListener` khi quay ngang điện thoại.
- **Đăng ký 5 góc tự động, `+Mẫu`, Ảnh đại diện, Sao lưu JSON & Lịch sử điểm danh (`Room DB v2`):**
  - Đăng ký thông minh 5 góc tự động bắt khung; nút **`+Mẫu`** gộp thêm mẫu cho hồ sơ có sẵn; tự cắt **ảnh đại diện 96×96 JPEG**; **Sao lưu / Khôi phục `.json`** offline và thanh tìm kiếm trong Danh bạ.
  - **Lịch sử nhận diện / Điểm danh** (`recognition_logs`, chỉ ghi khi chuyển từ `No face → khớp >= T` hoặc `Giả mạo`), tìm kiếm/lọc theo trạng thái, **Xuất CSV** (`attendance_history.csv`) và phản hồi **âm thanh bíp + rung**.
- **Cài đặt trực tiếp trên app (`AppSettingsStore`):** Chỉnh và lưu ngay ngưỡng `T` (`0.45–0.80`), `M` (`0.00–0.15`), bề rộng mặt tối thiểu (`30–140 px`), chế độ YuNet **`Mượt (320px)` / `Tầm xa (416px)`**, số mặt (`1–3`), `SFace INT8`, Liveness thụ động/chủ động, âm thanh/rung và CPU/GPU.
- **Điều tiết nhiệt đa thiết bị (`ThermalGovernor`) & Log Terminal (`FaceMetrics`):** Đọc `BatteryManager` trên điện thoại và tự fallback sang `/sys/class/thermal/thermal_zone*` (SoC) trên thiết bị không pin như `XVN`; in trực tiếp toàn bộ chỉ số ra terminal PC qua [watch_metrics.py](scripts/watch_metrics.py).
- **Tối ưu R8 / ProGuard bản Release:** Giảm dung lượng `app-release.apk` từ **`335.37 MB` → `146.62 MB` (`-56.3%`, đã gồm đủ cả 5 file ONNX gồm SFace INT8)** với keep rules tối thiểu cho OpenCV & ONNX Runtime.

### Luồng xử lý (Pipeline hợp nhất — `FaceRecognitionPipeline.kt`)

```text
CameraX (480x640) / Video (TextureView) / Cam PC (MJPEG 127.0.0.1:8080)
   └─► YuNetLiveDetector (maxInputSide=416 → tối đa 3 mặt, bbox + 5 landmarks)
        └─► MatchQualityGate (lọc mặt quá xa / score thấp)
             └─► MiniFASNetV2 + V1SE (cache 2–3 frame + làm mượt 3 frame)
                  └─► SFaceEmbedder (alignCrop 112x112 → ORT-XNNPACK / NNAPI → 128D L2)
                       └─► FaceMatcher + MatchTemporalSmoother (Multi-template 1:N, T/M từ Settings)
                            ├─► FaceOverlay (nhãn tên + cosine trên từng khung mặt — TC4)
                            ├─► Room DB v2 (persons + avatar 96x96 + recognition_logs CSV)
                            └─► EvalLogger (CSV) & MetricsConsoleLogger (FaceMetrics -> PC terminal)
```

---

## 2. Yêu cầu môi trường

| Thành phần | Phiên bản / Yêu cầu |
| :--- | :--- |
| **Android Studio** | Phiên bản mới nhất hỗ trợ AGP `9.5.3` / Kotlin `2.2.10` |
| **JDK** | JDK 17+ (project biên dịch với `JavaVersion.VERSION_11`) |
| **Android SDK** | `minSdk = 24`, `compileSdk = 37`, `targetSdk = 37` |
| **OpenCV Android SDK** | `4.14.0` (đã tích hợp sẵn thành module `:opencv`) |
| **CameraX / Room** | CameraX `1.4.1`, Room `2.7.0`, Compose BOM `2026.02.01` |
| **Python (tùy chọn phân tích)** | Python `3.10+` (`matplotlib`, `numpy`, `python-pptx`) để chạy lại script đánh giá trong `scripts/` |

### Kiểm tra mô hình ONNX & SHA-256

Hai file mô hình nằm tại `app/src/main/assets/`:

| File | Kích thước | SHA-256 chuẩn | License |
| :--- | :---: | :--- | :---: |
| `face_detection_yunet_2023mar.onnx` | `232,589` bytes | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` | MIT |
| `face_recognition_sface_2021dec.onnx` | `38,696,353` bytes | `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79` | Apache-2.0 |
| `face_recognition_sface_2021dec_int8.onnx` | `9,896,933` bytes | `2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a` | Apache-2.0 |
| `2.7_80x80_MiniFASNetV2.onnx` | `1,744,126` bytes | `0cbe5caec95c31de9d2ef845cb85407d76aecd1b6a2c0e343f7d35306bfbccb8` | Apache-2.0 |
| `4_0_0_80x80_MiniFASNetV1SE.onnx` | `1,743,294` bytes | `a25886a85cdcfa2c4ea23edb71de35f250c17827b4cadd253a972b28c80fdf1e` | Apache-2.0 |

Kiểm tra nhanh trên Windows PowerShell:

```powershell
Get-FileHash app/src/main/assets/*.onnx -Algorithm SHA256
```

---

## 3. Cấu hình Webcam cho Android Emulator (AVD)

1. Mở **Device Manager** trong Android Studio → tạo AVD (khuyến nghị **Pixel 7, API 33/34, `x86_64`**).
2. Nhấn biểu tượng chỉnh sửa AVD → **Show Advanced Settings** → mục **Camera**:
   - Đặt **Back** = `Webcam0` (giữ **Front** = `Emulated` hoặc `VirtualScene` — **không** đặt cả Front và Back cùng `Webcam0` cùng lúc trên Pixel 7 AVD vì dễ gây xung đột chiếm webcam và lỗi `No available camera`; ứng dụng đã có cơ chế fallback tự chọn camera khả dụng).
3. Lưu lại và khởi động AVD.
4. **Khắc phục lỗi màn hình camera đen trên Windows:**
   - Đóng tất cả ứng dụng đang chiếm webcam (Camera Windows, Zoom, Teams, trình duyệt...).
   - Chạy AVD từ dòng lệnh để chỉ định trực tiếp camera:
     ```powershell
     emulator -list-avds
     emulator -avd <ten_avd> -camera-front webcam0 -camera-back webcam0
     ```

---

## 4. Cách Build, Chạy & Kiểm thử

### 4.1. Chạy từ Android Studio
1. Mở thư mục dự án `facerecognition` trong Android Studio và chờ **Gradle Sync** hoàn tất.
2. Chọn thiết bị đích (Emulator `emulator-5554` hoặc điện thoại Android thật đã bật **USB Debugging**).
3. Nhấn **Run (`Shift+F10`)** và cấp quyền `CAMERA` khi ứng dụng yêu cầu.

### 4.2. Build APK & chạy Unit Test bằng dòng lệnh

```powershell
# Chạy unit test (FaceMatcher cosine similarity, ngưỡng T/M, chuẩn hóa L2)
.\gradlew.bat :app:testDebugUnitTest

# Build APK Debug
.\gradlew.bat :app:assembleDebug

# Build APK Release (ký tạm bằng debug keystore để cài test hiệu năng trên máy thật)
.\gradlew.bat :app:assembleRelease
```

Đường dẫn file APK sau khi build:
- **Debug:** `app/build/outputs/apk/debug/app-debug.apk`
- **Release:** `app/build/outputs/apk/release/app-release.apk`

Cài đặt trực tiếp lên thiết bị qua ADB:

```powershell
adb devices
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
# Hoặc bản release để đo hiệu năng thực tế:
adb -s <serial> install -r app/build/outputs/apk/release/app-release.apk
```

---

## 5. Cách tính điểm & Quy tắc hiển thị (`Similarity ≠ Xác suất`)

1. **Trích xuất & chuẩn hóa L2:** Mỗi khuôn mặt sau `alignCrop` qua SFace tạo ra vector 128 chiều $v \in \mathbb{R}^{128}$ và được chuẩn hóa L2:
   $$e = \frac{v}{\|v\|_2}$$
2. **Cosine Similarity (đa mẫu):** Mỗi người lưu 5 vector góc mặt đã chuẩn hóa L2 $\{t_{i,1}, \dots, t_{i,5}\}$ trong Room DB (`EmbeddingConverter.toByteArrayList`). Khi so khớp vector truy vấn $q$ với từng người $i$ (`FaceMatcher.kt`):
   $$s_i = \max_{k} (q \cdot t_{i,k}) \in [-1, 1]$$
   - Gần `1.0`: khuôn mặt khớp sát với một trong các góc mặt đã đăng ký.
   - Gần `0.0` hoặc âm: khác người / không tương đồng.
3. **Quy tắc quyết định (`CameraPreviewScreen.kt`):**
   - Sắp xếp điểm giảm dần lấy `top1` và `top2` (nếu danh bạ có $\ge 2$ người).
   - Tính khoảng cách an toàn: $\text{margin} = \text{top1} - \text{top2}$.
   - **Khớp** khi và chỉ khi:
     $$\text{top1} \ge T \quad \text{VÀ} \quad (\text{nếu } |\text{gallery}| \ge 2:\ \text{margin} \ge M)$$
   - Ngược lại trả về **`"Unknown"`**.
4. **Ngưỡng chính thức sau hiệu chỉnh (Ngày 11):**
   - **`T = 0.60`**, **`M = 0.05`** (thay cho ngưỡng khởi đầu tham khảo `0.363` của OpenCV `FaceRecognizerSF` vì `0.363` gây `FAR_e2e = 21.4%` trên dữ liệu thực tế).
5. **Quy tắc hiển thị trên UI (`[TC4]`):**
   - **Cosine similarity KHÔNG phải xác suất nhận diện đúng.** Ứng dụng **không** nhân 100, **không** hiển thị ký hiệu `%`, và **không** gọi là `"xác suất"` hay `"độ chính xác"` khi chưa thực hiện hiệu chuẩn xác suất (Platt scaling / logistic calibration).
   - Giao diện chỉ hiển thị tên người khớp hoặc `"Unknown"` kèm nhãn:
     `Tương đồng (cosine): x.xxx (ngưỡng 0.600)`.
   - Chế độ **Debug HUD** hiển thị chi tiết `top1 / top2 / margin / FPS / detect_ms / embed_ms / match_ms / nhiệt độ` và có nút bật/tắt 1 chạm.

---

## 6. Cách bật Chế độ Đánh giá (Eval CSV) & Tái lập Báo cáo

### 6.1. Ghi log CSV ngay trong ứng dụng
1. Trên thanh điều khiển phía dưới màn hình camera, nhấn nút **`Eval CSV`**.
2. Nhập metadata cho phiên đo:
   - `clip_id`: mã đoạn đo (ví dụ `C1_S01_01`, `C4_S01_far`, `C7_empty_01`...)
   - `subject_gt`: nhãn thực tế (tên người đã đăng ký, `unknown` cho người lạ, hoặc `none` cho C7)
   - `condition`: mã điều kiện (`C1`–`C10`)
3. Nhấn **Bắt đầu ghi** — nút dock sẽ đổi sang trạng thái **`REC: <condition>`**.
4. Khi đo xong, nhấn lại nút `REC` → **Dừng ghi**.

Mỗi khung hình được ghi bất đồng bộ vào:
`/sdcard/Android/data/com.example.facerecognition/files/eval_log.csv`
gồm 15 cột:
`timestamp_ms,clip_id,subject_gt,condition,face_detected,bbox,detect_ms,embed_ms,match_ms,top1_id,top1_s,top2_s,margin,decision,threshold_T`.

### 6.2. Kéo file CSV và chạy script phân tích

```powershell
# Kéo log CSV từ thiết bị về thư mục docs/eval/
adb -s <serial> pull /sdcard/Android/data/com.example.facerecognition/files/eval_log.csv docs/eval/eval_log_latest.csv

# Chạy phân tích tổng hợp C1-C10 và xuất biểu đồ
python scripts/eval_day13_report.py

# Quét ROC / DET và phân bố similarity
python scripts/eval_day11_roc.py

# Đo tải CPU, RAM PSS, nhiệt độ và pin theo phút cho bài test chạy bền C10
powershell -ExecutionPolicy Bypass -File scripts/c10_monitor.ps1 -DeviceSerial <serial> -DurationMinutes 12
```

---

## 7. Tóm tắt Kết quả Thực nghiệm & Hạn chế

Kết quả đo trên **OPPO CPH2325** (`MediaTek MT6765G`, Android 13, RAM `3.7 GB`, bản `release`) và tập log `docs/eval/eval_log_day10.csv` (`n = 1.056` frame):

| Hạng mục | Kết quả thực đo | Ghi chú |
| :--- | :--- | :--- |
| **Gate G1 / G2 / G3 (On-device)** | **PASS** trên Emulator & OPPO CPH2325 | Chi tiết tại [docs/smoke-test.md](docs/smoke-test.md) |
| **Ngưỡng chọn (`T = 0.60, M = 0.05`)** | `TAR_det = 86.3%` · `TAR_e2e = 84.4%` · `TRR_e2e = 95.2%` · `FAR_e2e = 4.8%` | EER ≈ `10.4%` tại `T = 0.57`; `MisID = 0.0%` |
| **Nền không có mặt (C7)** | `FP = 0.0%` (`0/64` frame) | Không phát sinh bounding box giả |
| **Hiệu năng Trước → Sau tối ưu (chưa bật Liveness)** | **`2.78 → 5.89 FPS`** (`+112%`), `total_ms` p50 **`324.0 → 67.4 ms`** | Tải CPU giảm ~50% (`452–531% → 256–270%`) |
| **Khi bật MiniFASNetV2 + V1SE (đo nhanh bản `release`)** | **`7.0–8.1 FPS`** (lúc `COOL`, `38.4–38.6°C`), `spoof_ms` = **`40.4–51.7 ms`** | 2 model `80×80` chạy nhanh (~`40–52 ms`); bỏ qua `SFace` khi báo giả mạo |
| **Chạy bền C10 (12 phút)** | Ổn định `12/12` phút, không crash/OOM | RAM PSS `235.7–284.8 MB`, nhiệt `43.9–44.4°C`, pin `-1%` |

> **Hạn chế chính (báo cáo trung thực):**
> - Cỡ mẫu đánh giá nhỏ (thiết lập solo, 2 ID trong DB, một số mẫu impostor dùng ảnh qua màn hình phụ) và chưa tách tập calibration/test độc lập.
> - Chưa có log CSV cỡ lớn tách riêng cho `C2` (thiếu sáng) và `C3` (góc nghiêng sâu).
> - **Passive Liveness (`MiniFASNetV2 + V1SE`) trên 1 camera RGB chỉ chặn tốt ảnh in và màn hình điện thoại/máy tính cơ bản; chưa chống được mặt nạ 3D hoặc màn hình độ phân giải siêu cao.**
> - Điểm `cosine similarity` và `realScore` của MiniFASNet đều **chưa calibration** nên không mang ý nghĩa xác suất (`%`).
> - FPS thực tế trên `MT6765G` (Cortex-A53) khi chạy dài hạn/nóng máy vẫn dưới giả thuyết ban đầu (`≥ 10 FPS`).

---

## 8. Tài liệu & Hồ sơ Bàn giao

- **Báo cáo đánh giá cuối (`C1–C10`):** [docs/evaluation-report.md](docs/evaluation-report.md)
- **Bằng chứng Smoke Test (`G1–G3`):** [docs/smoke-test.md](docs/smoke-test.md)
- **Báo cáo License & SHA-256:** [LICENSE_REPORT.md](LICENSE_REPORT.md)
- **Thông báo bản quyền bên thứ ba:** [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) và [docs/licenses/THIRD_PARTY_NOTICES.md](docs/licenses/THIRD_PARTY_NOTICES.md)
- **Thư mục bằng chứng bản quyền gốc:** `docs/licenses/` (`opencv-4.14.0/`, `yunet/`, `sface/`)
- **Slide thuyết trình:** [docs/FaceRecognition_Presentation.pptx](docs/FaceRecognition_Presentation.pptx)
- **Kịch bản quay video demo:** [docs/demo-guide.md](docs/demo-guide.md)
- **Checklist nghiệm thu cuối (Mục 9):** [docs/acceptance-checklist.md](docs/acceptance-checklist.md)
