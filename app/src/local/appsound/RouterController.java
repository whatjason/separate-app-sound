package local.appsound;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

/**
 * Keeps the user's choices (stored in SharedPreferences) and the shell-side RouterService in
 * step: connects to Shizuku, binds the service, and re-applies routing whenever either the
 * choices or the connection change. All callbacks and listeners run on the main thread.
 */
public final class RouterController {

    public enum State {
        SHIZUKU_MISSING, SHIZUKU_STOPPED, SHIZUKU_TOO_OLD, NEEDS_PERMISSION, PERMISSION_DENIED, CONNECTING, CONNECTED
    }

    public static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    /** HyperOS's cast and device-linking service. */
    static final String XIAOMI_CAST_PACKAGE = "com.milink.service";
    private static final int PERMISSION_REQUEST = 1;
    private static final String PREF_ENABLED = "enabled";
    private static final String PREF_PACKAGES = "speaker_packages";

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Runnable> listeners = new ArrayList<>();

    private State state = State.SHIZUKU_STOPPED;
    private IRouterService service;
    private boolean binding;
    private String routingStatus = "";
    private int speakerVolume = -1;
    private volatile int pendingVolume = -1;
    private final AtomicBoolean volumeQueued = new AtomicBoolean();

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                main.post(() -> onServiceConnected(name, binder));
                return;
            }
            binding = false;
            if (binder == null || !binder.pingBinder()) {
                routingStatus = "Error: the router service didn't start";
                state = State.CONNECTING;
                notifyListeners();
                return;
            }
            service = IRouterService.Stub.asInterface(binder);
            state = State.CONNECTED;
            applyRouting();
            loadSpeakerVolume();
            notifyListeners();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                main.post(() -> onServiceDisconnected(name));
                return;
            }
            binding = false;
            service = null;
            refresh();
        }
    };

    RouterController(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences("routing", Context.MODE_PRIVATE);
    }

    void start() {
        // Shizuku can deliver these on a binder thread; the handler keeps them on the main thread.
        Shizuku.addBinderReceivedListenerSticky(this::refresh, main);
        Shizuku.addBinderDeadListener(() -> {
            service = null;
            binding = false;
            refresh();
            // Shizuku stopped; keep checking for a while so routing returns when it restarts.
            if (shouldKeepTrying()) ReconnectJobService.start(context);
        }, main);
        Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
            if (requestCode == PERMISSION_REQUEST) refresh();
        }, main);
        refresh();
    }

    /** Re-checks Shizuku and connects if possible. Safe to call any time. */
    public void refresh() {
        main.removeCallbacks(retryRefresh);
        if (service != null && service.asBinder().pingBinder()) {
            state = State.CONNECTED;
        } else {
            service = null;
            try {
                if (!Shizuku.pingBinder()) {
                    state = isShizukuInstalled() ? State.SHIZUKU_STOPPED : State.SHIZUKU_MISSING;
                } else if (Shizuku.isPreV11()) {
                    state = State.SHIZUKU_TOO_OLD;
                } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    state = Shizuku.shouldShowRequestPermissionRationale()
                            ? State.PERMISSION_DENIED : State.NEEDS_PERMISSION;
                } else {
                    state = State.CONNECTING;
                    bind();
                }
                refreshFailures = 0;
            } catch (RuntimeException e) {
                // Right after Shizuku hands over its binder, it can still reject calls ("Not an
                // attached client") until it has registered this app. Try again shortly.
                state = State.CONNECTING;
                if (++refreshFailures <= 5) main.postDelayed(retryRefresh, 1_000);
            }
        }
        notifyListeners();
    }

    private final Runnable retryRefresh = this::refresh;
    private int refreshFailures;

    /**
     * True while routing should be running but isn't, and waiting could fix it (Shizuku not
     * started yet, or still connecting). False once connected, when nothing is to be routed,
     * or when the user must act first.
     */
    public boolean shouldKeepTrying() {
        if (!isEnabled() || speakerPackages().isEmpty()) return false;
        return state == State.SHIZUKU_STOPPED || state == State.CONNECTING;
    }

    private void bind() {
        if (binding) return;
        binding = true;
        try {
            Shizuku.bindUserService(serviceArgs(), connection);
        } catch (Throwable t) {
            binding = false;
            routingStatus = "Error: couldn't start the router service: " + t;
        }
    }

    private Shizuku.UserServiceArgs serviceArgs() {
        return new Shizuku.UserServiceArgs(new ComponentName(context.getPackageName(), RouterService.class.getName()))
                .daemon(true)
                .processNameSuffix("router")
                .debuggable(false)
                .version(serviceVersion());
    }

    /** Changes on every install, so Shizuku replaces a running service left over from an older build. */
    private int serviceVersion() {
        try {
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            return (int) (updated / 1000 % Integer.MAX_VALUE);
        } catch (PackageManager.NameNotFoundException e) {
            return 1;
        }
    }

    public void requestPermission() {
        if (Shizuku.pingBinder()) Shizuku.requestPermission(PERMISSION_REQUEST);
    }

    public boolean isShizukuInstalled() {
        return isInstalled(SHIZUKU_PACKAGE);
    }

    private boolean isInstalled(String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    // ---- choices -------------------------------------------------------------------------

    public boolean isEnabled() {
        return prefs.getBoolean(PREF_ENABLED, true);
    }

    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(PREF_ENABLED, enabled).apply();
        applyRouting();
    }

    public Set<String> speakerPackages() {
        return new HashSet<>(prefs.getStringSet(PREF_PACKAGES, new HashSet<>()));
    }

    public void setSpeakerPackage(String packageName, boolean onSpeaker) {
        Set<String> set = speakerPackages();
        if (onSpeaker) set.add(packageName); else set.remove(packageName);
        prefs.edit().putStringSet(PREF_PACKAGES, set).apply();
        applyRouting();
    }

    private int[] speakerUids() {
        Set<Integer> uids = new LinkedHashSet<>();
        PackageManager pm = context.getPackageManager();
        for (String pkg : speakerPackages()) {
            try {
                uids.add(pm.getApplicationInfo(pkg, 0).uid);
            } catch (PackageManager.NameNotFoundException ignored) {
                // uninstalled since it was chosen
            }
        }
        int[] out = new int[uids.size()];
        int i = 0;
        for (int uid : uids) out[i++] = uid;
        return out;
    }

    // ---- talking to the service ----------------------------------------------------------

    private void applyRouting() {
        IRouterService s = service;
        if (s == null) return;
        int[] uids = isEnabled() ? speakerUids() : new int[0];
        worker.execute(() -> {
            String result;
            try {
                result = s.applyRouting(uids);
            } catch (RemoteException e) {
                result = "Error: lost the connection to the router service";
            }
            String r = result;
            main.post(() -> {
                routingStatus = r;
                notifyListeners();
            });
        });
    }

    /** True when the fix for HyperOS pausing apps applies: routing is running on a Xiaomi phone. */
    public boolean canResetXiaomiCast() {
        return state == State.CONNECTED && isEnabled() && !speakerPackages().isEmpty()
                && isInstalled(XIAOMI_CAST_PACKAGE);
    }

    /** Runs the fix and passes null, or an error message, to {@code done} on the main thread. */
    public void resetXiaomiCast(Consumer<String> done) {
        IRouterService s = service;
        if (s == null) return;
        worker.execute(() -> {
            String result;
            try {
                result = s.resetXiaomiCast();
            } catch (RemoteException e) {
                result = "Error: lost the connection to the router service";
            }
            String r = result;
            main.post(() -> done.accept(r));
        });
    }

    public void loadSpeakerVolume() {
        IRouterService s = service;
        if (s == null) return;
        worker.execute(() -> {
            int v;
            try {
                v = s.getSpeakerVolume();
            } catch (RemoteException e) {
                v = -1;
            }
            int vol = v;
            main.post(() -> {
                speakerVolume = vol;
                notifyListeners();
            });
        });
    }

    /** Coalesces rapid slider changes: at most one call is queued, and it sends the latest value. */
    public void setSpeakerVolume(int percent) {
        speakerVolume = percent;
        pendingVolume = percent;
        IRouterService s = service;
        if (s == null || !volumeQueued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            volumeQueued.set(false);
            try {
                String err = s.setSpeakerVolume(pendingVolume);
                if (err != null) main.post(() -> {
                    routingStatus = err;
                    notifyListeners();
                });
            } catch (RemoteException ignored) {
                // the disconnect callback updates the state
            }
        });
    }

    // ---- state for the UI ----------------------------------------------------------------

    public State state() {
        return state;
    }

    /** What the service last reported, e.g. "2 apps play on the phone speaker" or an "Error: ..." line. */
    public String routingStatus() {
        return routingStatus;
    }

    /** Phone speaker music volume, 0-100, or -1 if unknown. */
    public int speakerVolume() {
        return speakerVolume;
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private void notifyListeners() {
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }
}
