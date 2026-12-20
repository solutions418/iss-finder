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

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Html;
import android.text.method.LinkMovementMethod;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.OutputStream;
import java.text.DateFormat;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements SensorEventListener, CameraController.Listener {

    private static final int REQ_LOCATION = 1, REQ_CAMERA = 2, REQ_NOTIFY = 3;
    private static final String[] COMPASS = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"};
    /** How far ahead passes are listed. */
    static final long PASS_WINDOW = 10 * 86400_000L;
    private static final int MAX_ROWS = 12;

    private SharedPreferences prefs;

    // main screen
    private View infoMode, cameraMode;
    private TextView dateTime, timesNote, locationText, message;
    private View messagePanel, dataPanel;
    private Button messageButton;
    private TextView status, azimuthText, elevationText, distanceText, distanceMiText, groundText, nextLine;
    private LinearLayout passList;
    private TextView passesEmpty, dataWarning, dataStatus, alertText, alertStatus;
    private Switch alertSwitch;
    private View alertLeads;
    private final TextView[] leadChips = new TextView[PassAlerts.LEADS.length];
    private String passRowsKey = "";

    // camera mode
    private CameraLayout cameraLayout;
    private TextureView preview;
    private OverlayView overlay;
    private TextView camTarget, camTargetDetail, viewHeading, legend, camWarning, camMessage, nudgeValues, calibrationStatus;
    private View camMessagePanel, nudgePanel, calibrationCard, flash;
    private Button camMessageButton;
    private boolean inCamera;
    private Object backCallback;
    /** The pass picked from the list to show in the camera view (null = the current or next one). */
    private Passes.Pass picked;

    private CameraController camera;
    private SensorManager sensors;
    private Sensor rotationSensor, magSensor, accelSensor;
    private LocationManager locationManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    // orientation
    private final float[] quat = new float[4];
    private boolean haveQuat;
    private final float[] rot = new float[9], remapped = new float[9];
    private final float[] gravity = new float[3], geomag = new float[3];
    private boolean haveGravity, haveGeomag, haveRotation;
    private int magAccuracy = -1;
    private float headingAccuracyDeg = -1;
    private float fieldStrength;
    private long lastHeadingText;
    private boolean calibrationPromptShown;

    // location, orbit and passes
    private Location location;
    private boolean locationLive;
    private double declination;
    private Tle tle;
    private Sgp4 sat;
    private Sky.Look look;
    private boolean downloading;
    private List<Passes.Pass> passes = Collections.emptyList();
    private long passesEpoch, passesUntil;
    private double passesLat = Double.NaN, passesLon = Double.NaN;
    private int passesGen;
    private boolean passesPending;
    private Passes.Pass shownPass;
    private String shownPathKey = "";

    private double yaw, pitch, fovScale = 1;
    private boolean nudging;
    private boolean askedLocationThisResume;

    /** Fixed clock for off-device rendering tests; 0 = real time. */
    static long testNow;
    /** Off-device tests: do background work straight away on the calling thread. */
    static boolean synchronous;

    static long now() {
        return testNow != 0 ? testNow : System.currentTimeMillis();
    }

    // A full implementation, not a lambda: before Android 11 the other methods
    // have no default bodies, so a lambda crashes (AbstractMethodError) when
    // location is switched on or off while the app is open.
    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location l) {
            onLocation(l);
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
            updateMessages();
        }

        @Override
        public void onProviderDisabled(String provider) {
            updateMessages();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateSky();
            handler.postDelayed(this, inCamera ? 500 : 1000);
        }
    };

    /** Runs work in the background, then done on the main thread. */
    private void background(Runnable work, Runnable done) {
        if (synchronous) {
            work.run();
            if (done != null) done.run();
            return;
        }
        io.execute(() -> {
            work.run();
            if (done != null) runOnUiThread(() -> {
                if (!isDestroyed()) done.run();
            });
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.root);
        View camUi = findViewById(R.id.cam_ui);
        infoMode = findViewById(R.id.info_mode);
        cameraMode = findViewById(R.id.camera_mode);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                camUi.setPadding(i.left, i.top, i.right, i.bottom);
                infoMode.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }

        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        yaw = prefs.getFloat("yaw", 0);
        pitch = prefs.getFloat("pitch", 0);
        fovScale = prefs.getFloat("fov_scale", 1);

        dateTime = findViewById(R.id.date_time);
        timesNote = findViewById(R.id.times_note);
        locationText = findViewById(R.id.location);
        messagePanel = findViewById(R.id.message_panel);
        message = findViewById(R.id.message);
        messageButton = findViewById(R.id.message_button);
        dataPanel = findViewById(R.id.data_panel);
        dataWarning = findViewById(R.id.data_warning);
        dataStatus = findViewById(R.id.data_status);
        status = findViewById(R.id.status);
        azimuthText = findViewById(R.id.azimuth);
        elevationText = findViewById(R.id.elevation);
        distanceText = findViewById(R.id.distance);
        distanceMiText = findViewById(R.id.distance_mi);
        groundText = findViewById(R.id.ground);
        nextLine = findViewById(R.id.next_line);
        passList = findViewById(R.id.pass_list);
        passesEmpty = findViewById(R.id.passes_empty);
        alertSwitch = findViewById(R.id.alert_switch);
        alertText = findViewById(R.id.alert_text);
        alertStatus = findViewById(R.id.alert_status);
        alertLeads = findViewById(R.id.alert_leads);
        int[] chipIds = {R.id.lead_5, R.id.lead_10, R.id.lead_15, R.id.lead_30};
        for (int i = 0; i < chipIds.length; i++) {
            int lead = PassAlerts.LEADS[i];
            leadChips[i] = findViewById(chipIds[i]);
            leadChips[i].setText(getString(R.string.alert_lead, lead));
            leadChips[i].setOnClickListener(v -> {
                prefs.edit().putInt("alert_lead", lead).apply();
                rescheduleAlerts();
            });
        }
        alertSwitch.setChecked(PassAlerts.enabled(this));
        alertSwitch.setOnCheckedChangeListener((b, on) -> {
            if (on == PassAlerts.enabled(this)) return;
            if (on && Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
                return;
            }
            setAlerts(on);
        });
        findViewById(R.id.data_retry).setOnClickListener(v -> maybeDownload(true));

        cameraLayout = findViewById(R.id.camera_layout);
        preview = findViewById(R.id.preview);
        overlay = findViewById(R.id.overlay);
        camTarget = findViewById(R.id.cam_target);
        camTargetDetail = findViewById(R.id.cam_target_detail);
        viewHeading = findViewById(R.id.view_heading);
        legend = findViewById(R.id.legend);
        camWarning = findViewById(R.id.cam_warning);
        camMessagePanel = findViewById(R.id.cam_message_panel);
        camMessage = findViewById(R.id.cam_message);
        camMessageButton = findViewById(R.id.cam_message_button);
        nudgePanel = findViewById(R.id.nudge_panel);
        nudgeValues = findViewById(R.id.nudge_values);
        calibrationCard = findViewById(R.id.calibration_card);
        calibrationStatus = findViewById(R.id.calibration_status);
        flash = findViewById(R.id.flash);

        overlay.setOffsets(yaw, pitch, fovScale);
        cameraLayout.setFocalListener(overlay::setBaseFocal);
        View topPanel = findViewById(R.id.cam_top_panel), buttons = findViewById(R.id.buttons);
        camUi.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int[] o = new int[2], tp = new int[2], bt = new int[2];
            overlay.getLocationInWindow(o);
            topPanel.getLocationInWindow(tp);
            buttons.getLocationInWindow(bt);
            float top = tp[1] + topPanel.getHeight() - o[1];
            float bottom = o[1] + overlay.getHeight() - bt[1];
            overlay.setInsets(Math.max(0, top), Math.max(0, bottom));
        });
        camera = new CameraController(this, preview, this);

        findViewById(R.id.about).setOnClickListener(v -> showAbout());
        findViewById(R.id.camera_button).setOnClickListener(v -> openCamera(null));
        findViewById(R.id.back).setOnClickListener(v -> setCameraMode(false));
        findViewById(R.id.calibrate).setOnClickListener(v -> showCalibration(true));
        findViewById(R.id.calibration_done).setOnClickListener(v -> showCalibration(false));
        camWarning.setOnClickListener(v -> showCalibration(true));
        findViewById(R.id.nudge).setOnClickListener(v -> setNudging(!nudging));
        findViewById(R.id.nudge_done).setOnClickListener(v -> setNudging(false));
        findViewById(R.id.nudge_reset).setOnClickListener(v -> {
            yaw = 0;
            pitch = 0;
            fovScale = 1;
            overlay.setOffsets(0, 0, 1);
            saveOffsets();
            updateNudgeText();
        });
        findViewById(R.id.snapshot).setOnClickListener(v -> snapshot());

        sensors = getSystemService(SensorManager.class);
        if (sensors != null) {
            rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            magSensor = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            accelSensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        locationManager = getSystemService(LocationManager.class);

        // Start from the last saved location so everything shows straight away.
        if (prefs.contains("lat")) {
            Location l = new Location("saved");
            l.setLatitude(Double.longBitsToDouble(prefs.getLong("lat", 0)));
            l.setLongitude(Double.longBitsToDouble(prefs.getLong("lon", 0)));
            l.setAltitude(prefs.getFloat("alt", 0));
            l.setAccuracy(prefs.getFloat("acc", 0));
            l.setTime(prefs.getLong("time", 0));
            location = l;
        }
        loadOrbit();
        updateAlertTexts();
        updateSky();
    }

    @Override
    protected void onResume() {
        super.onResume();
        askedLocationThisResume = false;
        if (inCamera) startSensors();
        if (!locationGranted() && !askedLocationThisResume && !prefs.getBoolean("asked_location", false)) {
            askedLocationThisResume = true;
            prefs.edit().putBoolean("asked_location", true).apply();
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
        } else if (locationGranted()) {
            startLocation();
        }
        if (inCamera && granted(Manifest.permission.CAMERA)) camera.start();
        updateMessages();
        maybeDownload(false);
        if (PassAlerts.enabled(this)) rescheduleAlerts();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        if (sensors != null) sensors.unregisterListener(this);
        camera.stop();
        if (locationManager != null) locationManager.removeUpdates(locationListener);
        saveOffsets();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean locationGranted() {
        return granted(Manifest.permission.ACCESS_FINE_LOCATION)
                || granted(Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_LOCATION && locationGranted()) startLocation();
        if (requestCode == REQ_CAMERA) setCameraMode(true);
        if (requestCode == REQ_NOTIFY) {
            boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            if (!ok) Toast.makeText(this, R.string.alert_no_permission, Toast.LENGTH_LONG).show();
            setAlerts(ok);
        }
        updateMessages();
    }

    private void updateMessages() {
        boolean loc = locationGranted();
        String text = null;
        if (!loc) text = getString(R.string.perm_location_denied);
        else if (locationManager != null && !locationManager.isLocationEnabled()) text = getString(R.string.location_off);
        if (text == null) {
            messagePanel.setVisibility(View.GONE);
        } else {
            message.setText(text);
            messagePanel.setVisibility(View.VISIBLE);
            if (!loc && shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                messageButton.setText(R.string.allow);
                messageButton.setOnClickListener(v -> requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION));
            } else if (!loc) {
                messageButton.setText(R.string.open_settings);
                messageButton.setOnClickListener(v -> openAppSettings());
            } else {
                messageButton.setText(R.string.open_settings);
                messageButton.setOnClickListener(v ->
                        startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
            }
        }

        boolean cam = granted(Manifest.permission.CAMERA);
        if (cam || !inCamera) {
            camMessagePanel.setVisibility(View.GONE);
        } else {
            camMessage.setText(R.string.perm_camera_denied);
            camMessagePanel.setVisibility(View.VISIBLE);
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                camMessageButton.setText(R.string.allow);
                camMessageButton.setOnClickListener(v ->
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA));
            } else {
                camMessageButton.setText(R.string.open_settings);
                camMessageButton.setOnClickListener(v -> openAppSettings());
            }
        }
    }

    private void openAppSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }


    // ---------------------------------------------------------------- about

    private void showAbout() {
        TextView tv = new TextView(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad / 2, pad, 0);
        tv.setTextSize(15);
        tv.setTextColor(getColor(R.color.text_primary));
        tv.setLinkTextColor(getColor(R.color.accent));
        tv.setText(Html.fromHtml(getString(R.string.about_html, BuildConfig.VERSION_NAME),
                Html.FROM_HTML_MODE_LEGACY));
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.app_name)
                .setIcon(R.mipmap.ic_launcher)
                .setView(tv)
                .setPositiveButton(R.string.close, null)
                .show();
    }

    // ---------------------------------------------------------------- orbit data

    /** Loads the saved (or built-in) elements and starts over on passes. */
    private void loadOrbit() {
        tle = OrbitData.load(this);
        try {
            sat = tle != null ? new Sgp4(tle) : null;
        } catch (Sgp4.Sgp4Exception e) {
            sat = null;
        }
        passesUntil = 0;
    }

    /** Downloads new elements if the saved ones are more than about a day old (or when asked to). */
    private void maybeDownload(boolean force) {
        if (downloading || !OrbitData.due(this, System.currentTimeMillis(), force)) return;
        downloading = true;
        updateDataTexts();
        Context app = getApplicationContext();
        String[] err = new String[1];
        background(() -> err[0] = OrbitData.download(app, System.currentTimeMillis()), () -> {
            downloading = false;
            if (err[0] == null) {
                loadOrbit();
                if (PassAlerts.enabled(this)) rescheduleAlerts();
                updateSky();
            }
            updateDataTexts();
        });
    }

    private String age(long ms) {
        long min = Math.max(0, ms / 60000);
        if (min < 60) return getString(R.string.age_min, min);
        if (min < 48 * 60) return getString(R.string.age_h, min / 60);
        long days = min / 1440;
        return days == 1 ? getString(R.string.age_day) : getString(R.string.age_days, days);
    }

    private String errorText(String err) {
        if (err == null) return "";
        if (err.startsWith(OrbitData.ERR_HTTP)) {
            try {
                return getString(R.string.err_http, Integer.parseInt(err.substring(OrbitData.ERR_HTTP.length())));
            } catch (NumberFormatException ignored) {
                return err;
            }
        }
        return getString(OrbitData.ERR_BAD.equals(err) ? R.string.err_bad : R.string.err_offline);
    }

    private void updateDataTexts() {
        long t = now();
        if (tle == null) {
            dataStatus.setText(R.string.data_none);
            dataWarning.setText(R.string.data_none);
            dataPanel.setVisibility(View.VISIBLE);
            return;
        }
        StringBuilder sb = new StringBuilder(getString(R.string.data_epoch,
                DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                        .format(Instant.ofEpochMilli(tle.epochMillis).atZone(ZoneId.systemDefault())),
                age(t - tle.epochMillis)));
        sb.append(' ');
        long dl = OrbitData.downloaded(this);
        if (OrbitData.isBuiltIn(this) || dl == 0) sb.append(getString(R.string.data_builtin));
        else sb.append(getString(R.string.data_downloaded, age(t - dl)));
        String err = OrbitData.lastError(this);
        if (downloading) sb.append(' ').append(getString(R.string.data_checking));
        else if (err != null) sb.append(' ').append(getString(R.string.data_failed, errorText(err)));
        dataStatus.setText(sb);

        long ageMs = t - tle.epochMillis;
        if (ageMs > OrbitData.STALE) {
            dataWarning.setText(getString(R.string.data_stale, (int) (ageMs / 86400_000L)));
            dataPanel.setVisibility(View.VISIBLE);
        } else {
            dataPanel.setVisibility(View.GONE);
        }
    }

    private boolean tooOld(long t) {
        return tle == null || t - tle.epochMillis > OrbitData.TOO_OLD;
    }

    // ---------------------------------------------------------------- alerts

    private void setAlerts(boolean on) {
        prefs.edit().putBoolean("alert_on", on).apply();
        if (alertSwitch.isChecked() != on) alertSwitch.setChecked(on);
        if (on) PassAlerts.createChannel(this);
        rescheduleAlerts();
    }

    private void rescheduleAlerts() {
        updateAlertTexts();
        Context app = getApplicationContext();
        background(() -> PassAlerts.reschedule(app, now()), this::updateAlertTexts);
    }

    private void updateAlertTexts() {
        boolean on = PassAlerts.enabled(this);
        int lead = PassAlerts.lead(this);
        alertText.setText(getString(R.string.alert_text, lead));
        alertLeads.setVisibility(on ? View.VISIBLE : View.GONE);
        for (int i = 0; i < leadChips.length; i++) {
            boolean sel = PassAlerts.LEADS[i] == lead;
            leadChips[i].setSelected(sel);
            leadChips[i].setTextColor(sel ? 0xFF000000 : getColor(R.color.text_primary));
        }
        long[] next = PassAlerts.next(this);
        if (!on || location == null) {
            alertStatus.setVisibility(View.GONE);
        } else {
            alertStatus.setVisibility(View.VISIBLE);
            alertStatus.setText(next != null ? getString(R.string.alert_next, dayTime(next[0]), dayTime(next[1]))
                    : getString(R.string.alert_none));
        }
    }

    // ---------------------------------------------------------------- camera mode

    /** Opens the camera view, optionally showing a pass picked from the list. */
    void openCamera(Passes.Pass pass) {
        picked = pass;
        if (!granted(Manifest.permission.CAMERA) && !prefs.getBoolean("asked_camera", false)) {
            prefs.edit().putBoolean("asked_camera", true).apply();
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        setCameraMode(true);
    }

    void setCameraMode(boolean on) {
        if (on == inCamera) return;
        inCamera = on;
        cameraMode.setVisibility(on ? View.VISIBLE : View.GONE);
        infoMode.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) {
            startSensors();
            if (granted(Manifest.permission.CAMERA)) camera.start();
        } else {
            camera.stop();
            if (sensors != null) sensors.unregisterListener(this);
            if (nudging) setNudging(false);
            showCalibration(false);
            picked = null;
        }
        if (Build.VERSION.SDK_INT >= 33) registerBack(on);
        updateMessages();
        updateSky();
    }

    @android.annotation.TargetApi(33)
    private void registerBack(boolean on) {
        OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (on && backCallback == null) {
            OnBackInvokedCallback cb = () -> setCameraMode(false);
            backCallback = cb;
            d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        } else if (!on && backCallback != null) {
            d.unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("GestureBackNavigation") // Android 13+ uses registerBack()
    public void onBackPressed() {
        // Only reached before Android 13 (newer versions use the callback above).
        if (inCamera) setCameraMode(false);
        else super.onBackPressed();
    }

    @Override
    public void onPreviewConfigured(int longPx, int shortPx, float focalMm, float cropMm) {
        cameraLayout.setPreview(longPx, shortPx, focalMm, cropMm);
    }

    @Override
    public void onCameraError(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- location

    private void startLocation() {
        if (locationManager == null) return;
        List<String> all = locationManager.getAllProviders();
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (!all.contains(p)) continue;
            try {
                Location last = locationManager.getLastKnownLocation(p);
                if (last != null && now() - last.getTime() < 6 * 3600_000L) {
                    onLocation(last);
                }
                locationManager.requestLocationUpdates(p, 5000, 0, locationListener, Looper.getMainLooper());
            } catch (SecurityException | IllegalArgumentException ignored) {
                // e.g. approximate-only permission on some versions
            }
        }
    }

    private boolean isBetter(Location l) {
        if (location == null || !locationLive) return true;
        long dt = l.getTime() - location.getTime();
        if (dt > 120_000) return true;
        if (dt < -120_000) return false;
        float da = l.getAccuracy() - location.getAccuracy();
        return da < 0 || (dt > 0 && da < 50);
    }

    private double height() {
        return location != null && location.hasAltitude() ? location.getAltitude() : 0;
    }

    void onLocation(Location l) {
        if (!isBetter(l)) return;
        location = l;
        locationLive = true;
        prefs.edit()
                .putLong("lat", Double.doubleToLongBits(l.getLatitude()))
                .putLong("lon", Double.doubleToLongBits(l.getLongitude()))
                .putFloat("alt", (float) l.getAltitude())
                .putFloat("acc", l.getAccuracy())
                .putLong("time", l.getTime())
                .apply();
        updateSky();
    }

    // ---------------------------------------------------------------- the ISS

    private Sky.Observer observer() {
        return new Sky.Observer(location.getLatitude(), location.getLongitude(), height());
    }

    /** Works out where the station is now (and the passes when due), then refreshes the screen. */
    private void updateSky() {
        long t = now();
        look = null;
        if (location != null) {
            double lat = location.getLatitude(), lon = location.getLongitude(), h = height();
            declination = new GeomagneticField((float) lat, (float) lon, (float) h, t).getDeclination();
            overlay.setDeclination(declination);
            if (sat != null && !tooOld(t)) {
                try {
                    look = Sky.look(sat, observer(), t);
                } catch (Sgp4.Sgp4Exception ignored) {
                    look = null;
                }
            }
            maybeFindPasses(t);
        }
        updateTexts();
        if (inCamera) updateOverlay();
    }

    /** Works out the passes again for new elements, a new place, or every hour. */
    private void maybeFindPasses(long t) {
        if (sat == null || tooOld(t)) {
            passes = Collections.emptyList();
            return;
        }
        double lat = location.getLatitude(), lon = location.getLongitude();
        float[] dist = new float[1];
        if (!Double.isNaN(passesLat)) Location.distanceBetween(lat, lon, passesLat, passesLon, dist);
        boolean moved = Double.isNaN(passesLat) || dist[0] > 5000;
        if (passesPending || (!moved && tle.epochMillis == passesEpoch && t < passesUntil)) return;
        passesPending = true;
        int gen = ++passesGen;
        Sgp4 s = sat;
        Sky.Observer o = observer();
        long epoch = tle.epochMillis;
        boolean placeChanged = moved && !Double.isNaN(passesLat);
        List<List<Passes.Pass>> result = new ArrayList<>();
        background(() -> result.add(Passes.find(s, o, t, t + PASS_WINDOW)), () -> {
            passesPending = false;
            if (gen != passesGen) return;
            passes = result.get(0);
            passesEpoch = epoch;
            passesUntil = t + 3600_000L;
            passesLat = lat;
            passesLon = lon;
            if (placeChanged && PassAlerts.enabled(this)) rescheduleAlerts();
            updateTexts();
            if (inCamera) updateOverlay();
        });
    }

    /** The pass going on now, if any. */
    private Passes.Pass currentPass(long t) {
        for (Passes.Pass p : passes) if (p.upAt(t)) return p;
        return null;
    }

    /** The next pass to rise after t (visible or not). */
    private Passes.Pass nextPass(long t) {
        for (Passes.Pass p : passes) if (p.rise.time > t) return p;
        return null;
    }

    /** Visible passes whose visible part isn't over yet. */
    private List<Passes.Pass> visiblePasses(long t) {
        List<Passes.Pass> list = new ArrayList<>();
        for (Passes.Pass p : passes) {
            if (p.visible() && p.end.time > t) list.add(p);
            if (list.size() >= MAX_ROWS) break;
        }
        return list;
    }

    /** The pass the camera view shows: the one picked, the one going on now, else the next visible (or any) one. */
    private Passes.Pass passToShow(long t) {
        if (picked != null && picked.set.time > t) return picked;
        Passes.Pass p = currentPass(t);
        if (p != null) return p;
        List<Passes.Pass> vis = visiblePasses(t);
        if (!vis.isEmpty()) return vis.get(0);
        return nextPass(t);
    }

    // ---------------------------------------------------------------- formatting

    private DateFormat timeFormat() {
        DateFormat f = android.text.format.DateFormat.getTimeFormat(this);
        f.setTimeZone(TimeZone.getDefault());
        return f;
    }

    private String time(long t) {
        return timeFormat().format(new Date(t));
    }

    /** Time, prefixed with "tomorrow", "yesterday" or a short date if it isn't today. */
    private String dayTime(long t) {
        ZoneId z = ZoneId.systemDefault();
        LocalDate d = Instant.ofEpochMilli(t).atZone(z).toLocalDate();
        LocalDate today = Instant.ofEpochMilli(now()).atZone(z).toLocalDate();
        if (d.equals(today)) return time(t);
        if (d.equals(today.plusDays(1))) return getString(R.string.tomorrow, time(t));
        if (d.equals(today.minusDays(1))) return getString(R.string.yesterday, time(t));
        return DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault()).format(d) + ", " + time(t);
    }

    /** "Today", "Tonight", "Tomorrow" or a short date, for a pass header. */
    private String dayLabel(long t) {
        ZoneId z = ZoneId.systemDefault();
        ZonedDateTime when = Instant.ofEpochMilli(t).atZone(z);
        LocalDate today = Instant.ofEpochMilli(now()).atZone(z).toLocalDate();
        if (when.toLocalDate().equals(today)) return getString(when.getHour() >= 17 ? R.string.tonight : R.string.today);
        if (when.toLocalDate().equals(today.plusDays(1))) return getString(R.string.tomorrow_cap);
        return DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault()).format(when);
    }

    static String compassPoint(double az) {
        return COMPASS[(int) Math.round(Sky.mod360(az) / 22.5) % 16];
    }

    static String magnitude(double m) {
        return String.format(Locale.getDefault(), "%+.1f", m).replace('-', '−');
    }

    private static String number(double v) {
        return NumberFormat.getIntegerInstance().format(Math.round(v));
    }

    private String elText(double alt) {
        int el = (int) Math.round(alt);
        return el >= 0 ? getString(R.string.el_up, el) : getString(R.string.el_down, -el);
    }

    static String formatLatLon(double lat, double lon) {
        return String.format(Locale.getDefault(), "%.4f° %s, %.4f° %s",
                Math.abs(lat), lat >= 0 ? "N" : "S", Math.abs(lon), lon >= 0 ? "E" : "W");
    }

    private static String shortLatLon(double lat, double lon) {
        return String.format(Locale.getDefault(), "%.1f° %s, %.1f° %s",
                Math.abs(lat), lat >= 0 ? "N" : "S", Math.abs(lon), lon >= 0 ? "E" : "W");
    }

    private String brightnessWord(double mag) {
        mag = Math.round(mag * 10) / 10.0; // classify the value shown
        if (mag <= -3) return getString(R.string.very_bright);
        if (mag <= Passes.BRIGHT) return getString(R.string.bright);
        if (mag <= -1) return getString(R.string.easy);
        return getString(R.string.faint);
    }

    private int brightnessColor(double mag) {
        mag = Math.round(mag * 10) / 10.0;
        if (mag <= -3) return getColor(R.color.mag_very_bright);
        if (mag <= Passes.BRIGHT) return getColor(R.color.mag_bright);
        if (mag <= -1) return getColor(R.color.mag_easy);
        return getColor(R.color.mag_faint);
    }

    /** Status of the station now: text and chip colour. */
    private int statusText() {
        if (!look.up()) return R.string.status_below;
        if (!look.sunlit) return R.string.status_shadow;
        if (look.sunElevation >= Passes.MAX_SUN_ELEVATION) return R.string.status_bright;
        if (look.elevation < Passes.MIN_ELEVATION) return R.string.status_low;
        return R.string.status_visible;
    }

    private int statusColor(int text) {
        if (text == R.string.status_visible) return getColor(R.color.status_visible);
        if (text == R.string.status_low) return getColor(R.color.status_low);
        if (text == R.string.status_bright) return getColor(R.color.status_bright);
        if (text == R.string.status_shadow) return getColor(R.color.status_shadow);
        return getColor(R.color.status_below);
    }

    // ---------------------------------------------------------------- main screen

    private void updateTexts() {
        long t = now();
        ZoneId zone = ZoneId.systemDefault();
        dateTime.setText(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.MEDIUM)
                .withLocale(Locale.getDefault())
                .format(Instant.ofEpochMilli(t).atZone(zone)));
        updateDataTexts();

        if (location == null || look == null) {
            status.setVisibility(View.GONE);
            azimuthText.setText("–");
            elevationText.setText("–");
            distanceText.setText("–");
            distanceMiText.setText("");
            groundText.setText("");
            nextLine.setText(location == null ? getString(R.string.waiting_location) : "");
            locationText.setText("");
            timesNote.setText("");
        } else {
            int st = statusText();
            status.setVisibility(View.VISIBLE);
            status.setText(st);
            status.setBackgroundTintList(ColorStateList.valueOf(statusColor(st)));
            status.setTextColor(st == R.string.status_below ? 0xFFCFD8DC : 0xFF000000);
            azimuthText.setText(getString(R.string.az_value, (int) Math.round(look.azimuth) % 360,
                    compassPoint(look.azimuth)));
            elevationText.setText(elText(look.elevation));
            distanceText.setText(getString(R.string.km, number(look.rangeKm)));
            distanceMiText.setText(getString(R.string.mi, number(look.rangeKm / 1.609344)));
            groundText.setText(getString(R.string.ground_line, shortLatLon(look.subLat, look.subLon),
                    number(look.heightKm), number(look.heightKm / 1.609344), number(look.speedKmh))
                    + "\n" + getString(look.sunlit ? R.string.sunlit : R.string.in_shadow));
            nextLine.setText(nextText(t));

            String zoneName = TimeZone.getDefault().getDisplayName(
                    TimeZone.getDefault().inDaylightTime(new Date(t)), TimeZone.SHORT, Locale.getDefault());
            timesNote.setText(getString(R.string.times_in, zoneName));
            String latLon = formatLatLon(location.getLatitude(), location.getLongitude());
            if (locationLive) {
                locationText.setText(getString(R.string.location_line, latLon, Math.round(location.getAccuracy())));
            } else {
                String when = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                        .format(Instant.ofEpochMilli(location.getTime()).atZone(zone));
                locationText.setText(getString(R.string.location_saved, latLon, when));
            }
        }
        updatePassRows(t);
        updateAlertTexts();
        updateCameraTexts();
    }

    /** "Sets 7:48 PM in the E" while it's up, else when it next rises; and the next visible pass. */
    private String nextText(long t) {
        List<String> lines = new ArrayList<>();
        Passes.Pass cur = currentPass(t);
        Passes.Pass next = nextPass(t);
        if (cur != null && look.up()) {
            lines.add(getString(R.string.sets_at, time(cur.set.time), compassPoint(cur.set.azimuth)));
        } else if (next != null) {
            lines.add(getString(R.string.next_rise, dayTime(next.rise.time), compassPoint(next.rise.azimuth),
                    (int) Math.round(next.culmination.elevation)));
        }
        List<Passes.Pass> vis = visiblePasses(t);
        if (!vis.isEmpty() && vis.get(0) != cur && vis.get(0) != next) {
            lines.add(getString(R.string.next_visible, dayTime(vis.get(0).start.time)));
        }
        return String.join("\n", lines);
    }

    private void updatePassRows(long t) {
        List<Passes.Pass> vis = location == null ? Collections.emptyList() : visiblePasses(t);
        StringBuilder key = new StringBuilder(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
                .toLocalDate().toString());
        for (Passes.Pass p : vis) key.append(',').append(p.start.time).append(p.start.time <= t ? "*" : "");
        if (location == null) {
            passesEmpty.setVisibility(View.GONE);
        } else if (tooOld(t)) {
            passesEmpty.setText(R.string.passes_too_old);
            passesEmpty.setVisibility(View.VISIBLE);
        } else if (vis.isEmpty() && !passesPending) {
            passesEmpty.setText(R.string.no_passes);
            passesEmpty.setVisibility(View.VISIBLE);
        } else {
            passesEmpty.setVisibility(View.GONE);
        }
        if (key.toString().equals(passRowsKey)) return;
        passRowsKey = key.toString();
        passList.removeAllViews();
        LayoutInflater inf = LayoutInflater.from(this);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < vis.size(); i++) {
            Passes.Pass p = vis.get(i);
            if (i > 0) {
                View div = new View(this);
                div.setBackgroundResource(R.drawable.divider);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(1, Math.round(d)));
                lp.setMarginStart(Math.round(14 * d));
                lp.setMarginEnd(Math.round(14 * d));
                passList.addView(div, lp);
            }
            View row = inf.inflate(R.layout.row_pass, passList, false);
            int mins = (int) Math.max(1, Math.round((p.end.time - p.start.time) / 60000.0));
            ((TextView) row.findViewById(R.id.when)).setText(p.start.time <= t
                    ? getString(R.string.pass_now, time(p.start.time))
                    : getString(R.string.pass_header, dayLabel(p.start.time), time(p.start.time)));
            TextView mag = row.findViewById(R.id.mag);
            mag.setText(getString(R.string.mag_chip, magnitude(p.brightest), brightnessWord(p.brightest)));
            mag.setBackgroundTintList(ColorStateList.valueOf(brightnessColor(p.brightest)));
            String start = getString(R.string.pass_start, time(p.start.time),
                    (int) Math.round(p.start.elevation), compassPoint(p.start.azimuth));
            if (p.startsFromShadow) start = getString(R.string.from_shadow, start);
            String end = getString(R.string.pass_end, time(p.end.time),
                    (int) Math.round(p.end.elevation), compassPoint(p.end.azimuth));
            if (p.endsInShadow) end = getString(R.string.into_shadow, end);
            end = getString(R.string.pass_duration, end, mins);
            ((TextView) row.findViewById(R.id.start)).setText(start);
            ((TextView) row.findViewById(R.id.top)).setText(getString(R.string.pass_top, time(p.top.time),
                    (int) Math.round(p.top.elevation), compassPoint(p.top.azimuth)));
            ((TextView) row.findViewById(R.id.end)).setText(end);
            row.setOnClickListener(v -> openCamera(p));
            passList.addView(row);
        }
    }

    // ---------------------------------------------------------------- camera overlay

    private void updateOverlay() {
        long t = now();
        if (look == null) {
            overlay.setIss(null, null);
            overlay.setPath(new ArrayList<>(), new ArrayList<>());
            overlay.setStart(0, 0, null);
            shownPathKey = "";
            return;
        }
        overlay.setIss(look, !look.up() ? getString(R.string.below_horizon)
                : !look.sunlit ? getString(R.string.shadow_label) : null);
        Passes.Pass p = passToShow(t);
        shownPass = p;
        String key = p == null ? "" : p.rise.time + "/" + passesEpoch;
        if (!key.equals(shownPathKey)) {
            shownPathKey = key;
            List<OverlayView.PathPoint> pts = new ArrayList<>();
            List<OverlayView.Mark> marks = new ArrayList<>();
            if (p != null) {
                long prevMinute = Long.MIN_VALUE;
                for (Sky.Look l : p.path) {
                    long minute = Math.floorDiv(l.time, 60000L);
                    pts.add(new OverlayView.PathPoint(l.azimuth, l.elevation, l.sunlit,
                            prevMinute != Long.MIN_VALUE && minute != prevMinute));
                    prevMinute = minute;
                }
                Sky.Look a = p.visible() ? p.start : p.rise;
                Sky.Look m = p.visible() ? p.top : p.culmination;
                Sky.Look b = p.visible() ? p.end : p.set;
                marks.add(new OverlayView.Mark(m.azimuth, m.elevation,
                        time(m.time) + " · " + Math.round(m.elevation) + "°"));
                if (a.time != m.time) marks.add(new OverlayView.Mark(a.azimuth, a.elevation, time(a.time)));
                if (b.time != m.time) marks.add(new OverlayView.Mark(b.azimuth, b.elevation, time(b.time)));
            }
            overlay.setPath(pts, marks);
        }
        if (p != null && !p.upAt(t)) {
            Sky.Look a = p.visible() ? p.start : p.rise;
            overlay.setStart(a.azimuth, a.elevation, getString(R.string.pass_starts_label, time(a.time)));
        } else {
            overlay.setStart(0, 0, null);
        }
    }

    /** Top panel of the camera view: where the station is and which way to turn. */
    private void updateCameraTexts() {
        if (location == null) {
            camTarget.setText(R.string.waiting_location);
            camTargetDetail.setText("");
            legend.setText("");
            return;
        }
        if (look == null) {
            camTarget.setText(tooOld(now()) ? R.string.passes_too_old : R.string.data_none);
            camTargetDetail.setText("");
            legend.setText("");
            return;
        }
        long t = now();
        String where;
        if (!look.up()) where = getString(R.string.cam_below);
        else where = getString(look.sunlit ? R.string.cam_up_lit : R.string.cam_up_shadow,
                (int) Math.round(look.elevation));
        camTarget.setText(getString(R.string.cam_target, where));
        int st = statusText();
        camTarget.setTextColor(st == R.string.status_visible ? getColor(R.color.status_visible)
                : st == R.string.status_below ? getColor(R.color.text_primary) : getColor(R.color.accent));
        String tail;
        Passes.Pass p = shownPass != null ? shownPass : passToShow(t);
        if (!look.up() && p != null && !p.upAt(t)) {
            tail = getString(R.string.cam_next, dayTime((p.visible() ? p.start : p.rise).time));
        } else {
            tail = guidance(look.azimuth, look.elevation);
        }
        String detail = getString(R.string.cam_target_detail, (int) Math.round(look.azimuth) % 360,
                compassPoint(look.azimuth), elText(look.elevation), number(look.rangeKm), tail);
        if (tail.isEmpty()) detail = detail.substring(0, detail.length() - 3);
        camTargetDetail.setText(detail);
        legend.setText(p == null ? getString(R.string.legend_none)
                : getString(R.string.legend, dayTime((p.visible() ? p.start : p.rise).time)));
    }

    /** "turn 40° right, look 30° higher" from where the camera points now. */
    private String guidance(double az, double alt) {
        if (!overlay.hasOrientation()) return "";
        overlay.updateProjector(overlay.getWidth(), overlay.getHeight());
        Projector pr = overlay.projector();
        double d = Sky.wrap180(az - pr.viewAzimuth());
        double de = alt - pr.viewElevation();
        int ad = (int) Math.round(Math.abs(d)), ae = (int) Math.round(Math.abs(de));
        if (ad <= 8 && ae <= 8) return getString(R.string.in_view);
        String turn;
        if (ad <= 8) turn = getString(R.string.straight_ahead);
        else if (ad >= 165) turn = getString(R.string.turn_around, ad);
        else turn = getString(d > 0 ? R.string.turn_right : R.string.turn_left, ad);
        if (ae <= 8) return getString(R.string.look_level, turn);
        return getString(de > 0 ? R.string.look_up : R.string.look_down, turn, ae);
    }

    // ---------------------------------------------------------------- sensors

    private void startSensors() {
        if (sensors == null) return;
        if (rotationSensor != null) {
            sensors.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME);
        } else if (accelSensor != null && magSensor != null) {
            sensors.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME);
        }
        if (magSensor != null) {
            sensors.registerListener(this, magSensor,
                    rotationSensor != null ? SensorManager.SENSOR_DELAY_UI : SensorManager.SENSOR_DELAY_GAME);
        }
        if (rotationSensor == null && (accelSensor == null || magSensor == null)) {
            camWarning.setText(R.string.no_orientation_sensor);
            camWarning.setVisibility(View.VISIBLE);
            camWarning.setOnClickListener(null);
        }
        handler.postDelayed(this::maybePromptCalibration, 2500);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_ROTATION_VECTOR) {
            float[] q = new float[4];
            SensorManager.getQuaternionFromVector(q, e.values); // w, x, y, z
            smooth(q);
            if (e.values.length > 4 && e.values[4] >= 0) headingAccuracyDeg = (float) Math.toDegrees(e.values[4]);
            SensorManager.getRotationMatrixFromVector(rot, new float[]{quat[1], quat[2], quat[3], quat[0]});
            applyRotation();
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            fieldStrength = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1]
                    + e.values[2] * e.values[2]);
            lowPass(e.values, geomag, haveGeomag);
            haveGeomag = true;
            if (e.accuracy != magAccuracy) onAccuracyChanged(e.sensor, e.accuracy);
            if (rotationSensor == null) fallbackRotation();
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            lowPass(e.values, gravity, haveGravity);
            haveGravity = true;
            fallbackRotation();
        }
    }

    private static void lowPass(float[] in, float[] out, boolean have) {
        for (int i = 0; i < 3; i++) out[i] = have ? out[i] + 0.15f * (in[i] - out[i]) : in[i];
    }

    private void fallbackRotation() {
        if (haveGravity && haveGeomag && SensorManager.getRotationMatrix(rot, null, gravity, geomag)) {
            applyRotation();
        }
    }

    private void smooth(float[] q) {
        if (!haveQuat) {
            System.arraycopy(q, 0, quat, 0, 4);
            haveQuat = true;
            return;
        }
        float dot = 0;
        for (int i = 0; i < 4; i++) dot += q[i] * quat[i];
        float sign = dot < 0 ? -1 : 1;
        float n = 0;
        for (int i = 0; i < 4; i++) {
            quat[i] += 0.3f * (sign * q[i] - quat[i]);
            n += quat[i] * quat[i];
        }
        n = (float) Math.sqrt(n);
        for (int i = 0; i < 4; i++) quat[i] /= n;
    }

    private void applyRotation() {
        int r = Surface.ROTATION_0;
        try {
            @SuppressWarnings("deprecation")
            android.view.Display d = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? getDisplay() : getWindowManager().getDefaultDisplay();
            if (d != null) r = d.getRotation();
        } catch (UnsupportedOperationException ignored) {
            // no display (off-device tests); the activity is portrait-only anyway
        }
        float[] m = rot;
        if (r != Surface.ROTATION_0) {
            int x, y;
            switch (r) {
                case Surface.ROTATION_90: x = SensorManager.AXIS_Y; y = SensorManager.AXIS_MINUS_X; break;
                case Surface.ROTATION_180: x = SensorManager.AXIS_MINUS_X; y = SensorManager.AXIS_MINUS_Y; break;
                default: x = SensorManager.AXIS_MINUS_Y; y = SensorManager.AXIS_X; break;
            }
            SensorManager.remapCoordinateSystem(rot, x, y, remapped);
            m = remapped;
        }
        haveRotation = true;
        overlay.setRotation(m);
        long now = System.currentTimeMillis();
        if (now - lastHeadingText > 250) {
            lastHeadingText = now;
            updateHeadingText();
        }
    }

    /**
     * True heading of the phone from its rotation matrix (device -> magnetic
     * world): the direction its top edge points when it's held flat, or its
     * back (the camera) points when it's held upright.
     */
    static double headingOf(float[] m, double declinationDeg) {
        double ye = m[1], yn = m[4];          // device +Y (top edge)
        double ze = -m[2], zn = -m[5];        // device -Z (out of the back)
        double hy = Math.hypot(ye, yn), hz = Math.hypot(ze, zn);
        double e = hy >= hz ? ye : ze, n = hy >= hz ? yn : zn;
        if (Math.max(hy, hz) < 1e-3) return Double.NaN;
        return Sky.mod360(Math.toDegrees(Math.atan2(e, n)) + declinationDeg);
    }

    private void updateHeadingText() {
        String acc = accuracyText();
        if (!overlay.hasOrientation()) {
            viewHeading.setText("");
            return;
        }
        Projector p = overlay.projector();
        overlay.updateProjector(overlay.getWidth(), overlay.getHeight());
        double az = p.viewAzimuth();
        viewHeading.setText(getString(R.string.camera_heading, (int) Math.round(az) % 360,
                compassPoint(az), Math.round(p.viewElevation()), acc));
        updateCameraTexts();
    }

    private String accuracyText() {
        String s;
        switch (magAccuracy) {
            case SensorManager.SENSOR_STATUS_ACCURACY_HIGH: s = getString(R.string.accuracy_high); break;
            case SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM: s = getString(R.string.accuracy_medium); break;
            case SensorManager.SENSOR_STATUS_ACCURACY_LOW: s = getString(R.string.accuracy_low); break;
            case SensorManager.SENSOR_STATUS_UNRELIABLE: s = getString(R.string.accuracy_unreliable); break;
            default: s = getString(R.string.accuracy_checking);
        }
        if (headingAccuracyDeg > 0 && headingAccuracyDeg < 180) {
            s += String.format(Locale.getDefault(), " (±%.0f°)", headingAccuracyDeg);
        }
        return s;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        if (sensor.getType() != Sensor.TYPE_MAGNETIC_FIELD) return;
        magAccuracy = accuracy;
        updateWarning();
        calibrationStatus.setText(getString(R.string.calibrate_status, accuracyText()));
    }

    private boolean compassPoor() {
        return magAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
                || magAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW;
    }

    private void updateWarning() {
        if (rotationSensor == null && (accelSensor == null || magSensor == null)) return;
        String w = null;
        if (compassPoor()) w = getString(R.string.compass_warning, accuracyText());
        else if (fieldStrength > 70 || (fieldStrength > 0 && fieldStrength < 20)) {
            w = getString(R.string.interference_warning, Math.round(fieldStrength));
        }
        camWarning.setVisibility(w == null ? View.GONE : View.VISIBLE);
        if (w != null) camWarning.setText(w);
    }

    private void maybePromptCalibration() {
        if (inCamera && !calibrationPromptShown && compassPoor() && !isFinishing()) {
            calibrationPromptShown = true;
            showCalibration(true);
        }
    }

    private void showCalibration(boolean show) {
        if (show) {
            calibrationPromptShown = true;
            calibrationStatus.setText(getString(R.string.calibrate_status, accuracyText()));
        }
        calibrationCard.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) findViewById(R.id.figure8).invalidate();
    }

    // ---------------------------------------------------------------- nudge

    private void setNudging(boolean on) {
        nudging = on;
        nudgePanel.setVisibility(on ? View.VISIBLE : View.GONE);
        overlay.setNudgeMode(on, (y, p, s) -> {
            yaw = y;
            pitch = p;
            fovScale = s;
            updateNudgeText();
        });
        if (!on) saveOffsets();
        updateNudgeText();
    }

    private void updateNudgeText() {
        String h = getString(yaw >= 0 ? R.string.right : R.string.left, Math.abs(yaw));
        String v = getString(pitch >= 0 ? R.string.up : R.string.down, Math.abs(pitch));
        nudgeValues.setText(getString(R.string.nudge_values, h, v, Math.round(fovScale * 100)));
    }

    private void saveOffsets() {
        prefs.edit().putFloat("yaw", (float) yaw).putFloat("pitch", (float) pitch)
                .putFloat("fov_scale", (float) fovScale).apply();
    }

    // ---------------------------------------------------------------- snapshot

    private void snapshot() {
        int sw = overlay.getWidth(), sh = overlay.getHeight();
        if (sw <= 0 || sh <= 0) return;
        Bitmap cam = camera.isStreaming() ? preview.getBitmap() : null;
        // The picture is the camera frame (or the whole view without a camera), with an info band below.
        android.graphics.Rect r = cam != null
                ? new android.graphics.Rect(Math.max(0, preview.getLeft()), Math.max(0, preview.getTop()),
                        Math.min(sw, preview.getRight()), Math.min(sh, preview.getBottom()))
                : new android.graphics.Rect(0, 0, sw, sh);
        if (r.width() <= 0 || r.height() <= 0) r.set(0, 0, sw, sh);
        List<CharSequence> lines = stampLines();
        float stampH = stampHeight(lines.size());
        Bitmap out = Bitmap.createBitmap(r.width(), r.height() + Math.round(stampH), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.save();
        c.clipRect(0, 0, r.width(), r.height());
        c.translate(-r.left, -r.top);
        if (cam != null) {
            c.drawBitmap(cam, preview.getLeft(), preview.getTop(), null);
            cam.recycle();
        } else {
            c.drawColor(0xFF0A1220);
        }
        overlay.drawOverlay(c, sw, sh);
        c.restore();
        drawStamp(c, r.width(), r.height(), lines);

        flash.animate().cancel();
        flash.setAlpha(0.8f);
        flash.animate().alpha(0).setDuration(350).start();

        String name = "ISSFinder_" + DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
                .format(java.time.LocalDateTime.now()) + ".jpg";
        lastSnapshot = out;
        io.execute(() -> {
            String err = save(out, name);
            runOnUiThread(() -> Toast.makeText(this,
                    err == null ? getString(R.string.saved) : getString(R.string.save_failed, err),
                    Toast.LENGTH_LONG).show());
        });
    }

    /** Last snapshot bitmap (kept for tests). */
    Bitmap lastSnapshot;

    private String save(Bitmap bmp, String name) {
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ISSFinder");
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return "MediaStore insert failed";
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null || !bmp.compress(Bitmap.CompressFormat.JPEG, 92, os)) return "write failed";
            }
            v.clear();
            v.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            return null;
        } catch (Exception e) {
            if (uri != null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Exception ignored) {
                }
            }
            return String.valueOf(e.getMessage());
        }
    }

    private List<CharSequence> stampLines() {
        List<CharSequence> lines = new ArrayList<>();
        String when = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .format(Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault())) + " "
                + ZoneId.systemDefault().getDisplayName(TextStyle.SHORT, Locale.getDefault());
        lines.add(getString(R.string.stamp_title, when));
        lines.add(camTarget.getText());
        lines.add(camTargetDetail.getText());
        lines.add(legend.getText());
        lines.add(viewHeading.getText());
        lines.add(locationText.getText());
        if (Math.abs(yaw) > 0.05 || Math.abs(pitch) > 0.05 || Math.abs(fovScale - 1) > 0.005) {
            updateNudgeText();
            lines.add(nudgeValues.getText());
        }
        return lines;
    }

    private float stampHeight(int lineCount) {
        float u = getResources().getDisplayMetrics().density;
        return 10 * u * 2 + 16 * u * lineCount;
    }

    /** Info band under a snapshot. */
    private void drawStamp(Canvas c, int w, int top, List<CharSequence> lines) {
        float u = getResources().getDisplayMetrics().density;
        float lh = 16 * u, pad = 10 * u;
        Paint bg = new Paint();
        bg.setColor(0xFF101418);
        c.drawRect(0, top, w, top + stampHeight(lines.size()), bg);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(12 * u);
        float y = top + pad + 12 * u;
        for (int i = 0; i < lines.size(); i++) {
            p.setColor(i == 0 ? Color.WHITE : i == 1 ? getColor(R.color.accent) : 0xFFCFD8DC);
            p.setTypeface(i <= 1 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            c.drawText(lines.get(i).toString(), pad, y, p);
            y += lh;
        }
    }

    // ---------------------------------------------------------------- test hooks

    /** For off-device rendering tests. */
    void setOrientationForTest(float[] rotation) {
        if (sensors != null) sensors.unregisterListener(this);
        System.arraycopy(rotation, 0, rot, 0, 9);
        applyRotation();
        updateHeadingText();
    }

    void setAccuracyForTest(int accuracy) {
        magAccuracy = accuracy;
        updateWarning();
    }

    boolean hasRotationForTest() {
        return haveRotation;
    }

    Sky.Look lookForTest() {
        return look;
    }

    List<Passes.Pass> passesForTest() {
        return passes;
    }

    void refreshForTest() {
        updateSky();
    }
}
