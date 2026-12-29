package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * xnuhost's --selftest read (HostedSelftest). The passing text is the S25 Ultra's own output from inside an app's sandbox
 * (notes/logs/rootless-2026-11-20/app-run-app.log: u:r:untrusted_app_34, uid 10550, selftest exit 0); the failing ones are made up
 * from the lines the engine's source prints (runtime/xnuhost/src/main.c: host_facts, the selftest block).
 */
public class HostedSelftestTest {
    /** Exit status as Render.endStatus gives it: the code in the second byte. */
    private static int exit(int code) {
        return code << 8;
    }

    private static final int KILLED = 9, SEGV = 11;

    /** The S25 Ultra, from an app's own process (the app context of 2026-11-20, the engine's lines as logged). */
    static final String S25_APP = ""
            + "[ 15544.989] xnuhost I xnuhost: session ABI 1, mode takeover, pid 21757\n"
            + "[ 15544.990] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads, per-thread key control\n"
            + "[ 15544.990] xnuhost I selftest: executable shared memfd mapping: yes\n"
            + "[ 15544.990] xnuhost E memory: vm.max_map_count is 0 and could not be raised to 1048576 (not root?): the kernel's mappings may run out\n"
            + "[ 15544.992] xnuhost I tasks: factory pid 21761, stub region 0x7e00000000, stub 3648 bytes, filter 28 instructions; hand-off spins 0 us (vCPU) and 0 us (iOS thread), maps carried by the next release (map-defer=1)\n"
            + "[ 15544.992] xnuhost I selftest: task factory: started; system-call trapping (seccomp): yes\n"
            + "[ 15545.015] xnuhost I selftest: this host can run xnuhost\n";

    /** The same engine with one fact changed, for the failing cases. */
    private static String output(String host, String memfd, String tasks, String verdict) {
        return "[ 1.000] xnuhost I xnuhost: session ABI 1, mode takeover, pid 100\n"
                + "[ 1.001] xnuhost I " + host + "\n"
                + (memfd == null ? "" : "[ 1.002] xnuhost I selftest: executable shared memfd mapping: " + memfd + "\n")
                + "[ 1.003] xnuhost E memory: vm.max_map_count is 65530: views of guest memory end the process past 49146 mappings\n"
                + (tasks == null ? "" : "[ 1.004] xnuhost I selftest: task factory: started; system-call trapping (seccomp): " + tasks + "\n")
                + "[ 1.005] xnuhost I selftest: " + verdict + "\n";
    }

    private static final String GOOD_HOST = "host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads, per-thread key control";
    private static final String LACKS = "this host lacks something xnuhost needs (see above)";

    @Test
    public void theS25sRealOutputPasses() {
        HostedSelftest.Result r = HostedSelftest.parse(S25_APP, exit(0), false);
        assertTrue(r.ok());
        assertNull(r.problem(HostedSystem.IOS27));
        assertTrue(r.settled());
        assertTrue(r.started);
        assertEquals(4096, r.pageSize);
        assertEquals(39, r.userVaBits);
        assertEquals(19_200_000L, r.counterHz);
        assertTrue(r.pac.startsWith("yes"));
        assertEquals("yes", r.memfdExec);
        assertEquals("yes", r.seccomp);
        assertTrue(r.taskFactoryStarted);
        // an app cannot read vm.max_map_count: the engine says 0, which is not a failure
        assertEquals(0, r.mapCount);
        assertEquals(HostedSelftest.VERDICT_OK, r.verdict);
    }

    @Test
    public void theVerdictNeedsTheExitCodeToo() {
        // the engine said yes but the program did not end 0 (it was killed after the line): not a pass, and not remembered
        HostedSelftest.Result r = HostedSelftest.parse(S25_APP, KILLED, false);
        assertFalse(r.ok());
        assertFalse(r.settled());
        assertNotNull(r.problem(HostedSystem.IOS27));
        assertTrue(r.problem(HostedSystem.IOS27), r.problem(HostedSystem.IOS27).contains("signal 9"));
    }

