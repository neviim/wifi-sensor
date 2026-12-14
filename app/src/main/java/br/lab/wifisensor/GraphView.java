package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Gráfico de série temporal em pontos + linha, com faixa de referência (calibração),
 * linha de limiar e destaque dos intervalos com movimento.
 */
public class GraphView extends View {
    private static final int CAP = 4000;
    private final long[] ts = new long[CAP];
    private final float[] vs = new float[CAP];
    private final float[] ds = new float[CAP];
    private int head = 0, size = 0;

    private final List<long[]> spans = new ArrayList<>();
    private long windowMs = 120_000;
    private String title;
    private String unit;
    private Float bandLo, bandHi, threshold;
    private float minRange;

    private final Paint pBg = new Paint(), pGrid = new Paint(), pText = new Paint(), pLine = new Paint(),
            pDot = new Paint(), pBand = new Paint(), pThr = new Paint(), pSpan = new Paint(), pTitle = new Paint();
    private final float dp;

    public GraphView(Context c, String title, String unit, float minRange) {
        super(c);
        this.title = title;
        this.unit = unit;
        this.minRange = minRange;
        dp = c.getResources().getDisplayMetrics().density;
        pBg.setColor(Color.TRANSPARENT);
        pGrid.setColor(Ui.alpha(Ui.TEXT, 16));
        pGrid.setStrokeWidth(1);
        pText.setColor(Ui.TEXT3);
        pText.setTypeface(Ui.REGULAR);
        pText.setTextSize(10 * dp);
        pText.setAntiAlias(true);
        pTitle.setColor(Ui.TEXT2);
        pTitle.setTextSize(11 * dp);
        pTitle.setAntiAlias(true);
        pTitle.setTypeface(Ui.MEDIUM);
        pTitle.setLetterSpacing(0.12f);
        pLine.setColor(Ui.alpha(Ui.ACCENT, 140));
        pLine.setStrokeWidth(1.2f * dp);
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setAntiAlias(true);
        pDot.setAntiAlias(true);
        pBand.setColor(Ui.alpha(Ui.ACCENT, 28));
        pThr.setColor(Ui.alpha(Ui.WARM, 200));
        pThr.setStrokeWidth(1.5f * dp);
        pThr.setStyle(Paint.Style.STROKE);
        pThr.setPathEffect(new DashPathEffect(new float[]{8 * dp, 5 * dp}, 0));
        pSpan.setColor(Ui.alpha(Ui.WARM, 34));
    }

    public void setWindowMs(long ms) { windowMs = ms; invalidate(); }
    public void setBand(Float lo, Float hi) { bandLo = lo; bandHi = hi; invalidate(); }
    public void setThreshold(Float t) { threshold = t; invalidate(); }

    /** dev: 0 = normal, >=1 = fora do padrão calibrado (define a cor do ponto). */
    public void add(long t, float v, float dev) {
        ts[head] = t; vs[head] = v; ds[head] = dev;
        head = (head + 1) % CAP;
        if (size < CAP) size++;
        if (isShown()) invalidate();
    }

    public void startSpan(long t) { spans.add(new long[]{t, 0}); }
    public void endSpan(long t) { if (!spans.isEmpty()) spans.get(spans.size() - 1)[1] = t; }

    public void clear() { size = 0; head = 0; spans.clear(); invalidate(); }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, (int) (200 * dp));
    }

    @Override
    protected void onDraw(Canvas c) {
        int W = getWidth(), H = getHeight();
        c.drawRect(0, 0, W, H, pBg);
        float left = 40 * dp, right = W - 8 * dp, top = 22 * dp, bottom = H - 18 * dp;
        c.drawText(title.toUpperCase(), 8 * dp, 15 * dp, pTitle);

        long now = System.currentTimeMillis();
        long t0 = now - windowMs;

        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < size; i++) {
            int k = (head - 1 - i + CAP) % CAP;
            if (ts[k] < t0) break;
            min = Math.min(min, vs[k]);
            max = Math.max(max, vs[k]);
        }
        if (bandLo != null) { min = Math.min(min, bandLo); max = Math.max(max, bandHi); }
        if (threshold != null) { min = Math.min(min, threshold); max = Math.max(max, threshold); }
        if (min == Float.MAX_VALUE) { min = 0; max = 1; }
        if (max - min < minRange) { float m = (max + min) / 2; min = m - minRange / 2; max = m + minRange / 2; }
        float pad = (max - min) * 0.1f;
        min -= pad; max += pad;

        // grade
        for (int g = 0; g <= 4; g++) {
            float y = top + (bottom - top) * g / 4f;
            c.drawLine(left, y, right, y, pGrid);
            float val = max - (max - min) * g / 4f;
            c.drawText(String.format("%.1f", val), 2 * dp, y + 4 * dp, pText);
        }
        int secs = (int) (windowMs / 1000);
        for (int g = 0; g <= 4; g++) {
            float x = left + (right - left) * g / 4f;
            c.drawLine(x, top, x, bottom, pGrid);
            c.drawText("-" + (secs - secs * g / 4) + "s", x - 10 * dp, H - 4 * dp, pText);
        }
        c.drawText(unit, W - 40 * dp, 15 * dp, pText);

        // intervalos de movimento
        for (long[] s : spans) {
            long e = s[1] == 0 ? now : s[1];
            if (e < t0) continue;
            float x1 = xOf(Math.max(s[0], t0), t0, now, left, right);
            float x2 = xOf(e, t0, now, left, right);
            c.drawRect(x1, top, Math.max(x2, x1 + 2), bottom, pSpan);
        }

        // faixa calibrada (sala vazia)
        if (bandLo != null) {
            c.drawRect(left, yOf(bandHi, min, max, top, bottom), right, yOf(bandLo, min, max, top, bottom), pBand);
        }
        if (threshold != null) {
            float y = yOf(threshold, min, max, top, bottom);
            Path p = new Path();
            p.moveTo(left, y);
            p.lineTo(right, y);
            c.drawPath(p, pThr);
        }

        // linha + pontos
        Path path = new Path();
        boolean first = true;
        int count = 0;
        for (int i = size - 1; i >= 0; i--) {
            int k = (head - 1 - i + CAP) % CAP;
            if (ts[k] < t0) continue;
            float x = xOf(ts[k], t0, now, left, right), y = yOf(vs[k], min, max, top, bottom);
            if (first) { path.moveTo(x, y); first = false; } else path.lineTo(x, y);
            count++;
        }
        c.drawPath(path, pLine);
        float r = count > 300 ? 1.6f * dp : 2.4f * dp;
        for (int i = size - 1; i >= 0; i--) {
            int k = (head - 1 - i + CAP) % CAP;
            if (ts[k] < t0) continue;
            float d = ds[k];
            pDot.setColor(d < 0.5f ? Ui.ACCENT : d < 1f ? Ui.lerp(Ui.ACCENT, Ui.WARM, (d - 0.5f) * 2) : Ui.WARM);
            c.drawCircle(xOf(ts[k], t0, now, left, right), yOf(vs[k], min, max, top, bottom), d >= 1f ? r * 1.5f : r, pDot);
        }
    }

    private float xOf(long t, long t0, long t1, float l, float r) {
        return l + (r - l) * (t - t0) / (float) (t1 - t0);
    }

    private float yOf(float v, float min, float max, float top, float bottom) {
        return bottom - (bottom - top) * (v - min) / (max - min);
    }
}
