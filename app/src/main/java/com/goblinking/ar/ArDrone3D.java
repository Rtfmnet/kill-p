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
 * Second full ARCore 3D + Depth-Occluded creature: "Кібер-Око 3D" (AR Sentinel 3D).
 * Hovers in real 6DoF room space (0.85m..1.5m above floor), sweeps a 3D laser beam,
 * ducks behind real furniture/tables with Depth Occlusion, and swoops toward the camera on alert!
 */
public class ArDrone3D implements ArEntity3D {

    private enum AiState {
        WAITING,
        PATROLLING,
        EVADING_BEHIND_COVER,
        SWOOP_ATTACK,
        DEFEATED
    }

    private static final String VERT_SHADER =
        "uniform mat4 u_Mvp;\n" +
        "uniform mat4 u_Mv;\n" +
        "attribute vec3 a_Position;\n" +
        "attribute vec3 a_Normal;\n" +
        "varying vec3 v_ViewNormal;\n" +
        "varying vec3 v_ViewPos;\n" +
        "varying vec4 v_ClipPos;\n" +
        "void main() {\n" +
        "  vec4 vp = u_Mv * vec4(a_Position, 1.0);\n" +
        "  v_ViewPos = vp.xyz;\n" +
        "  v_ViewNormal = normalize((u_Mv * vec4(a_Normal, 0.0)).xyz);\n" +
        "  v_ClipPos = u_Mvp * vec4(a_Position, 1.0);\n" +
        "  gl_Position = v_ClipPos;\n" +
        "}\n";

    private static final String FRAG_SHADER =
        "precision highp float;\n" +
        "uniform vec4 u_BaseColor;\n" +
        "uniform float u_Emissive;\n" +
        "uniform vec4 u_ColorCorrection;\n" +
        "uniform int u_UseDepth;\n" +
        "uniform sampler2D u_DepthTexture;\n" +
        "uniform vec2 u_UvBL;\n" +
        "uniform vec2 u_UvTL;\n" +
        "uniform vec2 u_UvBR;\n" +
        "uniform vec2 u_UvTR;\n" +
        "varying vec3 v_ViewNormal;\n" +
        "varying vec3 v_ViewPos;\n" +
        "varying vec4 v_ClipPos;\n" +
        "float sampleDepthMm(vec2 uv) {\n" +
        "  vec2 rg = texture2D(u_DepthTexture, clamp(uv, 0.0, 1.0)).rg;\n" +
        "  return (rg.r * 255.0) + (rg.g * 255.0 * 256.0);\n" +
        "}\n" +
        "void main() {\n" +
        "  float alpha = u_BaseColor.a;\n" +
        "  if (u_UseDepth == 1) {\n" +
        "    vec2 ndc = v_ClipPos.xy / max(0.0001, v_ClipPos.w);\n" +
        "    vec2 s = ndc * 0.5 + 0.5;\n" +
        "    vec2 bot = mix(u_UvBL, u_UvBR, s.x);\n" +
        "    vec2 top = mix(u_UvTL, u_UvTR, s.x);\n" +
        "    vec2 depthUv = mix(bot, top, s.y);\n" +
        "    float realMm = sampleDepthMm(depthUv);\n" +
        "    float virtMm = -v_ViewPos.z * 1000.0;\n" +
        "    if (realMm > 150.0 && realMm < 8000.0) {\n" +
        "      float diff = realMm - virtMm;\n" +
        "      float vis = smoothstep(-90.0, 45.0, diff);\n" +
        "      alpha *= vis;\n" +
        "      if (alpha < 0.03) discard;\n" +
        "    }\n" +
        "  }\n" +
        "  vec3 n = normalize(v_ViewNormal);\n" +
        "  vec3 l = normalize(vec3(0.4, 0.8, 0.45));\n" +
        "  vec3 v = normalize(-v_ViewPos);\n" +
        "  float diff = max(0.22, dot(n, l));\n" +
        "  vec3 h = normalize(l + v);\n" +
        "  float spec = pow(max(0.0, dot(n, h)), 42.0) * 0.65;\n" +
        "  vec3 lit = u_BaseColor.rgb * diff * u_ColorCorrection.rgb + vec3(spec) * u_ColorCorrection.rgb;\n" +
        "  vec3 finalRgb = mix(lit, u_BaseColor.rgb * 1.45, u_Emissive);\n" +
        "  gl_FragColor = vec4(clamp(finalRgb, 0.0, 1.0), alpha);\n" +
        "}\n";

