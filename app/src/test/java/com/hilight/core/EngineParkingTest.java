package com.hilight.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;
import org.junit.Test;

/** Review 2: parking observed at the real wait, and deliberate starts deduplicated by id. */
public final class EngineParkingTest {

    private static final int[] LEDS = {1, 2, 3, 4, 5, 6, 7, 8};
    private static final String SOLID =
            "\"ambient\":{\"mode\":\"solid\",\"color\":4278255360},\"ambientTimeoutMs\":60000";

    /** Records opens and writes; signals the first open after [armOpenSignal]. */
    private static final class FakeIo implements LightsBackend.SessionIo {
        final AtomicInteger opens = new AtomicInteger();
        volatile CountDownLatch openSignal;
        volatile boolean open;

        @Override public boolean open(int priority) {
            opens.incrementAndGet();
            open = true;
            CountDownLatch signal = openSignal;
            if (signal != null && priority != LightsBackend.CLEANUP_PRIORITY) signal.countDown();
            return true;
        }

        @Override public boolean close() {
            open = false;
            return true;
        }

        @Override public boolean set(int[] ids, int[] colors) { return true; }
    }

    private static final class Clock implements LightsBackend.Clock, Engine.ElapsedRealtimeClock {
        volatile long now = 100_000;
        @Override public long nowMs() { return now; }
    }

    private static LightsBackend lights(FakeIo io, Clock clock) {
        LightsBackend lights = new LightsBackend(io, LEDS, 33, clock, millis -> { });
        // Finish the startup cleanup cycle so the renderer starts idle and released.
        for (int i = 0; i < LightsBackend.MAX_CLEANUP_BORROWS; i++) {
            clock.now += LightsBackend.CLEANUP_RETRY_MS;
            lights.forceBlack();
        }
        assertTrue(lights.isBlackClearTerminal());
        return lights;
    }

    @Test
    public void renderLoopReallyParksAndAStateDocumentWakesIt() throws Exception {
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine engine = new Engine(lights(io, clock), clock);
        CountDownLatch parked = new CountDownLatch(1);
        engine.parkHookForTest = parked::countDown;
        engine.start();
        try {
            engine.setState("{\"enabled\":false}");
            assertTrue("the loop reached the park wait",
                    parked.await(2, TimeUnit.SECONDS));

            CountDownLatch opened = new CountDownLatch(1);
            io.openSignal = opened;
            long woke = System.nanoTime();
            engine.setState("{\"enabled\":true,\"arm\":true," + SOLID + "}");
            assertTrue("woken by the document", opened.await(1, TimeUnit.SECONDS));
            assertTrue("well before the park fallback",
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - woke) < Engine.IDLE_PARK_MS);
        } finally {
            engine.parkHookForTest = null;
            // Let stop's bounded cleanup passes see time pass instead of waiting out its deadline.
            Thread ticker = new Thread(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    clock.now += LightsBackend.CLEANUP_RETRY_MS;
                    try { Thread.sleep(5); } catch (InterruptedException e) { return; }
                }
            });
            ticker.setDaemon(true);
            ticker.start();
            engine.stop();
            ticker.interrupt();
        }
    }

    private static String window(long id, long until) {
        return "\"ambientWindow\":{\"id\":" + id + ",\"until\":" + until + "}";
    }

    private static long remaining(Engine engine) throws Exception {
        return new JSONObject(engine.status()).getLong("ambientRemainingMs");
    }

    @Test
    public void aWindowOpensOnceForTheTimeLeftOnItsOriginalDeadline() throws Exception {
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine engine = new Engine(lights(io, clock), clock);
        long until = clock.now + 30_000;

        engine.setState("{\"enabled\":true," + window(7, until) + "," + SOLID + "}");
        assertEquals(30_000, remaining(engine));
        assertEquals(7, new JSONObject(engine.status()).getLong("ambientWindowId"));

        // The same id again later (a re-sent document) changes nothing.
        clock.now += 10_000;
        engine.setState("{\"enabled\":true," + window(7, until) + "," + SOLID + "}");
        assertEquals(20_000, remaining(engine));
    }

    @Test
    public void aLateFirstDeliveryGetsOnlyTheTimeLeft() throws Exception {
        // Review 3 #3: a delayed start used to open a full 30 s from delivery.
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine replacement = new Engine(lights(io, clock), clock);
        long until = clock.now + 1_000;
        replacement.setState("{\"enabled\":true," + window(3, until) + "," + SOLID + "}");
        assertEquals(1_000, remaining(replacement));
    }

    @Test
    public void anExpiredWindowIsAcknowledgedWithoutLightingAndNeverReopens() throws Exception {
        // Review 3 #3: a document arriving 100 ms after the deadline reopened it; repeating it
        // reopened it again.
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine engine = new Engine(lights(io, clock), clock);
        long until = clock.now - 100;
        engine.setState("{\"enabled\":true," + window(5, until) + "," + SOLID + "}");
        assertEquals(0, remaining(engine));
        assertEquals(5, new JSONObject(engine.status()).getLong("ambientWindowId"));
        engine.setState("{\"enabled\":true," + window(5, until) + "," + SOLID + "}");
        assertEquals(0, remaining(engine));
    }

    @Test
    public void aWindowNeverRunsPastThisRenderersCap() throws Exception {
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine engine = new Engine(lights(io, clock), clock);
        engine.setState("{\"enabled\":true," + window(4, clock.now + 999_999) + "," + SOLID + "}");
        assertEquals(60_000, remaining(engine));
    }

    @Test
    public void nothingOpensAWindowFromADisabledDocument() throws Exception {
        // Review 3 #6: the legacy arm flag opened a window on a disabled document.
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine engine = new Engine(lights(io, clock), clock);
        engine.setState("{\"enabled\":false,\"arm\":true," + window(9, clock.now + 30_000) + "," + SOLID + "}");
        assertEquals(0, remaining(engine));
        engine.setState("{\"enabled\":false,\"arm\":true," + SOLID + "}");
        assertEquals(0, remaining(engine));
        // Turning on later without a start finds nothing open.
        engine.setState("{\"enabled\":true," + SOLID + "}");
        assertEquals(0, remaining(engine));
    }

    @Test
    public void legacyArmFlagStillWorksOnAVisibleDocument() throws Exception {
        FakeIo io = new FakeIo();
        Clock clock = new Clock();
        Engine engine = new Engine(lights(io, clock), clock);
        engine.setState("{\"enabled\":true,\"arm\":true," + SOLID + "}");
        assertEquals(60_000, remaining(engine));
    }
}
