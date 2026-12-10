package router;

import android.media.AudioDeviceInfo;
import android.os.Looper;
import android.os.Process;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Command-line front end for {@link AudioRouting}, run as the ADB shell user via app_process
 * (see route.ps1). The Android app does the same through a Shizuku user service.
 *
 * The routing policy lives exactly as long as this process: when it exits or is killed,
 * AudioService notices the binder death and unregisters it, so routing returns to normal.
 *
 * Usage:
 *   router.Main devices
 *   router.Main speaker|bt <uid> [<uid> ...]
 *   router.Main volume speaker|bt [percent]
 *   router.Main methods [name filter]
 */
public final class Main {

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {
            Throwable cause = AudioRouting.unwrap(t);
            System.out.println("FAILED: " + cause);
            cause.printStackTrace(System.out);
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Throwable {
        if (args.length == 0) {
            System.out.println("usage: devices | speaker|bt <uid> [<uid> ...] | volume speaker|bt [percent] | methods [filter]");
            System.exit(2);
        }

        System.out.println("approuter running as uid " + Process.myUid() + ", pid " + Process.myPid());
        AudioDeviceInfo[] outputs = AudioRouting.getOutputDevices();

        switch (args[0]) {
            case "devices":
                for (AudioDeviceInfo d : outputs) System.out.println("  " + AudioRouting.describe(d));
                System.exit(0); // binder threads would otherwise keep app_process alive
                return;

            case "methods": {
                // Debug aid: list IAudioService methods whose name contains the given text.
                String filter = args.length > 1 ? args[1].toLowerCase() : "";
                for (Method m : Class.forName("android.media.IAudioService").getMethods()) {
                    if (m.getName().toLowerCase().contains(filter)) System.out.println("  " + AudioRouting.signature(m));
                }
                System.exit(0);
                return;
            }

            case "volume": {
                if (args.length < 2) throw new IllegalArgumentException("usage: volume speaker|bt [percent]");
                AudioDeviceInfo device = AudioRouting.pickDevice(outputs, args[1]);
                Object svc = AudioRouting.getAudioService();
                if (args.length > 2) AudioRouting.setDeviceMusicVolume(svc, device, Integer.parseInt(args[2]));
                System.out.println(args[1] + " music volume: " + AudioRouting.getDeviceMusicVolume(svc, device) + "%");
                System.exit(0);
                return;
            }

            default:
                route(args, outputs);
        }
    }

    private static void route(String[] args, AudioDeviceInfo[] outputs) throws Throwable {
        String target = args[0];
        List<Integer> uids = new ArrayList<>();
        for (int i = 1; i < args.length; i++) uids.add(Integer.parseInt(args[i]));
        if (uids.isEmpty()) throw new IllegalArgumentException("no app UIDs given");

        AudioDeviceInfo device = AudioRouting.pickDevice(outputs, target);
        System.out.println("Target device: " + AudioRouting.describe(device));
        System.out.println("App UIDs: " + uids);
        System.out.println("Found " + AudioRouting.signature(AudioRouting.findRegisterMethod()));

        // AudioPolicy wants a looper for its callback handler.
        Looper.prepareMainLooper();

        Object policy = AudioRouting.buildPolicy(uids, device, null);
        Object audioService = AudioRouting.getAudioService();
        String regId = AudioRouting.register(audioService, policy);
        System.out.println("REGISTERED policy id=" + regId);

        Runtime.getRuntime().addShutdownHook(new Thread(
                () -> System.out.println(AudioRouting.unregister(audioService, policy))));
        System.out.println("Routing active. Kill this process to restore normal routing.");
        Looper.loop();
    }

    private Main() {}
}
