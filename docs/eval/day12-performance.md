# Báo cáo Hiệu năng & Chạy bền C10 (Ngày 12)

## 1. Cấu hình thiết bị đo
- **Thiết bị:** OPPO CPH2325 (máy thật, bản `release`)
- **SoC:** MediaTek `MT6765G`
- **Android:** `13`
- **RAM:** `3.7G` (`3.5G` used, `121M` free, `1.7M` buff/cache lúc đo)
- **Độ phân giải CameraX:** `480x640` (`ImageAnalysis`, `STRATEGY_KEEP_ONLY_LATEST`)

## 2. Latency & FPS (bản `release`, `C10_perf_before`)
- **Nguồn log:** `docs/eval/eval_log_day12_before.csv`
- **Cỡ mẫu:** `281 frame` trong `100.59s` → **End-to-end FPS: `2.78 FPS`**

| Chỉ số | p50 (ms) | p95 (ms) | p99 (ms) | mean (ms) |
| :--- | :--- | :--- | :--- | :--- |
| `detect_ms` (YuNet) | 142.73 | 202.09 | 267.04 | 148.18 |
| `embed_ms` (SFace) | 181.41 | 238.22 | 303.74 | 188.16 |
| `match_ms` (Cosine 1:N) | 0.27 | 0.70 | 1.23 | 0.33 |
| **`total_ms`** | **324.03** | **434.99** | **600.82** | **336.66** |

## 3. Chạy bền C10 (RAM / CPU / Pin / Nhiệt độ)
| Mốc ghi nhận | RAM `TOTAL PSS` (KB) | CPU (%) | Pin (%) | Nhiệt độ (°C) |
| :--- | :--- | :--- | :--- | :--- |
| Phút 1 (`13:30:43`, lúc mới khởi động) | `26,289` (~25.7 MB) | `508%` | `87%` | `43.5°C` |
| Phút 2 (`13:31:44`, ổn định) | `239,090` (~233.5 MB) | `452%` | `87%` | `43.5°C` |
| Phút 1 lượt 2 (`13:33:03`) | `230,935` (~225.5 MB) | `531%` | `87%` | `43.5°C` |

## 4. Nhận xét & Hạn chế
- **Nút thắt hiệu năng:** `embed_ms` (p50 `181.41 ms`) và `detect_ms` (p50 `142.73 ms`) chiếm >99% tổng thời gian xử lý; `match_ms` gần như bằng 0 (`0.27 ms`).
- **So với giả thuyết ban đầu (`≥ 10 FPS`):** thực đo trên `OPPO CPH2325` (`MT6765G`) đạt **`2.78 FPS`**, thấp hơn giả thuyết do giới hạn phần cứng khi chạy cả 2 model ONNX trên CPU.
- **Bộ nhớ & nhiệt độ:** RAM PSS ổn định quanh **`225–234 MB`**, không tăng liên tục giữa các lượt; tuy nhiên CPU tải cao (`452%–531%`) và nhiệt độ pin duy trì ở mức nóng (**`43.5°C`**).
- **Hạn chế đo C10:** log `c10_sys_stats.txt` bị ghi đè nên chỉ giữ lại mốc đầu ở lượt cuối; cần chạy lại đủ 10–12 phút liên tục nếu muốn đồ thị theo từng phút.