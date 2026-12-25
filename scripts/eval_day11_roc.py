import pandas as pd
import numpy as np
import matplotlib.pyplot as plt

CSV_PATH = "docs/eval/eval_log_day10.csv"
ENROLLED = {"triêu", "hhhh"}

df = pd.read_csv(CSV_PATH)
df["face_detected"] = df["face_detected"].astype(str).str.lower() == "true"
df["cond_clean"] = df["condition"].replace({"C66": "C6"})
df["gt_clean"] = df["subject_gt"].replace({"hhh": "hhhh"})

df["is_empty"] = (df["cond_clean"] == "C7") | (df["gt_clean"].str.lower() == "none")
df["is_genuine"] = df["gt_clean"].isin(ENROLLED) & (~df["is_empty"])
df["is_impostor"] = (~df["gt_clean"].isin(ENROLLED)) & (~df["is_empty"])

gen_det = df[df["is_genuine"] & df["face_detected"]].copy()
imp_det = df[df["is_impostor"] & df["face_detected"]].copy()
gen_all = df[df["is_genuine"]].copy()
imp_all = df[df["is_impostor"]].copy()

# 1. Quét T mịn (bước 0.01) để tìm EER và điểm FAR <= 5%
ts = np.arange(0.00, 1.01, 0.01)
rows = []
for t in ts:
    tar_e2e = (gen_all["face_detected"] & (gen_all["top1_s"] >= t)).mean()
    frr_e2e = 1.0 - tar_e2e
    far_e2e = (imp_all["face_detected"] & (imp_all["top1_s"] >= t)).mean()
    tar_det = (gen_det["top1_s"] >= t).mean()
    far_det = (imp_det["top1_s"] >= t).mean()
    frr_det = 1.0 - tar_det
    rows.append((t, tar_e2e, frr_e2e, far_e2e, tar_det, frr_det, far_det))

res = pd.DataFrame(rows, columns=["T", "TAR_e2e", "FRR_e2e", "FAR_e2e", "TAR_det", "FRR_det", "FAR_det"])

# EER trên tập frame detect được (nơi |FAR_det - FRR_det| nhỏ nhất)
eer_idx = (res["FAR_det"] - res["FRR_det"]).abs().idxmin()
eer_row = res.loc[eer_idx]
print(f"=== EER (detected frames) ===")
print(f"T = {eer_row['T']:.2f} | FAR = {eer_row['FAR_det']*100:.2f}% | FRR = {eer_row['FRR_det']*100:.2f}% | TAR = {eer_row['TAR_det']*100:.2f}%")

# Tìm T nhỏ nhất thỏa FAR_e2e <= 5% và FAR_det <= 5%
cand_e2e = res[res["FAR_e2e"] <= 0.05].iloc[0]
cand_det = res[res["FAR_det"] <= 0.05].iloc[0]
print(f"\n=== CHỌN T THEO RÀNG BUỘC FAR <= 5% ===")
print(f"Theo e2e : T = {cand_e2e['T']:.2f} | TAR_e2e = {cand_e2e['TAR_e2e']*100:.1f}% | FAR_e2e = {cand_e2e['FAR_e2e']*100:.1f}%")
print(f"Theo det : T = {cand_det['T']:.2f} | TAR_det = {cand_det['TAR_det']*100:.1f}% | FAR_det = {cand_det['FAR_det']*100:.1f}%")

# 2. Vẽ biểu đồ ROC (TAR vs FAR trên frame detect được)
plt.figure(figsize=(6, 5))
plt.plot(res["FAR_det"] * 100, res["TAR_det"] * 100, label="ROC (detected frames)", linewidth=2)
plt.scatter([eer_row["FAR_det"] * 100], [eer_row["TAR_det"] * 100], color="red", zorder=5,
            label=f"EER @ T={eer_row['T']:.2f}")
plt.scatter([cand_det["FAR_det"] * 100], [cand_det["TAR_det"] * 100], color="green", zorder=5,
            label=f"FAR<=5% @ T={cand_det['T']:.2f}")
plt.xlabel("FAR (%)")
plt.ylabel("TAR (%)")
plt.title("ROC Curve — YuNet + SFace (Day 10 Data)")
plt.grid(True, alpha=0.3)
plt.legend()
plt.tight_layout()
plt.savefig("docs/eval/roc_curve.png", dpi=150)

# 3. Vẽ phân bố cosine similarity (Genuine vs Impostor)
plt.figure(figsize=(7, 4.5))
plt.hist(gen_det["top1_s"], bins=30, alpha=0.6, label=f"Genuine (n={len(gen_det)})", density=True)
plt.hist(imp_det["top1_s"], bins=30, alpha=0.6, label=f"Impostor (n={len(imp_det)})", density=True)
plt.axvline(0.363, color="gray", linestyle="--", label="OpenCV default T=0.363")
plt.axvline(cand_e2e["T"], color="orange", linestyle="-", label=f"FAR_e2e<=5% T={cand_e2e['T']:.2f}")
plt.axvline(cand_det["T"], color="green", linestyle="-", label=f"FAR_det<=5% T={cand_det['T']:.2f}")
plt.xlabel("Cosine similarity (top1_s)")
plt.ylabel("Density")
plt.title("Phân bố Cosine Similarity — Genuine vs Impostor")
plt.legend()
plt.tight_layout()
plt.savefig("docs/eval/similarity_dist.png", dpi=150)
print("\nĐã lưu biểu đồ: docs/eval/roc_curve.png và docs/eval/similarity_dist.png")