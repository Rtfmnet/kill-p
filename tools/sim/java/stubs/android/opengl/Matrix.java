package android.opengl;

/**
 * Pure-Java stub of android.opengl.Matrix (column-major 4x4 OpenGL math)
 * for headless desktop simulation in tools/sim.
 */
public class Matrix {

    private static final float[] TMP_A = new float[16];
    private static final float[] TMP_B = new float[16];

    public static void setIdentityM(float[] sm, int smOffset) {
        for (int i = 0; i < 16; i++) {
            sm[smOffset + i] = 0f;
        }
        sm[smOffset] = 1f;
        sm[smOffset + 5] = 1f;
        sm[smOffset + 10] = 1f;
        sm[smOffset + 15] = 1f;
    }

    public static void translateM(float[] m, int mOffset, float x, float y, float z) {
        for (int i = 0; i < 4; i++) {
            int mi = mOffset + i;
            m[12 + mi] += m[mi] * x + m[4 + mi] * y + m[8 + mi] * z;
        }
    }

    public static void scaleM(float[] m, int mOffset, float x, float y, float z) {
        for (int i = 0; i < 4; i++) {
            int mi = mOffset + i;
            m[mi] *= x;
            m[4 + mi] *= y;
            m[8 + mi] *= z;
        }
    }

    public static void setRotateM(float[] rm, int rmOffset, float a, float x, float y, float z) {
        rm[rmOffset + 3] = 0f;
        rm[rmOffset + 7] = 0f;
        rm[rmOffset + 11] = 0f;
        rm[rmOffset + 12] = 0f;
        rm[rmOffset + 13] = 0f;
        rm[rmOffset + 14] = 0f;
        rm[rmOffset + 15] = 1f;

        float rad = a * (float) (Math.PI / 180.0);
        float s = (float) Math.sin(rad);
        float c = (float) Math.cos(rad);

        if (x == 1f && y == 0f && z == 0f) {
            rm[rmOffset + 5] = c;   rm[rmOffset + 10] = c;
            rm[rmOffset + 6] = s;   rm[rmOffset + 9] = -s;
            rm[rmOffset + 1] = 0f;  rm[rmOffset + 2] = 0f;
            rm[rmOffset + 4] = 0f;  rm[rmOffset + 8] = 0f;
            rm[rmOffset + 0] = 1f;
        } else if (x == 0f && y == 1f && z == 0f) {
            rm[rmOffset + 0] = c;   rm[rmOffset + 10] = c;
            rm[rmOffset + 8] = s;   rm[rmOffset + 2] = -s;
            rm[rmOffset + 1] = 0f;  rm[rmOffset + 4] = 0f;
            rm[rmOffset + 6] = 0f;  rm[rmOffset + 9] = 0f;
            rm[rmOffset + 5] = 1f;
        } else if (x == 0f && y == 0f && z == 1f) {
            rm[rmOffset + 0] = c;   rm[rmOffset + 5] = c;
            rm[rmOffset + 1] = s;   rm[rmOffset + 4] = -s;
            rm[rmOffset + 2] = 0f;  rm[rmOffset + 6] = 0f;
            rm[rmOffset + 8] = 0f;  rm[rmOffset + 9] = 0f;
            rm[rmOffset + 10] = 1f;
        } else {
            float len = (float) Math.sqrt(x * x + y * y + z * z);
            if (len != 1f && len > 0f) {
                float recip = 1f / len;
                x *= recip;
                y *= recip;
                z *= recip;
            }
            float nc = 1f - c;
            float xy = x * y;
            float yz = y * z;
            float zx = z * x;
            float xs = x * s;
            float ys = y * s;
            float zs = z * s;
            rm[rmOffset + 0] = x * x * nc + c;
            rm[rmOffset + 4] = xy * nc - zs;
            rm[rmOffset + 8] = zx * nc + ys;
            rm[rmOffset + 1] = xy * nc + zs;
            rm[rmOffset + 5] = y * y * nc + c;
            rm[rmOffset + 9] = yz * nc - xs;
            rm[rmOffset + 2] = zx * nc - ys;
            rm[rmOffset + 6] = yz * nc + xs;
            rm[rmOffset + 10] = z * z * nc + c;
        }
    }

    public static void rotateM(float[] m, int mOffset, float a, float x, float y, float z) {
        synchronized (TMP_A) {
            setRotateM(TMP_A, 0, a, x, y, z);
            multiplyMM(TMP_B, 0, m, mOffset, TMP_A, 0);
            System.arraycopy(TMP_B, 0, m, mOffset, 16);
        }
    }

