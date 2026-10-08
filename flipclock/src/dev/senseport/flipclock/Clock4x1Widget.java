package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.widget.RemoteViews;

/**
 * Clock Weather 5: weather icon, thin digits and one info line on a panel
 * (HTC specific_weather_clock_4x1). Clock Weather 6 (Trans4x1Widget) is the same
 * without the panel, in white.
 *
 * Design 1032 x 326: icon 264 x 264, then digits 140 x 218 with a 30 wide colon,
 * AM/PM after the minutes, and "temp  city - date" under the digits.
 * Digit styles: HTC's default italic digits, the "centered" upright set, and the
 * two Sense theme packs on the ROM.
 */
public class Clock4x1Widget extends ClockWidget {
    static final float W = 1032, H = 326;
    static final String[] STYLES = {"default", "centered", "theme1", "theme2"};

    boolean panel() {
        return true;
    }

    @Override
    boolean hasOwnSettings() {
        return true;
    }

    @Override
    String key(Context ctx, int id, Now now, Weather.Data wx) {
        return now.hour24 + ":" + now.minute + now.h24 + now.weekDate(false) + wx.stamp()
                + pref(ctx, id, "style", "default");
    }

    @Override
    RemoteViews render(Context ctx, AppWidgetManager mgr, int id, Now now, Weather.Data wx, boolean animate) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_static);
        Paper p = Paper.fit(ctx, mgr, id, W, H, 0);
        p.stage(rv, R.id.stage);
        p.place(rv, R.id.img, 0, 0, W, H);
        Bitmap b = p.bitmap(W, H);
        Canvas c = p.canvas(b, 0, 0);

        boolean light = panel() && now.day; // light panel, dark ink
        int ink = light ? 0xff4b4b4b : 0xffffffff;
        if (panel()) {
            Paper.panel(c, ctx, light ? R.drawable.fc_panel_light : R.drawable.fc_panel_dark, 0, 0, W, H);
        }
        String style = pref(ctx, id, "style", "default");
        if (res(ctx, digitName(style, 0, true, light)) == 0) {
            style = "default"; // theme pack missing from this backup
        }

        TextPaint am = Paper.font(Paper.medium, 34, ink);
        TextPaint info = Paper.font(Paper.medium, 38, ink);
        TextPaint sym = Paper.font(Paper.medium, 42, ink);
        TextPaint cf = Paper.font(Paper.medium, 22, ink);
        if (!panel()) {
            for (TextPaint t : new TextPaint[]{am, info, sym, cf}) {
                Paper.shadow(t, 5, 5, 0x4c000000);
            }
        }

        // widths, to centre the block like HTC's wrap_content background_block
        boolean single = now.singleHourDigit();
        float digitsW = (single ? 140 : 280) + 30 + 280;
        float amW = now.ampm == Now.NO_AMPM ? 0 : 8 + Paper.width(now.ampmText(), am);
        String temp = wx.hasReading() ? Weather.round(wx.temp) : null;
        String unit = wx.fahrenheit ? "F" : "C";
        String city = wx.name != null ? wx.name : ctx.getString(R.string.set_location);
        String date = now.weekDate(false);
        float infoW = (temp != null ? Paper.width(temp, info) + Paper.width("°", sym) + Paper.width(unit, cf) + 24 : 0)
                + (wx.name != null && wx.current ? 34 : 0)
                + Paper.width(city + " - " + date, info);
        float iconW = 264, gap = 30;
        float contentW = iconW + gap + Math.max(digitsW + amW, Math.min(infoW, W - iconW - gap - 40));
        float x0 = Math.max(20, (W - contentW) / 2);

        // weather icon
        if (wx.hasReading()) {
            Paper.image(c, ctx, Weather.icon(ctx, iconPrefix(ctx, style, light), wx.code), x0, 31, 264, 264, null);
        }

        // digits
        float x = x0 + iconW + gap, top = 30;
        Integer tint = light && !style.equals("default") ? ink : null;
        if (!single) {
            digit(c, ctx, style, now.hour / 10, true, light, x, top, tint);
            x += 140;
        }
        digit(c, ctx, style, now.hour % 10, true, light, x, top, tint);
        x += 140;
        Paper.image(c, ctx, res(ctx, colonName(style, light)), x, top, 30, 218, tint);
        x += 30;
        digit(c, ctx, style, now.minute / 10, false, light, x, top, tint);
        x += 140;
        digit(c, ctx, style, now.minute % 10, false, light, x, top, tint);
        x += 140;
        if (amW > 0) {
            Paper.text(c, now.ampmText(), am, x + 8, top + 218 - 11 - Paper.lineHeight(am), Paper.LEFT, 0);
        }

        // info line: 47°C  (pin) City - Thu, Mar 27
        float ix = x0 + iconW + gap, iy = top + 218 + 12, maxX = W - 20;
        if (temp != null) {
            ix += Paper.text(c, temp, info, ix, iy, Paper.LEFT, 0);
            ix += Paper.text(c, "°", sym, ix, iy - 1, Paper.LEFT, 0);
            ix += Paper.text(c, unit, cf, ix, iy + 1, Paper.LEFT, 0) + 24;
        }
        if (wx.name != null && wx.current) {
            Paper.image(c, ctx, R.drawable.fc_location, ix - 4, iy + 6, 34, 34, light ? ink : null);
            ix += 34;
        }
        Paper.text(c, city + " - " + date, info, ix, iy, Paper.LEFT, maxX - ix);

        rv.setImageViewBitmap(R.id.img, b);
        p.place(rv, R.id.hit1, x0 + iconW + gap, 0, W - (x0 + iconW + gap), iy);
        p.place(rv, R.id.hit2, 0, 0, x0 + iconW + gap, H);
        p.place(rv, R.id.hit3, x0 + iconW + gap, iy, W - (x0 + iconW + gap), H - iy);
        click(rv, R.id.hit1, alarms(ctx));
        click(rv, R.id.hit2, settings(ctx, id));
        click(rv, R.id.hit3, settings(ctx, id));
        return rv;
    }

    static int res(Context ctx, String name) {
        return ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
    }

    private static String digitName(String style, int d, boolean hour, boolean light) {
        switch (style) {
            case "centered":
                return "fc_wcc_" + d;
            case "theme1":
            case "theme2":
                return "fc_" + style + "_" + d + (hour ? "_h" : "_m");
            default:
                return "fc_wcd_" + d + (light ? "_light" : "_dark");
        }
    }

    private static String colonName(String style, boolean light) {
        switch (style) {
            case "centered":
                return "fc_wcc_colon";
            case "theme1":
            case "theme2":
                return "fc_" + style + "_point";
            default:
                return "fc_wcd_colon" + (light ? "_light" : "_dark");
        }
    }

    private static String iconPrefix(Context ctx, String style, boolean light) {
        if (light) {
            return "fc_vl_";
        }
        if (style.startsWith("theme") && res(ctx, "fc_" + style + "_wx_01") != 0) {
            return "fc_" + style + "_wx_";
        }
        return "fc_vd_";
    }

    private static void digit(Canvas c, Context ctx, String style, int d, boolean hour, boolean light,
                              float x, float y, Integer tint) {
        Paper.image(c, ctx, res(ctx, digitName(style, d, hour, light)), x, y, 140, 218, tint);
    }
}
