package dev.senseport.flipclock;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Refreshes the weather every 30 minutes while a network is available. */
public class WeatherJob extends JobService {
    private static final int ID = 1;
    private static final long PERIOD = 30 * 60 * 1000L;

    static void schedule(Context ctx) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js.getPendingJob(ID) != null) {
            return;
        }
        js.schedule(new JobInfo.Builder(ID, new ComponentName(ctx, WeatherJob.class))
                .setPeriodic(PERIOD)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
    }

    static void cancel(Context ctx) {
        ctx.getSystemService(JobScheduler.class).cancel(ID);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean retry = false;
            try {
                Weather.fetch(this);
                ClockWidget.updateAll(this, false, true);
            } catch (Exception e) {
                retry = true;
            }
            jobFinished(params, retry);
        }, "weather").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
