package local.puentehdmi.visor;

import android.content.Context;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Parcel;

public final class WindowTaskService extends Binder {
    static final String PROTOCOL = "local.puentehdmi.visor.WindowTaskService";
    static final int APPLY = FIRST_CALL_TRANSACTION;
    private static final int SHIZUKU_DESTROY = 16777115;
    private final int owner;
    private final int user;

    public WindowTaskService(Context context) {
        owner = context.getApplicationInfo().uid;
        user = owner / 100000;
        NativeCore.load(context.getApplicationInfo().nativeLibraryDir);
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws android.os.RemoteException {
        if (code == SHIZUKU_DESTROY && getCallingUid() == android.os.Process.myUid()) {
            if (reply != null) reply.writeNoException();
            android.os.Process.killProcess(android.os.Process.myPid());
            return true;
        }
        if (code != APPLY) return super.onTransact(code, data, reply, flags);
        if (getCallingUid() != owner) throw new SecurityException("Control de ventanas restringido a Visor HDMI");
        data.enforceInterface(PROTOCOL);
        int display = data.readInt();
        String app = data.readString();
        int operation = data.readInt();
        Rect bounds = data.readInt() != 0 ? Rect.CREATOR.createFromParcel(data) : null;
        long identity = clearCallingIdentity();
        try {
            int result = WindowTaskEngine.apply(user, display, app, operation, bounds);
            reply.writeNoException();
            reply.writeInt(result);
        } finally {
            restoreCallingIdentity(identity);
        }
        return true;
    }
}
