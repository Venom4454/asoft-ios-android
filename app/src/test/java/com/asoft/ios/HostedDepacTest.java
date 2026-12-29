package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.Test;

/**
 * The depac code map's pin and its use (HostedDepac): which phones get depac settings, and that a map is only taken for the exact
 * set and plug-in it was made for. The repository's own runtime.json, asset and setup/hosted27.json are read, so a change of one
 * without the others fails here.
 */
public class HostedDepacTest {
    private static File find(String... names) {
        for (String n : names) {
            if (new File(n).isFile()) {
                return new File(n);
            }
        }
        throw new AssertionError("not found: " + names[0]);
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static String runtime() throws IOException {
        return text(find("src/main/assets/hosted/runtime.json", "app/src/main/assets/hosted/runtime.json"));
    }

    private static String hosted27() throws IOException {
        return text(find("../setup/hosted27.json", "setup/hosted27.json"));
    }

    private static HostedDepac.Subject good(HostedDepac.Pin pin) {
        HostedDepac.Subject s = new HostedDepac.Subject();
        s.build = pin.build;
        s.device = pin.device;
        s.files.putAll(pin.imageFiles);
        s.addonSha = pin.addons.get(0);
        return s;
    }

    @Test
    public void theRepositoryPinsAMapAndItsAssetIsThatFile() throws IOException {
        HostedDepac.Pin pin = HostedDepac.parse(runtime());
        assertNotNull(pin);
        assertNull(pin.problem, pin.problem);
        File asset = find("src/main/assets/hosted/depac.map", "app/src/main/assets/hosted/depac.map");
        assertEquals(pin.size, asset.length());
        assertEquals(pin.sha256, HostedRun.sha256(asset));
    }

    @Test
    public void theMapFitsTheSetAndTheAddOnTheBuildInstalls() throws IOException {
        // what the app installs: setup/hosted27.json's set and the plug-in runtime.json pins
        HostedAddon.Pins addon = HostedAddon.parse(runtime());
        assertNotNull(addon);
        HostedDepac.Pin pin = HostedDepac.parse(runtime());
        assertNull(HostedDepac.mismatch(pin, HostedDepac.ofSetup(hosted27(), addon.sha256)));
    }

    @Test
    public void aMapFitsOnlyTheSetAndPluginItWasMadeFor() throws IOException {
        HostedDepac.Pin pin = HostedDepac.parse(runtime());
        assertNull(HostedDepac.mismatch(pin, good(pin)));
        // the second plug-in of the pin fits as well
        HostedDepac.Subject second = good(pin);
        second.addonSha = pin.addons.get(1).toUpperCase(java.util.Locale.ROOT);
        assertNull(HostedDepac.mismatch(pin, second));

        HostedDepac.Subject other = good(pin);
        other.build = "24B119";
        assertTrue(HostedDepac.mismatch(pin, other), HostedDepac.mismatch(pin, other).contains("24A446"));

        other = good(pin);
        other.files.put("os", "0".repeat(64));
        assertTrue(HostedDepac.mismatch(pin, other).contains("os image"));

        other = good(pin);
        other.files.remove("systemos");
        assertTrue(HostedDepac.mismatch(pin, other).contains("systemos"));

        other = good(pin);
        other.addonSha = "f".repeat(64);
        assertTrue(HostedDepac.mismatch(pin, other).contains("ffffffff"));

        other = good(pin);
        other.addonSha = "";      // no plug-in beside the kernel: the guest uses the one of its Data seed, which the map does not cover
        assertTrue(HostedDepac.mismatch(pin, other).contains("none"));
    }

    @Test
    public void noPinOrABadPinFitsNothing() {
        HostedDepac.Subject s = new HostedDepac.Subject();
        assertTrue(HostedDepac.mismatch(null, s).contains("no code map"));
        assertNull(HostedDepac.parse("{\"engine\":{}}"));
        assertNull(HostedDepac.parse("not json"));
        HostedDepac.Pin bad = HostedDepac.parse("{\"depac_map\":{\"file\":\"depac.map\",\"size\":10,\"sha256\":\"12\"}}");
        assertNotNull(bad.problem);
        assertTrue(HostedDepac.mismatch(bad, s).contains("wrong"));
        assertNotNull(HostedDepac.parse("{\"depac_map\":{\"file\":\"x.map\"}}").problem);
        assertNotNull(HostedDepac.parse("{\"depac_map\":3}").problem);
    }

    @Test
    public void theRefusalNamesWhatIsWrong() {
        String r = HostedDepac.refusal("the code map was made for other os image bytes than this set has");
        assertTrue(r, r.startsWith("This phone's CPU has no pointer authentication."));
        assertTrue(r, r.contains("other os image bytes"));
    }

    @Test
    public void theEngineIsToldDepacOnAndTheMapsPath() {
        List<String> s = HostedDepac.sets(new File("/data/user/0/com.asoft.ios/files/hosted27/depac/depac.map"));
        assertEquals("depac=on", s.get(0));
        assertEquals("depac-map=/data/user/0/com.asoft.ios/files/hosted27/depac/depac.map", s.get(1).replace(File.separatorChar, '/'));
        assertEquals(2, s.size());
        // a path the engine's --set cannot carry is no setting
        assertNull(HostedDepac.sets(new File("/data/a b/depac.map")));
        // the sets pass the command line's own check
        List<String> cmd = HostedRun.command("/x/libxnuhost.so", new File("/i"), new File("/d"), new File("/s"), 4096, s);
        assertTrue(cmd.contains(s.get(1)));
    }

    @Test
    public void theMapIsLaidChecked() throws IOException {
        File asset = find("src/main/assets/hosted/depac.map", "app/src/main/assets/hosted/depac.map");
        byte[] bytes = Files.readAllBytes(asset.toPath());
        HostedDepac.Pin pin = HostedDepac.parse(runtime());
        File dir = Files.createTempDirectory("depac").toFile();
        File to = HostedDepac.mapFile(dir);
        assertEquals("depac.map", to.getName());
        HostedDepac.lay(pin, to, () -> new ByteArrayInputStream(bytes));
        assertEquals(pin.sha256, HostedRun.sha256(to));
        // already there: the source is not even opened
        HostedDepac.lay(pin, to, () -> {
            throw new IOException("opened");
        });
        // another file under the name is replaced by the pinned bytes
        Files.write(to.toPath(), new byte[] {1, 2, 3});
        HostedDepac.lay(pin, to, () -> new ByteArrayInputStream(bytes));
        assertEquals(pin.sha256, HostedRun.sha256(to));
        // bytes that are not the pinned ones are refused and leave nothing under the name
        File none = new File(dir, "other/depac.map");
        try {
            HostedDepac.lay(pin, none, () -> new ByteArrayInputStream(new byte[] {9, 9}));
            fail("a map that is not the pinned one was laid");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("pins"));
        }
        assertFalse(none.exists());
        assertFalse(new File(none.getParentFile(), "depac.map.tmp").exists());
    }

