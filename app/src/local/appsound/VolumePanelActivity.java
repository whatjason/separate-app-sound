package local.appsound;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.Button;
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
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        card.setBackground(Ui.shape(this, getColor(R.color.card), 28, 28));

        TextView title = Ui.text(this, 17, R.color.text, true);
        title.setText("Phone speaker");
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        percent = Ui.text(this, 14, R.color.text_secondary, false);
        percent.setPadding(0, dp(2), 0, dp(14));
        percent.setGravity(Gravity.CENTER);
        card.addView(percent);

        slider = new VerticalSlider(this);
        slider.setOnChangeListener((value, fromUser) -> {
            percent.setText(value + "%");
            if (fromUser) controller.setSpeakerVolume(value);
        });
        card.addView(slider, new LinearLayout.LayoutParams(dp(88), dp(240)));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(18), dp(4), dp(14));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(0, 0, dp(12), 0);
        TextView label = Ui.text(this, 16, R.color.text, true);
        label.setText("Separate sound");
        text.addView(label);
        status = Ui.text(this, 13, R.color.text_secondary, false);
        text.addView(status);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        routingSwitch = Ui.switchView(this);
        row.addView(routingSwitch);
        row.setOnClickListener(v -> {
            controller.setEnabled(!controller.isEnabled());
            render();
        });
        card.addView(row, new LinearLayout.LayoutParams(dp(232), ViewGroup.LayoutParams.WRAP_CONTENT));

        Button openApp = Ui.button(this, "Choose apps", false);
        openApp.setOnClickListener(v -> {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        });
        card.addView(openApp, new LinearLayout.LayoutParams(dp(232), dp(46)));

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
            status.setText("Waiting for Shizuku");
        } else if (!controller.isEnabled()) {
            status.setText("Off");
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
        return Ui.dp(this, value);
    }
}
