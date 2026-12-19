package com.goblinking.ar;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;

/**
 * Main 60 FPS transparent AR overlay view: updates physics, projects the Goblin King
 * using 360-degree room orientation, handles weapon throwing, and draws the simple Ukrainian UI.
 */
public class GameView extends View {

    private static final float FOV_H_DEG = 62f;
    private static final float FOV_V_DEG = 86f;

    private final GameState state = new GameState();
    private final GoblinRenderer goblinRenderer = new GoblinRenderer();
    private final WeaponRenderer weaponRenderer = new WeaponRenderer();
    private final SoundEngine soundEngine = new SoundEngine();
    private final Vibrator vibrator;
    private final SharedPreferences prefs;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    private final RectF startButtonRect = new RectF();
    private final RectF soundButtonRect = new RectF();
    private final RectF recenterButtonRect = new RectF();
    private final RectF nextWaveButtonRect = new RectF();
    private final RectF[] difficultyRects = new RectF[3];
    private final RectF[] weaponRects = new RectF[4];

    private boolean cameraActive = false;
    private boolean hasGyroSensor = false;
    private long lastFrameNs = 0L;

    // Touch drag fallback for looking around when a device has no gyro sensor
    private float lastTouchX = 0f;
    private float lastTouchY = 0f;
    private float touchDownX = 0f;
    private float touchDownY = 0f;
    private boolean isDragging = false;
    private long touchDownMs = 0L;
    private float titleSpeechCooldown = 0.6f;

    private Runnable onRequestCameraPermission;

    public GameView(Context context) {
        super(context);
        for (int i = 0; i < 3; i++) {
            difficultyRects[i] = new RectF();
        }
        for (int i = 0; i < 4; i++) {
            weaponRects[i] = new RectF();
        }
        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        prefs = context.getSharedPreferences("goblin_king_ar", Context.MODE_PRIVATE);
        state.bestScore = prefs.getInt("best_score", 0);
        int savedDiff = prefs.getInt("difficulty", GameState.Difficulty.MEDIUM.ordinal());
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        if (savedDiff >= 0 && savedDiff < diffs.length) {
            state.difficulty = diffs[savedDiff];
        }

        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnRequestCameraPermission(Runnable callback) {
        this.onRequestCameraPermission = callback;
    }

    public void setCameraActive(boolean active) {
        this.cameraActive = active;
    }

    public void setHasGyroSensor(boolean hasGyro) {
        this.hasGyroSensor = hasGyro;
    }

    public void updateOrientation(float yawDeg, float pitchDeg) {
        state.playerYaw = GameState.normalizeAngle(yawDeg);
        state.playerPitch = Math.max(-72f, Math.min(72f, pitchDeg));
    }

    public void recenterGoblin() {
        state.goblinYaw = state.playerYaw;
        state.goblinPitch = Math.max(-18f, Math.min(18f, state.playerPitch));
        state.goblinTargetYaw = state.goblinYaw;
        state.goblinTargetPitch = state.goblinPitch;
        state.goblinMoveTimer = 1.6f;
        state.say("Ой! Я тут!", 1.3f);
    }

    public void release() {
        soundEngine.release();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.nanoTime();
        float dt;
        if (lastFrameNs == 0L) {
            dt = 0.016f;
        } else {
            dt = (now - lastFrameNs) / 1_000_000_000f;
            if (dt > 0.05f) dt = 0.05f;
        }
        lastFrameNs = now;

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            postInvalidateOnAnimation();
            return;
        }

        update(dt, w, h);

        // If camera is unavailable/denied, draw a cozy cartoon goblin castle backdrop
        if (!cameraActive) {
            drawFallbackRoomBackdrop(canvas, w, h);
        }

        // Apply subtle screen shake on juicy hits
        canvas.save();
        if (state.screenShake > 0f) {
            float mag = state.screenShake * w * 0.022f;
            float sx = (state.rng.nextFloat() * 2f - 1f) * mag;
            float sy = (state.rng.nextFloat() * 2f - 1f) * mag;
            canvas.translate(sx, sy);
        }

        // Compute AR projection for the Goblin King
        projectGoblin(w, h);

        if (state.phase == GameState.Phase.TITLE) {
            // Center playful Goblin King on title screen immediately over live camera
            float titleSize = Math.min(w, h) * 0.30f;
            goblinRenderer.draw(canvas, state, w * 0.5f, h * 0.44f, titleSize);
            drawTitleOverlay(canvas, w, h);
        } else {
            // Draw center AR reticle
            drawCrosshair(canvas, w, h);

            // Draw Goblin King in 360° room space (if near front hemisphere)
            if (isInFrontHemisphere()) {
                goblinRenderer.draw(canvas, state, state.goblinScreenX, state.goblinScreenY, state.goblinScreenRadius);
            }

            // Draw flying projectiles
            for (int i = 0; i < state.projectiles.size(); i++) {
                weaponRenderer.drawProjectile(canvas, state.projectiles.get(i), w);
            }

            // Draw explosion particles & comic texts
            weaponRenderer.drawParticles(canvas, state);
            weaponRenderer.drawFloatingTexts(canvas, state);

            // Off-screen radar arrow hint
            if (!state.goblinOnScreen && state.phase == GameState.Phase.PLAYING) {
                drawOffscreenArrow(canvas, w, h);
            }

            // Main HUD
            drawHud(canvas, w, h);
            drawMiniRadar(canvas, w, h);
            drawWeaponBar(canvas, w, h);

            if (state.phase == GameState.Phase.WAVE_CLEAR) {
                drawWaveClearOverlay(canvas, w, h);
            }
        }

        canvas.restore();
        postInvalidateOnAnimation();
    }

