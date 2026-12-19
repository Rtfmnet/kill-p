package com.goblinking.ar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

/**
 * Renders the 4 comical weapons (icons & flying projectiles), splat/confetti particles,
 * and comic floating impact texts.
 */
public class WeaponRenderer {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public WeaponRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void drawWeaponIcon(Canvas canvas, GameState.Weapon weapon, float cx, float cy, float size) {
        canvas.save();
        canvas.translate(cx, cy);
        switch (weapon) {
            case CAKE:
                drawCake(canvas, size);
                break;
            case SLIPPER:
                drawSlipper(canvas, size);
                break;
            case TOMATO:
                drawTomato(canvas, size);
                break;
            case CONFETTI:
                drawConfettiCannon(canvas, size);
                break;
        }
        canvas.restore();
    }

    public void drawProjectile(Canvas canvas, GameState.Projectile p, float screenW) {
        float t = p.t;
        // Parabolic 3D throw arc from bottom of screen to target
        float x = p.startX + (p.targetX - p.startX) * t;
        float arcHeight = screenW * (p.weapon == GameState.Weapon.CONFETTI ? 0.14f : 0.30f);
        float y = p.startY + (p.targetY - p.startY) * t - (float) Math.sin(t * Math.PI) * arcHeight;
        float scale = (1.55f - t * 0.85f) * (screenW * 0.085f);

        canvas.save();
        canvas.translate(x, y);
        if (p.weapon == GameState.Weapon.CONFETTI) {
            canvas.rotate(p.spin * 0.2f);
        } else {
            canvas.rotate(p.spin);
        }
        drawWeaponIcon(canvas, p.weapon, 0f, 0f, scale);
        canvas.restore();
    }

    public void drawParticles(Canvas canvas, GameState state) {
        for (int i = 0; i < state.particles.size(); i++) {
            GameState.Particle pt = state.particles.get(i);
            float alpha = Math.max(0f, Math.min(1f, pt.life / pt.maxLife));
            int a = (int) (alpha * 255f);
            fill.setColor(Color.argb(a, Color.red(pt.color), Color.green(pt.color), Color.blue(pt.color)));

            canvas.save();
            canvas.translate(pt.x, pt.y);
            canvas.rotate(pt.angle);
            switch (pt.shape) {
                case 0: // frosting / juice circle
                    canvas.drawCircle(0f, 0f, pt.size, fill);
                    break;
                case 1: // confetti strip
                    rect.set(-pt.size, -pt.size * 0.45f, pt.size, pt.size * 0.45f);
                    canvas.drawRect(rect, fill);
                    break;
                case 2: // chicken feather
                    rect.set(-pt.size * 1.2f, -pt.size * 0.4f, pt.size * 1.2f, pt.size * 0.4f);
                    canvas.drawOval(rect, fill);
                    break;
                case 3: // comic star
                    drawMiniStar(canvas, pt.size);
                    break;
                default:
                    canvas.drawCircle(0f, 0f, pt.size, fill);
                    break;
            }
            canvas.restore();
        }
    }

    public void drawFloatingTexts(Canvas canvas, GameState state) {
        for (int i = 0; i < state.floatingTexts.size(); i++) {
            GameState.FloatingText ft = state.floatingTexts.get(i);
            float alpha = Math.max(0f, Math.min(1f, ft.life / (ft.maxLife * 0.65f)));
            int a = (int) (alpha * 255f);
            textPaint.setTextSize(ft.scale);

            stroke.setColor(Color.argb(a, 30, 15, 45));
            stroke.setStrokeWidth(Math.max(5f, ft.scale * 0.16f));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setTextAlign(Paint.Align.CENTER);
            stroke.setTextSize(ft.scale);
            stroke.setTypeface(textPaint.getTypeface());
            canvas.drawText(ft.text, ft.x, ft.y, stroke);

            textPaint.setColor(Color.argb(a, Color.red(ft.color), Color.green(ft.color), Color.blue(ft.color)));
            canvas.drawText(ft.text, ft.x, ft.y, textPaint);
        }
        stroke.setStyle(Paint.Style.STROKE);
    }

    private void drawCake(Canvas canvas, float r) {
        float ol = Math.max(2f, r * 0.09f);
        stroke.setStrokeWidth(ol);
        stroke.setColor(0xFF5D3A1A);

        // Sponge base
        rect.set(-r * 0.85f, -r * 0.12f, r * 0.85f, r * 0.62f);
        fill.setColor(0xFFF4C078);
        canvas.drawRoundRect(rect, r * 0.18f, r * 0.18f, fill);
        canvas.drawRoundRect(rect, r * 0.18f, r * 0.18f, stroke);

        // Pink cream middle stripe
        fill.setColor(0xFFFF7EB6);
        canvas.drawRect(-r * 0.80f, r * 0.22f, r * 0.80f, r * 0.36f, fill);

        // Fluffy white frosting top with drips
        path.reset();
        path.moveTo(-r * 0.88f, -r * 0.05f);
        path.quadTo(-r * 0.88f, -r * 0.45f, 0f, -r * 0.45f);
        path.quadTo(r * 0.88f, -r * 0.45f, r * 0.88f, -r * 0.05f);
        path.quadTo(r * 0.62f, r * 0.22f, r * 0.40f, r * 0.02f);
        path.quadTo(r * 0.18f, r * 0.26f, -r * 0.05f, r * 0.02f);
        path.quadTo(-r * 0.35f, r * 0.28f, -r * 0.60f, r * 0.04f);
        path.close();
        fill.setColor(0xFFFFF8F2);
        canvas.drawPath(path, fill);
        stroke.setColor(0xFF8C4A6E);
        canvas.drawPath(path, stroke);

        // Bright red cherry on top
        fill.setColor(0xFFE53935);
        canvas.drawCircle(0f, -r * 0.56f, r * 0.23f, fill);
        stroke.setColor(0xFF7F0000);
        canvas.drawCircle(0f, -r * 0.56f, r * 0.23f, stroke);
        fill.setColor(Color.WHITE);
        canvas.drawCircle(-r * 0.07f, -r * 0.63f, r * 0.06f, fill);
    }

