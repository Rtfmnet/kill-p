package com.goblinking.ar;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;

/**
 * Main 60 FPS transparent AR overlay view: updates physics, projects the Goblin King
 * using 360-degree room orientation, handles touch input, and coordinates renderers.
 */
public class GameView extends View {

    private static final float FOV_H_DEG = 62f;
    private static final float FOV_V_DEG = 86f;
    private static final float CREATURE_SCALE_2D = 0.1284f; // +7% vs old 0.12f demo; unified for demo & gameplay

    private final GameState state = new GameState();
    private final DemoDirector2D demoDirector = new DemoDirector2D();
    private final GoblinRenderer goblinRenderer = new GoblinRenderer();
    private final DroneRenderer droneRenderer = new DroneRenderer();
    private final SpiderRenderer spiderRenderer = new SpiderRenderer();
    private final WeaponRenderer weaponRenderer = new WeaponRenderer();
    private final HudRenderer hudRenderer = new HudRenderer();
    private final SoundEngine soundEngine = new SoundEngine();
    private final RoomVisionAnalyzer.RoomContext roomContext = new RoomVisionAnalyzer.RoomContext();
    private RoomVisionAnalyzer roomVisionAnalyzer;
    private final Vibrator vibrator;
    private final SharedPreferences prefs;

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
    private Runnable onExitApp;
    private Runnable onOpenArCoreDemo;

    public GameView(Context context) {
        super(context);
        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        prefs = context.getSharedPreferences("goblin_king_ar", Context.MODE_PRIVATE);
        state.bestScore = prefs.getInt("best_score", 0);
        boolean savedSound = prefs.getBoolean("sound_enabled", true);
        state.soundEnabled = savedSound;
        soundEngine.setEnabled(savedSound);
        int savedDiff = prefs.getInt("difficulty", GameState.Difficulty.MEDIUM.ordinal());
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        if (savedDiff >= 0 && savedDiff < diffs.length) {
            state.difficulty = diffs[savedDiff];
        }
        int savedPersona = prefs.getInt("persona", 0);
        GameState.Persona[] personas = GameState.Persona.values();
        if (savedPersona >= 0 && savedPersona < personas.length) {
            state.persona = personas[savedPersona];
        }
    }

    public void setRoomVisionAnalyzer(RoomVisionAnalyzer analyzer) {
        this.roomVisionAnalyzer = analyzer;
    }

    private PersonaRenderer currentPersonaRenderer() {
        switch (state.persona) {
            case DRONE:
                return droneRenderer;
            case SPIDER:
                return spiderRenderer;
            default:
                return goblinRenderer;
        }
    }

    public void setOnRequestCameraPermission(Runnable callback) {
        this.onRequestCameraPermission = callback;
    }

    public void setOnExitApp(Runnable callback) {
        this.onExitApp = callback;
    }

    public void setOnOpenArCoreDemo(Runnable callback) {
        this.onOpenArCoreDemo = callback;
    }

    public void setArCoreAvailable(boolean available) {
        hudRenderer.arCoreAvailable = available;
    }

