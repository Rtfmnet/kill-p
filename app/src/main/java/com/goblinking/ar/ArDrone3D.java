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
 * ARCore 3D Cyber Eye ("Кібер-Око 3D") — High-Detail PBR + Depth Occlusion:
 * - Smooth physics-based 3D flight velocity & steering (zero teleports!)
 * - Varied aerial patterns: frontal hover, high swoop, cover duck, retreat scan
 */
public class ArDrone3D implements ArEntity3D {

    private enum AiState {
        WAITING,
        FRONT_HOVER,
        ARC_ORBIT,
        RETREAT_SCAN,
        EVADING_BEHIND_COVER,
        SWOOP_TELEGRAPH,
        SWOOP_ATTACK,
        DEFEATED
    }

    private static final float SPAWN_DIST = 2.05f;
    private static final float BODY_SCALE = 0.551f; // extra -10% vs 0.612f
    private static final float MIN_ROAM_DIST = 1.25f;
    private static final float MAX_ROAM_DIST = 2.45f;
    private static final float MIN_FLIGHT_HEIGHT = 0.85f;
    private static final float MAX_HEIGHT_ABOVE_CAM = 0.35f;
    private static final float BASE_SPEED = 1.15f;
    private static final float TELEGRAPH_SEC = 0.50f;
    private static final float ATTACK_SEC = 1.15f;
    private static final ArTestMotionPattern.ArMotionCaps TEST_CAPS =
        new ArTestMotionPattern.ArMotionCaps(
            true, MIN_ROAM_DIST, MAX_ROAM_DIST, 0f, MIN_FLIGHT_HEIGHT, MAX_HEIGHT_ABOVE_CAM,
            BASE_SPEED, true, TELEGRAPH_SEC, ATTACK_SEC, 38f);
    private final ArTestMotionPattern testPattern = new ArTestMotionPattern();

    private final Random rng = new Random();
    private float x = 0f, y = 0.2f, z = -SPAWN_DIST;
    private float vx = 0f, vy = 0f, vz = 0f;
    private float targetX = 0f, targetY = 0.2f, targetZ = -SPAWN_DIST;
    private float yawRad = 0f;
    private float pitchRad = 0f;
    private float lastCamX = 0f, lastCamY = 0.2f, lastCamZ = 0f;
    private boolean hasCamPos = false;
    private float floorY = -1.0f;
    private boolean spawned = false;
    private boolean tableFound = false;
    private float tableX = 0f, tableY = -0.3f, tableZ = -2.2f;
    private float tableExtentX = 0.5f, tableExtentZ = 0.5f;

    private GameState.Difficulty difficulty = GameState.Difficulty.MEDIUM;
    private AiState aiState = AiState.WAITING;
    private int hp = 110;
    private int maxHp = 110;
    private int kills = 0;
    private float stateTimer = 0f;
    private float hurtFlash = 0f;
    private float lungePulse = 0f;
    private float time = 0f;
    private int patternCounter = 0;

    private FloatBuffer sphereVerts, sphereNorms, sphereUvs;
    private ShortBuffer sphereIndices;
    private int sphereIndexCount;

    private FloatBuffer torusVerts, torusNorms, torusUvs;
    private ShortBuffer torusIndices;
    private int torusIndexCount;

    private final float[] modelMat = new float[16];
    private final float[] partMat = new float[16];
    private final float[] mvMat = new float[16];
    private final float[] mvpMat = new float[16];
    private final float[] testTarget = new float[3];

    @Override
    public String getDisplayName() { return "Кібер-Око 3D"; }
    @Override
    public boolean isSpawned() { return spawned; }
    @Override
    public boolean hasTable() { return tableFound; }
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
    public float getLungeScare() { return lungePulse; }

