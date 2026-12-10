package local.appsound;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Quick Settings tile: tap turns routing on or off. A long-press opens {@link VolumePanelActivity}
 * (declared for QS_TILE_PREFERENCES in the manifest) with the phone speaker volume slider.
 */
public class SpeakerTileService extends TileService {

    private static SpeakerTileService listening;

    /**
     * Called whenever routing state changes, so an open Quick Settings panel stays current.
     * While the panel is closed there's nothing to do: onStartListening updates it on opening.
     */
    static void refresh() {
        SpeakerTileService s = listening;
        if (s != null) s.updateTile();
    }

    private RouterController controller() {
        return ((App) getApplication()).controller();
    }

    @Override
    public void onStartListening() {
        listening = this;
        controller().refresh();
        updateTile();
    }

    @Override
    public void onStopListening() {
        if (listening == this) listening = null;
    }

    @Override
    public void onClick() {
        RouterController c = controller();
        c.setEnabled(!c.isEnabled());
        updateTile();
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        RouterController c = controller();
        boolean on = c.isEnabled();
        int apps = c.speakerPackages().size();

        String subtitle;
        if (!on) {
            subtitle = "Off";
        } else if (apps == 0) {
            subtitle = "No apps ticked";
        } else if (c.state() == RouterController.State.CONNECTED) {
            subtitle = apps == 1 ? "1 app on speaker" : apps + " apps on speaker";
        } else if (c.state() == RouterController.State.CONNECTING) {
            subtitle = "Connecting…";
        } else {
            subtitle = "Waiting for Shizuku";
        }

        tile.setLabel("Speaker apps");
        tile.setSubtitle(subtitle);
        tile.setStateDescription(subtitle);
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_speaker));
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
