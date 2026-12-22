package com.goblinking.ar;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import com.google.ar.core.Frame;
import com.google.ar.core.Plane;
import com.google.ar.core.Pose;
import com.google.ar.core.TrackingState;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collection;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Records real ARCore sessions to Downloads/GoblinRec/<YYYY-MM-DD_HH-mm_name>/ via MediaStore (Android 10+):
 *   - manifest.json  { zone, depthW, depthH, fps, frames, floorY, jpegW, jpegH }
 *   - poses.csv      idx,ts_s,camX..camZ,fwdX..fwdZ,view0..15,proj0..15,uv0..7,cc0..3
 *   - depth.bin      tightly packed uint16 LE millimeters (N * depthH * depthW * 2 bytes)
 *   - planes.json    snapshots every 0.5 s: ts_s, type (FLOOR/TABLE/WALL), center, axes, halfX, halfZ
 *   - frames/NNNN.jpg (480x640 JPEG encoded on a background thread at ~12 fps)
 *
 * Matches tools/sim/CONTRACT.md section 4 with zero extra Android permissions on Android 10+.
 */
public final class ArSessionRecorder {

    private static final String DEFAULT_ZONE_NAME = "zone";

    private static final int TARGET_FPS = 12;
    private static final long MIN_INTERVAL_NS = 1_000_000_000L / TARGET_FPS;
    private static final int JPEG_W = 480;
    private static final int JPEG_H = 640;
    private static final int JPEG_QUALITY = 78;
    private static final float PLANE_SNAPSHOT_INTERVAL_S = 0.5f;
    private static final int MAX_QUEUE_SIZE = 4;

    private final Context appContext;
    private final ContentResolver resolver;
    private final ArrayBlockingQueue<RecFrame> queue = new ArrayBlockingQueue<>(MAX_QUEUE_SIZE);
    private volatile boolean recording = false;
    private ExecutorService executor;

    // Session state owned by GL thread while recording
    private String activeZone = DEFAULT_ZONE_NAME;
    private String sessionFolder = "";
    private long startNs = 0L;
    private long lastCaptureNs = 0L;
    private float lastPlaneSnapshotSec = -10f;
    private int capturedFrames = 0;
    private int lockedDepthW = 0;
    private int lockedDepthH = 0;
    private float lastFloorY = -1.0f;
    private boolean hasFloorY = false;

    // Background-writer state owned by executor thread
    private Uri posesUri;
    private Uri depthUri;
    private Uri planesUri;
    private Uri manifestUri;
    private OutputStream posesOut;
    private OutputStream depthOut;
    private final StringBuilder planesJson = new StringBuilder(4096);
    private int planesEntries = 0;
    private int writtenFrames = 0;
    private final byte[] nv21Buf = new byte[JPEG_W * JPEG_H * 3 / 2];

    // Reusable temp arrays on GL thread
    private final float[] tmpPos = new float[3];
    private final float[] tmpAxis = new float[3];

    private static final class RecFrame {
        int idx;
        float tsSec;
        float camX, camY, camZ;
        float fwdX, fwdY, fwdZ;
        float[] viewMat = new float[16];
        float[] projMat = new float[16];
        float[] uvCorners = new float[8];
        float[] colorCorr = new float[4];
        byte[] depthBytes;
        int depthW;
        int depthH;
        // Raw YUV_420_888 copy for background resize/rotate -> 480x640 JPEG
        int imgW;
        int imgH;
        byte[] yBytes;
        int yRowStride;
        byte[] uBytes;
        int uRowStride;
        int uPixelStride;
        byte[] vBytes;
        int vRowStride;
        int vPixelStride;
        boolean rotate90Cw;
        String planesSnapshotChunk;
    }

