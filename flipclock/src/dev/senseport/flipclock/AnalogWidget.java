package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Icon;
import android.text.TextPaint;
import android.widget.RemoteViews;

/**
 * Clock Weather 1: resizable analog clock (HTC specific_clock_resize_1x1).
 *
 * Design 492 x 618: the dial (492) with the date to the right of the centre and
 * AM/PM below it, then the city in a 126 high band. The hands are a real
 * AnalogClock with HTC's hand images, so they move by themselves (second hand
 * included); the dial and its text are painted underneath and change at day/night.
 * HTC ships three sizes of the artwork (198, 492, 876 px): we use the smallest one
 * that is at least as big as the dial on screen, so nothing is ever upscaled.
 */
public class AnalogWidget extends ClockWidget {
    private static final float D = 492, H = 618;
    private static final String[] SETS = {"small", "half", "full"};
    private static final float[] SET_PX = {198, 492, 876};
    private static final float[] HUB_PX = {26, 48, 80};

    @Override
    String key(Context ctx, int id, Now now, Weather.Data wx) {
        return now.day + "" + now.ampm + now.weekDate(true) + wx.name + wx.current;
    }

    @Override
    RemoteViews render(Context ctx, AppWidgetManager mgr, int id, Now now, Weather.Data wx, boolean animate) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_analog);
        Paper p = Paper.fit(ctx, mgr, id, D, H, SET_PX[2] / D);
        p.stage(rv, R.id.stage);

        float dialPx = D * p.px;
        int s = dialPx <= SET_PX[0] ? 0 : dialPx <= SET_PX[1] ? 1 : 2;
        String set = "fc_a_" + SETS[s] + "_";
        String dn = now.day ? "_day" : "_night";

        Bitmap b = p.bitmap(D, H);
        Canvas c = p.canvas(b, 0, 0);
        Paper.image(c, ctx, Clock4x1Widget.res(ctx, set + "panel" + dn), 0, 0, D, D, null);

        // date: "MAR 27" over "THU", right-aligned left of 3 o'clock
        int dateInk = now.day ? 0xff4b4b4b : 0xffb4b4b4;
        TextPaint date = Paper.font(Paper.condensed, 26, dateInk);
        float lh = Paper.lineHeight(date);
        Paper.text(c, now.date("MMMd", true), date, D - 110, D / 2 - lh, Paper.RIGHT, 0);
        Paper.text(c, now.date("EEE", true), date, D - 110, D / 2, Paper.RIGHT, 0);
        if (now.ampm != Now.NO_AMPM) {
            TextPaint am = Paper.font(Paper.condensedBold, 28, now.day ? 0xff5d5d5d : 0xffb4b4b4);
            Paper.text(c, now.ampmText(), am, D / 2, D / 2 + 95 - Paper.lineHeight(am) / 2, Paper.CENTER, 0);
        }
        TextPaint city = Paper.shadow(Paper.font(Paper.condensed, 44, 0xffffffff), 4, 3, 0x7f000000);
        DigitalWidget.city(ctx, c, wx, city, D / 2, D + (126 - Paper.lineHeight(city)) / 2, D - 20, false);
        p.place(rv, R.id.img, 0, 0, D, H);
        rv.setImageViewBitmap(R.id.img, b);

        p.place(rv, R.id.clock, 0, 0, D, D);
        hands(ctx, rv, R.id.clock, set, dn);
        float hub = D * HUB_PX[s] / SET_PX[s];
        p.place(rv, R.id.hub, (D - hub) / 2, (D - hub) / 2, hub, hub);
        rv.setImageViewResource(R.id.hub, Clock4x1Widget.res(ctx, set + "hub" + dn));

        p.place(rv, R.id.hit1, 0, 0, D, D);
        p.place(rv, R.id.hit2, 0, D, D, H - D);
        click(rv, R.id.hit1, alarms(ctx));
        click(rv, R.id.hit2, settings(ctx, id));
        return rv;
    }

    /** Point an AnalogClock at a hand set: prefix + hour/minute/second + suffix, plus a clear dial
     *  of the set's size (the real dial is painted underneath, below the date text). */
    static void hands(Context ctx, RemoteViews rv, int id, String prefix, String suffix) {
        String pkg = ctx.getPackageName();
        rv.setIcon(id, "setDial", Icon.createWithResource(pkg, Clock4x1Widget.res(ctx, prefix + "clear")));
        rv.setIcon(id, "setHourHand", Icon.createWithResource(pkg, Clock4x1Widget.res(ctx, prefix + "hour" + suffix)));
        rv.setIcon(id, "setMinuteHand", Icon.createWithResource(pkg, Clock4x1Widget.res(ctx, prefix + "minute" + suffix)));
        rv.setIcon(id, "setSecondHand", Icon.createWithResource(pkg, Clock4x1Widget.res(ctx, prefix + "second" + suffix)));
    }
}
