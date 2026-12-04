package local.puentehdmi.visor;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.widget.ImageButton;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

final class DesktopTheme {
    static final int CAPTION_HEIGHT = 48;
    static final int CAPTION_TOP_CLEARANCE = 24;
    static final int SHELL_SURFACE = 0xff141e2e;
    static final int SHELL_OUTLINE = 0xff425168;
    static final int SHELL_TEXT = 0xffeff6ff;

    private DesktopTheme() {}
    static int dp(Context c, int value) {
        return Math.round(c.getResources().getDisplayMetrics().density * value);
    }
    static GradientDrawable glass(Context c, int alpha, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.argb(alpha, 32, 42, 62));
        shape.setCornerRadius(dp(c, radius));
        shape.setStroke(dp(c, 1), 0x59d8e8ff);
        return shape;
    }
    static GradientDrawable windowFrame(Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.TRANSPARENT);
        shape.setStroke(dp(context, 1), SHELL_OUTLINE);
        return shape;
    }

    static RippleDrawable windowButton() {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, new android.graphics.drawable.ColorDrawable(0xff264e6c));
        states.addState(new int[]{android.R.attr.state_hovered}, new android.graphics.drawable.ColorDrawable(0xff26364c));
        states.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        return new RippleDrawable(ColorStateList.valueOf(0x45dcecff), states,
                new android.graphics.drawable.ColorDrawable(Color.WHITE));
    }
    static ImageButton button(Context c, String label, Drawable icon, Runnable run) {
        ImageButton b = new ImageButton(c);
        b.setImageDrawable(icon);
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        b.setContentDescription(label);
        b.setTooltipText(label);
        int inset = dp(c, 11);
        b.setPadding(inset, inset, inset, inset);
        GradientDrawable base = new GradientDrawable();
        base.setColor(Color.TRANSPARENT);
        base.setCornerRadius(dp(c, 8));
        GradientDrawable active = new GradientDrawable();
        active.setColor(0xff264e6c);
        active.setCornerRadius(dp(c, 8));
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected}, active);
        states.addState(new int[]{android.R.attr.state_focused}, active);
        GradientDrawable hover = new GradientDrawable();
        hover.setColor(0x25eff6ff);
        hover.setCornerRadius(dp(c, 8));
        states.addState(new int[]{android.R.attr.state_hovered}, hover);
        states.addState(new int[]{}, base);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x45dcecff), states, null));
        b.setOnClickListener(v -> run.run());
        return b;
    }
    static Drawable icon(Context context, String kind) {
        int resource = context.getResources().getIdentifier("solar_" + kind, "drawable", context.getPackageName());
        return context.getDrawable(resource);
    }

    static final class WindowBacking extends View {
        private final Paint paint = new Paint();
        private final int[] screenPosition = new int[2];
        private List<Rect> bounds = new ArrayList<>();

        WindowBacking(Context context) {
            super(context);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setColor(SHELL_SURFACE);
        }

        void setBounds(List<Rect> visible) {
            if (bounds.equals(visible)) return;
            bounds = new ArrayList<>(visible);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (bounds.isEmpty()) return;
            getLocationOnScreen(screenPosition);
            canvas.save();
            canvas.translate(-screenPosition[0], -screenPosition[1]);
            for (Rect rect : bounds) canvas.drawRect(rect, paint);
            canvas.restore();
        }
    }

    static final class Wallpaper extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        int preset;
        Bitmap photo;
        Wallpaper(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            int w=getWidth(), h=getHeight();
            if (w==0 || h==0) return;
            int[][] colors = {{0xff071429,0xff244c69,0xff605d91},{0xff091c1b,0xff174d50,0xff4c8872},{0xff170f28,0xff503368,0xff9c5f75}};
            paint.setShader(new LinearGradient(0,0,w,h,colors[preset],null,Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,paint);
            paint.setShader(null);
            if(photo!=null){
                float z=Math.max(w/(float)photo.getWidth(),h/(float)photo.getHeight());
                float x=(w-photo.getWidth()*z)/2, y=(h-photo.getHeight()*z)/2;
                c.drawBitmap(photo,null,new RectF(x,y,w-x,h-y),paint);
                paint.setColor(0x38040b18); c.drawRect(0,0,w,h,paint);
            } else {
                paint.setShader(new RadialGradient(w*.72f,h*.35f,Math.max(w,h)*.52f,0x70b5d8ff,0x0081b7fb,Shader.TileMode.CLAMP));
                c.drawRect(0,0,w,h,paint);
                paint.setShader(null);
            }
        }
    }
}
