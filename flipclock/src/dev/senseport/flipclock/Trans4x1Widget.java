package dev.senseport.flipclock;

/** Clock Weather 6: the 4x1 clock without its panel (HTC weather_trans_clock_4x1). */
public class Trans4x1Widget extends Clock4x1Widget {
    @Override
    boolean panel() {
        return false;
    }
}
