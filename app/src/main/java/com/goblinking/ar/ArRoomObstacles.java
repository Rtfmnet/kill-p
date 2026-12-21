package com.goblinking.ar;

import android.opengl.Matrix;
import com.google.ar.core.Plane;
import com.google.ar.core.Pose;
import com.google.ar.core.TrackingState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Zero-GC GL-thread room obstacle classifier & steering helper.
 * - Uses ARCore 16-bit depth 5-point cross probe to detect real clutter (clothes, chairs, sofas)
 * - Uses ARCore Plane.Type.VERTICAL planes to recognize actual walls for intentional wall phasing
 */
public final class ArRoomObstacles {

    private static final float WALL_MARGIN = 0.40f;
    private static final float WALL_FRONT_MARGIN = 0.40f;
    private static final float WALL_BACK_DEPTH = -1.20f;
    private static final float WALL_RAY_TOLERANCE = 0.42f;
    private static final float PROBE_OFFSET_NDC = 0.05f;
    private static final float DEPTH_TRIGGER_DIFF = 0.12f;

    private static final class WallPlane {
        float ox, oy, oz;
        float xx, xy, xz;
        float yx, yy, yz;
        float zx, zy, zz;
        float halfX, halfZ;
    }

    private final List<WallPlane> walls = new ArrayList<>();
    private final List<WallPlane> wallPool = new ArrayList<>();

    private final float[] tmpPos = new float[3];
    private final float[] tmpAxis = new float[3];
    private final float[] worldPos = new float[4];
    private final float[] viewPos = new float[4];
    private final float[] clipPos = new float[4];
    private final float[] depthSamples = new float[5];

    private static final float[] PROBE_DX = { 0f, -PROBE_OFFSET_NDC, PROBE_OFFSET_NDC, 0f, 0f };
    private static final float[] PROBE_DY = { 0f, 0f, 0f, -PROBE_OFFSET_NDC, PROBE_OFFSET_NDC };

    public void updateWalls(Collection<Plane> planes, ArDebugConfig cfg) {
        walls.clear();
        if (planes == null) {
            if (cfg != null) cfg.wallsDetectedCount = 0;
            return;
        }
        int poolIdx = 0;
        for (Plane p : planes) {
            if (p.getTrackingState() != TrackingState.TRACKING) continue;
            if (p.getType() != Plane.Type.VERTICAL) continue;

            WallPlane wp;
            if (poolIdx < wallPool.size()) {
                wp = wallPool.get(poolIdx);
            } else {
                wp = new WallPlane();
                wallPool.add(wp);
            }
            poolIdx++;

            Pose pose = p.getCenterPose();
            pose.getTranslation(tmpPos, 0);
            wp.ox = tmpPos[0]; wp.oy = tmpPos[1]; wp.oz = tmpPos[2];

            pose.getTransformedAxis(0, 1f, tmpAxis, 0);
            wp.xx = tmpAxis[0]; wp.xy = tmpAxis[1]; wp.xz = tmpAxis[2];

            pose.getTransformedAxis(1, 1f, tmpAxis, 0);
            wp.yx = tmpAxis[0]; wp.yy = tmpAxis[1]; wp.yz = tmpAxis[2];

            pose.getTransformedAxis(2, 1f, tmpAxis, 0);
            wp.zx = tmpAxis[0]; wp.zy = tmpAxis[1]; wp.zz = tmpAxis[2];

            wp.halfX = p.getExtentX() * 0.5f;
            wp.halfZ = p.getExtentZ() * 0.5f;
            walls.add(wp);
        }
        if (cfg != null) {
            cfg.wallsDetectedCount = walls.size();
        }
    }

