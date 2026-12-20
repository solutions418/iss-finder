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

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * The saved ISS orbit data (a TLE), and its download from CelesTrak. The
 * download only happens when the app is opened and the saved copy is more
 * than about a day old; never in the background. Until the first download
 * the copy that came with the app is used.
 */
final class OrbitData {

    private OrbitData() {
    }

    static final String URL = "https://celestrak.org/NORAD/elements/gp.php?CATNR=25544&FORMAT=tle";
    /** Download again when the saved copy was fetched longer ago than this. */
    static final long REFRESH_AFTER = 23 * 3600_000L;
    /** After a failed attempt, wait this long before trying again on the next open. */
    static final long RETRY_AFTER = 15 * 60_000L;
    /** Older elements than this get a "needs a refresh" warning... */
    static final long STALE = 7 * 86400_000L;
    /** ...and older than this aren't used for pass predictions at all. */
    static final long TOO_OLD = 30 * 86400_000L;

    static final String ERR_OFFLINE = "offline", ERR_BAD = "bad", ERR_HTTP = "http:";

    /** Off-device tests switch downloads off. */
    static boolean downloadsEnabled = true;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("orbit", Context.MODE_PRIVATE);
    }

    /** The saved elements, or the built-in copy if none were downloaded yet. */
    static Tle load(Context c) {
        Tle t = Tle.parse(prefs(c).getString("tle", null));
        return t != null ? t : builtIn(c);
    }

    static Tle builtIn(Context c) {
        try (InputStream in = c.getResources().openRawResource(R.raw.iss_tle)) {
            return Tle.parse(new String(readAll(in, 4096), StandardCharsets.US_ASCII));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static boolean isBuiltIn(Context c) {
        return Tle.parse(prefs(c).getString("tle", null)) == null;
    }

    /** When the elements were last downloaded (0 = never). */
    static long downloaded(Context c) {
        return prefs(c).getLong("downloaded", 0);
    }

    /** The last attempt's error code, or null if it worked. */
    static String lastError(Context c) {
        return prefs(c).getString("error", null);
    }

    /** True if it's time to look for new elements (and not too soon after a failed try, unless forced). */
    static boolean due(Context c, long now, boolean force) {
        if (!downloadsEnabled) return false;
        SharedPreferences p = prefs(c);
        if (now - p.getLong("downloaded", 0) < REFRESH_AFTER && p.getLong("downloaded", 0) <= now) return false;
        return force || now - p.getLong("attempt", 0) >= RETRY_AFTER || p.getLong("attempt", 0) > now;
    }

    /**
     * Downloads the latest elements (blocking: call off the main thread) and
     * saves them. Returns null if it worked, or an error code.
     */
    static String download(Context c, long now) {
        prefs(c).edit().putLong("attempt", now).apply();
        String err;
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(URL).openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(15000);
            con.setRequestProperty("User-Agent", "ISSFinder/" + BuildConfig.VERSION_NAME
                    + " (Android; https://github.com/solutions418/iss-finder)");
            int code = con.getResponseCode();
            if (code != 200) {
                err = ERR_HTTP + code;
            } else {
                String body;
                try (InputStream in = con.getInputStream()) {
                    body = new String(readAll(in, 64 * 1024), StandardCharsets.US_ASCII);
                }
                Tle t = Tle.parse(body);
                if (t == null || t.catalog != Tle.ISS) {
                    err = ERR_BAD;
                } else {
                    save(c, t, now);
                    return null;
                }
            }
        } catch (IOException | RuntimeException e) {
            err = ERR_OFFLINE;
        } finally {
            if (con != null) con.disconnect();
        }
        prefs(c).edit().putString("error", err).apply();
        return err;
    }

    /** Saves downloaded elements (keeping the saved ones if they're somehow newer). */
    static void save(Context c, Tle t, long now) {
        Tle old = Tle.parse(prefs(c).getString("tle", null));
        SharedPreferences.Editor e = prefs(c).edit().putLong("downloaded", now).remove("error");
        if (old == null || t.epochMillis >= old.epochMillis) e.putString("tle", t.text());
        e.apply();
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < max) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
