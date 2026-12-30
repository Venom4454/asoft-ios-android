package com.asoft.ios;

import android.app.Activity;
import android.app.Dialog;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings > Controller > Sensitivity, per model of controller like its buttons: how fast the pointer and the look
 * go, the two dead zones and the curve, tried at once in a field with the app's ring (the same PadCore as over
 * visionOS, the same drawing). By touch, or by the controller itself: its D-pad chooses a row and changes a slider, A
 * takes the chosen row, B leaves; a stick or a button puts the controller back at the ring.
 */
final class HostedSensitivity implements PadCore.Out {
    /** One slider: its scale, what it reads and writes of the mapping, and how its value is said. */
    private static final class Row {
        String name;
        PadMapping.Scale scale;
        java.util.function.ToDoubleFunction<PadMapping> get;
        java.util.function.ObjDoubleConsumer<PadMapping> set;
        java.util.function.DoubleFunction<String> say;
    }

    private final Activity a;
    private final InputDevice device;
    private final String model;
    private final PadMapping mapping;
    private final PadCore core = new PadCore(this);
    private final PadTargets targets = new PadTargets();
    private final List<View> controls = new ArrayList<>();
    private final List<Runnable> shows = new ArrayList<>();
    private HostedPadField field;
    private HostedPadView ring;
    private HostedStickGauge left, right;
    private Dialog dialog;
    private int chosen;
    /** The D-pad was used last: A takes the chosen row, else it pinches at the ring. */
    private boolean menu, pinching, frameWanted;
    private int hatX, hatY;

    private final Choreographer.FrameCallback frame = now -> {
        frameWanted = false;
        if (dialog != null && dialog.isShowing()) {
            core.tick(System.nanoTime());
            run();
        }
    };

    private HostedSensitivity(Activity a, InputDevice d) {
        this.a = a;
        this.device = d;
        model = HostedPad.model(d);
        mapping = HostedPad.load(a, d);
    }

    /** @aspect: the guest picture's width over its height (0: not known). */
    static void show(Activity a, InputDevice d, double aspect) {
        if (d != null) {
            new HostedSensitivity(a, d).open(aspect > 0 ? aspect : 16.0 / 9);
        }
    }

    private void open(double aspect) {
        core.settings(HostedPrefs.padSteps(a), PadCore.AIR_OFF);
        core.pointer.aspect = aspect;
        core.mapping(device.getId(), mapping);
        dialog = new Dialog(a, android.R.style.Theme_Material_NoActionBar) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent e) {
                return key(e) || super.dispatchKeyEvent(e);
            }

