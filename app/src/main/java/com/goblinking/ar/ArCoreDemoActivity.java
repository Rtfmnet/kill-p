package com.goblinking.ar;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Surface;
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
 * Isolated ARCore 3D + Depth API Demo Activity:
 * - 6DoF SLAM room tracking + horizontal floor & table detection
 * - Real-time 16-bit ARCore Depth Occlusion (monster physically hides behind real tables!)
 * - First-person Double-Barrel Shotgun (Двустволка) + terrifying 3D face lunge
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
    private final ArMonster3D monster = new ArMonster3D();

    private final float[] viewMat = new float[16];
    private final float[] projMat = new float[16];
    private final float[] colorCorrection = { 1f, 1f, 1f, 1f };

    private volatile boolean pendingShot = false;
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
        overlayView.setCallbacks(
            this::finish,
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
            Toast.makeText(this, "ARCore недоступний: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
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
        monster.createOnGlThread();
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

            // 1. Draw live ARCore camera background
            cameraShader.draw(frame);

            if (camera.getTrackingState() != TrackingState.TRACKING) {
                overlayView.statusText = "Сканую кімнату… поводьте телефоном";
                return;
            }

            // 2. Upload 16-bit real-time ARCore Depth Map for furniture occlusion!
            if (depthSupported) {
                cameraShader.updateDepth(frame);
            }
            overlayView.depthActive = cameraShader.hasDepth();

            // 3. Get 6DoF camera matrices & pose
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

            // 4. Inspect detected horizontal planes -> find Floor (lowest) & Table (0.30..1.25m above floor)
            updatePlanes(arSession.getAllTrackables(Plane.class), camX, camY, camZ, fwdX, fwdZ);

            // 5. Handle double-barrel shotgun firing raycast in 3D!
            boolean aiming = monster.isPlayerAimingAt(camX, camY, camZ, fwdX, fwdY, fwdZ);
            if (pendingShot) {
                pendingShot = false;
                if (monster.checkShotgunHit(camX, camY, camZ, fwdX, fwdY, fwdZ)) {
                    boolean killed = monster.takeDamage(55, camX, camZ);
                    overlayView.triggerHitConfirm();
                    if (killed) {
                        soundEngine.playWaveWin();
                        vibrate(120);
                    } else {
                        soundEngine.playSpiderSkitter();
                    }
                } else {
                    // Missed shot scares monster behind the table!
                    monster.triggerHideBehindTable(camX, camZ);
                }
            }

            // 6. Update 6DoF Monster AI (stalking, hiding behind real table, or lunging at face!)
            boolean screech = monster.update(dt, camX, camY, camZ, fwdX, fwdY, fwdZ,
                aiming, overlayView.isReloading());
            if (screech) {
                soundEngine.playHorrorScreech();
                vibrate(110);
            }

            // 7. Render 3D Monster with live Depth Occlusion + Room Light Estimation!
            monster.draw(viewMat, projMat, colorCorrection, cameraShader);

            // 8. Push live status to HUD overlay
            overlayView.aimingAtMonster = aiming;
            overlayView.tableFound = monster.hasTable;
            overlayView.monsterHp = monster.hp;
            overlayView.monsterMaxHp = monster.maxHp;
            overlayView.kills = monster.kills;
            overlayView.lungeScare = monster.lungeHitPulse;

            switch (monster.aiState) {
                case WAITING_FOR_FLOOR:
                    overlayView.statusText = "Наведіть камеру на підлогу та стіл…";
                    break;
                case STALKING:
                    overlayView.statusText = monster.hasTable ? "Звір у кімнаті! Наведи — сховається за стіл" : "Звір на підлозі! Стріляй!";
                    break;
                case HIDING_BEHIND_TABLE:
                    overlayView.statusText = "ХОВАЄТЬСЯ ЗА СТОЛОМ!";
                    break;
                case FACE_LUNGE:
                    overlayView.statusText = "СТРИБАЄ В ОБЛИЧЧЯ!";
                    break;
                case DEFEATED:
                    overlayView.statusText = "ЗБИТО! Новий звір наближається…";
                    break;
            }
        } catch (Throwable ignored) {
        }
    }

    private void updatePlanes(Collection<Plane> planes, float camX, float camY, float camZ,
                              float fwdX, float fwdZ) {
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
            if (!monster.hasFloor) {
                monster.spawnInFrontOfCamera(camX, camY, camZ, fwdX, fwdZ, lowestY);
            } else {
                monster.floorY = lowestY;
            }

            // Look for elevated horizontal furniture plane (table/chair/desk: 0.28m .. 1.35m above floor)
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
                monster.hasTable = true;
                monster.tableX = tp.tx();
                monster.tableY = tp.ty();
                monster.tableZ = tp.tz();
                monster.tableExtentX = bestTable.getExtentX();
                monster.tableExtentZ = bestTable.getExtentZ();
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
