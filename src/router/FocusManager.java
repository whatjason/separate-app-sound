package router;

import android.media.AudioAttributes;
import android.media.AudioFocusInfo;
import android.media.AudioManager;
import android.media.audiopolicy.AudioPolicy;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Audio focus while routing is on, so apps on different outputs don't pause each other.
 *
 * Registered as Android's external audio focus policy (the mechanism car audio zones use), it
 * takes over focus decisions from the platform for as long as it's registered, and follows the
 * platform's rules (MediaFocusControl) with one change: focus is kept per zone. Apps routed to
 * the phone speaker are one zone and every other app is another, so a request only makes apps in
 * its own zone pause or duck. Calls, ringtones, alarms, the assistant and exclusive requests (voice
 * input) are global and affect both zones; while a call holds focus, other requests are refused
 * or, if the app allows it, delayed until the call ends.
 *
 * When it stops, everything it granted is told to pause, then Android's own focus handling takes
 * over again. If its process dies instead, AudioService drops it and takes over the same way.
 *
 * Runs as the ADB shell user, which holds MODIFY_AUDIO_ROUTING. All state is guarded by
 * {@code this}; AudioService's callbacks arrive on the policy's looper thread.
 */
public final class FocusManager extends AudioPolicy.AudioPolicyFocusListener {

    private static final String TAG = "SAS-Focus";

    /** The client id telephony uses for ringing and calls (AudioSystem.IN_VOICE_COMM_FOCUS_ID). */
    private static final String CALL_CLIENT_ID = "AudioFocus_For_Phone_Ring_And_Calls";
    private static final int FLAG_DELAY_OK = 1; // AudioManager.AUDIOFOCUS_FLAG_DELAY_OK
    private static final int FLAG_LOCK = 4;     // AudioManager.AUDIOFOCUS_FLAG_LOCK (hidden)
    private static final int NONE = 0;          // AudioManager.AUDIOFOCUS_NONE

    private static final int ZONE_DEFAULT = 0;
    private static final int ZONE_SPEAKER = 1;

    private static final class Entry {
        final AudioFocusInfo afi;
        int loss = NONE; // focus change last sent: NONE (holding) or a LOSS_* value

        Entry(AudioFocusInfo afi) {
            this.afi = afi;
        }
    }

    private final Object audioService;
    private final Looper looper;
    /** Focus holders, oldest first. */
    private final List<Entry> stack = new ArrayList<>();
    /** Requests that allowed a delay and arrived during a call. */
    private final List<AudioFocusInfo> delayed = new ArrayList<>();
    private Set<Integer> speakerUids = new HashSet<>();
    private Object policy;
    private Object callback;

    public FocusManager(Object audioService, Looper looper) {
        this.audioService = audioService;
        this.looper = looper;
    }

    // ---- lifecycle -----------------------------------------------------------------------

    /** Registers as the focus policy. Throws if AudioService refuses (e.g. another focus policy). */
    public synchronized void start() throws Throwable {
        if (policy != null) return;
        Class<?> builderC = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object b = builderC.getConstructor(android.content.Context.class).newInstance((Object) null);
        builderC.getMethod("setAudioPolicyFocusListener", AudioPolicy.AudioPolicyFocusListener.class).invoke(b, this);
        builderC.getMethod("setIsAudioFocusPolicy", boolean.class).invoke(b, true);
        if (looper != null) builderC.getMethod("setLooper", Looper.class).invoke(b, looper);
        Object p = builderC.getMethod("build").invoke(b);
        AudioRouting.register(audioService, p);
        policy = p;
        callback = AudioRouting.call(p, "cb");
        Log.i(TAG, "focus policy registered");
    }

    /** Tells everything it granted to pause, then hands focus back to Android. */
    public synchronized void stop() {
        if (policy == null) return;
        for (Entry e : new ArrayList<>(stack)) dispatch(e.afi, AudioManager.AUDIOFOCUS_LOSS);
        stack.clear();
        for (AudioFocusInfo afi : delayed) dispatch(afi, AudioManager.AUDIOFOCUS_LOSS);
        delayed.clear();
        Log.i(TAG, AudioRouting.unregister(audioService, policy));
        policy = null;
        callback = null;
    }

    public synchronized void setSpeakerUids(Collection<Integer> uids) {
        speakerUids = new HashSet<>(uids);
    }

    // ---- AudioService callbacks ----------------------------------------------------------

