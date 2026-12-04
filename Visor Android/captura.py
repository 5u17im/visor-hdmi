import ctypes as c
from ctypes import wintypes as w
from PIL import Image


class BitmapHeader(c.Structure):
    _fields_ = [
        ("size", w.DWORD), ("width", w.LONG), ("height", w.LONG),
        ("planes", w.WORD), ("depth", w.WORD), ("compression", w.DWORD),
        ("image_bytes", w.DWORD), ("x_dpi", w.LONG), ("y_dpi", w.LONG),
        ("colors", w.DWORD), ("important_colors", w.DWORD),
    ]


class CursorInfo(c.Structure):
    _fields_ = [("size", w.DWORD), ("flags", w.DWORD), ("icon", w.HANDLE), ("position", w.POINT)]


class IconInfo(c.Structure):
    _fields_ = [
        ("is_icon", w.BOOL), ("x_hotspot", w.DWORD), ("y_hotspot", w.DWORD),
        ("mask", w.HANDLE), ("color", w.HANDLE),
    ]


def function(dll, name, result, *arguments):
    call = getattr(dll, name)
    call.restype = result
    call.argtypes = arguments
    return call


user32 = c.WinDLL("user32", use_last_error=True)
gdi32 = c.WinDLL("gdi32", use_last_error=True)
set_thread_dpi = function(user32, "SetThreadDpiAwarenessContext", w.HANDLE, w.HANDLE)
get_dc = function(user32, "GetDC", w.HDC, w.HWND)
release_dc = function(user32, "ReleaseDC", c.c_int, w.HWND, w.HDC)
get_cursor = function(user32, "GetCursorInfo", w.BOOL, c.POINTER(CursorInfo))
icon_info = function(user32, "GetIconInfo", w.BOOL, w.HANDLE, c.POINTER(IconInfo))
draw_icon = function(user32, "DrawIconEx", w.BOOL, w.HDC, c.c_int, c.c_int, w.HANDLE,
                     c.c_int, c.c_int, w.UINT, w.HANDLE, w.UINT)
get_metrics = function(user32, "GetSystemMetrics", c.c_int, c.c_int)
compatible_dc = function(gdi32, "CreateCompatibleDC", w.HDC, w.HDC)
bitmap = function(gdi32, "CreateDIBSection", w.HANDLE, w.HDC, c.POINTER(BitmapHeader),
                  w.UINT, c.POINTER(c.c_void_p), w.HANDLE, w.DWORD)
select_object = function(gdi32, "SelectObject", w.HANDLE, w.HDC, w.HANDLE)
delete_object = function(gdi32, "DeleteObject", w.BOOL, w.HANDLE)
delete_dc = function(gdi32, "DeleteDC", w.BOOL, w.HDC)
copy_screen = function(gdi32, "BitBlt", w.BOOL, w.HDC, c.c_int, c.c_int, c.c_int,
                       c.c_int, w.HDC, c.c_int, c.c_int, w.DWORD)


class DesktopCapture:
    def __init__(self):
        self.previous_dpi = None
        self.window_dc = self.memory_dc = self.dib = self.previous = None
        self.pixels = c.c_void_p()
        self.last_pixels = None
        self.last_icon = None
        self.hotspot = (0, 0)

    def __enter__(self):
        self.previous_dpi = set_thread_dpi(c.c_void_p(-4))
        try:
            self.width, self.height = get_metrics(0), get_metrics(1)
            self.window_dc = get_dc(None)
            if not self.window_dc:
                raise c.WinError(c.get_last_error())
            self.memory_dc = compatible_dc(self.window_dc)
            header = BitmapHeader(size=c.sizeof(BitmapHeader), width=self.width,
                                  height=-self.height, planes=1, depth=32)
            if self.memory_dc:
                self.dib = bitmap(self.memory_dc, c.byref(header), 0, c.byref(self.pixels), None, 0)
            if not self.dib or not self.pixels:
                raise c.WinError(c.get_last_error())
            previous = select_object(self.memory_dc, self.dib)
            if previous in (None, c.c_void_p(-1).value):
                raise c.WinError(c.get_last_error())
            self.previous = previous
            return self
        except Exception:
            self.__exit__(None, None, None)
            raise

    def __exit__(self, *exc):
        if self.previous:
            select_object(self.memory_dc, self.previous)
        if self.dib:
            delete_object(self.dib)
        if self.memory_dc:
            delete_dc(self.memory_dc)
        if self.window_dc:
            release_dc(None, self.window_dc)
        if self.previous_dpi:
            set_thread_dpi(self.previous_dpi)

    def overlay_cursor(self):
        cursor = CursorInfo(size=c.sizeof(CursorInfo))
        if not get_cursor(c.byref(cursor)) or not cursor.flags & 1 or not cursor.icon:
            return
        if cursor.icon != self.last_icon:
            info = IconInfo()
            if not icon_info(cursor.icon, c.byref(info)):
                return
            self.hotspot = info.x_hotspot, info.y_hotspot
            self.last_icon = cursor.icon
            for handle in (info.mask, info.color):
                if handle:
                    delete_object(handle)
        draw_icon(self.memory_dc, cursor.position.x - self.hotspot[0],
                  cursor.position.y - self.hotspot[1], cursor.icon, 0, 0, 0, None, 3)

    def grab(self):
        if (get_metrics(0), get_metrics(1)) != (self.width, self.height):
            raise OSError("Cambió el tamaño de la pantalla durante la captura.")
        if not copy_screen(self.memory_dc, 0, 0, self.width, self.height, self.window_dc, 0, 0, 0x40CC0020):
            raise c.WinError(c.get_last_error())
        self.overlay_cursor()
        pixels = c.string_at(self.pixels, self.width * self.height * 4)
        if pixels == self.last_pixels:
            return None
        self.last_pixels = pixels
        return Image.frombytes("RGB", (self.width, self.height), pixels, "raw", "BGRX")
