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





## Gate G2 — YuNet Live Detection & BBox Overlay (Ngày 4)

- **Ngày thực hiện:** 2026-12-23
- **Model:** `face_detection_yunet_2023mar.onnx` (OpenCV 4.14.0)
- **Độ phân giải `ImageAnalysis`:** `480x640` (sau khi xoay + lật gương `front=true`)
- **Trạng thái:** **PASS**

### 1. Kết quả trên Emulator (`emulator-5554`, PID `5739`)
- **Khung xanh bám mặt:** Đạt (`Faces: 0` → `Faces: 1`)
- **Thời gian detect (`detect_ms`):** `19.43 – 217.91 ms`
- **Logcat thực tế:**
  ```text
  2026-12-23 09:49:54.149  5739-5787  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 0 | detect_ms: 19.43 | front=true
  2026-12-23 09:49:54.690  5739-5787  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 204.50 | front=true
  2026-12-23 09:49:55.355  5739-5787  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 28.05 | front=true
[//]: # (  Ảnh chụp màn hình: docs/eval/g2_emulator.png)

### 2. Kết quả trên Điện thoại thật (OPPO CPH2325, Android 13)
- **Thiết bị:** OPPO CPH2325 (PID `9196`)
- **Độ phân giải khung hình:** `480x640` (`front=true`)
- **Khung xanh bám mặt:** Đạt (`Faces: 1` liên tục)
- **Thời gian detect (`detect_ms`):** `97.87 – 287.16 ms` (phổ biến quanh ~110–160 ms)
- **Trạng thái:** **PASS**
- **Logcat thực tế:**
  ```text
  2026-12-23 09:50:51.359  9196-9403  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 222,00 | front=true
  2026-12-23 09:50:51.660  9196-9403  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 287,16 | front=true
  2026-12-23 09:50:51.868  9196-9403  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 193,93 | front=true
  2026-12-23 09:50:51.997  9196-9403  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 109,41 | front=true
  2026-12-23 09:50:52.130  9196-9403  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 121,77 | front=true
  2026-12-23 09:50:53.442  9196-9403  GateG2  com.example.facerecognition  I  Frame 480x640 | Faces: 1 | detect_ms: 111,58 | front=true
[//]: # (Ảnh chụp màn hình: docs/eval/g2_device.png)





## Gate G3 — SFace alignCrop & Live Embedding (Ngày 5)

- **Ngày thực hiện:** 2026-12-23
- **SDK / Model:**
  - OpenCV Android SDK `4.14.0`
  - YuNet `face_detection_yunet_2023mar.onnx`
  - SFace `face_recognition_sface_2021dec.onnx`
- **Độ phân giải khung hình:** `480x640`
- **Đầu ra embedding:** `dim=128`, chuẩn hóa L2 (`norm=1.000`)
- **Trạng thái:** **PASS**

### 1. Kết quả trên Emulator (Pixel 7, `emulator-5554`, Android 13 API 33)
- **Detect (`detect_ms`):** `20.01 – 122.19 ms`
- **Embed (`embed_ms`, khi `Faces: 1`):** `16.27 – 464.07 ms` (warm-up frame đầu `464.07 ms`, ổn định quanh `~16–35 ms`)
- **Total (`total_ms`, khi `Faces: 1`):** `48.41 – 521.99 ms` (sau warm-up thường `~48–127 ms`)
- **Logcat thực tế:**
  ```text
  Frame 480x640 | Faces: 0 | detect: 106.51 ms | embed: 0.00 ms | total: 106.51 ms | dim=0 | norm=0.000
  Frame 480x640 | Faces: 1 | detect: 57.92 ms | embed: 464.07 ms | total: 521.99 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 34.27 ms | embed: 16.27 ms | total: 50.54 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 20.01 ms | embed: 28.40 ms | total: 48.41 ms | dim=128 | norm=1.000
[//]: # (  Ảnh chụp màn hình: docs/eval/g3_emulator.png)

### 2. Kết quả trên Điện thoại thật (OPPO CPH2325, Android 13 API 33)
- **Thiết bị:** OPPO CPH2325 (PID `11968`)
- **Độ phân giải khung hình:** `480x640`
- **Đầu ra embedding:** `dim=128`, chuẩn hóa L2 (`norm=1.000`)
- **Detect (`detect_ms`):** `105.32 – 323.07 ms` (ổn định quanh `~110–160 ms`)
- **Embed (`embed_ms`):** `97.85 – 444.28 ms` (ổn định quanh `~100–195 ms`)
- **Total (`total_ms`):** `203.18 – 767.35 ms` (ổn định quanh `~203–333 ms`)
- **Trạng thái:** **PASS**
- **Logcat thực tế:**
  ```text
  Frame 480x640 | Faces: 1 | detect: 323.07 ms | embed: 444.28 ms | total: 767.35 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 237.55 ms | embed: 344.12 ms | total: 581.68 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 281.38 ms | embed: 202.37 ms | total: 483.75 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 113.92 ms | embed: 115.20 ms | total: 229.13 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 121.47 ms | embed: 111.03 ms | total: 232.50 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 118.40 ms | embed: 117.99 ms | total: 236.38 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 138.79 ms | embed: 194.58 ms | total: 333.37 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 160.44 ms | embed: 138.44 ms | total: 298.88 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 114.05 ms | embed: 110.19 ms | total: 224.23 ms | dim=128 | norm=1.000
  Frame 480x640 | Faces: 1 | detect: 105.32 ms | embed: 97.85 ms | total: 203.18 ms | dim=128 | norm=1.000
[//]: # (  Ảnh chụp màn hình: docs/eval/g3_device.png)









