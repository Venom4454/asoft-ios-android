package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * iOS 27 on a phone whose CPU has no pointer authentication (PAC): the engine makes iOS's code plain (its depac mode) and
 * needs a code map, depac.map, that tells code from the data an executable page also holds. The map is made on a PC from the
 * files of one image set and of the GPU plug-in laid beside its kernel, so it fits exactly those: another set or another
 * plug-in has pages it does not list, and the engine would change data it takes for code (the FIPS self-test of iOS's
 * corecrypto then panics the kernel). This class holds what runtime.json pins ("depac_map"), decides whether a map fits a set,
 * and gives the settings that start the engine with it. The decision is plain data, so the JVM tests run it (HostedDepacTest);
 * the phone's side (the asset, the copy) is the last part.
 *
 * On a phone with PAC nothing here is used: depac stays off, the engine's default.
 */
final class HostedDepac {
    private HostedDepac() {}

    /** The map's name where the app puts it, and its asset. */
    static final String FILE = "depac.map";
    static final String ASSET = "hosted/depac.map";

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /** What runtime.json pins for the map, or why the entry cannot be used. */
    static final class Pin {
        /** Words for the log; null when the entry is whole. */
        final String problem;
        final long size;
        final String sha256;
        /** The OS build, the device and the SHA-256 of the images (by role, "os" and "systemos") the map was made for. */
        final String build, device;
        final Map<String, String> imageFiles;
        /** The SHA-256 of each GPU plug-in the map covers. */
        final List<String> addons;

        Pin(String problem, long size, String sha256, String build, String device, Map<String, String> imageFiles, List<String> addons) {
            this.problem = problem;
            this.size = size;
            this.sha256 = sha256;
            this.build = build;
            this.device = device;
            this.imageFiles = imageFiles;
            this.addons = addons;
        }

        static Pin problem(String why) {
            return new Pin(why, 0, "", "", "", Collections.<String, String>emptyMap(), Collections.<String>emptyList());
        }
    }

    /**
     * The "depac_map" entry of runtime.json: null when there is none (a build without a map: a PAC-less phone is then not
     * supported); a Pin with a problem when it is there and wrong.
     */
    static Pin parse(String runtimeJson) {
        Object root = MiniJson.parse(runtimeJson);
        Object e = root instanceof Map ? ((Map<?, ?>) root).get("depac_map") : null;
        if (e == null) {
            return null;
        }
        if (!(e instanceof Map)) {
            return Pin.problem("depac_map is not an object");
        }
        Map<?, ?> m = (Map<?, ?>) e;
        if (!FILE.equals(MiniJson.str(m, "file"))) {
            return Pin.problem("depac_map names the file \"" + MiniJson.str(m, "file") + "\", not " + FILE);
        }
        Object sz = m.get("size");
        if (!(sz instanceof Double) || (Double) sz < 1 || (Double) sz != Math.rint((Double) sz) || (Double) sz > 1e9) {
            return Pin.problem("depac_map's size is not a whole number of bytes, 1 or more");
        }
        String sha = MiniJson.str(m, "sha256");
        if (!SHA256.matcher(sha).matches()) {
            return Pin.problem("depac_map's sha256 is not 64 lower-case hex digits");
        }
        Object made = m.get("made_for");
        if (!(made instanceof Map)) {
            return Pin.problem("depac_map has no made_for: what the map was made for");
        }
        Map<?, ?> mf = (Map<?, ?>) made;
        String build = MiniJson.str(mf, "build"), device = MiniJson.str(mf, "device");
        if (build.isEmpty() || device.isEmpty()) {
            return Pin.problem("depac_map's made_for names no build or device");
        }
        Map<String, String> images = new HashMap<>();
        Object im = mf.get("image_files");
        if (!(im instanceof Map) || ((Map<?, ?>) im).isEmpty()) {
            return Pin.problem("depac_map's made_for lists no image file");
        }
        for (Map.Entry<?, ?> en : ((Map<?, ?>) im).entrySet()) {
            String v = MiniJson.str(en.getValue());
            if (!(en.getKey() instanceof String) || !SHA256.matcher(v).matches()) {
                return Pin.problem("depac_map's made_for has an image file that is not a SHA-256");
            }
            images.put((String) en.getKey(), v);
        }
        List<String> addons = new ArrayList<>();
        Object al = mf.get("gpu_addons");
        if (!(al instanceof List) || ((List<?>) al).isEmpty()) {
            return Pin.problem("depac_map's made_for lists no GPU plug-in");
        }
        for (Object o : (List<?>) al) {
            String v = MiniJson.str(o);
            if (!SHA256.matcher(v).matches()) {
                return Pin.problem("depac_map's made_for has a GPU plug-in that is not a SHA-256");
            }
            addons.add(v);
        }
        return new Pin(null, (long) (double) (Double) sz, sha, build, device, Collections.unmodifiableMap(images),
                Collections.unmodifiableList(addons));
    }

