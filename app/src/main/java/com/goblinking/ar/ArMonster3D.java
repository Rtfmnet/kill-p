package com.goblinking.ar;

import android.opengl.GLES20;
import android.opengl.Matrix;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ARCore 3D Spider-Stalker ("Павук 3D") — High-Detail PBR + Depth Occlusion:
 * - Smooth physics-based velocity & steering (zero teleports or jerky snaps!)
 * - Varied hunting patterns: frontal creep, wide arc flank, table cover & peek, retreat & surge
 * - Telegraph crouch before face lunge so player can react
 */
public class ArMonster3D implements ArEntity3D {

    public enum AiState {
        WAITING_FOR_FLOOR,
        FRONT_CREEP,
        ARC_FLANK,
        RETREAT_CIRCLE,
        HIDING_BEHIND_TABLE,
        LUNGE_TELEGRAPH,
        FACE_LUNGE,
        DEFEATED
    }

    private static final float SPAWN_DIST = 2.05f;
    private static final float BODY_SCALE = 0.658f;      // extra -10% vs 0.731f
    private static final float GROUND_OFFSET_Y = 0.0705f; // sweet spot: footY=-0.098*0.658=-0.0645 -> +6 mm clearance
    private static final float MIN_ROAM_DIST = 1.25f;
    private static final float MAX_ROAM_DIST = 2.45f;
    private static final float BASE_SPEED = 1.05f;
    private static final float TELEGRAPH_SEC = 0.50f;
    private static final float ATTACK_SEC = 1.15f;
    private static final ArTestMotionPattern.ArMotionCaps TEST_CAPS =
        new ArTestMotionPattern.ArMotionCaps(
            false, MIN_ROAM_DIST, MAX_ROAM_DIST, GROUND_OFFSET_Y, 0f, 0f,
            BASE_SPEED, true, TELEGRAPH_SEC, ATTACK_SEC, 38f);
    private final ArTestMotionPattern testPattern = new ArTestMotionPattern();

    private final Random rng = new Random();
    private float x = 0f, y = -0.8f, z = -SPAWN_DIST;
    private float vx = 0f, vy = 0f, vz = 0f;
    private float targetX = 0f, targetY = -0.8f, targetZ = -SPAWN_DIST;
    private float yawRad = 0f;
    private float floorY = -1.0f;
    private boolean hasFloor = false;
    private boolean realFloorDetected = false;
    private boolean hasTable = false;
    private float tableX = 0f, tableY = -0.3f, tableZ = -2.2f;
    private float tableExtentX = 0.5f, tableExtentZ = 0.5f;

    private GameState.Difficulty difficulty = GameState.Difficulty.MEDIUM;
    private AiState aiState = AiState.WAITING_FOR_FLOOR;
    private int hp = 100;
    private int maxHp = 100;
    private int kills = 0;
    private float stateTimer = 0f;
    private float hurtFlash = 0f;
    private float lungeHitPulse = 0f;
    private float time = 0f;
    private float legPhase = 0f;
    private int patternCounter = 0;

    private FloatBuffer sphereVerts, sphereNorms, sphereUvs;
    private ShortBuffer sphereIndices;
    private int sphereIndexCount;

    private final float[] modelMat = new float[16];
    private final float[] partMat = new float[16];
    private final float[] segMat = new float[16];
    private final float[] mvMat = new float[16];
    private final float[] mvpMat = new float[16];
    private final float[] testTarget = new float[3];
    private final float[] shadowWorldPos = new float[4];
    private final float[] shadowViewPos = new float[4];
    private final float[] shadowClipPos = new float[4];

    @Override
    public String getDisplayName() { return "Павук 3D"; }
    @Override
    public boolean isSpawned() { return hasFloor; }
    @Override
    public boolean hasTable() { return hasTable; }
    @Override
    public float getX() { return x; }
    @Override
    public float getY() { return y; }
    @Override
    public float getZ() { return z; }
    @Override
    public int getHp() { return hp; }
    @Override
    public int getMaxHp() { return maxHp; }
    @Override
    public int getKills() { return kills; }
    @Override
    public float getLungeScare() { return lungeHitPulse; }

    @Override
    public void setDifficulty(GameState.Difficulty diff) {
        this.difficulty = diff;
        float mult = (diff == GameState.Difficulty.EASY) ? 0.55f : diff.hpMult;
        this.maxHp = Math.round(100 * mult);
        if (hp > maxHp) hp = maxHp;
    }

    @Override
    public void setRandomSeed(long seed) {
        rng.setSeed(seed);
        testPattern.setSeed(seed);
    }

    @Override
    public String getStatusText() {
        switch (aiState) {
            case WAITING_FOR_FLOOR:
                return "Наведіть камеру на підлогу та стіл…";
            case FRONT_CREEP:
                return "Павук підкрадається спереду!";
            case ARC_FLANK:
                return "Павук обходить кімнату!";
            case RETREAT_CIRCLE:
                return "Павук відступає в глибину…";
            case HIDING_BEHIND_TABLE:
                return "ХОВАЄТЬСЯ ЗА СТОЛОМ!";
            case LUNGE_TELEGRAPH:
                return "ГОТУЄТЬСЯ ДО СТРИБКА!";
            case FACE_LUNGE:
                return "СТРИБАЄ В ОБЛИЧЧЯ!";
            default:
                return "ЗБИТО! Новий павук наближається…";
        }
    }

    @Override
    public void setRoomPlanes(float detectedFloorY, boolean tableDetected,
                              float tx, float ty, float tz, float tex, float tez) {
        this.realFloorDetected = true;
        // Smooth floor interpolation so ARCore plane merges never cause vertical jumps
        if (!hasFloor) {
            this.floorY = detectedFloorY;
        } else {
            this.floorY += (detectedFloorY - this.floorY) * 0.12f;
        }
        this.hasTable = tableDetected;
        if (tableDetected) {
            this.tableX = tx;
            this.tableY = ty;
            this.tableZ = tz;
            this.tableExtentX = tex;
            this.tableExtentZ = tez;
        }
    }

