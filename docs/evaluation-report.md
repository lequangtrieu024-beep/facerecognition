# Báo cáo Đánh giá Cuối — Ứng dụng Android Nhận diện Khuôn mặt On-Device

> **Ngày lập:** 25/12/2026 (Ngày 13)  
> **Ứng dụng:** `com.example.facerecognition` (Kotlin, Jetpack Compose, CameraX 1.4.1, Room 2.7.0)  
> **Pipeline AI:** OpenCV Android SDK `4.14.0` + YuNet (`face_detection_yunet_2023mar.onnx`) + SFace (`face_recognition_sface_2021dec.onnx`), chạy **100% on-device**.  
> **Script tái lập số liệu:** `scripts/eval_day13_report.py`, `scripts/eval_day11_roc.py`, `scripts/eval_baseline.py`, `scripts/c10_monitor.ps1`.

---

## 1. Cấu hình môi trường & Thiết bị đo

| Hạng mục | Thiết bị thật (đo chính thức) | Emulator (kiểm chứng G1–G3 & C8) |
| :--- | :--- | :--- |
| **Model / AVD** | **OPPO CPH2325** | Pixel 7 AVD (`emulator-5554`, `x86_64`) |
| **SoC / CPU** | MediaTek `MT6765G` (Helio G35, 8× Cortex-A53) | Host PC CPU |
| **Hệ điều hành** | Android `13` (API 33) | Android `13` (API 33) |
| **RAM** | `3.7 GB` (`~121 MB` free lúc đo) | AVD RAM |
| **CameraX `ImageAnalysis`** | `480×640`, `STRATEGY_KEEP_ONLY_LATEST` | Webcam laptop (`Webcam0`), `480×640` |
| **Bản build đo hiệu năng** | `release` | `debug` |

---

## 2. Bộ dữ liệu đánh giá & Cỡ mẫu

### 2.1. Nguồn dữ liệu thực nghiệm
1. **Đánh giá độ chính xác & chọn ngưỡng:** `docs/eval/eval_log_day10.csv` (**1.056 frame**, 15 cột) gồm 7 clip: `clip_01`, `cC4_S01_near`, `cC4_S01_mid`, `cC4_S01_far`, `C5_S01_U01`, `C6_S01_glasses`, `C7_empty_01`.
   - **Genuine (người đã đăng ký):** `679 frame` (detect được `664 frame`).
   - **Impostor (người lạ):** `313 frame` (detect được `182 frame`).
   - **C7 (không có mặt):** `64 frame` (false positive `0 frame`).
   - **Chuẩn hóa nhãn khi phân tích:** gộp `C66 → C6`, `hhh → hhhh`; lưu ý trong Room DB có 2 ID (`id=2` ban đầu đặt tên `triêu` ở `clip_01` rồi đổi tên thành `hhhh` ở các clip `C4/C5/C6`; `id=3` là mẫu phụ để kích hoạt tính `margin`).
2. **Đo hiệu năng trước / sau tối ưu:** `docs/eval/eval_log_day12_before.csv` (`281 frame` trong `100.59s`) và `docs/eval/eval_log_day12_after.csv` (`325 frame` trong `55.00s`) trên OPPO CPH2325 bản `release`.
3. **Đo chạy bền C10 (12 phút):** `docs/eval/c10_sys_stats_after_20261225_140836.csv` (`13` mốc từ phút `0` đến phút `12`, cách nhau `60s`).
4. **Quyền riêng tư:** Thu thập nội bộ theo cam kết tại `docs/eval/consent.md`, không gửi ảnh/embedding ra server bên ngoài.

---

## 3. Cách tính điểm & Kiểm toán hiển thị UI (`[TC4]`)

- **Chuẩn hóa & độ đo:** Vector đặc trưng 128 chiều từ SFace được chuẩn hóa L2 (`e = v / ||v||_2`), so khớp 1:N với danh bạ Room DB bằng **Cosine Similarity** `s = q · t_i ∈ [-1, 1]` (`FaceMatcher.kt`).
- **Quy tắc quyết định:** Trả về tên `top1` khi và chỉ khi:
  - `top1_score >= T` **VÀ**
  - nếu `gallery.size >= 2`: `margin = top1_score - top2_score >= M`.
  - Ngược lại trả về `"Unknown"`.
