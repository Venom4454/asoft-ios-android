package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.pm.ActivityInfo;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** HostedOrientation: which orientation the hosted screen holds per system, and that a wide frame in a landscape window maps 1:1. */
public class HostedOrientationTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void everySystemButMacosAndVisionosStaysPortrait() {
        for (HostedSystem s : HostedSystem.EVERY) {
            if (s == HostedSystem.MACOS || s == HostedSystem.DUO || s == HostedSystem.VISIONOS) {     // (the Duo: DuoMode; it turns with the phone)
                continue;
            }
            for (int turn = 0; turn < 4; turn++) {
                assertEquals(s.id + " turn " + turn, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, HostedOrientation.forSystem(s, turn));
            }
        }
    }

    /** SENSOR would turn the picture with Android's rotation lock on (issue 1513). */
    @Test
    public void theDuoKeepsToTheRotationLock() {
        for (int turn = 0; turn < 4; turn++) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, HostedOrientation.forSystem(HostedSystem.DUO, turn));
        }
    }

    @Test
    public void visionosIsLandscapeWhateverTheTurn() throws IOException {
        for (int turn = 0; turn < 4; turn++) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, HostedOrientation.forSystem(HostedSystem.VISIONOS, turn));
        }
        assertTrue(HostedOrientation.landscape(HostedOrientation.forSystem(HostedSystem.VISIONOS, 0)));
        // the set's conf has no say (a rotate= of 90 would make macOS's landscape a fixed one)
        File image = tmp.newFolder("visionimage");
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, HostedOrientation.forSet(HostedSystem.VISIONOS, image));
        write(new File(image, "xnuhost.conf"), "rotate=90\n");
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, HostedOrientation.forSet(HostedSystem.VISIONOS, image));
        // the other watch-like system stays portrait
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, HostedOrientation.forSet(HostedSystem.WATCHOS, image));
    }

    @Test
    public void macosFollowsTheSetsTurn() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, HostedOrientation.forSystem(HostedSystem.MACOS, 1));
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, HostedOrientation.forSystem(HostedSystem.MACOS, 3));
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, HostedOrientation.forSystem(HostedSystem.MACOS, 0));
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, HostedOrientation.forSystem(HostedSystem.MACOS, 2));
        assertTrue(HostedOrientation.landscape(HostedOrientation.forSystem(HostedSystem.MACOS, 1)));
        assertFalse(HostedOrientation.landscape(HostedOrientation.forSystem(HostedSystem.IOS27, 1)));
    }

    @Test
    public void theSetsConfDecides() throws IOException {
        File image = tmp.newFolder("image");
        // no conf at all: the sensor's landscapes
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, HostedOrientation.forSet(HostedSystem.MACOS, image));
        write(new File(image, "xnuhost.conf"), "task-va=macos\nrotate=90\n");
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, HostedOrientation.forSet(HostedSystem.MACOS, image));
        // the overlay's conf wins over the set's, as the engine reads them
        File overlay = new File(image, "overlay/userland");
        assertTrue(overlay.mkdirs());
        write(new File(overlay, "xnuhost.conf"), "rotate=270\n");
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, HostedOrientation.forSet(HostedSystem.MACOS, image));
        // iOS 27 ignores it
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, HostedOrientation.forSet(HostedSystem.IOS27, image));
    }

    @Test
    public void theMacSetsOwnConfIsLandscape() throws IOException {
        File conf = new File("../setup/phone/mac/xnuhost.conf");
        if (!conf.isFile()) {
            conf = new File("setup/phone/mac/xnuhost.conf");
        }
        if (!conf.isFile()) {
            return;     // run from a folder without the repository's setup/
        }
        File image = tmp.newFolder("macimage");
        write(new File(image, "xnuhost.conf"), new String(Files.readAllBytes(conf.toPath()), StandardCharsets.UTF_8));
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, HostedOrientation.forSet(HostedSystem.MACOS, image));
    }

    @Test
    public void aWideFrameFillsALandscapeWindow() {
        // the S25's panel turned: 3120 x 1440; the Mac's frame is the same shape, so the picture is the whole view
        assertArrayEquals(new int[] {0, 0, 3120, 1440}, HostedTouch.fit(3120, 1440, 3120, 1440));
        // a window that is the frame's shape at another size: still the whole view, and a touch maps by scaling alone
        assertArrayEquals(new int[] {0, 0, 2340, 1080}, HostedTouch.fit(3120, 1440, 2340, 1080));
        assertEquals(0, HostedTouch.map(0f, 3120, 2340));
        assertEquals(1560, HostedTouch.map(1170f, 3120, 2340));
        assertEquals(3119, HostedTouch.map(2339.9f, 3120, 2340));
        assertEquals(720, HostedTouch.map(540f, 1440, 1080));
    }

    @Test
    public void aWideFrameInAPortraitWindowWasABand() {
        // before: the same frame in an upright 1440 x 3120 window sat in a band; the map had to subtract its top
        int[] at = HostedTouch.fit(3120, 1440, 1440, 3120);
        assertArrayEquals(new int[] {0, 1227, 1440, 665}, at);
        assertEquals(721, HostedTouch.map(1560f - at[1], 1440, at[3]));
    }

    @Test
    public void aSlightlyOffWindowLetterboxesAndTheTouchStaysOnTheFrame() {
        // a cutout or a different aspect: bars at the sides, touches inside the picture map to its own pixels
        int[] at = HostedTouch.fit(3120, 1440, 2400, 1080);
        assertArrayEquals(new int[] {30, 0, 2340, 1080}, at);
        assertEquals(0, HostedTouch.map(0f, 3120, at[2]));
        assertEquals(1560, HostedTouch.map(1170f, 3120, at[2]));
    }

    @Test
    public void theKeyRowIsLowerAndNarrowerInLandscape() {
        assertTrue(HostedKeyRow.heightDp(true) < HostedKeyRow.heightDp(false));
        assertTrue(HostedKeyRow.widthDp(true) < HostedKeyRow.widthDp(false));
        assertEquals(100f, HostedKeyRow.heightDp(false), 0.001f);
    }

    private static void write(File f, String text) throws IOException {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }
}
