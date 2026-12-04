package local.puentehdmi.visor;

import android.graphics.Rect;

final class TaskbarPolicy {
    static { System.loadLibrary("visor_taskbar"); }
    private TaskbarPolicy() {}

    static native int dockMode(int preference, boolean overlaps, boolean revealed);
    private static native long windowBounds(int width, int height, int reserved);

    static Rect launchBounds(int width, int height, int reserved) {
        long result = windowBounds(width, height, reserved);
        if (result == 0) return null;
        return new Rect((int) ((result >>> 48) & 65535), (int) ((result >>> 32) & 65535),
                (int) ((result >>> 16) & 65535), (int) (result & 65535));
    }
}
