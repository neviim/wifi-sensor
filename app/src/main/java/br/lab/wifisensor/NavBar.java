package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** Barra de navegação com botões circulares em relevo e ícones desenhados em traço fino. */
public class NavBar extends View {
    public interface OnSelect { void onSelect(int i); }

    private static final String[] LABELS = {"Monitor", "Cômodos", "Gráficos", "Histórico", "Ajustes"};
    private int selected = 0;
    private OnSelect listener;
    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG), pBtn = new Paint(Paint.ANTI_ALIAS_FLAG),
            pRim = new Paint(Paint.ANTI_ALIAS_FLAG), pIcon = new Paint(Paint.ANTI_ALIAS_FLAG),
            pLabel = new Paint(Paint.ANTI_ALIAS_FLAG), pRing = new Paint(Paint.ANTI_ALIAS_FLAG),
            pShadow = new Paint(Paint.ANTI_ALIAS_FLAG), pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path icon = new Path();
    private final RectF rf = new RectF();
    private final float d;
    private float btnR;

    public NavBar(Context c) {
        super(c);
        d = Ui.density;
        pRim.setStyle(Paint.Style.STROKE);
        pIcon.setStyle(Paint.Style.STROKE);
        pIcon.setStrokeCap(Paint.Cap.ROUND);
        pIcon.setStrokeJoin(Paint.Join.ROUND);
        pRing.setStyle(Paint.Style.STROKE);
        pLabel.setTextAlign(Paint.Align.CENTER);
        pLabel.setTextSize(10.5f * d);
        pLabel.setTypeface(Ui.REGULAR);
        pLabel.setLetterSpacing(0.04f);
        pLine.setColor(Ui.LINE);
        pLine.setStrokeWidth(Math.max(1, 0.6f * d));
    }

    public void setOnSelect(OnSelect l) { listener = l; }
    public void select(int i) { selected = i; invalidate(); }

    @Override
    protected void onMeasure(int ws, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(ws), Ui.dp(88));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        btnR = 23 * d;
        pBg.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xE00E1217, 0xF507090C}, null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        c.drawRect(0, 0, W, H, pBg);
        c.drawLine(0, 0, W, 0, pLine);
        float slot = W / LABELS.length;
        float cy = 34 * d;
        for (int i = 0; i < LABELS.length; i++) {
            float cx = slot * i + slot / 2;
            boolean on = i == selected;
            // sombra + corpo em relevo
            pShadow.setShader(new RadialGradient(cx + 1.5f * d, cy + 3 * d, btnR + 5 * d,
                    new int[]{0xAA000000, 0x00000000}, new float[]{0.7f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, btnR + 5 * d, pShadow);
            pBtn.setShader(new RadialGradient(cx - btnR * 0.3f, cy - btnR * 0.4f, btnR * 1.4f,
                    new int[]{0xFF232A33, 0xFF12161C}, null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, btnR, pBtn);
            pRim.setStrokeWidth(1.2f * d);
            pRim.setShader(new LinearGradient(cx - btnR, cy - btnR, cx + btnR, cy + btnR,
                    0x40FFFFFF, 0x10000000, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, btnR, pRim);
            if (on) {
                pRing.setStrokeWidth(6 * d);
                pRing.setColor(Ui.alpha(Ui.ACCENT, 40));
                c.drawCircle(cx, cy, btnR + 1 * d, pRing);
                pRing.setStrokeWidth(1.6f * d);
                pRing.setColor(Ui.alpha(Ui.ACCENT, 230));
                c.drawCircle(cx, cy, btnR - 3 * d, pRing);
            }
            int col = on ? Ui.ACCENT : Ui.TEXT2;
            pIcon.setColor(col);
            pIcon.setStrokeWidth(1.6f * d);
            drawIcon(c, i, cx, cy, 20 * d);
            pLabel.setColor(on ? Ui.ACCENT : Ui.TEXT3);
            c.drawText(LABELS[i], cx, H - 12 * d, pLabel);
        }
    }

    /** Ícones num quadro 24×24. */
    private void drawIcon(Canvas c, int i, float cx, float cy, float size) {
        float s = size / 24f;
        c.save();
        c.translate(cx - 12 * s, cy - 12 * s);
        c.scale(s, s);
        float sw = pIcon.getStrokeWidth();
        pIcon.setStrokeWidth(sw / s);
        icon.rewind();
        switch (i) {
            case 0: // monitor com pulso
                rf.set(3, 5, 21, 17);
                icon.addRoundRect(rf, 2.5f, 2.5f, Path.Direction.CW);
                icon.moveTo(9, 20.5f); icon.lineTo(15, 20.5f);
                icon.moveTo(6, 11); icon.lineTo(9, 11); icon.lineTo(10.8f, 8); icon.lineTo(13, 14);
                icon.lineTo(14.8f, 11); icon.lineTo(18, 11);
                break;
            case 1: // casa
                icon.moveTo(3.5f, 11.5f); icon.lineTo(12, 4); icon.lineTo(20.5f, 11.5f);
                icon.moveTo(6, 10); icon.lineTo(6, 20); icon.lineTo(18, 20); icon.lineTo(18, 10);
                icon.moveTo(10, 20); icon.lineTo(10, 15); icon.lineTo(14, 15); icon.lineTo(14, 20);
                break;
            case 2: // barras
                rf.set(4.5f, 13, 8, 20); icon.addRoundRect(rf, 1, 1, Path.Direction.CW);
                rf.set(10.25f, 8, 13.75f, 20); icon.addRoundRect(rf, 1, 1, Path.Direction.CW);
                rf.set(16, 4, 19.5f, 20); icon.addRoundRect(rf, 1, 1, Path.Direction.CW);
                break;
            case 3: // relógio com seta (histórico)
                rf.set(4, 4, 20, 20);
                icon.arcTo(rf, 200, 300, true);
                icon.moveTo(4.6f, 7.2f); icon.lineTo(4.4f, 10.4f); icon.lineTo(7.5f, 9.8f);
                icon.moveTo(12, 8); icon.lineTo(12, 12); icon.lineTo(15, 14);
                break;
            default: // engrenagem
                icon.addCircle(12, 12, 3, Path.Direction.CW);
                icon.addCircle(12, 12, 6.5f, Path.Direction.CW);
                for (int k = 0; k < 8; k++) {
                    double a = k * Math.PI / 4;
                    icon.moveTo((float) (12 + Math.cos(a) * 6.5), (float) (12 + Math.sin(a) * 6.5));
                    icon.lineTo((float) (12 + Math.cos(a) * 9), (float) (12 + Math.sin(a) * 9));
                }
        }
        c.drawPath(icon, pIcon);
        pIcon.setStrokeWidth(sw);
        c.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP) {
            int i = (int) (e.getX() / (getWidth() / (float) LABELS.length));
            i = Math.max(0, Math.min(LABELS.length - 1, i));
            if (i != selected) {
                selected = i;
                invalidate();
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                if (listener != null) listener.onSelect(i);
            }
            performClick();
        }
        return true;
    }

    @Override
    public boolean performClick() { return super.performClick(); }
}
