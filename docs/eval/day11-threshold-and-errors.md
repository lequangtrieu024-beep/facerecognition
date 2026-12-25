# Báo cáo Chọn ngưỡng & Phân tích lỗi (Ngày 11)

## 1. Ngưỡng chính thức được áp dụng
- **Nguồn dữ liệu chọn ngưỡng:** `docs/eval/eval_log_day10.csv` (1.056 frame).
- **Ngưỡng mới:** `T = 0.60` (hoặc `0.65` nếu chọn theo `FAR_det <= 5%`), `M = 0.05` (thay cho ngưỡng tham khảo ban đầu `0.363` của OpenCV).
- **Lý do:** Tại `T = 0.363`, FAR trên dữ liệu thực tế quá cao; nâng lên `T = 0.60` đưa `FAR_e2e` về `4.8%` (`TRR_e2e = 95.2%`, `TAR_e2e = 84.4%`).
- **Biểu đồ đính kèm:** `docs/eval/roc_curve.png`, `docs/eval/similarity_dist.png`.

## 2. Phân tích lỗi theo từng điều kiện
- **C1 (Bình thường):** Nhóm `unknown` có nhiều frame `NoFace` (82/197) và 61/115 frame detect được bị nhận nhầm ở ngưỡng cũ `0.363` (nguyên nhân chính: `top1_s` của impostor C1 lên tới `0.6874`).
- **C2 (Ánh sáng yếu / ngược sáng):** *(ghi nhận thực tế sau khi chạy xác nhận ở Block 2)*.
- **C4 (Khoảng cách xa/gần):** Ở cự ly xa (`cC4_S01_far`), xuất hiện 15/151 frame `NoFace` và 10 frame bị đẩy xuống `Unknown` do khuôn mặt nhỏ, điểm `top1_s` dao động mạnh (min `0.0375`, std `0.1628`).
- **C5 (Nhiều mặt):** Detect rate đạt 81.0%; 6 frame `unknown` bị nhận nhầm thành `triêu` ở ngưỡng cũ.
- **C6 (Đeo kính):** Detect rate 100%, nhận đúng 87/88 (98.9%); kính không gây suy giảm đáng kể trong mẫu thử.
- **C7 (Không có mặt):** 0/64 false positive (**0.0%**).

## 3. Hạn chế
- Bộ dữ liệu solo cỡ mẫu nhỏ (2 ID trong DB + impostor giả lập qua màn hình phụ).
- Ngưỡng được chọn trên cùng tập dữ liệu hiện có (chưa tách tập calibration/test độc lập), nên cần kiểm chứng lại nếu mở rộng thêm người tham gia.