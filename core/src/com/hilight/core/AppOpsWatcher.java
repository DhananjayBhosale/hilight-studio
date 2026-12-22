package com.hilight.core;

import android.app.AppOpsManager;
import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Watches active camera/microphone AppOps from the privileged renderer process.
 *
 * <p>Every {@link #start()} begins a new generation, and every connection inside it has its own
 * epoch. Work from an older generation or epoch (a connect, a query, a death or a retry that was
 * already queued) only ever cleans up after itself: it can neither stop nor replace the current
 * watcher, nor leave a registration behind (review 2 #5). A binder death suspends output at once
 * on the binder thread, even while a query still blocks the worker, and the blocked query's late
 * answer is discarded (review 2 #6).</p>
 */
final class AppOpsWatcher {

    /**
     * Every call carries the watcher generation and connection epoch it came from. The listener
     * must check {@link #isCurrent} under its own lock before acting (review 3 #2): a publication
     * can be delayed at that lock while the observer is stopped and started again, and only that
     * check, made after the lock is taken, tells a stale snapshot from a current one.
     */
    interface Listener {
        void onSnapshot(Set<PrivacyScheduler.Use> active, long generation, long epoch);

        /**
         * The source of snapshots was lost. The last snapshot no longer describes the phone, so
         * output based on it must stop until the next {@link #onSnapshot}.
         */
        void onUnavailable(long generation, long epoch);
    }

    /** One live registration with the AppOps service. */
    interface Connection {
        Set<PrivacyScheduler.Use> query() throws Exception;

        /** Unregisters everything {@link Source#open} registered. Must not throw. */
        void close();
    }

    /** Opens a registration; host tests replace the reflected system service with a fake. */
    interface Source {
        /**
         * Registers {@code onChanged} for active-op changes and {@code onDied} for service death.
         * Must undo any partial registration itself before throwing.
         */
        Connection open(Runnable onChanged, Runnable onDied) throws Exception;
    }

    enum State { STOPPED, STARTING, ACTIVE, RETRYING }

    private static final String[] OPS = {
            AppOpsManager.OPSTR_RECORD_AUDIO,
            AppOpsManager.OPSTR_CAMERA,
    };
    static final long RETRY_MIN_MS = 1_000;
    static final long RETRY_MAX_MS = 30_000;

    private final Listener listener;
    private final Source source;
    private final Object lock = new Object();
    /**
     * Orders what the listener hears. Never held together with {@link #lock} while calling out,
     * and never taken by start/stop, which the engine calls under its own lock: the listener takes
     * that lock, so calling it under {@link #lock} could deadlock.
     */
    private final Object publishLock = new Object();

    private ScheduledExecutorService worker;
    private boolean desired;
    /** Bumped by every start and stop. */
    private long generation;
    /** Bumped whenever the current connection is dropped, so its late work is ignored. */
    private long epoch;
    private long retryMs = RETRY_MIN_MS;
    private Connection connection;
    private volatile State state = State.STOPPED;

    AppOpsWatcher(Listener listener) {
        this(listener, AppOpsWatcher::openSystemService);
    }

    AppOpsWatcher(Listener listener, Source source) {
        this.listener = listener;
        this.source = source;
    }

    State state() {
        return state;
    }

    /** True while ({@code gen}, {@code ep}) is still the running watcher's current connection. */
    boolean isCurrent(long gen, long ep) {
        synchronized (lock) {
            return current(gen) && epoch == ep;
        }
    }

    /** Live registrations; for tests. */
    boolean hasConnection() {
        synchronized (lock) {
            return connection != null;
        }
    }

    void start() {
        synchronized (lock) {
            if (desired) return;
            desired = true;
            generation++;
            epoch++;
            retryMs = RETRY_MIN_MS;
            worker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "hilight-appops");
                t.setDaemon(true);
                return t;
            });
            state = State.STARTING;
            final long gen = generation;
            worker.execute(() -> connect(gen));
        }
    }

    void stop() {
        ScheduledExecutorService toStop;
        Connection toClose;
        synchronized (lock) {
            if (!desired && state == State.STOPPED) return;
            desired = false;
            generation++;
            epoch++;
            toClose = connection;
            connection = null;
            state = State.STOPPED;
            toStop = worker;
            worker = null;
        }
        if (toClose != null) toClose.close();
        // No snapshot on stop: the engine clears its own episodes when it switches observation
        // off, and a call from here would run under the engine's lock with nothing to check.
        if (toStop != null) toStop.shutdownNow();
    }

    private boolean current(long gen) {
        return desired && generation == gen;
    }

    private void connect(long gen) {
        long myEpoch;
        Connection old;
        synchronized (lock) {
            if (!current(gen)) return;
            old = connection;
            connection = null;
            myEpoch = ++epoch;
            state = State.STARTING;
        }
        if (old != null) old.close();
        Connection opened;
        try {
            opened = source.open(
                    () -> request(gen, () -> refresh(gen)),
                    () -> onDied(gen, myEpoch));
        } catch (Throwable t) {
            retry(gen, myEpoch, t);
            return;
        }
        boolean keep;
        synchronized (lock) {
            keep = current(gen) && epoch == myEpoch;
            if (keep) {
                connection = opened;
                state = State.ACTIVE;
            }
        }
        if (!keep) {
            // A stop or a newer start won while this one was connecting.
            opened.close();
            return;
        }
        refresh(gen);
        Log.i("privacy activity watcher active");
    }

    /** Callbacks only invalidate the snapshot; they are not reference counts. */
    private void refresh(long gen) {
        Connection conn;
        long myEpoch;
        synchronized (lock) {
            if (!current(gen) || connection == null) return;
            conn = connection;
            myEpoch = epoch;
        }
        Set<PrivacyScheduler.Use> active;
        try {
            active = conn.query();
        } catch (Throwable t) {
            retry(gen, myEpoch, t);
            return;
        }
        synchronized (publishLock) {
            synchronized (lock) {
                // A death, stop or reconnect while the query ran makes its answer stale.
                if (!current(gen) || epoch != myEpoch || connection != conn) return;
                // Only a snapshot that was actually read proves the connection works. Resetting
                // the delay on connect alone let a service that connects but cannot be queried be
                // retried every second forever.
                retryMs = RETRY_MIN_MS;
            }
            listener.onSnapshot(Collections.unmodifiableSet(active), gen, myEpoch);
        }
    }

    /**
     * Runs on the binder thread. Suspends output now, without waiting for the worker, which may be
     * blocked in a query on the dead service.
     */
    private void onDied(long gen, long deadEpoch) {
        synchronized (lock) {
            if (!current(gen) || epoch != deadEpoch) return;
        }
        retry(gen, deadEpoch, new IllegalStateException("appops binder died"));
    }

    private void retry(long gen, long failedEpoch, Throwable failure) {
        long delay;
        long retryEpoch;
        ScheduledExecutorService current;
        Connection toClose;
        synchronized (lock) {
            // Only the connection that failed may schedule a retry; older work just ends.
            if (!current(gen) || epoch != failedEpoch) return;
            toClose = connection;
            connection = null;
            retryEpoch = ++epoch;
            state = State.RETRYING;
            delay = retryMs;
            retryMs = Math.min(RETRY_MAX_MS, retryMs * 2);
            current = worker;
        }
        // No empty snapshot: it ended every episode, so the reconnect started them again and an
        // exhausted 60-second cap began anew (N-8). Nor may the last snapshot keep lighting while
        // nothing is observed (finding 5): output pauses, episodes stay.
        synchronized (publishLock) {
            boolean stillDown;
            synchronized (lock) {
                stillDown = current(gen) && epoch == retryEpoch;
            }
            if (stillDown) listener.onUnavailable(gen, retryEpoch);
        }
        if (toClose != null) toClose.close();
        Log.w("privacy watcher unavailable (" + rootType(failure) + "), retrying");
        if (current != null && !current.isShutdown()) {
            try {
                current.schedule(() -> connect(gen), delay, TimeUnit.MILLISECONDS);
            } catch (RuntimeException ignored) {
                // stop() won the race; there is no watcher left to reconnect
            }
        }
    }

    private void request(long gen, Runnable command) {
        ScheduledExecutorService current;
        synchronized (lock) {
            if (!current(gen)) return;
            current = worker;
        }
        if (current == null || current.isShutdown()) return;
        try {
            current.execute(command);
        } catch (RuntimeException ignored) {
            // stop() won the race; there is no watcher left to notify
        }
    }

    // ------------------------------------------------------------------ the real system service

    private static Connection openSystemService(Runnable onChanged, Runnable onDied)
            throws Exception {
        IBinder serviceBinder = serviceBinder();
        AppOpsManager appOps = createManager(serviceBinder);
        AppOpsManager.OnOpActiveChangedListener activeListener =
                (op, uid, packageName, active) -> onChanged.run();
        IBinder.DeathRecipient died = onDied::run;
        serviceBinder.linkToDeath(died, 0);
        try {
            appOps.startWatchingActive(OPS, Runnable::run, activeListener);
        } catch (Throwable t) {
            // Never leave a half registration behind (review 2 #5, review 3 #8): the service may
            // have registered the listener before it threw, so stop watching before unlinking.
            try { appOps.stopWatchingActive(activeListener); } catch (Throwable ignored) { }
            try { serviceBinder.unlinkToDeath(died, 0); } catch (Throwable ignored) { }
            throw t;
        }
        return new Connection() {
            @Override
            public Set<PrivacyScheduler.Use> query() throws Exception {
                Method getPackages = AppOpsManager.class.getDeclaredMethod(
                        "getPackagesForOps", String[].class);
                getPackages.setAccessible(true);
                Object raw = getPackages.invoke(appOps, (Object) OPS);
                Set<PrivacyScheduler.Use> active = new HashSet<>();
                if (raw instanceof List<?>) {
                    for (Object packageOps : (List<?>) raw) readPackage(packageOps, active);
                }
                return active;
            }

            @Override
            public void close() {
                try { appOps.stopWatchingActive(activeListener); } catch (Throwable ignored) { }
                try { serviceBinder.unlinkToDeath(died, 0); } catch (Throwable ignored) { }
            }
        };
    }

    private static void readPackage(Object packageOps, Set<PrivacyScheduler.Use> out) throws Exception {
        Class<?> type = packageOps.getClass();
        String pkg = (String) invoke(type, packageOps, "getPackageName");
        int uid = (Integer) invoke(type, packageOps, "getUid");
        Object entries = invoke(type, packageOps, "getOps");
        if (!(entries instanceof List<?>)) return;
        for (Object entry : (List<?>) entries) {
            Class<?> entryType = entry.getClass();
            boolean running = (Boolean) invoke(entryType, entry, "isRunning");
            if (!running) continue;
            String op = (String) invoke(entryType, entry, "getOpStr");
            PrivacyScheduler.Activity activity = activity(op);
            if (activity != null) out.add(new PrivacyScheduler.Use(activity, uid, pkg));
        }
    }

    private static Object invoke(Class<?> type, Object receiver, String name) throws Exception {
        Method method = type.getMethod(name);
        method.setAccessible(true);
        return method.invoke(receiver);
    }

    private static PrivacyScheduler.Activity activity(String op) {
        if (AppOpsManager.OPSTR_RECORD_AUDIO.equals(op)) return PrivacyScheduler.Activity.MICROPHONE;
        if (AppOpsManager.OPSTR_CAMERA.equals(op)) return PrivacyScheduler.Activity.CAMERA;
        return null;
    }

    private static IBinder serviceBinder() throws Exception {
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        Method getService = serviceManager.getDeclaredMethod("getService", String.class);
        getService.setAccessible(true);
        IBinder binder = (IBinder) getService.invoke(null, Context.APP_OPS_SERVICE);
        if (binder == null) throw new IllegalStateException("appops service missing");
        return binder;
    }

    private static AppOpsManager createManager(IBinder binder) throws Exception {
        Class<?> stub = Class.forName("com.android.internal.app.IAppOpsService$Stub");
        Method asInterface = stub.getDeclaredMethod("asInterface", IBinder.class);
        asInterface.setAccessible(true);
        Object service = asInterface.invoke(null, binder);

        for (Constructor<?> constructor : AppOpsManager.class.getDeclaredConstructors()) {
            Class<?>[] p = constructor.getParameterTypes();
            if (p.length != 2 || p[0] != Context.class || !p[1].isInstance(service)) continue;
            constructor.setAccessible(true);
            return (AppOpsManager) constructor.newInstance(null, service);
        }
        throw new NoSuchMethodException("AppOpsManager(Context,IAppOpsService)");
    }

    private static String rootType(Throwable t) {
        Throwable current = t;
        while (current.getCause() != null) current = current.getCause();
        return current.getClass().getSimpleName();
    }
}
