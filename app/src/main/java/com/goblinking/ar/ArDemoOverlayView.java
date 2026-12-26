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
        void onSelectDifficulty(GameState.Difficulty diff);
        void onFireShotgun();
        void onReloadStart();
        void onToggleSound();
        void onToggleRec();
        void onFeedbackToggle(int idx);
        void onFeedbackOpenDetail(int idx);
        void onFeedbackEditNote(int idx);
        void onFeedbackVoiceNote(int idx);
        void onFeedbackReset();
        void onFeedbackCopy();
        void onFeedbackShare();
    }

    public volatile boolean inStartMenu = true;
    public volatile boolean soundEnabled = true;
    public volatile String statusText = "Поводьте телефоном по підлозі та столу…";
    public volatile int selectedEntityIdx = 0;
    public volatile GameState.Difficulty difficulty = GameState.Difficulty.MEDIUM;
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

    // Live start-screen demo telemetry
    public volatile String demoPhaseLabel = "Наближення";
    public volatile boolean demoAimLocked = false;
    public volatile boolean demoReloading = false;
    public volatile float demoTargetX = 0.5f;
    public volatile float demoTargetY = 0.40f;
    public volatile boolean demoTargetVisible = false;
    private volatile float demoShotFlash = 0f;
    private volatile float demoHitConfirm = 0f;
    private float smoothDemoAimX = 0.5f;
    private float smoothDemoAimY = 0.40f;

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
    private final RectF entityPrevRect = new RectF();
    private final RectF entityNextRect = new RectF();
    private final RectF[] diffRects = { new RectF(), new RectF(), new RectF() };

    private static final String[] ENTITY_NAMES = { "ПАВУК 3D", "КІБЕР-ОКО 3D" };

    // In-game HUD rects
    private final RectF gameMenuBtnRect = new RectF();
    private final RectF soundBtnRect = new RectF();

    // Stealth DEV trigger ("v0.5" bottom-right) & English diagnostics panel rects
    private ArDebugConfig debugConfig = new ArDebugConfig();
    private final RectF devTriggerRect = new RectF();
    private final RectF devPanelRect = new RectF();
    private final RectF devResetRect = new RectF();
    private final RectF devCloseRect = new RectF();
    private final RectF[] devTabRects = { new RectF(), new RectF(), new RectF() };
    private final RectF[] devToggleRects = {
        new RectF(), new RectF(), new RectF(), new RectF(), new RectF(), new RectF(), new RectF(), new RectF()
    };
    private final RectF devMarginMinusRect = new RectF();
    private final RectF devMarginPlusRect = new RectF();
    private final RectF devRangeMinusRect = new RectF();
    private final RectF devRangePlusRect = new RectF();
    private final RectF devRecToggleRect = new RectF();
    private ArDevFeedbackStore feedbackStore = new ArDevFeedbackStore(ArDebugConfig.RELEASE_NOTES.length);
    private final RectF[] devLogRowRects = initRectArray(ArDebugConfig.RELEASE_NOTES.length);
    private final RectF[] devLogCheckRects = initRectArray(ArDebugConfig.RELEASE_NOTES.length);
    private final RectF[] devLogPenRects = initRectArray(ArDebugConfig.RELEASE_NOTES.length);
    private final RectF[] devLogMicRects = initRectArray(ArDebugConfig.RELEASE_NOTES.length);
    private final RectF devLogGenRowRect = new RectF();
    private final RectF devLogGenPenRect = new RectF();
    private final RectF devLogGenMicRect = new RectF();
    private final RectF devLogCopyRect = new RectF();
    private final RectF devLogShareRect = new RectF();

    private static RectF[] initRectArray(int n) {
        RectF[] arr = new RectF[n];
        for (int i = 0; i < n; i++) arr[i] = new RectF();
        return arr;
    }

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

    public void setDebugConfig(ArDebugConfig config) {
        this.debugConfig = (config != null) ? config : new ArDebugConfig();
    }

    public void setFeedbackStore(ArDevFeedbackStore store) {
        if (store != null) this.feedbackStore = store;
    }

    public boolean isReloading() {
        return reloadTimer > 0f;
    }

    public void triggerHitConfirm() {
        hitConfirm = 1.0f;
    }

    public void triggerDemoShot(boolean hit) {
        demoShotFlash = 1.0f;
        if (hit) demoHitConfirm = 1.0f;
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
        if (demoShotFlash > 0f) demoShotFlash = Math.max(0f, demoShotFlash - dt * 6.5f);
        if (demoHitConfirm > 0f) demoHitConfirm = Math.max(0f, demoHitConfirm - dt * 2.8f);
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

        float dpDev = Math.min(w / 411f, h / 730f);
        if (debugConfig != null && debugConfig.panelOpen) {
            drawDevPanel(canvas, w, h, dpDev);
        } else {
            drawDevTrigger(canvas, w, h, dpDev);
        }

        postInvalidateOnAnimation();
    }

    private void drawStartMenu(Canvas canvas, int w, int h) {
        final float dp = Math.min(w / 411f, h / 730f);

        // Unified "Димчастий Аква" (#6BA8A9) 60-30-10 AR HUD palette
        final int colGlass = Color.argb(182, 16, 21, 26);
        final int colGlassLight = Color.argb(95, 16, 21, 26);
        final int colHairline = Color.argb(58, 255, 255, 255);
        final int colTextMain = 0xFFF4F8FA;
        final int colTextMuted = Color.argb(225, 198, 208, 214);
        final int colAccent = 0xFF6BA8A9;
        final int colAccentLight = 0xFFB8DEDF;
        final int colAccentBg = Color.argb(212, 30, 52, 54);
        final int colCtaBg = Color.argb(248, 107, 168, 169);
        final int colCtaText = 0xFF0E1618;
        final int colCtaBorder = Color.argb(175, 195, 228, 228);

        final float strokeThin = Math.max(1.5f, 1.2f * dp);
        final float strokeMed = Math.max(2f, 1.8f * dp);

        // 0. Live Demo visual effects (full-strength centerpiece attack VFX!)
        if (lungeScare > 0.05f) {
            drawAttackEffect(canvas, w, h, Math.min(1f, lungeScare));
        }
        if (demoShotFlash > 0.05f) {
            float fy = h * 0.72f;
            fill.setShader(new RadialGradient(w * 0.5f, fy, w * 0.42f * demoShotFlash,
                new int[] { Color.argb((int) (145 * demoShotFlash), 255, 232, 168),
                    Color.argb((int) (70 * demoShotFlash), 255, 170, 52),
                    Color.TRANSPARENT },
                new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, fill);
            fill.setShader(null);
        }
        drawDemoAimReticle(canvas, w, h, dp, colGlass, colAccent);

        // 1. Compact single-row top bar (44dp)
        float margin = 16f * dp;
        float gap = 10f * dp;
        float topY = 24f * dp;
        float topH = 44f * dp;
        float topCy = topY + topH * 0.5f;

        // Top-left: "У 2D" pill
        float w2d = 68f * dp;
        menu2dRect.set(margin, topY, margin + w2d, topY + topH);
        fill.setColor(colGlass);
        canvas.drawRoundRect(menu2dRect, topH * 0.5f, topH * 0.5f, fill);
        stroke.setColor(colHairline);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(menu2dRect, topH * 0.5f, topH * 0.5f, stroke);
        textPaint.setTextSize(13.5f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredText(canvas, "У 2D", menu2dRect.centerX(), topCy);

        // Top-right: compact circular Exit button (44dp)
        float exR = topH * 0.5f;
        float exCx = w - margin - exR;
        menuExitRect.set(exCx - exR, topCy - exR, exCx + exR, topCy + exR);
        fill.setColor(colGlass);
        canvas.drawOval(menuExitRect, fill);
        stroke.setColor(colHairline);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawOval(menuExitRect, stroke);
        float xr = 6.5f * dp;
        stroke.setColor(colTextMain);
        stroke.setStrokeWidth(2.0f * dp);
        canvas.drawLine(exCx - xr, topCy - xr, exCx + xr, topCy + xr, stroke);
        canvas.drawLine(exCx + xr, topCy - xr, exCx - xr, topCy + xr, stroke);

        // Top-center: sleek single-line title pill
        float tLeft = menu2dRect.right + gap;
        float tRight = menuExitRect.left - gap;
        rect.set(tLeft, topY, tRight, topY + topH);
        fill.setColor(colGlass);
        canvas.drawRoundRect(rect, topH * 0.5f, topH * 0.5f, fill);
        stroke.setColor(Color.argb(145, 107, 168, 169));
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(rect, topH * 0.5f, topH * 0.5f, stroke);
        textPaint.setTextSize(16.5f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredText(canvas, "AR МИСЛИВЕЦЬ 3D", rect.centerX(), topCy);

        // 1b. Live Demo badge centered below top bar + compact Smoky Aqua Mini-Radar + Sound toggle
        drawDemoBadgeAndRadar(canvas, w, h, dp, colGlass, colHairline, colTextMain, colAccent, colAccentLight);
        drawSoundToggleButton(canvas, w, dp, 114f * dp, colGlass, colHairline, colTextMain, colTextMuted, colAccent);

        // 2. Side carousel arrows (< >) — 46dp circles aligned with nameplate level
        float ny = h * 0.618f;
        float arrowR = 23f * dp;
        float arrowY = ny;
        float leftAx = margin + arrowR;
        float rightAx = w - margin - arrowR;
        entityPrevRect.set(leftAx - arrowR, arrowY - arrowR, leftAx + arrowR, arrowY + arrowR);
        entityNextRect.set(rightAx - arrowR, arrowY - arrowR, rightAx + arrowR, arrowY + arrowR);

        fill.setColor(colGlass);
        stroke.setColor(colHairline);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawOval(entityPrevRect, fill);
        canvas.drawOval(entityPrevRect, stroke);
        canvas.drawOval(entityNextRect, fill);
        canvas.drawOval(entityNextRect, stroke);

        drawChevron(canvas, leftAx, arrowY, 7.0f * dp, -1f, colTextMain, 2.2f * dp);
        drawChevron(canvas, rightAx, arrowY, 7.0f * dp, 1f, colTextMain, 2.2f * dp);

        // 3. Tactical translucent nameplate [ ПАВУК 3D   1/2 ] + pill-dot indicator
        float nw = Math.min(236f * dp, w - (margin + arrowR * 2f + 10f * dp) * 2f);
        float nh = 46f * dp;
        float x1 = w * 0.5f - nw * 0.5f;
        float y1 = ny - nh * 0.5f;
        float x2 = w * 0.5f + nw * 0.5f;
        float y2 = ny + nh * 0.5f;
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

        int idx = Math.max(0, Math.min(ENTITY_NAMES.length - 1, selectedEntityIdx));
        textPaint.setTextSize(18.5f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredTextShadow(canvas, ENTITY_NAMES[idx], w * 0.475f, ny, dp);

        textPaint.setTextSize(12.0f * dp);
        textPaint.setColor(colTextMuted);
        drawCenteredTextShadow(canvas, (idx + 1) + "/" + ENTITY_NAMES.length, x2 - 24f * dp, ny, dp);

        float dotY = y2 + 14f * dp;
        float dotSpacing = 16f * dp;
        for (int i = 0; i < ENTITY_NAMES.length; i++) {
            float dcx = w * 0.5f + (i - (ENTITY_NAMES.length - 1) * 0.5f) * dotSpacing;
            if (i == idx) {
                float pw = 14f * dp, ph = 5f * dp;
                rect.set(dcx - pw * 0.5f, dotY - ph * 0.5f, dcx + pw * 0.5f, dotY + ph * 0.5f);
                fill.setColor(Color.argb(245, 107, 168, 169));
                canvas.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, fill);
            } else {
                fill.setColor(Color.argb(130, 255, 255, 255));
                canvas.drawCircle(dcx, dotY, 3f * dp, fill);
            }
        }

        // 4. Difficulty selector pills (48dp anchor height)
        float dTop = dotY + 20f * dp;
        float dH = 48f * dp;
        float dPad = 20f * dp;
        float dGap = 10f * dp;
        float thirdW = (w - dPad * 2f - dGap * 2f) / 3f;
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        for (int i = 0; i < 3; i++) {
            float lx = dPad + i * (thirdW + dGap);
            diffRects[i].set(lx, dTop, lx + thirdW, dTop + dH);
            boolean active = (difficulty == diffs[i]);
            fill.setColor(active ? colAccentBg : colGlass);
            canvas.drawRoundRect(diffRects[i], dH * 0.5f, dH * 0.5f, fill);
            stroke.setColor(active ? colAccentLight : colHairline);
            stroke.setStrokeWidth(active ? strokeMed : strokeThin);
            canvas.drawRoundRect(diffRects[i], dH * 0.5f, dH * 0.5f, stroke);
            textPaint.setTextSize(14.0f * dp);
            textPaint.setColor(active ? colAccentLight : colTextMuted);
            drawCenteredText(canvas, diffs[i].label, diffRects[i].centerX(), diffRects[i].centerY());
        }

        // 5. Sleek Primary CTA "▶ ГРАТИ" (56dp x 224dp)
        float ctaW = 224f * dp;
        float ctaH = 56f * dp;
        float ctaX = (w - ctaW) * 0.5f;
        float ctaY = dTop + dH + 22f * dp;
        playBtnRect.set(ctaX, ctaY, ctaX + ctaW, ctaY + ctaH);

        float pulse = 1f + (float) Math.sin(uiTime * 4.5f) * 0.02f;
        canvas.save();
        canvas.translate(w * 0.5f, ctaY + ctaH * 0.5f);
        canvas.scale(pulse, pulse);
        rect.set(-ctaW * 0.5f, -ctaH * 0.5f, ctaW * 0.5f, ctaH * 0.5f);
        fill.setColor(colCtaBg);
        canvas.drawRoundRect(rect, ctaH * 0.5f, ctaH * 0.5f, fill);
        stroke.setColor(colCtaBorder);
        stroke.setStrokeWidth(strokeThin);
        canvas.drawRoundRect(rect, ctaH * 0.5f, ctaH * 0.5f, stroke);

        float px = -ctaW * 0.19f;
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
        drawCenteredText(canvas, "ГРАТИ", ctaW * 0.07f, 0f);
        canvas.restore();

        // 6. Subtle bottom footer
        textPaint.setTextSize(11.0f * dp);
        textPaint.setColor(Color.argb(195, 235, 240, 245));
        drawCenteredTextShadow(canvas, "ARCore 6DoF • Двостволка • Укриття за столом", w * 0.5f, h - 26f * dp, dp);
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

    private void drawDemoBadgeAndRadar(Canvas canvas, int w, int h, float dp,
                                       int colGlass, int colHairline, int colTextMain,
                                       int colAccent, int colAccentLight) {
        // Centered compact live-demo status badge: "● ДЕМО • <фаза>"
        float bTop = 78f * dp;
        float bH = 26f * dp;
        float bCy = bTop + bH * 0.5f;
        String label = "ДЕМО • " + demoPhaseLabel;
        textPaint.setTextSize(11.5f * dp);
        float textW = textPaint.measureText(label);
        float bW = Math.min(w - 40f * dp, textW + 34f * dp);
        rect.set(w * 0.5f - bW * 0.5f, bTop, w * 0.5f + bW * 0.5f, bTop + bH);
        fill.setColor(colGlass);
        canvas.drawRoundRect(rect, bH * 0.5f, bH * 0.5f, fill);
        stroke.setColor(Color.argb(120, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1f, 1.0f * dp));
        canvas.drawRoundRect(rect, bH * 0.5f, bH * 0.5f, stroke);

        float dotAlpha = 0.55f + 0.45f * (float) Math.sin(uiTime * 5.2f);
        fill.setColor(Color.argb((int) (dotAlpha * 255), 107, 168, 169));
        canvas.drawCircle(rect.left + 12f * dp, bCy, 3.6f * dp, fill);

        textPaint.setColor(colAccentLight);
        drawCenteredText(canvas, label, rect.centerX() + 5f * dp, bCy);

        // Compact 360° Mini-Radar on upper-left (same Smoky Aqua palette)
        if (!entitySpawned) return;
        float r = 30f * dp;
        float cx = 16f * dp + r;
        float cy = 114f * dp + r;

        fill.setColor(Color.argb(165, 16, 21, 26));
        canvas.drawCircle(cx, cy, r, fill);
        stroke.setColor(Color.argb(180, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1.5f, 1.3f * dp));
        canvas.drawCircle(cx, cy, r, stroke);

        // Subtle inner range ring
        stroke.setColor(Color.argb(55, 255, 255, 255));
        stroke.setStrokeWidth(Math.max(1f, 0.8f * dp));
        canvas.drawCircle(cx, cy, r * 0.52f, stroke);

        // Camera FOV cone pointing straight up
        path.reset();
        path.moveTo(cx, cy);
        float coneAng = (float) Math.toRadians(31f);
        path.lineTo(cx - (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.lineTo(cx + (float) Math.sin(coneAng) * r * 0.92f, cy - (float) Math.cos(coneAng) * r * 0.92f);
        path.close();
        fill.setColor(Color.argb(65, 107, 168, 169));
        canvas.drawPath(path, fill);

        // Player dot
        fill.setColor(colTextMain);
        canvas.drawCircle(cx, cy, r * 0.10f, fill);

        // Live 3D creature blip mapped to 4.0m radar range
        float rad = (float) Math.toRadians(relYawDeg);
        float distNorm = Math.min(0.84f, Math.max(0.18f, distMeters / 4.0f));
        float gx = cx + (float) Math.sin(rad) * r * distNorm;
        float gy = cy - (float) Math.cos(rad) * r * distNorm;
        float blipPulse = 1f + (float) Math.sin(uiTime * 8f) * 0.20f;
        fill.setColor(0xFFEF5350);
        canvas.drawCircle(gx, gy, r * 0.16f * blipPulse, fill);
        stroke.setColor(Color.argb(230, 255, 234, 150));
        stroke.setStrokeWidth(Math.max(1.2f, 1.1f * dp));
        canvas.drawCircle(gx, gy, r * 0.16f * blipPulse, stroke);

        // Distance label below radar
        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(colTextMain);
        drawCenteredTextShadow(canvas, String.format("%.1f м", distMeters), cx, cy + r + 10f * dp, dp);
    }

    private void drawDemoAimReticle(Canvas canvas, int w, int h, float dp, int colGlass, int colAccent) {
        if (!entitySpawned) return;
        float targetX = demoTargetVisible ? demoTargetX : 0.5f;
        float targetY = demoTargetVisible ? demoTargetY : 0.40f;
        // Clamp softly inside unobstructed upper-middle camera area
        targetX = Math.max(0.20f, Math.min(0.80f, targetX));
        targetY = Math.max(0.22f, Math.min(0.54f, targetY));

        smoothDemoAimX += (targetX - smoothDemoAimX) * 0.12f;
        smoothDemoAimY += (targetY - smoothDemoAimY) * 0.12f;
        float cx = smoothDemoAimX * w;
        float cy = smoothDemoAimY * h;
        float r = (demoAimLocked ? 21f : 18f) * dp;

        stroke.setColor(demoAimLocked ? Color.argb(215, 255, 92, 92) : Color.argb(135, 184, 222, 223));
        stroke.setStrokeWidth(Math.max(1.5f, (demoAimLocked ? 1.8f : 1.2f) * dp));
        canvas.drawCircle(cx, cy, r, stroke);

        fill.setColor(demoAimLocked ? Color.argb(230, 255, 92, 92) : Color.argb(170, 244, 248, 250));
        canvas.drawCircle(cx, cy, 2.2f * dp, fill);

        if (demoHitConfirm > 0f) {
            stroke.setColor(Color.argb((int) (demoHitConfirm * 255), 255, 234, 100));
            stroke.setStrokeWidth(Math.max(2f, 2.2f * dp));
            float d1 = 7f * dp, d2 = 16f * dp;
            canvas.drawLine(cx - d2, cy - d2, cx - d1, cy - d1, stroke);
            canvas.drawLine(cx + d2, cy - d2, cx + d1, cy - d1, stroke);
            canvas.drawLine(cx - d2, cy + d2, cx - d1, cy + d1, stroke);
            canvas.drawLine(cx + d2, cy + d2, cx + d1, cy + d1, stroke);
        }

        if (demoReloading) {
            textPaint.setTextSize(10.5f * dp);
            textPaint.setColor(Color.argb(230, 255, 212, 96));
            drawCenteredTextShadow(canvas, "ПЕРЕЗАРЯДКА…", cx, cy + r + 12f * dp, dp);
        }
    }

    private void drawSoundToggleButton(Canvas canvas, int w, float dp, float topY,
                                       int colGlass, int colHairline, int colTextMain,
                                       int colTextMuted, int colAccent) {
        float sr = 21f * dp;
        float scx = w - 16f * dp - sr;
        float scy = topY + sr;
        soundBtnRect.set(scx - sr, scy - sr, scx + sr, scy + sr);

        fill.setColor(colGlass);
        canvas.drawOval(soundBtnRect, fill);
        stroke.setColor(soundEnabled ? Color.argb(195, 107, 168, 169) : colHairline);
        stroke.setStrokeWidth(Math.max(1.5f, 1.4f * dp));
        canvas.drawOval(soundBtnRect, stroke);

        // Crisp vector speaker cone
        float ir = 10.5f * dp;
        int iconCol = soundEnabled ? colTextMain : Color.argb(150, 200, 210, 218);
        float bx0 = scx - ir * 0.56f, bx1 = scx - ir * 0.22f;
        float by0 = scy - ir * 0.26f, by1 = scy + ir * 0.26f;
        float coneX = scx + ir * 0.16f;
        path.reset();
        path.moveTo(bx0, by0);
        path.lineTo(bx1, by0);
        path.lineTo(coneX, scy - ir * 0.56f);
        path.lineTo(coneX, scy + ir * 0.56f);
        path.lineTo(bx1, by1);
        path.lineTo(bx0, by1);
        path.close();
        fill.setColor(iconCol);
        canvas.drawPath(path, fill);

        stroke.setStrokeWidth(Math.max(1.8f, 1.8f * dp));
        if (soundEnabled) {
            stroke.setColor(iconCol);
            float w1 = ir * 0.42f;
            rect.set(coneX - w1 * 0.5f, scy - w1 * 0.9f, coneX + w1 * 1.15f, scy + w1 * 0.9f);
            canvas.drawArc(rect, -48f, 96f, false, stroke);
            float w2 = ir * 0.68f;
            rect.set(coneX - w2 * 0.4f, scy - w2 * 0.9f, coneX + w2 * 1.05f, scy + w2 * 0.9f);
            canvas.drawArc(rect, -50f, 100f, false, stroke);
        } else {
            stroke.setColor(0xFFEF5350);
            float d = ir * 0.68f;
            canvas.drawLine(scx - d * 0.72f, scy + d * 0.72f, scx + d * 0.82f, scy - d * 0.82f, stroke);
        }

        textPaint.setTextSize(10.0f * dp);
        textPaint.setColor(colTextMuted);
        drawCenteredTextShadow(canvas, "Звук", scx, scy + sr + 10f * dp, dp);
    }

    private void drawDevTrigger(Canvas canvas, int w, int h, float dp) {
        float tx = w - 34f * dp;
        float ty = h - 28f * dp;
        devTriggerRect.set(w - 72f * dp, h - 54f * dp, w, h);
        if (debugConfig != null && debugConfig.recActive) {
            float dotAlpha = 0.45f + 0.55f * (float) Math.sin(uiTime * 6.5f);
            fill.setColor(Color.argb((int) (dotAlpha * 255), 239, 83, 80));
            canvas.drawCircle(w - 78f * dp, ty, 5.2f * dp, fill);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setTextSize(12.5f * dp);
            textPaint.setColor(Color.argb(245, 255, 138, 128));
            drawCenteredText(canvas, "REC " + debugConfig.recFrames, w - 88f * dp, ty);
        }
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(12.5f * dp);
        textPaint.setColor(Color.argb(145, 255, 255, 255));
        drawCenteredText(canvas, ArDebugConfig.RELEASE_VERSION, tx, ty);
    }

    private void drawDevPanel(Canvas canvas, int w, int h, float dp) {
        final int colGlass = Color.argb(196, 18, 24, 30);
        final int colGlassDark = Color.argb(242, 10, 14, 19);
        final int colCard = Color.argb(232, 22, 29, 37);
        final int colHair = Color.argb(72, 255, 255, 255);
        final int colTxt = 0xFFF7FAFC;
        final int colMuted = Color.argb(235, 200, 212, 222);
        final int colDim = Color.argb(220, 168, 182, 194);
        final int colAqua = 0xFF6BA8A9;
        final int colAquaLight = 0xFFC8EAEA;
        final int colAquaBg = Color.argb(232, 28, 52, 55);

        float pad = 14f * dp;
        float gap = 10f * dp;
        float rowH = 68f * dp;
        float headerH = 44f * dp;
        float tabBarH = 40f * dp;
        float teleH = 30f * dp;
        float footerH = 22f * dp;
        int tab = Math.max(0, Math.min(2, debugConfig.activeTab));
        boolean recSupported = ArSessionRecorder.isSupported();
        float bodyH;
        if (tab == 2) {
            int nNotes = ArDebugConfig.RELEASE_NOTES.length;
            float lRowH = 52f * dp;
            float lRowNoteH = 58f * dp;
            float lGap = 6.5f * dp;
            float itemsH = 0f;
            for (int i = 0; i < nNotes; i++) {
                boolean hasN = !feedbackStore.getNote(i).isEmpty();
                itemsH += (hasN ? lRowNoteH : lRowH) + (i < nNotes - 1 ? lGap : 0f);
            }
            float genH = 42f * dp;
            float actH = 44f * dp;
            bodyH = itemsH + 8f * dp + genH + 9f * dp + actH;
        } else {
            int rowCount = (tab == 0) ? (recSupported ? 2 : 1) : 2;
            bodyH = (rowCount * rowH) + Math.max(0, rowCount - 1) * gap;
        }
        float totalH = headerH + 8f * dp + tabBarH + 10f * dp + teleH + 10f * dp + bodyH + footerH + 22f * dp;

        float px0 = 8f * dp;
        float px1 = w - 8f * dp;
        float py1 = h - 12f * dp;
        float py0 = Math.max(60f * dp, py1 - totalH);
        devPanelRect.set(px0, py0, px1, py1);

        fill.setColor(colGlassDark);
        canvas.drawRoundRect(devPanelRect, 22f * dp, 22f * dp, fill);
        stroke.setColor(Color.argb(200, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(2.0f, 1.8f * dp));
        canvas.drawRoundRect(devPanelRect, 22f * dp, 22f * dp, stroke);

        // Header: title, Reset pill, Close X
        float hy = py0 + 28f * dp;
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(17.5f * dp);
        textPaint.setColor(colTxt);
        drawLeftText(canvas, "DEV • Diagnostics", px0 + pad, hy);

        textPaint.setTextAlign(Paint.Align.CENTER);
        devResetRect.set(px1 - 126f * dp, hy - 16f * dp, px1 - 54f * dp, hy + 16f * dp);
        fill.setColor(colGlass);
        canvas.drawRoundRect(devResetRect, 16f * dp, 16f * dp, fill);
        stroke.setColor(colHair);
        stroke.setStrokeWidth(Math.max(1.2f, 1.1f * dp));
        canvas.drawRoundRect(devResetRect, 16f * dp, 16f * dp, stroke);
        textPaint.setTextSize(13.0f * dp);
        textPaint.setColor(colMuted);
        drawCenteredText(canvas, "Reset", devResetRect.centerX(), hy);

        float cxX = px1 - 28f * dp;
        float xr = 17f * dp;
        devCloseRect.set(cxX - xr, hy - xr, cxX + xr, hy + xr);
        fill.setColor(colGlass);
        canvas.drawOval(devCloseRect, fill);
        stroke.setColor(colHair);
        canvas.drawOval(devCloseRect, stroke);
        stroke.setColor(colTxt);
        stroke.setStrokeWidth(Math.max(2.0f, 2.0f * dp));
        float xc = 6.2f * dp;
        canvas.drawLine(cxX - xc, hy - xc, cxX + xc, hy + xc, stroke);
        canvas.drawLine(cxX + xc, hy - xc, cxX - xc, hy + xc, stroke);

        // Segmented 2-tab bar: General | Render
        float tabTop = hy + 26f * dp;
        float tabInnerPad = 4f * dp;
        rect.set(px0 + pad, tabTop, px1 - pad, tabTop + tabBarH);
        fill.setColor(Color.argb(230, 18, 24, 30));
        canvas.drawRoundRect(rect, tabBarH * 0.5f, tabBarH * 0.5f, fill);
        stroke.setColor(colHair);
        stroke.setStrokeWidth(Math.max(1.2f, 1.1f * dp));
        canvas.drawRoundRect(rect, tabBarH * 0.5f, tabBarH * 0.5f, stroke);

        float tabW = (rect.width() - tabInnerPad * 2f) / 3f;
        String[] tabLabels = { "General", "Render", "Log" };
        for (int i = 0; i < 3; i++) {
            float tx0 = rect.left + tabInnerPad + i * tabW;
            devTabRects[i].set(tx0, tabTop + tabInnerPad, tx0 + tabW, tabTop + tabBarH - tabInnerPad);
            boolean activeTab = (tab == i);
            if (activeTab) {
                fill.setColor(colAqua);
                canvas.drawRoundRect(devTabRects[i], (tabBarH - tabInnerPad * 2f) * 0.5f,
                    (tabBarH - tabInnerPad * 2f) * 0.5f, fill);
            }
            textPaint.setTextSize(14.0f * dp);
            textPaint.setColor(activeTab ? 0xFF0C1416 : colMuted);
            drawCenteredText(canvas, tabLabels[i], devTabRects[i].centerX(), devTabRects[i].centerY());
        }

        // Live telemetry strip
        float ty = tabTop + tabBarH + 10f * dp + teleH * 0.5f;
        rect.set(px0 + pad, ty - teleH * 0.5f, px1 - pad, ty + teleH * 0.5f);
        fill.setColor(Color.argb(238, 26, 36, 46));
        canvas.drawRoundRect(rect, 9f * dp, 9f * dp, fill);
        String tele;
        if (tab == 2) {
            tele = String.format("%s  •  OK: %d/%d  •  FIX: %d  •  Заметок: %d",
                ArDebugConfig.RELEASE_VERSION, feedbackStore.countOk(),
                feedbackStore.getCount(), feedbackStore.countFix(), feedbackStore.countNotes());
        } else {
            tele = (debugConfig.depthWidth > 0)
                ? String.format("D:%dx%d r:%.1f v:%.1f f:%.2f W:%d %s",
                    debugConfig.depthWidth, debugConfig.depthHeight,
                    debugConfig.centerRealDepthM, debugConfig.entityVirtDepthM,
                    debugConfig.camFloorHeightM, debugConfig.wallsDetectedCount, debugConfig.obstacleState)
                : String.format("Depth: N/A  f:%.2fm  W:%d", debugConfig.camFloorHeightM, debugConfig.wallsDetectedCount);
        }
        textPaint.setTextSize(12.2f * dp);
        textPaint.setColor(colAquaLight);
        drawCenteredText(canvas, tele, w * 0.5f, ty);

        float curY = ty + teleH * 0.5f + 10f * dp;

        if (tab == 0) {
            // TAB 0: General (Test Sector + REC button on Android 10+)
            drawDevToggleRow(canvas, px0 + pad, curY, px1 - pad, rowH, dp,
                devToggleRects[5],
                "Test Sector",
                "Random modes in +-38 deg cone",
                debugConfig.renderTestMotionEnabled,
                debugConfig.renderTestMotionEnabled ? "ON" : "OFF",
                colCard, colHair, colTxt, colDim, colAquaBg, colAqua);
            if (recSupported) {
                curY += rowH + gap;
                String recDesc = debugConfig.recActive
                    ? String.format("%.1fs • %df • tap to stop", debugConfig.recElapsedSec, debugConfig.recFrames)
                    : (debugConfig.recStatus + " • tap to name & record");
                int recActiveBg = Color.argb(235, 92, 28, 30);
                int recActiveBadge = 0xFFEF5350;
                drawDevToggleRow(canvas, px0 + pad, curY, px1 - pad, rowH, dp,
                    devRecToggleRect,
                    "REC Session",
                    recDesc,
                    debugConfig.recActive,
                    debugConfig.recActive ? "STOP" : "REC",
                    colCard, colHair, colTxt, colDim, recActiveBg, recActiveBadge);
            }
        } else if (tab == 1) {
            // TAB 1: Render (Spider Shadow is always ON by default)
            drawDevStepperRow(canvas, px0 + pad, curY, px1 - pad, rowH, dp,
                "Occlusion Margin", "Higher = less air clipping",
                debugConfig.occlusionMarginMm + " mm", devMarginMinusRect, devMarginPlusRect,
                colCard, colHair, colTxt, colDim, colAquaBg, colAqua, colAquaLight);
            curY += rowH + gap;

            drawDevStepperRow(canvas, px0 + pad, curY, px1 - pad, rowH, dp,
                "Max Depth Range", "Lower cuts far-field noise",
                String.format("%.1f m", debugConfig.maxDepthMeters), devRangeMinusRect, devRangePlusRect,
                colCard, colHair, colTxt, colDim, colAquaBg, colAqua, colAquaLight);
        } else {
            // TAB 2: Interactive feedback checklist (OK / Edit / Voice + general note + Copy & Share)
            drawDevFeedbackTab(canvas, px0 + pad, curY, px1 - pad, dp,
                colGlass, colCard, colHair, colTxt, colMuted, colAqua, colAquaLight);
        }

        // Footer hint + restore centered alignment
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(11.4f * dp);
        textPaint.setColor(colMuted);
        String footer = (tab == 2)
            ? "Tap item: details  |  Box: OK  |  Mic: voice"
            : "Changes apply live  |  Tap X to close";
        drawCenteredText(canvas, footer, w * 0.5f, py1 - 15f * dp);
    }

    private void drawDevFeedbackTab(Canvas canvas, float x0, float startY, float x1, float dp,
                                    int colGlass, int colCard, int colHair, int colTxt,
                                    int colMuted, int colAqua, int colAquaLight) {
        final int colCardOk = Color.argb(238, 20, 44, 46);
        final int colCardFix = Color.argb(240, 52, 34, 18);
        final int colGreen = 0xFF66E098;
        final int colGreenBg = Color.argb(255, 26, 78, 52);
        final int colAmber = 0xFFFFC14A;
        final int colAmberBg = Color.argb(255, 96, 62, 16);

        float curY = startY;
        float lGap = 6.5f * dp;
        String[] labels = ArDebugConfig.RELEASE_NOTES;
        int n = Math.min(labels.length, devLogCheckRects.length);
        float maxTextWBase = (x1 - x0) - 134f * dp;

        for (int i = 0; i < n; i++) {
            int st = feedbackStore.getStatus(i);
            String note = feedbackStore.getNote(i);
            boolean hasNote = !note.isEmpty();
            float rh = (hasNote ? 58f : 52f) * dp;

            int bgCol = (st == ArDevFeedbackStore.STATUS_OK) ? colCardOk
                : (st == ArDevFeedbackStore.STATUS_FIX ? colCardFix : colCard);
            int bdCol = (st == ArDevFeedbackStore.STATUS_OK) ? Color.argb(175, 102, 224, 152)
                : (st == ArDevFeedbackStore.STATUS_FIX ? Color.argb(200, 255, 193, 74) : colHair);

            devLogRowRects[i].set(x0, curY, x1, curY + rh);
            rect.set(x0, curY, x1, curY + rh);
            fill.setColor(bgCol);
            canvas.drawRoundRect(rect, 12f * dp, 12f * dp, fill);
            stroke.setColor(bdCol);
            stroke.setStrokeWidth(Math.max(1.2f, (st == 0 ? 1.1f : 1.4f) * dp));
            canvas.drawRoundRect(rect, 12f * dp, 12f * dp, stroke);

            // Checkbox (left)
            float cbR = 14.5f * dp;
            float cbCx = x0 + 11f * dp + cbR;
            float cbCy = curY + rh * 0.5f;
            devLogCheckRects[i].set(cbCx - cbR - 5f * dp, curY, cbCx + cbR + 5f * dp, curY + rh);
            rect.set(cbCx - cbR, cbCy - cbR, cbCx + cbR, cbCy + cbR);
            if (st == ArDevFeedbackStore.STATUS_OK) {
                fill.setColor(colGreenBg);
                canvas.drawRoundRect(rect, 8f * dp, 8f * dp, fill);
                stroke.setColor(colGreen);
                stroke.setStrokeWidth(Math.max(1.8f, 1.8f * dp));
                canvas.drawRoundRect(rect, 8f * dp, 8f * dp, stroke);
                drawVectorCheck(canvas, cbCx, cbCy, cbR * 0.62f, colGreen, 2.3f * dp);
            } else if (st == ArDevFeedbackStore.STATUS_FIX) {
                fill.setColor(colAmberBg);
                canvas.drawRoundRect(rect, 8f * dp, 8f * dp, fill);
                stroke.setColor(colAmber);
                stroke.setStrokeWidth(Math.max(1.8f, 1.8f * dp));
                canvas.drawRoundRect(rect, 8f * dp, 8f * dp, stroke);
                drawVectorWarn(canvas, cbCx, cbCy, cbR * 0.62f, colAmber, 2.3f * dp);
            } else {
                fill.setColor(Color.argb(240, 32, 40, 50));
                canvas.drawRoundRect(rect, 8f * dp, 8f * dp, fill);
                stroke.setColor(Color.argb(115, 255, 255, 255));
                stroke.setStrokeWidth(Math.max(1.4f, 1.4f * dp));
                canvas.drawRoundRect(rect, 8f * dp, 8f * dp, stroke);
            }

            // Title (+ note preview if present)
            float tx = cbCx + cbR + 10f * dp;
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTextSize(11.8f * dp);
            textPaint.setColor(st == ArDevFeedbackStore.STATUS_OK ? Color.argb(245, 218, 242, 232) : colTxt);
            String line = (i + 1) + ". " + labels[i];
            if (hasNote) {
                drawLeftText(canvas, fitText(line, maxTextWBase), tx, curY + rh * 0.34f);
                textPaint.setTextSize(10.0f * dp);
                textPaint.setColor(colAmber);
                drawLeftText(canvas, fitText("\"" + note + "\"", maxTextWBase), tx, curY + rh * 0.72f);
            } else {
                drawLeftText(canvas, fitText(line, maxTextWBase), tx, curY + rh * 0.5f);
            }

            // Right visible buttons: [pencil] [mic]
            float btnR = 16.0f * dp;
            float micCx = x1 - 10f * dp - btnR;
            float penCx = micCx - btnR * 2f - 7f * dp;
            float btnCy = curY + rh * 0.5f;
            devLogPenRects[i].set(penCx - btnR - 2f * dp, btnCy - btnR - 2f * dp, penCx + btnR + 2f * dp, btnCy + btnR + 2f * dp);
            devLogMicRects[i].set(micCx - btnR - 2f * dp, btnCy - btnR - 2f * dp, micCx + btnR + 2f * dp, btnCy + btnR + 2f * dp);

            fill.setColor(Color.argb(245, 38, 48, 58));
            canvas.drawCircle(penCx, btnCy, btnR, fill);
            stroke.setColor(colHair);
            stroke.setStrokeWidth(Math.max(1.1f, 1.1f * dp));
            canvas.drawCircle(penCx, btnCy, btnR, stroke);
            drawVectorPencil(canvas, penCx, btnCy, btnR * 0.52f, colAquaLight, 2.0f * dp);

            boolean isFix = (st == ArDevFeedbackStore.STATUS_FIX);
            fill.setColor(isFix ? colAmberBg : Color.argb(245, 30, 54, 58));
            canvas.drawCircle(micCx, btnCy, btnR, fill);
            stroke.setColor(isFix ? colAmber : Color.argb(200, 107, 168, 169));
            stroke.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
            canvas.drawCircle(micCx, btnCy, btnR, stroke);
            drawVectorMic(canvas, micCx, btnCy, btnR * 0.52f, isFix ? colAmber : colAquaLight, 1.7f * dp);

            curY += rh + lGap;
        }

        // General freeform note row
        curY += 1.5f * dp;
        float genH = 42f * dp;
        devLogGenRowRect.set(x0, curY, x1, curY + genH);
        rect.set(x0, curY, x1, curY + genH);
        fill.setColor(Color.argb(235, 24, 33, 42));
        canvas.drawRoundRect(rect, 11f * dp, 11f * dp, fill);
        stroke.setColor(Color.argb(135, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1.1f, 1.1f * dp));
        canvas.drawRoundRect(rect, 11f * dp, 11f * dp, stroke);

        String gen = feedbackStore.getGeneralNote();
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(11.3f * dp);
        textPaint.setColor(gen.isEmpty() ? colMuted : colAquaLight);
        String genText = gen.isEmpty() ? "+ Общая заметка / идея" : ("+ \"" + gen + "\"");
        drawLeftText(canvas, fitText(genText, (x1 - x0) - 98f * dp), x0 + 13f * dp, curY + genH * 0.5f);

        float btnR2 = 14.5f * dp;
        float m2x = x1 - 10f * dp - btnR2;
        float p2x = m2x - btnR2 * 2f - 7f * dp;
        float gCy = curY + genH * 0.5f;
        devLogGenPenRect.set(p2x - btnR2 - 2f * dp, gCy - btnR2 - 2f * dp, p2x + btnR2 + 2f * dp, gCy + btnR2 + 2f * dp);
        devLogGenMicRect.set(m2x - btnR2 - 2f * dp, gCy - btnR2 - 2f * dp, m2x + btnR2 + 2f * dp, gCy + btnR2 + 2f * dp);
        fill.setColor(Color.argb(245, 38, 48, 58));
        canvas.drawCircle(p2x, gCy, btnR2, fill);
        stroke.setColor(colHair);
        stroke.setStrokeWidth(Math.max(1.0f, 1.0f * dp));
        canvas.drawCircle(p2x, gCy, btnR2, stroke);
        drawVectorPencil(canvas, p2x, gCy, btnR2 * 0.52f, colAquaLight, 1.9f * dp);

        fill.setColor(Color.argb(245, 30, 54, 58));
        canvas.drawCircle(m2x, gCy, btnR2, fill);
        stroke.setColor(Color.argb(200, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1.1f, 1.1f * dp));
        canvas.drawCircle(m2x, gCy, btnR2, stroke);
        drawVectorMic(canvas, m2x, gCy, btnR2 * 0.52f, colAquaLight, 1.6f * dp);

        // Action bar: [Copy]  [Share]
        curY += genH + 9f * dp;
        float actH = 44f * dp;
        float gapA = 10f * dp;
        float copyW = (x1 - x0 - gapA) * 0.52f;
        devLogCopyRect.set(x0, curY, x0 + copyW, curY + actH);
        devLogShareRect.set(x0 + copyW + gapA, curY, x1, curY + actH);

        fill.setColor(colAqua);
        canvas.drawRoundRect(devLogCopyRect, actH * 0.5f, actH * 0.5f, fill);
        stroke.setColor(Color.argb(185, 195, 228, 228));
        stroke.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
        canvas.drawRoundRect(devLogCopyRect, actH * 0.5f, actH * 0.5f, stroke);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(14.0f * dp);
        textPaint.setColor(0xFF0C1416);
        drawCenteredText(canvas, "Copy", devLogCopyRect.centerX(), devLogCopyRect.centerY());

        fill.setColor(colGlass);
        canvas.drawRoundRect(devLogShareRect, actH * 0.5f, actH * 0.5f, fill);
        stroke.setColor(colHair);
        stroke.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
        canvas.drawRoundRect(devLogShareRect, actH * 0.5f, actH * 0.5f, stroke);
        textPaint.setTextSize(14.0f * dp);
        textPaint.setColor(colMuted);
        drawCenteredText(canvas, "Share", devLogShareRect.centerX(), devLogShareRect.centerY());
    }

    private String fitText(String src, float maxW) {
        if (src == null || src.isEmpty() || textPaint.measureText(src) <= maxW) return src;
        String ell = "…";
        int len = src.length();
        while (len > 2 && textPaint.measureText(src.substring(0, len) + ell) > maxW) {
            len--;
        }
        return src.substring(0, len) + ell;
    }

    private void drawVectorCheck(Canvas canvas, float cx, float cy, float r, int color, float sw) {
        stroke.setColor(color);
        stroke.setStrokeWidth(sw);
        path.reset();
        path.moveTo(cx - r * 0.72f, cy + r * 0.04f);
        path.lineTo(cx - r * 0.16f, cy + r * 0.62f);
        path.lineTo(cx + r * 0.80f, cy - r * 0.62f);
        canvas.drawPath(path, stroke);
    }

    private void drawVectorWarn(Canvas canvas, float cx, float cy, float r, int color, float sw) {
        stroke.setColor(color);
        stroke.setStrokeWidth(sw);
        canvas.drawLine(cx, cy - r * 0.74f, cx, cy + r * 0.22f, stroke);
        fill.setColor(color);
        canvas.drawCircle(cx, cy + r * 0.66f, r * 0.20f, fill);
    }

    private void drawVectorPencil(Canvas canvas, float cx, float cy, float r, int color, float sw) {
        stroke.setColor(color);
        stroke.setStrokeWidth(sw);
        canvas.drawLine(cx - r * 0.50f, cy + r * 0.50f, cx + r * 0.58f, cy - r * 0.58f, stroke);
        fill.setColor(color);
        path.reset();
        path.moveTo(cx - r * 0.84f, cy + r * 0.84f);
        path.lineTo(cx - r * 0.30f, cy + r * 0.68f);
        path.lineTo(cx - r * 0.68f, cy + r * 0.30f);
        path.close();
        canvas.drawPath(path, fill);
    }

    private void drawVectorMic(Canvas canvas, float cx, float cy, float r, int color, float sw) {
        fill.setColor(color);
        rect.set(cx - r * 0.36f, cy - r * 0.88f, cx + r * 0.36f, cy + r * 0.16f);
        canvas.drawRoundRect(rect, r * 0.36f, r * 0.36f, fill);
        stroke.setColor(color);
        stroke.setStrokeWidth(sw);
        rect.set(cx - r * 0.68f, cy - r * 0.34f, cx + r * 0.68f, cy + r * 0.56f);
        canvas.drawArc(rect, 0f, 180f, false, stroke);
        canvas.drawLine(cx, cy + r * 0.56f, cx, cy + r * 0.90f, stroke);
        canvas.drawLine(cx - r * 0.42f, cy + r * 0.90f, cx + r * 0.42f, cy + r * 0.90f, stroke);
    }

    private void drawDevToggleRow(Canvas canvas, float x0, float y0, float x1, float rowH, float dp,
                                  RectF targetRect, String title, String desc, boolean isOn, String badge,
                                  int colCard, int colHair, int colTxt, int colDim,
                                  int colAquaBg, int colAqua) {
        targetRect.set(x0, y0, x1, y0 + rowH);
        fill.setColor(isOn ? colAquaBg : colCard);
        canvas.drawRoundRect(targetRect, 14f * dp, 14f * dp, fill);
        stroke.setColor(isOn ? Color.argb(195, 107, 168, 169) : colHair);
        stroke.setStrokeWidth(Math.max(1.2f, (isOn ? 1.8f : 1.2f) * dp));
        canvas.drawRoundRect(targetRect, 14f * dp, 14f * dp, stroke);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(15.5f * dp);
        textPaint.setColor(colTxt);
        drawLeftText(canvas, title, x0 + 14f * dp, y0 + 23.0f * dp);

        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(colDim);
        drawLeftText(canvas, desc, x0 + 14f * dp, y0 + 46.5f * dp);

        float bw = 86f * dp;
        float bh = 36f * dp;
        float bx0 = x1 - bw - 12f * dp;
        float by0 = y0 + (rowH - bh) * 0.5f;
        rect.set(bx0, by0, bx0 + bw, by0 + bh);
        fill.setColor(isOn ? colAqua : Color.argb(235, 58, 66, 76));
        canvas.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, fill);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(13.5f * dp);
        textPaint.setColor(isOn ? 0xFF0C1416 : colTxt);
        drawCenteredText(canvas, badge, rect.centerX(), rect.centerY());
    }

    private void drawDevStepperRow(Canvas canvas, float x0, float y0, float x1, float rowH, float dp,
                                   String title, String desc, String valueText,
                                   RectF minusRect, RectF plusRect,
                                   int colCard, int colHair, int colTxt, int colDim,
                                   int colAquaBg, int colAqua, int colAquaLight) {
        rect.set(x0, y0, x1, y0 + rowH);
        fill.setColor(colCard);
        canvas.drawRoundRect(rect, 14f * dp, 14f * dp, fill);
        stroke.setColor(colHair);
        stroke.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
        canvas.drawRoundRect(rect, 14f * dp, 14f * dp, stroke);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(15.5f * dp);
        textPaint.setColor(colTxt);
        drawLeftText(canvas, title, x0 + 14f * dp, y0 + 23.0f * dp);

        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(colDim);
        drawLeftText(canvas, desc, x0 + 14f * dp, y0 + 46.5f * dp);

        float br = 20.0f * dp;
        float cy = y0 + rowH * 0.5f;
        float plusCx = x1 - 30f * dp;
        float minusCx = x1 - 144f * dp;
        minusRect.set(minusCx - br, cy - br, minusCx + br, cy + br);
        plusRect.set(plusCx - br, cy - br, plusCx + br, cy + br);

        fill.setColor(colAquaBg);
        stroke.setColor(Color.argb(210, 107, 168, 169));
        stroke.setStrokeWidth(Math.max(1.4f, 1.4f * dp));
        canvas.drawOval(minusRect, fill);
        canvas.drawOval(minusRect, stroke);
        canvas.drawOval(plusRect, fill);
        canvas.drawOval(plusRect, stroke);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(21.0f * dp);
        textPaint.setColor(colAquaLight);
        drawCenteredText(canvas, "-", minusCx, cy);
        drawCenteredText(canvas, "+", plusCx, cy);

        textPaint.setTextSize(14.5f * dp);
        textPaint.setColor(colTxt);
        drawCenteredText(canvas, valueText, (minusCx + plusCx) * 0.5f, cy);
    }

    private void drawLeftText(Canvas canvas, String text, float x, float cy) {
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        canvas.drawText(text, x, cy - (fm.ascent + fm.descent) * 0.5f, textPaint);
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

    private void drawAttackEffect(Canvas canvas, int w, int h, float intensity) {
        if (selectedEntityIdx == 0) {
            drawSpiderBiteEffect(canvas, w, h, intensity);
        } else {
            drawSingularityAttackEffect(canvas, w, h, intensity);
        }
    }

    private void drawSpiderBiteEffect(Canvas canvas, int w, int h, float p) {
        // Keep the REAL 3D spider model clearly visible — subtle pulsing crimson danger vignette only!
        float pulse = 0.78f + 0.22f * (float) Math.sin(uiTime * 16f);
        float maxR = (float) Math.hypot(w * 0.5f, h * 0.5f);
        int vigA = (int) (Math.min(1f, p) * 165f * pulse);
        fill.setShader(new RadialGradient(w * 0.5f, h * 0.45f, maxR,
            new int[] { Color.TRANSPARENT,
                Color.argb((int) (vigA * 0.35f), 140, 8, 16),
                Color.argb(vigA, 195, 10, 22) },
            new float[] { 0.48f, 0.78f, 1.0f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, w, h, fill);
        fill.setShader(null);
    }

    private void drawSingularityAttackEffect(Canvas canvas, int w, int h, float p) {
        float cx = demoTargetVisible
            ? Math.max(0.18f, Math.min(0.82f, demoTargetX)) * w
            : w * 0.5f;
        float cy = demoTargetVisible
            ? Math.max(0.18f, Math.min(0.72f, demoTargetY)) * h
            : h * 0.48f;
        float maxR = (float) Math.hypot(w * 0.5f, h * 0.5f);
        // Smoothstep ramp so attack builds cleanly with zero sudden pop or chaotic strobe
        float ease = p * p * (3f - 2f * p);

        // 1. Subtle edge focus vignette (keeps the room and 3D Cyber Eye completely readable)
        int vigA = (int) (ease * 115f);
        fill.setShader(new RadialGradient(cx, cy, maxR,
            new int[] { Color.TRANSPARENT,
                Color.argb((int) (vigA * 0.35f), 12, 24, 48),
                Color.argb(vigA, 0, 96, 138) },
            new float[] { 0.45f, 0.78f, 1.0f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, w, h, fill);
        fill.setShader(null);

        // 2. Two gentle, slow-rotating focus rings right around the 3D Cyber Eye
        float eyeRingR = w * (0.14f + 0.06f * ease);
        for (int rIdx = 0; rIdx < 2; rIdx++) {
            canvas.save();
            canvas.translate(cx, cy);
            float tilt = (rIdx == 0 ? 18f : -28f) + uiTime * (rIdx == 0 ? 38f : -26f);
            canvas.rotate(tilt);
            float rx = eyeRingR * (1.20f + rIdx * 0.28f);
            float ry = eyeRingR * (0.38f + rIdx * 0.12f);
            rect.set(-rx, -ry, rx, ry);
            int ringA = (int) (ease * (rIdx == 0 ? 165 : 115));
            stroke.setColor(rIdx == 0 ? Color.argb(ringA, 60, 232, 255)
                : Color.argb(ringA, 255, 78, 128));
            stroke.setStrokeWidth(Math.max(1.8f, w * (0.007f - rIdx * 0.002f)));
            canvas.drawOval(rect, stroke);
            canvas.restore();
        }

        // 3. Smooth continuous beam flowing straight from the eye into the center of the player's view
        if (ease > 0.22f) {
            float beamP = (ease - 0.22f) / 0.78f;
            float hitX = w * 0.5f;
            float hitY = h * 0.48f;
            float breathe = 0.92f + 0.08f * (float) Math.sin(uiTime * 6f);

            // Soft cyan beam bridge + white core (no jagged lightning, no flashing explosion)
            float shaftW = w * (0.024f + 0.032f * beamP) * breathe;
            stroke.setColor(Color.argb((int) (beamP * 110f), 40, 228, 255));
            stroke.setStrokeWidth(shaftW * 2.2f);
            canvas.drawLine(cx, cy, hitX, hitY, stroke);
            stroke.setColor(Color.argb((int) (beamP * 215f), 235, 252, 255));
            stroke.setStrokeWidth(shaftW * 0.65f);
            canvas.drawLine(cx, cy, hitX, hitY, stroke);

            // 2 calm smooth rings gliding out of the eye straight toward the viewer
            for (int rIdx = 0; rIdx < 2; rIdx++) {
                float phase = ((uiTime * 1.25f + rIdx * 0.5f) % 1.0f);
                float ringR = w * 0.07f + maxR * 0.78f * phase;
                int ringA = (int) (beamP * (1f - phase * 0.80f) * 135f);
                stroke.setColor(Color.argb(ringA, 85, 236, 255));
                stroke.setStrokeWidth(Math.max(2.0f, w * (0.011f - phase * 0.005f)));
                canvas.drawCircle(cx, cy, ringR, stroke);
            }

            // Soft steady muzzle glow on the eye itself
            float eyeFlareR = w * (0.13f + 0.08f * beamP) * breathe;
            fill.setShader(new RadialGradient(cx, cy, eyeFlareR,
                new int[] { Color.argb((int) (beamP * 200f), 255, 255, 255),
                    Color.argb((int) (beamP * 135f), 0, 230, 255),
                    Color.TRANSPARENT },
                new float[] { 0f, 0.42f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, eyeFlareR, fill);
            fill.setShader(null);

            // Gentle center glow where the beam meets your face (calm & readable, not blinding)
            float visorR = w * 0.42f;
            fill.setShader(new RadialGradient(hitX, hitY, visorR,
                new int[] { Color.argb((int) (beamP * 92f * breathe), 210, 248, 255),
                    Color.argb((int) (beamP * 48f * breathe), 0, 200, 240),
                    Color.TRANSPARENT },
                new float[] { 0f, 0.48f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawCircle(hitX, hitY, visorR, fill);
            fill.setShader(null);
        }
    }

    private void drawGameplayHud(Canvas canvas, int w, int h) {
        // 1. Dramatic creature attack VFX (Spider biting jaws / Cyber Eye black hole singularity)
        if (lungeScare > 0.05f) {
            drawAttackEffect(canvas, w, h, Math.min(1f, lungeScare));
        }

        // 2. Muzzle flash illumination
        if (muzzleFlash > 0.05f) {
            fill.setColor(Color.argb((int) (muzzleFlash * 95), 255, 220, 140));
            canvas.drawRect(0f, 0f, w, h, fill);
        }

        // 3. Top status pill + Back-to-Menu (X) + Sound toggle
        drawTopHud(canvas, w, h);
        float dpHud = Math.min(w / 411f, h / 730f);
        drawSoundToggleButton(canvas, w, dpHud, h * 0.036f + h * 0.056f + 12f * dpHud,
            Color.argb(182, 16, 21, 26), Color.argb(58, 255, 255, 255),
            0xFFF4F8FA, Color.argb(225, 198, 208, 214), 0xFF6BA8A9);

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

        String badge = "Depth: " + (depthHardwareActive ? "ON" : "…")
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

        // Top-right: single clean [✕ Меню] button
        gameMenuBtnRect.set(w * 0.70f, top, w * 0.97f, top + h * 0.056f);
        fill.setColor(Color.argb(185, 28, 16, 48));
        canvas.drawRoundRect(gameMenuBtnRect, 26f, 26f, fill);
        stroke.setColor(0xFFFF8A65);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(gameMenuBtnRect, 26f, 26f, stroke);
        textPaint.setTextSize(w * 0.033f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText("✕ Меню", gameMenuBtnRect.centerX(), gameMenuBtnRect.centerY() + w * 0.012f, textPaint);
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

        if (debugConfig != null && debugConfig.panelOpen) {
            if (devCloseRect.contains(x, y)) {
                debugConfig.panelOpen = false;
                return true;
            }
            if (devResetRect.contains(x, y)) {
                if (debugConfig.activeTab == 2) {
                    if (listener != null) listener.onFeedbackReset();
                } else {
                    debugConfig.resetDefaults();
                }
                return true;
            }
            for (int i = 0; i < devTabRects.length; i++) {
                if (devTabRects[i].contains(x, y)) {
                    debugConfig.activeTab = i;
                    return true;
                }
            }
            if (debugConfig.activeTab == 0) {
                if (devToggleRects[5].contains(x, y)) {
                    debugConfig.renderTestMotionEnabled = !debugConfig.renderTestMotionEnabled;
                    return true;
                }
                if (ArSessionRecorder.isSupported() && devRecToggleRect.contains(x, y)) {
                    if (listener != null) listener.onToggleRec();
                    return true;
                }
            } else if (debugConfig.activeTab == 1) {
                if (devMarginMinusRect.contains(x, y)) {
                    debugConfig.stepMarginMm(-50);
                    return true;
                }
                if (devMarginPlusRect.contains(x, y)) {
                    debugConfig.stepMarginMm(50);
                    return true;
                }
                if (devRangeMinusRect.contains(x, y)) {
                    debugConfig.stepMaxDepthMeters(-0.5f);
                    return true;
                }
                if (devRangePlusRect.contains(x, y)) {
                    debugConfig.stepMaxDepthMeters(0.5f);
                    return true;
                }
            } else if (debugConfig.activeTab == 2) {
                for (int i = 0; i < devLogCheckRects.length; i++) {
                    if (devLogCheckRects[i].contains(x, y)) {
                        if (listener != null) listener.onFeedbackToggle(i);
                        return true;
                    }
                    if (devLogMicRects[i].contains(x, y)) {
                        if (listener != null) listener.onFeedbackVoiceNote(i);
                        return true;
                    }
                    if (devLogPenRects[i].contains(x, y)) {
                        if (listener != null) listener.onFeedbackEditNote(i);
                        return true;
                    }
                    if (devLogRowRects[i].contains(x, y)) {
                        if (listener != null) listener.onFeedbackOpenDetail(i);
                        return true;
                    }
                }
                if (devLogGenMicRect.contains(x, y)) {
                    if (listener != null) listener.onFeedbackVoiceNote(-1);
                    return true;
                }
                if (devLogGenPenRect.contains(x, y)) {
                    if (listener != null) listener.onFeedbackEditNote(-1);
                    return true;
                }
                if (devLogGenRowRect.contains(x, y)) {
                    if (listener != null) listener.onFeedbackOpenDetail(-1);
                    return true;
                }
                if (devLogCopyRect.contains(x, y)) {
                    if (listener != null) listener.onFeedbackCopy();
                    return true;
                }
                if (devLogShareRect.contains(x, y)) {
                    if (listener != null) listener.onFeedbackShare();
                    return true;
                }
            }
            if (devPanelRect.contains(x, y)) {
                return true;
            }
        }

        if (debugConfig != null && devTriggerRect.contains(x, y)) {
            debugConfig.panelOpen = !debugConfig.panelOpen;
            return true;
        }

        if (inStartMenu) {
            if (menu2dRect.contains(x, y)) {
                if (listener != null) listener.onSwitch2d();
                return true;
            }
            if (menuExitRect.contains(x, y)) {
                if (listener != null) listener.onExitApp();
                return true;
            }
            if (soundBtnRect.contains(x, y)) {
                soundEnabled = !soundEnabled;
                if (listener != null) listener.onToggleSound();
                return true;
            }
            if (entityPrevRect.contains(x, y)) {
                selectedEntityIdx = (selectedEntityIdx + ENTITY_NAMES.length - 1) % ENTITY_NAMES.length;
                if (listener != null) listener.onSelectEntity(selectedEntityIdx);
                return true;
            }
            if (entityNextRect.contains(x, y)) {
                selectedEntityIdx = (selectedEntityIdx + 1) % ENTITY_NAMES.length;
                if (listener != null) listener.onSelectEntity(selectedEntityIdx);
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
        if (soundBtnRect.contains(x, y)) {
            soundEnabled = !soundEnabled;
            if (listener != null) listener.onToggleSound();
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
