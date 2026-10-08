package dev.senseport.flipclock;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Weather from Open-Meteo (open-meteo.com, free, no API key; data CC BY 4.0).
 * HTC's own weather provider does not exist outside Sense, so the widgets keep
 * the last reading here. Conditions use HTC's AccuWeather-style numbering, which
 * is what its icons and condition names (res/values-* /arrays) are indexed by.
 */
final class Weather {
    /** HTC condition codes, in the order of the htc_weather_conditions array. */
    private static final int[] CODES = {
            1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26,
            29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44,
    };

    static final class Data {
        String name;
        boolean current;     // location from the phone, not a searched city
        double lat, lon;
        boolean fahrenheit;
        double temp, hi, lo;
        int code;            // HTC condition code
        long updated;

        boolean hasReading() {
            return name != null && updated > 0;
        }

        String unit() {
            return fahrenheit ? "°F" : "°C";
        }

        /** Changes whenever anything a widget shows about the weather changes. */
        String stamp() {
            return name + "|" + current + "|" + fahrenheit + "|" + updated;
        }
    }

    static final class Place {
        final String name, detail, timezone;
        final double lat, lon;

        Place(String name, String detail, double lat, double lon, String timezone) {
            this.name = name;
            this.detail = detail;
            this.lat = lat;
            this.lon = lon;
            this.timezone = timezone;
        }
    }

    private Weather() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("weather", Context.MODE_PRIVATE);
    }

    private static double getD(SharedPreferences p, String k) {
        return Double.longBitsToDouble(p.getLong(k, 0));
    }

    static Data load(Context ctx) {
        SharedPreferences p = prefs(ctx);
        Data d = new Data();
        d.name = p.getString("name", null);
        d.current = p.getBoolean("current", false);
        d.lat = getD(p, "lat");
        d.lon = getD(p, "lon");
        d.fahrenheit = p.getBoolean("fahrenheit",
                Locale.getDefault().getCountry().matches("US|LR|MM|BS|BZ|KY|PW"));
        d.temp = getD(p, "temp");
        d.hi = getD(p, "hi");
        d.lo = getD(p, "lo");
        d.code = p.getInt("htc", 1);
        d.updated = p.contains("htc") ? p.getLong("updated", 0) : 0; // v1 readings lack it
        return d;
    }

    static void setPlace(Context ctx, String name, double lat, double lon, boolean current) {
        prefs(ctx).edit().putString("name", name).putBoolean("current", current)
                .putLong("lat", Double.doubleToRawLongBits(lat))
                .putLong("lon", Double.doubleToRawLongBits(lon))
                .putLong("updated", 0).apply();
    }

    static void setFahrenheit(Context ctx, boolean f) {
        prefs(ctx).edit().putBoolean("fahrenheit", f).apply();
    }

    static String round(double t) {
        return Long.toString(Math.round(t));
    }

    /** HTC's own name for the condition, in the phone's language. */
    static String condition(Context ctx, int code) {
        String[] names = ctx.getResources().getStringArray(R.array.htc_weather_conditions);
        for (int i = 0; i < CODES.length && i < names.length; i++) {
            if (CODES[i] == code) {
                return names[i];
            }
        }
        return "";
    }

    /** Drawable "prefix" + 2-digit code, e.g. fc_wx_01. */
    static int icon(Context ctx, String prefix, int code) {
        Resources r = ctx.getResources();
        int id = r.getIdentifier(String.format(Locale.US, "%s%02d", prefix, code), "drawable",
                ctx.getPackageName());
        return id != 0 ? id : r.getIdentifier(prefix + "01", "drawable", ctx.getPackageName());
    }

    /** Blocking. Call off the main thread. */
    static void fetch(Context ctx) throws IOException, JSONException {
        Data d = load(ctx);
        if (d.name == null) {
            return;
        }
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,weather_code,is_day"
                        + "&daily=temperature_2m_max,temperature_2m_min"
                        + "&timezone=auto&forecast_days=1%s",
                d.lat, d.lon, d.fahrenheit ? "&temperature_unit=fahrenheit" : "");
        JSONObject j = new JSONObject(get(url));
        JSONObject cur = j.getJSONObject("current");
        JSONObject daily = j.getJSONObject("daily");
        boolean isDay = cur.optInt("is_day", 1) == 1;
        prefs(ctx).edit()
                .putLong("temp", Double.doubleToRawLongBits(cur.getDouble("temperature_2m")))
                .putInt("htc", htcCode(cur.getInt("weather_code"), isDay))
                .putLong("hi", Double.doubleToRawLongBits(
                        daily.getJSONArray("temperature_2m_max").getDouble(0)))
                .putLong("lo", Double.doubleToRawLongBits(
                        daily.getJSONArray("temperature_2m_min").getDouble(0)))
                .putLong("updated", System.currentTimeMillis())
                .apply();
    }

    /** Blocking city search. */
    static List<Place> search(String query) throws IOException, JSONException {
        String url = "https://geocoding-api.open-meteo.com/v1/search?count=8&format=json&name="
                + URLEncoder.encode(query, "UTF-8")
                + "&language=" + Locale.getDefault().getLanguage();
        JSONArray results = new JSONObject(get(url)).optJSONArray("results");
        List<Place> out = new ArrayList<>();
        for (int i = 0; results != null && i < results.length(); i++) {
            JSONObject r = results.getJSONObject(i);
            StringBuilder detail = new StringBuilder();
            for (String k : new String[]{"admin1", "country"}) {
                String v = r.optString(k, "");
                if (!v.isEmpty()) {
                    detail.append(detail.length() > 0 ? ", " : "").append(v);
                }
            }
            out.add(new Place(r.getString("name"), detail.toString(),
                    r.getDouble("latitude"), r.getDouble("longitude"), r.optString("timezone", null)));
        }
        return out;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                bo.write(buf, 0, n);
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    /** WMO weather code -> HTC condition code (AccuWeather numbering, 1..44). */
    static int htcCode(int wmo, boolean day) {
        switch (wmo) {
            case 0: return day ? 1 : 33;
            case 1: return day ? 2 : 34;
            case 2: return day ? 3 : 35;
            case 3: return 7;
            case 45: case 48: return 11;
            case 51: case 53: case 55: return 12;
            case 56: case 57: case 66: case 67: return 26;
            case 61: case 63: case 65: return 18;
            case 71: case 77: return 19;
            case 73: case 75: return 22;
            case 80: return day ? 14 : 39;
            case 81: return day ? 13 : 40;
            case 82: return 12;
            case 85: return day ? 21 : 43;
            case 86: return day ? 23 : 44;
            case 95: return day ? 16 : 42;
            case 96: case 99: return day ? 15 : 41;
            default: return day ? 6 : 38;
        }
    }
}
