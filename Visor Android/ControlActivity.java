package local.puentehdmi.visor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ToggleButton;
import android.view.accessibility.AccessibilityNodeInfo;

public final class ControlActivity extends Activity {
    private TextView message;
    private float lastX, lastY, traveled, scrollDistance;
    private boolean multi;
    private boolean dragging;
    private ToggleButton drag;
    private long started;
    private String keyboardDraft = "";
    private final DisplayManager.DisplayListener displayChanges = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { recoverController(); }
        @Override public void onDisplayChanged(int id) { recoverController(); }
        @Override public void onDisplayRemoved(int id) { recoverController(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(16), dp(20), dp(16));
        panel.setBackgroundColor(0xff101814);
        TextView title = new TextView(this);
        title.setText("Control del escritorio");
        title.setTextSize(25);
        title.setTextColor(Color.WHITE);
        panel.addView(title);
        message = new TextView(this);
        message.setTextColor(0xffb0e6bb);
        message.setPadding(0, dp(8), 0, dp(8));
        panel.addView(message);
        panel.addView(button("Activar control en Accesibilidad",
                () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        View touchpad = new View(this);
        touchpad.setBackgroundColor(0xff284338);
        touchpad.setContentDescription("Touchpad del monitor");
        touchpad.setOnClickListener(view -> click(false));
        touchpad.setOnTouchListener(this::touch);
        panel.addView(touchpad, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout clicks = new LinearLayout(this);
        clicks.addView(button("Clic", () -> click(false)), new LinearLayout.LayoutParams(0, -2, 1));
        clicks.addView(button("Pulsación larga", () -> click(true)), new LinearLayout.LayoutParams(0, -2, 1));
        clicks.addView(button("Teclado", this::keyboard), new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(clicks);
        LinearLayout navigation = new LinearLayout(this);
        navigation.addView(button("Atrás", this::back), new LinearLayout.LayoutParams(0, -2, 1));
        navigation.addView(button("Inicio", () -> showDesktop("home")), new LinearLayout.LayoutParams(0, -2, 1));
        navigation.addView(button("Recientes", () -> showDesktop("recent")), new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(navigation);
        LinearLayout shortcuts = new LinearLayout(this);
        drag = new ToggleButton(this);
        drag.setTextOff("Arrastrar");
        drag.setTextOn("Arrastre activo");
        drag.setChecked(false);
        drag.setMinHeight(dp(48));
        drag.setAllCaps(false);
        drag.setOnCheckedChangeListener((button, armed) -> {
            if (armed) message.setText("Sitúa el puntero primero. El próximo deslizamiento arrastra desde ese punto.");
            else recoverController();
        });
        shortcuts.addView(drag, new LinearLayout.LayoutParams(0, -2, 1));
        shortcuts.addView(button("Fondo del escritorio", () -> WallpaperPicker.openOnPhone(this)), new LinearLayout.LayoutParams(0, -2, 1));
        shortcuts.addView(button("Ventanas", () -> WindowTaskClient.authorize(this)), new LinearLayout.LayoutParams(0, -2, 1));
        shortcuts.addView(button("Volver al visor", this::finish), new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(shortcuts);
        setContentView(panel);
    }

    @Override protected void onResume() {
        super.onResume();
        getSystemService(DisplayManager.class).registerDisplayListener(displayChanges,
                new android.os.Handler(android.os.Looper.getMainLooper()));
        recoverController();
    }

    private void recoverController() {
        DesktopActivity.recoverTaskbar();
        if (controller() != null) message.setText("Desliza para mover. Dos dedos para desplazar.");
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && message != null) recoverController();
    }

    @Override protected void onPause() {
        getSystemService(DisplayManager.class).unregisterDisplayListener(displayChanges);
        super.onPause();
    }

    @Override protected void onStop() {
        if (DesktopControlService.active != null) DesktopControlService.active.clearPointer();
        super.onStop();
    }

    private DesktopControlService controller() {
        DesktopControlService service = DesktopControlService.active;
        Display display = DisplayOutput.external(getSystemService(DisplayManager.class));
        if (display == null) {
            if (service != null) service.clearPointer();
            message.setText("Conecta el monitor HDMI.");
            return null;
        }
        if (service == null) {
            message.setText("Activa «Control HDMI» en Accesibilidad para usar el teléfono como touchpad.");
            return null;
        }
        if (!service.attach(display)) {
            message.setText("Android no permitió mostrar el puntero en HDMI.");
            return null;
        }
        if (message.getText().toString().startsWith("Activa ")) {
            message.setText("Desliza para mover. Dos dedos para desplazar.");
        }
        return service;
    }

    private boolean touch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            int index = action == MotionEvent.ACTION_POINTER_UP ? (event.getActionIndex() == 0 ? 1 : 0) : 0;
            lastX = event.getX(index);
            lastY = event.getY(index);
            if (action == MotionEvent.ACTION_DOWN) {
                traveled = scrollDistance = 0;
                multi = false;
                started = event.getEventTime();
                DesktopControlService service = drag.isChecked() ? controller() : null;
                dragging = service != null;
                if (dragging) service.startDrag();
            } else {
                multi = true;
                if (dragging) drag.setChecked(false);
                dragging = false;
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - lastX, dy = event.getY() - lastY;
            lastX = event.getX();
            lastY = event.getY();
            traveled += Math.abs(dx) + Math.abs(dy);
            DesktopControlService service = controller();
            if (service != null && event.getPointerCount() >= 2) {
                scrollDistance += dy;
                if (Math.abs(scrollDistance) > dp(24)) {
                    service.scroll(scrollDistance < 0);
                    scrollDistance = 0;
                }
            } else if (service != null && !multi) {
                service.move(dx * 1.75f, dy * 1.75f);
            }
        } else if (action == MotionEvent.ACTION_UP && dragging) {
            DesktopControlService service = controller();
            if (service != null) service.finishDrag();
            dragging = false;
            drag.setChecked(false);
        } else if (action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            drag.setChecked(false);
        } else if (action == MotionEvent.ACTION_UP && !multi && traveled < dp(10)) {
            if (event.getEventTime() - started > 470) click(true);
            else view.performClick();
        }
        return true;
    }

    private void click(boolean hold) {
        DesktopControlService service = controller();
        if (service != null) service.click(hold);
    }

    private void showDesktop(String panel) {
        Display monitor = DisplayOutput.external(getSystemService(DisplayManager.class));
        boolean opened = DesktopActivity.showOnMonitor(this, monitor, panel, getIntent().getIntExtra("refresh_hz", 0));
        if (!opened) message.setText("No se pudo abrir el escritorio HDMI.");
    }

    private void back() {
        Display monitor = DisplayOutput.external(getSystemService(DisplayManager.class));
        if (monitor == null) {
            message.setText("Conecta el monitor HDMI.");
            return;
        }
        DesktopActivity desktop = DesktopActivity.displayedOn(monitor.getDisplayId());
        if (desktop != null && desktop.sendBack(result -> {
            if (result != WindowTaskEngine.OK) accessibleBack();
        })) return;
        accessibleBack();
    }

    private void accessibleBack() {
        DesktopControlService service = controller();
        if (service != null && !service.back()) {
            message.setText("No hay una acción Atrás disponible en la ventana del monitor.");
        }
    }

    private void keyboard() {
        DesktopControlService service = controller();
        AccessibilityNodeInfo selected = service == null ? null : service.textTarget();
        EditText text = new EditText(this);
        text.setHint("Texto para el campo del monitor");
        text.setText(keyboardDraft);
        text.setSelection(text.length());
        text.setSaveEnabled(false);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Teclado")
                .setMessage(selected == null ? "Para enviar, selecciona un campo editable en el monitor."
                        : "El texto se enviará al campo seleccionado en el monitor.")
                .setView(text).setNegativeButton("Cerrar", null)
                .setPositiveButton("Enviar", null).create();
        dialog.setOnDismissListener(window -> keyboardDraft = text.getText().toString());
        dialog.setOnShowListener(window -> {
            text.requestFocus();
            if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            text.postDelayed(() -> {
                if (!dialog.isShowing()) return;
                if (android.os.Build.VERSION.SDK_INT >= 30 && text.getWindowInsetsController() != null) {
                    text.getWindowInsetsController().show(android.view.WindowInsets.Type.ime());
                } else {
                    getSystemService(InputMethodManager.class).showSoftInput(text, InputMethodManager.SHOW_IMPLICIT);
                }
            }, 180);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                if (service == null || selected == null || !service.type(selected, text.getText().toString())) {
                    text.setError("Selecciona un campo editable en el monitor y vuelve a abrir el teclado.");
                    return;
                }
                text.setText("");
                dialog.dismiss();
                message.setText("Texto enviado.");
            });
        });
        dialog.show();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private Button button(String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> action.run());
        return button;
    }
}
