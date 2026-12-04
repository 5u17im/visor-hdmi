package local.puentehdmi.visor;

import android.app.ActivityManager.RunningTaskInfo;
import android.app.ActivityOptions;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

final class WindowTaskEngine {
    static final int CLOSE = 1, MINIMIZE = 2, RESTORE = 3, MAXIMIZE = 4, FLOAT = 5;
    static final int OK = 0, MISSING = 1, AMBIGUOUS = 2, REFUSED = 3;
    private static final Map<Integer, Rect> previousSize = new HashMap<>();

    private WindowTaskEngine() {}

    static synchronized int apply(int user, int display, String app, int action, Rect bounds) {
        if (display <= 0 || app == null || !app.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")
                || app.equals("local.puentehdmi.visor") || action < CLOSE || action > FLOAT) return REFUSED;
        try {
            Class<?> managerType = Class.forName("android.app.IActivityTaskManager");
            Object manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            RunningTaskInfo task = null;
            // Task APIs run in the authorized Shizuku process. A package may have multiple tasks.
            List<?> tasks = (List<?>) managerType.getMethod("getTasks", int.class, boolean.class, boolean.class, int.class)
                    .invoke(manager, 100, false, false, display);
            Class<?> info = Class.forName("android.app.TaskInfo");
            for (Object entry : tasks) {
                RunningTaskInfo candidate = (RunningTaskInfo) entry;
                if (candidate.baseActivity == null || !app.equals(candidate.baseActivity.getPackageName())
                        || info.getField("displayId").getInt(candidate) != display
                        || info.getField("userId").getInt(candidate) != user
                        || (int) info.getMethod("getActivityType").invoke(candidate) != 1) continue;
                if (task != null) return AMBIGUOUS;
                task = candidate;
            }
            if (task == null) return MISSING;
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
}
