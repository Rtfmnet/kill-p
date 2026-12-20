package com.goblinking.ar;

import android.opengl.GLES20;
import android.opengl.Matrix;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * ARCore 3D Spider-Stalker ("Павук 3D"):
 * - Spawns at comfortable distance (2.9m) with consistent physical size (~36cm),
 *   naturally scaling larger as it approaches (0.65m..3.6m)
 * - Clean opaque-first / translucent-last rendering (zero self-clipping bugs!)
 * - Supports both "Простое 3D" and "Красивое 3D" (PBR chitin texture + Fresnel rim + 3-segment legs)
 */
public class ArMonster3D implements ArEntity3D {

    public enum AiState {
        WAITING_FOR_FLOOR,
        STALKING,
        HIDING_BEHIND_TABLE,
        FACE_LUNGE,
        DEFEATED
    }

    private static final float SPAWN_DIST = 2.95f;
    private static final float BODY_SCALE = 0.72f; // Natural ~36cm physical diameter

    private float x = 0f, y = -0.8f, z = -SPAWN_DIST;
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
        this.maxHp = Math.round(100 * diff.hpMult);
        if (hp > maxHp) hp = maxHp;
    }

    @Override
    public String getStatusText() {
        switch (aiState) {
            case WAITING_FOR_FLOOR:
                return "Наведіть камеру на підлогу та стіл…";
            case STALKING:
                return hasTable ? "Павук у кімнаті! Наведи — сховається за стіл" : "Павук на підлозі! Цілься!";
            case HIDING_BEHIND_TABLE:
                return "ХОВАЄТЬСЯ ЗА СТОЛОМ!";
            case FACE_LUNGE:
                return "СТРИБАЄ В ОБЛИЧЧЯ!";
            default:
                return "ЗБИТО! Новий павук наближається…";
        }
    }

    @Override
    public void setRoomPlanes(float detectedFloorY, boolean tableDetected,
                              float tx, float ty, float tz, float tex, float tez) {
        this.floorY = detectedFloorY;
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
        List<Float> verts = new ArrayList<>();
        List<Float> norms = new ArrayList<>();
        List<Float> uvs = new ArrayList<>();
        List<Short> idx = new ArrayList<>();

        for (int i = 0; i <= stacks; i++) {
            float v = (float) i / stacks;
            float phi = (float) (Math.PI * v);
            float sinP = (float) Math.sin(phi);
            float cosP = (float) Math.cos(phi);
            for (int j = 0; j <= slices; j++) {
                float u = (float) j / slices;
                float theta = (float) (2.0 * Math.PI * u);
                float nx = sinP * (float) Math.cos(theta);
                float ny = cosP;
                float nz = sinP * (float) Math.sin(theta);
                verts.add(nx); verts.add(ny); verts.add(nz);
                norms.add(nx); norms.add(ny); norms.add(nz);
                uvs.add(u * 2f); uvs.add(v * 2f);
            }
        }
        int row = slices + 1;
        for (int i = 0; i < stacks; i++) {
            for (int j = 0; j < slices; j++) {
                short a = (short) (i * row + j);
                short b = (short) ((i + 1) * row + j);
                short c = (short) ((i + 1) * row + j + 1);
                short d = (short) (i * row + j + 1);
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
        this.floorY = detectedFloorY;
        this.hasFloor = true;
        this.x = camX + fwdX * SPAWN_DIST;
        this.z = camZ + fwdZ * SPAWN_DIST;
        this.y = detectedFloorY + 0.11f;
        this.targetX = this.x;
        this.targetY = this.y;
        this.targetZ = this.z;
        this.maxHp = Math.round(100 * difficulty.hpMult);
        this.hp = this.maxHp;
        this.aiState = AiState.STALKING;
        this.stateTimer = 2.8f * difficulty.moveIntervalMult;
    }

    @Override
    public void triggerHideBehindTable(float camX, float camZ) {
        if (!hasFloor || aiState == AiState.DEFEATED) return;
        if (hasTable) {
            float dx = tableX - camX;
            float dz = tableZ - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            float behindDist = Math.max(0.45f, Math.max(tableExtentX, tableExtentZ) * 0.75f + 0.30f);
            targetX = tableX + (dx / len) * behindDist;
            targetZ = tableZ + (dz / len) * behindDist;
            targetY = floorY + 0.11f;
            aiState = AiState.HIDING_BEHIND_TABLE;
            stateTimer = 3.2f;
        } else {
            float dx = x - camX;
            float dz = z - camZ;
            float side = (Math.sin(time * 3.7f) >= 0) ? 1f : -1f;
            targetX = camX + dx * 0.95f - dz * 0.55f * side;
            targetZ = camZ + dz * 0.95f + dx * 0.55f * side;
            targetY = floorY + 0.11f;
            stateTimer = 2.2f * difficulty.moveIntervalMult;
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
        yawRad = (float) Math.atan2(camX - x, camZ - z);

        if (aiState == AiState.DEFEATED) {
            y -= dt * 0.45f;
            if (stateTimer <= 0f) {
                spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
            return false;
        }

        float spd = difficulty.speedMult;
        if (aiState == AiState.STALKING) {
            if (playerAimingAt && hasTable && stateTimer < 1.8f) {
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading || stateTimer <= 0f) && distTo(camX, camZ) < 2.2f) {
                aiState = AiState.FACE_LUNGE;
                stateTimer = 1.15f;
                triggeredScreech = true;
            } else if (stateTimer <= 0f) {
                // Full depth roaming from 1.1m (close & large) to 3.5m (far & small)
                float ang = (float) Math.atan2(z - camZ, x - camX) + (Math.sin(time * 1.9f) > 0 ? 0.85f : -0.85f);
                float r = 1.15f + (float) (Math.abs(Math.sin(time * 0.7f)) * 2.35f);
                targetX = camX + (float) Math.cos(ang) * r;
                targetZ = camZ + (float) Math.sin(ang) * r;
                targetY = floorY + 0.11f;
                stateTimer = 2.6f * difficulty.moveIntervalMult;
            }
            moveTowardTarget(dt * 1.25f * spd);
        } else if (aiState == AiState.HIDING_BEHIND_TABLE) {
            moveTowardTarget(dt * 2.1f * spd);
            if (stateTimer < 1.2f) {
                targetY = Math.min(tableY + 0.05f, floorY + 0.55f);
            }
            if (stateTimer <= 0f) {
                aiState = AiState.FACE_LUNGE;
                stateTimer = 1.15f;
                triggeredScreech = true;
            }
        } else if (aiState == AiState.FACE_LUNGE) {
            float faceX = camX + fwdX * 0.62f;
            float faceY = camY + fwdY * 0.62f - 0.05f;
            float faceZ = camZ + fwdZ * 0.62f;
            x += (faceX - x) * Math.min(1f, dt * 4.8f);
            y += (faceY - y) * Math.min(1f, dt * 4.8f);
            z += (faceZ - z) * Math.min(1f, dt * 4.8f);
            if (distTo3D(camX, camY, camZ) < 0.85f) {
                lungeHitPulse = 1.0f;
            }
            if (stateTimer <= 0f) {
                aiState = AiState.STALKING;
                targetX = camX + fwdX * SPAWN_DIST;
                targetZ = camZ + fwdZ * SPAWN_DIST;
                targetY = floorY + 0.11f;
                stateTimer = 2.8f * difficulty.moveIntervalMult;
            }
        }
        return triggeredScreech;
    }

    @Override
    public boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ) {
        if (!hasFloor || aiState == AiState.DEFEATED) return false;
        float vx = x - camX, vy = (y + 0.04f) - camY, vz = z - camZ;
        float dist = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (dist < 0.05f || dist > 7.5f) return false;
        float dot = (vx * fwdX + vy * fwdY + vz * fwdZ) / dist;
        float coneThreshold = (difficulty == GameState.Difficulty.EASY) ? 0.90f : 0.93f;
        return dot > coneThreshold;
    }

    @Override
    public boolean takeDamage(int dmg, float camX, float camZ) {
        hurtFlash = 1.0f;
        hp = Math.max(0, hp - dmg);
        float dx = x - camX, dz = z - camZ;
        float len = (float) Math.hypot(dx, dz);
        if (len > 0.05f) {
            x += (dx / len) * 0.35f;
            z += (dz / len) * 0.35f;
        }
        if (hp <= 0) {
            aiState = AiState.DEFEATED;
            stateTimer = 2.0f;
            kills++;
            return true;
        }
        triggerHideBehindTable(camX, camZ);
        return false;
    }

    private void moveTowardTarget(float speed) {
        float dx = targetX - x, dy = targetY - y, dz = targetZ - z;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d > 0.02f) {
            float step = Math.min(d, speed);
            x += (dx / d) * step;
            y += (dy / d) * step;
            z += (dz / d) * step;
        }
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

        // Disable depth occlusion during close face lunge so hands/noise never clip it!
        boolean useDepth = depthEnabled && aiState != AiState.FACE_LUNGE;
        shader.bindFrameUniforms(colorCorrection, camShader, useDepth, highQuality);

        GLES20.glVertexAttribPointer(shader.posAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereVerts);
        GLES20.glVertexAttribPointer(shader.normAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereNorms);
        GLES20.glVertexAttribPointer(shader.texAttrib, 2, GLES20.GL_FLOAT, false, 0, sphereUvs);
        GLES20.glEnableVertexAttribArray(shader.posAttrib);
        GLES20.glEnableVertexAttribArray(shader.normAttrib);
        GLES20.glEnableVertexAttribArray(shader.texAttrib);

        // PASS 1: OPAQUE BODY FIRST with depth writes ON (zero self-clipping!)
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        Matrix.setIdentityM(modelMat, 0);
        float bob = (float) Math.sin(time * 9f) * 0.010f;
        Matrix.translateM(modelMat, 0, x, y + bob, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);
        Matrix.scaleM(modelMat, 0, BODY_SCALE, BODY_SCALE, BODY_SCALE);

        float rBody = hurtFlash > 0f ? 0.62f : (highQuality ? 0.13f : 0.09f);
        float gBody = hurtFlash > 0f ? 0.12f : (highQuality ? 0.11f : 0.08f);
        float bBody = hurtFlash > 0f ? 0.12f : (highQuality ? 0.16f : 0.11f);
        float rough = highQuality ? 0.25f : 0.65f;

        shader.bindAlbedoTexture(highQuality ? shader.chitinTexId : -1);

        // 1. Abdomen + crimson hourglass
        drawLocalPart(shader, 0f, 0.06f, -0.14f, 0f, 0f, 0f, 0.115f, 0.098f, 0.14f,
            viewMat, projMat, rBody, gBody, bBody, 1f, 0f, rough);
        shader.bindAlbedoTexture(-1);
        drawLocalPart(shader, 0f, 0.152f, -0.14f, 0f, 0f, 0f, 0.032f, 0.015f, 0.058f,
            viewMat, projMat, 0.90f, 0.08f, 0.12f, 1f, 0.55f, 0.2f);

        // 2. Cephalothorax
        shader.bindAlbedoTexture(highQuality ? shader.chitinTexId : -1);
        drawLocalPart(shader, 0f, 0.03f, 0.04f, 0f, 0f, 0f, 0.088f, 0.075f, 0.098f,
            viewMat, projMat, rBody * 1.15f, gBody * 1.15f, bBody * 1.2f, 1f, 0f, rough);

        // 3. Glowing crimson eyes (4 in simple, 6 in highQuality!)
        shader.bindAlbedoTexture(-1);
        float eyeGlow = (aiState == AiState.FACE_LUNGE) ? 1.0f : 0.92f;
        drawLocalPart(shader, -0.035f, 0.055f, 0.124f, 0f, 0f, 0f, 0.019f, 0.019f, 0.016f,
            viewMat, projMat, 1.0f, 0.12f, 0.12f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, 0.035f, 0.055f, 0.124f, 0f, 0f, 0f, 0.019f, 0.019f, 0.016f,
            viewMat, projMat, 1.0f, 0.12f, 0.12f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, -0.064f, 0.048f, 0.106f, 0f, 0f, 0f, 0.012f, 0.012f, 0.012f,
            viewMat, projMat, 1.0f, 0.18f, 0.14f, 1f, eyeGlow, 0.1f);
        drawLocalPart(shader, 0.064f, 0.048f, 0.106f, 0f, 0f, 0f, 0.012f, 0.012f, 0.012f,
            viewMat, projMat, 1.0f, 0.18f, 0.14f, 1f, eyeGlow, 0.1f);
        if (highQuality) {
            drawLocalPart(shader, -0.018f, 0.082f, 0.118f, 0f, 0f, 0f, 0.009f, 0.009f, 0.009f,
                viewMat, projMat, 1.0f, 0.22f, 0.18f, 1f, eyeGlow, 0.1f);
            drawLocalPart(shader, 0.018f, 0.082f, 0.118f, 0f, 0f, 0f, 0.009f, 0.009f, 0.009f,
                viewMat, projMat, 1.0f, 0.22f, 0.18f, 1f, eyeGlow, 0.1f);
        }

        // 4. Snapping fangs
        float fangSpread = (aiState == AiState.FACE_LUNGE) ? 0.044f : 0.026f;
        drawLocalPart(shader, -fangSpread, -0.01f, 0.136f, 25f, 0f, 0f, 0.014f, 0.044f, 0.014f,
            viewMat, projMat, 0.94f, 0.90f, 0.84f, 1f, 0.15f, 0.2f);
        drawLocalPart(shader, fangSpread, -0.01f, 0.136f, 25f, 0f, 0f, 0.014f, 0.044f, 0.014f,
            viewMat, projMat, 0.94f, 0.90f, 0.84f, 1f, 0.15f, 0.2f);

        // 5. 8 Articulated 3D Legs (extra knee joint & chitin texture in highQuality!)
        shader.bindAlbedoTexture(highQuality ? shader.chitinTexId : -1);
        float[] zOffs = { 0.08f, 0.025f, -0.03f, -0.085f };
        float[] yawSpread = { 48f, 16f, -18f, -52f };
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                float phase = time * 11f + i * 1.6f + (side > 0 ? 0f : 3.14159f);
                float lift = (float) Math.sin(phase) * 14f;
                float swing = (float) Math.cos(phase) * 10f;

                drawLocalPart(shader,
                    side * 0.13f, 0.09f + lift * 0.0015f, zOffs[i] + swing * 0.002f,
                    0f, side * yawSpread[i] + swing, side * (-34f + lift * 0.6f),
                    0.105f, 0.019f, 0.019f,
                    viewMat, projMat, rBody, gBody, bBody, 1f, 0f, rough);

                if (highQuality) {
                    // Articulated knee knuckle sphere
                    drawLocalPart(shader,
                        side * 0.205f, 0.115f + lift * 0.0018f, zOffs[i] * 1.32f + swing * 0.0025f,
                        0f, 0f, 0f, 0.022f, 0.022f, 0.022f,
                        viewMat, projMat, rBody * 1.3f, gBody * 1.3f, bBody * 1.35f, 1f, 0f, 0.2f);
                }

                drawLocalPart(shader,
                    side * 0.245f, -0.01f + lift * 0.0012f, zOffs[i] * 1.65f + swing * 0.003f,
                    0f, side * yawSpread[i] + swing, side * (62f - lift * 0.4f),
                    0.125f, 0.014f, 0.014f,
                    viewMat, projMat, rBody * 0.9f, gBody * 0.9f, bBody * 0.9f, 1f, 0f, rough);
            }
        }

        // PASS 2: TRANSLUCENT CONTACT SHADOW LAST with glDepthMask(false) (never clips body!)
        if (aiState != AiState.FACE_LUNGE) {
            shader.bindAlbedoTexture(-1);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDepthMask(false);

            Matrix.setIdentityM(partMat, 0);
            Matrix.translateM(partMat, 0, x, floorY + 0.006f, z);
            Matrix.scaleM(partMat, 0, 0.20f, 0.003f, 0.20f);
            drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.50f, 1f, 1f);

            if (highQuality) {
                Matrix.setIdentityM(partMat, 0);
                Matrix.translateM(partMat, 0, x, floorY + 0.004f, z);
                Matrix.scaleM(partMat, 0, 0.30f, 0.002f, 0.30f);
                drawSpherePart(shader, partMat, viewMat, projMat, 0f, 0f, 0f, 0.22f, 1f, 1f);
            }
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
