package local.puentehdmi.visor;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;
import rikka.shizuku.Shizuku;

final class WindowTaskClient implements ServiceConnection {
    private static final int REQUEST = 38;
    private final Activity desktop;
    private final Runnable changed;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Shizuku.UserServiceArgs service;
    private final Shizuku.OnBinderReceivedListener connected = this::bind;
    private final Shizuku.OnBinderDeadListener disconnected = () -> {
        remote = null;
        binding = false;
        notifyChanged();
    };
    private final Shizuku.OnRequestPermissionResultListener permission = (code, result) -> {
        if (code == REQUEST && result == PackageManager.PERMISSION_GRANTED) bind();
    };
    private volatile IBinder remote;
    private boolean binding;

    WindowTaskClient(Activity desktop, Runnable changed) {
        this.desktop = desktop;
        this.changed = changed;
        service = new Shizuku.UserServiceArgs(new ComponentName(desktop, WindowTaskService.class))
                .processNameSuffix("windows").version(3).daemon(false);
        Shizuku.addBinderReceivedListenerSticky(connected);
        Shizuku.addBinderDeadListener(disconnected);
        Shizuku.addRequestPermissionResultListener(permission);
    }

    private void bind() {
        if (binding || remote != null || !Shizuku.pingBinder()) return;
        try {
            if (Shizuku.getVersion() < 13 || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return;
            Shizuku.bindUserService(service, this);
            binding = true;
        } catch (RuntimeException unavailable) {
            Log.w("VisorHDMI", "No se pudo iniciar el control de ventanas", unavailable);
        }
    }

    static void authorize(Activity activity) {
        try {
            if (Shizuku.pingBinder() && Shizuku.getVersion() >= 13) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(activity, "El permiso de ventanas ya está activo.", Toast.LENGTH_SHORT).show();
                } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                    Toast.makeText(activity, "Autoriza Visor HDMI desde Aplicaciones autorizadas en Shizuku.", Toast.LENGTH_LONG).show();
                } else {
                    Shizuku.requestPermission(REQUEST);
                }
                return;
            }
            Intent setup = new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"));
            Intent launch = activity.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            activity.startActivity(launch == null ? setup : launch);
        } catch (RuntimeException unavailable) {
            Toast.makeText(activity, "Abre Shizuku y activa su servicio en el teléfono.", Toast.LENGTH_LONG).show();
        }
    }

    boolean ready() { return remote != null && remote.isBinderAlive(); }

    void run(int display, String app, int operation, Rect bounds, IntConsumer finished) {
        IBinder endpoint = remote;
        if (endpoint == null) {
            finished.accept(WindowTaskEngine.REFUSED);
            return;
        }
        worker.execute(() -> {
            int result = WindowTaskEngine.REFUSED;
            Parcel input = Parcel.obtain();
            Parcel output = Parcel.obtain();
            try {
                input.writeInterfaceToken(WindowTaskService.PROTOCOL);
                input.writeInt(display);
                input.writeString(app);
                input.writeInt(operation);
                input.writeInt(bounds == null ? 0 : 1);
                if (bounds != null) bounds.writeToParcel(input, 0);
                if (endpoint.transact(WindowTaskService.APPLY, input, output, 0)) {
                    output.readException();
                    result = output.readInt();
                }
            } catch (Exception unavailable) {
                Log.w("VisorHDMI", "Se perdió la conexión con el control de ventanas", unavailable);
            } finally {
                input.recycle();
                output.recycle();
            }
            int outcome = result;
            desktop.runOnUiThread(() -> { if (!desktop.isDestroyed() && !desktop.isFinishing()) finished.accept(outcome); });
        });
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        remote = binder;
        binding = false;
        notifyChanged();
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        disconnected.onBinderDead();
    }

    private void notifyChanged() {
        desktop.runOnUiThread(() -> { if (!desktop.isDestroyed() && !desktop.isFinishing()) changed.run(); });
    }

    void release() {
        Shizuku.removeBinderReceivedListener(connected);
        Shizuku.removeBinderDeadListener(disconnected);
        Shizuku.removeRequestPermissionResultListener(permission);
        if (Shizuku.pingBinder() && (binding || remote != null)) {
            try { Shizuku.unbindUserService(service, this, true); }
            catch (RuntimeException unavailable) { Log.i("VisorHDMI", "El servicio de ventanas ya se desconectó"); }
        }
        worker.shutdown();
    }
}
