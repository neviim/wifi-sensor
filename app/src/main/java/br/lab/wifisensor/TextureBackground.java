package br.lab.wifisensor;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Textura de fundo da aplicação: imagem recortada para cobrir a tela (center-crop),
 * um véu escuro que controla a intensidade e uma vinheta vertical suave.
 * Desenhada como um único quad texturizado: custo desprezível na GPU.
 */
public class TextureBackground extends Drawable {
    private final Bitmap bmp;
    private final Paint pBmp = new Paint(Paint.FILTER_BITMAP_FLAG), pVeil = new Paint(), pVignette = new Paint();
    private final Matrix m = new Matrix();

    /** veil 0–255: opacidade do véu escuro sobre a textura (maior = mais sutil). */
    public TextureBackground(Bitmap bmp, int veil) {
        this.bmp = bmp;
        pVeil.setColor(Ui.alpha(Ui.BG, veil));
    }

    @Override
    protected void onBoundsChange(Rect b) {
        if (bmp != null) {
            float s = Math.max(b.width() / (float) bmp.getWidth(), b.height() / (float) bmp.getHeight());
            m.setScale(s, s);
            m.postTranslate(b.left + (b.width() - bmp.getWidth() * s) / 2f, b.top + (b.height() - bmp.getHeight() * s) / 2f);
        }
        pVignette.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{0x99000000, 0x00000000, 0x00000000, 0xB3000000}, new float[]{0f, 0.25f, 0.65f, 1f},
                Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        c.drawColor(Ui.BG);
        if (bmp != null) {
            c.drawBitmap(bmp, m, pBmp);
            c.drawRect(b, pVeil);
        }
        c.drawRect(b, pVignette);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
