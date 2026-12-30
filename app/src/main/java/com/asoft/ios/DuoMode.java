package com.asoft.ios;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.hardware.Sensor;
import android.hardware.SensorManager;

/**
 * How the iPhone Duo is held on this phone, chosen in its Details: by the fold bar (the drawn Duo and the control that bends it), by
 * the phone's own hinge, or one screen that stays. Kept in the Duo's own preferences.
 */
final class DuoMode {
    enum Way { BAR, HINGE, ONE }

    /** ONE's screen and how the phone is held for it. */
    enum Screen {
        COVER_UPRIGHT("Cover, upright", DuoGeometry.COVER, true), COVER_SIDEWAYS("Cover, sideways", DuoGeometry.COVER, false),
        INNER_SIDEWAYS("Inner, sideways", DuoGeometry.INNER, false), INNER_UPRIGHT("Inner, upright", DuoGeometry.INNER, true);

        final String label;
        final int panel;
        final boolean upright;

        Screen(String label, int panel, boolean upright) {
            this.label = label;
            this.panel = panel;
            this.upright = upright;
        }
    }

    final Way way;
    final Screen screen;

    DuoMode(Way way, Screen screen) {
        this.way = way;
        this.screen = screen;
    }

    private static final String KEY_WAY = "duo-way", KEY_SCREEN = "duo-screen", KEY_ANGLE = "duo-angle", KEY_SENT = "duo-angle-sent";

    private static final String KEY_CREASE = "duo-crease", KEY_CRACK = "duo-crack", KEY_HINTED = "duo-hinted";

    /** The crease line on the flat inner screen, and whether too much folding breaks it (DuoBreak). Both on until turned off. */
    static boolean crease(Context c) {
        return prefs(c).getBoolean(KEY_CREASE, true);
    }

    static boolean cracks(Context c) {
        return prefs(c).getBoolean(KEY_CRACK, true);
    }

    static void keepCrease(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_CREASE, on).apply();
    }

    static void keepCracks(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_CRACK, on).apply();
    }

    /** True once: the fold bar's long press is to be told about. */
    static boolean hint(Context c) {
        if (prefs(c).getBoolean(KEY_HINTED, false)) {
            return false;
        }
        prefs(c).edit().putBoolean(KEY_HINTED, true).apply();
        return true;
    }

    /** @l hears every change of these (and of the rest of the Duo's preferences); it is held weakly. */
    static void listen(Context c, SharedPreferences.OnSharedPreferenceChangeListener l, boolean on) {
        if (on) {
            prefs(c).registerOnSharedPreferenceChangeListener(l);
        } else {
            prefs(c).unregisterOnSharedPreferenceChangeListener(l);
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(HostedSystem.DUO.prefs, Context.MODE_PRIVATE);
    }

    static boolean phoneFolds(Context c) {
        SensorManager m = c.getSystemService(SensorManager.class);
        return android.os.Build.VERSION.SDK_INT >= 30 && m != null && m.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) != null;
    }

    static DuoMode of(Context c) {
        SharedPreferences p = prefs(c);
        return new DuoMode(way(p.getString(KEY_WAY, null), phoneFolds(c)), screen(p.getString(KEY_SCREEN, null)));
    }

    /** The way kept as @kept; without one (or with the hinge's on a phone that has none) the phone's own default. */
    static Way way(String kept, boolean folds) {
        for (Way w : Way.values()) {
            if (w.name().equals(kept) && (w != Way.HINGE || folds)) {
                return w;
            }
        }
        return folds ? Way.HINGE : Way.BAR;
    }

    static Screen screen(String kept) {
        for (Screen s : Screen.values()) {
            if (s.name().equals(kept)) {
                return s;
            }
        }
        return Screen.COVER_UPRIGHT;
    }

    static void keep(Context c, Way w) {
        prefs(c).edit().putString(KEY_WAY, w.name()).apply();
    }

    static void keep(Context c, Screen s) {
        prefs(c).edit().putString(KEY_WAY, Way.ONE.name()).putString(KEY_SCREEN, s.name()).apply();
    }

    static void keepAngle(Context c, float angle) {
        prefs(c).edit().putFloat(KEY_ANGLE, DuoAngle.clamp(angle)).apply();
    }

    /** The angle the guest was last told, whatever the way: the next opening goes on from it in steps, as a jump leaves iOS on the wrong screen. */
    static void keepSent(Context c, float angle) {
        prefs(c).edit().putFloat(KEY_SENT, DuoAngle.clamp(angle)).apply();
    }

    static float sent(Context c) {
        return DuoAngle.clamp(prefs(c).getFloat(KEY_SENT, DuoAngle.CLOSED));
    }

    /** The angle this start goes to: ONE's screen decides it, else where the hinge was left. */
    float startAngle(Context c) {
        return startAngle(prefs(c).getFloat(KEY_ANGLE, DuoAngle.CLOSED));
    }

    float startAngle(float left) {
        return way == Way.ONE ? screen.panel == DuoGeometry.INNER ? DuoAngle.OPEN : DuoAngle.CLOSED : DuoAngle.clamp(left);
    }

    /** The Duo's body is drawn around its picture. */
    boolean drawn() {
        return way == Way.BAR;
    }

    int orientation() {
        // (USER turns with the phone as SENSOR does, but keeps still while Android's rotation lock is on: issue 1513)
        return way != Way.ONE ? ActivityInfo.SCREEN_ORIENTATION_USER
                : screen.upright ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    String label() {
        return label(way);
    }

    static String label(Way w) {
        return w == Way.BAR ? "Fold bar" : w == Way.HINGE ? "This phone's hinge" : "One screen";
    }

    /** The inner panel is mounted turned: its frame stands upright and is seen on its side. By the frame's shape, as the hello tells it. */
    static int turn(int w, int h, int innerTurn) {
        float have = (float) w / h, inner = (float) DuoGeometry.INNER_H / DuoGeometry.INNER_W, cover = (float) DuoGeometry.COVER_W / DuoGeometry.COVER_H;
        return have < 1f && have > (inner + cover) / 2 ? innerTurn : 0;
    }

    /**
     * The inner frame's turn, clockwise: 270 counterclockwise in the device tree's display-rotation, seen upright on
     * the S25 (2026-12-23); a file "inner-turn" in the Duo's folder with 1 or 3 in it says otherwise.
     */
    static final int INNER_TURN = 1;

    static int innerTurn(String file) {
        return file == null ? INNER_TURN : "1".equals(file.trim()) ? 1 : "3".equals(file.trim()) ? 3 : INNER_TURN;
    }
}