- **Kiểm toán UI (`[TC4]`):** Đã rà soát toàn bộ mã nguồn `app/src/main/java/`:
  - [RecognitionOverlayPanel.kt](../app/src/main/java/com/example/facerecognition/ui/overlay/RecognitionOverlayPanel.kt) hiển thị đúng nhãn `"Tương đồng (cosine): %.3f (ngưỡng %.3f)"`.
  - **Không** nhân 100, **không** dùng ký hiệu `%`, **không** dùng từ `"xác suất"` hay `"độ chính xác"` cho giá trị similarity.
  - Chế độ Debug (`top1 / top2 / margin / fps / det / emb / match / nhiệt độ`) có nút bật/tắt 1 chạm trên HUD để ẩn khi demo.

---

## 4. Quy trình chọn ngưỡng `T / M` & Phân bố Cosine Similarity (`[TC3]`)

### 4.1. Phân bố Cosine Similarity (trên các frame detect được)

| Nhóm | Số frame (`n`) | Mean | Std | Min | p10 | Median (p50) | p90 | Max |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Genuine** (người đăng ký) | `664` | `0.7189` | `0.1237` | `0.0375` | `0.5653` | `0.7539` | `0.8273` | `0.9122` |
| **Impostor** (người lạ) | `182` | `0.2508` | `0.2369` | `-0.2165` | `-0.0643` | `0.2963` | `0.5764` | `0.6874` |

### 4.2. Bảng quét ngưỡng `T` (cố định `M = 0.05`)

| Ngưỡng `T` | `TAR_e2e` | `FRR_e2e` | `FAR_e2e` | `TRR_e2e` | `MisID` (genuine) | `TAR_det` | `FAR_det` | Ghi chú |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| `0.363` | `95.4%` | `4.6%` | `21.4%` | `78.6%` | `0.0%` | `97.6%` | `36.8%` | Mặc định OpenCV — FAR quá cao |
| `0.450` | `94.4%` | `5.6%` | `9.9%` | `90.1%` | `0.0%` | `96.5%` | `17.0%` | |
| `0.500` | `92.5%` | `7.5%` | `7.0%` | `93.0%` | `0.0%` | `94.6%` | `12.1%` | |
| `0.550` | `89.5%` | `10.5%` | `6.4%` | `93.6%` | `0.0%` | `91.6%` | `11.0%` | Gần EER (`T = 0.57`, EER ≈ `10.4%`) |
| **`0.600`** | **`84.4%`** | **`15.6%`** | **`4.8%`** | **`95.2%`** | **`0.0%`** | **`86.3%`** | **`8.2%`** | **Ngưỡng chính thức áp dụng trong app** |
| `0.650` | `77.5%` | `22.5%` | `1.9%` | `98.1%` | `0.0%` | `79.2%` | `3.3%` | Tùy chọn bảo mật chặt (`FAR_det ≤ 5%`) |
| `0.700` | `68.0%` | `32.0%` | `0.0%` | `100.0%` | `0.0%` | `69.6%` | `0.0%` | Chặn tuyệt đối impostor nhưng FRR cao |

- **Điểm EER (trên frame detect được):** `T = 0.57` với `FRR_det = 10.39%`, `FAR_det = 10.44%` (`TAR_det = 89.61%`).
- **Quyết định chọn `T = 0.60, M = 0.05`:** Giảm `FAR_e2e` từ `21.4%` (ở ngưỡng mặc định `0.363`) xuống **`4.8%`** (`TRR_e2e = 95.2%`) trong khi vẫn giữ `TAR_det = 86.3%` (`TAR_e2e = 84.4%`). Ngưỡng này đã được cấu hình cố định trong `CameraPreviewScreen.kt`.

![ROC Curve](eval/roc_curve.png)
![Cosine Similarity Distribution](eval/similarity_dist.png)

---

## 5. Kết quả kiểm thử theo Ma trận điều kiện thực tế `C1–C10` (`[TC5]`)

Đánh giá tại ngưỡng chính thức **`T = 0.60, M = 0.05`**:

