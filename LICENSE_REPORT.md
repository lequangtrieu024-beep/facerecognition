# Báo cáo Kiểm toán License & Nguồn gốc Thành phần (`LICENSE_REPORT`)

> **Dự án:** Ứng dụng Android Nhận diện Khuôn mặt On-Device (`com.example.facerecognition`)  
> **Ngày hoàn thiện:** 25/12/2026 (Ngày 14)  
> **Trạng thái kiểm toán:** **PASS** — Đã đối chiếu file `LICENSE` gốc, nguồn tải, commit, ngày tải, kích thước tệp, mã băm `SHA-256` và màn hình attribution trong ứng dụng.

---

## 1. Bảng tổng hợp License, Nguồn tải & Bằng chứng

| # | Thành phần | Phiên bản / File | License | Nguồn tải (URL + commit) | Ngày tải | SHA-256 | Bằng chứng lưu tại | Nghĩa vụ tuân thủ |
| :-: | :--- | :--- | :-: | :--- | :-: | :--- | :--- | :--- |
| **1** | **OpenCV Android SDK** | `4.14.0` (`opencv-4.14.0-android-sdk.zip`, module `:opencv`) | **Apache-2.0** | `https://github.com/opencv/opencv/releases/tag/4.14.0` | `2026-12-22` | `e8cfaf2e51f2e2127a6ede91718d1ef7587f8b6e62db922816e7c33a1f1116a7` | `docs/licenses/opencv-4.14.0/` (`LICENSE`, `SOURCE.txt`) | Kèm bản `LICENSE` Apache-2.0, giữ thông báo bản quyền/NOTICE, nêu rõ nếu có sửa đổi |
| **2** | **YuNet** (Face Detection) | `face_detection_yunet_2023mar.onnx` (`232,589` bytes) | **MIT** | `https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet` · commit `eb9f4f2d4b79b58e5513b5d25d5f0243a8357bf4` (`2026-08-12`) | `2026-12-22` | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` | `docs/licenses/yunet/` (`LICENSE`, `README.md`, `SHA256SUMS`, `SOURCE.txt`) | Giữ nguyên copyright notice (`Copyright (c) 2020 Shiqi Yu`) và MIT permission notice |
| **3** | **SFace** (Face Recognition FP32 & INT8) | `face_recognition_sface_2021dec.onnx` (`38,696,353` B), `face_recognition_sface_2021dec_int8.onnx` (`9,896,933` B) | **Apache-2.0** | `https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface` · commit `eb9f4f2d4b79b58e5513b5d25d5f0243a8357bf4` (`2026-08-12`) | `2026-12-22` / `2026-12-30` | `0ba9fbfa…c34e79` / `2b0e941e…048d78a` | `docs/licenses/sface/` (`LICENSE`, `README.md`, `SHA256SUMS`, `SOURCE.txt`) | Kèm bản `LICENSE` Apache-2.0, giữ attribution và ghi chú provenance repo nghiên cứu gốc |
| **4** | **MiniFASNetV2 & V1SE** (Passive Anti-Spoofing) | `2.7_80x80_MiniFASNetV2.onnx` (`1,744,126` B), `4_0_0_80x80_MiniFASNetV1SE.onnx` (`1,743,294` B) | **Apache-2.0** | `https://github.com/QingHeYang/Silent-Face-Anti-Spoofing-onnx` · commit `584d4421d7ac42c59e640796f46e886b0095367a` (`2025-10-13`) · gốc `minivision-ai/Silent-Face-Anti-Spoofing` | `2026-12-29` | `0cbe5cae…fbccb8` / `a25886a8…0fdf1e` | `docs/licenses/minifasnet/` (`LICENSE`, `SHA256SUMS`, `SOURCE.txt`) | Kèm bản `LICENSE` Apache-2.0 và giữ attribution |
| **5** | **ONNX Runtime Android** | `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` | **MIT** | `https://github.com/microsoft/onnxruntime` (Maven Central) | `2026-12-29` | Quản lý bởi Gradle | `THIRD_PARTY_NOTICES.md` & `app/build.gradle.kts` | Giữ copyright notice (`Microsoft Corporation`) và MIT permission notice |
| **6** | **AndroidX, CameraX, Compose, Room & Kotlin** | CameraX `1.4.1`, Room `2.7.0`, Compose BOM `2026.02.01`, Kotlin `2.2.10` | **Apache-2.0** | Google Maven / Maven Central (`gradle/libs.versions.toml`, `app/build.gradle.kts`) | Tự động qua Gradle | Quản lý bởi Gradle / Maven | `THIRD_PARTY_NOTICES.md` & `app/build.gradle.kts` | Kèm thông báo Apache-2.0 trong `THIRD_PARTY_NOTICES.md` và trong ứng dụng |

---