    /** What the map is held against: the set's build and device, its images' SHA-256 by role, and the GPU plug-in that will be there. */
    static final class Subject {
        String build = "", device = "";
        final Map<String, String> files = new HashMap<>();
        /** SHA-256 of the plug-in beside the kernel; "" when there is none (the guest then uses the one of its Data seed). */
        String addonSha = "";
    }

    /**
     * Why the map does not fit @s (null: it fits). A map is used only for exactly the set and plug-in it was made for; there is
     * no "close enough".
     */
    static String mismatch(Pin pin, Subject s) {
        if (pin == null) {
            return "this build carries no code map for iOS 27 without pointer authentication";
        }
        if (pin.problem != null) {
            return "the code map's entry in runtime.json is wrong (" + pin.problem + ")";
        }
        if (!pin.build.equals(s.build) || !pin.device.equals(s.device)) {
            return "the code map was made for iOS build " + pin.build + " on " + pin.device + ", this set is "
                    + (s.build.isEmpty() ? "not known" : s.build + " on " + s.device);
        }
        for (Map.Entry<String, String> e : pin.imageFiles.entrySet()) {
            String have = s.files.get(e.getKey());
            if (have == null || !have.equalsIgnoreCase(e.getValue())) {
                return "the code map was made for other " + e.getKey() + " image bytes than this set has";
            }
        }
        if (s.addonSha.isEmpty()) {
            return "the code map covers a GPU plug-in and this set has none beside its kernel";
        }
        for (String a : pin.addons) {
            if (a.equalsIgnoreCase(s.addonSha)) {
                return null;
            }
        }
        return "the code map was not made for this GPU plug-in (" + s.addonSha.substring(0, 8) + ")";
    }

    /** The words on the screen for a phone that has no PAC and whose set has no fitting map. */
    static String refusal(String mismatch) {
        return "This phone's CPU has no pointer authentication. iOS 27 can run on it only with a code map made for the exact "
                + "iOS image and GPU plug-in, and here " + mismatch + ".";
    }

    /**
     * Why @s cannot run on a CPU without PAC (null: it can). iOS 27 needs the map; @ios27Mismatch is why it does not fit (null: it does).
     * iOS 16's and iOS 7's programs are plain arm64: the engine makes only the kernel plain, and that needs no map. The other systems'
     * programs are arm64e and nobody made a map for them; the iPhone Duo's own map is for a CPU with PAC (HostedDuo.refusal).
     */
    static String problem(HostedSystem s, String ios27Mismatch) {
        if (s.ios27()) {
            return ios27Mismatch == null ? null : refusal(ios27Mismatch);
        }
        if (s.ios16() || s.ios7()) {
            return null;
        }
        return "This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it). " + s.name + " needs it in this version; "
                + "iOS 27, iOS 16 and iOS 7 can run without it.";
    }

