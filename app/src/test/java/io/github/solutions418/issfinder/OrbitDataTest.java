package io.github.solutions418.issfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import java.time.Instant;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** When the orbit data is downloaded, and the built-in copy. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class OrbitDataTest {

    private Context c;
    private static final long H = 3600_000L;

    @Before
    public void setUp() {
        c = RuntimeEnvironment.getApplication();
        OrbitData.prefs(c).edit().clear().commit();
        OrbitData.downloadsEnabled = true;
    }

    @After
    public void tearDown() {
        OrbitData.downloadsEnabled = true;
    }

    @Test
    public void builtInCopy() {
        assertTrue(OrbitData.isBuiltIn(c));
        Tle t = OrbitData.load(c);
        assertNotNull(t);
        assertEquals(Tle.ISS, t.catalog);
        assertEquals(Tle.parse(Sgp4Test.ISS_TLE).epochMillis, t.epochMillis);
    }

    @Test
    public void downloadsOnlyWhenADayOld() {
        long now = Instant.parse("2026-12-20T12:00:00Z").toEpochMilli();
        // never downloaded: due
        assertTrue(OrbitData.due(c, now, false));
        OrbitData.save(c, Tle.parse(Sgp4Test.ISS_TLE), now);
        assertFalse(OrbitData.isBuiltIn(c));
        // opened again later the same day: not due
        assertFalse(OrbitData.due(c, now + 5 * H, false));
        assertFalse(OrbitData.due(c, now + 22 * H, false));
        // more than about a day later: due
        assertTrue(OrbitData.due(c, now + 24 * H, false));
        // after a failed try, wait a while before trying again on the next open
        OrbitData.prefs(c).edit().putLong("attempt", now + 24 * H).putString("error", "offline").commit();
        assertFalse(OrbitData.due(c, now + 24 * H + 5 * 60_000L, false));
        assertTrue(OrbitData.due(c, now + 24 * H + 5 * 60_000L, true)); // Try again
        assertTrue(OrbitData.due(c, now + 24 * H + 16 * 60_000L, false));
        // and never in tests with downloads off
        OrbitData.downloadsEnabled = false;
        assertFalse(OrbitData.due(c, now + 48 * H, true));
    }

    @Test
    public void keepsTheNewerElements() {
        long now = Instant.parse("2026-12-20T12:00:00Z").toEpochMilli();
        Tle newer = Tle.parse(Sgp4Test.ISS_TLE);
        OrbitData.save(c, newer, now);
        Tle older = Tle.parse("1 25544U 98067A   26350.50000000  .00003918  00000+0  76792-4 0  9996\n"
                + "2 25544  51.6317 102.5285 0006914 145.5572 214.5866 15.49924969600496");
        assertNotNull(older);
        OrbitData.save(c, older, now + H);
        assertEquals(newer.epochMillis, OrbitData.load(c).epochMillis);
        assertEquals(now + H, OrbitData.downloaded(c));
    }
}
