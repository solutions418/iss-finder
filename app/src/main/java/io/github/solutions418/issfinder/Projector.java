/*
 * ISS Finder - an International Space Station finder app for Android.
 * Copyright (C) 2026 Mike Howell
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.solutions418.issfinder;

/**
 * Maps true-north sky directions to screen pixels for the back camera.
 *
 * Input orientation is the Android rotation matrix (device -> world, with the
 * world Y axis pointing to MAGNETIC north). The magnetic declination turns that
 * into true north, and two user offsets (yaw, pitch) let the overlay be nudged
 * into line by hand.
 */
public final class Projector {

    /** Points closer than this to the camera plane (as a fraction of unit distance) are clipped. */
    public static final float NEAR = 0.02f;

    /** Row-major 3x3: true ENU -> camera (x right, y up, z forward). */
    public final float[] m = new float[9];
    public float focal = 1000, cx, cy;

    /**
     * @param r          device -> magnetic-world rotation matrix (row-major 3x3)
     * @param declDeg    magnetic declination, east positive
     * @param yawDeg     manual offset, positive moves the overlay right
     * @param pitchDeg   manual offset, positive moves the overlay up
     */
    public void set(float[] r, double declDeg, double yawDeg, double pitchDeg,
                    float focal, float cx, float cy) {
        this.focal = focal;
        this.cx = cx;
        this.cy = cy;
        // Z: rotate true ENU to magnetic ENU, plus yaw offset (azimuth += yaw - decl).
        double d = Math.toRadians(yawDeg - declDeg);
        double cd = Math.cos(d), sd = Math.sin(d);
        double[] z = {cd, sd, 0, -sd, cd, 0, 0, 0, 1};
        // device = R^T * world
        double[] rt = {r[0], r[3], r[6], r[1], r[4], r[7], r[2], r[5], r[8]};
        // camera looks along -Z of the device: cam = (x, y, -z)
        double[] cam = {1, 0, 0, 0, 1, 0, 0, 0, -1};
        double p = Math.toRadians(pitchDeg);
        double cp = Math.cos(p), sp = Math.sin(p);
        double[] pitch = {1, 0, 0, 0, cp, sp, 0, -sp, cp};
        double[] out = mul(pitch, mul(cam, mul(rt, z)));
        for (int i = 0; i < 9; i++) m[i] = (float) out[i];
    }

    /** ENU -> camera coordinates (x right, y up, z forward). */
    public void toCamera(float x, float y, float z, float[] out) {
        out[0] = m[0] * x + m[1] * y + m[2] * z;
        out[1] = m[3] * x + m[4] * y + m[5] * z;
        out[2] = m[6] * x + m[7] * y + m[8] * z;
    }

    /** Camera coordinates (with z > 0) to screen pixels. */
    public void toScreen(float[] c, float[] out) {
        out[0] = cx + focal * c[0] / c[2];
        out[1] = cy - focal * c[1] / c[2];
    }

    /** Projects an ENU direction; returns false if it's behind the camera. */
    public boolean project(float x, float y, float z, float[] out) {
        float[] c = new float[3];
        toCamera(x, y, z, c);
        if (c[2] <= NEAR) return false;
        toScreen(c, out);
        return true;
    }

    /** True azimuth of the centre of the view, in degrees. */
    public double viewAzimuth() {
        return Sky.mod360(Math.toDegrees(Math.atan2(m[6], m[7])));
    }

    /** Elevation of the centre of the view, in degrees. */
    public double viewElevation() {
        return Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, m[8]))));
    }

    /**
     * Rotation matrix (device -> world) for a phone held upright in portrait,
     * its back camera pointing at the given azimuth and elevation.
     */
    public static float[] uprightMatrix(double azDeg, double elevDeg) {
        double a = Math.toRadians(azDeg), e = Math.toRadians(elevDeg);
        double[] fwd = {Math.sin(a) * Math.cos(e), Math.cos(a) * Math.cos(e), Math.sin(e)};
        double[] up = {-Math.sin(a) * Math.sin(e), -Math.cos(a) * Math.sin(e), Math.cos(e)};
        double[] right = {Math.cos(a), -Math.sin(a), 0};
        double[] zDev = {-fwd[0], -fwd[1], -fwd[2]};
        float[] r = new float[9];
        for (int i = 0; i < 3; i++) {
            r[i * 3] = (float) right[i];
            r[i * 3 + 1] = (float) up[i];
            r[i * 3 + 2] = (float) zDev[i];
        }
        return r;
    }

    private static double[] mul(double[] a, double[] b) {
        double[] o = new double[9];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                o[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
        return o;
    }
}
