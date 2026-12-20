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

import java.time.LocalDate;
import java.time.ZoneOffset;

/** A NORAD two-line element set: the orbit data SGP4 works from. */
public final class Tle {

    /** Catalog number of the ISS (Zarya). */
    public static final int ISS = 25544;

    public final String name, line1, line2;
    public final int catalog;
    /** Epoch of the elements, Unix millis (UTC). */
    public final long epochMillis;
    /** B* drag term (1/earth radii). */
    public final double bstar;
    /** Inclination, right ascension of the node, argument of perigee, mean anomaly: degrees. */
    public final double inclination, raan, argPerigee, meanAnomaly;
    public final double eccentricity;
    /** Mean motion, revolutions per day (Kozai). */
    public final double meanMotion;

    private Tle(String name, String l1, String l2) {
        this.name = name;
        this.line1 = l1;
        this.line2 = l2;
        catalog = Integer.parseInt(l1.substring(2, 7).trim());
        int yy = Integer.parseInt(l1.substring(18, 20).trim());
        int year = yy < 57 ? 2000 + yy : 1900 + yy;
        double day = Double.parseDouble(l1.substring(20, 32).trim());
        long jan1 = LocalDate.of(year, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
        epochMillis = jan1 + Math.round((day - 1) * 86400000.0);
        bstar = exponential(l1.substring(53, 61));
        inclination = Double.parseDouble(l2.substring(8, 16).trim());
        raan = Double.parseDouble(l2.substring(17, 25).trim());
        eccentricity = Double.parseDouble("0." + l2.substring(26, 33).trim());
        argPerigee = Double.parseDouble(l2.substring(34, 42).trim());
        meanAnomaly = Double.parseDouble(l2.substring(43, 51).trim());
        meanMotion = Double.parseDouble(l2.substring(52, 63).trim());
    }

    /** " 12345-3" -> 0.12345e-3 (the TLE's implied-decimal exponential format). */
    static double exponential(String f) {
        f = f.trim();
        if (f.isEmpty()) return 0;
        int sign = 1;
        if (f.charAt(0) == '-' || f.charAt(0) == '+') {
            if (f.charAt(0) == '-') sign = -1;
            f = f.substring(1);
        }
        int e = Math.max(f.lastIndexOf('-'), f.lastIndexOf('+'));
        if (e <= 0) return sign * Double.parseDouble("0." + f);
        double mant = Double.parseDouble("0." + f.substring(0, e).trim());
        int exp = Integer.parseInt(f.substring(e).replace("+", ""));
        return sign * mant * Math.pow(10, exp);
    }

    /** The modulo-10 checksum in column 69: digits count as themselves, '-' as 1. */
    static boolean checksumOk(String line) {
        if (line.length() < 69) return false;
        int sum = 0;
        for (int i = 0; i < 68; i++) {
            char c = line.charAt(i);
            if (c >= '0' && c <= '9') sum += c - '0';
            else if (c == '-') sum++;
        }
        return Character.isDigit(line.charAt(68)) && sum % 10 == line.charAt(68) - '0';
    }

    /**
     * Parses the first element set in text (two or three lines, as CelesTrak
     * serves it). Returns null if there's none or a checksum is wrong.
     */
    public static Tle parse(String text) {
        if (text == null) return null;
        String[] lines = text.replace("\r", "").split("\n");
        for (int i = 0; i + 1 < lines.length; i++) {
            String l1 = rstrip(lines[i]), l2 = rstrip(lines[i + 1]);
            if (!l1.startsWith("1 ") || !l2.startsWith("2 ")) continue;
            if (!checksumOk(l1) || !checksumOk(l2)) return null;
            if (!l1.substring(2, 7).equals(l2.substring(2, 7))) return null;
            String name = i > 0 && !lines[i - 1].trim().isEmpty() && !lines[i - 1].startsWith("2 ")
                    ? lines[i - 1].trim() : "";
            try {
                return new Tle(name, l1.substring(0, 69), l2.substring(0, 69));
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private static String rstrip(String s) {
        int n = s.length();
        while (n > 0 && Character.isWhitespace(s.charAt(n - 1))) n--;
        return s.substring(0, n);
    }

    /** The two element lines, for saving. */
    public String text() {
        return line1 + "\n" + line2;
    }
}
