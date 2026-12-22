package com.goblinking.ar;

import android.opengl.GLES20;

/**
 * Desktop stub of ArPbrShader with identical public fields/signatures.
 * Forwards uniform updates to the recording GLES20 stub.
 */
public class ArPbrShader {

    public int program = 1;
    public int mvpLoc = GLES20.LOC_MVP;
    public int mvLoc = GLES20.LOC_MV;
    public int colorLoc = GLES20.LOC_COLOR;
    public int emissiveLoc = GLES20.LOC_EMISSIVE;
    public int roughnessLoc = GLES20.LOC_ROUGHNESS;
    public int pbrModeLoc = GLES20.LOC_PBR_MODE;
    public int useTexLoc = GLES20.LOC_USE_TEX;
    public int albedoTexLoc = GLES20.LOC_ALBEDO_TEX;
    public int lightLoc = GLES20.LOC_LIGHT;
    public int useDepthLoc = GLES20.LOC_USE_DEPTH;
    public int depthTexLoc = GLES20.LOC_DEPTH_TEX;
    public int marginMmLoc = GLES20.LOC_MARGIN_MM;
    public int maxDepthMmLoc = GLES20.LOC_MAX_DEPTH_MM;
    public int uvBlLoc = GLES20.LOC_UV_BL;
    public int uvTlLoc = GLES20.LOC_UV_TL;
    public int uvBrLoc = GLES20.LOC_UV_BR;
    public int uvTrLoc = GLES20.LOC_UV_TR;
    public int posAttrib = 0;
    public int normAttrib = 1;
    public int texAttrib = 2;

    public int chitinTexId = 1;
    public int metalHexTexId = 2;

    public void createOnGlThread() {
        program = 1;
        chitinTexId = 1;
        metalHexTexId = 2;
    }

    public void bindFrameUniforms(float[] colorCorrection, ArCoreCameraShader camShader,
                                  boolean depthEnabled, boolean pbrHighQuality, ArDebugConfig cfg) {
        GLES20.glUseProgram(program);
        GLES20.glUniform4fv(lightLoc, 1, colorCorrection, 0);
        GLES20.glUniform1i(pbrModeLoc, pbrHighQuality ? 1 : 0);

        boolean useDepth = depthEnabled && camShader != null && camShader.hasDepth();
        GLES20.glUniform1i(useDepthLoc, useDepth ? 1 : 0);
        float marginMm = (float) (cfg != null ? cfg.occlusionMarginMm : ArTuning.DEFAULT_OCCLUSION_MARGIN_MM);
        GLES20.glUniform1f(marginMmLoc, marginMm);
        if (useDepth) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, camShader.getDepthTextureId());
            GLES20.glUniform1i(depthTexLoc, 1);
            GLES20.glUniform1f(maxDepthMmLoc, (cfg != null ? cfg.maxDepthMeters : ArTuning.DEFAULT_MAX_DEPTH_METERS) * 1000f);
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
}
