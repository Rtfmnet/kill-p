package com.goblinking.ar;

/**
 * Live 3D Depth & Rendering diagnostics configuration shared between GL render thread
 * and ArDemoOverlayView DEV panel.
 *
 * Defaults represent the verified optimal settings for ARCore Depth API on Android.
 */
public final class ArDebugConfig {

    // Tunable parameters (defaults = best verified configuration)
    public volatile boolean panelOpen = false;
    public volatile int activeTab = 0;                    // 0 = General, 1 = Render
    public volatile boolean depthAvoidEnabled = true;       // true = steer clear of clothes/furniture via live depth
    public volatile boolean wallPhaseEnabled = true;        // true = allow passing through detected vertical walls
    public volatile boolean depthUvImageNorm = true;        // true = IMAGE_NORMALIZED (fixes portrait mirror), false = TEXTURE_NORMALIZED
    public volatile boolean depthFilterNearest = true;      // true = GL_NEAREST (fixes 16-bit RG8 byte-wrap holes), false = GL_LINEAR
    public volatile boolean rowStrideFixEnabled = true;     // true = unpack alignment 1 + tight row repack, false = raw buffer
    public volatile boolean depthMapOverlayEnabled = false; // true = draw semi-transparent live depth sensor overlay
    public volatile boolean spiderShadowEnabled = true;     // true = draw soft contact shadows under spider body & legs
    public volatile boolean renderTestMotionEnabled = false; // true = frontal multi-depth test pattern (no flanking)
    public volatile int occlusionMarginMm = 350;            // 100..800 mm (step 50)
    public volatile float maxDepthMeters = 3.5f;            // 1.5..7.5 m (step 0.5)
    public volatile int activePreset = ArTuning.PRESET_DEFAULT; // Temp Stage 6b: 0=DEF, 1=P1, 2=P2, 3=P3

    // Live telemetry updated by GL thread each frame
    public volatile int depthWidth = 0;
    public volatile int depthHeight = 0;
    public volatile int depthRowStride = 0;
    public volatile float centerRealDepthM = 0f;
    public volatile float entityVirtDepthM = 0f;
    public volatile int wallsDetectedCount = 0;
    public volatile String obstacleState = "CLEAR";

    // DEV -> REC state (Android 10+ MediaStore recording into Downloads/GoblinRec/)
    public volatile boolean recActive = false;
    public volatile String recLastName = "room";
    public volatile int recFrames = 0;
    public volatile float recElapsedSec = 0f;
    public volatile String recStatus = "Idle";

    public void resetDefaults() {
        depthAvoidEnabled = true;
        wallPhaseEnabled = true;
        depthUvImageNorm = true;
        depthFilterNearest = true;
        rowStrideFixEnabled = true;
        depthMapOverlayEnabled = false;
        spiderShadowEnabled = true;
        renderTestMotionEnabled = false;
        occlusionMarginMm = 350;
        maxDepthMeters = 3.5f;
        activePreset = ArTuning.PRESET_DEFAULT;
    }

    public void selectPreset(int presetIdx) {
        int clamped = Math.max(ArTuning.PRESET_DEFAULT, Math.min(ArTuning.PRESET_P3, presetIdx));
        activePreset = clamped;
        ArTuning.applyPresetToDebugConfig(clamped, this);
    }

    public void stepMarginMm(int deltaMm) {
        occlusionMarginMm = Math.max(100, Math.min(800, occlusionMarginMm + deltaMm));
    }

    public void stepMaxDepthMeters(float deltaM) {
        float next = Math.round((maxDepthMeters + deltaM) * 2f) * 0.5f;
        maxDepthMeters = Math.max(1.5f, Math.min(7.5f, next));
    }
}
