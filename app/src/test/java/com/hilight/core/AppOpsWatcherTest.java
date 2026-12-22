package com.hilight.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/** Review 2 #5 and #6: generations, registrations and death handling of the AppOps watcher. */
public final class AppOpsWatcherTest {

    private static final PrivacyScheduler.Use CAMERA =
            new PrivacyScheduler.Use(PrivacyScheduler.Activity.CAMERA, 10_000, "app.camera");

    /**
     * Records what the engine would hear, accepting only events the watcher still calls current,
     * checked under this listener's own lock exactly as Engine does.
     */
    private static final class Events implements AppOpsWatcher.Listener {
        final List<String> log = new CopyOnWriteArrayList<>();
        final CountDownLatch snapshot = new CountDownLatch(1);
        final CountDownLatch unavailable = new CountDownLatch(1);
        final Object engineLock = new Object();
        volatile AppOpsWatcher watcher;
        volatile CountDownLatch arrived;

        @Override public void onSnapshot(Set<PrivacyScheduler.Use> active, long gen, long ep) {
            CountDownLatch signal = arrived;
            if (signal != null) signal.countDown();
            synchronized (engineLock) {
                AppOpsWatcher w = watcher;
                if (w != null && !w.isCurrent(gen, ep)) {
                    log.add("stale");
                    return;
                }
                log.add(active.isEmpty() ? "empty" : "active");
                if (!active.isEmpty()) snapshot.countDown();
            }
        }

        @Override public void onUnavailable(long gen, long ep) {
            synchronized (engineLock) {
                AppOpsWatcher w = watcher;
                if (w != null && !w.isCurrent(gen, ep)) return;
                log.add("unavailable");
                unavailable.countDown();
            }
        }
    }

    /** A fake AppOps service whose open and query can be held and released by the test. */
    private static final class FakeSource implements AppOpsWatcher.Source {
        final AtomicInteger registrations = new AtomicInteger();
        volatile CountDownLatch holdOpen;
        volatile CountDownLatch openEntered;
        volatile CountDownLatch holdQuery;
        volatile CountDownLatch queryEntered;
        volatile boolean failQuery;
        volatile Runnable lastDied;

        @Override
        public AppOpsWatcher.Connection open(Runnable onChanged, Runnable onDied) throws Exception {
            CountDownLatch entered = openEntered;
            if (entered != null) entered.countDown();
            CountDownLatch hold = holdOpen;
            if (hold != null) awaitLikeBinder(hold);
            registrations.incrementAndGet();
            lastDied = onDied;
            return new AppOpsWatcher.Connection() {
                private boolean closed;

                @Override
                public Set<PrivacyScheduler.Use> query() throws Exception {
                    CountDownLatch qEntered = queryEntered;
                    if (qEntered != null) qEntered.countDown();
                    CountDownLatch qHold = holdQuery;
                    if (qHold != null) awaitLikeBinder(qHold);
                    if (failQuery) throw new IllegalStateException("query failed");
                    return Collections.singleton(CAMERA);
                }

                @Override
                public synchronized void close() {
                    if (closed) return;
                    closed = true;
                    registrations.decrementAndGet();
                }
            };
        }
    }

    /** A binder call is not interrupted by shutdownNow(); neither is this wait. */
    private static void awaitLikeBinder(CountDownLatch latch) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (latch.getCount() > 0 && System.nanoTime() < deadline) {
            try {
                latch.await(10, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                // keep waiting, as a blocked transaction would
            }
        }
    }

