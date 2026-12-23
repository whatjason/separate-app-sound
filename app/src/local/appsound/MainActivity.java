package local.appsound;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One scrolling screen: the logo, a notice when Shizuku needs attention, the on/off switch and
 * speaker volume, and the app list. While searching, everything above the search field hides.
 */
public class MainActivity extends Activity {

    private RouterController controller;

    private LinearLayout page;
    private final List<View> hiddenInSearch = new ArrayList<>();
    private LinearLayout notice;
    private TextView noticeTitle;
    private TextView noticeDetail;
    private Button noticeButton;
    private Switch enabledSwitch;
    private TextView enabledDetail;
    private TextView volumeValue;
    private SeekBar volumeBar;
    private View castFix;
    private boolean castFixRunning;
    private EditText search;
    private TextView searchCancel;
    private TextView noMatches;
    private boolean searching;
    private final AppAdapter adapter = new AppAdapter();

    private final Runnable render = this::render;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        controller = ((App) getApplication()).controller();
        getWindow().setDecorFitsSystemWindows(false);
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

    @Override
    public void onBackPressed() {
        if (searching) endSearch(); else super.onBackPressed();
    }

    // ---- layout --------------------------------------------------------------------------

    private View buildLayout() {
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        addSection(buildHeader(), 0);
        addSection(buildNotice(), 12);
        addSection(buildControls(), 12);
        addSection(buildCastFix(), 12);
        addSection(buildListTitle(), 24);
        page.addView(buildSearch(), sectionParams(12));

        noMatches = Ui.text(this, 15, R.color.text_secondary, false);
        noMatches.setText("No apps match");
        noMatches.setGravity(Gravity.CENTER);
        noMatches.setPadding(0, dp(32), 0, dp(32));
        noMatches.setVisibility(View.GONE);
        page.addView(noMatches);

        // The list is the whole page, so everything scrolls together.
        ListView list = new ListView(this);
        list.addHeaderView(page, null, false);
        list.setItemsCanFocus(true);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry e = (AppEntry) parent.getItemAtPosition(position);
            if (e == null) return;
            boolean now = !controller.speakerPackages().contains(e.packageName);
            controller.setSpeakerPackage(e.packageName, now);
            adapter.notifyDataSetChanged();
        });

        // Takes the initial focus, so the search field (and the keyboard) doesn't.
        LinearLayout root = new LinearLayout(this);
        root.setFocusableInTouchMode(true);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // The list runs behind the gesture bar; the status bar and the keyboard get their own space.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            v.setPadding(bars.left, bars.top, bars.right, keyboard);
            list.setPadding(dp(12), 0, dp(12), dp(24) + (keyboard > 0 ? 0 : bars.bottom));
            return WindowInsets.CONSUMED;
        });
        return root;
    }

    private LinearLayout.LayoutParams sectionParams(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMargin);
        return lp;
    }

    /** Adds a part of the page that hides while searching. */
    private void addSection(View section, int topMargin) {
        // Wrapped, so hiding it for a search doesn't disturb the section's own visibility.
        FrameLayout holder = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMargin);
        holder.addView(section, lp);
        page.addView(holder);
        hiddenInSearch.add(holder);
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(28), dp(12), dp(16));

        ImageView logo = new ImageView(this);
        logo.setImageDrawable(getDrawable(R.mipmap.ic_launcher));
        header.addView(logo, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = Ui.text(this, 26, R.color.text, true);
        title.setText(R.string.app_name);
        title.setPadding(dp(14), 0, 0, 0);
        title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return header;
    }

    private View buildNotice() {
        notice = Ui.card(this);
        notice.setPadding(dp(16), dp(16), dp(16), dp(16));
        noticeTitle = Ui.text(this, 17, R.color.text, true);
        notice.addView(noticeTitle);
        noticeDetail = Ui.text(this, 14, R.color.text_secondary, false);
        noticeDetail.setPadding(0, dp(4), 0, 0);
        notice.addView(noticeDetail);
        noticeButton = Ui.button(this, "", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lp.topMargin = dp(16);
        notice.addView(noticeButton, lp);
        notice.setVisibility(View.GONE);
        return notice;
    }

    /** The on/off switch and, below it, the phone speaker volume. */
    private View buildControls() {
        LinearLayout card = Ui.card(this);

        enabledDetail = Ui.text(this, 14, R.color.text_secondary, false);
        enabledSwitch = Ui.switchView(this);
        View row = row("Separate sound", enabledDetail, enabledSwitch);
        row.setOnClickListener(v -> {
            controller.setEnabled(!controller.isEnabled());
            render();
        });
        card.addView(row);

        LinearLayout volume = new LinearLayout(this);
        volume.setOrientation(LinearLayout.VERTICAL);
        volume.setPadding(dp(16), dp(10), dp(16), dp(20));
        LinearLayout labels = new LinearLayout(this);
        TextView label = Ui.text(this, 16, R.color.text, true);
        label.setText("Phone speaker volume");
        labels.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        volumeValue = Ui.text(this, 15, R.color.text_secondary, false);
        labels.addView(volumeValue);
        volume.addView(labels);

        volumeBar = new SeekBar(this);
        volumeBar.setMax(100);
        volumeBar.setProgressDrawable(getDrawable(R.drawable.slider));
        volumeBar.setProgressTintList(null);
        volumeBar.setProgressBackgroundTintList(null);
        volumeBar.setThumb(null);
        volumeBar.setBackground(null);
        volumeBar.setMinHeight(dp(28));
        volumeBar.setMaxHeight(dp(28));
        volumeBar.setPadding(0, dp(12), 0, 0);
        volumeBar.setContentDescription("Phone speaker volume");
        volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                controller.setSpeakerVolume(progress);
                volumeValue.setText(progress + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        volume.addView(volumeBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
        card.addView(volume);
        return card;
    }

    private View buildCastFix() {
        LinearLayout card = Ui.card(this);
        TextView detail = Ui.text(this, 14, R.color.text_secondary, false);
        detail.setText("Clears a HyperOS problem");
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron);
        View row = row("Fix apps pausing each other", detail, chevron);
        row.setOnClickListener(v -> confirmCastFix());
        card.addView(row);
        castFix = card;
        castFix.setVisibility(View.GONE);
        return card;
    }

    private View buildListTitle() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), 0, dp(16), 0);
        TextView title = Ui.text(this, 17, R.color.text, true);
        title.setText("Apps on the phone speaker");
        title.setAccessibilityHeading(true);
        box.addView(title);
        TextView detail = Ui.text(this, 14, R.color.text_secondary, false);
        detail.setText("Everything you don't tick plays as usual.");
        detail.setPadding(0, dp(2), 0, 0);
        box.addView(detail);
        return box;
    }

    private View buildSearch() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(12));

        search = new EditText(this);
        search.setHint("Search apps");
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        search.setTextColor(getColor(R.color.text));
        search.setHintTextColor(getColor(R.color.text_secondary));
        search.setBackground(Ui.shape(this, getColor(R.color.field), 23, 23));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        search.setCompoundDrawablePadding(dp(10));
        search.setPadding(dp(16), 0, dp(16), 0);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnFocusChangeListener((v, focused) -> {
            if (focused) setSearching(true);
        });
        search.setOnEditorActionListener((v, actionId, event) -> {
            hideKeyboard();
            return true;
        });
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
        bar.addView(search, new LinearLayout.LayoutParams(0, dp(46), 1f));

        searchCancel = Ui.text(this, 16, R.color.accent_text, true);
        searchCancel.setText("Cancel");
        searchCancel.setGravity(Gravity.CENTER);
        searchCancel.setPadding(dp(16), 0, dp(8), 0);
        searchCancel.setOnClickListener(v -> endSearch());
        searchCancel.setVisibility(View.GONE);
        bar.addView(searchCancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)));
        return bar;
    }

    /** A settings row: title and detail on the left, a control on the right. */
    private View row(String title, TextView detail, View control) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(16), dp(16), dp(16));
        row.setBackground(Ui.pressable(this, Color.TRANSPARENT, 0, 0));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(0, 0, dp(12), 0);
        TextView t = Ui.text(this, 17, R.color.text, true);
        t.setText(title);
        text.addView(t);
        detail.setPadding(0, dp(2), 0, 0);
        text.addView(detail);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(control);
        return row;
    }

    // ---- search --------------------------------------------------------------------------

    private void setSearching(boolean on) {
        if (searching == on) return;
        searching = on;
        for (View v : hiddenInSearch) v.setVisibility(on ? View.GONE : View.VISIBLE);
        searchCancel.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void endSearch() {
        hideKeyboard();
        search.setText("");
        search.clearFocus();
        setSearching(false);
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    // ---- state ---------------------------------------------------------------------------

    private void render() {
        RouterController.State state = controller.state();
        boolean connected = state == RouterController.State.CONNECTED;
        String routing = controller.routingStatus();
        boolean failed = routing.startsWith("Error")
                && (connected || state == RouterController.State.CONNECTING);

        String title = null;
        String detail = "";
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
            default:
                if (failed) {
                    title = "Routing didn't work";
                    detail = routing;
                }
        }
        notice.setVisibility(title == null ? View.GONE : View.VISIBLE);
        noticeTitle.setText(title);
        noticeDetail.setText(detail);
        noticeButton.setVisibility(button == null ? View.GONE : View.VISIBLE);
        if (button != null) {
            noticeButton.setText(button);
            Runnable a = action;
            noticeButton.setOnClickListener(v -> a.run());
        }

        String summary;
        if (!controller.isEnabled()) {
            summary = "Off. Every app plays as usual.";
        } else if (controller.speakerPackages().isEmpty()) {
            summary = "No apps ticked yet. Choose some below.";
        } else if (failed) {
            summary = "Not working right now";
        } else if (connected) {
            summary = routing.isEmpty() ? "Connected" : routing;
        } else {
            summary = state == RouterController.State.CONNECTING ? "Connecting…" : "Waiting for Shizuku";
        }
        enabledDetail.setText(summary);
        enabledSwitch.setChecked(controller.isEnabled());

        int vol = controller.speakerVolume();
        boolean volumeKnown = connected && vol >= 0;
        volumeBar.setEnabled(volumeKnown);
        volumeBar.setAlpha(volumeKnown ? 1f : 0.4f);
        if (vol >= 0 && !volumeBar.isPressed()) volumeBar.setProgress(vol);
        volumeValue.setText(volumeKnown ? vol + "%" : "");

        castFix.setVisibility(controller.canResetXiaomiCast() ? View.VISIBLE : View.GONE);
    }

    private void confirmCastFix() {
        if (castFixRunning) return;
        Ui.confirm(this, "Fix apps pausing each other",
                "HyperOS can start pausing one app when another plays, after you open the list of "
                        + "speakers and TVs in Control Center.\n\nThis restarts Xiaomi's cast service to clear "
                        + "that. Whatever is playing may pause once, and casting or links to other Xiaomi devices "
                        + "may drop for a moment.",
                "Fix it", () -> {
                    castFixRunning = true;
                    controller.resetXiaomiCast(error -> {
                        castFixRunning = false;
                        Toast.makeText(this, error == null ? "Done. Press play in your apps again." : error,
                                Toast.LENGTH_LONG).show();
                    });
                });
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

        /** Labels shared by more than one app; those rows also show the package name. */
        private final Set<String> repeated = new HashSet<>();

        void setApps(List<AppEntry> apps) {
            all = apps;
            Set<String> seen = new HashSet<>();
            for (AppEntry e : apps) if (!seen.add(e.label)) repeated.add(e.label);
            applyFilter();
        }

        void setFilter(String f) {
            filter = f.trim().toLowerCase(Locale.ROOT);
            applyFilter();
        }

        private void applyFilter() {
            shown = new ArrayList<>();
            // Rows rarely show package names, so only search them when that's clearly meant.
            boolean byPackage = filter.contains(".");
            for (AppEntry e : all) {
                if (filter.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(filter)
                        || (byPackage && e.packageName.toLowerCase(Locale.ROOT).contains(filter))) {
                    shown.add(e);
                }
            }
            notifyDataSetChanged();
            noMatches.setVisibility(shown.isEmpty() && !all.isEmpty() ? View.VISIBLE : View.GONE);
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
            row.packageName.setVisibility(repeated.contains(e.label) ? View.VISIBLE : View.GONE);
            row.setPlace(position == 0, position == shown.size() - 1);
            row.check.setChecked(controller.speakerPackages().contains(e.packageName));
            return row.view;
        }
    }

    private final class Row {
        final LinearLayout view = new LinearLayout(MainActivity.this);
        final ImageView icon = new ImageView(MainActivity.this);
        final TextView label = Ui.text(MainActivity.this, 16, R.color.text, true);
        final TextView packageName = Ui.text(MainActivity.this, 13, R.color.text_secondary, false);
        final CheckBox check = new CheckBox(MainActivity.this);
        private int place = -1;

        Row() {
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setMinimumHeight(dp(64));
            view.setTag(this);

            view.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));

            LinearLayout text = new LinearLayout(MainActivity.this);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setPadding(dp(14), 0, dp(12), 0);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            packageName.setSingleLine(true);
            packageName.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(label);
            text.addView(packageName);
            view.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // The whole row toggles; the tick only shows the state.
            check.setButtonDrawable(R.drawable.check);
            check.setButtonTintList(null);
            check.setBackground(null);
            check.setMinWidth(0);
            check.setMinimumWidth(0);
            check.setClickable(false);
            check.setFocusable(false);
            check.setContentDescription("Play on the phone speaker");
            view.addView(check);
        }

        /** Rows join into one card: only the first and last have rounded corners. */
        void setPlace(boolean first, boolean last) {
            int p = (first ? 1 : 0) + (last ? 2 : 0);
            if (p == place) return;
            place = p;
            view.setBackground(Ui.pressable(MainActivity.this, getColor(R.color.card),
                    first ? Ui.CARD_RADIUS : 0, last ? Ui.CARD_RADIUS : 0));
            view.setPadding(dp(16), dp(first ? 14 : 10), dp(16), dp(last ? 14 : 10));
        }
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }
}
