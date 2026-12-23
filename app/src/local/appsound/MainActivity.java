package local.appsound;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One screen: connection status, the on/off switch, the speaker volume, and the app list. */
public class MainActivity extends Activity {

    private RouterController controller;

    private TextView statusTitle;
    private TextView statusDetail;
    private Button statusButton;
    private Switch enabledSwitch;
    private TextView volumeLabel;
    private SeekBar volumeBar;
    private Button castFixButton;
    private final AppAdapter adapter = new AppAdapter();

    private final Runnable render = this::render;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        controller = ((App) getApplication()).controller();
        setContentView(buildLayout());
        loadApps();
    }

    @Override
    protected void onStart() {
        super.onStart();
        controller.addListener(render);
        controller.refresh();
        controller.loadSpeakerVolume();
    }

    @Override
    protected void onStop() {
        controller.removeListener(render);
        super.onStop();
    }

    // ---- layout --------------------------------------------------------------------------

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), 0);

        // A bare TextView in this theme draws in a dim secondary colour; the DeviceDefault text
        // appearances give primary text its proper colour.
        statusTitle = new TextView(this);
        statusTitle.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(statusTitle);

        statusDetail = new TextView(this);
        statusDetail.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small);
        statusDetail.setPadding(0, dp(4), 0, 0);
        root.addView(statusDetail);

        statusButton = new Button(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(8);
        root.addView(statusButton, blp);

        enabledSwitch = new Switch(this);
        enabledSwitch.setText("Send the apps ticked below to the phone speaker");
        enabledSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        enabledSwitch.setPadding(0, dp(16), 0, dp(8));
        enabledSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) controller.setEnabled(checked);
        });
        root.addView(enabledSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        volumeLabel = new TextView(this);
        volumeLabel.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
        volumeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        volumeLabel.setPadding(0, dp(8), 0, 0);
        root.addView(volumeLabel);

        volumeBar = new SeekBar(this);
        volumeBar.setMax(100);
        volumeBar.setPadding(dp(8), dp(12), dp(8), dp(12));
        volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                controller.setSpeakerVolume(progress);
                volumeLabel.setText(volumeText(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        root.addView(volumeBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        castFixButton = new Button(this);
        castFixButton.setText("Fix apps pausing each other");
        castFixButton.setOnClickListener(v -> confirmCastFix());
        root.addView(castFixButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText search = new EditText(this);
        search.setHint("Search apps");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.setFilter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        root.addView(search, slp);

        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry e = adapter.getItem(position);
            boolean now = !controller.speakerPackages().contains(e.packageName);
            controller.setSpeakerPackage(e.packageName, now);
            adapter.notifyDataSetChanged();
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return root;
    }

    private static String volumeText(int percent) {
        return percent < 0 ? "Phone speaker volume" : "Phone speaker volume: " + percent + "%";
    }

    // ---- state ---------------------------------------------------------------------------

    private void render() {
        RouterController.State state = controller.state();
        boolean connected = state == RouterController.State.CONNECTED;
        String title;
        String detail;
        String button = null;
        Runnable action = null;

        switch (state) {
            case SHIZUKU_MISSING:
                title = "Shizuku isn't installed";
                detail = "This app needs Shizuku to change audio routing without root. "
                        + "Install it, start it, then come back here.";
                button = "Get Shizuku";
                action = this::openShizukuStorePage;
                break;
            case SHIZUKU_STOPPED:
                title = "Shizuku isn't running";
                detail = "Open Shizuku and start it, using Wireless debugging or a PC over USB. "
                        + "It needs starting again after every restart of the phone.";
                button = "Open Shizuku";
                action = this::openShizuku;
                break;
            case SHIZUKU_TOO_OLD:
                title = "Shizuku needs updating";
                detail = "This version of Shizuku is too old for this app.";
                button = "Update Shizuku";
                action = this::openShizukuStorePage;
                break;
            case NEEDS_PERMISSION:
                title = "Allow access to Shizuku";
                detail = "Separate App Sound uses Shizuku to send chosen apps to the phone speaker.";
                button = "Allow";
                action = controller::requestPermission;
                break;
            case PERMISSION_DENIED:
                title = "Access to Shizuku was denied";
                detail = "Allow Separate App Sound in Shizuku, under Authorized applications.";
                button = "Open Shizuku";
                action = this::openShizuku;
                break;
            case CONNECTING:
                title = "Connecting…";
                detail = controller.routingStatus().startsWith("Error") ? controller.routingStatus() : "";
                break;
            default: {
                String status = controller.routingStatus();
                if (status.startsWith("Error")) {
                    title = "Routing didn't work";
                    detail = status;
                } else if (!controller.isEnabled()) {
                    title = "Routing is off";
                    detail = "Every app follows normal routing. Turn the switch on to use your ticked apps.";
                } else if (controller.speakerPackages().isEmpty()) {
                    title = "No apps ticked";
                    detail = "Tick the apps below that should play on the phone speaker. "
                            + "Everything else follows normal routing.";
                } else {
                    title = status.isEmpty() ? "Connected" : status;
                    detail = "Everything else follows normal routing. Routing keeps running after you close "
                            + "this app, until Shizuku stops or the phone restarts.";
                }
            }
        }

        statusTitle.setText(title);
        statusDetail.setText(detail);
        statusDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
        statusButton.setVisibility(button == null ? View.GONE : View.VISIBLE);
        if (button != null) {
            statusButton.setText(button);
            Runnable a = action;
            statusButton.setOnClickListener(v -> a.run());
        }

        enabledSwitch.setChecked(controller.isEnabled());

        int vol = controller.speakerVolume();
        volumeBar.setEnabled(connected && vol >= 0);
        if (vol >= 0 && !volumeBar.isPressed()) volumeBar.setProgress(vol);
        volumeLabel.setText(volumeText(connected ? vol : -1));

        castFixButton.setVisibility(controller.canResetXiaomiCast() ? View.VISIBLE : View.GONE);
    }

    private void confirmCastFix() {
        new AlertDialog.Builder(this)
                .setTitle("Fix apps pausing each other")
                .setMessage("HyperOS can start pausing one app when another plays, after you open the list of "
                        + "speakers and TVs in Control Center.\n\nThis restarts Xiaomi's cast service to clear "
                        + "that. Whatever is playing may pause once, and casting or links to other Xiaomi devices "
                        + "may drop for a moment.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Fix it", (d, w) -> {
                    castFixButton.setEnabled(false);
                    controller.resetXiaomiCast(error -> {
                        castFixButton.setEnabled(true);
                        Toast.makeText(this, error == null ? "Done. Press play in your apps again." : error,
                                Toast.LENGTH_LONG).show();
                    });
                })
                .show();
    }

    private void openShizuku() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(RouterController.SHIZUKU_PACKAGE);
        if (launch != null) startActivity(launch); else openShizukuStorePage();
    }

    private void openShizukuStorePage() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=" + RouterController.SHIZUKU_PACKAGE)));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + RouterController.SHIZUKU_PACKAGE)));
        }
    }

    // ---- app list ------------------------------------------------------------------------

    static final class AppEntry {
        final String packageName;
        final String label;
        final Drawable icon;

        AppEntry(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private void loadApps() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Map<String, AppEntry> byPackage = new HashMap<>();
            for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || byPackage.containsKey(pkg)) continue;
                byPackage.put(pkg, new AppEntry(pkg,
                        ri.activityInfo.applicationInfo.loadLabel(pm).toString(),
                        ri.activityInfo.applicationInfo.loadIcon(pm)));
            }
            // Ticked apps first, then alphabetical. Sorted once, so rows don't jump when ticked.
            Set<String> chosen = controller.speakerPackages();
            List<AppEntry> apps = new ArrayList<>(byPackage.values());
            apps.sort((a, b) -> {
                boolean ac = chosen.contains(a.packageName), bc = chosen.contains(b.packageName);
                if (ac != bc) return ac ? -1 : 1;
                return a.label.compareToIgnoreCase(b.label);
            });
            runOnUiThread(() -> adapter.setApps(apps));
        }, "load-apps").start();
    }

    private final class AppAdapter extends BaseAdapter {
        private List<AppEntry> all = new ArrayList<>();
        private List<AppEntry> shown = new ArrayList<>();
        private String filter = "";

        void setApps(List<AppEntry> apps) {
            all = apps;
            applyFilter();
        }

        void setFilter(String f) {
            filter = f.trim().toLowerCase(Locale.ROOT);
            applyFilter();
        }

        private void applyFilter() {
            shown = new ArrayList<>();
            for (AppEntry e : all) {
                if (filter.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(filter)
                        || e.packageName.contains(filter)) {
                    shown.add(e);
                }
            }
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public AppEntry getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = convertView == null ? new Row() : (Row) convertView.getTag();
            AppEntry e = getItem(position);
            row.icon.setImageDrawable(e.icon);
            row.label.setText(e.label);
            row.packageName.setText(e.packageName);
            row.check.setChecked(controller.speakerPackages().contains(e.packageName));
            return row.view;
        }
    }

    private final class Row {
        final LinearLayout view = new LinearLayout(MainActivity.this);
        final ImageView icon = new ImageView(MainActivity.this);
        final TextView label = new TextView(MainActivity.this);
        final TextView packageName = new TextView(MainActivity.this);
        final CheckBox check = new CheckBox(MainActivity.this);

        Row() {
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(0, dp(8), 0, dp(8));
            view.setTag(this);

            view.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));

            LinearLayout text = new LinearLayout(MainActivity.this);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setPadding(dp(16), 0, dp(8), 0);
            label.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            label.setSingleLine(true);
            packageName.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small);
            packageName.setSingleLine(true);
            text.addView(label);
            text.addView(packageName);
            view.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // The whole row toggles; the box only shows the state.
            check.setClickable(false);
            check.setFocusable(false);
            check.setContentDescription("Play on the phone speaker");
            view.addView(check);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