    @Override
    public void createOnGlThread() {
        buildUnitSphere(14, 18);
    }

    private void buildUnitSphere(int stacks, int slices) {
        List<Float> verts = new ArrayList<>(), norms = new ArrayList<>(), uvs = new ArrayList<>();
        List<Short> idx = new ArrayList<>();
        for (int i = 0; i <= stacks; i++) {
            float v = (float) i / stacks;
            float phi = (float) (Math.PI * v);
            float sinP = (float) Math.sin(phi), cosP = (float) Math.cos(phi);
            for (int j = 0; j <= slices; j++) {
                float u = (float) j / slices;
                float theta = (float) (2.0 * Math.PI * u);
                float nx = sinP * (float) Math.cos(theta), ny = cosP, nz = sinP * (float) Math.sin(theta);
                verts.add(nx); verts.add(ny); verts.add(nz);
                norms.add(nx); norms.add(ny); norms.add(nz);
                uvs.add(u * 2f); uvs.add(v * 2f);
            }
        }
        int row = slices + 1;
        for (int i = 0; i < stacks; i++) {
            for (int j = 0; j < slices; j++) {
                short a = (short) (i * row + j), b = (short) ((i + 1) * row + j);
                short c = (short) ((i + 1) * row + j + 1), d = (short) (i * row + j + 1);
                idx.add(a); idx.add(b); idx.add(d);
                idx.add(b); idx.add(c); idx.add(d);
            }
        }
        sphereVerts = toFloatBuf(verts);
        sphereNorms = toFloatBuf(norms);
        sphereUvs = toFloatBuf(uvs);
        sphereIndexCount = idx.size();
        sphereIndices = toShortBuf(idx);
    }

