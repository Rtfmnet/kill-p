package com.goblinking.ar;

/**
 * Desktop stub of ArCoreCameraShader implementing DepthSampler without Android GLES/Image deps.
 * Supports empty-floor runs (no depth) and uint16-mm depth grids for synthetic/recorded feeds.
 */
public class ArCoreCameraShader implements DepthSampler {

    public final float[] depthUvCorners = new float[] { 0f, 1f, 0f, 0f, 1f, 1f, 1f, 0f };

    private int[] depthMm = null;
    private int depthW = 0;
    private int depthH = 0;

    public void clearDepth() {
        depthMm = null;
        depthW = 0;
        depthH = 0;
    }

    public void setDepthFrame(int[] depthMmUint16, int width, int height, float[] uvCorners8) {
        this.depthMm = depthMmUint16;
        this.depthW = width;
        this.depthH = height;
        if (uvCorners8 != null && uvCorners8.length >= 8) {
            System.arraycopy(uvCorners8, 0, this.depthUvCorners, 0, 8);
        }
    }

    public int getDepthTextureId() {
        return 10;
    }

    @Override
    public boolean hasDepth() {
        return depthMm != null && depthW > 0 && depthH > 0;
    }

    public float[] getDepthUvCorners(ArDebugConfig cfg) {
        return depthUvCorners;
    }

    @Override
    public float sampleDepthMetersAtNdc(float ndcX, float ndcY, ArDebugConfig cfg) {
        if (!hasDepth()) return -1f;
        float sx = ndcX * 0.5f + 0.5f;
        float sy = ndcY * 0.5f + 0.5f;
        float[] c = depthUvCorners;
        float botU = c[0] + (c[4] - c[0]) * sx;
        float botV = c[1] + (c[5] - c[1]) * sx;
        float topU = c[2] + (c[6] - c[2]) * sx;
        float topV = c[3] + (c[7] - c[3]) * sx;
        float u = botU + (topU - botU) * sy;
        float v = botV + (topV - botV) * sy;
        if (u < 0f) u = 0f; else if (u > 1f) u = 1f;
        if (v < 0f) v = 0f; else if (v > 1f) v = 1f;

        int px = Math.min(depthW - 1, Math.max(0, Math.round(u * (depthW - 1))));
        int py = Math.min(depthH - 1, Math.max(0, Math.round(v * (depthH - 1))));
        int mm = depthMm[py * depthW + px];
        if (mm <= 200) return -1f;
        float maxM = (cfg != null) ? cfg.maxDepthMeters : ArTuning.DEFAULT_MAX_DEPTH_METERS;
        float meters = mm * 0.001f;
        return (meters > maxM) ? -1f : meters;
    }
}