    private float x = 0f, y = 0.2f, z = -1.7f;
    private float targetX = 0f, targetY = 0.2f, targetZ = -1.7f;
    private float yawRad = 0f;
    private float floorY = -1.0f;
    private boolean spawned = false;
    private boolean tableFound = false;
    private float tableX = 0f, tableY = -0.3f, tableZ = -1.5f;
    private float tableExtentX = 0.5f, tableExtentZ = 0.5f;

    private AiState aiState = AiState.WAITING;
    private int hp = 110;
    private int maxHp = 110;
    private int kills = 0;
    private float stateTimer = 0f;
    private float hurtFlash = 0f;
    private float lungePulse = 0f;
    private float time = 0f;

    private int program;
    private int mvpLoc, mvLoc, colorLoc, emissiveLoc, lightLoc, useDepthLoc, depthTexLoc;
    private int uvBlLoc, uvTlLoc, uvBrLoc, uvTrLoc;
    private int posAttrib, normAttrib;

    private FloatBuffer sphereVerts, sphereNorms;
    private ShortBuffer sphereIndices;
    private int sphereIndexCount;

    private FloatBuffer torusVerts, torusNorms;
    private ShortBuffer torusIndices;
    private int torusIndexCount;

    private final float[] modelMat = new float[16];
    private final float[] partMat = new float[16];
    private final float[] mvMat = new float[16];
    private final float[] mvpMat = new float[16];

    @Override
    public String getDisplayName() {
        return "Кібер-Око 3D";
    }

    @Override
    public boolean isSpawned() {
        return spawned;
    }

    @Override
    public boolean hasTable() {
        return tableFound;
    }

    @Override
    public int getHp() {
        return hp;
    }

    @Override
    public int getMaxHp() {
        return maxHp;
    }

    @Override
    public int getKills() {
        return kills;
    }

    @Override
    public float getLungeScare() {
        return lungePulse;
    }

    @Override
    public String getStatusText() {
        switch (aiState) {
            case WAITING:
                return "Сканую кімнату для Кібер-Ока…";
            case PATROLLING:
                return tableFound ? "Кібер-Око сканує кімнату! Стріляй!" : "Кібер-Око в повітрі! Стріляй!";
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
        int vs = ArCoreCameraShader.compileShader(GLES20.GL_VERTEX_SHADER, VERT_SHADER);
        int fs = ArCoreCameraShader.compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG_SHADER);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);

        mvpLoc = GLES20.glGetUniformLocation(program, "u_Mvp");
        mvLoc = GLES20.glGetUniformLocation(program, "u_Mv");
        colorLoc = GLES20.glGetUniformLocation(program, "u_BaseColor");
        emissiveLoc = GLES20.glGetUniformLocation(program, "u_Emissive");
        lightLoc = GLES20.glGetUniformLocation(program, "u_ColorCorrection");
        useDepthLoc = GLES20.glGetUniformLocation(program, "u_UseDepth");
        depthTexLoc = GLES20.glGetUniformLocation(program, "u_DepthTexture");
        uvBlLoc = GLES20.glGetUniformLocation(program, "u_UvBL");
        uvTlLoc = GLES20.glGetUniformLocation(program, "u_UvTL");
        uvBrLoc = GLES20.glGetUniformLocation(program, "u_UvBR");
        uvTrLoc = GLES20.glGetUniformLocation(program, "u_UvTR");
        posAttrib = GLES20.glGetAttribLocation(program, "a_Position");
        normAttrib = GLES20.glGetAttribLocation(program, "a_Normal");

