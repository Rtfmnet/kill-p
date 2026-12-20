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
 * True 3D OpenGL ES articulated Horror Spider-Stalker with:
 * - Real-time ARCore Depth API Occlusion (physically hides behind real tables/couches!)
 * - Real ARCore Light Estimation color correction
 * - 8 articulated 3D stepping legs + glossy dark body + glowing red eyes + 3D contact shadow
 * - 6DoF World-Space AI: stalks on real floor, hides behind detected tables when aimed at,
 *   and physically lunges straight to the camera lens!
 */
public class ArMonster3D implements ArEntity3D {

    public enum AiState {
        WAITING_FOR_FLOOR,
        STALKING,
        HIDING_BEHIND_TABLE,
        FACE_LUNGE,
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
        "  vec3 l = normalize(vec3(0.35, 0.75, 0.55));\n" +
        "  vec3 v = normalize(-v_ViewPos);\n" +
        "  float diff = max(0.18, dot(n, l));\n" +
        "  vec3 h = normalize(l + v);\n" +
        "  float spec = pow(max(0.0, dot(n, h)), 28.0) * 0.45;\n" +
        "  vec3 lit = u_BaseColor.rgb * diff * u_ColorCorrection.rgb + vec3(spec) * u_ColorCorrection.rgb;\n" +
        "  vec3 finalRgb = mix(lit, u_BaseColor.rgb * 1.45, u_Emissive);\n" +
        "  gl_FragColor = vec4(clamp(finalRgb, 0.0, 1.0), alpha);\n" +
        "}\n";

    // 3D world position (meters, ARCore Y-up right-handed coords)
    public float x = 0f, y = -0.8f, z = -1.6f;
    public float targetX = 0f, targetY = -0.8f, targetZ = -1.6f;
    public float yawRad = 0f;
    public float floorY = -1.0f;
    public boolean hasFloor = false;
    public boolean hasTable = false;
    public float tableX = 0f, tableY = -0.3f, tableZ = -1.5f;
    public float tableExtentX = 0.5f, tableExtentZ = 0.5f;

    public AiState aiState = AiState.WAITING_FOR_FLOOR;
    public int hp = 100;
    public int maxHp = 100;
    public int kills = 0;
    public float stateTimer = 0f;
    public float hurtFlash = 0f;
    public float lungeHitPulse = 0f;
    public float time = 0f;

    // GL handles
    private int program;
    private int mvpLoc, mvLoc, colorLoc, emissiveLoc, lightLoc, useDepthLoc, depthTexLoc;
    private int uvBlLoc, uvTlLoc, uvBrLoc, uvTrLoc;
    private int posAttrib, normAttrib;

    // Procedural unit sphere mesh (reused with non-uniform scaling for body, legs, eyes, shadow!)
    private FloatBuffer sphereVerts;
    private FloatBuffer sphereNorms;
    private ShortBuffer sphereIndices;
    private int sphereIndexCount;

    private final float[] modelMat = new float[16];
    private final float[] partMat = new float[16];
    private final float[] mvMat = new float[16];
    private final float[] mvpMat = new float[16];

    @Override
    public String getDisplayName() {
        return "Павук 3D";
    }

    @Override
    public boolean isSpawned() {
        return hasFloor;
    }

    @Override
    public boolean hasTable() {
        return hasTable;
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
        return lungeHitPulse;
    }

