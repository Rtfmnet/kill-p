package com.goblinking.ar;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;
import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Camera;
import com.google.ar.core.Config;
import com.google.ar.core.Frame;
import com.google.ar.core.Plane;
import com.google.ar.core.Pose;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import java.util.ArrayList;
import java.util.Collection;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Primary ARCore 3D + Depth API Game Activity:
 * - Start Screen over live ARCore camera with "Просте 3D" vs "Красиве 3D" A/B toggle,
 *   Spider/Cyber Eye selector, Difficulty selector, 2D switch, and clean Exit
 * - 6DoF tracking + Depth Occlusion (fixed safe threshold + ON/OFF toggle) + 360° Mini-Radar
 */
public class ArCoreDemoActivity extends Activity implements GLSurfaceView.Renderer {

    private static final int REQ_CAMERA = 202;
    private static final int REQ_AUDIO_FEEDBACK = 203;
    private static final int REQ_VOICE_FALLBACK = 204;

    private GLSurfaceView glSurfaceView;
    private ArDemoOverlayView overlayView;
    private SoundEngine soundEngine;
    private Vibrator vibrator;
    private SharedPreferences prefs;

    private Session arSession;
    private boolean installRequested = false;
    private boolean depthSupported = false;
    private int viewportWidth = 1;
    private int viewportHeight = 1;
    private boolean viewportChanged = false;

    private final ArCoreCameraShader cameraShader = new ArCoreCameraShader();
    private final ArPbrShader pbrShader = new ArPbrShader();
    private final ArDemoDirector demoDirector = new ArDemoDirector();
    private final ArDebugConfig debugConfig = new ArDebugConfig();
    private final ArRoomObstacles roomObstacles = new ArRoomObstacles();
    private final ArDevFeedbackStore feedbackStore = new ArDevFeedbackStore(ArDebugConfig.RELEASE_NOTES.length);
    private int pendingVoiceIdx = -1;
    private ArSessionRecorder sessionRecorder;
    private final ArEntity3D[] entities = new ArEntity3D[] {
        new ArMonster3D(),
        new ArDrone3D()
    };
    private volatile int activeEntityIdx = 0;

    private final float[] viewMat = new float[16];
    private final float[] projMat = new float[16];
    private final float[] colorCorrection = { 1f, 1f, 1f, 1f };
    private final float[] entityWorldPos = new float[4];
    private final float[] entityViewPos = new float[4];
    private final float[] entityClipPos = new float[4];

    private volatile boolean pendingShot = false;
    private volatile boolean pendingRespawn = false;
    private volatile boolean pendingResetGame = false;
    private boolean prevDemoReloading = false;
    private boolean hasValidPose = false;
    private float trackingLostSec = 0f;
    private float trackingElapsedSec = 0f;
    private float renderTestTime = 0f;
    private long lastFrameNs = 0L;
    private boolean hasTrackedFloor = false;
    private float lastTrackedFloorY = -1.0f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        soundEngine = new SoundEngine();
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        prefs = getSharedPreferences("goblin_king_ar", Context.MODE_PRIVATE);
        sessionRecorder = new ArSessionRecorder(this);
        debugConfig.recLastName = prefs.getString("rec_last_name", "room");

