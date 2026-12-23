# Báo cáo Smoke Test (Gate G1)

## Gate G1 — Static Image Inference trên Android (Ngày 2)

- **Ngày thực hiện:** 2026-12-22
- **OpenCV Android SDK:** 4.14.0 (Apache-2.0)
- **Model detect:** `face_detection_yunet_2023mar.onnx`
    - Kích thước: `232.589` bytes
    - SHA-256: `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4`
- **Model recognition:** `face_recognition_sface_2021dec.onnx`
    - Kích thước: `38.696.353` bytes
    - SHA-256: `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79`
- **Ảnh test:** `app/src/main/assets/test_face.jpg` (`960x1280`)

### 1. Kết quả trên Emulator
- **Thiết bị / AVD:** Pixel 7 (`emulator-5554`), Android 13, API 33
- **Trạng thái load model:** OK (`OpenCV initLocal OK`)
- **Số bbox phát hiện:** `1` (`Faces: 1`)
- **Thời gian detect:** `1472.80 ms` (lần chạy trước: `175.96 ms`)
- **Logcat thực tế:**
  ```text
  2026-12-22 16:43:31.309 15779-15779 GateG1  com.example.facerecognition  I  OpenCV initLocal OK
  2026-12-22 16:43:33.130 15779-15779 GateG1  com.example.facerecognition  I  Image: 960x1280 | Faces: 1 | detect_ms: 1472.80
  2026-12-22 16:43:33.131 15779-15779 GateG1  com.example.facerecognition  I  Face #0 bbox=(352.2611083984375, 416.7420654296875, 330.5512390136719, 440.7...)

[//]: # (Ảnh chụp màn hình: docs/eval/g1_emulator_logcat.png)


### 2. Kết quả trên Điện thoại thật
- **Thiết bị:** OPPO CPH2325 (`BM7DDAVSQG9LGULV`), Android 13
- **Trạng thái load model:** OK (`OpenCV initLocal OK`)
- **Số bbox phát hiện:** `1` (`Faces: 1`)
- **Thời gian detect:** `670.11 ms`
- **Logcat thực tế:**
  ```text
  2026-12-22 16:44:15.960 7896-7896 GateG1  com.example.facerecognition  I  OpenCV initLocal OK
  2026-12-22 16:44:16.771 7896-7896 GateG1  com.example.facerecognition  I  Image: 960x1280 | Faces: 1 | detect_ms: 670,11
  2026-12-22 16:44:16.774 7896-7896 GateG1  com.example.facerecognition  I  Face #0 bbox=(352.2611083984375, 416.7420654296875, 330.5512390136719, 440.7...)

[//]: # (    Ảnh chụp màn hình: docs/eval/g1_device_logcat.png)