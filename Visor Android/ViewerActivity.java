package local.puentehdmi.visor;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class ViewerActivity extends Activity implements DisplayManager.DisplayListener {
    private static final String TAG = "VisorHDMI";
    private static final int GREEN = 0xffa9f47e;
    private static final int BACKGROUND = 0xff101814;
    private static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;
    private static final int DISCOVERY_PORT = 8766;
    private static final byte[] SERVER_MARKER = "PUENTE_HDMI_V1".getBytes(StandardCharsets.US_ASCII);
    private static final int[] HEIGHTS = {0, 540, 720, 900, 1080, 1440};
    private static final int[] FPS = {15, 30, 60};
    private static final String[] CAPTURES = {"auto", "amd", "nvidia", "compat"};

    private DisplayManager displays;
    private HdmiWindow hdmi;
    private EditText link;
    private Button connect;
    private Button disconnect;
    private TextView status;
    private TextView output;
    private TextView networkStatus;
    private Button search;
    private String serverOrigin;
    private int discoveryVersion;
    private ImageView phoneImage;
    private Bitmap currentFrame;
    private int lastWidth;
    private int lastHeight;
    private ViewerSession session;
    private String launchUrl;
    private boolean attached;
    private volatile VideoPreferences videoPreferences;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        displays = getSystemService(DisplayManager.class);
        android.content.SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        videoPreferences = new VideoPreferences(prefs.getInt("height", 0), prefs.getInt("fps", 30),
                prefs.getString("capture", "auto"), prefs.getInt("hdmi_hz", 0));

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(24), dp(24), dp(16));
        layout.setBackgroundColor(BACKGROUND);
        setContentView(layout);

        TextView title = label("Visor HDMI", 28, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        layout.addView(title);

        output = label("", 16, GREEN);
        layout.addView(output);
        LinearLayout controls = new LinearLayout(this);
        Button settings = button("Configuración");
        settings.setOnClickListener(view -> showSettings());
        controls.addView(settings, new LinearLayout.LayoutParams(0, -2, 1));
        Button desktop = button("Escritorio del teléfono");
        desktop.setOnClickListener(view -> openPhoneDesktop());
        controls.addView(desktop, new LinearLayout.LayoutParams(0, -2, 1));
        layout.addView(controls);
        Button remote = button("Touchpad y teclado");
        remote.setOnClickListener(view -> startActivity(new Intent(this, ControlActivity.class).putExtra("refresh_hz", videoPreferences.hdmiHz)));
        layout.addView(remote);

        networkStatus = label("Buscando el PC…", 16, GREEN);
        networkStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.addView(networkStatus);
        search = button("Buscar de nuevo");
        search.setOnClickListener(view -> discoverServer());
        layout.addView(search);

        link = new EditText(this);
        link.setSingleLine();
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        link.setHint("PIN de seis dígitos");
        link.setContentDescription("PIN del visor o enlace del puente");
        link.setSelectAllOnFocus(true);
        link.setSaveEnabled(false);
        link.setMinHeight(dp(56));
        layout.addView(link, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        connect = button("Conectar");
        disconnect = button("Desconectar");
        disconnect.setEnabled(false);
        buttons.addView(connect, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(disconnect, new LinearLayout.LayoutParams(0, -2, 1));
        layout.addView(buttons);

        status = label("Introduce el PIN que aparece en Iniciar visor.", 15, 0xffc1d3c7);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.addView(status);

        phoneImage = new ImageView(this);
        phoneImage.setBackgroundColor(Color.BLACK);
        phoneImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        phoneImage.setContentDescription("Imagen del escritorio");
        phoneImage.setVisibility(View.GONE);
        layout.addView(phoneImage, new LinearLayout.LayoutParams(-1, 0, 1));

        connect.setOnClickListener(view -> startViewer(link.getText().toString()));
        disconnect.setOnClickListener(view -> stopViewer("Sesión cerrada."));
        acceptLaunchUrl(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptLaunchUrl(intent);
        startRequestedViewer();
    }

    @Override protected void onStart() {
        super.onStart();
        attached = true;
        displays.registerDisplayListener(this, new Handler(Looper.getMainLooper()));
        updateDisplay();
        discoverServer();
        startRequestedViewer();
    }

    @Override protected void onStop() {
        attached = false;
        discoveryVersion++;
        displays.unregisterDisplayListener(this);
        stopViewer(null);
        closeHdmi();
        super.onStop();
    }

    private void acceptLaunchUrl(Intent intent) {
        String value = intent.getStringExtra("bridge_url");
        if (value != null) {
            launchUrl = value;
            intent.removeExtra("bridge_url");
        }
    }

    private void startRequestedViewer() {
        if (attached && launchUrl != null) {
            String value = launchUrl;
            launchUrl = null;
            startViewer(value);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text, int size, int color) {
        TextView result = new TextView(this);
        result.setText(text);
        result.setTextColor(color);
        result.setTextSize(size);
        result.setPadding(0, dp(8), 0, dp(8));
        return result;
    }

    private Button button(String title) {
        Button result = new Button(this);
        result.setText(title);
        result.setAllCaps(false);
        result.setMinHeight(dp(48));
        return result;
    }

    private void discoverServer() {
        int version = ++discoveryVersion;
        search.setEnabled(false);
        networkStatus.setText("Buscando el PC…");
        String saved = getPreferences(MODE_PRIVATE).getString("server", null);
        new Thread(() -> {
            String server = findServer(saved);
            runOnUiThread(() -> {
                if (!attached || version != discoveryVersion) return;
                serverOrigin = server;
                search.setEnabled(true);
                if (server == null) {
                    networkStatus.setText("No se encontró el PC. Abre Iniciar visor y vuelve a buscar.");
                } else {
                    getPreferences(MODE_PRIVATE).edit().putString("server", server).apply();
                    networkStatus.setText("PC detectado");
                    Log.i(TAG, "Discovered local server");
                }
            });
        }, "bridge-discovery").start();
    }

    private static String findServer(String saved) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(1100);
            String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            byte[] probe = ("PUENTE_HDMI_DISCOVER_V1 " + id).getBytes(StandardCharsets.US_ASCII);
            Set<InetAddress> targets = new LinkedHashSet<>();
            for (NetworkInterface item : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InterfaceAddress address : item.getInterfaceAddresses()) {
                    if (address.getBroadcast() != null && BridgeAddress.isPrivateIpv4(
                            address.getAddress().getHostAddress())) targets.add(address.getBroadcast());
                }
            }
            targets.add(InetAddress.getByName("255.255.255.255"));
            for (InetAddress target : targets) {
                try {
                    socket.send(new DatagramPacket(probe, probe.length, target, DISCOVERY_PORT));
                } catch (IOException blockedInterface) {
                    Log.d(TAG, "Broadcast not available on an interface");
                }
            }
            long deadline = android.os.SystemClock.elapsedRealtime() + 1800;
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                byte[] buffer = new byte[128];
                DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
                socket.receive(reply);
                String message = new String(buffer, 0, reply.getLength(), StandardCharsets.US_ASCII);
                String host = reply.getAddress().getHostAddress();
                if (("PUENTE_HDMI_HERE_V1 " + id + " " + DISCOVERY_PORT).equals(message)
                        && BridgeAddress.isPrivateIpv4(host)) {
                    String candidate = "http://" + host + ":" + DISCOVERY_PORT;
                    if (isBridge(candidate, 700)) {
                        Log.i(TAG, "Found server with UDP discovery");
                        return candidate;
                    }
                }
            }
        } catch (IOException unavailable) {
            Log.d(TAG, "Broadcast discovery did not return a server");
        }
        if (isBridge(saved, 700)) return saved;
        return discoverOnWifiSubnet();
    }

    private static String discoverOnWifiSubnet() {
        int hostNumber = 0;
        String subnet = null;
        try {
            for (NetworkInterface item : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!item.getName().startsWith("wlan")) continue;
                for (InterfaceAddress address : item.getInterfaceAddresses()) {
                    String local = address.getAddress().getHostAddress();
                    if (BridgeAddress.isPrivateIpv4(local) && address.getNetworkPrefixLength() <= 24) {
                        int split = local.lastIndexOf('.') + 1;
                        subnet = local.substring(0, split);
                        hostNumber = Integer.parseInt(local.substring(split));
                        break;
                    }
                }
                if (subnet != null) break;
            }
        } catch (IOException e) {
            return null;
        }
        if (subnet == null) return null;

        ExecutorService probes = Executors.newFixedThreadPool(16);
        CompletionService<String> matches = new ExecutorCompletionService<>(probes);
        try {
            int count = 0;
            for (int distance = 1; distance < 255; distance++) {
                for (int host : new int[] {hostNumber + distance, hostNumber - distance}) {
                    if (host < 1 || host > 254) continue;
                    final String candidate = "http://" + subnet + host + ":" + DISCOVERY_PORT;
                    matches.submit(() -> isBridge(candidate, 230) ? candidate : null);
                    count++;
                }
            }
            long deadline = android.os.SystemClock.elapsedRealtime() + 4600;
            for (int i = 0; i < count; i++) {
                long remaining = deadline - android.os.SystemClock.elapsedRealtime();
                if (remaining <= 0) break;
                Future<String> next = matches.poll(remaining, TimeUnit.MILLISECONDS);
                if (next == null) break;
                String candidate = next.get();
                if (candidate != null) {
                    Log.i(TAG, "Found server with local Wi-Fi probe");
                    return candidate;
                }
            }
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException unavailable) {
            return null;
        } finally {
            probes.shutdownNow();
        }
    }

    private static boolean isBridge(String origin, int timeout) {
        if (origin == null) return false;
        HttpURLConnection connection = null;
        try {
            URI uri = URI.create(origin);
            if (!"http".equals(uri.getScheme()) || uri.getUserInfo() != null
                    || uri.getPort() != DISCOVERY_PORT || !BridgeAddress.isPrivateIpv4(uri.getHost())) {
                return false;
            }
            connection = (HttpURLConnection) new URL(origin + "/discover").openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            if (connection.getResponseCode() != 200) return false;
            try (InputStream input = connection.getInputStream()) {
                byte[] received = new byte[SERVER_MARKER.length];
                for (int index = 0; index < received.length; index++) {
                    int value = input.read();
                    if (value == -1) return false;
                    received[index] = (byte) value;
                }
                return Arrays.equals(SERVER_MARKER, received) && input.read() == -1;
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void showSettings() {
        VideoPreferences current = videoPreferences;
        Display external = DisplayOutput.external(displays);
        int[] rates = DisplayOutput.rates(external);
        String[] rateLabels = new String[rates.length];
        for (int i = 0; i < rates.length; i++) {
            rateLabels[i] = rates[i] == 0 ? "Automática" : rates[i] + " Hz";
        }

        LinearLayout settings = new LinearLayout(this);
        settings.setOrientation(LinearLayout.VERTICAL);
        settings.setPadding(dp(24), dp(8), dp(24), dp(16));
        Spinner resolution = option(settings, "Resolución del video",
                new String[] {"Nativa hasta 1440p", "540p", "720p", "900p", "1080p", "1440p si el PC lo admite"},
                indexOf(HEIGHTS, current.height, 0));
        Spinner speed = option(settings, "Límite de cuadros por segundo",
                new String[] {"15 fps", "30 fps", "60 fps"}, indexOf(FPS, current.fps, 1));
        int selected = Math.max(0, Arrays.asList(CAPTURES).indexOf(current.capture));
        Spinner capture = option(settings, "Captura del PC",
                new String[] {"Automática", "GPU AMD", "GPU NVIDIA", "Compatible (GDI)"}, selected);
        Spinner hdmiRate = option(settings, "Frecuencia del monitor HDMI", rateLabels,
                indexOf(rates, current.hdmiHz, 0));
        settings.addView(label("El monitor puede refrescar más rápido que el video del PC.",
                14, 0xffc1d3c7));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(settings);
        new AlertDialog.Builder(this).setTitle("Configuración").setView(scroll)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Aplicar", (dialog, button) -> applySettings(new VideoPreferences(
                        HEIGHTS[resolution.getSelectedItemPosition()], FPS[speed.getSelectedItemPosition()],
                        CAPTURES[capture.getSelectedItemPosition()], rates[hdmiRate.getSelectedItemPosition()])))
                .show();
    }

    private Spinner option(LinearLayout group, String caption, String[] choices, int selected) {
        TextView title = label(caption, 16, Color.WHITE);
        group.addView(title);
        Spinner selector = new Spinner(this);
        selector.setId(View.generateViewId());
        selector.setContentDescription(caption);
        title.setLabelFor(selector.getId());
        selector.setMinimumHeight(dp(48));
        ArrayAdapter<String> labels = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, choices);
        labels.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        selector.setAdapter(labels);
        selector.setSelection(selected);
        group.addView(selector, new LinearLayout.LayoutParams(-1, -2));
        return selector;
    }

    private static int indexOf(int[] choices, int value, int fallback) {
        for (int i = 0; i < choices.length; i++) if (choices[i] == value) return i;
        return fallback;
    }

    private void applySettings(VideoPreferences requested) {
        VideoPreferences previous = videoPreferences;
        videoPreferences = requested;
        getPreferences(MODE_PRIVATE).edit().putInt("height", requested.height)
                .putInt("fps", requested.fps).putString("capture", requested.capture)
                .putInt("hdmi_hz", requested.hdmiHz).apply();
        updateDisplay();

        ViewerSession active = session;
        if (active == null) {
            status.setText("Preferencias guardadas.");
        } else if (!active.address.numericPin) {
            status.setText("Usa el servidor «Iniciar visor» para cambiar la transmisión.");
        } else if (!previous.capture.equals(requested.capture)) {
            connectViewer(active.address, active.cookie);
        } else if (previous.height != requested.height || previous.fps != requested.fps) {
            active.updatePreferences(requested);
        }
    }

    private void openPhoneDesktop() {
        Display monitor = DisplayOutput.external(displays);
        if (monitor == null) {
            status.setText("Conecta el monitor HDMI para abrir el escritorio.");
            return;
        }
        Intent launch = new Intent(this, DesktopActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("refresh_hz", videoPreferences.hdmiHz);
        int id = monitor.getDisplayId();
        try {
            if (Build.VERSION.SDK_INT >= 29 && !getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(this, id, launch)) {
                status.setText("Android no permite abrir el escritorio en este monitor.");
                return;
            }
            stopViewer("Escritorio del teléfono abierto.");
            startActivity(launch, ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle());
            startActivity(new Intent(this, ControlActivity.class).putExtra("refresh_hz", videoPreferences.hdmiHz));
        } catch (SecurityException | IllegalArgumentException blocked) {
            status.setText("Android no permitió iniciar el escritorio externo.");
        }
    }

    private static final class VideoPreferences {
        final int height;
        final int fps;
        final String capture;
        final int hdmiHz;

        VideoPreferences(int height, int fps, String capture, int hdmiHz) {
            this.height = height;
            this.fps = fps;
            this.capture = capture;
            this.hdmiHz = hdmiHz;
        }

        String query() {
            return "?height=" + height + "&fps=" + fps + "&capture=" + capture;
        }
    }

    private void startViewer(String input) {
        final BridgeAddress address;
        try {
            address = BridgeAddress.parse(input, serverOrigin);
        } catch (IllegalArgumentException invalid) {
            status.setText(invalid.getMessage());
            return;
        }

        connectViewer(address, null);
    }

    private void connectViewer(BridgeAddress address, String knownCookie) {
        DesktopActivity.closeDesktop();
        stopViewer(null);
        link.setText("");
        connect.setEnabled(false);
        disconnect.setEnabled(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        lastWidth = 0;
        lastHeight = 0;
        status.setText("Conectando…");
        session = new ViewerSession(address, knownCookie);
        updateDisplay();
        session.start();
    }

    private void stopViewer(String message) {
        ViewerSession previous = session;
        session = null;
        if (previous != null) previous.cancel();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        currentFrame = null;
        phoneImage.setImageDrawable(null);
        phoneImage.setVisibility(View.GONE);
        closeHdmi();
        connect.setEnabled(true);
        disconnect.setEnabled(false);
        if (message != null) status.setText(message);
    }

    private void closeHdmi() {
        if (hdmi != null) {
            hdmi.dismiss();
            hdmi = null;
        }
    }

    private void updateDisplay() {
        if (!attached) return;
        Display external = DisplayOutput.external(displays);

        if (external == null) {
            closeHdmi();
            output.setText("Pantalla del teléfono");
        } else {
            Display.Mode mode = external.getMode();
            output.setText(String.format(Locale.ROOT, "HDMI   %d × %d · %.0f Hz",
                    mode.getPhysicalWidth(), mode.getPhysicalHeight(), mode.getRefreshRate()));
            if (hdmi != null && hdmi.getDisplay().getDisplayId() != external.getDisplayId()) closeHdmi();
            if (session != null && hdmi == null) {
                try {
                    hdmi = new HdmiWindow(this, external);
                    hdmi.show();
                    hdmi.makeFullscreen();
                    Log.i(TAG, "Presentation on display " + external.getDisplayId()
                            + " at " + mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight());
                } catch (WindowManager.InvalidDisplayException lostDisplay) {
                    closeHdmi();
                    output.setText("HDMI no disponible. Mostrando en el teléfono.");
                }
            }
            if (hdmi != null) {
                DisplayOutput.requestRate(hdmi.getWindow(), external, videoPreferences.hdmiHz);
            }
        }
        renderFrame(currentFrame);
    }

    private void renderFrame(Bitmap frame) {
        currentFrame = frame;
        if (hdmi != null) {
            if (frame != null) hdmi.showFrame(frame);
            phoneImage.setImageDrawable(null);
            phoneImage.setVisibility(View.GONE);
        } else {
            phoneImage.setImageBitmap(frame);
            phoneImage.setVisibility(frame == null ? View.GONE : View.VISIBLE);
        }
    }

    @Override public void onDisplayAdded(int id) { updateDisplay(); }
    @Override public void onDisplayRemoved(int id) { updateDisplay(); }
    @Override public void onDisplayChanged(int id) { updateDisplay(); }

    private static final class HdmiWindow extends Presentation {
        private ImageView image;
        private TextView waiting;

        HdmiWindow(Context context, Display display) {
            super(context, display, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        }

        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout layout = new FrameLayout(getContext());
            layout.setBackgroundColor(Color.BLACK);
            image = new ImageView(getContext());
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            layout.addView(image, new FrameLayout.LayoutParams(-1, -1));
            waiting = new TextView(getContext());
            waiting.setText("Conectando al PC…");
            waiting.setTextColor(Color.WHITE);
            waiting.setTextSize(22);
            waiting.setGravity(Gravity.CENTER);
            layout.addView(waiting, new FrameLayout.LayoutParams(-1, -1));
            setContentView(layout);
            Window window = getWindow();
            if (window != null) {
                window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        }

        @SuppressWarnings("deprecation")
        void makeFullscreen() {
            Window window = getWindow();
            if (window != null) {
                window.setLayout(-1, -1);
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController bars = window.getInsetsController();
                    if (bars != null) {
                        bars.hide(WindowInsets.Type.systemBars());
                        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    }
                } else {
                    window.getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                }
            }
        }

        void showFrame(Bitmap bitmap) {
            image.setImageBitmap(bitmap);
            waiting.setVisibility(View.GONE);
        }
    }

    private static final class BridgeAddress {
        final String origin;
        final String code;
        final boolean numericPin;

        BridgeAddress(String origin, String code, boolean numericPin) {
            this.origin = origin;
            this.code = code;
            this.numericPin = numericPin;
        }

        static BridgeAddress parse(String text, String serverOrigin) {
            String input = text.replaceAll("[\u200b\u200c\u200d\u2060\ufeff\\x60]", "").trim();
            String pin = input.replaceAll("\\s+", "");
            if (pin.matches("[0-9]{6}")) {
                if (serverOrigin == null) {
                    throw new IllegalArgumentException("Primero busca el PC en la red local.");
                }
                return new BridgeAddress(serverOrigin, pin, true);
            }
            if (input.matches("(?i)[0-9a-f]{16}")) {
                String host = serverOrigin == null ? null : URI.create(serverOrigin).getHost();
                if (!isPrivateIpv4(host)) {
                    throw new IllegalArgumentException("Pega el enlace completo del puente.");
                }
                return new BridgeAddress("http://" + host + ":8765", input, false);
            }
            java.util.regex.Matcher link = java.util.regex.Pattern.compile(
                    "(?i)(?:http://)?(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d{1,5})?/(?:ver/|#)[0-9a-f]{16}")
                    .matcher(input);
            if (link.find()) input = link.group();

            URI uri;
            try {
                uri = URI.create(input.startsWith("http://") ? input : "http://" + input);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Pega el enlace completo del puente.");
            }
            String host = uri.getHost();
            if (!"http".equals(uri.getScheme()) || host == null || uri.getUserInfo() != null
                    || !isPrivateIpv4(host)) {
                throw new IllegalArgumentException("Usa el enlace HTTP local del PC.");
            }
            String code = uri.getFragment();
            if (uri.getPath() != null && uri.getPath().startsWith("/ver/")) {
                code = uri.getPath().substring(5);
            }
            if (code == null || !code.matches("[0-9A-Fa-f]{16}")) {
                throw new IllegalArgumentException("El enlace no contiene el código de conexión.");
            }
            int port = uri.getPort();
            if (port < -1 || port == 0 || port > 65535) {
                throw new IllegalArgumentException("El puerto del enlace no es válido.");
            }
            return new BridgeAddress("http://" + host + (port < 0 ? "" : ":" + port), code, false);
        }

        private static boolean isPrivateIpv4(String host) {
            if (host == null) return false;
            String[] parts = host.split("\\.", -1);
            if (parts.length != 4) return false;
            int[] octets = new int[4];
            for (int n = 0; n < parts.length; n++) {
                if (!parts[n].matches("0|[1-9][0-9]{0,2}")) return false;
                octets[n] = Integer.parseInt(parts[n]);
                if (octets[n] > 255) return false;
            }
            return octets[0] == 10
                    || (octets[0] == 192 && octets[1] == 168)
                    || (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31);
        }
    }

    private final class ViewerSession extends Thread {
        private final BridgeAddress address;
        private final AtomicReference<Bitmap> newest = new AtomicReference<>();
        private final AtomicBoolean pending = new AtomicBoolean();
        private volatile boolean cancelled;
        private volatile HttpURLConnection transport;
        private volatile String cookie;
        private final boolean reconnecting;
        private volatile String backend;
        private boolean firstFrame = true;

        ViewerSession(BridgeAddress address, String knownCookie) {
            super("bridge-receiver");
            this.address = address;
            this.cookie = knownCookie;
            this.reconnecting = knownCookie != null;
            setDaemon(true);
        }

        void updatePreferences(VideoPreferences requested) {
            String sessionCookie = cookie;
            if (sessionCookie == null) return;
            new Thread(() -> {
                HttpURLConnection request = null;
                try {
                    request = (HttpURLConnection) new URL(address.origin + "/options" + requested.query()).openConnection();
                    request.setRequestMethod("POST");
                    request.setInstanceFollowRedirects(false);
                    request.setConnectTimeout(3500);
                    request.setReadTimeout(3500);
                    request.setRequestProperty("Cookie", sessionCookie);
                    if (request.getResponseCode() != 204) {
                        throw new IOException("El servidor no aceptó los ajustes en vivo.");
                    }
                } catch (IOException unavailable) {
                    runOnUiThread(() -> {
                        if (session == this) status.setText("Los cambios se aplicarán al reconectar.");
                    });
                } finally {
                    if (request != null) request.disconnect();
                }
            }, "bridge-video-settings").start();
        }

        void cancel() {
            cancelled = true;
            Bitmap abandoned = newest.getAndSet(null);
            if (abandoned != null) abandoned.recycle();
            interrupt();
            HttpURLConnection old = transport;
            if (old != null) new Thread(old::disconnect, "bridge-close").start();
        }

        @Override public void run() {
            try {
                if (cookie == null) cookie = pair();
                if (!cancelled) receive(cookie);
            } catch (IOException error) {
                if (!cancelled) runOnUiThread(() -> {
                    if (session == this) stopViewer(error.getMessage() == null
                            ? "Se interrumpió la conexión." : error.getMessage());
                });
            } finally {
                HttpURLConnection old = transport;
                if (old != null) old.disconnect();
            }
        }

        private HttpURLConnection open(String path) throws IOException {
            if (cancelled) throw new IOException("Sesión cerrada.");
            HttpURLConnection connection = (HttpURLConnection) new URL(address.origin + path).openConnection();
            transport = connection;
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(4500);
            connection.setReadTimeout(6500);
            return connection;
        }

        private String pair() throws IOException {
            HttpURLConnection request = open(address.numericPin ? "/pair-pin" : "/pair");
            try {
                byte[] code = address.code.getBytes(StandardCharsets.US_ASCII);
                request.setRequestMethod("POST");
                request.setDoOutput(true);
                request.setRequestProperty("Content-Type", "text/plain");
                request.setFixedLengthStreamingMode(code.length);
                try (OutputStream body = request.getOutputStream()) { body.write(code); }
                int response = request.getResponseCode();
                if (response == 429) throw new IOException("Demasiados intentos. Espera un minuto.");
                if (response == 410) throw new IOException("El PIN venció. Abre Iniciar visor en el PC.");
                if (response != 204) {
                    throw new IOException(address.numericPin ? "El PIN no coincide."
                            : "El enlace venció. Abre un enlace nuevo en el PC.");
                }
                String cookie = request.getHeaderField("Set-Cookie");
                if (cookie == null || !cookie.startsWith("display_session=")) {
                    throw new IOException("El puente no devolvió una sesión válida.");
                }
                return cookie.split(";", 2)[0];
            } finally {
                request.disconnect();
            }
        }

        private void receive(String cookie) throws IOException {
            String path = address.numericPin ? "/screen" + videoPreferences.query() : "/screen";
            HttpURLConnection request = open(path);
            request.setRequestProperty("Cookie", cookie);
            int status = request.getResponseCode();
            for (int retry = 0; reconnecting && status == 409 && retry < 9; retry++) {
                request.disconnect();
                android.os.SystemClock.sleep(220);
                request = open(path);
                request.setRequestProperty("Cookie", cookie);
                status = request.getResponseCode();
            }
            if (status == 409) throw new IOException("Ya hay otro visor conectado al PC.");
            if (status == 503) throw new IOException("No arrancó la GPU seleccionada. Prueba Captura automática.");
            if (status != 200) throw new IOException("El puente no pudo abrir el video.");
            backend = request.getHeaderField("X-Capture-Backend");
            try (InputStream stream = new BufferedInputStream(request.getInputStream(), 65536)) {
                while (!cancelled) {
                    int length = frameLength(stream);
                    byte[] jpeg = new byte[length];
                    int offset = 0;
                    while (offset < length) {
                        int count = stream.read(jpeg, offset, length - offset);
                        if (count < 0) throw new EOFException("La transmisión terminó.");
                        offset += count;
                    }
                    Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, length);
                    if (bitmap == null) continue;
                    if (firstFrame) {
                        firstFrame = false;
                        Log.i(TAG, "First video frame " + bitmap.getWidth() + "x" + bitmap.getHeight() + " backend=" + backend);
                    }
                    publish(bitmap);
                }
            }
        }

        private int frameLength(InputStream stream) throws IOException {
            String line = readLine(stream);
            if (line.isEmpty()) line = readLine(stream);
            if (!"--frame".equals(line)) throw new IOException("El puente devolvió un formato de video desconocido.");
            int length = -1;
            for (int i = 0; i < 12; i++) {
                line = readLine(stream);
                if (line.isEmpty()) {
                    if (length < 1 || length > MAX_FRAME_BYTES) throw new IOException("Tamaño de imagen inválido.");
                    return length;
                }
                if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                    try {
                        length = Integer.parseInt(line.substring(15).trim());
                    } catch (NumberFormatException invalid) {
                        throw new IOException("Tamaño de imagen inválido.", invalid);
                    }
                }
            }
            throw new IOException("Cabeceras de video inválidas.");
        }

        private String readLine(InputStream stream) throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream(48);
            for (int i = 0; i < 1024; i++) {
                int ch = stream.read();
                if (ch < 0) throw new EOFException("La transmisión terminó.");
                if (ch == '\n') return new String(line.toByteArray(), StandardCharsets.US_ASCII);
                if (ch != '\r') line.write(ch);
            }
            throw new IOException("Cabecera de video demasiado larga.");
        }

        private void publish(Bitmap frame) {
            Bitmap superseded = newest.getAndSet(frame);
            if (superseded != null) superseded.recycle();
            queueDraw();
        }

        private void queueDraw() {
            if (!pending.compareAndSet(false, true)) return;
            runOnUiThread(() -> {
                Bitmap next = newest.getAndSet(null);
                if (next != null) {
                    if (session == this) {
                        renderFrame(next);
                        if (lastWidth != next.getWidth() || lastHeight != next.getHeight()) {
                            lastWidth = next.getWidth();
                            lastHeight = next.getHeight();
                            status.setText("Video recibido   " + lastWidth + " × " + lastHeight + (backend == null ? "" : " · " + backend));
                        }
                    } else {
                        next.recycle();
                    }
                }
                pending.set(false);
                if (newest.get() != null) queueDraw();
            });
        }
    }
}