        buildUnitSphere(10, 14);
        buildTorus(28, 8, 1.0f, 0.065f);
    }

    private void buildUnitSphere(int stacks, int slices) {
        List<Float> v = new ArrayList<>();
        List<Float> n = new ArrayList<>();
        List<Short> idx = new ArrayList<>();
        for (int i = 0; i <= stacks; i++) {
            float phi = (float) (Math.PI * i / stacks);
            float sinP = (float) Math.sin(phi), cosP = (float) Math.cos(phi);
            for (int j = 0; j <= slices; j++) {
                float th = (float) (2.0 * Math.PI * j / slices);
                float nx = sinP * (float) Math.cos(th);
                float ny = cosP;
                float nz = sinP * (float) Math.sin(th);
                v.add(nx); v.add(ny); v.add(nz);
                n.add(nx); n.add(ny); n.add(nz);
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
        sphereVerts = toFloatBuf(v);
        sphereNorms = toFloatBuf(n);
        sphereIndexCount = idx.size();
        sphereIndices = toShortBuf(idx);
    }

    private void buildTorus(int majorSegs, int minorSegs, float R, float r) {
        List<Float> v = new ArrayList<>();
        List<Float> n = new ArrayList<>();
        List<Short> idx = new ArrayList<>();
        for (int i = 0; i <= majorSegs; i++) {
            float u = (float) (2.0 * Math.PI * i / majorSegs);
            float cosU = (float) Math.cos(u), sinU = (float) Math.sin(u);
            for (int j = 0; j <= minorSegs; j++) {
                float w = (float) (2.0 * Math.PI * j / minorSegs);
                float cosW = (float) Math.cos(w), sinW = (float) Math.sin(w);
                float vx = (R + r * cosW) * cosU;
                float vy = r * sinW;
                float vz = (R + r * cosW) * sinU;
                v.add(vx); v.add(vy); v.add(vz);
                n.add(cosW * cosU); n.add(sinW); n.add(cosW * sinU);
            }
        }
        int row = minorSegs + 1;
        for (int i = 0; i < majorSegs; i++) {
            for (int j = 0; j < minorSegs; j++) {
                short a = (short) (i * row + j);
                short b = (short) ((i + 1) * row + j);
                short c = (short) ((i + 1) * row + j + 1);
                short d = (short) (i * row + j + 1);
                idx.add(a); idx.add(b); idx.add(d);
                idx.add(b); idx.add(c); idx.add(d);
            }
        }
        torusVerts = toFloatBuf(v);
        torusNorms = toFloatBuf(n);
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
        this.x = camX + fwdX * 1.85f;
        this.z = camZ + fwdZ * 1.85f;
        this.y = Math.max(detectedFloorY + 0.95f, camY - 0.08f);
        this.targetX = this.x;
        this.targetY = this.y;
        this.targetZ = this.z;
        this.hp = this.maxHp;
        this.aiState = AiState.PATROLLING;
        this.stateTimer = 2.6f;
    }

    @Override
    public void triggerHideBehindTable(float camX, float camZ) {
        if (!spawned || aiState == AiState.DEFEATED) return;
        if (tableFound) {
            float dx = tableX - camX;
            float dz = tableZ - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            float behind = Math.max(0.45f, Math.max(tableExtentX, tableExtentZ) * 0.75f + 0.30f);
            targetX = tableX + (dx / len) * behind;
            targetZ = tableZ + (dz / len) * behind;
            targetY = tableY + 0.14f; // Duck low behind the table!
            aiState = AiState.EVADING_BEHIND_COVER;
            stateTimer = 2.8f;
        } else {
            float dx = x - camX;
            float dz = z - camZ;
            float side = (Math.sin(time * 4.3f) >= 0) ? 1f : -1f;
            targetX = camX + dx * 0.8f - dz * 0.65f * side;
            targetZ = camZ + dz * 0.8f + dx * 0.65f * side;
            targetY = floorY + 1.25f;
            stateTimer = 2.2f;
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

        if (aiState == AiState.PATROLLING) {
            if (playerAimingAt && tableFound && stateTimer < 1.6f) {
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading || stateTimer <= 0f) && Math.hypot(x - camX, z - camZ) < 3.2f) {
                aiState = AiState.SWOOP_ATTACK;
                stateTimer = 1.0f;
                triggeredAlert = true;
            } else if (stateTimer <= 0f) {
                float ang = (float) Math.atan2(z - camZ, x - camX) + (Math.sin(time * 1.7f) > 0 ? 0.95f : -0.95f);
                float r = 1.5f + (float) (Math.abs(Math.cos(time)) * 0.85f);
                targetX = camX + (float) Math.cos(ang) * r;
                targetZ = camZ + (float) Math.sin(ang) * r;
                targetY = Math.max(floorY + 0.85f, camY + (float) Math.sin(time * 2.1f) * 0.25f);
                stateTimer = 2.5f;
            }
            moveToward(dt * 1.6f);
        } else if (aiState == AiState.EVADING_BEHIND_COVER) {
            moveToward(dt * 2.5f);
            if (stateTimer < 1.1f) {
                targetY = tableY + 0.42f; // Rise smoothly to peek over the table!
            }
            if (stateTimer <= 0f) {
                aiState = AiState.SWOOP_ATTACK;
                stateTimer = 1.0f;
                triggeredAlert = true;
            }
        } else if (aiState == AiState.SWOOP_ATTACK) {
            float fx = camX + fwdX * 0.40f;
            float fy = camY + fwdY * 0.40f;
            float fz = camZ + fwdZ * 0.40f;
            x += (fx - x) * Math.min(1f, dt * 6.5f);
            y += (fy - y) * Math.min(1f, dt * 6.5f);
            z += (fz - z) * Math.min(1f, dt * 6.5f);
            float d = (float) Math.sqrt((x - camX) * (x - camX) + (y - camY) * (y - camY) + (z - camZ) * (z - camZ));
            if (d < 0.58f) lungePulse = 1.0f;
            if (stateTimer <= 0f) {
                aiState = AiState.PATROLLING;
                targetX = camX + fwdX * 1.9f;
                targetZ = camZ + fwdZ * 1.9f;
                targetY = Math.max(floorY + 1.0f, camY);
                stateTimer = 2.6f;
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
        if (dist < 0.05f || dist > 6.5f) return false;
        float dot = (vx * fwdX + vy * fwdY + vz * fwdZ) / dist;
        return dot > 0.925f;
    }

    @Override
    public boolean takeDamage(int dmg, float camX, float camZ) {
        hurtFlash = 1.0f;
        hp = Math.max(0, hp - dmg);
        float dx = x - camX, dz = z - camZ;
        float len = (float) Math.hypot(dx, dz);
        if (len > 0.05f) {
            x += (dx / len) * 0.30f;
            z += (dz / len) * 0.30f;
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
    public void draw(float[] viewMat, float[] projMat, float[] colorCorrection, ArCoreCameraShader camShader) {
        if (!spawned) return;

        GLES20.glUseProgram(program);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        GLES20.glUniform4fv(lightLoc, 1, colorCorrection, 0);
        boolean useDepth = camShader.hasDepth();
        GLES20.glUniform1i(useDepthLoc, useDepth ? 1 : 0);
        if (useDepth) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, camShader.getDepthTextureId());
            GLES20.glUniform1i(depthTexLoc, 1);
            float[] c = camShader.depthUvCorners;
            GLES20.glUniform2f(uvBlLoc, c[0], c[1]);
            GLES20.glUniform2f(uvTlLoc, c[2], c[3]);
            GLES20.glUniform2f(uvBrLoc, c[4], c[5]);
            GLES20.glUniform2f(uvTrLoc, c[6], c[7]);
        }

        boolean alert = (aiState == AiState.SWOOP_ATTACK || hurtFlash > 0f);
        float ar = alert ? 1.0f : 0.05f;
        float ag = alert ? 0.16f : 0.90f;
        float ab = alert ? 0.22f : 1.0f;

        float hover = (float) Math.sin(time * 3.4f) * 0.04f;
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, x, y + hover, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);

        // 1. Draw metallic armored core + optical eye using sphere mesh
        bindMesh(sphereVerts, sphereNorms);

        // Soft floor shadow directly underneath hovering drone
        Matrix.setIdentityM(partMat, 0);
        Matrix.translateM(partMat, 0, x, floorY + 0.005f, z);
        Matrix.scaleM(partMat, 0, 0.22f, 0.004f, 0.22f);
        drawMesh(partMat, viewMat, projMat, sphereIndices, sphereIndexCount, 0f, 0f, 0f, 0.35f, 1f);

        // Core armored titanium sphere
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.scaleM(partMat, 0, 0.135f, 0.135f, 0.135f);
        drawMesh(partMat, viewMat, projMat, sphereIndices, sphereIndexCount,
            hurtFlash > 0f ? 0.85f : 0.20f, 0.24f, 0.30f, 1.0f, 0.0f);

        // Dark lens housing
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.115f);
        Matrix.scaleM(partMat, 0, 0.072f, 0.072f, 0.032f);
        drawMesh(partMat, viewMat, projMat, sphereIndices, sphereIndexCount, 0.04f, 0.05f, 0.08f, 1.0f, 0.0f);

        // Glowing optical iris locked onto player!
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.135f);
        Matrix.scaleM(partMat, 0, 0.048f, 0.048f, 0.020f);
        drawMesh(partMat, viewMat, projMat, sphereIndices, sphereIndexCount, ar, ag, ab, 1.0f, 1.0f);

        // Translucent volumetric 3D laser beam sweeping forward/down
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        float sweep = (float) Math.sin(time * 2.5f) * 18f;
        Matrix.rotateM(partMat, 0, sweep, 0f, 1f, 0f);
        Matrix.rotateM(partMat, 0, 22f, 1f, 0f, 0f);
        Matrix.translateM(partMat, 0, 0f, 0f, 0.65f);
        Matrix.scaleM(partMat, 0, 0.014f, 0.014f, 0.55f);
        drawMesh(partMat, viewMat, projMat, sphereIndices, sphereIndexCount, ar, ag, ab, 0.42f, 1.0f);

        // 2. Draw 2 counter-rotating 3D gimbal rings using torus mesh!
        bindMesh(torusVerts, torusNorms);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.rotateM(partMat, 0, time * 85f, 0f, 1f, 0f);
        Matrix.rotateM(partMat, 0, 38f, 1f, 0f, 0f);
        Matrix.scaleM(partMat, 0, 0.21f, 0.21f, 0.21f);
        drawMesh(partMat, viewMat, projMat, torusIndices, torusIndexCount, ar, ag, ab, 0.92f, 0.65f);

        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.rotateM(partMat, 0, -time * 55f, 1f, 0.3f, 0f);
        Matrix.rotateM(partMat, 0, 65f, 0f, 0f, 1f);
        Matrix.scaleM(partMat, 0, 0.27f, 0.27f, 0.27f);
        drawMesh(partMat, viewMat, projMat, torusIndices, torusIndexCount, 0.32f, 0.38f, 0.46f, 0.90f, 0.15f);

        GLES20.glDisableVertexAttribArray(posAttrib);
        GLES20.glDisableVertexAttribArray(normAttrib);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void bindMesh(FloatBuffer verts, FloatBuffer norms) {
        GLES20.glVertexAttribPointer(posAttrib, 3, GLES20.GL_FLOAT, false, 0, verts);
        GLES20.glVertexAttribPointer(normAttrib, 3, GLES20.GL_FLOAT, false, 0, norms);
        GLES20.glEnableVertexAttribArray(posAttrib);
        GLES20.glEnableVertexAttribArray(normAttrib);
    }

    private void drawMesh(float[] worldMat, float[] viewMat, float[] projMat,
                          ShortBuffer indices, int indexCount,
                          float r, float g, float b, float a, float emissive) {
        Matrix.multiplyMM(mvMat, 0, viewMat, 0, worldMat, 0);
        Matrix.multiplyMM(mvpMat, 0, projMat, 0, mvMat, 0);
        GLES20.glUniformMatrix4fv(mvLoc, 1, false, mvMat, 0);
        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvpMat, 0);
        GLES20.glUniform4f(colorLoc, r, g, b, a);
        GLES20.glUniform1f(emissiveLoc, emissive);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indices);
    }
}