## 2. Xác minh toàn vẹn tệp ONNX trong `app/src/main/assets/`

Kết quả kiểm tra kích thước thực tế (đảm bảo **không** tải nhầm Git LFS pointer 131 bytes) và đối chiếu `SHA-256` với `docs/licenses/*/SHA256SUMS`:

| Tệp trong `app/src/main/assets/` | Kích thước thực tế | SHA-256 thực tế | Đối chiếu `SHA256SUMS` |
| :--- | :---: | :--- | :-: |
| `face_detection_yunet_2023mar.onnx` | `232,589` bytes | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` | **KHỚP 100%** |
| `face_recognition_sface_2021dec.onnx` | `38,696,353` bytes | `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79` | **KHỚP 100%** |
| `face_recognition_sface_2021dec_int8.onnx` | `9,896,933` bytes | `2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a` | **KHỚP 100%** |
| `2.7_80x80_MiniFASNetV2.onnx` | `1,744,126` bytes | `0cbe5caec95c31de9d2ef845cb85407d76aecd1b6a2c0e343f7d35306bfbccb8` | **KHỚP 100%** |
| `4_0_0_80x80_MiniFASNetV1SE.onnx` | `1,743,294` bytes | `a25886a85cdcfa2c4ea23edb71de35f250c17827b4cadd253a972b28c80fdf1e` | **KHỚP 100%** |

Lệnh kiểm chứng lại trên Windows PowerShell:

```powershell
Get-FileHash app/src/main/assets/*.onnx -Algorithm SHA256
```

---

## 3. Ghi chú Provenance & Rủi ro pháp lý đã đánh giá

1. **YuNet Provenance:** Mã nguồn huấn luyện gốc nằm tại `ShiqiYu/libfacedetection.train` (commit `a61a428929148171b488f6e62db922816e7c33a1f1116a7`, phát hành dưới **BSD-3-Clause**). Toàn bộ thư mục `models/face_detection_yunet` trên `opencv/opencv_zoo` (bao gồm trọng số ONNX `face_detection_yunet_2023mar.onnx`) có tệp `LICENSE` và `README.md` tuyên bố phát hành dưới **MIT License**.
2. **SFace Provenance:** Repository nghiên cứu gốc `zhongyy/SFace` không kèm file `LICENSE` riêng biệt. Căn cứ pháp lý của dự án này dựa trực tiếp trên tuyên bố **Apache-2.0** cho toàn bộ thư mục `models/face_recognition_sface` trong `opencv/opencv_zoo` (đã lưu trữ đầy đủ bản `LICENSE`, `README.md`, `SOURCE.txt` và `SHA256SUMS` tại `docs/licenses/sface/`). Trong trường hợp mở rộng thương mại, cần thẩm định pháp lý bổ sung hoặc cân nhắc mô hình có chuỗi cấp phép trọng số hoàn toàn độc lập.
3. **Không đánh đồng Model Card với kết quả ứng dụng:** Các con số benchmark ghi trong `README.md` gốc của YuNet (WIDER Face AP) và SFace (LFW `0.9940`) **không phải** độ chính xác của ứng dụng này. Kết quả thực tế của ứng dụng chỉ được báo cáo từ số liệu tự đo trên thiết bị Android tại [docs/evaluation-report.md](docs/evaluation-report.md).

---

## 4. Thực thi nghĩa vụ Attribution trong Repo & Trong Ứng dụng

- **Tài liệu bản quyền trong repo:**
  - [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) (thư mục gốc dự án)
  - [docs/licenses/THIRD_PARTY_NOTICES.md](docs/licenses/THIRD_PARTY_NOTICES.md)
  - `docs/licenses/opencv-4.14.0/LICENSE` & `SOURCE.txt`
  - `docs/licenses/yunet/LICENSE`, `README.md`, `SHA256SUMS`, `SOURCE.txt`
  - `docs/licenses/sface/LICENSE`, `README.md`, `SHA256SUMS`, `SOURCE.txt`
- **Màn hình License ngay trong ứng dụng:**
  - Người dùng nhấn nút **`License`** trên thanh điều khiển dưới cùng (`CameraBottomDock` trong [CameraPreviewScreen.kt](app/src/main/java/com/example/facerecognition/CameraPreviewScreen.kt)) để mở [LicenseDialog.kt](app/src/main/java/com/example/facerecognition/LicenseDialog.kt).
  - Dialog hiển thị đầy đủ: tên thành phần, phiên bản, loại giấy phép (`Apache-2.0` / `MIT`), nguồn gốc, mã `SHA-256` của từng mô hình/SDK, ghi chú provenance (`ShiqiYu`, `zhongyy/SFace`), lưu ý model card ≠ kết quả thực đo và lưu ý cosine similarity ≠ xác suất (`%`).
