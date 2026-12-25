package com.goblinking.ar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Smart Persona #4: "Павук-Мисливець" (Wall Crawler).
 * Presence technique: Procedural 8-leg alternating tetrapod gait with 2-segment articulated
 * joints and individual foot contact shadows (creates a strong crawling-on-surface illusion),
 * glossy room-lit chitin, 8 specular eyes, and a sudden silk-thread drop from the top of the screen.
 */
public class SpiderRenderer implements PersonaRenderer {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public SpiderRenderer() {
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
        boolean isHurt = state.hurtExprTimer > 0f;
        boolean isDefeated = state.phase == GameState.Phase.WAVE_CLEAR;
        float drop = state.lungeTimer > 0f ? (float) Math.sin(Math.min(1f, state.lungeTimer) * Math.PI) : 0f;
        float fade = isDefeated ? Math.max(0f, 1f - state.goblinDefeatFall * 0.85f) : 1f;
        if (fade <= 0.02f) return;

        float skitterX = (float) Math.sin(t * 7.5f) * size * 0.03f;
        float skitterY = (float) Math.cos(t * 9.0f) * size * 0.025f;
        float drawX = cx + skitterX + state.goblinKnockX;
        float drawY = cy + skitterY + state.goblinKnockY;
        float scaleBoost = 1.0f + drop * 0.48f;

        // Room-tinted specular highlight for glossy wet chitin
        int specR = Math.min(255, Math.max(80, (int) (145 + light * 80 + room.warmth * 35)));
        int specG = Math.min(255, Math.max(80, (int) (140 + light * 75 + room.warmth * 12)));
        int specB = Math.min(255, Math.max(85, (int) (155 + light * 75 - room.warmth * 30)));
        int chitinDark = Color.argb((int) (250 * fade), 11, 10, 14);
        int chitinMid = Color.argb((int) (245 * fade), (int) (28 + light * 24), (int) (24 + light * 20), (int) (34 + light * 22));

        // 1. Glistening vertical silk thread from top of screen when dropping/ambushing!
        if (drop > 0.05f || state.phase == GameState.Phase.TITLE) {
            float threadAlpha = (state.phase == GameState.Phase.TITLE ? 0.35f : drop * 0.85f) * fade;
            stroke.setColor(Color.argb((int) (threadAlpha * 210), 235, 240, 250));
            stroke.setStrokeWidth(Math.max(1.5f, size * 0.012f));
            canvas.drawLine(drawX, 0f, drawX, drawY - size * 0.35f, stroke);
        }

        canvas.save();
        canvas.translate(drawX, drawY);
        canvas.scale(scaleBoost, scaleBoost);
        float bodyTilt = (float) Math.sin(t * 3.8f) * 6f + (isHurt ? (float) Math.sin(t * 50f) * 14f : 0f);
        canvas.rotate(bodyTilt);