    @Test
    public void aCpuWithoutPointerAuthenticationIsNamedForWhatItLacks() {
        // the Galaxy S9+ (Exynos 9810, Armv8.0): the engine's own line says PAC no
        String out = output("host: page 4096, user VA 39 bits, counter 26000000 Hz, PAC no", "yes", "yes", LACKS);
        HostedSelftest.Result r = HostedSelftest.parse(out, exit(1), false);
        assertFalse(r.ok());
        assertTrue(r.settled());     // the phone's own answer: it stays
        assertEquals("This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); iOS 27 needs it.", r.problem(HostedSystem.IOS27));
        assertEquals(65530, r.mapCount);
    }

    @Test
    public void keysThatDifferAreNotTheSameAsNoPac() {
        String fork = output("host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC present but keys differ after fork", "yes", "yes", LACKS);
        assertEquals("This phone's pointer authentication keys change when an app starts a process; iOS 27 needs one set of keys.",
                HostedSelftest.parse(fork, exit(1), false).problem(HostedSystem.IOS27));
        String thread = output("host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC present but keys differ between threads", "yes", "yes", LACKS);
        assertEquals("This phone's pointer authentication keys differ between threads; iOS 27 needs one set of keys.",
                HostedSelftest.parse(thread, exit(1), false).problem(HostedSystem.IOS27));
    }

    @Test
    public void aSmallAddressSpaceOrBigPagesAreNamed() {
        HostedSelftest.Result va = HostedSelftest.parse(output("host: page 4096, user VA 36 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads",
                "yes", "yes", LACKS), exit(1), false);
        assertEquals("This phone's kernel gives apps a 36-bit address space; iOS 27 needs 39 bits or more.", va.problem(HostedSystem.IOS27));
        HostedSelftest.Result pages = HostedSelftest.parse(output("host: page 65536, user VA 48 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads",
                "yes", "yes", LACKS), exit(1), false);
        assertEquals("This phone's memory pages are 64 KB; iOS 27 needs 16 KB or smaller.", pages.problem(HostedSystem.IOS27));
        // 16 KB pages are what the engine accepts
        assertNull(HostedSelftest.parse(output("host: page 16384, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads",
                "yes", "yes", HostedSelftest.VERDICT_OK), exit(0), false).problem(HostedSystem.IOS27));
    }

    @Test
    public void executableSharedMemoryRefusedIsSaidWithTheReason() {
        HostedSelftest.Result r = HostedSelftest.parse(output(GOOD_HOST, "Permission denied", "yes", LACKS), exit(1), false);
        assertEquals("This phone does not let an app run code from shared memory (Permission denied); iOS 27 needs that.", r.problem(HostedSystem.IOS27));
    }

    @Test
    public void seccompTrappingMissingIsNamed() {
        HostedSelftest.Result r = HostedSelftest.parse(output(GOOD_HOST, "yes", "NO", LACKS), exit(1), false);
        assertEquals("This phone's kernel does not let an app trap system calls (seccomp); iOS 27 needs that.", r.problem(HostedSystem.IOS27));
    }

    @Test
    public void aTaskFactoryThatDidNotStartIsNamed() {
        // xh_mem_create or xh_tasks_init failed: no "task factory" line at all, the engine says it lacks something
        HostedSelftest.Result r = HostedSelftest.parse(output(GOOD_HOST, "yes", null, LACKS), exit(1), false);
        assertEquals("iOS 27's engine could not start its helper process on this phone.", r.problem(HostedSystem.IOS27));
        assertTrue(r.settled());
    }

    @Test
    public void aVerdictOfLackingWithNothingElseWrongIsStillARefusal() {
        HostedSelftest.Result r = HostedSelftest.parse(output(GOOD_HOST, "yes", "yes", LACKS), exit(1), false);
        assertEquals("iOS 27's engine checked this phone and says it lacks something it needs.", r.problem(HostedSystem.IOS27));
    }

    // ---- a phone with no pointer authentication: the engine makes iOS 27's code plain (depac) when LSE and the crypto extension are there ----

