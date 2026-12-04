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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

final class WorkspaceCaptions {
    private static final int TYPE = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
    private final Map<String, Caption> captions = new LinkedHashMap<>();
    private final Context context;
    private final WindowManager manager;
    private final int height;

    WorkspaceCaptions(Context context) {
        this.context = context;
        manager = context.getSystemService(WindowManager.class);
        height = dp(48);
    }

    boolean update(DesktopActivity desktop, Map<String, Rect> visible, Point screen) {
        boolean added = false;
        Iterator<Map.Entry<String, Caption>> previous = captions.entrySet().iterator();
        while (previous.hasNext()) {
            Map.Entry<String, Caption> entry = previous.next();
            if (!visible.containsKey(entry.getKey())) {
                remove(entry.getValue());
                previous.remove();
            }
        }
        for (Map.Entry<String, Rect> entry : visible.entrySet()) {
            String app = entry.getKey();
            Rect bounds = new Rect(entry.getValue());
            String title = desktop.titleForWindow(app);
            if (title == null) continue;
            if (!bounds.intersect(0, 0, screen.x, screen.y)) continue;
            int top = Math.max(dp(24), Math.min(bounds.top - height, screen.y - height));
            Caption caption = captions.get(app);
            if (caption == null) {
                caption = new Caption(desktop, app, title);
                try {
                    caption.position(bounds, top);
                    manager.addView(caption.frame, caption.frameLayout);
                    manager.addView(caption.bar, caption.layout);
                    captions.put(app, caption);
                    added = true;
                } catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException detached) {
                    remove(caption);
                    return added;
                }
            } else if (caption.layout.y != top || !caption.bounds.equals(bounds)) {
                caption.position(bounds, top);
                try {
                    manager.updateViewLayout(caption.frame, caption.frameLayout);
                    manager.updateViewLayout(caption.bar, caption.layout);
                }
                catch (IllegalArgumentException | WindowManager.InvalidDisplayException detached) {
                    remove(caption);
                    captions.remove(app);
                }
            }
            boolean maximized = desktop.windowIsMaximized(app);
            caption.maximize.setText(maximized ? "❐" : "□");
            caption.maximize.setContentDescription(maximized ? "Restaurar tamaño" : "Ampliar");
        }
        return added;
    }

    void clear() {
        for (Caption caption : captions.values()) remove(caption);
        captions.clear();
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

    private int dp(int value) { return DesktopTheme.dp(context, value); }

    private final class Caption {
        final Rect bounds = new Rect();
        final View frame = new View(context);
        final LinearLayout bar = new LinearLayout(context);
        final TextView maximize;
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
            frame.setBackground(DesktopTheme.windowFrame(context, android.graphics.Color.TRANSPARENT));
            bar.setBackground(DesktopTheme.windowFrame(context, DesktopTheme.SHELL_SURFACE));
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

        void position(Rect content, int top) {
            bounds.set(content);
            setPosition(layout, content.left, top, content.width());
            setPosition(frameLayout, content.left, content.top, content.width());
            frameLayout.height = content.height();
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
