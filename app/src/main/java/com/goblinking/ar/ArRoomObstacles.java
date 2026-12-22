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
 * - Samples a 7-point horizontal + upper body band (never dips into the open floor below feet!)
 * - Detects both solid obstacles (2+ probes) and thin objects like chair legs/poles (2-frame debounce)
 * - Uses ARCore Plane.Type.VERTICAL planes to recognize actual walls for intentional wall phasing
 */
public final class ArRoomObstacles {

    private static final float WALL_MARGIN = 0.34f;
    private static final float WALL_FRONT_MARGIN = 0.28f;
    private static final float WALL_BACK_DEPTH = -1.20f;
    private static final float WALL_RAY_TOLERANCE = 0.34f;
    private static final float DEPTH_TRIGGER_DIFF = 0.14f;
    private static final float THIN_TRIGGER_DIFF = 0.24f;

    // 7-point body-band probe: wide horizontally & slightly upward to catch furniture/chair legs/poles
    // WITHOUT hitting the open floor right in front of the creature's feet!
    private static final float[] PROBE_DX = { 0f, -0.045f, 0.045f, -0.080f, 0.080f, -0.035f, 0.035f };
    private static final float[] PROBE_DY = { 0.02f, 0.02f, 0.02f, 0.03f, 0.03f, 0.07f, 0.07f };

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
    private final float[] depthSamples = new float[PROBE_DX.length];
    private int thinObstacleStreak = 0;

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
            thinObstacleStreak = 0;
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
        if (clipPos[3] <= 0.05f || virtDistM < 0.65f || virtDistM > cfg.maxDepthMeters) {
            thinObstacleStreak = 0;
            cfg.obstacleState = "CLEAR";
            return;
        }
        float ndcX = clipPos[0] / clipPos[3];
        float ndcY = clipPos[1] / clipPos[3];
        if (Math.abs(ndcX) > 0.90f || Math.abs(ndcY) > 0.90f) {
            thinObstacleStreak = 0;
            cfg.obstacleState = "CLEAR";
            return;
        }

        if (entity.isBypassingObstacleAvoidance()) {
            thinObstacleStreak = 0;
            cfg.obstacleState = "HIDE";
            return;
        }

        int validCount = 0;
        for (int i = 0; i < PROBE_DX.length; i++) {
            float d = camShader.sampleDepthMetersAtNdc(ndcX + PROBE_DX[i], ndcY + PROBE_DY[i], cfg);
            if (d > 0.25f) {
                depthSamples[validCount++] = d;
            }
        }
        if (validCount < 2) {
            thinObstacleStreak = 0;
            cfg.obstacleState = "CLEAR";
            return;
        }
        Arrays.sort(depthSamples, 0, validCount);

        float minDistM = depthSamples[0];
        float secondMinM = depthSamples[1];
        float realDistM;

        if (virtDistM - secondMinM > DEPTH_TRIGGER_DIFF) {
            // Solid obstacle confirmed by at least 2 probes immediately
            realDistM = secondMinM;
            thinObstacleStreak = Math.min(4, thinObstacleStreak + 1);
        } else if (virtDistM - minDistM > THIN_TRIGGER_DIFF) {
            // Thin object (chair leg, pole, rod) hit 1 probe: require 2 consecutive frames to reject noise
            thinObstacleStreak++;
            if (thinObstacleStreak < 2) {
                cfg.obstacleState = "CLEAR";
                return;
            }
            realDistM = minDistM;
        } else {
            thinObstacleStreak = 0;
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
        float safeDistM = Math.max(0.85f, realDistM - 0.28f);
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
