package com.goblinking.ar;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.View;
import android.view.WindowManager;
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
import java.util.Collection;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Primary ARCore 3D + Depth API Game Activity (auto-launched on ARCore-capable phones):
 * - 6DoF SLAM room tracking + horizontal floor & table detection (with 4s auto-spawn fallback)
 * - Real-time 16-bit ARCore Depth Occlusion (entities physically hide behind real tables!)
 * - 2 full 3D personas: Павук 3D (ArMonster3D) & Кібер-Око 3D (ArDrone3D)
 * - Double-Barrel Shotgun (Двустволка) + seamless fallback/switch to 2D Goblin King mode
 */
public class ArCoreDemoActivity extends Activity implements GLSurfaceView.Renderer {

    private static final int REQ_CAMERA = 202;

    private GLSurfaceView glSurfaceView;
    private ArDemoOverlayView overlayView;
    private SoundEngine soundEngine;
    private Vibrator vibrator;

    private Session arSession;
    private boolean installRequested = false;
    private boolean depthSupported = false;
    private int viewportWidth = 1;
    private int viewportHeight = 1;
    private boolean viewportChanged = false;

    private final ArCoreCameraShader cameraShader = new ArCoreCameraShader();
    private final ArEntity3D[] entities = new ArEntity3D[] {
        new ArMonster3D(),
        new ArDrone3D()
    };
    private volatile int activeEntityIdx = 0;

    private final float[] viewMat = new float[16];
    private final float[] projMat = new float[16];
    private final float[] colorCorrection = { 1f, 1f, 1f, 1f };

    private volatile boolean pendingShot = false;
    private volatile boolean pendingRespawn = false;
    private float trackingElapsedSec = 0f;
    private long lastFrameNs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        soundEngine = new SoundEngine();
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);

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
        overlayView.entityName = entities[activeEntityIdx].getDisplayName();
        overlayView.setCallbacks(
            this::finishAffinity,
            this::switchTo2dFallback,
            () -> {
                activeEntityIdx = (activeEntityIdx + 1) % entities.length;
                overlayView.entityName = entities[activeEntityIdx].getDisplayName();
                pendingRespawn = true;
                if (activeEntityIdx == 0) soundEngine.playSpiderSkitter();
                else soundEngine.playRadarPing();
                vibrate(20);
            },
            () -> {
                pendingShot = true;
                soundEngine.playShotgunBlast();
                vibrate(65);
            },
            () -> soundEngine.playShotgunReload()
        );
        root.addView(overlayView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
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
                config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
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
            // Graceful fallback to 2D Goblin King if ARCore install declined or unsupported
            Toast.makeText(this, "Перемикаю на 2D режим…", Toast.LENGTH_SHORT).show();
            switchTo2dFallback();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_CAMERA && (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED)) {
            switchTo2dFallback();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (arSession != null) {
            glSurfaceView.onPause();
            arSession.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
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
                overlayView.statusText = "Сканую кімнату… поводьте телефоном";
                return;
            }

            trackingElapsedSec += dt;
            if (depthSupported) {
                cameraShader.updateDepth(frame);
            }
            overlayView.depthActive = cameraShader.hasDepth();

            camera.getViewMatrix(viewMat, 0);
            camera.getProjectionMatrix(projMat, 0, 0.08f, 30.0f);
            frame.getLightEstimate().getColorCorrection(colorCorrection, 0);

            Pose camPose = camera.getPose();
            float camX = camPose.tx();
            float camY = camPose.ty();
            float camZ = camPose.tz();
            float[] zAxis = camPose.getZAxis();
            float fwdX = -zAxis[0];
            float fwdY = -zAxis[1];
            float fwdZ = -zAxis[2];

            ArEntity3D active = entities[activeEntityIdx];
            updatePlanes(active, arSession.getAllTrackables(Plane.class), camX, camY, camZ, fwdX, fwdZ);

            // Auto-spawn fallback after 4s in dark/low-texture rooms so player never waits forever!
            if (pendingRespawn || (!active.isSpawned() && trackingElapsedSec > 4.0f)) {
                pendingRespawn = false;
                active.spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, camY - 1.10f);
            }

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
                } else {
                    active.triggerHideBehindTable(camX, camZ);
                }
            }

            boolean alertAudio = active.update(dt, camX, camY, camZ, fwdX, fwdY, fwdZ,
                aiming, overlayView.isReloading());
            if (alertAudio) {
                if (activeEntityIdx == 0) soundEngine.playHorrorScreech();
                else soundEngine.playRadarPing();
                vibrate(110);
            }

            active.draw(viewMat, projMat, colorCorrection, cameraShader);

            overlayView.aimingAtMonster = aiming;
            overlayView.tableFound = active.hasTable();
            overlayView.monsterHp = active.getHp();
            overlayView.monsterMaxHp = active.getMaxHp();
            overlayView.kills = active.getKills();
            overlayView.lungeScare = active.getLungeScare();
            overlayView.statusText = active.getStatusText();
        } catch (Throwable ignored) {
        }
    }

    private void updatePlanes(ArEntity3D active, Collection<Plane> planes,
                              float camX, float camY, float camZ, float fwdX, float fwdZ) {
        float lowestY = Float.MAX_VALUE;
        boolean foundFloor = false;
        Plane bestTable = null;
        float bestTableDist = Float.MAX_VALUE;

        for (Plane p : planes) {
            if (p.getTrackingState() != TrackingState.TRACKING) continue;
            if (p.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING) continue;
            float py = p.getCenterPose().ty();
            if (py < lowestY) {
                lowestY = py;
                foundFloor = true;
            }
        }

        if (foundFloor) {
            for (Plane p : planes) {
                if (p.getTrackingState() != TrackingState.TRACKING) continue;
                if (p.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING) continue;
                Pose pose = p.getCenterPose();
                float heightAboveFloor = pose.ty() - lowestY;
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
                active.setRoomPlanes(lowestY, true, tp.tx(), tp.ty(), tp.tz(),
                    bestTable.getExtentX(), bestTable.getExtentZ());
            } else {
                active.setRoomPlanes(lowestY, false, 0f, 0f, 0f, 0f, 0f);
            }

            if (!active.isSpawned()) {
                active.spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, lowestY);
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
