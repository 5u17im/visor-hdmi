package local.puentehdmi.visor;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public final class DesktopControlService extends AccessibilityService {
    static DesktopControlService active;
    private WindowManager overlayManager;
    private View pointer;
    private int target = -1;
    private float x, y;
    private int width, height, cursorSize;
    private boolean swiping;
    private float dragX, dragY;

    private WindowManager dockManager;
    private WindowManager.LayoutParams dockLayout;
    private android.widget.FrameLayout dock;
    private View dockBar;
    private View dockHandle;
    private Display dockDisplay;
    private int dockMode;
    private int dockHeight;
    private Boolean collapsed;
    private View selectedTask;
    private long revealUntil;
    private WorkspaceCaptions captions;
    private final android.os.Handler dockEvents = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshVisibility = this::updateDock;
    private final Runnable stopRevealing = this::updateDock;

    boolean showDock(Display display, View bar, int mode) {
        hideDock();
        if (Build.VERSION.SDK_INT < 31 || display == null || display.getDisplayId() == Display.DEFAULT_DISPLAY) return false;
        Context context = createWindowContext(display, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
        dockManager = context.getSystemService(WindowManager.class);
        captions = new WorkspaceCaptions(context);
        dockMode = mode;
        dockDisplay = display;
        dockHeight = DesktopTheme.dp(context, 64);
        if (mode == 2) {
            updateDock();
            return true;
        }
        dock = new android.widget.FrameLayout(context);
        dockBar = bar;
        dock.addView(bar, new android.widget.FrameLayout.LayoutParams(-1, -1));
        dockHandle = DesktopTheme.button(context, "Mostrar barra de tareas",
                DesktopTheme.icon(context, "reveal"), this::revealDock);
        dockHandle.setPadding(0, 0, 0, 0);
        dockHandle.setBackground(DesktopTheme.glass(context, 231, 8));
        dockHandle.setOnHoverListener((view, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_HOVER_ENTER) revealDock();
            return false;
        });
        dock.addView(dockHandle, new android.widget.FrameLayout.LayoutParams(-1, -1));
        dockLayout = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, dockHeight,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        dockLayout.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        dockLayout.setTitle("Visor HDMI Barra de tareas");
        dockHandle.setVisibility(View.GONE);
        try {
            dockManager.addView(dock, dockLayout);
            if (target == display.getDisplayId()) raisePointer();
            updateDock();
            return true;
        } catch (RuntimeException unavailable) {
            if (dock != null) dock.removeView(bar);
            hideDock();
            return false;
        }
    }

    void hideDock() {
        dockEvents.removeCallbacks(refreshVisibility);
        dockEvents.removeCallbacks(stopRevealing);
        if (captions != null) captions.clear();
        captions = null;
        if (dock != null && dockManager != null && dock.getParent() != null) {
            try { dockManager.removeViewImmediate(dock); }
            catch (IllegalArgumentException detached) { /* The monitor can detach first. */ }
        }
        dock = null;
        dockBar = dockHandle = null;
        dockManager = null;
        dockDisplay = null;
        selectedTask = null;
        collapsed = null;
        revealUntil = 0;
    }

    void syncWindows() {
        dockEvents.removeCallbacks(refreshVisibility);
        dockEvents.postDelayed(refreshVisibility, 120);
    }

    private void revealDock() {
        if (dock == null) return;
        revealUntil = android.os.SystemClock.uptimeMillis() + 3500;
        dockEvents.removeCallbacks(stopRevealing);
        dockEvents.postAtTime(stopRevealing, revealUntil);
        updateDock();
    }

    @SuppressWarnings("deprecation")
    private void updateDock() {
        if (dockDisplay == null || !dockDisplay.isValid()) return;
        Point size = new Point();
        dockDisplay.getRealSize(size);
        boolean overlap = false;
        String activePackage = null;
        DesktopActivity desktop = DesktopActivity.displayedOn(dockDisplay.getDisplayId());
        Map<String, Rect> visibleApps = new LinkedHashMap<>();
        List<AccessibilityWindowInfo> windows = getWindowsOnAllDisplays().get(dockDisplay.getDisplayId());
        if (windows != null) {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = window.getRoot();
                CharSequence name = root == null ? null : root.getPackageName();
                if (name != null && getPackageName().contentEquals(name)) break;
                if (name != null && activePackage == null) activePackage = name.toString();
                if (name != null && desktop != null && desktop.windowControlsReady()) {
                    Rect bounds = new Rect();
                    window.getBoundsInScreen(bounds);
                    // Some window managers expose their handles as small, unnamed app windows.
                    boolean decoration = window.getTitle() == null && bounds.height() < DesktopTheme.dp(this, DesktopTheme.CAPTION_HEIGHT);
                    if (!bounds.isEmpty() && !decoration) visibleApps.putIfAbsent(name.toString(), bounds);
                }
                Region exposed = new Region();
                window.getRegionInScreen(exposed);
                if (exposed.op(0, size.y - dockHeight, size.x, size.y, Region.Op.INTERSECT)) {
                    overlap = true;
                }
            }
        }
        if (captions != null && desktop != null && captions.update(desktop, visibleApps, size)
                && target == dockDisplay.getDisplayId()) raisePointer();
        if (dock == null) return;
        View focused = activePackage == null ? null : dockBar.findViewWithTag("task:" + activePackage);
        if (focused != selectedTask) {
            if (selectedTask != null) selectedTask.setSelected(false);
            selectedTask = focused;
            if (selectedTask != null) selectedTask.setSelected(true);
        }
        boolean shrink = TaskbarPolicy.dockMode(dockMode, overlap,
                android.os.SystemClock.uptimeMillis() < revealUntil) == 1;
        if (collapsed != null && collapsed == shrink) return;
        collapsed = shrink;
        dockBar.setVisibility(shrink ? View.GONE : View.VISIBLE);
        dockHandle.setVisibility(shrink ? View.VISIBLE : View.GONE);
        dockLayout.width = shrink ? DesktopTheme.dp(dock.getContext(), 100) : -1;
        dockLayout.height = shrink ? DesktopTheme.dp(dock.getContext(), 18) : dockHeight;
        try { dockManager.updateViewLayout(dock, dockLayout); }
        catch (IllegalArgumentException | WindowManager.InvalidDisplayException removed) { hideDock(); }
    }

    boolean workspaceVisible(int displayId) {
        return appWindowVisible(displayId, getPackageName());
    }

    boolean appWindowVisible(int displayId, String packageName) {
        if (Build.VERSION.SDK_INT < 31) return false;
        List<AccessibilityWindowInfo> windows = getWindowsOnAllDisplays().get(displayId);
        if (windows == null) return false;
        for (AccessibilityWindowInfo window : windows) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null || !packageName.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) {
                continue;
            }
            Rect bounds = new Rect();
            window.getBoundsInScreen(bounds);
            if (!bounds.isEmpty()) return true;
        }
        return false;
    }

    boolean hasDock() {
        return dockDisplay != null && dockDisplay.isValid()
                && (dockMode == 2 || (dock != null && dock.getParent() != null));
    }

    @Override protected void onServiceConnected() {
        active = this;
        DesktopActivity.recoverTaskbar();
    }

    @Override public boolean onUnbind(android.content.Intent intent) {
        active = null;
        hideDock();
        clearPointer();
        return super.onUnbind(intent);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (dockDisplay == null || (event.getEventType() != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) return;
        if (event.getDisplayId() == Display.DEFAULT_DISPLAY) return;
        dockEvents.removeCallbacks(refreshVisibility);
        dockEvents.postDelayed(refreshVisibility, 75);
    }
    @Override public void onInterrupt() { clearPointer(); }

    @SuppressWarnings("deprecation")
    boolean attach(Display display) {
        if (Build.VERSION.SDK_INT < 31 || display.getDisplayId() == Display.DEFAULT_DISPLAY) return false;
        if (display.getDisplayId() == target && pointer != null && pointer.getParent() != null) return true;
        clearPointer();
        Point size = new Point();
        display.getRealSize(size);
        width = size.x;
        height = size.y;
        x = width / 2f;
        y = height / 2f;
        target = display.getDisplayId();
        Context context = createWindowContext(display, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
        overlayManager = context.getSystemService(WindowManager.class);
        cursorSize = Math.max(26, Math.round(26 * context.getResources().getDisplayMetrics().density));
        pointer = new View(context) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                float size = getWidth();
                Path shape = new Path();
                shape.moveTo(3, 3);
                shape.lineTo(size - 3, size * .55f);
                shape.lineTo(size * .52f, size * .60f);
                shape.lineTo(size * .32f, size - 3);
                shape.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xffa9f47e);
                canvas.drawPath(shape, paint);
                paint.setColor(Color.BLACK);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3);
                canvas.drawPath(shape, paint);
            }
        };
        try {
            overlayManager.addView(pointer, pointerLayout());
            return true;
        } catch (RuntimeException denied) {
            pointer = null;
            target = -1;
            return false;
        }
    }

    private WindowManager.LayoutParams pointerLayout() {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(cursorSize, cursorSize,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.setTitle("Visor HDMI Pointer");
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = Math.round(x) - 3;
        p.y = Math.round(y) - 3;
        return p;
    }

    private void raisePointer() {
        if (pointer == null || pointer.getParent() == null) return;
        try {
            overlayManager.removeViewImmediate(pointer);
            overlayManager.addView(pointer, pointerLayout());
        } catch (IllegalArgumentException | WindowManager.InvalidDisplayException removed) {
            clearPointer();
        }
    }

    void clearPointer() {
        if (pointer != null) {
            try { overlayManager.removeViewImmediate(pointer); }
            catch (IllegalArgumentException detached) { /* The monitor may already be disconnected. */ }
        }
        pointer = null;
        target = -1;
        swiping = false;
    }

    void move(float dx, float dy) {
        if (pointer == null) return;
        x = Math.max(0, Math.min(width - 1, x + dx));
        y = Math.max(0, Math.min(height - 1, y + dy));
        if (dockDisplay != null && target == dockDisplay.getDisplayId() && Boolean.TRUE.equals(collapsed)
                && y >= height - DesktopTheme.dp(this, 18)) revealDock();
        try { overlayManager.updateViewLayout(pointer, pointerLayout()); }
        catch (IllegalArgumentException | WindowManager.InvalidDisplayException detached) { clearPointer(); }
    }

    void click(boolean hold) { gesture(x, y, hold ? 650 : 55); }

    void startDrag() {
        dragX = x;
        dragY = y;
    }

    void finishDrag() {
        if (Math.hypot(x - dragX, y - dragY) > 3) {
            send(dragX, dragY, x, y, 360, false);
        }
    }

    void scroll(boolean down) {
        if (swiping || target < 0) return;
        float distance = Math.min(height * .23f, 240);
        float start = Math.max(distance + 10, Math.min(height - distance - 10, y));
        send(x, start, x, start + (down ? -distance : distance), 210, true);
    }

    private void gesture(float atX, float atY, long length) {
        send(atX, atY, atX, atY, length, false);
    }

    private void send(float x1, float y1, float x2, float y2, long length, boolean scroll) {
        if (target < 0) return;
        Path path = new Path();
        path.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) path.lineTo(x2, y2);
        GestureDescription gesture = new GestureDescription.Builder().setDisplayId(target)
                .addStroke(new GestureDescription.StrokeDescription(path, 0, length)).build();
        if (scroll) swiping = true;
        if (!dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription result) { if (scroll) swiping = false; }
            @Override public void onCancelled(GestureDescription result) { if (scroll) swiping = false; }
        }, null) && scroll) swiping = false;
    }

    boolean back() {
        if (target < 0) return false;
        List<AccessibilityWindowInfo> windows = getWindowsOnAllDisplays().get(target);
        if (windows == null) return false;
        for (AccessibilityWindowInfo window : windows) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            if (root.getPackageName() != null && "local.puentehdmi.visor".contentEquals(root.getPackageName())) return false;
            return clickBackButton(root, 0);
        }
        return false;
    }

    private boolean clickBackButton(AccessibilityNodeInfo node, int depth) {
        if (depth > 12 || !node.isVisibleToUser()) return false;
        CharSequence hint = node.getContentDescription();
        String name = hint == null ? "" : hint.toString().trim().toLowerCase(java.util.Locale.ROOT);
        String id = node.getViewIdResourceName();
        boolean namedBack = name.matches("atrás|volver|retroceder|back|navigate up|navegar hacia arriba");
        boolean toolbarBack = id != null && (id.endsWith(":id/up") || id.endsWith(":id/toolbar_back"));
        if ((namedBack || toolbarBack) && node.isEnabled() && node.isClickable()) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && clickBackButton(child, depth + 1)) return true;
        }
        return false;
    }

    AccessibilityNodeInfo textTarget() {
        if (target < 0) return null;
        List<AccessibilityWindowInfo> windows = getWindowsOnAllDisplays().get(target);
        if (windows == null) return null;
        for (AccessibilityWindowInfo window : windows) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = window.getRoot();
            AccessibilityNodeInfo field = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (field != null && field.isEditable() && !field.isPassword()) return field;
        }
        return null;
    }

    boolean type(AccessibilityNodeInfo field, String input) {
        if (target < 0 || field == null || !field.refresh() || field.isPassword()) return false;
        CharSequence currentText = field.isShowingHintText() ? null : field.getText();
        String current = currentText == null ? "" : currentText.toString();
        int a = field.getTextSelectionStart(), b = field.getTextSelectionEnd();
        if (a < 0 || b < 0 || a > current.length() || b > current.length()) a = b = current.length();
        int start = Math.min(a, b), end = Math.max(a, b);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                current.substring(0, start) + input + current.substring(end));
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false;
        int cursor = start + input.length();
        Bundle selection = new Bundle();
        selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor);
        selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor);
        field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection);
        return true;
    }
}
