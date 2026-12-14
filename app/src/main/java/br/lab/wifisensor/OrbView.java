package br.lab.wifisensor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Esfera de ondas: o anel de espículas é o histórico real dos desvios de RSSI,
 * cada mudança de sinal emite um pulso, e cor/amplitude seguem o índice de perturbação.
 *
 * Luz e cor em camadas para dar volume: halo atmosférico bicolor, espículas com gradiente
 * giratório e pontas brilhantes, anel com bloom, núcleo com reflexo especular e luz de borda,
 * partículas em dois planos. Paletas pré-calculadas em 11 níveis entre calmo e alarme:
 * nenhuma alocação por quadro (medido: ~32 ms/quadro na Adreno 506, dentro de 20–25 fps).
 */
public class OrbView extends View {
    private static final int SPIKES = 96;
    private static final int HIST = 96;
    private static final int NEAR = 26, FAR = 44;
    private static final int PULSES = 6;
    private static final int RING_PTS = 72;
    private static final int WAVE_PTS = 28;
    private static final int LEVELS = 11;

    private final float[] hist = new float[HIST];
    private int hHead;
    private final float[] spikeLines = new float[SPIKES * 4];
    private final float[] tipPts = new float[SPIKES * 2];
    private int tipCount;
    private final float[] tickLines = new float[72 * 4];
    private final float[] dashSeg = new float[48 * 4];
    private final float[] ringSeg = new float[RING_PTS * 4];
    private final float[] waveSeg = new float[WAVE_PTS * 4];
    private final float[] nearA = new float[NEAR], nearR = new float[NEAR], nearS = new float[NEAR], nearP = new float[NEAR];
    private final float[] farA = new float[FAR], farR = new float[FAR], farS = new float[FAR], farP = new float[FAR];
    private final float[] nearPts = new float[NEAR * 2], farPts = new float[FAR * 2];
    private final float[] pulseR = new float[PULSES], pulseA = new float[PULSES];
    private final int[] pulseC = new int[PULSES];
    private int pulseSeq;
    private final Path section = new Path(), edge = new Path();
    private final Matrix rotM = new Matrix();

    // shaders pré-calculados por nível de "alarme"
    private final Shader[] spikeSh = new Shader[LEVELS], haloSh = new Shader[LEVELS], waveLSh = new Shader[LEVELS],
            waveRSh = new Shader[LEVELS], sweepSh = new Shader[LEVELS], rimSh = new Shader[LEVELS], edgeSh = new Shader[LEVELS],
            coreGlowSh = new Shader[LEVELS];
    private final int[][] pal = new int[LEVELS][];

    private final Paint pHalo = new Paint(Paint.ANTI_ALIAS_FLAG), pLine = new Paint(Paint.ANTI_ALIAS_FLAG),
            pRing = new Paint(Paint.ANTI_ALIAS_FLAG), pTick = new Paint(Paint.ANTI_ALIAS_FLAG),
            pSweep = new Paint(Paint.ANTI_ALIAS_FLAG), pCore = new Paint(Paint.ANTI_ALIAS_FLAG),
            pSpec = new Paint(Paint.ANTI_ALIAS_FLAG), pRim = new Paint(Paint.ANTI_ALIAS_FLAG),
            pCoreGlow = new Paint(Paint.ANTI_ALIAS_FLAG), pDot = new Paint(Paint.ANTI_ALIAS_FLAG),
            pEdge = new Paint(Paint.ANTI_ALIAS_FLAG), pWave = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Bitmap bgBitmap;
    private float cx, cy, R, w, h;
    private long lastFrame;
    private float t;
    private float energy, targetEnergy, mix, targetMix;
    private float calProgress = -1;
    private final float d;
    private final boolean ambient;   // modo paisagem: centralizado, sem a curva da seção

    public OrbView(Context c) { this(c, false); }

