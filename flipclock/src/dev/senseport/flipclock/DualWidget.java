package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.widget.RemoteViews;

import java.util.TimeZone;

/**
 * Clock Weather 3: two analog clocks, here and in a second city
 * (HTC specific_clock_dual_4x2 / travel_left / travel_right).
 *
 * Design 1032 x 720: each side is 492 wide (the right one at x = 540) with a 444
 * dial at (24, 76), AM/PM to its right, then the date (y = 595) and the city
 * (y = 648). Each dial is white or dark by that city's own local time.
 */
public class DualWidget extends ClockWidget {
    private static final float W = 1032, H = 720, DIAL = 444, HUB = 84;

    @Override
    boolean hasOwnSettings() {
        return true;
    }

    private static TimeZone zone(Context ctx, int id) {
        String tz = pref(ctx, id, "tz2", null);
        return tz != null ? TimeZone.getTimeZone(tz) : TimeZone.getDefault();
    }

    @Override
    String key(Context ctx, int id, Now now, Weather.Data wx) {
        Now there = new Now(ctx, zone(ctx, id));
        return now.day + "" + now.ampm + now.weekDate(false) + there.day + there.ampm + there.weekDate(false)
                + wx.name + pref(ctx, id, "city2", "");
    }

    @Override
    RemoteViews render(Context ctx, AppWidgetManager mgr, int id, Now now, Weather.Data wx, boolean animate) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_dual);
        Paper p = Paper.fit(ctx, mgr, id, W, H, 1f); // the artwork is 444 px: never upscale it
        p.stage(rv, R.id.stage);
        Bitmap b = p.bitmap(W, H);
        Canvas c = p.canvas(b, 0, 0);

        String city2 = pref(ctx, id, "city2", null);
        TimeZone tz2 = zone(ctx, id);
        side(ctx, rv, p, c, 0, now, wx.name != null ? wx.name : ctx.getString(R.string.here),
                R.id.clock_l, R.id.hub_l, null);
        side(ctx, rv, p, c, 540, new Now(ctx, tz2),
                city2 != null ? city2 : ctx.getString(R.string.set_city), R.id.clock_r, R.id.hub_r, tz2.getID());

        p.place(rv, R.id.img, 0, 0, W, H);
        rv.setImageViewBitmap(R.id.img, b);
        p.place(rv, R.id.hit1, 0, 0, W, 560);
        p.place(rv, R.id.hit2, 0, 560, W, H - 560);
        click(rv, R.id.hit1, alarms(ctx));
        click(rv, R.id.hit2, settings(ctx, id));
        return rv;
    }

    private static void side(Context ctx, RemoteViews rv, Paper p, Canvas c, float x0, Now t, String city,
                             int clock, int hub, String tz) {
        float dx = x0 + 24, dy = 76;
        Paper.image(c, ctx, t.day ? R.drawable.fc_d_panel_day : R.drawable.fc_d_panel_night, dx, dy, DIAL, DIAL, null);
        if (t.ampm != Now.NO_AMPM) {
            TextPaint am = Paper.font(Paper.regular, 30, 0xff888888);
            Paper.text(c, t.ampmText(), am, x0 + 492 - 121, dy + DIAL / 2 - Paper.lineHeight(am) / 2, Paper.RIGHT, 0);
        }
        TextPaint label = Paper.shadow(Paper.font(Paper.condensed, 44, 0xffffffff), 4, 3, 0x7f000000);
        Paper.text(c, t.weekDate(false), label, x0 + 246, 595, Paper.CENTER, 470);
        Paper.text(c, city, label, x0 + 246, 648, Paper.CENTER, 470);

        p.place(rv, clock, dx, dy, DIAL, DIAL);
        AnalogWidget.hands(ctx, rv, clock, "fc_d_", "");
        rv.setString(clock, "setTimeZone", tz);
        p.place(rv, hub, dx + (DIAL - HUB) / 2, dy + (DIAL - HUB) / 2, HUB, HUB);
    }
}
