package local.puentehdmi.visor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import java.util.LinkedHashSet;
import java.util.Set;

final class TaskbarStatus extends LinearLayout {
    private static final Set<TaskbarStatus> attached = new LinkedHashSet<>();
    private final ConnectivityManager connectivity;
    private final AudioManager audio;
    private final ImageButton network;
    private final ImageButton notifications;
    private final ImageButton battery;
    private final ImageButton sound;
    private final TextView chargeLabel;
    private final TextView notificationLabel;
    private int charge = -1;
    private boolean charging;
    private boolean receiverRegistered;
    private boolean callbackRegistered;

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                charge = level >= 0 && scale > 0 ? Math.round(level * 100f / scale) : -1;
                charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            }
            refresh();
        }
    };
    private final ConnectivityManager.NetworkCallback networkChanges = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            post(TaskbarStatus.this::refresh);
        }
        @Override public void onLost(Network network) { post(TaskbarStatus.this::refresh); }
    };

    TaskbarStatus(Context context, Runnable wifi, Runnable readNotifications, Runnable batteryDetails, Runnable audioControls) {
        super(context);
        connectivity = context.getSystemService(ConnectivityManager.class);
        audio = context.getSystemService(AudioManager.class);
        setGravity(Gravity.CENTER_VERTICAL);
        network = statusButton("Conectividad", "network", wifi);
        notifications = statusButton("Notificaciones", "notifications", readNotifications);
        notificationLabel = new TextView(context);
        notificationLabel.setTextColor(0xffeff6ff);
        notificationLabel.setTextSize(13);
        addView(notificationLabel);
        battery = statusButton("Batería", "battery", batteryDetails);
        chargeLabel = new TextView(context);
        chargeLabel.setTextColor(0xffeff6ff);
        chargeLabel.setTextSize(13);
        chargeLabel.setPadding(0, 0, DesktopTheme.dp(context, 4), 0);
        addView(chargeLabel);
        sound = statusButton("Sonido", "sound", audioControls);

        LinearLayout calendar = new LinearLayout(context);
        calendar.setOrientation(VERTICAL);
        calendar.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        int pad = DesktopTheme.dp(context, 12);
        calendar.setPadding(pad, 0, pad, 0);
        calendar.setMinimumWidth(DesktopTheme.dp(context, 94));
        TextClock time = new TextClock(context);
        time.setFormat12Hour("h:mm a");
        time.setFormat24Hour("HH:mm");
        time.setTextSize(16);
        time.setTextColor(0xffeff6ff);
        TextClock date = new TextClock(context);
        date.setFormat12Hour("dd/MM/yyyy");
        date.setFormat24Hour("dd/MM/yyyy");
        date.setTextSize(12);
        date.setTextColor(0xffc5d3e8);
        calendar.addView(time);
        calendar.addView(date);
        addView(calendar);
        refresh();
    }

    private ImageButton statusButton(String label, String glyph, Runnable action) {
        ImageButton button = DesktopTheme.button(getContext(), label, DesktopTheme.icon(getContext(), glyph), action);
        int size = DesktopTheme.dp(getContext(), 48);
        addView(button, size, size);
        return button;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached.add(this);
        IntentFilter changes = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        changes.addAction("android.media.VOLUME_CHANGED_ACTION");
        if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(events, changes, Context.RECEIVER_NOT_EXPORTED);
        else getContext().registerReceiver(events, changes);
        receiverRegistered = true;
        try {
            if (connectivity != null) {
                connectivity.registerDefaultNetworkCallback(networkChanges);
                callbackRegistered = true;
            }
        } catch (RuntimeException unavailable) {
            callbackRegistered = false;
        }
        refresh();
    }

    @Override protected void onDetachedFromWindow() {
        if (callbackRegistered) connectivity.unregisterNetworkCallback(networkChanges);
        if (receiverRegistered) getContext().unregisterReceiver(events);
        callbackRegistered = receiverRegistered = false;
        attached.remove(this);
        super.onDetachedFromWindow();
    }

    static void refreshCurrent() {
        for (TaskbarStatus status : attached) status.post(status::refresh);
    }

    private void refresh() {
        Network active = connectivity == null ? null : connectivity.getActiveNetwork();
        NetworkCapabilities details = active == null ? null : connectivity.getNetworkCapabilities(active);
        String connection = details == null ? "Sin conexión"
                : details.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi conectado"
                : details.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "Ethernet conectado" : "Red conectada";
        change(network, details == null ? "offline" : "network", connection);

        int count = TaskbarNotifications.activeCount;
        change(notifications, "notifications", count < 0 ? "Notificaciones. Acceso desactivado"
                : count + " notificaciones activas");
        notifications.setAlpha(count > 0 ? 1f : 0.78f);
        notificationLabel.setText(count > 99 ? "99+" : Integer.toString(Math.max(0, count)));
        notificationLabel.setVisibility(count > 0 ? VISIBLE : GONE);
        chargeLabel.setText(charge < 0 ? "—" : charge + "%");
        change(battery, charging ? "charging" : "battery", charge < 0 ? "Nivel de batería no disponible"
                : "Batería " + charge + "%" + (charging ? ", cargando" : ""));
        boolean muted = audio != null
                && (audio.isStreamMute(AudioManager.STREAM_MUSIC) || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0);
        change(sound, muted ? "muted" : "sound", muted ? "Sonido silenciado" : "Ajustes de audio");
    }

    private void change(ImageButton button, String glyph, String content) {
        if (!glyph.equals(button.getTag())) {
            button.setImageDrawable(DesktopTheme.icon(getContext(), glyph));
            button.setTag(glyph);
        }
        button.setTooltipText(content);
        button.setContentDescription(content);
    }
}
