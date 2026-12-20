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
 * Smart Persona #2: "Чорна Пантера" (Shadow Panther).
 * Presence technique: Live horizontal furniture ledge snapping (perches on detected tables/chairs),
 * strong dual-layer contact shadows beneath paws, room-temperature rim-lit obsidian fur,
 * piercing slit-pupil eyes with tapetum eye-shine, and a pounce lunge leaving claw marks on screen.
 */
public class PantherRenderer implements PersonaRenderer {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public PantherRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override
    public void draw(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                     float cx, float cy, float size) {
        if (size <= 4f) return;

        float t = state.time;
        float light = room.ambientLight;
        float darkness = 1.0f - light;
        boolean isHurt = state.hurtExprTimer > 0f;
        boolean isDefeated = state.phase == GameState.Phase.WAVE_CLEAR;
        float lunge = state.lungeTimer > 0f ? (float) Math.sin(Math.min(1f, state.lungeTimer) * Math.PI) : 0f;

        float breath = (float) Math.sin(t * 2.6f) * size * 0.028f;
        float scaleBoost = 1.0f + lunge * 0.52f;
        float fade = isDefeated ? Math.max(0f, 1f - state.goblinDefeatFall * 0.85f) : 1f;
        if (fade <= 0.02f) return;

        // Rim light tinted by real room color temperature (warm tungsten vs cool daylight)
        int rimR = Math.max(35, Math.min(255, (int) (78 + light * 95 + room.warmth * 45)));
        int rimG = Math.max(35, Math.min(255, (int) (78 + light * 90 + room.warmth * 18)));
        int rimB = Math.max(40, Math.min(255, (int) (90 + light * 95 - room.warmth * 35)));
        int furDark = Color.argb((int) (245 * fade), 10, 11, 16);
        int furMid = Color.argb((int) (242 * fade), (int) (22 + light * 22), (int) (24 + light * 22), (int) (32 + light * 24));
        int furRim = Color.argb((int) (185 * fade), rimR, rimG, rimB);

        canvas.save();
        canvas.translate(cx + state.goblinKnockX, cy + state.goblinKnockY - lunge * size * 0.16f);
        canvas.scale(scaleBoost, scaleBoost);
        if (isHurt) {
            canvas.rotate((float) Math.sin(t * 48f) * 8f);
        }

        // 1. Grounded dual-layer contact shadow (anchors the panther onto detected furniture/floor!)
        float shadowAlpha = (0.35f + light * 0.45f) * fade * (1f - lunge * 0.7f);
        if (shadowAlpha > 0.04f) {
            // Soft outer penumbra
            fill.setShader(new RadialGradient(0f, size * 0.58f, size * 0.92f,
                Color.argb((int) (shadowAlpha * 165), 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
            rect.set(-size * 0.92f, size * 0.36f, size * 0.92f, size * 0.80f);
            canvas.drawOval(rect, fill);
            fill.setShader(null);

            // Tight pitch-dark contact occlusion directly beneath front paws
            fill.setColor(Color.argb((int) (shadowAlpha * 215), 0, 0, 0));
            rect.set(-size * 0.52f, size * 0.49f, -size * 0.12f, size * 0.62f);
            canvas.drawOval(rect, fill);
            rect.set(size * 0.12f, size * 0.49f, size * 0.52f, size * 0.62f);
            canvas.drawOval(rect, fill);
        }

        // 2. Expressive curling tail behind haunches
        drawTail(canvas, size, t, furDark, furRim, fade);

        // 3. Crouching muscular feline torso + haunches
        drawBody(canvas, size, breath, furDark, furMid, furRim);

        // 4. Planted front paws with extended claws on lunge
        drawPaws(canvas, size, lunge, furDark, furMid, furRim, fade);

        // 5. Sleek panther head, ears, snout, glowing amber slit eyes & fangs
        drawHead(canvas, size, t, breath, darkness, isHurt, lunge, furDark, furMid, furRim, fade);

        canvas.restore();
    }

    private void drawTail(Canvas canvas, float s, float t, int furDark, int furRim, float fade) {
        float wag = (float) Math.sin(t * 2.3f) * s * 0.22f;
        path.reset();
        path.moveTo(s * 0.36f, s * 0.26f);
        path.quadTo(s * 0.85f, s * 0.30f + wag * 0.4f, s * 0.78f + wag * 0.3f, -s * 0.08f + wag);
        stroke.setColor(furDark);
        stroke.setStrokeWidth(s * 0.12f);
        canvas.drawPath(path, stroke);

        stroke.setColor(Color.argb((int) (75 * fade), Color.red(furRim), Color.green(furRim), Color.blue(furRim)));
        stroke.setStrokeWidth(s * 0.03f);
        canvas.drawPath(path, stroke);
    }

    private void drawBody(Canvas canvas, float s, float breath, int furDark, int furMid, int furRim) {
        // Crouched haunches & shoulders
        path.reset();
        path.moveTo(-s * 0.54f, s * 0.46f);
        path.quadTo(-s * 0.66f, -s * 0.04f - breath, -s * 0.30f, -s * 0.26f - breath);
        path.quadTo(0f, -s * 0.34f - breath * 1.4f, s * 0.30f, -s * 0.26f - breath);
        path.quadTo(s * 0.66f, -s * 0.04f - breath, s * 0.54f, s * 0.46f);
        path.quadTo(0f, s * 0.56f, -s * 0.54f, s * 0.46f);
        path.close();

        fill.setShader(new LinearGradient(0f, -s * 0.36f, 0f, s * 0.56f,
            new int[] { furRim, furMid, furDark },
            new float[] { 0f, 0.28f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawPath(path, fill);
        fill.setShader(null);

        // Subtle shoulder muscle sheen
        fill.setShader(new RadialGradient(-s * 0.26f, -s * 0.06f, s * 0.28f,
            Color.argb(65, Color.red(furRim), Color.green(furRim), Color.blue(furRim)),
            Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawCircle(-s * 0.26f, -s * 0.06f, s * 0.28f, fill);
        fill.setShader(new RadialGradient(s * 0.26f, -s * 0.06f, s * 0.28f,
            Color.argb(65, Color.red(furRim), Color.green(furRim), Color.blue(furRim)),
            Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawCircle(s * 0.26f, -s * 0.06f, s * 0.28f, fill);
        fill.setShader(null);
    }

    private void drawPaws(Canvas canvas, float s, float lunge, int furDark, int furMid, int furRim, float fade) {
        float lift = lunge * s * 0.14f;
        for (int side = -1; side <= 1; side += 2) {
            float px = side * s * 0.32f;
            float py = s * 0.46f - lift;
            rect.set(px - s * 0.18f, py - s * 0.11f, px + s * 0.18f, py + s * 0.11f);
            fill.setShader(new LinearGradient(px, py - s * 0.11f, px, py + s * 0.11f,
                furMid, furDark, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, s * 0.09f, s * 0.09f, fill);
            fill.setShader(null);

            // Gleaming white claws emerge during lunge!
            if (lunge > 0.15f) {
                stroke.setColor(Color.argb((int) (230 * lunge * fade), 245, 240, 230));
                stroke.setStrokeWidth(Math.max(2f, s * 0.022f));
                for (int c = -1; c <= 1; c++) {
                    float cx = px + c * s * 0.07f;
                    canvas.drawLine(cx, py + s * 0.05f, cx + c * s * 0.02f, py + s * 0.18f, stroke);
                }
            }
        }
    }

    private void drawHead(Canvas canvas, float s, float t, float breath, float darkness,
                          boolean isHurt, float lunge, int furDark, int furMid, int furRim, float fade) {
        float hy = -s * 0.26f - breath * 0.8f - lunge * s * 0.06f;
        float earPin = (isHurt || lunge > 0.2f) ? 20f : 0f;

        // Pointed panther ears
        for (int side = -1; side <= 1; side += 2) {
            canvas.save();
            canvas.translate(side * s * 0.28f, hy - s * 0.24f);
            canvas.rotate(side * (16f + earPin));
            path.reset();
            path.moveTo(-s * 0.10f, s * 0.08f);
            path.quadTo(0f, -s * 0.20f, s * 0.10f, s * 0.08f);
            path.close();
            fill.setColor(furDark);
            canvas.drawPath(path, fill);
            // Subtle rim edge on ear
            stroke.setColor(Color.argb((int) (95 * fade), Color.red(furRim), Color.green(furRim), Color.blue(furRim)));
            stroke.setStrokeWidth(Math.max(1.5f, s * 0.016f));
            canvas.drawPath(path, stroke);
            canvas.restore();
        }

        // Sleek sculpted feline skull
        path.reset();
        path.moveTo(0f, hy - s * 0.34f);
        path.quadTo(s * 0.42f, hy - s * 0.28f, s * 0.36f, hy + s * 0.06f);
        path.quadTo(s * 0.20f, hy + s * 0.30f, 0f, hy + s * 0.32f);
        path.quadTo(-s * 0.20f, hy + s * 0.30f, -s * 0.36f, hy + s * 0.06f);
        path.quadTo(-s * 0.42f, hy - s * 0.28f, 0f, hy - s * 0.34f);
        path.close();

        fill.setShader(new RadialGradient(0f, hy - s * 0.12f, s * 0.46f,
            new int[] { furMid, furDark, Color.argb((int) (250 * fade), 5, 6, 10) },
            new float[] { 0f, 0.58f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawPath(path, fill);
        fill.setShader(null);

        // Subtle rim light across brow
        stroke.setColor(Color.argb((int) (90 * fade), Color.red(furRim), Color.green(furRim), Color.blue(furRim)));
        stroke.setStrokeWidth(Math.max(2f, s * 0.018f));
        canvas.drawArc(new RectF(-s * 0.34f, hy - s * 0.33f, s * 0.34f, hy + s * 0.10f), 205f, 130f, false, stroke);

        // Piercing glowing amber-gold cat eyes with slit pupils & tapetum eye-shine!
        boolean blink = !isHurt && lunge < 0.1f && (Math.sin(t * 1.15f) > 0.99f);
        float eyeY = hy - s * 0.05f;
        float eyeOff = s * 0.165f;
        float eyeGlow = 0.85f + darkness * 0.55f + lunge * 0.4f;

        if (!blink) {
            for (int side = -1; side <= 1; side += 2) {
                float ex = side * eyeOff;
                // Soft eye-shine bloom in darkness
                fill.setShader(new RadialGradient(ex, eyeY, s * 0.13f * eyeGlow,
                    Color.argb((int) Math.min(255, (125 + darkness * 115) * fade), 255, 196, 35),
                    Color.TRANSPARENT, Shader.TileMode.CLAMP));
                canvas.drawCircle(ex, eyeY, s * 0.13f * eyeGlow, fill);
                fill.setShader(null);

                // Almond feline iris
                canvas.save();
                canvas.translate(ex, eyeY);
                canvas.rotate(side * -14f);
                path.reset();
                path.moveTo(-s * 0.095f, 0f);
                path.quadTo(0f, -s * 0.068f, s * 0.095f, 0f);
                path.quadTo(0f, s * 0.062f, -s * 0.095f, 0f);
                path.close();
                fill.setColor(Color.argb((int) (250 * fade), 255, 204, 42));
                canvas.drawPath(path, fill);

                // Sharp vertical predator slit pupil
                float slitW = s * (lunge > 0.2f ? 0.026f : 0.016f);
                rect.set(-slitW, -s * 0.048f, slitW, s * 0.048f);
                fill.setColor(Color.argb((int) (255 * fade), 8, 6, 4));
                canvas.drawOval(rect, fill);

                // Glossy eye catchlight
                fill.setColor(Color.argb((int) (235 * fade), 255, 255, 240));
                canvas.drawCircle(-s * 0.028f, -s * 0.018f, s * 0.014f, fill);
                canvas.restore();
            }
        }

        // Nose & fangs on snarl/lunge
        fill.setColor(Color.argb((int) (220 * fade), 36, 32, 38));
        path.reset();
        path.moveTo(-s * 0.06f, hy + s * 0.10f);
        path.lineTo(s * 0.06f, hy + s * 0.10f);
        path.lineTo(0f, hy + s * 0.16f);
        path.close();
        canvas.drawPath(path, fill);

        if (isHurt || lunge > 0.25f) {
            fill.setColor(Color.argb((int) (240 * fade), 140, 22, 32));
            rect.set(-s * 0.11f, hy + s * 0.18f, s * 0.11f, hy + s * 0.29f);
            canvas.drawOval(rect, fill);

            // Sharp white fangs
            fill.setColor(Color.argb((int) (250 * fade), 250, 248, 240));
            for (int side = -1; side <= 1; side += 2) {
                path.reset();
                path.moveTo(side * s * 0.055f, hy + s * 0.19f);
                path.lineTo(side * s * 0.088f, hy + s * 0.19f);
                path.lineTo(side * s * 0.072f, hy + s * 0.27f);
                path.close();
                canvas.drawPath(path, fill);
            }
        }
    }

    @Override
    public void drawScreenEffect(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                                 int screenW, int screenH) {
        if (state.phase != GameState.Phase.PLAYING) return;

        // Subtle horizontal furniture-lock indicator line when panther perches on a real surface
        if (room.ledgeConfidence > 0.35f && state.goblinOnScreen) {
            float ly = room.ledgeScreenY * screenH;
            int a = (int) (Math.min(1f, room.ledgeConfidence) * 45);
            stroke.setColor(Color.argb(a, 255, 204, 60));
            stroke.setStrokeWidth(2.5f);
            canvas.drawLine(screenW * 0.25f, ly, screenW * 0.75f, ly, stroke);
        }

        // Dramatic claw-slash marks across the lens during a pounce!
        if (state.lungeTimer > 0.15f) {
            float slashAlpha = Math.min(1f, (state.lungeTimer - 0.15f) * 1.4f);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            for (int i = -1; i <= 1; i++) {
                float off = i * screenW * 0.085f;
                float x1 = screenW * 0.22f + off;
                float y1 = screenH * 0.26f + i * screenH * 0.03f;
                float x2 = screenW * 0.78f + off;
                float y2 = screenH * 0.66f + i * screenH * 0.03f;

                stroke.setColor(Color.argb((int) (slashAlpha * 110), 255, 90, 30));
                stroke.setStrokeWidth(screenW * 0.036f);
                canvas.drawLine(x1, y1, x2, y2, stroke);

                stroke.setColor(Color.argb((int) (slashAlpha * 230), 255, 235, 190));
                stroke.setStrokeWidth(screenW * 0.011f);
                canvas.drawLine(x1, y1, x2, y2, stroke);
            }
        }
    }
}
