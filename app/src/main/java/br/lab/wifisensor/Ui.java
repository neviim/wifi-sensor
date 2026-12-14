package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Linguagem visual: superfícies escuras, um único acento frio que aquece com o movimento. */
final class Ui {
    static final int BG = 0xFF090C10;
    static final int SURFACE = 0xFF11151B;
    static final int SURFACE_HI = 0xFF181D25;
    static final int LINE = 0x1AFFFFFF;
    static final int TEXT = 0xFFE9EEF3;
    static final int TEXT2 = 0xFF8B95A3;
    static final int TEXT3 = 0xFF56606D;
    static final int ACCENT = 0xFF5AC8FA;
    static final int ACCENT_DEEP = 0xFF0A84FF;
    static final int WARM = 0xFFFF9F0A;
    static final int ALERT = 0xFFFF5A4E;
    static final int OK = 0xFF34C77B;

    // Paleta do orbe: tons análogos + um contraste complementar em cada estado.
    static final int CYAN = 0xFF5AC8FA, SKY = 0xFF8FE3FF, INDIGO = 0xFF5E5CE6, VIOLET = 0xFFBF5AF2, TEAL = 0xFF30D5C8;
    static final int AMBER = 0xFFFF9F0A, CORAL = 0xFFFF6B4A, MAGENTA = 0xFFFF375F, GOLD = 0xFFFFD60A;
    static final int[] CALM = {CYAN, INDIGO, VIOLET, TEAL, CYAN};
    static final int[] ALARM = {AMBER, CORAL, MAGENTA, GOLD, AMBER};

    /** Paleta interpolada entre calmo (t = 0) e alarme (t = 1). */
    static int[] palette(float t) {
        int[] o = new int[CALM.length];
        for (int i = 0; i < o.length; i++) o[i] = lerp(CALM[i], ALARM[i], t);
        return o;
    }

    static Typeface THIN, LIGHT, REGULAR, MEDIUM;
    static float density = 2f;

    static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        THIN = Typeface.create("sans-serif-thin", Typeface.NORMAL);
        LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
        REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
        MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    static int dp(float v) { return Math.round(v * density); }

    static int lerp(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.argb(
                (int) (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    static int alpha(int c, int a) { return (c & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24); }

    static GradientDrawable round(int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(0.8f)), stroke);
        return g;
    }

    static GradientDrawable card() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{alpha(SURFACE_HI, 0xE0), alpha(SURFACE, 0xCC)});   // translúcido sobre a textura
        g.setCornerRadius(dp(22));
        g.setStroke(Math.max(1, dp(0.6f)), LINE);
        return g;
    }

    static TextView text(Context c, String s, float sp, int color, Typeface tf) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Rótulo em versalete espaçado. */
    static TextView caps(Context c, String s) {
        TextView t = text(c, s.toUpperCase(), 11, TEXT2, MEDIUM);
        t.setLetterSpacing(0.14f);
        return t;
    }

    static TextView pill(Context c, String s, int color) {
        TextView t = text(c, s, 11, color, MEDIUM);
        t.setLetterSpacing(0.08f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setBackground(round(0xB30D131A, alpha(color, 90), 100));
        return t;
    }

    static TextView title(Context c, String s) {
        TextView t = text(c, s, 30, TEXT, LIGHT);
        t.setLetterSpacing(-0.01f);
        t.setPadding(0, dp(20), 0, dp(4));
        return t;
    }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    static LinearLayout.LayoutParams lpm(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private Ui() { }
}
