package com.goblinking.ar;

/**
 * Minimal depth-query interface implemented by ArCoreCameraShader on Android
 * and by synthetic/recorded depth feeds in tools/sim on desktop.
 */
public interface DepthSampler {
    boolean hasDepth();
    float sampleDepthMetersAtNdc(float ndcX, float ndcY, ArDebugConfig cfg);
}
