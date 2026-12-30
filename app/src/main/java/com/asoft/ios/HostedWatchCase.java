package com.asoft.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/**
 * The hosted watch's screen drawn in an Apple Watch: a midnight aluminium case with the Digital Crown and the side button on its
 * right and a sport band running off the top and the bottom of the phone, as the QEMU-era app drew it (its WatchCase). The children
 * (the guest's picture, the screen-off cover) are laid out at the screen, which keeps the frame's shape, so the picture's touch
 * mapping is the one it has without the case. The geometry is WatchBox's.
 *
 * <p>The crown and the side button are touched: a tap on the crown is Home (the watch's Digital Crown press, the home key), a hold on
 * it holds the home key down; a tap on the side button is the side button, a hold holds it. A vertical drag that starts on the crown
 * turns it, as the QEMU-era app's did: 18 dp of travel is a notch, a notch is 30 wheel units (HostedCrown), the finger moving up
 * is a positive turn, and each notch gives a light tick of the phone's haptics. The turn goes to the engine as the wheel alone
 * (EV_REL REL_WHEEL, no position and no button: watchOS reads the wheel as the Digital Crown, and a pointer would take touches),
 * which needs the pointer device (xnuhost's mouse=1); in a set without it the drag does nothing. A touch that stays within the
 * touch slop is still a tap (Home), and a hold (before any movement) still holds Home. The crown's ridges move with the turn.
 * In the small window the case is not drawn and the screen fills the view.
 */
final class HostedWatchCase extends ViewGroup {
    /** What the crown and the side button do (the activity knows the guest). */
    interface Actions {
        /** A tap on the crown: Home. */
        void crownTap();

        /** The crown held down (true) and let go (false). */
        void crownHold(boolean down);

        /**
         * The crown turned by @units of the wheel (positive: the list moves on down). False when the guest has no pointer
         * device (a set without mouse=1): nothing was sent and the turn does nothing.
         */
        boolean crownTurn(int units);

        /** A tap on the side button. */
        void sideTap();

        /** The side button held down (true) and let go (false). */
        void sideHold(boolean down);
    }

    private static final int HOLD_MS = 550;
    /** The narrowest view (dp) drawn at the phone's own density: in a narrower one everything shrinks with the case. */
    private static final int FULL_WIDTH_DP = 320;

    private final Actions actions;
    private final float density;
    private float d;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rc = new RectF(), caseRect = new RectF(), screenRect = new RectF(), crownRect = new RectF(), sideRect = new RectF();
    private final Path corners = new Path();
    private WatchBox.Layout layout = WatchBox.plain(1, 1);
    private float caseRadius, screenRadius;
    private int frameW, frameH;
    private boolean plain;
    /** The width (px) of the side bar on the left, which the case keeps clear of. */
    private int barWidth;

    private int target = WatchBox.NONE;
    private boolean holding;
    private final HostedCrown crown = new HostedCrown();
    private float downY, lastY;
    private boolean moved;
    /** The crown's ridges' turn (px), so that the crown shows the finger. */
    private float phase;
    private final Runnable hold = () -> {
        if (target != WatchBox.NONE && !moved) {
            holding = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (target == WatchBox.CROWN) {
                HostedWatchCase.this.actions.crownHold(true);
            } else {
                HostedWatchCase.this.actions.sideHold(true);
            }
        }
    };

    HostedWatchCase(Context c, Actions actions) {
        super(c);
        this.actions = actions;
        density = c.getResources().getDisplayMetrics().density;
        d = density;
        setWillNotDraw(false);
        setBackgroundColor(Color.BLACK);
        setContentDescription(c.getString(R.string.hosted_screen_watch_case_desc));
    }

    private float dp(float v) {
        return v * d;
    }

    /** The guest frame's size (0 when not known yet: the watch's own shape). The case follows it. */
    void setFrame(int w, int h) {
        if (w != frameW || h != frameH) {
            frameW = w;
            frameH = h;
            requestLayout();
        }
    }