        // 2. Soft surface contact shadow directly beneath body (anchors spider to the wall/lens!)
        float shadowAlpha = (0.35f + light * 0.42f) * fade;
        fill.setShader(new RadialGradient(size * 0.05f, size * 0.14f, size * 0.72f,
            Color.argb((int) (shadowAlpha * 160), 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawCircle(size * 0.05f, size * 0.14f, size * 0.72f, fill);
        fill.setShader(null);

        // 3. Procedural 8 jointed stepping legs with individual foot contact shadows!
        drawArticulatedLegs(canvas, size, t, shadowAlpha, chitinDark, chitinMid, specR, specG, specB, isHurt, fade);

        // 4. Sculpted glossy abdomen (upper rear) with subtle crimson hourglass marking
        drawAbdomen(canvas, size, chitinDark, chitinMid, specR, specG, specB, fade);

        // 5. Cephalothorax (head-chest), twitching pedipalps & 8 glistening specular eyes!
        drawHeadAndEyes(canvas, size, t, chitinDark, chitinMid, specR, specG, specB, isHurt, drop, fade);

        canvas.restore();
    }

    private void drawArticulatedLegs(Canvas canvas, float s, float t, float shadowAlpha,
                                     int chitinDark, int chitinMid, int sr, int sg, int sb,
                                     boolean isHurt, float fade) {
        // 4 legs per side, alternating tetrapod gait phases
        float[] baseAngles = { -58f, -22f, 18f, 56f };
        float[] legLengths = { 1.05f, 0.96f, 0.94f, 1.10f };

        float speed = isHurt ? 22f : 9.5f;
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                // Alternating gait: opposite sides & adjacent legs out of phase
                float phase = t * speed + i * 1.65f + (side > 0 ? 0f : 3.14159f);
                float stride = (float) Math.sin(phase) * s * 0.14f;
                float lift = Math.max(0f, (float) Math.cos(phase)) * s * 0.08f;

                float angRad = (float) Math.toRadians(baseAngles[i]);
                float len = s * legLengths[i];

                // Coxa (body attachment)
                float ax = side * s * 0.15f;
                float ay = (i - 1.5f) * s * 0.09f;

                // Elevated sharp knee joint (femur rises outward & slightly up)
                float kx = side * (s * 0.48f + (float) Math.cos(angRad) * len * 0.34f);
                float ky = ay + (float) Math.sin(angRad) * len * 0.32f - s * 0.24f - lift;

                // Planted foot tip (tarsus reaches outward onto the surface)
                float fx = side * (s * 0.62f + (float) Math.cos(angRad) * len * 0.56f);
                float fy = ay + (float) Math.sin(angRad) * len * 0.72f + stride;

                // Individual foot contact shadow on the surface!
                float footShadowScale = 1f - (lift / (s * 0.12f)) * 0.45f;
                fill.setColor(Color.argb((int) (shadowAlpha * 145 * footShadowScale), 0, 0, 0));
                canvas.drawOval(fx - s * 0.07f, fy - s * 0.03f, fx + s * 0.07f, fy + s * 0.05f, fill);

                // Soft leg shadow underneath
                stroke.setColor(Color.argb((int) (shadowAlpha * 75), 0, 0, 0));
                stroke.setStrokeWidth(Math.max(2.5f, s * 0.048f));
                canvas.drawLine(ax + s * 0.04f, ay + s * 0.08f, kx + s * 0.06f, ky + s * 0.14f, stroke);
                canvas.drawLine(kx + s * 0.06f, ky + s * 0.14f, fx, fy + s * 0.03f, stroke);

                // Femur (thick upper segment)
                stroke.setColor(chitinDark);
                stroke.setStrokeWidth(Math.max(3f, s * 0.056f));
                canvas.drawLine(ax, ay, kx, ky, stroke);

                // Tibia/tarsus (tapered sharp lower segment)
                stroke.setStrokeWidth(Math.max(2f, s * 0.036f));
                canvas.drawLine(kx, ky, fx, fy, stroke);

                // Subtle glossy chitin highlight along femur
                stroke.setColor(Color.argb((int) (85 * fade), sr, sg, sb));
                stroke.setStrokeWidth(Math.max(1.2f, s * 0.013f));
                canvas.drawLine(ax, ay - s * 0.01f, kx, ky - s * 0.01f, stroke);

                // Joint knuckle dot
                fill.setColor(chitinMid);
                canvas.drawCircle(kx, ky, s * 0.032f, fill);
            }
        }
    }

