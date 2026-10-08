package dev.senseport.flipclock;

import android.content.Context;
import android.text.format.DateFormat;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/** The time as HTC's widgets show it. */
final class Now {
    static final int NO_AMPM = -1, AM = 0, PM = 1;

    final Calendar cal;
    final boolean h24;
    final int hour24, hour, minute, ampm;
    /** Day artwork from 6:00 to 18:00, night artwork otherwise (HTC's *_day / *_night). */
    final boolean day;

    Now(Context ctx, TimeZone tz) {
        cal = tz == null ? Calendar.getInstance() : Calendar.getInstance(tz);
        h24 = DateFormat.is24HourFormat(ctx);
        hour24 = cal.get(Calendar.HOUR_OF_DAY);
        hour = h24 ? hour24 : (hour24 % 12 == 0 ? 12 : hour24 % 12);
        minute = cal.get(Calendar.MINUTE);
        ampm = h24 ? NO_AMPM : (hour24 < 12 ? AM : PM);
        day = hour24 >= 6 && hour24 < 18;
    }

    /** 12-hour clocks show 9:05, not 09:05. */
    boolean singleHourDigit() {
        return !h24 && hour < 10;
    }

    String ampmText() {
        return ampm == NO_AMPM ? "" : ampm == AM ? "AM" : "PM";
    }

    String date(String skeleton, boolean upper) {
        Locale l = Locale.getDefault();
        String pattern = DateFormat.getBestDateTimePattern(l, skeleton);
        android.icu.text.SimpleDateFormat f = new android.icu.text.SimpleDateFormat(pattern, l);
        f.setTimeZone(android.icu.util.TimeZone.getTimeZone(cal.getTimeZone().getID()));
        String s = f.format(cal.getTime());
        return upper ? s.toUpperCase(l) : s;
    }

    /** "THU, MAR 27" */
    String weekDate(boolean upper) {
        return date("EEEMMMd", upper);
    }
}
