package local.puentehdmi.visor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.ImageDecoder;
import android.graphics.Point;
import android.graphics.Rect;
import android.provider.Settings;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DesktopActivity extends Activity {
    private static WeakReference<DesktopActivity> current = new WeakReference<>(null);
    private TextView feedback;
    private TextView heading;
    private GridView grid;
    private FrameLayout dockSlot;
    private DesktopTheme.Wallpaper wallpaper;
    private DesktopTheme.WindowBacking windowBacking;
    private List<ResolveInfo> apps;
    private List<ResolveInfo> visibleApps = new ArrayList<>();
    private final Set<String> pinned = new LinkedHashSet<>();
    private final List<String> recent = new ArrayList<>();
    private final Set<String> open = new LinkedHashSet<>();
    private final Set<String> maximized = new LinkedHashSet<>();
    private String panel = "home";
    private boolean dockReady;
    private WindowTaskClient windowTasks;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        current = new WeakReference<>(this);
        Display display = currentDisplay();
        Log.i("VisorHDMI", "Phone desktop display=" + (display == null ? "unknown" : display.getDisplayId()));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        DisplayOutput.requestRate(getWindow(), display, getIntent().getIntExtra("refresh_hz", 0));
        apps = launcherApps();
        String saved = getPreferences(MODE_PRIVATE).getString("desktop_pins", null);
        if (saved == null) {
            for (ResolveInfo app : apps) {
                String name = app.activityInfo.packageName;
                if (name.equals("com.miui.calculator") || name.equals("com.android.settings")) pinned.add(name);
            }
        } else if (!saved.isEmpty()) {
            pinned.addAll(Arrays.asList(saved.split(",")));
        }
        String history = getPreferences(MODE_PRIVATE).getString("desktop_recent", "");
        if (!history.isEmpty()) recent.addAll(Arrays.asList(history.split(",")));

        LinearLayout shell = new LinearLayout(this);
        FrameLayout surface = new FrameLayout(this);
        wallpaper = new DesktopTheme.Wallpaper(this);
        surface.addView(wallpaper, new FrameLayout.LayoutParams(-1, -1));
        surface.addView(shell, new FrameLayout.LayoutParams(-1, -1));
        windowBacking = new DesktopTheme.WindowBacking(this);
        surface.addView(windowBacking, new FrameLayout.LayoutParams(-1, -1));
        refreshWallpaper();
        shell.setOrientation(LinearLayout.VERTICAL);
        LinearLayout workspace = new LinearLayout(this);
        workspace.setOrientation(LinearLayout.VERTICAL);
        workspace.setPadding(dp(32), dp(26), dp(32), dp(18));
        heading = new TextView(this);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(32);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        workspace.addView(heading);
        feedback = new TextView(this);
        feedback.setTextColor(0xffb0e6bb);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setPadding(0, dp(8), 0, dp(16));
        workspace.addView(feedback);
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(140));
        grid.setVerticalSpacing(dp(12));
        grid.setHorizontalSpacing(dp(12));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setOnItemClickListener((parent, view, position, id) -> openApp(visibleApps.get(position)));
        grid.setOnItemLongClickListener((parent, view, position, id) -> {
            togglePin(visibleApps.get(position));
            return true;
        });
        workspace.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        shell.addView(workspace, new LinearLayout.LayoutParams(-1, 0, 1));

        dockSlot = new FrameLayout(this);
        shell.addView(dockSlot, new LinearLayout.LayoutParams(-1, dp(64)));
        setContentView(surface);
        windowTasks = new WindowTaskClient(this, () -> {
            DesktopControlService control = DesktopControlService.active;
            if (control != null) control.syncWindows();
        });
        showPanel(getIntent().getStringExtra("panel"));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        DisplayOutput.requestRate(getWindow(), currentDisplay(), intent.getIntExtra("refresh_hz", 0));
        handleRequest(intent.getStringExtra("panel"));
    }

    private void handleRequest(String requested) {
        switch (requested == null ? "" : requested) {
            case "settings": customize(); break;
            case "sound": DesktopAudioPanel.show(this, this::openSettingsOnPhone); break;
            case "notifications": notificationSettings(); break;
            case "battery": batteryDetails(); break;
            default: showPanel(requested);
        }
    }

    static boolean showOnMonitor(Context from, Display display, String panel, int hz) {
        if (display == null || display.getDisplayId() == Display.DEFAULT_DISPLAY) return false;
        int id = display.getDisplayId();
        DesktopActivity desktop = current.get();
        DesktopControlService service = DesktopControlService.active;
        if (desktop != null && !desktop.isFinishing() && desktop.currentDisplay() != null
                && desktop.currentDisplay().getDisplayId() == id
                && service != null && service.workspaceVisible(id)) {
            desktop.getIntent().putExtra("refresh_hz", hz);
            DisplayOutput.requestRate(desktop.getWindow(), display, hz);
            desktop.handleRequest(panel);
            return true;
        }
        Intent intent = new Intent(from, DesktopActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("panel", panel).putExtra("refresh_hz", hz);
        try {
            if (Build.VERSION.SDK_INT >= 29 && !from.getSystemService(ActivityManager.class)
                    .isActivityStartAllowedOnDisplay(from, id, intent)) return false;
            Bundle options = ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle();
            options.putInt("android.activity.windowingMode", 1);
            from.startActivity(intent, options);
            return true;
        } catch (SecurityException | IllegalArgumentException denied) {
            return false;
        }
    }

    private Button action(String name, Runnable callback) {
        Button button = new Button(this);
        button.setText(name);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> callback.run());
        return button;
    }

    private List<ResolveInfo> findApps(Iterable<String> names) {
        List<ResolveInfo> result = new ArrayList<>();
        for (String name : names) {
            for (ResolveInfo app : apps) {
                if (app.activityInfo.packageName.equals(name)) {
                    result.add(app);
                    break;
                }
            }
        }
        return result;
    }

    private void showPanel(String requested) {
        panel = "apps".equals(requested) || "recent".equals(requested) ? requested : "home";
        switch (panel) {
            case "apps":
                heading.setText("Aplicaciones");
                feedback.setText("Mantén pulsada una app para fijarla o quitarla del escritorio.");
                visibleApps = apps;
                break;
            case "recent":
                heading.setText("Recientes");
                visibleApps = findApps(recent);
                feedback.setText(visibleApps.isEmpty() ? "Aún no has abierto apps desde el escritorio."
                        : "Últimas apps abiertas desde este escritorio.");
                break;
            default:
                heading.setText("Escritorio del teléfono");
                visibleApps = findApps(pinned);
                feedback.setText(visibleApps.isEmpty() ? "Fija accesos desde Aplicaciones." : "Accesos fijados");
                break;
        }
        grid.setAdapter(new LauncherAdapter(visibleApps));
        if (!dockReady) refreshDock();
    }

    private void bringDesktop(String requested) {
        showOnMonitor(this, currentDisplay(), requested, getIntent().getIntExtra("refresh_hz", 0));
    }

    private LinearLayout buildDock() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(8), dp(12), dp(8));
        int opacity = Math.max(217, getPreferences(MODE_PRIVATE).getInt("dock_alpha", 235));
        bar.setBackgroundColor((DesktopTheme.SHELL_SURFACE & 0x00ffffff) | (opacity << 24));
        addIcon(bar, "Inicio", DesktopTheme.icon(this, "home"), () -> bringDesktop("home"));
        addIcon(bar, "Aplicaciones", DesktopTheme.icon(this, "apps"), () -> bringDesktop("apps"));
        addIcon(bar, "Recientes", DesktopTheme.icon(this, "recent"), () -> bringDesktop("recent"));
        Set<String> taskNames = new LinkedHashSet<>(pinned);
        taskNames.addAll(open);
        if (!taskNames.isEmpty()) {
            View separator = new View(this);
            separator.setBackgroundColor(0x55e0f3ff);
            LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(dp(1), dp(30));
            rule.setMargins(dp(7), 0, dp(7), 0);
            bar.addView(separator, rule);
        }
        List<ResolveInfo> shortcuts = findApps(taskNames);
        if (!shortcuts.isEmpty()) {
            HorizontalScrollView scroll = new HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout items = new LinearLayout(this);
            for (ResolveInfo app : shortcuts) {
                String name = app.activityInfo.packageName;
                View icon = addIcon(items, app.loadLabel(getPackageManager()).toString(),
                        app.loadIcon(getPackageManager()), () -> openApp(app));
                icon.setTag("task:" + name);
                icon.setOnContextClickListener(view -> { showTaskMenu(view, app); return true; });
                icon.setOnLongClickListener(view -> { showTaskMenu(view, app); return true; });
                icon.setOnKeyListener((view, key, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_UP || (key != KeyEvent.KEYCODE_MENU
                            && !(key == KeyEvent.KEYCODE_F10 && event.isShiftPressed()))) return false;
                    showTaskMenu(view, app);
                    return true;
                });
            }
            scroll.addView(items);
            bar.addView(scroll, new LinearLayout.LayoutParams(dp(Math.min(shortcuts.size(), 5) * 52), -2));
        }
        addIcon(bar, "Personalizar escritorio", DesktopTheme.icon(this, "settings"), () -> bringDesktop("settings"));
        addIcon(bar, "Cerrar escritorio", DesktopTheme.icon(this, "exit"), this::finishAndRemoveTask);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TaskbarStatus status = new TaskbarStatus(this,
                () -> openSettingsOnPhone(Settings.ACTION_WIFI_SETTINGS),
                () -> bringDesktop("notifications"), () -> bringDesktop("battery"), () -> bringDesktop("sound"));
        bar.addView(status, new LinearLayout.LayoutParams(-2, -1));
        return bar;
    }

    private void showTaskMenu(View anchor, ResolveInfo app) {
        String name = app.activityInfo.packageName;
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 10, 0, open.contains(name) ? "Mostrar ventana" : "Abrir");
        DesktopControlService control = DesktopControlService.active;
        Display display = currentDisplay();
        boolean isOpen = open.contains(name) || (control != null && display != null
                && control.appWindowVisible(display.getDisplayId(), name));
        if (windowTasks.ready() && isOpen) {
            popup.getMenu().add(0, WindowTaskEngine.MINIMIZE, 0, "Minimizar");
            popup.getMenu().add(0, maximized.contains(name) ? WindowTaskEngine.FLOAT : WindowTaskEngine.MAXIMIZE, 0,
                    maximized.contains(name) ? "Restaurar tamaño" : "Ampliar");
            popup.getMenu().add(0, WindowTaskEngine.CLOSE, 0, "Cerrar ventana");
        } else if (!windowTasks.ready()) {
            popup.getMenu().add(0, 11, 0, "Activar controles de ventanas");
        }
        popup.getMenu().add(0, 12, 0, pinned.contains(name) ? "Quitar de la barra" : "Fijar en la barra");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 10) openApp(app);
            else if (id == 11) WindowTaskClient.authorize(this);
            else if (id == 12) togglePin(app);
            else applyWindowCommand(name, id);
            return true;
        });
        popup.show();
    }

    static DesktopActivity displayedOn(int displayId) {
        DesktopActivity desktop = current.get();
        Display display = desktop == null ? null : desktop.currentDisplay();
        return desktop == null || desktop.isFinishing() || display == null || displayId != display.getDisplayId()
                ? null : desktop;
    }

    boolean windowControlsReady() { return windowTasks != null && windowTasks.ready(); }

    boolean sendBack(java.util.function.IntConsumer finished) {
        Display display = currentDisplay();
        if (display == null || !windowControlsReady()) return false;
        windowTasks.run(display.getDisplayId(), null, WindowTaskEngine.BACK, null, finished);
        return true;
    }

    String titleForWindow(String name) {
        for (ResolveInfo app : apps) {
            if (app.activityInfo.packageName.equals(name)) return app.loadLabel(getPackageManager()).toString();
        }
        return null;
    }

    boolean windowIsMaximized(String name) { return maximized.contains(name); }

    void setWindowBackings(List<Rect> bounds) {
        windowBacking.setBounds(bounds);
    }

    boolean canDrawWindowBackings() {
        return windowBacking.isAttachedToWindow() && windowBacking.getWindowVisibility() == View.VISIBLE;
    }

    void keepWindowInDock(String app) {
        if (!pinned.contains(app) && open.add(app)) {
            dockSlot.post(() -> {
                if (!isFinishing() && !isDestroyed()) refreshDock();
            });
        }
    }

    void reserveWindowCaption(String app, Rect workArea) {
        Display display = currentDisplay();
        if (display == null || !windowControlsReady()) return;
        windowTasks.run(display.getDisplayId(), app, WindowTaskEngine.RESERVE_CAPTION, workArea, result -> {
            if (result == WindowTaskEngine.OK) {
                DesktopControlService control = DesktopControlService.active;
                if (control != null) control.syncWindows();
            }
        });
    }

    @SuppressWarnings("deprecation")
    void applyWindowCommand(String app, int command) {
        Display display = currentDisplay();
        if (display == null || !windowControlsReady()) return;
        Point size = new Point();
        display.getRealSize(size);
        Rect bounds = command == WindowTaskEngine.FLOAT
                ? TaskbarPolicy.launchBounds(size.x, size.y, dp(64), captionSpace()) : null;
        windowTasks.run(display.getDisplayId(), app, command, bounds, result -> {
            if (result == WindowTaskEngine.OK) {
                boolean dockChanged = false;
                if (command == WindowTaskEngine.CLOSE) {
                    dockChanged = open.remove(app);
                    maximized.remove(app);
                } else {
                    dockChanged = open.add(app);
                    if (command == WindowTaskEngine.MAXIMIZE) maximized.add(app);
                    if (command == WindowTaskEngine.FLOAT) maximized.remove(app);
                }
                if (dockChanged && !pinned.contains(app)) refreshDock();
                DesktopControlService control = DesktopControlService.active;
                if (control != null) control.syncWindows();
            } else {
                showWindowError(result);
            }
        });
    }

    private void showWindowError(int result) {
        String reason = result == WindowTaskEngine.AMBIGUOUS ? "Hay varias ventanas de esta app en el monitor."
                : result == WindowTaskEngine.MISSING ? "La ventana ya se cerró o cambió de pantalla."
                : "Android no pudo aplicar el cambio a esta ventana.";
        Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
    }

    private View addIcon(LinearLayout bar, String label, Drawable icon, Runnable run) {
        View button = DesktopTheme.button(this, label, icon, run);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
        params.setMargins(dp(2), 0, dp(2), 0);
        bar.addView(button, params);
        return button;
    }

    private void refreshDock() {
        DesktopControlService control = DesktopControlService.active;
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        int mode = prefs.getInt("taskbar_mode", prefs.getBoolean("dock_persistent", true) ? 0 : 2);
        dockSlot.removeAllViews();
        dockSlot.addView(buildDock(), new FrameLayout.LayoutParams(-1, -1));
        dockReady = true;
        if (control != null && control.showDock(currentDisplay(), mode == 2 ? null : buildDock(), mode)) return;
        if (control != null) control.hideDock();
    }

    static void recoverTaskbar() {
        DesktopActivity desktop = current.get();
        DesktopControlService control = DesktopControlService.active;
        if (desktop == null || desktop.isFinishing() || !desktop.dockReady || control == null
                || control.hasDock()) return;
        desktop.refreshDock();
    }

    private void refreshWallpaper() {
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        wallpaper.preset = Math.max(0, Math.min(2, prefs.getInt("wallpaper_preset", 0)));
        wallpaper.photo = null;
        String saved = prefs.getString("wallpaper_uri", null);
        boolean local = WallpaperPicker.isSelected(this);
        if (local || saved != null) {
            try {
                wallpaper.photo = ImageDecoder.decodeBitmap(
                        local ? ImageDecoder.createSource(WallpaperPicker.imageFile(this))
                                : ImageDecoder.createSource(getContentResolver(), Uri.parse(saved)),
                        (decoder, info, source) -> {
                            int longest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            if (longest > 2560) decoder.setTargetSampleSize((longest + 2559) / 2560);
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
            } catch (Exception unavailable) {
                Toast.makeText(this, "El fondo elegido no está disponible.", Toast.LENGTH_SHORT).show();
            }
        }
        wallpaper.invalidate();
    }

    private void customize() {
        new AlertDialog.Builder(this).setTitle("Personalizar escritorio").setItems(
                new String[]{"Elegir imagen", "Fondo predeterminado", "Transparencia de la barra", "Visibilidad de la barra", "Abrir aplicaciones en ventanas"},
                (dialog, item) -> {
                    SharedPreferences prefs = getPreferences(MODE_PRIVATE);
                    if (item == 0) {
                        WallpaperPicker.openOnPhone(this);
                    } else if (item == 1) {
                        new AlertDialog.Builder(this).setTitle("Fondo predeterminado")
                                .setItems(new String[]{"Azul", "Verde", "Violeta"}, (pick, color) -> {
                                    saveWallpaper(null, color);
                                }).show();
                    } else if (item == 2) {
                        int[] alpha = {217, 235, 255};
                        new AlertDialog.Builder(this).setTitle("Transparencia de la barra")
                                .setItems(new String[]{"Alta", "Media", "Baja"}, (pick, level) -> {
                                    prefs.edit().putInt("dock_alpha", alpha[level]).apply();
                                    refreshDock();
                                }).show();
                    } else if (item == 3) {
                        int mode = prefs.getInt("taskbar_mode", prefs.getBoolean("dock_persistent", true) ? 0 : 2);
                        new AlertDialog.Builder(this).setTitle("Visibilidad de la barra")
                                .setSingleChoiceItems(new String[]{"Automática", "Siempre visible", "Solo en el escritorio"},
                                        mode, (pick, option) -> {
                                            prefs.edit().putInt("taskbar_mode", option).apply();
                                            refreshDock();
                                            pick.dismiss();
                                        }).show();
                    } else {
                        new AlertDialog.Builder(this).setTitle("Abrir aplicaciones en ventanas")
                                .setSingleChoiceItems(new String[]{"En ventanas cuando Android lo permita", "Pantalla completa"},
                                        prefs.getBoolean("open_windowed", true) ? 0 : 1,
                                        (pick, option) -> {
                                            prefs.edit().putBoolean("open_windowed", option == 0).apply();
                                            pick.dismiss();
                                        }).show();
                    }
                }).show();
    }

    static void notifyWallpaperChanged() {
        DesktopActivity activity = current.get();
        if (activity != null) activity.refreshWallpaper();
    }

    private void saveWallpaper(Uri image, int preset) {
        WallpaperPicker.clearSelection(this);
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        String old = prefs.getString("wallpaper_uri", null);
        String next = image == null ? null : image.toString();
        prefs.edit().putString("wallpaper_uri", next).putInt("wallpaper_preset", preset).apply();
        if (old != null && !old.equals(next)) {
            try { getContentResolver().releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException expired) { /* The file provider may have revoked access. */ }
        }
        refreshWallpaper();
    }

    private void togglePin(ResolveInfo app) {
        String name = app.activityInfo.packageName;
        if (!pinned.remove(name)) pinned.add(name);
        getPreferences(MODE_PRIVATE).edit().putString("desktop_pins", String.join(",", pinned)).apply();
        refreshDock();
        showPanel(panel);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (!"home".equals(panel)) showPanel("home");
        else super.onBackPressed();
    }

    static void closeDesktop() {
        DesktopActivity activity = current.get();
        if (activity != null) activity.finishAndRemoveTask();
    }

    @Override protected void onDestroy() {
        if (current.get() == this) {
            current.clear();
            if (DesktopControlService.active != null) DesktopControlService.active.hideDock();
        }
        if (windowTasks != null) windowTasks.release();
        super.onDestroy();
    }

    private List<ResolveInfo> launcherApps() {
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager packages = getPackageManager();
        Map<String, ResolveInfo> unique = new LinkedHashMap<>();
        for (ResolveInfo app : packages.queryIntentActivities(query, 0)) {
            if (!getPackageName().equals(app.activityInfo.packageName)) {
                unique.putIfAbsent(app.activityInfo.packageName, app);
            }
        }
        List<ResolveInfo> result = new ArrayList<>(unique.values());
        Collator collator = Collator.getInstance();
        result.sort(Comparator.comparing(item -> item.loadLabel(packages).toString(), collator));
        return result;
    }

    private void openApp(ResolveInfo app) {
        Display display = currentDisplay();
        if (display == null || display.getDisplayId() == Display.DEFAULT_DISPLAY) {
            feedback.setText("El escritorio secundario necesita el monitor HDMI.");
            return;
        }
        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(new ComponentName(app.activityInfo.packageName, app.activityInfo.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        int id = display.getDisplayId();
        String name = app.activityInfo.packageName;
        DesktopControlService service = DesktopControlService.active;
        boolean visible = service != null && service.appWindowVisible(id, name);
        if (windowControlsReady() && (visible || open.contains(name))) {
            windowTasks.run(id, name, WindowTaskEngine.RESTORE, null, result -> {
                if (result == WindowTaskEngine.MISSING) launchApp(app, display, launch);
                else if (result != WindowTaskEngine.OK) showWindowError(result);
            });
        } else if (!visible) {
            launchApp(app, display, launch);
        }
    }

    private void launchApp(ResolveInfo app, Display display, Intent launch) {
        int id = display.getDisplayId();
        try {
            if (Build.VERSION.SDK_INT >= 29 && !getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(this, id, launch)) {
                feedback.setText("Android no permite abrir esa app en este monitor.");
                return;
            }
            ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(id);
            boolean windowed = getPreferences(MODE_PRIVATE).getBoolean("open_windowed", true)
                    && getPackageManager().hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT);
            if (windowed) launchWindowed(launch, options, display);
            else startActivity(launch, options.toBundle());
            String name = app.activityInfo.packageName;
            if (open.add(name) && !pinned.contains(name)) refreshDock();
            recent.remove(name);
            recent.add(0, name);
            if (recent.size() > 12) recent.remove(12);
            getPreferences(MODE_PRIVATE).edit().putString("desktop_recent", String.join(",", recent)).apply();
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException blocked) {
            feedback.setText("Android no pudo abrir esa app en el monitor.");
        }
    }

    @SuppressWarnings("deprecation")
    private void launchWindowed(Intent launch, ActivityOptions options, Display display) {
        Point displaySize = new Point();
        display.getRealSize(displaySize);
        options.setLaunchBounds(TaskbarPolicy.launchBounds(displaySize.x, displaySize.y, dp(64), captionSpace()));
        Bundle hints = options.toBundle();
        // Android's own freeform launch hint. OEMs may ignore it for an individual app.
        hints.putInt("android.activity.windowingMode", 5);
        try {
            startActivity(launch, hints);
        } catch (IllegalArgumentException | SecurityException unsupported) {
            startActivity(launch, ActivityOptions.makeBasic().setLaunchDisplayId(display.getDisplayId()).toBundle());
        }
    }

    private int captionSpace() {
        return dp(DesktopTheme.CAPTION_HEIGHT) + dp(DesktopTheme.CAPTION_TOP_CLEARANCE);
    }

    private void openSettingsOnPhone(String action) {
        try {
            Intent intent = new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "Abre ese ajuste en el teléfono.", Toast.LENGTH_SHORT).show();
        }
    }

    private void notificationSettings() {
        int count = TaskbarNotifications.activeCount;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Notificaciones");
        if (count < 0) {
            dialog.setMessage("Autoriza el acceso en el teléfono para mostrar el número de notificaciones.")
                    .setPositiveButton("Abrir ajustes", (alert, button) -> openSettingsOnPhone(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } else {
            dialog.setMessage(count + " notificaciones activas")
                    .setPositiveButton("Ver notificaciones", (alert, button) -> {
                        DesktopControlService service = DesktopControlService.active;
                        if (service != null) service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
                    });
        }
        dialog.setNegativeButton("Cerrar", null).show();
    }

    private void batteryDetails() {
        Intent battery = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? -1 : battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? 100 : battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
        boolean charging = battery != null && battery.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
        String details = level < 0 || scale < 1 ? "El nivel no está disponible."
                : Math.round(level * 100f / scale) + "% · " + (charging ? "Conectado a la corriente" : "Usando batería");
        new AlertDialog.Builder(this).setTitle("Batería del teléfono").setMessage(details)
                .setPositiveButton("Listo", null).show();
    }

    @SuppressWarnings("deprecation")
    private Display currentDisplay() {
        return Build.VERSION.SDK_INT >= 30 ? getDisplay() : getWindowManager().getDefaultDisplay();
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private final class LauncherAdapter extends BaseAdapter {
        private final List<ResolveInfo> apps;

        LauncherAdapter(List<ResolveInfo> apps) {
            this.apps = apps;
        }

        @Override public int getCount() { return apps.size(); }
        @Override public Object getItem(int position) { return apps.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View reusable, ViewGroup parent) {
            LinearLayout tile;
            if (reusable == null) {
                tile = new LinearLayout(DesktopActivity.this);
                tile.setPadding(dp(10), dp(12), dp(10), dp(10));
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setMinimumHeight(dp(100));

                ImageView icon = new ImageView(DesktopActivity.this);
                tile.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
                TextView caption = new TextView(DesktopActivity.this);
                caption.setGravity(Gravity.CENTER);
                caption.setTextColor(Color.WHITE);
                caption.setMaxLines(2);
                caption.setPadding(0, dp(6), 0, 0);
                tile.addView(caption, new LinearLayout.LayoutParams(-1, -2));
            } else {
                tile = (LinearLayout) reusable;
            }

            ResolveInfo app = apps.get(position);
            PackageManager packages = getPackageManager();
            ((ImageView) tile.getChildAt(0)).setImageDrawable(app.loadIcon(packages));
            ((TextView) tile.getChildAt(1)).setText(app.loadLabel(packages));
            return tile;
        }
    }
}