    private void update(float dt, int w, int h) {
        state.time += dt;

        if (state.weaponCooldown > 0f) state.weaponCooldown = Math.max(0f, state.weaponCooldown - dt);
        if (state.hitFlashTimer > 0f) state.hitFlashTimer = Math.max(0f, state.hitFlashTimer - dt);
        if (state.hurtExprTimer > 0f) state.hurtExprTimer = Math.max(0f, state.hurtExprTimer - dt);
        if (state.tauntExprTimer > 0f) state.tauntExprTimer = Math.max(0f, state.tauntExprTimer - dt);
        if (state.speechTimer > 0f) state.speechTimer = Math.max(0f, state.speechTimer - dt);
        if (state.screenShake > 0f) state.screenShake = Math.max(0f, state.screenShake - dt * 3.8f);

        if (state.comboTimer > 0f) {
            state.comboTimer -= dt;
            if (state.comboTimer <= 0f) state.combo = 0;
        }

        // Chicken spring bounce physics
        if (state.chickenJump > 0f || state.chickenVel > 0f) {
            state.chickenJump += state.chickenVel * dt;
            state.chickenVel -= 9.8f * dt;
            if (state.chickenJump < 0f) {
                state.chickenJump = 0f;
                state.chickenVel = 0f;
            }
        }

        // Knockback spring decay
        state.goblinKnockX *= (float) Math.pow(0.008f, dt);
        state.goblinKnockY *= (float) Math.pow(0.008f, dt);

        if (state.phase == GameState.Phase.TITLE) {
            // Friendly periodic waves/taunts on title screen
            titleSpeechCooldown -= dt;
            if (titleSpeechCooldown <= 0f) {
                state.say("Привіт! Зіграємо?", 2.4f);
                titleSpeechCooldown = 4.2f;
            }
            return;
        }

        if (state.phase == GameState.Phase.PLAYING) {
            state.goblinMoveTimer -= dt;
            if (state.goblinMoveTimer <= 0f) {
                state.pickNextGoblinSpot();
            }
            float moveSpeed = (2.1f + Math.min(2.6f, (state.wave - 1) * 0.35f)) * state.difficulty.speedMult * dt;
            state.goblinYaw = GameState.lerpAngle(state.goblinYaw, state.goblinTargetYaw, Math.min(1f, moveSpeed));
            state.goblinPitch += (state.goblinTargetPitch - state.goblinPitch) * Math.min(1f, moveSpeed);
            state.goblinDistance += (state.goblinTargetDist - state.goblinDistance) * Math.min(1f, dt * 2.2f);
        } else if (state.phase == GameState.Phase.WAVE_CLEAR) {
            state.goblinDefeatSpin += dt * 420f;
            state.goblinDefeatFall += dt * 1.15f;
            state.waveClearTimer -= dt;
            if (state.waveClearTimer <= 0f) {
                state.startWave(state.wave + 1, true);
            }
        }

        // Update projectiles
        for (int i = state.projectiles.size() - 1; i >= 0; i--) {
            GameState.Projectile p = state.projectiles.get(i);
            p.t += dt / p.duration;
            p.spin += dt * 520f;
            if (p.t >= 1f) {
                resolveProjectileImpact(p, w, h);
                state.projectiles.remove(i);
            }
        }

        // Update particles
        for (int i = state.particles.size() - 1; i >= 0; i--) {
            GameState.Particle pt = state.particles.get(i);
            pt.life -= dt;
            if (pt.life <= 0f) {
                state.particles.remove(i);
                continue;
            }
            pt.x += pt.vx * dt;
            pt.y += pt.vy * dt;
            pt.vy += pt.gravity * dt;
            pt.angle += pt.vAngle * dt;
        }

        // Update floating comic texts
        for (int i = state.floatingTexts.size() - 1; i >= 0; i--) {
            GameState.FloatingText ft = state.floatingTexts.get(i);
            ft.life -= dt;
            if (ft.life <= 0f) {
                state.floatingTexts.remove(i);
                continue;
            }
            ft.y += ft.vy * dt;
            ft.vy *= 0.94f;
        }
    }