    @Override
    public String getStatusText() {
        switch (aiState) {
            case WAITING_FOR_FLOOR:
                return "Наведіть на підлогу та стіл…";
            case STALKING:
                return hasTable ? "Павук у кімнаті! Наведи — сховається за стіл" : "Павук на підлозі! Стріляй!";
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

        buildUnitSphere(12, 16);
    }

    private void buildUnitSphere(int stacks, int slices) {
        List<Float> verts = new ArrayList<>();
        List<Float> norms = new ArrayList<>();
        List<Short> idx = new ArrayList<>();

        for (int i = 0; i <= stacks; i++) {
            float phi = (float) (Math.PI * i / stacks);
            float sinP = (float) Math.sin(phi);
            float cosP = (float) Math.cos(phi);
            for (int j = 0; j <= slices; j++) {
                float theta = (float) (2.0 * Math.PI * j / slices);
                float nx = sinP * (float) Math.cos(theta);
                float ny = cosP;
                float nz = sinP * (float) Math.sin(theta);
                verts.add(nx);
                verts.add(ny);
                verts.add(nz);
                norms.add(nx);
                norms.add(ny);
                norms.add(nz);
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

        sphereVerts = ByteBuffer.allocateDirect(verts.size() * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (float v : verts) sphereVerts.put(v);
        sphereVerts.position(0);

        sphereNorms = ByteBuffer.allocateDirect(norms.size() * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (float n : norms) sphereNorms.put(n);
        sphereNorms.position(0);

        sphereIndexCount = idx.size();
        sphereIndices = ByteBuffer.allocateDirect(sphereIndexCount * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (short s : idx) sphereIndices.put(s);
        sphereIndices.position(0);
    }

    public void spawnInFrontOfCamera(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY) {
        this.floorY = detectedFloorY;
        this.hasFloor = true;
        this.x = camX + fwdX * 1.75f;
        this.z = camZ + fwdZ * 1.75f;
        this.y = detectedFloorY + 0.14f;
        this.targetX = this.x;
        this.targetY = this.y;
        this.targetZ = this.z;
        this.hp = this.maxHp;
        this.aiState = AiState.STALKING;
        this.stateTimer = 2.5f;
    }

    public void triggerHideBehindTable(float camX, float camZ) {
        if (!hasFloor || aiState == AiState.DEFEATED) return;
        if (hasTable) {
            // Compute far side of the detected real table relative to player's 3D camera!
            float dx = tableX - camX;
            float dz = tableZ - camZ;
            float len = (float) Math.hypot(dx, dz);
            if (len < 0.05f) { dx = 0f; dz = -1f; len = 1f; }
            float nx = dx / len;
            float nz = dz / len;
            float behindDist = Math.max(0.38f, Math.max(tableExtentX, tableExtentZ) * 0.75f + 0.25f);
            targetX = tableX + nx * behindDist;
            targetZ = tableZ + nz * behindDist;
            targetY = floorY + 0.14f;
            aiState = AiState.HIDING_BEHIND_TABLE;
            stateTimer = 3.2f;
        } else {
            // Strafe laterally around the room if no table detected yet
            float dx = x - camX;
            float dz = z - camZ;
            float side = (Math.sin(time * 3.7f) >= 0) ? 1f : -1f;
            targetX = camX + dx * 0.85f - dz * 0.55f * side;
            targetZ = camZ + dz * 0.85f + dx * 0.55f * side;
            targetY = floorY + 0.14f;
            stateTimer = 2.0f;
        }
    }

    public boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                          boolean playerAimingAtMonster, boolean playerReloading) {
        time += dt;
        if (hurtFlash > 0f) hurtFlash = Math.max(0f, hurtFlash - dt * 4f);
        if (lungeHitPulse > 0f) lungeHitPulse = Math.max(0f, lungeHitPulse - dt * 1.8f);
        if (!hasFloor) return false;

        boolean triggeredScreech = false;
        stateTimer -= dt;

        // Always rotate toward the player's real 3D camera position
        yawRad = (float) Math.atan2(camX - x, camZ - z);

        if (aiState == AiState.DEFEATED) {
            y -= dt * 0.45f;
            if (stateTimer <= 0f) {
                spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
            return false;
        }

        if (aiState == AiState.STALKING) {
            if (playerAimingAtMonster && hasTable && stateTimer < 1.8f) {
                // Player pointed the double-barrel shotgun right at it -> dash behind real table!
                triggerHideBehindTable(camX, camZ);
            } else if ((playerReloading || stateTimer <= 0f) && distTo(camX, camZ) < 2.9f) {
                // Ambush! Leap straight at the player's face!
                aiState = AiState.FACE_LUNGE;
                stateTimer = 1.05f;
                triggeredScreech = true;
            } else if (stateTimer <= 0f) {
                // Circle closer around the room
                float ang = (float) Math.atan2(z - camZ, x - camX) + (Math.sin(time * 2.1f) > 0 ? 0.85f : -0.85f);
                float r = 1.35f + (float) (Math.abs(Math.sin(time)) * 0.9f);
                targetX = camX + (float) Math.cos(ang) * r;
                targetZ = camZ + (float) Math.sin(ang) * r;
                targetY = floorY + 0.14f;
                stateTimer = 2.6f;
            }
            moveTowardTarget(dt * 1.35f);
        } else if (aiState == AiState.HIDING_BEHIND_TABLE) {
            // Sprint fast to hide behind the real table, then peek up!
            moveTowardTarget(dt * 2.4f);
            if (stateTimer < 1.2f) {
                // Peek eyes slightly above the table surface!
                targetY = Math.min(tableY + 0.06f, floorY + 0.55f);
            }
            if (stateTimer <= 0f) {
                aiState = AiState.FACE_LUNGE;
                stateTimer = 1.05f;
                triggeredScreech = true;
            }
        } else if (aiState == AiState.FACE_LUNGE) {
            // Physically leap right to 0.34m in front of the player's camera lens!
            float faceX = camX + fwdX * 0.34f;
            float faceY = camY + fwdY * 0.34f - 0.04f;
            float faceZ = camZ + fwdZ * 0.34f;
            x += (faceX - x) * Math.min(1f, dt * 6.8f);
            y += (faceY - y) * Math.min(1f, dt * 6.8f);
            z += (faceZ - z) * Math.min(1f, dt * 6.8f);
            if (distTo3D(camX, camY, camZ) < 0.52f) {
                lungeHitPulse = 1.0f;
            }
            if (stateTimer <= 0f) {
                // Retreat back to floor after scare
                aiState = AiState.STALKING;
                targetX = camX + fwdX * 1.85f;
                targetZ = camZ + fwdZ * 1.85f;
                targetY = floorY + 0.14f;
                stateTimer = 2.8f;
            }
        }
        return triggeredScreech;
    }

    public boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ) {
        if (!hasFloor || aiState == AiState.DEFEATED) return false;
        float vx = x - camX;
        float vy = (y + 0.05f) - camY;
        float vz = z - camZ;
        float dist = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (dist < 0.05f || dist > 6.0f) return false;
        float dot = (vx * fwdX + vy * fwdY + vz * fwdZ) / dist;
        // Wide double-barrel shotgun spread cone (~20 deg)
        return dot > 0.925f;
    }

    public boolean isPlayerAimingAt(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ) {
        return checkShotgunHit(camX, camY, camZ, fwdX, fwdY, fwdZ);
    }

    public boolean takeDamage(int dmg, float camX, float camZ) {
        hurtFlash = 1.0f;
        hp = Math.max(0, hp - dmg);
        // Knockback away from shotgun blast!
        float dx = x - camX;
        float dz = z - camZ;
        float len = (float) Math.hypot(dx, dz);
        if (len > 0.05f) {
            x += (dx / len) * 0.28f;
            z += (dz / len) * 0.28f;
        }
        if (hp <= 0) {
            aiState = AiState.DEFEATED;
            stateTimer = 2.0f;
            kills++;
            return true;
        } else {
            // Immediately scatter behind real table when blasted!
            triggerHideBehindTable(camX, camZ);
            return false;
        }
    }

    private void moveTowardTarget(float speed) {
        float dx = targetX - x;
        float dy = targetY - y;
        float dz = targetZ - z;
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

    public void draw(float[] viewMat, float[] projMat, float[] colorCorrection,
                     ArCoreCameraShader camShader) {
        if (!hasFloor) return;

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

        GLES20.glVertexAttribPointer(posAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereVerts);
        GLES20.glVertexAttribPointer(normAttrib, 3, GLES20.GL_FLOAT, false, 0, sphereNorms);
        GLES20.glEnableVertexAttribArray(posAttrib);
        GLES20.glEnableVertexAttribArray(normAttrib);

        // Grounded 3D Contact Shadow on real floor plane!
        if (aiState != AiState.FACE_LUNGE) {
            Matrix.setIdentityM(partMat, 0);
            Matrix.translateM(partMat, 0, x, floorY + 0.005f, z);
            Matrix.scaleM(partMat, 0, 0.24f, 0.004f, 0.24f);
            drawSpherePart(partMat, viewMat, projMat, 0.0f, 0.0f, 0.0f, 0.55f, 1.0f);
        }

        // Monster root transform in 3D world space
        Matrix.setIdentityM(modelMat, 0);
        float bob = (float) Math.sin(time * 9f) * 0.014f;
        Matrix.translateM(modelMat, 0, x, y + bob, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(yawRad), 0f, 1f, 0f);

        float rBody = hurtFlash > 0f ? 0.55f : 0.07f;
        float gBody = hurtFlash > 0f ? 0.12f : 0.06f;
        float bBody = hurtFlash > 0f ? 0.12f : 0.09f;

        // 1. Glossy dark abdomen (rear)
        drawLocalPart(0f, 0.06f, -0.14f, 0f, 0f, 0f, 0.11f, 0.095f, 0.135f,
            viewMat, projMat, rBody, gBody, bBody, 1f, 0f);
        // Crimson hourglass dorsal mark
        drawLocalPart(0f, 0.148f, -0.14f, 0f, 0f, 0f, 0.032f, 0.015f, 0.055f,
            viewMat, projMat, 0.85f, 0.08f, 0.12f, 1f, 0.5f);

        // 2. Cephalothorax (front chest/head)
        drawLocalPart(0f, 0.03f, 0.04f, 0f, 0f, 0f, 0.085f, 0.072f, 0.095f,
            viewMat, projMat, rBody * 1.15f, gBody * 1.15f, bBody * 1.2f, 1f, 0f);

        // 3. Piercing glowing red 3D eyes (emissive!)
        float eyeGlow = (aiState == AiState.FACE_LUNGE) ? 1.0f : 0.9f;
        drawLocalPart(-0.035f, 0.055f, 0.122f, 0f, 0f, 0f, 0.018f, 0.018f, 0.016f,
            viewMat, projMat, 1.0f, 0.12f, 0.12f, 1f, eyeGlow);
        drawLocalPart(0.035f, 0.055f, 0.122f, 0f, 0f, 0f, 0.018f, 0.018f, 0.016f,
            viewMat, projMat, 1.0f, 0.12f, 0.12f, 1f, eyeGlow);
        drawLocalPart(-0.062f, 0.048f, 0.106f, 0f, 0f, 0f, 0.011f, 0.011f, 0.011f,
            viewMat, projMat, 1.0f, 0.18f, 0.14f, 1f, eyeGlow);
        drawLocalPart(0.062f, 0.048f, 0.106f, 0f, 0f, 0f, 0.011f, 0.011f, 0.011f,
            viewMat, projMat, 1.0f, 0.18f, 0.14f, 1f, eyeGlow);

        // 4. Snapping fangs
        float fangSpread = (aiState == AiState.FACE_LUNGE) ? 0.042f : 0.025f;
        drawLocalPart(-fangSpread, -0.01f, 0.135f, 25f, 0f, 0f, 0.014f, 0.042f, 0.014f,
            viewMat, projMat, 0.92f, 0.88f, 0.82f, 1f, 0.15f);
        drawLocalPart(fangSpread, -0.01f, 0.135f, 25f, 0f, 0f, 0.014f, 0.042f, 0.014f,
            viewMat, projMat, 0.92f, 0.88f, 0.82f, 1f, 0.15f);

        // 5. 8 Articulated 3D Spider Legs with alternating gait!
        float[] zOffs = { 0.08f, 0.025f, -0.03f, -0.085f };
        float[] yawSpread = { 48f, 16f, -18f, -52f };
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                float phase = time * 11f + i * 1.6f + (side > 0 ? 0f : 3.14159f);
                float lift = (float) Math.sin(phase) * 14f;
                float swing = (float) Math.cos(phase) * 10f;

                // Upper leg (femur angled up & outward)
                drawLocalPart(
                    side * 0.13f, 0.09f + lift * 0.0015f, zOffs[i] + swing * 0.002f,
                    0f, side * yawSpread[i] + swing, side * (-34f + lift * 0.6f),
                    0.105f, 0.018f, 0.018f,
                    viewMat, projMat, rBody, gBody, bBody, 1f, 0f);

                // Lower leg (tibia angled sharply down to floor)
                drawLocalPart(
                    side * 0.24f, -0.01f + lift * 0.0012f, zOffs[i] * 1.65f + swing * 0.003f,
                    0f, side * yawSpread[i] + swing, side * (62f - lift * 0.4f),
                    0.125f, 0.013f, 0.013f,
                    viewMat, projMat, rBody * 0.9f, gBody * 0.9f, bBody * 0.9f, 1f, 0f);
            }
        }

        GLES20.glDisableVertexAttribArray(posAttrib);
        GLES20.glDisableVertexAttribArray(normAttrib);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void drawLocalPart(float lx, float ly, float lz, float rx, float ry, float rz,
                               float sx, float sy, float sz,
                               float[] viewMat, float[] projMat,
                               float r, float g, float b, float a, float emissive) {
        System.arraycopy(modelMat, 0, partMat, 0, 16);
        Matrix.translateM(partMat, 0, lx, ly, lz);
        if (ry != 0f) Matrix.rotateM(partMat, 0, ry, 0f, 1f, 0f);
        if (rx != 0f) Matrix.rotateM(partMat, 0, rx, 1f, 0f, 0f);
        if (rz != 0f) Matrix.rotateM(partMat, 0, rz, 0f, 0f, 1f);
        Matrix.scaleM(partMat, 0, sx, sy, sz);
        drawSpherePart(partMat, viewMat, projMat, r, g, b, a, emissive);
    }

    private void drawSpherePart(float[] worldMat, float[] viewMat, float[] projMat,
                                float r, float g, float b, float a, float emissive) {
        Matrix.multiplyMM(mvMat, 0, viewMat, 0, worldMat, 0);
        Matrix.multiplyMM(mvpMat, 0, projMat, 0, mvMat, 0);
        GLES20.glUniformMatrix4fv(mvLoc, 1, false, mvMat, 0);
        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvpMat, 0);
        GLES20.glUniform4f(colorLoc, r, g, b, a);
        GLES20.glUniform1f(emissiveLoc, emissive);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, sphereIndexCount, GLES20.GL_UNSIGNED_SHORT, sphereIndices);
    }
}
