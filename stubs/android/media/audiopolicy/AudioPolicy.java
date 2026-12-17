package android.media.audiopolicy;

import android.media.AudioFocusInfo;

/**
 * Compile-only stub of the @SystemApi class (not in the public android.jar), so FocusManager can
 * extend AudioPolicyFocusListener. Never packaged: at runtime the framework's real class is used.
 */
public class AudioPolicy {
    public static abstract class AudioPolicyFocusListener {
        public void onAudioFocusGrant(AudioFocusInfo afi, int requestResult) {}
        public void onAudioFocusLoss(AudioFocusInfo afi, boolean wasNotified) {}
        public void onAudioFocusRequest(AudioFocusInfo afi, int requestResult) {}
        public void onAudioFocusAbandon(AudioFocusInfo afi) {}
    }
}
