package uk.skoorbydna.rideweather.watch;

import java.util.HashMap;
import java.util.Map;

/**
 * Radar nowcast maths, with no Android parts so it can be tested on its own.
 * Turns Rain Viewer radar colours into rain rates, finds how the rain is moving
 * between two frames, and projects it forward over your location.
 */
public class RadarCore {
    // Rain Viewer "Universal Blue" (scheme 2) colour tables, RRGGBBAA, from dBZ -10 upwards:
    // SET_A for rain, SET_B for snow (from rainviewer_api_colors_table.csv).
    static final String[] SET_A = {   // Universal Blue, rain, dBZ -10 … 65 (checked against real tiles)
            "63615914", "66635a19", "69665c1e", "6c685d24", "6f6b5f29", "726e612e", "75706234", "78736439", "7c75653e", "7f786744",
            "827b6949", "857d6a4e", "88806c54", "8b826d59", "8e856f5e", "92887164", "9e93756e", "aa9e7978", "b6a97e82", "c2b4828c",
            "cec08796", "d2c48ba0", "d6c88faa", "dacc93b4", "ded097be", "88ddeeff", "6cd1ebff", "51c5e8ff", "36bae5ff", "1baee2ff",
            "00a3e0ff", "009ad5ff", "0091caff", "0088bfff", "007fb4ff", "0077aaff", "0070a3ff", "00699cff", "006295ff", "005b8eff",
            "005588ff", "005180ff", "004e78ff", "004a70ff", "004768ff", "ffee00ff", "ffe000ff", "ffd200ff", "ffc500ff", "ffb700ff",
            "ffaa00ff", "ff9f00ff", "ff9500ff", "ff8b00ff", "ff8100ff", "ff4400ff", "f23600ff", "e62800ff", "d91b00ff", "cd0d00ff",
            "c10000ff", "a80000ff", "8f0000ff", "760000ff", "5d0000ff", "ffaaffff", "ff9fffff", "ff95ffff", "ff8bffff", "ff81ffff",
            "ff77ffff", "ff6cffff", "ff62ffff", "ff58ffff", "ff4effff", "ffffffff"};
    static final String[] SET_B = {   // Universal Blue, snow
            "cfffff00", "ceffff0c", "cdffff19", "ccffff26", "cbffff33", "cbffff3f", "caffff4c", "c9ffff59", "c8ffff66", "c7ffff72",
            "c7ffff7f", "c6ffff8c", "c5ffff99", "c4ffffa5", "c3ffffb2", "c3ffffbf", "c2ffffcc", "c1ffffd8", "c0ffffe5", "bffffff2",
            "bfffffff", "b8f8ffff", "b2f2ffff", "abebffff", "a5e5ffff", "9fdfffff", "98d8ffff", "92d2ffff", "8bcbffff", "85c5ffff",
            "7fbfffff", "78b8ffff", "72b2ffff", "6babffff", "65a5ffff", "5f9fffff", "5b9bffff", "5898ffff", "5595ffff", "5292ffff",
            "4f8fffff", "4b8bffff", "4888ffff", "4585ffff", "4282ffff", "3f7fffff", "3b7bffff", "3878ffff", "3575ffff", "3272ffff",
            "2f6fffff", "2b6bffff", "2868ffff", "2565ffff", "2262ffff", "1f5fffff", "1b5bffff", "1858ffff", "1555ffff", "1252ffff",
            "0f4fffff", "0c4bffff", "0948ffff", "0645ffff", "0242ffff", "003fffff", "003bffff", "0038ffff", "0035ffff", "0032ffff",
            "002fffff", "002bffff", "0028ffff", "0025ffff", "0022ffff", "001fffff"};

    static final double MIN_DBZ = 7;           // below this: no rain worth mentioning (~0.1 mm/h – light drizzle counts)

    private static final Map<Integer, Integer> EXACT = new HashMap<>();   // ARGB → dBZ
    private static final int[] PAL_ARGB;
    private static final int[] PAL_DBZ;

    static {
        int n = SET_A.length + SET_B.length, k = 0;
        PAL_ARGB = new int[n];
        PAL_DBZ = new int[n];
        for (String[] set : new String[][]{SET_A, SET_B}) {
            for (int i = 0; i < set.length; i++) {
                long v = Long.parseLong(set[i], 16);
                int r = (int) (v >> 24) & 255, g = (int) (v >> 16) & 255, b = (int) (v >> 8) & 255, a = (int) v & 255;
                int argb = (a << 24) | (r << 16) | (g << 8) | b;
                int dbz = -10 + i;
                EXACT.putIfAbsent(argb, dbz);
                PAL_ARGB[k] = argb;
                PAL_DBZ[k] = dbz;
                k++;
            }
        }
    }

    /** dBZ for one pixel (ARGB), or -99 for no rain. */
    static int dbz(int argb) {
        int a = (argb >>> 24) & 255;
        if (a < 0x40) return -99;
        Integer e = EXACT.get(argb);
        if (e != null) return e;
        // not an exact table colour (e.g. scaled): nearest colour
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        int best = -99, bd = Integer.MAX_VALUE;
        for (int i = 0; i < PAL_ARGB.length; i++) {
            int p = PAL_ARGB[i];
            if (((p >>> 24) & 255) < 0x40) continue;
            int dr = r - ((p >> 16) & 255), dg = g - ((p >> 8) & 255), db = b - (p & 255);
            int d = dr * dr + dg * dg + db * db;
            if (d < bd) { bd = d; best = PAL_DBZ[i]; }
        }
        return bd < 2500 ? best : -99;
    }

