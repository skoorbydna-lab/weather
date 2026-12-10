package uk.skoorbydna.rideweather.watch;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Radar nowcast for the next hour: fetches the latest Rain Viewer radar around you,
 * works out how the rain is moving, and projects it over your location.
 * Results are cached for a few minutes and shared by the alerts, widget and the app page.
 */
public class Nowcast {
    static final int Z = 7;            // Rain Viewer's highest free zoom (~0.75 km per pixel in the UK)
    static final int HALF = 112;       // window of 224 × 224 px (~165 km) round you
    static final int MAX_SHIFT = 30;   // fastest movement searched between frames, px

    /** Cached nowcast if it's younger than maxAge and for roughly this place; otherwise fetch a new one. Null if radar isn't available. */
    static JSONObject get(Context c, double lat, double lon, long maxAgeMs) {
        SharedPreferences p = WData.prefs(c);
        try {
            String s = p.getString("radar", null);
            if (s != null) {
                JSONObject o = new JSONObject(s);
                boolean near = Math.abs(o.optDouble("lat") - lat) < 0.03 && Math.abs(o.optDouble("lon") - lon) < 0.05;
                if (near && System.currentTimeMillis() - o.optLong("made") < maxAgeMs) return o.optBoolean("ok") ? o : null;
            }
        } catch (Exception ignored) { }
        try {
            JSONObject o = compute(lat, lon);
            p.edit().putString("radar", o.toString()).apply();
            return o.optBoolean("ok") ? o : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Cached only (no network). */
    static JSONObject cached(Context c, long maxAgeMs) {
        try {
            String s = WData.prefs(c).getString("radar", null);
            if (s == null) return null;
            JSONObject o = new JSONObject(s);
            if (!o.optBoolean("ok") || System.currentTimeMillis() - o.optLong("made") > maxAgeMs) return null;
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    static JSONObject compute(double lat, double lon) throws Exception {
        long now = System.currentTimeMillis();
        JSONObject out = new JSONObject();
        out.put("lat", lat).put("lon", lon).put("made", now).put("ok", false);

        JSONObject maps = new JSONObject(WData.get("https://api.rainviewer.com/public/weather-maps.json"));
        String host = maps.getString("host");
        JSONArray past = maps.getJSONObject("radar").getJSONArray("past");
        if (past.length() < 3) return out;

        double gx = RadarCore.tileX(lon, Z), gy = RadarCore.tileY(lat, Z);
        int x0 = (int) Math.floor(gx) - HALF, y0 = (int) Math.floor(gy) - HALF, w = 2 * HALF;

        // read the last 4 frames round you (newest last)
        int n = Math.min(4, past.length());
        int[][] px = new int[n][];
        float[][] g = new float[n][];
        long[] t = new long[n];
        int[] cnt = new int[n];
        for (int i = 0; i < n; i++) {
            JSONObject f = past.getJSONObject(past.length() - n + i);
            t[i] = f.getLong("time") * 1000;
            px[i] = window(host, f.getString("path"), x0, y0, w);
            g[i] = RadarCore.rates(px[i]);
            cnt[i] = RadarCore.rainCount(g[i]);
        }
        // UK radar on Rain Viewer can drop out or repeat. Use the newest frame that isn't a repeat
        // and hasn't suddenly lost most of its rain compared with the frames before it.
        int best = -1;
        String quality = "good";
        for (int i = n - 1; i >= 1; i--) {
            if (RadarCore.same(px[i], px[i - 1])) { quality = "repeated"; continue; }
            int before = 0;
            for (int k = 0; k < i; k++) before = Math.max(before, cnt[k]);
            if (before > 1500 && cnt[i] < before * 0.5) { quality = "dropout"; continue; }
            best = i;
            break;
        }
        if (best < 1 || now - t[best] > 30 * 60_000L) {        // nothing recent we can trust
            out.put("quality", "unreliable");
            return out;
        }
        // earlier frame for motion: ~20 min before, not a repeat of the chosen one
        int prev = best - 1;
        for (int k = best - 1; k >= 0; k--) {
            if (RadarCore.same(px[k], px[best])) continue;
            prev = k;
            if (t[best] - t[k] >= 15 * 60_000L) break;
        }
        long t1 = t[best], t0 = t[prev];
        float[] g1 = g[best], g0 = g[prev];

        RadarCore.Motion m = RadarCore.motion(g0, g1, w, w, MAX_SHIFT);
        double mins = Math.max(5, (t1 - t0) / 60000.0);
        double vx = m.found ? m.dx / mins : 0, vy = m.found ? m.dy / mins : 0;
        double age = Math.max(0, (now - t1) / 60000.0);
        double[] r = RadarCore.project(g1, w, w, gx - x0, gy - y0, vx, vy, age);

        JSONArray ra = new JSONArray();
        for (double v : r) ra.put(Double.isNaN(v) ? -1 : Math.round(v * 100) / 100.0);
        double kmpp = RadarCore.kmPerPixel(lat, Z);
        out.put("ok", true)
                .put("quality", quality)
                .put("frame", t1)
                .put("rates", ra)                       // mm/h for each 5 min of the next hour, from "made"
                .put("moving", m.found)
                .put("speedKmh", Math.round(Math.hypot(vx, vy) * kmpp * 60))
                .put("toward", Math.round((Math.toDegrees(Math.atan2(vx, -vy)) + 360) % 360))
                .put("rainNear", m.rainPixels);
        return out;
    }

    /** Stitch the w×w pixel window starting at global pixel (x0, y0) from the radar tiles. */
    static int[] window(String host, String path, int x0, int y0, int w) throws Exception {
        int[] out = new int[w * w];
        int tx0 = Math.floorDiv(x0, 256), tx1 = Math.floorDiv(x0 + w - 1, 256);
        int ty0 = Math.floorDiv(y0, 256), ty1 = Math.floorDiv(y0 + w - 1, 256);
        int[] px = new int[256 * 256];
        for (int ty = ty0; ty <= ty1; ty++) {
            for (int tx = tx0; tx <= tx1; tx++) {
                Bitmap bm;
                try {
                    byte[] png = bytes(host + path + "/256/" + Z + "/" + tx + "/" + ty + "/2/0_0.png");
                    bm = BitmapFactory.decodeByteArray(png, 0, png.length);
                } catch (Exception e) {
                    continue;                                  // no radar there: leave as dry
                }
                if (bm == null) continue;
                bm.getPixels(px, 0, 256, 0, 0, Math.min(256, bm.getWidth()), Math.min(256, bm.getHeight()));
                for (int y = 0; y < 256; y++) {
                    int gy = ty * 256 + y - y0;
                    if (gy < 0 || gy >= w) continue;
                    for (int x = 0; x < 256; x++) {
                        int gx = tx * 256 + x - x0;
                        if (gx < 0 || gx >= w) continue;
                        out[gy * w + gx] = px[y * 256 + x];
                    }
                }
                bm.recycle();
            }
        }
        return out;
    }

    static byte[] bytes(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(8000);
        con.setReadTimeout(8000);
        con.setRequestProperty("User-Agent", "RideWeather/1.0 (personal app)");
        try {
            if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
            InputStream in = con.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        } finally {
            con.disconnect();
        }
    }

    // ---------- using it ----------
    /** Radar rate (mm/h) at a moment, or NaN if outside the hour or unknown. */
    static double rateAt(JSONObject nc, long t) {
        if (nc == null) return Double.NaN;
        long made = nc.optLong("made");
        int j = (int) Math.floor((t - made) / 300_000.0);
        JSONArray a = nc.optJSONArray("rates");
        if (a == null || j < 0 || j >= a.length()) return Double.NaN;
        double v = a.optDouble(j, -1);
        return v < 0 ? Double.NaN : v;
    }

    /** Blend a 15-minute model value (mm) with radar for the slot starting at {@code start}. */
    static double blend15(JSONObject nc, long start, double modelMm) {
        if (nc == null) return modelMm;
        long now = System.currentTimeMillis();
        double mm = 0;
        for (int i = 0; i < 3; i++) {
            double r = rateAt(nc, start + i * 300_000L + 150_000L);
            if (Double.isNaN(r)) return modelMm;
            mm += r * 5 / 60.0;
        }
        double w = RadarCore.radarWeight((start + 450_000L - now) / 60000.0);
        if (Double.isNaN(modelMm)) return w > 0 ? mm : modelMm;
        if (mm < modelMm) w *= 0.35;          // radar can add rain, but only gently take the models' rain away
        return w * mm + (1 - w) * modelMm;
    }
}
