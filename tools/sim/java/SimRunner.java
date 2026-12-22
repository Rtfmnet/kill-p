import android.opengl.GLES20;
import android.opengl.Matrix;
import com.goblinking.ar.ArCoreCameraShader;
import com.goblinking.ar.ArDebugConfig;
import com.goblinking.ar.ArDrone3D;
import com.goblinking.ar.ArEntity3D;
import com.goblinking.ar.ArMonster3D;
import com.goblinking.ar.ArPbrShader;
import com.goblinking.ar.ArRoomObstacles;
import com.goblinking.ar.ArTuning;
import com.goblinking.ar.GameState;
import com.google.ar.core.Plane;
import com.google.ar.core.Pose;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Headless desktop runner executing real ArMonster3D / ArDrone3D / ArRoomObstacles
 * against lightweight Android/ARCore stubs. Supports both empty-floor smoke tests
 * and CONTRACT.md section 4 feeds (manifest.json, poses.csv, depth.bin, planes.json),
 * ArTuning overrides, and fast single-JVM --batch sweeps.
 */
public final class SimRunner {

    private static final float DEFAULT_DT = 1f / 30f;
    private static final float[] COLOR_CORRECTION = { 1.0f, 1.0f, 1.0f, 1.0f };

    private static final class PlaneSnapshot {
        float tsSec;
        boolean hasFloor = false;
        float floorY = -1.0f;
        boolean hasTable = false;
        float tableX, tableY, tableZ, tableExtX, tableExtZ;
        List<Plane> walls = new ArrayList<>();
    }

    private static final class FeedData {
        int frames;
        int depthW;
        int depthH;
        float floorY = -1.0f;
        boolean hasTable = false;
        float tableX, tableY, tableZ, tableExtX, tableExtZ;
        List<Plane> walls = new ArrayList<>();
        List<PlaneSnapshot> planeSnapshots = new ArrayList<>();
        float[] timestamps;
        float[][] camPos;
        float[][] camFwd;
        float[][] viewMat;
        float[][] projMat;
        float[][] uvCorners;
        float[][] colorCorr;
        int[][] depthMm;
    }

    private static final class JobConfig {
        String entityName = "spider";
        String mode = "ai";
        String diffName = "medium";
        int frames = 100;
        float dt = DEFAULT_DT;
        long seed = 42L;
        float floorY = -1.0f;
        float camX = 0f, camY = 0f, camZ = 0f;
        float fwdX = 0f, fwdY = 0f, fwdZ = -1f;
        boolean depthEnabled = true;
        boolean wallPhaseEnabled = true;
        boolean depthAvoidEnabled = true;
        boolean writeDrawlist = true;
        String tuningCsv = "";
        String outDirStr = "ai-sandbox/sim-out/smoke";
    }

