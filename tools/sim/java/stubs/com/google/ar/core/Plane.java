package com.google.ar.core;

/**
 * Minimal stub of ARCore Plane for tools/sim.
 */
public class Plane {

    public enum Type {
        HORIZONTAL_UPWARD_FACING,
        HORIZONTAL_DOWNWARD_FACING,
        VERTICAL
    }

    private final Type type;
    private final TrackingState trackingState;
    private final Pose centerPose;
    private final float extentX;
    private final float extentZ;

    public Plane(Type type, Pose centerPose, float extentX, float extentZ) {
        this(type, TrackingState.TRACKING, centerPose, extentX, extentZ);
    }

    public Plane(Type type, TrackingState trackingState, Pose centerPose, float extentX, float extentZ) {
        this.type = type;
        this.trackingState = trackingState;
        this.centerPose = centerPose;
        this.extentX = extentX;
        this.extentZ = extentZ;
    }

    public TrackingState getTrackingState() {
        return trackingState;
    }

    public Type getType() {
        return type;
    }

    public Pose getCenterPose() {
        return centerPose;
    }

    public float getExtentX() {
        return extentX;
    }

    public float getExtentZ() {
        return extentZ;
    }
}
