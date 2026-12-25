package com.goblinking.ar;

/**
 * Shared tunable parameters for room obstacle detection, wall phasing, and depth occlusion.
 * Defaults match the verified P3 (mix_11) profile selected on Galaxy S20 FE; used by both Android and tools/sim.
 * Note: GROUND_OFFSET_Y is intentionally excluded because it is coupled to footY in ArMonster3D.legDefs.
 */
public final class ArTuning {

    public static final int DEFAULT_OCCLUSION_MARGIN_MM = 450;
    public static final float DEFAULT_MAX_DEPTH_METERS = 3.5f;

    public float wallMargin = 0.34f;
    public float wallFrontMargin = 0.28f;
    public float wallBackDepth = -1.20f;
    public float wallRayTolerance = 0.48f;
    public float depthTriggerDiff = 0.08f;
    public float thinTriggerDiff = 0.34f;
    public float minSafeDist = 0.85f;
    public float obstacleClearance = 0.40f;
    public int occlusionMarginMm = DEFAULT_OCCLUSION_MARGIN_MM;
    public float maxDepthMeters = DEFAULT_MAX_DEPTH_METERS;

    public void resetDefaults() {
        wallMargin = 0.34f;
        wallFrontMargin = 0.28f;
        wallBackDepth = -1.20f;
        wallRayTolerance = 0.48f;
        depthTriggerDiff = 0.08f;
        thinTriggerDiff = 0.34f;
        minSafeDist = 0.85f;
        obstacleClearance = 0.40f;
        occlusionMarginMm = DEFAULT_OCCLUSION_MARGIN_MM;
        maxDepthMeters = DEFAULT_MAX_DEPTH_METERS;
    }

    public void applyTo(ArDebugConfig cfg) {
        if (cfg == null) return;
        cfg.occlusionMarginMm = occlusionMarginMm;
        cfg.maxDepthMeters = maxDepthMeters;
    }
}
