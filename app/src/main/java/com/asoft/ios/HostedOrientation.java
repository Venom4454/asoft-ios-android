package com.asoft.ios;

import android.content.pm.ActivityInfo;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The orientation the hosted screen (HostedScreenActivity) holds for a system. iOS 27, watchOS and iOS 16 are portrait, as the
 * manifest says; visionOS is landscape (the sensor picks between the two); macOS is a notebook and draws a wide desktop, so its screen is landscape, and it follows the turn its set
 * asks for with rotate= in its xnuhost.conf (the one the rooted mode gives the display, RootedBootFrame.setTurn): 90 is Android's
 * ROTATION_90 (the phone turned a quarter counter-clockwise, its top to the left) = SCREEN_ORIENTATION_LANDSCAPE, 270 is
 * the other landscape. A set with another turn or none (0, 180) lets the sensor pick between the two landscapes. The rootless engine
 * draws no turn of its own: its frame is the wide desktop, upright, and Android turns the window, so the frame fills the landscape window
 * and nothing is turned twice. No Android objects beyond the constants (compile-time), so the JVM tests run it.
 */
final class HostedOrientation {
    private HostedOrientation() {
    }

    /** Portrait, as the manifest's screenOrientation of the hosted screen. */
    static final int PORTRAIT = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;

    /** The orientation to request for @system, given the set's turn in quarter turns (RootedBootFrame.setTurn, 0 to 3). */
    static int forSystem(HostedSystem system, int setTurn) {
        if (system == HostedSystem.DUO) {
            return ActivityInfo.SCREEN_ORIENTATION_USER;     // the fold bar's way; a fixed screen asks for its own (DuoMode)
        }
        if (system == HostedSystem.VISIONOS) {
            // a headset's picture is wide (1920 x 1080), upright: the sensor picks between the two landscapes, whatever the set's turn
            return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        }
        if (system != HostedSystem.MACOS) {
            return PORTRAIT;
        }
        switch (setTurn) {
            case 1:
                return ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            case 3:
                return ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
            default:
                return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        }
    }

    /** Whether @orientation is one of the landscapes. */
    static boolean landscape(int orientation) {
        return orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                || orientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                || orientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    /** The orientation for @system whose image set is @image (HostedRun.image): reads overlay/userland/xnuhost.conf, then xnuhost.conf. */
    static int forSet(HostedSystem system, File image) {
        if (system == HostedSystem.DUO || system == HostedSystem.VISIONOS) {
            return forSystem(system, 0);
        }
        if (system != HostedSystem.MACOS) {
            return PORTRAIT;
        }
        return forSystem(system, RootedBootFrame.setTurn(null, read(new File(image, "overlay/userland/xnuhost.conf")),
                read(new File(image, "xnuhost.conf"))));
    }

    private static String read(File f) {
        try {
            return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