    /** The side bar's width in pixels (0 when none): the case is scaled to the room right of it. */
    void setBarWidth(int px) {
        if (px != barWidth) {
            barWidth = px;
            requestLayout();
        }
    }

    /** The small window: the screen alone, no case, no band, no buttons. */
    void setPlain(boolean plain) {
        if (this.plain != plain) {
            this.plain = plain;
            requestLayout();
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        d = density * Math.max(0.3f, Math.min(1f, w / (FULL_WIDTH_DP * density)));
        layout = plain ? WatchBox.plain(w, h) : WatchBox.of(w, h, frameW, frameH, dp(54), WatchBox.leftRoom(barWidth, dp(6), dp(18)), dp(11), dp(72));
        WatchBox.Layout l = layout;
        caseRect.set(l.caseL, l.caseT, l.caseR, l.caseB);
        screenRect.set(l.screenL, l.screenT, l.screenR, l.screenB);
        caseRadius = caseRect.width() * 0.27f;
        screenRadius = screenRect.width() * 0.21f;
        // a 41 mm watch: the crown ~16% of the case's height and out ~2.5 mm, the side button ~27% long
        crownRect.set(caseRect.right - dp(9), l.crownCy - dp(33), caseRect.right + dp(21), l.crownCy + dp(33));
        sideRect.set(caseRect.right - dp(4), l.sideCy - dp(50), caseRect.right + dp(10), l.sideCy + dp(50));
        int cw = MeasureSpec.makeMeasureSpec(Math.max(1, Math.round(screenRect.width())), MeasureSpec.EXACTLY);
        int ch = MeasureSpec.makeMeasureSpec(Math.max(1, Math.round(screenRect.height())), MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(cw, ch);
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int sl = Math.round(screenRect.left), st = Math.round(screenRect.top);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.layout(sl, st, sl + v.getMeasuredWidth(), st + v.getMeasuredHeight());
        }
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (plain) {
            return;
        }
        float h = getHeight();
        // the band: a sport band in storm blue, wider than half the case, under the case's ends
        float bandW = caseRect.width() * 0.56f, bx = caseRect.centerX() - bandW / 2;
        fill.setShader(new LinearGradient(bx, 0, bx + bandW, 0, new int[] {0xff2b4a6e, 0xff3d6694, 0xff2b4a6e}, null, Shader.TileMode.CLAMP));
        rc.set(bx, -dp(40), bx + bandW, caseRect.top + dp(36));
        cv.drawRoundRect(rc, dp(28), dp(28), fill);
        rc.set(bx, caseRect.bottom - dp(36), bx + bandW, h + dp(40));
        cv.drawRoundRect(rc, dp(28), dp(28), fill);
        fill.setShader(null);
        // the band's holes down the lower strap, the pin in one of them, and a thin metal pin across the upper strap's end
        fill.setColor(0xff1d3550);
        float holeY = caseRect.bottom + dp(58), gap = dp(21);
        for (int i = 0; i < 7 && holeY + gap < h; i++, holeY += gap) {
            cv.drawCircle(caseRect.centerX(), holeY, dp(4.2f), fill);
        }
        fill.setColor(0xffd0d2d6);
        cv.drawCircle(caseRect.centerX(), caseRect.bottom + dp(58) + 2 * gap, dp(3), fill);
        fill.setColor(0xff9a9ca2);
        rc.set(bx + dp(10), dp(24), bx + bandW - dp(10), dp(30));
        cv.drawRoundRect(rc, dp(3), dp(3), fill);

        // the crown and the side button first: the case covers their inner ends
        drawCrown(cv);
        drawSide(cv);

        // the case: midnight aluminium, a lighter rim, then the glass: black to the screen's edge
        fill.setShader(new LinearGradient(0, caseRect.top, 0, caseRect.bottom, new int[] {0xff4b4b52, 0xff2a2a2f, 0xff1b1b1f}, null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(caseRect, caseRadius, caseRadius, fill);
        fill.setShader(null);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(1.5f));
        line.setColor(0x66ffffff);
        rc.set(caseRect);
        rc.inset(dp(1), dp(1));
        cv.drawRoundRect(rc, caseRadius, caseRadius, line);
        fill.setColor(Color.BLACK);
        rc.set(screenRect);
        rc.inset(-dp(4), -dp(4));
        cv.drawRoundRect(rc, screenRadius + dp(4), screenRadius + dp(4), fill);
    }

    /** The Digital Crown seen from the front: a knurled cylinder on its side. */
    private void drawCrown(Canvas cv) {
        RectF r = crownRect;
        fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, new int[] {0xff303036, 0xff7c7c84, 0xff9a9aa2, 0xff6c6c74, 0xff2a2a30}, null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(r, dp(7), dp(7), fill);
        fill.setShader(null);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(1.6f));
        float gap = dp(4.6f), start = r.top + ((phase % gap) + gap) % gap;
        cv.save();
        cv.clipRect(r.left + dp(8), r.top, r.right - dp(3), r.bottom);
        for (float y = start; y < r.bottom; y += gap) {
            float edge = Math.min(y - r.top, r.bottom - y) / (r.height() / 2);
            line.setColor(Color.argb((int) (40 + 150 * Math.min(1, edge * 1.4f)), 0, 0, 0));
            cv.drawLine(r.left, y, r.right, y, line);
        }
        cv.restore();
        line.setColor(0x55ffffff);
        line.setStrokeWidth(dp(1));
        cv.drawLine(r.left + dp(9), r.top + dp(1), r.right - dp(4), r.top + dp(1), line);
        line.setColor(0x88c8c8d0);
        line.setStrokeWidth(dp(2));
        cv.drawLine(r.right - dp(2), r.top + dp(6), r.right - dp(2), r.bottom - dp(6), line);
    }

    private void drawSide(Canvas cv) {
        RectF r = sideRect;
        fill.setShader(new LinearGradient(r.left, 0, r.right, 0, new int[] {0xff3a3a40, 0xff8a8a92, 0xff4a4a50}, null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(r, dp(5), dp(5), fill);
        fill.setShader(null);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(1));
        line.setColor(0x55ffffff);
        cv.drawLine(r.right - dp(2), r.top + dp(5), r.right - dp(2), r.bottom - dp(5), line);
    }

    @Override
    protected void dispatchDraw(Canvas cv) {
        super.dispatchDraw(cv);
        if (plain) {
            return;
        }
        // the screen's round corners: the case's black over the children's square corners
        corners.rewind();
        corners.addRect(screenRect, Path.Direction.CW);
        corners.addRoundRect(screenRect, screenRadius, screenRadius, Path.Direction.CCW);
        corners.setFillType(Path.FillType.EVEN_ODD);
        fill.setColor(Color.BLACK);
        cv.drawPath(corners, fill);
    }

    /** A touch the children did not take (the picture takes its own): the crown and the side button. */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                target = WatchBox.target(layout, e.getX(), e.getY(), dp(26), sideRect.height() / 2 + dp(14), dp(90));
                holding = false;
                moved = false;
                downY = lastY = e.getY();
                crown.reset();
                if (target != WatchBox.NONE) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    postDelayed(hold, HOLD_MS);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (target == WatchBox.CROWN && !holding) {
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
                if (target != WatchBox.NONE) {
                    boolean crown = target == WatchBox.CROWN;
                    if (holding) {
                        if (crown) {
                            actions.crownHold(false);
                        } else {
                            actions.sideHold(false);
                        }
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP && !moved) {
                        if (crown) {
                            actions.crownTap();
                        } else {
                            actions.sideTap();
                        }
                    }
                }
                target = WatchBox.NONE;
                holding = false;
                moved = false;
                return true;
            default:
                return true;
        }
    }

    /**
     * One notch of the crown (@units of the wheel, signed), from the finger or the phone's volume keys: a tick of the haptics and
     * the ridges' step when the guest takes it. False when it does not (no pointer device): nothing happens.
     */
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
