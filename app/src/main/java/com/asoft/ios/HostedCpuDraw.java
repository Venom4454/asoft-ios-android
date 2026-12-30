package com.asoft.ios;

import android.app.Activity;

/**
 * The one-time question before a system first starts in CPU drawing (HostedGate.Verdict.cpuDraw): the warning, and a button that
 * starts anyway. The yes is kept per system (HostedPrefs.cpuDrawConfirmed), so later starts go straight on. A phone that is not in
 * CPU drawing goes straight on at once. The same shape as the warned start of a phone whose child process limit cannot be lifted
 * (HostedLimitText.warning, startAnyway).
 */
final class HostedCpuDraw {
    private HostedCpuDraw() {}

    /** iOS 27's question. */
    static void askThen(Activity a, Runnable go) {
        askThen(a, HostedSystem.IOS27, go);
    }

    /** The question of CPU drawing for @warning (a start that falls back for another reason than the phone's GPU); no yes is kept. */
    static void askWarned(Activity a, HostedSystem s, String warning, Runnable go) {
        new Ask(a).setTitle(HostedGate.cpuDrawTitle(s))
                .setMessage(warning)
                .setPositiveButton(HostedGate.CPU_DRAW_YES, (d, w) -> go.run())
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }

    /** Asks if it must, in @s's words, then runs @go (on the UI thread); a "no" runs nothing. */
    static void askThen(Activity a, HostedSystem s, Runnable go) {
        if (!HostedDevice.cpuDraw(s) || HostedPrefs.cpuDrawConfirmed(a, s)) {
            go.run();
            return;
        }
        new Ask(a).setTitle(HostedGate.cpuDrawTitle(s))
                .setMessage(HostedDevice.note(s))
                .setPositiveButton(HostedGate.CPU_DRAW_YES, (d, w) -> {
                    HostedPrefs.setCpuDrawConfirmed(a, s);
                    go.run();
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }
}
