package com.needsleep.robloxintel;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Hourly background refresh so the widget stays current without taps. */
public class RefreshJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean retry = false;
            try {
                Store.download(getApplicationContext());
            } catch (Exception e) {
                retry = true;
            }
            try {
                AppStore.download(getApplicationContext());
                Alerts.check(getApplicationContext(), AppStore.load(getApplicationContext()));
            } catch (Exception e) {
                retry = true;
            }
            IntelWidget.render(getApplicationContext(), false);
            jobFinished(params, retry);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
