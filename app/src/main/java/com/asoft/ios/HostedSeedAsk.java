package com.asoft.ios;

import android.app.Activity;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;

/**
 * The question before a start that would erase a system's data (HostedStoreSeed): the home panels ask it before a start (macOS's does
 * not: its start is refused with the way out named), and the rooted screen before its own Start. The user is told in plain words that iOS 27 would start this iPhone over, and chooses:
 * erase it (the erase is their act, in this dialog, and the start goes on as a new iPhone), or leave things as they are (nothing
 * starts, nothing is touched). When the app only cannot tell (a store from before the record), a third choice goes on at the
 * user's risk and keeps the set's seed as the record, so that the question is not asked again for it.
 *
 * The starts themselves ask the same rule again (PhoneSetupHosted.startRefusal), so a start nobody asked first, or one after a
 * screen that was out of date, is refused with words and never reaches the kernel.
 */
final class HostedSeedAsk {
    private HostedSeedAsk() {}

    private static final HostedData.Sizer SIZER = FileTrees::allocated;

    /**
     * Reads the rule off the UI thread, then on it: asks when a start would (or may) erase the iPhone, else runs @proceed. @proceed
     * is the start's next step; it runs again from the top after an answer that lets the start go on, so it asks the rule anew.
     */
    static void before(Activity a, Runnable proceed) {
        before(a, HostedSystem.IOS27, proceed);
    }

    static void before(Activity a, HostedSystem s, Runnable proceed) {
        final File root = HostedRun.root(a, s);
        new Thread(() -> {
            HostedStoreSeed.Finding f = HostedStoreSeed.check(root);
            long bytes = f.asks() ? HostedData.bytes(HostedRun.data(root), SIZER) : 0;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (f.asks()) {
                    ask(a, s, f, bytes, proceed);
                } else {
                    proceed.run();
                }
            });
        }, "hosted-seed-check").start();
    }

    /** The dialog for a finding that asks (HostedStoreSeed.Finding.asks); @storeBytes: what the store takes on the phone, 0 if unknown. */
    static void ask(Activity a, HostedStoreSeed.Finding f, long storeBytes, Runnable proceed) {
        ask(a, HostedSystem.IOS27, f, storeBytes, proceed);
    }

    static void ask(Activity a, HostedSystem s, HostedStoreSeed.Finding f, long storeBytes, Runnable proceed) {
        boolean erases = f.verdict == HostedStoreSeed.Verdict.ERASES;
        Ask b = new Ask(a)
                .setTitle(erases ? HostedStoreSeed.erasesTitle(s) : HostedStoreSeed.unknownTitle(s))
                .setMessage(erases ? HostedStoreSeed.erasesText(s, storeBytes) : HostedStoreSeed.unknownText(s, storeBytes))
                // the safe answer is the one at the right: a tap meant for something else leaves the iPhone as it is
                .setPositiveButton(erases ? HostedStoreSeed.LEAVE : HostedStoreSeed.NOT_NOW, null)
                .setNegativeButton(HostedStoreSeed.ERASE_AND_START, (d, w) -> eraseThen(a, s, proceed));
        if (!erases) {
            b.setNeutralButton(HostedStoreSeed.START_ANYWAY, (d, w) -> goOn(a, s, f, proceed));
        }
        b.show();
    }

    /** The user erases the iPhone: the store and its record go (HostedData.erase), then the start goes on and makes a new one. */
    private static void eraseThen(Activity a, HostedSystem s, Runnable proceed) {
        new Thread(() -> {
            String told = null;
            if (HostedService.running() || HostedService.guestAlive(a, s)) {
                // (the app's one hosted system may be macOS)
                told = a.getString(R.string.hosted_seed_running_toast, HostedService.running() ? HostedService.system().name : s.name);
            } else {
                try {
                    long freed = HostedData.erase(HostedRun.data(HostedRun.root(a, s)), SIZER);
                    AppLog.note(a, "hosted: Data store erased by the user's answer to the seed question, " + HostedData.size(freed) + " freed");
                    if (!s.ios27()) {
                        HostedPrefs.setMetalCacheMade(a, s, false);     // the shader cache lived on that store
                    }
                } catch (IOException e) {
                    AppLog.note(a, "hosted: Data store erase failed: " + e.getMessage());
                    told = a.getString(R.string.hosted_seed_erase_failed_toast, e.getMessage());
                }
            }
            final String say = told;
            a.runOnUiThread(() -> {
                if (say != null) {
                    Toast.makeText(a, say, Toast.LENGTH_LONG).show();
                } else if (!a.isFinishing() && !a.isDestroyed()) {
                    proceed.run();
                }
            });
        }, "hosted-seed-erase").start();
    }

    /** The user takes the chance for a store the app cannot tell about: the set's seed becomes the record, and the start goes on. */
    private static void goOn(Activity a, HostedSystem s, HostedStoreSeed.Finding f, Runnable proceed) {
        new Thread(() -> {
            String told = null;
            try {
                if (f.setSeed == null) {
                    throw new IOException("the set names no seed hash");
                }
                HostedStoreSeed.write(HostedRun.data(HostedRun.root(a, s)), f.setSeed);
                AppLog.note(a, "hosted: the user starts a store whose seed the app could not tell: recorded " + HostedStoreSeed.shortHash(f.setSeed));
            } catch (IOException e) {
                AppLog.note(a, "hosted: the record of the set's seed could not be written: " + e.getMessage());
                told = a.getString(R.string.hosted_seed_record_failed_toast, e.getMessage());
            }
            final String say = told;
            a.runOnUiThread(() -> {
                if (say != null) {
                    Toast.makeText(a, say, Toast.LENGTH_LONG).show();
                } else if (!a.isFinishing() && !a.isDestroyed()) {
                    proceed.run();
                }
            });
        }, "hosted-seed-go-on").start();
    }
}
