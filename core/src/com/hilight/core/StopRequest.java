package com.hilight.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Signal-free stop for a renderer process.
 *
 * <p>ART runs no shutdown hooks on SIGTERM or SIGINT, so a TERM kills a renderer as abruptly as
 * KILL and its {@link Engine#stop()} LED cleanup never runs. A stopper (the phone reset, the root
 * cleanup, the Shizuku service stopping an ADB helper) instead publishes a request in
 * /data/local/tmp, waits for the process to clean up and exit, and only then falls back to a
 * signal. The ADB, root and Shizuku hosts all run as shell or root, so all of them can read it.</p>
 *
 * <p>A request is named for the exact process: {@code hilight-stop.<pid>.<start ticks>}, the start
 * time being field 22 of {@code /proc/<pid>/stat} (review 4 #5). A later process that reuses the
 * pid has a different name, so its start-up cleanup can never delete a request meant for it, and
 * no clock is involved. Stoppers also write the older {@code hilight-stop.<pid>} file, holding the
 * start ticks, for renderers from earlier builds; this class reads it only as a fallback. Both are
 * written under a temporary name and renamed into place, so a reader never sees a partial file.
 * A stopper that can't read the start time publishes nothing and signals instead.</p>
 */
public final class StopRequest {

    public static final String DIR = "/data/local/tmp";
    public static final String PREFIX = "hilight-stop.";
    private StopRequest() { }

    /** The request files that can name one process. */
    public static final class Target {
        final File dir;
        final int pid;
        /** Start time in clock ticks, or null when it couldn't be read. */
        final String ticks;

        Target(File dir, int pid, String ticks) {
            this.dir = dir;
            this.pid = pid;
            this.ticks = ticks;
        }

        /** The exact request for this process, or null without a start time. */
        File exact() {
            return ticks == null ? null : exactFile(dir, pid, ticks);
        }

        /** The pid-only request older stoppers write. */
        File legacy() {
            return fileFor(dir, pid);
        }
    }

    /** The legacy pid-only request file. */
    public static File fileFor(File dir, int pid) {
        return new File(dir, PREFIX + pid);
    }

    public static File fileFor(int pid) {
        return fileFor(new File(DIR), pid);
    }

    /** The exact request file for the process with {@code pid} that started at {@code ticks}. */
    static File exactFile(File dir, int pid, String ticks) {
        return new File(dir, PREFIX + pid + "." + ticks);
    }

    /**
     * Publishes a stop request for {@code pid}. Returns false when nothing could be published,
     * including when its start time can't be read, so the caller falls back to a signal at once.
     */
    public static boolean request(int pid) {
        return request(new File(DIR), pid, readText(new File("/proc/" + pid + "/stat")));
    }

    static boolean request(File dir, int pid, String stat) {
        String ticks = startTicks(stat);
        if (ticks == null) return false;
        try {
            publish(exactFile(dir, pid, ticks), ticks + "\n");
        } catch (Exception failed) {
            return false;
        }
        try {
            publish(fileFor(dir, pid), ticks + "\n");
        } catch (Exception ignored) {
            // Only a renderer from an older build needs it; that one gets the signal fallback.
        }
        return true;
    }

    /** Writes {@code content} under a temporary name, then renames it over {@code target}. */
    private static void publish(File target, String content) throws IOException {
        // The temporary name ends in "t" plus digits, so it can never be an exact request name.
        File temporary = new File(target.getParentFile(),
                target.getName() + ".t" + System.nanoTime());
        try {
            try (FileOutputStream out = new FileOutputStream(temporary, false)) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            Files.move(temporary.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
        }
    }

    /**
     * True when a request asks this process to stop: its exact request, else a legacy one that
     * names it. Nothing is deleted here, so a request published while this runs can't be lost.
     */
    public static boolean pendingForThisProcess(Target target) {
        File exact = target.exact();
        if (exact != null && exact.exists()) return true;
        File legacy = target.legacy();
        if (!legacy.exists()) return false;
        return legacyNamesThisProcess(readText(legacy), target.ticks, legacy.lastModified(),
                processStartWallMs());
    }

    /**
     * The legacy reader. A request recording a start time names exactly that process. One without
     * a start time (stoppers older than review 3) counts when it was made after this process
     * started, which a wall-clock change can mislead. Anything else is not for this process.
     */
    static boolean legacyNamesThisProcess(
            String content,
            String ownStartTicks,
            long fileModifiedWallMs,
            long processStartWallMs
    ) {
        String recorded = content == null ? "" : content.trim();
        if (recorded.isEmpty() || ownStartTicks == null) {
            return !isStale(fileModifiedWallMs, processStartWallMs);
        }
        return recorded.equals(ownStartTicks);
    }

    /** Removes this process's requests once it acts on them. */
    public static void clear(Target target) {
        delete(target.exact());
        delete(target.legacy());
    }

    /**
     * Start-up cleanup that can never remove a request for this process (review 2 #10, review 5
     * #2). Only exact requests for another start time are deleted: they name earlier processes with
     * this pid, and no stopper can publish one for this process under those names. This process's
     * own exact request is never touched, and nothing is deleted when its start time is unknown.
     * The legacy file is left alone, because a stopper may be rewriting it for this process right
     * now; the non-deleting reader ({@link #pendingForThisProcess}) ignores a stale one.
     */
    public static void clearIfStale(Target target) {
        clearIfStale(target, () -> { });
    }

    /** {@link #clearIfStale(Target)} with a hook between choosing the files and deleting them. */
    static void clearIfStale(Target target, Runnable beforeDelete) {
        if (pendingForThisProcess(target)) {
            Log.i("stop request arrived during start-up; honouring it");
        }
        if (target.ticks == null) return;
        String own = PREFIX + target.pid + ".";
        File[] others = target.dir.listFiles((dir, name) -> name.startsWith(own)
                && name.substring(own.length()).matches("[0-9]+")
                && !name.substring(own.length()).equals(target.ticks));
        beforeDelete.run();
        if (others == null) return;
        for (File other : others) delete(other);
    }

    private static void delete(File file) {
        if (file == null) return;
        try {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        } catch (Exception ignored) {
            // A leftover request can only stop the exact process it names.
        }
    }

    /** This process's start time in clock ticks, as written into its requests; or null. */
    static String ownStartTicks() {
        return startTicks(readText(new File("/proc/self/stat")));
    }

    /**
     * Field 22 of a /proc stat line, or null. The name in field 2 may contain spaces and
     * parentheses, so the fields are counted after its last closing parenthesis.
     */
    static String startTicks(String stat) {
        if (stat == null) return null;
        int close = stat.lastIndexOf(')');
        if (close < 0 || close + 2 > stat.length()) return null;
        String[] rest = stat.substring(close + 2).trim().split("\\s+");
        if (rest.length < 20 || !rest[19].matches("[0-9]+")) return null;
        return rest[19];
    }

    private static String readText(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII);
        } catch (Exception e) {
            return null;
        }
    }

    /** Clock-tick granularity of /proc start times, with room to spare. */
    static final long START_TIME_SLACK_MS = 20;

    static boolean isStale(long fileModifiedWallMs, long processStartWallMs) {
        if (processStartWallMs <= 0 || fileModifiedWallMs <= 0) return true;
        return fileModifiedWallMs + START_TIME_SLACK_MS < processStartWallMs;
    }

    /** This process's start in wall-clock ms, or -1. */
    static long processStartWallMs() {
        try {
            String stat = new String(Files.readAllBytes(new File("/proc/self/stat").toPath()));
            long hz = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK);
            long bootWall = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime();
            return startWallMs(stat, hz, bootWall);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Field 22 of /proc/<pid>/stat (start time in clock ticks since boot) as wall-clock ms. */
    static long startWallMs(String stat, long ticksPerSecond, long bootWallMs) {
        if (stat == null || ticksPerSecond <= 0) return -1;
        String ticks = startTicks(stat);
        if (ticks == null) return -1;
        try {
            return bootWallMs + Long.parseLong(ticks) * 1000L / ticksPerSecond;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The requests that can name this process. */
    public static Target own() {
        return new Target(new File(DIR), android.os.Process.myPid(), ownStartTicks());
    }

    /**
     * Watches for a request on a daemon thread and runs {@code onStop} once when one names this
     * process. For hosts with no loop of their own.
     *
     * <p>A file observer wakes the thread when a request is created or renamed into place, so the
     * idle service no longer checks the disk ten times a second (finding 9). It also checks once
     * every {@link #WATCH_FALLBACK_MS} in case the observer cannot be set up or misses an event.</p>
     */
    public static Thread watch(Target target, Runnable onStop) {
        final Object signal = new Object();
        final boolean[] signalled = {false};
        File exact = target.exact();
        final String exactName = exact == null ? null : exact.getName();
        final String legacyName = target.legacy().getName();
        final Object observer = observe(target.dir, name -> {
            if (!name.equals(exactName) && !name.equals(legacyName)) return;
            synchronized (signal) {
                signalled[0] = true;
                signal.notifyAll();
            }
        });
        Thread thread = new Thread(() -> {
            try {
                while (true) {
                    if (pendingForThisProcess(target)) {
                        clear(target);
                        Log.i("stop requested — cleaning up the LEDs before exit");
                        stopObserving(observer);
                        onStop.run();
                        return;
                    }
                    synchronized (signal) {
                        if (!signalled[0]) signal.wait(WATCH_FALLBACK_MS);
                        signalled[0] = false;
                    }
                }
            } catch (InterruptedException e) {
                stopObserving(observer);
            }
        }, "hilight-stop-request");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /** Fallback check interval while a file observer is the main signal. */
    static final long WATCH_FALLBACK_MS = 1_000;

    private interface NameListener {
        void onEvent(String name);
    }

    /** Starts an observer for names created in {@code dir}, or returns null when it can't. */
    private static Object observe(File dir, NameListener listener) {
        if (dir == null) return null;
        try {
            android.os.FileObserver observer = new android.os.FileObserver(
                    dir,
                    android.os.FileObserver.CREATE | android.os.FileObserver.MOVED_TO
                            | android.os.FileObserver.CLOSE_WRITE | android.os.FileObserver.ATTRIB) {
                @Override
                public void onEvent(int event, String path) {
                    if (path != null) listener.onEvent(path);
                }
            };
            observer.startWatching();
            return observer;
        } catch (Throwable t) {
            Log.w("stop-request observer unavailable, checking every "
                    + WATCH_FALLBACK_MS + " ms: " + t);
            return null;
        }
    }

    private static void stopObserving(Object observer) {
        if (!(observer instanceof android.os.FileObserver)) return;
        try {
            ((android.os.FileObserver) observer).stopWatching();
        } catch (Throwable ignored) {
            // The process is about to exit anyway.
        }
    }
}
