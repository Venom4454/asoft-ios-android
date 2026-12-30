package com.asoft.ios;

import android.app.Activity;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Arrays;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * visionOS in ordinary phone goggles (Cardboard's kind): while it is on, the display thread draws the frame once for each eye with
 * the lens's distortion (cpp/goggles.c, HostedLens), and a clear view over the picture takes every touch as the goggles' button
 * (HostedLens.Button): a short press is a click at the pointer in the middle (sent when the finger goes up); holding it and turning
 * the head drags; held with the head still, about a second is Home and two seconds leave, as Android's back does. No bar and no crown are shown then (the volume keys still turn the
 * crown). Both eyes get the guest's one picture: there is no depth yet
 * (notes/VISIONOS-VR.md). HostedScreenActivity owns it; UI thread only.
 */
final class HostedGoggles {
    static {
        System.loadLibrary("xhscreen");
    }

    /** HostedLens.params, or null: off. */
    private static native void nSet(float[] params);

    /** 1: the picture is on the screen, 0: not yet, -1: this phone cannot draw it. */
    private static native int nState();

    /** What the goggles need of the screen. */
    interface Host {
        void gogglesClick(boolean down);

        void gogglesHome();

        void gogglesRecentre();

        /** The head's pose now {w, x, y, z}, or null: not tracked, or the sensor is silent. */
        double[] gogglesPose();

        /** The drag's finger (HostedLens.Button.Out): MotionEvent's ACTION_DOWN, _MOVE or _UP. */
        void gogglesDrag(int action, double u, double v);

        /** The numbers the picture is drawn with now (HostedLens.params), null: no goggles. For the camera behind it. */
        void gogglesLens(float[] params);

        /** The head follows the phone now: the first press is for looking straight ahead. */
        boolean gogglesHead();

        /** Everything that lies over the picture goes (true) or comes back (false). */
        void gogglesShown(boolean on);
    }

    private static final String TAG = "hosted";
    /** Without a drawn picture for so long after the start: this screen's frames come another way (the copy path). */
    private static final long NO_PICTURE_MS = 3000;
    /** A click's down to its up: the guest sees a press. */
    private static final long CLICK_MS = 100;
    /** How often the head is looked at while the button is held. */
    private static final long LOOK_MS = 10;

    private final Activity activity;
    private final HostedScreenView screen;
    private final Host host;
    private final View glass;
    private HostedLens.Button button;
    private float[] sent;
    private boolean on;
    private long since;
    private final Runnable held = () -> {
        if (button != null) {
            button.held();
        }
    };
    /** Let go now, this is Home. */
    private final Runnable homeReady;
    private boolean clicking;
    private final Runnable released = this::release;
    private boolean touching;
    private final Runnable look = new Runnable() {
        @Override
        public void run() {
            if (button == null) {
                return;
            }
            button.look(SystemClock.uptimeMillis(), host.gogglesPose());
            if (button.dragging()) {
                glass.removeCallbacks(held);
                glass.removeCallbacks(homeReady);
            }
            if (touching || button.dragging()) {
                glass.postDelayed(this, LOOK_MS);
            }
        }
    };

