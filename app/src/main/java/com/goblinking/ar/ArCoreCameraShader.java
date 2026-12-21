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
public class ArCoreCameraShader {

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

    private final FloatBuffer quadCoords;
    private final FloatBuffer quadTexCoords;

    // 4-corner transformed UVs (NDC -> texture space) for depth lookup in 3D shaders
    public final float[] depthUvCorners = new float[8];

    public ArCoreCameraShader() {
        quadCoords = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
        quadCoords.put(QUAD_COORDS);
        quadCoords.position(0);

        quadTexCoords = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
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
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

        int vs = compileShader(GLES20.GL_VERTEX_SHADER, VERT_SHADER);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG_SHADER);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);
        posAttrib = GLES20.glGetAttribLocation(program, "a_Position");
        texAttrib = GLES20.glGetAttribLocation(program, "a_TexCoord");
    }

    public int getCameraTextureId() {
        return cameraTextureId;
    }

    public int getDepthTextureId() {
        return depthTextureId;
    }

    public boolean hasDepth() {
        return hasDepthData && depthWidth > 0 && depthHeight > 0;
    }

    public void updateDepth(Frame frame) {
        try (Image depthImage = frame.acquireDepthImage16Bits()) {
            depthWidth = depthImage.getWidth();
            depthHeight = depthImage.getHeight();
            ByteBuffer buf = depthImage.getPlanes()[0].getBuffer();
            buf.rewind();
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId);
            GLES30.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RG8,
                depthWidth, depthHeight, 0,
                GLES30.GL_RG, GLES20.GL_UNSIGNED_BYTE, buf);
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
            quadTexCoords.get(depthUvCorners);
            quadTexCoords.position(0);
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

    public static int compileShader(int type, String src) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, src);
        GLES20.glCompileShader(shader);
        return shader;
    }
}
