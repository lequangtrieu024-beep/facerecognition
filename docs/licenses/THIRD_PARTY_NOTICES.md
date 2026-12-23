# Thông báo bản quyền bên thứ ba (Third-Party Notices)

Dự án sử dụng các thư viện và mô hình mã nguồn mở sau:

| Thành phần | Phiên bản / File | License | Nguồn | Nghĩa vụ |
|---|---|---|---|---|
| OpenCV Android SDK | 4.14.0 | Apache-2.0 | `https://github.com/opencv/opencv/releases/tag/4.14.0` | Kèm bản LICENSE, giữ copyright/NOTICE, ghi rõ nếu có sửa đổi |
| YuNet | `face_detection_yunet_2023mar.onnx` | MIT | `opencv/opencv_zoo` (`models/face_detection_yunet`) | Giữ copyright notice và permission notice (MIT) |
| SFace | `face_recognition_sface_2021dec.onnx` | Apache-2.0 | `opencv/opencv_zoo` (`models/face_recognition_sface`) | Kèm bản LICENSE, giữ notice; lưu ý repo gốc `zhongyy/SFace` không có file LICENSE riêng |
| AndroidX, CameraX, Kotlin, Room | Theo cấu hình Gradle | Apache-2.0 | Maven / Google | Kèm thông báo Apache-2.0 |

## Lưu ý quan trọng
- **Độ chính xác thực tế:** Các con số benchmark trong model card (YuNet AP trên WIDER Face, SFace 0.9940 trên tập đánh giá của tác giả) **không phải** độ chính xác của ứng dụng này. Kết quả của ứng dụng chỉ được báo cáo dựa trên dữ liệu đo đạc thực tế trên thiết bị Android.
- **Provenance YuNet:** Nguồn huấn luyện gốc từ `ShiqiYu/libfacedetection.train` (commit `a61a428929148171b488f6e62db922816e7c33a1f1116a7`, BSD-3-Clause); thư mục model trên OpenCV Zoo phát hành theo MIT License.
