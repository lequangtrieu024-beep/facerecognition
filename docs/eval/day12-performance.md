# Báo cáo Hiệu năng & Chạy bền C10 (Ngày 12)

## 1. Cấu hình thiết bị đo
- **Thiết bị:** OPPO CPH2325 (máy thật, bản `release`)
- **SoC:** MediaTek `MT6765G`
- **Android:** `13`
- **RAM:** `3.7G` (`3.5G` used, `121M` free lúc đo)
- **Độ phân giải CameraX:** `480x640` (`ImageAnalysis`, `STRATEGY_KEEP_ONLY_LATEST`)

## 2. So sánh Latency & FPS (Trước vs Sau tối ưu)
| Chỉ số | Trước tối ưu (`C10_perf_before`) | Sau tối ưu (`C10_perf_after`) | Thay đổi |
| :--- | :--- | :--- | :--- |
| **Cỡ mẫu / Thời lượng** | `281 frame` / `100.59s` | `325 frame` / `55.00s` | — |
| **End-to-end FPS** | `2.78 FPS` | **`5.89 FPS`** | **×2.12 (+112%)** |
| **`detect_ms` (p50 / p95)** | `142.73` / `202.09 ms` | `66.20` / `109.86 ms` | **−53.6% (p50)** |
| **`embed_ms` (p50 / p95)** | `181.41` / `238.22 ms` | `0.00` / `234.78 ms` | mean `188.16` → `17.63 ms` |
| **`match_ms` (p50 / p95)** | `0.27` / `0.70 ms` | `0.29` / `0.92 ms` | ~0.3 ms |
| **`total_ms` (p50 / p95)** | `324.03` / `434.99 ms` | **`67.44` / `300.51 ms`** | **−79.2% (p50)** |
| **`total_ms` (p99 / mean)** | `600.82` / `336.66 ms` | `370.48` / **`90.77 ms`** | **−73.0% (mean)** |

*Các tối ưu áp dụng:* resize đầu vào YuNet `480x640 → 240x320` (giữ ảnh gốc cho SFace), chuyển trực tiếp `YUV→BGR` tái sử dụng buffer, giãn nhịp SFace (`EMBED_INTERVAL_FRAMES`), `ThermalGovernor` tự hãm luồng OpenCV theo nhiệt độ, ghi CSV bất đồng bộ (`BufferedWriter`).

## 3. Chạy bền C10 (12 phút, sau tối ưu)
| Phút | Giờ | RAM `TOTAL PSS` (KB / MB) | CPU (%) | Pin (%) | Nhiệt độ (°C) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 0 | `14:08:37` | `243,827` / `238.1 MB` | `265%` | `82%` | `44.1°C` |
| 1 | `14:09:39` | `254,710` / `248.7 MB` | `256%` | `82%` | `44.4°C` |
| 2 | `14:10:40` | `256,344` / `250.3 MB` | `267%` | `82%` | `44.3°C` |
| 3 | `14:11:41` | `241,393` / `235.7 MB` | `266%` | `82%` | `44.0°C` |
| 4 | `14:12:43` | `252,530` / `246.6 MB` | `264%` | `81%` | `44.3°C` |
| 5 | `14:13:44` | `273,870` / `267.5 MB` | `265%` | `81%` | `43.9°C` |
| 6 | `14:14:45` | `247,953` / `242.1 MB` | `268%` | `81%` | `44.1°C` |
| 7 | `14:15:46` | `253,444` / `247.5 MB` | `269%` | `81%` | `44.2°C` |
| 8 | `14:16:48` | `249,044` / `243.2 MB` | `265%` | `81%` | `44.3°C` |
| 9 | `14:17:49` | `266,935` / `260.7 MB` | `270%` | `81%` | `44.0°C` |
| 10 | `14:18:50` | `291,586` / `284.8 MB` | `268%` | `81%` | `44.0°C` |
| 11 | `14:19:52` | `274,774` / `268.3 MB` | `268%` | `81%` | `44.0°C` |
| 12 | `14:20:53` | `266,550` / `260.3 MB` | `269%` | `81%` | `44.0°C` |

## 4. Nhận xét & Hạn chế
- **Hiệu quả tối ưu CPU:** tải CPU giảm một nửa từ `452%–531%` xuống còn `256%–270%` ổn định suốt 12 phút.
- **Ổn định nhiệt & pin:** nhiệt độ duy trì ở `43.9°C–44.4°C` (không tăng thêm), pin chỉ giảm `1%` (`82% → 81%`).
- **Bộ nhớ:** RAM PSS dao động `235.7–284.8 MB`, GC hoạt động bình thường (hạ từ đỉnh phút 10 xuống `260.3 MB` ở phút 12), không rò bộ nhớ nghiêm trọng.
- **So với giả thuyết ban đầu (`≥ 10 FPS`):** thực đo đạt **`5.89 FPS`** trên chip `MT6765G` — thấp hơn giả thuyết nhưng ổn định và phù hợp với giới hạn CPU di động tầm thấp.