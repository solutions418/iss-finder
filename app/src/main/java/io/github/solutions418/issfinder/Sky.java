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
 * Where the ISS is in an observer's sky: SGP4's TEME position turned into
 * azimuth, elevation and distance, plus the Sun (for Earth's shadow and how
 * dark the sky is) and an estimate of how bright the station looks.
 */
public final class Sky {

    private Sky() {
    }

    // WGS-84, for the observer
    static final double A = 6378.137, F = 1 / 298.257223563, E2 = F * (2 - F);
    /** Radius used for Earth's shadow, km. */
    static final double SHADOW_R = 6378.137;
    /**
     * The ISS's brightness at 1000 km when half lit (phase angle 90°). With
     * the softened phase term below this matches Heavens-Above's predicted
     * magnitudes to about 0.05 (see PassesTest). The real station varies with
     * how its solar panels are turned, so magnitudes are estimates.
     */
    static final double STANDARD_MAGNITUDE = -1.8;
    /** How strongly brightness follows the phase (1 = a plain diffuse sphere). */
    static final double PHASE_WEIGHT = 0.4;

    /** A place on the Earth. Latitude/longitude in degrees (east +), height in metres. */
    public static final class Observer {
        public final double lat, lon, heightM;

        public Observer(double lat, double lon, double heightM) {
            this.lat = lat;
            this.lon = lon;
            this.heightM = heightM;
        }
    }

    /** The ISS as seen by an observer at one instant. */
    public static final class Look {
        public long time;
        /** Azimuth (deg from true north, clockwise) and elevation (deg, with refraction). */
        public double azimuth, elevation;
        /** Elevation without atmospheric refraction, deg. */
        public double geometricElevation;
        /** Distance from the observer, km. */
        public double rangeKm;
        /** True if the station is in sunlight (not in Earth's shadow). */
        public boolean sunlit;
        /** The Sun's elevation for the observer, deg. */
        public double sunElevation;
        /** Estimated brightness (visual magnitude) if sunlit; NaN in shadow. */
        public double magnitude;
        /** Point on the ground below the station: lat/lon (deg), and its height (km). */
        public double subLat, subLon, heightKm;
        /** Speed relative to the Earth's centre, km/h. */
        public double speedKmh;

        public boolean up() {
            return elevation > 0;
        }

        /** Sunlit, at least minElevation high, and the observer's sky dark enough (Sun below -6°). */
        public boolean visible(double minElevation) {
            return sunlit && elevation >= minElevation && sunElevation < Passes.MAX_SUN_ELEVATION;
        }
    }

    // ---------------------------------------------------------------- time

    static double julianDay(long epochMillis) {
        return epochMillis / 86400000.0 + 2440587.5;
    }

    /** Greenwich mean sidereal time, radians (IAU-82, as SGP4's TEME frame uses). */
    static double gmst(double jdUt1) {
        double t = (jdUt1 - 2451545.0) / 36525.0;
        double sec = -6.2e-6 * t * t * t + 0.093104 * t * t + (876600.0 * 3600 + 8640184.812866) * t + 67310.54841;
        double g = (Math.toRadians(sec / 240.0)) % (2 * Math.PI);
        return g < 0 ? g + 2 * Math.PI : g;
    }

    // ---------------------------------------------------------------- the Sun

