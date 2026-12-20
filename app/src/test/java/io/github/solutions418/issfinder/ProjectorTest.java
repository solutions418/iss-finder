package io.github.solutions418.issfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ProjectorTest {

    private static float[] project(Projector p, double az, double alt) {
        float[] v = Sky.enu(az, alt), s = new float[2];
        assertTrue(p.project(v[0], v[1], v[2], s));
        return s;
    }

    @Test
    public void lookingAtAPointPutsItInTheCentre() {
        Projector p = new Projector();
        p.set(Projector.uprightMatrix(200, 30), 0, 0, 0, 1000, 500, 800);
        float[] s = project(p, 200, 30);
        assertEquals(500, s[0], 0.01);
        assertEquals(800, s[1], 0.01);
        assertEquals(200, p.viewAzimuth(), 1e-3);
        assertEquals(30, p.viewElevation(), 1e-3);
    }

    @Test
    public void declinationTurnsMagneticIntoTrue() {
        // 10 degrees east declination: true 180 is magnetic 170
        Projector p = new Projector();
        p.set(Projector.uprightMatrix(170, 20), 10, 0, 0, 1000, 500, 800);
        float[] s = project(p, 180, 20);
        assertEquals(500, s[0], 0.01);
        assertEquals(800, s[1], 0.01);
        assertEquals(180, p.viewAzimuth(), 1e-3);
    }

    @Test
    public void screenDirections() {
        Projector p = new Projector();
        p.set(Projector.uprightMatrix(180, 0), 0, 0, 0, 1000, 500, 800);
        assertTrue(project(p, 200, 0)[0] > 500); // west of south is to the right when facing south
        assertTrue(project(p, 180, 10)[1] < 800); // higher is up the screen
        float[] v = Sky.enu(0, 0), s = new float[2];
        assertFalse(p.project(v[0], v[1], v[2], s)); // north is behind
        // a 10 degree offset is f*tan(10) pixels
        assertEquals(500 + 1000 * Math.tan(Math.toRadians(10)), project(p, 190, 0)[0], 0.05);
    }

    @Test
    public void nudgeOffsetsMoveTheOverlay() {
        Projector p = new Projector();
        p.set(Projector.uprightMatrix(180, 20), 0, 3, -2, 1000, 500, 800);
        float[] s = project(p, 180, 20);
        assertTrue(s[0] > 500);  // positive yaw moves right
        assertTrue(s[1] > 800);  // negative pitch moves down
        // at 20 degrees up, 3 degrees of azimuth is about 3*cos(20) degrees across the view
        assertEquals(500 + 1000 * Math.tan(Math.toRadians(3 * Math.cos(Math.toRadians(20)))), s[0], 1);
    }
}
