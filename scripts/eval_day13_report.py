import pandas as pd
import numpy as np
import matplotlib.pyplot as plt
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EVAL_DIR = ROOT / "docs" / "eval"

# ============================================================
# 1. PHÂN TÍCH ACCURACY & NGƯỠNG T/M (eval_log_day10.csv)
# ============================================================
day10 = pd.read_csv(EVAL_DIR / "eval_log_day10.csv")
day10["face_detected"] = day10["face_detected"].astype(str).str.lower() == "true"
day10["cond_clean"] = day10["condition"].replace({"C66": "C6"})
day10["gt_clean"] = day10["subject_gt"].replace({"hhh": "hhhh"})

ENROLLED = {"triêu", "hhhh"}
day10["is_empty"] = (day10["cond_clean"] == "C7") | (day10["gt_clean"].str.lower() == "none")
day10["is_genuine"] = day10["gt_clean"].isin(ENROLLED) & (~day10["is_empty"])
day10["is_impostor"] = (~day10["gt_clean"].isin(ENROLLED)) & (~day10["is_empty"])
day10["total_ms"] = day10["detect_ms"] + day10["embed_ms"] + day10["match_ms"]


def decide_with_threshold(df: pd.DataFrame, threshold_t: float, margin_m: float = 0.05) -> pd.Series:
    """Mô phỏng lại đúng quy tắc quyết định của FaceMatcher.match() với T và M.
    Lưu ý: trong eval_log_day10.csv, id=2 ban đầu đặt tên 'triêu' (clip_01) rồi đổi tên thành 'hhhh' (C4/C5/C6).
    """
    decisions = []
    for _, row in df.iterrows():
        if not row["face_detected"]:
            decisions.append("NoFace")
            continue
        score = float(row["top1_s"]) if pd.notna(row["top1_s"]) else 0.0
        margin_val = float(row["margin"]) if pd.notna(row["margin"]) else None
        pass_t = score >= threshold_t
        pass_m = True if margin_val is None else (margin_val >= margin_m)
        if pass_t and pass_m and pd.notna(row["top1_id"]):
            tid = int(row["top1_id"])
            if tid == 2:
                # Trả tên đúng theo phiên bản tên của id=2 ở clip đó
                decisions.append("triêu" if row["clip_id"] == "clip_01" else "hhhh")
            else:
                decisions.append(f"id_{tid}")
        else:
            decisions.append("Unknown")
    return pd.Series(decisions, index=df.index)


day10["dec_060"] = decide_with_threshold(day10, 0.60, 0.05)
day10["dec_065"] = decide_with_threshold(day10, 0.65, 0.05)

print("=== [1] TỔNG QUAN DATASET DAY 10 ===")
print(f"Tổng frame: {len(day10)}")
print(f"  - Genuine  : {int(day10['is_genuine'].sum())} (detected: {int((day10['is_genuine'] & day10['face_detected']).sum())})")
print(f"  - Impostor : {int(day10['is_impostor'].sum())} (detected: {int((day10['is_impostor'] & day10['face_detected']).sum())})")
print(f"  - C7 Empty : {int(day10['is_empty'].sum())} (FP: {int((day10['is_empty'] & day10['face_detected']).sum())})")
print("Unique clips:", day10["clip_id"].unique().tolist())