| Mã | Điều kiện | Cỡ mẫu (`n`) | Detect rate | Kết quả chính (`T = 0.60`) | Nhận xét & Lỗi nổi bật |
| :---: | :--- | :---: | :---: | :--- | :--- |
| **C1** | Bình thường (`50–80 cm`) | `255` (`58` gen / `197` imp) | `67.8%` (`173/255`) | Gen TAR: **`100.0%`** · Imp TRR: **`93.9%`** (FAR `6.1%`) · Acc cond: **`93.1%`** | Phần `NoFace` (`82/197`) rơi vào ảnh impostor chụp qua màn hình phụ; `12` frame impostor có `top1_s` tới `0.6874` vượt `T=0.60`. |
| **C2** | Ánh sáng yếu / ngược sáng | Test thực tế (chưa tách CSV lớn) | — | Ứng dụng chạy ổn định, không crash; đã xác nhận nhanh ở Ngày 11 | **Hạn chế:** chưa có file log CSV tách riêng cỡ lớn cho C2; chất lượng nhận diện giảm rõ khi ngược sáng mạnh. |
| **C3** | Góc nghiêng (`30–45°`) | Test thực tế (chưa tách CSV lớn) | — | Ghi nhận nhận diện giảm khi xoay đầu quá `~35–45°` | **Hạn chế:** chưa có file log CSV tách riêng cỡ lớn cho C3 trong `eval_log_day10.csv`. |
| **C4** | Khoảng cách (gần / TB / xa) | `391` gen (`100` gần / `140` TB / `151` xa) | `96.2%` (`376/391`) | Gần: **`100.0%`** · TB: **`78.6%`** · Xa: **`60.9%`** e2e (`67.6%` cond) | Ở cự ly xa (`cC4_S01_far`), mặt nhỏ nên `15/151` frame `NoFace` và điểm `top1_s` dao động mạnh (min `0.037`, mean `0.647`). |
| **C5** | Nhiều khuôn mặt (trộn gen + imp) | `258` (`142` gen / `116` imp) | `81.0%` (`209/258`) | Gen TAR: **`96.5%`** · Imp TRR: **`97.4%`** (FAR `2.6%`) · Acc cond: **`96.2%`** | Vẽ đủ bbox cho từng mặt; ở ngưỡng mới `0.60`, nhận nhầm người lạ giảm còn `3/116` frame. |
| **C6** | Phụ kiện (đeo kính) | `88` gen | `100.0%` (`88/88`) | Gen TAR: **`86.4%`** (`76/88`) | Kính gây giảm nhẹ điểm similarity ở một số góc nghiêng (~12 frame rơi xuống dưới `0.60`) nhưng detect đạt `100%`. |
| **C7** | Không có khuôn mặt | `64` empty | FP: **`0.0%`** (`0/64`) | **Không có bbox giả**, latency p50 `31.1 ms` | Đạt tuyệt đối không báo động giả. |
| **C8** | Nguồn camera khác nhau | Emulator AVD + OPPO thật (`docs/smoke-test.md`) | PASS cả 2 | G1, G2, G3 đều **PASS** trên cả Pixel 7 AVD (`Webcam0`) và OPPO CPH2325 | Emulator nhanh hơn (`~50 ms`) nhờ CPU PC; OPPO thật chậm hơn đáng kể do SoC di động. |
| **C9** | Người lạ & người quen trộn | Tổng hợp C1 + C5 (`313` imp / `679` gen) | — | **`TRR_e2e = 95.2%`**, **`FAR_e2e = 4.8%`**, **`TAR_e2e = 84.4%`** | Đảm bảo hiển thị `"Unknown"` và `"Tương đồng (cosine)"` đúng chuẩn TC4. |
| **C10** | Chạy bền `12` phút (bản `release`) | `13` mốc phút (`0→12`) | — | **`5.89 FPS`**, CPU `256–270%`, RAM `235.7–284.8 MB`, pin tụt `1%` | Ổn định 12 phút không crash, không rò bộ nhớ; nhiệt giữ `43.9–44.4°C`. |

---

## 6. Hiệu năng & Chạy bền `C10` trên máy thật (`OPPO CPH2325`, `release`)

