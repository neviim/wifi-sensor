package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Botão circular discreto com ícone de olho (aberto = informações visíveis). */
public class EyeButton extends View {
    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG), pRim = new Paint(Paint.ANTI_ALIAS_FLAG),
            pIcon = new Paint(Paint.ANTI_ALIAS_FLAG), pPupil = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path eye = new Path();
    private boolean open = true;
    private final float d;

    public EyeButton(Context c) {
        super(c);
        d = Ui.density;
        pBg.setColor(0x990D131A);
        pRim.setStyle(Paint.Style.STROKE);
        pRim.setStrokeWidth(Math.max(1, 0.8f * d));
        pRim.setColor(Ui.alpha(Ui.TEXT, 40));
        pIcon.setStyle(Paint.Style.STROKE);
        pIcon.setStrokeWidth(1.5f * d);
        pIcon.setStrokeCap(Paint.Cap.ROUND);
        pIcon.setStrokeJoin(Paint.Join.ROUND);
        pPupil.setColor(Ui.CYAN);
        setContentDescription("Mostrar ou ocultar informações");
    }

    public void setOpen(boolean o) { open = o; invalidate(); }

    @Override
    protected void onMeasure(int ws, int hs) {
        int s = Ui.dp(38);
        setMeasuredDimension(s, s);
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - d;
        c.drawCircle(cx, cy, r, pBg);
        c.drawCircle(cx, cy, r, pRim);
        float ew = 8.5f * d, eh = 5.2f * d;
        eye.rewind();
        eye.moveTo(cx - ew, cy);
        eye.quadTo(cx, cy - eh * 2, cx + ew, cy);
        eye.quadTo(cx, cy + eh * 2, cx - ew, cy);
        eye.close();
        pIcon.setColor(open ? Ui.TEXT : Ui.TEXT2);
        c.drawPath(eye, pIcon);
        if (open) {
            c.drawCircle(cx, cy, 2.6f * d, pPupil);
        } else {
            c.drawCircle(cx, cy, 2.2f * d, pIcon);
            c.drawLine(cx - ew * 0.9f, cy + eh * 1.3f, cx + ew * 0.9f, cy - eh * 1.3f, pIcon);
        }
    }
}