    @Override
    public void setDifficulty(GameState.Difficulty diff) {
        this.difficulty = diff;
        float mult = (diff == GameState.Difficulty.EASY) ? 0.50f : diff.hpMult;
        this.maxHp = Math.round(110 * mult);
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
            case WAITING:
                return "Сканую кімнату для Кібер-Ока…";
            case FRONT_HOVER:
                return "Кібер-Око зависло попереду!";
            case ARC_ORBIT:
                return "Кібер-Око облітає кімнату!";
            case RETREAT_SCAN:
                return "Кібер-Око відлітає й сканує…";
            case EVADING_BEHIND_COVER:
                return "УХИЛЯЄТЬСЯ ЗА УКРИТТЯ!";
            case SWOOP_TELEGRAPH:
                return "ПРИЦІЛЮЄТЬСЯ НА ТЕБЕ!";
            case SWOOP_ATTACK:
                return "ТРИВОГА! ЙДЕ НА ТАРАН!";
            default:
                return "ЗНИЩЕНО! Новий дрон летить…";
        }
    }

    @Override
    public void setRoomPlanes(float detectedFloorY, boolean hasTable,
                              float tx, float ty, float tz, float tex, float tez) {
        if (!spawned) {
            this.floorY = detectedFloorY;
        } else {
            this.floorY += (detectedFloorY - this.floorY) * 0.12f;
        }
        this.tableFound = hasTable;
        if (hasTable) {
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
        buildTorus(30, 10, 1.0f, 0.062f);
    }

    private void buildUnitSphere(int stacks, int slices) {
        List<Float> v = new ArrayList<>(), n = new ArrayList<>(), uvs = new ArrayList<>();
        List<Short> idx = new ArrayList<>();
        for (int i = 0; i <= stacks; i++) {
            float vf = (float) i / stacks;
            float phi = (float) (Math.PI * vf);
            float sinP = (float) Math.sin(phi), cosP = (float) Math.cos(phi);
            for (int j = 0; j <= slices; j++) {
                float uf = (float) j / slices;
                float th = (float) (2.0 * Math.PI * uf);
                float nx = sinP * (float) Math.cos(th), ny = cosP, nz = sinP * (float) Math.sin(th);
                v.add(nx); v.add(ny); v.add(nz);
                n.add(nx); n.add(ny); n.add(nz);
                uvs.add(uf * 2f); uvs.add(vf * 2f);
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
        sphereVerts = toFloatBuf(v);
        sphereNorms = toFloatBuf(n);
        sphereUvs = toFloatBuf(uvs);
        sphereIndexCount = idx.size();
        sphereIndices = toShortBuf(idx);
    }

    private void buildTorus(int majorSegs, int minorSegs, float R, float r) {
        List<Float> v = new ArrayList<>(), n = new ArrayList<>(), uvs = new ArrayList<>();
        List<Short> idx = new ArrayList<>();
        for (int i = 0; i <= majorSegs; i++) {
            float uf = (float) i / majorSegs;
            float u = (float) (2.0 * Math.PI * uf);
            float cosU = (float) Math.cos(u), sinU = (float) Math.sin(u);
            for (int j = 0; j <= minorSegs; j++) {
                float vf = (float) j / minorSegs;
                float w = (float) (2.0 * Math.PI * vf);
                float cosW = (float) Math.cos(w), sinW = (float) Math.sin(w);
                v.add((R + r * cosW) * cosU); v.add(r * sinW); v.add((R + r * cosW) * sinU);
                n.add(cosW * cosU); n.add(sinW); n.add(cosW * sinU);
                uvs.add(uf * 4f); uvs.add(vf);
            }
        }
        int row = minorSegs + 1;
        for (int i = 0; i < majorSegs; i++) {
            for (int j = 0; j < minorSegs; j++) {
                short a = (short) (i * row + j), b = (short) ((i + 1) * row + j);
                short c = (short) ((i + 1) * row + j + 1), d = (short) (i * row + j + 1);
                idx.add(a); idx.add(b); idx.add(d);
                idx.add(b); idx.add(c); idx.add(d);
            }
        }
        torusVerts = toFloatBuf(v);
        torusNorms = toFloatBuf(n);
        torusUvs = toFloatBuf(uvs);
        torusIndexCount = idx.size();
        torusIndices = toShortBuf(idx);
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
        this.spawned = true;
        this.x = camX + fx * SPAWN_DIST;
        this.z = camZ + fz * SPAWN_DIST;
        this.y = Math.max(detectedFloorY + 0.95f, camY - 0.05f);
        this.vx = 0f; this.vy = 0f; this.vz = 0f;
        this.targetX = this.x;
        this.targetY = this.y;
        this.targetZ = this.z;
        this.yawRad = (float) Math.atan2(camX - x, camZ - z);
        this.pitchRad = 0f;
        this.lastCamX = camX;
        this.lastCamY = camY;
        this.lastCamZ = camZ;
        this.hasCamPos = true;
        float hpMult = (difficulty == GameState.Difficulty.EASY) ? 0.50f : difficulty.hpMult;
        this.maxHp = Math.round(110 * hpMult);
        this.hp = this.maxHp;
        this.aiState = AiState.FRONT_HOVER;
        this.stateTimer = (difficulty == GameState.Difficulty.EASY) ? 4.4f : 2.8f;
    }

    @Override
    public void resetForNewGame(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY) {
        this.kills = 0;
        this.hurtFlash = 0f;
        this.lungePulse = 0f;
        spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, detectedFloorY);
    }

    @Override
    public void triggerAttack() {
        if (!spawned || aiState == AiState.DEFEATED || aiState == AiState.SWOOP_ATTACK
            || aiState == AiState.SWOOP_TELEGRAPH) {
            return;
        }
        aiState = AiState.SWOOP_TELEGRAPH;
        stateTimer = (difficulty == GameState.Difficulty.EASY) ? 0.75f : TELEGRAPH_SEC;
    }

    @Override
    public void triggerHideBehindTable(float camX, float camZ) {
        if (!spawned || aiState == AiState.DEFEATED || aiState == AiState.SWOOP_ATTACK) return;
        if (tableFound) {
            float dx = tableX - camX, dz = tableZ - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            float behind = Math.max(0.50f, Math.max(tableExtentX, tableExtentZ) * 0.75f + 0.35f);
            targetX = tableX + (dx / len) * behind;
            targetZ = tableZ + (dz / len) * behind;
            targetY = tableY + 0.14f;
            aiState = AiState.EVADING_BEHIND_COVER;
            stateTimer = (difficulty == GameState.Difficulty.EASY) ? 4.0f : 2.9f;
        } else {
            float dx = x - camX, dz = z - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            targetX = camX + (dx / len) * 2.25f;
            targetZ = camZ + (dz / len) * 2.25f;
            targetY = floorY + 1.25f;
            aiState = AiState.RETREAT_SCAN;
            stateTimer = (difficulty == GameState.Difficulty.EASY) ? 3.8f : 2.4f;
        }
    }

    private void pickVariedNextPattern(float camX, float camY, float camZ, float fwdX, float fwdZ) {
        boolean isEasy = (difficulty == GameState.Difficulty.EASY);
        float fl = (float) Math.hypot(fwdX, fwdZ);
        float fx = fl > 0.01f ? fwdX / fl : 0f;
        float fz = fl > 0.01f ? fwdZ / fl : -1f;
        float baseFwdAng = (float) Math.atan2(fz, fx);

        patternCounter++;
        int pick = isEasy ? (patternCounter % 3) : rng.nextInt(4);

        if (pick == 0) {
            float angOff = (float) Math.toRadians((rng.nextFloat() * 2f - 1f) * 18f);
            float dist = isEasy ? (1.45f + rng.nextFloat() * 0.60f) : (MIN_ROAM_DIST + rng.nextFloat() * 0.80f);
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = Math.max(floorY + MIN_FLIGHT_HEIGHT, camY + (rng.nextFloat() * 2f - 1f) * 0.25f);
            aiState = AiState.FRONT_HOVER;
            stateTimer = isEasy ? 4.5f : 2.8f;
        } else if (pick == 1) {
            float angOff = (float) Math.toRadians((rng.nextFloat() * 2f - 1f) * (isEasy ? 26f : 48f));
            float dist = 1.85f + rng.nextFloat() * (MAX_ROAM_DIST - 1.85f);
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = Math.max(floorY + 1.05f, camY + 0.15f);
            aiState = AiState.RETREAT_SCAN;
            stateTimer = isEasy ? 4.5f : 2.9f;
        } else if (pick == 2 && tableFound) {
            triggerHideBehindTable(camX, camZ);
        } else {
            float side = rng.nextBoolean() ? 1f : -1f;
            float angOff = (float) Math.toRadians(side * (isEasy ? (22f + rng.nextFloat() * 16f) : (40f + rng.nextFloat() * 35f)));
            float dist = 1.35f + rng.nextFloat() * 0.80f;
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = Math.max(floorY + 0.90f, camY + (rng.nextFloat() * 2f - 1f) * 0.30f);
            aiState = AiState.ARC_ORBIT;
            stateTimer = isEasy ? 4.2f : 2.7f;
        }
    }

    @Override
    public boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                          boolean playerAimingAt, boolean playerReloading) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungePulse > 0f && aiState != AiState.SWOOP_TELEGRAPH && aiState != AiState.SWOOP_ATTACK) {
            lungePulse = Math.max(0f, lungePulse - dt * 1.6f);
        }
        if (!spawned) return false;

        boolean triggeredAlert = false;
        stateTimer -= dt;
        lastCamX = camX;
        lastCamY = camY;
        lastCamZ = camZ;
        hasCamPos = true;

        boolean aimingAttack = (aiState == AiState.SWOOP_TELEGRAPH || aiState == AiState.SWOOP_ATTACK);
        float desiredYaw = (float) Math.atan2(camX - x, camZ - z);
        float yawDiff = desiredYaw - yawRad;
        while (yawDiff > Math.PI) yawDiff -= (float) (2.0 * Math.PI);
        while (yawDiff < -Math.PI) yawDiff += (float) (2.0 * Math.PI);
        yawRad += yawDiff * Math.min(1f, dt * (aimingAttack ? 18f : 6.5f));

        float hoverNow = (float) Math.sin(time * 3.4f) * 0.032f;
        float dyCam = (camY - 0.05f) - (y + hoverNow);
        float horizCam = (float) Math.hypot(camX - x, camZ - z);
        float desiredPitch = (horizCam > 0.05f) ? (float) Math.atan2(-dyCam, horizCam) : 0f;
        desiredPitch = Math.max(-0.85f, Math.min(0.85f, desiredPitch));
        pitchRad += (desiredPitch - pitchRad) * Math.min(1f, dt * (aimingAttack ? 18f : 7.0f));

        if (aiState == AiState.DEFEATED) {
            vy -= dt * 1.4f;
            x += vx * dt; y += vy * dt; z += vz * dt;
            if (stateTimer <= 0f) {
                spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
            return false;
        }

        boolean isEasy = (difficulty == GameState.Difficulty.EASY);
        float maxSpeed = isEasy ? 0.60f : (difficulty == GameState.Difficulty.HARD ? 1.70f : BASE_SPEED);

        if (aiState == AiState.FRONT_HOVER || aiState == AiState.ARC_ORBIT || aiState == AiState.RETREAT_SCAN) {
            if (playerAimingAt && tableFound && !isEasy && stateTimer < 1.5f) {
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading && !isEasy || stateTimer <= 0f) && Math.hypot(x - camX, z - camZ) < 2.4f && rng.nextFloat() < (isEasy ? 0.25f : 0.58f)) {
                aiState = AiState.SWOOP_TELEGRAPH;
                stateTimer = isEasy ? 0.75f : TELEGRAPH_SEC;
                triggeredAlert = true;
            } else if (stateTimer <= 0f) {
                pickVariedNextPattern(camX, camY, camZ, fwdX, fwdZ);
            }
            steerSmoothly(dt, maxSpeed, 3.6f);
        } else if (aiState == AiState.EVADING_BEHIND_COVER) {
            if (stateTimer < 1.2f) {
                targetY = tableY + 0.42f;
            }
            steerSmoothly(dt, maxSpeed * 1.35f, 4.2f);
            if (stateTimer <= 0f) {
                if (isEasy) {
                    pickVariedNextPattern(camX, camY, camZ, fwdX, fwdZ);
                } else {
                    aiState = AiState.SWOOP_TELEGRAPH;
                    stateTimer = TELEGRAPH_SEC;
                    triggeredAlert = true;
                }
            }
        } else if (aiState == AiState.SWOOP_TELEGRAPH) {
            vx *= Math.max(0f, 1f - dt * 7f);
            vy *= Math.max(0f, 1f - dt * 7f);
            vz *= Math.max(0f, 1f - dt * 7f);
            x += vx * dt; y += vy * dt; z += vz * dt;
            lungePulse += (0.35f - lungePulse) * Math.min(1f, dt * 4.5f);
            if (stateTimer <= 0f) {
                aiState = AiState.SWOOP_ATTACK;
                stateTimer = isEasy ? 1.45f : ATTACK_SEC;
            }
        } else if (aiState == AiState.SWOOP_ATTACK) {
            targetX = camX + fwdX * 0.72f;
            targetY = camY + fwdY * 0.72f;
            targetZ = camZ + fwdZ * 0.72f;
            steerSmoothly(dt, isEasy ? 1.6f : 2.65f, 5.5f);
            float d = (float) Math.sqrt((x - camX) * (x - camX) + (y - camY) * (y - camY) + (z - camZ) * (z - camZ));
            float targetPulse = (d < 1.85f) ? 1.0f : 0.75f;
            lungePulse += (targetPulse - lungePulse) * Math.min(1f, dt * 5.0f);
            if (stateTimer <= 0f) {
                pickVariedNextPattern(camX, camY, camZ, fwdX, fwdZ);
            }
        }
        return triggeredAlert;
    }

    @Override
    public void updateRenderTest(float dt, float testTime, float camX, float camY, float camZ,
                                 float fwdX, float fwdY, float fwdZ) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungePulse > 0f && aiState != AiState.SWOOP_TELEGRAPH && aiState != AiState.SWOOP_ATTACK) {
            lungePulse = Math.max(0f, lungePulse - dt * 1.6f);
        }
        if (!spawned) {
            testPattern.reset();
            spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
        }
        lastCamX = camX;
        lastCamY = camY;
        lastCamZ = camZ;
        hasCamPos = true;

        ArTestMotionPattern.Mode mode = testPattern.step(
            dt, TEST_CAPS, camX, camY, camZ, fwdX, fwdY, fwdZ, floorY, testTarget);
        targetX = testTarget[0];
        targetY = testTarget[1];
        targetZ = testTarget[2];

        switch (mode) {
            case TELEGRAPH:
                aiState = AiState.SWOOP_TELEGRAPH;
                vx *= Math.max(0f, 1f - dt * 7f);
                vy *= Math.max(0f, 1f - dt * 7f);
                vz *= Math.max(0f, 1f - dt * 7f);
                x += vx * dt;
                y += vy * dt;
                z += vz * dt;
                lungePulse += (0.35f - lungePulse) * Math.min(1f, dt * 4.5f);
                break;
            case ATTACK:
                aiState = AiState.SWOOP_ATTACK;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 5.5f);
                float d = (float) Math.sqrt((x - camX) * (x - camX) + (y - camY) * (y - camY) + (z - camZ) * (z - camZ));
                float targetPulse = (d < 1.85f) ? 1.0f : 0.75f;
                lungePulse += (targetPulse - lungePulse) * Math.min(1f, dt * 5.0f);
                break;
            case RETREAT:
                aiState = AiState.RETREAT_SCAN;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 4.0f);
                break;
            case STRAFE:
                aiState = AiState.ARC_ORBIT;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 4.0f);
                break;
            default:
                aiState = AiState.FRONT_HOVER;
                steerSmoothly(dt, testPattern.getCurrentSpeed(), 3.8f);
                break;
        }

        boolean aimingTestAttack = (aiState == AiState.SWOOP_TELEGRAPH || aiState == AiState.SWOOP_ATTACK);
        float sway = (mode == ArTestMotionPattern.Mode.IDLE_SCAN) ? (float) Math.sin(testTime * 1.6f) * 0.45f : 0f;
        float desiredYaw = (float) Math.atan2(camX - x, camZ - z) + sway;
        float yawDiff = desiredYaw - yawRad;
        while (yawDiff > Math.PI) yawDiff -= (float) (2.0 * Math.PI);
        while (yawDiff < -Math.PI) yawDiff += (float) (2.0 * Math.PI);
        yawRad += yawDiff * Math.min(1f, dt * (aimingTestAttack ? 18f : 6.5f));

        float hoverNow = (float) Math.sin(time * 3.4f) * 0.032f;
        float dyCam = (camY - 0.05f) - (y + hoverNow);
        float horizCam = (float) Math.hypot(camX - x, camZ - z);
        float desiredPitch = (horizCam > 0.05f) ? (float) Math.atan2(-dyCam, horizCam) : 0f;
        desiredPitch = Math.max(-0.85f, Math.min(0.85f, desiredPitch));
        pitchRad += (desiredPitch - pitchRad) * Math.min(1f, dt * (aimingTestAttack ? 18f : 7.0f));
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
        return aiState == AiState.EVADING_BEHIND_COVER
            || aiState == AiState.SWOOP_ATTACK
            || aiState == AiState.DEFEATED;
    }

    @Override
    public void applyObstacleAvoidance(float dt, float camX, float camY, float camZ,
                                       float safeDistM, boolean canRiseOver) {
        if (!spawned) return;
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

        if (canRiseOver) {
            float capY = camY + MAX_HEIGHT_ABOVE_CAM;
            y = Math.min(capY, y + dt * 0.45f);
            targetY = Math.min(capY, Math.max(targetY, y + dt * 0.45f));
        }
    }

    @Override
    public boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ) {
        if (!spawned || aiState == AiState.DEFEATED) return false;
        float vx0 = x - camX, vy0 = y - camY, vz0 = z - camZ;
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
        float dx = x - camX, dz = z - camZ;
        float len = (float) Math.hypot(dx, dz);
        if (len > 0.05f) {
            vx += (dx / len) * 1.7f;
            vz += (dz / len) * 1.7f;
        }
        if (hp <= 0) {
            aiState = AiState.DEFEATED;
            vy = 0.5f;
            stateTimer = 1.8f;
            kills++;
            return true;
        }
        if (difficulty != GameState.Difficulty.EASY) {
            triggerHideBehindTable(camX, camZ);
        }
        return false;
    }

    @Override
    public void draw(ArPbrShader shader, float[] viewMat, float[] projMat, float[] colorCorrection,
                     ArCoreCameraShader camShader, boolean depthEnabled, boolean highQuality,
                     ArDebugConfig debugConfig) {
        if (!spawned) return;

        boolean useDepth = depthEnabled && aiState != AiState.SWOOP_ATTACK;
        shader.bindFrameUniforms(colorCorrection, camShader, useDepth, true, debugConfig);

        boolean alert = (aiState == AiState.SWOOP_ATTACK || aiState == AiState.SWOOP_TELEGRAPH || hurtFlash > 0f);
        float ar = alert ? 1.0f : 0.05f;
        float ag = alert ? 0.16f : 0.90f;
        float ab = alert ? 0.22f : 1.0f;

        float hover = (float) Math.sin(time * 3.4f) * 0.032f;
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, x, y + hover, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(pitchRad), 1f, 0f, 0f);
        Matrix.scaleM(modelMat, 0, BODY_SCALE, BODY_SCALE, BODY_SCALE);

        // PASS 1: OPAQUE HIGH-DETAIL PBR PARTS FIRST
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        bindMesh(shader, sphereVerts, sphereNorms, sphereUvs);
        shader.bindAlbedoTexture(shader.metalHexTexId);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.scaleM(partMat, 0, 0.135f, 0.135f, 0.135f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            hurtFlash > 0f ? 0.85f : 0.24f, 0.28f, 0.35f, 1f, 0f, 0.22f);

        shader.bindAlbedoTexture(-1);
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.115f);
        Matrix.scaleM(partMat, 0, 0.072f, 0.072f, 0.032f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            0.04f, 0.05f, 0.08f, 1f, 0f, 0.15f);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.136f);
        Matrix.scaleM(partMat, 0, 0.048f, 0.048f, 0.020f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            ar, ag, ab, 1f, 1f, 0.1f);

        // 3 Rotating 3D PBR gimbal rings
        bindMesh(shader, torusVerts, torusNorms, torusUvs);
        shader.bindAlbedoTexture(shader.metalHexTexId);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.rotateM(partMat, 0, time * 85f, 0f, 1f, 0f);
        Matrix.rotateM(partMat, 0, 38f, 1f, 0f, 0f);
        Matrix.scaleM(partMat, 0, 0.21f, 0.21f, 0.21f);
        drawMesh(shader, partMat, viewMat, projMat, torusIndices, torusIndexCount,
            ar, ag, ab, 1f, 0.55f, 0.2f);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.rotateM(partMat, 0, -time * 55f, 1f, 0.3f, 0f);
        Matrix.rotateM(partMat, 0, 65f, 0f, 0f, 1f);
        Matrix.scaleM(partMat, 0, 0.27f, 0.27f, 0.27f);
        drawMesh(shader, partMat, viewMat, projMat, torusIndices, torusIndexCount,
            0.34f, 0.40f, 0.48f, 1f, 0.15f, 0.25f);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.rotateM(partMat, 0, time * 35f, 0f, 0f, 1f);
        Matrix.rotateM(partMat, 0, 75f, 1f, 0f, 0f);
        Matrix.scaleM(partMat, 0, 0.32f, 0.32f, 0.32f);
        drawMesh(shader, partMat, viewMat, projMat, torusIndices, torusIndexCount,
            ar * 0.7f, ag * 0.7f, ab * 0.7f, 1f, 0.35f, 0.2f);

        // PASS 2: TRANSLUCENT SHADOW, LASER & HALO LAST
        shader.bindAlbedoTexture(-1);
        bindMesh(shader, sphereVerts, sphereNorms, sphereUvs);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);

        Matrix.setIdentityM(partMat, 0);
        Matrix.translateM(partMat, 0, x, floorY + 0.005f, z);
        Matrix.scaleM(partMat, 0, 0.153f, 0.003f, 0.153f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            0f, 0f, 0f, 0.32f, 1f, 1f);

        boolean firingBeam = (aiState == AiState.SWOOP_ATTACK || aiState == AiState.SWOOP_TELEGRAPH);
        if (firingBeam && hasCamPos) {
            float cy = y + hover;
            // Aim straight into the player's face / camera lens (zero downward offset!)
            float tx = lastCamX;
            float ty = lastCamY;
            float tz = lastCamZ;
            float dx = tx - x, dy = ty - cy, dz = tz - z;
            float dist3d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist3d > 0.14f) {
                float ux = dx / dist3d, uy = dy / dist3d, uz = dz / dist3d;
                float horiz = (float) Math.hypot(dx, dz);
                float startOff = 0.136f * BODY_SCALE;
                float span = Math.max(0.14f, dist3d - startOff - 0.04f);
                float mx = x + ux * (startOff + span * 0.5f);
                float my = cy + uy * (startOff + span * 0.5f);
                float mz = z + uz * (startOff + span * 0.5f);
                float bYaw = (float) Math.toDegrees(Math.atan2(dx, dz));
                float bPitch = (float) Math.toDegrees(Math.atan2(-dy, horiz));

                if (aiState == AiState.SWOOP_TELEGRAPH) {
                    float lockAlpha = 0.55f + 0.25f * (float) Math.sin(time * 8f);
                    Matrix.setIdentityM(partMat, 0);
                    Matrix.translateM(partMat, 0, mx, my, mz);
                    Matrix.rotateM(partMat, 0, bYaw, 0f, 1f, 0f);
                    Matrix.rotateM(partMat, 0, bPitch, 1f, 0f, 0f);
                    Matrix.scaleM(partMat, 0, 0.012f, 0.012f, span * 0.5f);
                    drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
                        0.12f, 0.90f, 1.0f, lockAlpha, 1f, 0.08f);
                } else {
                    float breathe = 0.94f + 0.08f * (float) Math.sin(time * 9f);
                    // Smooth translucent cyan plasma sheath straight toward player
                    Matrix.setIdentityM(partMat, 0);
                    Matrix.translateM(partMat, 0, mx, my, mz);
                    Matrix.rotateM(partMat, 0, bYaw, 0f, 1f, 0f);
                    Matrix.rotateM(partMat, 0, bPitch, 1f, 0f, 0f);
                    Matrix.scaleM(partMat, 0, 0.056f * breathe, 0.056f * breathe, span * 0.5f);
                    drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
                        0.0f, 0.88f, 1.0f, 0.42f, 1f, 0.1f);

                    // Crisp white-hot beam core
                    Matrix.setIdentityM(partMat, 0);
                    Matrix.translateM(partMat, 0, mx, my, mz);
                    Matrix.rotateM(partMat, 0, bYaw, 0f, 1f, 0f);
                    Matrix.rotateM(partMat, 0, bPitch, 1f, 0f, 0f);
                    Matrix.scaleM(partMat, 0, 0.020f * breathe, 0.020f * breathe, span * 0.5f);
                    drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
                        0.96f, 0.98f, 1.0f, 0.94f, 1f, 0.05f);

                    // 2 calm, smooth 3D rings gliding steadily from pupil straight toward viewer
                    bindMesh(shader, torusVerts, torusNorms, torusUvs);
                    for (int rIdx = 0; rIdx < 2; rIdx++) {
                        float travel = ((time * 1.6f + rIdx * 0.5f) % 1.0f);
                        float dAlong = startOff + span * travel;
                        float ringScale = 0.06f + travel * 0.18f;
                        float ringAlpha = (1.0f - travel * 0.65f) * 0.62f;
                        Matrix.setIdentityM(partMat, 0);
                        Matrix.translateM(partMat, 0, x + ux * dAlong, cy + uy * dAlong, z + uz * dAlong);
                        Matrix.rotateM(partMat, 0, bYaw, 0f, 1f, 0f);
                        Matrix.rotateM(partMat, 0, bPitch + 90f, 1f, 0f, 0f);
                        Matrix.scaleM(partMat, 0, ringScale, ringScale, ringScale);
                        drawMesh(shader, partMat, viewMat, projMat, torusIndices, torusIndexCount,
                            0.12f, 0.92f, 1.0f, ringAlpha, 1f, 0.05f);
                    }
                    bindMesh(shader, sphereVerts, sphereNorms, sphereUvs);
                }

                float flareR = (aiState == AiState.SWOOP_ATTACK) ? 0.085f : 0.044f;
                Matrix.setIdentityM(partMat, 0);
                Matrix.translateM(partMat, 0, x + ux * startOff, cy + uy * startOff, z + uz * startOff);
                Matrix.scaleM(partMat, 0, flareR, flareR, flareR);
                drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
                    ar, ag, ab, 0.80f, 1f, 0.06f);
            }
        } else {
            System.arraycopy(modelMat, 0, partMat, 0, 16);
            float sweep = (float) Math.sin(time * 2.5f) * 18f;
            Matrix.rotateM(partMat, 0, sweep, 0f, 1f, 0f);
            Matrix.rotateM(partMat, 0, 22f, 1f, 0f, 0f);
            Matrix.translateM(partMat, 0, 0f, 0f, 0.62f);
            Matrix.scaleM(partMat, 0, 0.015f, 0.015f, 0.52f);
            drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
                ar, ag, ab, 0.34f, 1f, 0.1f);
        }

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.13f);
        Matrix.scaleM(partMat, 0, 0.095f, 0.095f, 0.095f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            ar, ag, ab, 0.22f, 1f, 0.1f);

        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisableVertexAttribArray(shader.posAttrib);
        GLES20.glDisableVertexAttribArray(shader.normAttrib);
        GLES20.glDisableVertexAttribArray(shader.texAttrib);
    }

    private void bindMesh(ArPbrShader shader, FloatBuffer verts, FloatBuffer norms, FloatBuffer uvs) {
        GLES20.glVertexAttribPointer(shader.posAttrib, 3, GLES20.GL_FLOAT, false, 0, verts);
        GLES20.glVertexAttribPointer(shader.normAttrib, 3, GLES20.GL_FLOAT, false, 0, norms);
        GLES20.glVertexAttribPointer(shader.texAttrib, 2, GLES20.GL_FLOAT, false, 0, uvs);
        GLES20.glEnableVertexAttribArray(shader.posAttrib);
        GLES20.glEnableVertexAttribArray(shader.normAttrib);
        GLES20.glEnableVertexAttribArray(shader.texAttrib);
    }

    private void drawMesh(ArPbrShader shader, float[] worldMat, float[] viewMat, float[] projMat,
                          ShortBuffer indices, int indexCount,
                          float r, float g, float b, float a, float emissive, float rough) {
        Matrix.multiplyMM(mvMat, 0, viewMat, 0, worldMat, 0);
        Matrix.multiplyMM(mvpMat, 0, projMat, 0, mvMat, 0);
        GLES20.glUniformMatrix4fv(shader.mvLoc, 1, false, mvMat, 0);
        GLES20.glUniformMatrix4fv(shader.mvpLoc, 1, false, mvpMat, 0);
        GLES20.glUniform4f(shader.colorLoc, r, g, b, a);
        GLES20.glUniform1f(shader.emissiveLoc, emissive);
        GLES20.glUniform1f(shader.roughnessLoc, rough);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indices);
    }
}
