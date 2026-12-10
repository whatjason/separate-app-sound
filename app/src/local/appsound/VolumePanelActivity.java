package local.appsound;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * A small floating panel with the phone speaker volume, opened by long-pressing the Quick
 * Settings tile. While it's open, the volume keys change the speaker volume instead of the
 * Bluetooth one.
 */
public class VolumePanelActivity extends Activity {

    private static final int KEY_STEP = 5;

    private RouterController controller;
    private VerticalSlider slider;
    private TextView percent;
    private TextView status;
    private Switch routingSwitch;
    private final Runnable render = this::render;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        controller = ((App) getApplication()).controller();
        setContentView(buildLayout());
    }

    private LinearLayout buildLayout() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(24), dp(20), dp(24), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(235, 40, 44, 110));
        bg.setCornerRadius(dp(32));
        card.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("Phone speaker");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        percent = new TextView(this);
        percent.setTextColor(Color.argb(200, 255, 255, 255));
        percent.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        percent.setPadding(0, dp(2), 0, dp(14));
        card.addView(percent);

        slider = new VerticalSlider(this);
        slider.setOnChangeListener((value, fromUser) -> {
            percent.setText(value + "%");
            if (fromUser) controller.setSpeakerVolume(value);
        });
        card.addView(slider, new LinearLayout.LayoutParams(dp(96), dp(260)));

        status = new TextView(this);
        status.setTextColor(Color.argb(200, 255, 255, 255));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(12), 0, 0);
        card.addView(status, new LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT));

        routingSwitch = new Switch(this);
        routingSwitch.setText("Routing");
        routingSwitch.setTextColor(Color.WHITE);
        routingSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        routingSwitch.setPadding(0, dp(8), 0, 0);
        routingSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) controller.setEnabled(checked);
        });
        card.addView(routingSwitch, new LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView openApp = new TextView(this);
        openApp.setText("Choose apps…");
        openApp.setTextColor(Color.rgb(170, 190, 255));
        openApp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        openApp.setPadding(dp(12), dp(12), dp(12), dp(4));
        openApp.setOnClickListener(v -> {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        });
        card.addView(openApp);

        return card;
    }

    @Override
    protected void onStart() {
        super.onStart();
        controller.addListener(render);
        controller.refresh();
        controller.loadSpeakerVolume();
        render();
    }

    @Override
    protected void onStop() {
        controller.removeListener(render);
        super.onStop();
        // It's a transient panel: don't leave it behind in the background.
        if (!isChangingConfigurations()) finish();
    }

    private void render() {
        boolean connected = controller.state() == RouterController.State.CONNECTED;
        int vol = controller.speakerVolume();
        slider.setEnabled(connected && vol >= 0);
        if (vol >= 0 && slider.getValue() != vol) {
            slider.setValue(vol, false);
            percent.setText(vol + "%");
        }
        if (vol < 0 || !connected) percent.setText("—");
        slider.invalidate();

        routingSwitch.setChecked(controller.isEnabled());
        int apps = controller.speakerPackages().size();
        if (!connected) {
            status.setText("Waiting for Shizuku. Start it to change the volume.");
        } else if (!controller.isEnabled()) {
            status.setText("Routing is off");
        } else if (apps == 0) {
            status.setText("No apps ticked");
        } else {
            status.setText(apps == 1 ? "1 app plays here" : apps + " apps play here");
        }
    }

    // While the panel is open, the volume keys adjust the speaker instead of Bluetooth.
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (slider.isEnabled() && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            int step = keyCode == KeyEvent.KEYCODE_VOLUME_UP ? KEY_STEP : -KEY_STEP;
            slider.setValue(slider.getValue() + step, true);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