    private boolean isInFrontHemisphere() {
        float dYaw = Math.abs(GameState.normalizeAngle(state.goblinYaw - state.playerYaw));
        return dYaw < 95f;
    }

    private void projectGoblin(int w, int h) {
        float dYaw = GameState.normalizeAngle(state.goblinYaw - state.playerYaw);
        float dPitch = state.goblinPitch - state.playerPitch;

        float sx = w * 0.5f + (dYaw / (FOV_H_DEG * 0.5f)) * (w * 0.5f);
        float sy = h * 0.45f - (dPitch / (FOV_V_DEG * 0.5f)) * (h * 0.5f);
        float baseSize = Math.min(w, h) * 0.27f / state.goblinDistance;

        state.goblinScreenX = sx;
        state.goblinScreenY = sy;
        state.goblinScreenRadius = baseSize;

        float margin = baseSize * 0.35f;
        state.goblinOnScreen = Math.abs(dYaw) < 95f
            && sx > -margin && sx < w + margin
            && sy > -margin && sy < h + margin;
    }

    private void resolveProjectileImpact(GameState.Projectile p, int w, int h) {
        float dx = p.targetX - state.goblinScreenX;
        float dy = p.targetY - state.goblinScreenY;
        float dist = (float) Math.hypot(dx, dy);
        float hitRadius = (state.goblinScreenRadius * 1.15f + w * p.weapon.hitRadiusRatio) * state.difficulty.hitRadiusMult;

        boolean hit = state.phase == GameState.Phase.PLAYING && isInFrontHemisphere() && dist <= hitRadius;

        if (hit) {
            state.hitFlashTimer = 0.14f;
            state.hurtExprTimer = 0.55f;
            state.screenShake = (p.weapon == GameState.Weapon.CONFETTI) ? 1.0f : (p.weapon == GameState.Weapon.SLIPPER ? 0.8f : 0.5f);
            state.chickenVel = Math.max(state.chickenVel, p.weapon == GameState.Weapon.SLIPPER ? 3.8f : 2.8f);

            // Funny knockback away from hit point
            state.goblinKnockX = (dx == 0 ? 0 : -Math.signum(dx)) * w * 0.045f;
            state.goblinKnockY = -h * 0.025f;

            // Combo & scoring
            state.combo++;
            state.comboTimer = 2.6f;
            int dmg = p.weapon.damage;
            int points = Math.round(dmg * Math.min(5, Math.max(1, state.combo)) * state.difficulty.scoreMult);
            state.score += points;
            if (state.score > state.bestScore) {
                state.bestScore = state.score;
                prefs.edit().putInt("best_score", state.bestScore).apply();
            }
            state.goblinHp = Math.max(0, state.goblinHp - dmg);

            // Accumulated frosting/tomato splats
            if (p.weapon == GameState.Weapon.CAKE || p.weapon == GameState.Weapon.TOMATO) {
                state.addSplat(p.weapon);
                if (state.rng.nextFloat() < 0.65f) state.addSplat(p.weapon);
            }

            // Speech bubble reaction
            String[] lines;
            String comicWord;
            switch (p.weapon) {
                case CAKE:
                    lines = GameState.HIT_CAKE_LINES;
                    comicWord = "КРЕМ!";
                    break;
                case SLIPPER:
                    lines = GameState.HIT_SLIPPER_LINES;
                    comicWord = "ШЛЬОП!";
                    break;
                case TOMATO:
                    lines = GameState.HIT_TOMATO_LINES;
                    comicWord = "ПЛЮХ!";
                    break;
                default:
                    lines = GameState.HIT_CONFETTI_LINES;
                    comicWord = "БАБАХ!";
                    break;
            }
            state.say(lines[state.rng.nextInt(lines.length)], 1.3f);
            spawnFloatingText(comicWord + " +" + points, state.goblinScreenX, state.goblinScreenY - state.goblinScreenRadius * 0.55f, p.weapon.accentColor, w * 0.072f);
            spawnImpactParticles(p.weapon, state.goblinScreenX, state.goblinScreenY, w, true);
            soundEngine.playHit(p.weapon);
            vibrate(p.weapon == GameState.Weapon.CONFETTI ? 70 : 35);

            // Check wave victory!
            if (state.goblinHp <= 0) {
                triggerWaveClear(w, h);
            } else {
                // Goblin jumps away slightly after being slapped
                if (state.rng.nextFloat() < 0.58f) {
                    state.goblinTargetYaw = GameState.normalizeAngle(state.goblinYaw + (state.rng.nextBoolean() ? 1 : -1) * (25f + state.rng.nextFloat() * 55f));
                    state.goblinTargetPitch = (state.rng.nextFloat() * 2f - 1f) * 18f;
                    state.goblinMoveTimer = 0.9f;
                }
            }
        } else {
            // Miss splash
            spawnImpactParticles(p.weapon, p.targetX, p.targetY, w, false);
            spawnFloatingText("МІМО!", p.targetX, p.targetY - 24f, 0xFFFFFFFF, w * 0.048f);
        }
    }

