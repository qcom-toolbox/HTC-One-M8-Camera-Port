package dev.senseport.flipclock;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.widget.RemoteViews;

/**
 * Lays a widget out the way HTC did: every widget is designed on a fixed canvas
 * in HTC's xxhdpi pixels (the numbers in the stock layouts), and the whole canvas
 * is scaled uniformly to the cells the launcher gives us.
 *
 * Text and static artwork are painted into bitmaps at the device's real pixel
 * density with Sense's fonts (Roboto from the stock ROM), so they look the same on
 * any phone, whatever its system font.
 */
final class Paper {
    static final int LEFT = -1, CENTER = 0, RIGHT = 1;
    private static final int DP = TypedValue.COMPLEX_UNIT_DIP;

    static Typeface light, regular, medium, condensed, condensedBold;
    private static final LruCache<Integer, Bitmap> sImages = new LruCache<Integer, Bitmap>(24 << 20) {
        @Override
        protected int sizeOf(Integer key, Bitmap b) {
            return b.getAllocationByteCount();
        }
    };

    final Context ctx;
    final float dw, dh;  // design size, HTC px
    final float u;       // dp per design px
    final float px;      // device px per design px

    private Paper(Context ctx, float dw, float dh, float u) {
        this.ctx = ctx;
        this.dw = dw;
        this.dh = dh;
        this.u = u;
        this.px = u * ctx.getResources().getDisplayMetrics().density;
    }

    /** Fit a dw x dh design into the widget's cells. maxPx caps device px per design px. */
    /** Widget size used instead of the launcher's (the in-app preview). */
    static Bundle sizeOverride;

    static Paper fit(Context ctx, AppWidgetManager mgr, int id, float dw, float dh, float maxPx) {
        fonts(ctx);
        Bundle o = sizeOverride != null ? sizeOverride : mgr.getAppWidgetOptions(id);
        float w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
        float h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
        if (w <= 0) w = dw / 3;
        if (h <= 0) h = dh / 3;
        float u = Math.min(w / dw, h / dh);
        if (maxPx > 0) {
            u = Math.min(u, maxPx / ctx.getResources().getDisplayMetrics().density);
        }
        return new Paper(ctx, dw, dh, u);
    }

    static synchronized void fonts(Context ctx) {
        if (light != null) {
            return;
        }
        light = font(ctx, "Roboto-Light.ttf", "sans-serif-light");
        regular = font(ctx, "Roboto-Regular.ttf", "sans-serif");
        medium = font(ctx, "Roboto-Medium.ttf", "sans-serif-medium");
        condensed = font(ctx, "RobotoCondensed-Regular.ttf", "sans-serif-condensed");
        condensedBold = font(ctx, "RobotoCondensed-Bold.ttf", "sans-serif-condensed");
    }

    private static Typeface font(Context ctx, String asset, String fallback) {
        try {
            return Typeface.createFromAsset(ctx.getAssets(), "fonts/" + asset);
        } catch (RuntimeException e) {
            return Typeface.create(fallback, Typeface.NORMAL);
        }
    }

    // ------------------------------------------------------------------ //
    // RemoteViews placement

    void stage(RemoteViews rv, int stageId) {
        rv.setViewLayoutWidth(stageId, dw * u, DP);
        rv.setViewLayoutHeight(stageId, dh * u, DP);
    }

    void place(RemoteViews rv, int id, float x, float y, float w, float h) {
        rv.setViewLayoutMargin(id, RemoteViews.MARGIN_LEFT, x * u, DP);
        rv.setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, y * u, DP);
        rv.setViewLayoutWidth(id, w * u, DP);
        rv.setViewLayoutHeight(id, h * u, DP);
    }

    // ------------------------------------------------------------------ //
    // Painting

    /** A device-resolution bitmap for a w x h design region, and a canvas in design px. */
    Bitmap bitmap(float w, float h) {
        return Bitmap.createBitmap(Math.max(1, Math.round(w * px)), Math.max(1, Math.round(h * px)),
                Bitmap.Config.ARGB_8888);
    }

    Canvas canvas(Bitmap b, float originX, float originY) {
        Canvas c = new Canvas(b);
        c.scale(px, px);
        c.translate(-originX, -originY);
        return c;
    }

    /** Artwork at its native (xxhdpi) pixel size. */
    static Bitmap image(Context ctx, int id) {
        Bitmap b = sImages.get(id);
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            b = BitmapFactory.decodeResource(ctx.getResources(), id, o);
            sImages.put(id, b);
        }
        return b;
    }

    private static final Paint IMG = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);

    static void image(Canvas c, Context ctx, int id, float x, float y, float w, float h, Integer tint) {
        Bitmap b = image(ctx, id);
        Paint p = IMG;
        if (tint != null) {
            p = new Paint(IMG);
            ColorFilter cf = new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN);
            p.setColorFilter(cf);
        }
        c.save();
        c.translate(x, y);
        c.scale(w / b.getWidth(), h / b.getHeight());
        c.drawBitmap(b, 0, 0, p);
        c.restore();
    }

    static void image(Canvas c, Context ctx, int id, float x, float y) {
        Bitmap b = image(ctx, id);
        image(c, ctx, id, x, y, b.getWidth(), b.getHeight(), null);
    }

    /**
     * HTC's common_panel_light / _dark (36 x 36, stretchable between px 17 and 19 on
     * both axes) stretched over a design rect. The build copies them as plain PNGs,
     * so the 9-slice is done here.
     */
    static void panel(Canvas c, Context ctx, int id, float x, float y, float w, float h) {
        Bitmap b = image(ctx, id);
        int a = 17, z = 19, n = b.getWidth();
        int[] sx = {0, a, z, n}, sy = {0, a, z, b.getHeight()};
        float[] dx = {x, x + a, x + w - (n - z), x + w};
        float[] dy = {y, y + a, y + h - (b.getHeight() - z), y + h};
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                c.drawBitmap(b, new android.graphics.Rect(sx[i], sy[j], sx[i + 1], sy[j + 1]),
                        new android.graphics.RectF(dx[i], dy[j], dx[i + 1], dy[j + 1]), IMG);
            }
        }
    }

    // ------------------------------------------------------------------ //
    // Text (HTC TextViews use includeFontPadding=false: "top" is the ascent line)

    static TextPaint font(Typeface tf, float size, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setColor(color);
        return p;
    }

    static TextPaint shadow(TextPaint p, float radius, float dy, int color) {
        p.setShadowLayer(radius, 0, dy, color);
        return p;
    }

    /** Draws s with its ascent line at top; returns the drawn width. */
    static float text(Canvas c, CharSequence s, TextPaint p, float x, float top, int align, float maxW) {
        if (s == null) {
            return 0;
        }
        if (maxW > 0) {
            s = TextUtils.ellipsize(s, p, maxW, TextUtils.TruncateAt.END);
        }
        String str = s.toString();
        float w = p.measureText(str);
        float left = align == LEFT ? x : align == CENTER ? x - w / 2 : x - w;
        c.drawText(str, left, top - p.ascent(), p);
        return w;
    }

    static float width(CharSequence s, TextPaint p) {
        return s == null ? 0 : p.measureText(s.toString());
    }

    static float lineHeight(TextPaint p) {
        return p.descent() - p.ascent();
    }
}
