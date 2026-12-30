package com.asoft.ios;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * The setup's ring page (DESIGN.md "Setup"), shown while a setup runs, is paused or stalls, or stopped with a reason: the ring
 * with the percentage inside, "Getting iOS 27", what it does now, what is left (SetupRun says only what the code knows), one
 * button (Pause / Resume / Try again: the setup screen's own handler) and "Show steps". The steps are one list with their state,
 * and at its end the cancel. The setup screens' own sections stay put away while it shows (an "All details" link opened them
 * under the list until 0.2.0; it only made the page longer). It only reads SetupService.state and the plans (SetupState); every action is a handler the screens already have.
 */
final class SetupRunPage {
    /** What the page needs from the setup screens. */
    interface Hooks {
        /** The setup screen's own primary handler (pause, resume, start). */
        void primary();

        /** The question before a cancel (the screen's askCancel). */
        void cancel();
    }

    private final Activity a;
    private final Hooks hooks;
    final LinearLayout root;
    private final SetupRing ring;
    private final TextView title, now, left, foot;
    private final LinearLayout steps;
    private final TextView button, mobile, showSteps, cancel;
    private boolean stepsOpen;

    SetupRunPage(Activity a, Hooks hooks) {
        this.a = a;
        this.hooks = hooks;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        ring = new SetupRing(a);
        root.addView(ring, new LinearLayout.LayoutParams(Ui.dp(a, 190), Ui.dp(a, 190)));
        title = Ui.text(a, root, "", 24, Ui.TEXT);
        title.setTypeface(Ui.SEMI);
        title.setLetterSpacing(-0.02f);
        title.setGravity(Gravity.CENTER);
        ((LinearLayout.LayoutParams) title.getLayoutParams()).topMargin = Ui.dp(a, 24);
        now = Ui.text(a, root, "", 15, Ui.DIM);
        now.setGravity(Gravity.CENTER);
        ((LinearLayout.LayoutParams) now.getLayoutParams()).topMargin = Ui.dp(a, 8);
        left = Ui.text(a, root, "", 13.5f, Ui.FAINT);
        left.setGravity(Gravity.CENTER);
        ((LinearLayout.LayoutParams) left.getLayoutParams()).topMargin = Ui.dp(a, 4);
        button = Ui.primaryButton(a, a.getString(R.string.setup_run_pause_button), v -> hooks.primary());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.topMargin = Ui.dp(a, 24);
        root.addView(button, blp);
        // only while the download waits for Wi-Fi: the way out is here, not in a switch somewhere else
        mobile = Ui.quietLink(a, a.getString(R.string.setup_run_mobile_data_link), v -> SetupService.setWifiOnly(a, false));
        mobile.setTextColor(Ui.LINK);
        mobile.setVisibility(View.GONE);
        root.addView(mobile, new LinearLayout.LayoutParams(-2, -2));
        showSteps = Ui.quietLink(a, a.getString(R.string.setup_run_show_steps_link), v -> {
            stepsOpen = !stepsOpen;
            apply();
        });
        root.addView(showSteps, new LinearLayout.LayoutParams(-2, -2));
        steps = new LinearLayout(a);
        steps.setOrientation(LinearLayout.VERTICAL);
        steps.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = Ui.dp(a, 8);
        root.addView(steps, slp);
        cancel = Ui.quietLink(a, a.getString(R.string.setup_run_cancel_link), v -> hooks.cancel());
        cancel.setTextColor(Ui.RED);
        cancel.setVisibility(View.GONE);
        root.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        foot = Ui.text(a, root, a.getString(R.string.setup_run_charger_note), 12, Ui.FAINT);
        foot.setGravity(Gravity.CENTER);
        ((LinearLayout.LayoutParams) foot.getLayoutParams()).topMargin = Ui.dp(a, 22);
    }

    private void apply() {
        steps.setVisibility(stepsOpen ? View.VISIBLE : View.GONE);
        showSteps.setText(stepsOpen ? R.string.setup_run_hide_steps_link : R.string.setup_run_show_steps_link);
        cancel.setVisibility(stepsOpen ? View.VISIBLE : View.GONE);
        // the ring is smaller beside a long list
        ring.getLayoutParams().width = ring.getLayoutParams().height = Ui.dp(a, stepsOpen ? 110 : 190);
        ring.requestLayout();
    }

    /** Puts the model on screen. @rows the step list (SetupRunPage.Row), @stall dims the ring. */
    void show(SetupRun.Model m, List<Row> rows) {
        ring.set(m.ring, m.centre, m.stall);
        title.setText(m.title);
        now.setText(m.now);
        left.setText(m.left);
        left.setVisibility(m.left.isEmpty() ? View.GONE : View.VISIBLE);
        button.setText(m.button);
        // while it works the button is quiet; at a stall it is the white capsule
        Ui.primaryStyle(a, button, true, false);
        if (!m.stall) {
            button.setBackground(Ui.capsule(a, "", true, null).getBackground());
            button.setTextColor(Ui.TEXT);
        }
        mobile.setVisibility(m.wifiWait ? View.VISIBLE : View.GONE);
        foot.setVisibility(m.stall ? View.GONE : View.VISIBLE);
        steps.removeAllViews();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.heading) {
                TextView h = Ui.text(a, steps, r.label, 12, Ui.FAINT);
                h.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 2));
                continue;
            }
            LinearLayout line = new LinearLayout(a);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
            TextView mark = new TextView(a);
            mark.setText(r.state == Row.DONE ? "✓" : r.state == Row.NOW ? "●" : "○");
            mark.setTextColor(r.state == Row.DONE ? Ui.ROBOT : r.state == Row.NOW ? Ui.RING_B : Ui.FAINT);
            mark.setTextSize(14);
            mark.setMinWidth(Ui.dp(a, 24));
            line.addView(mark);
            TextView t = new TextView(a);
            t.setText(r.label);
            t.setTextSize(15);
            t.setTextColor(r.state == Row.TODO ? Ui.DIM : Ui.TEXT);
            line.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            if (!r.detail.isEmpty()) {
                TextView d = new TextView(a);
                d.setText(r.detail);
                d.setTextSize(13);
                d.setTextColor(Ui.DIM);
                d.setGravity(Gravity.END);
                d.setPadding(Ui.dp(a, 10), 0, 0, 0);
                line.addView(d, new LinearLayout.LayoutParams(-2, -2));
            }
            steps.addView(line, new LinearLayout.LayoutParams(-1, -2));
            Ui.line(a, steps, 0, 0);
        }
    }

    /** One line of the step list: done, now (with its percent or size) or still to come. */
    static final class Row {
        static final int DONE = 0, NOW = 1, TODO = 2;
        final String label, detail;
        final int state;
        final boolean heading;

        Row(String label, int state, String detail, boolean heading) {
            this.label = label;
            this.state = state;
            this.detail = detail == null ? "" : detail;
            this.heading = heading;
        }
    }
}