    private void triggerWaveClear(int w, int h) {
        state.phase = GameState.Phase.WAVE_CLEAR;
        state.waveClearTimer = 2.6f;
        int bonus = Math.round(state.wave * 100 * state.difficulty.scoreMult);
        state.score += bonus;
        if (state.score > state.bestScore) {
            state.bestScore = state.score;
            prefs.edit().putInt("best_score", state.bestScore).apply();
        }
        state.say("ОЙ! ЗДАЮСЯ!", 2.0f);
        soundEngine.playWaveWin();
        vibrate(140);

        // Giant rainbow confetti explosion!
        for (int i = 0; i < 65; i++) {
            spawnConfettiParticle(w * 0.5f, h * 0.36f, w);
        }
        spawnFloatingText("ПЕРЕМОГА! +" + bonus, w * 0.5f, h * 0.34f, 0xFFFFEA00, w * 0.08f);
    }

    private void spawnImpactParticles(GameState.Weapon weapon, float x, float y, int w, boolean hit) {
        int count = weapon == GameState.Weapon.CONFETTI ? 44 : (hit ? 22 : 12);
        for (int i = 0; i < count; i++) {
            GameState.Particle pt = new GameState.Particle();
            float ang = state.rng.nextFloat() * (float) (Math.PI * 2.0);
            float spd = (0.15f + state.rng.nextFloat() * 0.55f) * w * (weapon == GameState.Weapon.CONFETTI ? 1.2f : 0.85f);
            pt.x = x;
            pt.y = y;
            pt.vx = (float) Math.cos(ang) * spd;
            pt.vy = (float) Math.sin(ang) * spd - w * 0.14f;
            pt.maxLife = 0.45f + state.rng.nextFloat() * 0.55f;
            pt.life = pt.maxLife;
            pt.angle = state.rng.nextFloat() * 360f;
            pt.vAngle = (state.rng.nextFloat() * 2f - 1f) * 420f;
            pt.gravity = w * 0.85f;
            pt.size = w * (0.012f + state.rng.nextFloat() * 0.018f);

            switch (weapon) {
                case CAKE:
                    pt.shape = 0;
                    pt.color = state.rng.nextFloat() < 0.7f ? 0xFFFFF8F2 : (state.rng.nextBoolean() ? 0xFFFF7EB6 : 0xFFFFCA28);
                    break;
                case TOMATO:
                    pt.shape = 0;
                    pt.color = state.rng.nextFloat() < 0.82f ? 0xFFE53935 : 0xFFFFB74D;
                    break;
                case SLIPPER:
                    pt.shape = (i % 3 == 0) ? 2 : 3; // flying chicken feathers + stars!
                    pt.color = (pt.shape == 2) ? 0xFFFFFFFF : 0xFFFFEA00;
                    pt.gravity = (pt.shape == 2) ? w * 0.22f : w * 0.4f;
                    break;
                case CONFETTI:
                    pt.shape = 1;
                    int[] cols = { 0xFFFF4081, 0xFF00E5FF, 0xFFFFEA00, 0xFF76FF03, 0xFFAA00FF, 0xFFFF6D00 };
                    pt.color = cols[state.rng.nextInt(cols.length)];
                    pt.gravity = w * 0.38f;
                    pt.size = w * (0.014f + state.rng.nextFloat() * 0.014f);
                    break;
            }
            state.particles.add(pt);
        }

        // Extra chicken feathers on any hit
        if (hit) {
            for (int i = 0; i < 4; i++) {
                GameState.Particle f = new GameState.Particle();
                f.x = state.goblinScreenX;
                f.y = state.goblinScreenY - state.goblinScreenRadius * 0.7f;
                f.vx = (state.rng.nextFloat() * 2f - 1f) * w * 0.25f;
                f.vy = -w * (0.22f + state.rng.nextFloat() * 0.2f);
                f.gravity = w * 0.16f;
                f.maxLife = 0.9f + state.rng.nextFloat() * 0.4f;
                f.life = f.maxLife;
                f.shape = 2;
                f.color = 0xFFFFFDF7;
                f.size = w * 0.019f;
                f.angle = state.rng.nextFloat() * 360f;
                f.vAngle = (state.rng.nextFloat() * 2f - 1f) * 180f;
                state.particles.add(f);
            }
        }
    }

