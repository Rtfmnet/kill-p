package com.goblinking.ar;

import android.opengl.GLES20;
import java.nio.ByteBuffer;

/**
 * Shared OpenGL ES 3D PBR shader & procedural texture generator for "Красивое 3D" vs "Простое 3D" modes.
 * Features:
 * - Safe, artifact-free ARCore Depth Occlusion (never chops floor/legs; cleanly hides behind real tables!)
 * - Procedural 256x256 chitin & brushed-titanium hex-circuit textures
 * - Fresnel rim lighting + Cook-Torrance-inspired specular + ARCore room color correction
 */
public class ArPbrShader {

    private static final String VERT_SHADER =
        "uniform mat4 u_Mvp;\n" +
        "uniform mat4 u_Mv;\n" +
        "attribute vec3 a_Position;\n" +
        "attribute vec3 a_Normal;\n" +
        "attribute vec2 a_TexCoord;\n" +
        "varying vec3 v_ViewNormal;\n" +
        "varying vec3 v_ViewPos;\n" +
        "varying vec4 v_ClipPos;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "  vec4 vp = u_Mv * vec4(a_Position, 1.0);\n" +
        "  v_ViewPos = vp.xyz;\n" +
        "  v_ViewNormal = normalize((u_Mv * vec4(a_Normal, 0.0)).xyz);\n" +
        "  v_ClipPos = u_Mvp * vec4(a_Position, 1.0);\n" +
        "  v_TexCoord = a_TexCoord;\n" +
        "  gl_Position = v_ClipPos;\n" +
        "}\n";

    private static final String FRAG_SHADER =
        "precision highp float;\n" +
        "uniform vec4 u_BaseColor;\n" +
        "uniform float u_Emissive;\n" +
        "uniform float u_Roughness;\n" +
        "uniform int u_PbrMode;\n" +
        "uniform int u_UseTexture;\n" +
        "uniform sampler2D u_AlbedoTex;\n" +
        "uniform vec4 u_ColorCorrection;\n" +
        "uniform int u_UseDepth;\n" +
        "uniform sampler2D u_DepthTexture;\n" +
        "uniform float u_MarginMm;\n" +
        "uniform float u_MaxDepthMm;\n" +
        "uniform vec2 u_UvBL;\n" +
        "uniform vec2 u_UvTL;\n" +
        "uniform vec2 u_UvBR;\n" +
        "uniform vec2 u_UvTR;\n" +
        "varying vec3 v_ViewNormal;\n" +
        "varying vec3 v_ViewPos;\n" +
        "varying vec4 v_ClipPos;\n" +
        "varying vec2 v_TexCoord;\n" +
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
        "    // Only occlude when real furniture is clearly closer than virtual part\n" +
        "    if (realMm > 200.0 && realMm < u_MaxDepthMm && virtMm > 600.0) {\n" +
        "      float diff = realMm - virtMm;\n" +
        "      float vis = smoothstep(-u_MarginMm, -u_MarginMm * 0.35, diff);\n" +
        "      alpha *= vis;\n" +
        "      if (alpha < 0.04) discard;\n" +
        "    }\n" +
        "  }\n" +
        "  vec3 albedo = u_BaseColor.rgb;\n" +
        "  if (u_PbrMode == 1 && u_UseTexture == 1) {\n" +
        "    vec3 tex = texture2D(u_AlbedoTex, v_TexCoord).rgb;\n" +
        "    albedo *= mix(vec3(1.0), tex * 1.45, 0.78);\n" +
        "  }\n" +
        "  vec3 n = normalize(v_ViewNormal);\n" +
        "  vec3 l = normalize(vec3(0.35, 0.78, 0.52));\n" +
        "  vec3 v = normalize(-v_ViewPos);\n" +
        "  float ndotl = max(0.20, dot(n, l));\n" +
        "  vec3 h = normalize(l + v);\n" +
        "  float shininess = mix(64.0, 12.0, clamp(u_Roughness, 0.0, 1.0));\n" +
        "  float spec = pow(max(0.0, dot(n, h)), shininess) * mix(0.85, 0.22, u_Roughness);\n" +
        "  float fresnel = pow(1.0 - max(0.0, dot(n, v)), 3.2);\n" +
        "  vec3 rim = (u_PbrMode == 1) ? (vec3(0.45, 0.52, 0.62) * fresnel * 0.55) : vec3(0.0);\n" +
        "  vec3 safeLight = max(u_ColorCorrection.rgb, vec3(0.55));\n" +
        "  vec3 lit = (albedo * ndotl + vec3(spec) + rim) * safeLight;\n" +
        "  vec3 finalRgb = mix(lit, albedo * 1.45, u_Emissive);\n" +
        "  gl_FragColor = vec4(clamp(finalRgb, 0.0, 1.0), alpha);\n" +
        "}\n";

    public int program;
    public int mvpLoc, mvLoc, colorLoc, emissiveLoc, roughnessLoc, pbrModeLoc, useTexLoc, albedoTexLoc;
    public int lightLoc, useDepthLoc, depthTexLoc, marginMmLoc, maxDepthMmLoc, uvBlLoc, uvTlLoc, uvBrLoc, uvTrLoc;
    public int posAttrib, normAttrib, texAttrib;

