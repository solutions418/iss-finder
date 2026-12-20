package io.github.solutions418.issfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.Test;

/** SGP4 against the published verification results (Vallado et al. 2006). */
public class Sgp4Test {

    static final String ISS_TLE = "ISS (ZARYA)\n"
            + "1 25544U 98067A   26353.57743494  .00003918  00000+0  76792-4 0  9997\n"
            + "2 25544  51.6317 102.5285 0006914 145.5572 214.5866 15.49924969600496\n";

    @Test
    public void verificationCases() throws Exception {
        int cases = 0, points = 0;
        double worstR = 0, worstV = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                getClass().getClassLoader().getResourceAsStream("sgp4_near_earth.txt"), StandardCharsets.US_ASCII))) {
            String line, l1 = null;
            Sgp4 sat = null;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#") || line.trim().isEmpty()) continue;
                if (line.startsWith("1 ")) {
                    l1 = line;
                    continue;
                }
                if (line.startsWith("2 ")) {
                    Tle tle = Tle.parse(l1 + "\n" + line);
                    assertNotNull(l1, tle);
                    sat = new Sgp4(tle);
                    cases++;
                    continue;
                }
                String[] p = line.trim().split("\\s+");
                double[] s = sat.propagate(Double.parseDouble(p[0]));
                for (int i = 0; i < 3; i++) {
                    double dr = Math.abs(s[i] - Double.parseDouble(p[1 + i]));
                    double dv = Math.abs(s[3 + i] - Double.parseDouble(p[4 + i]));
                    worstR = Math.max(worstR, dr);
                    worstV = Math.max(worstV, dv);
                    assertEquals(sat.tle.catalog + " t=" + p[0], Double.parseDouble(p[1 + i]), s[i], 1e-3);
                    assertEquals(sat.tle.catalog + " t=" + p[0], Double.parseDouble(p[4 + i]), s[3 + i], 1e-6);
                }
                points++;
            }
        }
        System.out.printf("SGP4: %d cases, %d points, worst %.2e km, %.2e km/s%n", cases, points, worstR, worstV);
        assertTrue(cases >= 9 && points > 100);
    }

    @Test
    public void parsesIssTle() {
        Tle t = Tle.parse(ISS_TLE);
        assertNotNull(t);
        assertEquals(25544, t.catalog);
        assertEquals("ISS (ZARYA)", t.name);
        // day 353.57743494 of 2026 = Dec 19, 13:51:30.38 UTC
        assertEquals(Instant.parse("2026-12-19T13:51:30.379Z").toEpochMilli(), t.epochMillis, 2);
        assertEquals(0.76792e-4, t.bstar, 1e-12);
        assertEquals(0.0006914, t.eccentricity, 1e-12);
        assertEquals(51.6317, t.inclination, 1e-9);
        assertEquals(15.49924969, t.meanMotion, 1e-9);
        double[] s = new Sgp4(t).propagate(0);
        double r = Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
        double v = Math.sqrt(s[3] * s[3] + s[4] * s[4] + s[5] * s[5]);
        assertTrue("height " + (r - 6378), r - 6378 > 380 && r - 6378 < 450);
        assertEquals(7.66, v, 0.05);
    }

    @Test
    public void rejectsBadTle() {
        assertNull(Tle.parse(ISS_TLE.replace("9997", "9998")));     // checksum
        assertNull(Tle.parse("<html>No GP data found</html>"));
        assertNull(Tle.parse(""));
        assertEquals(-0.13525e-3, Tle.exponential("-13525-3"), 1e-15);
        assertEquals(0, Tle.exponential(" 00000+0"), 0);
    }
}
