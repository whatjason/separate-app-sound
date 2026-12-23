package local.appsound;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * A tall rounded slider that fills from the bottom, in the style of the HyperOS volume panel.
 * Value is 0-100. Dragging moves the value relative to where the finger started, like the system
 * sliders, so touching it doesn't make the volume jump.
 */
public class VerticalSlider extends View {

    public interface OnChangeListener {
        void onChange(int value, boolean fromUser);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final Path clip = new Path();
    private final Drawable icon;
    private final int iconOnTrack;
    private final int iconOnFill;
    private int value;
    private OnChangeListener listener;
    private float downY;
    private int downValue;

    public VerticalSlider(Context context) {
        super(context);
        trackPaint.setColor(context.getColor(R.color.control_track));
        fillPaint.setColor(context.getColor(R.color.accent));
        icon = context.getDrawable(R.drawable.ic_tile_speaker).mutate();
        iconOnTrack = context.getColor(R.color.text_secondary);
        iconOnFill = context.getColor(R.color.on_accent);
        setFocusable(true);
        setContentDescription("Phone speaker volume");
    }

    public void setOnChangeListener(OnChangeListener l) {
        listener = l;
    }

    public int getValue() {
        return value;
    }

    public void setValue(int v, boolean fromUser) {
        v = Math.max(0, Math.min(100, v));
        if (v == value) return;
        value = v;
        invalidate();
        if (listener != null) listener.onChange(v, fromUser);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float radius = Math.min(w, h) * 0.32f;
        bounds.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);

        canvas.save();
        canvas.clipPath(clip);
        canvas.drawRect(bounds, trackPaint);
        float top = h * (1f - value / 100f);
        canvas.drawRect(0, top, w, h, fillPaint);
        canvas.restore();

        int size = (int) (w * 0.42f);
        int left = (int) ((w - size) / 2);
        int bottom = (int) (h - w * 0.3f);
        icon.setAlpha(isEnabled() ? 255 : 110);
        icon.setBounds(left, bottom - size, left + size, bottom);
        // The fill's edge can cross the icon, so each part gets the colour that shows up on it.
        drawIcon(canvas, 0, top, iconOnTrack);
        drawIcon(canvas, top, h, iconOnFill);
    }

    private void drawIcon(Canvas canvas, float top, float bottom, int color) {
        canvas.save();
        canvas.clipRect(0, top, getWidth(), bottom);
        icon.setTint(color);
        icon.draw(canvas);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = e.getY();
                downValue = value;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                float delta = (downY - e.getY()) / getHeight() * 100f;
                setValue(Math.round(downValue + delta), true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    // Screen readers: expose it as an adjustable range, stepped by 5%.
    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.SeekBar");
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, value));
        if (isEnabled()) {
            if (value < 100) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            if (value > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, android.os.Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
            setValue(value + 5, true);
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            setValue(value - 5, true);
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }
}
