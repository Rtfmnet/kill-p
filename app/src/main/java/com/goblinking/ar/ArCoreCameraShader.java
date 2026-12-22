package com.goblinking.ar;

import android.media.Image;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLES30;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Renders the live ARCore camera background (GL_TEXTURE_EXTERNAL_OES)
 * and uploads the 16-bit ARCore Depth Image to an OpenGL texture for real-time furniture occlusion.
 */
public class ArCoreCameraShader implements DepthSampler {

    private static final String VERT_SHADER =
        "attribute vec4 a_Position;\n" +
        "attribute vec2 a_TexCoord;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "  gl_Position = a_Position;\n" +
        "  v_TexCoord = a_TexCoord;\n" +
        "}\n";

    private static final String FRAG_SHADER =
        "#extension GL_OES_EGL_image_external : require\n" +
        "precision mediump float;\n" +
        "varying vec2 v_TexCoord;\n" +
        "uniform samplerExternalOES sTexture;\n" +
        "void main() {\n" +
        "  gl_FragColor = texture2D(sTexture, v_TexCoord);\n" +
        "}\n";

    private static final String DEPTH_DEBUG_FRAG_SHADER =
        "precision highp float;\n" +
        "varying vec2 v_TexCoord;\n" +
        "uniform sampler2D sDepthTexture;\n" +
        "uniform float u_MaxDepthMm;\n" +
        "void main() {\n" +
        "  vec2 rg = texture2D(sDepthTexture, clamp(v_TexCoord, 0.0, 1.0)).rg;\n" +
        "  float mm = (rg.r * 255.0) + (rg.g * 255.0 * 256.0);\n" +
        "  if (mm <= 10.0) {\n" +
        "    gl_FragColor = vec4(0.85, 0.15, 0.18, 0.35);\n" +
        "  } else {\n" +
        "    float norm = clamp(1.0 - (mm / max(1000.0, u_MaxDepthMm)), 0.0, 1.0);\n" +
        "    vec3 col = mix(vec3(0.05, 0.10, 0.22), vec3(0.55, 0.98, 0.98), norm);\n" +
        "    gl_FragColor = vec4(col, 0.55);\n" +
        "  }\n" +
        "}\n";

    private static final float[] QUAD_COORDS = {
        -1.0f, -1.0f,
        -1.0f, +1.0f,
        +1.0f, -1.0f,
        +1.0f, +1.0f
    };

    private int cameraTextureId = -1;
    private int depthTextureId = -1;
    private int depthWidth = 0;
    private int depthHeight = 0;
    private boolean hasDepthData = false;
    private boolean uvInitialized = false;

    private int program;
    private int posAttrib;
    private int texAttrib;

    private int depthDebugProgram;
    private int depthDebugPosAttrib;
    private int depthDebugTexAttrib;
    private int depthDebugTexLoc;
    private int depthDebugMaxMmLoc;

    private final FloatBuffer quadCoords;
    private final FloatBuffer quadTexCoords;
    private final FloatBuffer depthQuadTexCoords;
    private ByteBuffer repackedDepthBuf;
    private byte[] cpuDepthBytes;
    private int cpuDepthW = 0;
    private int cpuDepthH = 0;

    // 4-corner transformed UVs (NDC -> texture/image space) for depth lookup in 3D shaders
    public final float[] depthUvCorners = new float[8];
    private final float[] texNormUvCorners = new float[8];
    private final float[] imageNormUvCorners = new float[8];

