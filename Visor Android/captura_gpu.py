from contextlib import ExitStack, contextmanager
import ctypes
import os
from pathlib import Path
import sys
import time

from PIL import Image

from captura import DesktopCapture


class GpuCapture:
    def __init__(self, vendor_id):
        self.vendor_id = vendor_id
        self.camera = None
        self.first_frame = None

    def __enter__(self):
        dependencies = Path(os.environ["LOCALAPPDATA"]) / "PuenteHDMI" / "dxcam-0.3.0"
        if str(dependencies) not in sys.path:
            sys.path.append(str(dependencies))
        from dxcam._libs.dxgi import DXGI_ADAPTER_DESC1
        from dxcam.core.device import Device
        from dxcam.core.output import Output
        from dxcam.dxcam import DXCamera
        from dxcam.util.io import enum_dxgi_adapters, enum_dxgi_outputs, get_output_metadata

        adapters = enum_dxgi_adapters()
        metadata = get_output_metadata()
        primary = next((name for name, (_, is_primary, _) in metadata.items() if is_primary), None)
        outputs = (Output(output) for adapter in adapters for output in enum_dxgi_outputs(adapter))
        monitor = next((output for output in outputs if output.devicename == primary), None)
        if monitor is None:
            raise OSError("Windows Graphics Capture no encontró el monitor principal.")

        for adapter in adapters:
            desc = DXGI_ADAPTER_DESC1()
            adapter.GetDesc1(ctypes.byref(desc))
            if desc.VendorId == self.vendor_id:
                self.camera = DXCamera(monitor, Device(adapter), None, output_color="BGRA",
                                       backend="winrt", processor_backend="numpy")
                self.label = "GPU AMD" if self.vendor_id == 0x1002 else "GPU NVIDIA"
                break
        if self.camera is None:
            raise OSError("Windows no encontró la GPU seleccionada.")

        try:
            deadline = time.monotonic() + 1.5
            while time.monotonic() < deadline:
                self.first_frame = self.camera.grab(new_frame_only=True)
                if self.first_frame is not None:
                    return self
                time.sleep(0.025)
            raise OSError("La GPU no entregó cuadros de la pantalla.")
        except Exception:
            self.__exit__(None, None, None)
            raise

    def __exit__(self, *exc):
        if self.camera is not None:
            self.camera.release()
            self.camera = None

    def grab(self):
        pixels = self.first_frame
        self.first_frame = None
        if pixels is None:
            pixels = self.camera.grab(new_frame_only=True)
        if pixels is None:
            return None
        height, width = pixels.shape[:2]
        return Image.frombytes("RGB", (width, height), pixels.tobytes(), "raw", "BGRX")


@contextmanager
def open_capture(mode):
    with ExitStack() as stack:
        if mode == "compat":
            capture = stack.enter_context(DesktopCapture())
            capture.label = "Compatible GDI"
            yield capture
            return

        vendor = 0x10DE if mode == "nvidia" else 0x1002
        try:
            capture = stack.enter_context(GpuCapture(vendor))
        except (ImportError, OSError, RuntimeError) as error:
            if mode != "auto":
                raise OSError("No se pudo iniciar la GPU seleccionada.") from error
            print(f"Captura automática: {error}. Se usará GDI.", flush=True)
            capture = stack.enter_context(DesktopCapture())
            capture.label = "Compatible GDI"
        yield capture
