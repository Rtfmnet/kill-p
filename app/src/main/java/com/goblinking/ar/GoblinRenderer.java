package com.goblinking.ar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

/**
 * Renders the comical fictional Goblin King with crooked crown, cartoon chicken,
 * royal velvet cape, expressive faces, accumulated frosting/tomato splats, and taunt bubbles.
 */
public class GoblinRenderer implements PersonaRenderer {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public GoblinRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    public void draw(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                     float cx, float cy, float size) {
        draw(canvas, state, cx, cy, size);
    }

    public void draw(Canvas canvas, GameState state, float cx, float cy, float size) {
        if (size <= 4f) return;

        float t = state.time;
        float bob = (float) Math.sin(t * 5.2f) * size * 0.045f;
        float sway = (float) Math.sin(t * 2.6f) * 6.5f;
        boolean isHurt = state.hurtExprTimer > 0f;
        boolean isTaunt = state.tauntExprTimer > 0f;
        boolean isDefeated = state.phase == GameState.Phase.WAVE_CLEAR;
        float hpRatio = state.goblinMaxHp > 0 ? (float) state.goblinHp / state.goblinMaxHp : 1f;

        float squashX = 1f;
        float squashY = 1f;
        if (isHurt) {
            float p = Math.min(1f, state.hurtExprTimer * 3.5f);
            squashX = 1f + 0.18f * p;
            squashY = 1f - 0.14f * p;
        } else {
            squashX = 1f + (float) Math.sin(t * 5.2f) * 0.03f;
            squashY = 1f - (float) Math.sin(t * 5.2f) * 0.03f;
        }

        canvas.save();
        canvas.translate(cx + state.goblinKnockX, cy + bob + state.goblinKnockY + state.goblinDefeatFall * size * 1.4f);
        if (isDefeated) {
            canvas.rotate(state.goblinDefeatSpin);
        } else {
            canvas.rotate(sway + (isHurt ? (float) Math.sin(t * 48f) * 9f : 0f));
        }
        canvas.scale(squashX, squashY);

        // Soft ground/air shadow halo for better readability over live camera
        fill.setColor(Color.argb(65, 20, 10, 35));
        rect.set(-size * 0.65f, size * 0.72f, size * 0.65f, size * 0.96f);
        canvas.drawOval(rect, fill);

        float outline = Math.max(2.5f, size * 0.036f);
        stroke.setStrokeWidth(outline);
        stroke.setColor(0xFF1E3512);

        // 1. Royal purple cape behind body
        drawCape(canvas, size, t);

        // 2. Stumpy kicking boots
        drawFeet(canvas, size, t, isDefeated);

        // 3. Plump body / royal robe
        drawBody(canvas, size, outline);

        // 4. Little green arms + funny golden wooden spoon scepter
        drawArms(canvas, size, t, isTaunt, isHurt, outline);

        // 5. Big flapping ears (+ tiny gold hoop)
        drawEars(canvas, size, t, isHurt, outline);

        // 6. Head (plump cartoon goblin)
        drawHead(canvas, size, state.hitFlashTimer > 0f, outline);

        // 7. Face: brows, eyes, bulbous nose, signature crooked smile
        drawFace(canvas, size, t, isHurt, isTaunt, isDefeated, hpRatio, outline);

        // 8. Accumulated frosting/tomato splats directly on face & crown
        drawSplats(canvas, state, size);

        // 9. Crooked golden crown with jellybean gems
        drawCrown(canvas, size, t, outline);

        // 10. Adorable cartoon chicken bouncing on top of the crown!
        drawChicken(canvas, size, t, state.chickenJump, isHurt || isDefeated, outline);

        // 11. Dizzy orbiting stars when HP < 40% or defeated
        if ((hpRatio < 0.4f || isDefeated) && state.phase != GameState.Phase.TITLE) {
            drawDizzyStars(canvas, size, t);
        }

        canvas.restore();

        // 12. Speech bubble above the goblin (unrotated for easy reading)
        if (state.speechTimer > 0f && state.speechText != null && !state.speechText.isEmpty() && !isDefeated) {
            drawSpeechBubble(canvas, cx + state.goblinKnockX, cy - size * 1.18f + state.goblinKnockY, size, state.speechText, state.speechTimer);
        }
    }