print("\n=== [2] CHI TIẾT THEO ĐIỀU KIỆN (T=0.60, M=0.05) ===")
for cond, g in day10.groupby("cond_clean"):
    n = len(g)
    gen_n = int(g["is_genuine"].sum())
    imp_n = int(g["is_impostor"].sum())
    det_n = int(g["face_detected"].sum())
    det_rate = det_n / n * 100.0
    if cond == "C7":
        print(f"{cond}: n={n} | FP={det_n}/{n} ({det_rate:.1f}%) | lat p50={g['total_ms'].median():.1f} p95={g['total_ms'].quantile(0.95):.1f}")
        continue

    # Đánh giá đúng với quy tắc: genuine -> khớp đúng gt_clean; impostor -> Unknown
    expected = g["gt_clean"].where(g["is_genuine"], "Unknown")
    ok_e2e_60 = int((g["dec_060"] == expected).sum())
    det_g = g[g["face_detected"]]
    expected_det = expected.loc[det_g.index]
    ok_cond_60 = int((det_g["dec_060"] == expected_det).sum())

    # Riêng genuine top-1 & impostor TRR ở T=0.60
    gen_g = g[g["is_genuine"]]
    imp_g = g[g["is_impostor"]]
    gen_tar_e2e = (gen_g["dec_060"] == gen_g["gt_clean"]).mean() * 100.0 if len(gen_g) else float("nan")
    gen_det_g = gen_g[gen_g["face_detected"]]
    gen_tar_cond = (gen_det_g["dec_060"] == gen_det_g["gt_clean"]).mean() * 100.0 if len(gen_det_g) else float("nan")
    imp_trr_e2e = (imp_g["dec_060"].isin(["Unknown", "NoFace"])).mean() * 100.0 if len(imp_g) else float("nan")
    imp_far_e2e = (~imp_g["dec_060"].isin(["Unknown", "NoFace"])).mean() * 100.0 if len(imp_g) else float("nan")

    print(
        f"{cond}: n={n} (gen={gen_n}, imp={imp_n}) | det={det_n}/{n} ({det_rate:.1f}%) | "
        f"acc_e2e@0.60={ok_e2e_60}/{n} ({ok_e2e_60/n*100:.1f}%) | "
        f"acc_cond@0.60={ok_cond_60}/{len(det_g)} ({ok_cond_60/len(det_g)*100:.1f}%) | "
        f"gen_TAR_e2e={gen_tar_e2e:.1f}% gen_TAR_cond={gen_tar_cond:.1f}% | "
        f"imp_TRR={imp_trr_e2e:.1f}% imp_FAR={imp_far_e2e:.1f}%"
    )

print("\n=== [3] CHI TIẾT C4 THEO CLIP (GẦN / TRUNG BÌNH / XA) ===")
for clip, g in day10[day10["cond_clean"] == "C4"].groupby("clip_id"):
    n = len(g)
    det = int(g["face_detected"].sum())
    ok60 = int((g["dec_060"] == g["gt_clean"]).sum())
    det_g = g[g["face_detected"]]
    ok60_cond = int((det_g["dec_060"] == det_g["gt_clean"]).sum())
    print(
        f"  {clip}: n={n} | det={det}/{n} ({det/n*100:.1f}%) | "
        f"top1_e2e@0.60={ok60}/{n} ({ok60/n*100:.1f}%) | top1_cond@0.60={ok60_cond}/{det} ({ok60_cond/det*100:.1f}%) | "
        f"score mean={det_g['top1_s'].mean():.3f} min={det_g['top1_s'].min():.3f}"
    )

print("\n=== [4] BẢNG QUÉT NGƯỠNG T (M = 0.05) ===")
gen_all = day10[day10["is_genuine"]]
imp_all = day10[day10["is_impostor"]]
gen_det = gen_all[gen_all["face_detected"]]
imp_det = imp_all[imp_all["face_detected"]]

print("T    | TAR_e2e | FRR_e2e | FAR_e2e | TRR_e2e | MisID_gen | TAR_det | FAR_det")
for t in [0.363, 0.45, 0.50, 0.55, 0.60, 0.65, 0.70]:
    dec_g = decide_with_threshold(gen_all, t, 0.05)
    dec_i = decide_with_threshold(imp_all, t, 0.05)
    dec_gd = dec_g.loc[gen_det.index]
    dec_id = dec_i.loc[imp_det.index]

    tar_e2e = (dec_g == gen_all["gt_clean"]).mean() * 100.0
    misid_gen = ((~dec_g.isin(["Unknown", "NoFace"])) & (dec_g != gen_all["gt_clean"])).mean() * 100.0
    frr_e2e = (dec_g.isin(["Unknown", "NoFace"])).mean() * 100.0
    far_e2e = (~dec_i.isin(["Unknown", "NoFace"])).mean() * 100.0
    trr_e2e = 100.0 - far_e2e
    tar_det = (dec_gd == gen_det["gt_clean"]).mean() * 100.0
    far_det = (~dec_id.isin(["Unknown", "NoFace"])).mean() * 100.0
    print(f"{t:5.3f} | {tar_e2e:6.1f}% | {frr_e2e:6.1f}% | {far_e2e:6.1f}% | {trr_e2e:6.1f}% | {misid_gen:8.1f}% | {tar_det:6.1f}% | {far_det:6.1f}%")

