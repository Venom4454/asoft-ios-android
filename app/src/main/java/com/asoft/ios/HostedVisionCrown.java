package com.asoft.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * visionOS's Digital Crown on the landscape screen: a knurled aluminium wheel in its collar at the
 * right edge in the middle of the picture. visionOS uses the crown for Home (a press), for "Adjust Immersion" (a turn) and for
 * recentring. The touches are the watch's (HostedWatchCase): a tap is the crown's press (the home key), a hold holds the home key
 * down, a vertical drag turns it by notches (HostedCrown: 18 dp of travel is a notch, the finger moving up is a positive turn,
 * more immersion). A kernel with the crown's device gets STEPS_PER_NOTCH crown steps a notch; an older one takes no turn
 * (visionOS has no pointer device whose wheel could carry it).
 */
final class HostedVisionCrown extends View {
    /** What the crown does (the activity knows the guest): the watch's three crown actions. */
    interface Actions {
        void crownTap();

        void crownHold(boolean down);

        /** False when the guest takes no turn: nothing was sent. */
        boolean crownTurn(int units);
    }

    private static final int HOLD_MS = 550;
    /** The bar's size in dp. */
    static final int WIDTH_DP = 30, HEIGHT_DP = 96;

    private final Actions actions;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rc = new RectF();
    /** The metal's shades, made once per size. */
    private Shader collarShade, wheelShade, faceShade;
    private float builtW, builtH;
    private final HostedCrown crown = new HostedCrown();
    private boolean holding, moved;
    private float downY, lastY;
    /** The ridges' turn (px), so that the crown shows the finger. */
    private float phase;
    private final Runnable hold = () -> {
        if (!moved) {
            holding = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            HostedVisionCrown.this.actions.crownHold(true);
        }
    };

    HostedVisionCrown(Context c, Actions actions) {
        super(c);
        this.actions = actions;
        density = c.getResources().getDisplayMetrics().density;
        setContentDescription(c.getString(R.string.hosted_screen_vision_crown_desc));
    }

    private float dp(float v) {
        return v * density;
    }

    /** The crown from the side: its aluminium collar at the screen's edge and the knurled wheel standing out of it. */
    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w != builtW || h != builtH) {
            build(w, h);
        }
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        fill.setShader(collarShade);
        rc.set(w - dp(11), 0, w + dp(12), h);
        cv.drawRoundRect(rc, dp(9), dp(9), fill);
        fill.setShader(wheelShade);
        rc.set(dp(3), dp(8), w - dp(6), h - dp(8));
        cv.drawRoundRect(rc, dp(6), dp(6), fill);
        fill.setShader(null);
        // the knurls: a dark groove with its lit lower edge, fainter where the wheel turns away
        float gap = dp(4.6f), start = rc.top + ((phase % gap) + gap) % gap;
        cv.save();
        cv.clipRect(rc.left, rc.top + dp(1), rc.right, rc.bottom - dp(1));
        for (float y = start; y < rc.bottom; y += gap) {
            float edge = Math.max(0, Math.min(y - rc.top, rc.bottom - y) / (rc.height() / 2));
            float seen = Math.min(1, edge * 1.6f);
            line.setStrokeWidth(dp(1.5f));
            line.setColor((int) (60 + 110 * seen) << 24);
            cv.drawLine(rc.left + dp(3), y, rc.right, y, line);
            line.setStrokeWidth(dp(0.8f));
            line.setColor((int) (70 * seen) << 24 | 0xffffff);
            cv.drawLine(rc.left + dp(3), y + dp(1.3f), rc.right, y + dp(1.3f), line);
        }
        cv.restore();
        // the wheel's face, a polished rim
        fill.setShader(faceShade);
        rc.set(dp(3), dp(10), dp(6.5f), h - dp(10));
        cv.drawRoundRect(rc, dp(1.7f), dp(1.7f), fill);
        fill.setShader(null);
    }

    private void build(float w, float h) {
        builtW = w;
        builtH = h;
        collarShade = new LinearGradient(0, 0, 0, h, new int[] {0xff3b3d44, 0xff8d919c, 0xffb9bcc6, 0xff777b86, 0xff2e3036},
                new float[] {0f, 0.22f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        wheelShade = new LinearGradient(0, dp(8), 0, h - dp(8), new int[] {0xff34363d, 0xffaeb2bd, 0xffe4e6ec, 0xff8b8f9a, 0xff2a2c32},
                new float[] {0f, 0.24f, 0.40f, 0.70f, 1f}, Shader.TileMode.CLAMP);
        faceShade = new LinearGradient(0, dp(10), 0, h - dp(10), new int[] {0xff5a5d66, 0xfff6f7fa, 0xff50535b},
                new float[] {0f, 0.38f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                holding = false;
                moved = false;
                downY = lastY = e.getY();
                crown.reset();
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                postDelayed(hold, HOLD_MS);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!holding) {
                    float y = e.getY();
                    if (!moved && HostedCrown.moved(y - downY, ViewConfiguration.get(getContext()).getScaledTouchSlop())) {
                        moved = true;
                        removeCallbacks(hold);
                    }
                    if (moved) {
                        float dy = y - lastY;
                        phase += dy;
                        int notches = crown.drag(dy, dp(HostedCrown.NOTCH_DP));
                        for (int n = Math.abs(notches); n > 0; n--) {
                            turn(notches > 0 ? HostedCrown.PER_NOTCH : -HostedCrown.PER_NOTCH);
                        }
                        invalidate();
                    }
                    lastY = y;
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(hold);
                if (holding) {
                    actions.crownHold(false);
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP && !moved) {
                    actions.crownTap();
                }
                holding = false;
                moved = false;
                return true;
            default:
                return true;
        }
    }

    /** One notch (@units of the wheel, signed), from the finger or the phone's volume keys. False when the guest takes none. */
    boolean turn(int units) {
        if (!actions.crownTurn(units)) {
            return false;
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        phase -= Math.signum(units) * dp(HostedCrown.NOTCH_DP) / 2;
        invalidate();
        return true;
    }
}
