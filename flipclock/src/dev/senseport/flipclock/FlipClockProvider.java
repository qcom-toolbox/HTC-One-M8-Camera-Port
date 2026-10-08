package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.widget.RemoteViews;

/**
 * Clock Weather 4: the flip clock (HTC specific_weather_clock_4x2).
 *
 * Design canvas 1032 x 720. Cards at x = 0 and x = 540 (492 x 536 each), the dark
 * panel at y = 531 (189 high), the weather icon (408 x 382) centred at y = 289,
 * over the cards and the panel.
 *
 * Each card half is a ViewFlipper holding the previous and the new picture. The
 * flipper is pointed at the previous picture and then advanced, so the launcher
 * plays HTC's flip (res/anim) in one pass. A card that did not change gets the
 * same bitmap twice, which makes its animation invisible.
 */
public class FlipClockProvider extends ClockWidget {
    private static final float W = 1032, H = 720, PANEL_Y = 531, PANEL_H = 189;
    private static final float RIGHT_CARD = 540, SUN_X = 312, SUN_Y = 289, SUN_W = 408, SUN_H = 382;

    @Override
    String key(Context ctx, int id, Now now, Weather.Data wx) {
        return now.hour24 + ":" + now.minute + now.h24 + now.weekDate(true) + wx.stamp();
    }