print("\n=== [5] PHÂN BỐ COSINE SIMILARITY ===")
for label, sub in [("Genuine (det)", gen_det["top1_s"]), ("Impostor (det)", imp_det["top1_s"])]:
    print(
        f"{label}: n={len(sub)} | mean={sub.mean():.4f} | std={sub.std():.4f} | "
        f"min={sub.min():.4f} | p10={sub.quantile(0.10):.4f} | p50={sub.median():.4f} | "
        f"p90={sub.quantile(0.90):.4f} | max={sub.max():.4f}"
    )

# ============================================================
# 2. HIỆU NĂNG TRƯỚC / SAU TỐI ƯU & CHẠY BỀN C10 (NGÀY 12)
# ============================================================
b_df = pd.read_csv(EVAL_DIR / "eval_log_day12_before.csv")
a_df = pd.read_csv(EVAL_DIR / "eval_log_day12_after.csv")
b_perf = b_df[b_df["clip_id"] == "C10_perf_before"].copy()
a_perf = a_df[a_df["clip_id"] == "C10_perf_after"].copy()
for d in (b_perf, a_perf):
    d["total_ms"] = d["detect_ms"] + d["embed_ms"] + d["match_ms"]

def perf_summary(d: pd.DataFrame, name: str):
    dur_s = (d["timestamp_ms"].iloc[-1] - d["timestamp_ms"].iloc[0]) / 1000.0
    fps = (len(d) - 1) / dur_s if dur_s > 0 else 0.0
    print(
        f"{name}: n={len(d)}, dur={dur_s:.2f}s, FPS={fps:.2f} | "
        f"det p50={d['detect_ms'].median():.2f} p95={d['detect_ms'].quantile(0.95):.2f} | "
        f"emb p50={d['embed_ms'].median():.2f} p95={d['embed_ms'].quantile(0.95):.2f} mean={d['embed_ms'].mean():.2f} | "
        f"tot p50={d['total_ms'].median():.2f} p95={d['total_ms'].quantile(0.95):.2f} mean={d['total_ms'].mean():.2f}"
    )
    return fps, d["detect_ms"].median(), d["total_ms"].median(), d["total_ms"].quantile(0.95), d["total_ms"].mean()

print("\n=== [6] HIỆU NĂNG TRƯỚC VS SAU TỐI ƯU ===")
b_fps, b_det50, b_tot50, b_tot95, b_totmean = perf_summary(b_perf, "Before")
a_fps, a_det50, a_tot50, a_tot95, a_totmean = perf_summary(a_perf, "After ")

# Biểu đồ 1: Trước vs Sau tối ưu
fig, (ax1, ax2) = plt.subplots(1, 2, figsize=(9.5, 4.0))
bars = ax1.bar(["Trước tối ưu", "Sau tối ưu"], [b_fps, a_fps], color=["#94A3B8", "#10B981"], width=0.5)
ax1.axhline(10.0, color="#EF4444", linestyle="--", linewidth=1.3, label="Giả thuyết ban đầu (10 FPS)")
ax1.set_ylabel("End-to-end FPS")
ax1.set_title("FPS trên OPPO CPH2325 (MT6765G)")
ax1.set_ylim(0, 12)
ax1.legend(loc="upper right", fontsize=8.5)
ax1.grid(axis="y", alpha=0.3)
for bar in bars:
    h = bar.get_height()
    ax1.text(bar.get_x() + bar.get_width() / 2, h + 0.25, f"{h:.2f} FPS", ha="center", fontweight="bold")