    /** Rain rate in mm/h from dBZ (Marshall–Palmer, Z = 200 R^1.6). */
    static double rate(double dbz) {
        if (dbz < MIN_DBZ) return 0;
        return Math.pow(Math.pow(10, Math.min(dbz, 60) / 10) / 200, 1 / 1.6);
    }

    /** Pixels (ARGB) → rain-rate grid. */
    static float[] rates(int[] argb) {
        float[] out = new float[argb.length];
        for (int i = 0; i < argb.length; i++) out[i] = (float) rate(dbz(argb[i]));
        return out;
    }

    // ---------- motion ----------
    /** Result of matching two frames: shift of the rain field in pixels between them. */
    static class Motion {
        double dx, dy;           // pixels moved from old frame to new frame
        boolean found;
        int rainPixels;
    }

    /**
     * Find how far the rain moved between {@code old} and {@code now} (both w×h grids),
     * searching shifts up to ±maxShift pixels. Works on a 2× coarser grid for speed.
     */
    static Motion motion(float[] old, float[] now, int w, int h, int maxShift) {
        int f = 2, cw = w / f, ch = h / f;
        float[] a = coarse(old, w, h, f), b = coarse(now, w, h, f);
        float[] la = new float[a.length], lb = new float[b.length];
        for (int i = 0; i < a.length; i++) { la[i] = (float) Math.log1p(a[i]); lb[i] = (float) Math.log1p(b[i]); }
        int rain = 0;
        for (float v : b) if (v > 0) rain++;
        Motion m = new Motion();
        m.rainPixels = rain * f * f;
        if (rain < 25) return m;                     // too little rain to track
        int s = maxShift / f;
        double best = Double.MAX_VALUE;
        int bx = 0, by = 0;
        int margin = s;
        for (int dy = -s; dy <= s; dy++) {
            for (int dx = -s; dx <= s; dx++) {
                double sum = 0;
                int cnt = 0;
                for (int y = margin; y < ch - margin; y++) {
                    for (int x = margin; x < cw - margin; x++) {
                        float nv = lb[y * cw + x], ov = la[(y - dy) * cw + (x - dx)];
                        if (nv == 0 && ov == 0) continue;
                        sum += Math.abs(nv - ov);
                        cnt++;
                    }
                }
                if (cnt < 20) continue;
                double score = sum / cnt + 0.002 * (dx * dx + dy * dy);   // tiny preference for small moves
                if (score < best) { best = score; bx = dx; by = dy; }
            }
        }
        if (best == Double.MAX_VALUE) return m;
        m.dx = bx * f;
        m.dy = by * f;
        m.found = true;
        return m;
    }

    static float[] coarse(float[] g, int w, int h, int f) {
        int cw = w / f, ch = h / f;
        float[] o = new float[cw * ch];
        for (int y = 0; y < ch; y++)
            for (int x = 0; x < cw; x++) {
                float s = 0;
                for (int j = 0; j < f; j++) for (int i = 0; i < f; i++) s += g[(y * f + j) * w + x * f + i];
                o[y * cw + x] = s / (f * f);
            }
        return o;
    }

    /** Average rate in a (2r+1)² box around (x, y); NaN if outside the grid. */
    static double sample(float[] g, int w, int h, double x, double y, int r) {
        int cx = (int) Math.round(x), cy = (int) Math.round(y);
        if (cx - r < 0 || cy - r < 0 || cx + r >= w || cy + r >= h) return Double.NaN;
        double s = 0;
        int n = 0;
        for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++) { s += g[(cy + j) * w + cx + i]; n++; }
        return s / n;
    }

    /**
     * Rain rate (mm/h) over the point (px, py) for each 5-minute step of the next hour.
     * @param now      latest frame as rates
     * @param vx, vy   rain motion in pixels per minute
     * @param ageMin   how old the latest frame is, in minutes
     */
    static double[] project(float[] now, int w, int h, double px, double py, double vx, double vy, double ageMin) {
        double[] out = new double[12];
        for (int j = 0; j < 12; j++) {
            double lead = ageMin + j * 5 + 2.5;
            // the rain that will be here in `lead` minutes is now upstream
            out[j] = sample(now, w, h, px - vx * lead, py - vy * lead, 2);
        }
        return out;
    }

    // ---------- map maths (Web Mercator, as used by the tiles) ----------
    static double tileX(double lon, int z) { return (lon + 180) / 360 * (1 << z) * 256; }

    static double tileY(double lat, int z) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 << z) * 256;
    }

    static double kmPerPixel(double lat, int z) { return 40075.016 * Math.cos(Math.toRadians(lat)) / (256.0 * (1 << z)); }

    /** Number of grid cells with any rain (for spotting missing or repeated radar frames). */
    static int rainCount(float[] g) { int n = 0; for (float v : g) if (v > 0) n++; return n; }

    /** True if two frames are pixel-for-pixel the same (radar didn't update). */
    static boolean same(int[] a, int[] b) { return java.util.Arrays.equals(a, b); }

    /** How far towards models the blend should lean at a given lead time: 1 = all radar, 0 = all models. */
    static double radarWeight(double leadMin) { return Math.max(0, Math.min(1, 1 - leadMin / 60.0)); }
}
