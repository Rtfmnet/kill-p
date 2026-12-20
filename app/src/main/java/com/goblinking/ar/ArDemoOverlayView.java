package com.goblinking.ar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * 2D HUD + Start Screen overlay drawn on top of the ARCore 3D GLSurfaceView:
 * - Start Screen: "Просте 3D" vs "Красиве 3D" A/B toggle, Spider/Cyber Eye selector,
 *   Difficulty selector, big PLAY button, 2D switch, and Exit app button.
 * - Gameplay HUD: 360-degree mini-radar with distance in meters, off-screen directional arrow,
 *   Depth ON/OFF toggle, Back-to-Start (X) button, and First-Person Double-Barrel Shotgun.
 */
public class ArDemoOverlayView extends View {

    public interface Listener {
        void onPlayStart();
        void onReturnToStart();
        void onExitApp();
        void onSwitch2d();
        void onSelectEntity(int idx);
        void onSelectQuality(boolean highQuality);
        void onSelectDifficulty(GameState.Difficulty diff);
        void onToggleDepth();
        void onFireShotgun();
        void onReloadStart();
    }

    public volatile boolean inStartMenu = true;
    public volatile String statusText = "Поводьте телефоном по підлозі та столу…";
    public volatile int selectedEntityIdx = 0;
    public volatile boolean highQuality3d = true;
    public volatile GameState.Difficulty difficulty = GameState.Difficulty.MEDIUM;
    public volatile boolean depthEnabled = true;
    public volatile boolean depthHardwareActive = false;
    public volatile boolean tableFound = false;
    public volatile boolean aimingAtMonster = false;
    public volatile int monsterHp = 100;
    public volatile int monsterMaxHp = 100;
    public volatile int kills = 0;
    public volatile float lungeScare = 0f;

    // 360-degree 3D radar telemetry
    public volatile float relYawDeg = 0f;     // -180..180 (positive = right)
    public volatile float distMeters = 3.0f;
    public volatile boolean entitySpawned = false;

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
    private final Path path = new Path();

    // Start menu rects
    private final RectF menu2dRect = new RectF();
    private final RectF menuExitRect = new RectF();
    private final RectF playBtnRect = new RectF();
    private final RectF[] qualityRects = { new RectF(), new RectF() };
    private final RectF[] entityRects = { new RectF(), new RectF() };
    private final RectF[] diffRects = { new RectF(), new RectF(), new RectF() };

    // In-game HUD rects
    private final RectF gameMenuBtnRect = new RectF();
    private final RectF depthToggleRect = new RectF();

    private Listener listener;
    private long lastNs = 0L;
    private float uiTime = 0f;