    /** What the engine prints on an Armv8.2 core without PAC (the lines are those of runtime/xnuhost/src/main.c) */
    private static String pacLess(String lse, String crypto, boolean depacOn, boolean verdictOk) {
        return "[ 1.000] xnuhost I xnuhost: session ABI 1, mode takeover, pid 100\n"
                + "[ 1.001] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC no, per-thread key control\n"
                + (depacOn ? "[ 1.002] xnuhost I depac: on (this CPU has no PAC): pointer authentication is made plain, see engine/runtime/xnuhost/src/depac.h\n" : "")
                + "[ 1.003] xnuhost I selftest: CPU features: LSE " + lse + ", crypto " + crypto + " (AES PMULL SHA1 SHA2), CRC32 yes, JSCVT no, FCMA no, LRCPC no\n"
                + "[ 1.004] xnuhost I selftest: pointer authentication: none usable here: iOS 27's code is made plain (depac)\n"
                + "[ 1.005] xnuhost I selftest: executable shared memfd mapping: yes\n"
                + "[ 1.006] xnuhost I selftest: task factory: started; system-call trapping (seccomp): yes\n"
                + "[ 1.007] xnuhost I selftest: " + (verdictOk ? HostedSelftest.VERDICT_OK : LACKS) + "\n";
    }

    @Test
    public void aPhoneWithoutPacPassesWhenTheEngineGoesOnWithoutIt() {
        HostedSelftest.Result r = HostedSelftest.parse(pacLess("yes", "yes", true, true), exit(0), false);
        assertTrue(r.ok());
        assertNull(r.problem());
        assertTrue(r.settled());
        assertTrue(r.depac);
        assertTrue(r.runsWithoutPac());
        assertEquals("yes", r.lse);
        assertEquals("yes", r.crypto);
        assertEquals("yes", r.crc32);
        assertEquals("no", r.jscvt);
        assertEquals("no", r.fcma);
        assertEquals("no", r.lrcpc);
        assertTrue(r.summary(), r.summary().contains("PAC no (depac, LSE yes, crypto yes)"));
    }

    @Test
    public void withoutPacAndWithoutLseOrCryptoTheReasonIsTheMissingExtension() {
        HostedSelftest.Result lse = HostedSelftest.parse(pacLess("NO", "yes", true, false), exit(1), false);
        assertFalse(lse.ok());
        assertFalse(lse.runsWithoutPac());
        assertEquals("This phone's CPU has no pointer authentication and no LSE atomics (Armv8.1); iOS 27 needs the second at least.", lse.problem());
        HostedSelftest.Result crypto = HostedSelftest.parse(pacLess("yes", "NO", true, false), exit(1), false);
        assertEquals("This phone's CPU has no pointer authentication and no crypto extension (AES and SHA-2 instructions); iOS 27 needs the second at least.", crypto.problem());
        assertTrue(crypto.settled());
    }

    @Test
    public void anEngineWithoutDepacStillNamesThePacAsTheMissingThing() {
        // an engine from before the PAC-less work: no depac line and no CPU line, its own verdict is a refusal
        HostedSelftest.Result r = HostedSelftest.parse(output("host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC no", "yes", "yes", LACKS), exit(1), false);
        assertFalse(r.depac);
        assertNull(r.lse);
        assertFalse(r.runsWithoutPac());
        assertEquals("This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); iOS 27 needs it.", r.problem());
        // depac is off on this run (depac=off in the config) and the CPU has the extensions: still a refusal
        HostedSelftest.Result off = HostedSelftest.parse(pacLess("yes", "yes", false, false), exit(1), false);
        assertEquals("This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); iOS 27 needs it.", off.problem());
    }

    @Test
    public void aPhoneWithPacRunningDepacForTestingIsAnOrdinaryPass() {
        // the S25 with depac=on in the engine's config: PAC yes, the rewritten path under test
        String out = S25_APP.replace("[ 15544.990] xnuhost I selftest: executable",
                "[ 15544.990] xnuhost I depac: on (asked for): pointer authentication is made plain, see engine/runtime/xnuhost/src/depac.h\n"
                        + "[ 15544.990] xnuhost I selftest: CPU features: LSE yes, crypto yes (AES PMULL SHA1 SHA2), CRC32 yes, JSCVT yes, FCMA yes, LRCPC yes\n"
                        + "[ 15544.990] xnuhost I selftest: executable");
        HostedSelftest.Result r = HostedSelftest.parse(out, exit(0), false);
        assertTrue(r.ok());
        assertTrue(r.depac);
        assertFalse(r.runsWithoutPac());       // it has PAC: depac is a choice here, not what lets the phone pass
        assertEquals("yes", r.jscvt);
        assertNull(r.problem());
    }

