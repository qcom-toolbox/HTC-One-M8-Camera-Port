package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.widget.RemoteViews;

/**
 * Clock Weather 2: digital clock on a panel (HTC specific_clock_digital_2x1_body).
 * Design 492 x 286. White panel and grey digits by day, dark panel and white digits
 * at night (HTC's clock_number_*_day / _night).
 */
public class DigitalWidget extends ClockWidget {
    static final float W = 492, H = 286;

    private static final int[] DAY = {
            R.drawable.fc_num_0_day, R.drawable.fc_num_1_day, R.drawable.fc_num_2_day,
            R.drawable.fc_num_3_day, R.drawable.fc_num_4_day, R.drawable.fc_num_5_day,
            R.drawable.fc_num_6_day, R.drawable.fc_num_7_day, R.drawable.fc_num_8_day,
            R.drawable.fc_num_9_day,
    };
    private static final int[] NIGHT = {
            R.drawable.fc_num_0_night, R.drawable.fc_num_1_night, R.drawable.fc_num_2_night,
            R.drawable.fc_num_3_night, R.drawable.fc_num_4_night, R.drawable.fc_num_5_night,
            R.drawable.fc_num_6_night, R.drawable.fc_num_7_night, R.drawable.fc_num_8_night,
            R.drawable.fc_num_9_night,
    };

    @Override
    String key(Context ctx, int id, Now now, Weather.Data wx) {
        return now.hour24 + ":" + now.minute + now.h24 + now.weekDate(true) + wx.stamp();
    }

    @Override
    RemoteViews render(Context ctx, AppWidgetManager mgr, int id, Now now, Weather.Data wx, boolean animate) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_static);
        Paper p = Paper.fit(ctx, mgr, id, W, H, 0);
        p.stage(rv, R.id.stage);
        p.place(rv, R.id.img, 0, 0, W, H);
        Bitmap b = p.bitmap(W, H);
        Canvas c = p.canvas(b, 0, 0);

        boolean day = now.day;
        int text = day ? 0xff4b4b4b : 0xffffffff;
        Paper.panel(c, ctx, day ? R.drawable.fc_panel_light : R.drawable.fc_panel_dark, 0, 0, W, H);

        int[] n = day ? DAY : NIGHT;
        float shift = now.singleHourDigit() ? -36 : 0; // keep the time centred
        float top = 25;
        if (!now.singleHourDigit()) {
            Paper.image(c, ctx, n[now.hour / 10], 81 + shift, top);
        }
        Paper.image(c, ctx, n[now.hour % 10], 153 + shift, top);
        Paper.image(c, ctx, day ? R.drawable.fc_num_point_day : R.drawable.fc_num_point_night, 205 + shift, top);
        Paper.image(c, ctx, n[now.minute / 10], 261 + shift, top);
        Paper.image(c, ctx, n[now.minute % 10], 333 + shift, top);
        if (now.ampm != Now.NO_AMPM) {
            TextPaint am = Paper.font(Paper.condensed, 32, text);
            float bottom = top + 114 + 6;
            Paper.text(c, now.ampmText(), am, 405 + shift, bottom - Paper.lineHeight(am), Paper.LEFT, 0);
        }

        Paper.text(c, now.weekDate(true), Paper.font(Paper.condensed, 32, text), W / 2, 158, Paper.CENTER, W - 56);
        divider(c, day, 28, 208, W - 28);
        city(ctx, c, wx, Paper.font(Paper.condensed, 42, text), W / 2, 221, W - 56, day);

        rv.setImageViewBitmap(R.id.img, b);
        p.place(rv, R.id.hit1, 0, 0, W, 200);
        p.place(rv, R.id.hit2, 0, 200, W, H - 200);
        click(rv, R.id.hit1, alarms(ctx));
        click(rv, R.id.hit2, settings(ctx, id));
        return rv;
    }

    static void divider(Canvas c, boolean day, float x0, float y, float x1) {
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(day ? 0x26000000 : 0x33ffffff);
        c.drawRect(x0, y, x1, y + 2, line);
    }

    /** City name centred at cx, with HTC's location pin when it is the phone's location. */
    static void city(Context ctx, Canvas c, Weather.Data wx, TextPaint p, float cx, float top, float maxW,
                     boolean darkPin) {
        String name = wx.name != null ? wx.name : ctx.getString(R.string.set_location);
        float pin = wx.name != null && wx.current ? p.getTextSize() * 0.8f : 0;
        CharSequence s = android.text.TextUtils.ellipsize(name, p, maxW - pin, android.text.TextUtils.TruncateAt.END);
        float w = Paper.width(s, p) + pin;
        float x = cx - w / 2;
        if (pin > 0) {
            float h = Paper.lineHeight(p);
            Paper.image(c, ctx, R.drawable.fc_location, x - pin * 0.1f, top + (h - pin) / 2, pin, pin,
                    darkPin ? p.getColor() : null);
        }
        Paper.text(c, s, p, x + pin, top, Paper.LEFT, 0);
    }
}
