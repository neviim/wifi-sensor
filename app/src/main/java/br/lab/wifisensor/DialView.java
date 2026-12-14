package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Mostrador em relevo: arco = índice de perturbação relativo ao limiar. */
public class DialView extends View {
    private final Paint pShadow = new Paint(Paint.ANTI_ALIAS_FLAG), pBezel = new Paint(Paint.ANTI_ALIAS_FLAG),
            pFace = new Paint(Paint.ANTI_ALIAS_FLAG), pTick = new Paint(Paint.ANTI_ALIAS_FLAG),
            pArc = new Paint(Paint.ANTI_ALIAS_FLAG), pText = new Paint(Paint.ANTI_ALIAS_FLAG),
            pLabel = new Paint(Paint.ANTI_ALIAS_FLAG), pWave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] ticks = new float[60 * 4];
    private final float[] spark = new float[40];
    private int sHead;
    private final Path wave = new Path();
    private float value, shown;   // value: score/limiar (1 = limiar)
    private boolean motion;
    private float cx, cy, R;
    private final float d;

    public DialView(Context c) {
        super(c);
        d = Ui.density;
        pBezel.setStyle(Paint.Style.STROKE);
        pTick.setStyle(Paint.Style.STROKE);
        pTick.setStrokeCap(Paint.Cap.ROUND);
        pArc.setStyle(Paint.Style.STROKE);
        pArc.setStrokeCap(Paint.Cap.ROUND);
        pText.setTypeface(Ui.THIN);
        pText.setColor(Ui.TEXT);
        pText.setTextAlign(Paint.Align.CENTER);
        pLabel.setTypeface(Ui.MEDIUM);
        pLabel.setColor(Ui.TEXT2);
        pLabel.setTextAlign(Paint.Align.CENTER);
        pLabel.setLetterSpacing(0.16f);
        pWave.setStyle(Paint.Style.STROKE);
        pWave.setStrokeJoin(Paint.Join.ROUND);
    }

    public void set(float value, boolean motion) {
        this.value = value;
        this.motion = motion;
        spark[sHead] = Math.min(value, 1.6f);
        sHead = (sHead + 1) % spark.length;
        invalidate();
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int s = Math.min(MeasureSpec.getSize(ws), Ui.dp(156));
        setMeasuredDimension(s, s);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        cx = w / 2f;
        cy = h / 2f;
        R = Math.min(w, h) / 2f - 6 * d;
        pShadow.setShader(new RadialGradient(cx + 3 * d, cy + 6 * d, R + 8 * d,
                new int[]{0xCC000000, 0x00000000}, new float[]{0.75f, 1f}, Shader.TileMode.CLAMP));
        pBezel.setShader(new LinearGradient(cx - R, cy - R, cx + R, cy + R,
                new int[]{0xFF3A424E, 0xFF161A20, 0xFF0B0D11}, null, Shader.TileMode.CLAMP));
        pFace.setShader(new RadialGradient(cx - R * 0.25f, cy - R * 0.3f, R * 1.1f,
                new int[]{0xFF1C222B, 0xFF0E1217}, null, Shader.TileMode.CLAMP));
        for (int i = 0; i < 60; i++) {
            double a = i * Math.PI * 2 / 60;
            float r1 = R * 0.80f, r2 = R * (i % 5 == 0 ? 0.70f : 0.75f);
            ticks[i * 4] = (float) (cx + Math.cos(a) * r1);
            ticks[i * 4 + 1] = (float) (cy + Math.sin(a) * r1);
            ticks[i * 4 + 2] = (float) (cx + Math.cos(a) * r2);
            ticks[i * 4 + 3] = (float) (cy + Math.sin(a) * r2);
        }
        pText.setTextSize(R * 0.42f);
        pLabel.setTextSize(R * 0.12f);
    }

    @Override
    protected void onDraw(Canvas c) {
        shown += (value - shown) * 0.35f;
        float p = Math.max(0, Math.min(1, shown / 1.5f));
        int col = shown >= 1f || motion ? Ui.WARM : Ui.lerp(Ui.ACCENT_DEEP, Ui.ACCENT, Math.min(1, shown));

        c.drawCircle(cx, cy, R + 6 * d, pShadow);
        pBezel.setStrokeWidth(7 * d);
        c.drawCircle(cx, cy, R, pBezel);
        c.drawCircle(cx, cy, R - 3.5f * d, pFace);

        pTick.setStrokeWidth(d);
        pTick.setColor(Ui.alpha(Ui.TEXT, 60));
        c.drawLines(ticks, pTick);

        // trilho + arco de valor (com halo)
        float ar = R * 0.89f;
        pArc.setStrokeWidth(3 * d);
        pArc.setColor(Ui.alpha(Ui.TEXT, 22));
        c.drawCircle(cx, cy, ar, pArc);
        pArc.setStrokeWidth(9 * d);
        pArc.setColor(Ui.alpha(col, 45));
        c.drawArc(cx - ar, cy - ar, cx + ar, cy + ar, -90, 360 * p, false, pArc);
        pArc.setStrokeWidth(3.2f * d);
        pArc.setColor(col);
        c.drawArc(cx - ar, cy - ar, cx + ar, cy + ar, -90, 360 * p, false, pArc);

        // marca do limiar (2/3 da volta)
        double ta = -Math.PI / 2 + Math.PI * 2 / 1.5;
        pTick.setStrokeWidth(2 * d);
        pTick.setColor(Ui.alpha(Ui.WARM, 200));
        c.drawLine((float) (cx + Math.cos(ta) * (ar - 6 * d)), (float) (cy + Math.sin(ta) * (ar - 6 * d)),
                (float) (cx + Math.cos(ta) * (ar + 6 * d)), (float) (cy + Math.sin(ta) * (ar + 6 * d)), pTick);

        c.drawText("DESVIO", cx, cy - R * 0.30f, pLabel);
        c.drawText(Math.round(shown * 100) + "%", cx, cy + R * 0.14f, pText);

        // mini-onda do índice recente
        wave.rewind();
        float ww = R * 0.9f, wy = cy + R * 0.42f;
        for (int i = 0; i < spark.length; i++) {
            float v = spark[(sHead + i) % spark.length];
            float x = cx - ww / 2 + ww * i / (spark.length - 1);
            float y = wy - v * R * 0.14f;
            if (i == 0) wave.moveTo(x, y); else wave.lineTo(x, y);
        }
        pWave.setStrokeWidth(1.4f * d);
        pWave.setColor(Ui.alpha(col, 200));
        c.drawPath(wave, pWave);

        if (Math.abs(value - shown) > 0.005f) postInvalidateOnAnimation();
    }
}