    private void drawSlipper(Canvas canvas, float r) {
        float ol = Math.max(2f, r * 0.09f);
        canvas.rotate(-22f);
        // Sole
        rect.set(-r * 0.92f, -r * 0.36f, r * 0.92f, r * 0.38f);
        fill.setColor(0xFF1E88E5);
        canvas.drawRoundRect(rect, r * 0.38f, r * 0.38f, fill);
        stroke.setColor(0xFF0D47A1);
        stroke.setStrokeWidth(ol);
        canvas.drawRoundRect(rect, r * 0.38f, r * 0.38f, stroke);

        // Inner soft footbed
        rect.set(-r * 0.76f, -r * 0.24f, r * 0.76f, r * 0.24f);
        fill.setColor(0xFF90CAF9);
        canvas.drawRoundRect(rect, r * 0.24f, r * 0.24f, fill);

        // Cozy yellow slipper strap
        rect.set(-r * 0.28f, -r * 0.42f, r * 0.38f, r * 0.42f);
        fill.setColor(0xFFFFD54F);
        canvas.drawRoundRect(rect, r * 0.26f, r * 0.26f, fill);
        stroke.setColor(0xFFE65100);
        canvas.drawRoundRect(rect, r * 0.26f, r * 0.26f, stroke);

        // Cute stripe on strap
        fill.setColor(0xFFFFFFFF);
        canvas.drawRect(-r * 0.06f, -r * 0.36f, r * 0.10f, r * 0.36f, fill);
    }

    private void drawTomato(Canvas canvas, float r) {
        float ol = Math.max(2f, r * 0.09f);
        // Red juicy tomato body
        rect.set(-r * 0.78f, -r * 0.62f, r * 0.78f, r * 0.74f);
        fill.setColor(0xFFE53935);
        canvas.drawOval(rect, fill);
        stroke.setColor(0xFF7F0000);
        stroke.setStrokeWidth(ol);
        canvas.drawOval(rect, stroke);

        // Glossy highlight
        fill.setColor(Color.argb(140, 255, 220, 220));
        rect.set(-r * 0.50f, -r * 0.38f, -r * 0.12f, -r * 0.05f);
        canvas.drawOval(rect, fill);

        // Green leafy stem star
        fill.setColor(0xFF43A047);
        stroke.setColor(0xFF1B5E20);
        stroke.setStrokeWidth(ol * 0.65f);
        path.reset();
        path.moveTo(0f, -r * 0.85f);
        path.lineTo(r * 0.18f, -r * 0.55f);
        path.lineTo(r * 0.48f, -r * 0.62f);
        path.lineTo(r * 0.22f, -r * 0.38f);
        path.lineTo(0f, -r * 0.50f);
        path.lineTo(-r * 0.24f, -r * 0.38f);
        path.lineTo(-r * 0.48f, -r * 0.62f);
        path.lineTo(-r * 0.18f, -r * 0.55f);
        path.close();
        canvas.drawPath(path, fill);
        canvas.drawPath(path, stroke);
    }

    private void drawConfettiCannon(Canvas canvas, float r) {
        float ol = Math.max(2f, r * 0.08f);
        canvas.rotate(-35f);
        // Party popper cone
        path.reset();
        path.moveTo(-r * 0.68f, r * 0.26f);
        path.lineTo(r * 0.15f, -r * 0.52f);
        path.lineTo(r * 0.56f, -r * 0.10f);
        path.close();
        fill.setColor(0xFFFFCA28);
        canvas.drawPath(path, fill);
        stroke.setColor(0xFF9C6600);
        stroke.setStrokeWidth(ol);
        canvas.drawPath(path, stroke);

        // Decorative stripes on cone
        stroke.setColor(0xFFE91E63);
        stroke.setStrokeWidth(r * 0.15f);
        canvas.drawLine(-r * 0.26f, -r * 0.08f, r * 0.02f, r * 0.10f, stroke);

        // Confetti burst dots
        int[] cols = { 0xFF00E5FF, 0xFFFF4081, 0xFF76FF03, 0xFFAA00FF };
        fill.setColor(cols[0]);
        canvas.drawCircle(r * 0.52f, -r * 0.58f, r * 0.14f, fill);
        fill.setColor(cols[1]);
        canvas.drawCircle(r * 0.72f, -r * 0.32f, r * 0.12f, fill);
        fill.setColor(cols[2]);
        canvas.drawCircle(r * 0.28f, -r * 0.70f, r * 0.11f, fill);
        fill.setColor(cols[3]);
        canvas.drawCircle(r * 0.70f, -r * 0.62f, r * 0.10f, fill);
    }

    private void drawMiniStar(Canvas canvas, float r) {
        path.reset();
        for (int i = 0; i < 10; i++) {
            float rad = (i % 2 == 0) ? r : r * 0.45f;
            float a = (float) (-Math.PI / 2.0 + i * Math.PI / 5.0);
            float px = (float) Math.cos(a) * rad;
            float py = (float) Math.sin(a) * rad;
            if (i == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        path.close();
        canvas.drawPath(path, fill);
    }
}