    @Test
    public void aSetsManifestGivesTheSameSubjectAsTheSetupFile() throws IOException {
        HostedAddon.Pins addon = HostedAddon.parse(runtime());
        HostedDepac.Subject fromSetup = HostedDepac.ofSetup(hosted27(), addon.sha256);
        // the image's own manifest names build, device and the files with role and sha256, as the setup file does
        String manifest = "{\"format\":1,\"build\":\"" + fromSetup.build + "\",\"device\":\"" + fromSetup.device + "\",\"files\":["
                + "{\"path\":\"os.img\",\"size\":1,\"sha256\":\"" + fromSetup.files.get("os") + "\",\"role\":\"os\"},"
                + "{\"path\":\"systemos.img\",\"size\":1,\"sha256\":\"" + fromSetup.files.get("systemos") + "\",\"role\":\"systemos\"}]}";
        HostedDepac.Subject fromManifest = HostedDepac.ofManifest(manifest, addon.sha256);
        assertEquals(fromSetup.build, fromManifest.build);
        assertEquals(fromSetup.device, fromManifest.device);
        assertEquals(fromSetup.files.get("os"), fromManifest.files.get("os"));
        assertNull(HostedDepac.mismatch(HostedDepac.parse(runtime()), fromManifest));
        // an empty or unreadable manifest fits nothing
        assertNotNull(HostedDepac.mismatch(HostedDepac.parse(runtime()), HostedDepac.ofManifest("", addon.sha256)));
    }

    // ---- the gate and the port request ----