    /** Unit vector toward the Sun in the equatorial frame of date (accurate to about 0.01°). */
    static double[] sunDirection(double jd) {
        double n = jd - 2451545.0;
        double l = Math.toRadians(mod360(280.460 + 0.9856474 * n));
        double g = Math.toRadians(mod360(357.528 + 0.9856003 * n));
        double lambda = l + Math.toRadians(1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g));
        double eps = Math.toRadians(23.439 - 0.0000004 * n);
        return new double[]{Math.cos(lambda), Math.cos(eps) * Math.sin(lambda), Math.sin(eps) * Math.sin(lambda)};
    }

    // ---------------------------------------------------------------- the observer

    /** Observer position in TEME (km) for a given sidereal angle (rad). */
    static double[] observerPosition(Observer o, double gmst) {
        double lat = Math.toRadians(o.lat), lon = Math.toRadians(o.lon), h = o.heightM / 1000.0;
        double sl = Math.sin(lat), cl = Math.cos(lat);
        double n = A / Math.sqrt(1 - E2 * sl * sl);
        double theta = gmst + lon;
        double rxy = (n + h) * cl;
        return new double[]{rxy * Math.cos(theta), rxy * Math.sin(theta), (n * (1 - E2) + h) * sl};
    }

    /** East, north, up components of a TEME vector at the observer. */
    static double[] toEnu(double[] v, Observer o, double gmst) {
        double lat = Math.toRadians(o.lat);
        double theta = gmst + Math.toRadians(o.lon);
        double sl = Math.sin(lat), cl = Math.cos(lat), st = Math.sin(theta), ct = Math.cos(theta);
        double e = -st * v[0] + ct * v[1];
        double n = -sl * ct * v[0] - sl * st * v[1] + cl * v[2];
        double u = cl * ct * v[0] + cl * st * v[1] + sl * v[2];
        return new double[]{e, n, u};
    }

    /** Atmospheric refraction (deg) to add to a geometric elevation (Saemundsson). */
    static double refraction(double el) {
        if (el < -1.5) return 0;
        double h = Math.max(el, -1);
        return 1.02 / Math.tan(Math.toRadians(h + 10.3 / (h + 5.11))) / 60.0;
    }

    /** Fraction of light a diffusely-lit sphere sends back at a phase angle (rad), 1 at full. */
    static double phaseFunction(double phase) {
        return (Math.sin(phase) + (Math.PI - phase) * Math.cos(phase)) / Math.PI;
    }

    /** Visual magnitude at a range (km) and phase angle (rad, Sun-station-observer). */
    static double magnitude(double rangeKm, double phase) {
        double f = Math.max(1e-4, phaseFunction(phase));
        return STANDARD_MAGNITUDE + 5 * Math.log10(rangeKm / 1000.0) - PHASE_WEIGHT * 2.5 * Math.log10(f * Math.PI);
    }

    /** True if a TEME position (km) is outside Earth's (cylindrical) shadow. */
    static boolean sunlit(double[] r, double[] sun) {
        double d = r[0] * sun[0] + r[1] * sun[1] + r[2] * sun[2];
        if (d > 0) return true;
        double px = r[0] - d * sun[0], py = r[1] - d * sun[1], pz = r[2] - d * sun[2];
        return px * px + py * py + pz * pz > SHADOW_R * SHADOW_R;
    }

    /** The ISS as seen from o at time t. Throws Sgp4Exception if the elements can't reach t. */
    public static Look look(Sgp4 sat, Observer o, long t) {
        double[] s = sat.at(t);
        double jd = julianDay(t);
        double g = gmst(jd);
        double[] obs = observerPosition(o, g);
        double[] rho = {s[0] - obs[0], s[1] - obs[1], s[2] - obs[2]};
        double range = Math.sqrt(rho[0] * rho[0] + rho[1] * rho[1] + rho[2] * rho[2]);
        double[] enu = toEnu(rho, o, g);
        Look l = new Look();
        l.time = t;
        l.rangeKm = range;
        l.azimuth = mod360(Math.toDegrees(Math.atan2(enu[0], enu[1])));
        l.geometricElevation = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, enu[2] / range))));
        l.elevation = l.geometricElevation + refraction(l.geometricElevation);

        double[] sun = sunDirection(jd);
        double[] sunEnu = toEnu(sun, o, g);
        double sunEl = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, sunEnu[2]))));
        l.sunElevation = sunEl + refraction(sunEl);
        l.sunlit = sunlit(s, sun);
        if (l.sunlit) {
            // phase angle at the station between the Sun and the observer
            double cos = -(rho[0] * sun[0] + rho[1] * sun[1] + rho[2] * sun[2]) / range;
            l.magnitude = magnitude(range, Math.acos(Math.max(-1, Math.min(1, cos))));
        } else {
            l.magnitude = Double.NaN;
        }
        subPoint(s, g, l);
        l.speedKmh = Math.sqrt(s[3] * s[3] + s[4] * s[4] + s[5] * s[5]) * 3600;
        return l;
    }

    /** Fills in the point below the station (geodetic, WGS-84). */
    private static void subPoint(double[] s, double gmst, Look l) {
        double lon = Math.atan2(s[1], s[0]) - gmst;
        double p = Math.hypot(s[0], s[1]);
        double lat = Math.atan2(s[2], p * (1 - E2));
        double h = 0;
        for (int i = 0; i < 5; i++) {
            double sl = Math.sin(lat);
            double n = A / Math.sqrt(1 - E2 * sl * sl);
            h = p / Math.cos(lat) - n;
            lat = Math.atan2(s[2], p * (1 - E2 * n / (n + h)));
        }
        l.subLat = Math.toDegrees(lat);
        l.subLon = wrap180(Math.toDegrees(lon));
        l.heightKm = h;
    }

    // ---------------------------------------------------------------- helpers

    static double wrap180(double a) {
        a = mod360(a);
        return a > 180 ? a - 360 : a;
    }

    static double mod360(double a) {
        a %= 360;
        return a < 0 ? a + 360 : a;
    }

    /** Unit vector (east, north, up) for an azimuth and altitude in degrees. */
    public static float[] enu(double azDeg, double altDeg) {
        double a = Math.toRadians(azDeg), e = Math.toRadians(altDeg);
        return new float[]{(float) (Math.sin(a) * Math.cos(e)), (float) (Math.cos(a) * Math.cos(e)),
                (float) Math.sin(e)};
    }
}
