package com.goblinking.ar;

import java.util.Random;

/**
 * Shared stateful, zero-GC random test-motion generator inside a frontal debugging sector.
 *
 * Driven strictly by each entity's real physical capabilities (ArMotionCaps):
 * - Keeps ANY ArEntity3D inside the camera's forward cone (+-maxSectorDeg) so it never escapes behind
 * - Randomizes mode (APPROACH / STRAFE / RETREAT / IDLE_SCAN / TELEGRAPH+ATTACK), angle, distance,
 *   duration, speed, and (for aerial creatures) elevation within the entity's actual limits
 */
public final class ArTestMotionPattern {

    public enum Mode {
        APPROACH,
        STRAFE,
        RETREAT,
        IDLE_SCAN,
        TELEGRAPH,
        ATTACK
    }

    public static final class ArMotionCaps {
        public final boolean aerial;
        public final float minDistM;
        public final float maxDistM;
        public final float groundOffsetY;
        public final float minHeightAboveFloor;
        public final float maxHeightAboveCam;
        public final float maxSpeed;
        public final boolean canAttack;
        public final float telegraphDuration;
        public final float attackDuration;
        public final float maxSectorDeg;

        public ArMotionCaps(boolean aerial,
                            float minDistM, float maxDistM,
                            float groundOffsetY,
                            float minHeightAboveFloor, float maxHeightAboveCam,
                            float maxSpeed,
                            boolean canAttack, float telegraphDuration, float attackDuration,
                            float maxSectorDeg) {
            this.aerial = aerial;
            this.minDistM = minDistM;
            this.maxDistM = maxDistM;
            this.groundOffsetY = groundOffsetY;
            this.minHeightAboveFloor = minHeightAboveFloor;
            this.maxHeightAboveCam = maxHeightAboveCam;
            this.maxSpeed = maxSpeed;
            this.canAttack = canAttack;
            this.telegraphDuration = telegraphDuration;
            this.attackDuration = attackDuration;
            this.maxSectorDeg = maxSectorDeg;
        }
    }

    private final Random rng = new Random();
    private Mode mode = Mode.APPROACH;
    private float phaseTimer = 0f;
    private float targetAngRad = 0f;
    private float targetDistM = 1.9f;
    private float targetHeightOffset = 0f;
    private float currentSpeed = 0.7f;
    private boolean attackCooldown = false;
    private float strafeSide = 1f;

    public void setSeed(long seed) {
        rng.setSeed(seed);
    }

    public void reset() {
        mode = Mode.APPROACH;
        phaseTimer = 0f;
        targetAngRad = 0f;
        targetDistM = 1.9f;
        targetHeightOffset = 0f;
        currentSpeed = 0.7f;
        attackCooldown = false;
    }

    public Mode getMode() {
        return mode;
    }

    public float getCurrentSpeed() {
        return currentSpeed;
    }

    public Mode step(float dt, ArMotionCaps caps,
                     float camX, float camY, float camZ,
                     float fwdX, float fwdY, float fwdZ,
                     float floorY, float[] outTarget3) {
        phaseTimer -= dt;
        if (phaseTimer <= 0f) {
            if (mode == Mode.TELEGRAPH) {
                mode = Mode.ATTACK;
                phaseTimer = caps.attackDuration;
                currentSpeed = Math.max(caps.maxSpeed * 1.9f, 2.2f);
                attackCooldown = true;
            } else if (mode == Mode.ATTACK) {
                pickNextPhase(caps, true);
            } else {
                pickNextPhase(caps, false);
            }
        }

        if (mode == Mode.ATTACK) {
            float atkDist = caps.aerial ? 0.72f : 0.68f;
            float atkYOff = caps.aerial ? 0f : -0.06f;
            outTarget3[0] = camX + fwdX * atkDist;
            outTarget3[1] = camY + fwdY * atkDist + atkYOff;
            outTarget3[2] = camZ + fwdZ * atkDist;
            return mode;
        }

        float fl = (float) Math.hypot(fwdX, fwdZ);
        float fx = fl > 0.01f ? fwdX / fl : 0f;
        float fz = fl > 0.01f ? fwdZ / fl : -1f;
        float baseAng = (float) Math.atan2(fz, fx);

        outTarget3[0] = camX + (float) Math.cos(baseAng + targetAngRad) * targetDistM;
        outTarget3[2] = camZ + (float) Math.sin(baseAng + targetAngRad) * targetDistM;

        if (caps.aerial) {
            float minY = floorY + caps.minHeightAboveFloor;
            float maxY = camY + caps.maxHeightAboveCam;
            outTarget3[1] = Math.max(minY, Math.min(maxY, camY - 0.06f + targetHeightOffset));
        } else {
            outTarget3[1] = floorY + caps.groundOffsetY;
        }
        return mode;
    }

