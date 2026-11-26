package dev.workeverywhere;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.View;
import android.widget.*;

final class ChatStyle {
    final Context ctx;
    final boolean dark;
    final int bg, surface, ink, muted, border, tint, accent, onAccent;
    ChatStyle(Context ctx) {
        this.ctx = ctx;
        dark = (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        bg = color("#F9F8F4", "#191C1A");
        surface = color("#FFFFFF", "#252A26");
        ink = color("#222923", "#F2F2E9");
        muted = color("#536357", "#ABB8AC");
        border = color("#D8DFD4", "#414B42");
        tint = color("#E3ECE0", "#303D32");
        accent = color("#355D45", "#B2D1B4");
        onAccent = dark ? 0xFF18271B : 0xFFFFFFFF;
    }
    private int color(String light, String night) { return Color.parseColor(dark ? night : light); }
    int dp(float v) { return Math.round(v * ctx.getResources().getDisplayMetrics().density); }
    GradientDrawable shape(int fill, float radius, int line) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill); d.setCornerRadius(dp(radius));
        if (line != 0) d.setStroke(dp(1), line);
        return d;
    }
    Drawable touch(int fill, int radius, int line) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x22FFFFFF : 0x16000000), shape(fill,radius,line), null);
    }
    TextView text(float sp, int color) {
        TextView v = new TextView(ctx);
        v.setTextColor(color); v.setTextSize(sp);
        return v;
    }
    Button button(String name, boolean primary, View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(name); b.setAllCaps(false); b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(primary ? onAccent : ink);
        b.setStateListAnimator(null);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setBackground(touch(primary ? accent : surface, 16, primary ? 0 : border));
        b.setPadding(dp(16),0,dp(16),0);
        b.setOnClickListener(click);
        return b;
    }
    /** A folded W, shared between the welcome screen and the assistant's byline. */
    View mark(int size) {
        View v = new View(ctx) {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path = new Path();
            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight();
                paint.setColor(accent); paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * .074f); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
                path.reset(); path.moveTo(.18f*w,.41f*h); path.lineTo(.32f*w,.66f*h);
                path.lineTo(.49f*w,.32f*h); path.lineTo(.64f*w,.62f*h); path.lineTo(.82f*w,.30f*h);
                c.drawPath(path,paint);
            }
        };
        v.setBackground(shape(tint, size * .31f, 0));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(size),dp(size)));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }
}
