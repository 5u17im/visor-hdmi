package local.puentehdmi.visor;

import android.app.ActivityManager.RunningTaskInfo;
import android.app.ActivityOptions;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

final class WindowTaskEngine {
    static final int CLOSE = 1, MINIMIZE = 2, RESTORE = 3, MAXIMIZE = 4, FLOAT = 5, BACK = 6;
    static final int RESERVE_CAPTION = 7;
    private static final int WINDOWING_MODE_FREEFORM = 5;
    static final int OK = 0, MISSING = 1, AMBIGUOUS = 2, REFUSED = 3;
    private static final Map<Integer, Rect> previousSize = new HashMap<>();

    private WindowTaskEngine() {}

    static synchronized int apply(int user, int display, String app, int action, Rect bounds) {
        if (display <= 0) return REFUSED;
        if (action == BACK) return sendBack(display);
        if (app == null || !app.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")
                || app.equals("local.puentehdmi.visor") || action < CLOSE || action > RESERVE_CAPTION) return REFUSED;
        try {
            Class<?> managerType = Class.forName("android.app.IActivityTaskManager");
            Object manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            // Task APIs run in the authorized Shizuku process. A package may have multiple tasks.
            List<?> tasks = (List<?>) managerType.getMethod("getTasks", int.class, boolean.class, boolean.class, int.class)
                    .invoke(manager, 100, false, false, display);
            Class<?> info = Class.forName("android.app.TaskInfo");
            Map<Integer, RunningTaskInfo> candidates = new HashMap<>();
            int[] eligible = new int[tasks.size()];
            int index = 0;
            for (Object entry : tasks) {
                RunningTaskInfo candidate = (RunningTaskInfo) entry;
                if (candidate.baseActivity == null || !app.equals(candidate.baseActivity.getPackageName())
                        || info.getField("displayId").getInt(candidate) != display
                        || info.getField("userId").getInt(candidate) != user
                        || (int) info.getMethod("getActivityType").invoke(candidate) != 1) continue;
                candidates.put(candidate.taskId, candidate);
                eligible[index++] = info.getField("isVisible").getBoolean(candidate)
                        ? candidate.taskId : -candidate.taskId;
            }
            int selected = NativeCore.selectTask(eligible);
            if (selected == -2) return AMBIGUOUS;
            RunningTaskInfo task = candidates.get(selected);
            if (task == null) return MISSING;
            if (action == RESERVE_CAPTION) {
                if (bounds == null || bounds.isEmpty() || !info.getField("isVisible").getBoolean(task)
                        || (int) info.getMethod("getWindowingMode").invoke(task) != WINDOWING_MODE_FREEFORM) return REFUSED;
                Rect current = (Rect) managerType.getMethod("getTaskBounds", int.class).invoke(manager, task.taskId);
                if (current == null || current.isEmpty()) return REFUSED;
                int bottom = TaskbarPolicy.fitWindowBelowCaption(current.top, current.bottom, bounds.top, bounds.bottom);
                if (bottom < 0) return REFUSED;
                Rect fitted = new Rect(current.left, bounds.top, current.right, bottom);
                managerType.getMethod("resizeTask", int.class, Rect.class, int.class).invoke(manager, task.taskId, fitted, 1);
                return OK;
            }
            if (action == CLOSE) {
                previousSize.remove(task.taskId);
                return (boolean) managerType.getMethod("removeTask", int.class).invoke(manager, task.taskId) ? OK : REFUSED;
            }

            boolean resize = action == MAXIMIZE || action == FLOAT;
            if (resize) {
                Rect oldBounds = (Rect) managerType.getMethod("getTaskBounds", int.class).invoke(manager, task.taskId);
                int oldMode = (int) info.getMethod("getWindowingMode").invoke(task);
                ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(display);
                int targetMode = action == MAXIMIZE ? 1 : 5;
                Bundle hints = options.toBundle();
                hints.putInt("android.activity.windowingMode", targetMode);
                // Reuse the task. A regular activity launch can create a duplicate or skip the OEM transition.
                managerType.getMethod("startActivityFromRecents", int.class, Bundle.class).invoke(manager, task.taskId, hints);
                boolean applied = false;
                List<?> updatedTasks = (List<?>) managerType.getMethod("getTasks", int.class, boolean.class, boolean.class, int.class)
                        .invoke(manager, 100, false, false, display);
                for (Object entry : updatedTasks) {
                    if (((RunningTaskInfo) entry).taskId != task.taskId) continue;
                    applied = (int) info.getMethod("getWindowingMode").invoke(entry) == targetMode;
                    break;
                }
                if (!applied) return REFUSED;
                if (action == MAXIMIZE && oldMode == 5) {
                    previousSize.putIfAbsent(task.taskId, oldBounds);
                } else if (action == FLOAT) {
                    Rect floatingBounds = previousSize.getOrDefault(task.taskId, bounds);
                    if (floatingBounds != null && !floatingBounds.isEmpty()) {
                        managerType.getMethod("resizeTask", int.class, Rect.class, int.class)
                                .invoke(manager, task.taskId, floatingBounds, 1);
                    }
                    previousSize.remove(task.taskId);
                }
                return OK;
            }

            Object token = info.getField("token").get(task);
            Class<?> tokenType = Class.forName("android.window.WindowContainerToken");
            Class<?> transaction = Class.forName("android.window.WindowContainerTransaction");
            Object change = transaction.getConstructor().newInstance();
            if (action == MINIMIZE) {
                transaction.getMethod("setAlwaysOnTop", tokenType, boolean.class).invoke(change, token, false);
            }
            transaction.getMethod("reorder", tokenType, boolean.class).invoke(change, token, action != MINIMIZE);
            Class<?> organizer = Class.forName("android.window.WindowOrganizer");
            organizer.getMethod("applyTransaction", transaction).invoke(organizer.getConstructor().newInstance(), change);
            return OK;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("VisorHDMI", "Android no aplicó la operación de ventana", error);
            return REFUSED;
        }
    }

    private static int sendBack(int display) {
        try {
            Class<?> inputType;
            try { inputType = Class.forName("android.hardware.input.InputManagerGlobal"); }
            catch (ClassNotFoundException older) { inputType = Class.forName("android.hardware.input.InputManager"); }
            Object input = inputType.getMethod("getInstance").invoke(null);
            java.lang.reflect.Method inject = inputType.getMethod("injectInputEvent", InputEvent.class, int.class);
            java.lang.reflect.Method setDisplay = KeyEvent.class.getMethod("setDisplayId", int.class);
            long downTime = android.os.SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0,
                    0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
            setDisplay.invoke(down, display);
            KeyEvent up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP);
            setDisplay.invoke(up, display);
            boolean started = (boolean) inject.invoke(input, down, 2);
            boolean ended = (boolean) inject.invoke(input, up, 2);
            return started && ended ? OK : REFUSED;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("VisorHDMI", "No se pudo enviar Atrás al monitor", error);
            return REFUSED;
        }
    }
}
