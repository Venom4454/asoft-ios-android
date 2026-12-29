package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phone gate of the hosted XNU mode (iOS 27 or macOS, without root), as pure decisions: what a phone must have, one check at a
 * time, each with its own words for the screen. HostedDevice reads the facts off the phone (build values, the engine's
 * --selftest, /dev/kgsl-3d0, the kernel release, the memory) and hands them to {@link #decide}; no Android in here, so the
 * JVM tests run it (HostedGateTest).
 *
 * The checks, in the order their reasons are listed (every failed one is listed, so a phone that is out for three reasons says
 * all three): 64-bit ARM; the Android version the screen needs; the engine's own check of the CPU and the kernel (HostedSelftest);
 * an Adreno GPU with a kernel driver new enough; memory. The storage check stays where it was (HostedService.refusal).
 *
 * Where the numbers come from:
 * - Android 10 (API 29): the screen's native code (xhscreen.c) calls by name only what API 29 has (ASurfaceControl and
 *   ASurfaceTransaction, setBuffer + setOnComplete); ASurfaceControl_fromJava (Android 14) and setBufferWithRelease (Android 16)
 *   are looked up at run time, with the older calls and then a copying loop (ANativeWindow_lock) behind them. So the screen
 *   asks no more than the app's own minSdk; the check is here so that a lower minSdk cannot let a phone through unasked.
 * - The GPU driver: KGSL of msm-5.4 and older refuses a host pointer into a memfd whose descriptor is open (EINVAL, the published
 *   app's A#148/A#160 finding), and xnuhost keeps its RAM memfd open (its task processes map it); 5.10 and newer take it. The engine
 *   does the import from a helper thread that has no such descriptor where the plain one is refused (kgsl_import.c), so the question
 *   is not the kernel's number but whether either way works on this phone: the engine's --selftest tries both on a memfd of its own and
 *   prints which one worked ({@link HostedSelftest.Result#kgslImport}). The kernel number (5.10) is the answer only when that line is
 *   missing (an engine without the probe, or a node the probe could not open), as it was before.
 * - Adreno: drm2kgsl, the guest's GPU layer, speaks KGSL only. A phone without Adreno (Mali, Xclipse, ...) draws iOS 27 through
 *   its own Vulkan driver instead (G1: the engine's asoft-gpu=remote, a GPU process of the app that turns the guest's Metal into
 *   Vulkan) when the build carries that process and the phone has Vulkan 1.3 (the floor of the Metal-to-Vulkan layer); otherwise,
 *   or after that way failed on this phone, it draws on the CPU. The other systems have no Vulkan way yet.
 * - Memory: the S25 Ultra (12 GB, MemTotal 10,513 MiB) ran a 4096 MiB guest with MemAvailable 1.0-1.8 GB; One UI and the system
 *   took MemTotal - MemAvailable = 4,969 MiB before the guest started. An 8 GB phone is not tried, so less memory than that
 *   estimate is a caution on the card and its smallest memory (HostedRam.defaultFor), not a refusal: nothing was measured that says
 *   such a phone cannot run it.
 */
final class HostedGate {
    private HostedGate() {}

    /** The lowest Android API level the screen path calls by name (see above). */
    static final int MIN_SDK = 29;
    /** The kernel a KGSL that takes the guest's pages in place needs: 5.10. Only a stand-in for the engine's probe now (see above). */
    static final int MIN_KERNEL_MAJOR = 5, MIN_KERNEL_MINOR = 10;
    /**
     * What Android and the system keep before the guest starts (MemTotal - MemAvailable on the S25 Ultra with One UI up), in MiB:
     * the S25 measurement. A smaller phone's share is taken as half of its memory when that is less (HostedRam.androidShareBytes;
     * the half is an estimate nobody measured).
     */
    static final long ANDROID_BASELINE_MIB = 5000;

    static final int GPU_ADRENO = 0, GPU_MALI = 1, GPU_OTHER = 2;

    /** Dev builds: checks named in files/hosted27/dev-gate.txt are skipped (see {@link #skips}). */
    static final String DEV_FILE = "dev-gate.txt";
    static final Set<String> SKIPPABLE = new HashSet<>(java.util.Arrays.asList("ram", "kernel", "gpu", "phantom"));

    /**
     * A line of a dev build's dev-gate.txt that is not a skip: with it the app treats this phone as one without an Adreno GPU, so
     * iOS 27 starts in the CPU drawing mode (the warning, the one-time confirmation, the engine's gpu=2d) even on a phone that has
     * Adreno. A dev build only; a release build ignores the file (HostedDevice.facts reads it only when debuggable).
     */
    static final String DEV_CPU_DRAW = "cpu-draw";

    /**
     * Another line of a dev build's dev-gate.txt: iOS 27 draws through the phone's Vulkan driver (G1) on an Adreno phone too, as it
     * does on a phone without Adreno; the Galaxy S25 Ultra's own Vulkan driver stands in for a Mali one. {@link #DEV_CPU_DRAW} wins.
     */
    static final String DEV_VULKAN_DRAW = "vulkan-draw";

    /**
     * The lowest Vulkan the Metal-to-Vulkan layer runs on as it is: 1.3 (VK_MAKE_VERSION packing, as Android's feature version has it).
     * A layer with the Vulkan 1.3 adapter names a lower one in runtime.json ({@link Facts#vulkanMin}); below 1.3 it builds 1.3's parts
     * over the older driver.
     */
    static final int VULKAN_MIN = (1 << 22) | (3 << 12);

    /** What the phone showed; the checks read these and nothing else. */
    static final class Facts {
        /** Build.SUPPORTED_ABIS[0] ("" when none). */
        String abi = "";
        /** Build.VERSION.SDK_INT and RELEASE. */
        int sdk;
        String release = "";
        /** The engine's --selftest answer; null when it was not run (the first checks failed, or the engine is not there). */
        HostedSelftest.Result selftest;
        int gpu = GPU_OTHER;
        /** uname's release, e.g. "6.6.30-android15-8-g..." ("" when unreadable). */
        String kernelRelease = "";
        /** ActivityManager.MemoryInfo.totalMem. */
        long totalRamBytes;
        String model = "";
        /**
         * Why the pinned code map does not fit the set this build installs (HostedDepac.mismatchForSetup); null when it fits or was not
         * asked for. Only read for a CPU without PAC.
         */
        String depacMapProblem;
        /** Checks to leave out (dev builds only; {@link #skips}). */
        Set<String> skip = new HashSet<>();
        /** The dev word {@link #DEV_CPU_DRAW} was found (set only in a dev build). */
        boolean devCpuDraw;
        /** The dev word {@link #DEV_VULKAN_DRAW} was found (set only in a dev build). */
        boolean devVulkanDraw;
        /**
         * The build can draw through the phone's Vulkan driver: the GPU process and its Metal-to-Vulkan layer are beside the engine,
         * and the pinned engine knows asoft-gpu (HostedRun.vulkanCarried).
         */
        boolean vulkanCarried;
        /** The phone's Vulkan as Android reports it (FEATURE_VULKAN_HARDWARE_VERSION, VK_MAKE_VERSION packing); 0 when none. */
        int vulkanVersion;
        /** The lowest Vulkan the pinned layer runs on (HostedRun.vulkanMin: runtime.json's vulkan_layer.vulkan_min, else 1.3). */
        int vulkanMin = VULKAN_MIN;
        /**
         * Why drawing through the phone's Vulkan driver failed at an earlier start of this app version, engine and OS build (the GPU
         * process's own words); null when it did not fail.
         */
        String vulkanFailed;
    }

    /** The answer: the reasons a phone is out (empty: it is in) and a note for a phone that is in. */
    static final class Verdict {
        final List<String> reasons = new ArrayList<>();
        /** A visible caution on a phone that passes every check; null when there is none. */
        String note;
        /**
         * The system will be drawn by the CPU only (the engine gets gpu=2d): the phone's GPU cannot be used (no Adreno GPU, or an
         * Adreno whose driver does not take the engine's memory), or the dev word asked for it.
         */
        boolean cpuDraw;
        /**
         * The system is drawn through the phone's own Vulkan driver (G1: the engine gets asoft-gpu=remote); cpuDraw is false then.
         * iOS 27 only, on a phone without Adreno (or with the dev word).
         */
        boolean vulkanDraw;
        /**
         * The phone's Adreno path cannot be used (no Adreno, or a driver that does not take the engine's memory; the dev words aside).
         * What draws on it only (the rooted mode, which has neither CPU drawing nor the Vulkan way) is refused where this is set.
         */
        boolean gpuUnusable;

        boolean ok() {
            return reasons.isEmpty();
        }

        /** The reasons, one a line; null when the phone is in. */
        String problem() {
            return reasons.isEmpty() ? null : String.join("\n", reasons);
        }
    }

    /** The verdict for @s: the same facts, in @s's words (iOS 27 or macOS needs what the engine needs). */
    /** iOS 27's verdict. */
    static Verdict decide(Facts f) {
        return decide(f, HostedSystem.IOS27);
    }

    static Verdict decide(Facts f, HostedSystem s) {
        Verdict v = new Verdict();
        if (!"arm64-v8a".equals(f.abi)) {
            v.reasons.add(s.name + " needs a 64-bit ARM phone; this one reports " + (f.abi.isEmpty() ? "no CPU type" : f.abi) + ".");
        }
        if (f.sdk < MIN_SDK) {
            v.reasons.add(s.name + " needs Android 10 or newer; this phone has Android " + (f.release.isEmpty() ? "(" + f.sdk + ")" : f.release) + ".");
        }
        if (f.selftest != null) {
            String why = f.selftest.problem(s);
            if (why != null) {
                v.reasons.add(why);
            } else if (f.selftest.runsWithoutPac()) {
                // no PAC: what that means is different for each system (HostedDepac.problem)
                String noPac = HostedDepac.problem(s, f.depacMapProblem);
                if (noPac != null) {
                    v.reasons.add(noPac);
                }
            }
        } else if ("arm64-v8a".equals(f.abi) && f.sdk >= MIN_SDK) {
            // the checks above passed and the engine was not run: it is not in this build, and without its check nothing says the
            // CPU and the kernel can do what it needs (on a phone that failed the first checks it was left out on purpose)
            v.reasons.add(s.name + "'s engine (" + HostedRun.ENGINE + ") is not in this build, so this phone cannot be checked.");
        }
        // CPU drawing: the phone's GPU cannot be used, so the engine draws nothing in 3D (gpu=2d) and the guest uses its own
        // software renderer. That is so when the phone has no Adreno GPU (nothing in the app reaches another GPU) or has one whose
        // driver cannot take the engine's memory (the import probe says "none", or there is no probe line and the kernel is below
        // the minimum or cannot be read). iOS 27, iOS 16 and watchOS are known to draw on the CPU; macOS only when MAC_CPU_DRAW says
        // it was seen to. The dev word asks for it on an Adreno phone too.
        boolean noAdreno = f.gpu != GPU_ADRENO && !f.skip.contains("gpu");
        String driver = noAdreno || f.gpu != GPU_ADRENO || f.skip.contains("kernel") ? null : driverProblem(f);
        v.gpuUnusable = noAdreno || driver != null;
        // the phone's own Vulkan driver (G1): iOS 27 on a phone without Adreno, or the dev word on one with it; CPU drawing when the
        // build does not carry it, the phone's Vulkan is too old, or it failed here before (vulkanProblem says which)
        boolean wantVulkan = s.ios27() && !f.devCpuDraw && (noAdreno || f.devVulkanDraw);
        String vulkan = wantVulkan ? vulkanProblem(f) : null;
        v.vulkanDraw = wantVulkan && vulkan == null;
        // (the dev word is not for visionOS: it has no CPU picture, and with gpu=2d its display server ends in a crash loop)
        v.cpuDraw = !v.vulkanDraw && (noAdreno || driver != null || f.devCpuDraw && !s.vision());
        if (s.vision() && v.gpuUnusable) {
            // visionOS's compositor draws with Metal only: there is no CPU picture to fall back to
            v.reasons.add("visionOS draws only with an Adreno GPU whose driver takes the engine's memory"
                    + (noAdreno ? ": " + gpuName(f).toLowerCase(Locale.ROOT).replace("this phone's gpu", "this phone's GPU") + " has no path to it."
                    : ". " + driver));
        }
        if (v.ok() && v.vulkanDraw) {
            v.note = vulkanNote(s, f);
        }
        if (v.ok() && v.cpuDraw) {
            String why = f.devCpuDraw && f.gpu == GPU_ADRENO ? "CPU drawing was asked for in dev-gate.txt on this Adreno phone."
                    : vulkan != null ? vulkan
                    : f.gpu != GPU_ADRENO ? gpuName(f) + " has no GPU path in the app yet."
                    : driver;
            v.note = cpuDrawWarning(s, why);
        }
        if (v.ok() && !modelOk(f.model)) {
            String m = "Not tested on this phone model yet: " + s.name + " has only been run on the Galaxy S25 Ultra"
                    + (f.model.isEmpty() ? "." : " (this is a " + f.model + ").");
            v.note = v.note == null ? m : v.note + "\n" + m;
        }
        if (v.ok() && !f.skip.contains("ram") && !HostedRam.fitsAny(s, f.totalRamBytes)) {
            // no size of this system fits: it starts with its smallest (HostedRam.defaultFor), with this caution and no refusal
            String low = HostedRam.cautionNote(s, f.totalRamBytes);
            v.note = v.note == null ? low : v.note + "\n" + low;
        }
        return v;
    }

    /** The title of the one-time question before the first start in CPU drawing (iOS 27's words; see {@link #cpuDrawTitle}). */
    static final String CPU_DRAW_TITLE = "iOS 27 will be drawn by the CPU only";
    static final String CPU_DRAW_YES = "Start with CPU drawing";

    /** {@link #CPU_DRAW_TITLE} in @s's words. */
    static String cpuDrawTitle(HostedSystem s) {
        return s.name + " will be drawn by the CPU only";
    }

    /**
     * What the rooted mode says where the phone's GPU cannot be used: it draws on the GPU only, and CPU drawing is the mode
     * without root (gpu=2d is not passed by the rooted scripts).
     */
    static String rootedRefusal(HostedSystem s) {
        return "The rooted mode of " + s.name + " draws on the phone's GPU, and this phone's GPU cannot be used. "
                + "Drawing by the CPU is available without root.";
    }

    /**
     * The facts of an Adreno phone whose GPU driver cannot be used, as the start of the CPU drawing warning, or null when it can be
     * used. (In CPU drawing nothing is imported into the driver, so the kernel matters only to decide this.)
     */
    private static String driverProblem(Facts f) {
        String probe = f.selftest == null ? null : f.selftest.kgslImport;
        int[] k = kernelVersion(f.kernelRelease);
        if ("direct".equals(probe) || "thread".equals(probe)) {
            // the engine's own import worked here, in place (a driver that takes the memfd as it is) or from its helper thread (the old
            // msm-5.4 driver): the kernel's number does not matter
            return null;
        }
        String adreno = "This phone has an Adreno GPU, but ";
        if ("none".equals(probe)) {
            String kern = k == null ? "" : " (Linux kernel " + k[0] + "." + k[1] + ")";
            return adreno + "its GPU driver" + kern + " does not take the guest's memory from the engine, neither directly nor through its"
                    + " helper thread (" + f.selftest.kgslDirect + " / " + f.selftest.kgslThread + ").";
        }
        if (k == null) {
            return adreno + "its Linux kernel version could not be read (\"" + f.kernelRelease + "\"), so its GPU driver cannot be judged.";
        }
        if (k[0] < MIN_KERNEL_MAJOR || k[0] == MIN_KERNEL_MAJOR && k[1] < MIN_KERNEL_MINOR) {
            // no probe line: the number stands in for it
            String old = "(Linux kernel " + k[0] + "." + k[1] + "; it needs " + MIN_KERNEL_MAJOR + "." + MIN_KERNEL_MINOR
                    + " or newer; the engine's own test of the driver could not be read).";
            return adreno + "its GPU driver is too old " + old;
        }
        return null;
    }

    /** "This phone's GPU (Mali)", "This phone's GPU" (a GPU the app does not tell by name), "This phone's GPU (Adreno)" (the dev word). */
    private static String gpuName(Facts f) {
        return "This phone's GPU" + (f.gpu == GPU_MALI ? " (Mali)" : f.gpu == GPU_ADRENO ? " (Adreno)" : "");
    }

    /**
     * Why iOS 27 cannot be drawn through this phone's Vulkan driver, as the start of the CPU drawing warning; null when it can. The
     * build without the GPU process keeps the words it had before the Vulkan way existed.
     */
    private static String vulkanProblem(Facts f) {
        if (!f.vulkanCarried) {
            return gpuName(f) + " has no GPU path in the app yet.";
        }
        if (f.vulkanVersion < f.vulkanMin) {
            return gpuName(f) + (f.vulkanVersion <= 0 ? " reports no Vulkan" : " has Vulkan " + vulkanText(f.vulkanVersion))
                    + "; drawing on it needs Vulkan " + vulkanText(f.vulkanMin) + " or newer.";
        }
        if (f.vulkanFailed != null) {
            return "Drawing on " + "t" + gpuName(f).substring(1) + " failed at an earlier start (" + f.vulkanFailed
                    + "). The app tries it again after its next update.";
        }
        return null;
    }

    /** "1.3" of a VK_MAKE_VERSION number (the patch level left out). */
    static String vulkanText(int version) {
        return (version >>> 22) + "." + ((version >>> 12) & 0x3ff);
    }

    /**
     * The card's caution where @s is drawn through the phone's Vulkan driver: what it is, that it is new, and what happens when it
     * fails. Nothing here was run on a Mali phone: the Galaxy S25 Ultra's Vulkan driver stood in for one.
     */
    static String vulkanNote(HostedSystem s, Facts f) {
        String who = f.devVulkanDraw && f.gpu == GPU_ADRENO ? "Drawing through the Vulkan driver was asked for in dev-gate.txt on this Adreno phone. "
                : "";
        // below Vulkan 1.3 the layer's adapter builds 1.3's parts over the driver: newer still, and run on no phone yet
        String adapted = f.vulkanVersion > 0 && f.vulkanVersion < VULKAN_MIN ? " An adapter builds the Vulkan " + vulkanText(VULKAN_MIN)
                + " parts it needs over this older driver; that part has not run on a phone yet, and some effects may be drawn less exactly." : "";
        return who + s.name + " is drawn on " + "t" + gpuName(f).substring(1) + " through its Vulkan driver"
                + (f.vulkanVersion > 0 ? " (Vulkan " + vulkanText(f.vulkanVersion) + ")" : "") + ". This way is new: it has only run on a"
                + " Galaxy S25 Ultra standing in for such a phone." + adapted + " The first start downloads its GPU library (about 20 MB, once) and"
                + " prepares its shaders, so it is slower. If drawing"
                + " on the GPU fails, " + s.name + " is turned off with the reason and the next start draws on the CPU.";
    }

    /**
     * Why a start that was to draw through the phone's Vulkan driver draws on the CPU instead: the GPU plug-in with the guest's half
     * of that way (HostedAddon.VULKAN_DRIVER) is not beside the kernel yet (a release downloads it; the app's log says why it is not
     * there). Only that start: the next one tries again. For cpuDrawWarning.
     */
    static final String VULKAN_DRIVER_MISSING = "The GPU plug-in that lets this phone's Vulkan driver draw could not be had this time"
            + " (the app's log says why); the next start tries again.";

    /**
     * Why a start that was to draw through the phone's Vulkan driver draws on the CPU instead: the GPU library the GPU process loads
     * (HostedVulkanLayer) could not be had (a release downloads it at the first such start; the app's log says why). Only that start:
     * the next one tries again. For cpuDrawWarning.
     */
    static final String VULKAN_LAYER_MISSING = "The GPU library that lets this phone's Vulkan driver draw could not be downloaded this"
            + " time (the app's log says why); the next start tries again.";

    /** Why a start drew on the CPU when the set's kernel is older than the one the Vulkan way needs (HostedAddon.VulkanDriver). */
    static final String VULKAN_KERNEL_OLD = "This set's kernel is older than the one drawing through this phone's Vulkan driver needs;"
            + " it is drawn by the CPU until the set's update is made.";

    /** What the end of a run says when its drawing through the phone's Vulkan driver failed (@why: the GPU process's words). */
    static String vulkanFailedText(HostedSystem s, String why) {
        return "Drawing on this phone's GPU failed (" + why + "), so " + s.name + " was turned off. The next start draws on the CPU,"
                + " which is slow; the app tries the GPU again after its next update.";
    }

    /**
     * The warning of CPU drawing, for the card and for the one-time question: @why (what is wrong with the GPU), then what it means
     * for @s. iOS 27's second sentence is what was measured: a Galaxy S25 Ultra with 3D unavailable (2026-11-20) showed its first
     * picture after 34-54 s, the lock screen after about two minutes, the home screen after about two and a half, with a black
     * wallpaper and slow icons; Settings was usable. Another system has no such measurement, so its sentence says only that it is
     * drawn by the CPU, opens slower, and has no 3D.
     */
    static String cpuDrawWarning(HostedSystem s, String why) {
        return why + (s.ios27()
                ? " iOS 27 will be drawn by the CPU only, and that is slow: even on the fastest phone tried, the lock screen"
                        + " took about two minutes. The wallpaper stays black, and games and 3D apps will not work."
                : " " + s.name + " will be drawn by the CPU only, so it will open slower, and nothing that needs 3D will work."
                        + (s == HostedSystem.MACOS ? " When macOS was last tried without the GPU, its window server kept restarting and the desktop did not come up." : ""));
    }

    /**
     * The Metal add-on line of a guest panel (watchOS, iOS 16, iOS 7, visionOS: its add-on is part of its set): iOS 16 says it draws on the CPU; iOS 7 has no add-on, its GL draws on
     * the GPU by itself; watchOS does when the set has no add-on
     * or when @cpuDraw (the add-on stays in the set but the engine gets gpu=2d, so the guest is not offered 3D).
     */
    static String guestDrawLine(HostedSystem s, boolean addonInSet, boolean cpuDraw) {
        if (s.ios7() && !cpuDraw) {
            return s.name + " draws on the phone's GPU.";
        }
        if (s.ios16() || s.ios7()) {
            return s.name + " draws on the CPU (2D).";
        }
        String who = s.vision() ? s.name : "the watch";
        if (cpuDraw) {
            return (addonInSet ? "The Metal add-on is in the set, but this phone's GPU cannot be used: " : "") + who + " draws on the CPU.";
        }
        return addonInSet ? "The Metal add-on is in the set: " + who + " gets the phone's GPU." : "No Metal add-on in the set: " + who + " draws on the CPU.";
    }

    /** The phone the mode ran on: the Galaxy S25 Ultra (SM-S938B, -S938U ...). */
    static boolean modelOk(String model) {
        return model != null && model.startsWith("SM-S938");
    }

    private static final Pattern KERNEL = Pattern.compile("^\\s*(\\d+)\\.(\\d+)(?!\\d).*$", Pattern.DOTALL);

    /**
     * {major, minor} of a kernel release as uname prints it ("6.6.30-android15-8-g1234", "5.10.168-android12-9-00001-gfd9",
     * "5.4.147-qgki-g2b6", "4.14.186+", "6.1", "5.15android"); null when it does not start with two numbers. Also takes a
     * /proc/version line ("Linux version 6.6.30 ...").
     */
    static int[] kernelVersion(String release) {
        if (release == null) {
            return null;
        }
        String r = release.trim();
        if (r.startsWith("Linux version ")) {
            r = r.substring("Linux version ".length());
        }
        Matcher m = KERNEL.matcher(r);
        if (!m.matches()) {
            return null;
        }
        try {
            return new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * The checks a dev build's dev-gate.txt names, one a line ("ram", "kernel", "gpu", "phantom"; blank lines and lines starting
     * with # left out, unknown names ignored): for trying the mode on a phone the gate refuses (an 8 GB phone with the 3072 MiB
     * setting, a kernel the app cannot read) or on the S25 whose child-process limit was lifted over adb. Not for the CPU
     * and the engine's self-check: those are facts, not estimates.
     */
    static Set<String> skips(List<String> lines) {
        Set<String> s = new HashSet<>();
        for (String line : lines) {
            String n = line.trim().toLowerCase(Locale.ROOT);
            if (SKIPPABLE.contains(n)) {
                s.add(n);
            }
        }
        return s;
    }

    /**
     * A line of a dev build's dev-gate.txt that is not a skip: with it the app takes Android's child process limit as not seen
     * lifted whatever it read (HostedPhantomAccess.local), so the refusal, the panel's warning and the screen with the steps can
     * be looked at on a phone whose limit is lifted, without changing a setting of the phone. It makes the gate stricter, never
     * looser.
     */
    static final String DEV_LIMIT_UNSEEN = "limit-unseen";

    /**
     * Another line of a dev build's dev-gate.txt that is not a skip: with it the app takes the limit as not seen lifted AND
     * Developer options as blocked by an administrator, whatever it read, so the warning and the start from it (a phone where the
     * limit cannot be lifted, HostedPhantom.State.CANNOT_LIFT) can be looked at on any phone without changing a setting of it.
     * Unlike {@link #DEV_LIMIT_UNSEEN} this one can be looser: on a phone whose limit is really on it turns the refusal into the
     * warned start. A dev build only, like the skips.
     */
    static final String DEV_LIMIT_CANNOT = "limit-cannot";

    /** @file (a dev-gate.txt) has the line @word (spaces round it and case aside); false when it is not there or not readable. */
    static boolean devNames(File file, String word) {
        if (file == null || !file.isFile() || file.length() > 4096) {
            return false;
        }
        try {
            for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                if (line.trim().toLowerCase(Locale.ROOT).equals(word)) {
                    return true;
                }
            }
        } catch (IOException | RuntimeException e) {
            // not readable: not named
        }
        return false;
    }

    /** {@link #skips} of a file; empty when it is not there or not readable. */
    static Set<String> skipsOf(File file) {
        if (file == null || !file.isFile() || file.length() > 4096) {
            return new HashSet<>();
        }
        try {
            return skips(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return new HashSet<>();
        }
    }
}
