# Thông báo bản quyền bên thứ ba (Third-Party Notices)

Ứng dụng **Face Recognition On-Device (`com.example.facerecognition`)** sử dụng các thư viện và mô hình mã nguồn mở sau đây. Toàn bộ bản sao giấy phép gốc, thông tin nguồn tải và mã băm SHA-256 được lưu trữ tại thư mục `docs/licenses/` và hiển thị trực tiếp trong ứng dụng qua nút **License** (`LicenseDialog.kt`).

| Thành phần | Phiên bản / File | License | Nguồn | SHA-256 | Nghĩa vụ tuân thủ |
| :--- | :--- | :-: | :--- | :--- | :--- |
| **OpenCV Android SDK** | `4.14.0` (`opencv-4.14.0-android-sdk.zip`) | Apache-2.0 | `https://github.com/opencv/opencv/releases/tag/4.14.0` | `e8cfaf2e51f2e2127a6ede91718d1ef7587f8b6e62db922816e7c33a1f1116a7` | Kèm bản `LICENSE`, giữ copyright/NOTICE, ghi rõ nếu có sửa đổi |
| **YuNet** (Face Detection) | `face_detection_yunet_2023mar.onnx` (`232,589` B) | MIT | `opencv/opencv_zoo` (`models/face_detection_yunet`, commit `eb9f4f2d`) | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` | Giữ `Copyright (c) 2020 Shiqi Yu` và MIT permission notice |
| **SFace** (Face Recognition FP32 & INT8) | `face_recognition_sface_2021dec.onnx` (`38,696,353` B), `face_recognition_sface_2021dec_int8.onnx` (`9,896,933` B) | Apache-2.0 | `opencv/opencv_zoo` (`models/face_recognition_sface`, commit `eb9f4f2d`) | `0ba9fbfa…c34e79` / `2b0e941e…048d78a` | Kèm bản `LICENSE`, giữ notice; lưu ý repo gốc `zhongyy/SFace` không có file `LICENSE` riêng |
| **MiniFASNetV2 & V1SE** (Passive Anti-Spoofing) | `2.7_80x80_MiniFASNetV2.onnx` (`1,744,126` B), `4_0_0_80x80_MiniFASNetV1SE.onnx` (`1,743,294` B) | Apache-2.0 | `QingHeYang/Silent-Face-Anti-Spoofing-onnx` (commit `584d4421`) · gốc `minivision-ai/Silent-Face-Anti-Spoofing` | `0cbe5cae…fbccb8` / `a25886a8…0fdf1e` | Kèm bản `LICENSE` Apache-2.0 và giữ attribution |
| **ONNX Runtime Android** | `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` | MIT | `https://github.com/microsoft/onnxruntime` (Maven Central) | Quản lý bởi Gradle | Giữ copyright notice (`Copyright (c) Microsoft Corporation`) và MIT permission notice |
| **AndroidX, CameraX, Compose, Room & Kotlin** | CameraX `1.4.1`, Room `2.7.0`, Compose BOM `2026.02.01`, Kotlin `2.2.10` | Apache-2.0 | Google Maven / JetBrains (`app/build.gradle.kts`) | Quản lý bởi Gradle | Kèm thông báo Apache-2.0 |

## Lưu ý quan trọng
- **Độ chính xác thực tế:** Các con số benchmark trong model card (YuNet AP trên WIDER Face, SFace `0.9940` trên LFW) **không phải** độ chính xác của ứng dụng này. Kết quả của ứng dụng chỉ được báo cáo dựa trên dữ liệu đo đạc thực tế trên thiết bị Android (`docs/evaluation-report.md`).
- **Provenance YuNet:** Nguồn huấn luyện gốc từ `ShiqiYu/libfacedetection.train` (commit `a61a428929148171b488f6e62db922816e7c33a1f1116a7`, BSD-3-Clause); thư mục model trên OpenCV Zoo phát hành theo MIT License.
- **Provenance SFace:** Repo gốc `zhongyy/SFace` không có file `LICENSE` rõ ràng; căn cứ pháp lý của tệp trọng số dựa trên tuyên bố Apache-2.0 của thư mục `models/face_recognition_sface` trong OpenCV Zoo (`docs/licenses/sface/LICENSE`).
- **Hiển thị điểm số:** Điểm tương đồng (`cosine similarity`) nằm trong `[-1, 1]`, **không** phải xác suất (`%`) nhận diện đúng khi chưa hiệu chuẩn (calibration).
