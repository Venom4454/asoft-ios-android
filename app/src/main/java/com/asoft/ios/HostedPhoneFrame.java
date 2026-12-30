package com.asoft.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.DisplayCutout;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;

/**
 * iOS 7's running screen as an iPhone 5s (Phone5s): the children (the guest's picture, the screen-off cover, the start's screen) are
 * laid out at the phone's screen, which on a tall phone is exactly where the picture stands without a frame (PhoneBox), so touches
 * map as they did, and the frame is drawn around them once (only a press of the Home button draws again: the picture's frames do
 * not). The Home button follows the finger: a tap is Home, two taps are two presses (iOS's app switcher), a hold is iOS's own hold.
 */
final class HostedPhoneFrame extends ViewGroup {
    /** The guest's Home button (the activity knows the guest): down, and up again. */
    interface Actions {
        void home(boolean down);
    }

    /** At least this long between a press and its release, so that a quick tap is a press iOS sees. */
    private static final long MIN_PRESS_MS = 80;
    /** How far off the picture a swipe may begin and still reach it (dp). */
    private static final float EDGE_DP = 24;

    private final Actions actions;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rc = new RectF();
    private PhoneBox.Layout layout = PhoneBox.none(1, 1);
    /** Phone5s's finish, or -1: no frame. */
    private int finish = -1;
    private boolean plain, pressed;
    private long pressedAt;
    /** The child that has the gesture that began just off the picture, null when there is none. */
    private View edgeTaker;
    private final Runnable release = () -> {
        pressed = false;
        HostedPhoneFrame.this.actions.home(false);
        invalidate();
    };

    HostedPhoneFrame(Context c, Actions actions) {
        super(c);
        this.actions = actions;
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setBackgroundColor(Color.BLACK);
    }

    /** The finish to draw (Phone5s), or -1 for no frame at all. */
    void setFinish(int f) {
        if (f != finish) {
            finish = f;
            setContentDescription(f < 0 ? null : getContext().getString(R.string.hosted_screen_phone_frame_desc));
            requestLayout();
            invalidate();
        }
    }

    /** The small window: the picture alone. */
    void setPlain(boolean plain) {
        if (this.plain != plain) {
            this.plain = plain;
            requestLayout();
            invalidate();
        }
    }

    /** The bottom of a camera cutout in the view's upper part, 0 when there is none. */
    private int cutout() {
        WindowInsets in = getRootWindowInsets();
        DisplayCutout cut = in == null ? null : in.getDisplayCutout();
        if (cut == null) {
            return 0;
        }
        Rect top = cut.getBoundingRectTop();
        return top.isEmpty() ? 0 : top.bottom;
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        requestLayout();
        invalidate();
        return super.onApplyWindowInsets(insets);
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        layout = plain || finish < 0 ? PhoneBox.none(w, h) : PhoneBox.of(w, h, density, cutout());
        int cw = MeasureSpec.makeMeasureSpec(layout.screenR - layout.screenL, MeasureSpec.EXACTLY);
        int ch = MeasureSpec.makeMeasureSpec(layout.screenB - layout.screenT, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(cw, ch);
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.layout(layout.screenL, layout.screenT, layout.screenR, layout.screenB);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (layout.mode == PhoneBox.NONE) {
            return;
        }
        float bw = layout.bodyR - layout.bodyL;
        // beside a picture as wide as the view the metal is a hairline; on a whole phone it is the band
        float edge = layout.mode == PhoneBox.BANDS ? Math.max(2f * density, bw * 0.011f) : Math.max(2f * density, bw * 0.024f);
        if (layout.mode == PhoneBox.BODY) {
            Phone5s.buttons(c, layout, finish, density, 255, paint);
        }
        Phone5s.body(c, layout, finish, edge, 255, paint, rc);
        Phone5s.camera(c, layout, finish, 255, paint);
        Phone5s.earpiece(c, layout, finish, density, 255, paint, rc);
        Phone5s.home(c, layout, finish, pressed, density, 255, paint);
        // black under the picture and its cover, to their edge and no further (a wider line would cut the metal beside them)
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.BLACK);
        c.drawRect(layout.screenL, layout.screenT, layout.screenR, layout.screenB, paint);
    }

    /** The gesture handed to the topmost child that shows, in its own coordinates (the picture clamps them to its edge). */
    private void toEdge(MotionEvent e) {
        MotionEvent moved = MotionEvent.obtain(e);
        moved.offsetLocation(-layout.screenL, -layout.screenT);
        edgeTaker.dispatchTouchEvent(moved);
        moved.recycle();
        if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            edgeTaker = null;
        }
    }

    private View topChild() {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            if (getChildAt(i).getVisibility() == VISIBLE) {
                return getChildAt(i);
            }
        }
        return null;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pressed) {
            removeCallbacks(release);
            release.run();        // the guest must not be left with the button down
        }
        super.onDetachedFromWindow();
    }

    /**
     * A touch the children did not take (the picture takes its own): the Home button, or a swipe that begins at the screen's edge;
     * the rest of the frame does nothing.
     */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (edgeTaker != null && e.getActionMasked() != MotionEvent.ACTION_DOWN) {
            toEdge(e);
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                edgeTaker = null;
                if (!layout.home(e.getX(), e.getY())) {
                    if (layout.edge(e.getX(), e.getY(), EDGE_DP * density)) {
                        edgeTaker = topChild();
                        if (edgeTaker != null) {
                            toEdge(e);
                        }
                    }
                    return true;
                }
                if (pressed) {
                    // the second tap came before the first one's release: that goes first, so that iOS sees two presses
                    removeCallbacks(release);
                    release.run();
                }
                pressed = true;
                pressedAt = e.getEventTime();
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                actions.home(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pressed) {
                    removeCallbacks(release);
                    long wait = MIN_PRESS_MS - (e.getEventTime() - pressedAt);
                    if (wait > 0) {
                        postDelayed(release, wait);
                    } else {
                        release.run();
                    }
                }
                return true;
            default:
                return true;
        }
    }
}