    @Test
    public void theDigestKeepsTheDepacLines() {
        String out = "[ 1.0] xnuhost I tasks: factory pid 1\n" + pacLess("yes", "yes", true, true);
        String digest = HostedSelftest.digest(out);
        assertTrue(digest, digest.contains("depac: on") && digest.contains("CPU features"));
        assertFalse(digest, digest.contains("tasks: factory"));
        HostedSelftest.Result a = HostedSelftest.parse(out, exit(0), false), b = HostedSelftest.parse(digest, exit(0), false);
        assertEquals(a.summary(), b.summary());
        assertTrue(b.ok() && b.runsWithoutPac());
    }

    @Test
    public void notAnArm64LinuxHostIsNamed() {
        HostedSelftest.Result r = HostedSelftest.parse("[ 1.0] xnuhost I xnuhost: session ABI 1, mode takeover, pid 5\n"
                + "[ 1.0] xnuhost I host: not AArch64 Linux: the kernel cannot be entered here\n"
                + "[ 1.0] xnuhost I selftest: " + LACKS + "\n", exit(1), false);
        assertEquals("iOS 27 needs a 64-bit ARM phone; the engine says this is not one.", r.problem(HostedSystem.IOS27));
    }

    @Test
    public void aProgramThatCouldNotStartSaysHowItEnded() {
        HostedSelftest.Result none = HostedSelftest.parse("", -1, false);
        assertFalse(none.started);
        assertFalse(none.settled());
        assertEquals("iOS 27's engine could not be run on this phone.", none.problem(HostedSystem.IOS27));
        // exec failed in the child: exit 127 with the loader's words, no xnuhost line
        HostedSelftest.Result noexec = HostedSelftest.parse("CANNOT LINK EXECUTABLE: library \"libx.so\" not found\n", exit(127), false);
        assertEquals("iOS 27's engine could not be run on this phone (exit 127).", noexec.problem(HostedSystem.IOS27));
        assertFalse(noexec.settled());
    }

    @Test
    public void aCrashAfterTheFirstLinesIsNotThePhonesAnswer() {
        String partial = "[ 1.0] xnuhost I xnuhost: session ABI 1, mode takeover, pid 5\n"
                + "[ 1.0] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads\n";
        HostedSelftest.Result r = HostedSelftest.parse(partial, SEGV, false);
        assertFalse(r.ok());
        assertFalse(r.settled());
        assertEquals("iOS 27's engine ended its check of this phone without an answer (ended by signal 11).", r.problem(HostedSystem.IOS27));
    }

    @Test
    public void aTimeoutIsSaidAsOneAndNotRemembered() {
        HostedSelftest.Result r = HostedSelftest.parse("[ 1.0] xnuhost I xnuhost: session ABI 1, mode takeover, pid 5\n", KILLED, true);
        assertFalse(r.ok());
        assertFalse(r.settled());
        assertEquals("iOS 27's engine did not finish its check of this phone in time: try again.", r.problem(HostedSystem.IOS27));
        // a passing text that was cut off by the timeout is no pass either
        assertFalse(HostedSelftest.parse(S25_APP, exit(0), true).ok());
    }

    @Test
    public void nullOutputIsAnEmptyOne() {
        assertFalse(HostedSelftest.parse(null, -1, false).started);
    }

    @Test
    public void anAnswerIsKeptForAnAppVersionAnEngineAnOsBuildAndAKernel() {
        String base = HostedSelftest.cacheKey("8", "abc123", "samsung/b0qxxx/b0q:16/BP2A.250605/S938BXXU1:user/release-keys", "6.6.30-android15-8-g1");
        assertEquals(base, HostedSelftest.cacheKey("8", "abc123", "samsung/b0qxxx/b0q:16/BP2A.250605/S938BXXU1:user/release-keys", "6.6.30-android15-8-g1"));
        // each part changing is a new key: an app update, a new engine, an OS update, a kernel flashed on the same build
        assertFalse(base.equals(HostedSelftest.cacheKey("9", "abc123", "samsung/b0qxxx/b0q:16/BP2A.250605/S938BXXU1:user/release-keys", "6.6.30-android15-8-g1")));
        assertFalse(base.equals(HostedSelftest.cacheKey("8", "def456", "samsung/b0qxxx/b0q:16/BP2A.250605/S938BXXU1:user/release-keys", "6.6.30-android15-8-g1")));
        assertFalse(base.equals(HostedSelftest.cacheKey("8", "abc123", "samsung/b0qxxx/b0q:16/BP2A.250905/S938BXXU2:user/release-keys", "6.6.30-android15-8-g1")));
        assertFalse(base.equals(HostedSelftest.cacheKey("8", "abc123", "samsung/b0qxxx/b0q:16/BP2A.250605/S938BXXU1:user/release-keys", "6.6.50-android15-8-g2")));
        // parts that run into each other are told apart by their separators
        assertFalse(HostedSelftest.cacheKey("8", "abc", "d", "e").equals(HostedSelftest.cacheKey("8", "abcd", "", "e")));
        // a null part is an empty one, not "null"
        assertEquals("8/abc//", HostedSelftest.cacheKey("8", "abc", null, null));
    }

