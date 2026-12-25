import pandas as pd
import numpy as np

CSV_PATH = "docs/eval/eval_log_day10.csv"
# Danh sách người đã đăng ký trong Room DB (chỉnh lại cho khớp tên bạn đã lưu)
ENROLLED = {"hhhh", "kkk", "S01", "S02", "S03"}

df = pd.read_csv(CSV_PATH)
df["face_detected"] = df["face_detected"].astype(str).str.lower() == "true"
df["is_empty"] = df["condition"].str.upper().str.startswith("C7") | (df["subject_gt"].str.lower() == "none")
df["is_genuine"] = df["subject_gt"].isin(ENROLLED) & (~df["is_empty"])
df["is_impostor"] = (~df["subject_gt"].isin(ENROLLED)) & (~df["is_empty"])
df["total_ms"] = df["detect_ms"] + df["embed_ms"] + df["match_ms"]

print("=== 1. TỔNG QUAN THEO ĐIỀU KIỆN ===")
for cond, g in df.groupby("condition"):
    n = len(g)
    det_rate = g["face_detected"].mean() * 100
    if cond.upper().startswith("C7"):
        fp = g["face_detected"].sum()
        print(f"{cond}: {n} frames | False Positive (detect nhầm): {fp}/{n} ({det_rate:.1f}%)")
    else:
        e2e_ok = (g["decision"] == g["subject_gt"]).sum()
        det_g = g[g["face_detected"]]
        cond_ok = (det_g["decision"] == det_g["subject_gt"]).sum() if len(det_g) else 0
        cond_acc = (cond_ok / len(det_g) * 100) if len(det_g) else 0.0
        p50 = g["total_ms"].median()
        p95 = g["total_ms"].quantile(0.95)
        print(
            f"{cond}: {n} frames | Detect: {det_rate:.1f}% | "
            f"Top-1 e2e: {e2e_ok}/{n} ({e2e_ok/n*100:.1f}%) | "
            f"Top-1 cond: {cond_acc:.1f}% | latency p50={p50:.1f}ms p95={p95:.1f}ms"
        )

print("\n=== 2. PHÂN BỐ COSINE SIMILARITY (top1_s, chỉ frame có mặt) ===")
for label, mask in [("Genuine (người quen)", df["is_genuine"] & df["face_detected"]),
                    ("Impostor (người lạ)", df["is_impostor"] & df["face_detected"])]:
    sub = df.loc[mask, "top1_s"]
    if len(sub) > 0:
        print(f"{label}: n={len(sub)} | mean={sub.mean():.4f} | std={sub.std():.4f} | min={sub.min():.4f} | max={sub.max():.4f}")
    else:
        print(f"{label}: n=0 (chưa có dữ liệu)")

print("\n=== 3. QUÉT NGƯỠNG T (TAR / FAR / FRR / TRR) ===")
gen_df = df[df["is_genuine"]]
imp_df = df[df["is_impostor"]]
print(f"{'T':>6} | {'TAR':>7} | {'FRR':>7} | {'FAR':>7} | {'TRR':>7}")
print("-" * 46)
for t in np.arange(0.25, 0.76, 0.05):
    tar = ((gen_df["face_detected"]) & (gen_df["top1_s"] >= t)).mean() * 100 if len(gen_df) else 0.0
    frr = 100.0 - tar
    far = ((imp_df["face_detected"]) & (imp_df["top1_s"] >= t)).mean() * 100 if len(imp_df) else 0.0
    trr = 100.0 - far
    print(f"{t:6.2f} | {tar:6.1f}% | {frr:6.1f}% | {far:6.1f}% | {trr:6.1f}%")