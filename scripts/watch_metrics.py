#!/usr/bin/env python3
"""
In trực tiếp toàn bộ chỉ số runtime của app FaceRecognition ra terminal máy tính qua ADB.

Cách chạy:
    python scripts/watch_metrics.py
    python scripts/watch_metrics.py --serial 0123456789ABCDEF
    python scripts/watch_metrics.py --csv metrics_xvn.csv
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import re
import subprocess
import sys

LINE_RE = re.compile(
    r"\[(?P<mode>[^\]]+)\]\s+"
    r"status=(?P<status>\S+)\s+\|\s+"
    r"faces=(?P<faces>\d+)\s+\|\s+"
    r"fps=(?P<fps>[\d.]+)\s+\|\s+"
    r"det=(?P<det>[\d.]+)ms\s+\|\s+"
    r"live=(?P<live>\S+)\s+\|\s+"
    r"emb=(?P<emb>[\d.]+)ms\((?P<backend>[^)]+)\)\s+\|\s+"
    r"match=(?P<match>[\d.]+)ms\s+\|\s+"
    r"top1=(?P<top1>\S+)\s+top2=(?P<top2>\S+)\s+margin=(?P<margin>\S+)\s+T=(?P<T>[\d.]+)\s+\|\s+"
    r"temp=(?P<temp>[\d.]+)C\((?P<thermal>[^)]+)\)\s+\|\s+"
    r"db=(?P<db>\d+)"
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


def main() -> int:
    parser = argparse.ArgumentParser(description="Theo doi chi so app FaceRecognition tren terminal PC")
    parser.add_argument("--serial", type=str, default=None, help="ADB serial (tu dong chon neu chi co 1 may)")
    parser.add_argument("--csv", type=str, default=None, help="Luu them ra file CSV tren may tinh")
    parser.add_argument("--clear", action="store_true", help="Xoa log cu truoc khi doc")
    args = parser.parse_args()

    dev = pick_device(args.serial)
    adb_prefix = ["adb", "-s", dev] if dev else ["adb"]

    if args.clear:
        subprocess.run(adb_prefix + ["logcat", "-c"], check=False)

    csv_file = None
    csv_writer = None
    if args.csv:
        csv_file = open(args.csv, "w", newline="", encoding="utf-8")
        csv_writer = csv.writer(csv_file)
        csv_writer.writerow(
            [
                "pc_time", "mode", "status", "faces", "fps", "det_ms", "liveness",
                "emb_ms", "backend", "match_ms", "top1", "top2", "margin", "T",
                "temp_c", "thermal_mode", "db_count",
            ]
        )

    print(f"=== Dang theo doi FaceMetrics tren {dev} (Nhan Ctrl+C de dung) ===")
    if args.csv:
        print(f"=== Luu CSV tai: {args.csv} ===")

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
