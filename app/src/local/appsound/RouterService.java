package local.appsound;

import android.media.AudioDeviceInfo;
import android.os.HandlerThread;
import android.os.Process;

import java.util.ArrayList;
import java.util.List;

import router.AudioRouting;

/**
 * Runs in a separate process that Shizuku starts as the ADB shell user (uid 2000), which is
 * what lets it register audio policies. Started as a daemon, so it (and the routing) keeps
 * running when the app is closed; it stops when Shizuku stops or the phone reboots.
 */
public class RouterService extends IRouterService.Stub {

    private final HandlerThread policyThread = new HandlerThread("policy-callbacks");
    private Object audioService;
    private Object policy;
    private int[] uids = new int[0];

    public RouterService() {
        policyThread.start();
    }

    private Object audio() throws Exception {
        if (audioService == null) audioService = AudioRouting.getAudioService();
        return audioService;
    }

    @Override
    public synchronized void destroy() {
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
            if (uids.length == 0) return "Routing is off";

            List<Integer> list = new ArrayList<>();
            for (int uid : uids) list.add(uid);
            AudioDeviceInfo speaker = AudioRouting.pickDevice(AudioRouting.getOutputDevices(), "speaker");
            Object p = AudioRouting.buildPolicy(list, speaker, policyThread.getLooper());
            AudioRouting.register(audio(), p);
            policy = p;
            return uids.length == 1
                    ? "1 app plays on the phone speaker"
                    : uids.length + " apps play on the phone speaker";
        } catch (Throwable t) {
            uids = new int[0];
            return "Error: " + AudioRouting.unwrap(t);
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
