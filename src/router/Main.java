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
 *   router.Main class <framework class name>
 *   router.Main shizuku-clients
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

            case "class": {
                // Debug aid: list a framework class's declared constructors and methods.
                Class<?> c = Class.forName(args[1]);
                System.out.println(c + " extends " + c.getSuperclass() + " modifiers=" + java.lang.reflect.Modifier.toString(c.getModifiers()));
                for (java.lang.reflect.Constructor<?> k : c.getDeclaredConstructors()) System.out.println("  " + k);
                for (Method m : c.getDeclaredMethods()) System.out.println("  " + m);
                System.exit(0);
                return;
            }

            case "shizuku-clients": {
                // Debug aid: the installed-package scan Shizuku's server does (as shell) to find
                // its client apps: packages requesting its API_V23 permission.
                Object pm = Class.forName("android.content.pm.IPackageManager$Stub").getMethod("asInterface", android.os.IBinder.class)
                        .invoke(null, Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "package"));
                long flags = android.content.pm.PackageManager.GET_PERMISSIONS | android.content.pm.PackageManager.GET_META_DATA;
                Object slice = pm.getClass().getMethod("getInstalledPackages", long.class, int.class).invoke(pm, flags, 0);
                @SuppressWarnings("unchecked")
                java.util.List<android.content.pm.PackageInfo> pkgs =
                        (java.util.List<android.content.pm.PackageInfo>) slice.getClass().getMethod("getList").invoke(slice);
                System.out.println("Installed packages seen as shell: " + pkgs.size());
                for (android.content.pm.PackageInfo pi : pkgs) {
                    boolean requests = pi.requestedPermissions != null
                            && java.util.Arrays.asList(pi.requestedPermissions).contains("moe.shizuku.manager.permission.API_V23");
                    boolean meta = pi.applicationInfo != null && pi.applicationInfo.metaData != null
                            && pi.applicationInfo.metaData.getBoolean("moe.shizuku.client.V3_SUPPORT", false);
                    if (requests || meta || pi.packageName.contains("appsound") || pi.packageName.contains("shizuku")) {
                        System.out.println("  " + pi.packageName + " requestsApiV23=" + requests + " v3Meta=" + meta
                                + " requested=" + (pi.requestedPermissions == null ? "null" : java.util.Arrays.toString(pi.requestedPermissions)));
                    }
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

        // Keep the routed apps and the rest from pausing each other (see FocusManager).
        FocusManager focus = new FocusManager(audioService, null);
        try {
            focus.setSpeakerUids(uids);
            focus.start();
            System.out.println("Focus manager registered");
        } catch (Throwable t) {
            System.out.println("Focus manager didn't start, apps may pause each other: " + AudioRouting.unwrap(t));
        }

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            focus.stop();
            System.out.println(AudioRouting.unregister(audioService, policy));
        }));
        System.out.println("Routing active. Kill this process to restore normal routing.");
        Looper.loop();
    }

    private Main() {}
}