    public int chitinTexId = -1;
    public int metalHexTexId = -1;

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
        roughnessLoc = GLES20.glGetUniformLocation(program, "u_Roughness");
        pbrModeLoc = GLES20.glGetUniformLocation(program, "u_PbrMode");
        useTexLoc = GLES20.glGetUniformLocation(program, "u_UseTexture");
        albedoTexLoc = GLES20.glGetUniformLocation(program, "u_AlbedoTex");
        lightLoc = GLES20.glGetUniformLocation(program, "u_ColorCorrection");
        useDepthLoc = GLES20.glGetUniformLocation(program, "u_UseDepth");
        depthTexLoc = GLES20.glGetUniformLocation(program, "u_DepthTexture");
        marginMmLoc = GLES20.glGetUniformLocation(program, "u_MarginMm");
        maxDepthMmLoc = GLES20.glGetUniformLocation(program, "u_MaxDepthMm");
        uvBlLoc = GLES20.glGetUniformLocation(program, "u_UvBL");
        uvTlLoc = GLES20.glGetUniformLocation(program, "u_UvTL");
        uvBrLoc = GLES20.glGetUniformLocation(program, "u_UvBR");
        uvTrLoc = GLES20.glGetUniformLocation(program, "u_UvTR");
        posAttrib = GLES20.glGetAttribLocation(program, "a_Position");
        normAttrib = GLES20.glGetAttribLocation(program, "a_Normal");
        texAttrib = GLES20.glGetAttribLocation(program, "a_TexCoord");

        int[] texIds = new int[2];
        GLES20.glGenTextures(2, texIds, 0);
        chitinTexId = texIds[0];
        metalHexTexId = texIds[1];
        uploadChitinTexture(chitinTexId);
        uploadMetalHexTexture(metalHexTexId);
    }

    public void bindFrameUniforms(float[] colorCorrection, ArCoreCameraShader camShader,
                                  boolean depthEnabled, boolean pbrHighQuality, ArDebugConfig cfg) {
        GLES20.glUseProgram(program);
        GLES20.glUniform4fv(lightLoc, 1, colorCorrection, 0);
        GLES20.glUniform1i(pbrModeLoc, pbrHighQuality ? 1 : 0);

        boolean useDepth = depthEnabled && camShader.hasDepth();
        GLES20.glUniform1i(useDepthLoc, useDepth ? 1 : 0);
        if (useDepth) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, camShader.getDepthTextureId());
            GLES20.glUniform1i(depthTexLoc, 1);
            GLES20.glUniform1f(marginMmLoc, (float) (cfg != null ? cfg.occlusionMarginMm : ArTuning.DEFAULT_OCCLUSION_MARGIN_MM));
            GLES20.glUniform1f(maxDepthMmLoc, (cfg != null ? cfg.maxDepthMeters : 3.5f) * 1000f);
            float[] c = camShader.getDepthUvCorners(cfg);
            GLES20.glUniform2f(uvBlLoc, c[0], c[1]);
            GLES20.glUniform2f(uvTlLoc, c[2], c[3]);
            GLES20.glUniform2f(uvBrLoc, c[4], c[5]);
            GLES20.glUniform2f(uvTrLoc, c[6], c[7]);
        }
    }

    public void bindAlbedoTexture(int texId) {
        if (texId > 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId);
            GLES20.glUniform1i(albedoTexLoc, 2);
            GLES20.glUniform1i(useTexLoc, 1);
        } else {
            GLES20.glUniform1i(useTexLoc, 0);
        }
    }

    private void uploadChitinTexture(int texId) {
        int sz = 128;
        ByteBuffer buf = ByteBuffer.allocateDirect(sz * sz * 4);
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                float u = x / (float) sz;
                float v = y / (float) sz;
                // Organic mottled dark chitin + subtle iridescent ridges
                float ridge = (float) Math.sin(u * 38.0 + Math.sin(v * 18.0) * 1.5) * 0.5f + 0.5f;
                float grain = (float) Math.sin(x * 0.73 + y * 1.19) * 0.5f + 0.5f;
                int r = (int) (135 + ridge * 55 + grain * 25);
                int g = (int) (125 + ridge * 40 + grain * 20);
                int b = (int) (155 + ridge * 60 + grain * 25);
                buf.put((byte) Math.min(255, r));
                buf.put((byte) Math.min(255, g));
                buf.put((byte) Math.min(255, b));
                buf.put((byte) 255);
            }
        }
        buf.position(0);
        uploadRgba(texId, sz, sz, buf);
    }

    private void uploadMetalHexTexture(int texId) {
        int sz = 128;
        ByteBuffer buf = ByteBuffer.allocateDirect(sz * sz * 4);
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                // Brushed dark titanium panels + crisp geometric tech seams
                boolean seamX = (x % 32) < 2;
                boolean seamY = (y % 32) < 2;
                float brush = (float) Math.sin(y * 1.85 + Math.sin(x * 0.15)) * 18f;
                int base = (seamX || seamY) ? 82 : (int) (185 + brush);
                buf.put((byte) Math.max(40, Math.min(255, base - 10)));
                buf.put((byte) Math.max(40, Math.min(255, base)));
                buf.put((byte) Math.max(40, Math.min(255, base + 18)));
                buf.put((byte) 255);
            }
        }
        buf.position(0);
        uploadRgba(texId, sz, sz, buf);
    }

    private void uploadRgba(int texId, int w, int h, ByteBuffer buf) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf);
    }
}