metrics_lbl = ["detect p50", "total p50", "total mean", "total p95"]
before_vals = [b_det50, b_tot50, b_totmean, b_tot95]
after_vals = [a_det50, a_tot50, a_totmean, a_tot95]
x = np.arange(len(metrics_lbl))
w = 0.35
ax2.bar(x - w / 2, before_vals, w, label="Trước tối ưu", color="#94A3B8")
ax2.bar(x + w / 2, after_vals, w, label="Sau tối ưu", color="#2563EB")
ax2.set_xticks(x)
ax2.set_xticklabels(metrics_lbl, fontsize=8.5)
ax2.set_ylabel("Latency (ms)")
ax2.set_title("So sánh Latency (ms)")
ax2.legend(fontsize=8.5)
ax2.grid(axis="y", alpha=0.3)
for idx in range(len(metrics_lbl)):
    ax2.text(x[idx] - w / 2, before_vals[idx] + 6, f"{before_vals[idx]:.0f}", ha="center", fontsize=8)
    ax2.text(x[idx] + w / 2, after_vals[idx] + 6, f"{after_vals[idx]:.0f}", ha="center", fontsize=8)

plt.tight_layout()
plt.savefig(EVAL_DIR / "perf_before_after.png", dpi=150)
plt.close()

# Biểu đồ 2: Chạy bền C10 (12 phút)
c10 = pd.read_csv(EVAL_DIR / "c10_sys_stats_after_20261225_140836.csv")
bat_col = "bat_pct" if "bat_pct" in c10.columns else "battery_pct"
print("\n=== [7] CHẠY BỀN C10 (12 PHÚT) ===")
print(
    f"PSS MB: min={c10['pss_mb'].min():.1f}, max={c10['pss_mb'].max():.1f}, mean={c10['pss_mb'].mean():.1f} | "
    f"CPU%: min={c10['cpu_pct'].min():.0f}, max={c10['cpu_pct'].max():.0f}, mean={c10['cpu_pct'].mean():.1f} | "
    f"Temp C: min={c10['temp_c'].min():.1f}, max={c10['temp_c'].max():.1f} | "
    f"Battery: {c10[bat_col].iloc[0]}% -> {c10[bat_col].iloc[-1]}%"
)

fig, axes = plt.subplots(3, 1, figsize=(8.0, 7.2), sharex=True)
axes[0].plot(c10["minute"], c10["pss_mb"], marker="o", color="#2563EB", linewidth=2)
axes[0].set_ylabel("RAM PSS (MB)")
axes[0].set_title("Chạy bền C10 (12 phút) — OPPO CPH2325 (MT6765G, Release)")
axes[0].grid(True, alpha=0.3)

axes[1].plot(c10["minute"], c10["cpu_pct"], marker="s", color="#F59E0B", linewidth=2, label="Sau tối ưu (~266%)")
axes[1].axhline(497.0, color="#EF4444", linestyle="--", linewidth=1.3, label="TB trước tối ưu (~497%)")
axes[1].set_ylabel("CPU (%)")
axes[1].legend(loc="right", fontsize=8.5)
axes[1].grid(True, alpha=0.3)

axes[2].plot(c10["minute"], c10["temp_c"], marker="^", color="#EF4444", linewidth=2)
axes[2].set_ylabel("Nhiệt độ pin (°C)")
axes[2].set_xlabel("Thời gian chạy (phút)")
axes[2].set_ylim(42.0, 46.0)
axes[2].grid(True, alpha=0.3)

plt.tight_layout()
plt.savefig(EVAL_DIR / "c10_endurance.png", dpi=150)
plt.close()

print("\nĐã xuất biểu đồ: docs/eval/perf_before_after.png và docs/eval/c10_endurance.png")
