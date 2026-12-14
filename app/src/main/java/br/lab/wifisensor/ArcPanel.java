package br.lab.wifisensor;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Fundo de seção com borda superior em arco suave e fio de luz na aresta. */
public class ArcPanel extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path(), edgePath = new Path();
    private final boolean rising;
    private final float depth;

    /** rising: o arco sobe para a direita (true) ou é simétrico (false). depth em dp. */
    public ArcPanel(boolean rising, float depthDp) {
        this.rising = rising;
        this.depth = Ui.dp(depthDp);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1, Ui.dp(0.8f)));
    }

    @Override
    protected void onBoundsChange(Rect b) {
        float w = b.width(), h = b.height();
        path.rewind();
        edgePath.rewind();
        if (rising) {
            path.moveTo(0, depth);
            path.cubicTo(w * 0.35f, depth * 0.15f, w * 0.75f, 0, w, depth * 0.55f);
            edgePath.moveTo(0, depth);
            edgePath.cubicTo(w * 0.35f, depth * 0.15f, w * 0.75f, 0, w, depth * 0.55f);
        } else {
            path.moveTo(0, depth);
            path.quadTo(w / 2, -depth * 0.6f, w, depth);
            edgePath.moveTo(0, depth);
            edgePath.quadTo(w / 2, -depth * 0.6f, w, depth);
        }
        path.lineTo(w, h);
        path.lineTo(0, h);
        path.close();
        path.offset(b.left, b.top);
        edgePath.offset(b.left, b.top);
        fill.setShader(new LinearGradient(0, b.top, 0, b.top + Math.min(h, Ui.dp(260)),
                new int[]{Ui.alpha(Ui.SURFACE_HI, 0xD8), Ui.alpha(Ui.SURFACE, 0xB8), Ui.alpha(Ui.BG, 0x70)}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        edge.setShader(new LinearGradient(b.left, 0, b.right, 0,
                new int[]{0x00FFFFFF, 0x30FFFFFF, 0x10FFFFFF}, null, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas c) { c.drawPath(path, fill); c.drawPath(edgePath, edge); }
    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
