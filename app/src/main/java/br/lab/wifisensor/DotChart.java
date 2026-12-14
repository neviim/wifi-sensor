package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Gráfico de pontos compacto (últimos 60 s) com linha de base tracejada. */
public class DotChart extends View {
    private static final int N = 300;
    private final float[] v = new float[N], dv = new float[N];
    private int head, size;
    private float base = Float.NaN;
    private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG), pBase = new Paint(Paint.ANTI_ALIAS_FLAG),
            pAxis = new Paint(Paint.ANTI_ALIAS_FLAG), pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path basePath = new Path();
    private final float d;

    public DotChart(Context c) {
        super(c);
        d = Ui.density;
        pBase.setStyle(Paint.Style.STROKE);
        pBase.setStrokeWidth(d);
        pBase.setColor(Ui.alpha(Ui.TEXT, 70));
        pBase.setPathEffect(new DashPathEffect(new float[]{4 * d, 4 * d}, 0));
        pAxis.setColor(Ui.alpha(Ui.TEXT, 40));
        pAxis.setStrokeWidth(d);
        pText.setColor(Ui.TEXT3);
        pText.setTextSize(10 * d);
        pText.setTypeface(Ui.REGULAR);
        pText.setTextAlign(Paint.Align.RIGHT);
    }

    public void add(float rssi, float dev, float base) {
        v[head] = rssi;
        dv[head] = dev;
        head = (head + 1) % N;
        if (size < N) size++;
        this.base = base;
        if (isShown()) invalidate();
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(ws), Ui.dp(84));
    }

    @Override
    protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        float top = 8 * d, bottom = H - 8 * d, left = 0, right = W - 44 * d;
        c.drawLine(left, bottom, right, bottom, pAxis);
        if (size == 0) return;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < size; i++) {
            float x = v[(head - 1 - i + N) % N];
            min = Math.min(min, x);
            max = Math.max(max, x);
        }
        if (!Float.isNaN(base)) { min = Math.min(min, base); max = Math.max(max, base); }
        if (max - min < 6) { float m = (max + min) / 2; min = m - 3; max = m + 3; }

        if (!Float.isNaN(base)) {
            float y = bottom - (bottom - top) * (base - min) / (max - min);
            basePath.rewind();
            basePath.moveTo(left, y);
            basePath.lineTo(right, y);
            c.drawPath(basePath, pBase);
            c.drawText(String.format("%.0f dBm", base), W, y + 4 * d, pText);
        }
        // um ponto por segundo: o RSSI muda a cada 1–2 s, então mais pontos só formariam traços
        int step = 5;
        for (int i = 0; i < size; i += step) {
            int k = (head - 1 - i + N) % N;
            float x = right - (right - left) * i / (float) (N - 1);
            float y = bottom - (bottom - top) * (v[k] - min) / (max - min);
            float dvv = dv[k];
            int col = dvv < 0.5f ? Ui.ACCENT : dvv < 1f ? Ui.lerp(Ui.ACCENT, Ui.WARM, (dvv - 0.5f) * 2) : Ui.WARM;
            float age = 1f - i / (float) N;
            pDot.setColor(Ui.alpha(col, (int) (60 + 195 * age)));
            c.drawCircle(x, y, (dvv >= 1f ? 3.6f : 2.8f) * d, pDot);
        }
    }
}
