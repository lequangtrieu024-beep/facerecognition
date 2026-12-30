# Kịch bản & Hướng dẫn Quay Video Demo (Ngày 14)

> **Mục tiêu (`[TC4]`):** Video demo ngắn (~2–3 phút) chạy thực tế trên **Emulator (webcam laptop)** và **điện thoại Android thật (OPPO CPH2325)**, chứng minh đủ 5 nội dung bắt buộc:
> 1. Phát hiện khuôn mặt thời gian thực (`YuNet` + bounding box).
> 2. Đăng ký người dùng mới (3–5 mẫu) lưu vào Room DB.
> 3. Nhận diện đúng người đã đăng ký, hiển thị nhãn **`Tương đồng (cosine): x.xxx (ngưỡng 0.600)`** (**không có `%`**).
> 4. Kiểm tra người lạ trả về **`Unknown`**.
> 5. Mở màn hình **`License`** trong ứng dụng (`LicenseDialog.kt`) hiển thị đầy đủ OpenCV, YuNet, SFace, SHA-256 và lưu ý pháp lý.

---

## 1. Chuẩn bị trước khi quay

Kiểm tra thiết bị đang kết nối và cài bản APK mới nhất (giữ nguyên hoặc xóa DB tùy kịch bản):

```powershell
# Kiểm tra thiết bị (OPPO thật + Emulator)
adb devices -l

# Cài APK bản release lên điện thoại thật (OPPO CPH2325)
adb -s BM7DDAVSQG9LGULV install -r app/build/outputs/apk/release/app-release.apk

# Cài APK bản debug lên Emulator (Pixel 7 AVD dùng Webcam0)
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## 2. Kịch bản quay chi tiết (~2 phút 30 giây)

### Phần A — Điện thoại thật (`OPPO CPH2325`, ~1 phút 45 giây)
1. **0:00 – 0:15 | Mở ứng dụng & Detect đa mặt live:**
   - Mở app `Face Recognition`, đưa 1–2 mặt vào khung hình (50–80 cm, ánh sáng phòng).
   - Cho thấy khung bounding box kèm **nhãn tên + điểm cosine** ngay trên khung mặt và thanh **Debug HUD** hiển thị `FPS`, `Liveness`, `SFace: ORT-XNNPACK`, `det`, `emb`, `match`, `nhiệt độ`.
2. **0:15 – 0:45 | Đăng ký 5 góc tự động + Ảnh đại diện:**
   - Nhấn nút **`Đăng ký 5 góc`**: làm theo hướng dẫn khung oval (**Thẳng → Trái → Phải → Ngẩng → Cúi**), app tự lọc nét/sáng/chống giả mạo và tự bắt đủ 5 mẫu.
   - Nhập tên (ví dụ `User_Demo`) rồi nhấn **Lưu**.
   - Mở nút **Danh bạ** để xác nhận người vừa đăng ký đã xuất hiện kèm **ảnh đại diện 96×96** (`5 mẫu (128D L2)`).
3. **0:45 – 1:10 | Nhận diện chuẩn `[TC4]`, Cài đặt & Lịch sử điểm danh:**
   - Quay lại camera: xác nhận hiển thị đúng tên và **`Tương đồng (cosine): 0.xxx (ngưỡng 0.600)`** (**không dùng `%`**).
   - Mở nhanh **`Cài đặt`** minh họa chỉnh trực tiếp ngưỡng `T`, khoảng cách tối thiểu, số mặt nhận diện (`1–3`).
   - Mở **`Lịch sử`** cho thấy danh sách lượt điểm danh tự động & nút **Xuất CSV**.
4. **1:10 – 1:25 | Kiểm tra người lạ (`Unknown`) & Anti-Spoofing:**
   - Đưa người chưa đăng ký vào khung hình → trả **`Unknown`** (đứng quá xa → báo **`QUÁ XA`**).
   - *(Tùy chọn trên máy thật)* Đưa màn hình điện thoại khác có ảnh/video lên → khung chuyển đỏ báo **`Giả mạo: Màn hình`**.
5. **1:25 – 1:45 | Màn hình License (`[TC1]`):**
   - Nhấn nút **`License`** ở thanh dock dưới cùng → cuộn `LicenseDialog` cho thấy đủ **OpenCV 4.14.0**, **YuNet**, **SFace**, **MiniFASNetV2/V1SE**, **ONNX Runtime Android 1.32.0**, mã **SHA-256** và lưu ý TC4.

### Phần B — Emulator (`emulator-5554`) hoặc `XVN` qua `Cam PC` (~45 giây)
1. **1:45 – 2:30 | Chạy bằng Webcam laptop:**
   - Trên `emulator-5554` (hoặc `XVN` với lệnh `python scripts/pc_webcam_bridge.py` → bấm **`Cam PC`**), minh họa nhận diện khuôn mặt live, nhiệt độ SoC, log terminal (`python scripts/watch_metrics.py`) và mở màn hình **`License`**.

---

## 3. Lệnh quay màn hình trực tiếp bằng `adb screenrecord`

> Lưu ý: `adb shell screenrecord` giới hạn tối đa `180` giây/file. Nhấn `Ctrl + C` để dừng sớm; đợi 1–2 giây rồi kéo file `.mp4` về máy.

### Quay trên điện thoại thật (`OPPO CPH2325`)
```powershell
# Bắt đầu quay (nhấn Ctrl+C khi quay xong)
adb -s BM7DDAVSQG9LGULV shell screenrecord --time-limit 150 /sdcard/demo_device.mp4

# Kéo video về thư mục docs/demo/
New-Item -ItemType Directory -Force docs/demo | Out-Null
adb -s BM7DDAVSQG9LGULV pull /sdcard/demo_device.mp4 docs/demo/demo_device.mp4
adb -s BM7DDAVSQG9LGULV shell rm /sdcard/demo_device.mp4
```

### Quay trên Emulator (`emulator-5554`)
```powershell
# Cách 1: dùng adb screenrecord
adb -s emulator-5554 shell screenrecord --time-limit 90 /sdcard/demo_emulator.mp4
adb -s emulator-5554 pull /sdcard/demo_emulator.mp4 docs/demo/demo_emulator.mp4
adb -s emulator-5554 shell rm /sdcard/demo_emulator.mp4

# Cách 2: dùng nút Record and Playback ngay trong Extended Controls (...) của Android Emulator
```

---

## 4. Checklist kiểm tra video trước khi nộp
- [ ] Có đoạn chạy trên **điện thoại thật** và **emulator (webcam laptop)**.
- [ ] Có thao tác **Đăng ký (3–5 mẫu)** + **Nhận diện đúng** + **`Unknown`** cho người lạ.
- [ ] Trên màn hình hiển thị rõ **`Tương đồng (cosine)`** và **tuyệt đối không có `%`** cho điểm similarity.
- [ ] Có mở màn hình **`License`** trong ứng dụng.
