package com.goblinking.ar;

/**
 * Scripted live start-screen demo director for 2D mode.
 *
 * Drives the REAL 2D GameState simulation (creature motion, radar angle, flying projectiles,
 * frosting/tomato splats, particles, floating comic texts, and defeat spin) so the preview
 * always matches real 2D gameplay behavior.
 *
 * SYNC RULE: Whenever 2D creature behavior, weapons, or reactions change,
 * update the demo timeline beats below (see AGENT_BEHAVIOR.md -> "Демо-сценарий").
 */
public class DemoDirector2D {

    public interface Host {
        void onDemoFireWeapon(GameState.Weapon weapon, float targetX, float targetY);
        void onDemoResolveProjectile(GameState.Projectile p, int w, int h);
        void onDemoResetVisuals();
    }

    private static final float BEAT_INTRO_END  = 2.2f;
    private static final float BEAT_RADAR_END  = 4.8f;
    private static final float BEAT_THROW1_END = 7.6f;
    private static final float BEAT_THROW2_END = 10.2f;
    private static final float LOOP_DURATION   = 12.4f;

    public String phaseLabel = "Поява";
    public boolean aimLocked = false;
    public float creatureRelYawDeg = 0f;
    public float creatureRelPitchDeg = 0f;
    public float creatureDistNorm = 1.0f;
    public boolean defeatedPreview = false;

    private float demoTime = 0f;
    private boolean firedCake = false;
    private boolean firedTomato = false;
    private boolean firedSlipper = false;
    private boolean firedConfetti = false;
    private boolean defeatStarted = false;

    public void reset(GameState state) {
        demoTime = 0f;
        firedCake = false;
        firedTomato = false;
        firedSlipper = false;
        firedConfetti = false;
        defeatStarted = false;
        defeatedPreview = false;
        creatureRelYawDeg = 0f;
        creatureRelPitchDeg = 0f;
        creatureDistNorm = 1.0f;
        phaseLabel = "Поява";
        aimLocked = false;
        if (state != null) {
            state.goblinSplats.clear();
            state.projectiles.clear();
            state.particles.clear();
            state.floatingTexts.clear();
            state.goblinDefeatSpin = 0f;
            state.goblinDefeatFall = 0f;
            state.goblinKnockX = 0f;
            state.goblinKnockY = 0f;
            state.goblinHp = state.goblinMaxHp;
            state.hurtExprTimer = 0f;
            state.hitFlashTimer = 0f;
            state.speechTimer = 0f;
            state.lungeTimer = 0f;
            state.alertLevel = 0f;
        }
    }

    public void step(float dt, int w, int h, GameState state, Host host) {
        demoTime += dt;
        if (demoTime >= LOOP_DURATION) {
            reset(state);
            if (host != null) host.onDemoResetVisuals();
        }

        // Smooth motion matching real 2D room angles so mini-radar visibly tracks creature
        if (demoTime < BEAT_INTRO_END) {
            phaseLabel = "Поява";
            aimLocked = demoTime > 1.2f;
            float t = demoTime / BEAT_INTRO_END;
            creatureRelYawDeg = (float) Math.sin(t * Math.PI) * 10f;
            creatureRelPitchDeg = (float) Math.sin(demoTime * 2.2f) * 3f;
            creatureDistNorm = 1.15f - t * 0.15f;
        } else if (demoTime < BEAT_RADAR_END) {
            phaseLabel = "Радар 360°";
            aimLocked = false;
            float p = (demoTime - BEAT_INTRO_END) / (BEAT_RADAR_END - BEAT_INTRO_END);
            creatureRelYawDeg = (float) Math.sin(p * Math.PI * 2.0) * 36f;
            creatureRelPitchDeg = (float) Math.cos(p * Math.PI * 2.0) * 6f;
            creatureDistNorm = 1.0f + (float) Math.sin(p * Math.PI) * 0.35f;
        } else if (demoTime < BEAT_THROW1_END) {
            phaseLabel = "Торт і Помідор!";
            aimLocked = true;
            creatureRelYawDeg *= Math.max(0f, 1f - dt * 5f);
            creatureRelPitchDeg *= Math.max(0f, 1f - dt * 5f);
            creatureDistNorm += (1.0f - creatureDistNorm) * Math.min(1f, dt * 4f);
            if (!firedCake && demoTime >= 5.15f && host != null) {
                firedCake = true;
                host.onDemoFireWeapon(GameState.Weapon.CAKE, getCreatureScreenX(w), getCreatureScreenY(h));
            }
            if (!firedTomato && demoTime >= 6.45f && host != null) {
                firedTomato = true;
                host.onDemoFireWeapon(GameState.Weapon.TOMATO, getCreatureScreenX(w), getCreatureScreenY(h));
            }
        } else if (demoTime < BEAT_THROW2_END) {
            phaseLabel = "Капець і Гармата!";
            aimLocked = !defeatStarted;
            creatureRelYawDeg *= Math.max(0f, 1f - dt * 5f);
            creatureRelPitchDeg *= Math.max(0f, 1f - dt * 5f);
            if (!firedSlipper && demoTime >= 7.85f && host != null) {
                firedSlipper = true;
                host.onDemoFireWeapon(GameState.Weapon.SLIPPER, getCreatureScreenX(w), getCreatureScreenY(h));
            }
            if (!firedConfetti && demoTime >= 9.05f && host != null) {
                firedConfetti = true;
                host.onDemoFireWeapon(GameState.Weapon.CONFETTI, getCreatureScreenX(w), getCreatureScreenY(h));
            }
        } else {
            phaseLabel = "Новий раунд…";
            aimLocked = false;
            if (defeatedPreview) {
                state.goblinDefeatSpin += dt * 360f;
                state.goblinDefeatFall = Math.min(1.1f, state.goblinDefeatFall + dt * 0.65f);
            }
        }

        // Feed virtual radar & projection position into GameState (no camera/gyro overwrite!)
        state.goblinScreenX = getCreatureScreenX(w);
        state.goblinScreenY = getCreatureScreenY(h);

        // Advance REAL projectiles, particles, and floating comic texts
        for (int i = state.projectiles.size() - 1; i >= 0; i--) {
            GameState.Projectile p = state.projectiles.get(i);
            p.t += dt / p.duration;
            p.spin += dt * 520f;
            if (p.t >= 1f) {
                if (host != null) host.onDemoResolveProjectile(p, w, h);
                state.projectiles.remove(i);
                if (firedConfetti && !defeatStarted && p.weapon == GameState.Weapon.CONFETTI) {
                    defeatStarted = true;
                    defeatedPreview = true;
                }
            }
        }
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

    public float getCreatureScreenX(int w) {
        return w * 0.5f + (creatureRelYawDeg / 38f) * (w * 0.24f);
    }

    public float getCreatureScreenY(int h) {
        return h * 0.42f - (creatureRelPitchDeg / 20f) * (h * 0.06f);
    }
}
