package local.appsound;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Shared look, after HyperOS: big rounded cards, pill controls, medium-weight titles. */
final class Ui {

    static final int CARD_RADIUS = 18;

    private Ui() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, float sp, int colorRes, boolean medium) {
        TextView t = new TextView(c);
        t.setTextColor(c.getColor(colorRes));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.create(Typeface.DEFAULT, medium ? 500 : 400, false));
        return t;
    }

    /** A plain rounded rectangle; radii in dp for the top and bottom corners. */
    static GradientDrawable shape(Context c, int color, float top, float bottom) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        float t = dp(c, top), b = dp(c, bottom);
        if (t == b) d.setCornerRadius(t); else d.setCornerRadii(new float[] {t, t, t, t, b, b, b, b});
        return d;
    }

    /** The same with touch feedback that stays inside the corners. */
    static Drawable pressable(Context c, int color, float top, float bottom) {
        return new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.pressed)),
                shape(c, color, top, bottom), shape(c, Color.WHITE, top, bottom));
    }

    static LinearLayout card(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(shape(c, c.getColor(R.color.card), CARD_RADIUS, CARD_RADIUS));
        card.setClipToOutline(true);
        return card;
    }

    /** Shows state only; the row around it handles the tap. */
    static Switch switchView(Context c) {
        Switch s = new Switch(c);
        s.setThumbDrawable(c.getDrawable(R.drawable.switch_thumb));
        s.setTrackDrawable(c.getDrawable(R.drawable.switch_track));
        s.setThumbTintList(null);
        s.setTrackTintList(null);
        s.setShowText(false);
        s.setThumbTextPadding(0);
        s.setSwitchMinWidth(dp(c, 50));
        s.setSwitchPadding(0);
        s.setBackground(null);
        s.setPadding(0, 0, 0, 0);
        s.setClickable(false);
        s.setFocusable(false);
        return s;
    }

    static Button button(Context c, String label, boolean primary) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        b.setTextColor(c.getColor(primary ? R.color.on_accent : R.color.text));
        b.setBackground(pressable(c, c.getColor(primary ? R.color.accent : R.color.control_track), 16, 16));
        b.setStateListAnimator(null);
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        return b;
    }

    /** A bottom sheet with a title, a message, Cancel and one action. */
    static void confirm(Context c, String title, String message, String action, Runnable onConfirm) {
        Dialog dialog = new Dialog(c, R.style.BottomDialog);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 24));
        sheet.setBackground(shape(c, c.getColor(R.color.card), 28, 28));

        TextView t = text(c, 18, R.color.text, true);
        t.setText(title);
        t.setGravity(Gravity.CENTER);
        sheet.addView(t);

        TextView m = text(c, 15, R.color.text_secondary, false);
        m.setText(message);
        m.setPadding(0, dp(c, 12), 0, dp(c, 24));
        sheet.addView(m);

        LinearLayout buttons = new LinearLayout(c);
        Button cancel = button(c, "Cancel", false);
        cancel.setOnClickListener(v -> dialog.dismiss());
        Button ok = button(c, action, true);
        ok.setOnClickListener(v -> {
            dialog.dismiss();
            onConfirm.run();
        });
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(c, 50), 1f));
        LinearLayout.LayoutParams okParams = new LinearLayout.LayoutParams(0, dp(c, 50), 1f);
        okParams.setMarginStart(dp(c, 12));
        buttons.addView(ok, okParams);
        sheet.addView(buttons);

        // The margin around the sheet comes from this frame, since the window fills the width.
        LinearLayout frame = new LinearLayout(c);
        frame.setPadding(dp(c, 12), 0, dp(c, 12), dp(c, 12));
        frame.addView(sheet, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(frame);
        dialog.setTitle(title);

        Window w = dialog.getWindow();
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }
}
