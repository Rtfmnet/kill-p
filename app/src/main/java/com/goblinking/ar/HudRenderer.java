package com.goblinking.ar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * Renders all HUD and overlay UI elements: fallback backdrop, crosshair, title overlay,
 * score/wave/HP bar, 360-degree mini-radar, off-screen arrow, weapon bar, and wave-clear overlay.
 */
public class HudRenderer {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    public final RectF startButtonRect = new RectF();
    public final RectF exitButtonRect = new RectF();
    public final RectF arCoreDemoRect = new RectF();
    public final RectF personaPrevRect = new RectF();
    public final RectF personaNextRect = new RectF();
    public final RectF soundButtonRect = new RectF();
    public final RectF recenterButtonRect = new RectF();
    public final RectF menuButtonRect = new RectF();
    public final RectF nextWaveButtonRect = new RectF();
    public final RectF[] difficultyRects = new RectF[3];
    public final RectF[] weaponRects = new RectF[4];

    // Unified "Димчастий Аква" (#6BA8A9) 60-30-10 AR HUD palette (shared with 3D)
    private static final int COL_GLASS = Color.argb(182, 16, 21, 26);
    private static final int COL_GLASS_LIGHT = Color.argb(95, 16, 21, 26);
    private static final int COL_HAIRLINE = Color.argb(58, 255, 255, 255);
    private static final int COL_TEXT_MAIN = 0xFFF4F8FA;
    private static final int COL_TEXT_MUTED = Color.argb(225, 198, 208, 214);
    private static final int COL_ACCENT_LIGHT = 0xFFB8DEDF;
    private static final int COL_ACCENT_BG = Color.argb(212, 30, 52, 54);
    private static final int COL_CTA_BG = Color.argb(248, 107, 168, 169);
    private static final int COL_CTA_TEXT = 0xFF0E1618;
    private static final int COL_CTA_BORDER = Color.argb(175, 195, 228, 228);

    private float smoothDemoAimX = 0.5f;
    private float smoothDemoAimY = 0.42f;

    public boolean arCoreAvailable = false;