    private void spawnConfettiParticle(float x, float y, int w) {
        GameState.Particle pt = new GameState.Particle();
        float ang = state.rng.nextFloat() * (float) (Math.PI * 2.0);
        float spd = (0.22f + state.rng.nextFloat() * 0.65f) * w;
        pt.x = x;
        pt.y = y;
        pt.vx = (float) Math.cos(ang) * spd;
        pt.vy = (float) Math.sin(ang) * spd - w * 0.3f;
        pt.gravity = w * 0.42f;
        pt.maxLife = 1.2f + state.rng.nextFloat() * 0.9f;
        pt.life = pt.maxLife;
        pt.shape = 1;
        pt.size = w * (0.014f + state.rng.nextFloat() * 0.015f);
        pt.angle = state.rng.nextFloat() * 360f;
        pt.vAngle = (state.rng.nextFloat() * 2f - 1f) * 480f;
        int[] cols = { 0xFFFF4081, 0xFF00E5FF, 0xFFFFEA00, 0xFF76FF03, 0xFFAA00FF, 0xFFFF9100 };
        pt.color = cols[state.rng.nextInt(cols.length)];
        state.particles.add(pt);
    }

    private void spawnFloatingText(String text, float x, float y, int color, float scale) {
        GameState.FloatingText ft = new GameState.FloatingText();
        ft.text = text;
        ft.x = Math.max(120f, Math.min(getWidth() - 120f, x));
        ft.y = Math.max(180f, y);
        ft.vy = -getHeight() * 0.14f;
        ft.maxLife = 0.85f;
        ft.life = ft.maxLife;
        ft.color = color;
        ft.scale = scale;
        state.floatingTexts.add(ft);
    }