    public void evaluateAndAvoid(float dt, ArEntity3D entity,
                                 float camX, float camY, float camZ,
                                 float[] viewMat, float[] projMat,
                                 ArCoreCameraShader camShader, ArDebugConfig cfg) {
        if (cfg == null) return;
        if (!entity.isSpawned() || !cfg.depthAvoidEnabled || !camShader.hasDepth()) {
            cfg.obstacleState = "CLEAR";
            return;
        }

        float ex = entity.getX();
        float ey = entity.getY();
        float ez = entity.getZ();

        worldPos[0] = ex;
        worldPos[1] = ey;
        worldPos[2] = ez;
        worldPos[3] = 1.0f;
        Matrix.multiplyMV(viewPos, 0, viewMat, 0, worldPos, 0);
        Matrix.multiplyMV(clipPos, 0, projMat, 0, viewPos, 0);

        float virtDistM = -viewPos[2];
        if (clipPos[3] <= 0.05f || virtDistM < 0.60f || virtDistM > cfg.maxDepthMeters) {
            cfg.obstacleState = "CLEAR";
            return;
        }
        float ndcX = clipPos[0] / clipPos[3];
        float ndcY = clipPos[1] / clipPos[3];
        if (Math.abs(ndcX) > 0.92f || Math.abs(ndcY) > 0.92f) {
            cfg.obstacleState = "CLEAR";
            return;
        }

        if (entity.isBypassingObstacleAvoidance()) {
            cfg.obstacleState = "HIDE";
            return;
        }

        int validCount = 0;
        for (int i = 0; i < 5; i++) {
            float d = camShader.sampleDepthMetersAtNdc(ndcX + PROBE_DX[i], ndcY + PROBE_DY[i], cfg);
            if (d > 0.25f) {
                depthSamples[validCount++] = d;
            }
        }
        if (validCount < 2) {
            cfg.obstacleState = "CLEAR";
            return;
        }
        Arrays.sort(depthSamples, 0, validCount);
        float realDistM = depthSamples[1]; // 2nd-smallest valid sample rejects single-pixel noise

        if (virtDistM - realDistM <= DEPTH_TRIGGER_DIFF) {
            cfg.obstacleState = "CLEAR";
            return;
        }

        boolean isWall = isNearOrBehindVerticalWall(camX, camY, camZ, ex, ey, ez, realDistM);
        if (isWall && cfg.wallPhaseEnabled) {
            cfg.obstacleState = "WALL";
            return;
        }

        cfg.obstacleState = "AVOID";
        float upDepth = camShader.sampleDepthMetersAtNdc(ndcX, ndcY + 0.14f, cfg);
        boolean canRiseOver = (upDepth < 0f || upDepth > virtDistM + 0.15f);
        float safeDistM = Math.max(0.75f, realDistM - 0.26f);
        entity.applyObstacleAvoidance(dt, camX, camY, camZ, safeDistM, canRiseOver);
    }

    private boolean isNearOrBehindVerticalWall(float camX, float camY, float camZ,
                                               float entX, float entY, float entZ,
                                               float realDistM) {
        if (walls.isEmpty()) return false;
        float rayDx = entX - camX;
        float rayDy = entY - camY;
        float rayDz = entZ - camZ;
        float rayLen = (float) Math.sqrt(rayDx * rayDx + rayDy * rayDy + rayDz * rayDz);

        for (int i = 0; i < walls.size(); i++) {
            WallPlane w = walls.get(i);

            // 1. Creature inside or directly behind tracked vertical wall bounds
            float edx = entX - w.ox, edy = entY - w.oy, edz = entZ - w.oz;
            float elx = edx * w.xx + edy * w.xy + edz * w.xz;
            float ely = edx * w.yx + edy * w.yy + edz * w.yz;
            float elz = edx * w.zx + edy * w.zy + edz * w.zz;
            if (Math.abs(elx) <= w.halfX + WALL_MARGIN
                && Math.abs(elz) <= w.halfZ + WALL_MARGIN
                && ely < WALL_FRONT_MARGIN && ely > WALL_BACK_DEPTH) {
                return true;
            }

            // 2. Camera-to-creature ray crosses this wall plane at ~realDistM
            float cdx = camX - w.ox, cdy = camY - w.oy, cdz = camZ - w.oz;
            float clx = cdx * w.xx + cdy * w.xy + cdz * w.xz;
            float cly = cdx * w.yx + cdy * w.yy + cdz * w.yz;
            float clz = cdx * w.zx + cdy * w.zy + cdz * w.zz;

            float rlx = elx - clx;
            float rly = ely - cly;
            float rlz = elz - clz;
            if (Math.abs(rly) > 0.0001f) {
                float t = -cly / rly;
                if (t > 0f && t < 1.05f) {
                    float ix = clx + rlx * t;
                    float iz = clz + rlz * t;
                    if (Math.abs(ix) <= w.halfX + WALL_MARGIN && Math.abs(iz) <= w.halfZ + WALL_MARGIN) {
                        float rayDist = t * rayLen;
                        if (Math.abs(rayDist - realDistM) <= WALL_RAY_TOLERANCE) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}
