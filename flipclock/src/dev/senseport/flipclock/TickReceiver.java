package dev.senseport.flipclock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Minute ticks, plus the system events that change what the clocks show. */
public class TickReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (ClockWidget.ACTION_TICK.equals(a)) {
            ClockWidget.updateAll(ctx, true, false);
            return;
        }
        // boot, app update, time / time zone / locale change
        ClockWidget.updateAll(ctx, true, true);
        if (!ClockWidget.anyWidgets(ctx)) {
            return;
        }
        WeatherJob.schedule(ctx);
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            PendingResult r = goAsync();
            new Thread(() -> {
                try {
                    Weather.fetch(ctx);
                    ClockWidget.updateAll(ctx, false, true);
                } catch (Exception ignored) {
                    // the periodic job retries
                } finally {
                    r.finish();
                }
            }, "weather").start();
        }
    }
}
