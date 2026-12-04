package local.puentehdmi.visor;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class WorkspaceCaptions {
    private static final int TYPE = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
    private final Map<String, Caption> captions = new LinkedHashMap<>();
    private final Set<String> requestedSpace = new HashSet<>();
    private final Context context;
    private final WindowManager manager;
    private final int height;
    private final int clearance;
    private DesktopActivity desktop;

    WorkspaceCaptions(Context context) {
        this.context = context;
        manager = context.getSystemService(WindowManager.class);
        height = dp(DesktopTheme.CAPTION_HEIGHT);
        clearance = dp(DesktopTheme.CAPTION_TOP_CLEARANCE);
    }

    boolean update(DesktopActivity desktop, Map<String, Rect> visible, Point screen) {
        if (this.desktop != desktop) {
            clear();
            this.desktop = desktop;
        }
        // The workspace can still be drawn even when it is not an interactive
        // window in the accessibility snapshot.
        boolean workspaceVisible = desktop.canDrawWindowBackings();
        boolean added = false;
        Set<String> framed = new HashSet<>();
        List<Rect> backings = new ArrayList<>();
        List<Rect> frontWindows = new ArrayList<>();
        requestedSpace.retainAll(visible.keySet());
        for (Map.Entry<String, Rect> entry : visible.entrySet()) {
            String app = entry.getKey();
            String title = desktop.titleForWindow(app);
            Rect bounds = new Rect(entry.getValue());
            if (title == null || !bounds.intersect(0, 0, screen.x, screen.y)) continue;
            int top = TaskbarPolicy.captionTop(bounds.top, height, clearance);
            Rect titleBounds = new Rect(bounds.left, top, bounds.right, bounds.top);
            // An accessibility overlay is drawn above every app, even when its
            // own window is behind another one.
            boolean titleOccluded = top >= 0 && overlaps(titleBounds, frontWindows);
            boolean frameBelowTitle = workspaceVisible && !overlaps(bounds, frontWindows);
            frontWindows.add(bounds);
            boolean fitsControls = bounds.width() >= dp(48) * 3;
            if (top < 0 || titleOccluded || !fitsControls) {
                desktop.keepWindowInDock(app);
                if (top < 0 && fitsControls && requestedSpace.add(app)) {
                    Rect workArea = new Rect(0, clearance + height, screen.x, screen.y - dp(64));
                    desktop.reserveWindowCaption(app, workArea);
                }
                continue;
            }
            requestedSpace.remove(app);
            Caption caption = captions.get(app);
            if (caption == null) {
                caption = new Caption(desktop, app, title);
                try {
                    caption.position(bounds, top, screen, frameBelowTitle);
                    manager.addView(caption.bar, caption.layout);
                    manager.addView(caption.frame, caption.frameLayout);
                    captions.put(app, caption);
                    added = true;
                } catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException detached) {
                    remove(caption);
                    continue;
                }
            } else if (caption.layout.y != top || !caption.bounds.equals(bounds)
                    || caption.frameBelowTitle != frameBelowTitle) {
                caption.position(bounds, top, screen, frameBelowTitle);
                try {
                    manager.updateViewLayout(caption.bar, caption.layout);
                    manager.updateViewLayout(caption.frame, caption.frameLayout);
                } catch (IllegalArgumentException | WindowManager.InvalidDisplayException detached) {
                    remove(caption);
                    captions.remove(app);
                    continue;
                }
            }
            framed.add(app);
            frontWindows.add(titleBounds);
            if (frameBelowTitle) backings.add(bounds);
            boolean maximized = desktop.windowIsMaximized(app);
            caption.maximize.setText(maximized ? "❐" : "□");
            caption.maximize.setContentDescription(maximized ? "Restaurar tamaño" : "Ampliar");
        }
        Iterator<Map.Entry<String, Caption>> previous = captions.entrySet().iterator();
        while (previous.hasNext()) {
            Map.Entry<String, Caption> entry = previous.next();
            if (!framed.contains(entry.getKey())) {
                remove(entry.getValue());
                previous.remove();
            }
        }
        desktop.setWindowBackings(backings);
        return added;
    }

    void clear() {
        for (Caption caption : captions.values()) remove(caption);
        captions.clear();
        requestedSpace.clear();
        if (desktop != null) {
            desktop.setWindowBackings(Collections.emptyList());
            desktop = null;
        }
    }

    private void remove(Caption caption) {
        for (View view : new View[]{caption.bar, caption.frame}) {
            if (view.getParent() == null) continue;
            try { manager.removeViewImmediate(view); }
            catch (IllegalArgumentException detached) { /* The display can detach first. */ }
        }
    }

    private void setPosition(WindowManager.LayoutParams params, int x, int y, int width) {
        params.x = x;
        params.y = y;
        params.width = width;
    }

    private static boolean overlaps(Rect bounds, List<Rect> others) {
        for (Rect other : others) {
            if (Rect.intersects(bounds, other)) return true;
        }
        return false;
    }

    private int dp(int value) { return DesktopTheme.dp(context, value); }

    private final class Caption {
        final Rect bounds = new Rect();
        final View frame = new View(context);
        final LinearLayout bar = new LinearLayout(context);
        final TextView maximize;
        boolean frameBelowTitle;
        final WindowManager.LayoutParams layout = new WindowManager.LayoutParams(-2, height, TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        final WindowManager.LayoutParams frameLayout = new WindowManager.LayoutParams(-2, -2, TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);

        Caption(DesktopActivity desktop, String app, String title) {
            layout.gravity = Gravity.TOP | Gravity.LEFT;
            layout.setTitle("Visor HDMI Controles de ventana");
            frameLayout.gravity = layout.gravity;
            frameLayout.setTitle("Visor HDMI Marco de ventana");
            frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frame.setBackground(DesktopTheme.windowFrame(context));
            bar.setBackgroundColor(DesktopTheme.SHELL_SURFACE);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = new TextView(context);
            label.setText(title);
            label.setTextColor(DesktopTheme.SHELL_TEXT);
            label.setPadding(dp(12), 0, 0, 0);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            addButton("−", "Minimizar", () -> desktop.applyWindowCommand(app, WindowTaskEngine.MINIMIZE));
            maximize = addButton("□", "Ampliar", () -> desktop.applyWindowCommand(app,
                    desktop.windowIsMaximized(app) ? WindowTaskEngine.FLOAT : WindowTaskEngine.MAXIMIZE));
            addButton("×", "Cerrar ventana", () -> desktop.applyWindowCommand(app, WindowTaskEngine.CLOSE));
        }

        void position(Rect content, int top, Point screen, boolean frameBelowTitle) {
            bounds.set(content);
            this.frameBelowTitle = frameBelowTitle;
            setPosition(layout, content.left, top, content.width());
            int stroke = dp(1);
            Rect outline = new Rect(content.left - stroke, top - stroke,
                    content.right + stroke, frameBelowTitle ? content.bottom + stroke : content.top);
            outline.intersect(0, 0, screen.x, screen.y);
            setPosition(frameLayout, outline.left, outline.top, outline.width());
            frameLayout.height = outline.height();
        }

        private TextView addButton(String symbol, String title, Runnable action) {
            TextView button = new TextView(context);
            button.setText(symbol);
            button.setTextSize(22);
            button.setTextColor(DesktopTheme.SHELL_TEXT);
            button.setContentDescription(title);
            button.setTooltipText(title);
            button.setGravity(Gravity.CENTER);
            button.setBackground(DesktopTheme.windowButton());
            button.setFocusable(true);
            button.setOnClickListener(view -> action.run());
            bar.addView(button, new LinearLayout.LayoutParams(dp(48), -1));
            return button;
        }
    }
}