    private FloatBuffer toFloatBuf(List<Float> list) {
        FloatBuffer fb = ByteBuffer.allocateDirect(list.size() * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (float f : list) fb.put(f);
        fb.position(0);
        return fb;
    }

    private ShortBuffer toShortBuf(List<Short> list) {
        ShortBuffer sb = ByteBuffer.allocateDirect(list.size() * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (short s : list) sb.put(s);
        sb.position(0);
        return sb;
    }

    @Override
    public void spawnInFrontOfCamera(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY) {
        float fl = (float) Math.hypot(fwdX, fwdZ);
        float fx = fl > 0.01f ? fwdX / fl : 0f;
        float fz = fl > 0.01f ? fwdZ / fl : -1f;

        this.floorY = detectedFloorY;
        this.hasFloor = true;
        this.x = camX + fx * SPAWN_DIST;
        this.z = camZ + fz * SPAWN_DIST;
        this.y = detectedFloorY + GROUND_OFFSET_Y;
        this.vx = 0f; this.vy = 0f; this.vz = 0f;
        this.targetX = this.x;
        this.targetY = this.y;
        this.targetZ = this.z;
        this.yawRad = (float) Math.atan2(camX - x, camZ - z);
        float hpMult = (difficulty == GameState.Difficulty.EASY) ? 0.55f : difficulty.hpMult;
        this.maxHp = Math.round(100 * hpMult);
        this.hp = this.maxHp;
        this.aiState = AiState.FRONT_CREEP;
        this.stateTimer = (difficulty == GameState.Difficulty.EASY) ? 4.2f : 2.6f;
    }

    @Override
    public void resetForNewGame(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY) {
        this.kills = 0;
        this.hurtFlash = 0f;
        this.lungeHitPulse = 0f;
        spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, detectedFloorY);
    }

    @Override
    public void triggerAttack() {
        if (!hasFloor || aiState == AiState.DEFEATED || aiState == AiState.FACE_LUNGE
            || aiState == AiState.LUNGE_TELEGRAPH) {
            return;
        }
        aiState = AiState.LUNGE_TELEGRAPH;
        stateTimer = (difficulty == GameState.Difficulty.EASY) ? 0.75f : TELEGRAPH_SEC;
    }

    @Override
    public void triggerHideBehindTable(float camX, float camZ) {
        if (!hasFloor || aiState == AiState.DEFEATED || aiState == AiState.FACE_LUNGE) return;
        if (hasTable) {
            float dx = tableX - camX, dz = tableZ - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            float behindDist = Math.max(0.45f, Math.max(tableExtentX, tableExtentZ) * 0.75f + 0.30f);
            targetX = tableX + (dx / len) * behindDist;
            targetZ = tableZ + (dz / len) * behindDist;
            targetY = floorY + GROUND_OFFSET_Y;
            aiState = AiState.HIDING_BEHIND_TABLE;
            stateTimer = (difficulty == GameState.Difficulty.EASY) ? 4.2f : 3.2f;
        } else {
            // Smoothly back away slightly instead of jumping sideways
            float dx = x - camX, dz = z - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            targetX = camX + (dx / len) * 2.25f;
            targetZ = camZ + (dz / len) * 2.25f;
            targetY = floorY + GROUND_OFFSET_Y;
            aiState = AiState.RETREAT_CIRCLE;
            stateTimer = (difficulty == GameState.Difficulty.EASY) ? 3.8f : 2.4f;
        }
    }

    private void pickVariedNextPattern(float camX, float camZ, float fwdX, float fwdZ) {
        boolean isEasy = (difficulty == GameState.Difficulty.EASY);
        float fl = (float) Math.hypot(fwdX, fwdZ);
        float fx = fl > 0.01f ? fwdX / fl : 0f;
        float fz = fl > 0.01f ? fwdZ / fl : -1f;
        float baseFwdAng = (float) Math.atan2(fz, fx);

        patternCounter++;
        int pick = isEasy ? (patternCounter % 3) : rng.nextInt(4);

        if (pick == 0) {
            // 1. Frontal Creep: right in front of the player (+-18 deg), approaching smoothly!
            float angOff = (float) Math.toRadians((rng.nextFloat() * 2f - 1f) * 18f);
            float dist = isEasy ? (1.45f + rng.nextFloat() * 0.60f) : (MIN_ROAM_DIST + rng.nextFloat() * 0.80f);
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = floorY + GROUND_OFFSET_Y;
            aiState = AiState.FRONT_CREEP;
            stateTimer = isEasy ? 4.4f : 2.8f;
        } else if (pick == 1) {
            // 2. Retreat & Circle: backs into room depth (1.85m..MAX_ROAM_DIST) so it stays inside typical rooms
            float angOff = (float) Math.toRadians((rng.nextFloat() * 2f - 1f) * (isEasy ? 28f : 48f));
            float dist = 1.85f + rng.nextFloat() * (MAX_ROAM_DIST - 1.85f);
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = floorY + GROUND_OFFSET_Y;
            aiState = AiState.RETREAT_CIRCLE;
            stateTimer = isEasy ? 4.5f : 2.9f;
        } else if (pick == 2 && hasTable) {
            // 3. Hide behind real detected table
            triggerHideBehindTable(camX, camZ);
        } else {
            // 4. Wide Arc Flank (gentle angle on Easy, wider on Medium/Hard)
            float side = rng.nextBoolean() ? 1f : -1f;
            float angOff = (float) Math.toRadians(side * (isEasy ? (22f + rng.nextFloat() * 16f) : (42f + rng.nextFloat() * 35f)));
            float dist = 1.35f + rng.nextFloat() * 0.80f;
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = floorY + GROUND_OFFSET_Y;
            aiState = AiState.ARC_FLANK;
            stateTimer = isEasy ? 4.2f : 2.7f;
        }
    }

    @Override
    public boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                          boolean playerAimingAt, boolean playerReloading) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungeHitPulse > 0f) lungeHitPulse = Math.max(0f, lungeHitPulse - dt * 1.15f);
        if (!hasFloor) return false;

        boolean triggeredScreech = false;
        stateTimer -= dt;

        // Smooth angular turn toward player (snap faster during attack telegraph & lunge!)
        boolean aimingAttack = (aiState == AiState.LUNGE_TELEGRAPH || aiState == AiState.FACE_LUNGE);
        float desiredYaw = (float) Math.atan2(camX - x, camZ - z);
        float yawDiff = desiredYaw - yawRad;
        while (yawDiff > Math.PI) yawDiff -= (float) (2.0 * Math.PI);
        while (yawDiff < -Math.PI) yawDiff += (float) (2.0 * Math.PI);
        yawRad += yawDiff * Math.min(1f, dt * (aimingAttack ? 14f : 6.5f));

        if (aiState == AiState.DEFEATED) {
            vy -= dt * 1.2f;
            x += vx * dt; y += vy * dt; z += vz * dt;
            if (stateTimer <= 0f) {
                spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
            return false;
        }

        boolean isEasy = (difficulty == GameState.Difficulty.EASY);
        float maxSpeed = isEasy ? 0.55f : (difficulty == GameState.Difficulty.HARD ? 1.55f : BASE_SPEED);

        if (aiState == AiState.FRONT_CREEP || aiState == AiState.ARC_FLANK || aiState == AiState.RETREAT_CIRCLE) {
            if (playerAimingAt && hasTable && !isEasy && stateTimer < 1.5f) {
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading && !isEasy || stateTimer <= 0f) && distTo(camX, camZ) < 2.25f && rng.nextFloat() < (isEasy ? 0.28f : 0.60f)) {
                // Telegraph crouch first (0.50s) so lunge feels natural & fair, never a teleport!
                aiState = AiState.LUNGE_TELEGRAPH;
                stateTimer = isEasy ? 0.75f : TELEGRAPH_SEC;
                triggeredScreech = true;
            } else if (stateTimer <= 0f) {
                pickVariedNextPattern(camX, camZ, fwdX, fwdZ);
            }
            steerSmoothly(dt, maxSpeed, 3.8f);
            // Keep spider firmly planted on floor after attacks/hiding (never glide in mid-air)
            float groundY = floorY + GROUND_OFFSET_Y;
            targetY = groundY;
            y += (groundY - y) * Math.min(1f, dt * 10f);
            if (Math.abs(y - groundY) < 0.008f) { y = groundY; vy = 0f; }
        } else if (aiState == AiState.HIDING_BEHIND_TABLE) {
            if (stateTimer < 1.3f) {
                targetY = Math.min(tableY + 0.05f, floorY + 0.55f);
            }
            steerSmoothly(dt, maxSpeed * 1.35f, 4.5f);
            if (stateTimer <= 0f) {
                if (isEasy) {
                    pickVariedNextPattern(camX, camZ, fwdX, fwdZ);
                } else {
                    aiState = AiState.LUNGE_TELEGRAPH;
                    stateTimer = TELEGRAPH_SEC;
                    triggeredScreech = true;
                }
            }
        } else if (aiState == AiState.LUNGE_TELEGRAPH) {
            // Brake smoothly and rear up with slight threat pulse so attack reads immediately
            vx *= Math.max(0f, 1f - dt * 8f);
            vz *= Math.max(0f, 1f - dt * 8f);
            x += vx * dt; z += vz * dt;
            y += (floorY + GROUND_OFFSET_Y - y) * Math.min(1f, dt * 6f);
            lungeHitPulse = Math.max(lungeHitPulse, 0.38f);
            if (stateTimer <= 0f) {
                aiState = AiState.FACE_LUNGE;
                stateTimer = isEasy ? 1.45f : ATTACK_SEC;
            }
        } else if (aiState == AiState.FACE_LUNGE) {
            targetX = camX + fwdX * 0.38f;
            targetY = camY + fwdY * 0.38f - 0.02f;
            targetZ = camZ + fwdZ * 0.38f;
            steerSmoothly(dt, isEasy ? 1.85f : 3.10f, 7.0f);
            lungeHitPulse = Math.max(lungeHitPulse, (distTo3D(camX, camY, camZ) < 1.65f) ? 1.0f : 0.72f);
            if (stateTimer <= 0f) {
                pickVariedNextPattern(camX, camZ, fwdX, fwdZ);
            }
        }

        // Leg animation speed matches actual physical walking velocity!
        float horizSpeed = (float) Math.hypot(vx, vz);
        legPhase += dt * (2.5f + horizSpeed * 11.5f);
        return triggeredScreech;
    }

    @Override
    public void updateRenderTest(float dt, float testTime, float camX, float camY, float camZ,
                                 float fwdX, float fwdY, float fwdZ) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungeHitPulse > 0f) lungeHitPulse = Math.max(0f, lungeHitPulse - dt * 1.15f);
        if (!hasFloor) {
            testPattern.reset();
            spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
        }

        ArTestMotionPattern.Mode mode = testPattern.step(
            dt, TEST_CAPS, camX, camY, camZ, fwdX, fwdY, fwdZ, floorY, testTarget);
        targetX = testTarget[0];
        targetY = testTarget[1];
        targetZ = testTarget[2];

        switch (mode) {
            case TELEGRAPH:
                aiState = AiState.LUNGE_TELEGRAPH;
                vx *= Math.max(0f, 1f - dt * 8f);
                vz *= Math.max(0f, 1f - dt * 8f);
                x += vx * dt;
                z += vz * dt;
                y += (floorY + GROUND_OFFSET_Y - y) * Math.min(1f, dt * 6f);
                break;
            case ATTACK:
                aiState = AiState.FACE_LUNGE;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 6.0f);
                if (distTo3D(camX, camY, camZ) < 0.90f) {
                    lungeHitPulse = 1.0f;
                }
                break;
            case RETREAT:
                aiState = AiState.RETREAT_CIRCLE;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 4.2f);
                break;
            case STRAFE:
                aiState = AiState.ARC_FLANK;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 4.2f);
                break;
            default:
                aiState = AiState.FRONT_CREEP;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 4.0f);
                break;
        }

        float sway = (mode == ArTestMotionPattern.Mode.IDLE_SCAN) ? (float) Math.sin(testTime * 1.6f) * 0.45f : 0f;
        float desiredYaw = (float) Math.atan2(camX - x, camZ - z) + sway;
        float yawDiff = desiredYaw - yawRad;
        while (yawDiff > Math.PI) yawDiff -= (float) (2.0 * Math.PI);
        while (yawDiff < -Math.PI) yawDiff += (float) (2.0 * Math.PI);
        yawRad += yawDiff * Math.min(1f, dt * 6.5f);

        float horizSpeed = (float) Math.hypot(vx, vz);
        legPhase += dt * (2.5f + horizSpeed * 11.5f);
    }

    private void steerSmoothly(float dt, float maxSpeed, float accel) {
        float dx = targetX - x, dy = targetY - y, dz = targetZ - z;
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float desiredSpeed = (dist < 0.45f) ? maxSpeed * (dist / 0.45f) : maxSpeed;
        float dvx = dist > 0.01f ? (dx / dist) * desiredSpeed : 0f;
        float dvy = dist > 0.01f ? (dy / dist) * desiredSpeed : 0f;
        float dvz = dist > 0.01f ? (dz / dist) * desiredSpeed : 0f;

        float blend = Math.min(1f, dt * accel);
        vx += (dvx - vx) * blend;
        vy += (dvy - vy) * blend;
        vz += (dvz - vz) * blend;

        x += vx * dt;
        y += vy * dt;
        z += vz * dt;
    }

    @Override
    public boolean isBypassingObstacleAvoidance() {
        return aiState == AiState.HIDING_BEHIND_TABLE
            || aiState == AiState.FACE_LUNGE
            || aiState == AiState.DEFEATED;
    }

    @Override
    public void applyObstacleAvoidance(float dt, float camX, float camY, float camZ,
                                       float safeDistM, boolean canRiseOver) {
        if (!hasFloor) return;
        float dx = x - camX;
        float dz = z - camZ;
        float dist = (float) Math.hypot(dx, dz);
        if (dist < 0.05f) return;
        float nx = dx / dist;
        float nz = dz / dist;

        float latSign = ((patternCounter & 1) == 0) ? 1f : -1f;
        float latX = -nz * latSign;
        float latZ = nx * latSign;

        if (dist > safeDistM) {
            float pull = Math.min(dist - safeDistM, dt * 0.95f);
            x -= nx * pull;
            z -= nz * pull;
            float outVel = vx * nx + vz * nz;
            if (outVel > 0f) {
                vx -= nx * outVel;
                vz -= nz * outVel;
            }
        }
        float clampedDist = Math.min(dist, safeDistM);
        targetX = camX + nx * clampedDist + latX * dt * 1.05f;
        targetZ = camZ + nz * clampedDist + latZ * dt * 1.05f;
        y = floorY + GROUND_OFFSET_Y;
        targetY = floorY + GROUND_OFFSET_Y;
    }

    @Override
    public boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ) {
        if (!hasFloor || aiState == AiState.DEFEATED) return false;
        float vx0 = x - camX, vy0 = (y + 0.04f) - camY, vz0 = z - camZ;
        float dist = (float) Math.sqrt(vx0 * vx0 + vy0 * vy0 + vz0 * vz0);
        if (dist < 0.05f || dist > 7.5f) return false;
        float dot = (vx0 * fwdX + vy0 * fwdY + vz0 * fwdZ) / dist;
        float coneThreshold = (difficulty == GameState.Difficulty.EASY) ? 0.84f : 0.92f;
        return dot > coneThreshold;
    }

    @Override
    public boolean takeDamage(int dmg, float camX, float camZ) {
        hurtFlash = 1.0f;
        hp = Math.max(0, hp - dmg);
        // Smooth physical knockback impulse (NO teleportation!)
        float dx = x - camX, dz = z - camZ;
        float len = (float) Math.hypot(dx, dz);
        if (len > 0.05f) {
            vx += (dx / len) * 1.6f;
            vz += (dz / len) * 1.6f;
        }
        if (hp <= 0) {
            aiState = AiState.DEFEATED;
            vy = 0.6f;
            stateTimer = 1.8f;
            kills++;
            return true;
        }
        if (difficulty != GameState.Difficulty.EASY) {
            triggerHideBehindTable(camX, camZ);
        }
        return false;
    }

    private float distTo(float px, float pz) {
        return (float) Math.hypot(x - px, z - pz);
    }

    private float distTo3D(float px, float py, float pz) {
        float dx = x - px, dy = y - py, dz = z - pz;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Override
    public void draw(ArPbrShader shader, float[] viewMat, float[] projMat, float[] colorCorrection,
                     ArCoreCameraShader camShader, boolean depthEnabled, boolean highQuality,
                     ArDebugConfig debugConfig) {
        if (!hasFloor) return;

        boolean useDepth = depthEnabled && aiState != AiState.FACE_LUNGE;
        shader.bindFrameUniforms(colorCorrection, camShader, useDepth, true, debugConfig);

        GLES20.glVertexAttribPointer(shader.posAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereVerts);
        GLES20.glVertexAttribPointer(shader.normAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereNorms);
        GLES20.glVertexAttribPointer(shader.texAttrib, 2, GLES20.GL_FLOAT, false, 0, sphereUvs);
        GLES20.glEnableVertexAttribArray(shader.posAttrib);
        GLES20.glEnableVertexAttribArray(shader.normAttrib);
        GLES20.glEnableVertexAttribArray(shader.texAttrib);

        // PASS 1: OPAQUE HIGH-DETAIL PBR BODY (Horror Widow — zero detached knee balls!)
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        Matrix.setIdentityM(modelMat, 0);
        boolean telegraph = (aiState == AiState.LUNGE_TELEGRAPH);
        boolean lunging = (aiState == AiState.FACE_LUNGE);
        boolean alert = telegraph || lunging;
        float bob = (float) Math.sin(legPhase * 0.9f) * 0.0012f;
        // Negative X rotation tilts +Z (head/fangs) UPWARD toward camera!
        float pitchDeg = telegraph ? (-46f + (float) Math.sin(time * 28f) * 4f)
            : (lunging ? (-32f + (float) Math.sin(time * 24f) * 6f) : 0f);
        float rollDeg = lunging ? ((float) Math.sin(time * 32f) * 14f)
            : (telegraph ? ((float) Math.sin(time * 36f) * 5f) : 0f);
        float attackScale = lunging ? 1.18f : (telegraph ? 1.12f : 1.0f);
        float rearYBoost = telegraph ? 0.032f : 0f;
        Matrix.translateM(modelMat, 0, x, y + bob + rearYBoost, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);
        if (pitchDeg != 0f) {
            Matrix.rotateM(modelMat, 0, pitchDeg, 1f, 0f, 0f);
        }
        if (rollDeg != 0f) {
            Matrix.rotateM(modelMat, 0, rollDeg, 0f, 0f, 1f);
        }
        Matrix.scaleM(modelMat, 0, BODY_SCALE * attackScale, BODY_SCALE * attackScale, BODY_SCALE * attackScale);

        boolean hurt = hurtFlash > 0f;
        float rBody = hurt ? 0.56f : 0.09f;
        float gBody = hurt ? 0.10f : 0.08f;
        float bBody = hurt ? 0.10f : 0.11f;
        float rLeg = hurt ? 0.48f : 0.07f;
        float gLeg = hurt ? 0.08f : 0.06f;
        float bLeg = hurt ? 0.08f : 0.09f;
        float rTip = alert ? 0.72f : 0.05f;
        float gTip = alert ? 0.06f : 0.04f;
        float bTip = alert ? 0.08f : 0.06f;
        float tipEmit = alert ? 0.55f : 0f;

        // 1. Elongated abdomen + pinched waist (pedicel) + low predatory carapace (lowered to feel heavy & grounded)
        shader.bindAlbedoTexture(shader.chitinTexId);
        drawLocalPart(shader, 0f, 0.064f, -0.175f, -12f, 0f, 0f, 0.095f, 0.082f, 0.155f,
            viewMat, projMat, rBody, gBody, bBody, 1f, 0f, 0.18f);
        drawLocalSegment(shader, 0f, 0.028f, -0.055f, 0f, 0.022f, 0.010f, 0.028f,
            viewMat, projMat, rBody, gBody, bBody, 1f, 0f, 0.18f);
        drawLocalPart(shader, 0f, 0.016f, 0.055f, 8f, 0f, 0f, 0.076f, 0.048f, 0.095f,
            viewMat, projMat, rBody * 1.08f, gBody * 1.08f, bBody * 1.12f, 1f, 0f, 0.16f);

        // Thin sleek crimson dorsal slit (glows fiercely during threat/lunge!)
        shader.bindAlbedoTexture(-1);
        drawLocalPart(shader, 0f, 0.141f, -0.175f, -10f, 0f, 0f, alert ? 0.022f : 0.011f, alert ? 0.011f : 0.008f, alert ? 0.082f : 0.068f,
            viewMat, projMat, alert ? 1.0f : 0.72f, 0.04f, 0.06f, 1f, alert ? 1.0f : 0.65f, 0.25f);

        // 2. Realistic wet-glass arachnid eye cluster (blazes larger & brighter crimson on attack)
        float eyeEmit = alert ? 1.0f : 0.14f;
        float eyeScale = alert ? 1.25f : 1.0f;
        float eyeR = alert ? 1.00f : 0.24f;
        float eyeG = alert ? 0.08f : 0.04f;
        float eyeB = alert ? 0.05f : 0.05f;
        // Front median pair (seated cleanly on lowered carapace y=0.016)
        drawLocalPart(shader, -0.017f, 0.033f, 0.143f, 0f, 0f, 0f, 0.0105f * eyeScale, 0.0100f * eyeScale, 0.0090f * eyeScale,
            viewMat, projMat, eyeR, eyeG, eyeB, 1f, eyeEmit, 0.03f);
        drawLocalPart(shader, 0.017f, 0.033f, 0.143f, 0f, 0f, 0f, 0.0105f * eyeScale, 0.0100f * eyeScale, 0.0090f * eyeScale,
            viewMat, projMat, eyeR, eyeG, eyeB, 1f, eyeEmit, 0.03f);
        // Tiny front lateral pair
        drawLocalPart(shader, -0.035f, 0.030f, 0.135f, 0f, 0f, 0f, 0.0062f * eyeScale, 0.0060f * eyeScale, 0.0058f * eyeScale,
            viewMat, projMat, eyeR * 0.9f, eyeG, eyeB, 1f, eyeEmit * 0.9f, 0.03f);
        drawLocalPart(shader, 0.035f, 0.030f, 0.135f, 0f, 0f, 0f, 0.0062f * eyeScale, 0.0060f * eyeScale, 0.0058f * eyeScale,
            viewMat, projMat, eyeR * 0.9f, eyeG, eyeB, 1f, eyeEmit * 0.9f, 0.03f);
        // Recessed upper pair (classic wolf/black-widow cluster)
        drawLocalPart(shader, -0.024f, 0.045f, 0.132f, 0f, 0f, 0f, 0.0054f * eyeScale, 0.0052f * eyeScale, 0.0050f * eyeScale,
            viewMat, projMat, eyeR * 0.85f, eyeG, eyeB, 1f, eyeEmit * 0.85f, 0.03f);
        drawLocalPart(shader, 0.024f, 0.045f, 0.132f, 0f, 0f, 0f, 0.0054f * eyeScale, 0.0052f * eyeScale, 0.0050f * eyeScale,
            viewMat, projMat, eyeR * 0.85f, eyeG, eyeB, 1f, eyeEmit * 0.85f, 0.03f);

        // 3. Curved dark predatory fangs / chelicerae (wide flare + rapid chomp + blazing venom fangs on attack!)
        float chomp = alert ? (float) Math.abs(Math.sin(time * 32f)) : 0f;
        float fangSpread = alert ? (0.048f + chomp * 0.042f) : 0.022f;
        for (int side = -1; side <= 1; side += 2) {
            float f0x = side * fangSpread, f0y = alert ? 0.020f : 0.004f, f0z = 0.135f;
            float f1x = side * (fangSpread + (alert ? 0.038f : 0.008f)), f1y = alert ? 0.008f : -0.036f, f1z = alert ? 0.255f : 0.165f;
            float f2x = side * (fangSpread + (alert ? (0.010f - chomp * 0.022f) : -0.008f)), f2y = alert ? -0.085f : -0.078f, f2z = alert ? 0.285f : 0.155f;
            drawLocalSegment(shader, f0x, f0y, f0z, f1x, f1y, f1z, alert ? 0.024f : 0.011f,
                viewMat, projMat, alert ? 0.38f : 0.14f, alert ? 0.05f : 0.12f, alert ? 0.07f : 0.13f, 1f, alert ? 0.38f : 0f, 0.16f);
            drawLocalSegment(shader, f1x, f1y, f1z, f2x, f2y, f2z, alert ? 0.016f : 0.0065f,
                viewMat, projMat, alert ? 1.00f : rTip, alert ? 0.24f : gTip, alert ? 0.08f : bTip, 1f, alert ? 1.00f : 0f, 0.08f);
        }

        // 4. 8 Long, sharp, 100%-connected 3-segment arched horror legs (ZERO detached spheres!)
        float legSpan = 1.08f;
        float archH = 0.20f;
        float[][] legDefs = {
            // attachZ, kneeX, kneeY, kneeZ, midX, midY, midZ, footX, footY, footZ, thick
            {  0.085f, 0.145f, archH * 0.95f,  0.175f, 0.255f, archH * 0.55f,  0.245f, 0.320f, -0.098f,  0.305f, 0.0155f },
            {  0.048f, 0.175f, archH * 1.05f,  0.075f, 0.305f, archH * 0.60f,  0.095f, 0.375f, -0.098f,  0.105f, 0.0145f },
            {  0.008f, 0.175f, archH * 0.98f, -0.055f, 0.300f, archH * 0.52f, -0.095f, 0.370f, -0.098f, -0.145f, 0.0140f },
            { -0.028f, 0.150f, archH * 1.08f, -0.175f, 0.275f, archH * 0.56f, -0.275f, 0.335f, -0.098f, -0.365f, 0.0150f }
        };
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                float[] d = legDefs[i];
                float phase = legPhase + i * 1.6f + (side > 0 ? 0f : 3.14159f);
                float lift = Math.max(0f, (float) Math.sin(phase)) * 0.015f;
                float swing = (float) Math.cos(phase) * 0.020f;
                // Dramatic aggressive threat display & face-hugger pounce cage!
                float wave = alert ? (float) Math.sin(time * 28f + i * 1.6f + side) * 0.055f : 0f;
                float rearLift = 0f;
                float rearFwd = 0f;
                float splayX = 1.0f;
                if (telegraph) {
                    if (i == 0)      { rearLift = 0.44f + wave; rearFwd = 0.18f; splayX = 1.25f; }
                    else if (i == 1) { rearLift = 0.28f - wave; rearFwd = 0.12f; splayX = 1.18f; }
                    else             { rearLift = 0f;           rearFwd = 0f;    splayX = 1.10f; }
                } else if (lunging) {
                    if (i == 0)      { rearLift = 0.30f + wave;        rearFwd = 0.28f; splayX = 1.38f; }
                    else if (i == 1) { rearLift = 0.18f - wave;        rearFwd = 0.22f; splayX = 1.34f; }
                    else if (i == 2) { rearLift = 0.08f + wave * 0.6f; rearFwd = 0.12f; splayX = 1.22f; }
                    else             { rearLift = -0.04f;              rearFwd = 0.02f; splayX = 1.12f; }
                }

                float rx = side * 0.055f, ry = 0.018f, rz = d[0];
                float kx = side * d[1] * legSpan * splayX, ky = d[2] + lift * 0.6f + rearLift * 0.8f, kz = d[3] * legSpan + swing * 0.4f + rearFwd;
                float mx = side * d[4] * legSpan * splayX, my = d[5] + lift * 0.8f + rearLift * 1.15f, mz = d[6] * legSpan + swing * 0.7f + rearFwd * 1.25f;
                float fx = side * d[7] * legSpan * splayX, fy = d[8] + lift + rearLift * 1.55f, fz = d[9] * legSpan + swing + rearFwd * 1.45f;

                shader.bindAlbedoTexture(shader.chitinTexId);
                drawLocalSegment(shader, rx, ry, rz, kx, ky, kz, d[10],
                    viewMat, projMat, rLeg, gLeg, bLeg, 1f, 0f, 0.18f);
                drawLocalSegment(shader, kx, ky, kz, mx, my, mz, d[10] * 0.78f,
                    viewMat, projMat, rLeg, gLeg, bLeg, 1f, 0f, 0.18f);
                shader.bindAlbedoTexture(-1);
                drawLocalSegment(shader, mx, my, mz, fx, fy, fz, d[10] * 0.58f,
                    viewMat, projMat, rTip, gTip, bTip, 1f, tipEmit, 0.15f);
            }
        }

        // PASS 2: GROUNDED CONTACT SHADOW (only on real detected floor, never floating in mid-air!)
        boolean drawShadows = (debugConfig == null) || debugConfig.spiderShadowEnabled;
        if (realFloorDetected && aiState != AiState.FACE_LUNGE && aiState != AiState.DEFEATED && drawShadows) {
            // Fade out completely if spider climbs/rises above the floor
            float clearance = Math.max(0f, y - (floorY + GROUND_OFFSET_Y));
            float shadowFade = Math.max(0f, 1.0f - clearance / 0.16f);

            // Depth-based air check: if real surface under spider is far deeper than floorY, don't float a shadow
            if (shadowFade > 0.05f && camShader.hasDepth()) {
                shadowWorldPos[0] = x;
                shadowWorldPos[1] = floorY + 0.008f;
                shadowWorldPos[2] = z;
                shadowWorldPos[3] = 1.0f;
                Matrix.multiplyMV(shadowViewPos, 0, viewMat, 0, shadowWorldPos, 0);
                Matrix.multiplyMV(shadowClipPos, 0, projMat, 0, shadowViewPos, 0);
                float virtDistM = -shadowViewPos[2];
                if (shadowClipPos[3] > 0.05f && virtDistM > 0.4f) {
                    float ndcX = shadowClipPos[0] / shadowClipPos[3];
                    float ndcY = shadowClipPos[1] / shadowClipPos[3];
                    if (Math.abs(ndcX) <= 0.96f && Math.abs(ndcY) <= 0.96f) {
                        float realDistM = camShader.sampleDepthMetersAtNdc(ndcX, ndcY, debugConfig);
                        if (realDistM > 0.25f && (realDistM - virtDistM) > 0.35f) {
                            shadowFade = 0f;
                        }
                    }
                }
            }

            if (shadowFade > 0.05f) {
                shader.bindAlbedoTexture(-1);
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                GLES20.glDepthMask(false);

                // Prevent normal floor depth sensor noise from discarding the shadow,
                // while still occluding it behind real furniture clearly closer (> 50 cm).
                float cfgMargin = (debugConfig != null ? (float) debugConfig.occlusionMarginMm : (float) ArTuning.DEFAULT_OCCLUSION_MARGIN_MM);
                if (useDepth && camShader.hasDepth()) {
                    GLES20.glUniform1f(shader.marginMmLoc, Math.max(500f, cfgMargin));
                }

                float yawDeg = (float) Math.toDegrees(yawRad);
                Matrix.setIdentityM(partMat, 0);
                Matrix.translateM(partMat, 0, x, floorY + 0.004f, z);
                Matrix.rotateM(partMat, 0, yawDeg, 0f, 1f, 0f);
                Matrix.translateM(partMat, 0, 0f, 0f, -0.031f);
                Matrix.scaleM(partMat, 0, 0.090f, 0.0025f, 0.122f);
                drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.50f * shadowFade, 1f, 1f);

                Matrix.setIdentityM(partMat, 0);
                Matrix.translateM(partMat, 0, x, floorY + 0.002f, z);
                Matrix.rotateM(partMat, 0, yawDeg, 0f, 1f, 0f);
                Matrix.translateM(partMat, 0, 0f, 0f, -0.031f);
                Matrix.scaleM(partMat, 0, 0.141f, 0.0015f, 0.180f);
                drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.22f * shadowFade, 1f, 1f);

                // Soft grounded contact shadows directly under all 8 leg tips
                float cosY = (float) Math.cos(yawRad);
                float sinY = (float) Math.sin(yawRad);
                for (int side = -1; side <= 1; side += 2) {
                    for (int i = 0; i < 4; i++) {
                        float[] d = legDefs[i];
                        float phase = legPhase + i * 1.6f + (side > 0 ? 0f : 3.14159f);
                        float lift = Math.max(0f, (float) Math.sin(phase)) * 0.032f;
                        float swing = (float) Math.cos(phase) * 0.024f;
                        float lx = side * d[7] * legSpan * BODY_SCALE;
                        float lz = (d[9] * legSpan + swing) * BODY_SCALE;
                        float wx = x + (lx * cosY + lz * sinY);
                        float wz = z + (-lx * sinY + lz * cosY);
                        float tipFade = shadowFade * Math.max(0.25f, 1.0f - lift * 18f);

                        Matrix.setIdentityM(partMat, 0);
                        Matrix.translateM(partMat, 0, wx, floorY + 0.003f, wz);
                        Matrix.rotateM(partMat, 0, yawDeg, 0f, 1f, 0f);
                        Matrix.scaleM(partMat, 0, 0.026f, 0.0018f, 0.026f);
                        drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.44f * tipFade, 1f, 1f);

                        Matrix.setIdentityM(partMat, 0);
                        Matrix.translateM(partMat, 0, wx, floorY + 0.0015f, wz);
                        Matrix.rotateM(partMat, 0, yawDeg, 0f, 1f, 0f);
                        Matrix.scaleM(partMat, 0, 0.048f, 0.0012f, 0.048f);
                        drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.19f * tipFade, 1f, 1f);
                    }
                }

                if (useDepth && camShader.hasDepth()) {
                    GLES20.glUniform1f(shader.marginMmLoc, cfgMargin);
                }

                GLES20.glDepthMask(true);
                GLES20.glDisable(GLES20.GL_BLEND);
            }
        }

        GLES20.glDisableVertexAttribArray(shader.posAttrib);
        GLES20.glDisableVertexAttribArray(shader.normAttrib);
        GLES20.glDisableVertexAttribArray(shader.texAttrib);
    }

    private void drawLocalSegment(ArPbrShader shader,
                                  float x0, float y0, float z0,
                                  float x1, float y1, float z1,
                                  float radius,
                                  float[] viewMat, float[] projMat,
                                  float r, float g, float b, float a, float emissive, float rough) {
        float mx = (x0 + x1) * 0.5f;
        float my = (y0 + y1) * 0.5f;
        float mz = (z0 + z1) * 0.5f;
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dz = z1 - z0;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.0001f) return;

        float yx = dx / len, yy = dy / len, yz = dz / len;
        float refX = Math.abs(yy) < 0.92f ? 0f : 1f;
        float refY = Math.abs(yy) < 0.92f ? 1f : 0f;
        float refZ = 0f;

        // xAxis = normalize(cross(ref, yAxis))
        float xx = refY * yz - refZ * yy;
        float xy = refZ * yx - refX * yz;
        float xz = refX * yy - refY * yx;
        float xLen = (float) Math.sqrt(xx * xx + xy * xy + xz * xz) + 1e-6f;
        xx /= xLen; xy /= xLen; xz /= xLen;

        // zAxis = cross(xAxis, yAxis)
        float zx = xy * yz - xz * yy;
        float zy = xz * yx - xx * yz;
        float zz = xx * yy - xy * yx;

        float halfLen = len * 0.54f; // slight 1.08x overlap so joints fuse seamlessly
        // Column-major 4x4 matrix in model-local space
        segMat[0] = xx * radius;  segMat[4] = yx * halfLen; segMat[8]  = zx * radius; segMat[12] = mx;
        segMat[1] = xy * radius;  segMat[5] = yy * halfLen; segMat[9]  = zy * radius; segMat[13] = my;
        segMat[2] = xz * radius;  segMat[6] = yz * halfLen; segMat[10] = zz * radius; segMat[14] = mz;
        segMat[3] = 0f;           segMat[7] = 0f;           segMat[11] = 0f;          segMat[15] = 1f;

        Matrix.multiplyMM(partMat, 0, modelMat, 0, segMat, 0);
        drawSpherePart(shader, partMat, viewMat, projMat, r, g, b, a, emissive, rough);
    }

    private void drawLocalPart(ArPbrShader shader, float lx, float ly, float lz,
                               float rx, float ry, float rz, float sx, float sy, float sz,
                               float[] viewMat, float[] projMat,
                               float r, float g, float b, float a, float emissive, float rough) {
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, lx, ly, lz);
        if (ry != 0f) Matrix.rotateM(partMat, 0, ry, 0f, 1f, 0f);
        if (rx != 0f) Matrix.rotateM(partMat, 0, rx, 1f, 0f, 0f);
        if (rz != 0f) Matrix.rotateM(partMat, 0, rz, 0f, 0f, 1f);
        Matrix.scaleM(partMat, 0, sx, sy, sz);
        drawSpherePart(shader, partMat, viewMat, projMat, r, g, b, a, emissive, rough);
    }

    private void drawSpherePart(ArPbrShader shader, float[] worldMat, float[] viewMat, float[] projMat,
                                float r, float g, float b, float a, float emissive, float rough) {
        Matrix.multiplyMM(mvMat, 0, viewMat, 0, worldMat, 0);
        Matrix.multiplyMM(mvpMat, 0, projMat, 0, mvMat, 0);
        GLES20.glUniformMatrix4fv(shader.mvLoc, 1, false, mvMat, 0);
        GLES20.glUniformMatrix4fv(shader.mvpLoc, 1, false, mvpMat, 0);
        GLES20.glUniform4f(shader.colorLoc, r, g, b, a);
        GLES20.glUniform1f(shader.emissiveLoc, emissive);
        GLES20.glUniform1f(shader.roughnessLoc, rough);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, sphereIndexCount, GLES20.GL_UNSIGNED_SHORT, sphereIndices);
    }
}
