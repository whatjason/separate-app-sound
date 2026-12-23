package local.appsound;

// Implemented by RouterService, which Shizuku runs as the ADB shell user (uid 2000).
interface IRouterService {
    // Shizuku calls this transaction code when the service is removed.
    void destroy() = 16777114;

    // Replaces the routing: these app UIDs play on the phone speaker; an empty array turns
    // routing off. Returns a status line; errors start with "Error:".
    String applyRouting(in int[] uids) = 1;

    int[] getRoutedUids() = 2;

    // Phone speaker music volume, 0-100. -1 if it can't be read.
    int getSpeakerVolume() = 3;

    // Returns null on success, otherwise an error message.
    String setSpeakerVolume(int percent) = 4;

    int getUid() = 5;

    // Force-stops HyperOS's cast service once, so its media controls forget the output they
    // mistake for a cast session. Returns null on success, otherwise an error message.
    String resetXiaomiCast() = 6;
}
