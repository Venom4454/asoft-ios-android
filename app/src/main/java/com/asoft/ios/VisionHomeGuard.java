package com.asoft.ios;

/**
 * visionOS's Home key opens the Home view and closes it again. Home can take many seconds to come (its process is started anew when
 * visionOS has ended it), and presses made meanwhile only closed it unseen. So a press is held back while the picture is still the one
 * the press before was made on. Past HOLD_MS every press goes: nothing may come of the first.
 */
final class VisionHomeGuard {
    static final long HOLD_MS = 15_000;
    /** Points of the picture (of 1296) that may differ in one that stands: a cursor, a clock. */
    private static final int SAME = 4;

    private long at;
    private int seen = -1;

    /** Whether the press goes to visionOS. @covered: the opaque points of the picture (visionOS dims all of it at a press, which is no answer), or -1 when it cannot be told. */
    boolean press(long nowMs, int covered) {
        if (covered >= 0 && seen >= 0 && nowMs - at < HOLD_MS && Math.abs(covered - seen) <= SAME) {
            return false;
        }
        at = nowMs;
        seen = covered;
        return true;
    }
}
