# Ứng dụng Android Nhận diện Khuôn mặt qua Camera

Ứng dụng Android (Kotlin + CameraX) phát hiện và nhận diện khuôn mặt trực tiếp trên thiết bị (on-device) bằng OpenCV 4.14.0, YuNet và SFace.

## 1. Mục tiêu MVP
- Camera preview thời gian thực trên emulator (webcam laptop) và điện thoại Android thật.
- Phát hiện khuôn mặt + bounding box bằng YuNet.
- Đăng ký 3–5 khuôn mặt, lưu embedding vào Room DB; nhận diện 1:N và trả `Unknown` cho người lạ.
- Hồ sơ license đầy đủ và báo cáo đánh giá thực nghiệm trên thiết bị thật.

## 2. Môi trường yêu cầu
- Android Studio (mới nhất)
- JDK 17
- Android SDK (Minimum SDK: API 24/26, AVD: API 33/34 x86_64)
- OpenCV Android SDK 4.14.0
- Model: `face_detection_yunet_2023mar.onnx` (MIT) & `face_recognition_sface_2021dec.onnx` (Apache-2.0)

## 3. Cấu hình webcam cho AVD (Emulator)
1. Trong Device Manager, tạo AVD (Pixel 7, API 33/34 x86_64).
2. Vào **Additional settings** → mục **Camera** → đặt **Back** (và **Front**) thành **Webcam0**.
3. Nếu màn hình đen, tắt các app đang dùng webcam trên Windows rồi mở AVD bằng CLI:
   ```bash
   emulator -list-avds
   emulator -avd <ten_avd> -camera-back webcam0