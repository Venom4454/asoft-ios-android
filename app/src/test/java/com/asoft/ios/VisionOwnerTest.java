package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

import android.os.Handler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Who has the camera behind visionOS: CameraGate (never two owners), VisionCameraFeed (which one), VisionWalkCamera (ARCore's). */
public class VisionOwnerTest {
    @Test
    public void theNextOwnerWaitsUntilTheCameraIsGivenBack() {
        CameraGate gate = new CameraGate();
        List<String> told = new ArrayList<>();
        Object phone = new Object(), ar = new Object();
        assertTrue(gate.take(phone, () -> told.add("phone")));
        assertTrue("asked twice by its owner", gate.take(phone, () -> told.add("phone")));
        assertFalse(gate.take(ar, () -> told.add("ar")));
        assertSame(phone, gate.owner());
        assertEquals(List.of(), told);
        gate.release(phone);
        assertSame(ar, gate.owner());
        assertEquals(List.of("ar"), told);
        assertTrue(gate.take(ar, () -> told.add("again")));
        gate.release(ar);
        assertNull(gate.owner());
    }

    @Test
    public void whoGaveUpWaitingGetsNothing() {
        CameraGate gate = new CameraGate();
        List<String> told = new ArrayList<>();
        Object a = new Object(), b = new Object(), c = new Object();
        gate.take(a, () -> { });
        gate.take(b, () -> told.add("b"));
        gate.take(c, () -> told.add("c, old"));
        gate.take(c, () -> told.add("c"));
        gate.release(b);                // closed before it ever opened
        gate.release(b);
        assertSame(a, gate.owner());
        gate.release(a);
        assertEquals(List.of("c"), told);
        gate.release(a);                // not its any more
        assertSame(c, gate.owner());
    }

    private static final class FakeSource implements VisionCameraSource {
        @Override
        public void start(Handler h, Sink s) {
        }

        @Override
        public void stop() {
        }
    }

    private static final class FakeWalk implements HostedWalkCamera {
        final List<Consumer> set = new ArrayList<>();

        @Override
        public void setCameraConsumer(Consumer c, int minTextureHeight) {
            assertEquals(VisionWalkCamera.MIN_TEXTURE, minTextureHeight);
            set.add(c);
        }
    }

    @Test
    public void theSourceChangesOnlyWithTheOwner() {
        List<HostedWalkCamera> over = new ArrayList<>();
        VisionCameraFeed feed = new VisionCameraFeed(FakeSource::new, w -> {
            over.add(w);
            return new FakeSource();
        });
        FakeWalk first = new FakeWalk(), second = new FakeWalk();
        assertNull("the living room: no camera", feed.choose(false, null));
        assertNull("Walking alone feeds no view", feed.choose(false, first));
        Supplier<VisionCameraSource> phone = feed.choose(true, null);
        assertSame(phone, feed.choose(true, null));
        Supplier<VisionCameraSource> walking = feed.choose(true, first);          // Walking turned on
        assertNotSame(phone, walking);
        assertSame(walking, feed.choose(true, first));
        walking.get();
        assertEquals(List.of(first), over);
        assertSame("Walking off, or ARCore gave up", phone, feed.choose(true, null));
        assertNull("pause, small window", feed.choose(false, null));
        Supplier<VisionCameraSource> after = feed.choose(true, second);          // the screen came back: a new session
        assertNotSame(walking, after);
        after.get();
        assertEquals(List.of(first, second), over);
    }

    private static HostedWalkCamera.Picture picture() {
        return new HostedWalkCamera.Picture(null, 1920, 1080, 5, 7, 90, new float[8], new float[] {1400, 1401}, new float[] {960, 540}, false);
    }

    @Test
    public void arcoresPicturesReachTheViewOnItsThreadUntilItStops() {
        FakeWalk walk = new FakeWalk();
        VisionWalkCamera source = new VisionWalkCamera(walk);
        List<Runnable> queued = new ArrayList<>();
        List<VisionCameraSource.Picture> got = new ArrayList<>();
        List<String> said = new ArrayList<>();
        source.begin(queued::add, new VisionCameraSource.Sink() {
            @Override
            public void picture(VisionCameraSource.Picture p) {
                got.add(p);
            }

            @Override
            public void ended(String why) {
                said.add("ended");
            }

            @Override
            public void paused() {
                said.add("paused");
            }
        });
        assertEquals(List.of(source), walk.set);
        source.onCameraFrame(picture());        // not tracking: the picture goes on all the same
        assertTrue("on the view's thread, not the tracker's", got.isEmpty());
        queued.remove(0).run();
        VisionCameraSource.Picture p = got.get(0);
        assertEquals("the sensors' clock", 7, p.timeNs);
        assertEquals(90, p.orientation);
        assertEquals(1401, p.fy, 0);
        assertEquals(960, p.cx, 0);
        p.done.run();
        source.onCameraStopped();
        queued.remove(0).run();
        assertEquals(List.of("paused"), said);
        source.onCameraFrame(picture());
        source.stop();
        queued.remove(0).run();                 // queued before the stop: not passed on
        assertEquals(1, got.size());
        source.onCameraFrame(picture());
        source.onCameraStopped();
        assertTrue(queued.isEmpty());
        assertNull(walk.set.get(walk.set.size() - 1));
    }

    /**
     * The guest's screen opens right behind the start and asks once whether it lies over the camera, so the start says it before the state
     * lets a screen see a guest. (Until 0.2.3 the run's own thread said it, seconds later: the room was gone and no camera was behind it.)
     */
    @Test
    public void theStartSaysWhetherTheCameraIsBehindBeforeAScreenCanAsk() throws java.io.IOException {
        String s = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/main/java/com/asoft/ios/HostedService.java")),
                java.nio.charset.StandardCharsets.UTF_8);
        int start = s.indexOf("static void start(Context c, HostedSystem s, boolean afterWarning)");
        int said = s.indexOf("visionCamera = cameraRoom(c, s);", start), seen = s.indexOf("state = STARTING;", start);
        assertTrue(start > 0 && said > start && seen > said);
        assertTrue("the run only takes it back", s.contains("visionCamera &= metalRun;"));
    }
}
