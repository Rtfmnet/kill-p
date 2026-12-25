package com.goblinking.ar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import java.util.Arrays;

/**
 * Smart Persona #3: "Кібер-Око 3D" (AR Sentinel 3D).
 * Presence technique: True 3D perspective projection (icosahedron armored core + 3D gimbal rings,
 * Painter's algorithm depth sorting, Lambertian shading matched to room light & warmth),
 * real-time gyro perspective angle response, volumetric laser scan cone, and alert lock-on
 * triggered by rapid player head/phone movement.
 */
public class DroneRenderer implements PersonaRenderer {

    private static final float PHI = 1.6180339f;

    private final float[][] baseVerts;
    private final int[][] faces = {
        {0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11},
        {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6}, {7, 1, 8},
        {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8}, {3, 8, 9},
        {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}
    };

    private final float[][] transformed = new float[12][3];
    private final float[] faceDepths = new float[20];
    private final Integer[] faceOrder = new Integer[20];
    private final float[] lightDir = { 0.42f, -0.58f, -0.69f };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public DroneRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeCap(Paint.Cap.ROUND);

        float[][] raw = {
            {-1, PHI, 0}, {1, PHI, 0}, {-1, -PHI, 0}, {1, -PHI, 0},
            {0, -1, PHI}, {0, 1, PHI}, {0, -1, -PHI}, {0, 1, -PHI},
            {PHI, 0, -1}, {PHI, 0, 1}, {-PHI, 0, -1}, {-PHI, 0, 1}
        };
        baseVerts = new float[12][3];
        for (int i = 0; i < 12; i++) {
            float len = (float) Math.sqrt(raw[i][0] * raw[i][0] + raw[i][1] * raw[i][1] + raw[i][2] * raw[i][2]);
            baseVerts[i][0] = raw[i][0] / len;
            baseVerts[i][1] = raw[i][1] / len;
            baseVerts[i][2] = raw[i][2] / len;
        }
        for (int i = 0; i < 20; i++) {
            faceOrder[i] = i;
        }
    }

    @Override
    public void draw(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                     float cx, float cy, float size) {
        if (size <= 4f) return;

        float t = state.time;
        float light = room.ambientLight;
        boolean isHurt = state.hurtExprTimer > 0f;
        boolean isDefeated = state.phase == GameState.Phase.WAVE_CLEAR;
        float alert = Math.max(state.alertLevel, isHurt ? 1f : 0f);
        float fade = isDefeated ? Math.max(0f, 1f - state.goblinDefeatFall * 0.85f) : 1f;
        if (fade <= 0.02f) return;

        float hoverY = (float) Math.sin(t * 3.1f) * size * 0.07f;
        float drawX = cx + state.goblinKnockX;
        float drawY = cy + hoverY + state.goblinKnockY;

        // Relative viewing angle gives TRUE 3D parallax as player rotates around the drone!
        float relYawRad = (float) Math.toRadians(GameState.normalizeAngle(state.goblinYaw - state.playerYaw)) * 0.85f;
        float relPitchRad = (float) Math.toRadians(state.goblinPitch - state.playerPitch) * 0.7f;
        float rotY = t * 0.65f - relYawRad + (isDefeated ? state.goblinDefeatSpin * 0.04f : 0f);
        float rotX = (float) Math.sin(t * 0.8f) * 0.25f + relPitchRad;

        int accentR = (int) (0 + alert * 255);
        int accentG = (int) (229 * (1f - alert) + 45 * alert);
        int accentB = (int) (255 * (1f - alert) + 60 * alert);

        // 1. Volumetric laser scan cone projected into the real room!
        drawScanCone(canvas, drawX, drawY, size, t, accentR, accentG, accentB, fade * (0.65f + (1f - light) * 0.35f));

        // 2. Soft floating thruster shadow below
        fill.setShader(new RadialGradient(drawX, drawY + size * 0.92f, size * 0.62f,
            Color.argb((int) ((55 + light * 65) * fade), 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawOval(drawX - size * 0.58f, drawY + size * 0.80f, drawX + size * 0.58f, drawY + size * 1.04f, fill);
        fill.setShader(null);

        // 3. Back half of 3D perspective gimbal rings
        drawGimbalRing3D(canvas, drawX, drawY, size * 0.78f, t * 1.4f, 0.55f, accentR, accentG, accentB, fade, true);
        drawGimbalRing3D(canvas, drawX, drawY, size * 0.96f, -t * 0.9f, -0.75f, accentR, accentG, accentB, fade, true);

        // 4. Transform 3D icosahedron vertices
        float cosY = (float) Math.cos(rotY);
        float sinY = (float) Math.sin(rotY);
        float cosX = (float) Math.cos(rotX);
        float sinX = (float) Math.sin(rotX);
        float camDist = 3.4f;
        float fov = size * 1.75f;

        for (int i = 0; i < 12; i++) {
            float vx = baseVerts[i][0];
            float vy = baseVerts[i][1];
            float vz = baseVerts[i][2];

            float x1 = vx * cosY + vz * sinY;
            float z1 = -vx * sinY + vz * cosY;
            float y2 = vy * cosX - z1 * sinX;
            float z2 = vy * sinX + z1 * cosX;

            transformed[i][0] = x1;
            transformed[i][1] = y2;
            transformed[i][2] = z2 + camDist;
        }

        for (int f = 0; f < 20; f++) {
            int[] tri = faces[f];
            faceDepths[f] = (transformed[tri[0]][2] + transformed[tri[1]][2] + transformed[tri[2]][2]) / 3f;
        }
        Arrays.sort(faceOrder, (a, b) -> Float.compare(faceDepths[b], faceDepths[a]));

        // Metallic titanium base tinted by real room warmth & brightness
        float baseR = 54 + room.warmth * 16;
        float baseG = 64 + room.warmth * 8;
        float baseB = 82 - room.warmth * 14;

        // 5. Render depth-sorted 3D faces with Lambertian lighting
        stroke.setStrokeWidth(Math.max(1.5f, size * 0.014f));
        for (int idx = 0; idx < 20; idx++) {
            int f = faceOrder[idx];
            int[] tri = faces[f];
            float[] v0 = transformed[tri[0]];
            float[] v1 = transformed[tri[1]];
            float[] v2 = transformed[tri[2]];

            // Surface normal via cross product
            float ax = v1[0] - v0[0], ay = v1[1] - v0[1], az = v1[2] - v0[2];
            float bx = v2[0] - v0[0], by = v2[1] - v0[1], bz = v2[2] - v0[2];
            float nx = ay * bz - az * by;
            float ny = az * bx - ax * bz;
            float nz = ax * by - ay * bx;
            float nLen = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 0.0001f) {
                nx /= nLen;
                ny /= nLen;
                nz /= nLen;
            }
            // Backface culling (camera sits at -Z looking towards +Z)
            if (nz > 0.15f) continue;

            float dot = Math.max(0.18f, nx * lightDir[0] + ny * lightDir[1] + nz * lightDir[2]);
            float shade = (0.35f + light * 0.65f) * (0.45f + dot * 0.95f);

            int r = Math.min(255, Math.max(12, (int) (baseR * shade)));
            int g = Math.min(255, Math.max(16, (int) (baseG * shade)));
            int b = Math.min(255, Math.max(22, (int) (baseB * shade)));

            float sx0 = drawX + (v0[0] / v0[2]) * fov;
            float sy0 = drawY + (v0[1] / v0[2]) * fov;
            float sx1 = drawX + (v1[0] / v1[2]) * fov;
            float sy1 = drawY + (v1[1] / v1[2]) * fov;
            float sx2 = drawX + (v2[0] / v2[2]) * fov;
            float sy2 = drawY + (v2[1] / v2[2]) * fov;

            path.reset();
            path.moveTo(sx0, sy0);
            path.lineTo(sx1, sy1);
            path.lineTo(sx2, sy2);
            path.close();

            fill.setColor(Color.argb((int) (245 * fade), r, g, b));
            canvas.drawPath(path, fill);

            stroke.setColor(Color.argb((int) ((75 + alert * 95) * fade), accentR, accentG, accentB));
            canvas.drawPath(path, stroke);
        }

        // 6. Central holographic optical camera iris locked onto player
        drawOpticalEye(canvas, drawX, drawY, size, t, accentR, accentG, accentB, alert, fade);

        // 7. Front half of 3D perspective gimbal rings
        drawGimbalRing3D(canvas, drawX, drawY, size * 0.78f, t * 1.4f, 0.55f, accentR, accentG, accentB, fade, false);
        drawGimbalRing3D(canvas, drawX, drawY, size * 0.96f, -t * 0.9f, -0.75f, accentR, accentG, accentB, fade, false);

        // 8. Electric glitch arcs when hit!
        if (isHurt) {
            stroke.setColor(Color.argb(235, 130, 245, 255));
            stroke.setStrokeWidth(Math.max(2.5f, size * 0.024f));
            for (int i = 0; i < 4; i++) {
                float a = t * 35f + i * 1.57f;
                float x1 = drawX + (float) Math.cos(a) * size * 0.35f;
                float y1 = drawY + (float) Math.sin(a) * size * 0.35f;
                float x2 = drawX + (float) Math.cos(a + 0.3f) * size * 0.72f;
                float y2 = drawY + (float) Math.sin(a + 0.3f) * size * 0.72f;
                float x3 = drawX + (float) Math.cos(a - 0.1f) * size * 1.05f;
                float y3 = drawY + (float) Math.sin(a - 0.1f) * size * 1.05f;
                canvas.drawLine(x1, y1, x2, y2, stroke);
                canvas.drawLine(x2, y2, x3, y3, stroke);
            }
        }
    }

    private void drawGimbalRing3D(Canvas canvas, float cx, float cy, float radius,
                                  float spin, float tiltX, int ar, int ag, int ab, float fade, boolean backHalf) {
        int segs = 28;
        float cosS = (float) Math.cos(spin);
        float sinS = (float) Math.sin(spin);
        float cosT = (float) Math.cos(tiltX);
        float sinT = (float) Math.sin(tiltX);
        float camDist = 3.4f;
        float fov = radius * 2.5f;

        stroke.setStrokeWidth(Math.max(2f, radius * 0.042f));
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);

            float x0 = (float) Math.cos(a0), y0 = (float) Math.sin(a0), z0 = 0f;
            float x1 = (float) Math.cos(a1), y1 = (float) Math.sin(a1), z1 = 0f;

            // Tilt around X then spin around Y
            float ty0 = y0 * cosT - z0 * sinT, tz0 = y0 * sinT + z0 * cosT;
            float rx0 = x0 * cosS + tz0 * sinS, rz0 = -x0 * sinS + tz0 * cosS;

            float ty1 = y1 * cosT - z1 * sinT, tz1 = y1 * sinT + z1 * cosT;
            float rx1 = x1 * cosS + tz1 * sinS, rz1 = -x1 * sinS + tz1 * cosS;

            boolean isBack = ((rz0 + rz1) * 0.5f) > 0f;
            if (isBack != backHalf) continue;

            float px0 = cx + (rx0 / (rz0 + camDist)) * fov;
            float py0 = cy + (ty0 / (rz0 + camDist)) * fov;
            float px1 = cx + (rx1 / (rz1 + camDist)) * fov;
            float py1 = cy + (ty1 / (rz1 + camDist)) * fov;

            int alpha = (int) ((backHalf ? 90 : 215) * fade);
            stroke.setColor(Color.argb(alpha, ar, ag, ab));
            canvas.drawLine(px0, py0, px1, py1, stroke);
        }
    }

    private void drawOpticalEye(Canvas canvas, float cx, float cy, float s, float t,
                                int ar, int ag, int ab, float alert, float fade) {
        float irisR = s * (0.21f + (float) Math.sin(t * 5.2f) * 0.015f + alert * 0.04f);
        // Dark metallic lens housing
        fill.setColor(Color.argb((int) (245 * fade), 10, 14, 20));
        canvas.drawCircle(cx, cy, s * 0.27f, fill);

        // Volumetric iris glow
        fill.setShader(new RadialGradient(cx, cy, irisR * 1.6f,
            new int[] {
                Color.argb((int) (255 * fade), 240, 255, 255),
                Color.argb((int) (220 * fade), ar, ag, ab),
                Color.TRANSPARENT
            },
            new float[] { 0.15f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, irisR * 1.6f, fill);
        fill.setShader(null);

        // Aperture ring
        stroke.setColor(Color.argb((int) (220 * fade), ar, ag, ab));
        stroke.setStrokeWidth(Math.max(2f, s * 0.022f));
        canvas.drawCircle(cx, cy, s * 0.27f, stroke);
    }

    private void drawScanCone(Canvas canvas, float cx, float cy, float s, float t,
                              int ar, int ag, int ab, float alpha) {
        float sweep = (float) Math.sin(t * 2.1f) * s * 0.75f;
        float coneLen = s * 2.1f;
        float spread = s * 0.95f;

        path.reset();
        path.moveTo(cx, cy);
        path.lineTo(cx + sweep - spread, cy + coneLen);
        path.lineTo(cx + sweep + spread, cy + coneLen);
        path.close();

        fill.setShader(new LinearGradient(cx, cy, cx + sweep, cy + coneLen,
            Color.argb((int) (alpha * 115), ar, ag, ab),
            Color.argb(0, ar, ag, ab), Shader.TileMode.CLAMP));
        canvas.drawPath(path, fill);
        fill.setShader(null);

        // Bright sweeping laser line across the bottom of the scan cone
        float scanFrac = (t * 0.85f) % 1.0f;
        float ly = cy + coneLen * (0.25f + scanFrac * 0.70f);
        float halfW = spread * (0.25f + scanFrac * 0.70f);
        float lx = cx + sweep * (0.25f + scanFrac * 0.70f);
        stroke.setColor(Color.argb((int) (alpha * 185 * (1f - scanFrac)), ar, ag, ab));
        stroke.setStrokeWidth(3f);
        canvas.drawLine(lx - halfW, ly, lx + halfW, ly, stroke);
    }

    @Override
    public void drawScreenEffect(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                                 int screenW, int screenH) {
        if (state.phase != GameState.Phase.PLAYING) return;
        float alert = state.alertLevel;
        if (alert <= 0.15f) return;

        // Red AR alert corner brackets when player moves fast and triggers Sentinel lock-on!
        int a = (int) (Math.min(1f, alert) * 180);
        stroke.setColor(Color.argb(a, 255, 50, 70));
        stroke.setStrokeWidth(5f);
        float m = screenW * 0.06f;
        float len = screenW * 0.09f;
        float top = screenH * 0.14f;
        float bot = screenH * 0.80f;

        canvas.drawLine(m, top, m + len, top, stroke);
        canvas.drawLine(m, top, m, top + len, stroke);
        canvas.drawLine(screenW - m, top, screenW - m - len, top, stroke);
        canvas.drawLine(screenW - m, top, screenW - m, top + len, stroke);
        canvas.drawLine(m, bot, m + len, bot, stroke);
        canvas.drawLine(m, bot, m, bot - len, stroke);
        canvas.drawLine(screenW - m, bot, screenW - m - len, bot, stroke);
        canvas.drawLine(screenW - m, bot, screenW - m, bot - len, stroke);

        // Singularity vortex + warp rings on high alert in 2D
        if (alert > 0.35f) {
            float p = Math.min(1f, (alert - 0.35f) / 0.65f);
            float cx = screenW * 0.5f;
            float cy = screenH * 0.44f;
            float holeR = screenW * 0.20f * p;
            fill.setColor(Color.argb((int) (p * 185f), 4, 2, 12));
            canvas.drawCircle(cx, cy, holeR * 0.78f, fill);
            stroke.setColor(Color.argb((int) (p * 220f), 0, 235, 255));
            stroke.setStrokeWidth(Math.max(2f, screenW * 0.008f));
            canvas.drawCircle(cx, cy, holeR * 0.82f, stroke);
            stroke.setColor(Color.argb((int) (p * 195f), 255, 58, 120));
            stroke.setStrokeWidth(Math.max(2f, screenW * 0.006f));
            rect.set(cx - holeR * 1.45f, cy - holeR * 0.45f, cx + holeR * 1.45f, cy + holeR * 0.45f);
            canvas.save();
            canvas.rotate(state.time * 95f, cx, cy);
            canvas.drawOval(rect, stroke);
            canvas.restore();
        }
    }
}
