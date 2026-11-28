package com.shivarghya.dialer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Small helpers for building the (code-only) screens with big, easy-to-read text. Same look as Private Messages. */
final class Ui {
    private Ui() {}

    static final int GREEN = 0xFF1B8A5A, RED = 0xFFC62828, DARK = 0xFF202124, GREY = 0xFF5F6368,
            BLUE = 0xFF1565C0, BG = 0xFFF1F3F4, WHITE = 0xFFFFFFFF, OUT_BUBBLE = 0xFFD2E3FC,
            ORANGE = 0xFFE65100, LIGHT = 0xFFE8EAED, YELLOW_BG = 0xFFFFF8E1,
            RED_BG = 0xFFFDECEA, GREEN_BG = 0xFFE6F4EA, NIGHT = 0xFF0E2A33;

    private static final int[] AVATAR = {0xFF1565C0, 0xFF6A1B9A, 0xFF00838F, 0xFFAD1457,
            0xFF4E342E, 0xFF283593, 0xFF5D4037, 0xFFEF6C00};

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, CharSequence s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    static TextView bold(Context c, CharSequence s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static Drawable ripple(int color, float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(0x22000000), round(color, radiusPx), null);
    }

    static Button button(Context c, CharSequence label, int bg, int fg) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(ripple(bg, dp(c, 22)));
        b.setStateListAnimator(null);
        int p = dp(c, 14);
        b.setPadding(p, 0, p, 0);
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    static TextView avatar(Context c, String name, boolean warn) {
        return avatar(c, name, warn, 48);
    }

    static TextView avatar(Context c, String name, boolean warn, int sizeDp) {
        TextView t = new TextView(c);
        t.setText(warn ? "!" : initial(name));
        t.setTextColor(WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp * 0.42f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        int color = warn ? RED : AVATAR[Math.floorMod(name == null ? 0 : name.hashCode(), AVATAR.length)];
        g.setColor(color);
        t.setBackground(g);
        int size = dp(c, sizeDp);
        t.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return t;
    }

    static String initial(String name) {
        if (name == null) return "?";
        String n = name.trim();
        if (n.isEmpty()) return "?";
        int cp = n.codePointAt(0);
        if (Character.isDigit(cp) || cp == '+') return "#";
        return new String(Character.toChars(Character.toUpperCase(cp)));
    }

    /** "4:05 PM", "Yesterday", "12 Nov", "12 Nov 2025" */
    static String when(long ms) {
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        Calendar now = Calendar.getInstance();
        if (sameDay(t, now)) return fmt("h:mm a", ms);
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(t, now)) return "Yesterday";
        if (t.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)) return fmt("d MMM", ms);
        return fmt("d MMM yyyy", ms);
    }

    /** "Today 4:05 PM", "Yesterday 9:12 AM", "12 Nov, 4:05 PM" */
    static String full(long ms) {
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        Calendar now = Calendar.getInstance();
        if (sameDay(t, now)) return "Today " + fmt("h:mm a", ms);
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(t, now)) return "Yesterday " + fmt("h:mm a", ms);
        if (t.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)) return fmt("d MMM, h:mm a", ms);
        return fmt("d MMM yyyy, h:mm a", ms);
    }

    static long startOfToday() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** "42 sec", "3 min", "1 hr 5 min" */
    static String duration(long sec) {
        if (sec < 60) return sec + " sec";
        long m = sec / 60;
        if (m < 60) return m + " min";
        return (m / 60) + " hr " + (m % 60) + " min";
    }

    /** "02:05" / "1:02:05" call timer */
    static String timer(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    static LinearLayout card(Context c, int color) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(color, dp(c, 14)));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout.LayoutParams margins(Context c, int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return lp;
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    private static String fmt(String pattern, long ms) {
        return new SimpleDateFormat(pattern, Locale.ENGLISH).format(new Date(ms));
    }
}