    public ArSessionRecorder(Context context) {
        this.appContext = context.getApplicationContext();
        this.resolver = this.appContext.getContentResolver();
    }

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }

    public boolean isRecording() {
        return recording;
    }

    public static String sanitizeName(String raw) {
        if (raw == null) return DEFAULT_ZONE_NAME;
        String cleaned = raw.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        cleaned = cleaned.replaceAll("_+", "_").replaceAll("^_+|_+$", "");
        if (cleaned.isEmpty()) return DEFAULT_ZONE_NAME;
        if (cleaned.length() > 32) {
            cleaned = cleaned.substring(0, 32).replaceAll("_+$", "");
            if (cleaned.isEmpty()) return DEFAULT_ZONE_NAME;
        }
        return cleaned;
    }

    public synchronized boolean start(String rawName, ArDebugConfig cfg) {
        if (!isSupported()) {
            if (cfg != null) cfg.recStatus = "Android 10+ only";
            return false;
        }
        if (recording) return true;

        activeZone = sanitizeName(rawName);
        String ts = new SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(new Date());
        sessionFolder = ts + "_" + activeZone;
        startNs = System.nanoTime();
        lastCaptureNs = 0L;
        lastPlaneSnapshotSec = -10f;
        capturedFrames = 0;
        lockedDepthW = 0;
        lockedDepthH = 0;
        hasFloorY = false;
        lastFloorY = -1.0f;
        writtenFrames = 0;
        planesEntries = 0;
        planesJson.setLength(0);
        planesJson.append("[\n");
        queue.clear();

        if (!openSessionStreams()) {
            if (cfg != null) cfg.recStatus = "MediaStore error";
            closeSessionStreams(false);
            return false;
        }

        recording = true;
        if (cfg != null) {
            cfg.recActive = true;
            cfg.recFrames = 0;
            cfg.recElapsedSec = 0f;
            cfg.recStatus = "REC " + activeZone;
        }

        executor = Executors.newSingleThreadExecutor();
        executor.execute(this::writerLoop);
        return true;
    }

    public synchronized void stop(ArDebugConfig cfg) {
        if (!recording && executor == null) {
            if (cfg != null) cfg.recActive = false;
            return;
        }
        recording = false;
        if (cfg != null) {
            cfg.recActive = false;
            cfg.recStatus = "Saving...";
        }

        final ExecutorService execToStop = executor;
        executor = null;
        if (execToStop != null) {
            execToStop.execute(() -> {
                drainQueue();
                closeSessionStreams(true);
                if (cfg != null) {
                    cfg.recStatus = "Saved " + writtenFrames + "f";
                    cfg.recFrames = writtenFrames;
                }
            });
            execToStop.shutdown();
        } else {
            closeSessionStreams(true);
            if (cfg != null) {
                cfg.recStatus = "Saved " + writtenFrames + "f";
            }
        }
    }

    /** Called on shutdown (onDestroy) to flush cleanly without racing the writer thread. */
    public synchronized void stopNow(ArDebugConfig cfg) {
        if (!recording && executor == null) return;
        recording = false;
        if (cfg != null) cfg.recActive = false;
        ExecutorService execToStop = executor;
        executor = null;
        if (execToStop != null) {
            execToStop.execute(() -> {
                drainQueue();
                closeSessionStreams(true);
                if (cfg != null) {
                    cfg.recStatus = "Saved " + writtenFrames + "f";
                    cfg.recFrames = writtenFrames;
                }
            });
            execToStop.shutdown();
            try {
                execToStop.awaitTermination(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Called on GL thread each tracked frame. Captures at ~12 fps and hands off to the background writer.
     */
    public void onFrame(Frame frame,
                        float camX, float camY, float camZ,
                        float fwdX, float fwdY, float fwdZ,
                        float[] viewMat, float[] projMat,
                        float[] colorCorr,
                        ArCoreCameraShader cameraShader,
                        Collection<Plane> planes,
                        ArDebugConfig cfg) {
        if (!recording || frame == null || cameraShader == null || !cameraShader.hasDepth()) {
            return;
        }
        long nowNs = System.nanoTime();
        float elapsedSec = (nowNs - startNs) / 1_000_000_000f;
        if (cfg != null) {
            cfg.recElapsedSec = elapsedSec;
        }
        if (lastCaptureNs != 0L && (nowNs - lastCaptureNs) < MIN_INTERVAL_NS) {
            return;
        }
        if (queue.remainingCapacity() == 0) {
            return; // Backpressure: never block the GL thread
        }

        int dw = cameraShader.getDepthWidth();
        int dh = cameraShader.getDepthHeight();
        if (dw <= 0 || dh <= 0) return;
        if (lockedDepthW == 0) {
            lockedDepthW = dw;
            lockedDepthH = dh;
        } else if (dw != lockedDepthW || dh != lockedDepthH) {
            return; // Keep depth.bin strictly uniform
        }

        byte[] depthCopy = new byte[dw * dh * 2];
        if (!cameraShader.copyCpuDepthBytes(depthCopy)) {
            return;
        }

        RecFrame rf = new RecFrame();
        try (Image camImg = frame.acquireCameraImage()) {
            if (camImg.getFormat() != ImageFormat.YUV_420_888) {
                return;
            }
            Image.Plane[] imgPlanes = camImg.getPlanes();
            if (imgPlanes == null || imgPlanes.length < 3) {
                return;
            }
            rf.imgW = camImg.getWidth();
            rf.imgH = camImg.getHeight();
            rf.rotate90Cw = (rf.imgW > rf.imgH);

            rf.yRowStride = imgPlanes[0].getRowStride();
            rf.yBytes = copyBuffer(imgPlanes[0].getBuffer());

            rf.uRowStride = imgPlanes[1].getRowStride();
            rf.uPixelStride = imgPlanes[1].getPixelStride();
            rf.uBytes = copyBuffer(imgPlanes[1].getBuffer());

            rf.vRowStride = imgPlanes[2].getRowStride();
            rf.vPixelStride = imgPlanes[2].getPixelStride();
            rf.vBytes = copyBuffer(imgPlanes[2].getBuffer());
        } catch (Throwable ignored) {
            return; // Camera image temporarily unavailable; skip cleanly to keep indices aligned
        }

        rf.idx = capturedFrames;
        rf.tsSec = elapsedSec;
        rf.camX = camX;
        rf.camY = camY;
        rf.camZ = camZ;
        rf.fwdX = fwdX;
        rf.fwdY = fwdY;
        rf.fwdZ = fwdZ;
        System.arraycopy(viewMat, 0, rf.viewMat, 0, 16);
        System.arraycopy(projMat, 0, rf.projMat, 0, 16);
        float[] uv = cameraShader.getDepthUvCorners(cfg);
        System.arraycopy(uv, 0, rf.uvCorners, 0, 8);
        System.arraycopy(colorCorr, 0, rf.colorCorr, 0, 4);
        rf.depthBytes = depthCopy;
        rf.depthW = dw;
        rf.depthH = dh;

        if (elapsedSec - lastPlaneSnapshotSec >= PLANE_SNAPSHOT_INTERVAL_S) {
            lastPlaneSnapshotSec = elapsedSec;
            rf.planesSnapshotChunk = buildPlanesSnapshot(elapsedSec, planes);
        }

        if (queue.offer(rf)) {
            capturedFrames++;
            lastCaptureNs = nowNs;
            if (cfg != null) {
                cfg.recFrames = capturedFrames;
            }
        }
    }

    private byte[] copyBuffer(ByteBuffer buf) {
        buf.rewind();
        byte[] out = new byte[buf.remaining()];
        buf.get(out);
        buf.rewind();
        return out;
    }

    private String buildPlanesSnapshot(float tsSec, Collection<Plane> planes) {
        if (planes == null || planes.isEmpty()) return null;

        float lowestY = Float.MAX_VALUE;
        boolean foundFloor = false;
        Plane floorPlane = null;
        for (Plane p : planes) {
            if (p.getTrackingState() != TrackingState.TRACKING) continue;
            if (p.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING) continue;
            float py = p.getCenterPose().ty();
            if (py < lowestY) {
                lowestY = py;
                floorPlane = p;
                foundFloor = true;
            }
        }
        if (foundFloor) {
            lastFloorY = lowestY;
            hasFloorY = true;
        }

        StringBuilder sb = new StringBuilder(1024);
        if (floorPlane != null) {
            appendPlaneObj(sb, tsSec, "FLOOR", floorPlane);
        }
        for (Plane p : planes) {
            if (p.getTrackingState() != TrackingState.TRACKING) continue;
            if (p == floorPlane) continue;
            Plane.Type type = p.getType();
            if (type == Plane.Type.VERTICAL) {
                appendPlaneObj(sb, tsSec, "WALL", p);
            } else if (type == Plane.Type.HORIZONTAL_UPWARD_FACING && foundFloor) {
                float h = p.getCenterPose().ty() - lowestY;
                if (h >= 0.28f && h <= 1.35f) {
                    appendPlaneObj(sb, tsSec, "TABLE", p);
                }
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private void appendPlaneObj(StringBuilder sb, float tsSec, String type, Plane p) {
        Pose pose = p.getCenterPose();
        pose.getTranslation(tmpPos, 0);
        if (sb.length() > 0) sb.append(",\n");
        sb.append(String.format(Locale.US,
            "  {\"ts_s\":%.3f,\"type\":\"%s\",\"center\":[%.5f,%.5f,%.5f],\"axes\":[",
            tsSec, type, tmpPos[0], tmpPos[1], tmpPos[2]));
        for (int axis = 0; axis < 3; axis++) {
            pose.getTransformedAxis(axis, 1f, tmpAxis, 0);
            if (axis > 0) sb.append(',');
            sb.append(String.format(Locale.US, "%.5f,%.5f,%.5f", tmpAxis[0], tmpAxis[1], tmpAxis[2]));
        }
        sb.append(String.format(Locale.US, "],\"halfX\":%.4f,\"halfZ\":%.4f}",
            p.getExtentX() * 0.5f, p.getExtentZ() * 0.5f));
    }

    private void writerLoop() {
        while (recording || !queue.isEmpty()) {
            try {
                RecFrame rf = queue.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (rf != null) {
                    writeFrame(rf);
                }
            } catch (InterruptedException ignored) {
                break;
            }
        }
    }

    private void drainQueue() {
        RecFrame rf;
        while ((rf = queue.poll()) != null) {
            writeFrame(rf);
        }
    }

    private void writeFrame(RecFrame rf) {
        try {
            if (posesOut != null) {
                StringBuilder line = new StringBuilder(512);
                line.append(rf.idx).append(',').append(String.format(Locale.US, "%.5f", rf.tsSec));
                line.append(',').append(String.format(Locale.US, "%.5f,%.5f,%.5f", rf.camX, rf.camY, rf.camZ));
                line.append(',').append(String.format(Locale.US, "%.5f,%.5f,%.5f", rf.fwdX, rf.fwdY, rf.fwdZ));
                for (int i = 0; i < 16; i++) line.append(',').append(String.format(Locale.US, "%.6f", rf.viewMat[i]));
                for (int i = 0; i < 16; i++) line.append(',').append(String.format(Locale.US, "%.6f", rf.projMat[i]));
                for (int i = 0; i < 8; i++) line.append(',').append(String.format(Locale.US, "%.5f", rf.uvCorners[i]));
                for (int i = 0; i < 4; i++) line.append(',').append(String.format(Locale.US, "%.4f", rf.colorCorr[i]));
                line.append('\n');
                posesOut.write(line.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (depthOut != null) {
                depthOut.write(rf.depthBytes);
            }
            if (rf.planesSnapshotChunk != null) {
                if (planesEntries > 0) planesJson.append(",\n");
                planesJson.append(rf.planesSnapshotChunk);
                planesEntries++;
            }
            writeJpegFrame(rf);
            writtenFrames++;
        } catch (IOException ignored) {
            recording = false;
        }
    }

    private void writeJpegFrame(RecFrame rf) throws IOException {
        packNv21Resized(rf, nv21Buf);
        String name = String.format(Locale.US, "%04d.jpg", rf.idx);
        String relDir = Environment.DIRECTORY_DOWNLOADS + "/GoblinRec/" + sessionFolder + "/frames";
        Uri jpgUri = insertDownload(relDir, name, "image/jpeg");
        if (jpgUri == null) return;
        try (OutputStream out = resolver.openOutputStream(jpgUri)) {
            if (out != null) {
                YuvImage yuv = new YuvImage(nv21Buf, ImageFormat.NV21, JPEG_W, JPEG_H, null);
                yuv.compressToJpeg(new Rect(0, 0, JPEG_W, JPEG_H), JPEG_QUALITY, out);
                out.flush();
            }
        } finally {
            markNotPending(jpgUri);
        }
    }

    /**
     * Converts arbitrary YUV_420_888 plane layouts (respecting row/pixel strides)
     * directly into a 480x640 NV21 buffer, rotating 90 deg CW when camera image is landscape.
     */
    private static void packNv21Resized(RecFrame rf, byte[] dst) {
        final int srcW = rf.imgW;
        final int srcH = rf.imgH;
        final int yLen = rf.yBytes.length;
        final int uLen = rf.uBytes.length;
        final int vLen = rf.vBytes.length;
        final int maxSx = srcW - 1;
        final int maxSy = srcH - 1;
        final int maxCsx = (srcW >> 1) - 1;
        final int maxCsy = (srcH >> 1) - 1;

        final boolean rot = rf.rotate90Cw;
        for (int dy = 0; dy < JPEG_H; dy++) {
            int rowOff = dy * JPEG_W;
            if (rot) {
                int sx = (dy * srcW) / JPEG_H;
                if (sx > maxSx) sx = maxSx;
                for (int dx = 0; dx < JPEG_W; dx++) {
                    int sy = ((JPEG_W - 1 - dx) * srcH) / JPEG_W;
                    if (sy > maxSy) sy = maxSy;
                    int si = sy * rf.yRowStride + sx;
                    dst[rowOff + dx] = (si >= 0 && si < yLen) ? rf.yBytes[si] : 0;
                }
            } else {
                int sy = (dy * srcH) / JPEG_H;
                if (sy > maxSy) sy = maxSy;
                int sRow = sy * rf.yRowStride;
                for (int dx = 0; dx < JPEG_W; dx++) {
                    int sx = (dx * srcW) / JPEG_W;
                    if (sx > maxSx) sx = maxSx;
                    int si = sRow + sx;
                    dst[rowOff + dx] = (si >= 0 && si < yLen) ? rf.yBytes[si] : 0;
                }
            }
        }

        final int uvBase = JPEG_W * JPEG_H;
        final int halfW = JPEG_W >> 1;
        final int halfH = JPEG_H >> 1;
        for (int cy = 0; cy < halfH; cy++) {
            int dy = cy << 1;
            int outRow = uvBase + dy * halfW;
            for (int cx = 0; cx < halfW; cx++) {
                int dx = cx << 1;
                int sx, sy;
                if (rot) {
                    sx = (dy * srcW) / JPEG_H;
                    sy = ((JPEG_W - 1 - dx) * srcH) / JPEG_W;
                } else {
                    sx = (dx * srcW) / JPEG_W;
                    sy = (dy * srcH) / JPEG_H;
                }
                int csx = sx >> 1;
                int csy = sy >> 1;
                if (csx < 0) csx = 0; else if (csx > maxCsx) csx = maxCsx;
                if (csy < 0) csy = 0; else if (csy > maxCsy) csy = maxCsy;

                int vi = csy * rf.vRowStride + csx * rf.vPixelStride;
                int ui = csy * rf.uRowStride + csx * rf.uPixelStride;
                int di = outRow + (cx << 1);
                dst[di] = (vi >= 0 && vi < vLen) ? rf.vBytes[vi] : (byte) 128;
                dst[di + 1] = (ui >= 0 && ui < uLen) ? rf.uBytes[ui] : (byte) 128;
            }
        }
    }

    private boolean openSessionStreams() {
        String relDir = Environment.DIRECTORY_DOWNLOADS + "/GoblinRec/" + sessionFolder;
        try {
            posesUri = insertDownload(relDir, "poses.csv", "text/csv");
            depthUri = insertDownload(relDir, "depth.bin", "application/octet-stream");
            if (posesUri == null || depthUri == null) return false;

            OutputStream rawPoses = resolver.openOutputStream(posesUri);
            OutputStream rawDepth = resolver.openOutputStream(depthUri);
            if (rawPoses == null || rawDepth == null) return false;

            posesOut = new BufferedOutputStream(rawPoses, 16384);
            depthOut = new BufferedOutputStream(rawDepth, 65536);

            StringBuilder header = new StringBuilder(256);
            header.append("idx,ts_s,camX,camY,camZ,fwdX,fwdY,fwdZ");
            for (int i = 0; i < 16; i++) header.append(",view").append(i);
            for (int i = 0; i < 16; i++) header.append(",proj").append(i);
            for (int i = 0; i < 8; i++) header.append(",uv").append(i);
            for (int i = 0; i < 4; i++) header.append(",cc").append(i);
            header.append('\n');
            posesOut.write(header.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void closeSessionStreams(boolean finalizeMetadata) {
        if (posesOut != null) {
            try { posesOut.flush(); posesOut.close(); } catch (Throwable ignored) {}
            posesOut = null;
        }
        if (depthOut != null) {
            try { depthOut.flush(); depthOut.close(); } catch (Throwable ignored) {}
            depthOut = null;
        }
        if (posesUri != null) {
            markNotPending(posesUri);
            posesUri = null;
        }
        if (depthUri != null) {
            markNotPending(depthUri);
            depthUri = null;
        }

        if (finalizeMetadata) {
            String relDir = Environment.DIRECTORY_DOWNLOADS + "/GoblinRec/" + sessionFolder;
            try {
                planesJson.append("\n]\n");
                planesUri = insertDownload(relDir, "planes.json", "application/json");
                if (planesUri != null) {
                    try (OutputStream out = resolver.openOutputStream(planesUri)) {
                        if (out != null) {
                            out.write(planesJson.toString().getBytes(StandardCharsets.UTF_8));
                            out.flush();
                        }
                    } finally {
                        markNotPending(planesUri);
                        planesUri = null;
                    }
                }

                String manifest = String.format(Locale.US,
                    "{\n" +
                    "  \"zone\": \"%s\",\n" +
                    "  \"depthW\": %d,\n" +
                    "  \"depthH\": %d,\n" +
                    "  \"fps\": %d,\n" +
                    "  \"frames\": %d,\n" +
                    "  \"floorY\": %.4f,\n" +
                    "  \"jpegW\": %d,\n" +
                    "  \"jpegH\": %d\n" +
                    "}\n",
                    activeZone,
                    lockedDepthW,
                    lockedDepthH,
                    TARGET_FPS,
                    writtenFrames,
                    hasFloorY ? lastFloorY : -1.0f,
                    JPEG_W,
                    JPEG_H);
                manifestUri = insertDownload(relDir, "manifest.json", "application/json");
                if (manifestUri != null) {
                    try (OutputStream out = resolver.openOutputStream(manifestUri)) {
                        if (out != null) {
                            out.write(manifest.getBytes(StandardCharsets.UTF_8));
                            out.flush();
                        }
                    } finally {
                        markNotPending(manifestUri);
                        manifestUri = null;
                    }
                }
            } catch (Throwable ignored) {
                // Best effort finalization
            }
        }
    }

    private Uri insertDownload(String relativeDir, String displayName, String mimeType) {
        if (!isSupported()) return null;
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir);
        cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
    }

    private void markNotPending(Uri uri) {
        if (!isSupported() || uri == null) return;
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, cv, null, null);
        } catch (Throwable ignored) {
        }
    }
}
