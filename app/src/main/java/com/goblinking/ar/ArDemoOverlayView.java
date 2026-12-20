package com.goblinking.ar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * 2D HUD overlay drawn on top of the ARCore 3D GLSurfaceView:
 * First-person Double-Barrel Shotgun (Двустволка) with recoil, muzzle flash, 2 shells,
 * reload bar, crosshair, live ARCore floor/table/Depth status, HP bar, and Exit button.
 */
public class ArDemoOverlayView extends View {

    public volatile String statusText = "Поводьте телефоном по підлозі та столу…";
    public volatile boolean depthActive = false;
    public volatile boolean tableFound = false;
    public volatile boolean aimingAtMonster = false;
    public volatile int monsterHp = 100;
    public volatile int monsterMaxHp = 100;
    public volatile int kills = 0;
    public volatile float lungeScare = 0f;

    public int shells = 2;
    public float reloadTimer = 0f;
    public static final float RELOAD_DURATION = 1.25f;
    public float recoil = 0f;
    public float muzzleFlash = 0f;
    public float hitConfirm = 0f;
    public int lastBarrel = 0;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF backBtnRect = new RectF();

    private Runnable onBackClick;
    private Runnable onFireShotgun;
    private Runnable onReloadStart;
    private long lastNs = 0L;

