package local.puentehdmi.visor;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public final class TaskbarNotifications extends NotificationListenerService {
    static int activeCount = -1;

    @Override public void onListenerConnected() { updateCount(); }
    @Override public void onNotificationPosted(StatusBarNotification notification) { updateCount(); }
    @Override public void onNotificationRemoved(StatusBarNotification notification) { updateCount(); }
    @Override public void onListenerDisconnected() {
        activeCount = -1;
        TaskbarStatus.refreshCurrent();
    }

    private void updateCount() {
        StatusBarNotification[] notifications = getActiveNotifications();
        int count = 0;
        if (notifications != null) {
            for (StatusBarNotification notification : notifications) {
                if (!notification.isOngoing()
                        && (notification.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) == 0) count++;
            }
        }
        activeCount = count;
        TaskbarStatus.refreshCurrent();
    }
}
