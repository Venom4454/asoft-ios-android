package com.asoft.ios;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What {@code libxnuhost.so --selftest} said, read from its output and its end (HostedDevice runs it once in a process of the
 * app and keeps the answer). The engine prints, with the log prefix "[ 15544.990] xnuhost I ":
 * <pre>
 * host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads, per-thread key control
 * selftest: executable shared memfd mapping: yes
 * selftest: kgsl import: variant=thread direct=EINVAL thread=ok node=/dev/kgsl-3d0
 * memory: vm.max_map_count is 0 and could not be raised to 1048576 (not root?): the kernel's mappings may run out
 * selftest: task factory: started; system-call trapping (seccomp): yes
 * selftest: this host can run xnuhost
 * </pre>
 * and exits 0, or ends with "this host lacks something xnuhost needs (see above)" and exits 1. The verdict is the engine's own
 * (page size at most 16 KiB, a user address space of 39 bits or more, PAC with one key set for threads and forks, or no PAC and
 * the engine's depac mode with LSE atomics and the crypto extension, an executable shared memfd mapping, seccomp trapping); this
 * class only reads the facts to say which of them failed, in words for the screen.
 * No Android in here: the JVM tests run it on the S25's real output and on invented failing ones (HostedSelftestTest).
 */
final class HostedSelftest {
    private HostedSelftest() {}

    /** What the engine's own verdict line says. */
    static final String VERDICT_OK = "this host can run xnuhost";
    static final String VERDICT_LACKS = "this host lacks something xnuhost needs";

    private static final Pattern HOST = Pattern.compile("host: page (\\d+), user VA (\\d+) bits, counter (\\d+) Hz, PAC ([^\\r\\n]*)");
    private static final Pattern MEMFD = Pattern.compile("selftest: executable shared memfd mapping: ([^\\r\\n]*)");
    private static final Pattern SECCOMP = Pattern.compile("system-call trapping \\(seccomp\\): (\\w+)");
    /** "selftest: CPU features: LSE yes, crypto NO (AES PMULL SHA1 SHA2), CRC32 yes, JSCVT no, FCMA no, LRCPC yes" (engines from the PAC-less work on). */
    private static final Pattern CPU = Pattern.compile("selftest: CPU features: LSE (\\w+), crypto (\\w+) \\([^)]*\\), CRC32 (\\w+), JSCVT (\\w+), FCMA (\\w+), LRCPC (\\w+)");
    /**
     * The engine's probe of the GPU driver: one import of a memfd mapping whose descriptor stays open, tried in place and from a helper
     * thread: "variant=direct|thread|none|absent direct=ok|EINVAL ... thread=ok|..." (direct: the driver takes it as it is, kernel 5.10 and
     * newer; thread: only from the thread, the old msm-5.4 driver; none: neither; absent: no GPU node to open).
     */
    private static final Pattern KGSL = Pattern.compile("selftest: kgsl import: variant=(\\w+)([^\\r\\n]*)");
    private static final Pattern KGSL_DIRECT = Pattern.compile("\\bdirect=(\\S+)");
    private static final Pattern KGSL_THREAD = Pattern.compile("\\bthread=(\\S+)");
    private static final Pattern MAP_COUNT = Pattern.compile("vm\\.max_map_count is (\\d+)");

    /** The parsed answer; {@link #problem} is the reason text, null when the phone passed. */
    static final class Result {
        /** The engine printed its first line: the program started (else it was not run at all: not executable, no loader ...). */
        boolean started;
        /** Not an AArch64 Linux host ("host: not AArch64 Linux"). */
        boolean notAarch64;
        int pageSize = -1, userVaBits = -1;
        long counterHz = -1;
        /** The text after "PAC ": "yes, keys shared ...", "no", "present but keys differ ..."; null when the line is missing. */
        String pac;
        /** "yes", or the error text the engine printed instead; null when the line is missing. */
        String memfdExec;
        /** "yes" or "NO"; null when the line is missing (the task factory did not start). */
        String seccomp;
        boolean taskFactoryStarted;
        /** The engine's "depac: on" line: it makes iOS's code plain (no pointer authentication needed). */
        boolean depac;
        /**
         * Whether the pinned depac code map fits the set this build installs: "ok" or "no: why" (HostedDepac.fact), put here by
         * HostedDevice.selftest for a CPU without PAC (the port request keeps it); null when not asked.
         */
        String depacMap;
        /** The CPU facts line, "yes"/"NO"/"no" each; null when the line is missing (an engine from before the PAC-less work). */
        String lse, crypto, crc32, jscvt, fcma, lrcpc;
        /** The probe's variant: "direct", "thread", "none" or "absent"; null when the engine printed no such line (an older engine). */
        String kgslImport;
        /** What each way answered ("ok" or an errno name such as EINVAL); null when not said. */
        String kgslDirect, kgslThread;
        /** vm.max_map_count as the engine read it (0: not readable for an app); -1 when it did not say. */
        long mapCount = -1;
        /** The engine's verdict line: OK, LACKS or null (none). */
        String verdict;
        /** The wait status the program ended with (Render.endStatus; -1: unknown) and whether it was stopped by the app's own timeout. */
        int rawStatus = -1;
        boolean timedOut;

        boolean exitedWith(int code) {
            return rawStatus >= 0 && (rawStatus & 0x7f) == 0 && ((rawStatus >> 8) & 0xff) == code;
        }

        /** The phone can run xnuhost: the engine said so and exited 0. */
        boolean ok() {
            return !timedOut && VERDICT_OK.equals(verdict) && exitedWith(0);
        }

        /** The CPU has no usable pointer authentication and the engine goes on without it (depac): LSE and the crypto extension are there. */
        boolean runsWithoutPac() {
            return pac != null && !pac.startsWith("yes") && depac && "yes".equals(lse) && "yes".equals(crypto);
        }

        /**
         * Whether this answer is the phone's own and will not change on a second try (the engine ran to its verdict). A
         * timeout, a signal, a program that did not start and the like might be this moment's, so they are not remembered.
         */
        boolean settled() {
            return !timedOut && (VERDICT_OK.equals(verdict) || VERDICT_LACKS.equals(verdict)) && (exitedWith(0) || exitedWith(1));
        }

        /** What is wrong with this phone, in @s's words for the screen, the first thing found; null when it passed. */
        /** iOS 27's sentence. */
        String problem() {
            return problem(HostedSystem.IOS27);
        }

        String problem(HostedSystem s) {
            if (ok()) {
                return null;
            }
            if (timedOut) {
                return s.name + "'s engine did not finish its check of this phone in time: try again.";
            }
            if (notAarch64) {
                return s.name + " needs a 64-bit ARM phone; the engine says this is not one.";
            }
            if (!started) {
                return s.name + "'s engine could not be run on this phone" + endNote() + ".";
            }
            if (pageSize > 16384) {
                return "This phone's memory pages are " + pageSize / 1024 + " KB; " + s.name + " needs 16 KB or smaller.";
            }
            if (userVaBits >= 0 && userVaBits < 39) {
                return "This phone's kernel gives apps a " + userVaBits + "-bit address space; " + s.name + " needs 39 bits or more.";
            }
            if (pac != null && !pac.startsWith("yes") && !runsWithoutPac()) {
                if (pac.startsWith("no") && depac && "NO".equals(lse)) {
                    return "This phone's CPU has no pointer authentication and no LSE atomics (Armv8.1); " + s.name + " needs the second at least.";
                }
                if (pac.startsWith("no") && depac && "NO".equals(crypto)) {
                    return "This phone's CPU has no pointer authentication and no crypto extension (AES and SHA-2 instructions); " + s.name + " needs the second at least.";
                }
                if (pac.startsWith("no")) {
                    return "This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); " + s.name + " needs it.";
                }
                return "This phone's pointer authentication keys " + (pac.contains("fork") ? "change when an app starts a process"
                        : "differ between threads") + "; " + s.name + " needs one set of keys.";
            }
            if (memfdExec != null && !"yes".equals(memfdExec)) {
                return "This phone does not let an app run code from shared memory (" + memfdExec + "); " + s.name + " needs that.";
            }
            if (seccomp != null && !"yes".equals(seccomp)) {
                return "This phone's kernel does not let an app trap system calls (seccomp); " + s.name + " needs that.";
            }
            if (!taskFactoryStarted && seccomp == null && memfdExec != null) {
                return s.name + "'s engine could not start its helper process on this phone.";
            }
            if (VERDICT_LACKS.equals(verdict)) {
                return s.name + "'s engine checked this phone and says it lacks something it needs.";
            }
            return s.name + "'s engine ended its check of this phone without an answer" + endNote() + ".";
        }

        /** " (ended by signal 9)", " (exit 3)" or "" for how the program ended. */
        private String endNote() {
            if (rawStatus < 0) {
                return "";
            }
            int sig = rawStatus & 0x7f;
            return sig != 0 ? " (ended by signal " + sig + ")" : " (exit " + ((rawStatus >> 8) & 0xff) + ")";
        }

        /** One line for the app's log: the facts the check read and how it ended. */
        String summary() {
            StringBuilder s = new StringBuilder();
            s.append(started ? "ran" : "did not start");
            if (timedOut) {
                s.append(", timed out");
            }
            s.append(", ").append(rawStatus < 0 ? "end unknown" : (rawStatus & 0x7f) != 0 ? "signal " + (rawStatus & 0x7f) : "exit " + ((rawStatus >> 8) & 0xff));
            if (pageSize >= 0) {
                s.append(", page ").append(pageSize).append(", VA ").append(userVaBits).append(" bits");
            }
            if (pac != null) {
                s.append(", PAC ").append(pac.indexOf(',') > 0 ? pac.substring(0, pac.indexOf(',')) : pac);
                if (depac) {
                    s.append(" (depac").append(lse == null ? "" : ", LSE " + lse + ", crypto " + crypto).append(")");
                }
            }
            if (memfdExec != null) {
                s.append(", exec memfd ").append(memfdExec);
            }
            if (seccomp != null) {
                s.append(", seccomp ").append(seccomp);
            }
            if (mapCount >= 0) {
                s.append(", max_map_count ").append(mapCount);
            }
            if (kgslImport != null) {
                s.append(", kgsl import ").append(kgslImport).append(" (").append(kgslDirect == null ? "?" : kgslDirect).append("/")
                        .append(kgslThread == null ? "?" : kgslThread).append(")");
            }
            s.append(", verdict ").append(verdict == null ? "none" : verdict.equals(VERDICT_OK) ? "ok" : "lacks");
            return s.toString();
        }
    }

    /**
     * Reads @output (what the engine wrote, its log prefix and all) and how it ended: @rawStatus is the wait status
     * (Render.endStatus; -1 when not known) and @timedOut says the app stopped it for taking too long.
     */
    static Result parse(String output, int rawStatus, boolean timedOut) {
        Result r = new Result();
        r.rawStatus = rawStatus;
        r.timedOut = timedOut;
        String text = output == null ? "" : output;
        r.started = text.contains("xnuhost: session ABI") || text.contains("host: ");
        r.notAarch64 = text.contains("host: not AArch64 Linux");
        Matcher m = HOST.matcher(text);
        if (m.find()) {
            r.pageSize = toInt(m.group(1));
            r.userVaBits = toInt(m.group(2));
            r.counterHz = toLong(m.group(3));
            r.pac = m.group(4).trim();
        }
        m = MEMFD.matcher(text);
        if (m.find()) {
            r.memfdExec = m.group(1).trim();
        }
        m = SECCOMP.matcher(text);
        if (m.find()) {
            r.seccomp = m.group(1);
        }
        m = KGSL.matcher(text);
        if (m.find()) {
            String v = m.group(1);
            r.kgslImport = v.equals("direct") || v.equals("thread") || v.equals("none") || v.equals("absent") ? v : null;
            Matcher d = KGSL_DIRECT.matcher(m.group(2));
            r.kgslDirect = d.find() ? d.group(1) : null;
            Matcher t = KGSL_THREAD.matcher(m.group(2));
            r.kgslThread = t.find() ? t.group(1) : null;
        }
        r.taskFactoryStarted = text.contains("selftest: task factory: started");
        r.depac = text.contains("depac: on");
        m = CPU.matcher(text);
        if (m.find()) {
            r.lse = m.group(1);
            r.crypto = m.group(2);
            r.crc32 = m.group(3);
            r.jscvt = m.group(4);
            r.fcma = m.group(5);
            r.lrcpc = m.group(6);
        }
        m = MAP_COUNT.matcher(text);
        if (m.find()) {
            r.mapCount = toLong(m.group(1));
        }
        if (text.contains("selftest: " + VERDICT_OK)) {
            r.verdict = VERDICT_OK;
        } else if (text.contains("selftest: " + VERDICT_LACKS)) {
            r.verdict = VERDICT_LACKS;
        }
        return r;
    }

    /**
     * What an answer is kept for: the app version, the engine's SHA-256, the OS build (an update brings a new kernel and may change
     * the seccomp policy) and the kernel release (a custom kernel on the same build). Any of them changing runs the check again.
     */
    static String cacheKey(String appVersion, String engineSha, String fingerprint, String kernelRelease) {
        return appVersion + "/" + engineSha + "/" + (fingerprint == null ? "" : fingerprint) + "/" + (kernelRelease == null ? "" : kernelRelease);
    }

    private static final int KEEP_LINE = 400, KEEP_LINES = 30;

    /** Whether a line is one {@link #parse} reads. */
    private static boolean relevant(String line) {
        return line.contains("xnuhost: session ABI") || line.contains("host: ") || line.contains("selftest: ") || line.contains("vm.max_map_count is") || line.contains("depac: on");
    }

    /**
     * Only the lines {@link #parse} reads, each cut to 400 characters and at most the first and the last 30 of them: what is kept of
     * an output between runs. Cutting the output to its first N characters instead would lose the verdict line, which comes last,
     * whenever something noisy came before it; this keeps the host line (first) and the verdict (last) whatever the noise. Parsing
     * the digest gives what parsing the output gives.
     */
    static String digest(String output) {
        if (output == null) {
            return "";
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String l : output.split("\r?\n", -1)) {
            if (relevant(l)) {
                lines.add(l.length() > KEEP_LINE ? l.substring(0, KEEP_LINE) : l);
            }
        }
        if (lines.size() > 2 * KEEP_LINES) {
            java.util.List<String> kept = new java.util.ArrayList<>(lines.subList(0, KEEP_LINES));
            kept.addAll(lines.subList(lines.size() - KEEP_LINES, lines.size()));
            lines = kept;
        }
        return String.join("\n", lines) + (lines.isEmpty() ? "" : "\n");
    }

    private static int toInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long toLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