    public ArDemoOverlayView(Context context) {
        super(context);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setCallbacks(Runnable onBack, Runnable onFire, Runnable onReload) {
        this.onBackClick = onBack;
        this.onFireShotgun = onFire;
        this.onReloadStart = onReload;
    }

    public boolean isReloading() {
        return reloadTimer > 0f;
    }

    public void triggerHitConfirm() {
        hitConfirm = 1.0f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.nanoTime();
        float dt = (lastNs == 0L) ? 0.016f : Math.min(0.05f, (now - lastNs) / 1_000_000_000f);
        lastNs = now;

        if (recoil > 0f) recoil = Math.max(0f, recoil - dt * 5.2f);
        if (muzzleFlash > 0f) muzzleFlash = Math.max(0f, muzzleFlash - dt * 9.5f);
        if (hitConfirm > 0f) hitConfirm = Math.max(0f, hitConfirm - dt * 3.5f);
        if (reloadTimer > 0f) {
            reloadTimer -= dt;
            if (reloadTimer <= 0f) {
                reloadTimer = 0f;
                shells = 2;
            }
        }

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            postInvalidateOnAnimation();
            return;
        }

        // 1. Crimson horror vignette when the 3D monster lunges into your face!
        if (lungeScare > 0.05f) {
            float maxR = (float) Math.hypot(w * 0.5f, h * 0.5f);
            int a = (int) (Math.min(1f, lungeScare) * 185);
            fill.setShader(new RadialGradient(w * 0.5f, h * 0.5f, maxR,
                Color.TRANSPARENT, Color.argb(a, 185, 8, 18), Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, fill);
            fill.setShader(null);
        }

        // 2. Muzzle flash screen illumination
        if (muzzleFlash > 0.05f) {
            fill.setColor(Color.argb((int) (muzzleFlash * 95), 255, 220, 140));
            canvas.drawRect(0f, 0f, w, h, fill);
        }

        // 3. Top ARCore status pill + Back button
        drawTopHud(canvas, w, h);

        // 4. Shotgun spread crosshair in center
        drawCrosshair(canvas, w, h);

        // 5. First-person Double-Barrel Shotgun (Двустволка) at bottom!
        drawDoubleBarrelShotgun(canvas, w, h);

        postInvalidateOnAnimation();
    }

    private void drawTopHud(Canvas canvas, int w, int h) {
        float top = h * 0.036f;

        // Status & HP pill
        rect.set(w * 0.03f, top, w * 0.74f, top + h * 0.088f);
        fill.setColor(Color.argb(185, 16, 12, 26));
        canvas.drawRoundRect(rect, 28f, 28f, fill);
        stroke.setColor(tableFound ? 0xFF66EE57 : 0xFF00E5FF);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(rect, 28f, 28f, stroke);

        textPaint.setTextSize(w * 0.032f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(statusText, rect.centerX(), rect.top + h * 0.030f, textPaint);

        // Sub-line: Depth API + Kills
        String badge = "Depth: " + (depthActive ? "ON" : "…")
            + "  •  Стіл: " + (tableFound ? "OK" : "шукаю")
            + "  •  Збито: " + kills;
        textPaint.setTextSize(w * 0.026f);
        textPaint.setColor(depthActive ? 0xFF80DEEA : 0xFFFFCA28);
        canvas.drawText(badge, rect.centerX(), rect.top + h * 0.054f, textPaint);

        // Monster HP bar
        float barL = rect.left + w * 0.04f;
        float barR = rect.right - w * 0.04f;
        float barT = rect.top + h * 0.065f;
        float barB = rect.top + h * 0.079f;
        fill.setColor(0xFF331824);
        canvas.drawRoundRect(new RectF(barL, barT, barR, barB), 10f, 10f, fill);
        float hpRatio = monsterMaxHp > 0 ? Math.max(0f, (float) monsterHp / monsterMaxHp) : 0f;
        if (hpRatio > 0f) {
            fill.setColor(0xFFFF4444);
            canvas.drawRoundRect(new RectF(barL, barT, barL + (barR - barL) * hpRatio, barB), 10f, 10f, fill);
        }

        // Top-right Back button
        backBtnRect.set(w * 0.76f, top, w * 0.97f, top + h * 0.056f);
        fill.setColor(Color.argb(185, 28, 16, 48));
        canvas.drawRoundRect(backBtnRect, 28f, 28f, fill);
        stroke.setColor(0xFFFF8A65);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(backBtnRect, 28f, 28f, stroke);
        textPaint.setTextSize(w * 0.034f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("✕ Назад", backBtnRect.centerX(), backBtnRect.centerY() + w * 0.012f, textPaint);
    }

    private void drawCrosshair(Canvas canvas, int w, int h) {
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = w * (aimingAtMonster ? 0.082f : 0.068f);

        stroke.setColor(aimingAtMonster ? 0xFFFF3D3D : Color.argb(175, 255, 255, 255));
        stroke.setStrokeWidth(aimingAtMonster ? 5f : 3f);
        canvas.drawCircle(cx, cy, r, stroke);

        fill.setColor(aimingAtMonster ? 0xFFFF3D3D : Color.WHITE);
        canvas.drawCircle(cx, cy, 5f, fill);

        if (hitConfirm > 0f) {
            stroke.setColor(Color.argb((int) (hitConfirm * 255), 255, 234, 0));
            stroke.setStrokeWidth(6f);
            float d1 = w * 0.025f;
            float d2 = w * 0.055f;
            canvas.drawLine(cx - d2, cy - d2, cx - d1, cy - d1, stroke);
            canvas.drawLine(cx + d2, cy - d2, cx + d1, cy - d1, stroke);
            canvas.drawLine(cx - d2, cy + d2, cx - d1, cy + d1, stroke);
            canvas.drawLine(cx + d2, cy + d2, cx + d1, cy + d1, stroke);
        }
    }

    private void drawDoubleBarrelShotgun(Canvas canvas, int w, int h) {
        float kickY = recoil * h * 0.08f;
        float reloadDip = reloadTimer > 0f ? (float) Math.sin((reloadTimer / RELOAD_DURATION) * Math.PI) * h * 0.14f : 0f;
        float baseX = w * 0.5f;
        float baseY = h + kickY + reloadDip;

        // Muzzle flash burst at barrel tips!
        if (muzzleFlash > 0.05f) {
            float fx = baseX + (lastBarrel == 0 ? -w * 0.065f : w * 0.065f);
            float fy = h * 0.72f + kickY;
            float fr = w * 0.24f * muzzleFlash;
            fill.setShader(new RadialGradient(fx, fy, fr,
                new int[] { Color.argb((int) (255 * muzzleFlash), 255, 255, 220),
                    Color.argb((int) (210 * muzzleFlash), 255, 165, 30),
                    Color.TRANSPARENT },
                new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawCircle(fx, fy, fr, fill);
            fill.setShader(null);
        }

        // Twin steel shotgun barrels pointing slightly inward toward crosshair
        float barrelW = w * 0.072f;
        float barrelTop = h * 0.72f + kickY + reloadDip;
        for (int side = -1; side <= 1; side += 2) {
            float bx = baseX + side * (barrelW * 0.56f);
            rect.set(bx - barrelW * 0.5f, barrelTop, bx + barrelW * 0.5f, baseY);
            fill.setShader(new LinearGradient(rect.left, 0f, rect.right, 0f,
                new int[] { 0xFF1A1D24, 0xFF566070, 0xFF20242C },
                new float[] { 0f, 0.42f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, 14f, 14f, fill);
            fill.setShader(null);

            // Dark barrel bore ring at tip
            fill.setColor(0xFF0A0B0E);
            canvas.drawOval(rect.left + 8f, barrelTop - 6f, rect.right - 8f, barrelTop + 14f, fill);
        }

        // Brass front bead sight between barrels
        fill.setColor(0xFFFFD54F);
        canvas.drawCircle(baseX, barrelTop + 10f, w * 0.012f, fill);

        // Wooden forend stock
        rect.set(baseX - w * 0.115f, h * 0.86f + kickY + reloadDip, baseX + w * 0.115f, baseY + 20f);
        fill.setShader(new LinearGradient(rect.left, 0f, rect.right, 0f,
            0xFF3E2212, 0xFF6D3E20, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, 22f, 22f, fill);
        fill.setShader(null);

        // Shell indicator / Reload text at bottom-left
        float sx = w * 0.14f;
        float sy = h * 0.91f;
        if (reloadTimer > 0f) {
            textPaint.setTextSize(w * 0.036f);
            textPaint.setColor(0xFFFFCA28);
            canvas.drawText("ПЕРЕЗАРЯДКА…", sx + w * 0.06f, sy, textPaint);
        } else {
            for (int i = 0; i < 2; i++) {
                boolean loaded = i < shells;
                float cx = sx + i * w * 0.065f;
                fill.setColor(loaded ? 0xFFD32F2F : Color.argb(90, 255, 255, 255));
                canvas.drawRoundRect(new RectF(cx - 14f, sy - 34f, cx + 14f, sy + 10f), 8f, 8f, fill);
                fill.setColor(loaded ? 0xFFFFD54F : Color.argb(70, 255, 255, 255));
                canvas.drawRect(cx - 14f, sy - 2f, cx + 14f, sy + 10f, fill);
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_DOWN) return true;
        float x = event.getX();
        float y = event.getY();

        if (backBtnRect.contains(x, y)) {
            if (onBackClick != null) onBackClick.run();
            return true;
        }

        if (reloadTimer <= 0f && shells > 0) {
            lastBarrel = (shells == 2) ? 0 : 1;
            shells--;
            recoil = 1.0f;
            muzzleFlash = 1.0f;
            if (onFireShotgun != null) onFireShotgun.run();
            if (shells == 0) {
                reloadTimer = RELOAD_DURATION;
                if (onReloadStart != null) onReloadStart.run();
            }
        }
        return true;
    }
}
