import argparse
import ctypes
from ctypes import wintypes
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from io import BytesIO
from ipaddress import IPv4Address, IPv4Interface
import secrets
import socket
import threading
import time

from PIL import Image, ImageDraw, ImageGrab


PAGE = """<!doctype html>
<html lang="es">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Pantalla del ZenBook</title>
<style>
:root {color-scheme:dark;font:16px system-ui,sans-serif;background:#101614;color:#f3faf6}
* {box-sizing:border-box}
body {margin:0;min-height:100dvh;display:grid;grid-template-rows:auto 1fr}
header {display:flex;gap:12px;align-items:center;justify-content:space-between;padding:12px 16px}
header div {display:flex;gap:8px}
h1 {font-size:1.05rem;margin:0}
button,input {font:inherit;border:1px solid #668078;border-radius:8px;min-height:44px;padding:8px 12px}
button {background:#18382b;color:#edfff4}
button:hover {background:#25533f}
button:active {background:#112e21}
button:focus-visible,input:focus-visible {outline:3px solid #a5f86e;outline-offset:2px}
button:disabled {opacity:.55}
main {min-height:0;display:grid;place-items:center;background:#080b09}
form {display:grid;gap:12px;max-width:420px;padding:24px;width:100%}
p {margin:0;color:#b6cbc0}
img {display:block;width:100%;height:100%;max-height:100dvh;object-fit:contain}
[hidden] {display:none!important}
#visor:fullscreen {background:#080b09}
</style>
</head>
<body>
<header><h1>Pantalla del ZenBook</h1><div>
<button id="fullscreen" type="button" disabled>Pantalla completa</button>
<button id="stop" type="button" disabled>Detener</button>
</div></header>
<main id="visor">
<form id="pair">
<label for="code">Código de conexión</label>
<input id="code" name="code" required autocomplete="off" autocapitalize="none" spellcheck="false">
<button id="start">Ver pantalla</button>
<p id="message" role="status"></p>
</form>
<img id="screen" alt="Escritorio del ZenBook" hidden>
</main>
<script>
const form = document.getElementById("pair");
const code = document.getElementById("code");
const start = document.getElementById("start");
const message = document.getElementById("message");
const screen = document.getElementById("screen");
const fullscreen = document.getElementById("fullscreen");
const stop = document.getElementById("stop");
if (location.hash) {
  code.value = location.hash.slice(1);
  history.replaceState(null, "", "/");
}
function showScreen() {
  code.value = "";
  screen.hidden = false;
  screen.src = "/screen";
  fullscreen.disabled = false;
  stop.disabled = false;
  form.hidden = true;
}
if (new URLSearchParams(location.search).get("listo") === "1") {
  history.replaceState(null, "", "/");
  showScreen();
}
form.addEventListener("submit", async (event) => {
  event.preventDefault();
  start.disabled = true;
  message.textContent = "Conectando…";
  try {
    const response = await fetch("/pair", {method:"POST", body:code.value.trim()});
    if (!response.ok) {
      message.textContent = "El código no coincide con el de esta sesión. Abre el enlace nuevo del ZenBook.";
      return;
    }
    showScreen();
  } catch {
    message.textContent = "La conexión se interrumpió. Vuelve a intentarlo.";
  } finally {
    start.disabled = false;
  }
});
screen.addEventListener("error", () => {
  screen.hidden = true;
  form.hidden = false;
  fullscreen.disabled = true;
  stop.disabled = true;
  message.textContent = "No se pudo abrir el video. Comprueba que no haya otro visor conectado.";
});
fullscreen.addEventListener("click", () => {
  const viewport = document.getElementById("visor");
  viewport.requestFullscreen().catch(() => {
    screen.style.maxHeight = "100dvh";
  });
});
stop.addEventListener("click", async () => {
  stop.disabled = true;
  screen.removeAttribute("src");
  await fetch("/stop", {method:"POST"}).catch(() => {});
  if (document.fullscreenElement) await document.exitFullscreen().catch(() => {});
  screen.hidden = true;
  form.hidden = false;
  fullscreen.disabled = true;
  start.disabled = true;
  message.textContent = "Sesión finalizada.";
});
</script>
</body>
</html>
""".encode("utf-8")


class PointerInfo(ctypes.Structure):
    _fields_ = [
        ("size", wintypes.DWORD),
        ("flags", wintypes.DWORD),
        ("cursor", wintypes.HANDLE),
        ("position", wintypes.POINT),
    ]


def capture_desktop(test_pattern):
    if test_pattern:
        image = Image.new("RGB", (640, 360), (19, 34, 29))
        ImageDraw.Draw(image).text((28, 28), "Puente HDMI: imagen de prueba", fill="white")
        return image

    image = ImageGrab.grab()
    pointer = PointerInfo(size=ctypes.sizeof(PointerInfo))
    if ctypes.windll.user32.GetCursorInfo(ctypes.byref(pointer)) and pointer.flags & 1:
        x, y = pointer.position.x, pointer.position.y
        if 0 <= x < image.width and 0 <= y < image.height:
            draw = ImageDraw.Draw(image)
            points = [(x, y), (x + 19, y + 10), (x + 11, y + 12), (x + 7, y + 19)]
            draw.polygon(points, fill="#abff46", outline="#060b07", width=2)
    return image


