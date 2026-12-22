package android.opengl;

import java.nio.Buffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Headless GLES20 stub that records every glDrawElements call with full shader/blend state
 * for offline replay in tools/sim/render.py.
 */
public class GLES20 {

    public static final int GL_FLOAT = 0x1406;
    public static final int GL_UNSIGNED_SHORT = 0x1403;
    public static final int GL_UNSIGNED_BYTE = 0x1401;
    public static final int GL_TRIANGLES = 0x0004;
    public static final int GL_BLEND = 0x0BE2;
    public static final int GL_DEPTH_TEST = 0x0B71;
    public static final int GL_SRC_ALPHA = 0x0302;
    public static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;
    public static final int GL_TEXTURE0 = 0x84C0;
    public static final int GL_TEXTURE1 = 0x84C1;
    public static final int GL_TEXTURE2 = 0x84C2;
    public static final int GL_TEXTURE_2D = 0x0DE1;
    public static final int GL_VERTEX_SHADER = 0x8B31;
    public static final int GL_FRAGMENT_SHADER = 0x8B30;
    public static final int GL_REPEAT = 0x2901;
    public static final int GL_LINEAR = 0x2601;
    public static final int GL_RGBA = 0x1908;

    // Fixed uniform location IDs shared with stub ArPbrShader
    public static final int LOC_MVP = 1;
    public static final int LOC_MV = 2;
    public static final int LOC_COLOR = 3;
    public static final int LOC_EMISSIVE = 4;
    public static final int LOC_ROUGHNESS = 5;
    public static final int LOC_PBR_MODE = 6;
    public static final int LOC_USE_TEX = 7;
    public static final int LOC_ALBEDO_TEX = 8;
    public static final int LOC_LIGHT = 9;
    public static final int LOC_USE_DEPTH = 10;
    public static final int LOC_DEPTH_TEX = 11;
    public static final int LOC_MARGIN_MM = 12;
    public static final int LOC_MAX_DEPTH_MM = 13;
    public static final int LOC_UV_BL = 14;
    public static final int LOC_UV_TL = 15;
    public static final int LOC_UV_BR = 16;
    public static final int LOC_UV_TR = 17;

    // Index counts of procedural meshes in ArMonster3D / ArDrone3D
    private static final int TORUS_INDEX_COUNT = 30 * 10 * 6; // 1800

    public static final class DrawCall {
        public final String mesh;
        public final float[] mv = new float[16];
        public final float[] mvp = new float[16];
        public final float[] color = new float[4];
        public float emissive;
        public float roughness;
        public int useTex;
        public int texId;
        public float marginMm;
        public int blend;
        public int depthMask;

        DrawCall(String mesh) {
            this.mesh = mesh;
        }
    }

    private static final List<DrawCall> frameCalls = new ArrayList<>();
    private static boolean recording = true;

    private static final float[] stateMv = new float[16];
    private static final float[] stateMvp = new float[16];
    private static final float[] stateColor = new float[4];
    private static float stateEmissive = 0f;
    private static float stateRoughness = 0.2f;
    private static int stateUseTex = 0;
    private static int stateAlbedoUnit = 2;
    private static float stateMarginMm = 350f;
    private static int stateBlend = 0;
    private static int stateDepthMask = 1;
    private static int activeTexUnit = 0;
    private static final int[] boundTex2D = new int[8];

    public static void setRecording(boolean enabled) {
        recording = enabled;
    }

    public static void beginFrame(float defaultMarginMm) {
        frameCalls.clear();
        stateMarginMm = defaultMarginMm;
        stateUseTex = 0;
        stateBlend = 0;
        stateDepthMask = 1;
        stateEmissive = 0f;
        stateRoughness = 0.2f;
        stateColor[0] = 1f; stateColor[1] = 1f; stateColor[2] = 1f; stateColor[3] = 1f;
    }

    public static List<DrawCall> getFrameCalls() {
        return frameCalls;
    }

    public static void glUseProgram(int program) {}

    public static void glActiveTexture(int texture) {
        int unit = texture - GL_TEXTURE0;
        if (unit >= 0 && unit < boundTex2D.length) {
            activeTexUnit = unit;
        }
    }

    public static void glBindTexture(int target, int texture) {
        if (target == GL_TEXTURE_2D && activeTexUnit >= 0 && activeTexUnit < boundTex2D.length) {
            boundTex2D[activeTexUnit] = texture;
        }
    }

    public static void glEnable(int cap) {
        if (cap == GL_BLEND) stateBlend = 1;
    }

    public static void glDisable(int cap) {
        if (cap == GL_BLEND) stateBlend = 0;
    }

    public static void glDepthMask(boolean flag) {
        stateDepthMask = flag ? 1 : 0;
    }

    public static void glBlendFunc(int sfactor, int dfactor) {}

    public static void glVertexAttribPointer(int indx, int size, int type, boolean normalized, int stride, Buffer ptr) {}

    public static void glEnableVertexAttribArray(int index) {}

    public static void glDisableVertexAttribArray(int index) {}

    public static void glUniformMatrix4fv(int location, int count, boolean transpose, float[] value, int offset) {
        if (location == LOC_MV) {
            System.arraycopy(value, offset, stateMv, 0, 16);
        } else if (location == LOC_MVP) {
            System.arraycopy(value, offset, stateMvp, 0, 16);
        }
    }

    public static void glUniform4f(int location, float x, float y, float z, float w) {
        if (location == LOC_COLOR) {
            stateColor[0] = x;
            stateColor[1] = y;
            stateColor[2] = z;
            stateColor[3] = w;
        }
    }

    public static void glUniform4fv(int location, int count, float[] v, int offset) {
        if (location == LOC_COLOR) {
            System.arraycopy(v, offset, stateColor, 0, 4);
        }
    }

    public static void glUniform2f(int location, float x, float y) {}

    public static void glUniform1f(int location, float x) {
        if (location == LOC_EMISSIVE) {
            stateEmissive = x;
        } else if (location == LOC_ROUGHNESS) {
            stateRoughness = x;
        } else if (location == LOC_MARGIN_MM) {
            stateMarginMm = x;
        }
    }

    public static void glUniform1i(int location, int x) {
        if (location == LOC_USE_TEX) {
            stateUseTex = x;
        } else if (location == LOC_ALBEDO_TEX) {
            stateAlbedoUnit = x;
        }
    }

    public static void glDrawElements(int mode, int count, int type, Buffer indices) {
        if (!recording) return;
        String mesh = (count == TORUS_INDEX_COUNT) ? "torus" : "sphere";
        DrawCall dc = new DrawCall(mesh);
        System.arraycopy(stateMv, 0, dc.mv, 0, 16);
        System.arraycopy(stateMvp, 0, dc.mvp, 0, 16);
        System.arraycopy(stateColor, 0, dc.color, 0, 4);
        dc.emissive = stateEmissive;
        dc.roughness = stateRoughness;
        dc.useTex = stateUseTex;
        dc.texId = (stateUseTex == 1 && stateAlbedoUnit >= 0 && stateAlbedoUnit < boundTex2D.length)
            ? boundTex2D[stateAlbedoUnit] : 0;
        dc.marginMm = stateMarginMm;
        dc.blend = stateBlend;
        dc.depthMask = stateDepthMask;
        frameCalls.add(dc);
    }
}
