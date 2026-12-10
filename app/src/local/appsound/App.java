package local.appsound;

import android.app.Application;

public class App extends Application {

    private RouterController controller;

    @Override
    public void onCreate() {
        super.onCreate();
        // Created here, not in the activity, so that when Shizuku starts and hands this app its
        // binder (through ShizukuProvider, without any UI), routing is re-applied on its own.
        controller = new RouterController(this);
        controller.addListener(SpeakerTileService::refresh);
        controller.start();
        ReconnectJobService.ensureAdbWifiTrigger(this);
    }

    public RouterController controller() {
        return controller;
    }
}
