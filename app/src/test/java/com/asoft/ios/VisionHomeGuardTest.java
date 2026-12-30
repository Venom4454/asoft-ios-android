package com.asoft.ios;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VisionHomeGuardTest {
    @Test
    public void pressesWhileHomeLoadsAreHeldBack() {
        VisionHomeGuard g = new VisionHomeGuard();
        assertTrue(g.press(28_147, 0));
        for (long t : new long[] {34_547, 36_170, 36_520, 41_422}) {
            assertFalse(g.press(t, 0));
        }
        assertTrue(g.press(28_147 + VisionHomeGuard.HOLD_MS, 0));
    }

    /** The S25 at the first press after a start: 4 opaque points, all others dimmed, and Home seconds away. */
    @Test
    public void dimmingIsNoAnswer() {
        VisionHomeGuard g = new VisionHomeGuard();
        assertTrue(g.press(55_646, 0));
        assertFalse(g.press(57_701, 4));
        assertTrue(g.press(70_000, 43));
    }

    @Test
    public void homeOpensClosesAndOpensQuickly() {
        VisionHomeGuard g = new VisionHomeGuard();
        assertTrue(g.press(1000, 0));
        assertTrue(g.press(2000, 50));
        assertTrue(g.press(3000, 0));
        assertTrue(g.press(4000, 50));
    }

    @Test
    public void overAWindowToo() {
        VisionHomeGuard g = new VisionHomeGuard();
        assertTrue(g.press(1000, 192));
        assertFalse(g.press(3000, 193));
        assertTrue(g.press(5000, 50));
    }

    @Test
    public void unknownPictureNeverHoldsAPress() {
        VisionHomeGuard g = new VisionHomeGuard();
        assertTrue(g.press(1000, -1));
        assertTrue(g.press(1100, -1));
        assertTrue(g.press(1200, 0));
    }
}