    public static void multiplyMM(float[] result, int resultOffset,
                                  float[] lhs, int lhsOffset,
                                  float[] rhs, int rhsOffset) {
        float r0 = 0f, r1 = 0f, r2 = 0f, r3 = 0f;
        float[] out = (result == lhs || result == rhs) ? new float[16] : result;
        int outOff = (out == result) ? resultOffset : 0;

        for (int col = 0; col < 4; col++) {
            float b0 = rhs[rhsOffset + col * 4];
            float b1 = rhs[rhsOffset + col * 4 + 1];
            float b2 = rhs[rhsOffset + col * 4 + 2];
            float b3 = rhs[rhsOffset + col * 4 + 3];

            r0 = lhs[lhsOffset]      * b0 + lhs[lhsOffset + 4] * b1 + lhs[lhsOffset + 8]  * b2 + lhs[lhsOffset + 12] * b3;
            r1 = lhs[lhsOffset + 1]  * b0 + lhs[lhsOffset + 5] * b1 + lhs[lhsOffset + 9]  * b2 + lhs[lhsOffset + 13] * b3;
            r2 = lhs[lhsOffset + 2]  * b0 + lhs[lhsOffset + 6] * b1 + lhs[lhsOffset + 10] * b2 + lhs[lhsOffset + 14] * b3;
            r3 = lhs[lhsOffset + 3]  * b0 + lhs[lhsOffset + 7] * b1 + lhs[lhsOffset + 11] * b2 + lhs[lhsOffset + 15] * b3;

            out[outOff + col * 4]     = r0;
            out[outOff + col * 4 + 1] = r1;
            out[outOff + col * 4 + 2] = r2;
            out[outOff + col * 4 + 3] = r3;
        }
        if (out != result) {
            System.arraycopy(out, 0, result, resultOffset, 16);
        }
    }

    public static void multiplyMV(float[] resultVec, int resultVecOffset,
                                  float[] lhsMat, int lhsMatOffset,
                                  float[] rhsVec, int rhsVecOffset) {
        float x = rhsVec[rhsVecOffset];
        float y = rhsVec[rhsVecOffset + 1];
        float z = rhsVec[rhsVecOffset + 2];
        float w = rhsVec[rhsVecOffset + 3];

        float r0 = lhsMat[lhsMatOffset]     * x + lhsMat[lhsMatOffset + 4] * y + lhsMat[lhsMatOffset + 8]  * z + lhsMat[lhsMatOffset + 12] * w;
        float r1 = lhsMat[lhsMatOffset + 1] * x + lhsMat[lhsMatOffset + 5] * y + lhsMat[lhsMatOffset + 9]  * z + lhsMat[lhsMatOffset + 13] * w;
        float r2 = lhsMat[lhsMatOffset + 2] * x + lhsMat[lhsMatOffset + 6] * y + lhsMat[lhsMatOffset + 10] * z + lhsMat[lhsMatOffset + 14] * w;
        float r3 = lhsMat[lhsMatOffset + 3] * x + lhsMat[lhsMatOffset + 7] * y + lhsMat[lhsMatOffset + 11] * z + lhsMat[lhsMatOffset + 15] * w;

        resultVec[resultVecOffset]     = r0;
        resultVec[resultVecOffset + 1] = r1;
        resultVec[resultVecOffset + 2] = r2;
        resultVec[resultVecOffset + 3] = r3;
    }

    public static void setLookAtM(float[] rm, int rmOffset,
                                  float eyeX, float eyeY, float eyeZ,
                                  float centerX, float centerY, float centerZ,
                                  float upX, float upY, float upZ) {
        float fx = centerX - eyeX;
        float fy = centerY - eyeY;
        float fz = centerZ - eyeZ;
        float rlf = 1.0f / (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx *= rlf;
        fy *= rlf;
        fz *= rlf;

        float sx = fy * upZ - fz * upY;
        float sy = fz * upX - fx * upZ;
        float sz = fx * upY - fy * upX;
        float rls = 1.0f / (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        sx *= rls;
        sy *= rls;
        sz *= rls;

        float ux = sy * fz - sz * fy;
        float uy = sz * fx - sx * fz;
        float uz = sx * fy - sy * fx;

        rm[rmOffset + 0] = sx;
        rm[rmOffset + 1] = ux;
        rm[rmOffset + 2] = -fx;
        rm[rmOffset + 3] = 0.0f;

        rm[rmOffset + 4] = sy;
        rm[rmOffset + 5] = uy;
        rm[rmOffset + 6] = -fy;
        rm[rmOffset + 7] = 0.0f;

        rm[rmOffset + 8] = sz;
        rm[rmOffset + 9] = uz;
        rm[rmOffset + 10] = -fz;
        rm[rmOffset + 11] = 0.0f;

        rm[rmOffset + 12] = 0.0f;
        rm[rmOffset + 13] = 0.0f;
        rm[rmOffset + 14] = 0.0f;
        rm[rmOffset + 15] = 1.0f;

        translateM(rm, rmOffset, -eyeX, -eyeY, -eyeZ);
    }

    public static void perspectiveM(float[] m, int offset,
                                    float fovy, float aspect, float zNear, float zFar) {
        float f = 1.0f / (float) Math.tan(fovy * (Math.PI / 360.0));
        float rangeReciprocal = 1.0f / (zNear - zFar);

        m[offset + 0] = f / aspect;
        m[offset + 1] = 0.0f;
        m[offset + 2] = 0.0f;
        m[offset + 3] = 0.0f;

        m[offset + 4] = 0.0f;
        m[offset + 5] = f;
        m[offset + 6] = 0.0f;
        m[offset + 7] = 0.0f;

        m[offset + 8] = 0.0f;
        m[offset + 9] = 0.0f;
        m[offset + 10] = (zFar + zNear) * rangeReciprocal;
        m[offset + 11] = -1.0f;

        m[offset + 12] = 0.0f;
        m[offset + 13] = 0.0f;
        m[offset + 14] = 2.0f * zFar * zNear * rangeReciprocal;
        m[offset + 15] = 0.0f;
    }
}
