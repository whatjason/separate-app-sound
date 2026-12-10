package local.appsound;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/**
 * Brings routing back after Shizuku (re)starts, without the app being opened.
 *
 * Shizuku hands its binder to a client app when that app's process becomes active, but on
 * HyperOS it doesn't reach the app when the Shizuku server itself starts. So the app wakes itself:
 * a short chain of one-off jobs after boot (and after updates), restarted whenever Wireless
 * debugging is switched on, which is what starting Shizuku without a PC needs. Each job only
 * makes the process active and checks; the chain stops once routing is restored, or when there
 * is nothing to restore or the user must act (for example, Shizuku access not granted).
 */
public class ReconnectJobService extends JobService {

    private static final int JOB_RETRY = 1;
    private static final int JOB_ADB_WIFI = 2;
    private static final long RETRY_INTERVAL_MS = 30_000;
    private static final int MAX_ATTEMPTS = 30; // about 15 minutes of checks
    private static final long CHECK_DELAY_MS = 5_000;
    private static final String PREF_ATTEMPTS = "reconnect_attempts";

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Starts a fresh chain of checks. */
    static void start(Context context) {
        prefs(context).edit().putInt(PREF_ATTEMPTS, 0).apply();
        scheduleRetry(context, CHECK_DELAY_MS);
        ensureAdbWifiTrigger(context);
    }

    /** A content-trigger job fires once, so it is re-armed every time the app starts or it fires. */
    static void ensureAdbWifiTrigger(Context context) {
        JobInfo job = new JobInfo.Builder(JOB_ADB_WIFI, new ComponentName(context, ReconnectJobService.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(
                        Settings.Global.getUriFor("adb_wifi_enabled"), 0))
                .setTriggerContentUpdateDelay(1_000)
                .setTriggerContentMaxDelay(5_000)
                .build();
        context.getSystemService(JobScheduler.class).schedule(job);
    }

    private static void scheduleRetry(Context context, long delayMs) {
        JobInfo job = new JobInfo.Builder(JOB_RETRY, new ComponentName(context, ReconnectJobService.class))
                .setMinimumLatency(delayMs)
                .setOverrideDeadline(delayMs + RETRY_INTERVAL_MS)
                .build();
        context.getSystemService(JobScheduler.class).schedule(job);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("reconnect", Context.MODE_PRIVATE);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (params.getJobId() == JOB_ADB_WIFI) {
            ensureAdbWifiTrigger(this);
            prefs(this).edit().putInt(PREF_ATTEMPTS, 0).apply();
        }
        RouterController controller = ((App) getApplication()).controller();
        controller.refresh();

        // Give Shizuku a moment to hand over its binder now that the process is active.
        handler.postDelayed(() -> {
            if (controller.shouldKeepTrying()) {
                int attempts = prefs(this).getInt(PREF_ATTEMPTS, 0) + 1;
                prefs(this).edit().putInt(PREF_ATTEMPTS, attempts).apply();
                if (attempts < MAX_ATTEMPTS) scheduleRetry(this, RETRY_INTERVAL_MS);
            }
            jobFinished(params, false);
        }, CHECK_DELAY_MS);
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        handler.removeCallbacksAndMessages(null);
        return false;
    }
}
