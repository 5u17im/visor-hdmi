package local.puentehdmi.visor;

import android.app.Activity;
import android.app.AlertDialog;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRouter2;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

final class DesktopAudioPanel {
    private static final int MEDIA = AudioManager.STREAM_MUSIC;

    private DesktopAudioPanel() {}

    static void show(Activity activity, Consumer<String> openOnPhone) {
        AudioManager audio = activity.getSystemService(AudioManager.class);
        if (audio == null) return;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = DesktopTheme.dp(activity, 20);
        content.setPadding(pad, DesktopTheme.dp(activity, 4), pad, pad);
        TextView route = label(activity, content, "");
        TextView level = label(activity, content, "");
        level.setPadding(0, DesktopTheme.dp(activity, 16), 0, 0);

        SeekBar volume = new SeekBar(activity);
        volume.setContentDescription("Volumen multimedia");
        volume.setMinimumHeight(DesktopTheme.dp(activity, 48));
        volume.setMin(audio.getStreamMinVolume(MEDIA));
        volume.setMax(audio.getStreamMaxVolume(MEDIA));
        volume.setEnabled(!audio.isVolumeFixed());
        content.addView(volume, -1, -2);
        Button mute = action(activity, content, "Silenciar multimedia", null);
        mute.setEnabled(!audio.isVolumeFixed());

        action(activity, content, "Cambiar salida", () -> {
            if (Build.VERSION.SDK_INT >= 34 && MediaRouter2.getInstance(activity).showSystemOutputSwitcher()) return;
            openOnPhone.accept(Settings.ACTION_SOUND_SETTINGS);
        });
        action(activity, content, "Sonido y efectos del teléfono", () -> openOnPhone.accept(Settings.ACTION_SOUND_SETTINGS));
        label(activity, content, "Ecualización, calidad y volumen por app según el teléfono y la salida.");
        action(activity, content, "Balance izquierdo y derecho", () -> openOnPhone.accept(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        label(activity, content, "Busca el balance en los ajustes de audición.");

        Runnable refresh = () -> {
            int current = audio.getStreamVolume(MEDIA);
            boolean muted = audio.isStreamMute(MEDIA);
            route.setText("Salida multimedia · " + output(audio));
            level.setText(muted ? "Multimedia silenciada" : "Volumen multimedia · " + current + " de " + volume.getMax());
            if (volume.getProgress() != current) volume.setProgress(current);
            mute.setText(muted ? "Restaurar sonido" : "Silenciar multimedia");
            TaskbarStatus.refreshCurrent();
        };
        mute.setOnClickListener(view -> {
            audio.adjustStreamVolume(MEDIA,
                    audio.isStreamMute(MEDIA) ? AudioManager.ADJUST_UNMUTE : AudioManager.ADJUST_MUTE, 0);
            view.postDelayed(refresh, 100);
        });
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) { bar.postDelayed(refresh, 100); }
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) {
                    audio.setStreamVolume(MEDIA, value, 0);
                    level.setText("Volumen multimedia · " + value + " de " + bar.getMax());
                }
            }
        });

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Audio")
                .setView(scroll).setPositiveButton("Listo", null).create();
        refresh.run();
        dialog.show();
        dialog.getWindow().setLayout(DesktopTheme.dp(activity, 460), -2);
        dialog.getWindow().setBackgroundDrawable(DesktopTheme.glass(activity, 255, 12));
        View decor = dialog.getWindow().getDecorView();
        android.view.ViewTreeObserver.OnWindowFocusChangeListener focus = focused -> {
            if (focused) refresh.run();
        };
        decor.getViewTreeObserver().addOnWindowFocusChangeListener(focus);
        dialog.setOnDismissListener(ignored -> {
            if (decor.getViewTreeObserver().isAlive()) decor.getViewTreeObserver().removeOnWindowFocusChangeListener(focus);
        });
    }

    private static TextView label(Activity activity, LinearLayout group, String text) {
        TextView label = new TextView(activity);
        label.setTextSize(16);
        label.setText(text);
        group.addView(label, -1, -2);
        return label;
    }

    private static Button action(Activity activity, LinearLayout group, String name, Runnable handler) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setMinHeight(DesktopTheme.dp(activity, 48));
        button.setText(name);
        if (handler != null) button.setOnClickListener(view -> handler.run());
        group.addView(button, -1, -2);
        return button;
    }

    private static String output(AudioManager audio) {
        if (Build.VERSION.SDK_INT < 33) return "Consultar en el teléfono";
        AudioAttributes media = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
        Set<String> outputs = new LinkedHashSet<>();
        for (AudioDeviceInfo device : audio.getAudioDevicesForAttributes(media)) {
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE:
                    outputs.add("Altavoz del teléfono");
                    break;
                case AudioDeviceInfo.TYPE_HDMI:
                case AudioDeviceInfo.TYPE_HDMI_ARC:
                case AudioDeviceInfo.TYPE_HDMI_EARC:
                    outputs.add("HDMI");
                    break;
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                    outputs.add("Auriculares con cable");
                    break;
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                case AudioDeviceInfo.TYPE_BLE_SPEAKER:
                case AudioDeviceInfo.TYPE_BLE_BROADCAST:
                    outputs.add("Bluetooth");
                    break;
                default:
                    if (device.getProductName().length() > 0) outputs.add(device.getProductName().toString());
                    else outputs.add("Dispositivo externo");
                    break;
            }
        }
        return outputs.isEmpty() ? "No disponible" : String.join(", ", outputs);
    }
}
