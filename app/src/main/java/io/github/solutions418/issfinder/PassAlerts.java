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

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

/**
 * The optional alert before a bright visible pass: an alarm set for a few
 * minutes before the next one, worked out from the saved orbit data (nothing
 * is downloaded). When it goes off it posts a notification and sets the next.
 */
final class PassAlerts {

    private PassAlerts() {
    }

    static final String CHANNEL = "pass_alerts";
    static final String ACTION_ALERT = "io.github.solutions418.issfinder.ALERT";
    static final String EXTRA_PASS = "pass";
    static final int[] LEADS = {5, 10, 15, 30};
    private static final long WINDOW = 10 * 86400_000L;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean("alert_on", false);
    }

    static int lead(Context c) {
        return prefs(c).getInt("alert_lead", 10);
    }

    /** The saved observer, or null if there's no location yet. */
    static Sky.Observer observer(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains("lat")) return null;
        return new Sky.Observer(Double.longBitsToDouble(p.getLong("lat", 0)),
                Double.longBitsToDouble(p.getLong("lon", 0)), p.getFloat("alt", 0));
    }

    /** Time of the next alert and of the pass it's for, or null if none is set. */
    static long[] next(Context c) {
        SharedPreferences p = prefs(c);
        long at = p.getLong("alert_at", 0);
        return at > 0 ? new long[]{at, p.getLong("alert_pass", 0)} : null;
    }

    /** The first bright pass that starts later than lead minutes from now, or null. */
    static Passes.Pass nextBright(List<Passes.Pass> passes, long now, int lead) {
        for (Passes.Pass p : passes) {
            if (p.bright() && p.start.time - lead * 60_000L > now + 1000) return p;
        }
        return null;
    }

    /**
     * Sets (or clears) the alarm for the next bright pass. Works out passes,
     * so call it off the main thread.
     */
    static void reschedule(Context c, long now) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = alarmIntent(c, 0);
        if (am != null) am.cancel(pi);
        SharedPreferences.Editor e = prefs(c).edit().remove("alert_at").remove("alert_pass");
        Tle tle = OrbitData.load(c);
        Sky.Observer o = observer(c);
        if (!enabled(c) || tle == null || o == null || am == null || now - tle.epochMillis > OrbitData.TOO_OLD) {
            e.apply();
            return;
        }
        int lead = lead(c);
        Passes.Pass p = nextBright(Passes.find(new Sgp4(tle), o, now, now + WINDOW), now, lead);
        long at;
        long passTime = 0;
        if (p != null) {
            at = p.start.time - lead * 60_000L;
            passTime = p.start.time;
            e.putLong("alert_at", at).putLong("alert_pass", passTime);
        } else {
            at = now + WINDOW / 2; // nothing bright soon: look again later
        }
        e.apply();
        pi = alarmIntent(c, passTime);
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } else {
            am.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000, pi);
        }
    }

    private static PendingIntent alarmIntent(Context c, long passTime) {
        Intent i = new Intent(c, AlertReceiver.class).setAction(ACTION_ALERT).putExtra(EXTRA_PASS, passTime);
        return PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void createChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, c.getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription(c.getString(R.string.channel_text));
        nm.createNotificationChannel(ch);
    }

    /** Posts the alert for a pass. */
    static void notify(Context c, Passes.Pass p, long now) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        createChannel(c);
        DateFormat f = android.text.format.DateFormat.getTimeFormat(c);
        f.setTimeZone(TimeZone.getDefault());
        int mins = (int) Math.max(1, Math.round((p.start.time - now) / 60000.0));
        String text = c.getString(R.string.notif_text, f.format(new Date(p.start.time)),
                MainActivity.compassPoint(p.start.azimuth), (int) Math.round(p.top.elevation),
                MainActivity.compassPoint(p.top.azimuth), MainActivity.magnitude(p.brightest));
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(c.getString(R.string.notif_title, mins))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_EVENT)
                .setTimeoutAfter(Math.max(60_000, p.end.time - now))
                .build();
        try {
            nm.notify((int) (p.start.time / 1000 % Integer.MAX_VALUE), n);
        } catch (SecurityException ignored) {
            // notifications not allowed
        }
    }

    /** The alarm: posts the alert if the pass is still on, then sets the next one. */
    public static final class AlertReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!ACTION_ALERT.equals(intent.getAction())) return;
            Context c = context.getApplicationContext();
            long passTime = intent.getLongExtra(EXTRA_PASS, 0);
            PendingResult r = goAsync();
            new Thread(() -> {
                try {
                    long now = System.currentTimeMillis();
                    Tle tle = OrbitData.load(c);
                    Sky.Observer o = observer(c);
                    if (passTime > 0 && enabled(c) && tle != null && o != null) {
                        // check again with the latest data: the pass may have moved a little
                        for (Passes.Pass p : Passes.find(new Sgp4(tle), o, now, now + 3600_000L)) {
                            if (p.bright() && Math.abs(p.start.time - passTime) < 5 * 60_000L && p.end.time > now) {
                                PassAlerts.notify(c, p, now);
                                break;
                            }
                        }
                    }
                    reschedule(c, now);
                } finally {
                    r.finish();
                }
            }, "pass-alert").start();
        }
    }

    /** Alarms don't survive a restart or an update: set the next one again. */
    public static final class BootReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
            Context c = context.getApplicationContext();
            if (!enabled(c)) return;
            PendingResult r = goAsync();
            new Thread(() -> {
                try {
                    reschedule(c, System.currentTimeMillis());
                } finally {
                    r.finish();
                }
            }, "pass-alert-boot").start();
        }
    }
}
