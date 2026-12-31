#!/usr/bin/env python3
"""
PC Webcam -> Android (XVN / thiết bị không có camera) MJPEG Bridge qua `adb reverse`.

Chạy trên máy tính Windows:
    python scripts/pc_webcam_bridge.py

Script tự động:
1. Mở webcam máy tính (OpenCV CAP_DSHOW trên Windows cho tốc độ mở nhanh).
2. Chạy `adb reverse tcp:8080 tcp:8080` cho các thiết bị Android đang kết nối.
3. Phát luồng MJPEG cục bộ CHỈ trên 127.0.0.1:8080/stream (không mở ra mạng ngoài).

Sau đó mở app FaceRecognition trên XVN và bấm nút "Cam PC".
"""

from __future__ import annotations

import argparse
import json
import platform
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import cv2


class LatestFrameBuffer:
    def __init__(self) -> None:
        self._cond = threading.Condition()
        self._jpeg: bytes | None = None
        self._seq: int = 0
        self._width: int = 0
        self._height: int = 0
        self._stopped: bool = False

    def update(self, jpeg_bytes: bytes, width: int, height: int) -> None:
        with self._cond:
            self._jpeg = jpeg_bytes
            self._width = width
            self._height = height
            self._seq += 1
            self._cond.notify_all()

    def stop(self) -> None:
        with self._cond:
            self._stopped = True
            self._cond.notify_all()

    def get_latest(self) -> tuple[bytes | None, int, int]:
        with self._cond:
            return self._jpeg, self._width, self._height

    def wait_next(self, last_seq: int, timeout: float = 1.0) -> tuple[bytes | None, int]:
        with self._cond:
            if not self._stopped and self._seq == last_seq:
                self._cond.wait(timeout=timeout)
            if self._stopped:
                return None, self._seq
            return self._jpeg, self._seq


def setup_adb_reverse(port: int, serial: str | None) -> None:
    try:
        if serial:
            targets = [serial]
        else:
            out = subprocess.check_output(["adb", "devices"], text=True, stderr=subprocess.STDOUT)
            targets = []
            for line in out.splitlines()[1:]:
                parts = line.strip().split()
                if len(parts) >= 2 and parts[1] == "device":
                    targets.append(parts[0])

        if not targets:
            print("[ADB] Chua thay thiet bi Android nao dang ket noi. Khi ket noi xong, chay:")
            print(f"      adb reverse tcp:{port} tcp:{port}")
            return

        for dev in targets:
            cmd = ["adb", "-s", dev, "reverse", f"tcp:{port}", f"tcp:{port}"]
            res = subprocess.run(cmd, capture_output=True, text=True)
            if res.returncode == 0:
                print(f"[ADB] Reverse OK -> {dev}: tcp:{port} <-> tcp:{port}")
            else:
                print(f"[ADB] Reverse loi tren {dev}: {res.stderr.strip() or res.stdout.strip()}")
    except FileNotFoundError:
        print("[ADB] Khong tim thay lenh 'adb' trong PATH. Hay chay thu cong trong Terminal Android Studio:")
        print(f"      adb reverse tcp:{port} tcp:{port}")
    except Exception as exc:
        print(f"[ADB] Khong the chay adb reverse tu dong: {exc}")


def open_webcam(cam_index: int, width: int, height: int) -> cv2.VideoCapture:
    backends = [cv2.CAP_DSHOW, cv2.CAP_ANY] if platform.system() == "Windows" else [cv2.CAP_ANY]
    for backend in backends:
        cap = cv2.VideoCapture(cam_index, backend)
        if cap.isOpened():
            cap.set(cv2.CAP_PROP_FRAME_WIDTH, width)
            cap.set(cv2.CAP_PROP_FRAME_HEIGHT, height)
            cap.set(cv2.CAP_PROP_BUFFERSIZE, 1)
            ok, frame = cap.read()
            if ok and frame is not None and frame.size > 0:
                return cap
            cap.release()
    raise RuntimeError(
        f"Khong mo duoc webcam index={cam_index}. Kiem tra xem app khac (Zoom/Meet/Emulator) co dang chiem webcam khong."
    )