### 6.1. So sánh Trước vs Sau tối ưu

| Chỉ số | Trước tối ưu (`C10_perf_before`) | Sau tối ưu (`C10_perf_after`) | Cải thiện |
| :--- | :---: | :---: | :---: |
| **Cỡ mẫu / Thời lượng** | `281 frame` / `100.59s` | `325 frame` / `55.00s` | — |
| **End-to-end FPS** | `2.78 FPS` | **`5.89 FPS`** | **×2.12 (+112%)** |
| **`detect_ms` (p50 / p95)** | `142.73` / `202.09 ms` | **`66.20`** / `109.86 ms` | **−53.6% (p50)** |
| **`embed_ms` (p50 / mean / p95)** | `181.41` / `188.16` / `238.22 ms` | **`0.00`** / **`17.63`** / `234.78 ms` | **−90.6% (mean)** |
| **`match_ms` (p50 / p95)** | `0.27` / `0.70 ms` | `0.29` / `0.92 ms` | ~`0.3 ms` |
| **`total_ms` (p50 / mean / p95)** | `324.03` / `336.66` / `434.99 ms` | **`67.44`** / **`90.77`** / `300.51 ms` | **−79.2% (p50)** |
| **Tải CPU trung bình** | `452% – 531%` | **`256% – 270%`** | **Giảm ~50%** |

*Các tối ưu đã triển khai:* resize đầu vào YuNet `480×640 → 240×320` kèm quy đổi ngược 5 landmarks về ảnh gốc cho SFace (`YuNetLiveDetector.kt`), chuyển trực tiếp `YUV→BGR` tái sử dụng bộ đệm (`FramePreprocessor`), giãn nhịp SFace theo độ dịch chuyển IoU (`CameraPreviewScreen.kt`), bộ điều tiết nhiệt độ `ThermalGovernor` tự giảm số luồng OpenCV (`4→3→2`), và ghi `EvalLogger` bất đồng bộ bằng `BufferedWriter`.

### 6.2. Kết quả chạy bền C10 (12 phút liên tục)
- **RAM `TOTAL PSS`:** dao động `235.7 – 284.8 MB` (TB `253.4 MB`), hạ từ đỉnh phút 10 (`284.8 MB`) về `260.3 MB` ở phút 12 → GC hoạt động bình thường, **không rò bộ nhớ**.
- **CPU:** giữ rất phẳng trong vùng **`256% – 270%`** (TB `266.2%`), giảm một nửa so với trước tối ưu (`~497%`).
- **Nhiệt độ & Pin:** nhiệt độ pin ổn định quanh **`43.9°C – 44.4°C`** (không tăng trôi theo thời gian), pin chỉ giảm **`1%`** (`82% → 81%`) suốt 12 phút.

![Before vs After Performance](eval/perf_before_after.png)
![C10 12-Minute Endurance](eval/c10_endurance.png)

---

## 7. Đối chiếu giả thuyết ban đầu (Báo cáo trung thực)

| Giả thuyết ban đầu (chỉ để tham khảo) | Số đo thực tế | Trạng thái | Lý do |
| :--- | :--- | :---: | :--- |
| **FPS ≥ 10 FPS** | **`5.89 FPS`** (sau tối ưu; trước là `2.78 FPS`) | **Chưa đạt giả thuyết** | SoC `MT6765G` chỉ có 8 nhân tiết kiệm điện Cortex-A53 chạy OpenCV DNN trên CPU thuần (không NPU/GPU delegate); mỗi lần SFace chạy lại vẫn tốn ~`235 ms` (p95). Tuy nhiên đã tăng gấp đôi tốc độ và chạy bền ổn định. |
| **Top-1 ≥ 85%** | **`86.3%`** (`TAR_det`) / **`84.4%`** (`TAR_e2e`) tại `T = 0.60` | **Đạt trên frame detect được / tiệm cận e2e** | Đạt `100%` ở C1 và C4 gần, `96.5%` ở C5; giảm chủ yếu do cự ly xa `C4 far` (`60.9%`) khiến khuôn mặt nhỏ. |
| **Từ chối người lạ (TRR) ≥ 90%** | **`95.2%`** (`FAR_e2e = 4.8%`) tại `T = 0.60` | **Đạt** | Hiệu chỉnh ngưỡng từ `0.363` lên `0.60` kết hợp `margin = 0.05` giảm mạnh nhận nhầm người lạ. |
| **C7 không mặt (FP ≈ 0%)** | **`0.0%`** (`0/64`) | **Đạt** | YuNet `scoreThreshold = 0.7` lọc tốt nền không có khuôn mặt. |