    private void drawCape(Canvas canvas, float s, float t) {
        float flutter = (float) Math.sin(t * 6.4f) * s * 0.08f;
        path.reset();
        path.moveTo(-s * 0.34f, s * 0.12f);
        path.lineTo(s * 0.34f, s * 0.12f);
        path.quadTo(s * 0.62f + flutter, s * 0.50f, s * 0.54f + flutter * 0.8f, s * 0.78f);
        path.quadTo(0f, s * 0.88f, -s * 0.54f + flutter * 0.6f, s * 0.78f);
        path.quadTo(-s * 0.62f + flutter, s * 0.50f, -s * 0.34f, s * 0.12f);
        path.close();
        fill.setColor(0xFF7B2CBF);
        canvas.drawPath(path, fill);
        stroke.setColor(0xFF3C096C);
        canvas.drawPath(path, stroke);
    }

    private void drawFeet(Canvas canvas, float s, float t, boolean defeated) {
        float kick = defeated ? s * 0.08f : (float) Math.sin(t * 7.5f) * s * 0.055f;
        stroke.setColor(0xFF2B1B12);

        // Left boot
        fill.setColor(0xFF5D4037);
        rect.set(-s * 0.34f, s * 0.60f + kick, -s * 0.06f, s * 0.84f + kick);
        canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, fill);
        canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, stroke);

        // Right boot
        rect.set(s * 0.06f, s * 0.60f - kick, s * 0.34f, s * 0.84f - kick);
        canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, fill);
        canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, stroke);
    }

    private void drawBody(Canvas canvas, float s, float outline) {
        // Purple royal tunic
        rect.set(-s * 0.38f, s * 0.14f, s * 0.38f, s * 0.70f);
        fill.setColor(0xFF9D4EDD);
        canvas.drawRoundRect(rect, s * 0.24f, s * 0.24f, fill);
        stroke.setColor(0xFF3C096C);
        stroke.setStrokeWidth(outline);
        canvas.drawRoundRect(rect, s * 0.24f, s * 0.24f, stroke);

        // Golden sash belt
        rect.set(-s * 0.37f, s * 0.44f, s * 0.37f, s * 0.54f);
        fill.setColor(0xFFFFD166);
        canvas.drawRoundRect(rect, s * 0.04f, s * 0.04f, fill);
        stroke.setColor(0xFF8A5A00);
        stroke.setStrokeWidth(outline * 0.75f);
        canvas.drawRoundRect(rect, s * 0.04f, s * 0.04f, stroke);

        // Silly big belt buckle
        rect.set(-s * 0.09f, s * 0.42f, s * 0.09f, s * 0.56f);
        fill.setColor(0xFFFFB703);
        canvas.drawRoundRect(rect, s * 0.03f, s * 0.03f, fill);
        canvas.drawRoundRect(rect, s * 0.03f, s * 0.03f, stroke);

        // Fluffy white spotted ermine collar (purely cartoon royal vibe)
        fill.setColor(0xFFFFFBF2);
        stroke.setColor(0xFF6B5B4D);
        stroke.setStrokeWidth(outline * 0.65f);
        for (int i = -3; i <= 3; i++) {
            float px = i * s * 0.105f;
            float py = s * 0.18f + Math.abs(i) * s * 0.015f;
            canvas.drawCircle(px, py, s * 0.09f, fill);
            canvas.drawCircle(px, py, s * 0.09f, stroke);
        }
        fill.setColor(0xFF2D2220);
        canvas.drawCircle(-s * 0.20f, s * 0.20f, s * 0.022f, fill);
        canvas.drawCircle(0f, s * 0.19f, s * 0.022f, fill);
        canvas.drawCircle(s * 0.20f, s * 0.20f, s * 0.022f, fill);
    }

    private void drawArms(Canvas canvas, float s, float t, boolean isTaunt, boolean isHurt, float outline) {
        float wave = isHurt ? -48f : (isTaunt ? (float) Math.sin(t * 16f) * 28f - 18f : (float) Math.sin(t * 5.2f) * 18f);

        // Left arm waving cheekily
        canvas.save();
        canvas.translate(-s * 0.36f, s * 0.28f);
        canvas.rotate(-25f + wave);
        rect.set(-s * 0.28f, -s * 0.08f, s * 0.02f, s * 0.08f);
        fill.setColor(0xFF7CD847);
        canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, fill);
        stroke.setColor(0xFF1E3512);
        stroke.setStrokeWidth(outline * 0.8f);
        canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, stroke);
        canvas.drawCircle(-s * 0.29f, 0f, s * 0.09f, fill);
        canvas.drawCircle(-s * 0.29f, 0f, s * 0.09f, stroke);
        canvas.restore();

        // Right arm holding a silly golden spoon-scepter
        canvas.save();
        canvas.translate(s * 0.36f, s * 0.28f);
        canvas.rotate(18f - wave * 0.7f);
        rect.set(-s * 0.02f, -s * 0.08f, s * 0.28f, s * 0.08f);
        fill.setColor(0xFF7CD847);
        canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, fill);
        stroke.setColor(0xFF1E3512);
        stroke.setStrokeWidth(outline * 0.8f);
        canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, stroke);

        // Spoon scepter handle
        canvas.save();
        canvas.translate(s * 0.28f, 0f);
        canvas.rotate(-68f);
        rect.set(-s * 0.035f, -s * 0.42f, s * 0.035f, s * 0.16f);
        fill.setColor(0xFFDDA15E);
        canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, fill);
        stroke.setColor(0xFF774919);
        canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, stroke);
        // Shiny gem orb on scepter top
        fill.setColor(0xFF00E5FF);
        canvas.drawCircle(0f, -s * 0.47f, s * 0.095f, fill);
        stroke.setColor(0xFF8A5A00);
        canvas.drawCircle(0f, -s * 0.47f, s * 0.095f, stroke);
        fill.setColor(Color.argb(170, 255, 255, 255));
        canvas.drawCircle(-s * 0.03f, -s * 0.50f, s * 0.03f, fill);
        canvas.restore();

        // Hand
        fill.setColor(0xFF7CD847);
        canvas.drawCircle(s * 0.29f, 0f, s * 0.09f, fill);
        stroke.setColor(0xFF1E3512);
        canvas.drawCircle(s * 0.29f, 0f, s * 0.09f, stroke);
        canvas.restore();
    }

    private void drawEars(Canvas canvas, float s, float t, boolean isHurt, float outline) {
        float wiggle = (isHurt ? 16f : (float) Math.sin(t * 7.0f) * 5.5f);
        stroke.setColor(0xFF1E3512);
        stroke.setStrokeWidth(outline);

        // Left big pointy ear
        canvas.save();
        canvas.translate(-s * 0.42f, -s * 0.22f);
        canvas.rotate(-wiggle);
        path.reset();
        path.moveTo(0f, -s * 0.10f);
        path.quadTo(-s * 0.34f, -s * 0.26f, -s * 0.48f, -s * 0.10f);
        path.quadTo(-s * 0.30f, s * 0.12f, 0f, s * 0.12f);
        path.close();
        fill.setColor(0xFF6CC43B);
        canvas.drawPath(path, fill);
        canvas.drawPath(path, stroke);
        // Inner pink ear
        fill.setColor(0xFFA8E063);
        path.reset();
        path.moveTo(-s * 0.06f, -s * 0.04f);
        path.lineTo(-s * 0.32f, -s * 0.08f);
        path.lineTo(-s * 0.08f, s * 0.05f);
        path.close();
        canvas.drawPath(path, fill);
        // Tiny gold earring hoop
        stroke.setColor(0xFFFFD166);
        stroke.setStrokeWidth(outline * 0.85f);
        canvas.drawCircle(-s * 0.24f, s * 0.09f, s * 0.055f, stroke);
        canvas.restore();

        // Right big pointy ear
        stroke.setColor(0xFF1E3512);
        stroke.setStrokeWidth(outline);
        canvas.save();
        canvas.translate(s * 0.42f, -s * 0.22f);
        canvas.rotate(wiggle);
        path.reset();
        path.moveTo(0f, -s * 0.10f);
        path.quadTo(s * 0.34f, -s * 0.26f, s * 0.48f, -s * 0.10f);
        path.quadTo(s * 0.30f, s * 0.12f, 0f, s * 0.12f);
        path.close();
        fill.setColor(0xFF6CC43B);
        canvas.drawPath(path, fill);
        canvas.drawPath(path, stroke);
        fill.setColor(0xFFA8E063);
        path.reset();
        path.moveTo(s * 0.06f, -s * 0.04f);
        path.lineTo(s * 0.32f, -s * 0.08f);
        path.lineTo(s * 0.08f, s * 0.05f);
        path.close();
        canvas.drawPath(path, fill);
        canvas.restore();
    }

    private void drawHead(Canvas canvas, float s, boolean hitFlash, float outline) {
        rect.set(-s * 0.48f, -s * 0.56f, s * 0.48f, s * 0.22f);
        fill.setColor(hitFlash ? 0xFFE9FF9E : 0xFF7CD847);
        canvas.drawRoundRect(rect, s * 0.39f, s * 0.38f, fill);

        // Cheek highlight for cute cel-shaded volume
        if (!hitFlash) {
            fill.setColor(Color.argb(65, 220, 255, 160));
            rect.set(-s * 0.32f, -s * 0.47f, s * 0.16f, -s * 0.18f);
            canvas.drawOval(rect, fill);
        }

        // Rosy goofy cheeks
        fill.setColor(Color.argb(85, 255, 110, 140));
        canvas.drawCircle(-s * 0.31f, -s * 0.05f, s * 0.085f, fill);
        canvas.drawCircle(s * 0.31f, -s * 0.05f, s * 0.085f, fill);

        stroke.setColor(0xFF1E3512);
        stroke.setStrokeWidth(outline);
        rect.set(-s * 0.48f, -s * 0.56f, s * 0.48f, s * 0.22f);
        canvas.drawRoundRect(rect, s * 0.39f, s * 0.38f, stroke);
    }

    private void drawFace(Canvas canvas, float s, float t, boolean isHurt, boolean isTaunt,
                          boolean isDefeated, float hpRatio, float outline) {
        boolean blink = !isHurt && !isDefeated && (Math.sin(t * 1.4f) > 0.985f);

        // Eyes
        float eyeY = -s * 0.22f;
        float eyeOff = s * 0.19f;
        float eyeR = s * 0.125f;

        if (isDefeated) {
            // Dizzy swirl X-eyes
            stroke.setColor(0xFF1E3512);
            stroke.setStrokeWidth(outline * 1.1f);
            drawXEye(canvas, -eyeOff, eyeY, eyeR * 0.6f);
            drawXEye(canvas, eyeOff, eyeY, eyeR * 0.6f);
        } else if (blink) {
            stroke.setColor(0xFF1E3512);
            stroke.setStrokeWidth(outline * 1.1f);
            canvas.drawLine(-eyeOff - eyeR * 0.7f, eyeY, -eyeOff + eyeR * 0.7f, eyeY, stroke);
            canvas.drawLine(eyeOff - eyeR * 0.7f, eyeY, eyeOff + eyeR * 0.7f, eyeY, stroke);
        } else {
            // White sclera
            fill.setColor(Color.WHITE);
            stroke.setColor(0xFF1E3512);
            stroke.setStrokeWidth(outline * 0.8f);
            canvas.drawCircle(-eyeOff, eyeY, eyeR, fill);
            canvas.drawCircle(-eyeOff, eyeY, eyeR, stroke);
            canvas.drawCircle(eyeOff, eyeY, eyeR * (isHurt ? 1.14f : 1f), fill);
            canvas.drawCircle(eyeOff, eyeY, eyeR * (isHurt ? 1.14f : 1f), stroke);

            // Slightly cross-eyed goofy pupils!
            float lookX = (float) Math.sin(t * 2.1f) * s * 0.025f;
            float lookY = isHurt ? -s * 0.02f : (float) Math.cos(t * 1.8f) * s * 0.015f;
            fill.setColor(0xFF1C1C1C);
            float pR = isHurt ? s * 0.038f : s * 0.056f;
            canvas.drawCircle(-eyeOff + s * 0.025f + lookX, eyeY + lookY, pR, fill);
            canvas.drawCircle(eyeOff - s * 0.025f + lookX, eyeY + lookY, pR, fill);

            // Eye sparkles
            fill.setColor(Color.WHITE);
            canvas.drawCircle(-eyeOff + s * 0.005f, eyeY - s * 0.025f, s * 0.022f, fill);
            canvas.drawCircle(eyeOff - s * 0.045f, eyeY - s * 0.025f, s * 0.022f, fill);
        }

        // Goofy bushy eyebrows
        stroke.setColor(0xFF2B4D18);
        stroke.setStrokeWidth(outline * 1.35f);
        if (isHurt) {
            canvas.drawLine(-eyeOff - s * 0.11f, -s * 0.34f, -eyeOff + s * 0.10f, -s * 0.42f, stroke);
            canvas.drawLine(eyeOff - s * 0.10f, -s * 0.42f, eyeOff + s * 0.11f, -s * 0.34f, stroke);
        } else {
            canvas.drawLine(-eyeOff - s * 0.12f, -s * 0.38f, -eyeOff + s * 0.11f, -s * 0.33f, stroke);
            canvas.drawLine(eyeOff - s * 0.11f, -s * 0.32f, eyeOff + s * 0.12f, -s * 0.40f, stroke);
        }

        // Plump funny goblin nose
        fill.setColor(0xFF69C136);
        stroke.setColor(0xFF1E3512);
        stroke.setStrokeWidth(outline * 0.8f);
        rect.set(-s * 0.095f, -s * 0.18f, s * 0.11f, -s * 0.03f);
        canvas.drawOval(rect, fill);
        canvas.drawOval(rect, stroke);
        fill.setColor(Color.argb(90, 230, 255, 190));
        canvas.drawCircle(-s * 0.02f, -s * 0.135f, s * 0.028f, fill);

        // Mouth: crooked grin / hurt O / silly tongue
        if (isHurt || isDefeated) {
            fill.setColor(0xFF3E0F18);
            rect.set(-s * 0.14f, -s * 0.01f, s * 0.14f, s * 0.16f);
            canvas.drawOval(rect, fill);
            stroke.setColor(0xFF1E3512);
            stroke.setStrokeWidth(outline * 0.8f);
            canvas.drawOval(rect, stroke);
            // Tongue inside
            fill.setColor(0xFFFF6B8B);
            rect.set(-s * 0.08f, s * 0.07f, s * 0.08f, s * 0.15f);
            canvas.drawOval(rect, fill);
        } else {
            // Signature crooked toothy goblin smile!
            path.reset();
            path.moveTo(-s * 0.28f, s * 0.02f);
            path.quadTo(0f, s * 0.22f, s * 0.30f, -s * 0.05f);
            path.quadTo(s * 0.02f, s * 0.08f, -s * 0.28f, s * 0.02f);
            path.close();
            fill.setColor(0xFF360E14);
            canvas.drawPath(path, fill);
            stroke.setColor(0xFF1E3512);
            stroke.setStrokeWidth(outline * 0.85f);
            canvas.drawPath(path, stroke);

            // Goofy crooked teeth
            fill.setColor(Color.WHITE);
            path.reset();
            path.moveTo(-s * 0.12f, s * 0.045f);
            path.lineTo(-s * 0.05f, s * 0.052f);
            path.lineTo(-s * 0.06f, s * 0.115f);
            path.lineTo(-s * 0.12f, s * 0.105f);
            path.close();
            canvas.drawPath(path, fill);

            path.reset();
            path.moveTo(s * 0.09f, s * 0.032f);
            path.lineTo(s * 0.17f, s * 0.015f);
            path.lineTo(s * 0.15f, s * 0.085f);
            path.lineTo(s * 0.08f, s * 0.095f);
            path.close();
            canvas.drawPath(path, fill);

            // Sticking out pink tongue when taunting or low HP
            if (isTaunt || hpRatio < 0.55f) {
                fill.setColor(0xFFFF6B8B);
                stroke.setColor(0xFF8C1D3E);
                stroke.setStrokeWidth(outline * 0.55f);
                rect.set(s * 0.02f, s * 0.06f, s * 0.18f, s * 0.20f);
                canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, fill);
                canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, stroke);
            }
        }
    }

    private void drawXEye(Canvas canvas, float x, float y, float r) {
        canvas.drawLine(x - r, y - r, x + r, y + r, stroke);
        canvas.drawLine(x + r, y - r, x - r, y + r, stroke);
    }

    private void drawSplats(Canvas canvas, GameState state, float s) {
        for (int i = 0; i < state.goblinSplats.size(); i++) {
            GameState.SplatDecal sp = state.goblinSplats.get(i);
            float x = sp.localX * s * 0.45f;
            float y = -s * 0.18f + sp.localY * s * 0.42f;
            float r = sp.radius * s * 0.55f;
            fill.setColor(sp.color);
            canvas.drawCircle(x, y, r, fill);
            canvas.drawCircle(x + r * 0.65f, y - r * 0.35f, r * 0.45f, fill);
            canvas.drawCircle(x - r * 0.5f, y + r * 0.65f, r * 0.38f, fill);
            if (sp.type == 1) {
                // Dripping tomato drop
                rect.set(x - r * 0.18f, y, x + r * 0.18f, y + r * 1.4f);
                canvas.drawRoundRect(rect, r * 0.18f, r * 0.18f, fill);
            } else {
                // Tiny colorful sprinkle on cake frosting
                fill.setColor((i % 2 == 0) ? 0xFFFFCA28 : 0xFF00E5FF);
                canvas.drawCircle(x + r * 0.1f, y - r * 0.1f, r * 0.16f, fill);
            }
        }
    }

    private void drawCrown(Canvas canvas, float s, float t, float outline) {
        canvas.save();
        canvas.translate(-s * 0.05f, -s * 0.50f);
        // Distinctly crooked tilt!
        canvas.rotate(-14f + (float) Math.sin(t * 4.5f) * 2.2f);

        path.reset();
        path.moveTo(-s * 0.33f, 0f);
        path.lineTo(-s * 0.39f, -s * 0.31f);
        path.lineTo(-s * 0.16f, -s * 0.15f);
        path.lineTo(0f, -s * 0.39f);
        path.lineTo(s * 0.17f, -s * 0.16f);
        path.lineTo(s * 0.38f, -s * 0.33f);
        path.lineTo(s * 0.32f, 0f);
        path.close();

        fill.setColor(0xFFFFD426);
        canvas.drawPath(path, fill);
        stroke.setColor(0xFF9C6600);
        stroke.setStrokeWidth(outline * 0.9f);
        canvas.drawPath(path, stroke);

        // Crown base band
        rect.set(-s * 0.34f, -s * 0.08f, s * 0.33f, s * 0.05f);
        fill.setColor(0xFFFFB703);
        canvas.drawRoundRect(rect, s * 0.04f, s * 0.04f, fill);
        canvas.drawRoundRect(rect, s * 0.04f, s * 0.04f, stroke);

        // Cute colorful jellybean gems
        fill.setColor(0xFFFF4D8D);
        canvas.drawCircle(-s * 0.18f, -s * 0.015f, s * 0.042f, fill);
        fill.setColor(0xFF00E5FF);
        canvas.drawCircle(0f, -s * 0.015f, s * 0.05f, fill);
        fill.setColor(0xFF69F0AE);
        canvas.drawCircle(s * 0.18f, -s * 0.015f, s * 0.042f, fill);

        canvas.restore();
    }

    private void drawChicken(Canvas canvas, float s, float t, float jumpOffset, boolean panicked, float outline) {
        canvas.save();
        float bounce = (float) Math.abs(Math.sin(t * 7.2f)) * s * 0.03f;
        canvas.translate(-s * 0.09f, -s * 0.87f - bounce - jumpOffset * s * 0.65f);
        canvas.rotate(-10f + (panicked ? (float) Math.sin(t * 36f) * 20f : (float) Math.sin(t * 5.0f) * 5f));

        // Little orange feet tucked on crown
        stroke.setColor(0xFFFF8F00);
        stroke.setStrokeWidth(outline * 0.85f);
        canvas.drawLine(-s * 0.06f, s * 0.08f, -s * 0.09f, s * 0.17f, stroke);
        canvas.drawLine(s * 0.06f, s * 0.08f, s * 0.09f, s * 0.17f, stroke);

        // Red comb on head
        fill.setColor(0xFFE53935);
        canvas.drawCircle(-s * 0.03f, -s * 0.21f, s * 0.048f, fill);
        canvas.drawCircle(s * 0.025f, -s * 0.23f, s * 0.052f, fill);
        canvas.drawCircle(s * 0.07f, -s * 0.20f, s * 0.04f, fill);

        // Plump white cartoon chicken body
        fill.setColor(0xFFFFFDF7);
        stroke.setColor(0xFF5D4B3B);
        stroke.setStrokeWidth(outline * 0.7f);
        rect.set(-s * 0.21f, -s * 0.18f, s * 0.20f, s * 0.12f);
        canvas.drawOval(rect, fill);
        canvas.drawOval(rect, stroke);

        // Cute tail feather puff
        fill.setColor(0xFFFFFDF7);
        path.reset();
        path.moveTo(-s * 0.18f, -s * 0.04f);
        path.lineTo(-s * 0.31f, -s * 0.14f);
        path.lineTo(-s * 0.25f, 0f);
        path.close();
        canvas.drawPath(path, fill);
        canvas.drawPath(path, stroke);

        // Flapping little wing
        float flap = panicked ? (float) Math.sin(t * 42f) * 38f : (float) Math.sin(t * 8f) * 10f;
        canvas.save();
        canvas.translate(-s * 0.04f, -s * 0.02f);
        canvas.rotate(flap);
        rect.set(-s * 0.09f, -s * 0.05f, s * 0.08f, s * 0.06f);
        fill.setColor(0xFFF3EFE6);
        canvas.drawOval(rect, fill);
        canvas.drawOval(rect, stroke);
        canvas.restore();

        // Orange beak
        fill.setColor(0xFFFF9800);
        path.reset();
        path.moveTo(s * 0.16f, -s * 0.09f);
        path.lineTo(s * 0.29f, -s * 0.045f);
        path.lineTo(s * 0.16f, 0f);
        path.close();
        canvas.drawPath(path, fill);
        stroke.setColor(0xFFE65100);
        stroke.setStrokeWidth(outline * 0.45f);
        canvas.drawPath(path, stroke);

        // Tiny wattle
        fill.setColor(0xFFE53935);
        canvas.drawCircle(s * 0.17f, s * 0.03f, s * 0.032f, fill);

        // Googly chicken eye
        fill.setColor(Color.WHITE);
        stroke.setColor(0xFF3E2723);
        stroke.setStrokeWidth(outline * 0.45f);
        canvas.drawCircle(s * 0.10f, -s * 0.095f, s * 0.048f, fill);
        canvas.drawCircle(s * 0.10f, -s * 0.095f, s * 0.048f, stroke);
        fill.setColor(Color.BLACK);
        canvas.drawCircle(s * 0.115f, -s * 0.095f, s * 0.022f, fill);

        canvas.restore();
    }

    private void drawDizzyStars(Canvas canvas, float s, float t) {
        for (int i = 0; i < 3; i++) {
            float ang = t * 4.5f + i * (float) (Math.PI * 2.0 / 3.0);
            float sx = (float) Math.cos(ang) * s * 0.56f;
            float sy = -s * 0.85f + (float) Math.sin(ang) * s * 0.16f;
            drawStar(canvas, sx, sy, s * 0.10f, 0xFFFFEA00);
        }
    }

    private void drawStar(Canvas canvas, float cx, float cy, float r, int color) {
        path.reset();
        for (int i = 0; i < 10; i++) {
            float rad = (i % 2 == 0) ? r : r * 0.45f;
            float a = (float) (-Math.PI / 2.0 + i * Math.PI / 5.0);
            float px = cx + (float) Math.cos(a) * rad;
            float py = cy + (float) Math.sin(a) * rad;
            if (i == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        path.close();
        fill.setColor(color);
        canvas.drawPath(path, fill);
        stroke.setColor(0xFF9C6600);
        stroke.setStrokeWidth(Math.max(1.5f, r * 0.16f));
        canvas.drawPath(path, stroke);
    }

    private void drawSpeechBubble(Canvas canvas, float x, float y, float s, String text, float timer) {
        float alphaFactor = Math.min(1f, timer * 3f);
        int alpha = (int) (245 * alphaFactor);
        textPaint.setTextSize(Math.max(24f, s * 0.19f));
        float tw = textPaint.measureText(text);
        float padX = s * 0.18f;
        float padY = s * 0.12f;
        float bw = tw + padX * 2f;
        float bh = textPaint.getTextSize() + padY * 2f;

        float bx = Math.max(bw * 0.55f, Math.min(canvas.getWidth() - bw * 0.55f, x));
        float by = Math.max(bh + 90f, y);

        rect.set(bx - bw / 2f, by - bh / 2f, bx + bw / 2f, by + bh / 2f);
        fill.setColor(Color.argb(alpha, 255, 255, 255));
        canvas.drawRoundRect(rect, bh * 0.45f, bh * 0.45f, fill);

        stroke.setColor(Color.argb(alpha, 45, 27, 78));
        stroke.setStrokeWidth(Math.max(3f, s * 0.025f));
        canvas.drawRoundRect(rect, bh * 0.45f, bh * 0.45f, stroke);

        // Little pointer tail
        path.reset();
        path.moveTo(bx - s * 0.08f, by + bh / 2f - 2f);
        path.lineTo(bx, by + bh / 2f + s * 0.13f);
        path.lineTo(bx + s * 0.08f, by + bh / 2f - 2f);
        path.close();
        canvas.drawPath(path, fill);
        canvas.drawLine(bx - s * 0.08f, by + bh / 2f, bx, by + bh / 2f + s * 0.13f, stroke);
        canvas.drawLine(bx, by + bh / 2f + s * 0.13f, bx + s * 0.08f, by + bh / 2f, stroke);

        textPaint.setColor(Color.argb(alpha, 45, 27, 78));
        canvas.drawText(text, bx, by + textPaint.getTextSize() * 0.34f, textPaint);
    }
}
