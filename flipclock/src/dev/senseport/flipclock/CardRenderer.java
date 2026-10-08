package dev.senseport.flipclock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The two moving halves of a flip card, as in HTC's specific_weather_clock_4x2_digital_body.
 *
 * Card ("tab") coordinates, xxhdpi px: the card is 492 x 536 and hinges at y = 259.
 * Upper half (UpContainer, 492 x 259): flap at (6, 37), digits at y = 104.
 * Lower half (DownContainer, 492 x 277): flap at (6, 0), digits at y = -156, AM/PM at (36, 111).
 * Digits are 220 x 322: tens at x = 29, units at x = 245, a lone hour digit at x = 149.
 */
final class CardRenderer {
    static final int W = 492, TOP_H = 259, BOT_H = 277;

    private static final int[] DIGITS = {
            R.drawable.fc_digit_0, R.drawable.fc_digit_1, R.drawable.fc_digit_2,
            R.drawable.fc_digit_3, R.drawable.fc_digit_4, R.drawable.fc_digit_5,
            R.drawable.fc_digit_6, R.drawable.fc_digit_7, R.drawable.fc_digit_8,
            R.drawable.fc_digit_9,
    };

    private static CardRenderer sInstance;

    private final Context ctx;
    private final float scale; // device px per design px
    /** Recent halves, so an unchanged card reuses one bitmap (RemoteViews dedups it). */
    private final Map<String, Bitmap> cache = new LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
            return size() > 8;
        }
    };

    static synchronized CardRenderer get(Context ctx, float scale) {
        scale = Math.round(scale * 50) / 50f; // don't redraw for tiny size changes
        if (sInstance == null || sInstance.scale != scale) {
            sInstance = new CardRenderer(ctx.getApplicationContext(), scale);
        }
        return sInstance;
    }

    private CardRenderer(Context ctx, float scale) {
        this.ctx = ctx;
        this.scale = scale;
    }

    /** value 0..99; single = draw one centred digit (12-hour clock, hours 1-9). */
    synchronized Bitmap top(int value, boolean single) {
        return half(true, value, single, Now.NO_AMPM);
    }

    synchronized Bitmap bottom(int value, boolean single, int ampm) {
        return half(false, value, single, ampm);
    }

    private Bitmap half(boolean upper, int value, boolean single, int ampm) {
        String key = (upper ? "t" : "b") + value + (single ? "s" : "") + "/" + ampm;
        Bitmap b = cache.get(key);
        if (b != null) {
            return b;
        }
        int h = upper ? TOP_H : BOT_H;
        b = Bitmap.createBitmap(Math.max(1, Math.round(W * scale)), Math.max(1, Math.round(h * scale)),
                Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(scale, scale);
        c.clipRect(0, 0, W, h);

        Paper.image(c, ctx, upper ? R.drawable.fc_tab_up : R.drawable.fc_tab_down, 6, upper ? 37 : 0);
        float y = upper ? 104 : -156;
        if (single) {
            Paper.image(c, ctx, DIGITS[value % 10], 149, y);
        } else {
            Paper.image(c, ctx, DIGITS[(value / 10) % 10], 29, y);
            Paper.image(c, ctx, DIGITS[value % 10], 245, y);
        }
        if (!upper && ampm != Now.NO_AMPM) {
            Paper.image(c, ctx, ampm == Now.AM ? R.drawable.fc_am : R.drawable.fc_pm, 36, 111);
        }
        cache.put(key, b);
        return b;
    }
}
