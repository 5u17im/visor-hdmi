package local.puentehdmi.visor;

import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;
import java.util.TreeSet;

final class DisplayOutput {
    private DisplayOutput() {}

    static Display external(DisplayManager displays) {
        for (Display display : displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (display.getDisplayId() != Display.DEFAULT_DISPLAY) return display;
        }
        return null;
    }

    static int[] rates(Display display) {
        TreeSet<Integer> values = new TreeSet<>();
        values.add(0);
        if (display != null) {
            Display.Mode geometry = display.getMode();
            for (Display.Mode mode : display.getSupportedModes()) {
                if (sameSize(mode, geometry)) values.add(Math.round(mode.getRefreshRate()));
            }
        }
        return values.stream().mapToInt(Integer::intValue).toArray();
    }

    static void requestRate(Window window, Display display, int hz) {
        if (window == null || display == null) return;
        int selected = 0;
        if (hz > 0) {
            Display.Mode geometry = display.getMode();
            for (Display.Mode mode : display.getSupportedModes()) {
                if (sameSize(mode, geometry) && Math.round(mode.getRefreshRate()) == hz) {
                    selected = mode.getModeId();
                    break;
                }
            }
        }
        WindowManager.LayoutParams params = window.getAttributes();
        if (params.preferredDisplayModeId != selected) {
            params.preferredDisplayModeId = selected;
            window.setAttributes(params);
        }
    }

    private static boolean sameSize(Display.Mode a, Display.Mode b) {
        return a.getPhysicalWidth() == b.getPhysicalWidth()
                && a.getPhysicalHeight() == b.getPhysicalHeight();
    }
}