    private void pickNextPhase(ArMotionCaps caps, boolean forceRetreat) {
        float span = Math.max(0.2f, caps.maxDistM - caps.minDistM);
        float maxRad = (float) Math.toRadians(caps.maxSectorDeg);

        if (forceRetreat) {
            mode = Mode.RETREAT;
            targetDistM = caps.maxDistM - rng.nextFloat() * (span * 0.30f);
            targetAngRad = (rng.nextFloat() * 2f - 1f) * maxRad * 0.65f;
            phaseTimer = 1.4f + rng.nextFloat() * 1.2f;
            currentSpeed = caps.maxSpeed * (0.65f + rng.nextFloat() * 0.25f);
            if (caps.aerial) {
                targetHeightOffset = (rng.nextFloat() * 2f - 1f) * 0.28f;
            }
            return;
        }

        float roll = rng.nextFloat();
        if (caps.canAttack && !attackCooldown && roll < 0.18f) {
            mode = Mode.TELEGRAPH;
            phaseTimer = caps.telegraphDuration;
            currentSpeed = 0f;
            return;
        }

        // Non-attack phase clears cooldown so attacks stay rare and readable
        attackCooldown = false;
        float mRoll = rng.nextFloat();
        if (mRoll < 0.26f) {
            mode = Mode.APPROACH;
            targetDistM = caps.minDistM + rng.nextFloat() * (span * 0.38f);
            targetAngRad = (rng.nextFloat() * 2f - 1f) * maxRad * 0.70f;
            phaseTimer = 1.2f + rng.nextFloat() * 1.4f;
            currentSpeed = caps.maxSpeed * (0.55f + rng.nextFloat() * 0.40f);
        } else if (mRoll < 0.56f) {
            mode = Mode.STRAFE;
            strafeSide = (targetAngRad > 0f) ? -1f : ((targetAngRad < 0f) ? 1f : (rng.nextBoolean() ? 1f : -1f));
            targetDistM = caps.minDistM + span * (0.20f + rng.nextFloat() * 0.65f);
            targetAngRad = strafeSide * maxRad * (0.35f + rng.nextFloat() * 0.65f);
            phaseTimer = 1.2f + rng.nextFloat() * 1.6f;
            currentSpeed = caps.maxSpeed * (0.60f + rng.nextFloat() * 0.40f);
        } else if (mRoll < 0.80f) {
            mode = Mode.RETREAT;
            targetDistM = caps.maxDistM - rng.nextFloat() * (span * 0.35f);
            targetAngRad = (rng.nextFloat() * 2f - 1f) * maxRad * 0.85f;
            phaseTimer = 1.4f + rng.nextFloat() * 1.6f;
            currentSpeed = caps.maxSpeed * (0.50f + rng.nextFloat() * 0.35f);
        } else {
            mode = Mode.IDLE_SCAN;
            phaseTimer = 1.0f + rng.nextFloat() * 1.2f;
            currentSpeed = caps.maxSpeed * 0.15f;
        }

        if (caps.aerial) {
            targetHeightOffset = (rng.nextFloat() * 2f - 1f) * 0.32f;
        }
    }
}
