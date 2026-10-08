package dev.senseport.flipclock;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.function.Consumer;

/**
 * Weather location and units (shared by all widgets), plus per-widget options:
 * the dual clock's second city and the 4x1 clocks' digit style. Also the widgets'
 * (optional) configure screen.
 */
public class SettingsActivity extends Activity {
    private static final int REQ_LOCATION = 1;

    private int widgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private String provider = "";
    private LinearLayout col;
    private TextView current;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        widgetId = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        // Placing the widget succeeds even if the user just backs out.
        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));
        AppWidgetProviderInfo info = widgetId == AppWidgetManager.INVALID_APPWIDGET_ID ? null
                : AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId);
        if (info != null) {
            provider = info.provider.getClassName();
        }

        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        col.addView(title);

        // ---- weather location (all widgets)
        header("Weather location");
        current = new TextView(this);
        current.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        col.addView(current);
        Button here = new Button(this);
        here.setText("Use my location");
        here.setOnClickListener(v -> useMyLocation());
        col.addView(here);
        searchBox("Search city", p -> choose(p.name, p.lat, p.lon, false));

        Switch fahrenheit = new Switch(this);
        fahrenheit.setText("Fahrenheit (°F)");
        fahrenheit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        fahrenheit.setPadding(0, dp(16), 0, dp(8));
        fahrenheit.setChecked(Weather.load(this).fahrenheit);
        fahrenheit.setOnCheckedChangeListener((b, on) -> {
            Weather.setFahrenheit(this, on);
            refreshWeather(null);
        });
        col.addView(fahrenheit);

        // ---- per widget
        if (provider.endsWith(".DualWidget")) {
            header("Second clock");
            TextView city2 = new TextView(this);
            city2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            city2.setText(ClockWidget.pref(this, widgetId, "city2", "Not set"));
            col.addView(city2);
            searchBox("Search city", p -> {
                if (p.timezone == null) {
                    toast("No time zone for " + p.name);
                    return;
                }
                ClockWidget.setPref(this, widgetId, "city2", p.name);
                ClockWidget.setPref(this, widgetId, "tz2", p.timezone);
                city2.setText(p.name);
                update();
            });
        }
        if (provider.endsWith(".Clock4x1Widget") || provider.endsWith(".Trans4x1Widget")) {
            header("Digit style");
            RadioGroup g = new RadioGroup(this);
            String now = ClockWidget.pref(this, widgetId, "style", "default");
            String[] labels = {"HTC (default)", "HTC centered", "Sense theme 1", "Sense theme 2"};
            for (int i = 0; i < Clock4x1Widget.STYLES.length; i++) {
                String s = Clock4x1Widget.STYLES[i];
                if (s.startsWith("theme") && Clock4x1Widget.res(this, "fc_" + s + "_0_h") == 0) {
                    continue; // theme pack not in this backup
                }
                RadioButton r = new RadioButton(this);
                r.setText(labels[i]);
                r.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                r.setChecked(s.equals(now));
                r.setOnClickListener(v -> {
                    ClockWidget.setPref(this, widgetId, "style", s);
                    update();
                });
                g.addView(r);
            }
            col.addView(g);
        }

        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            previews();
        }

        Button done = new Button(this);
        done.setText("Done");
        done.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(16);
        col.addView(done, lp);

        TextView credit = new TextView(this);
        credit.setText("Weather data by Open-Meteo.com (CC BY 4.0).\n"
                + "Tap a clock to open your alarms; tap the weather or city to come back here.");
        credit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        credit.setPadding(0, dp(24), 0, 0);
        col.addView(credit);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            col.setPadding(pad + i.left, pad + i.top, pad + i.right, pad + i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(scroll);
        showCurrent();
    }

    /** Every widget, rendered through the same RemoteViews a launcher gets. */
    private void previews() {
        header("The widgets");
        TextView how = new TextView(this);
        how.setText("Long-press your home screen > Widgets > Sense Clocks to add them.");
        col.addView(how);
        float[][] sizes = {{170, 210}, {170, 100}, {340, 240}, {340, 240}, {340, 108}, {340, 108}, {170, 100}};
        AppWidgetManager mgr = AppWidgetManager.getInstance(this);
        Now now = new Now(this, null);
        Weather.Data wx = Weather.load(this);
        for (int i = 0; i < ClockWidget.ALL.length; i++) {
            try {
                ClockWidget w = (ClockWidget) ClockWidget.ALL[i].getDeclaredConstructor().newInstance();
                Bundle size = new Bundle();
                size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, (int) sizes[i][0]);
                size.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, (int) sizes[i][1]);
                Paper.sizeOverride = size;
                android.widget.RemoteViews rv = w.render(this, mgr, -1 - i, now, wx, true);
                Paper.sizeOverride = null;
                android.widget.FrameLayout box = new android.widget.FrameLayout(this);
                box.setBackgroundColor(0xff3a5a80);
                box.addView(rv.apply(this, box));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp((int) sizes[i][0]), dp((int) sizes[i][1]));
                lp.topMargin = dp(12);
                col.addView(box, lp);
            } catch (Exception e) {
                Paper.sizeOverride = null;
                TextView err = new TextView(this);
                err.setText(ClockWidget.ALL[i].getSimpleName() + ": " + e);
                col.addView(err);
                android.util.Log.e("SenseClocks", "preview", e);
            }
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void header(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setAllCaps(true);
        t.setPadding(0, dp(24), 0, dp(6));
        col.addView(t);
    }

    /** A search field with its own result list; pick gets the chosen place. */
    private void searchBox(String hint, Consumer<Weather.Place> pick) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        EditText q = new EditText(this);
        q.setHint(hint);
        q.setSingleLine(true);
        q.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        Runnable go = () -> search(q, results, pick);
        q.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                go.run();
                return true;
            }
            return false;
        });
        row.addView(q, new LinearLayout.LayoutParams(0, -2, 1));
        Button b = new Button(this);
        b.setText("Search");
        b.setOnClickListener(v -> go.run());
        row.addView(b);
        col.addView(row);
        col.addView(results);
    }

    private void search(EditText q, LinearLayout results, Consumer<Weather.Place> pick) {
        String s = q.getText().toString().trim();
        if (s.isEmpty()) {
            return;
        }
        results.removeAllViews();
        new Thread(() -> {
            try {
                List<Weather.Place> places = Weather.search(s);
                runOnUiThread(() -> {
                    results.removeAllViews();
                    if (places.isEmpty()) {
                        toast("No matches");
                    }
                    for (Weather.Place p : places) {
                        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
                        b.setAllCaps(false);
                        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        b.setText(p.detail.isEmpty() ? p.name : p.name + "  ·  " + p.detail);
                        b.setOnClickListener(v -> {
                            results.removeAllViews();
                            q.setText("");
                            pick.accept(p);
                        });
                        results.addView(b);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Search failed: " + e.getMessage()));
            }
        }).start();
    }

    private void showCurrent() {
        Weather.Data d = Weather.load(this);
        current.setText(d.name == null ? "Not set" : d.name + (d.current ? " (your location)" : ""));
    }

    private void choose(String name, double lat, double lon, boolean currentLocation) {
        Weather.setPlace(this, name, lat, lon, currentLocation);
        showCurrent();
        refreshWeather("Weather updated for " + name);
    }

    private void update() {
        new Thread(() -> ClockWidget.updateAll(this, false, true)).start();
    }

    private void refreshWeather(String okMessage) {
        WeatherJob.schedule(this);
        new Thread(() -> {
            try {
                Weather.fetch(this);
                if (okMessage != null) {
                    runOnUiThread(() -> toast(okMessage));
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("Weather update failed: " + e.getMessage()));
            }
            ClockWidget.updateAll(this, false, true);
        }).start();
    }

    // ------------------------------------------------------------------ //

    private void useMyLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        LocationManager lm = getSystemService(LocationManager.class);
        String provider = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER
                : lm.hasProvider(LocationManager.FUSED_PROVIDER)
                ? LocationManager.FUSED_PROVIDER : LocationManager.GPS_PROVIDER;
        toast("Finding your location…");
        try {
            lm.getCurrentLocation(provider, null, getMainExecutor(), loc -> {
                if (loc == null) {
                    loc = lastKnown(lm);
                }
                if (loc == null) {
                    toast("Location unavailable. Is location turned on?");
                    return;
                }
                nameAndSave(loc);
            });
        } catch (SecurityException | IllegalArgumentException e) {
            toast("Location unavailable: " + e.getMessage());
        }
    }

    private Location lastKnown(LocationManager lm) {
        Location best = null;
        for (String p : lm.getProviders(true)) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) {
                    best = l;
                }
            } catch (SecurityException ignored) {
            }
        }
        return best;
    }

    @SuppressWarnings("deprecation")
    private void nameAndSave(Location loc) {
        double lat = loc.getLatitude(), lon = loc.getLongitude();
        new Thread(() -> {
            String name = null;
            try {
                if (Geocoder.isPresent()) {
                    List<Address> a = new Geocoder(this).getFromLocation(lat, lon, 1);
                    if (a != null && !a.isEmpty()) {
                        Address ad = a.get(0);
                        name = ad.getLocality() != null ? ad.getLocality()
                                : ad.getSubAdminArea() != null ? ad.getSubAdminArea()
                                : ad.getAdminArea();
                    }
                }
            } catch (Exception ignored) {
            }
            String n = name != null ? name : "Current location";
            runOnUiThread(() -> choose(n, lat, lon, true));
        }).start();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        if (req == REQ_LOCATION) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
                useMyLocation();
            } else {
                toast("Search for your city instead");
            }
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFinishing()) {
            update();
        }
    }
}
