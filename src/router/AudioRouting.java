package router;

import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Per-app audio routing through a dynamic AudioPolicy, usable by any process running as the
 * ADB shell user (uid 2000, which holds MODIFY_AUDIO_ROUTING): the command-line router
 * ({@link Main}) and the app's Shizuku user service both build on this.
 *
 * Almost everything here is @SystemApi or hidden, hence the reflection.
 */
public final class AudioRouting {

    public static final String SHELL_PACKAGE = "com.android.shell";

    // ---- devices -------------------------------------------------------------------------

    public static AudioDeviceInfo[] getOutputDevices() throws Exception {
        Method m = AudioManager.class.getDeclaredMethod("getDevicesStatic", int.class);
        m.setAccessible(true);
        return (AudioDeviceInfo[]) m.invoke(null, AudioManager.GET_DEVICES_OUTPUTS);
    }

    /** target is "speaker" or "bt". */
    public static AudioDeviceInfo pickDevice(AudioDeviceInfo[] outputs, String target) {
        int[] preference;
        switch (target) {
            case "speaker":
                preference = new int[] {AudioDeviceInfo.TYPE_BUILTIN_SPEAKER};
                break;
            case "bt":
                preference = new int[] {
                        AudioDeviceInfo.TYPE_BLE_HEADSET,
                        AudioDeviceInfo.TYPE_BLE_SPEAKER,
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                };
                break;
            default:
                throw new IllegalArgumentException("target must be 'speaker' or 'bt', got " + target);
        }
        for (int type : preference) {
            for (AudioDeviceInfo d : outputs) if (d.getType() == type) return d;
        }
        StringBuilder sb = new StringBuilder("no '" + target + "' output device available. Outputs:");
        for (AudioDeviceInfo d : outputs) sb.append("\n  ").append(describe(d));
        throw new IllegalStateException(sb.toString());
    }

    public static String describe(AudioDeviceInfo d) {
        return "id=" + d.getId() + " type=" + d.getType() + " name='" + d.getProductName()
                + "' address='" + d.getAddress() + "'";
    }

    // ---- policy --------------------------------------------------------------------------

    /**
     * One RENDER mix whose rule matches the given app UIDs, pointed at {@code device}. Audio from
     * every other app keeps following normal routing. {@code looper} runs the policy's callbacks;
     * pass null to use the main looper.
     */
    public static Object buildPolicy(List<Integer> uids, AudioDeviceInfo device, Looper looper) throws Exception {
        Class<?> ruleC = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderC = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Class<?> mixC = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderC = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Class<?> policyBuilderC = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");

        int ruleMatchUid = ruleC.getField("RULE_MATCH_UID").getInt(null);
        int routeRender = mixC.getField("ROUTE_FLAG_RENDER").getInt(null);

        // Rules of the same type are OR'd, so one mix can match several apps.
        Object rb = ruleBuilderC.getConstructor().newInstance();
        Method addMixRule = ruleBuilderC.getMethod("addMixRule", int.class, Object.class);
        for (int uid : uids) addMixRule.invoke(rb, ruleMatchUid, Integer.valueOf(uid));
        Object rule = ruleBuilderC.getMethod("build").invoke(rb);

        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build();

        Object mb = mixBuilderC.getConstructor(ruleC).newInstance(rule);
        mixBuilderC.getMethod("setFormat", AudioFormat.class).invoke(mb, format);
        mixBuilderC.getMethod("setRouteFlags", int.class).invoke(mb, routeRender);
        mixBuilderC.getMethod("setDevice", AudioDeviceInfo.class).invoke(mb, device);
        Object mix = mixBuilderC.getMethod("build").invoke(mb);

        // No Context in a shell process; AudioPolicy tolerates null here.
        Object pb = policyBuilderC.getConstructor(android.content.Context.class).newInstance((Object) null);
        policyBuilderC.getMethod("addMix", mixC).invoke(pb, mix);
        if (looper != null) policyBuilderC.getMethod("setLooper", Looper.class).invoke(pb, looper);
        return policyBuilderC.getMethod("build").invoke(pb);
    }

