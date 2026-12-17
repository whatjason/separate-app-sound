package local.appsound;

import android.media.AudioDeviceInfo;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import router.AudioRouting;
import router.FocusManager;

/**
 * Runs in a separate process that Shizuku starts as the ADB shell user (uid 2000), which is
 * what lets it register audio policies. Started as a daemon, so it (and the routing) keeps
 * running when the app is closed; it stops when Shizuku stops or the phone reboots.
 *
 * While routing is on it holds two policies: the routing mix (re-registered whenever the app
 * list changes) and a {@link FocusManager}, which keeps apps on different outputs from pausing
 * each other. When routing goes off, both are removed and Android's own focus handling returns.
 */
public class RouterService extends IRouterService.Stub {

    private static final String TAG = "SAS-Router";

    private final HandlerThread policyThread = new HandlerThread("policy-callbacks");
    private Object audioService;
    private Object policy;
    private FocusManager focus;
    private int[] uids = new int[0];

    public RouterService() {
        policyThread.start();
        // Earlier versions switched Android's global multi audio focus on for good. The focus
        // manager replaces it, so keep the saved setting off (it takes effect at the next boot).
        AudioRouting.persistMultiAudioFocusOff();
    }

    private Object audio() throws Exception {
        if (audioService == null) audioService = AudioRouting.getAudioService();
        return audioService;
    }

    @Override
    public synchronized void destroy() {
        stopFocus();
        if (policy != null) {
            try {
                AudioRouting.unregister(audio(), policy);
            } catch (Exception ignored) {
                // exiting anyway; AudioService drops the policy when this process dies
            }
        }
        System.exit(0);
    }

    @Override
    public synchronized String applyRouting(int[] newUids) {
        try {
            if (policy != null) {
                AudioRouting.unregister(audio(), policy);
                policy = null;
            }
            uids = newUids == null ? new int[0] : newUids.clone();
            if (uids.length == 0) {
                stopFocus();
                return "Routing is off";
            }

            List<Integer> list = new ArrayList<>();
            for (int uid : uids) list.add(uid);
            AudioDeviceInfo speaker = AudioRouting.pickDevice(AudioRouting.getOutputDevices(), "speaker");
            Object p = AudioRouting.buildPolicy(list, speaker, policyThread.getLooper());
            AudioRouting.register(audio(), p);
            policy = p;

            String focusNote = startFocus(list);
            String status = uids.length == 1
                    ? "1 app plays on the phone speaker"
                    : uids.length + " apps play on the phone speaker";
            return focusNote == null ? status : status + " (" + focusNote + ")";
        } catch (Throwable t) {
            uids = new int[0];
            stopFocus();
            return "Error: " + AudioRouting.unwrap(t);
        }
    }

    /** Returns null on success, otherwise a short note for the status line. */
    private String startFocus(List<Integer> speakerUids) {
        try {
            if (focus == null) {
                FocusManager f = new FocusManager(audio(), policyThread.getLooper());
                f.start();
                focus = f;
            }
            focus.setSpeakerUids(speakerUids);
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "focus manager didn't start", AudioRouting.unwrap(t));
            focus = null;
            return "apps may pause each other";
        }
    }

    private void stopFocus() {
        if (focus != null) {
            focus.stop();
            focus = null;
        }
    }

    @Override
    public synchronized int[] getRoutedUids() {
        return uids.clone();
    }

    @Override
    public int getSpeakerVolume() {
        try {
            AudioDeviceInfo speaker = AudioRouting.pickDevice(AudioRouting.getOutputDevices(), "speaker");
            return AudioRouting.getDeviceMusicVolume(audio(), speaker);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public String setSpeakerVolume(int percent) {
        try {
            AudioDeviceInfo speaker = AudioRouting.pickDevice(AudioRouting.getOutputDevices(), "speaker");
            AudioRouting.setDeviceMusicVolume(audio(), speaker, percent);
            return null;
        } catch (Throwable t) {
            return "Error: " + AudioRouting.unwrap(t);
        }
    }

    @Override
    public int getUid() {
        return Process.myUid();
    }
}
