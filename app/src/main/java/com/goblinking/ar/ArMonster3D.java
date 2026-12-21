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

    private static final float SPAWN_DIST = 2.95f;
    private static final float BODY_SCALE = 0.72f;

    private final Random rng = new Random();
    private float x = 0f, y = -0.8f, z = -SPAWN_DIST;
    private float vx = 0f, vy = 0f, vz = 0f;
    private float targetX = 0f, targetY = -0.8f, targetZ = -SPAWN_DIST;
    private float yawRad = 0f;
    private float floorY = -1.0f;
    private boolean hasFloor = false;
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
    private final float[] mvMat = new float[16];
    private final float[] mvpMat = new float[16];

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
        this.y = detectedFloorY + 0.11f;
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
        stateTimer = (difficulty == GameState.Difficulty.EASY) ? 0.75f : 0.50f;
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
            targetY = floorY + 0.11f;
            aiState = AiState.HIDING_BEHIND_TABLE;
            stateTimer = (difficulty == GameState.Difficulty.EASY) ? 4.2f : 3.2f;
        } else {
            // Smoothly back away slightly instead of jumping sideways
            float dx = x - camX, dz = z - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            targetX = camX + (dx / len) * 2.8f;
            targetZ = camZ + (dz / len) * 2.8f;
            targetY = floorY + 0.11f;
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
            float dist = isEasy ? (1.9f + rng.nextFloat() * 1.1f) : (1.35f + rng.nextFloat() * 1.3f);
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = floorY + 0.11f;
            aiState = AiState.FRONT_CREEP;
            stateTimer = isEasy ? 4.4f : 2.8f;
        } else if (pick == 1) {
            // 2. Retreat & Circle: backs into room depth (2.7m..3.5m) so scale shrinks naturally
            float angOff = (float) Math.toRadians((rng.nextFloat() * 2f - 1f) * (isEasy ? 28f : 48f));
            float dist = 2.65f + rng.nextFloat() * 0.85f;
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = floorY + 0.11f;
            aiState = AiState.RETREAT_CIRCLE;
            stateTimer = isEasy ? 4.5f : 2.9f;
        } else if (pick == 2 && hasTable) {
            // 3. Hide behind real detected table
            triggerHideBehindTable(camX, camZ);
        } else {
            // 4. Wide Arc Flank (gentle angle on Easy, wider on Medium/Hard)
            float side = rng.nextBoolean() ? 1f : -1f;
            float angOff = (float) Math.toRadians(side * (isEasy ? (22f + rng.nextFloat() * 16f) : (42f + rng.nextFloat() * 35f)));
            float dist = 1.65f + rng.nextFloat() * 1.25f;
            targetX = camX + (float) Math.cos(baseFwdAng + angOff) * dist;
            targetZ = camZ + (float) Math.sin(baseFwdAng + angOff) * dist;
            targetY = floorY + 0.11f;
            aiState = AiState.ARC_FLANK;
            stateTimer = isEasy ? 4.2f : 2.7f;
        }
    }

    @Override
    public boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                          boolean playerAimingAt, boolean playerReloading) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungeHitPulse > 0f) lungeHitPulse = Math.max(0f, lungeHitPulse - dt * 1.8f);
        if (!hasFloor) return false;

        boolean triggeredScreech = false;
        stateTimer -= dt;

        // Smooth angular turn toward player (no instant snapping)
        float desiredYaw = (float) Math.atan2(camX - x, camZ - z);
        float yawDiff = desiredYaw - yawRad;
        while (yawDiff > Math.PI) yawDiff -= (float) (2.0 * Math.PI);
        while (yawDiff < -Math.PI) yawDiff += (float) (2.0 * Math.PI);
        yawRad += yawDiff * Math.min(1f, dt * 6.5f);

        if (aiState == AiState.DEFEATED) {
            vy -= dt * 1.2f;
            x += vx * dt; y += vy * dt; z += vz * dt;
            if (stateTimer <= 0f) {
                spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
            return false;
        }

        boolean isEasy = (difficulty == GameState.Difficulty.EASY);
        float maxSpeed = isEasy ? 0.55f : (difficulty == GameState.Difficulty.HARD ? 1.55f : 1.05f);

        if (aiState == AiState.FRONT_CREEP || aiState == AiState.ARC_FLANK || aiState == AiState.RETREAT_CIRCLE) {
            if (playerAimingAt && hasTable && !isEasy && stateTimer < 1.5f) {
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading && !isEasy || stateTimer <= 0f) && distTo(camX, camZ) < 2.25f && rng.nextFloat() < (isEasy ? 0.28f : 0.60f)) {
                // Telegraph crouch first (0.55s) so lunge feels natural & fair, never a teleport!
                aiState = AiState.LUNGE_TELEGRAPH;
                stateTimer = isEasy ? 0.75f : 0.48f;
                triggeredScreech = true;
            } else if (stateTimer <= 0f) {
                pickVariedNextPattern(camX, camZ, fwdX, fwdZ);
            }
            steerSmoothly(dt, maxSpeed, 3.8f);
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
                    stateTimer = 0.50f;
                    triggeredScreech = true;
                }
            }
        } else if (aiState == AiState.LUNGE_TELEGRAPH) {
            // Brake smoothly and crouch low before lunging
            vx *= Math.max(0f, 1f - dt * 8f);
            vz *= Math.max(0f, 1f - dt * 8f);
            x += vx * dt; z += vz * dt;
            y += (floorY + 0.06f - y) * Math.min(1f, dt * 6f);
            if (stateTimer <= 0f) {
                aiState = AiState.FACE_LUNGE;
                stateTimer = isEasy ? 1.45f : 1.15f;
            }
        } else if (aiState == AiState.FACE_LUNGE) {
            targetX = camX + fwdX * 0.68f;
            targetY = camY + fwdY * 0.68f - 0.06f;
            targetZ = camZ + fwdZ * 0.68f;
            steerSmoothly(dt, isEasy ? 1.55f : 2.65f, 6.0f);
            if (distTo3D(camX, camY, camZ) < 0.90f) {
                lungeHitPulse = 1.0f;
            }
            if (stateTimer <= 0f) {
                pickVariedNextPattern(camX, camZ, fwdX, fwdZ);
            }
        }

        // Leg animation speed matches actual physical walking velocity!
        float horizSpeed = (float) Math.hypot(vx, vz);
        legPhase += dt * (2.5f + horizSpeed * 11.5f);
        return triggeredScreech;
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
                     ArCoreCameraShader camShader, boolean depthEnabled, boolean highQuality) {
        if (!hasFloor) return;

        boolean useDepth = depthEnabled && aiState != AiState.FACE_LUNGE;
        shader.bindFrameUniforms(colorCorrection, camShader, useDepth, true);

        GLES20.glVertexAttribPointer(shader.posAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereVerts);
        GLES20.glVertexAttribPointer(shader.normAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereNorms);
        GLES20.glVertexAttribPointer(shader.texAttrib, 2, GLES20.GL_FLOAT, false, 0, sphereUvs);
        GLES20.glEnableVertexAttribArray(shader.posAttrib);
        GLES20.glEnableVertexAttribArray(shader.normAttrib);
        GLES20.glEnableVertexAttribArray(shader.texAttrib);

        // PASS 1: OPAQUE HIGH-DETAIL PBR BODY
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        Matrix.setIdentityM(modelMat, 0);
        float bob = (float) Math.sin(legPhase * 0.9f) * 0.008f;
        float crouch = (aiState == AiState.LUNGE_TELEGRAPH) ? -0.04f : 0f;
        Matrix.translateM(modelMat, 0, x, y + bob + crouch, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);
        Matrix.scaleM(modelMat, 0, BODY_SCALE, BODY_SCALE, BODY_SCALE);

        float rBody = hurtFlash > 0f ? 0.62f : 0.13f;
        float gBody = hurtFlash > 0f ? 0.12f : 0.11f;
        float bBody = hurtFlash > 0f ? 0.12f : 0.16f;

        shader.bindAlbedoTexture(shader.chitinTexId);
        drawLocalPart(shader, 0f, 0.06f, -0.14f, 0f, 0f, 0f, 0.115f, 0.098f, 0.14f,
            viewMat, projMat, rBody, gBody, bBody, 1f, 0f, 0.25f);
        shader.bindAlbedoTexture(-1);
        drawLocalPart(shader, 0f, 0.152f, -0.14f, 0f, 0f, 0f, 0.032f, 0.015f, 0.058f,
            viewMat, projMat, 0.90f, 0.08f, 0.12f, 1f, 0.55f, 0.2f);

        shader.bindAlbedoTexture(shader.chitinTexId);
        drawLocalPart(shader, 0f, 0.03f, 0.04f, 0f, 0f, 0f, 0.088f, 0.075f, 0.098f,
            viewMat, projMat, rBody * 1.15f, gBody * 1.15f, bBody * 1.2f, 1f, 0f, 0.25f);

        // 6 Glowing crimson eyes
        shader.bindAlbedoTexture(-1);
        float eyeGlow = (aiState == AiState.FACE_LUNGE || aiState == AiState.LUNGE_TELEGRAPH) ? 1.0f : 0.90f;
        drawLocalPart(shader, -0.035f, 0.055f, 0.124f, 0f, 0f, 0f, 0.019f, 0.019f, 0.016f,
            viewMat, projMat, 1f, 0.12f, 0.12f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, 0.035f, 0.055f, 0.124f, 0f, 0f, 0f, 0.019f, 0.019f, 0.016f,
            viewMat, projMat, 1f, 0.12f, 0.12f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, -0.064f, 0.048f, 0.106f, 0f, 0f, 0f, 0.012f, 0.012f, 0.012f,
            viewMat, projMat, 1f, 0.18f, 0.14f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, 0.064f, 0.048f, 0.106f, 0f, 0f, 0f, 0.012f, 0.012f, 0.012f,
            viewMat, projMat, 1f, 0.18f, 0.14f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, -0.018f, 0.082f, 0.118f, 0f, 0f, 0f, 0.009f, 0.009f, 0.009f,
            viewMat, projMat, 1f, 0.22f, 0.18f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, 0.018f, 0.082f, 0.118f, 0f, 0f, 0f, 0.009f, 0.009f, 0.009f,
            viewMat, projMat, 1f, 0.22f, 0.18f, 1f, eyeGlow, 0.1f);

        // Snapping fangs
        float fangSpread = (aiState == AiState.FACE_LUNGE || aiState == AiState.LUNGE_TELEGRAPH) ? 0.044f : 0.026f;
        drawLocalPart(shader, -fangSpread, -0.01f, 0.136f, 25f, 0f, 0f, 0.014f, 0.044f, 0.014f,
            viewMat, projMat, 0.94f, 0.90f, 0.84f, 1f, 0.15f, 0.2f);
        drawLocalPart(shader, fangSpread, -0.01f, 0.136f, 25f, 0f, 0f, 0.014f, 0.044f, 0.014f,
            viewMat, projMat, 0.94f, 0.90f, 0.84f, 1f, 0.15f, 0.2f);

        // 8 Articulated 3D Legs with knees synced to physical velocity
        shader.bindAlbedoTexture(shader.chitinTexId);
        float[] zOffs = { 0.08f, 0.025f, -0.03f, -0.085f };
        float[] yawSpread = { 48f, 16f, -18f, -52f };
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                float phase = legPhase + i * 1.6f + (side > 0 ? 0f : 3.14159f);
                float lift = (float) Math.sin(phase) * 14f;
                float swing = (float) Math.cos(phase) * 10f;

                drawLocalPart(shader,
                    side * 0.13f, 0.09f + lift * 0.0015f, zOffs[i] + swing * 0.002f,
                    0f, side * yawSpread[i] + swing, side * (-34f + lift * 0.6f),
                    0.105f, 0.019f, 0.019f,
                    viewMat, projMat, rBody, gBody, bBody, 1f, 0f, 0.25f);
                drawLocalPart(shader,
                    side * 0.205f, 0.115f + lift * 0.0018f, zOffs[i] * 1.32f + swing * 0.0025f,
                    0f, 0f, 0f, 0.022f, 0.022f, 0.022f,
                    viewMat, projMat, rBody * 1.3f, gBody * 1.3f, bBody * 1.35f, 1f, 0f, 0.2f);
                drawLocalPart(shader,
                    side * 0.245f, -0.01f + lift * 0.0012f, zOffs[i] * 1.65f + swing * 0.003f,
                    0f, side * yawSpread[i] + swing, side * (62f - lift * 0.4f),
                    0.125f, 0.014f, 0.014f,
                    viewMat, projMat, rBody * 0.9f, gBody * 0.9f, bBody * 0.9f, 1f, 0f, 0.25f);
            }
        }

        // PASS 2: SOFT LAYERED CONTACT SHADOW LAST
        if (aiState != AiState.FACE_LUNGE) {
            shader.bindAlbedoTexture(-1);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDepthMask(false);

            Matrix.setIdentityM(partMat, 0);
            Matrix.translateM(partMat, 0, x, floorY + 0.006f, z);
            Matrix.scaleM(partMat, 0, 0.20f, 0.003f, 0.20f);
            drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.50f, 1f, 1f);

            Matrix.setIdentityM(partMat, 0);
            Matrix.translateM(partMat, 0, x, floorY + 0.004f, z);
            Matrix.scaleM(partMat, 0, 0.30f, 0.002f, 0.30f);
            drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.22f, 1f, 1f);

            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
        }

        GLES20.glDisableVertexAttribArray(shader.posAttrib);
        GLES20.glDisableVertexAttribArray(shader.normAttrib);
        GLES20.glDisableVertexAttribArray(shader.texAttrib);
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