def make_handler(frame_buf: LatestFrameBuffer, port: int, on_reconfigure):
    class WebcamHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args) -> None:  # noqa: A002
            # Giam log rac moi frame
            pass

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            path = parsed.path
            if path == "/stream":
                self._handle_stream()
            elif path == "/frame.jpg":
                self._handle_single_frame()
            elif path == "/config":
                self._handle_config(parsed.query)
            elif path in ("/", "/status"):
                self._handle_status()
            else:
                self.send_error(404, "Not Found")

        def _handle_config(self, query_str: str) -> None:
            params = parse_qs(query_str)
            try:
                w = int(params.get("w", ["1280"])[0])
                h = int(params.get("h", ["720"])[0])
            except ValueError:
                self.send_error(400, "Invalid width/height")
                return
            w = max(320, min(1920, w))
            h = max(240, min(1080, h))
            actual_w, actual_h = on_reconfigure(w, h)
            payload = json.dumps({"width": actual_w, "height": actual_h}).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)

        def _handle_status(self) -> None:
            _, w, h = frame_buf.get_latest()
            body = (
                f"<html><body style='font-family:sans-serif;background:#111;color:#eee;padding:24px'>"
                f"<h2>PC Webcam Bridge OK ({w}x{h})</h2>"
                f"<p>Stream URL cho app Android: <code>http://127.0.0.1:{port}/stream</code></p>"
                f"<img src='/stream' style='max-width:480px;border:2px solid #22c55e;border-radius:12px'/>"
                f"</body></html>"
            ).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _handle_single_frame(self) -> None:
            jpeg, _, _ = frame_buf.get_latest()
            if jpeg is None:
                self.send_error(503, "Camera warming up")
                return
            self.send_response(200)
            self.send_header("Content-Type", "image/jpeg")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(jpeg)))
            self.end_headers()
            self.wfile.write(jpeg)

        def _handle_stream(self) -> None:
            self.send_response(200)
            self.send_header("Age", "0")
            self.send_header("Cache-Control", "no-cache, private")
            self.send_header("Pragma", "no-cache")
            self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
            self.end_headers()

            last_seq = -1
            try:
                while True:
                    jpeg, seq = frame_buf.wait_next(last_seq, timeout=2.0)
                    if jpeg is None:
                        break
                    if seq == last_seq:
                        continue
                    last_seq = seq
                    header = (
                        b"--frame\r\n"
                        b"Content-Type: image/jpeg\r\n"
                        + f"Content-Length: {len(jpeg)}\r\n\r\n".encode("ascii")
                    )
                    self.wfile.write(header)
                    self.wfile.write(jpeg)
                    self.wfile.write(b"\r\n")
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, OSError):
                pass

    return WebcamHandler


def main() -> int:
    parser = argparse.ArgumentParser(description="PC Webcam MJPEG Bridge cho Android (XVN) qua adb reverse")
    parser.add_argument("--cam", type=int, default=0, help="Chi so webcam (mac dinh: 0)")
    parser.add_argument("--port", type=int, default=8080, help="Cong localhost (mac dinh: 8080)")
    parser.add_argument("--width", type=int, default=1920, help="Chieu rong frame (mac dinh: 1920 Full HD)")
    parser.add_argument("--height", type=int, default=1080, help="Chieu cao frame (mac dinh: 1080 Full HD)")
    parser.add_argument("--hd", action="store_true", help="Ha xuong HD 1280x720")
    parser.add_argument("--sd", action="store_true", help="Ha xuong 640x480 neu muon bang thong thap hon")
    parser.add_argument("--fps", type=float, default=20.0, help="FPS toi da gui sang Android (mac dinh: 20)")
    parser.add_argument("--quality", type=int, default=85, help="Chat luong JPEG 1..100 (mac dinh: 85)")
    parser.add_argument("--no-mirror", action="store_true", help="Tat lat guong ngang")
    parser.add_argument("--serial", type=str, default=None, help="ADB serial cu the (bo trong = tat ca thiet bi)")
    parser.add_argument("--no-adb", action="store_true", help="Khong tu dong chay adb reverse")
    args = parser.parse_args()

    if args.sd:
        args.width, args.height = 640, 480
    elif args.hd:
        args.width, args.height = 1280, 720

    if not args.no_adb:
        setup_adb_reverse(args.port, args.serial)

    print(f"[CAM] Dang mo webcam #{args.cam} ({args.width}x{args.height})...")
    cap = open_webcam(args.cam, args.width, args.height)
    actual_w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
    actual_h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    print(f"[CAM] Da mo webcam OK: {actual_w}x{actual_h} | mirror={not args.no_mirror} | fps_cap={args.fps}")

    frame_buf = LatestFrameBuffer()
    stop_event = threading.Event()
    cap_lock = threading.Lock()
    encode_params = [int(cv2.IMWRITE_JPEG_QUALITY), max(30, min(95, args.quality))]
    min_interval = 1.0 / max(1.0, args.fps)

    def reconfigure_resolution(req_w: int, req_h: int) -> tuple[int, int]:
        with cap_lock:
            cap.set(cv2.CAP_PROP_FRAME_WIDTH, req_w)
            cap.set(cv2.CAP_PROP_FRAME_HEIGHT, req_h)
            aw = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
            ah = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
            print(f"[CAM] Doi do phan giai truc tiep: yeu cau {req_w}x{req_h} -> thuc te {aw}x{ah}")
            return aw, ah

    def capture_loop() -> None:
        while not stop_event.is_set():
            t0 = time.monotonic()
            with cap_lock:
                ok, frame = cap.read()
            if not ok or frame is None:
                time.sleep(0.03)
                continue
            if not args.no_mirror:
                frame = cv2.flip(frame, 1)
            ok_enc, encoded = cv2.imencode(".jpg", frame, encode_params)
            if ok_enc:
                h, w = frame.shape[:2]
                frame_buf.update(encoded.tobytes(), w, h)
            dt = time.monotonic() - t0
            if dt < min_interval:
                time.sleep(min_interval - dt)

    reader = threading.Thread(target=capture_loop, name="webcam-reader", daemon=True)
    reader.start()

    server = ThreadingHTTPServer(("127.0.0.1", args.port), make_handler(frame_buf, args.port, reconfigure_resolution))
    server.daemon_threads = True
    print(f"[HTTP] Dang phat tai http://127.0.0.1:{args.port}/stream")
    print("[INFO] Mo app tren XVN -> bam nut 'Cam PC'. Nhan Ctrl+C de dung.")

    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[INFO] Dang dong PC Webcam Bridge...")
    finally:
        stop_event.set()
        frame_buf.stop()
        server.shutdown()
        server.server_close()
        cap.release()
    return 0


if __name__ == "__main__":
    sys.exit(main())