    /** The subject from setup/hosted27.json (what the set will be) and the plug-in runtime.json pins; the add-on is what the app lays. */
    static Subject ofSetup(String hostedJson, String addonSha) {
        Subject s = new Subject();
        Object root = MiniJson.parse(hostedJson);
        if (root instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) root;
            s.build = MiniJson.str(m, "build");
            s.device = MiniJson.str(m, "device");
            files(m, s);
        }
        s.addonSha = addonSha == null ? "" : addonSha;
        return s;
    }

    /** The subject from an image set's own manifest.json (the files in it carry "role" and "sha256"); @addonSha is the plug-in found beside the kernel. */
    static Subject ofManifest(String manifestText, String addonSha) {
        return ofSetup(manifestText, addonSha);
    }

    private static void files(Map<?, ?> m, Subject s) {
        Object list = m.get("files");
        if (!(list instanceof List)) {
            return;
        }
        for (Object o : (List<?>) list) {
            if (o instanceof Map) {
                String role = MiniJson.str((Map<?, ?>) o, "role"), sha = MiniJson.str((Map<?, ?>) o, "sha256");
                if (!role.isEmpty() && !sha.isEmpty()) {
                    s.files.put(role, sha);
                }
            }
        }
    }

    /**
     * What the engine is told when the CPU has no PAC and the map fits: depac on (said out loud, not left to its automatic
     * choice) and the map's path. Null when the path cannot be a --set value.
     */
    static List<String> sets(File map) {
        String path = map.getPath();
        if (path.isEmpty() || path.matches(".*[\\s\\u0000].*")) {
            return null;
        }
        List<String> s = new ArrayList<>();
        s.add("depac=on");
        s.add("depac-map=" + path);
        return s;
    }

    /** Where the app puts the map for the engine to read (beside the set, not in it: the set's folder holds what its manifest lists). */
    static File mapFile(File hostedRoot) {
        return new File(new File(hostedRoot, "depac"), FILE);
    }

    /**
     * Copies the map from @source to @to when @to is not already the pinned file; the bytes are checked against the pin before they
     * are named (a half-written copy never has the name). IOException when @source is not the pinned file.
     */
    static void lay(Pin pin, File to, HostedAddon.Source source) throws IOException {
        if (pin == null || pin.problem != null) {
            throw new IOException("no code map is pinned");
        }
        if (to.isFile() && to.length() == pin.size && pin.sha256.equals(HostedRun.sha256(to))) {
            return;
        }
        File dir = to.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("the folder " + dir.getPath() + " cannot be made");
        }
        File tmp = new File(dir, FILE + ".tmp");
        try (InputStream in = source.open()) {
            Files.copy(in, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        if (tmp.length() != pin.size || !pin.sha256.equals(HostedRun.sha256(tmp))) {
            tmp.delete();
            throw new IOException("the code map in this build is not the one runtime.json pins");
        }
        Files.move(tmp.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // ---- the phone's side

    /** SHA-256 of the plug-in runtime.json pins ("" when none): what the app lays beside the kernel. */
    private static String pinnedAddon(Context c) {
        HostedAddon.Pins p = HostedAddon.parse(HostedRun.runtimeJson(c));
        return p == null || p.problem != null ? "" : p.sha256;
    }

    private static String assetText(Context c, String name) {
        try (InputStream s = c.getAssets().open(name)) {
            return new String(Io.readAll(s), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /**
     * Why the map does not fit what this build installs (setup/hosted27.json's set and the plug-in runtime.json pins), null when
     * it fits. The panel's check and the port request use this one: the set may not be on the phone yet.
     */
    static String mismatchForSetup(Context c) {
        return mismatch(parse(HostedRun.runtimeJson(c)), ofSetup(assetText(c, "setup/hosted27.json"), pinnedAddon(c)));
    }

    /**
     * Why the map does not fit the set that is on the phone (its own manifest.json) and the plug-in beside its kernel; null when
     * it fits. The start asks this one. Reads the add-on's file when it is not the pinned one. Not on the UI thread.
     */
    static String mismatchForInstalled(Context c) {
        File image = HostedRun.image(HostedRun.root(c));
        String text;
        try {
            File mf = new File(image, HostedImage.MANIFEST);
            text = mf.isFile() && mf.length() < (4 << 20) ? new String(Files.readAllBytes(mf.toPath()), StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            text = "";
        }
        String addon = "";
        HostedAddon.Pins pins = HostedAddon.parse(HostedRun.runtimeJson(c));
        File a = new File(image, HostedAddon.ADDON);
        if (a.isFile()) {
            if (pins != null && pins.problem == null && HostedAddon.state(image, pins) == HostedAddon.State.CURRENT) {
                addon = pins.sha256;
            } else {
                String got = HostedRun.sha256(a);
                addon = got == null ? "" : got;
            }
        }
        return mismatch(parse(HostedRun.runtimeJson(c)), ofManifest(text, addon));
    }

    /** "ok" or "no: why": the fact the port request keeps for a PAC-less phone. */
    static String fact(Context c) {
        String why = mismatchForSetup(c);
        return why == null ? "ok" : "no: " + why;
    }

    /** Puts the pinned map in its place for this run (the asset, checked); the --set values for the engine. */
    static List<String> prepare(Context c) throws IOException {
        Pin pin = parse(HostedRun.runtimeJson(c));
        File to = mapFile(HostedRun.root(c));
        lay(pin, to, () -> c.getAssets().open(ASSET));
        List<String> s = sets(to);
        if (s == null) {
            throw new IOException("the code map's path cannot be given to the engine: " + to.getPath());
        }
        return s;
    }
}
