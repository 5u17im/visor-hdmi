package local.puentehdmi.visor;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.os.Bundle;
import android.util.AtomicFile;
import android.view.Display;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

public final class WallpaperPicker extends Activity {
    static void openOnPhone(Activity from) {
        Intent intent = new Intent(from, WallpaperPicker.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            from.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
        } catch (SecurityException | IllegalArgumentException blocked) {
            Toast.makeText(from, "Abre Fondo del escritorio desde el panel del teléfono.", Toast.LENGTH_LONG).show();
        }
    }

    static File imageFile(Context context) { return new File(context.getFilesDir(), "desktop-wallpaper.jpg"); }
    static boolean isSelected(Context context) {
        return context.getSharedPreferences("desktop_wallpaper", MODE_PRIVATE).getBoolean("photo", false);
    }
    static void clearSelection(Context context) {
        context.getSharedPreferences("desktop_wallpaper", MODE_PRIVATE).edit().remove("photo").apply();
    }

    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(picker, 61); }
        catch (android.content.ActivityNotFoundException missing) {
            Toast.makeText(this, "No hay un selector de imágenes disponible.", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @SuppressWarnings("deprecation")
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 61 || result != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        new Thread(() -> {
            AtomicFile file = new AtomicFile(imageFile(this));
            FileOutputStream out = null;
            try {
                Bitmap bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), data.getData()),
                        (decoder, info, source) -> {
                            int longest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            decoder.setTargetSampleSize(Math.max(1, (longest + 2559) / 2560));
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
                out = file.startWrite();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)) throw new IOException("No se pudo guardar la imagen.");
                file.finishWrite(out);
                out = null;
                getSharedPreferences("desktop_wallpaper", MODE_PRIVATE).edit().putBoolean("photo", true).apply();
                runOnUiThread(() -> {
                    DesktopActivity.notifyWallpaperChanged();
                    Toast.makeText(this, "Fondo aplicado al escritorio.", Toast.LENGTH_SHORT).show();
                    finish();
                });
            } catch (IOException | RuntimeException failure) {
                if (out != null) file.failWrite(out);
                runOnUiThread(() -> {
                    Toast.makeText(this, "No pude abrir esa imagen. Elige otro archivo.", Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        }, "desktop-wallpaper").start();
    }
}
