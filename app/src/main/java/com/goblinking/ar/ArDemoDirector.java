package com.goblinking.ar;

/**
 * Scripted live start-screen demo director for ARCore 3D mode.
 *
 * Drives the REAL ArEntity3D instance (ArMonster3D / ArDrone3D) using its live AI methods
 * (update, triggerHideBehindTable, triggerAttack, takeDamage, spawnInFrontOfCamera)
 * so the preview always matches real gameplay behavior.
 *
 * SYNC RULE: Whenever creature behavior, states, cover, attacks, or weapons change,
 * update the demo timeline beats below (see AGENT_BEHAVIOR.md -> "Демо-сценарий 3D").
 */
public class ArDemoDirector {

    private static final float BEAT_APPROACH_END = 3.0f;
    private static final float BEAT_ROAM_END     = 5.5f;
    private static final float BEAT_COVER_END    = 8.5f;
    private static final float BEAT_ATTACK_END   = 11.4f;
    private static final float LOOP_DURATION     = 13.6f;

    public static final class StepResult {
        public String phaseLabel = "Наближення";
        public boolean virtualAimLocked = false;
        public boolean virtualReloading = false;
        public boolean virtualShotFired = false;
        public boolean virtualShotHit = false;
        public boolean entityAlertAudio = false;
    }

    private float demoTime = 0f;
    private boolean shot1Done = false;
    private boolean attackTriggered = false;
    private boolean shot2Done = false;

    public void reset() {
        demoTime = 0f;
        shot1Done = false;
        attackTriggered = false;
        shot2Done = false;
    }

    public StepResult step(float dt, ArEntity3D entity,
                           float camX, float camY, float camZ,
                           float fwdX, float fwdY, float fwdZ,
                           float fallbackFloorY) {
        StepResult out = new StepResult();
        if (entity == null) return out;

        if (!entity.isSpawned()) {
            entity.spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, fallbackFloorY);
        }

        demoTime += dt;
        if (demoTime >= LOOP_DURATION) {
            // Entity naturally respawns after its 1.8s defeated fall animation; just loop timeline cleanly
            reset();
        }

        // Virtual player behavior synchronized with real entity AI states
        if (demoTime < BEAT_APPROACH_END) {
            out.phaseLabel = "Наближення";
            out.virtualAimLocked = demoTime > 1.8f;
        } else if (demoTime < BEAT_ROAM_END) {
            out.phaseLabel = "Радар 360°";
            out.virtualAimLocked = false;
        } else if (demoTime < BEAT_COVER_END) {
            out.phaseLabel = entity.hasTable() ? "Укриття за столом" : "Відступ і маневр";
            out.virtualAimLocked = demoTime < 6.1f;
            if (!shot1Done && demoTime >= 5.65f) {
                shot1Done = true;
                out.virtualShotFired = true;
                out.virtualShotHit = true;
                int grazeDmg = Math.max(10, entity.getMaxHp() / 3);
                entity.takeDamage(grazeDmg, camX, camZ);
                entity.triggerHideBehindTable(camX, camZ);
            }
        } else if (demoTime < BEAT_ATTACK_END) {
            out.phaseLabel = "Атака звіра!";
            out.virtualReloading = (demoTime < 9.75f);
            out.virtualAimLocked = !out.virtualReloading;
            if (!attackTriggered && demoTime >= 8.85f) {
                attackTriggered = true;
                entity.triggerAttack();
            }
        } else {
            out.phaseLabel = shot2Done ? "Нова хвиля…" : "Постріл з двостволки!";
            out.virtualAimLocked = !shot2Done;
            if (!shot2Done && demoTime >= 11.55f) {
                shot2Done = true;
                out.virtualShotFired = true;
                out.virtualShotHit = true;
                // Deal remaining lethal damage so real defeated tumble & respawn run cleanly
                entity.takeDamage(entity.getMaxHp() + 50, camX, camZ);
            }
        }

        // Advance REAL entity physics & AI steering every frame (zero fake animations!)
        out.entityAlertAudio = entity.update(dt, camX, camY, camZ, fwdX, fwdY, fwdZ,
            out.virtualAimLocked, out.virtualReloading);

        return out;
    }
}