    @Override
    public synchronized void onAudioFocusRequest(AudioFocusInfo afi, int requestResult) {
        if (policy == null) return;
        String id = afi.getClientId();
        Log.i(TAG, "request " + describe(afi));

        // Ringing or in a call: like the platform, refuse other requests, or delay them if allowed.
        if (!isCall(afi) && find(CALL_CLIENT_ID) != null && (afi.getFlags() & FLAG_LOCK) == 0) {
            removeDelayed(id);
            if ((afi.getFlags() & FLAG_DELAY_OK) != 0) {
                delayed.add(afi);
                respond(afi, AudioManager.AUDIOFOCUS_REQUEST_DELAYED);
            } else {
                respond(afi, AudioManager.AUDIOFOCUS_REQUEST_FAILED);
            }
            return;
        }
        admit(afi);
        respond(afi, AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
    }

    @Override
    public synchronized void onAudioFocusAbandon(AudioFocusInfo afi) {
        if (policy == null) return;
        String id = afi.getClientId();
        removeDelayed(id);
        Entry e = find(id);
        if (e == null) return;
        Log.i(TAG, "abandon " + describe(afi));
        stack.remove(e);
        if (CALL_CLIENT_ID.equals(id)) {
            // Call over: hand focus to anything that waited for it.
            List<AudioFocusInfo> waiting = new ArrayList<>(delayed);
            delayed.clear();
            for (AudioFocusInfo w : waiting) {
                admit(w);
                dispatch(w, AudioManager.AUDIOFOCUS_GAIN);
            }
        }
        regainZoneTops();
    }

    // ---- focus rules ---------------------------------------------------------------------

    /** Grants focus: earlier holders that share a zone with the request lose or duck. */
    private void admit(AudioFocusInfo afi) {
        Entry existing = find(afi.getClientId());
        if (existing != null) stack.remove(existing);
        Entry req = new Entry(afi);
        for (Entry other : new ArrayList<>(stack)) {
            if (!sharesZone(req, other)) continue;
            int loss = lossFor(afi.getGainRequest(), other.loss);
            if (loss != other.loss) {
                other.loss = loss;
                dispatch(other.afi, loss);
            }
            if (loss == AudioManager.AUDIOFOCUS_LOSS) stack.remove(other);
        }
        stack.add(req);
    }

    /** After a holder leaves, the newest holder in each zone gets focus back if it had lost it for a while. */
    private void regainZoneTops() {
        for (int zone : new int[] {ZONE_DEFAULT, ZONE_SPEAKER}) {
            for (int i = stack.size() - 1; i >= 0; i--) {
                Entry e = stack.get(i);
                if (!isGlobal(e.afi) && zoneOf(e.afi) != zone) continue;
                if (e.loss != NONE) {
                    e.loss = NONE;
                    dispatch(e.afi, AudioManager.AUDIOFOCUS_GAIN);
                }
                break;
            }
        }
    }

    /** The platform's rule (FocusRequester.focusLossForGainRequest). */
    private static int lossFor(int gainRequest, int lossReceived) {
        switch (gainRequest) {
            case AudioManager.AUDIOFOCUS_GAIN:
                return AudioManager.AUDIOFOCUS_LOSS;
            case AudioManager.AUDIOFOCUS_GAIN_TRANSIENT:
            case AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE:
                return lossReceived == AudioManager.AUDIOFOCUS_LOSS
                        ? AudioManager.AUDIOFOCUS_LOSS : AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
            case AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK:
                if (lossReceived == AudioManager.AUDIOFOCUS_LOSS) return AudioManager.AUDIOFOCUS_LOSS;
                if (lossReceived == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) return AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
                return AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
            default:
                return lossReceived;
        }
    }

    private boolean sharesZone(Entry a, Entry b) {
        return isGlobal(a.afi) || isGlobal(b.afi) || zoneOf(a.afi) == zoneOf(b.afi);
    }

    private int zoneOf(AudioFocusInfo afi) {
        return speakerUids.contains(afi.getClientUid()) ? ZONE_SPEAKER : ZONE_DEFAULT;
    }

    /** Requests that should quieten every app, whichever output it's on. */
    private static boolean isGlobal(AudioFocusInfo afi) {
        if (isCall(afi) || afi.getGainRequest() == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE) return true;
        switch (afi.getAttributes().getUsage()) {
            case AudioAttributes.USAGE_VOICE_COMMUNICATION:
            case AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING:
            case AudioAttributes.USAGE_ALARM:
            case AudioAttributes.USAGE_NOTIFICATION_RINGTONE:
            case AudioAttributes.USAGE_ASSISTANT:
            case 17:   // USAGE_CALL_ASSISTANT
            case 1000: // USAGE_EMERGENCY
            case 1001: // USAGE_SAFETY
                return true;
            default:
                return false;
        }
    }

    private static boolean isCall(AudioFocusInfo afi) {
        return CALL_CLIENT_ID.equals(afi.getClientId());
    }

    private Entry find(String clientId) {
        for (Entry e : stack) if (e.afi.getClientId().equals(clientId)) return e;
        return null;
    }

    private void removeDelayed(String clientId) {
        delayed.removeIf(d -> d.getClientId().equals(clientId));
    }

    // ---- talking to AudioService ---------------------------------------------------------

    private void respond(AudioFocusInfo afi, int result) {
        try {
            Method m = audioService.getClass().getMethod("setFocusRequestResultFromExtPolicy",
                    AudioFocusInfo.class, int.class, Class.forName("android.media.audiopolicy.IAudioPolicyCallback"));
            m.invoke(audioService, afi, result, callback);
        } catch (Throwable t) {
            Log.w(TAG, "respond failed: " + AudioRouting.unwrap(t));
        }
    }

    private void dispatch(AudioFocusInfo afi, int focusChange) {
        Log.i(TAG, "  -> " + focusChange + " to " + afi.getPackageName());
        try {
            Method m = audioService.getClass().getMethod("dispatchFocusChange",
                    AudioFocusInfo.class, int.class, Class.forName("android.media.audiopolicy.IAudioPolicyCallback"));
            m.invoke(audioService, afi, focusChange, callback);
        } catch (Throwable t) {
            Log.w(TAG, "dispatch failed: " + AudioRouting.unwrap(t));
        }
    }

    private String describe(AudioFocusInfo afi) {
        return afi.getPackageName() + " uid=" + afi.getClientUid() + " gain=" + afi.getGainRequest()
                + " usage=" + afi.getAttributes().getUsage() + " flags=" + afi.getFlags()
                + " zone=" + (isGlobal(afi) ? "global" : zoneOf(afi) == ZONE_SPEAKER ? "speaker" : "default");
    }
}
