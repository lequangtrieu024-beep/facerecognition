# Báo cáo Đánh giá GPU / NNAPI & ONNX Runtime trên OPPO CPH2325

> **Ngày đo:** 29/12/2026  
> **Thiết bị đo:** `OPPO CPH2325` (`SoC: mt6765 / k65v1_64_bsp`, Android `13` / API `33`, RAM `3.7 GB`, bản **`release`**)  
> **ABIs:** `arm64-v8a, armeabi-v7a, armeabi`  
> **Runtime:** `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (MIT) đối chiếu với `OpenCV 4.14.0 DNN` (Apache-2.0)

---

## 1. Kết quả thăm dò GPU / NNAPI (`GpuProbe` & `SurfaceFlinger`)

- **`ro.opengles.version`:** `196610` (**OpenGL ES 3.2** — `3.x = true`)
- **GPU renderer:** `Imagination Technologies, PowerVR Rogue GE8320, OpenGL ES 3.2 build 1.13@5776728`
- **NNAPI API:** `true` (Android 13 / API 33 ≥ 27) — nhưng không có dịch vụ NPU chuyên biệt cho FP16 trong `lshal`.
- **Lỗi runtime:** Không xảy ra `UnsupportedOperationException`, không crash; toàn bộ backend đều chạy ổn định và khớp tuyệt đối với OpenCV (`cos_vs_cv = 1.000000`).

---

## 2. Kết quả Benchmark cô lập (`OrtBench`: 3 warmup + 15 lần đo, 4 threads)

| Model | Backend | Mean (`ms`) | p50 (`ms`) | p95 (`ms`) | `cos_vs_cv` | Kết luận |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **SFace** (`112×112`, `38.7 MB`) | `OpenCV-CPU` | **`116.28`** | **`111.70`** | `148.73` | `1.000000` | Nhanh nhất ở p50 nhưng p95 dao động cao |
| **SFace** (`112×112`, `38.7 MB`) | `ORT-CPU` (4T) | `118.51` | `117.38` | **`122.77`** | `1.000000` | **Ổn định nhất (p95 −17.5% vs OpenCV)** |
| **SFace** (`112×112`, `38.7 MB`) | **`ORT-XNNPACK` (4T)** | `118.57` | `116.29` | **`128.59`** | `1.000000` | **Chọn mặc định** (init `205 ms`, p95 −13.5%, fallback CPU/OpenCV) |
| **SFace** (`112×112`, `38.7 MB`) | `ORT-NNAPI-FP16` | `1,899.80` | `1,799.78` | `2,493.42` | `1.000000` | **LOẠI — chậm hơn 16×** trên PowerVR GE8320 do overhead phân mảnh đồ thị & copy CPU↔NNAPI |
| **MiniFASNetV2** (`80×80`, `1.74 MB`) | **`OpenCV-CPU`** | **`11.58`** | **`11.04`** | `14.13` | — | **Giữ nguyên trên OpenCV CPU** |
| **MiniFASNetV2** (`80×80`, `1.74 MB`) | `ORT-CPU` (4T) | `11.69` | `11.10` | **`13.87`** | — | Ngang nhau (~`0.1 ms`) |
| **MiniFASNetV2** (`80×80`, `1.74 MB`) | `ORT-NNAPI-FP16` | `12.52` | `12.17` | `13.74` | — | Chậm hơn CPU do đầu vào nhỏ `80×80` |
| **MiniFASNetV2** (`80×80`, `1.74 MB`) | `ORT-XNNPACK` (4T) | `13.75` | `13.50` | `17.04` | — | Overhead XNNPACK lớn hơn model nhỏ |

*Lưu ý tái lập:* Chạy benchmark cô lập bằng `adb shell am start -n com.example.facerecognition/.MainActivity --ez run_ort_bench true` (tránh tranh chấp threadpool TBB của OpenCV 4.14.0 khi chạy song song với CameraX).

---

## 3. Đối chiếu Live End-to-End trên OPPO CPH2325 (`release`)

| Chỉ số | Mốc Ngày 12 (bền 12p, OpenCV-only, chưa liveness) | Bản hiện tại (ORT-XNNPACK SFace + OpenCV YuNet & MiniFASNetV2+V1SE, đo ngắn) |
| :--- | :---: | :---: |
| **End-to-end FPS** | `5.89 FPS` (nóng `43.9–44.4°C`) | **`7.3 FPS`** (`WARM` `39.0°C`, `3 threads`) |
| **`detect_ms`** | p50 `66.20 ms` | **`38.6 ms`** |
| **`spoof_ms` (V2 + V1SE)** | — (chưa có) | **`28.5 ms`** |
| **`embed_ms` (SFace)** | p95 `234.78 ms` | **`153.8 ms`** (bằng `ORT-XNNPACK` + `FloatBuffer` tái sử dụng) |
| **RAM `TOTAL PSS`** | `235.7 – 284.8 MB` | **`244.8 MB`** (`244,790 KB`) |
| **Pin / Nhiệt độ** | `82%→81%`, `43.9–44.4°C` (12 phút) | `80%`, `39.0°C` (đo nhanh sau khởi động) |

---

## 4. Quyết định kiến trúc cuối cùng
1. **SFace (`112×112`, model nặng nhất `38.7 MB`):** Dùng **ONNX Runtime (`ORT-XNNPACK` → fallback `ORT-CPU` → fallback `OpenCV-CPU`)** với `FloatBuffer` trực tiếp tái sử dụng (`RGB [0,255]`, `cos_vs_cv = 1.000000`). **Không bật NNAPI FP16** trên `PowerVR GE8320` vì chậm hơn **16×** (`1.9s` vs `0.12s`).
2. **YuNet (`240×320`) & MiniFASNetV2+V1SE (`80×80`):** Giữ trên **OpenCV-CPU** vì đầu vào nhỏ (`11.58 ms` mean) và chi phí copy/dispatch lên NNAPI làm chậm hơn CPU.
3. **Tối ưu tiền xử lý:** Dùng `OpenCV FaceRecognizerSF.alignCrop()` → ghi trực tiếp `ByteArray`/`FloatBuffer` (`swapRB=true` cho SFace, `swapRB=false` cho MiniFASNet), không cấp phát `FloatArray` hay `Tensor` thừa mỗi frame.
