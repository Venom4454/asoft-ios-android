package com.asoft.ios;

/**
 * visionOS's Home key opens the Home view and closes it again, and Home can take many seconds to come: its process is started anew when
 * visionOS has ended it, and after a start or an unlock visionOS opens Home by itself. A press made meanwhile only closed it unseen. So a
 * press is held back while the picture is still the one Home was asked for on. After HOLD_MS (OWN_MS where visionOS opens it by itself)
 * every press goes: nothing may come of the first.
 */
final class VisionHomeGuard {
    static final long HOLD_MS = 15_000;
    /** On the S25 Home came 26 and 36 s after the first picture (2026-12-30), short of memory. */
    static final long OWN_MS = 60_000;
    /** Points of the picture (of 1296) that may differ in one that stands: a cursor, a clock. */
    private static final int SAME = 4;

    private long until;
    private int seen = -1;

    /** visionOS's picture has come, after its start or its sleep: it opens Home by itself. */
    void shown(long nowMs) {
        until = nowMs + OWN_MS;
        seen = 0;
    }

    /**
     * Whether the press goes to visionOS. @covered: the opaque points of the picture (visionOS dims all of it at a press, which is no
     * answer), or -1 when it cannot be told.
     */
    boolean press(long nowMs, int covered) {
        if (covered >= 0 && seen >= 0 && nowMs < until && Math.abs(covered - seen) <= SAME) {
            return false;
        }
        until = nowMs + HOLD_MS;
        seen = covered;
        return true;
    }
}