    HostedGoggles(Activity activity, HostedScreenView screen, Host host) {
        this.activity = activity;
        this.screen = screen;
        this.host = host;
        glass = new View(activity);
        glass.setContentDescription(activity.getString(R.string.vision_goggles_glass_desc));
        homeReady = () -> glass.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        glass.setOnTouchListener((v, e) -> touched(e));
        glass.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> send());
    }

    boolean on() {
        return on;
    }

    /** Puts the goggles' view into @frame right above the picture, so that the cover and the boot screen stay over it. */
    void enter(FrameLayout frame, View picture) {
        if (on) {
            return;
        }
        on = true;
        since = SystemClock.uptimeMillis();
        boolean head = host.gogglesHead();
        button = new HostedLens.Button(new HostedLens.Button.Out() {
            @Override
            public void click() {
                release();
                glass.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                clicking = true;
                host.gogglesClick(true);
                glass.postDelayed(released, CLICK_MS);
            }

            @Override
            public void home() {
                host.gogglesHome();
            }

            @Override
            public void recentre() {
                glass.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                host.gogglesRecentre();
            }

            @Override
            public void leave() {
                glass.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                HostedGoggles.this.leave();
            }

            @Override
            public void dragDown(double u, double v) {
                release();
                glass.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                host.gogglesDrag(MotionEvent.ACTION_DOWN, u, v);
            }

            @Override
            public void dragMove(double u, double v) {
                host.gogglesDrag(MotionEvent.ACTION_MOVE, u, v);
            }

            @Override
            public void dragUp() {
                host.gogglesDrag(MotionEvent.ACTION_UP, 0.5, 0.5);
            }
        }, head, screen.frameWidth(), screen.frameHeight());
        frame.addView(glass, frame.indexOfChild(picture) + 1,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.gogglesShown(true);
        toast(activity.getString(head ? R.string.vision_goggles_enter_head_toast : R.string.vision_goggles_enter_toast));
        Log.i(TAG, "goggles: on");
    }

    void leave() {
        if (!on) {
            return;
        }
        on = false;
        glass.removeCallbacks(held);
        glass.removeCallbacks(homeReady);
        glass.removeCallbacks(released);
        glass.removeCallbacks(look);
        touching = false;
        release();
        button.finish();
        button = null;
        sent = null;
        nSet(null);
        host.gogglesLens(null);
        ViewGroup parent = (ViewGroup) glass.getParent();
        if (parent != null) {
            parent.removeView(glass);
        }
        host.gogglesShown(false);
        Log.i(TAG, "goggles: off");
    }

    /** From the screen's poll: the frame's size may have changed; a phone that cannot draw the goggles is told so and gets its picture back. */
    void poll() {
        if (!on) {
            return;
        }
        send();
        int state = nState();
        if (state < 0 || state == 0 && screen.picture() && !screen.ownBuffers() && SystemClock.uptimeMillis() - since > NO_PICTURE_MS) {
            Log.i(TAG, "goggles: not possible here (state " + state + ", own buffers " + screen.ownBuffers() + ")");
            leave();
            toast(activity.getString(R.string.vision_goggles_unsupported_toast));
        }
    }

    private void send() {
        if (!on) {
            return;
        }
        DisplayMetrics m = new DisplayMetrics();
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        float[] p = HostedLens.params(glass.getWidth(), glass.getHeight(), HostedLens.dpi(m.xdpi, m.densityDpi),
                HostedLens.dpi(m.ydpi, m.densityDpi), screen.frameWidth(), screen.frameHeight(), HostedPrefs.goggleEyes(activity),
                HostedPrefs.goggleSize(activity));
        if (p != null && !Arrays.equals(p, sent)) {
            sent = p;
            nSet(p);
            host.gogglesLens(p);
        }
    }

    private void release() {
        if (clicking) {
            clicking = false;
            host.gogglesClick(false);
        }
    }

    private boolean touched(MotionEvent e) {
        if (button == null) {
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                release();
                button.down(SystemClock.uptimeMillis(), host.gogglesPose());
                touching = true;
                glass.postDelayed(homeReady, HostedLens.Button.HOME_MS);
                glass.postDelayed(held, HostedLens.Button.LEAVE_MS);
                glass.removeCallbacks(look);
                glass.postDelayed(look, LOOK_MS);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                glass.removeCallbacks(held);
                glass.removeCallbacks(homeReady);
                touching = false;
                button.up(SystemClock.uptimeMillis(), e.getActionMasked() == MotionEvent.ACTION_CANCEL);
                break;
            default:
                break;      // where the finger is, and any second finger, say nothing
        }
        return true;
    }

    private void toast(String s) {
        Toast.makeText(activity, s, Toast.LENGTH_LONG).show();
    }

    // ---- the lenses (a long press of the bar's goggles button) ------------------------------------------------------------

    /** Two numbers to fit the goggles: the lenses' distance and the picture's size, each with less and more. Kept at once. */
    static void adjust(Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        row(a, col, a.getString(R.string.vision_goggles_eyes_label), v -> a.getString(R.string.vision_goggles_mm_value, v),
                HostedPrefs.goggleEyes(a), 1, v -> {
                    HostedPrefs.setGoggleEyes(a, v);
                    return HostedPrefs.goggleEyes(a);
                });
        row(a, col, a.getString(R.string.vision_goggles_size_label), v -> a.getString(R.string.hosted_display_zoom_percent_label, v),
                HostedPrefs.goggleSize(a), HostedLens.SIZE_STEP, v -> {
                    HostedPrefs.setGoggleSize(a, v);
                    return HostedPrefs.goggleSize(a);
                });
        new Ask(a).setTitle(R.string.vision_goggles_title)
                .setMessage(R.string.vision_goggles_adjust_message)
                .setView(col).setPositiveButton(R.string.logs_done_button, null).show();
    }

    private static void row(Activity a, LinearLayout to, String label, IntFunction<String> words, int now, int step, IntUnaryOperator keep) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = Ui.text(a, row, label, 16, Ui.TEXT);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        int[] value = {now};
        TextView less = sign(a, row, "\u2212", a.getString(R.string.vision_goggles_less_desc, label));
        TextView number = Ui.text(a, row, words.apply(now), 16, Ui.TEXT);
        number.setGravity(Gravity.CENTER);
        number.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(a, 72), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView more = sign(a, row, "+", a.getString(R.string.vision_goggles_more_desc, label));
        less.setOnClickListener(v -> number.setText(words.apply(value[0] = keep.applyAsInt(value[0] - step))));
        more.setOnClickListener(v -> number.setText(words.apply(value[0] = keep.applyAsInt(value[0] + step))));
        to.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 52)));
    }

    private static TextView sign(Activity a, LinearLayout row, String s, String says) {
        TextView t = Ui.text(a, row, s, 24, Ui.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(says);
        t.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        return t;
    }
}
