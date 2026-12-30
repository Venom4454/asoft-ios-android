package com.asoft.ios;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * visionOS's Walking setting: off (seated, no camera) until the user turns it on in the visionOS settings, where the camera is asked
 * for too. Looking whether the phone can do it asks only this phone: which version of Google Play Services for AR is installed.
 */
final class HostedWalkMode {
    static final int REQ_CAMERA = 31;
    private static final String AR = "com.google.ar.core", MIN = "com.google.ar.core.min_apk_version";
    static final int READY = 0, MISSING = 1, OLD = 2;

    private HostedWalkMode() {
    }

    /** What the installed version @have (-1: not there, or turned off) means for a client that needs @min. */
    static int state(long have, long min) {
        return have < 0 ? MISSING : have < min ? OLD : READY;
    }

    static int state(Context c) {
        PackageManager pm = c.getPackageManager();
        long have = -1, min = Long.MAX_VALUE;
        try {
            Bundle own = pm.getApplicationInfo(c.getPackageName(), PackageManager.GET_META_DATA).metaData;
            min = own == null ? min : own.getInt(MIN, Integer.MAX_VALUE);
            PackageInfo p = pm.getPackageInfo(AR, 0);
            have = p.applicationInfo != null && p.applicationInfo.enabled ? p.getLongVersionCode() : -1;
        } catch (PackageManager.NameNotFoundException e) {
            // not on this phone
        }
        return state(have, min);
    }

    private static boolean camera(Context c) {
        return c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Whether the pinned engine takes a head pose with a position (XHP2): runtime.json, engine.head_position. An engine without it
     * refuses the longer message, so Walking is not offered with it, and every pose is the plain XHP1.
     */
    static boolean engineTakesPosition(String runtimeJson) {
        return HostedRun.engineHas(runtimeJson, "head_position");
    }

    private static boolean engine(Context c) {
        try (InputStream in = c.getAssets().open("hosted/runtime.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] part = new byte[4096];
            for (int n; (n = in.read(part)) > 0; ) {
                out.write(part, 0, n);
            }
            return engineTakesPosition(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** The mode is on: chosen, and the engine, the phone and the permission are still there for it. */
    static boolean on(Context c) {
        return HostedPrefs.walking(c) && camera(c) && state(c) == READY && engine(c);
    }

    /** The settings row's value. */
    static String value(Context c) {
        int s = state(c);
        if (!engine(c)) {
            return c.getString(R.string.vision_walk_not_in_version_status);
        }
        return c.getString(on(c) ? R.string.settings_toggle_on : s == READY ? R.string.settings_toggle_off
                : s == OLD ? R.string.vision_walk_needs_update_status : R.string.vision_walk_not_on_phone_status);
    }

    /** The settings row was tapped. */
    static void tap(Activity a) {
        int s = state(a);
        if (!engine(a)) {
            new Ask(a).setTitle(R.string.vision_walk_title).setMessage(R.string.vision_walk_no_engine_message)
                    .setPositiveButton(R.string.common_ok, null).show();
        } else if (s != READY) {
            new Ask(a).setTitle(R.string.vision_walk_title)
                    .setMessage(s == MISSING ? R.string.vision_walk_missing_ar_message : R.string.vision_walk_old_ar_message)
                    .setPositiveButton(R.string.common_ok, null).show();
        } else if (on(a)) {
            HostedPrefs.setWalking(a, false);
            Toast.makeText(a, R.string.vision_walk_off_toast, Toast.LENGTH_SHORT).show();
        } else {
            new Ask(a).setTitle(R.string.vision_walk_confirm_title)
                    .setMessage(R.string.vision_walk_confirm_message)
                    .setPositiveButton(R.string.common_turn_on, (d, w) -> {
                        if (camera(a)) {
                            turnOn(a);
                        } else {
                            a.requestPermissions(new String[] {Manifest.permission.CAMERA}, REQ_CAMERA);
                        }
                    })
                    .setNegativeButton(R.string.common_cancel, null).show();
        }
    }

    /** The answer to the camera question. */
    static void answered(Activity a, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            turnOn(a);
        } else {
            Toast.makeText(a, R.string.vision_walk_camera_denied_toast, Toast.LENGTH_LONG).show();
        }
    }

    private static void turnOn(Activity a) {
        HostedPrefs.setWalking(a, true);
        Toast.makeText(a, R.string.vision_walk_on_toast, Toast.LENGTH_SHORT).show();
    }

    /**
     * ARCore moves the head now: the setting, head tracking (the camera runs only with it) and no failure. Only then does a
     * controller leave walking and turning to it; with the setting alone its D-pad and right stick did nothing they should.
     */
    static boolean moves(boolean setting, boolean headTracking, boolean failed) {
        return setting && headTracking && !failed;
    }
}
