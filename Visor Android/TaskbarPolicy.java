package local.puentehdmi.visor;

import android.graphics.Rect;

final class TaskbarPolicy {
    static { NativeCore.load(null); }
    private TaskbarPolicy() {}

    static native int dockMode(int preference, boolean overlaps, boolean revealed);
    static native int captionTop(int contentTop, int captionHeight, int clearance);
    static native int fitWindowBelowCaption(int top, int bottom, int workTop, int workBottom);
    private static native long windowBounds(int width, int height, int reserved, int captionSpace);

    static Rect launchBounds(int width, int height, int reserved, int captionSpace) {
        long result = windowBounds(width, height, reserved, captionSpace);
        if (result == 0) return null;
        return new Rect((int) ((result >>> 48) & 65535), (int) ((result >>> 32) & 65535),
                (int) ((result >>> 16) & 65535), (int) (result & 65535));
    }
}
