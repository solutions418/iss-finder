package io.github.solutions418.issfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.hardware.SensorManager;
import android.location.Location;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Random;
import java.util.TimeZone;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

/**
 * Renders the real activity off-device with a fixed place, time, orbit data
 * and phone orientation (there's no camera here, so a drawn sky stands in for
 * it). Writes PNGs to app/build/screenshots/.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "w411dp-h891dp-port-xxhdpi")
public class ScreenshotTest {

    private static final double LAT = 40.0150, LON = -105.2705;
    private static final ZoneId DENVER = ZoneId.of("America/Denver");

    @Before
    public void setUp() {
        MainActivity.synchronous = true;
        OrbitData.downloadsEnabled = false;
    }

    @After
    public void tearDown() {
        MainActivity.testNow = 0;
        MainActivity.synchronous = false;
        OrbitData.downloadsEnabled = true;
    }

    private static long at(int year, int month, int day, int hour, int minute, int second) {
        return ZonedDateTime.of(year, month, day, hour, minute, second, 0, DENVER).toInstant().toEpochMilli();
    }

    /** Starts the app at a time (Denver), with the orbit data "downloaded" a few hours before. */
    private MainActivity start(long when) {
        TimeZone.setDefault(TimeZone.getTimeZone(DENVER));
        MainActivity.testNow = when;
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        OrbitData.save(app, Tle.parse(Sgp4Test.ISS_TLE), when - 3 * 3600_000L);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        a.onPreviewConfigured(1440, 1080, 4.3f, 5.6f);
        Location l = new Location("gps");
        l.setLatitude(LAT);
        l.setLongitude(LON);
        l.setAltitude(1655);
        l.setAccuracy(4);
        l.setTime(when);
        a.onLocation(l);
        ShadowLooper.idleMainLooper();
        return a;
    }

    private static String text(View v, int id) {
        return ((TextView) v.findViewById(id)).getText().toString();
    }

    @Test
    public void listScreen() throws Exception {
        // 6:15 AM on Dec 26, 2026, ten minutes before a bright morning pass
        MainActivity a = start(at(2026, 12, 26, 6, 15, 0));
        Sky.Look l = a.lookForTest();
        assertNotNull(l);
        assertFalse(l.up());
        View info = a.findViewById(R.id.info_mode);
        assertEquals("Below the horizon", text(info, R.id.status));
        String next = text(info, R.id.next_line);
        assertTrue(next, next.startsWith("Next rises 6:2"));
        assertTrue(text(info, R.id.distance).endsWith("km"));

        LinearLayout list = a.findViewById(R.id.pass_list);
        assertTrue(list.getChildCount() >= 7);
        View first = list.getChildAt(0);
        String when = text(first, R.id.when);
        // Heavens-Above style: starts 6:25:46, 11° NW, highest 6:28:31 29° NNE, ends 6:31:29 10° E
        assertTrue(when, when.startsWith("Today · 6:25"));
        assertTrue(text(first, R.id.mag), text(first, R.id.mag).startsWith("mag −2."));
        assertTrue(text(first, R.id.top), text(first, R.id.top).startsWith("Highest 6:28") && text(first, R.id.top).contains("29° up"));
        assertTrue(text(first, R.id.start), text(first, R.id.start).contains("comes out of Earth's shadow"));
        assertTrue(text(first, R.id.end), text(first, R.id.end).startsWith("Ends 6:31"));
        assertEquals(View.GONE, a.findViewById(R.id.data_panel).getVisibility());
        String data = text(info, R.id.data_status);
        assertTrue(data, data.contains("6 days old") && data.contains("Downloaded from CelesTrak 3 h ago"));
        renderList(a, "list");
    }

    @Test
    public void staleData() throws Exception {
        // 17 days after the elements' epoch, and the last download attempt failed
        MainActivity a = start(at(2027, 1, 5, 18, 0, 0));
        OrbitData.prefs(a).edit().putString("error", OrbitData.ERR_OFFLINE).commit();
        a.refreshForTest();
        assertEquals(View.VISIBLE, a.findViewById(R.id.data_panel).getVisibility());
        String w = text(a.findViewById(R.id.info_mode), R.id.data_warning);
        assertTrue(w, w.contains("17 days old and needs a refresh"));
        String data = text(a.findViewById(R.id.info_mode), R.id.data_status);
        assertTrue(data, data.contains("no internet connection"));
        assertNotNull(a.lookForTest());
        renderList(a, "list_stale");

        // after a month the position and passes aren't shown at all
        MainActivity.testNow = at(2027, 2, 1, 18, 0, 0);
        a.refreshForTest();
        assertEquals(null, a.lookForTest());
        TextView empty = a.findViewById(R.id.passes_empty);
        assertEquals(View.VISIBLE, empty.getVisibility());
        assertTrue(empty.getText().toString().startsWith("Pass times need newer orbit data"));
    }

    @Test
    public void passAlert() throws Exception {
        MainActivity a = start(at(2026, 12, 26, 5, 0, 0));
        Switch sw = a.findViewById(R.id.alert_switch);
        assertFalse(sw.isChecked());
        sw.setChecked(true);
        ShadowLooper.idleMainLooper();
        assertTrue(PassAlerts.enabled(a));
        long[] next = PassAlerts.next(a);
        assertNotNull(next);
        // first bright (mag -2 or brighter) pass: 6:25:46 AM, so the alert is at 6:15:46
        assertEquals(at(2026, 12, 26, 6, 25, 46), next[1], 3000);
        assertEquals(next[1] - 10 * 60_000L, next[0]);
        ShadowAlarmManager am = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AlarmManager.class));
        assertEquals(1, am.getScheduledAlarms().size());
        assertEquals(next[0], am.getScheduledAlarms().get(0).getTriggerAtMs());
        String st = text(a.findViewById(R.id.info_mode), R.id.alert_status);
        assertTrue(st, st.startsWith("Next alert 6:15"));
        // 5 minutes' warning instead
        a.findViewById(R.id.lead_5).performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(next[1] - 5 * 60_000L, PassAlerts.next(a)[0]);
        renderList(a, "list_alert");
        sw.setChecked(false);
        ShadowLooper.idleMainLooper();
        assertEquals(null, PassAlerts.next(a));
        PassAlerts.prefs(a).edit().remove("alert_on").commit();
    }

    @Test
    public void aboutDialog() {
        MainActivity a = start(at(2026, 12, 26, 6, 15, 0));
        View about = a.findViewById(R.id.about);
        assertEquals(View.VISIBLE, about.getVisibility());
        about.performClick();
        ShadowLooper.idleMainLooper();
        AlertDialog d = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(d);
        assertTrue(d.isShowing());
        String body = findText(d.getWindow().getDecorView());
        assertTrue(body, body.contains("ISS Finder"));
        assertTrue(body, body.contains("Version " + BuildConfig.VERSION_NAME));
        assertTrue(body, body.contains("github.com/solutions418"));
        View root = d.getWindow().getDecorView();
        Bitmap bmp = Bitmap.createBitmap(Math.max(1, root.getWidth()), Math.max(1, root.getHeight()),
                Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(bmp));
        try {
            save(bmp, "about");
        } catch (Exception ignored) {
        }
    }

    private static String findText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(findText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    private static double decl() {
        return new android.hardware.GeomagneticField((float) LAT, (float) LON, 1655,
                MainActivity.testNow).getDeclination();
    }

    @Test
    public void cameraDuringPass() throws Exception {
        // 6:28:20 AM: the station near its highest, about 29° up in the north-north-east
        MainActivity a = start(at(2026, 12, 26, 6, 28, 20));
        Sky.Look l = a.lookForTest();
        assertTrue(l.up() && l.sunlit);
        View info = a.findViewById(R.id.info_mode);
        assertEquals("Above the horizon · visible now", text(info, R.id.status));
        // tap the pass: opens the camera view with its path
        ((LinearLayout) a.findViewById(R.id.pass_list)).getChildAt(0).performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, a.findViewById(R.id.camera_mode).getVisibility());
        a.setOrientationForTest(Projector.uprightMatrix(15 - decl(), 22));
        a.setAccuracyForTest(SensorManager.SENSOR_STATUS_ACCURACY_HIGH);
        a.findViewById(R.id.cam_warning).setVisibility(View.GONE);
        ShadowLooper.idleMainLooper();
        View cam = a.findViewById(R.id.camera_mode);
        String target = text(cam, R.id.cam_target);
        assertTrue(target, target.startsWith("ISS · 2") && target.contains("in sunlight"));
        String detail = text(cam, R.id.cam_target_detail);
        assertTrue(detail, detail.contains("km away") && (detail.contains("In view") || detail.contains("turn")));
        assertTrue(text(cam, R.id.legend).startsWith("Line: path of the 6:25"));
        renderCamera(a, "camera");
        a.findViewById(R.id.snapshot).performClick();
        assertNotNull(a.lastSnapshot);
        save(a.lastSnapshot, "snapshot");

        // looking south: the station is behind you, shown by an edge arrow
        a.setOrientationForTest(Projector.uprightMatrix(190 - decl(), 20));
        ShadowLooper.idleMainLooper();
        assertTrue(text(cam, R.id.cam_target_detail).contains("turn around"));
        renderCamera(a, "camera_arrow");

        a.findViewById(R.id.back).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.info_mode).getVisibility());
    }

    @Test
    public void cameraBeforePass() throws Exception {
        // 6:22 AM, before the pass: its path is drawn, and the station (below the horizon) gets an arrow
        MainActivity a = start(at(2026, 12, 26, 6, 22, 0));
        a.findViewById(R.id.camera_button).performClick();
        ShadowLooper.idleMainLooper();
        a.setOrientationForTest(Projector.uprightMatrix(10 - decl(), 18));
        a.setAccuracyForTest(SensorManager.SENSOR_STATUS_ACCURACY_HIGH);
        a.findViewById(R.id.cam_warning).setVisibility(View.GONE);
        ShadowLooper.idleMainLooper();
        View cam = a.findViewById(R.id.camera_mode);
        assertEquals("ISS · below the horizon", text(cam, R.id.cam_target));
        String detail = text(cam, R.id.cam_target_detail);
        assertTrue(detail, detail.contains("next pass 6:25"));
        renderCamera(a, "camera_before");
    }

    @Test
    public void perimeterRoundTrip() {
        for (double p = 0; p < 1000; p += 37) {
            float[] pt = OverlayView.perimeterPoint(p, 10, 20, 300, 200);
            assertEquals(p, OverlayView.perimeterPos(pt[0], pt[1], 10, 20, 300, 200), 0.01);
        }
    }

    private void renderList(MainActivity a, String name) throws Exception {
        ScrollView sv = a.findViewById(R.id.scroll);
        View content = sv.getChildAt(0);
        assertTrue(content.getHeight() > 0);
        View root = a.getWindow().getDecorView();
        Bitmap screen = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas sc = new Canvas(screen);
        root.draw(sc);
        save(screen, name);
        Bitmap all = Bitmap.createBitmap(content.getWidth(), content.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(all);
        c.drawColor(0xFF05080D);
        content.draw(c);
        save(all, name + "_full");
    }

    private void renderCamera(MainActivity a, String name) throws Exception {
        View root = a.getWindow().getDecorView();
        a.getWindow().setBackgroundDrawable(null);
        a.findViewById(R.id.root).setBackground(null);
        a.findViewById(R.id.camera_mode).setBackground(null);
        Bitmap bmp = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF000000);
        View pv = a.findViewById(R.id.preview);
        int[] loc = new int[2];
        pv.getLocationInWindow(loc);
        OverlayView ov = a.findViewById(R.id.overlay);
        ov.updateProjector(ov.getWidth(), ov.getHeight());
        Projector p = ov.projector();
        int[] ol = new int[2];
        ov.getLocationInWindow(ol);
        float[] v = Sky.enu(p.viewAzimuth(), 0), s = new float[2];
        float horizonY = p.project(v[0], v[1], v[2], s) ? s[1] + ol[1] : loc[1] + pv.getHeight();
        horizonY = Math.max(loc[1], Math.min(loc[1] + pv.getHeight(), horizonY));
        c.save();
        c.clipRect(loc[0], loc[1], loc[0] + pv.getWidth(), loc[1] + pv.getHeight());
        Paint sky = new Paint();
        sky.setShader(new LinearGradient(0, loc[1], 0, horizonY, 0xFF050A18, 0xFF1A2A48, Shader.TileMode.CLAMP));
        c.drawRect(loc[0], loc[1], loc[0] + pv.getWidth(), horizonY, sky);
        Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
        Random r = new Random(4);
        for (int i = 0; i < 160; i++) {
            float x = loc[0] + r.nextFloat() * pv.getWidth(), y = loc[1] + r.nextFloat() * (horizonY - loc[1]);
            star.setColor(0x60FFFFFF + (r.nextInt(0x60) << 24));
            c.drawCircle(x, y, 1 + r.nextFloat() * 2, star);
        }
        Paint ground = new Paint();
        ground.setColor(0xFF0B0F0A);
        c.drawRect(loc[0], horizonY, loc[0] + pv.getWidth(), loc[1] + pv.getHeight(), ground);
        c.restore();
        pv.setVisibility(View.INVISIBLE); // draws white in Robolectric
        root.draw(c);
        pv.setVisibility(View.VISIBLE);
        save(bmp, name);
    }

    private static void save(Bitmap bmp, String name) throws Exception {
        File dir = new File("build/screenshots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
