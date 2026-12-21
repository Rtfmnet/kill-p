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
        // ARCore 3D switch button (top-left on 2D title screen, ONLY if device supports ARCore!)
        float exH = h * 0.048f;
        float exTop = h * 0.036f;
        if (arCoreAvailable) {
            float arW = w * 0.36f;
            arCoreDemoRect.set(w * 0.04f, exTop, w * 0.04f + arW, exTop + exH);
            fill.setColor(Color.argb(195, 18, 36, 56));
            canvas.drawRoundRect(arCoreDemoRect, exH * 0.5f, exH * 0.5f, fill);
            stroke.setColor(0xFF00E5FF);
            stroke.setStrokeWidth(3.5f);
            canvas.drawRoundRect(arCoreDemoRect, exH * 0.5f, exH * 0.5f, stroke);
            textPaint.setTextSize(w * 0.033f);
            textPaint.setColor(0xFF80DEEA);
            canvas.drawText("⚡ 3D ARCore", arCoreDemoRect.centerX(), arCoreDemoRect.centerY() + w * 0.012f, textPaint);
        } else {
            arCoreDemoRect.setEmpty();
        }

        // Exit pill button (top-right on title screen)
        float exW = w * 0.24f;
        exitButtonRect.set(w - w * 0.04f - exW, exTop, w - w * 0.04f, exTop + exH);
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawRoundRect(exitButtonRect, exH * 0.5f, exH * 0.5f, fill);
        stroke.setColor(Color.argb(190, 255, 110, 110));
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(exitButtonRect, exH * 0.5f, exH * 0.5f, stroke);
        textPaint.setTextSize(w * 0.035f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("✕ Вихід", exitButtonRect.centerX(), exitButtonRect.centerY() + w * 0.012f, textPaint);

        // Subtle vignette pill behind title
        float titleY = h * 0.16f;
        rect.set(w * 0.08f, titleY - h * 0.055f, w * 0.92f, titleY + h * 0.055f);
        fill.setColor(Color.argb(185, 38, 18, 68));
        canvas.drawRoundRect(rect, h * 0.035f, h * 0.035f, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(5f);
        canvas.drawRoundRect(rect, h * 0.035f, h * 0.035f, stroke);

        textPaint.setTextSize(w * 0.080f);
        textPaint.setColor(state.persona.accentColor);
        canvas.drawText(state.persona.title.toUpperCase(), w * 0.5f, titleY + w * 0.008f, textPaint);

        textPaint.setTextSize(w * 0.032f);
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText(state.persona.subtitle, w * 0.5f, titleY + w * 0.052f, textPaint);

        // Persona carousel selector (<  1/N  >) around live preview
        float arrowSz = w * 0.115f;
        float arrowY = h * 0.42f;
        personaPrevRect.set(w * 0.035f, arrowY - arrowSz * 0.5f, w * 0.035f + arrowSz, arrowY + arrowSz * 0.5f);
        personaNextRect.set(w - w * 0.035f - arrowSz, arrowY - arrowSz * 0.5f, w - w * 0.035f, arrowY + arrowSz * 0.5f);

        GameState.Persona[] allPersonas = GameState.Persona.values();
        if (allPersonas.length > 1) {
            fill.setColor(Color.argb(175, 28, 16, 48));
            stroke.setColor(state.persona.accentColor);
            stroke.setStrokeWidth(3.5f);
            canvas.drawOval(personaPrevRect, fill);
            canvas.drawOval(personaPrevRect, stroke);
            canvas.drawOval(personaNextRect, fill);
            canvas.drawOval(personaNextRect, stroke);

            textPaint.setTextSize(arrowSz * 0.55f);
            textPaint.setColor(Color.WHITE);
            canvas.drawText("‹", personaPrevRect.centerX(), personaPrevRect.centerY() + arrowSz * 0.18f, textPaint);
            canvas.drawText("›", personaNextRect.centerX(), personaNextRect.centerY() + arrowSz * 0.18f, textPaint);

            float dotSpacing = w * 0.038f;
            float dotsStartX = w * 0.5f - (allPersonas.length - 1) * dotSpacing * 0.5f;
            float dotsY = h * 0.595f;
            for (int i = 0; i < allPersonas.length; i++) {
                boolean cur = (allPersonas[i] == state.persona);
                fill.setColor(cur ? state.persona.accentColor : Color.argb(110, 255, 255, 255));
                canvas.drawCircle(dotsStartX + i * dotSpacing, dotsY, cur ? w * 0.013f : w * 0.008f, fill);
            }
        }

        // Difficulty selector pills right above START button
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        float dPad = w * 0.06f;
        float dGap = w * 0.024f;
        float dW = (w - dPad * 2f - dGap * 2f) / 3f;
        float dH = h * 0.056f;
        float dTop = h * 0.635f;
        for (int i = 0; i < diffs.length; i++) {
            GameState.Difficulty d = diffs[i];
            float dLeft = dPad + i * (dW + dGap);
            difficultyRects[i].set(dLeft, dTop, dLeft + dW, dTop + dH);
            boolean active = (state.difficulty == d);
            fill.setColor(active ? Color.argb(230, 56, 32, 92) : Color.argb(150, 24, 14, 42));
            canvas.drawRoundRect(difficultyRects[i], dH * 0.5f, dH * 0.5f, fill);
            stroke.setColor(active ? d.accentColor : Color.argb(115, 255, 255, 255));
            stroke.setStrokeWidth(active ? 5f : 2.5f);
            canvas.drawRoundRect(difficultyRects[i], dH * 0.5f, dH * 0.5f, stroke);
            textPaint.setTextSize(w * 0.036f);
            textPaint.setColor(active ? d.accentColor : Color.argb(220, 240, 240, 240));
            canvas.drawText(d.label, difficultyRects[i].centerX(), difficultyRects[i].centerY() + w * 0.013f, textPaint);
        }

        // Big juicy START button
        float bw = w * 0.66f;
        float bh = h * 0.095f;
        float bx = (w - bw) * 0.5f;
        float by = h * 0.72f;
        startButtonRect.set(bx, by, bx + bw, by + bh);

        float pulse = 1f + (float) Math.sin(state.time * 5.0f) * 0.035f;
        canvas.save();
        canvas.translate(w * 0.5f, by + bh * 0.5f);
        canvas.scale(pulse, pulse);
        rect.set(-bw * 0.5f, -bh * 0.5f, bw * 0.5f, bh * 0.5f);
        fill.setColor(0xFF43D147);
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, fill);
        stroke.setColor(0xFFFFFFFF);
        stroke.setStrokeWidth(6f);
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, stroke);

        textPaint.setTextSize(w * 0.075f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("▶  ГРАТИ", 0f, w * 0.025f, textPaint);
        canvas.restore();

        // Hint pill
        textPaint.setTextSize(w * 0.034f);
        textPaint.setColor(Color.argb(235, 255, 255, 255));
        canvas.drawText("Крутіть телефоном 360° та закидайте царя!", w * 0.5f, by + bh + h * 0.045f, textPaint);

        if (state.bestScore > 0) {
            textPaint.setColor(0xFFFFD426);
            canvas.drawText("Рекорд: " + state.bestScore, w * 0.5f, dTop - h * 0.020f, textPaint);
        }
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
