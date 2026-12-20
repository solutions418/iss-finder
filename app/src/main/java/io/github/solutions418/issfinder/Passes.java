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

import java.util.ArrayList;
import java.util.List;

/**
 * Finds the ISS's passes over an observer: when it rises above the horizon,
 * its highest point and when it sets, and the part of each pass you can see
 * by eye (station in sunlight, sky dark enough, at least 10° up).
 */
public final class Passes {

    private Passes() {
    }

    /** A pass is listed as visible from this elevation (deg); lower is usually lost in haze and trees. */
    public static final double MIN_ELEVATION = 10;
    /** The sky counts as dark enough once the Sun is this far down (deg): the end of civil twilight. */
    public static final double MAX_SUN_ELEVATION = -6;
    /** A visible pass this bright (magnitude) or brighter counts as bright, for alerts. */
    public static final double BRIGHT = -2.0;

    private static final long SCAN_STEP = 20_000, FINE_STEP = 5_000, PATH_STEP = 10_000;

    public static final class Pass {
        /** Horizon crossings and the highest point of the whole pass. */
        public Sky.Look rise, culmination, set;
        /** The part you can see by eye; all null if none of it is visible. */
        public Sky.Look start, top, end;
        /** Brightest magnitude while visible (NaN if not visible). */
        public double brightest = Double.NaN;
        /** The visible part begins as the station leaves Earth's shadow / ends as it enters it. */
        public boolean startsFromShadow, endsInShadow;
        /** Points along the whole pass, every 10 s, for drawing its path. */
        public final List<Sky.Look> path = new ArrayList<>();

        public boolean visible() {
            return start != null;
        }

        public boolean bright() {
            return visible() && Math.round(brightest * 10) <= Math.round(BRIGHT * 10);
        }

        public boolean upAt(long t) {
            return t >= rise.time && t <= set.time;
        }
    }

    private interface Test {
        boolean at(long t);
    }

    /**
     * Every pass that's still in progress at {@code from} or begins before
     * {@code to}, in time order. Stops early if the elements can't be propagated.
     */
    public static List<Pass> find(Sgp4 sat, Sky.Observer o, long from, long to) {
        List<Pass> out = new ArrayList<>();
        try {
            long t = from - 25 * 60000L; // a pass never lasts this long, so we start outside one
            double prev = Sky.look(sat, o, t).elevation;
            while (t < to) {
                long tn = t + SCAN_STEP;
                double el = Sky.look(sat, o, tn).elevation;
                if (prev <= 0 && el > 0) {
                    long rise = crossing(sat, o, t, tn, true);
                    long set = findSet(sat, o, tn);
                    if (set < 0 || rise > to) break;
                    if (set >= from) out.add(build(sat, o, rise, set));
                    t = set;
                    prev = Sky.look(sat, o, t).elevation;
                    continue;
                }
                t = tn;
                prev = el;
            }
        } catch (Sgp4.Sgp4Exception ignored) {
            // elements too old or decayed: return what we have
        }
        return out;
    }

    private static long findSet(Sgp4 sat, Sky.Observer o, long t) {
        for (int i = 0; i < 200; i++) {
            long tn = t + SCAN_STEP;
            if (Sky.look(sat, o, tn).elevation <= 0) return crossing(sat, o, t, tn, false);
            t = tn;
        }
        return -1;
    }

    /** Time (to ~0.5 s) the elevation crosses 0 between a and b. */
    private static long crossing(Sgp4 sat, Sky.Observer o, long a, long b, boolean rising) {
        return refine(a, b, x -> (Sky.look(sat, o, x).elevation > 0) == rising);
    }

    /** With test false at a and true at b, narrows to where it changes. */
    private static long refine(long a, long b, Test test) {
        while (b - a > 500) {
            long m = (a + b) / 2;
            if (test.at(m)) b = m;
            else a = m;
        }
        return (a + b) / 2;
    }

    private static Pass build(Sgp4 sat, Sky.Observer o, long rise, long set) {
        Pass p = new Pass();
        p.rise = Sky.look(sat, o, rise);
        p.set = Sky.look(sat, o, set);
        p.culmination = Sky.look(sat, o, highest(sat, o, rise, set));
        for (long t = rise; t < set; t += PATH_STEP) p.path.add(t == rise ? p.rise : Sky.look(sat, o, t));
        p.path.add(p.set);

        // the visible part
        double minEl = MIN_ELEVATION;
        Test vis = x -> Sky.look(sat, o, x).visible(minEl);
        long first = -1, last = -1;
        for (long t = rise; t <= set; t += FINE_STEP) {
            if (vis.at(t)) {
                if (first < 0) first = t;
                last = t;
            }
        }
        if (first < 0) return p;
        long vs = first > rise ? refine(first - FINE_STEP, first, vis) : first;
        long ve = last + FINE_STEP <= set ? refine(last, last + FINE_STEP, x -> !vis.at(x)) : last;
        // keep both ends inside the visible part
        if (!vis.at(vs)) vs += 500;
        if (!vis.at(ve)) ve -= 500;
        if (ve <= vs) return p;
        p.start = Sky.look(sat, o, vs);
        p.end = Sky.look(sat, o, ve);
        long top = Math.max(vs, Math.min(ve, p.culmination.time));
        p.top = top == p.culmination.time ? p.culmination : Sky.look(sat, o, top);
        Sky.Look before = Sky.look(sat, o, vs - 2000), after = Sky.look(sat, o, ve + 2000);
        p.startsFromShadow = !before.sunlit && before.elevation >= MIN_ELEVATION;
        p.endsInShadow = !after.sunlit && after.elevation >= MIN_ELEVATION;
        double best = Math.min(p.start.magnitude, p.end.magnitude);
        if (!Double.isNaN(p.top.magnitude)) best = Math.min(best, p.top.magnitude);
        for (long t = vs; t <= ve; t += FINE_STEP) {
            Sky.Look l = Sky.look(sat, o, t);
            if (l.sunlit) best = Math.min(best, l.magnitude);
        }
        p.brightest = best;
        return p;
    }

    /** Time of the highest point between a and b (elevation rises then falls). */
    private static long highest(Sgp4 sat, Sky.Observer o, long a, long b) {
        double g = (Math.sqrt(5) - 1) / 2;
        double lo = a, hi = b;
        while (hi - lo > 500) {
            double m1 = hi - g * (hi - lo), m2 = lo + g * (hi - lo);
            if (Sky.look(sat, o, (long) m1).elevation < Sky.look(sat, o, (long) m2).elevation) lo = m1;
            else hi = m2;
        }
        return (long) ((lo + hi) / 2);
    }
}
