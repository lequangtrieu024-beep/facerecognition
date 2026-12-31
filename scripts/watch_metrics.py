#!/usr/bin/env python3
"""
Theo doi chi so runtime cua app FaceRecognition tren terminal PC qua ADB
va tu dong xuat CSV moi lan chay, hoac keo toan bo file CSV tu dong tu thiet bi ve may tinh.

Cach chay:
    python scripts/watch_metrics.py                   # In terminal + tu dong luu CSV vao metrics_logs/
    python scripts/watch_metrics.py --pull            # Keo toan bo file CSV tu dong tren dien thoai/XVN ve metrics_logs/
    python scripts/watch_metrics.py --csv out.csv     # Chi dinh file CSV tuy chon tren PC
    python scripts/watch_metrics.py --no-csv          # Chi in terminal, khong tao CSV tren PC
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import os
import re
import subprocess
import sys

DEVICE_CSV_DIR = "/sdcard/Android/data/com.example.facerecognition/files/metrics_csv"

LINE_RE = re.compile(
    r"\[(?P<mode>[^\]]+)\]\s+"
    r"status=(?P<status>.+?)\s+\|\s+"
    r"faces=(?P<faces>\d+)\s+\|\s+"
    r"fps=(?P<fps>[\d.]+)\s+\|\s+"
    r"det=(?P<det>[\d.]+)ms\s+\|\s+"
    r"live=(?P<live>\S+)\s+\|\s+"
    r"emb=(?P<emb>[\d.]+)ms\((?P<backend>[^)]+)\)\s+\|\s+"
    r"match=(?P<match>[\d.]+)ms\s+\|\s+"
    r"top1=(?P<top1>\S+)\s+top2=(?P<top2>\S+)\s+margin=(?P<margin>\S+)\s+T=(?P<T>[\d.]+)\s+\|\s+"
    r"temp=(?P<temp>[\d.]+)C\((?P<thermal>[^)]+)\)\s+\|\s+"
    r"db=(?P<db>\d+)"
    r"(?:\s+\|\s+res=(?P<res>\d+x\d+)\s+zoom=(?P<zoom>[\d.]+)x"
    r"(?:\s+zone=(?P<zone>\S+))?\s+fov=(?P<fov>[\d.]+)deg\s+dist=(?P<dist>\S+)\s+"
    r"width=(?P<width>\S+)\s+max=(?P<max>[\d.]+)m)?"
)


def pick_device(serial: str | None) -> str | None:
    if serial:
        return serial
    out = subprocess.check_output(["adb", "devices"], text=True, stderr=subprocess.STDOUT)
    devices = []
    for line in out.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "device":
            devices.append(parts[0])
    if len(devices) == 1:
        return devices[0]
    if len(devices) > 1:
        print("Co nhieu thiet bi dang ket noi, hay chon bang --serial:")
        for d in devices:
            print(f"  - {d}")
        sys.exit(1)
    print("Khong thay thiet bi Android nao qua ADB.")
    sys.exit(1)


def pull_device_csvs(adb_prefix: list[str], out_dir: str) -> int:
    os.makedirs(out_dir, exist_ok=True)
    print(f"=== Dang keo toan bo file CSV tu {DEVICE_CSV_DIR} ve {out_dir} ===")
    res = subprocess.run(adb_prefix + ["pull", DEVICE_CSV_DIR, out_dir], check=False)
    if res.returncode == 0:
        print(f"=== Hoan tat! Kiem tra thu muc: {os.path.abspath(out_dir)} ===")
    else:
        print("Khong tim thay thu muc metrics_csv tren thiet bi (hay mo app chay it nhat 1 lan truoc).")
    return res.returncode


def main() -> int:
    parser = argparse.ArgumentParser(description="Theo doi & luu CSV chi so app FaceRecognition qua ADB")
    parser.add_argument("--serial", type=str, default=None, help="ADB serial (tu dong chon neu chi co 1 may)")
    parser.add_argument("--csv", type=str, default=None, help="Duong dan file CSV tren PC (mac dinh tu dong tao trong metrics_logs/)")
    parser.add_argument("--no-csv", action="store_true", help="Chi in terminal, khong ghi file CSV tren PC")
    parser.add_argument("--pull", action="store_true", help="Keo toan bo file CSV tu dong tu dien thoai/XVN ve metrics_logs/")
    parser.add_argument("--out-dir", type=str, default="metrics_logs", help="Thu muc luu CSV tren PC (mac dinh: metrics_logs)")
    parser.add_argument("--clear", action="store_true", help="Xoa log cu truoc khi doc")
    args = parser.parse_args()

    dev = pick_device(args.serial)
    adb_prefix = ["adb", "-s", dev] if dev else ["adb"]

    if args.pull:
        return pull_device_csvs(adb_prefix, args.out_dir)

    if args.clear:
        subprocess.run(adb_prefix + ["logcat", "-c"], check=False)

    csv_path = None
    if not args.no_csv:
        if args.csv:
            csv_path = args.csv
        else:
            os.makedirs(args.out_dir, exist_ok=True)
            stamp = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
            csv_path = os.path.join(args.out_dir, f"pc_metrics_{stamp}.csv")

    csv_file = None
    csv_writer = None
    if csv_path:
        parent = os.path.dirname(os.path.abspath(csv_path))
        if parent:
            os.makedirs(parent, exist_ok=True)
        csv_file = open(csv_path, "w", newline="", encoding="utf-8")
        csv_writer = csv.writer(csv_file)
        csv_writer.writerow(
            [
                "pc_time", "mode", "status", "faces", "fps", "det_ms", "liveness",
                "emb_ms", "backend", "match_ms", "top1", "top2", "margin", "T",
                "temp_c", "thermal_mode", "db_count",
                "resolution", "zoom_ratio", "distance_zone", "fov_deg",
                "est_distance", "line_width", "max_range_m",
            ]
        )

    print(f"=== Dang theo doi FaceMetrics tren {dev} (Nhan Ctrl+C de dung) ===")
    if csv_path:
        print(f"=== Tu dong luu CSV tren PC tai: {os.path.abspath(csv_path)} ===")

    proc = subprocess.Popen(
        adb_prefix + ["logcat", "-v", "raw", "-s", "FaceMetrics:I", "*:S"],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
    )

    try:
        assert proc.stdout is not None
        for raw_line in proc.stdout:
            line = raw_line.strip()
            if not line or line.startswith("---------"):
                continue
            now_str = dt.datetime.now().strftime("%H:%M:%S")
            print(f"[{now_str}] {line}", flush=True)

            if csv_writer is not None:
                m = LINE_RE.search(line)
                if m:
                    csv_writer.writerow(
                        [
                            now_str,
                            m.group("mode"),
                            m.group("status"),
                            m.group("faces"),
                            m.group("fps"),
                            m.group("det"),
                            m.group("live"),
                            m.group("emb"),
                            m.group("backend"),
                            m.group("match"),
                            m.group("top1"),
                            m.group("top2"),
                            m.group("margin"),
                            m.group("T"),
                            m.group("temp"),
                            m.group("thermal"),
                            m.group("db"),
                            m.group("res") or "",
                            m.group("zoom") or "",
                            m.group("zone") or "",
                            m.group("fov") or "",
                            m.group("dist") or "",
                            m.group("width") or "",
                            m.group("max") or "",
                        ]
                    )
                    csv_file.flush()
    except KeyboardInterrupt:
        print("\n=== Da dung theo doi FaceMetrics ===")
    finally:
        proc.terminate()
        if csv_file is not None:
            csv_file.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
