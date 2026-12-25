# Baseline Report v0 (Ngày 10)

- **Nguồn dữ liệu:** `docs/eval/eval_log_day10.csv` (**1.056 frame**, 15 cột)
- **Cỡ mẫu:** 2 ID trong Room DB (`triêu` id=2, `hhhh` id=3) + các frame `unknown` (impostor) + `C7` không mặt (`none`)
- **Chuẩn hóa nhãn khi phân tích:** gộp `C66` → `C6`, `subject_gt = hhh` → `hhhh` (khớp `decision = hhhh`).
- **Hạn chế:** Thiết lập solo (cỡ mẫu nhỏ, thiếu `C2/C3/C9` riêng biệt trong file gộp); một số frame `impostor` dùng ảnh qua màn hình phụ; **kết quả chỉ mang tính kiểm chứng pipeline và chọn ngưỡng tạm, không suy rộng**.

## Kết quả chính
- **C7 (không mặt):** 0/64 false positive (**0.0%**).
- **Tổng latency (`n = 1.056`):** p50 **61.34 ms** / p95 **189.36 ms** (`detect` p50 36.50 ms, `embed` p50 24.52 ms, `match` p50 0.04 ms).
- **Phân bố cosine similarity (chỉ frame detect được):**
    - Genuine (`n = 664`): mean **0.7189**, std **0.1237**, min **0.0375**, max **0.9122**.
    - Impostor (`n = 182`): mean **0.2508**, std **0.2369**, min **−0.2165**, max **0.6874**.
- **Ngưỡng T/M tạm đề xuất:** **`T = 0.60`** (FAR e2e **4.8%**, TRR **95.2%**, TAR **84.4%**) hoặc **`T = 0.65`** (FAR det **3.3%**, TAR det **79.2%**), **`M = 0.05`**.


[//]: # (Điều kiện,#frame &#40;gen / imp&#41;,Detect rate,Top-1 e2e,Top-1 cond,Latency p50 / p95)

[//]: # (C1 Bình thường,255 &#40;58 / 197&#41;,173/255 &#40;67.8%&#41;,112/255 &#40;43.9%&#41;,112/173 &#40;64.7%&#41;,58.0 / 215.0 ms)

[//]: # (C4 Xa/gần,391 &#40;391 / 0&#41;,376/391 &#40;96.2%&#41;,366/391 &#40;93.6%&#41;,366/376 &#40;97.3%&#41;,68.0 / 168.3 ms)

[//]: # (C5 Nhiều mặt,258 &#40;142 / 116&#41;,209/258 &#40;81.0%&#41;,198/258 &#40;76.7%&#41;,198/209 &#40;94.7%&#41;,52.7 / 161.7 ms)

[//]: # (C6 Kính &#40;C66&#41;,88 &#40;88 / 0&#41;,88/88 &#40;100.0%&#41;,87/88 &#40;98.9%&#41;,87/88 &#40;98.9%&#41;,66.1 / 211.4 ms)

[//]: # (C7 Không mặt,64 &#40;0 / 0&#41;,FP: 0/64 &#40;0.0%&#41;,—,—,31.1 / 111.6 ms)