import argparse
from collections import deque
from contextlib import ExitStack
from http import HTTPStatus
import importlib.util
from ipaddress import IPv4Address, IPv4Interface
from io import BytesIO
from pathlib import Path
import re
import secrets
import socket
import threading
import time
from typing import NamedTuple
from urllib.parse import parse_qs, urlsplit

from captura_gpu import open_capture


spec = importlib.util.spec_from_file_location("puente_base", Path(__file__).resolve().parents[1] / "puente.py")
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)

DISCOVER = re.compile(rb"PUENTE_HDMI_DISCOVER_V1 ([0-9a-f]{16})")


class VideoOptions(NamedTuple):
    height: int = 0
    fps: int = 30
    capture: str = "auto"

    @classmethod
    def parse(cls, query):
        args = parse_qs(query, keep_blank_values=True, max_num_fields=3)
        if args.keys() - {"height", "fps", "capture"} or any(len(value) != 1 for value in args.values()):
            raise ValueError("Opciones de video inválidas.")
        height = int(args.get("height", ["0"])[0])
        fps = int(args.get("fps", ["30"])[0])
        capture = args.get("capture", ["auto"])[0]
        if height not in (0, 540, 720, 900, 1080, 1440) or fps not in (15, 30, 60):
            raise ValueError("Resolución o cuadros por segundo inválidos.")
        if capture not in ("auto", "amd", "nvidia", "compat"):
            raise ValueError("Captura inválida.")
        return cls(height, fps, capture)

    def bounds(self):
        height = self.height or 1440
        return round(height * 16 / 9), height


class PinHandler(base.Handler):
    def stream_video(self):
        if self.server.test_pattern:
            super().stream_video()
            return
        self.server.options = self.request_options

        with ExitStack() as stack:
            try:
                capture = stack.enter_context(open_capture(self.request_options.capture))
            except OSError as error:
                print(str(error), flush=True)
                self.reply(HTTPStatus.SERVICE_UNAVAILABLE)
                return

            self.connection.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            self.connection.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 96 * 1024)
            self.send_response(HTTPStatus.OK)
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Frame-Options", "DENY")
            self.send_header("X-Capture-Backend", capture.label)
            self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
            self.end_headers()
            self.send_latest_frames(capture)

    def send_latest_frames(self, capture):
        last_send = 0.0
        previous_jpeg = None
        raw = None
        previous_bounds = None
        while not self.server.stopping.is_set():
            started = time.monotonic()
            options = self.server.options
            image = capture.grab()
            if image is not None:
                raw = image

            bounds = options.bounds()
            changed = raw is not None and (image is not None or bounds != previous_bounds)
            if changed:
                sized = raw.copy() if raw.width > bounds[0] or raw.height > bounds[1] else raw
                sized.thumbnail(bounds)
                output = BytesIO()
                sized.save(output, format="JPEG", quality=84, subsampling="4:2:0")
                previous_jpeg = output.getvalue()
                if bounds != previous_bounds:
                    print(f"Video activo: {sized.width} x {sized.height}; {capture.label}", flush=True)
                previous_bounds = bounds

            if previous_jpeg is not None and (changed or started - last_send >= 1.5):
                header = (
                    f"--frame\r\nContent-Type: image/jpeg\r\n"
                    f"Content-Length: {len(previous_jpeg)}\r\n\r\n"
                ).encode("ascii")
                self.wfile.write(header)
                self.wfile.write(previous_jpeg)
                self.wfile.write(b"\r\n")
                last_send = time.monotonic()
                self.server.last_activity = last_send
            self.server.stopping.wait(max(0, 1.0 / options.fps - (time.monotonic() - started)))

    def do_GET(self):
        resource = urlsplit(self.path)
        if resource.path == "/discover" and not resource.query:
            self.reply(HTTPStatus.OK, b"PUENTE_HDMI_V1")
            return
        if resource.path == "/screen":
            try:
                self.request_options = VideoOptions.parse(resource.query)
            except ValueError:
                self.reply(HTTPStatus.BAD_REQUEST)
                return
            self.path = "/screen"
        super().do_GET()

    def update_options(self, query):
        if not self.authenticated():
            self.reply(HTTPStatus.FORBIDDEN)
            return
        try:
            requested = VideoOptions.parse(query)
        except ValueError:
            self.reply(HTTPStatus.BAD_REQUEST)
            return
        self.server.options = requested._replace(capture=self.server.options.capture)
        self.reply(HTTPStatus.NO_CONTENT)

    def do_POST(self):
        resource = urlsplit(self.path)
        if resource.path == "/options":
            self.update_options(resource.query)
            return
        if self.path != "/pair-pin":
            super().do_POST()
            return

        if self.headers.get("Content-Length") != "6":
            self.reply(HTTPStatus.FORBIDDEN)
            return

        pin = self.rfile.read(6)
        now = time.monotonic()
        bridge = self.server
        with bridge.pin_lock:
            if now >= bridge.pin_until:
                status = HTTPStatus.GONE
            else:
                while bridge.failures and now - bridge.failures[0] > 60:
                    bridge.failures.popleft()
                if len(bridge.failures) >= 12:
                    status = HTTPStatus.TOO_MANY_REQUESTS
                elif not secrets.compare_digest(pin, bridge.pin):
                    bridge.failures.append(now)
                    status = HTTPStatus.FORBIDDEN
                else:
                    status = HTTPStatus.NO_CONTENT
                    bridge.last_activity = now

        cookie = None
        if status == HTTPStatus.NO_CONTENT:
            cookie = f"display_session={bridge.session}; Path=/; HttpOnly; SameSite=Strict"
        self.reply(status, cookie=cookie)


def announce(bridge, sock):
    with sock:
        sock.settimeout(0.5)
        while not bridge.stopping.is_set():
            try:
                request, client = sock.recvfrom(128)
            except TimeoutError:
                continue
            match = DISCOVER.fullmatch(request)
            if match and IPv4Address(client[0]) in bridge.network:
                port = str(bridge.server_port).encode()
                try:
                    sock.sendto(b"PUENTE_HDMI_HERE_V1 " + match.group(1) + b" " + port, client)
                except OSError:
                    if bridge.stopping.is_set():
                        return
                    raise


def main():
    parser = argparse.ArgumentParser(description="Inicia Visor HDMI con detección local y PIN temporal.")
    parser.add_argument("--interface", type=IPv4Interface, required=True)
    parser.add_argument("--port", type=int, default=8766)
    parser.add_argument("--test-pattern", action="store_true")
    args = parser.parse_args()
    if not args.interface.ip.is_private:
        parser.error("Selecciona una conexión de red local.")

    with base.Bridge(args.interface, args.port, args.test_pattern) as bridge:
        bridge.RequestHandlerClass = PinHandler
        bridge.pin = f"{secrets.randbelow(10**6):06d}".encode("ascii")
        bridge.pin_until = time.monotonic() + 600
        bridge.pin_lock = threading.Lock()
        bridge.failures = deque()
        bridge.options = VideoOptions()

        listener = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            listener.bind(("", bridge.server_port))
        except BaseException:
            listener.close()
            raise
        worker = threading.Thread(target=announce, args=(bridge, listener), daemon=True)
        worker.start()
        print(f"Servidor del visor en {args.interface.ip}:{bridge.server_port}", flush=True)
        print(f"PIN del visor: {bridge.pin.decode()}", flush=True)
        try:
            bridge.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            bridge.stopping.set()
            worker.join(2)


if __name__ == "__main__":
    main()
