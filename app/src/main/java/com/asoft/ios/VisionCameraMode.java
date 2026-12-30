package com.asoft.ios;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.widget.Toast;

/**
 * visionOS's Room setting: its own living room (the default, no camera), or what the phone's camera sees. Read when visionOS starts: the
 * guest is told to leave its room out (HostedRun.CAMERA_ROOM). The camera's permission is asked for when it is chosen, never before.
 */
final class VisionCameraMode {
    static final int REQ_CAMERA = 32;

    private VisionCameraMode() {
    }

    private static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    /** Chosen, and the permission is still there. */
    static boolean on(Context c) {
        return HostedPrefs.visionCamera(c) && allowed(c);
    }

    static String value(Context c) {
        return c.getString(on(c) ? R.string.vision_room_camera_label : R.string.vision_room_living_room_label);
    }

    /** The settings row was tapped. */
    static void tap(Activity a) {
        if (on(a)) {
            HostedPrefs.setVisionCamera(a, false);
            Toast.makeText(a, R.string.vision_room_living_room_toast, Toast.LENGTH_SHORT).show();
            return;
        }
        new Ask(a).setTitle(R.string.vision_room_confirm_title)
                .setMessage(R.string.vision_room_confirm_message)
                .setPositiveButton(R.string.vision_room_confirm_button, (d, w) -> {
                    if (allowed(a)) {
                        turnOn(a);
                    } else {
                        a.requestPermissions(new String[] {Manifest.permission.CAMERA}, REQ_CAMERA);
                    }
                })
                .setNegativeButton(R.string.common_cancel, null).show();
    }

    /** The answer to the camera question. */
    static void answered(Activity a, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            turnOn(a);
        } else {
            Toast.makeText(a, R.string.vision_room_camera_denied_toast, Toast.LENGTH_LONG).show();
        }
    }

    private static void turnOn(Activity a) {
        HostedPrefs.setVisionCamera(a, true);
        Toast.makeText(a, R.string.vision_room_camera_toast, Toast.LENGTH_SHORT).show();
    }
}