    private void drawAbdomen(Canvas canvas, float s, int chitinDark, int chitinMid,
                             int sr, int sg, int sb, float fade) {
        rect.set(-s * 0.34f, -s * 0.68f, s * 0.34f, -s * 0.02f);
        fill.setShader(new RadialGradient(-s * 0.08f, -s * 0.44f, s * 0.42f,
            new int[] { chitinMid, chitinDark, Color.argb((int) (255 * fade), 4, 4, 7) },
            new float[] { 0f, 0.58f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawOval(rect, fill);
        fill.setShader(null);

        // Subtle crimson warning hourglass marking on back
        fill.setColor(Color.argb((int) (185 * fade), 195, 22, 34));
        path.reset();
        path.moveTo(-s * 0.09f, -s * 0.48f);
        path.lineTo(s * 0.09f, -s * 0.48f);
        path.lineTo(0f, -s * 0.34f);
        path.lineTo(s * 0.08f, -s * 0.21f);
        path.lineTo(-s * 0.08f, -s * 0.21f);
        path.lineTo(0f, -s * 0.34f);
        path.close();
        canvas.drawPath(path, fill);

        // Wet glossy specular sheen on carapace
        fill.setColor(Color.argb((int) (75 * fade), sr, sg, sb));
        rect.set(-s * 0.20f, -s * 0.58f, -s * 0.04f, -s * 0.38f);
        canvas.drawOval(rect, fill);
    }

    private void drawHeadAndEyes(Canvas canvas, float s, float t, int chitinDark, int chitinMid,
                                 int sr, int sg, int sb, boolean isHurt, float drop, float fade) {
        // Cephalothorax
        rect.set(-s * 0.24f, -s * 0.08f, s * 0.24f, s * 0.34f);
        fill.setShader(new RadialGradient(-s * 0.05f, s * 0.08f, s * 0.28f,
            chitinMid, chitinDark, Shader.TileMode.CLAMP));
        canvas.drawOval(rect, fill);
        fill.setShader(null);

        // Twitching fangs / pedipalps
        float fangTwitch = (float) Math.sin(t * (isHurt ? 35f : 11f)) * s * 0.03f;
        stroke.setColor(chitinDark);
        stroke.setStrokeWidth(Math.max(2.5f, s * 0.04f));
        canvas.drawLine(-s * 0.11f, s * 0.28f, -s * 0.07f + fangTwitch, s * 0.44f, stroke);
        canvas.drawLine(s * 0.11f, s * 0.28f, s * 0.07f - fangTwitch, s * 0.44f, stroke);

        // 8 glistening dark-ruby eyes with sharp room-light catchlights!
        int eyeCore = (isHurt || drop > 0.3f)
            ? Color.argb((int) (255 * fade), 255, 45, 55)
            : Color.argb((int) (255 * fade), 185, 20, 32);

        // 2 large central eyes
        drawGlossyEye(canvas, -s * 0.065f, s * 0.22f, s * 0.046f, eyeCore, sr, sg, sb, fade);
        drawGlossyEye(canvas, s * 0.065f, s * 0.22f, s * 0.046f, eyeCore, sr, sg, sb, fade);

        // 6 smaller flanking eyes
        drawGlossyEye(canvas, -s * 0.145f, s * 0.19f, s * 0.028f, eyeCore, sr, sg, sb, fade);
        drawGlossyEye(canvas, s * 0.145f, s * 0.19f, s * 0.028f, eyeCore, sr, sg, sb, fade);
        drawGlossyEye(canvas, -s * 0.11f, s * 0.135f, s * 0.022f, eyeCore, sr, sg, sb, fade);
        drawGlossyEye(canvas, s * 0.11f, s * 0.135f, s * 0.022f, eyeCore, sr, sg, sb, fade);
        drawGlossyEye(canvas, -s * 0.04f, s * 0.145f, s * 0.019f, eyeCore, sr, sg, sb, fade);
        drawGlossyEye(canvas, s * 0.04f, s * 0.145f, s * 0.019f, eyeCore, sr, sg, sb, fade);
    }

    private void drawGlossyEye(Canvas canvas, float ex, float ey, float r, int eyeCore,
                               int sr, int sg, int sb, float fade) {
        fill.setColor(eyeCore);
        canvas.drawCircle(ex, ey, r, fill);
        fill.setColor(Color.argb((int) (240 * fade), Math.min(255, sr + 70), Math.min(255, sg + 70), Math.min(255, sb + 70)));
        canvas.drawCircle(ex - r * 0.32f, ey - r * 0.32f, r * 0.36f, fill);
    }

    @Override
    public void drawScreenEffect(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                                 int screenW, int screenH) {
        if (state.phase != GameState.Phase.PLAYING) return;
        float proximity = Math.max(0f, 1.1f - state.goblinDistance);
        float drop = state.lungeTimer > 0f ? (float) Math.sin(Math.min(1f, state.lungeTimer) * Math.PI) : 0f;
        float webAlpha = Math.min(1f, proximity * 0.45f + drop * 0.75f);
        if (webAlpha <= 0.08f) return;

        // Subtle translucent silk web strands in top screen corners
        stroke.setColor(Color.argb((int) (webAlpha * 95), 235, 240, 250));
        stroke.setStrokeWidth(2f);
        float sz = screenW * 0.28f;
        for (int i = 1; i <= 3; i++) {
            float r = sz * (i / 3f);
            canvas.drawArc(-r, -r, r, r, 0f, 90f, false, stroke);
            canvas.drawArc(screenW - r, -r, screenW + r, r, 90f, 90f, false, stroke);
        }
        canvas.drawLine(0f, 0f, sz * 0.85f, sz * 0.45f, stroke);
        canvas.drawLine(0f, 0f, sz * 0.45f, sz * 0.85f, stroke);
        canvas.drawLine(screenW, 0f, screenW - sz * 0.85f, sz * 0.45f, stroke);
        canvas.drawLine(screenW, 0f, screenW - sz * 0.45f, sz * 0.85f, stroke);

        // Biting mandibles / fangs lunging in on 2D spider attack
        if (drop > 0.12f) {
            int jawA = (int) (Math.min(1f, drop * 1.2f) * 235f);
            float reachY = screenH * 0.28f * drop;
            float tipInX = screenW * 0.22f * drop;
            for (int side = -1; side <= 1; side += 2) {
                float bx = (side < 0) ? screenW * 0.06f : screenW * 0.94f;
                float tipX = screenW * 0.5f + side * (screenW * 0.44f - tipInX);
                path.reset();
                path.moveTo(bx - side * screenW * 0.16f, -screenH * 0.03f);
                path.quadTo(bx - side * screenW * 0.04f, reachY * 0.7f, tipX, reachY);
                path.quadTo(bx + side * screenW * 0.14f, reachY * 0.4f, bx + side * screenW * 0.20f, -screenH * 0.03f);
                path.close();
                fill.setColor(Color.argb(jawA, 16, 10, 18));
                canvas.drawPath(path, fill);
                stroke.setColor(Color.argb((int) (jawA * 0.75f), 195, 30, 42));
                stroke.setStrokeWidth(Math.max(2f, screenW * 0.006f));
                canvas.drawPath(path, stroke);
                fill.setColor(Color.argb(jawA, 220, 26, 38));
                canvas.drawCircle(tipX, reachY + screenH * 0.005f, screenW * 0.014f * drop, fill);
            }
        }
    }
}
