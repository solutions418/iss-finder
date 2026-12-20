package io.github.solutions418.issfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** Visible passes and look angles against Heavens-Above's predictions for the same elements. */
public class PassesTest {

    private static final List<String> COMPASS = Arrays.asList("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW");

    static Sgp4 iss() {
        return new Sgp4(Tle.parse(Sgp4Test.ISS_TLE));
    }

    @Test
    public void matchesHeavensAbove() throws Exception {
        Sky.Observer greenwich = new Sky.Observer(51.4779, -0.0015, 46);
        long from = Instant.parse("2026-12-20T02:40:00Z").toEpochMilli();
        List<Passes.Pass> visible = new ArrayList<>();
        for (Passes.Pass p : Passes.find(iss(), greenwich, from, from + 10 * 86400_000L)) {
            if (p.visible()) visible.add(p);
        }
        List<String[]> ref = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                getClass().getClassLoader().getResourceAsStream("heavens_above_greenwich.txt"),
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.startsWith("#") && !line.trim().isEmpty()) ref.add(line.split("\\s*\\|\\s*"));
            }
        }
        assertEquals(20, ref.size());
        assertEquals(ref.size(), visible.size());
        double worstMag = 0;
        long worstT = 0;
        for (int i = 0; i < ref.size(); i++) {
            String[] row = ref.get(i);
            Passes.Pass p = visible.get(i);
            String date = row[0].split(" ")[0];
            double mag = Double.parseDouble(row[0].split(" ")[1]);
            // the last-but-two pass ends in morning twilight, where a small difference in the
            // Sun's limit moves the ends by several seconds
            long tol = row[1].startsWith("07:16:48") ? 20_000 : 3_000;
            Sky.Look[] mine = {p.start, p.top, p.end};
            for (int k = 0; k < 3; k++) {
                String[] f = row[1 + k].split(" ");
                long t = Instant.parse(date + "T" + f[0] + "Z").toEpochMilli();
                String what = date + " " + row[1 + k];
                assertEquals(what, t, mine[k].time, tol);
                worstT = Math.max(worstT, Math.abs(t - mine[k].time));
                assertEquals(what, Double.parseDouble(f[1]), mine[k].elevation, 1.0);
                double dirAz = COMPASS.indexOf(f[2]) * 22.5;
                assertTrue(what + " az " + mine[k].azimuth,
                        Math.abs(Sky.wrap180(mine[k].azimuth - dirAz)) <= 11.25 + 1.5);
            }
            assertEquals(date + " magnitude", mag, p.brightest, 0.3);
            worstMag = Math.max(worstMag, Math.abs(mag - p.brightest));
        }
        System.out.printf("Heavens-Above: %d passes, worst time %d ms, worst magnitude %.2f%n",
                ref.size(), worstT, worstMag);
    }

    @Test
    public void shadowAndPassFlags() {
        Sky.Observer greenwich = new Sky.Observer(51.4779, -0.0015, 46);
        long from = Instant.parse("2026-12-20T02:40:00Z").toEpochMilli();
        List<Passes.Pass> all = Passes.find(iss(), greenwich, from, from + 2 * 86400_000L);
        Passes.Pass first = null;
        for (Passes.Pass p : all) {
            assertTrue(p.rise.time < p.culmination.time && p.culmination.time < p.set.time);
            assertTrue(p.set.time - p.rise.time < 12 * 60_000L);
            assertEquals(0, p.rise.elevation, 0.05);
            assertEquals(0, p.set.elevation, 0.05);
            assertTrue(p.path.size() > 2);
            if (p.visible() && first == null) first = p;
        }
        assertNotNull(first);
        // 05:40:49: comes out of Earth's shadow high in the south-east, so it starts at its highest
        assertTrue(first.startsFromShadow);
        assertFalse(first.endsInShadow);
        assertEquals(first.start.time, first.top.time);
        // a bright pass for alerts
        assertTrue(first.bright());
        // a daytime pass: above the horizon but not visible
        boolean sawDaytime = false;
        for (Passes.Pass p : all) {
            if (!p.visible() && p.culmination.sunElevation > 0) sawDaytime = true;
        }
        assertTrue(sawDaytime);
    }

    @Test
    public void lookAngles() {
        // Directly below the station, it's straight up and at its height.
        Sgp4 s = iss();
        long t = Instant.parse("2026-12-20T05:00:00Z").toEpochMilli();
        Sky.Look l = Sky.look(s, new Sky.Observer(0, 0, 0), t);
        Sky.Look over = Sky.look(s, new Sky.Observer(l.subLat, l.subLon, 0), t);
        assertEquals(90, over.geometricElevation, 0.05);
        assertEquals(l.heightKm, over.rangeKm, 0.5);
        assertTrue(l.heightKm > 380 && l.heightKm < 450);
        assertEquals(27_600, l.speedKmh, 300);
        // refraction lifts things near the horizon by about half a degree
        assertEquals(0.48, Sky.refraction(0), 0.05);
        assertEquals(0, Sky.refraction(45), 0.02);
    }

    @Test
    public void sunAndShadow() {
        // December solstice: Sun near declination -23.4°
        double[] sun = Sky.sunDirection(Sky.julianDay(Instant.parse("2026-12-21T20:50:00Z").toEpochMilli()));
        assertEquals(-23.44, Math.toDegrees(Math.asin(sun[2])), 0.02);
        // A point just behind the Earth is in shadow, one beside it isn't.
        double[] behind = {-sun[0] * 7000, -sun[1] * 7000, -sun[2] * 7000};
        assertFalse(Sky.sunlit(behind, sun));
        double[] side = {sun[1] * 7000, -sun[0] * 7000, 0};
        assertTrue(Sky.sunlit(side, sun));
        // magnitude: standard at 1000 km and phase 90°
        assertEquals(Sky.STANDARD_MAGNITUDE, Sky.magnitude(1000, Math.PI / 2), 1e-9);
        assertTrue(Sky.magnitude(500, 1.0) < Sky.magnitude(1500, 1.0));
    }
}
