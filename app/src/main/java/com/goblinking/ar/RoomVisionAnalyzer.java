package com.goblinking.ar;

import android.graphics.ImageFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;
import java.nio.ByteBuffer;

/**
 * Lightweight real-time Camera2 YUV_420_888 analyzer running on a dedicated background thread.
 * Extracts ambient room brightness, color warmth (white balance), and dominant horizontal/vertical
 * edges (furniture ledges & cabinet/door edges) without stalling the camera preview.
 */
public class RoomVisionAnalyzer {

    public static class RoomContext {
        public float ambientLight = 0.65f;      // 0.08 (very dark) .. 1.0 (bright)
        public float warmth = 0.0f;             // -1.0 (cool blue) .. +1.0 (warm yellow)
        public float ledgeScreenY = 0.62f;      // normalized portrait Y of strongest horizontal ledge
        public float ledgeConfidence = 0.0f;    // 0..1
        public float vertEdgeScreenX = 0.25f;   // normalized portrait X of strongest vertical edge
        public float vertEdgeConfidence = 0.0f; // 0..1
        public float playerTurnSpeed = 0.0f;    // deg/sec angular velocity from gyro
        public boolean cameraFeedActive = false;
    }

    private static final long MIN_INTERVAL_MS = 120L;

    private ImageReader imageReader;
    private HandlerThread analysisThread;
    private Handler analysisHandler;
    private long lastAnalyzeMs = 0L;

    private volatile float smoothLight = 0.65f;
    private volatile float smoothWarmth = 0.0f;
    private volatile float smoothLedgeY = 0.62f;
    private volatile float smoothLedgeConf = 0.0f;
    private volatile float smoothVertX = 0.25f;
    private volatile float smoothVertConf = 0.0f;
    private volatile boolean active = false;

    public Surface start(Size[] supportedYuvSizes) {
        stop();
        Size chosen = chooseSmallSize(supportedYuvSizes);
        try {
            analysisThread = new HandlerThread("RoomVisionThread");
            analysisThread.start();
            analysisHandler = new Handler(analysisThread.getLooper());

            imageReader = ImageReader.newInstance(
                chosen.getWidth(), chosen.getHeight(), ImageFormat.YUV_420_888, 2);
            imageReader.setOnImageAvailableListener(reader -> {
                try (Image image = reader.acquireLatestImage()) {
                    if (image == null) return;
                    long now = System.currentTimeMillis();
                    if (now - lastAnalyzeMs < MIN_INTERVAL_MS) return;
                    lastAnalyzeMs = now;
                    analyzeFrame(image);
                } catch (Throwable ignored) {
                }
            }, analysisHandler);
            return imageReader.getSurface();
        } catch (Throwable ignored) {
            stop();
            return null;
        }
    }

    public void stop() {
        active = false;
        try {
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (analysisThread != null) {
                analysisThread.quitSafely();
                analysisThread.join(300);
                analysisThread = null;
                analysisHandler = null;
            }
        } catch (Throwable ignored) {
        }
    }

    public void copyTo(RoomContext out) {
        out.ambientLight = smoothLight;
        out.warmth = smoothWarmth;
        out.ledgeScreenY = smoothLedgeY;
        out.ledgeConfidence = smoothLedgeConf;
        out.vertEdgeScreenX = smoothVertX;
        out.vertEdgeConfidence = smoothVertConf;
        out.cameraFeedActive = active;
    }

