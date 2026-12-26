package com.goblinking.ar;

/**
 * Live 3D Depth & Rendering diagnostics configuration shared between GL render thread
 * and ArDemoOverlayView DEV panel.
 *
 * Defaults represent the verified optimal settings for ARCore Depth API on Android.
 */
public final class ArDebugConfig {

    // Single source of truth for DEV -> Log tab (update on every version bump)
    public static final String RELEASE_VERSION = "v0.7.18";
    public static final String[] RELEASE_NOTES = {
        "Атака паука 3D: агрессивная стойка, взмах лап и выпад в лицо",
        "Кибер-Око 3D: луч и взгляд наводятся точно в игрока (3D pitch/yaw)",
        "DEV Log: клик по пункту открывает детали, статус и запись голоса"
    };
    public static final String[] RELEASE_DETAILS = {
        "При подготовке паук встаёт на дыбы (-46°), задирает передние лапы и раскрывает клыки; в броске летит прямо в камеру с широко разведёнными лапами, тряской и быстрым клацаньем челюстей.",
        "Кибер-Око теперь наклоняется вверх/вниз вслед за камерой: при прицеливании светит тонким красным лазером точно в тебя, а в атаке бьёт двойным плазменным лучом прямо в экран + вихрь привязан к позиции глаза.",
        "Нажми на текст любого пункта в DEV → Log: откроется карточка с полным описанием проверки, переключателем статуса (Не проверено / OK / FIX) и тем же полем заметки/голоса, что и по кнопке микрофона."
    };

    // Tunable parameters (defaults = best verified configuration)
    public volatile boolean panelOpen = false;
    public volatile int activeTab = 0;                    // 0 = General, 1 = Render, 2 = Log
    public volatile float camFloorHeightM = 0f;           // Live telemetry: camY - floorY (debug)
    public volatile boolean depthAvoidEnabled = true;       // true = steer clear of clothes/furniture via live depth
    public volatile boolean wallPhaseEnabled = true;        // true = allow passing through detected vertical walls
    public volatile boolean depthUvImageNorm = true;        // true = IMAGE_NORMALIZED (fixes portrait mirror), false = TEXTURE_NORMALIZED
    public volatile boolean depthFilterNearest = true;      // true = GL_NEAREST (fixes 16-bit RG8 byte-wrap holes), false = GL_LINEAR
    public volatile boolean rowStrideFixEnabled = true;     // true = unpack alignment 1 + tight row repack, false = raw buffer
    public volatile boolean depthMapOverlayEnabled = false; // true = draw semi-transparent live depth sensor overlay
    public volatile boolean spiderShadowEnabled = true;     // true = draw soft contact shadows under spider body & legs
    public volatile boolean renderTestMotionEnabled = false; // true = frontal multi-depth test pattern (no flanking)
    public volatile int occlusionMarginMm = ArTuning.DEFAULT_OCCLUSION_MARGIN_MM; // 100..800 mm (step 50)
    public volatile float maxDepthMeters = ArTuning.DEFAULT_MAX_DEPTH_METERS;       // 1.5..7.5 m (step 0.5)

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
        occlusionMarginMm = ArTuning.DEFAULT_OCCLUSION_MARGIN_MM;
        maxDepthMeters = ArTuning.DEFAULT_MAX_DEPTH_METERS;
    }

    public void stepMarginMm(int deltaMm) {
        occlusionMarginMm = Math.max(100, Math.min(800, occlusionMarginMm + deltaMm));
    }

    public void stepMaxDepthMeters(float deltaM) {
        float next = Math.round((maxDepthMeters + deltaM) * 2f) * 0.5f;
        maxDepthMeters = Math.max(1.5f, Math.min(7.5f, next));
    }
}