            @Override
            public boolean dispatchGenericMotionEvent(MotionEvent e) {
                return motion(e) || super.dispatchGenericMotionEvent(e);
            }
        };
        // lying: the field and the sticks on the left, the sliders on the right with the whole height to scroll in
        android.util.DisplayMetrics screen = a.getResources().getDisplayMetrics();
        boolean wide = screen.widthPixels > screen.heightPixels;
        int pad = Ui.dp(a, 16);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(pad, pad, pad, pad);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            // clear of the clock, the camera hole and the navigation bar
            android.view.DisplayCutout hole = in.getDisplayCutout();
            v.setPadding(pad + Math.max(in.getSystemWindowInsetLeft(), hole == null ? 0 : hole.getSafeInsetLeft()),
                    pad + Math.max(in.getSystemWindowInsetTop(), hole == null ? 0 : hole.getSafeInsetTop()),
                    pad + Math.max(in.getSystemWindowInsetRight(), hole == null ? 0 : hole.getSafeInsetRight()),
                    pad + Math.max(in.getSystemWindowInsetBottom(), hole == null ? 0 : hole.getSafeInsetBottom()));
            return in;
        });
        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        Ui.text(a, page, a.getString(R.string.controller_sensitivity_title, device.getName()), 18, Ui.TEXT);
        Ui.text(a, page, a.getString(R.string.controller_sensitivity_intro_body), 13, Ui.DIM);

        // the field has the guest picture's shape: the ring goes over it as fast as over visionOS
        int w = wide ? (int) (screen.widthPixels * 0.42) - 2 * pad : screen.widthPixels - 2 * pad;
        int h = (int) Math.min(w / aspect, screen.heightPixels * (wide ? 0.42 : 0.3));
        FrameLayout box = new FrameLayout(a);
        field = new HostedPadField(a, targets);
        ring = new HostedPadView(a);
        box.addView(field);
        box.addView(ring);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (h * aspect), h);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = Ui.dp(a, 8);
        page.addView(box, lp);

        LinearLayout sticks = new LinearLayout(a);
        left = new HostedStickGauge(a, a.getString(R.string.controller_left_stick_label));
        right = new HostedStickGauge(a, a.getString(R.string.controller_right_stick_label));
        sticks.addView(left, new LinearLayout.LayoutParams(0, Ui.dp(a, 96), 1));
        sticks.addView(right, new LinearLayout.LayoutParams(0, Ui.dp(a, 96), 1));
        page.addView(sticks, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        for (Row r : rows()) {
            slider(col, r);
        }
        tap(col, () -> a.getString(R.string.controller_sensitivity_invert_look_row,
                        a.getString(mapping.inverted(PadMapping.Work.LOOK, true) ? R.string.settings_toggle_on : R.string.settings_toggle_off)),
                () -> mapping.invert(PadMapping.Work.LOOK, true, !mapping.inverted(PadMapping.Work.LOOK, true)));
        tap(col, () -> a.getString(R.string.controller_reset_row), mapping::resetSensitivity);
        tap(col, () -> a.getString(R.string.logs_done_button), null);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(col);
        int match = ViewGroup.LayoutParams.MATCH_PARENT;
        if (wide) {
            root.addView(page, new LinearLayout.LayoutParams(0, match, 0.46f));
            LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, match, 0.54f);
            side.leftMargin = Ui.dp(a, 24);
            root.addView(scroll, side);
        } else {
            root.addView(page, new LinearLayout.LayoutParams(match, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, new LinearLayout.LayoutParams(match, 0, 1));
        }

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            core.releaseAll();
            Choreographer.getInstance().removeFrameCallback(frame);
        });
        changed(false);
        dialog.show();
    }

    private String percent(double share) {
        return a.getString(R.string.controller_percent_value, Math.round(share * 100));
    }

    private static Row row(String name, PadMapping.Scale scale, java.util.function.ToDoubleFunction<PadMapping> get,
            java.util.function.ObjDoubleConsumer<PadMapping> set, java.util.function.DoubleFunction<String> say) {
        Row r = new Row();
        r.name = name;
        r.scale = scale;
        r.get = get;
        r.set = set;
        r.say = say;
        return r;
    }

    private List<Row> rows() {
        List<Row> l = new ArrayList<>();
        l.add(row(a.getString(R.string.controller_pointer_speed_label), PadMapping.SPEED, m -> m.speed, (m, v) -> m.speed = v,
                v -> percent(v / PadMapping.SPEED.normal)));
        l.add(row(a.getString(R.string.controller_look_speed_label), PadMapping.LOOK_SPEED, m -> m.look, (m, v) -> m.look = v, this::percent));
        l.add(row(a.getString(R.string.controller_dead_zone_left_label), PadMapping.DEAD_ZONE, m -> m.dead, (m, v) -> m.dead = v, this::percent));
        l.add(row(a.getString(R.string.controller_dead_zone_right_label), PadMapping.DEAD_ZONE, m -> m.deadRight, (m, v) -> m.deadRight = v,
                this::percent));
        l.add(row(a.getString(R.string.controller_curve_label), PadMapping.CURVE, m -> m.curve, (m, v) -> m.curve = v, this::percent));
        return l;
    }

    private void slider(LinearLayout col, Row r) {
        TextView words = Ui.text(a, col, "", 15, Ui.TEXT);
        words.setPadding(0, Ui.dp(a, 6), 0, 0);
        SeekBar bar = new SeekBar(a);
        bar.setMax(r.scale.steps());
        bar.setFocusable(false);
        col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 36)));
        shows.add(() -> {
            words.setText(a.getString(R.string.controller_binding_row, r.name, r.say.apply(r.get.applyAsDouble(mapping))));
            bar.setProgress(r.scale.position(r.get.applyAsDouble(mapping)));
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int position, boolean user) {
                if (user) {
                    r.set.accept(mapping, r.scale.at(position));
                    changed(true);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        bar.setTag(r);
        controls.add(bar);
    }

    private void tap(LinearLayout col, java.util.function.Supplier<String> words, Runnable then) {
        TextView t = Ui.text(a, col, "", 16, Ui.TEXT);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 48)));
        shows.add(() -> t.setText(words.get()));
        t.setOnClickListener(v -> {
            if (then == null) {
                dialog.dismiss();
            } else {
                then.run();
                changed(true);
            }
        });
        controls.add(t);
    }

    /** Everything says the mapping as it is; @keep: it is kept, and the ring goes by it from now on. */
    private void changed(boolean keep) {
        if (keep) {
            HostedPrefs.setPadMap(a, model, mapping.write());
            core.mapping(device.getId(), mapping);
        }
        for (Runnable r : shows) {
            r.run();
        }
        left.dead(mapping.dead);
        right.dead(mapping.deadRight);
    }

    private void choose(int to) {
        controls.get(chosen).setBackground(null);
        chosen = Math.floorMod(to, controls.size());
        View v = controls.get(chosen);
        v.setBackgroundColor(0x40ffffff);
        v.requestRectangleOnScreen(new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()));
    }

    // the D-pad in the page: up and down choose, left and right change the chosen slider
    private void arrow(int dx, int dy) {
        if (!menu) {
            menu = true;
            choose(chosen);
            if (dx == 0) {
                return;
            }
        }
        if (dy != 0) {
            choose(chosen + dy);
        } else if (controls.get(chosen) instanceof SeekBar) {
            Row r = (Row) controls.get(chosen).getTag();
            r.set.accept(mapping, r.scale.at(r.scale.position(r.get.applyAsDouble(mapping)) + dx));
            changed(true);
        }
    }

    private void atRing() {
        if (menu) {
            menu = false;
            controls.get(chosen).setBackground(null);
        }
    }

    private boolean key(KeyEvent e) {
        InputDevice from = e.getDevice();
        int code = e.getKeyCode();
        boolean press = e.getAction() == KeyEvent.ACTION_DOWN;
        if (from == null || HostedPad.kindOf(from) != PadMap.Kind.CONTROLLER || code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN || e.getAction() != KeyEvent.ACTION_DOWN && e.getAction() != KeyEvent.ACTION_UP) {
            return false;
        }
        if (code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (press) {
                arrow(code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0,
                        code == KeyEvent.KEYCODE_DPAD_UP ? -1 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0);
            }
            return true;
        }
        PadMapping.Action does = mapping.action(code == 0 ? PadMapping.SCAN + e.getScanCode() : code);
        if (menu && does == PadMapping.Action.PINCH) {
            if (press && e.getRepeatCount() == 0 && !(controls.get(chosen) instanceof SeekBar)) {
                controls.get(chosen).performClick();
            }
            return true;
        }
        if (does == PadMapping.Action.HOME || code == KeyEvent.KEYCODE_BACK) {
            if (!press) {
                dialog.dismiss();
            }
            return true;
        }
        atRing();
        core.mapping(e.getDeviceId(), mapping);
        boolean taken = core.key(e.getDeviceId(), code, e.getScanCode(), press, e.getRepeatCount(), System.nanoTime());
        run();
        return taken;
    }

    private boolean motion(MotionEvent e) {
        InputDevice from = e.getDevice();
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || from == null || HostedPad.kindOf(from) != PadMap.Kind.CONTROLLER) {
            return false;
        }
        float[] values = new float[PadMapping.AXES];
        HostedPad.axes(e, from, values);
        float[] triggers = HostedPad.triggers(e, from);
        left.stick(values[PadMapping.AXIS_X], values[PadMapping.AXIS_Y]);
        boolean rx = HostedPad.rightStick(from) == PadMap.RX_RY;
        float x = values[rx ? PadMapping.AXIS_RX : PadMapping.AXIS_Z], y = values[rx ? PadMapping.AXIS_RY : PadMapping.AXIS_RZ];
        right.stick(x, y);
        // the hat is the page's D-pad, not the walk's
        int hx = Math.round(values[PadMapping.AXIS_HAT_X]), hy = Math.round(values[PadMapping.AXIS_HAT_Y]);
        values[PadMapping.AXIS_HAT_X] = values[PadMapping.AXIS_HAT_Y] = 0;
        if (hx != hatX && hx != 0) {
            arrow(hx, 0);
        }
        if (hy != hatY && hy != 0) {
            arrow(0, hy);
        }
        hatX = hx;
        hatY = hy;
        if (Math.hypot(values[PadMapping.AXIS_X], values[PadMapping.AXIS_Y]) > mapping.dead || Math.hypot(x, y) > mapping.deadRight
                || triggers[0] > PadCore.TRIGGER_ON || triggers[1] > PadCore.TRIGGER_ON) {
            atRing();
        }
        core.mapping(e.getDeviceId(), mapping);
        core.axes(e.getDeviceId(), values, triggers[0], triggers[1], System.nanoTime());
        run();
        return true;
    }

    private void run() {
        if (core.needsTick() && !frameWanted) {
            frameWanted = true;
            Choreographer.getInstance().postFrameCallback(frame);
        }
    }

    // ---- what PadCore says ----------------------------------------------------------------------------------------

    @Override
    public void pinch(int action, double u, double v) {
        pinching = action != PadCore.UP;
        if (action == PadCore.DOWN) {
            targets.pinch(u, v, core.pointer.aspect);
        }
        field.invalidate();
        pointer(u, v, core.shown());
    }

    @Override
    public void pointer(double u, double v, boolean shown) {
        ring.show(u, v, shown, pinching, new int[] {0, 0, ring.getWidth(), ring.getHeight()}, null);
    }

    @Override
    public void home() {
    }

    @Override
    public void recentre() {
        field.looks(0, 0);
    }

    @Override
    public void look(double yaw, double pitch) {
        field.looks(yaw, pitch);
    }

    @Override
    public void walk(double x, double z) {
    }

    @Override
    public void volume(boolean up, boolean press) {
    }
}