    @Test
    public void theDigestKeepsWhatTheParserReadsAndParsesTheSame() {
        String digest = HostedSelftest.digest(S25_APP);
        // the engine's other lines (tasks: factory ...) are left out; the facts and the verdict stay
        assertFalse(digest, digest.contains("tasks: factory"));
        HostedSelftest.Result whole = HostedSelftest.parse(S25_APP, exit(0), false);
        HostedSelftest.Result kept = HostedSelftest.parse(digest, exit(0), false);
        assertEquals(whole.summary(), kept.summary());
        assertTrue(kept.ok());
        assertTrue(digest.endsWith("selftest: this host can run xnuhost\n"));
    }

    @Test
    public void aNoisyOutputStillKeepsTheVerdictThatComesLast() {
        // a cut at the first N characters of this output loses the verdict line (the engine prints it last)
        StringBuilder noisy = new StringBuilder("[ 1.0] xnuhost I xnuhost: session ABI 1, mode takeover, pid 5\n");
        noisy.append("[ 1.0] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads\n");
        noisy.append("[ 1.0] xnuhost I selftest: executable shared memfd mapping: yes\n");
        for (int i = 0; i < 20_000; i++) {
            noisy.append("[ 1.0] xnuhost I some other line number ").append(i).append(" of the engine's chatter\n");
        }
        noisy.append("[ 1.0] xnuhost I selftest: task factory: started; system-call trapping (seccomp): yes\n");
        noisy.append("[ 1.0] xnuhost I selftest: this host can run xnuhost\n");
        String digest = HostedSelftest.digest(noisy.toString());
        assertTrue(digest.length() < 2000);
        assertFalse("the first 8192 characters have no verdict", HostedSelftest.parse(noisy.substring(0, 8192), exit(0), false).ok());
        assertTrue(HostedSelftest.parse(digest, exit(0), false).ok());
        assertEquals(39, HostedSelftest.parse(digest, exit(0), false).userVaBits);
    }

    @Test
    public void relevantLinesThemselvesAreBoundedToTheirHeadAndTail() {
        // a flood of lines the parser reads: the host line (first) and the verdict (last) survive, the middle goes, each line is cut
        StringBuilder flood = new StringBuilder("[ 1.0] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads\n");
        for (int i = 0; i < 1000; i++) {
            flood.append("[ 1.0] xnuhost I selftest: note ").append(i).append(' ').append("x".repeat(1000)).append('\n');
        }
        flood.append("[ 1.0] xnuhost I selftest: this host can run xnuhost\n");
        String digest = HostedSelftest.digest(flood.toString());
        String[] lines = digest.split("\n");
        assertEquals(60, lines.length);
        for (String l : lines) {
            assertTrue(l.length() <= 400);
        }
        assertTrue(digest.startsWith("[ 1.0] xnuhost I host: page 4096"));
        assertTrue(HostedSelftest.parse(digest, exit(0), false).ok());
        assertEquals("", HostedSelftest.digest(null));
        assertEquals("", HostedSelftest.digest("CANNOT LINK EXECUTABLE: library \"libx.so\" not found\n"));
    }

    @Test
    public void theSummaryIsOneLineForTheLog() {
        String s = HostedSelftest.parse(S25_APP, exit(0), false).summary();
        assertEquals("ran, exit 0, page 4096, VA 39 bits, PAC yes, exec memfd yes, seccomp yes, max_map_count 0, verdict ok", s);
        assertFalse(s.contains("\n"));
        assertEquals("did not start, end unknown, verdict none", HostedSelftest.parse("", -1, false).summary());
    }

