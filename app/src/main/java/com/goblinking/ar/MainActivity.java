package com.goblinking.ar;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import com.google.ar.core.ArCoreApk;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Fullscreen portrait AR host Activity:
 * - Rear live camera preview via Camera2 + TextureView
 * - 360-degree room orientation via SensorManager (rotation vector with fallback)
 * - GameView overlay drawn on top at 60 FPS
 */
public class MainActivity extends Activity implements SensorEventListener {

    public static final String EXTRA_FORCE_2D = "force_2d";
    private static final int REQ_CAMERA = 101;

    private TextureView textureView;
    private GameView gameView;

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private Size previewSize;
    private Size[] yuvSizes;
    private final RoomVisionAnalyzer roomVision = new RoomVisionAnalyzer();

    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private Sensor accelSensor;
    private Sensor magnetSensor;
    private final float[] rotMatrix = new float[9];
    private final float[] remappedMatrix = new float[9];
    private final float[] orientAngles = new float[3];
    private final float[] accelVals = new float[3];
    private final float[] magnetVals = new float[3];
    private boolean hasAccel = false;
    private boolean hasMagnet = false;
    private boolean hasZeroYaw = false;
    private float zeroYawDeg = 0f;
    private float smoothYaw = 0f;
    private float smoothPitch = 0f;
    private boolean usingRotationVector = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Primary mode: auto-launch ARCore 3D if device supports it (unless user switched to 2D)
        boolean force2d = getIntent() != null && getIntent().getBooleanExtra(EXTRA_FORCE_2D, false);
        if (!force2d && isArCoreSupported()) {
            startActivity(new Intent(this, ArCoreDemoActivity.class));
            finish();
            return;
        }

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF1F1233);

        textureView = new TextureView(this);
        root.addView(textureView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        gameView = new GameView(this);
        gameView.setRoomVisionAnalyzer(roomVision);
        gameView.setArCoreAvailable(isArCoreSupported());
        gameView.setOnRequestCameraPermission(this::requestCameraIfNeeded);
        gameView.setOnExitApp(this::finishAffinity);
        gameView.setOnOpenArCoreDemo(() -> {
            startActivity(new Intent(this, ArCoreDemoActivity.class));
            finish();
        });
        root.addView(gameView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);

        initSensors();
        textureView.setSurfaceTextureListener(surfaceListener);
        requestCameraIfNeeded();
    }

    private boolean isArCoreSupported() {
        try {
            ArCoreApk.Availability av = ArCoreApk.getInstance().checkAvailability(this);
            return av.isSupported() || av == ArCoreApk.Availability.UNKNOWN_CHECKING;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        );
    }

    private void initSensors() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) return;

        // Prefer GAME_ROTATION_VECTOR (smooth indoors without magnetic interference)
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (rotationSensor == null) {
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        }
        if (rotationSensor != null) {
            usingRotationVector = true;
            gameView.setHasGyroSensor(true);
        } else {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            magnetSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            gameView.setHasGyroSensor(accelSensor != null && magnetSensor != null);
        }
    }

    private void requestCameraIfNeeded() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.CAMERA }, REQ_CAMERA);
        } else if (textureView.isAvailable()) {
            openCamera();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_CAMERA && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (textureView.isAvailable()) {
                openCamera();
            }
        }
    }

    private final TextureView.SurfaceTextureListener surfaceListener = new TextureView.SurfaceTextureListener() {
        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                openCamera();
            }
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            configureTransform(width, height);
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture surface) {
        }
    };

    private void startCameraThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("GoblinCameraThread");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private void stopCameraThread() {
        if (cameraThread == null) return;
        cameraThread.quitSafely();
        try {
            cameraThread.join(500);
        } catch (InterruptedException ignored) {
        }
        cameraThread = null;
        cameraHandler = null;
    }

    private void openCamera() {
        if (cameraDevice != null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;

        startCameraThread();
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) return;

        try {
            String targetId = null;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics chars = manager.getCameraCharacteristics(id);
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    targetId = id;
                    break;
                }
            }
            if (targetId == null && manager.getCameraIdList().length > 0) {
                targetId = manager.getCameraIdList()[0];
            }
            if (targetId == null) return;

            CameraCharacteristics chars = manager.getCameraCharacteristics(targetId);
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] choices = map.getOutputSizes(SurfaceTexture.class);
                previewSize = chooseOptimalSize(choices, 1280, 720);
                yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888);
            } else {
                previewSize = new Size(1280, 720);
                yuvSizes = null;
            }

            manager.openCamera(targetId, cameraStateCallback, cameraHandler);
        } catch (Throwable ignored) {
            gameView.setCameraActive(false);
        }
    }

    private Size chooseOptimalSize(Size[] choices, int targetW, int targetH) {
        if (choices == null || choices.length == 0) return new Size(1280, 720);
        Size best = choices[0];
        int bestDiff = Integer.MAX_VALUE;
        for (Size s : choices) {
            if (s.getWidth() > 1920 || s.getHeight() > 1080) continue;
            int diff = Math.abs(s.getWidth() - targetW) + Math.abs(s.getHeight() - targetH);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = s;
            }
        }
        return best;
    }

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice camera) {
            cameraDevice = camera;
            createPreviewSession();
        }

        @Override
        public void onDisconnected(CameraDevice camera) {
            camera.close();
            cameraDevice = null;
            runOnUiThread(() -> gameView.setCameraActive(false));
        }

        @Override
        public void onError(CameraDevice camera, int error) {
            camera.close();
            cameraDevice = null;
            runOnUiThread(() -> gameView.setCameraActive(false));
        }
    };

    private void createPreviewSession() {
        try {
            SurfaceTexture texture = textureView.getSurfaceTexture();
            if (texture == null || cameraDevice == null) return;
            if (previewSize != null) {
                texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                runOnUiThread(() -> configureTransform(textureView.getWidth(), textureView.getHeight()));
            }
            Surface previewSurface = new Surface(texture);
            Surface analysisSurface = roomVision.start(yuvSizes);
            final CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            req.addTarget(previewSurface);
            if (analysisSurface != null) {
                req.addTarget(analysisSurface);
            }
            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);

            List<Surface> targets = (analysisSurface != null)
                ? Arrays.asList(previewSurface, analysisSurface)
                : Collections.singletonList(previewSurface);

            cameraDevice.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession session) {
                    if (cameraDevice == null) return;
                    captureSession = session;
                    try {
                        session.setRepeatingRequest(req.build(), null, cameraHandler);
                        runOnUiThread(() -> gameView.setCameraActive(true));
                    } catch (CameraAccessException ignored) {
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session) {
                    if (analysisSurface != null) {
                        roomVision.stop();
                        createPreviewOnlySession(previewSurface);
                    } else {
                        runOnUiThread(() -> gameView.setCameraActive(false));
                    }
                }
            }, cameraHandler);
        } catch (Throwable ignored) {
            runOnUiThread(() -> gameView.setCameraActive(false));
        }
    }

    private void createPreviewOnlySession(Surface previewSurface) {
        try {
            if (cameraDevice == null) return;
            final CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            req.addTarget(previewSurface);
            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            cameraDevice.createCaptureSession(Collections.singletonList(previewSurface), new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession session) {
                    if (cameraDevice == null) return;
                    captureSession = session;
                    try {
                        session.setRepeatingRequest(req.build(), null, cameraHandler);
                        runOnUiThread(() -> gameView.setCameraActive(true));
                    } catch (CameraAccessException ignored) {
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session) {
                    runOnUiThread(() -> gameView.setCameraActive(false));
                }
            }, cameraHandler);
        } catch (Throwable ignored) {
            runOnUiThread(() -> gameView.setCameraActive(false));
        }
    }

    private void configureTransform(int viewWidth, int viewHeight) {
        if (textureView == null || previewSize == null || viewWidth <= 0 || viewHeight <= 0) return;
        // Portrait sensor preview is rotated 90 degrees relative to upright screen
        float bufW = previewSize.getHeight();
        float bufH = previewSize.getWidth();
        float scaleX = (float) viewWidth / bufW;
        float scaleY = (float) viewHeight / bufH;
        float scale = Math.max(scaleX, scaleY);
        float finalW = bufW * scale;
        float finalH = bufH * scale;
        Matrix matrix = new Matrix();
        matrix.setScale(finalW / viewWidth, finalH / viewHeight, viewWidth * 0.5f, viewHeight * 0.5f);
        textureView.setTransform(matrix);
    }

    private void closeCamera() {
        try {
            if (captureSession != null) {
                captureSession.close();
                captureSession = null;
            }
            if (cameraDevice != null) {
                cameraDevice.close();
                cameraDevice = null;
            }
        } catch (Throwable ignored) {
        }
        roomVision.stop();
        if (gameView != null) {
            gameView.setCameraActive(false);
        }
        stopCameraThread();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        if (sensorManager != null) {
            if (usingRotationVector && rotationSensor != null) {
                sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME);
            } else {
                if (accelSensor != null) {
                    sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME);
                }
                if (magnetSensor != null) {
                    sensorManager.registerListener(this, magnetSensor, SensorManager.SENSOR_DELAY_GAME);
                }
            }
        }
        if (textureView != null && textureView.isAvailable()
            && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        closeCamera();
    }

    @Override
    public void onBackPressed() {
        if (gameView != null && !gameView.isOnTitle()) {
            gameView.returnToTitle();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (gameView != null) {
            gameView.release();
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_GAME_ROTATION_VECTOR
            || event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotMatrix, event.values);
            applyRotationMatrix();
        } else if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, accelVals, 0, 3);
            hasAccel = true;
            if (hasMagnet && SensorManager.getRotationMatrix(rotMatrix, null, accelVals, magnetVals)) {
                applyRotationMatrix();
            }
        } else if (event.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, magnetVals, 0, 3);
            hasMagnet = true;
            if (hasAccel && SensorManager.getRotationMatrix(rotMatrix, null, accelVals, magnetVals)) {
                applyRotationMatrix();
            }
        }
    }

    private void applyRotationMatrix() {
        // Remap for portrait upright phone viewing through the rear camera!
        SensorManager.remapCoordinateSystem(rotMatrix, SensorManager.AXIS_X, SensorManager.AXIS_Z, remappedMatrix);
        SensorManager.getOrientation(remappedMatrix, orientAngles);

        float rawYaw = (float) Math.toDegrees(orientAngles[0]);
        float rawPitch = (float) -Math.toDegrees(orientAngles[1]);

        if (!hasZeroYaw) {
            zeroYawDeg = rawYaw;
            smoothYaw = 0f;
            smoothPitch = rawPitch;
            hasZeroYaw = true;
        }

        float relYaw = GameState.normalizeAngle(rawYaw - zeroYawDeg);
        smoothYaw = GameState.lerpAngle(smoothYaw, relYaw, 0.28f);
        smoothPitch += (rawPitch - smoothPitch) * 0.25f;

        gameView.updateOrientation(smoothYaw, smoothPitch);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