    public static Object getAudioService() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "audio");
        if (binder == null) throw new IllegalStateException("audio service not found");
        Class<?> stub = Class.forName("android.media.IAudioService$Stub");
        return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    /** The IAudioService.registerAudioPolicy method this Android release has. */
    public static Method findRegisterMethod() throws Exception {
        for (Method m : Class.forName("android.media.IAudioService").getMethods()) {
            if (m.getName().equals("registerAudioPolicy")) return m;
        }
        throw new IllegalStateException("IAudioService.registerAudioPolicy not found");
    }

    /**
     * Calls IAudioService.registerAudioPolicy directly. Its parameter list changes between
     * Android releases, so arguments are filled in by type rather than by a fixed signature.
     * Returns the registration id.
     */
    public static String register(Object audioService, Object policy) throws Throwable {
        Method registerMethod = findRegisterMethod();
        Class<?>[] types = registerMethod.getParameterTypes();
        Object[] argv = new Object[types.length];
        // The boolean parameters, in order, as AudioManager.registerAudioPolicy fills them.
        String[] flagGetters = {"hasFocusListener", "isFocusPolicy", "isTestFocusPolicy", "isVolumeController"};
        int flagIndex = 0;
        for (int i = 0; i < types.length; i++) {
            String n = types[i].getName();
            if (n.equals("android.media.audiopolicy.AudioPolicyConfig")) {
                argv[i] = call(policy, "getConfig");
            } else if (n.equals("android.media.audiopolicy.IAudioPolicyCallback")) {
                argv[i] = call(policy, "cb");
            } else if (types[i] == boolean.class) {
                String getter = flagIndex < flagGetters.length ? flagGetters[flagIndex] : null;
                flagIndex++;
                Object flag = false;
                if (getter != null) {
                    try {
                        flag = call(policy, getter);
                    } catch (NoSuchMethodException ignored) {
                        // not on this release
                    }
                }
                argv[i] = flag;
            } else if (n.equals("android.media.projection.IMediaProjection")) {
                argv[i] = null;
            } else if (n.equals("android.content.AttributionSourceState")) {
                argv[i] = call(shellAttributionSource(), "asState");
            } else if (n.equals("android.content.AttributionSource")) {
                argv[i] = shellAttributionSource(); // Android 17 passes the object directly
            } else if (n.equals("java.lang.String")) {
                argv[i] = SHELL_PACKAGE;
            } else {
                throw new IllegalStateException("Don't know how to fill parameter " + i + " of type " + n
                        + " in " + signature(registerMethod));
            }
        }

        String regId = (String) registerMethod.invoke(audioService, argv);
        if (regId == null) {
            throw new IllegalStateException("AudioService refused the policy (null registration id). "
                    + "Check: adb logcat -s AS.AudioService AudioPolicyManager APM_AudioPolicyManager");
        }
        // Mark the client-side object as registered, mirroring AudioManager.registerAudioPolicy.
        Method setReg = policy.getClass().getDeclaredMethod("setRegistration", String.class);
        setReg.setAccessible(true);
        setReg.invoke(policy, regId);
        return regId;
    }

    /** Returns a short description of what happened; never throws. */
    public static String unregister(Object audioService, Object policy) {
        try {
            Object cb = call(policy, "cb");
            for (String name : new String[] {"unregisterAudioPolicy", "unregisterAudioPolicyAsync"}) {
                for (Method m : audioService.getClass().getMethods()) {
                    if (m.getName().equals(name) && m.getParameterTypes().length == 1) {
                        m.invoke(audioService, cb);
                        return "Unregistered policy via " + name;
                    }
                }
            }
            return "No unregister method found";
        } catch (Throwable t) {
            return "Unregister failed (binder death will clean up anyway): " + unwrap(t);
        }
    }

    private static Object shellAttributionSource() throws Exception {
        Class<?> asBuilderC = Class.forName("android.content.AttributionSource$Builder");
        Object b = asBuilderC.getConstructor(int.class).newInstance(Process.myUid());
        asBuilderC.getMethod("setPackageName", String.class).invoke(b, SHELL_PACKAGE);
        try {
            asBuilderC.getMethod("setPid", int.class).invoke(b, Process.myPid());
        } catch (NoSuchMethodException ignored) {
            // older releases
        }
        return asBuilderC.getMethod("build").invoke(b);
    }

    // ---- multi audio focus ---------------------------------------------------------------
    // Earlier versions turned on Android's global multi audio focus so routed and other apps
    // wouldn't pause each other, but that applies to every app all the time, and AudioService
    // refuses to switch it live for anyone but the system. FocusManager does the job instead,
    // only while routing is on.

    /** Keeps the saved setting off (read at boot), so apps pause each other normally. */
    public static void persistMultiAudioFocusOff() {
        try {
            Runtime.getRuntime()
                    .exec(new String[] {"settings", "put", "system", "multi_audio_focus_enabled", "0"})
                    .waitFor();
        } catch (Exception ignored) {
            // best effort
        }
    }

    // ---- per-device volume ---------------------------------------------------------------
    // Music volume is stored per output device, and the volume keys only move the one for the
    // device music currently follows (Bluetooth when connected). These read and set another
    // device's music volume directly, e.g. the speaker that routed apps play on.

    private static Object deviceAttributes(AudioDeviceInfo device) throws Exception {
        Class<?> adaC = Class.forName("android.media.AudioDeviceAttributes");
        int roleOutput = adaC.getField("ROLE_OUTPUT").getInt(null);
        return adaC.getConstructor(int.class, int.class, String.class)
                .newInstance(roleOutput, device.getType(), device.getAddress());
    }

    /** A music-stream VolumeInfo; with min/max given, AudioService rescales the index to the stream's range. */
    private static Object musicVolumeInfo(Integer percent) throws Exception {
        Class<?> vbC = Class.forName("android.media.VolumeInfo$Builder");
        Object b = vbC.getConstructor(int.class).newInstance(AudioManager.STREAM_MUSIC);
        if (percent != null) {
            vbC.getMethod("setMinVolumeIndex", int.class).invoke(b, 0);
            vbC.getMethod("setMaxVolumeIndex", int.class).invoke(b, 100);
            vbC.getMethod("setVolumeIndex", int.class).invoke(b, percent);
        }
        return vbC.getMethod("build").invoke(b);
    }

    public static void setDeviceMusicVolume(Object svc, AudioDeviceInfo device, int percent) throws Exception {
        if (percent < 0 || percent > 100) throw new IllegalArgumentException("percent must be 0-100");
        Class<?> viC = Class.forName("android.media.VolumeInfo");
        Class<?> adaC = Class.forName("android.media.AudioDeviceAttributes");
        svc.getClass().getMethod("setDeviceVolume", viC, adaC, String.class)
                .invoke(svc, musicVolumeInfo(percent), deviceAttributes(device), SHELL_PACKAGE);
    }

    /** The device's music volume as a percentage of the stream's range. */
    public static int getDeviceMusicVolume(Object svc, AudioDeviceInfo device) throws Exception {
        Class<?> viC = Class.forName("android.media.VolumeInfo");
        Class<?> adaC = Class.forName("android.media.AudioDeviceAttributes");
        Object vi = svc.getClass().getMethod("getDeviceVolume", viC, adaC, String.class)
                .invoke(svc, musicVolumeInfo(null), deviceAttributes(device), SHELL_PACKAGE);
        int index = (int) viC.getMethod("getVolumeIndex").invoke(vi);
        int min = (int) viC.getMethod("getMinVolumeIndex").invoke(vi);
        int max = (int) viC.getMethod("getMaxVolumeIndex").invoke(vi);
        return max > min ? (int) Math.round(100.0 * (index - min) / (max - min)) : index;
    }

    // ---- helpers -------------------------------------------------------------------------

    static Object call(Object target, String name) throws Exception {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(target);
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name + "()");
    }

    public static String signature(Method m) {
        List<String> names = new ArrayList<>();
        for (Class<?> p : m.getParameterTypes()) names.add(p.getSimpleName());
        return m.getReturnType().getSimpleName() + " " + m.getName() + "(" + String.join(", ", names) + ")";
    }

    public static Throwable unwrap(Throwable t) {
        while (t instanceof InvocationTargetException && t.getCause() != null) t = t.getCause();
        return t;
    }

    private AudioRouting() {}
}