    public ArDemoOverlayView(Context context) {
        super(context);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isReloading() {
        return reloadTimer > 0f;
    }

    public void triggerHitConfirm() {
        hitConfirm = 1.0f;
    }

    public void resetWeapon() {
        shells = 2;
        reloadTimer = 0f;
        recoil = 0f;
        muzzleFlash = 0f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.nanoTime();
        float dt = (lastNs == 0L) ? 0.016f : Math.min(0.05f, (now - lastNs) / 1_000_000_000f);
        lastNs = now;
        uiTime += dt;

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

        if (inStartMenu) {
            drawStartMenu(canvas, w, h);
        } else {
            drawGameplayHud(canvas, w, h);
        }

        postInvalidateOnAnimation();
    }

    private void drawStartMenu(Canvas canvas, int w, int h) {
        float top = h * 0.036f;
        float topBtnH = h * 0.048f;

        // Top-left: 2D fallback button
        menu2dRect.set(w * 0.04f, top, w * 0.30f, top + topBtnH);
        fill.setColor(Color.argb(185, 28, 16, 48));
        canvas.drawRoundRect(menu2dRect, topBtnH * 0.5f, topBtnH * 0.5f, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(menu2dRect, topBtnH * 0.5f, topBtnH * 0.5f, stroke);
        textPaint.setTextSize(w * 0.034f);
        textPaint.setColor(0xFFFFD426);
        canvas.drawText("2D Гоблін", menu2dRect.centerX(), menu2dRect.centerY() + w * 0.012f, textPaint);

        // Top-right: Exit app button
        menuExitRect.set(w * 0.72f, top, w * 0.96f, top + topBtnH);
        fill.setColor(Color.argb(185, 28, 16, 48));
        canvas.drawRoundRect(menuExitRect, topBtnH * 0.5f, topBtnH * 0.5f, fill);
        stroke.setColor(0xFFFF7070);
        canvas.drawRoundRect(menuExitRect, topBtnH * 0.5f, topBtnH * 0.5f, stroke);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("✕ Вихід", menuExitRect.centerX(), menuExitRect.centerY() + w * 0.012f, textPaint);

        // Title banner
        float titleY = h * 0.155f;
        rect.set(w * 0.08f, titleY - h * 0.052f, w * 0.92f, titleY + h * 0.052f);
        fill.setColor(Color.argb(190, 14, 20, 36));
        canvas.drawRoundRect(rect, 34f, 34f, fill);
        stroke.setColor(0xFF00E5FF);
        stroke.setStrokeWidth(4.5f);
        canvas.drawRoundRect(rect, 34f, 34f, stroke);

        textPaint.setTextSize(w * 0.074f);
        textPaint.setColor(0xFF80DEEA);
        canvas.drawText("AR МИСЛИВЕЦЬ 3D", w * 0.5f, titleY + w * 0.005f, textPaint);
        textPaint.setTextSize(w * 0.030f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("ARCore 6DoF • Двустволка • Укриття за столом", w * 0.5f, titleY + w * 0.048f, textPaint);

        // Row 1: Graphics A/B toggle ("Просте 3D" vs "Красиве 3D")
        float pad = w * 0.06f;
        float gap = w * 0.025f;
        float rowH = h * 0.055f;
        float qTop = h * 0.525f;
        float halfW = (w - pad * 2f - gap) * 0.5f;
        drawTogglePill(canvas, qualityRects[0], pad, qTop, halfW, rowH,
            "Просте 3D", !highQuality3d, 0xFFFFCA28, w);
        drawTogglePill(canvas, qualityRects[1], pad + halfW + gap, qTop, halfW, rowH,
            "✦ Красиве 3D", highQuality3d, 0xFF00E5FF, w);

        // Row 2: Character selector ("Павук 3D" vs "Кібер-Око 3D")
        float eTop = qTop + rowH + h * 0.016f;
        drawTogglePill(canvas, entityRects[0], pad, eTop, halfW, rowH,
            "Павук 3D", selectedEntityIdx == 0, 0xFFFF5252, w);
        drawTogglePill(canvas, entityRects[1], pad + halfW + gap, eTop, halfW, rowH,
            "Кібер-Око 3D", selectedEntityIdx == 1, 0xFF00E5FF, w);

        // Row 3: Difficulty selector
        float dTop = eTop + rowH + h * 0.016f;
        float thirdW = (w - pad * 2f - gap * 2f) / 3f;
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        for (int i = 0; i < 3; i++) {
            drawTogglePill(canvas, diffRects[i], pad + i * (thirdW + gap), dTop, thirdW, rowH,
                diffs[i].label, difficulty == diffs[i], diffs[i].accentColor, w);
        }

        // Big pulsing PLAY button
        float bw = w * 0.68f;
        float bh = h * 0.092f;
        float bx = (w - bw) * 0.5f;
        float by = h * 0.76f;
        playBtnRect.set(bx, by, bx + bw, by + bh);

        float pulse = 1f + (float) Math.sin(uiTime * 5.0f) * 0.03f;
        canvas.save();
        canvas.translate(w * 0.5f, by + bh * 0.5f);
        canvas.scale(pulse, pulse);
        rect.set(-bw * 0.5f, -bh * 0.5f, bw * 0.5f, bh * 0.5f);
        fill.setColor(0xFF43D147);
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, fill);
        stroke.setColor(Color.WHITE);
        stroke.setStrokeWidth(6f);
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, stroke);
        textPaint.setTextSize(w * 0.072f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("▶  ГРАТИ", 0f, w * 0.024f, textPaint);
        canvas.restore();

        textPaint.setTextSize(w * 0.030f);
        textPaint.setColor(Color.argb(230, 255, 255, 255));
        canvas.drawText("Поводьте телефоном по підлозі та столу", w * 0.5f, by + bh + h * 0.042f, textPaint);
    }

    private void drawTogglePill(Canvas canvas, RectF r, float left, float top, float width, float height,
                                String label, boolean active, int accent, int screenW) {
        r.set(left, top, left + width, top + height);
        fill.setColor(active ? Color.argb(225, 28, 42, 68) : Color.argb(160, 16, 14, 28));
        canvas.drawRoundRect(r, height * 0.5f, height * 0.5f, fill);
        stroke.setColor(active ? accent : Color.argb(115, 255, 255, 255));
        stroke.setStrokeWidth(active ? 5f : 2.5f);
        canvas.drawRoundRect(r, height * 0.5f, height * 0.5f, stroke);
        textPaint.setTextSize(screenW * 0.034f);
        textPaint.setColor(active ? accent : Color.argb(220, 240, 240, 240));
        canvas.drawText(label, r.centerX(), r.centerY() + screenW * 0.012f, textPaint);
    }

    private void drawGameplayHud(Canvas canvas, int w, int h) {
        // 1. Crimson horror vignette when monster lunges close
        if (lungeScare > 0.05f) {
            float maxR = (float) Math.hypot(w * 0.5f, h * 0.5f);
            int a = (int) (Math.min(1f, lungeScare) * 185);
            fill.setShader(new RadialGradient(w * 0.5f, h * 0.5f, maxR,
                Color.TRANSPARENT, Color.argb(a, 185, 8, 18), Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, fill);
            fill.setShader(null);
        }

        // 2. Muzzle flash illumination
        if (muzzleFlash > 0.05f) {
            fill.setColor(Color.argb((int) (muzzleFlash * 95), 255, 220, 140));
            canvas.drawRect(0f, 0f, w, h, fill);
        }

        // 3. Top status pill + Depth toggle + Back-to-Menu (X)
        drawTopHud(canvas, w, h);

        // 4. 360-degree Mini-Radar + distance in meters
        if (entitySpawned) {
            drawMiniRadar3D(canvas, w, h);
            if (Math.abs(relYawDeg) > 34f) {
                drawOffscreenArrow3D(canvas, w, h);
            }
        }

        // 5. Center shotgun spread crosshair
        drawCrosshair(canvas, w, h);

        // 6. First-person Double-Barrel Shotgun
        drawDoubleBarrelShotgun(canvas, w, h);
    }

    private void drawTopHud(Canvas canvas, int w, int h) {
        float top = h * 0.036f;

        rect.set(w * 0.03f, top, w * 0.68f, top + h * 0.090f);
        fill.setColor(Color.argb(185, 16, 12, 26));
        canvas.drawRoundRect(rect, 28f, 28f, fill);
        stroke.setColor(tableFound ? 0xFF66EE57 : 0xFF00E5FF);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(rect, 28f, 28f, stroke);

        textPaint.setTextSize(w * 0.029f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(statusText, rect.centerX(), rect.top + h * 0.030f, textPaint);

        String badge = (highQuality3d ? "Красиве" : "Просте")
            + " • Стіл: " + (tableFound ? "OK" : "…")
            + " • Збито: " + kills;
        textPaint.setTextSize(w * 0.024f);
        textPaint.setColor(0xFF80DEEA);
        canvas.drawText(badge, rect.centerX(), rect.top + h * 0.054f, textPaint);

        float barL = rect.left + w * 0.035f;
        float barR = rect.right - w * 0.035f;
        float barT = rect.top + h * 0.066f;
        float barB = rect.top + h * 0.080f;
        fill.setColor(0xFF331824);
        canvas.drawRoundRect(new RectF(barL, barT, barR, barB), 10f, 10f, fill);
        float hpRatio = monsterMaxHp > 0 ? Math.max(0f, (float) monsterHp / monsterMaxHp) : 0f;
        if (hpRatio > 0f) {
            fill.setColor(0xFFFF4444);
            canvas.drawRoundRect(new RectF(barL, barT, barL + (barR - barL) * hpRatio, barB), 10f, 10f, fill);
        }

        // Top-right: [✕ Меню] on row 1, [Depth ON/OFF] on row 2
        float r1H = h * 0.043f;
        gameMenuBtnRect.set(w * 0.70f, top, w * 0.97f, top + r1H);
        depthToggleRect.set(w * 0.70f, top + r1H + h * 0.008f, w * 0.97f, top + h * 0.090f);

        fill.setColor(Color.argb(185, 28, 16, 48));
        canvas.drawRoundRect(gameMenuBtnRect, 22f, 22f, fill);
        stroke.setColor(0xFFFF8A65);
        stroke.setStrokeWidth(2.5f);
        canvas.drawRoundRect(gameMenuBtnRect, 22f, 22f, stroke);
        textPaint.setTextSize(w * 0.031f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("✕ Меню", gameMenuBtnRect.centerX(), gameMenuBtnRect.centerY() + w * 0.011f, textPaint);

        boolean depthOn = depthEnabled && depthHardwareActive;
        fill.setColor(Color.argb(185, 18, 30, 48));
        canvas.drawRoundRect(depthToggleRect, 22f, 22f, fill);
        stroke.setColor(depthOn ? 0xFF66EE57 : 0xFFFFCA28);
        canvas.drawRoundRect(depthToggleRect, 22f, 22f, stroke);
        textPaint.setTextSize(w * 0.026f);
        textPaint.setColor(depthOn ? 0xFF66EE57 : 0xFFFFCA28);
        canvas.drawText("Depth: " + (depthEnabled ? (depthHardwareActive ? "ON" : "…") : "OFF"),
            depthToggleRect.centerX(), depthToggleRect.centerY() + w * 0.009f, textPaint);
    }

    private void drawMiniRadar3D(Canvas canvas, int w, int h) {
        float r = w * 0.092f;
        float cx = w * 0.035f + r;
        float cy = h * 0.195f;

        fill.setColor(Color.argb(155, 12, 16, 28));
        canvas.drawCircle(cx, cy, r, fill);
        stroke.setColor(Color.argb(190, 0, 229, 255));
        stroke.setStrokeWidth(3f);
        canvas.drawCircle(cx, cy, r, stroke);

        // Camera FOV cone pointing straight up
        path.reset();
        path.moveTo(cx, cy);
        float coneAng = (float) Math.toRadians(31f);
        path.lineTo(cx - (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.lineTo(cx + (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.close();
        fill.setColor(Color.argb(55, 0, 229, 255));
        canvas.drawPath(path, fill);

        // Center player dot
        fill.setColor(Color.WHITE);
        canvas.drawCircle(cx, cy, r * 0.10f, fill);

        // 3D creature dot mapped to 4.0m radar range
        float rad = (float) Math.toRadians(relYawDeg);
        float distNorm = Math.min(0.86f, Math.max(0.18f, distMeters / 4.0f));
        float gx = cx + (float) Math.sin(rad) * r * distNorm;
        float gy = cy - (float) Math.cos(rad) * r * distNorm;
        float pulse = 1f + (float) Math.sin(uiTime * 8f) * 0.22f;
        fill.setColor(0xFFFF4444);
        canvas.drawCircle(gx, gy, r * 0.17f * pulse, fill);
        stroke.setColor(0xFFFFEA00);
        stroke.setStrokeWidth(2.5f);
        canvas.drawCircle(gx, gy, r * 0.17f * pulse, stroke);

        // Exact distance in meters below radar
        textPaint.setTextSize(w * 0.030f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(String.format("%.1f м", distMeters), cx, cy + r + w * 0.038f, textPaint);
    }

    private void drawOffscreenArrow3D(Canvas canvas, int w, int h) {
        boolean right = relYawDeg > 0f;
        float ay = h * 0.48f;
        float ax = right ? w * 0.89f : w * 0.11f;
        float pulse = (float) Math.sin(uiTime * 10f) * w * 0.014f;
        ax += right ? pulse : -pulse;

        fill.setColor(Color.argb(230, 255, 70, 70));
        stroke.setColor(Color.WHITE);
        stroke.setStrokeWidth(4f);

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

        textPaint.setTextSize(w * 0.032f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(Math.round(Math.abs(relYawDeg)) + "°", ax, ay + sz * 1.15f, textPaint);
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
            float d1 = w * 0.025f, d2 = w * 0.055f;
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

            fill.setColor(0xFF0A0B0E);
            canvas.drawOval(rect.left + 8f, barrelTop - 6f, rect.right - 8f, barrelTop + 14f, fill);
        }

        fill.setColor(0xFFFFD54F);
        canvas.drawCircle(baseX, barrelTop + 10f, w * 0.012f, fill);

        rect.set(baseX - w * 0.115f, h * 0.86f + kickY + reloadDip, baseX + w * 0.115f, baseY + 20f);
        fill.setShader(new LinearGradient(rect.left, 0f, rect.right, 0f,
            0xFF3E2212, 0xFF6D3E20, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, 22f, 22f, fill);
        fill.setShader(null);

        float sx = w * 0.14f;
        float sy = h * 0.91f;
        if (reloadTimer > 0f) {
            textPaint.setTextSize(w * 0.034f);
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

        if (inStartMenu) {
            if (menu2dRect.contains(x, y)) {
                if (listener != null) listener.onSwitch2d();
                return true;
            }
            if (menuExitRect.contains(x, y)) {
                if (listener != null) listener.onExitApp();
                return true;
            }
            if (qualityRects[0].contains(x, y)) {
                highQuality3d = false;
                if (listener != null) listener.onSelectQuality(false);
                return true;
            }
            if (qualityRects[1].contains(x, y)) {
                highQuality3d = true;
                if (listener != null) listener.onSelectQuality(true);
                return true;
            }
            if (entityRects[0].contains(x, y)) {
                selectedEntityIdx = 0;
                if (listener != null) listener.onSelectEntity(0);
                return true;
            }
            if (entityRects[1].contains(x, y)) {
                selectedEntityIdx = 1;
                if (listener != null) listener.onSelectEntity(1);
                return true;
            }
            GameState.Difficulty[] diffs = GameState.Difficulty.values();
            for (int i = 0; i < 3; i++) {
                if (diffRects[i].contains(x, y)) {
                    difficulty = diffs[i];
                    if (listener != null) listener.onSelectDifficulty(diffs[i]);
                    return true;
                }
            }
            if (playBtnRect.contains(x, y)) {
                inStartMenu = false;
                resetWeapon();
                if (listener != null) listener.onPlayStart();
                return true;
            }
            return true;
        }

        // Gameplay touches
        if (gameMenuBtnRect.contains(x, y)) {
            inStartMenu = true;
            if (listener != null) listener.onReturnToStart();
            return true;
        }
        if (depthToggleRect.contains(x, y)) {
            depthEnabled = !depthEnabled;
            if (listener != null) listener.onToggleDepth();
            return true;
        }

        if (reloadTimer <= 0f && shells > 0) {
            lastBarrel = (shells == 2) ? 0 : 1;
            shells--;
            recoil = 1.0f;
            muzzleFlash = 1.0f;
            if (listener != null) listener.onFireShotgun();
            if (shells == 0) {
                reloadTimer = RELOAD_DURATION;
                if (listener != null) listener.onReloadStart();
            }
        }
        return true;
    }
}
