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

        float r = w * (locked ? 0.055f : 0.044f);
        stroke.setColor(locked ? 0xFFFFEA00 : Color.argb(180, 255, 255, 255));
        stroke.setStrokeWidth(locked ? 6f : 3.5f);
        canvas.drawCircle(cx, cy, r, stroke);
        canvas.drawLine(cx - r * 1.35f, cy, cx - r * 0.6f, cy, stroke);
        canvas.drawLine(cx + r * 0.6f, cy, cx + r * 1.35f, cy, stroke);
        canvas.drawLine(cx, cy - r * 1.35f, cx, cy - r * 0.6f, stroke);
        canvas.drawLine(cx, cy + r * 0.6f, cx, cy + r * 1.35f, stroke);
        fill.setColor(locked ? 0xFFFFEA00 : Color.argb(200, 255, 255, 255));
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

        // 2. Persona carousel arrows (< >) — 46dp circles
        float arrowR = 23f * dp;
        float arrowY = h * 0.445f;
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
        float ny = h * 0.618f;
        float nw = 248f * dp;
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

        textPaint.setTextSize(18.0f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredTextShadow(canvas, state.persona.title.toUpperCase(), w * 0.470f, ny, dp);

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

    public void drawHud(Canvas canvas, GameState state, int w, int h) {
        float topPad = h * 0.038f;

        // Score pill (top-left)
        rect.set(w * 0.03f, topPad, w * 0.28f, topPad + h * 0.064f);
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawRoundRect(rect, 28f, 28f, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(rect, 28f, 28f, stroke);

        textPaint.setTextSize(w * 0.026f);
        textPaint.setColor(0xFFFFD426);
        canvas.drawText("РАХУНОК", rect.centerX(), rect.top + h * 0.022f, textPaint);
        textPaint.setTextSize(w * 0.046f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(String.valueOf(state.score), rect.centerX(), rect.top + h * 0.052f, textPaint);

        // Combo badge
        if (state.combo >= 2) {
            textPaint.setTextSize(w * 0.040f);
            textPaint.setColor(0xFFFFEA00);
            canvas.drawText("КОМБО x" + Math.min(5, state.combo), rect.centerX(), rect.bottom + w * 0.052f, textPaint);
        }

        // Wave & HP bar (top-center)
        float hpLeft = w * 0.295f;
        float hpRight = w * 0.665f;
        rect.set(hpLeft, topPad, hpRight, topPad + h * 0.064f);
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawRoundRect(rect, 28f, 28f, fill);
        stroke.setColor(Color.argb(160, 255, 255, 255));
        stroke.setStrokeWidth(2.5f);
        canvas.drawRoundRect(rect, 28f, 28f, stroke);

        textPaint.setTextSize(w * 0.031f);
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText("ХВИЛЯ " + state.wave, rect.centerX(), rect.top + h * 0.024f, textPaint);

        // Subtle difficulty badge below wave/HP pill
        textPaint.setTextSize(w * 0.027f);
        textPaint.setColor(state.difficulty.accentColor);
        canvas.drawText(state.difficulty.label, rect.centerX(), rect.bottom + w * 0.038f, textPaint);

        float barL = hpLeft + w * 0.024f;
        float barR = hpRight - w * 0.024f;
        float barT = rect.top + h * 0.034f;
        float barB = rect.top + h * 0.052f;
        float hpRatio = state.goblinMaxHp > 0 ? Math.max(0f, (float) state.goblinHp / state.goblinMaxHp) : 0f;

        RectF barBg = new RectF(barL, barT, barR, barB);
        fill.setColor(0xFF3A244E);
        canvas.drawRoundRect(barBg, 14f, 14f, fill);

        if (hpRatio > 0f) {
            int hpCol = hpRatio > 0.5f ? 0xFF66EE57 : (hpRatio > 0.25f ? 0xFFFFCA28 : 0xFFFF5252);
            fill.setColor(hpCol);
            RectF barFg = new RectF(barL, barT, barL + (barR - barL) * hpRatio, barB);
            canvas.drawRoundRect(barFg, 14f, 14f, fill);
        }

        // Top-right mini utility buttons: Recenter, Sound, Menu/Exit
        float btnSize = w * 0.088f;
        float btnGap = w * 0.014f;
        float rightEdge = w - w * 0.028f;
        float btnY = topPad + (h * 0.064f - btnSize) * 0.5f;

        menuButtonRect.set(rightEdge - btnSize, btnY, rightEdge, btnY + btnSize);
        soundButtonRect.set(menuButtonRect.left - btnGap - btnSize, btnY, menuButtonRect.left - btnGap, btnY + btnSize);
        recenterButtonRect.set(soundButtonRect.left - btnGap - btnSize, btnY, soundButtonRect.left - btnGap, btnY + btnSize);

        // Recenter button
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawOval(recenterButtonRect, fill);
        stroke.setColor(0xFF00E5FF);
        stroke.setStrokeWidth(3f);
        canvas.drawOval(recenterButtonRect, stroke);
        textPaint.setTextSize(btnSize * 0.50f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("◎", recenterButtonRect.centerX(), recenterButtonRect.centerY() + btnSize * 0.17f, textPaint);

        // Sound button
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawOval(soundButtonRect, fill);
        stroke.setColor(state.soundEnabled ? 0xFF66EE57 : 0xFFEF5350);
        stroke.setStrokeWidth(3f);
        canvas.drawOval(soundButtonRect, stroke);
        textPaint.setTextSize(btnSize * 0.40f);
        canvas.drawText(state.soundEnabled ? "ЗВ" : "×", soundButtonRect.centerX(), soundButtonRect.centerY() + btnSize * 0.14f, textPaint);

        // Back-to-Menu button
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawOval(menuButtonRect, fill);
        stroke.setColor(0xFFFF8A65);
        stroke.setStrokeWidth(3f);
        canvas.drawOval(menuButtonRect, stroke);
        textPaint.setTextSize(btnSize * 0.48f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("✕", menuButtonRect.centerX(), menuButtonRect.centerY() + btnSize * 0.17f, textPaint);
    }

    public void drawMiniRadar(Canvas canvas, GameState state, float fovHDeg, int w, int h) {
        float r = w * 0.088f;
        float cx = w * 0.035f + r;
        float cy = h * 0.175f;

        fill.setColor(Color.argb(145, 20, 12, 36));
        canvas.drawCircle(cx, cy, r, fill);
        stroke.setColor(Color.argb(190, 140, 255, 110));
        stroke.setStrokeWidth(3f);
        canvas.drawCircle(cx, cy, r, stroke);

        // Player FOV cone pointing straight up
        path.reset();
        path.moveTo(cx, cy);
        float coneAng = (float) Math.toRadians(fovHDeg * 0.5f);
        path.lineTo(cx - (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.lineTo(cx + (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.close();
        fill.setColor(Color.argb(55, 255, 234, 0));
        canvas.drawPath(path, fill);

        // Center player dot
        fill.setColor(Color.WHITE);
        canvas.drawCircle(cx, cy, r * 0.11f, fill);

        // Goblin King dot relative to player facing direction
        float relYawRad = (float) Math.toRadians(GameState.normalizeAngle(state.goblinYaw - state.playerYaw));
        float distNorm = Math.min(0.82f, Math.max(0.35f, state.goblinDistance * 0.62f));
        float gx = cx + (float) Math.sin(relYawRad) * r * distNorm;
        float gy = cy - (float) Math.cos(relYawRad) * r * distNorm;
        float pulse = 1f + (float) Math.sin(state.time * 8f) * 0.25f;
        fill.setColor(0xFF7CD847);
        canvas.drawCircle(gx, gy, r * 0.18f * pulse, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(2.5f);
        canvas.drawCircle(gx, gy, r * 0.18f * pulse, stroke);
    }

    public void drawOffscreenArrow(Canvas canvas, GameState state, int w, int h) {
        float dYaw = GameState.normalizeAngle(state.goblinYaw - state.playerYaw);
        float absYaw = Math.abs(dYaw);
        boolean right = dYaw > 0f;

        float ay = h * 0.45f;
        float ax = right ? w * 0.88f : w * 0.12f;
        float pulse = (float) Math.sin(state.time * 10f) * w * 0.015f;
        ax += right ? pulse : -pulse;

        fill.setColor(Color.argb(225, 255, 212, 38));
        stroke.setColor(0xFF3C096C);
        stroke.setStrokeWidth(5f);

        float sz = w * 0.068f;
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

        textPaint.setTextSize(w * 0.036f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(Math.round(absYaw) + "°", ax, ay + sz * 1.15f, textPaint);
    }

    public void drawWeaponBar(Canvas canvas, GameState state, WeaponRenderer weaponRenderer, int w, int h) {
        GameState.Weapon[] weapons = GameState.Weapon.values();
        float pad = w * 0.025f;
        float gap = w * 0.02f;
        float barBottom = h - h * 0.03f;
        float btnH = h * 0.115f;
        float btnW = (w - pad * 2f - gap * 3f) / 4f;
        float barTop = barBottom - btnH;

        for (int i = 0; i < weapons.length; i++) {
            GameState.Weapon wp = weapons[i];
            float left = pad + i * (btnW + gap);
            weaponRects[i].set(left, barTop, left + btnW, barBottom);
            boolean selected = (state.selectedWeapon == wp);

            fill.setColor(selected ? Color.argb(230, 56, 32, 92) : Color.argb(175, 24, 14, 42));
            canvas.drawRoundRect(weaponRects[i], 28f, 28f, fill);

            stroke.setColor(selected ? wp.accentColor : Color.argb(120, 255, 255, 255));
            stroke.setStrokeWidth(selected ? 6f : 2.5f);
            canvas.drawRoundRect(weaponRects[i], 28f, 28f, stroke);

            // Weapon vector icon
            weaponRenderer.drawWeaponIcon(canvas, wp, weaponRects[i].centerX(), barTop + btnH * 0.42f, btnW * 0.28f);

            // Cooldown wipe overlay on active weapon
            if (selected && state.weaponCooldown > 0f && state.weaponCooldownMax > 0f) {
                float cdFrac = Math.min(1f, state.weaponCooldown / state.weaponCooldownMax);
                fill.setColor(Color.argb(125, 0, 0, 0));
                rect.set(left, barTop + btnH * (1f - cdFrac), left + btnW, barBottom);
                canvas.drawRoundRect(rect, 22f, 22f, fill);
            }

            textPaint.setTextSize(w * 0.031f);
            textPaint.setColor(selected ? 0xFFFFFFFF : Color.argb(210, 240, 240, 240));
            canvas.drawText(wp.label, weaponRects[i].centerX(), barBottom - btnH * 0.14f, textPaint);
        }
    }

    public void drawWaveClearOverlay(Canvas canvas, GameState state, int w, int h) {
        rect.set(w * 0.1f, h * 0.25f, w * 0.9f, h * 0.44f);
        fill.setColor(Color.argb(220, 45, 20, 82));
        canvas.drawRoundRect(rect, 40f, 40f, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(6f);
        canvas.drawRoundRect(rect, 40f, 40f, stroke);

        textPaint.setTextSize(w * 0.072f);
        textPaint.setColor(0xFFFFD426);
        canvas.drawText("ХВИЛЯ " + state.wave + " ПРОЙДЕНА!", w * 0.5f, h * 0.33f, textPaint);

        textPaint.setTextSize(w * 0.044f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("Бонус +" + Math.round(state.wave * 100 * state.difficulty.scoreMult), w * 0.5f, h * 0.39f, textPaint);

        float bw = w * 0.62f;
        float bh = h * 0.075f;
        nextWaveButtonRect.set((w - bw) * 0.5f, h * 0.48f, (w + bw) * 0.5f, h * 0.48f + bh);
        fill.setColor(0xFF43D147);
        canvas.drawRoundRect(nextWaveButtonRect, bh * 0.5f, bh * 0.5f, fill);
        stroke.setColor(Color.WHITE);
        stroke.setStrokeWidth(4f);
        canvas.drawRoundRect(nextWaveButtonRect, bh * 0.5f, bh * 0.5f, stroke);
        textPaint.setTextSize(w * 0.052f);
        canvas.drawText("ДАЛІ ▶", w * 0.5f, nextWaveButtonRect.centerY() + w * 0.018f, textPaint);
    }
}
