package dev.senseport.flipclock;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.widget.RemoteViews;

/**
 * Base for the seven HTC clock widgets. One minute alarm drives all of them; each
 * widget says (key()) what it shows, and is only re-sent when that changes.
 */
public abstract class ClockWidget extends AppWidgetProvider {
    static final String ACTION_TICK = "dev.senseport.flipclock.TICK";

    /** Same order as HTC's "Clock Weather 1..7". */
    static final Class<?>[] ALL = {
            AnalogWidget.class, DigitalWidget.class, DualWidget.class, FlipClockProvider.class,
            Clock4x1Widget.class, Trans4x1Widget.class, WeatherWidget.class,
    };

    /** Everything the widget shows; an unchanged key on a minute tick skips the update. */
    abstract String key(Context ctx, int id, Now now, Weather.Data wx);

    abstract RemoteViews render(Context ctx, AppWidgetManager mgr, int id, Now now, Weather.Data wx,
                                boolean animate);

    /** Widgets with per-widget settings (digit style, second city). */
    boolean hasOwnSettings() {
        return false;
    }

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        updateAll(ctx, false, true);
        WeatherJob.schedule(ctx);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr, int id, Bundle opts) {
        updateAll(ctx, false, true);
    }

    @Override
    public void onDeleted(Context ctx, int[] ids) {
        SharedPreferences.Editor e = prefs(ctx).edit();
        for (int id : ids) {
            for (String k : prefs(ctx).getAll().keySet()) {
                if (k.startsWith("w" + id + ".")) {
                    e.remove(k);
                }
            }
        }
        e.apply();
    }

    @Override
    public void onDisabled(Context ctx) {
        if (!anyWidgets(ctx)) {
            ctx.getSystemService(AlarmManager.class).cancel(tickIntent(ctx));
            WeatherJob.cancel(ctx);
        }
    }

    // ------------------------------------------------------------------ //

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("widgets", Context.MODE_PRIVATE);
    }

    static String pref(Context ctx, int id, String name, String def) {
        return prefs(ctx).getString("w" + id + "." + name, def);
    }

    static void setPref(Context ctx, int id, String name, String value) {
        prefs(ctx).edit().putString("w" + id + "." + name, value).apply();
    }

    static boolean anyWidgets(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        for (Class<?> c : ALL) {
            if (mgr.getAppWidgetIds(new ComponentName(ctx, c)).length > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param animate play the flip (minute tick)
     * @param force   re-send even if nothing visible changed (resize, settings, weather)
     */
    static synchronized void updateAll(Context ctx, boolean animate, boolean force) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        Now now = new Now(ctx, null);
        Weather.Data wx = Weather.load(ctx);
        SharedPreferences p = prefs(ctx);
        SharedPreferences.Editor e = p.edit();
        boolean any = false;
        for (Class<?> c : ALL) {
            int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, c));
            if (ids.length == 0) {
                continue;
            }
            any = true;
            ClockWidget w;
            try {
                w = (ClockWidget) c.getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException ex) {
                throw new RuntimeException(ex);
            }
            for (int id : ids) {
                String key = w.key(ctx, id, now, wx);
                if (!force && key.equals(p.getString("w" + id + ".key", null))) {
                    continue;
                }
                try {
                    mgr.updateAppWidget(id, w.render(ctx, mgr, id, now, wx, animate));
                    e.putString("w" + id + ".key", key);
                } catch (RuntimeException ex) {
                    android.util.Log.e("SenseClocks", "render failed for " + c.getSimpleName(), ex);
                }
            }
        }
        e.apply();
        if (any) {
            scheduleTick(ctx);
        }
    }

    // ------------------------------------------------------------------ //
    // Taps (same targets as HTC: clock -> alarms, weather -> settings, date -> calendar)

    static PendingIntent alarms(Context ctx) {
        Intent i = new Intent(AlarmClock.ACTION_SHOW_ALARMS);
        if (i.resolveActivity(ctx.getPackageManager()) == null) {
            return null;
        }
        return PendingIntent.getActivity(ctx, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent settings(Context ctx, int id) {
        Intent i = new Intent(ctx, SettingsActivity.class)
                .setData(Uri.parse("widget://" + id)) // one PendingIntent per widget
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx, 2, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent calendar(Context ctx, Now now) {
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("content://com.android.calendar/time/" + now.cal.getTimeInMillis()));
        if (i.resolveActivity(ctx.getPackageManager()) == null) {
            return null;
        }
        return PendingIntent.getActivity(ctx, 3, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void click(RemoteViews rv, int viewId, PendingIntent pi) {
        if (pi != null) {
            rv.setOnClickPendingIntent(viewId, pi);
        }
    }

    // ------------------------------------------------------------------ //

    static PendingIntent tickIntent(Context ctx) {
        Intent i = new Intent(ctx, TickReceiver.class).setAction(ACTION_TICK);
        return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Next minute boundary. RTC (not _WAKEUP): with the screen off the tick waits,
     *  and the clocks catch up as the phone wakes. */
    static void scheduleTick(Context ctx) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        long next = (System.currentTimeMillis() / 60000 + 1) * 60000;
        PendingIntent pi = tickIntent(ctx);
        if (am.canScheduleExactAlarms()) {
            am.setExact(AlarmManager.RTC, next, pi);
        } else {
            am.setWindow(AlarmManager.RTC, next, 1000, pi);
        }
    }
}
