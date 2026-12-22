package com.goblinking.ar;

/**
 * Shared tunable parameters for room obstacle detection, wall phasing, and depth occlusion.
 * Defaults match the current verified APK behavior; used by both Android and tools/sim.
 * Note: GROUND_OFFSET_Y is intentionally excluded because it is coupled to footY in ArMonster3D.legDefs.
 */
public final class ArTuning {

    public static final int DEFAULT_OCCLUSION_MARGIN_MM = 350;
    public static final float DEFAULT_MAX_DEPTH_METERS = 3.5f;

    // Temporary Stage 6b sweep presets (remove after selecting default on S20 FE)
    public static final int PRESET_DEFAULT = 0;
    public static final int PRESET_P1 = 1;
    public static final int PRESET_P2 = 2;
    public static final int PRESET_P3 = 3;
    public static final String[] PRESET_LABELS = { "DEF", "P1", "P2", "P3" };

    public float wallMargin = 0.34f;
    public float wallFrontMargin = 0.28f;
    public float wallBackDepth = -1.20f;
    public float wallRayTolerance = 0.34f;
    public float depthTriggerDiff = 0.14f;
    public float thinTriggerDiff = 0.24f;
    public float minSafeDist = 0.85f;
    public float obstacleClearance = 0.28f;
    public int occlusionMarginMm = DEFAULT_OCCLUSION_MARGIN_MM;
    public float maxDepthMeters = DEFAULT_MAX_DEPTH_METERS;

    public void resetDefaults() {
        wallMargin = 0.34f;
        wallFrontMargin = 0.28f;
        wallBackDepth = -1.20f;
        wallRayTolerance = 0.34f;
        depthTriggerDiff = 0.14f;
        thinTriggerDiff = 0.24f;
        minSafeDist = 0.85f;
        obstacleClearance = 0.28f;
        occlusionMarginMm = DEFAULT_OCCLUSION_MARGIN_MM;
        maxDepthMeters = DEFAULT_MAX_DEPTH_METERS;
    }

    public void applyPreset(int presetIdx) {
        switch (presetIdx) {
            case PRESET_P1: // mix_15 (Real S20 FE #1: low noise, crisp 150mm occ)
                resetDefaults();
                depthTriggerDiff = 0.28f;
                thinTriggerDiff = 0.34f;
                obstacleClearance = 0.18f;
                occlusionMarginMm = 150;
                maxDepthMeters = 3.5f;
                break;
            case PRESET_P2: // mix_08 (Balanced: #1 room_test, best real occOk 98.52%, 4.5m range)
                resetDefaults();
                wallRayTolerance = 0.24f;
                minSafeDist = 0.65f;
                obstacleClearance = 0.40f;
                occlusionMarginMm = 150;
                maxDepthMeters = 4.5f;
                break;
            case PRESET_P3: // mix_11 (House GT #1: strict avoid, inside 3.42%, 450mm occ)
                resetDefaults();
                wallRayTolerance = 0.48f;
                depthTriggerDiff = 0.08f;
                thinTriggerDiff = 0.34f;
                obstacleClearance = 0.40f;
                occlusionMarginMm = 450;
                maxDepthMeters = 3.5f;
                break;
            default:
                resetDefaults();
                break;
        }
    }

    public static String getPresetDescription(int presetIdx) {
        switch (presetIdx) {
            case PRESET_P1:
                return "P1 Real#1: trig 0.28, clr 0.18, 150mm, 3.5m";
            case PRESET_P2:
                return "P2 Balanced: trig 0.14, clr 0.40, 150mm, 4.5m";
            case PRESET_P3:
                return "P3 House#1: trig 0.08, clr 0.40, 450mm, 3.5m";
            default:
                return "DEF: trig 0.14, clr 0.28, 350mm, 3.5m";
        }
    }

    public static void applyPresetToDebugConfig(int presetIdx, ArDebugConfig cfg) {
        if (cfg == null) return;
        ArTuning tmp = new ArTuning();
        tmp.applyPreset(presetIdx);
        tmp.applyTo(cfg);
    }

    public void applyTo(ArDebugConfig cfg) {
        if (cfg == null) return;
        cfg.occlusionMarginMm = occlusionMarginMm;
        cfg.maxDepthMeters = maxDepthMeters;
    }
}
