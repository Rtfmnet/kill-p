package com.google.ar.core;

/**
 * Minimal stub of ARCore Pose holding translation and orthonormal local axes for tools/sim.
 */
public class Pose {
    private final float[] translation;
    private final float[] axes; // 9 floats: X(0..2), Y(3..5), Z(6..8)

    public Pose(float tx, float ty, float tz) {
        this(tx, ty, tz, new float[] { 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f });
    }

    public Pose(float tx, float ty, float tz, float[] axes9) {
        this.translation = new float[] { tx, ty, tz };
        this.axes = new float[9];
        System.arraycopy(axes9, 0, this.axes, 0, 9);
    }

    public void getTranslation(float[] dest, int offset) {
        dest[offset] = translation[0];
        dest[offset + 1] = translation[1];
        dest[offset + 2] = translation[2];
    }

    public void getTransformedAxis(int axis, float scale, float[] dest, int offset) {
        int base = axis * 3;
        dest[offset] = axes[base] * scale;
        dest[offset + 1] = axes[base + 1] * scale;
        dest[offset + 2] = axes[base + 2] * scale;
    }
}