    public OrbView(Context c, boolean ambient) {
        super(c);
        this.ambient = ambient;
        pTgGlow.setShader(new RadialGradient(0, 0, 100f, new int[]{Ui.alpha(Ui.GOLD, 200), Ui.alpha(Ui.AMBER, 70), 0},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        d = Ui.density;
        Random rnd = new Random(7);
        for (int i = 0; i < NEAR; i++) {
            nearA[i] = (float) (rnd.nextFloat() * Math.PI * 2);
            nearR[i] = 0.9f + rnd.nextFloat() * 0.7f;
            nearS[i] = (0.10f + rnd.nextFloat() * 0.25f) * (rnd.nextBoolean() ? 1 : -1);
            nearP[i] = rnd.nextFloat() * 6.28f;
        }
        for (int i = 0; i < FAR; i++) {
            farA[i] = (float) (rnd.nextFloat() * Math.PI * 2);
            farR[i] = 0.55f + rnd.nextFloat() * 1.2f;
            farS[i] = (0.03f + rnd.nextFloat() * 0.10f) * (rnd.nextBoolean() ? 1 : -1);
            farP[i] = rnd.nextFloat() * 6.28f;
        }
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeCap(Paint.Cap.ROUND);
        pRing.setStyle(Paint.Style.STROKE);
        pRing.setStrokeCap(Paint.Cap.ROUND);
        pTick.setStyle(Paint.Style.STROKE);
        pWave.setStyle(Paint.Style.STROKE);
        pWave.setStrokeCap(Paint.Cap.ROUND);
        pRim.setStyle(Paint.Style.STROKE);
        pEdge.setStyle(Paint.Style.STROKE);
        pEdge.setStrokeCap(Paint.Cap.ROUND);
        pDot.setStrokeCap(Paint.Cap.ROUND);
    }

    /** Entrada de dados a cada amostra (5/s). */
    public void push(float deviation, float energyNorm, boolean motion, boolean pulse) {
        hist[hHead] = Math.min(deviation, 1.6f);
        hHead = (hHead + 1) % HIST;
        targetEnergy = Math.max(0, Math.min(1, energyNorm));
        targetMix = motion ? 1 : 0;
        if (pulse) emitPulse();
    }

    public void setCalibration(float progress) { calProgress = progress; }

    // ---- alvos do radar (LD2450 via Home Assistant), vistos de cima com o radar na base do anel
    private static final float RADAR_RANGE_MM = 6000f;
    private final float[] tgX = new float[3], tgY = new float[3], tgDX = new float[3], tgDY = new float[3], tgA = new float[3];
    private int tgN = -1;   // -1: sem radar
    private final Paint pTgGlow = new Paint(Paint.ANTI_ALIAS_FLAG), pTgDot = new Paint(Paint.ANTI_ALIAS_FLAG),
            pFan = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** x/y em mm (x lateral, y à frente do radar); n = -1 desliga a camada do radar. */
    public void setTargets(float[] x, float[] y, int n) {
        tgN = n;
        for (int i = 0; i < 3 && i < Math.max(n, 0); i++) { tgX[i] = x[i]; tgY[i] = y[i]; }
    }

    private void drawTargets(Canvas c, float d) {
        if (tgN < 0) return;
        float sx = cx, sy = cy + R * 0.95f, scale = R * 1.85f / RADAR_RANGE_MM;
        // leque de cobertura (±60°), bem discreto
        pFan.setStyle(Paint.Style.STROKE);
        pFan.setStrokeWidth(d);
        pFan.setColor(Ui.alpha(Ui.GOLD, 34));
        float L = R * 1.1f;
        c.drawLine(sx, sy, sx - L * 0.866f, sy - L * 0.5f, pFan);
        c.drawLine(sx, sy, sx + L * 0.866f, sy - L * 0.5f, pFan);
        pTgDot.setColor(Ui.alpha(Ui.GOLD, 150));
        c.drawCircle(sx, sy, 2.4f * d, pTgDot);
        for (int i = 0; i < 3; i++) {
            boolean on = i < tgN;
            tgA[i] += ((on ? 1f : 0f) - tgA[i]) * 0.15f;
            if (on) {
                float px = sx + tgX[i] * scale, py = sy - tgY[i] * scale;
                if (tgA[i] < 0.05f) { tgDX[i] = px; tgDY[i] = py; }   // surge já no lugar
                tgDX[i] += (px - tgDX[i]) * 0.18f;
                tgDY[i] += (py - tgDY[i]) * 0.18f;
            }
            if (tgA[i] < 0.02f) continue;
            float g = R * 0.22f * (1f + 0.08f * (float) Math.sin(t * 3 + i * 2));
            c.save();
            c.translate(tgDX[i], tgDY[i]);
            pTgGlow.setAlpha((int) (255 * tgA[i]));
            c.scale(g / 100f, g / 100f);
            c.drawCircle(0, 0, 100f, pTgGlow);
            c.restore();
            pTgDot.setColor(Ui.alpha(0xFFFFFFFF, (int) (240 * tgA[i])));
            c.drawCircle(tgDX[i], tgDY[i], 3.6f * d, pTgDot);
        }
    }

    private void emitPulse() {
        for (int i = 0; i < PULSES; i++) {
            if (pulseA[i] <= 0) {
                pulseR[i] = R * 0.45f;
                pulseA[i] = 1f;
                pulseC[i] = pulseSeq++ % 3;   // alterna entre três tons da paleta
                return;
            }
        }
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        w = nw;
        h = nh;
        cx = w * 0.5f;
        cy = ambient ? h * 0.5f : h * 0.52f;
        R = Math.min(w, h) * (ambient ? 0.29f : 0.27f);

        for (int k = 0; k < LEVELS; k++) {
            int[] p = Ui.palette(k / (float) (LEVELS - 1));
            pal[k] = p;
            spikeSh[k] = new SweepGradient(cx, cy, p, null);
            haloSh[k] = new RadialGradient(cx, cy, R * 1.75f,
                    new int[]{Ui.alpha(p[0], 150), Ui.alpha(p[1], 90), Ui.alpha(p[2], 30), 0x00000000},
                    new float[]{0f, 0.4f, 0.7f, 1f}, Shader.TileMode.CLAMP);
            waveLSh[k] = new LinearGradient(0, 0, cx - R, 0,
                    new int[]{0x00000000, Ui.alpha(p[2], 140), Ui.alpha(p[0], 230)}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            waveRSh[k] = new LinearGradient(cx + R, 0, w, 0,
                    new int[]{Ui.alpha(p[0], 230), Ui.alpha(p[3], 140), 0x00000000}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            sweepSh[k] = new SweepGradient(cx, cy,
                    new int[]{0x00000000, 0x00000000, Ui.alpha(p[1], 50), Ui.alpha(p[0], 120)}, new float[]{0f, 0.7f, 0.93f, 1f});
            rimSh[k] = new LinearGradient(cx - R * 0.42f, cy - R * 0.42f, cx + R * 0.42f, cy + R * 0.42f,
                    new int[]{Ui.alpha(Ui.lerp(p[0], 0xFFFFFFFF, 0.5f), 230), Ui.alpha(p[1], 120), Ui.alpha(p[2], 40)},
                    null, Shader.TileMode.CLAMP);
            edgeSh[k] = new LinearGradient(w * 0.30f, 0, w, 0,
                    new int[]{0x00000000, Ui.alpha(p[2], 200), Ui.alpha(p[0], 255)}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            coreGlowSh[k] = new RadialGradient(cx, cy, R * 0.40f,
                    new int[]{Ui.alpha(Ui.lerp(p[0], 0xFFFFFFFF, 0.6f), 255), Ui.alpha(p[0], 140), Ui.alpha(p[1], 0)},
                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
        }
        pCore.setShader(new RadialGradient(cx - R * 0.12f, cy - R * 0.14f, R * 0.46f,
                new int[]{0xFF22405E, 0xFF0E1D2E, 0xFF060B12}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        pSpec.setShader(new RadialGradient(cx - R * 0.17f, cy - R * 0.21f, R * 0.11f,
                new int[]{0x30FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));

        // seção com borda inferior curva (abaixo dela aparece a textura da aplicação)
        section.rewind();
        if (ambient) {
            section.addRect(0, 0, w, h, Path.Direction.CW);
        } else {
            section.moveTo(0, 0);
            section.lineTo(w, 0);
            section.lineTo(w, h * 0.80f);
            section.quadTo(w * 0.58f, h * 1.03f, 0, h * 0.92f);
            section.close();
        }
        edge.rewind();
        edge.moveTo(w * 0.30f, h * 0.957f);
        edge.quadTo(w * 0.80f, h * 0.935f, w, h * 0.80f);

        // fundo pré-renderizado: profundidade bicolor + anéis concêntricos
        if (bgBitmap != null) bgBitmap.recycle();
        bgBitmap = Bitmap.createBitmap(Math.max(1, nw), Math.max(1, nh), Bitmap.Config.ARGB_8888);
        Canvas bc = new Canvas(bgBitmap);
        bc.clipPath(section);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(ambient
                ? new RadialGradient(cx, cy, Math.max(w, h) * 0.7f,
                        new int[]{0x90142A45, 0x500D1830, 0x00000000}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP)
                : new RadialGradient(cx, cy, Math.max(w, h) * 0.8f,
                        new int[]{0xC0142A45, 0xA00D1830, 0x80100C24, 0x700A0F16}, new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        bc.drawRect(0, 0, w, h, bg);
        Paint ringP = new Paint(Paint.ANTI_ALIAS_FLAG);
        ringP.setStyle(Paint.Style.STROKE);
        ringP.setStrokeWidth(d * 0.8f);
        int[] ringCols = {Ui.CYAN, Ui.INDIGO, Ui.VIOLET, Ui.INDIGO};
        for (int i = 0; i < 4; i++) {
            ringP.setColor(Ui.alpha(ringCols[i], 30 - i * 5));
            bc.drawCircle(cx, cy, R * (1.38f + i * 0.40f), ringP);
        }

        for (int i = 0; i < 48; i++) {   // anel tracejado interno
            double a0 = i * Math.PI * 2 / 48, a1 = a0 + Math.PI * 2 / 48 * 0.3;
            float r = R * 0.64f;
            dashSeg[i * 4] = (float) (cx + Math.cos(a0) * r);
            dashSeg[i * 4 + 1] = (float) (cy + Math.sin(a0) * r);
            dashSeg[i * 4 + 2] = (float) (cx + Math.cos(a1) * r);
            dashSeg[i * 4 + 3] = (float) (cy + Math.sin(a1) * r);
        }
        for (int i = 0; i < 72; i++) {
            double a = i * Math.PI * 2 / 72;
            float r1 = R * 1.20f, r2 = r1 + (i % 6 == 0 ? 7 * d : 3 * d);
            tickLines[i * 4] = (float) (cx + Math.cos(a) * r1);
            tickLines[i * 4 + 1] = (float) (cy + Math.sin(a) * r1);
            tickLines[i * 4 + 2] = (float) (cx + Math.cos(a) * r2);
            tickLines[i * 4 + 3] = (float) (cy + Math.sin(a) * r2);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        t += dt;
        energy += (targetEnergy - energy) * Math.min(1, dt * 4);
        mix += (targetMix - mix) * Math.min(1, dt * 2.5f);
        int lv = Math.round(mix * (LEVELS - 1));
        int[] p = pal[lv];
        float rotDeg = t * 9f;

        if (bgBitmap != null) c.drawBitmap(bgBitmap, 0, 0, null);
        c.save();
        if (!ambient) c.clipPath(section);

        // halo atmosférico bicolor que respira
        pHalo.setShader(haloSh[lv]);
        pHalo.setAlpha((int) (150 + 105 * energy));
        float hr = R * 1.75f * (1 + 0.03f * (float) Math.sin(t * 1.4) + 0.08f * energy);
        c.save();
        float hs = hr / (R * 1.75f);
        c.scale(hs, hs, cx, cy);
        c.drawCircle(cx, cy, R * 1.75f, pHalo);
        c.restore();

        // partículas distantes (fundo, pequenas, frias)
        updateParticles(farA, farR, farS, farP, farPts, FAR, dt, 1.0f);
        pDot.setStrokeWidth(1.6f * d);
        pDot.setColor(Ui.alpha(p[1], 120));
        c.drawPoints(farPts, pDot);

        // ondas laterais em degradê, com segunda harmônica de contraste
        float amp = (5 + energy * 26) * d;
        pWave.setShader(waveLSh[lv]);
        pWave.setStrokeWidth(d * 1.6f);
        drawWave(c, 0, cx - R * 1.05f, amp, 1, 0f, 14f);
        pWave.setShader(waveRSh[lv]);
        drawWave(c, cx + R * 1.05f, w, amp, -1, 0f, 14f);
        // segunda harmônica (tom de contraste) só no trecho próximo à esfera
        pWave.setShader(null);
        pWave.setStrokeWidth(d * 0.9f);
        pWave.setColor(Ui.alpha(p[2], 120));
        drawWave(c, cx - R * 2.3f, cx - R * 1.05f, amp * 0.6f, 1, 1.7f, 12f);
        drawWave(c, cx + R * 1.05f, cx + R * 2.3f, amp * 0.6f, -1, 1.7f, 12f);

        // pulsos expansivos em tons alternados
        for (int i = 0; i < PULSES; i++) {
            if (pulseA[i] <= 0) continue;
            pulseR[i] += dt * R * (0.55f + energy * 0.9f);
            pulseA[i] -= dt * 0.42f;
            if (pulseA[i] <= 0) continue;
            pRing.setStrokeWidth(d * (0.8f + 1.6f * pulseA[i]));
            pRing.setColor(Ui.alpha(p[pulseC[i]], (int) (pulseA[i] * 170)));
            c.drawCircle(cx, cy, pulseR[i], pRing);
        }

        // escala externa (gira devagar)
        c.save();
        c.rotate(t * 3f, cx, cy);
        pTick.setStrokeWidth(d);
        pTick.setColor(Ui.alpha(p[1], 110));
        c.drawLines(tickLines, pTick);
        c.restore();

        // varredura de radar com rastro bicolor
        c.save();
        c.rotate((t * 50f) % 360f, cx, cy);
        pSweep.setShader(sweepSh[lv]);
        c.drawCircle(cx, cy, R * 1.15f, pSweep);
        pRing.setStrokeWidth(d * 1.4f);
        pRing.setColor(Ui.alpha(Ui.lerp(p[0], 0xFFFFFFFF, 0.4f), 220));
        c.drawLine(cx + R * 0.44f, cy, cx + R * 1.17f, cy, pRing);
        c.restore();

        // anel tracejado interno (contra-rotação)
        c.save();
        c.rotate(-t * 8f, cx, cy);
        pTick.setColor(Ui.alpha(p[2], 120));
        c.drawLines(dashSeg, pTick);
        c.restore();

        // espículas: histórico real de desvios, com gradiente giratório e pontas brilhantes
        float rot = t * 0.12f;
        tipCount = 0;
        for (int i = 0; i < SPIKES; i++) {
            int hi = (hHead + (i * HIST) / SPIKES) % HIST;
            float v = hist[hi];
            float shimmer = 0.5f + 0.5f * (float) Math.sin(i * 1.7f + t * 3.1f);
            float len = R * (0.03f + 0.045f * shimmer * (0.3f + energy) + 0.32f * v);
            if (i % 8 == 0) len += R * 0.05f;
            double a = rot + i * Math.PI * 2 / SPIKES;
            float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
            float r1 = R * 0.93f;
            spikeLines[i * 4] = cx + cs * r1;
            spikeLines[i * 4 + 1] = cy + sn * r1;
            spikeLines[i * 4 + 2] = cx + cs * (r1 + len);
            spikeLines[i * 4 + 3] = cy + sn * (r1 + len);
            if (len > R * 0.11f) {   // só as espículas longas ganham ponta luminosa
                tipPts[tipCount * 2] = spikeLines[i * 4 + 2];
                tipPts[tipCount * 2 + 1] = spikeLines[i * 4 + 3];
                tipCount++;
            }
        }
        rotM.setRotate(rotDeg, cx, cy);
        spikeSh[lv].setLocalMatrix(rotM);
        pLine.setShader(spikeSh[lv]);
        pLine.setStrokeWidth(d * 1.2f);
        pLine.setAlpha(210);
        c.drawLines(spikeLines, pLine);
        pLine.setShader(null);
        if (tipCount > 0) {
            pDot.setStrokeWidth(2.6f * d);
            pDot.setColor(Ui.alpha(Ui.lerp(p[0], 0xFFFFFFFF, 0.55f), 230));
            c.drawPoints(tipPts, 0, tipCount * 2, pDot);
        }

        // anel de onda com bloom: passe largo e tênue + passe fino e brilhante
        float a1 = 0.008f + 0.05f * energy;
        float px = 0, py = 0;
        for (int i = 0; i <= RING_PTS; i++) {
            double a = i * Math.PI * 2 / RING_PTS;
            double m = Math.sin(3 * a + t * 1.3) * 0.5 + Math.sin(5 * a - t * 2.1) * 0.3 + Math.sin(9 * a + t * 3.7) * 0.2;
            float r = R * 0.86f * (float) (1 + a1 * m);
            float x = cx + (float) Math.cos(a) * r, y = cy + (float) Math.sin(a) * r;
            if (i > 0) {
                int k = (i - 1) * 4;
                ringSeg[k] = px; ringSeg[k + 1] = py; ringSeg[k + 2] = x; ringSeg[k + 3] = y;
            }
            px = x; py = y;
        }
        // bloom como um único círculo largo (mais barato que repetir os segmentos)
        pRing.setStrokeWidth(d * (6f + 4f * energy));
        pRing.setColor(Ui.alpha(p[0], (int) (40 + 40 * energy)));
        c.drawCircle(cx, cy, R * 0.86f, pRing);
        pLine.setStrokeWidth(d * 1.5f);
        pLine.setColor(Ui.alpha(Ui.lerp(p[0], 0xFFFFFFFF, 0.25f), 235));
        c.drawLines(ringSeg, pLine);

        // núcleo esférico: corpo escuro, brilho interno, luz de borda e reflexo especular
        c.drawCircle(cx, cy, R * 0.44f, pCore);
        float coreR = R * (0.16f + 0.025f * (float) Math.sin(t * 2.2) + 0.13f * energy);
        pCoreGlow.setShader(coreGlowSh[lv]);
        pCoreGlow.setAlpha((int) (150 + 105 * energy));
        c.save();
        float gs = Math.min(1.1f, coreR / (R * 0.30f));
        c.scale(gs, gs, cx, cy);
        c.drawCircle(cx, cy, R * 0.40f, pCoreGlow);
        c.restore();
        pRim.setShader(rimSh[lv]);
        pRim.setStrokeWidth(d * 1.3f);
        c.drawCircle(cx, cy, R * 0.44f, pRim);
        c.drawCircle(cx, cy, R * 0.44f, pSpec);

        // partículas próximas (frente, maiores, em tom de contraste)
        updateParticles(nearA, nearR, nearS, nearP, nearPts, NEAR, dt, 1.3f);
        pDot.setStrokeWidth(2.8f * d);
        pDot.setColor(Ui.alpha(p[2], 190));
        c.drawPoints(nearPts, pDot);

        drawTargets(c, d);

        // progresso de calibração
        if (calProgress >= 0) {
            pRing.setStrokeWidth(d * 2.4f);
            pRing.setColor(Ui.alpha(Ui.TEXT, 40));
            c.drawCircle(cx, cy, R * 1.30f, pRing);
            pRing.setColor(Ui.alpha(p[0], 240));
            c.drawArc(cx - R * 1.30f, cy - R * 1.30f, cx + R * 1.30f, cy + R * 1.30f, -90, 360 * calProgress, false, pRing);
        }
        c.restore();

        // fio de luz na borda curva, em degradê
        if (!ambient) {
            pEdge.setShader(edgeSh[lv]);
            pEdge.setStrokeWidth(2.2f * d);
            pEdge.setAlpha((int) (160 + 95 * energy));
            c.drawPath(edge, pEdge);
        }

        // taxa adaptativa: 20 fps em repouso, 25 fps com movimento (medido: ~32 ms/quadro na Adreno 506)
        if (isShown()) postInvalidateDelayed(energy > 0.45f || mix > 0.05f ? 40 : 50);
    }

    private void updateParticles(float[] ang, float[] rad, float[] spd, float[] ph, float[] out, int n, float dt, float spread) {
        float boost = 1 + 2.5f * energy;
        for (int i = 0; i < n; i++) {
            ang[i] += spd[i] * dt * boost;
            float rr = R * rad[i] * spread * (1 + 0.05f * (float) Math.sin(t * 1.5f + ph[i]));
            out[i * 2] = cx + (float) Math.cos(ang[i]) * rr;
            out[i * 2 + 1] = cy + (float) Math.sin(ang[i]) * rr * 0.92f;   // leve perspectiva
        }
    }

    private void drawWave(Canvas c, float x0, float x1, float amp, int dir, float phase, float freq) {
        float span = x1 - x0, px = 0, py = 0;
        for (int i = 0; i <= WAVE_PTS; i++) {
            float f = i / (float) WAVE_PTS;
            float x = x0 + span * f;
            float env = dir > 0 ? f * f : (1 - f) * (1 - f);       // cresce em direção à esfera
            float y = cy + (float) Math.sin(f * freq * dir - t * 3.2f + phase) * amp * env;
            if (i > 0) {
                int k = (i - 1) * 4;
                waveSeg[k] = px; waveSeg[k + 1] = py; waveSeg[k + 2] = x; waveSeg[k + 3] = y;
            }
            px = x; py = y;
        }
        c.drawLines(waveSeg, pWave);
    }

    @Override
    protected void onVisibilityChanged(View v, int vis) {
        super.onVisibilityChanged(v, vis);
        if (vis == VISIBLE) { lastFrame = 0; invalidate(); }
    }
}
