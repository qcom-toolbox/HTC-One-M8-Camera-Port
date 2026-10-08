package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.widget.RemoteViews;

import java.util.Locale;

/**
 * Clock Weather 7: weather only (HTC specific_weather_2x1). Design 492 x 286.
 */
public class WeatherWidget extends ClockWidget {
    private static final float W = 492, H = 286;

    @Override
    String key(Context ctx, int id, Now now, Weather.Data wx) {
        return now.day + wx.stamp();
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

        if (wx.hasReading()) {
            Paper.image(c, ctx, Weather.icon(ctx, day ? "fc_vl_" : "fc_vd_", wx.code), W - 28 - 200, 6, 200, 200, null);
            TextPaint cond = Paper.font(Paper.condensed, 38, text);
            Paper.text(c, Weather.condition(ctx, wx.code).toUpperCase(Locale.getDefault()), cond, 28, 22,
                    Paper.LEFT, 230);

            TextPaint big = Paper.font(Paper.light, 90, text);
            float tw = Paper.text(c, Weather.round(wx.temp), big, 28, 59, Paper.LEFT, 0);
            Paper.text(c, wx.unit(), Paper.font(Paper.light, 52, text), 28 + tw, 67, Paper.LEFT, 0);

            TextPaint hl = Paper.font(Paper.condensed, 38, text);
            TextPaint deg = Paper.font(Paper.condensed, 24, text);
            float x = 28, y = 157;
            x += Paper.text(c, Weather.round(wx.hi), hl, x, y, Paper.LEFT, 0);
            x += Paper.text(c, wx.unit(), deg, x, y, Paper.LEFT, 0);
            x += Paper.text(c, " / ", hl, x, y, Paper.LEFT, 0);
            x += Paper.text(c, Weather.round(wx.lo), hl, x, y, Paper.LEFT, 0);
            Paper.text(c, wx.unit(), deg, x, y, Paper.LEFT, 0);
        } else {
            TextPaint msg = Paper.font(Paper.condensed, 38, text);
            Paper.text(c, ctx.getString(wx.name == null ? R.string.set_location : R.string.updating),
                    msg, W / 2, 95, Paper.CENTER, W - 56);
        }
        DigitalWidget.divider(c, day, 28, 208, W - 28);
        DigitalWidget.city(ctx, c, wx, Paper.font(Paper.condensed, 42, text), W / 2, 221, W - 56, day);

        rv.setImageViewBitmap(R.id.img, b);
        p.place(rv, R.id.hit1, 0, 0, W, H);
        click(rv, R.id.hit1, settings(ctx, id));
        return rv;
    }
}