    /** The engine's probe line of the GPU driver (kgsl_import.c): one import of a memfd mapping with its descriptor open, in place and from a thread. */
    private static String withProbe(String probe) {
        return S25_APP.replace("[ 15544.990] xnuhost E memory", "[ 15544.990] xnuhost I selftest: kgsl import: " + probe + "\n[ 15544.990] xnuhost E memory");
    }

    @Test
    public void theKgslProbeLineIsReadForItsVariantAndWhatEachWayAnswered() {
        HostedSelftest.Result r = HostedSelftest.parse(withProbe("variant=direct direct=ok thread=ok node=/dev/kgsl-3d0"), exit(0), false);
        assertEquals("direct", r.kgslImport);
        assertEquals("ok", r.kgslDirect);
        assertEquals("ok", r.kgslThread);
        assertTrue(r.ok());                                     // the probe is no part of the engine's verdict
        r = HostedSelftest.parse(withProbe("variant=thread direct=EINVAL thread=ok node=/dev/kgsl-3d0"), exit(0), false);
        assertEquals("thread", r.kgslImport);
        assertEquals("EINVAL", r.kgslDirect);
        assertEquals("ok", r.kgslThread);
        r = HostedSelftest.parse(withProbe("variant=none direct=EINVAL thread=EPERM node=/dev/kgsl-3d0"), exit(0), false);
        assertEquals("none", r.kgslImport);
        assertEquals("EPERM", r.kgslThread);
        r = HostedSelftest.parse(withProbe("variant=absent node=/dev/kgsl-3d0 error=No such file or directory"), exit(0), false);
        assertEquals("absent", r.kgslImport);
        assertNull(r.kgslDirect);
        assertNull(r.kgslThread);
        assertTrue(r.summary().endsWith("kgsl import absent (?/?), verdict ok") || r.summary().contains("kgsl import absent"));
    }

    @Test
    public void noProbeLineOrAnUnknownVariantIsNoAnswer() {
        assertNull(HostedSelftest.parse(S25_APP, exit(0), false).kgslImport);
        assertNull(HostedSelftest.parse(withProbe("variant=maybe direct=ok"), exit(0), false).kgslImport);
        assertFalse(HostedSelftest.parse(S25_APP, exit(0), false).summary().contains("kgsl"));
    }

    @Test
    public void theProbeLineSurvivesTheDigest() {
        String out = withProbe("variant=thread direct=EINVAL thread=ok node=/dev/kgsl-3d0");
        HostedSelftest.Result whole = HostedSelftest.parse(out, exit(0), false);
        HostedSelftest.Result kept = HostedSelftest.parse(HostedSelftest.digest(out), exit(0), false);
        assertEquals(whole.kgslImport, kept.kgslImport);
        assertEquals(whole.kgslDirect, kept.kgslDirect);
        assertEquals(whole.summary(), kept.summary());
    }

    @Test
    public void everyReasonCanBeSaidForMacOsWithoutIosInIt() {
        String[] outs = {output(GOOD_HOST, "yes", null, LACKS), output(GOOD_HOST, "yes", "yes", LACKS),
                output("host: page 65536, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads", "yes", "yes", LACKS),
                output("host: page 4096, user VA 36 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads", "yes", "yes", LACKS),
                output("host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC no", "yes", "yes", LACKS)};
        for (String out : outs) {
            String mac = HostedSelftest.parse(out, exit(1), false).problem(HostedSystem.MACOS);
            String ios = HostedSelftest.parse(out, exit(1), false).problem(HostedSystem.IOS27);
            assertTrue(mac, mac.contains("macOS") && !mac.contains("iOS"));
            assertEquals(ios.replace("iOS 27", "macOS"), mac);
        }
        assertEquals("macOS's engine did not finish its check of this phone in time: try again.",
                HostedSelftest.parse("", -1, true).problem(HostedSystem.MACOS));
        assertEquals("macOS's engine could not be run on this phone (exit 127).",
                HostedSelftest.parse("", exit(127), false).problem(HostedSystem.MACOS));
    }
}