        activeEntityIdx = Math.max(0, Math.min(entities.length - 1, prefs.getInt("ar3d_entity", 0)));
        boolean savedSound = prefs.getBoolean("sound_enabled", true);
        soundEngine.setEnabled(savedSound);
        int savedDiff = prefs.getInt("difficulty", GameState.Difficulty.MEDIUM.ordinal());
        GameState.Difficulty[] diffs = GameState.Difficulty.values();
        GameState.Difficulty initialDiff = (savedDiff >= 0 && savedDiff < diffs.length)
            ? diffs[savedDiff] : GameState.Difficulty.MEDIUM;
        for (ArEntity3D e : entities) {
            e.setDifficulty(initialDiff);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        glSurfaceView = new GLSurfaceView(this);
        glSurfaceView.setPreserveEGLContextOnPause(true);
        glSurfaceView.setEGLContextClientVersion(3);
        glSurfaceView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        glSurfaceView.setRenderer(this);
        glSurfaceView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        root.addView(glSurfaceView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        overlayView = new ArDemoOverlayView(this);
        overlayView.setDebugConfig(debugConfig);
        feedbackStore.load(this);
        overlayView.setFeedbackStore(feedbackStore);
        overlayView.selectedEntityIdx = activeEntityIdx;
        overlayView.difficulty = initialDiff;
        overlayView.soundEnabled = savedSound;
        overlayView.setListener(new ArDemoOverlayView.Listener() {
            @Override
            public void onPlayStart() {
                demoDirector.reset();
                pendingResetGame = true;
                trackingElapsedSec = 0f;
                soundEngine.playWaveWin();
                vibrate(35);
            }

            @Override
            public void onReturnToStart() {
                demoDirector.reset();
                pendingRespawn = true;
                vibrate(15);
            }

            @Override
            public void onExitApp() {
                vibrate(15);
                finishAffinity();
            }

            @Override
            public void onSwitch2d() {
                vibrate(15);
                switchTo2dFallback();
            }

            @Override
            public void onSelectEntity(int idx) {
                demoDirector.reset();
                activeEntityIdx = idx;
                prefs.edit().putInt("ar3d_entity", idx).apply();
                pendingRespawn = true;
                if (idx == 0) soundEngine.playSpiderSkitter();
                else soundEngine.playRadarPing();
                vibrate(18);
            }

            @Override
            public void onSelectDifficulty(GameState.Difficulty diff) {
                prefs.edit().putInt("difficulty", diff.ordinal()).apply();
                for (ArEntity3D e : entities) {
                    e.setDifficulty(diff);
                }
                vibrate(15);
            }

            @Override
            public void onFireShotgun() {
                pendingShot = true;
                soundEngine.playShotgunBlast();
                vibrate(65);
            }

            @Override
            public void onReloadStart() {
                soundEngine.playShotgunReload();
            }

            @Override
            public void onToggleSound() {
                boolean enabled = overlayView.soundEnabled;
                soundEngine.setEnabled(enabled);
                prefs.edit().putBoolean("sound_enabled", enabled).apply();
                vibrate(15);
            }

            @Override
            public void onToggleRec() {
                if (sessionRecorder == null || !ArSessionRecorder.isSupported()) return;
                if (sessionRecorder.isRecording()) {
                    sessionRecorder.stop(debugConfig);
                    vibrate(25);
                } else {
                    promptRecNameAndStart();
                }
            }

            @Override
            public void onFeedbackToggle(int idx) {
                feedbackStore.toggleStatus(ArCoreDemoActivity.this, idx);
                vibrate(12);
            }

            @Override
            public void onFeedbackEditNote(int idx) {
                promptFeedbackNote(idx);
            }

            @Override
            public void onFeedbackVoiceNote(int idx) {
                startVoiceFeedback(idx);
            }

            @Override
            public void onFeedbackReset() {
                feedbackStore.resetAll(ArCoreDemoActivity.this);
                vibrate(20);
                Toast.makeText(ArCoreDemoActivity.this, "Чек-лист сброшен", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onFeedbackCopy() {
                copyFeedbackToClipboard();
            }

            @Override
            public void onFeedbackShare() {
                shareFeedbackText();
            }
        });
        root.addView(overlayView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private void promptRecNameAndStart() {
        runOnUiThread(() -> {
            final EditText input = new EditText(this);
            input.setSingleLine(true);
            input.setTextSize(18f);
            input.setHint("kitchen / living / yard");
            String initial = (debugConfig.recLastName != null) ? debugConfig.recLastName : "";
            input.setText(initial);
            input.setSelection(0, initial.length());

            int padPx = Math.round(20f * getResources().getDisplayMetrics().density);
            FrameLayout container = new FrameLayout(this);
            container.setPadding(padPx, padPx / 2, padPx, 0);
            container.addView(input);

            AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("REC Session Name")
                .setMessage("Folder: Downloads/GoblinRec/YYYY-MM-DD_HH-mm_<name>")
                .setView(container)
                .setPositiveButton("Start REC", (d, w) -> {
                    String clean = ArSessionRecorder.sanitizeName(input.getText().toString());
                    debugConfig.recLastName = clean;
                    prefs.edit().putString("rec_last_name", clean).apply();
                    sessionRecorder.start(clean, debugConfig);
                    vibrate(30);
                    hideSystemUi();
                })
                .setNegativeButton("Cancel", (d, w) -> hideSystemUi())
                .setOnCancelListener(d -> hideSystemUi())
                .create();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            }
            dialog.show();
        });
    }

    private void promptFeedbackNote(int idx) {
        runOnUiThread(() -> {
            final EditText input = new EditText(this);
            input.setTextSize(16f);
            input.setMinLines(2);
            input.setMaxLines(4);
            input.setHint("Опишите, что поправить или добавить…");
            String existing = feedbackStore.getNote(idx);
            input.setText(existing);
            input.setSelection(existing.length());

            int padPx = Math.round(20f * getResources().getDisplayMetrics().density);
            FrameLayout container = new FrameLayout(this);
            container.setPadding(padPx, padPx / 2, padPx, 0);
            container.addView(input);

            String title = (idx == -1)
                ? "Общая заметка / идея"
                : ("Заметка • " + (idx + 1) + ". " + ArDebugConfig.RELEASE_NOTES[idx]);

            AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(container)
                .setPositiveButton("Сохранить", (d, w) -> {
                    feedbackStore.setNote(this, idx, input.getText().toString());
                    vibrate(18);
                    hideSystemUi();
                })
                .setNeutralButton("Голос", (d, w) -> {
                    hideSystemUi();
                    startVoiceFeedback(idx);
                })
                .setNegativeButton("Очистить", (d, w) -> {
                    feedbackStore.setNote(this, idx, "");
                    hideSystemUi();
                })
                .setOnCancelListener(d -> hideSystemUi())
                .create();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            }
            dialog.show();
        });
    }

    private void startVoiceFeedback(int idx) {
        // Use proven Android system RecognizerIntent directly (append mode so repeated taps build long notes!)
        launchRecognizerFallback(idx, null);
    }

    private void launchRecognizerFallback(int idx, String toastMsg) {
        pendingVoiceIdx = idx;
        if (toastMsg != null && !toastMsg.isEmpty()) {
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        }
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT,
            (idx == -1) ? "Надиктуйте заметку (допишется)…" : ("Пункт " + (idx + 1) + ": надиктуйте (допишется)…"));
        try {
            startActivityForResult(intent, REQ_VOICE_FALLBACK);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Голосовой ввод недоступен - используйте микрофон клавиатуры", Toast.LENGTH_SHORT).show();
            promptFeedbackNote(idx);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_FALLBACK) {
            hideSystemUi();
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (results != null && !results.isEmpty()) {
                    String spoken = ArDevFeedbackStore.sanitizeText(results.get(0));
                    if (!spoken.isEmpty()) {
                        String existing = feedbackStore.getNote(pendingVoiceIdx);
                        String combined = existing.isEmpty() ? spoken : (existing + " " + spoken);
                        feedbackStore.setNote(this, pendingVoiceIdx, combined);
                        vibrate(20);
                        Toast.makeText(this, (existing.isEmpty() ? "Записано: " : "Дописано: ") + spoken, Toast.LENGTH_SHORT).show();
                    }
                }
            }
        }
    }

    private void stopVoiceDictation() {
        // No persistent recognizer held (uses system RecognizerIntent directly).
    }

    private void copyFeedbackToClipboard() {
        String text = feedbackStore.formatReport();
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("GoblinKingAR Feedback", text));
            vibrate(20);
            Toast.makeText(this, "Фидбек скопирован в буфер", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareFeedbackText() {
        String text = feedbackStore.formatReport();
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "GoblinKingAR " + ArDebugConfig.RELEASE_VERSION + " feedback");
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, "Отправить фидбек"));
        } catch (Throwable e) {
            copyFeedbackToClipboard();
        }
    }

    private void switchTo2dFallback() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_FORCE_2D, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.CAMERA }, REQ_CAMERA);
            return;
        }

        try {
            if (arSession == null) {
                ArCoreApk.InstallStatus status = ArCoreApk.getInstance().requestInstall(this, !installRequested);
                if (status == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installRequested = true;
                    return;
                }
                arSession = new Session(this);
                Config config = new Config(arSession);
                config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL);
                config.setLightEstimationMode(Config.LightEstimationMode.AMBIENT_INTENSITY);
                depthSupported = arSession.isDepthModeSupported(Config.DepthMode.AUTOMATIC);
                if (depthSupported) {
                    config.setDepthMode(Config.DepthMode.AUTOMATIC);
                }
                arSession.configure(config);
            }
            arSession.resume();
            glSurfaceView.onResume();
        } catch (Throwable e) {
            Toast.makeText(this, "Перемикаю на 2D режим…", Toast.LENGTH_SHORT).show();
            switchTo2dFallback();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_CAMERA && (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED)) {
            switchTo2dFallback();
        } else if (requestCode == REQ_AUDIO_FEEDBACK) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoiceFeedback(pendingVoiceIdx);
            } else {
                Toast.makeText(this, "Без микрофона используйте ввод текстом", Toast.LENGTH_SHORT).show();
                promptFeedbackNote(pendingVoiceIdx);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopVoiceDictation();
        if (sessionRecorder != null && sessionRecorder.isRecording()) {
            sessionRecorder.stop(debugConfig);
        }
        if (arSession != null) {
            glSurfaceView.onPause();
            arSession.pause();
        }
    }

    @Override
    public void onBackPressed() {
        if (overlayView != null && !overlayView.inStartMenu) {
            overlayView.inStartMenu = true;
        } else {
            finishAffinity();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (sessionRecorder != null) {
            sessionRecorder.stopNow(debugConfig);
        }
        if (arSession != null) {
            arSession.close();
            arSession = null;
        }
        if (soundEngine != null) {
            soundEngine.release();
        }
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(0.05f, 0.05f, 0.08f, 1.0f);
        cameraShader.createOnGlThread();
        pbrShader.createOnGlThread();
        for (ArEntity3D entity : entities) {
            entity.createOnGlThread();
        }
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        viewportWidth = width;
        viewportHeight = height;
        viewportChanged = true;
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        if (arSession == null) return;

        long now = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? 0.016f : Math.min(0.05f, (now - lastFrameNs) / 1_000_000_000f);
        lastFrameNs = now;

        try {
            if (viewportChanged) {
                int rot = getWindowManager().getDefaultDisplay().getRotation();
                arSession.setDisplayGeometry(rot, viewportWidth, viewportHeight);
                viewportChanged = false;
            }
            arSession.setCameraTextureName(cameraShader.getCameraTextureId());
            Frame frame = arSession.update();
            Camera camera = frame.getCamera();

            cameraShader.draw(frame);

            if (camera.getTrackingState() != TrackingState.TRACKING) {
                trackingLostSec += dt;
                if (hasValidPose && trackingLostSec < 0.45f) {
                    ArEntity3D cached = entities[activeEntityIdx];
                    if (cached.isSpawned()) {
                        cached.draw(pbrShader, viewMat, projMat, colorCorrection, cameraShader, true, true, debugConfig);
                    }
                }
                overlayView.statusText = "Сканую кімнату… поводьте телефоном";
                return;
            }
            trackingLostSec = 0f;
            hasValidPose = true;

            trackingElapsedSec += dt;
            if (depthSupported) {
                cameraShader.updateDepth(frame, debugConfig);
            }
            overlayView.depthHardwareActive = cameraShader.hasDepth();

            if (debugConfig.depthMapOverlayEnabled && cameraShader.hasDepth()) {
                cameraShader.drawDepthDebugOverlay(debugConfig);
            }

            camera.getViewMatrix(viewMat, 0);
            camera.getProjectionMatrix(projMat, 0, 0.08f, 30.0f);
            frame.getLightEstimate().getColorCorrection(colorCorrection, 0);

            Pose camPose = camera.getPose();
            float camX = camPose.tx(), camY = camPose.ty(), camZ = camPose.tz();
            float[] zAxis = camPose.getZAxis();
            float fwdX = -zAxis[0], fwdY = -zAxis[1], fwdZ = -zAxis[2];

            ArEntity3D active = entities[activeEntityIdx];
            Collection<Plane> planes = arSession.getAllTrackables(Plane.class);
            updatePlanes(active, planes, camX, camY, camZ, fwdX, fwdZ);
            roomObstacles.updateWalls(planes, debugConfig);

            if (sessionRecorder != null && sessionRecorder.isRecording()) {
                sessionRecorder.onFrame(frame, camX, camY, camZ, fwdX, fwdY, fwdZ,
                    viewMat, projMat, colorCorrection, cameraShader, planes, debugConfig);
            }

            // Auto-spawn fallback after 3.5s so player never gets stuck in a dark room
            if (pendingResetGame) {
                pendingResetGame = false;
                pendingRespawn = false;
                active.resetForNewGame(camX, camY, camZ, fwdX, fwdZ, camY - 1.10f);
            } else if (pendingRespawn || (!active.isSpawned() && trackingElapsedSec > 3.5f)) {
                pendingRespawn = false;
                active.spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, camY - 1.10f);
            }

            if (overlayView.inStartMenu) {
                if (debugConfig.renderTestMotionEnabled) {
                    renderTestTime += dt;
                    active.updateRenderTest(dt, renderTestTime, camX, camY, camZ, fwdX, fwdY, fwdZ);
                    roomObstacles.evaluateAndAvoid(dt, active, camX, camY, camZ, viewMat, projMat, cameraShader, debugConfig);
                    active.draw(pbrShader, viewMat, projMat, colorCorrection, cameraShader, true, true, debugConfig);
                    updateEntityTelemetry(active, camX, camZ);
                    overlayView.demoPhaseLabel = "Test Sector";
                    overlayView.demoAimLocked = false;
                    overlayView.demoReloading = false;
                    overlayView.lungeScare = 0f;
                    prevDemoReloading = false;
                    return;
                }
                ArDemoDirector.StepResult demo = demoDirector.step(
                    dt, active, camX, camY, camZ, fwdX, fwdY, fwdZ, camY - 1.10f);
                if (demo.virtualShotFired) {
                    overlayView.triggerDemoShot(demo.virtualShotHit);
                    soundEngine.playShotgunBlast();
                }
                if (!prevDemoReloading && demo.virtualReloading) {
                    soundEngine.playShotgunReload();
                }
                if (demo.entityAlertAudio) {
                    if (activeEntityIdx == 0) soundEngine.playHorrorScreech();
                    else soundEngine.playRadarPing();
                }
                prevDemoReloading = demo.virtualReloading;
                // Depth occlusion enabled in start-screen demo so hiding behind tables is visible live!
                roomObstacles.evaluateAndAvoid(dt, active, camX, camY, camZ, viewMat, projMat, cameraShader, debugConfig);
                active.draw(pbrShader, viewMat, projMat, colorCorrection, cameraShader, true, true, debugConfig);
                updateEntityTelemetry(active, camX, camZ);
                overlayView.demoPhaseLabel = demo.phaseLabel;
                overlayView.demoAimLocked = demo.virtualAimLocked;
                overlayView.demoReloading = demo.virtualReloading;
                overlayView.lungeScare = active.getLungeScare();
                return;
            }
            prevDemoReloading = false;

            boolean aiming = active.checkShotgunHit(camX, camY, camZ, fwdX, fwdY, fwdZ);
            if (pendingShot) {
                pendingShot = false;
                if (aiming) {
                    boolean killed = active.takeDamage(55, camX, camZ);
                    overlayView.triggerHitConfirm();
                    if (killed) {
                        soundEngine.playWaveWin();
                        vibrate(120);
                    } else if (activeEntityIdx == 0) {
                        soundEngine.playSpiderSkitter();
                    } else {
                        soundEngine.playRadarPing();
                    }
                } else if (!debugConfig.renderTestMotionEnabled) {
                    active.triggerHideBehindTable(camX, camZ);
                }
            }

            if (debugConfig.renderTestMotionEnabled) {
                renderTestTime += dt;
                active.updateRenderTest(dt, renderTestTime, camX, camY, camZ, fwdX, fwdY, fwdZ);
            } else {
                boolean alertAudio = active.update(dt, camX, camY, camZ, fwdX, fwdY, fwdZ,
                    aiming, overlayView.isReloading());
                if (alertAudio) {
                    if (activeEntityIdx == 0) soundEngine.playHorrorScreech();
                    else soundEngine.playRadarPing();
                    vibrate(110);
                }
            }

            roomObstacles.evaluateAndAvoid(dt, active, camX, camY, camZ, viewMat, projMat, cameraShader, debugConfig);
            active.draw(pbrShader, viewMat, projMat, colorCorrection, cameraShader, true, true, debugConfig);

            updateEntityTelemetry(active, camX, camZ);
            overlayView.aimingAtMonster = aiming;
            overlayView.tableFound = active.hasTable();
            overlayView.monsterHp = active.getHp();
            overlayView.monsterMaxHp = active.getMaxHp();
            overlayView.kills = active.getKills();
            overlayView.lungeScare = active.getLungeScare();
            overlayView.statusText = debugConfig.renderTestMotionEnabled
                ? "DEV: Test Sector"
                : active.getStatusText();
        } catch (Throwable ignored) {
        }
    }

    private void updateEntityTelemetry(ArEntity3D active, float camX, float camZ) {
        entityWorldPos[0] = active.getX();
        entityWorldPos[1] = active.getY();
        entityWorldPos[2] = active.getZ();
        entityWorldPos[3] = 1.0f;
        Matrix.multiplyMV(entityViewPos, 0, viewMat, 0, entityWorldPos, 0);
        debugConfig.entityVirtDepthM = Math.max(0f, -entityViewPos[2]);
        float relYaw = (float) Math.toDegrees(Math.atan2(entityViewPos[0], -entityViewPos[2]));
        float distM = (float) Math.hypot(active.getX() - camX, active.getZ() - camZ);

        // Project creature center into normalized 0..1 screen coords for demo reticle tracking
        Matrix.multiplyMV(entityClipPos, 0, projMat, 0, entityViewPos, 0);
        if (entityClipPos[3] > 0.1f) {
            float ndcX = entityClipPos[0] / entityClipPos[3];
            float ndcY = entityClipPos[1] / entityClipPos[3];
            overlayView.demoTargetX = ndcX * 0.5f + 0.5f;
            overlayView.demoTargetY = 0.5f - ndcY * 0.5f;
            overlayView.demoTargetVisible = (Math.abs(ndcX) < 1.1f && Math.abs(ndcY) < 1.1f);
        } else {
            overlayView.demoTargetVisible = false;
        }

        overlayView.entitySpawned = active.isSpawned();
        overlayView.relYawDeg = relYaw;
        overlayView.distMeters = distM;
    }

    private void updatePlanes(ArEntity3D active, Collection<Plane> planes,
                              float camX, float camY, float camZ, float fwdX, float fwdZ) {
        // Always pick the LOWEST real floor plane below camera (so tables/sofas/beds are NEVER picked as floor!),
        // while ignoring tiny noise planes (< 0.25m^2) and stale multi-level outdoor drops (> 1.80m below camera).
        float bestFloorY = Float.MAX_VALUE;
        boolean foundFloor = false;
        float fallbackY = Float.MAX_VALUE;
        boolean foundFallback = false;
        Plane bestTable = null;
        float bestTableDist = Float.MAX_VALUE;

        for (Plane p : planes) {
            if (p.getTrackingState() != TrackingState.TRACKING) continue;
            if (p.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING) continue;
            Pose pose = p.getCenterPose();
            float py = pose.ty();
            float camH = camY - py;
            if (camH < 0.40f || camH > 1.80f) continue;

            float area = p.getExtentX() * p.getExtentZ();
            if (area >= 0.25f) {
                if (py < bestFloorY) {
                    bestFloorY = py;
                    foundFloor = true;
                }
            } else if (py < fallbackY) {
                fallbackY = py;
                foundFallback = true;
            }
        }

        boolean hasValidFloor = foundFloor || foundFallback;
        float floorY = foundFloor ? bestFloorY : fallbackY;
        if (hasValidFloor) {
            hasTrackedFloor = true;
            lastTrackedFloorY = floorY;
            debugConfig.camFloorHeightM = camY - floorY;

            for (Plane p : planes) {
                if (p.getTrackingState() != TrackingState.TRACKING) continue;
                if (p.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING) continue;
                Pose pose = p.getCenterPose();
                float heightAboveFloor = pose.ty() - floorY;
                if (heightAboveFloor >= 0.28f && heightAboveFloor <= 1.35f) {
                    float dist = (float) Math.hypot(pose.tx() - camX, pose.tz() - camZ);
                    if (dist < bestTableDist && dist < 4.5f) {
                        bestTableDist = dist;
                        bestTable = p;
                    }
                }
            }

            if (bestTable != null) {
                Pose tp = bestTable.getCenterPose();
                active.setRoomPlanes(floorY, true, tp.tx(), tp.ty(), tp.tz(),
                    bestTable.getExtentX(), bestTable.getExtentZ());
            } else {
                active.setRoomPlanes(floorY, false, 0f, 0f, 0f, 0f, 0f);
            }

            if (!active.isSpawned()) {
                active.spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, floorY);
            }
        }
    }

    private void vibrate(long ms) {
        if (vibrator == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(ms);
            }
        } catch (Throwable ignored) {
        }
    }
}