    private static void awaitTrue(String what, java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError(what);
            Thread.sleep(5);
        }
    }

    @Test
    public void anOldConnectFinishingAfterARestartLeavesNoRegistration() throws Exception {
        FakeSource source = new FakeSource();
        Events events = new Events();
        AppOpsWatcher watcher = new AppOpsWatcher(events, source);

        source.holdOpen = new CountDownLatch(1);
        source.openEntered = new CountDownLatch(1);
        watcher.start();
        assertTrue(source.openEntered.await(2, TimeUnit.SECONDS));
        CountDownLatch oldOpen = source.holdOpen;

        // Stop and start again while the first connect is still inside open().
        source.holdOpen = null;
        source.openEntered = null;
        watcher.stop();
        watcher.start();
        awaitTrue("new watcher active", () -> watcher.state() == AppOpsWatcher.State.ACTIVE);
        oldOpen.countDown();

        awaitTrue("old registration closed", () -> source.registrations.get() == 1);
        assertEquals(AppOpsWatcher.State.ACTIVE, watcher.state());

        watcher.stop();
        awaitTrue("final stop leaves nothing registered", () -> source.registrations.get() == 0);
        assertFalse(watcher.hasConnection());
    }

    @Test
    public void anOldFailedQueryCannotKnockOutTheNewWatcher() throws Exception {
        FakeSource source = new FakeSource();
        Events events = new Events();
        AppOpsWatcher watcher = new AppOpsWatcher(events, source);

        source.holdQuery = new CountDownLatch(1);
        source.queryEntered = new CountDownLatch(1);
        source.failQuery = true;
        watcher.start();
        assertTrue(source.queryEntered.await(2, TimeUnit.SECONDS));
        CountDownLatch oldQuery = source.holdQuery;

        source.holdQuery = null;
        source.queryEntered = null;
        source.failQuery = false;
        watcher.stop();
        watcher.start();
        assertTrue(events.snapshot.await(2, TimeUnit.SECONDS));
        // The old query now fails; it belongs to a stopped generation.
        source.failQuery = true;
        oldQuery.countDown();
        Thread.sleep(100);

        assertEquals(AppOpsWatcher.State.ACTIVE, watcher.state());
        assertEquals(1, source.registrations.get());
        assertFalse(events.log.contains("unavailable"));
        watcher.stop();
    }

    @Test
    public void deathSuspendsOutputAndUnregistersOnce() throws Exception {
        FakeSource source = new FakeSource();
        Events events = new Events();
        AppOpsWatcher watcher = new AppOpsWatcher(events, source);
        watcher.start();
        assertTrue(events.snapshot.await(2, TimeUnit.SECONDS));

        Runnable died = source.lastDied;
        died.run();

        assertTrue("unavailable delivered without waiting for the worker",
                events.unavailable.await(1, TimeUnit.SECONDS));
        assertEquals(AppOpsWatcher.State.RETRYING, watcher.state());
        assertEquals("the dead connection was unregistered", 0, source.registrations.get());

        // A second death report for the same connection changes nothing.
        int heard = events.log.size();
        died.run();
        assertEquals(heard, events.log.size());
        watcher.stop();
    }

    @Test
    public void aLateAnswerFromBeforeTheDeathIsDiscarded() throws Exception {
        FakeSource source = new FakeSource();
        Events events = new Events();
        AppOpsWatcher watcher = new AppOpsWatcher(events, source);
        source.holdQuery = new CountDownLatch(1);
        source.queryEntered = new CountDownLatch(1);
        watcher.start();
        assertTrue(source.queryEntered.await(2, TimeUnit.SECONDS));
        CountDownLatch blocked = source.holdQuery;
        source.holdQuery = null;
        source.queryEntered = null;

        source.lastDied.run();
        assertTrue(events.unavailable.await(1, TimeUnit.SECONDS));
        blocked.countDown();
        Thread.sleep(100);

        // The blocked query's answer came from the dead connection and must not relight anything.
        int unavailableAt = events.log.indexOf("unavailable");
        assertTrue(events.log.subList(unavailableAt, events.log.size()).stream()
                .noneMatch("active"::equals));
        watcher.stop();
    }

    @Test
    public void aSnapshotDelayedAtTheEngineLockAcrossARestartIsDropped() throws Exception {
        // Review 3 #2: the old snapshot passed the watcher's check, waited for the engine lock while
        // observation was switched off and on, then entered the new session.
        FakeSource source = new FakeSource();
        Events events = new Events();
        AppOpsWatcher watcher = new AppOpsWatcher(events, source);
        events.watcher = watcher;
        events.arrived = new CountDownLatch(1);

        Thread publisher;
        synchronized (events.engineLock) {
            watcher.start();
            // The first snapshot is now blocked at the engine lock, which this thread holds.
            assertTrue(events.arrived.await(2, TimeUnit.SECONDS));
            publisher = null;
            // Stop and start under the same lock, as Engine.setState does; neither may block.
            source.holdQuery = new CountDownLatch(1);
            watcher.stop();
            watcher.start();
        }
        // The old snapshot got the lock only after the restart: it must be dropped.
        awaitTrue("old snapshot handled", () -> events.log.contains("stale"));
        assertFalse(events.log.contains("active"));
        source.holdQuery.countDown();
        assertTrue("the new session's own snapshot is accepted",
                events.snapshot.await(2, TimeUnit.SECONDS));
        watcher.stop();
    }
}