    @Override
    RemoteViews render(Context ctx, AppWidgetManager mgr, int id, Now now, Weather.Data wx, boolean animate) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_flip);
        Paper p = Paper.fit(ctx, mgr, id, W, H, 0);
        p.stage(rv, R.id.stage);

        // card frames: stacked pages above/below, side shadows
        int[][] frames = {
                {R.id.h_t, R.id.h_l, R.id.h_r, R.id.h_b, R.id.h_top, R.id.h_bot},
                {R.id.m_t, R.id.m_l, R.id.m_r, R.id.m_b, R.id.m_top, R.id.m_bot},
        };
        for (int i = 0; i < 2; i++) {
            float x = i == 0 ? 0 : RIGHT_CARD;
            int[] f = frames[i];
            p.place(rv, f[0], x, 0, 492, 70);
            p.place(rv, f[1], x, 70, 6, 376);
            p.place(rv, f[2], x + 486, 70, 6, 376);
            p.place(rv, f[3], x, 446, 492, 90);
            p.place(rv, f[4], x, 0, 492, CardRenderer.TOP_H);
            p.place(rv, f[5], x, CardRenderer.TOP_H, 492, CardRenderer.BOT_H);
        }

        // What the cards showed before this update; the flip starts there.
        SharedPreferences sp = prefs(ctx);
        String shownKey = "w" + id + ".shown";
        int shown = sp.getInt(shownKey, -1);
        int nowCode = now.hour * 10000 + now.minute * 10 + (now.ampm + 1);
        if (!animate || shown < 0) {
            shown = nowCode;
        }
        sp.edit().putInt(shownKey, nowCode).apply();
        int oldHour = shown / 10000, oldMinute = (shown / 10) % 1000, oldAmpm = shown % 10 - 1;

        CardRenderer r = CardRenderer.get(ctx, p.px);
        boolean oldSingle = !now.h24 && oldHour < 10;
        flip(rv, r.top(oldHour, oldSingle), r.bottom(oldHour, oldSingle, oldAmpm),
                r.top(now.hour, now.singleHourDigit()), r.bottom(now.hour, now.singleHourDigit(), now.ampm),
                R.id.h_top, R.id.h_top_old, R.id.h_top_new, R.id.h_bot, R.id.h_bot_old, R.id.h_bot_new);
        flip(rv, r.top(oldMinute, false), r.bottom(oldMinute, false, Now.NO_AMPM),
                r.top(now.minute, false), r.bottom(now.minute, false, Now.NO_AMPM),
                R.id.m_top, R.id.m_top_old, R.id.m_top_new, R.id.m_bot, R.id.m_bot_old, R.id.m_bot_new);

        p.place(rv, R.id.panel, 0, PANEL_Y, W, PANEL_H);
        Bitmap panel = p.bitmap(W, PANEL_H);
        Paper.panel(p.canvas(panel, 0, PANEL_Y), ctx, R.drawable.fc_panel_dark, 0, PANEL_Y, W, PANEL_H);
        rv.setImageViewBitmap(R.id.panel, panel);
        p.place(rv, R.id.sun, SUN_X, SUN_Y, SUN_W, SUN_H);
        if (wx.hasReading()) {
            rv.setImageViewResource(R.id.sun, Weather.icon(ctx, "fc_wx_", wx.code));
        } else {
            rv.setImageViewBitmap(R.id.sun, null);
        }
        p.place(rv, R.id.info, 0, PANEL_Y, W, PANEL_H);
        rv.setImageViewBitmap(R.id.info, info(ctx, p, now, wx));

        for (int v : new int[]{R.id.h_top, R.id.h_bot, R.id.m_top, R.id.m_bot}) {
            click(rv, v, alarms(ctx));
        }
        click(rv, R.id.info, settings(ctx, id));
        click(rv, R.id.sun, settings(ctx, id));
        return rv;
    }

    /** Upper flipper children are [new, old]; lower flipper children are [old, new]. */
    private static void flip(RemoteViews rv, Bitmap oldTop, Bitmap oldBot, Bitmap top, Bitmap bot,
                             int topId, int topOld, int topNew, int botId, int botOld, int botNew) {
        rv.setImageViewBitmap(topNew, top);
        rv.setImageViewBitmap(botNew, bot);
        rv.setImageViewBitmap(topOld, oldTop);
        rv.setImageViewBitmap(botOld, oldBot);
        rv.setDisplayedChild(topId, 1);
        rv.setDisplayedChild(botId, 0);
        rv.showPrevious(topId);
        rv.showNext(botId);
    }

    /** specific_weather_clock_4x2_info / _temp, painted onto the panel area. */
    private static Bitmap info(Context ctx, Paper p, Now now, Weather.Data wx) {
        Bitmap b = p.bitmap(W, PANEL_H);
        Canvas c = p.canvas(b, 0, 0);
        final int white = 0xffffffff, grey = 0xffb4b4b4;
        float pad = 24;

        // right: current temperature, then high / low
        float right = W - pad, tempLeft = right;
        if (wx.hasReading()) {
            TextPaint deg = Paper.font(Paper.light, 58, white);
            TextPaint big = Paper.font(Paper.light, 100, white);
            String unit = wx.unit();
            float dw = Paper.width(unit, deg);
            Paper.text(c, unit, deg, right, 6 + 8, Paper.RIGHT, 0);
            float tw = Paper.text(c, Weather.round(wx.temp), big, right - dw, 6, Paper.RIGHT, 0);
            tempLeft = right - dw - tw;

            TextPaint hl = Paper.font(Paper.regular, 52, grey);
            TextPaint hlDeg = Paper.font(Paper.regular, 30, grey);
            float y = 110, x = right;
            x -= Paper.text(c, unit, hlDeg, x, y + 2, Paper.RIGHT, 0);
            x -= Paper.text(c, Weather.round(wx.lo), hl, x, y, Paper.RIGHT, 0);
            x -= Paper.text(c, " / ", hl, x, y, Paper.RIGHT, 0);
            x -= Paper.text(c, unit, hlDeg, x, y + 2, Paper.RIGHT, 0);
            x -= Paper.text(c, Weather.round(wx.hi), hl, x, y, Paper.RIGHT, 0);
            tempLeft = Math.min(tempLeft, x);
        }

        // left: date, city, condition
        float maxW = tempLeft - pad - 24;
        Paper.text(c, now.weekDate(true), Paper.font(Paper.regular, 42, white), pad, 19, Paper.LEFT, maxW);
        TextPaint city = Paper.font(Paper.regular, 54, white);
        float cx = pad;
        if (wx.name != null && wx.current) {
            Paper.image(c, ctx, R.drawable.fc_location, cx - 4, 61 + 4, 44, 44, null);
            cx += 40;
        }
        Paper.text(c, wx.name != null ? wx.name : ctx.getString(R.string.set_location),
                city, cx, 61, Paper.LEFT, maxW - (cx - pad));
        if (wx.hasReading()) {
            Paper.text(c, Weather.condition(ctx, wx.code), Paper.font(Paper.light, 42, grey),
                    pad, 120, Paper.LEFT, maxW);
        }
        return b;
    }
}