    public HudRenderer() {
        for (int i = 0; i < 3; i++) {
            difficultyRects[i] = new RectF();
        }
        for (int i = 0; i < 4; i++) {
            weaponRects[i] = new RectF();
        }
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void drawFallbackRoomBackdrop(Canvas canvas, int w, int h) {
        LinearGradient grad = new LinearGradient(0f, 0f, 0f, h,
            new int[] { 0xFF281945, 0xFF432874, 0xFF211638 },
            new float[] { 0f, 0.55f, 1f },
            Shader.TileMode.CLAMP);
        fill.setShader(grad);
        canvas.drawRect(0f, 0f, w, h, fill);
        fill.setShader(null);

        // Soft decorative floating stars
        fill.setColor(Color.argb(40, 255, 234, 150));
        for (int i = 0; i < 12; i++) {
            float sx = ((i * 197 + 40) % 100) / 100f * w;
            float sy = ((i * 131 + 20) % 75) / 100f * h;
            canvas.drawCircle(sx, sy, 4f + (i % 4) * 3f, fill);
        }

        textPaint.setTextSize(w * 0.032f);
        textPaint.setColor(Color.argb(170, 255, 255, 255));
        canvas.drawText("Режим без камери (дозвольте камеру для AR)", w * 0.5f, h * 0.14f, textPaint);
    }

    public void drawCrosshair(Canvas canvas, GameState state, boolean inFrontHemisphere, int w, int h) {
        float cx = w * 0.5f;
        float cy = h * 0.45f;
        float dist = (float) Math.hypot(state.goblinScreenX - cx, state.goblinScreenY - cy);
        boolean locked = inFrontHemisphere && dist < state.goblinScreenRadius * 1.15f;

        float r = w * (locked ? 0.052f : 0.042f);
        stroke.setColor(locked ? 0xFFEF5350 : Color.argb(175, 184, 222, 223));
        stroke.setStrokeWidth(locked ? 5f : 3f);
        canvas.drawCircle(cx, cy, r, stroke);
        canvas.drawLine(cx - r * 1.35f, cy, cx - r * 0.6f, cy, stroke);
        canvas.drawLine(cx + r * 0.6f, cy, cx + r * 1.35f, cy, stroke);
        canvas.drawLine(cx, cy - r * 1.35f, cx, cy - r * 0.6f, stroke);
        canvas.drawLine(cx, cy + r * 0.6f, cx, cy + r * 1.35f, stroke);
        fill.setColor(locked ? 0xFFEF5350 : COL_TEXT_MAIN);
        canvas.drawCircle(cx, cy, 4.5f, fill);
    }

    public void drawTitleOverlay(Canvas canvas, GameState state, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);

        // Unified "Димчастий Аква" (#6BA8A9) 60-30-10 AR HUD palette (matching 3D start screen)
        final int colGlass = Color.argb(182, 16, 21, 26);
        final int colGlassLight = Color.argb(95, 16, 21, 26);
        final int colHairline = Color.argb(58, 255, 255, 255);
        final int colTextMain = 0xFFF4F8FA;
        final int colTextMuted = Color.argb(225, 198, 208, 214);
        final int colAccentLight = 0xFFB8DEDF;
        final int colAccentBg = Color.argb(212, 30, 52, 54);
        final int colCtaBg = Color.argb(248, 107, 168, 169);
        final int colCtaText = 0xFF0E1618;
        final int colCtaBorder = Color.argb(175, 195, 228, 228);

        final float strokeThin = Math.max(1.5f, 1.2f * dp);
        final float strokeMed = Math.max(2f, 1.8f * dp);

        // 1. Compact single-row top bar (44dp)
        float margin = 16f * dp;
        float gap = 10f * dp;
        float topY = 24f * dp;
        float topH = 44f * dp;
        float topCy = topY + topH * 0.5f;

        // Top-left: "У 3D" pill (only if device supports ARCore)
        float tLeft = margin;
        if (arCoreAvailable) {
            float w3d = 68f * dp;
            arCoreDemoRect.set(margin, topY, margin + w3d, topY + topH);
            fill.setColor(colGlass);
            canvas.drawRoundRect(arCoreDemoRect, topH * 0.5f, topH * 0.5f, fill);
            stroke.setColor(colHairline);
            stroke.setStrokeWidth(strokeThin);
            canvas.drawRoundRect(arCoreDemoRect, topH * 0.5f, topH * 0.5f, stroke);
            textPaint.setTextSize(13.5f * dp);
            textPaint.setColor(colTextMain);
            drawCenteredText(canvas, "У 3D", arCoreDemoRect.centerX(), topCy);
            tLeft = arCoreDemoRect.right + gap;
        } else {
            arCoreDemoRect.setEmpty();
        }

        // Top-right: compact circular Exit button (44dp)
        float exR = topH * 0.5f;
        float exCx = w - margin - exR;
        exitButtonRect.set(exCx - exR, topCy - exR, exCx + exR, topCy + exR);
        fill.setColor(colGlass);
        canvas.drawOval(exitButtonRect, fill);
        stroke.setColor(colHairline);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawOval(exitButtonRect, stroke);
        float xr = 6.5f * dp;
        stroke.setColor(colTextMain);
        stroke.setStrokeWidth(2.0f * dp);
        canvas.drawLine(exCx - xr, topCy - xr, exCx + xr, topCy + xr, stroke);
        canvas.drawLine(exCx + xr, topCy - xr, exCx - xr, topCy + xr, stroke);

        // Top-center: sleek single-line title pill
        float tRight = exitButtonRect.left - gap;
        rect.set(tLeft, topY, tRight, topY + topH);
        fill.setColor(colGlass);
        canvas.drawRoundRect(rect, topH * 0.5f, topH * 0.5f, fill);
        stroke.setColor(Color.argb(145, 107, 168, 169));
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(rect, topH * 0.5f, topH * 0.5f, stroke);
        textPaint.setTextSize(16.5f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredText(canvas, "AR МИСЛИВЕЦЬ 2D", rect.centerX(), topCy);

        // 1b. Shared compact Sound toggle (42dp, right under Exit X — exact mirror of 3D!)
        drawSoundToggleButton(canvas, w, dp, 114f * dp, state.soundEnabled);

        // 2. Persona carousel arrows (< >) — 46dp circles aligned with nameplate level
        float ny = h * 0.618f;
        float arrowR = 23f * dp;
        float arrowY = ny;
        float leftAx = margin + arrowR;
        float rightAx = w - margin - arrowR;
        personaPrevRect.set(leftAx - arrowR, arrowY - arrowR, leftAx + arrowR, arrowY + arrowR);
        personaNextRect.set(rightAx - arrowR, arrowY - arrowR, rightAx + arrowR, arrowY + arrowR);

        GameState.Persona[] allPersonas = GameState.Persona.values();
        int curIdx = 0;
        for (int i = 0; i < allPersonas.length; i++) {
            if (allPersonas[i] == state.persona) { curIdx = i; break; }
        }
        if (allPersonas.length > 1) {
            fill.setColor(colGlass);
            stroke.setColor(colHairline);
            stroke.setStrokeWidth(strokeThin);
            canvas.drawOval(personaPrevRect, fill);
            canvas.drawOval(personaPrevRect, stroke);
            canvas.drawOval(personaNextRect, fill);
            canvas.drawOval(personaNextRect, stroke);
            drawChevron(canvas, leftAx, arrowY, 7.0f * dp, -1f, colTextMain, 2.2f * dp);
            drawChevron(canvas, rightAx, arrowY, 7.0f * dp, 1f, colTextMain, 2.2f * dp);
        }

        // 3. Tactical translucent nameplate [ ГОБЛІН-ЦАР  1/3 ] + pill-dot indicator
        float nw = Math.min(260f * dp, w - (margin + arrowR * 2f + 10f * dp) * 2f);
        float nh = 46f * dp;
        float x1 = w * 0.5f - nw * 0.5f;
        float y1 = ny - nh * 0.5f;
        float x2 = w * 0.5f + nw * 0.5f;
        float y2 = ny + nh * 0.5f;

        if (state.bestScore > 0) {
            textPaint.setTextSize(12.5f * dp);
            textPaint.setColor(colAccentLight);
            drawCenteredTextShadow(canvas, "Рекорд: " + state.bestScore, w * 0.5f, y1 - 14f * dp, dp);
        }

        fill.setColor(colGlassLight);
        canvas.drawRect(x1, y1, x2, y2, fill);

        float bl = 10f * dp;
        stroke.setColor(Color.argb(230, 107, 168, 169));
        stroke.setStrokeWidth(strokeMed);
        path.reset();
        path.moveTo(x1 + bl, y1); path.lineTo(x1, y1); path.lineTo(x1, y2); path.lineTo(x1 + bl, y2);
        canvas.drawPath(path, stroke);
        path.reset();
        path.moveTo(x2 - bl, y1); path.lineTo(x2, y1); path.lineTo(x2, y2); path.lineTo(x2 - bl, y2);
        canvas.drawPath(path, stroke);

        textPaint.setTextSize(16.5f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredTextShadow(canvas, state.persona.title.toUpperCase(), w * 0.468f, ny, dp);

        textPaint.setTextSize(12.0f * dp);
        textPaint.setColor(colTextMuted);
        drawCenteredTextShadow(canvas, (curIdx + 1) + "/" + allPersonas.length, x2 - 24f * dp, ny, dp);

        float dotY = y2 + 14f * dp;
        if (allPersonas.length > 1) {
            float dotSpacing = 16f * dp;
            for (int i = 0; i < allPersonas.length; i++) {
                float dcx = w * 0.5f + (i - (allPersonas.length - 1) * 0.5f) * dotSpacing;
                if (i == curIdx) {
                    float pw = 14f * dp, ph = 5f * dp;
                    rect.set(dcx - pw * 0.5f, dotY - ph * 0.5f, dcx + pw * 0.5f, dotY + ph * 0.5f);
                    fill.setColor(Color.argb(245, 107, 168, 169));
                    canvas.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, fill);
                } else {
                    fill.setColor(Color.argb(130, 255, 255, 255));
                    canvas.drawCircle(dcx, dotY, 3f * dp, fill);
                }
            }
        }

        // 4. Difficulty selector pills (48dp anchor height)
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        float dPad = 20f * dp;
        float dGap = 10f * dp;
        float dW = (w - dPad * 2f - dGap * 2f) / 3f;
        float dH = 48f * dp;
        float dTop = dotY + 20f * dp;
        for (int i = 0; i < diffs.length; i++) {
            GameState.Difficulty d = diffs[i];
            float dLeft = dPad + i * (dW + dGap);
            difficultyRects[i].set(dLeft, dTop, dLeft + dW, dTop + dH);
            boolean active = (state.difficulty == d);
            fill.setColor(active ? colAccentBg : colGlass);
            canvas.drawRoundRect(difficultyRects[i], dH * 0.5f, dH * 0.5f, fill);
            stroke.setColor(active ? colAccentLight : colHairline);
            stroke.setStrokeWidth(active ? strokeMed : strokeThin);
            canvas.drawRoundRect(difficultyRects[i], dH * 0.5f, dH * 0.5f, stroke);
            textPaint.setTextSize(14.0f * dp);
            textPaint.setColor(active ? colAccentLight : colTextMuted);
            drawCenteredText(canvas, d.label, difficultyRects[i].centerX(), difficultyRects[i].centerY());
        }

        // 5. Sleek Primary CTA "▶ ГРАТИ" (56dp x 224dp)
        float bw = 224f * dp;
        float bh = 56f * dp;
        float bx = (w - bw) * 0.5f;
        float by = dTop + dH + 22f * dp;
        startButtonRect.set(bx, by, bx + bw, by + bh);

        float pulse = 1f + (float) Math.sin(state.time * 4.5f) * 0.02f;
        canvas.save();
        canvas.translate(w * 0.5f, by + bh * 0.5f);
        canvas.scale(pulse, pulse);
        rect.set(-bw * 0.5f, -bh * 0.5f, bw * 0.5f, bh * 0.5f);
        fill.setColor(colCtaBg);
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, fill);
        stroke.setColor(colCtaBorder);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, stroke);