    public ArCoreCameraShader() {
        quadCoords = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
        quadCoords.put(QUAD_COORDS);
        quadCoords.position(0);

        quadTexCoords = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();

        depthQuadTexCoords = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    public void createOnGlThread() {
        int[] textures = new int[2];
        GLES20.glGenTextures(2, textures, 0);
        cameraTextureId = textures[0];
        depthTextureId = textures[1];

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);

        int vs = compileShader(GLES20.GL_VERTEX_SHADER, VERT_SHADER);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG_SHADER);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);
        posAttrib = GLES20.glGetAttribLocation(program, "a_Position");
        texAttrib = GLES20.glGetAttribLocation(program, "a_TexCoord");

        int dfs = compileShader(GLES20.GL_FRAGMENT_SHADER, DEPTH_DEBUG_FRAG_SHADER);
        depthDebugProgram = GLES20.glCreateProgram();
        GLES20.glAttachShader(depthDebugProgram, vs);
        GLES20.glAttachShader(depthDebugProgram, dfs);
        GLES20.glLinkProgram(depthDebugProgram);
        depthDebugPosAttrib = GLES20.glGetAttribLocation(depthDebugProgram, "a_Position");
        depthDebugTexAttrib = GLES20.glGetAttribLocation(depthDebugProgram, "a_TexCoord");
        depthDebugTexLoc = GLES20.glGetUniformLocation(depthDebugProgram, "sDepthTexture");
        depthDebugMaxMmLoc = GLES20.glGetUniformLocation(depthDebugProgram, "u_MaxDepthMm");
    }

    public int getCameraTextureId() {
        return cameraTextureId;
    }

    public int getDepthTextureId() {
        return depthTextureId;
    }

    @Override
    public boolean hasDepth() {
        return hasDepthData && depthWidth > 0 && depthHeight > 0;
    }

    public int getDepthWidth() {
        return cpuDepthW;
    }

    public int getDepthHeight() {
        return cpuDepthH;
    }

    /**
     * Copies tightly-packed uint16 LE depth bytes (depthW * depthH * 2) into dst.
     * Returns true when dst was filled completely.
     */
    public boolean copyCpuDepthBytes(byte[] dst) {
        if (!hasDepth() || cpuDepthBytes == null || cpuDepthW <= 0 || cpuDepthH <= 0) {
            return false;
        }
        int needed = cpuDepthW * cpuDepthH * 2;
        if (dst == null || dst.length < needed || cpuDepthBytes.length < needed) {
            return false;
        }
        System.arraycopy(cpuDepthBytes, 0, dst, 0, needed);
        return true;
    }

    public float[] getDepthUvCorners(ArDebugConfig cfg) {
        if (cfg == null || cfg.depthUvImageNorm) {
            return imageNormUvCorners;
        }
        return texNormUvCorners;
    }

    @Override
    public float sampleDepthMetersAtNdc(float ndcX, float ndcY, ArDebugConfig cfg) {
        if (!hasDepth() || !uvInitialized || cpuDepthBytes == null || cpuDepthW <= 0 || cpuDepthH <= 0) {
            return -1f;
        }
        float sx = ndcX * 0.5f + 0.5f;
        float sy = ndcY * 0.5f + 0.5f;
        if (sx < 0f || sx > 1f || sy < 0f || sy > 1f) {
            return -1f;
        }
        float[] c = getDepthUvCorners(cfg);
        float botU = c[0] + (c[4] - c[0]) * sx;
        float botV = c[1] + (c[5] - c[1]) * sx;
        float topU = c[2] + (c[6] - c[2]) * sx;
        float topV = c[3] + (c[7] - c[3]) * sx;
        float u = botU + (topU - botU) * sy;
        float v = botV + (topV - botV) * sy;
        int px = Math.max(0, Math.min(cpuDepthW - 1, Math.round(u * (cpuDepthW - 1))));
        int py = Math.max(0, Math.min(cpuDepthH - 1, Math.round(v * (cpuDepthH - 1))));
        int off = (py * cpuDepthW + px) * 2;
        if (off < 0 || off + 1 >= cpuDepthBytes.length) {
            return -1f;
        }
        int lo = cpuDepthBytes[off] & 0xFF;
        int hi = cpuDepthBytes[off + 1] & 0xFF;
        int mm = lo | (hi << 8);
        return (mm > 200 && mm < 7500) ? (mm / 1000f) : -1f;
    }

    public void updateDepth(Frame frame, ArDebugConfig cfg) {
        try (Image depthImage = frame.acquireDepthImage16Bits()) {
            depthWidth = depthImage.getWidth();
            depthHeight = depthImage.getHeight();
            Image.Plane plane = depthImage.getPlanes()[0];
            int rowStride = plane.getRowStride();
            ByteBuffer buf = plane.getBuffer();
            buf.rewind();

            int tightRowBytes = depthWidth * 2;
            int needed = tightRowBytes * depthHeight;
            if (cpuDepthBytes == null || cpuDepthBytes.length < needed) {
                cpuDepthBytes = new byte[needed];
            }
            int savedLimit = buf.limit();
            for (int y = 0; y < depthHeight; y++) {
                int rowStart = y * rowStride;
                if (rowStart >= savedLimit) break;
                int copyLen = Math.min(tightRowBytes, savedLimit - rowStart);
                buf.position(rowStart);
                buf.limit(rowStart + copyLen);
                buf.get(cpuDepthBytes, y * tightRowBytes, copyLen);
                buf.limit(savedLimit);
            }
            buf.position(0);
            cpuDepthW = depthWidth;
            cpuDepthH = depthHeight;

            if (cfg != null) {
                cfg.depthWidth = depthWidth;
                cfg.depthHeight = depthHeight;
                cfg.depthRowStride = rowStride;
                int cx = depthWidth / 2;
                int cy = depthHeight / 2;
                int centerOffset = (cy * depthWidth + cx) * 2;
                if (centerOffset + 1 < needed) {
                    int lo = cpuDepthBytes[centerOffset] & 0xFF;
                    int hi = cpuDepthBytes[centerOffset + 1] & 0xFF;
                    int mm = lo | (hi << 8);
                    cfg.centerRealDepthM = mm / 1000f;
                }
            }

            boolean useNearest = (cfg == null) || cfg.depthFilterNearest;
            boolean fixStride = (cfg == null) || cfg.rowStrideFixEnabled;
            int filter = useNearest ? GLES20.GL_NEAREST : GLES20.GL_LINEAR;

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter);

            ByteBuffer uploadBuf = buf;
            if (fixStride) {
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
                if (rowStride != tightRowBytes) {
                    if (repackedDepthBuf == null || repackedDepthBuf.capacity() < needed) {
                        repackedDepthBuf = ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder());
                    }
                    repackedDepthBuf.clear();
                    repackedDepthBuf.put(cpuDepthBytes, 0, needed);
                    repackedDepthBuf.flip();
                    uploadBuf = repackedDepthBuf;
                }
            } else {
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
            }

            GLES30.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RG8,
                depthWidth, depthHeight, 0,
                GLES30.GL_RG, GLES20.GL_UNSIGNED_BYTE, uploadBuf);
            hasDepthData = true;
        } catch (Throwable ignored) {
            // Depth frame not ready yet (normal during first few frames)
        }
    }

    public void draw(Frame frame) {
        if (!uvInitialized || frame.hasDisplayGeometryChanged()) {
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                quadCoords,
                Coordinates2d.TEXTURE_NORMALIZED,
                quadTexCoords);
            quadTexCoords.position(0);
            quadTexCoords.get(texNormUvCorners);
            quadTexCoords.position(0);

            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                quadCoords,
                Coordinates2d.IMAGE_NORMALIZED,
                depthQuadTexCoords);
            depthQuadTexCoords.position(0);
            depthQuadTexCoords.get(imageNormUvCorners);
            depthQuadTexCoords.position(0);

            System.arraycopy(imageNormUvCorners, 0, depthUvCorners, 0, 8);
            uvInitialized = true;
        }

        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);

        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId);

        GLES20.glVertexAttribPointer(posAttrib, 2, GLES20.GL_FLOAT, false, 0, quadCoords);
        GLES20.glVertexAttribPointer(texAttrib, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords);
        GLES20.glEnableVertexAttribArray(posAttrib);
        GLES20.glEnableVertexAttribArray(texAttrib);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(posAttrib);
        GLES20.glDisableVertexAttribArray(texAttrib);

        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    }

    public void drawDepthDebugOverlay(ArDebugConfig cfg) {
        if (!hasDepth() || !uvInitialized) return;
        FloatBuffer uvBuf = (cfg == null || cfg.depthUvImageNorm) ? depthQuadTexCoords : quadTexCoords;
        float maxMm = (cfg != null ? cfg.maxDepthMeters : 3.5f) * 1000f;

        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);

        GLES20.glUseProgram(depthDebugProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId);
        GLES20.glUniform1i(depthDebugTexLoc, 1);
        GLES20.glUniform1f(depthDebugMaxMmLoc, maxMm);

        quadCoords.position(0);
        uvBuf.position(0);
        GLES20.glVertexAttribPointer(depthDebugPosAttrib, 2, GLES20.GL_FLOAT, false, 0, quadCoords);
        GLES20.glVertexAttribPointer(depthDebugTexAttrib, 2, GLES20.GL_FLOAT, false, 0, uvBuf);
        GLES20.glEnableVertexAttribArray(depthDebugPosAttrib);
        GLES20.glEnableVertexAttribArray(depthDebugTexAttrib);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(depthDebugPosAttrib);
        GLES20.glDisableVertexAttribArray(depthDebugTexAttrib);

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    }

    public static int compileShader(int type, String src) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, src);
        GLES20.glCompileShader(shader);
        return shader;
    }
}