    private Size chooseSmallSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return new Size(320, 240);
        Size best = sizes[0];
        int bestDiff = Integer.MAX_VALUE;
        for (Size s : sizes) {
            int w = s.getWidth();
            int h = s.getHeight();
            if (w < 160 || h < 120) continue;
            int diff = Math.abs(w - 320) + Math.abs(h - 240);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = s;
            }
        }
        return best;
    }

    private void analyzeFrame(Image image) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length < 3) return;

        int w = image.getWidth();
        int h = image.getHeight();
        Image.Plane yPlane = planes[0];
        ByteBuffer yBuf = yPlane.getBuffer();
        int yRowStride = yPlane.getRowStride();
        int yPixStride = yPlane.getPixelStride();
        int yLimit = yBuf.limit();

        // Sample 24x18 grid in sensor landscape coordinates (x = portrait Y, y = inverted portrait X)
        int cols = 24;
        int rows = 18;
        int stepX = Math.max(1, w / cols);
        int stepY = Math.max(1, h / rows);

        int[][] grid = new int[rows][cols];
        long lumaSum = 0L;
        int count = 0;

        for (int r = 0; r < rows; r++) {
            int sy = Math.min(h - 1, r * stepY + stepY / 2);
            int rowBase = sy * yRowStride;
            for (int c = 0; c < cols; c++) {
                int sx = Math.min(w - 1, c * stepX + stepX / 2);
                int idx = rowBase + sx * yPixStride;
                int lum = (idx >= 0 && idx < yLimit) ? (yBuf.get(idx) & 0xFF) : 128;
                grid[r][c] = lum;
                lumaSum += lum;
                count++;
            }
        }

        float normLight = count > 0 ? Math.max(0.08f, Math.min(1.0f, (lumaSum / (float) count) / 225f)) : 0.65f;

        // Estimate room color temperature from U and V chroma planes (V > U = warm, U > V = cool)
        Image.Plane uPlane = planes[1];
        Image.Plane vPlane = planes[2];
        ByteBuffer uBuf = uPlane.getBuffer();
        ByteBuffer vBuf = vPlane.getBuffer();
        int uvW = w / 2;
        int uvH = h / 2;
        int uRowStride = uPlane.getRowStride();
        int uPixStride = uPlane.getPixelStride();
        int vRowStride = vPlane.getRowStride();
        int vPixStride = vPlane.getPixelStride();
        int uLimit = uBuf.limit();
        int vLimit = vBuf.limit();

        long uSum = 0L;
        long vSum = 0L;
        int uvCount = 0;
        int uvStepX = Math.max(1, uvW / 10);
        int uvStepY = Math.max(1, uvH / 8);
        for (int y = 0; y < uvH; y += uvStepY) {
            for (int x = 0; x < uvW; x += uvStepX) {
                int ui = y * uRowStride + x * uPixStride;
                int vi = y * vRowStride + x * vPixStride;
                if (ui >= 0 && ui < uLimit && vi >= 0 && vi < vLimit) {
                    uSum += (uBuf.get(ui) & 0xFF);
                    vSum += (vBuf.get(vi) & 0xFF);
                    uvCount++;
                }
            }
        }
        float rawWarmth = 0f;
        if (uvCount > 0) {
            float avgU = uSum / (float) uvCount;
            float avgV = vSum / (float) uvCount;
            rawWarmth = Math.max(-1f, Math.min(1f, (avgV - avgU) / 28f));
        }

        // In portrait orientation (90 deg rotated rear camera):
        //   sensor X (c: 0..cols-1) -> portrait Y (top..bottom)
        //   sensor Y (r: 0..rows-1) -> portrait X (right..left)
        // Horizontal ledge in portrait = strong gradient along sensor X (column c vs c-1)
        float bestHorizScore = 0f;
        int bestHorizCol = (int) (cols * 0.62f);
        for (int c = (int) (cols * 0.34f); c < (int) (cols * 0.84f); c++) {
            float edgeSum = 0f;
            for (int r = 2; r < rows - 2; r++) {
                edgeSum += Math.abs(grid[r][c] - grid[r][c - 1]);
            }
            float avgEdge = edgeSum / (rows - 4);
            if (avgEdge > bestHorizScore) {
                bestHorizScore = avgEdge;
                bestHorizCol = c;
            }
        }
        float ledgeY = (bestHorizCol + 0.5f) / (float) cols;
        float ledgeConf = Math.max(0f, Math.min(1f, (bestHorizScore - 14f) / 38f));

        // Vertical edge in portrait (doorframe / wardrobe edge) = strong gradient along sensor Y (row r vs r-1)
        float bestVertScore = 0f;
        int bestVertRow = rows / 4;
        for (int r = 2; r < rows - 2; r++) {
            float edgeSum = 0f;
            for (int c = 2; c < cols - 2; c++) {
                edgeSum += Math.abs(grid[r][c] - grid[r - 1][c]);
            }
            float avgEdge = edgeSum / (cols - 4);
            if (avgEdge > bestVertScore) {
                bestVertScore = avgEdge;
                bestVertRow = r;
            }
        }
        float vertX = 1.0f - ((bestVertRow + 0.5f) / (float) rows);
        float vertConf = Math.max(0f, Math.min(1f, (bestVertScore - 16f) / 40f));

        // Smooth exponential filter for jitter-free presence
        smoothLight += (normLight - smoothLight) * 0.22f;
        smoothWarmth += (rawWarmth - smoothWarmth) * 0.18f;
        if (ledgeConf > 0.25f) {
            smoothLedgeY += (ledgeY - smoothLedgeY) * 0.18f;
        }
        smoothLedgeConf += (ledgeConf - smoothLedgeConf) * 0.20f;
        if (vertConf > 0.25f) {
            smoothVertX += (vertX - smoothVertX) * 0.18f;
        }
        smoothVertConf += (vertConf - smoothVertConf) * 0.20f;
        active = true;
    }
}