class Bridge(ThreadingHTTPServer):
    request_queue_size = 12

    def __init__(self, interface, port, test_pattern):
        self.network = interface.network
        self.code = secrets.token_hex(8)
        self.session = secrets.token_urlsafe(24)
        self.test_pattern = test_pattern
        self.viewer = threading.Lock()
        self.stopping = threading.Event()
        self.last_activity = time.monotonic()
        super().__init__((str(interface.ip), port), Handler)

    def get_request(self):
        connection, client = super().get_request()
        connection.settimeout(4)
        return connection, client

    def verify_request(self, request, client_address):
        return IPv4Address(client_address[0]) in self.network

    def service_actions(self):
        if self.stopping.is_set() or time.monotonic() - self.last_activity > 900:
            threading.Thread(target=self.shutdown, daemon=True).start()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, message, *args):
        pass

    def reply(self, status, body=b"", content_type="text/plain; charset=utf-8", cookie=None, location=None):
        self.send_response(status)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        if cookie:
            self.send_header("Set-Cookie", cookie)
        if location:
            self.send_header("Location", location)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def authenticated(self):
        for entry in self.headers.get("Cookie", "").split(";"):
            name, _, value = entry.strip().partition("=")
            if name == "display_session" and value.isascii() and secrets.compare_digest(value, self.server.session):
                return True
        return False

    def pair(self, incoming, redirect=False):
        if not secrets.compare_digest(incoming.strip().lower(), self.server.code.encode("ascii")):
            self.reply(HTTPStatus.FORBIDDEN, "Código inválido o vencido.".encode("utf-8"))
            return
        self.server.last_activity = time.monotonic()
        cookie = f"display_session={self.server.session}; Path=/; HttpOnly; SameSite=Strict"
        if redirect:
            self.reply(HTTPStatus.SEE_OTHER, cookie=cookie, location="/?listo=1")
        else:
            self.reply(HTTPStatus.NO_CONTENT, cookie=cookie)

    def do_POST(self):
        if self.path == "/pair":
            length = self.headers.get("Content-Length", "0")
            if not length.isdecimal() or not 0 < int(length) <= 64:
                self.reply(HTTPStatus.FORBIDDEN)
                return
            self.pair(self.rfile.read(int(length)))
        elif self.path == "/stop" and self.authenticated():
            self.reply(HTTPStatus.NO_CONTENT)
            self.server.stopping.set()
        else:
            self.reply(HTTPStatus.NOT_FOUND)

    def do_GET(self):
        if self.path.startswith("/ver/"):
            self.pair(self.path.removeprefix("/ver/").encode("latin-1"), redirect=True)
        elif self.path in ("/", "/?listo=1"):
            self.reply(HTTPStatus.OK, PAGE, "text/html; charset=utf-8")
        elif self.path == "/screen" and self.authenticated():
            if not self.server.viewer.acquire(blocking=False):
                self.reply(HTTPStatus.CONFLICT)
                return
            try:
                self.stream_video()
            except (OSError, socket.timeout):
                pass
            finally:
                self.server.viewer.release()
        else:
            self.reply(HTTPStatus.NOT_FOUND)

    def stream_video(self):
        self.send_response(HTTPStatus.OK)
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
        self.end_headers()
        while not self.server.stopping.is_set():
            started = time.monotonic()
            image = capture_desktop(self.server.test_pattern)
            image.thumbnail((1280, 720), Image.Resampling.BILINEAR)
            jpeg = BytesIO()
            image.save(jpeg, format="JPEG", quality=72)
            frame = jpeg.getvalue()
            self.wfile.write(f"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: {len(frame)}\r\n\r\n".encode())
            self.wfile.write(frame)
            self.wfile.write(b"\r\n")
            self.server.last_activity = time.monotonic()
            self.server.stopping.wait(max(0, 1 / 12 - (time.monotonic() - started)))


def main():
    ctypes.windll.user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    parser = argparse.ArgumentParser(description="Duplica la pantalla principal en un navegador de la red local.")
    parser.add_argument("--interface", required=True, type=IPv4Interface, help="IPv4/prefijo de Wi-Fi")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--test-pattern", action="store_true", help="Envía un gráfico de prueba en vez del escritorio")
    args = parser.parse_args()
    if not (args.interface.ip.is_private or args.interface.ip.is_loopback):
        parser.error("Selecciona una IP local.")
    with Bridge(args.interface, args.port, args.test_pattern) as bridge:
        origin = f"http://{args.interface.ip}:{bridge.server_port}"
        print(f"Abre en el Xiaomi: {origin}/ver/{bridge.code}", flush=True)
        try:
            bridge.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            bridge.stopping.set()


if __name__ == "__main__":
    main()