    public static void main(String[] args) throws IOException {
        JobConfig base = new JobConfig();
        String feedDirStr = null;
        String batchFileStr = null;

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--entity": base.entityName = nextArg(args, ++i, a).toLowerCase(Locale.US); break;
                case "--mode": base.mode = nextArg(args, ++i, a).toLowerCase(Locale.US); break;
                case "--difficulty": base.diffName = nextArg(args, ++i, a).toLowerCase(Locale.US); break;
                case "--frames": base.frames = Integer.parseInt(nextArg(args, ++i, a)); break;
                case "--dt": base.dt = Float.parseFloat(nextArg(args, ++i, a)); break;
                case "--seed": base.seed = Long.parseLong(nextArg(args, ++i, a)); break;
                case "--floor-y": base.floorY = Float.parseFloat(nextArg(args, ++i, a)); break;
                case "--cam-y": base.camY = Float.parseFloat(nextArg(args, ++i, a)); break;
                case "--depth-enabled": base.depthEnabled = Boolean.parseBoolean(nextArg(args, ++i, a)); break;
                case "--wall-phase": base.wallPhaseEnabled = Boolean.parseBoolean(nextArg(args, ++i, a)); break;
                case "--depth-avoid": base.depthAvoidEnabled = Boolean.parseBoolean(nextArg(args, ++i, a)); break;
                case "--tuning": base.tuningCsv = nextArg(args, ++i, a); break;
                case "--no-drawlist": base.writeDrawlist = false; break;
                case "--out": base.outDirStr = nextArg(args, ++i, a); break;
                case "--feed": feedDirStr = nextArg(args, ++i, a); break;
                case "--batch": batchFileStr = nextArg(args, ++i, a); break;
                default:
                    throw new IllegalArgumentException("Unknown argument: " + a);
            }
        }

        FeedData feed = null;
        if (feedDirStr != null && !feedDirStr.isEmpty()) {
            feed = loadFeed(Paths.get(feedDirStr));
        }

        if (batchFileStr != null && !batchFileStr.isEmpty()) {
            int jobsRun = 0;
            try (BufferedReader br = Files.newBufferedReader(Paths.get(batchFileStr), StandardCharsets.UTF_8)) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                    String[] parts = trimmed.split("\\|", -1);
                    if (parts.length < 8) {
                        throw new IllegalArgumentException("Bad batch line (expected 8 pipe-separated fields): " + trimmed);
                    }
                    JobConfig jc = new JobConfig();
                    jc.entityName = parts[0].trim().toLowerCase(Locale.US);
                    jc.mode = parts[1].trim().toLowerCase(Locale.US);
                    jc.diffName = parts[2].trim().toLowerCase(Locale.US);
                    jc.seed = Long.parseLong(parts[3].trim());
                    jc.wallPhaseEnabled = Boolean.parseBoolean(parts[4].trim());
                    jc.depthAvoidEnabled = Boolean.parseBoolean(parts[5].trim());
                    jc.tuningCsv = parts[6].trim();
                    jc.outDirStr = parts[7].trim();
                    jc.frames = (feed != null) ? feed.frames : base.frames;
                    jc.dt = base.dt;
                    jc.floorY = (feed != null) ? feed.floorY : base.floorY;
                    jc.depthEnabled = base.depthEnabled;
                    jc.writeDrawlist = base.writeDrawlist;
                    runSingleJob(jc, feed, true);
                    jobsRun++;
                }
            }
            System.out.printf(Locale.US, "SimRunner batch done: jobs=%d feed=%s%n",
                jobsRun, feedDirStr == null ? "none" : feedDirStr);
        } else {
            if (feed != null) {
                base.frames = feed.frames;
                base.floorY = feed.floorY;
            }
            if (base.frames <= 0) {
                throw new IllegalArgumentException("--frames must be > 0");
            }
            runSingleJob(base, feed, false);
        }
    }

    private static void runSingleJob(JobConfig jc, FeedData feed, boolean quiet) throws IOException {
        ArEntity3D entity = createEntity(jc.entityName);
        GameState.Difficulty diff = parseDifficulty(jc.diffName);

        ArTuning tuning = new ArTuning();
        applyTuningCsv(tuning, jc.tuningCsv);

        ArDebugConfig cfg = new ArDebugConfig();
        cfg.wallPhaseEnabled = jc.wallPhaseEnabled;
        cfg.depthAvoidEnabled = jc.depthAvoidEnabled;
        tuning.applyTo(cfg);

        ArRoomObstacles obstacles = new ArRoomObstacles();
        obstacles.setTuning(tuning);

        ArCoreCameraShader camShader = new ArCoreCameraShader();
        ArPbrShader pbrShader = new ArPbrShader();
        pbrShader.createOnGlThread();

        entity.setDifficulty(diff);
        entity.setRandomSeed(jc.seed);
        entity.createOnGlThread();

        float initCamX = (feed != null) ? feed.camPos[0][0] : jc.camX;
        float initCamY = (feed != null) ? feed.camPos[0][1] : jc.camY;
        float initCamZ = (feed != null) ? feed.camPos[0][2] : jc.camZ;
        float initFwdX = (feed != null) ? feed.camFwd[0][0] : jc.fwdX;
        float initFwdZ = (feed != null) ? feed.camFwd[0][2] : jc.fwdZ;
        float floorY = (feed != null) ? feed.floorY : jc.floorY;

        if (feed != null && feed.hasTable) {
            entity.setRoomPlanes(floorY, true, feed.tableX, feed.tableY, feed.tableZ, feed.tableExtX, feed.tableExtZ);
        } else {
            entity.setRoomPlanes(floorY, false, 0f, 0f, 0f, 0f, 0f);
        }
        entity.spawnInFrontOfCamera(initCamX, initCamY, initCamZ, initFwdX, initFwdZ, floorY);

        float[] defaultViewMat = new float[16];
        float[] defaultProjMat = new float[16];
        if (feed == null) {
            Matrix.setLookAtM(defaultViewMat, 0, jc.camX, jc.camY, jc.camZ,
                jc.camX + jc.fwdX, jc.camY + jc.fwdY, jc.camZ + jc.fwdZ, 0f, 1f, 0f);
            Matrix.perspectiveM(defaultProjMat, 0, 62f, 480f / 640f, 0.1f, 20f);
        }

        List<Plane> wallList = (feed != null) ? feed.walls : Collections.emptyList();
        int activeSnapIdx = -1;
        if (feed != null && !feed.planeSnapshots.isEmpty()) {
            activeSnapIdx = 0;
            PlaneSnapshot s0 = feed.planeSnapshots.get(0);
            wallList = s0.walls;
        }
        obstacles.updateWalls(wallList, cfg);

        Path outDir = Paths.get(jc.outDirStr);
        Files.createDirectories(outDir);
        Path tracePath = outDir.resolve("trace.csv");
        Path drawlistPath = outDir.resolve("drawlist.jsonl");

        float[] worldPos = new float[4];
        float[] viewPos = new float[4];
        float[] clipPos = new float[4];

        float prevX = entity.getX();
        float prevY = entity.getY();
        float prevZ = entity.getZ();
        float prevTs = 0f;
        int totalDrawCalls = 0;

        StringBuilder sb = new StringBuilder(8192);
        GLES20.setRecording(jc.writeDrawlist);

        try (BufferedWriter traceWriter = Files.newBufferedWriter(tracePath, StandardCharsets.UTF_8);
             BufferedWriter drawWriter = jc.writeDrawlist
                 ? Files.newBufferedWriter(drawlistPath, StandardCharsets.UTF_8) : null) {

            traceWriter.write("idx,ts_s,entX,entY,entZ,vx,vy,vz,state,obstacleState,virtDistM,realDistM\n");

            boolean useTestMode = "test".equals(jc.mode);
            int nFrames = jc.frames;
            for (int idx = 0; idx < nFrames; idx++) {
                float ts;
                float dt;
                float camX, camY, camZ;
                float fwdX, fwdY, fwdZ;
                float[] viewMat;
                float[] projMat;
                float[] colorCorr;

                if (feed != null) {
                    ts = feed.timestamps[idx];
                    dt = (idx == 0) ? (nFrames > 1 ? Math.max(0.001f, feed.timestamps[1] - ts) : jc.dt)
                        : Math.max(0.001f, ts - prevTs);
                    prevTs = ts;
                    camX = feed.camPos[idx][0];
                    camY = feed.camPos[idx][1];
                    camZ = feed.camPos[idx][2];
                    fwdX = feed.camFwd[idx][0];
                    fwdY = feed.camFwd[idx][1];
                    fwdZ = feed.camFwd[idx][2];
                    viewMat = feed.viewMat[idx];
                    projMat = feed.projMat[idx];
                    colorCorr = feed.colorCorr[idx];
                    if (jc.depthEnabled) {
                        camShader.setDepthFrame(feed.depthMm[idx], feed.depthW, feed.depthH, feed.uvCorners[idx]);
                    } else {
                        camShader.clearDepth();
                    }
                    if (!feed.planeSnapshots.isEmpty()) {
                        int nextSnap = activeSnapIdx;
                        while (nextSnap + 1 < feed.planeSnapshots.size()
                                && feed.planeSnapshots.get(nextSnap + 1).tsSec <= ts + 1e-4f) {
                            nextSnap++;
                        }
                        if (nextSnap != activeSnapIdx && nextSnap >= 0) {
                            activeSnapIdx = nextSnap;
                            PlaneSnapshot snap = feed.planeSnapshots.get(activeSnapIdx);
                            obstacles.updateWalls(snap.walls, cfg);
                            float curFloor = snap.hasFloor ? snap.floorY : floorY;
                            if (snap.hasTable) {
                                entity.setRoomPlanes(curFloor, true, snap.tableX, snap.tableY, snap.tableZ,
                                    snap.tableExtX, snap.tableExtZ);
                            } else {
                                entity.setRoomPlanes(curFloor, false, 0f, 0f, 0f, 0f, 0f);
                            }
                        }
                    }
                } else {
                    ts = idx * jc.dt;
                    dt = jc.dt;
                    camX = jc.camX; camY = jc.camY; camZ = jc.camZ;
                    fwdX = jc.fwdX; fwdY = jc.fwdY; fwdZ = jc.fwdZ;
                    viewMat = defaultViewMat;
                    projMat = defaultProjMat;
                    colorCorr = COLOR_CORRECTION;
                }

                if (useTestMode) {
                    entity.updateRenderTest(dt, ts, camX, camY, camZ, fwdX, fwdY, fwdZ);
                } else {
                    entity.update(dt, camX, camY, camZ, fwdX, fwdY, fwdZ, false, false);
                }

                obstacles.evaluateAndAvoid(dt, entity, camX, camY, camZ, viewMat, projMat, camShader, cfg);

                float ex = entity.getX();
                float ey = entity.getY();
                float ez = entity.getZ();
                float vx = (idx == 0) ? 0f : (ex - prevX) / dt;
                float vy = (idx == 0) ? 0f : (ey - prevY) / dt;
                float vz = (idx == 0) ? 0f : (ez - prevZ) / dt;
                prevX = ex;
                prevY = ey;
                prevZ = ez;

                worldPos[0] = ex;
                worldPos[1] = ey;
                worldPos[2] = ez;
                worldPos[3] = 1f;
                Matrix.multiplyMV(viewPos, 0, viewMat, 0, worldPos, 0);
                Matrix.multiplyMV(clipPos, 0, projMat, 0, viewPos, 0);
                float virtDistM = -viewPos[2];
                float realDistM = -1f;
                if (camShader.hasDepth() && clipPos[3] > 0.05f) {
                    float ndcX = clipPos[0] / clipPos[3];
                    float ndcY = clipPos[1] / clipPos[3];
                    realDistM = camShader.sampleDepthMetersAtNdc(ndcX, ndcY, cfg);
                }

                String state = sanitizeCsv(entity.getStatusText());
                String obsState = sanitizeCsv(cfg.obstacleState);

                traceWriter.write(String.format(Locale.US,
                    "%d,%.4f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%s,%s,%.5f,%.5f\n",
                    idx, ts, ex, ey, ez, vx, vy, vz, state, obsState, virtDistM, realDistM));

                if (jc.writeDrawlist && drawWriter != null) {
                    GLES20.beginFrame(cfg.occlusionMarginMm);
                    entity.draw(pbrShader, viewMat, projMat, colorCorr, camShader, jc.depthEnabled, true, cfg);
                    List<GLES20.DrawCall> calls = GLES20.getFrameCalls();
                    totalDrawCalls += calls.size();

                    sb.setLength(0);
                    sb.append("{\"idx\":").append(idx);
                    sb.append(",\"colorCorrection\":");
                    appendFloatArray(sb, colorCorr, 4);
                    sb.append(",\"uvCorners\":");
                    appendFloatArray(sb, camShader.getDepthUvCorners(cfg), 8);
                    sb.append(",\"calls\":[");
                    for (int c = 0; c < calls.size(); c++) {
                        if (c > 0) sb.append(',');
                        GLES20.DrawCall dc = calls.get(c);
                        sb.append("{\"mesh\":\"").append(dc.mesh).append('"');
                        sb.append(",\"mv\":");
                        appendFloatArray(sb, dc.mv, 16);
                        sb.append(",\"mvp\":");
                        appendFloatArray(sb, dc.mvp, 16);
                        sb.append(",\"color\":");
                        appendFloatArray(sb, dc.color, 4);
                        sb.append(",\"emissive\":");
                        appendFloat(sb, dc.emissive);
                        sb.append(",\"roughness\":");
                        appendFloat(sb, dc.roughness);
                        sb.append(",\"useTex\":").append(dc.useTex);
                        sb.append(",\"texId\":").append(dc.texId);
                        sb.append(",\"marginMm\":");
                        appendFloat(sb, dc.marginMm);
                        sb.append(",\"blend\":").append(dc.blend);
                        sb.append(",\"depthMask\":").append(dc.depthMask);
                        sb.append('}');
                    }
                    sb.append("]}\n");
                    drawWriter.write(sb.toString());
                }
            }
        }

        if (!quiet) {
            System.out.printf(Locale.US,
                "SimRunner done: entity=%s mode=%s seed=%d frames=%d drawCalls=%d out=%s%n",
                jc.entityName, jc.mode, jc.seed, jc.frames, totalDrawCalls, outDir.toString());
        }
    }

    private static void applyTuningCsv(ArTuning t, String csv) {
        if (csv == null || csv.isEmpty()) return;
        String[] pairs = csv.split(",");
        for (String pair : pairs) {
            String p = pair.trim();
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            if (eq <= 0 || eq >= p.length() - 1) {
                throw new IllegalArgumentException("Bad tuning pair: " + p);
            }
            String k = p.substring(0, eq).trim();
            String v = p.substring(eq + 1).trim();
            switch (k) {
                case "wallMargin": t.wallMargin = Float.parseFloat(v); break;
                case "wallFrontMargin": t.wallFrontMargin = Float.parseFloat(v); break;
                case "wallBackDepth": t.wallBackDepth = Float.parseFloat(v); break;
                case "wallRayTolerance": t.wallRayTolerance = Float.parseFloat(v); break;
                case "depthTriggerDiff": t.depthTriggerDiff = Float.parseFloat(v); break;
                case "thinTriggerDiff": t.thinTriggerDiff = Float.parseFloat(v); break;
                case "minSafeDist": t.minSafeDist = Float.parseFloat(v); break;
                case "obstacleClearance": t.obstacleClearance = Float.parseFloat(v); break;
                case "occlusionMarginMm": t.occlusionMarginMm = Integer.parseInt(v); break;
                case "maxDepthMeters": t.maxDepthMeters = Float.parseFloat(v); break;
                default:
                    throw new IllegalArgumentException("Unknown ArTuning field: " + k);
            }
        }
    }

    private static FeedData loadFeed(Path dir) throws IOException {
        FeedData fd = new FeedData();

        String manifestText = Files.readString(dir.resolve("manifest.json"), StandardCharsets.UTF_8);
        fd.depthW = (int) Math.round(extractJsonNumber(manifestText, "depthW"));
        fd.depthH = (int) Math.round(extractJsonNumber(manifestText, "depthH"));
        fd.frames = (int) Math.round(extractJsonNumber(manifestText, "frames"));
        double manifestFloorY = extractJsonNumberOptional(manifestText, "floorY", Double.NaN);
        if (!Double.isNaN(manifestFloorY)) {
            fd.floorY = (float) manifestFloorY;
        }

        // Load depth.bin (tightly packed uint16 LE)
        byte[] depthBytes = Files.readAllBytes(dir.resolve("depth.bin"));
        int pixelsPerFrame = fd.depthW * fd.depthH;
        long expectedBytes = (long) fd.frames * pixelsPerFrame * 2L;
        if (depthBytes.length < expectedBytes) {
            throw new IOException("depth.bin too short: got " + depthBytes.length + ", expected " + expectedBytes);
        }
        ByteBuffer bb = ByteBuffer.wrap(depthBytes).order(ByteOrder.LITTLE_ENDIAN);
        fd.depthMm = new int[fd.frames][pixelsPerFrame];
        for (int i = 0; i < fd.frames; i++) {
            int[] row = fd.depthMm[i];
            for (int p = 0; p < pixelsPerFrame; p++) {
                row[p] = bb.getShort() & 0xFFFF;
            }
        }

        // Load poses.csv
        fd.timestamps = new float[fd.frames];
        fd.camPos = new float[fd.frames][3];
        fd.camFwd = new float[fd.frames][3];
        fd.viewMat = new float[fd.frames][16];
        fd.projMat = new float[fd.frames][16];
        fd.uvCorners = new float[fd.frames][8];
        fd.colorCorr = new float[fd.frames][4];

        try (BufferedReader br = Files.newBufferedReader(dir.resolve("poses.csv"), StandardCharsets.UTF_8)) {
            String header = br.readLine();
            if (header == null) throw new IOException("Empty poses.csv");
            int rowIdx = 0;
            String line;
            while ((line = br.readLine()) != null && rowIdx < fd.frames) {
                if (line.trim().isEmpty()) continue;
                String[] cols = line.split(",");
                if (cols.length < 52) {
                    throw new IOException("poses.csv row " + rowIdx + " has " + cols.length + " cols, expected >= 52");
                }
                fd.timestamps[rowIdx] = Float.parseFloat(cols[1]);
                for (int j = 0; j < 3; j++) fd.camPos[rowIdx][j] = Float.parseFloat(cols[2 + j]);
                for (int j = 0; j < 3; j++) fd.camFwd[rowIdx][j] = Float.parseFloat(cols[5 + j]);
                for (int j = 0; j < 16; j++) fd.viewMat[rowIdx][j] = Float.parseFloat(cols[8 + j]);
                for (int j = 0; j < 16; j++) fd.projMat[rowIdx][j] = Float.parseFloat(cols[24 + j]);
                for (int j = 0; j < 8; j++) fd.uvCorners[rowIdx][j] = Float.parseFloat(cols[40 + j]);
                for (int j = 0; j < 4; j++) fd.colorCorr[rowIdx][j] = Float.parseFloat(cols[48 + j]);
                rowIdx++;
            }
            if (rowIdx < fd.frames) {
                fd.frames = rowIdx;
            }
        }

        // Load planes.json if present (group entries into time-ordered snapshots by ts_s)
        Path planesPath = dir.resolve("planes.json");
        if (Files.isRegularFile(planesPath)) {
            String planesText = Files.readString(planesPath, StandardCharsets.UTF_8);
            Pattern objPat = Pattern.compile("\\{[^}]*\\}");
            Matcher m = objPat.matcher(planesText);
            java.util.TreeMap<Integer, PlaneSnapshot> snapMap = new java.util.TreeMap<>();
            while (m.find()) {
                String obj = m.group();
                float tsSnap = (float) extractJsonNumberOptional(obj, "ts_s", 0.0);
                int tsKey = Math.round(tsSnap * 100f); // 10 ms bucket groups planes from same 0.5 s snapshot
                String type = extractJsonString(obj, "type");
                float[] center = extractJsonFloatArray(obj, "center");
                float[] axes = extractJsonFloatArray(obj, "axes");
                float halfX = (float) extractJsonNumberOptional(obj, "halfX", 0.5);
                float halfZ = (float) extractJsonNumberOptional(obj, "halfZ", 0.5);
                if (center == null || center.length < 3) continue;

                PlaneSnapshot snap = snapMap.get(tsKey);
                if (snap == null) {
                    snap = new PlaneSnapshot();
                    snap.tsSec = tsSnap;
                    snapMap.put(tsKey, snap);
                }

                if ("FLOOR".equals(type)) {
                    snap.hasFloor = true;
                    snap.floorY = center[1];
                } else if ("WALL".equals(type) && axes != null && axes.length >= 9) {
                    Pose pose = new Pose(center[0], center[1], center[2], axes);
                    snap.walls.add(new Plane(Plane.Type.VERTICAL, pose, halfX * 2f, halfZ * 2f));
                } else if ("TABLE".equals(type) && !snap.hasTable) {
                    snap.hasTable = true;
                    snap.tableX = center[0];
                    snap.tableY = center[1];
                    snap.tableZ = center[2];
                    snap.tableExtX = halfX * 2f;
                    snap.tableExtZ = halfZ * 2f;
                }
            }
            fd.planeSnapshots.addAll(snapMap.values());
            if (!fd.planeSnapshots.isEmpty()) {
                PlaneSnapshot first = fd.planeSnapshots.get(0);
                if (Double.isNaN(manifestFloorY) && first.hasFloor) {
                    fd.floorY = first.floorY;
                }
                fd.walls = first.walls;
                if (first.hasTable) {
                    fd.hasTable = true;
                    fd.tableX = first.tableX;
                    fd.tableY = first.tableY;
                    fd.tableZ = first.tableZ;
                    fd.tableExtX = first.tableExtX;
                    fd.tableExtZ = first.tableExtZ;
                }
            }
        }

        return fd;
    }

    private static double extractJsonNumber(String json, String key) throws IOException {
        double v = extractJsonNumberOptional(json, key, Double.NaN);
        if (Double.isNaN(v)) throw new IOException("Missing JSON number key: " + key);
        return v;
    }

    private static double extractJsonNumberOptional(String json, String key, double fallback) {
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)");
        Matcher m = p.matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : fallback;
    }

    private static String extractJsonString(String json, String key) {
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"");
        Matcher m = p.matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private static float[] extractJsonFloatArray(String json, String key) {
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[([^\\]]*)\\]");
        Matcher m = p.matcher(json);
        if (!m.find()) return null;
        String inner = m.group(1).trim();
        if (inner.isEmpty()) return new float[0];
        String[] parts = inner.split(",");
        float[] out = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Float.parseFloat(parts[i].trim());
        }
        return out;
    }

    private static ArEntity3D createEntity(String name) {
        switch (name) {
            case "spider": return new ArMonster3D();
            case "drone": return new ArDrone3D();
            default:
                throw new IllegalArgumentException("Unknown entity: " + name + " (expected spider|drone)");
        }
    }

    private static GameState.Difficulty parseDifficulty(String name) {
        switch (name) {
            case "easy": return GameState.Difficulty.EASY;
            case "hard": return GameState.Difficulty.HARD;
            case "medium": return GameState.Difficulty.MEDIUM;
            default:
                throw new IllegalArgumentException("Unknown difficulty: " + name);
        }
    }

    private static String nextArg(String[] args, int idx, String flag) {
        if (idx >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[idx];
    }

    private static String sanitizeCsv(String s) {
        if (s == null) return "";
        return s.replace(',', ';').replace('\n', ' ').replace('\r', ' ');
    }

    private static void appendFloatArray(StringBuilder sb, float[] arr, int len) {
        sb.append('[');
        for (int i = 0; i < len; i++) {
            if (i > 0) sb.append(',');
            appendFloat(sb, arr[i]);
        }
        sb.append(']');
    }

    private static void appendFloat(StringBuilder sb, float v) {
        if (!Float.isFinite(v)) {
            sb.append('0');
            return;
        }
        // Round to 4 decimals and trim trailing zeros for compact JSONL
        float r = Math.round(v * 10000f) * 0.0001f;
        if (r == 0f) {
            sb.append('0');
            return;
        }
        String s = String.format(Locale.US, "%.4f", r);
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '0') end--;
        if (end > 0 && s.charAt(end - 1) == '.') end--;
        sb.append(s, 0, end);
    }
}
