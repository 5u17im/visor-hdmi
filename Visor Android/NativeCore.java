package local.puentehdmi.visor;

import java.io.IOException;
import java.io.InputStream;

final class NativeCore {
    private static boolean loaded;

    private NativeCore() {}

    static synchronized void load(String nativeLibraryDir) {
        if (loaded) return;
        if (nativeLibraryDir == null) System.loadLibrary("visor_core");
        else System.load(nativeLibraryDir + "/libvisor_core.so");
        loaded = true;
    }

    static native byte[] readFrame(InputStream stream, byte[] scratch) throws IOException;
    static native boolean isPrivateIpv4(String value);
    static native boolean isDiscoveryReply(String value, String nonce, int port);
    static native int selectTask(int[] tasks);
}
