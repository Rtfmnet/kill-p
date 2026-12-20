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
 * ARCore 3D Cyber Eye ("Кібер-Око 3D"):
 * - Spawns at 3.0m with natural ~32cm physical size, roaming 0.7m..3.6m
 * - Clean opaque-first / translucent-last rendering (zero laser/shadow self-clipping!)
 * - Supports "Простое 3D" vs "Красивое 3D" (brushed titanium hex texture, PBR Fresnel rim,
 *   3rd energy stabilizer ring, glowing plasma aura)
 */
public class ArDrone3D implements ArEntity3D {

    private enum AiState {
        WAITING,
        PATROLLING,
        EVADING_BEHIND_COVER,
        SWOOP_ATTACK,
        DEFEATED
    }

    private static final float SPAWN_DIST = 3.0f;
    private static final float BODY_SCALE = 0.72f;

    private float x = 0f, y = 0.2f, z = -SPAWN_DIST;
    private float targetX = 0f, targetY = 0.2f, targetZ = -SPAWN_DIST;
    private float yawRad = 0f;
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
        this.maxHp = Math.round(110 * diff.hpMult);
        if (hp > maxHp) hp = maxHp;
    }

    @Override
    public String getStatusText() {
        switch (aiState) {
            case WAITING:
                return "Сканую кімнату для Кібер-Ока…";
            case PATROLLING:
                return tableFound ? "Кібер-Око сканує кімнату! Стріляй!" : "Кібер-Око в повітрі! Цілься!";
            case EVADING_BEHIND_COVER:
                return "УХИЛЯЄТЬСЯ ЗА УКРИТТЯ!";
            case SWOOP_ATTACK:
                return "ТРИВОГА! ЙДЕ НА ТАРАН!";
            default:
                return "ЗНИЩЕНО! Новий дрон летить…";
        }
    }

    @Override
    public void setRoomPlanes(float detectedFloorY, boolean hasTable,
                              float tx, float ty, float tz, float tex, float tez) {
        this.floorY = detectedFloorY;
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
        this.floorY = detectedFloorY;
        this.spawned = true;
        this.x = camX + fwdX * SPAWN_DIST;
        this.z = camZ + fwdZ * SPAWN_DIST;
        this.y = Math.max(detectedFloorY + 0.95f, camY - 0.05f);
        this.targetX = this.x;
        this.targetY = this.y;
        this.targetZ = this.z;
        this.maxHp = Math.round(110 * difficulty.hpMult);
        this.hp = this.maxHp;
        this.aiState = AiState.PATROLLING;
        this.stateTimer = 2.8f * difficulty.moveIntervalMult;
    }

    @Override
    public void triggerHideBehindTable(float camX, float camZ) {
        if (!spawned || aiState == AiState.DEFEATED) return;
        if (tableFound) {
            float dx = tableX - camX, dz = tableZ - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            float behind = Math.max(0.50f, Math.max(tableExtentX, tableExtentZ) * 0.75f + 0.35f);
            targetX = tableX + (dx / len) * behind;
            targetZ = tableZ + (dz / len) * behind;
            targetY = tableY + 0.12f;
            aiState = AiState.EVADING_BEHIND_COVER;
            stateTimer = 2.8f;
        } else {
            float dx = x - camX, dz = z - camZ;
            float side = (Math.sin(time * 4.3f) >= 0) ? 1f : -1f;
            targetX = camX + dx * 0.9f - dz * 0.6f * side;
            targetZ = camZ + dz * 0.9f + dx * 0.6f * side;
            targetY = floorY + 1.25f;
            stateTimer = 2.2f * difficulty.moveIntervalMult;
        }
    }

    @Override
    public boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                          boolean playerAimingAt, boolean playerReloading) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungePulse > 0f) lungePulse = Math.max(0f, lungePulse - dt * 1.8f);
        if (!spawned) return false;

        boolean triggeredAlert = false;
        stateTimer -= dt;
        yawRad = (float) Math.atan2(camX - x, camZ - z);

        if (aiState == AiState.DEFEATED) {
            y -= dt * 0.85f;
            if (stateTimer <= 0f) {
                spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
            return false;
        }

        float spd = difficulty.speedMult;
        if (aiState == AiState.PATROLLING) {
            if (playerAimingAt && tableFound && stateTimer < 1.6f) {
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading || stateTimer <= 0f) && Math.hypot(x - camX, z - camZ) < 2.4f) {
                aiState = AiState.SWOOP_ATTACK;
                stateTimer = 1.1f;
                triggeredAlert = true;
            } else if (stateTimer <= 0f) {
                float ang = (float) Math.atan2(z - camZ, x - camX) + (Math.sin(time * 1.7f) > 0 ? 0.9f : -0.9f);
                float r = 1.25f + (float) (Math.abs(Math.cos(time * 0.7f)) * 2.35f);
                targetX = camX + (float) Math.cos(ang) * r;
                targetZ = camZ + (float) Math.sin(ang) * r;
                targetY = Math.max(floorY + 0.85f, camY + (float) Math.sin(time * 2.1f) * 0.28f);
                stateTimer = 2.6f * difficulty.moveIntervalMult;
            }
            moveToward(dt * 1.45f * spd);
        } else if (aiState == AiState.EVADING_BEHIND_COVER) {
            moveToward(dt * 2.2f * spd);
            if (stateTimer < 1.1f) {
                targetY = tableY + 0.42f;
            }
            if (stateTimer <= 0f) {
                aiState = AiState.SWOOP_ATTACK;
                stateTimer = 1.1f;
                triggeredAlert = true;
            }
        } else if (aiState == AiState.SWOOP_ATTACK) {
            float fx = camX + fwdX * 0.68f;
            float fy = camY + fwdY * 0.68f;
            float fz = camZ + fwdZ * 0.68f;
            x += (fx - x) * Math.min(1f, dt * 4.8f);
            y += (fy - y) * Math.min(1f, dt * 4.8f);
            z += (fz - z) * Math.min(1f, dt * 4.8f);
            float d = (float) Math.sqrt((x - camX) * (x - camX) + (y - camY) * (y - camY) + (z - camZ) * (z - camZ));
            if (d < 0.90f) lungePulse = 1.0f;
            if (stateTimer <= 0f) {
                aiState = AiState.PATROLLING;
                targetX = camX + fwdX * SPAWN_DIST;
                targetZ = camZ + fwdZ * SPAWN_DIST;
                targetY = Math.max(floorY + 1.0f, camY);
                stateTimer = 2.8f * difficulty.moveIntervalMult;
            }
        }
        return triggeredAlert;
    }

    private void moveToward(float speed) {
        float dx = targetX - x, dy = targetY - y, dz = targetZ - z;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d > 0.02f) {
            float s = Math.min(d, speed);
            x += (dx / d) * s;
            y += (dy / d) * s;
            z += (dz / d) * s;
        }
    }

    @Override
    public boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ) {
        if (!spawned || aiState == AiState.DEFEATED) return false;
        float vx = x - camX, vy = y - camY, vz = z - camZ;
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

    @Override
    public void draw(ArPbrShader shader, float[] viewMat, float[] projMat, float[] colorCorrection,
                     ArCoreCameraShader camShader, boolean depthEnabled, boolean highQuality) {
        if (!spawned) return;

        boolean useDepth = depthEnabled && aiState != AiState.SWOOP_ATTACK;
        shader.bindFrameUniforms(colorCorrection, camShader, useDepth, highQuality);

        boolean alert = (aiState == AiState.SWOOP_ATTACK || hurtFlash > 0f);
        float ar = alert ? 1.0f : 0.05f;
        float ag = alert ? 0.16f : 0.90f;
        float ab = alert ? 0.22f : 1.0f;

        float hover = (float) Math.sin(time * 3.4f) * 0.035f;
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, x, y + hover, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);
        Matrix.scaleM(modelMat, 0, BODY_SCALE, BODY_SCALE, BODY_SCALE);

        // PASS 1: ALL OPAQUE 3D PARTS FIRST with glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        bindMesh(shader, sphereVerts, sphereNorms, sphereUvs);
        shader.bindAlbedoTexture(highQuality ? shader.metalHexTexId : -1);

        // Core armored titanium sphere
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.scaleM(partMat, 0, 0.135f, 0.135f, 0.135f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            hurtFlash > 0f ? 0.85f : 0.24f, 0.28f, 0.35f, 1f, 0f, highQuality ? 0.22f : 0.65f);

        // Dark lens housing
        shader.bindAlbedoTexture(-1);
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.115f);
        Matrix.scaleM(partMat, 0, 0.072f, 0.072f, 0.032f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            0.04f, 0.05f, 0.08f, 1f, 0f, 0.15f);

        // Glowing optical iris
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.136f);
        Matrix.scaleM(partMat, 0, 0.048f, 0.048f, 0.020f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            ar, ag, ab, 1f, 1f, 0.1f);

        // Opaque 3D gimbal rings
        bindMesh(shader, torusVerts, torusNorms, torusUvs);
        shader.bindAlbedoTexture(highQuality ? shader.metalHexTexId : -1);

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

        if (highQuality) {
            // 3rd outer stabilizer ring in "Красивое 3D" mode!
            System.arraycopy(modelMat, 0, partMat, 0, 16);
            Matrix.rotateM(partMat, 0, time * 35f, 0f, 0f, 1f);
            Matrix.rotateM(partMat, 0, 75f, 1f, 0f, 0f);
            Matrix.scaleM(partMat, 0, 0.32f, 0.32f, 0.32f);
            drawMesh(shader, partMat, viewMat, projMat, torusIndices, torusIndexCount,
                ar * 0.7f, ag * 0.7f, ab * 0.7f, 1f, 0.35f, 0.2f);
        }

        // PASS 2: TRANSLUCENT SHADOW + LASER BEAM LAST with glDepthMask(false)
        shader.bindAlbedoTexture(-1);
        bindMesh(shader, sphereVerts, sphereNorms, sphereUvs);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);

        // Floor shadow
        Matrix.setIdentityM(partMat, 0);
        Matrix.translateM(partMat, 0, x, floorY + 0.005f, z);
        Matrix.scaleM(partMat, 0, 0.20f, 0.003f, 0.20f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            0f, 0f, 0f, 0.32f, 1f, 1f);

        // Sweeping volumetric 3D laser beam
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        float sweep = (float) Math.sin(time * 2.5f) * 18f;
        Matrix.rotateM(partMat, 0, sweep, 0f, 1f, 0f);
        Matrix.rotateM(partMat, 0, 22f, 1f, 0f, 0f);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.62f);
        Matrix.scaleM(partMat, 0, 0.015f, 0.015f, 0.52f);
        drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            ar, ag, ab, 0.38f, 1f, 0.1f);

        if (highQuality) {
            // Subtle glowing energy halo around eye
            System.arraycopy(modelMat, 0, partMat, 0, 16);
            Matrix.translateM(partMat, 0, 0f, 0f, 0.13f);
            Matrix.scaleM(partMat, 0, 0.095f, 0.095f, 0.095f);
            drawMesh(shader, partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
                ar, ag, ab, 0.22f, 1f, 0.1f);
        }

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