    private void fireWeapon(float targetX, float targetY) {
        if (state.phase != GameState.Phase.PLAYING) return;
        if (state.weaponCooldown > 0f) return;

        GameState.Weapon wp = state.selectedWeapon;
        state.weaponCooldown = wp.cooldownSec;
        state.weaponCooldownMax = wp.cooldownSec;

        GameState.Projectile p = new GameState.Projectile();
        p.weapon = wp;
        p.startX = getWidth() * 0.5f;
        p.startY = getHeight() * 0.84f;
        p.targetX = targetX;
        p.targetY = targetY;
        p.t = 0f;
        p.duration = (wp == GameState.Weapon.SLIPPER) ? 0.22f : (wp == GameState.Weapon.CONFETTI ? 0.20f : 0.28f);
        p.spin = 0f;
        state.projectiles.add(p);
        soundEngine.playThrow();
    }

    private void vibrate(long ms) {
        if (vibrator == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(ms);
            }
        } catch (Throwable ignored) {
        }
    }

    private void drawFallbackRoomBackdrop(Canvas canvas, int w, int h) {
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

    private void drawCrosshair(Canvas canvas, int w, int h) {
        float cx = w * 0.5f;
        float cy = h * 0.45f;
        float dist = (float) Math.hypot(state.goblinScreenX - cx, state.goblinScreenY - cy);
        boolean locked = isInFrontHemisphere() && dist < state.goblinScreenRadius * 1.15f;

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

    private void drawTitleOverlay(Canvas canvas, int w, int h) {
        // Subtle vignette pill behind title
        float titleY = h * 0.15f;
        rect.set(w * 0.08f, titleY - h * 0.055f, w * 0.92f, titleY + h * 0.055f);
        fill.setColor(Color.argb(185, 38, 18, 68));
        canvas.drawRoundRect(rect, h * 0.035f, h * 0.035f, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(5f);
        canvas.drawRoundRect(rect, h * 0.035f, h * 0.035f, stroke);

        textPaint.setTextSize(w * 0.095f);
        textPaint.setColor(0xFFFFD426);
        canvas.drawText("ГОБЛІН-ЦАР", w * 0.5f, titleY + w * 0.01f, textPaint);

        textPaint.setTextSize(w * 0.038f);
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText("AR-гра у вашій кімнаті", w * 0.5f, titleY + w * 0.058f, textPaint);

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

    private void drawHud(Canvas canvas, int w, int h) {
        float topPad = h * 0.038f;

        // Score pill (top-left)
        rect.set(w * 0.035f, topPad, w * 0.31f, topPad + h * 0.064f);
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawRoundRect(rect, 28f, 28f, fill);
        stroke.setColor(0xFFFFD426);
        stroke.setStrokeWidth(3f);
        canvas.drawRoundRect(rect, 28f, 28f, stroke);

        textPaint.setTextSize(w * 0.028f);
        textPaint.setColor(0xFFFFD426);
        canvas.drawText("РАХУНОК", rect.centerX(), rect.top + h * 0.022f, textPaint);
        textPaint.setTextSize(w * 0.048f);
        textPaint.setColor(Color.WHITE);
        canvas.drawText(String.valueOf(state.score), rect.centerX(), rect.top + h * 0.052f, textPaint);

        // Combo badge
        if (state.combo >= 2) {
            textPaint.setTextSize(w * 0.042f);
            textPaint.setColor(0xFFFFEA00);
            canvas.drawText("КОМБО x" + Math.min(5, state.combo), rect.centerX(), rect.bottom + w * 0.052f, textPaint);
        }

        // Wave & HP bar (top-center)
        float hpLeft = w * 0.33f;
        float hpRight = w * 0.75f;
        rect.set(hpLeft, topPad, hpRight, topPad + h * 0.064f);
        fill.setColor(Color.argb(175, 28, 16, 48));
        canvas.drawRoundRect(rect, 28f, 28f, fill);
        stroke.setColor(Color.argb(160, 255, 255, 255));
        stroke.setStrokeWidth(2.5f);
        canvas.drawRoundRect(rect, 28f, 28f, stroke);

        textPaint.setTextSize(w * 0.032f);
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText("ХВИЛЯ " + state.wave, rect.centerX(), rect.top + h * 0.024f, textPaint);

        // Subtle difficulty badge below wave/HP pill
        textPaint.setTextSize(w * 0.027f);
        textPaint.setColor(state.difficulty.accentColor);
        canvas.drawText(state.difficulty.label, rect.centerX(), rect.bottom + w * 0.038f, textPaint);

        float barL = hpLeft + w * 0.028f;
        float barR = hpRight - w * 0.028f;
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

        // Top-right mini utility buttons: Sound & Recenter
        float btnSize = w * 0.095f;
        float btnY = topPad + (h * 0.064f - btnSize) * 0.5f;
        recenterButtonRect.set(w - w * 0.035f - btnSize * 2f - w * 0.015f, btnY,
            w - w * 0.035f - btnSize - w * 0.015f, btnY + btnSize);
        soundButtonRect.set(w - w * 0.035f - btnSize, btnY,
            w - w * 0.035f, btnY + btnSize);

        // Recenter button (🎯)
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
        textPaint.setTextSize(btnSize * 0.42f);
        canvas.drawText(state.soundEnabled ? "ЗВ" : "×", soundButtonRect.centerX(), soundButtonRect.centerY() + btnSize * 0.15f, textPaint);
    }

    private void drawMiniRadar(Canvas canvas, int w, int h) {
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
        float coneAng = (float) Math.toRadians(FOV_H_DEG * 0.5f);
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

    private void drawOffscreenArrow(Canvas canvas, int w, int h) {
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

    private void drawWeaponBar(Canvas canvas, int w, int h) {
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

    private void drawWaveClearOverlay(Canvas canvas, int w, int h) {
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

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = x;
                touchDownY = y;
                lastTouchX = x;
                lastTouchY = y;
                touchDownMs = System.currentTimeMillis();
                isDragging = false;

                if (state.phase == GameState.Phase.TITLE) {
                    GameState.Difficulty[] diffs = GameState.Difficulty.values();
                    for (int i = 0; i < diffs.length; i++) {
                        if (difficultyRects[i].contains(x, y)) {
                            state.difficulty = diffs[i];
                            prefs.edit().putInt("difficulty", i).apply();
                            vibrate(15);
                            return true;
                        }
                    }
                    if (startButtonRect.contains(x, y)) {
                        if (!cameraActive && onRequestCameraPermission != null) {
                            onRequestCameraPermission.run();
                        }
                        state.startNewGame();
                        soundEngine.playWaveWin();
                        vibrate(40);
                    }
                    return true;
                }

                if (state.phase == GameState.Phase.WAVE_CLEAR) {
                    if (nextWaveButtonRect.contains(x, y)) {
                        state.startWave(state.wave + 1, true);
                    }
                    return true;
                }

                // Check HUD buttons
                if (soundButtonRect.contains(x, y)) {
                    state.soundEnabled = !state.soundEnabled;
                    soundEngine.setEnabled(state.soundEnabled);
                    return true;
                }
                if (recenterButtonRect.contains(x, y)) {
                    recenterGoblin();
                    return true;
                }

                // Check weapon selector buttons
                GameState.Weapon[] weapons = GameState.Weapon.values();
                for (int i = 0; i < weapons.length; i++) {
                    if (weaponRects[i].contains(x, y)) {
                        state.selectedWeapon = weapons[i];
                        vibrate(15);
                        return true;
                    }
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (state.phase == GameState.Phase.PLAYING && !hasGyroSensor) {
                    float dx = x - lastTouchX;
                    float dy = y - lastTouchY;
                    if (Math.hypot(x - touchDownX, y - touchDownY) > 20f) {
                        isDragging = true;
                    }
                    if (isDragging) {
                        updateOrientation(state.playerYaw - dx * 0.22f, state.playerPitch + dy * 0.16f);
                    }
                    lastTouchX = x;
                    lastTouchY = y;
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (state.phase == GameState.Phase.PLAYING && !isDragging) {
                    long dur = System.currentTimeMillis() - touchDownMs;
                    if (dur < 500L) {
                        fireWeapon(x, y);
                    }
                }
                return true;
        }
        return super.onTouchEvent(event);
    }
}