    private static HostedSelftest.Result noPac() {
        return HostedSelftest.parse("[ 1.000] xnuhost I xnuhost: session ABI 1, mode takeover, pid 100\n"
                + "[ 1.001] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC no, per-thread key control\n"
                + "[ 1.002] xnuhost I depac: on (this CPU has no PAC): pointer authentication is made plain\n"
                + "[ 1.003] xnuhost I selftest: CPU features: LSE yes, crypto yes (AES PMULL SHA1 SHA2), CRC32 yes, JSCVT no, FCMA no, LRCPC no\n"
                + "[ 1.005] xnuhost I selftest: executable shared memfd mapping: yes\n"
                + "[ 1.006] xnuhost I selftest: task factory: started; system-call trapping (seccomp): yes\n"
                + "[ 1.007] xnuhost I selftest: " + HostedSelftest.VERDICT_OK + "\n", 0, false);
    }

    private static HostedGate.Facts phone() {
        HostedGate.Facts f = new HostedGate.Facts();
        f.abi = "arm64-v8a";
        f.sdk = 37;
        f.release = "17";
        f.selftest = noPac();
        f.gpu = HostedGate.GPU_ADRENO;
        f.kernelRelease = "6.6.30-android15-8-g3a1e2b0c4d5f-abogki373145874-4k";
        f.totalRamBytes = 10_513L << 20;
        f.model = "SM-S938B";
        return f;
    }

    @Test
    public void aPacLessPhonePassesTheGateWithAFittingMapAndIsRefusedWithoutOne() {
        assertTrue(noPac().runsWithoutPac());
        HostedGate.Facts f = phone();
        HostedGate.Verdict ok = HostedGate.decide(f);
        assertTrue(ok.reasons.toString(), ok.ok());
        f.depacMapProblem = "the code map was not made for this GPU plug-in (c9436ae8)";
        HostedGate.Verdict v = HostedGate.decide(f);
        assertFalse(v.ok());
        assertEquals(1, v.reasons.size());
        assertTrue(v.problem(), v.problem().contains("no pointer authentication") && v.problem().contains("GPU plug-in (c9436ae8)"));
    }

    @Test
    public void withoutPacIos16AndIos7NeedNoMapAndTheSystemsWithoutOneSayTheirOwnName() {
        HostedGate.Facts f = phone();
        for (String map : new String[] {null, "the code map was made for other os image bytes than this set has"}) {
            f.depacMapProblem = map;
            for (HostedSystem s : HostedSystem.ALL) {
                HostedGate.Verdict v = HostedGate.decide(f, s);
                boolean named = v.problem() != null && v.problem().contains("no pointer authentication");
                boolean runs = s.ios27() ? map == null : s.ios16() || s.ios7();
                assertEquals(s.id + " " + v.reasons, !runs, named);
                assertEquals(runs, HostedDepac.problem(s, map) == null);
                if (!runs && !s.ios27()) {
                    assertTrue(v.problem(), v.problem().contains(s.name + " needs it"));
                }
            }
        }
        // iOS 27 not on the phone (0.2.0's bug: its missing set refused the others at the start)
        String absent = HostedDepac.mismatch(HostedDepac.parse("{}"), new HostedDepac.Subject());
        assertNotNull(absent);
        assertNull(HostedDepac.problem(HostedSystem.IOS16, absent));
        assertNull(HostedDepac.problem(HostedSystem.IOS7, absent));
        assertNotNull(HostedDepac.problem(HostedSystem.IOS27, absent));
    }

    @Test
    public void aPhoneWithPacNeverMeetsTheMapCheck() {
        HostedGate.Facts f = phone();
        f.selftest = HostedSelftest.parse(HostedSelftestTest.S25_APP, 0, false);
        f.depacMapProblem = "would refuse";      // not read for a CPU with PAC; if it were set the gate still ignores it
        assertTrue(HostedGate.decide(f).ok());
    }

    @Test
    public void thePortRequestKeepsWhatTheMapSaidAndTheRootedModeStillNeedsPac() {
        PortProbe.App app = PortFixtures.app();
        app.selftest.pac = "no, per-thread key control";
        app.selftest.depac = true;
        app.selftest.lse = "yes";
        app.selftest.crypto = "yes";
        app.selftest.depacMap = "ok";
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5), null), app);
        assertEquals("ok", f.get(PortFacts.HOST, "depac_map"));
        // a fitting map helps iOS 27 without root only: a rooted session has no depac
        assertEquals("fail", PortRequest.floors(f).get(0).result);
        // a phone with PAC has no such fact and is not touched
        PortProbe.App pacApp = PortFixtures.app();
        assertNull(PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5), null), pacApp).get(PortFacts.HOST, "depac_map"));
    }
}
