package com.goblinking.ar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Smart Persona #1: "Тінь Кімнати" (Room Wraith / Phantom).
 * Presence technique: Live room brightness & color-temperature matching,
 * multi-layered volumetric smoke gradients (zero cartoon outlines), camera-locked
 * glowing eyes, close-range lens swoop, and fullscreen cold mist vignette.
 */
public class PhantomRenderer implements PersonaRenderer {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public PhantomRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override
    public void draw(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                     float cx, float cy, float size) {
        if (size <= 4f) return;

        float t = state.time;
        float darkness = 1.0f - room.ambientLight;
        boolean isHurt = state.hurtExprTimer > 0f;
        boolean isDefeated = state.phase == GameState.Phase.WAVE_CLEAR;
        float lunge = state.lungeTimer > 0f ? (float) Math.sin(Math.min(1f, state.lungeTimer) * Math.PI) : 0f;

        float driftX = (float) Math.sin(t * 1.9f) * size * 0.08f;
        float driftY = (float) Math.sin(t * 2.7f) * size * 0.09f;
        float scaleBoost = 1.0f + lunge * 0.45f;
        float fade = isDefeated ? Math.max(0f, 1f - state.goblinDefeatFall * 0.8f) : 1f;
        if (fade <= 0.02f) return;

        float baseAlpha = (0.58f + darkness * 0.34f) * fade;
        if (isHurt) {
            baseAlpha *= (0.55f + 0.45f * (float) Math.abs(Math.sin(t * 55f)));
        }

        int smokeR = Math.max(0, Math.min(255, (int) (135 + room.warmth * 35)));
        int smokeG = Math.max(0, Math.min(255, (int) (185 + room.warmth * 12)));
        int smokeB = Math.max(0, Math.min(255, (int) (215 - room.warmth * 28)));

        canvas.save();
        canvas.translate(cx + driftX + state.goblinKnockX, cy + driftY + state.goblinKnockY - lunge * size * 0.12f);
        canvas.scale(scaleBoost, scaleBoost);
        canvas.rotate((float) Math.sin(t * 1.4f) * 4.5f + (isHurt ? (float) Math.sin(t * 45f) * 10f : 0f));

        // 1. Wide atmospheric cold aura blending into the real room
        float auraR = size * 1.45f;
        int auraCenter = Color.argb((int) (baseAlpha * (70 + darkness * 60)), 14, 24, 38);
        int auraMid = Color.argb((int) (baseAlpha * 42), smokeR / 3, smokeG / 2, smokeB / 2);
        fill.setShader(new RadialGradient(0f, 0f, auraR,
            new int[] { auraCenter, auraMid, Color.TRANSPARENT },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawCircle(0f, 0f, auraR, fill);
        fill.setShader(null);

        // 2. Trailing wispy ectoplasm smoke ribbons below cloak
        drawSpectralTendrils(canvas, size, t, baseAlpha, smokeR, smokeG, smokeB);

        // 3. Layered translucent hooded shroud (volumetric gradient, no harsh outlines)
        drawShroud(canvas, size, t, baseAlpha, darkness, smokeR, smokeG, smokeB);

        // 4. Gaunt reaching spectral hands when lunging or close
        float reachFactor = Math.max(lunge, Math.max(0f, (0.95f - state.goblinDistance) * 2.2f));
        if (reachFactor > 0.08f) {
            drawReachingHands(canvas, size, t, baseAlpha * Math.min(1f, reachFactor), smokeR, smokeG, smokeB);
        }

        // 5. Hollow shadowed hood interior & piercing glowing eyes locked onto the camera
        drawHollowFace(canvas, size, t, baseAlpha, darkness, isHurt, lunge);

        // 6. Subtle floating cold wisps orbiting the wraith
        for (int i = 0; i < 6; i++) {
            float a = t * (0.9f + (i % 3) * 0.35f) + i * 1.05f;
            float rx = (float) Math.cos(a) * size * (0.62f + (i % 2) * 0.25f);
            float ry = (float) Math.sin(a * 1.3f) * size * 0.72f - size * 0.1f;
            float mr = size * (0.045f + (i % 3) * 0.02f);
            int ma = (int) (baseAlpha * (75 + darkness * 85));
            fill.setShader(new RadialGradient(rx, ry, mr * 2.2f,
                Color.argb(ma, 190, 245, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawCircle(rx, ry, mr * 2.2f, fill);
            fill.setShader(null);
        }

        canvas.restore();
    }

    private void drawSpectralTendrils(Canvas canvas, float s, float t, float alpha, int sr, int sg, int sb) {
        for (int i = -2; i <= 2; i++) {
            float baseX = i * s * 0.19f;
            float wave1 = (float) Math.sin(t * 3.1f + i * 1.2f) * s * 0.16f;
            float wave2 = (float) Math.cos(t * 2.4f + i * 0.9f) * s * 0.22f;
            float len = s * (1.05f + (2 - Math.abs(i)) * 0.18f);

            path.reset();
            path.moveTo(baseX - s * 0.09f, s * 0.18f);
            path.quadTo(baseX + wave1, s * 0.62f, baseX + wave2, len);
            path.quadTo(baseX + wave1 + s * 0.12f, s * 0.58f, baseX + s * 0.09f, s * 0.18f);
            path.close();

            int topCol = Color.argb((int) (alpha * 165), 18, 26, 40);
            int botCol = Color.argb(0, sr, sg, sb);
            fill.setShader(new LinearGradient(0f, s * 0.15f, 0f, len, topCol, botCol, Shader.TileMode.CLAMP));
            canvas.drawPath(path, fill);
            fill.setShader(null);
        }
    }

    private void drawShroud(Canvas canvas, float s, float t, float alpha, float darkness, int sr, int sg, int sb) {
        float sway = (float) Math.sin(t * 2.5f) * s * 0.07f;

        path.reset();
        path.moveTo(0f, -s * 0.88f);
        path.quadTo(s * 0.56f, -s * 0.68f, s * 0.66f + sway, s * 0.18f);
        path.quadTo(s * 0.50f + sway, s * 0.78f, 0f, s * 0.92f);
        path.quadTo(-s * 0.50f + sway, s * 0.78f, -s * 0.66f + sway, s * 0.18f);
        path.quadTo(-s * 0.56f, -s * 0.68f, 0f, -s * 0.88f);
        path.close();

        int rimCol = Color.argb((int) (alpha * (95 + (1f - darkness) * 45)), sr, sg, sb);
        int coreCol = Color.argb((int) (alpha * (205 + darkness * 35)), 12, 18, 30);
        int fadeBot = Color.argb((int) (alpha * 30), sr / 2, sg / 2, sb / 2);
        fill.setShader(new RadialGradient(0f, -s * 0.15f, s * 1.05f,
            new int[] { coreCol, rimCol, fadeBot },
            new float[] { 0.15f, 0.72f, 1.0f }, Shader.TileMode.CLAMP));
        canvas.drawPath(path, fill);
        fill.setShader(null);

        path.reset();
        path.moveTo(0f, -s * 0.78f);
        path.quadTo(s * 0.36f, -s * 0.58f, s * 0.42f + sway * 0.5f, s * 0.20f);
        path.quadTo(0f, s * 0.55f, -s * 0.42f + sway * 0.5f, s * 0.20f);
        path.quadTo(-s * 0.36f, -s * 0.58f, 0f, -s * 0.78f);
        path.close();
        fill.setColor(Color.argb((int) (alpha * 185), 8, 12, 22));
        canvas.drawPath(path, fill);
    }

    private void drawReachingHands(Canvas canvas, float s, float t, float alpha, int sr, int sg, int sb) {
        float twitch = (float) Math.sin(t * 7.5f) * s * 0.04f;
        stroke.setColor(Color.argb((int) (alpha * 155), sr, sg, sb));
        stroke.setStrokeWidth(Math.max(2f, s * 0.032f));

        for (int side = -1; side <= 1; side += 2) {
            float hx = side * s * 0.56f;
            float hy = s * 0.06f + twitch * side;
            for (int f = -1; f <= 1; f++) {
                canvas.drawLine(side * s * 0.30f, s * 0.12f,
                    hx + side * s * 0.16f, hy + f * s * 0.10f, stroke);
            }
        }
    }

    private void drawHollowFace(Canvas canvas, float s, float t, float alpha, float darkness,
                                boolean isHurt, float lunge) {
        rect.set(-s * 0.25f, -s * 0.58f, s * 0.25f, -s * 0.04f);
        fill.setShader(new RadialGradient(0f, -s * 0.32f, s * 0.30f,
            Color.argb((int) (alpha * 235), 2, 4, 10),
            Color.argb(0, 8, 14, 24), Shader.TileMode.CLAMP));
        canvas.drawOval(rect, fill);
        fill.setShader(null);

        float glowBoost = 0.75f + darkness * 0.45f + lunge * 0.5f;
        float eyeY = -s * 0.34f;
        float eyeX = s * 0.115f;
        float flicker = 0.88f + 0.12f * (float) Math.sin(t * 17f);
        float haloR = s * 0.15f * glowBoost * flicker;
        int eyeR = isHurt ? 255 : 175;
        int eyeG = isHurt ? 110 : 245;
        int eyeB = isHurt ? 130 : 255;

        for (int side = -1; side <= 1; side += 2) {
            float ex = side * eyeX;
            fill.setShader(new RadialGradient(ex, eyeY, haloR,
                new int[] {
                    Color.argb((int) Math.min(255, alpha * 230 * glowBoost), eyeR, eyeG, eyeB),
                    Color.argb((int) Math.min(255, alpha * 90 * glowBoost), eyeR / 2, eyeG, eyeB),
                    Color.TRANSPARENT
                },
                new float[] { 0f, 0.38f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawCircle(ex, eyeY, haloR, fill);
            fill.setShader(null);

            fill.setColor(Color.argb((int) Math.min(255, alpha * 255), 245, 255, 255));
            canvas.drawCircle(ex, eyeY, s * (0.026f + lunge * 0.012f), fill);
        }

        if (isHurt || lunge > 0.35f) {
            float mouthA = isHurt ? 0.9f : (lunge - 0.35f) * 1.4f;
            rect.set(-s * 0.08f, -s * 0.21f, s * 0.08f, -s * 0.06f);
            fill.setShader(new RadialGradient(0f, -s * 0.13f, s * 0.10f,
                Color.argb((int) (alpha * 195 * mouthA), eyeR, eyeG, eyeB),
                Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawOval(rect, fill);
            fill.setShader(null);
        }
    }

    @Override
    public void drawScreenEffect(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                                 int screenW, int screenH) {
        if (state.phase != GameState.Phase.PLAYING) return;

        float proximity = Math.max(0f, 1.15f - state.goblinDistance);
        float lunge = state.lungeTimer > 0f ? (float) Math.sin(Math.min(1f, state.lungeTimer) * Math.PI) : 0f;
        float darkness = 1.0f - room.ambientLight;
        float intensity = Math.min(1f, (proximity * 0.55f + lunge * 0.85f) * (0.65f + darkness * 0.55f));
        if (intensity > 0.05f) {
            float maxR = (float) Math.hypot(screenW * 0.5f, screenH * 0.5f);
            int edgeAlpha = (int) (intensity * 135);
            fill.setShader(new RadialGradient(screenW * 0.5f, screenH * 0.48f, maxR,
                new int[] { Color.TRANSPARENT, Color.argb(edgeAlpha / 3, 12, 32, 48), Color.argb(edgeAlpha, 6, 18, 30) },
                new float[] { 0.48f, 0.80f, 1.0f }, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, screenW, screenH, fill);
            fill.setShader(null);
        }

        // Eerie directional cold fog on screen edge when lurking behind/beside player
        if (!state.goblinOnScreen) {
            float dYaw = GameState.normalizeAngle(state.goblinYaw - state.playerYaw);
            float edgeX = dYaw > 0f ? screenW : 0f;
            float pulse = 0.55f + 0.45f * (float) Math.sin(state.time * 4.5f);
            fill.setShader(new RadialGradient(edgeX, screenH * 0.46f, screenW * 0.48f,
                Color.argb((int) (95 * pulse), 100, 220, 245), Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, screenW, screenH, fill);
            fill.setShader(null);
        }
    }
}