---

## 8. Kết quả Audit License lần cuối (`[TC1]`)

### 8.1. Kiểm tra tính toàn vẹn SHA-256 thực tế (`app/src/main/assets/`)

| Thành phần | File / Phiên bản | Kích thước thực tế | SHA-256 thực tế (đối chiếu `SHA256SUMS`) | License | Trạng thái |
| :--- | :--- | :---: | :--- | :---: | :---: |
| **OpenCV Android SDK** | `4.14.0` (`opencv-4.14.0-android-sdk.zip`) | SDK module `:opencv` | `e8cfaf2e51f2e2127a6ede91718d1ef7587f8b6e62db922816e7c33a1f1116a7` | Apache-2.0 | **PASS** |
| **YuNet** | `face_detection_yunet_2023mar.onnx` | `232,589` bytes | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` | MIT | **PASS (Khớp 100%)** |
| **SFace** | `face_recognition_sface_2021dec.onnx` | `38,696,353` bytes | `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79` | Apache-2.0 | **PASS (Khớp 100%)** |
| **AndroidX / CameraX / Room / Kotlin** | Theo `app/build.gradle.kts` | Gradle dependencies | Maven Central / Google Maven | Apache-2.0 | **PASS** |

### 8.2. Checklist hồ sơ & Attribution
- [x] `docs/licenses/opencv-4.14.0/` (`LICENSE`, `SOURCE.txt`)
- [x] `docs/licenses/yunet/` (`LICENSE`, `README.md`, `SHA256SUMS`, `SOURCE.txt`)
- [x] `docs/licenses/sface/` (`LICENSE`, `README.md`, `SHA256SUMS`, `SOURCE.txt`)
- [x] `docs/licenses/THIRD_PARTY_NOTICES.md`
- [x] **Màn hình License ngay trong ứng dụng:** nút **License** trên thanh điều khiển mở [LicenseDialog.kt](../app/src/main/java/com/example/facerecognition/ui/dialogs/LicenseDialog.kt) hiển thị đầy đủ bản quyền, SHA-256 và các lưu ý pháp lý/đánh giá.
- **Lưu ý quan trọng:** Các con số benchmark trong model card (WIDER Face của YuNet, LFW `0.9940` của SFace) **không phải** độ chính xác của ứng dụng này; kết quả chỉ dựa trên dữ liệu tự đo ở Mục 4–6. Repo gốc `zhongyy/SFace` không có file LICENSE riêng, nên căn cứ pháp lý dựa vào tuyên bố Apache-2.0 của OpenCV Zoo (đã ghi rõ trong `THIRD_PARTY_NOTICES.md` và trong app).

---

## 9. Hạn chế & Hướng phát triển

1. **Cỡ mẫu nhỏ (thiết lập solo):** Bộ dữ liệu chỉ gồm 2 ID trong Room DB và một số mẫu `impostor` giả lập qua màn hình phụ; kết quả chỉ mang tính kiểm chứng pipeline và không thể suy rộng ra quần thể lớn.
2. **Chưa tách tập Calibration / Test độc lập:** Ngưỡng `T = 0.60` được chọn và báo cáo trên cùng tập `eval_log_day10.csv`, có nguy cơ lạc quan nhẹ (overfit ngưỡng).
3. **Thiếu log CSV tách riêng cỡ lớn cho C2 và C3:** Các điều kiện ánh sáng yếu/ngược sáng (`C2`) và góc nghiêng sâu (`C3`) mới kiểm tra định tính ở Ngày 11, chưa gom đủ số lượng frame định lượng riêng như C1/C4/C5/C6/C7.
4. **Giới hạn Passive Liveness (`MiniFASNetV2 + V1SE`):** Sau khi bổ sung 2 mô hình chống giả mạo thụ động (`scale=2.7` + `scale=4.0`, `spoof_ms ≈ 40.4–51.7 ms`, đo nhanh bản `release` trên OPPO CPH2325 đạt `7.0–8.1 FPS` ở chế độ `COOL` `38.4–38.6°C`), cần lưu ý: **Passive Liveness trên 1 camera RGB chỉ chặn tốt ảnh in và màn hình điện thoại/máy tính cơ bản, chưa chống được mặt nạ 3D hoặc màn hình độ phân giải siêu cao.** (Chưa chạy lại bài đo bền 12 phút C10 sau khi thêm MiniFASNet.)
5. **Cosine similarity & điểm liveness chưa calibration:** Cả hai điểm **không** mang ý nghĩa xác suất `%`.
6. **Giới hạn phần cứng CPU (`MT6765G`):** Chạy ONNX FP32 trên CPU ARM Cortex-A53 giới hạn FPS dưới giả thuyết `≥ 10 FPS` và nền nhiệt cao khi chạy dài hạn. Thực nghiệm tách biệt với **ONNX Runtime Android `1.32.0`** trên OPPO CPH2325 (`docs/eval/gpu-ort-benchmark.md`) xác nhận: `ORT-XNNPACK` (CPU) đạt p95 **`128.6 ms`** (khớp OpenCV cosine `1.000000`), còn `ORT-NNAPI-FP16` trên GPU PowerVR GE8320 chậm hơn **16×** (`1.899,8 ms`) do phân mảnh đồ thị. Hướng cải thiện tiếp theo: lượng tử hóa **INT8 QDQ** cho NPU trên các SoC đời mới.

---

## 10. Bổ sung Kiểm chứng Nâng cấp sau Ngày 15 (Kiến trúc, R8 & XVN)

| Hạng mục đo kiểm | Trước nâng cấp | Sau nâng cấp | Ghi chú đo thực tế |
| :--- | :---: | :---: | :--- |
| **Dung lượng `app-release.apk`** | `335.37 MB` | **`146.62 MB`** (`-56.3%`, đã gồm cả `SFace INT8 9.9 MB`) | Bật R8 (`isMinifyEnabled`, `isShrinkResources`) + giữ `arm64-v8a, armeabi-v7a` cho release (`debug` giữ đủ `x86_64` cho Emulator); riêng file model SFace INT8 (`9.90 MB`) nhẹ hơn **3.9×** so với FP32 (`38.70 MB`), độ tương đồng embedding đạt **`cosine = 0.9534`** trên `test_face.jpg` |
| **Unit Tests (`:app:testDebugUnitTest`)** | `8/8 PASS` | **`24/24 PASS`** | Bổ sung test cho `MatchQualityGate`, `MatchTemporalSmoother`, `OrientationRotationHelper`, `ActiveLivenessController`, `GalleryBackupManager.mergeNewSamples`, `EnrollmentController`, `MiniFASNetSpoofDetector`, `AppSettings`, `RecognitionLogThrottle` |
| **Khởi chạy bản Release (R8) trên `XVN` (`Android 15`)** | Chưa đo (`0.0°C`) | **PASS (`0` crash)** | OpenCV `4T` + `ORT-XNNPACK` + `MiniFASNetV2+V1SE` + Room DB v2 (`MIGRATION_1_2`) + cảm biến nhiệt SoC `thermal_zone0`: **`57.4°C (SoC COOL)`**, RAM **`TOTAL PSS 172.8 MB`** (`176,904 KB`) |
| **Kiến trúc Pipeline & Tính năng nâng cao** | Lặp ở 3 màn hình | **1 lớp `FaceRecognitionPipeline.kt`** | Hợp nhất cho CameraX / Video / Cam PC; nhận diện đa mặt `1–3` người, xoay ngang giữ khung & liveness, Active Liveness 5 landmarks, SFace FP32/INT8 live, YuNet 320/416px, `+Mẫu`, Sao lưu/Khôi phục JSON, tìm kiếm/lọc & lịch sử `No face → > T` xuất CSV |