        float px = -bw * 0.19f;
        float pr = 7.5f * dp;
        path.reset();
        path.moveTo(px - pr * 0.65f, -pr);
        path.lineTo(px + pr, 0f);
        path.lineTo(px - pr * 0.65f, pr);
        path.close();
        fill.setColor(colCtaText);
        canvas.drawPath(path, fill);

        textPaint.setTextSize(20.5f * dp);
        textPaint.setColor(colCtaText);
        drawCenteredText(canvas, "ГРАТИ", bw * 0.07f, 0f);
        canvas.restore();

        // 6. Subtle bottom footer
        textPaint.setTextSize(11.0f * dp);
        textPaint.setColor(Color.argb(195, 235, 240, 245));
        drawCenteredTextShadow(canvas, "2D Режим • Гіроскоп 360° • Без ARCore", w * 0.5f, h - 26f * dp, dp);
    }

    private void drawCenteredText(Canvas canvas, String text, float cx, float cy) {
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint);
    }

    private void drawCenteredTextShadow(Canvas canvas, String text, float cx, float cy, float dp) {
        int savedColor = textPaint.getColor();
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
        textPaint.setColor(Color.argb(170, 0, 0, 0));
        canvas.drawText(text, cx + 0.8f * dp, baseline + 1.2f * dp, textPaint);
        textPaint.setColor(savedColor);
        canvas.drawText(text, cx, baseline, textPaint);
    }

    private void drawChevron(Canvas canvas, float cx, float cy, float r, float dir, int color, float width) {
        stroke.setColor(color);
        stroke.setStrokeWidth(width);
        path.reset();
        if (dir < 0f) {
            path.moveTo(cx + r * 0.42f, cy - r);
            path.lineTo(cx - r * 0.52f, cy);
            path.lineTo(cx + r * 0.42f, cy + r);
        } else {
            path.moveTo(cx - r * 0.42f, cy - r);
            path.lineTo(cx + r * 0.52f, cy);
            path.lineTo(cx - r * 0.42f, cy + r);
        }
        canvas.drawPath(path, stroke);
    }

    public void drawTitleDemoOverlay(Canvas canvas, GameState state, DemoDirector2D demo,
                                     float fovHDeg, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);

        // 1. Subtle tracking reticle around the live 2D demo creature
        float tx = demo.getCreatureScreenX(w) / Math.max(1f, w);
        float ty = demo.getCreatureScreenY(h) / Math.max(1f, h);
        tx = Math.max(0.20f, Math.min(0.80f, tx));
        ty = Math.max(0.24f, Math.min(0.54f, ty));
        smoothDemoAimX += (tx - smoothDemoAimX) * 0.14f;
        smoothDemoAimY += (ty - smoothDemoAimY) * 0.14f;
        float ax = smoothDemoAimX * w;
        float ay = smoothDemoAimY * h;
        float ar = (demo.aimLocked ? 21f : 18f) * dp;

        stroke.setColor(demo.aimLocked ? Color.argb(210, 255, 92, 92) : Color.argb(130, 184, 222, 223));
        stroke.setStrokeWidth(Math.max(1.5f, (demo.aimLocked ? 1.8f : 1.2f) * dp));
        canvas.drawCircle(ax, ay, ar, stroke);
        fill.setColor(demo.aimLocked ? Color.argb(225, 255, 92, 92) : Color.argb(165, 244, 248, 250));
        canvas.drawCircle(ax, ay, 2.2f * dp, fill);

        // 2. Centered compact live-demo status badge: "● ДЕМО • <фаза>"
        float bTop = 78f * dp;
        float bH = 26f * dp;
        float bCy = bTop + bH * 0.5f;
        String label = "ДЕМО • " + demo.phaseLabel;
        textPaint.setTextSize(11.5f * dp);
        float bW = Math.min(w - 40f * dp, textPaint.measureText(label) + 34f * dp);
        rect.set(w * 0.5f - bW * 0.5f, bTop, w * 0.5f + bW * 0.5f, bTop + bH);
        fill.setColor(COL_GLASS);
        canvas.drawRoundRect(rect, bH * 0.5f, bH * 0.5f, fill);
        stroke.setColor(Color.argb(120, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1f, 1.0f * dp));
        canvas.drawRoundRect(rect, bH * 0.5f, bH * 0.5f, stroke);

        float dotAlpha = 0.55f + 0.45f * (float) Math.sin(state.time * 5.2f);
        fill.setColor(Color.argb((int) (dotAlpha * 255), 107, 168, 169));
        canvas.drawCircle(rect.left + 12f * dp, bCy, 3.6f * dp, fill);
        textPaint.setColor(COL_ACCENT_LIGHT);
        drawCenteredText(canvas, label, rect.centerX() + 5f * dp, bCy);

        // 3. Compact 360° Mini-Radar on upper-left (matching 3D demo radar!)
        float r = 30f * dp;
        float cx = 16f * dp + r;
        float cy = 114f * dp + r;
        drawMiniRadarAt(canvas, cx, cy, r, dp, fovHDeg, demo.creatureRelYawDeg,
            Math.min(0.84f, Math.max(0.24f, demo.creatureDistNorm * 0.48f)), state.time);
    }

    private void drawSoundToggleButton(Canvas canvas, int w, float dp, float topY, boolean enabled) {
        float sr = 21f * dp;
        float scx = w - 16f * dp - sr;
        float scy = topY + sr;
        soundButtonRect.set(scx - sr, scy - sr, scx + sr, scy + sr);

        fill.setColor(COL_GLASS);
        canvas.drawOval(soundButtonRect, fill);
        stroke.setColor(enabled ? Color.argb(195, 107, 168, 169) : COL_HAIRLINE);
        stroke.setStrokeWidth(Math.max(1.5f, 1.4f * dp));
        canvas.drawOval(soundButtonRect, stroke);

        // Crisp vector speaker cone
        float ir = 10.5f * dp;
        int iconCol = enabled ? COL_TEXT_MAIN : Color.argb(150, 200, 210, 218);
        float bx0 = scx - ir * 0.56f, bx1 = scx - ir * 0.22f;
        float by0 = scy - ir * 0.26f, by1 = scy + ir * 0.26f;
        float coneX = scx + ir * 0.16f;
        path.reset();
        path.moveTo(bx0, by0);
        path.lineTo(bx1, by0);
        path.lineTo(coneX, scy - ir * 0.56f);
        path.lineTo(coneX, scy + ir * 0.56f);
        path.lineTo(bx1, by1);
        path.lineTo(bx0, by1);
        path.close();
        fill.setColor(iconCol);
        canvas.drawPath(path, fill);

        stroke.setStrokeWidth(Math.max(1.8f, 1.8f * dp));
        if (enabled) {
            stroke.setColor(iconCol);
            float w1 = ir * 0.42f;
            rect.set(coneX - w1 * 0.5f, scy - w1 * 0.9f, coneX + w1 * 1.15f, scy + w1 * 0.9f);
            canvas.drawArc(rect, -48f, 96f, false, stroke);
            float w2 = ir * 0.68f;
            rect.set(coneX - w2 * 0.4f, scy - w2 * 0.9f, coneX + w2 * 1.05f, scy + w2 * 0.9f);
            canvas.drawArc(rect, -50f, 100f, false, stroke);
        } else {
            stroke.setColor(0xFFEF5350);
            float d = ir * 0.68f;
            canvas.drawLine(scx - d * 0.72f, scy + d * 0.72f, scx + d * 0.82f, scy - d * 0.82f, stroke);
        }

        textPaint.setTextSize(10.0f * dp);
        textPaint.setColor(COL_TEXT_MUTED);
        drawCenteredTextShadow(canvas, "Звук", scx, scy + sr + 10f * dp, dp);
    }

    private void drawMiniRadarAt(Canvas canvas, float cx, float cy, float r, float dp,
                                 float fovHDeg, float relYawDeg, float distNorm, float animTime) {
        fill.setColor(Color.argb(165, 16, 21, 26));
        canvas.drawCircle(cx, cy, r, fill);
        stroke.setColor(Color.argb(180, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1.5f, 1.3f * dp));
        canvas.drawCircle(cx, cy, r, stroke);

        stroke.setColor(Color.argb(55, 255, 255, 255));
        stroke.setStrokeWidth(Math.max(1f, 0.8f * dp));
        canvas.drawCircle(cx, cy, r * 0.52f, stroke);

        path.reset();
        path.moveTo(cx, cy);
        float coneAng = (float) Math.toRadians(fovHDeg * 0.5f);
        path.lineTo(cx - (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.lineTo(cx + (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.close();
        fill.setColor(Color.argb(65, 107, 168, 169));
        canvas.drawPath(path, fill);

        fill.setColor(COL_TEXT_MAIN);
        canvas.drawCircle(cx, cy, r * 0.10f, fill);

        float relYawRad = (float) Math.toRadians(relYawDeg);
        float gx = cx + (float) Math.sin(relYawRad) * r * distNorm;
        float gy = cy - (float) Math.cos(relYawRad) * r * distNorm;
        float pulse = 1f + (float) Math.sin(animTime * 8f) * 0.20f;
        fill.setColor(0xFFEF5350);
        canvas.drawCircle(gx, gy, r * 0.16f * pulse, fill);
        stroke.setColor(Color.argb(230, 255, 234, 150));
        stroke.setStrokeWidth(Math.max(1.2f, 1.1f * dp));
        canvas.drawCircle(gx, gy, r * 0.16f * pulse, stroke);
    }

    public void drawHud(Canvas canvas, GameState state, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);
        final float strokeThin = Math.max(1.5f, 1.2f * dp);
        final float margin = 14f * dp;
        final float gap = 8f * dp;
        final float topY = 24f * dp;
        final float barH = 48f * dp;
        final float topCy = topY + barH * 0.5f;

        // Top-right compact utility circles: Menu X (44dp) & Recenter (44dp)
        float utilR = 22f * dp;
        float menuCx = w - margin - utilR;
        menuButtonRect.set(menuCx - utilR, topCy - utilR, menuCx + utilR, topCy + utilR);
        float recCx = menuButtonRect.left - gap - utilR;
        recenterButtonRect.set(recCx - utilR, topCy - utilR, recCx + utilR, topCy + utilR);

        // Score pill (top-left)
        float scoreW = 86f * dp;
        rect.set(margin, topY, margin + scoreW, topY + barH);
        fill.setColor(COL_GLASS);
        canvas.drawRoundRect(rect, 18f * dp, 18f * dp, fill);
        stroke.setColor(Color.argb(145, 107, 168, 169));
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(rect, 18f * dp, 18f * dp, stroke);

        textPaint.setTextSize(9.5f * dp);
        textPaint.setColor(COL_ACCENT_LIGHT);
        drawCenteredText(canvas, "РАХУНОК", rect.centerX(), rect.top + 13f * dp);
        textPaint.setTextSize(17.5f * dp);
        textPaint.setColor(COL_TEXT_MAIN);
        drawCenteredText(canvas, String.valueOf(state.score), rect.centerX(), rect.top + 32f * dp);

        if (state.combo >= 2) {
            textPaint.setTextSize(12.5f * dp);
            textPaint.setColor(0xFFFFD54F);
            drawCenteredTextShadow(canvas, "КОМБО x" + Math.min(5, state.combo), rect.centerX(), rect.bottom + 14f * dp, dp);
        }

        // Wave & HP pill (top-center)
        float hpLeft = rect.right + gap;
        float hpRight = recenterButtonRect.left - gap;
        rect.set(hpLeft, topY, hpRight, topY + barH);
        fill.setColor(COL_GLASS);
        canvas.drawRoundRect(rect, 18f * dp, 18f * dp, fill);
        stroke.setColor(COL_HAIRLINE);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(rect, 18f * dp, 18f * dp, stroke);

        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(COL_TEXT_MAIN);
        drawCenteredText(canvas, "ХВИЛЯ " + state.wave, rect.centerX(), rect.top + 15f * dp);

        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(COL_TEXT_MUTED);
        drawCenteredTextShadow(canvas, state.difficulty.label, rect.centerX(), rect.bottom + 12f * dp, dp);

        float barL = hpLeft + 10f * dp;
        float barR = hpRight - 10f * dp;
        float barT = rect.top + 27f * dp;
        float barB = rect.top + 37f * dp;
        float hpRatio = state.goblinMaxHp > 0 ? Math.max(0f, (float) state.goblinHp / state.goblinMaxHp) : 0f;

        RectF barBg = new RectF(barL, barT, barR, barB);
        fill.setColor(Color.argb(180, 42, 48, 56));
        canvas.drawRoundRect(barBg, 6f * dp, 6f * dp, fill);
        if (hpRatio > 0f) {
            int hpCol = hpRatio > 0.5f ? 0xFF6BA8A9 : (hpRatio > 0.25f ? 0xFFF5A623 : 0xFFEF5350);
            fill.setColor(hpCol);
            canvas.drawRoundRect(new RectF(barL, barT, barL + (barR - barL) * hpRatio, barB), 6f * dp, 6f * dp, fill);
        }

        // Draw Recenter button
        fill.setColor(COL_GLASS);
        stroke.setColor(COL_HAIRLINE);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawOval(recenterButtonRect, fill);
        canvas.drawOval(recenterButtonRect, stroke);
        stroke.setColor(COL_ACCENT_LIGHT);
        stroke.setStrokeWidth(Math.max(1.5f, 1.5f * dp));
        canvas.drawCircle(recCx, topCy, 7.0f * dp, stroke);
        fill.setColor(COL_TEXT_MAIN);
        canvas.drawCircle(recCx, topCy, 2.2f * dp, fill);

        // Draw Back-to-Menu X button
        fill.setColor(COL_GLASS);
        stroke.setColor(COL_HAIRLINE);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawOval(menuButtonRect, fill);
        canvas.drawOval(menuButtonRect, stroke);
        float xr = 6.5f * dp;
        stroke.setColor(COL_TEXT_MAIN);
        stroke.setStrokeWidth(2.0f * dp);
        canvas.drawLine(menuCx - xr, topCy - xr, menuCx + xr, topCy + xr, stroke);
        canvas.drawLine(menuCx + xr, topCy - xr, menuCx - xr, topCy + xr, stroke);

        // Unified compact Sound button right below Menu X (exact mirror of 3D!)
        drawSoundToggleButton(canvas, w, dp, topY + barH + 16f * dp, state.soundEnabled);
    }

    public void drawMiniRadar(Canvas canvas, GameState state, float fovHDeg, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);
        float r = 32f * dp;
        float cx = 16f * dp + r;
        float cy = 96f * dp + r;
        float relYaw = GameState.normalizeAngle(state.goblinYaw - state.playerYaw);
        float distNorm = Math.min(0.84f, Math.max(0.28f, state.goblinDistance * 0.52f));
        drawMiniRadarAt(canvas, cx, cy, r, dp, fovHDeg, relYaw, distNorm, state.time);
    }

    public void drawOffscreenArrow(Canvas canvas, GameState state, int w, int h) {
        float dYaw = GameState.normalizeAngle(state.goblinYaw - state.playerYaw);
        float absYaw = Math.abs(dYaw);
        boolean right = dYaw > 0f;

        float ay = h * 0.45f;
        float ax = right ? w * 0.88f : w * 0.12f;
        float pulse = (float) Math.sin(state.time * 10f) * w * 0.014f;
        ax += right ? pulse : -pulse;

        fill.setColor(Color.argb(235, 107, 168, 169));
        stroke.setColor(COL_TEXT_MAIN);
        stroke.setStrokeWidth(3.5f);

        float sz = w * 0.062f;
        path.reset();
        if (right) {
            path.moveTo(ax + sz, ay);
            path.lineTo(ax - sz * 0.6f, ay - sz * 0.72f);
            path.lineTo(ax - sz * 0.25f, ay);
            path.lineTo(ax - sz * 0.6f, ay + sz * 0.72f);
        } else {
            path.moveTo(ax - sz, ay);
            path.lineTo(ax + sz * 0.6f, ay - sz * 0.72f);
            path.lineTo(ax + sz * 0.25f, ay);
            path.lineTo(ax + sz * 0.6f, ay + sz * 0.72f);
        }
        path.close();
        canvas.drawPath(path, fill);
        canvas.drawPath(path, stroke);

        textPaint.setTextSize(w * 0.034f);
        textPaint.setColor(COL_TEXT_MAIN);
        canvas.drawText(Math.round(absYaw) + "°", ax, ay + sz * 1.15f, textPaint);
    }

    public void drawWeaponBar(Canvas canvas, GameState state, WeaponRenderer weaponRenderer, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);
        GameState.Weapon[] weapons = GameState.Weapon.values();
        float pad = 12f * dp;
        float gap = 8f * dp;
        float barBottom = h - 18f * dp;
        float btnH = 74f * dp;
        float btnW = (w - pad * 2f - gap * 3f) / 4f;
        float barTop = barBottom - btnH;

        for (int i = 0; i < weapons.length; i++) {
            GameState.Weapon wp = weapons[i];
            float left = pad + i * (btnW + gap);
            weaponRects[i].set(left, barTop, left + btnW, barBottom);
            boolean selected = (state.selectedWeapon == wp);

            fill.setColor(selected ? COL_ACCENT_BG : COL_GLASS);
            canvas.drawRoundRect(weaponRects[i], 18f * dp, 18f * dp, fill);

            stroke.setColor(selected ? COL_ACCENT_LIGHT : COL_HAIRLINE);
            stroke.setStrokeWidth(selected ? Math.max(2f, 1.8f * dp) : Math.max(1.5f, 1.2f * dp));
            canvas.drawRoundRect(weaponRects[i], 18f * dp, 18f * dp, stroke);

            weaponRenderer.drawWeaponIcon(canvas, wp, weaponRects[i].centerX(), barTop + btnH * 0.40f, btnW * 0.25f);

            if (selected && state.weaponCooldown > 0f && state.weaponCooldownMax > 0f) {
                float cdFrac = Math.min(1f, state.weaponCooldown / state.weaponCooldownMax);
                fill.setColor(Color.argb(125, 0, 0, 0));
                rect.set(left, barTop + btnH * (1f - cdFrac), left + btnW, barBottom);
                canvas.drawRoundRect(rect, 16f * dp, 16f * dp, fill);
            }

            textPaint.setTextSize(11.5f * dp);
            textPaint.setColor(selected ? COL_ACCENT_LIGHT : COL_TEXT_MUTED);
            drawCenteredText(canvas, wp.label, weaponRects[i].centerX(), barBottom - btnH * 0.19f);
        }
    }

    public void drawWaveClearOverlay(Canvas canvas, GameState state, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);
        rect.set(w * 0.1f, h * 0.26f, w * 0.9f, h * 0.44f);
        fill.setColor(Color.argb(215, 16, 21, 26));
        canvas.drawRoundRect(rect, 26f * dp, 26f * dp, fill);
        stroke.setColor(Color.argb(220, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(2f, 1.8f * dp));
        canvas.drawRoundRect(rect, 26f * dp, 26f * dp, stroke);

        textPaint.setTextSize(24f * dp);
        textPaint.setColor(COL_TEXT_MAIN);
        drawCenteredText(canvas, "ХВИЛЯ " + state.wave + " ПРОЙДЕНА!", w * 0.5f, h * 0.325f);

        textPaint.setTextSize(15.5f * dp);
        textPaint.setColor(COL_ACCENT_LIGHT);
        drawCenteredText(canvas, "Бонус +" + Math.round(state.wave * 100 * state.difficulty.scoreMult), w * 0.5f, h * 0.388f);

        float bw = 204f * dp;
        float bh = 52f * dp;
        nextWaveButtonRect.set((w - bw) * 0.5f, h * 0.48f, (w + bw) * 0.5f, h * 0.48f + bh);
        fill.setColor(COL_CTA_BG);
        canvas.drawRoundRect(nextWaveButtonRect, bh * 0.5f, bh * 0.5f, fill);
        stroke.setColor(COL_CTA_BORDER);
        stroke.setStrokeWidth(Math.max(1.5f, 1.2f * dp));
        canvas.drawRoundRect(nextWaveButtonRect, bh * 0.5f, bh * 0.5f, stroke);
        textPaint.setTextSize(18f * dp);
        textPaint.setColor(COL_CTA_TEXT);
        drawCenteredText(canvas, "ДАЛІ ▶", w * 0.5f, nextWaveButtonRect.centerY());
    }
}