    public boolean isOnTitle() {
        return state.phase == GameState.Phase.TITLE;
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) {
            boolean savedSound = prefs.getBoolean("sound_enabled", true);
            state.soundEnabled = savedSound;
            soundEngine.setEnabled(savedSound);
        }
    }

    public void returnToTitle() {
        demoDirector.reset(state);
        state.returnToTitle();
        titleSpeechCooldown = 2.5f;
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

        if (roomVisionAnalyzer != null) {
            roomVisionAnalyzer.copyTo(roomContext);
        }
        update(dt, w, h);

        // If camera is unavailable/denied, draw a cozy cartoon goblin castle backdrop
        if (!cameraActive) {
            hudRenderer.drawFallbackRoomBackdrop(canvas, w, h);
        }

        // Apply subtle screen shake on juicy hits
        canvas.save();
        if (state.screenShake > 0f) {
            float mag = state.screenShake * w * 0.022f;
            float sx = (state.rng.nextFloat() * 2f - 1f) * mag;
            float sy = (state.rng.nextFloat() * 2f - 1f) * mag;
            canvas.translate(sx, sy);
        }

        // Compute AR projection for the active persona
        projectGoblin(w, h);

        PersonaRenderer activeRenderer = currentPersonaRenderer();
        if (state.phase == GameState.Phase.TITLE) {
            // Unified scale for both 2D demo and gameplay (+7% vs previous 0.12f demo)
            float titleSize = Math.min(w, h) * CREATURE_SCALE_2D / Math.max(0.75f, demoDirector.creatureDistNorm);
            activeRenderer.draw(canvas, state, roomContext,
                demoDirector.getCreatureScreenX(w), demoDirector.getCreatureScreenY(h), titleSize);
            for (int i = 0; i < state.projectiles.size(); i++) {
                weaponRenderer.drawProjectile(canvas, state.projectiles.get(i), w);
            }
            weaponRenderer.drawParticles(canvas, state);
            weaponRenderer.drawFloatingTexts(canvas, state);
            hudRenderer.drawTitleDemoOverlay(canvas, state, demoDirector, FOV_H_DEG, w, h);
            hudRenderer.drawTitleOverlay(canvas, state, w, h);
        } else {
            // Draw center AR reticle
            hudRenderer.drawCrosshair(canvas, state, isInFrontHemisphere(), w, h);

            // Draw persona in 360° room space (if near front hemisphere)
            if (isInFrontHemisphere()) {
                activeRenderer.draw(canvas, state, roomContext, state.goblinScreenX, state.goblinScreenY, state.goblinScreenRadius);
            }

            // Fullscreen atmospheric/presence effect
            activeRenderer.drawScreenEffect(canvas, state, roomContext, w, h);

            // Draw flying projectiles
            for (int i = 0; i < state.projectiles.size(); i++) {
                weaponRenderer.drawProjectile(canvas, state.projectiles.get(i), w);
            }

            // Draw explosion particles & comic texts
            weaponRenderer.drawParticles(canvas, state);
            weaponRenderer.drawFloatingTexts(canvas, state);

            // Off-screen radar arrow hint
            if (!state.goblinOnScreen && state.phase == GameState.Phase.PLAYING) {
                hudRenderer.drawOffscreenArrow(canvas, state, w, h);
            }

            // Main HUD
            hudRenderer.drawHud(canvas, state, w, h);
            hudRenderer.drawMiniRadar(canvas, state, FOV_H_DEG, w, h);
            hudRenderer.drawWeaponBar(canvas, state, weaponRenderer, w, h);

            if (state.phase == GameState.Phase.WAVE_CLEAR) {
                hudRenderer.drawWaveClearOverlay(canvas, state, w, h);
            }
        }

        canvas.restore();
        postInvalidateOnAnimation();
    }

    private void update(float dt, int w, int h) {
        state.time += dt;
        float yawDelta = Math.abs(GameState.normalizeAngle(state.playerYaw - state.prevPlayerYaw));
        float instTurnSpeed = dt > 0.001f ? (yawDelta / dt) : 0f;
        roomContext.playerTurnSpeed += (instTurnSpeed - roomContext.playerTurnSpeed) * Math.min(1f, dt * 8f);
        state.prevPlayerYaw = state.playerYaw;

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
            titleSpeechCooldown -= dt;
            if (titleSpeechCooldown <= 0f) {
                state.say("Привіт! Зіграємо?", 2.4f);
                titleSpeechCooldown = 4.2f;
            }
            demoDirector.step(dt, w, h, state, new DemoDirector2D.Host() {
                @Override
                public void onDemoFireWeapon(GameState.Weapon weapon, float targetX, float targetY) {
                    GameState.Projectile p = new GameState.Projectile();
                    p.weapon = weapon;
                    p.startX = w * 0.5f;
                    p.startY = h * 0.84f;
                    p.targetX = targetX;
                    p.targetY = targetY;
                    p.t = 0f;
                    p.duration = (weapon == GameState.Weapon.SLIPPER) ? 0.22f
                        : (weapon == GameState.Weapon.CONFETTI ? 0.20f : 0.28f);
                    p.spin = 0f;
                    state.projectiles.add(p);
                    soundEngine.playThrow();
                }

                @Override
                public void onDemoResolveProjectile(GameState.Projectile p, int width, int height) {
                    state.hitFlashTimer = 0.14f;
                    state.hurtExprTimer = 0.55f;
                    state.chickenVel = Math.max(state.chickenVel, 2.8f);
                    state.goblinKnockX = (state.rng.nextBoolean() ? 1f : -1f) * width * 0.032f;
                    state.goblinKnockY = -height * 0.018f;
                    if (p.weapon == GameState.Weapon.CAKE || p.weapon == GameState.Weapon.TOMATO) {
                        state.addSplat(p.weapon);
                    }
                    String word;
                    switch (p.weapon) {
                        case CAKE: word = "КРЕМ!"; break;
                        case SLIPPER: word = "ШЛЬОП!"; break;
                        case TOMATO: word = "ПЛЮХ!"; break;
                        default: word = "БАБАХ!"; break;
                    }
                    spawnFloatingText(word, p.targetX, p.targetY - height * 0.055f, p.weapon.accentColor, width * 0.058f);
                    spawnImpactParticles(p.weapon, p.targetX, p.targetY, width, true);
                    soundEngine.playHit(p.weapon);
                }

                @Override
                public void onDemoResetVisuals() {
                    titleSpeechCooldown = 0.8f;
                }
            });
            return;
        }

        if (state.phase == GameState.Phase.PLAYING) {
            if (state.lungeTimer > 0f) {
                state.lungeTimer = Math.max(0f, state.lungeTimer - dt * 1.25f);
            }
            if (state.persona == GameState.Persona.DRONE) {
                if (roomContext.playerTurnSpeed > 55f && state.alertLevel < 0.2f) {
                    state.alertLevel = 1.0f;
                    soundEngine.playRadarPing();
                    vibrate(25);
                } else {
                    state.alertLevel = Math.max(0f, state.alertLevel - dt * 0.75f);
                }
            } else if (state.persona == GameState.Persona.SPIDER) {
                state.lungeCooldown -= dt;
                if (state.lungeCooldown <= 0f && state.goblinOnScreen) {
                    state.lungeTimer = 1.0f;
                    state.lungeCooldown = 3.8f + state.rng.nextFloat() * 3.0f;
                    soundEngine.playSpiderSkitter();
                    vibrate(35);
                }
            }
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
        float baseSize = Math.min(w, h) * CREATURE_SCALE_2D / state.goblinDistance;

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
                // Goblin jumps away slightly after being slapped (much calmer on Easy)
                boolean isEasy = (state.difficulty == GameState.Difficulty.EASY);
                if (state.rng.nextFloat() < (isEasy ? 0.20f : 0.58f)) {
                    float dodge = isEasy ? (12f + state.rng.nextFloat() * 18f) : (25f + state.rng.nextFloat() * 55f);
                    state.goblinTargetYaw = GameState.normalizeAngle(state.goblinYaw + (state.rng.nextBoolean() ? 1 : -1) * dodge);
                    state.goblinTargetPitch = (state.rng.nextFloat() * 2f - 1f) * (isEasy ? 8f : 18f);
                    state.goblinMoveTimer = isEasy ? 1.8f : 0.9f;
                }
            }
        } else {
            // Miss splash
            spawnImpactParticles(p.weapon, p.targetX, p.targetY, w, false);
            spawnFloatingText("ПОВЗ!", p.targetX, p.targetY - 24f, 0xFFFFFFFF, w * 0.048f);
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

    private void playPersonaPreviewSound(GameState.Persona persona) {
        switch (persona) {
            case DRONE:
                soundEngine.playRadarPing();
                break;
            case SPIDER:
                soundEngine.playSpiderSkitter();
                break;
            default:
                soundEngine.playThrow();
                break;
        }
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
                    if (hudRenderer.arCoreDemoRect.contains(x, y)) {
                        vibrate(25);
                        if (onOpenArCoreDemo != null) onOpenArCoreDemo.run();
                        return true;
                    }
                    if (hudRenderer.exitButtonRect.contains(x, y)) {
                        vibrate(15);
                        if (onExitApp != null) onExitApp.run();
                        return true;
                    }
                    if (hudRenderer.soundButtonRect.contains(x, y)) {
                        state.soundEnabled = !state.soundEnabled;
                        soundEngine.setEnabled(state.soundEnabled);
                        prefs.edit().putBoolean("sound_enabled", state.soundEnabled).apply();
                        vibrate(15);
                        return true;
                    }
                    GameState.Persona[] personas = GameState.Persona.values();
                    if (personas.length > 1 && hudRenderer.personaPrevRect.contains(x, y)) {
                        int idx = (state.persona.ordinal() - 1 + personas.length) % personas.length;
                        state.persona = personas[idx];
                        prefs.edit().putInt("persona", idx).apply();
                        demoDirector.reset(state);
                        playPersonaPreviewSound(state.persona);
                        vibrate(18);
                        return true;
                    }
                    if (personas.length > 1 && hudRenderer.personaNextRect.contains(x, y)) {
                        int idx = (state.persona.ordinal() + 1) % personas.length;
                        state.persona = personas[idx];
                        prefs.edit().putInt("persona", idx).apply();
                        demoDirector.reset(state);
                        playPersonaPreviewSound(state.persona);
                        vibrate(18);
                        return true;
                    }
                    GameState.Difficulty[] diffs = GameState.Difficulty.values();
                    for (int i = 0; i < diffs.length; i++) {
                        if (hudRenderer.difficultyRects[i].contains(x, y)) {
                            state.difficulty = diffs[i];
                            prefs.edit().putInt("difficulty", i).apply();
                            vibrate(15);
                            return true;
                        }
                    }
                    if (hudRenderer.startButtonRect.contains(x, y)) {
                        if (!cameraActive && onRequestCameraPermission != null) {
                            onRequestCameraPermission.run();
                        }
                        demoDirector.reset(state);
                        state.startNewGame();
                        soundEngine.playWaveWin();
                        vibrate(40);
                    }
                    return true;
                }

                // Allow returning to menu from both PLAYING and WAVE_CLEAR
                if (hudRenderer.menuButtonRect.contains(x, y)) {
                    vibrate(15);
                    returnToTitle();
                    return true;
                }

                if (state.phase == GameState.Phase.WAVE_CLEAR) {
                    if (hudRenderer.nextWaveButtonRect.contains(x, y)) {
                        state.startWave(state.wave + 1, true);
                    }
                    return true;
                }

                // Check HUD buttons
                if (hudRenderer.soundButtonRect.contains(x, y)) {
                    state.soundEnabled = !state.soundEnabled;
                    soundEngine.setEnabled(state.soundEnabled);
                    prefs.edit().putBoolean("sound_enabled", state.soundEnabled).apply();
                    vibrate(15);
                    return true;
                }
                if (hudRenderer.recenterButtonRect.contains(x, y)) {
                    recenterGoblin();
                    return true;
                }

                // Check weapon selector buttons
                GameState.Weapon[] weapons = GameState.Weapon.values();
                for (int i = 0; i < weapons.length; i++) {
                    if (hudRenderer.weaponRects[i].contains(x, y)) {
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
