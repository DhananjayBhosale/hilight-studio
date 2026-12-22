package com.hilight.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Review 2 #10: a stop request made while a renderer starts must survive its start-up cleanup. */
public final class StopRequestTest {

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final String STAT = "4321 (app (process)) S 1 4321 0 0 -1 4194560 100 0 0 0 5 3 0 0 "
            + "20 0 12 0 123456 1000 200";

    @Test
    public void aRequestOlderThanThisProcessIsStale() {
        // Left for an earlier process that had the same pid.
        assertTrue(StopRequest.isStale(1_000_000L, 1_000_500L));
    }

    @Test
    public void aRequestMadeWhileStartingIsKept() {
        assertFalse(StopRequest.isStale(1_000_600L, 1_000_500L));
        // Within the start time's own granularity it is still treated as this process's.
        assertFalse(StopRequest.isStale(1_000_490L, 1_000_500L));
    }

    @Test
    public void unknownTimesFallBackToClearing() {
        assertTrue(StopRequest.isStale(1_000_000L, -1L));
        assertTrue(StopRequest.isStale(0L, 1_000_500L));
    }

    @Test
    public void startTimeIsReadFromField22EvenWithSpacesInTheName() {
        String stat = "4321 (app process) S 1 4321 0 0 -1 4194560 100 0 0 0 5 3 0 0 20 0 12 0 "
                + "123456 1000 200 18446744073709551615";
        // 123456 ticks at 100 Hz = 1234.56 s after boot.
        assertEquals(10_000L + 1_234_560L, StopRequest.startWallMs(stat, 100, 10_000L));
        assertEquals(-1L, StopRequest.startWallMs("garbage", 100, 10_000L));
        assertEquals(-1L, StopRequest.startWallMs(stat, 0, 10_000L));
    }

    @Test
    public void aLegacyRequestRecordingAStartTimeNamesExactlyThatProcess() {
        // Review 3 #10: a pid alone let a wall-clock change discard a real request or keep a
        // predecessor's; the recorded start time decides regardless of the clock.
        assertTrue(StopRequest.legacyNamesThisProcess("123456\n", "123456", 1L, 999_999_999L));
        assertFalse(StopRequest.legacyNamesThisProcess("123455", "123456", 999_999_999L, 1L));
    }

    @Test
    public void aLegacyRequestWithoutAStartTimeFallsBackToTiming() {
        assertTrue(StopRequest.legacyNamesThisProcess("", "123456", 1_000_600L, 1_000_500L));
        assertFalse(StopRequest.legacyNamesThisProcess("", "123456", 1_000_000L, 1_000_500L));
        assertFalse(StopRequest.legacyNamesThisProcess(null, null, 1_000_000L, -1L));
    }

    @Test
    public void startTicksComeFromField22() {
        assertEquals("123456", StopRequest.startTicks(STAT));
        assertEquals(null, StopRequest.startTicks("4321 (x) S 1"));
        assertEquals(null, StopRequest.startTicks(null));
        assertEquals(null, StopRequest.startTicks(STAT.replace(" 123456 ", " 12x456 ")));
    }

    @Test
    public void aRequestIsPublishedUnderTheExactNameAndForOlderRenderers() throws Exception {
        // Review 4 #5: named by pid and start time, renamed into place, no temporary file left.
        File dir = temporary.newFolder();
        assertTrue(StopRequest.request(dir, 4321, STAT));
        assertEquals(Arrays.asList("hilight-stop.4321", "hilight-stop.4321.123456"), sorted(dir));
        assertEquals("123456\n", read(new File(dir, "hilight-stop.4321")));
        assertTrue(StopRequest.pendingForThisProcess(new StopRequest.Target(dir, 4321, "123456")));
        // A later process that reused the pid has another start time: not for it.
        new File(dir, "hilight-stop.4321").delete();
        assertFalse(StopRequest.pendingForThisProcess(new StopRequest.Target(dir, 4321, "999999")));
    }

    @Test
    public void withoutAStartTimeNothingIsPublishedAndTheCallerSignals() throws Exception {
        // Review 4 #5: an unreadable or short stat used to leave an empty request and succeed.
        File dir = temporary.newFolder();
        assertFalse(StopRequest.request(dir, 4321, null));
        assertFalse(StopRequest.request(dir, 4321, "4321 (x) S 1"));
        assertFalse(StopRequest.request(dir, 4321, ""));
        assertEquals(0, dir.list().length);
    }

    @Test
    public void aRequestPublishedDuringStartUpCleanupSurvivesIt() throws Exception {
        // Review 5 #2 (StartupRace): cleanup read a predecessor's legacy file, a stopper then
        // published both files for this process, and cleanup deleted the legacy path and every
        // numbered request, its own included. The real cleanup now runs with the publication
        // between its choice of files and its deletes.
        File dir = temporary.newFolder();
        StopRequest.Target self = new StopRequest.Target(dir, 4321, "123456");
        write(dir, "hilight-stop.4321", "777\n");          // legacy, for an earlier pid holder
        write(dir, "hilight-stop.4321.777", "777\n");      // exact, for that earlier holder
        StopRequest.clearIfStale(self, () -> assertTrue(StopRequest.request(dir, 4321, STAT)));
        assertTrue(StopRequest.pendingForThisProcess(self));
        assertEquals(Arrays.asList("hilight-stop.4321", "hilight-stop.4321.123456"), sorted(dir));
        assertEquals("123456\n", read(new File(dir, "hilight-stop.4321")));
    }

    @Test
    public void withoutItsOwnStartTimeStartUpCleanupDeletesNothing() throws Exception {
        // It can't tell its own exact request from a predecessor's, so it keeps them all.
        File dir = temporary.newFolder();
        write(dir, "hilight-stop.4321", "777\n");
        write(dir, "hilight-stop.4321.777", "777\n");
        write(dir, "hilight-stop.4321.123456", "123456\n");
        StopRequest.clearIfStale(new StopRequest.Target(dir, 4321, null));
        assertEquals(Arrays.asList(
                "hilight-stop.4321", "hilight-stop.4321.123456", "hilight-stop.4321.777"), sorted(dir));
    }

    @Test
    public void startUpCleanupRemovesOnlyRequestsForEarlierProcesses() throws Exception {
        File dir = temporary.newFolder();
        StopRequest.Target self = new StopRequest.Target(dir, 4321, "123456");
        write(dir, "hilight-stop.4321", "777\n");          // legacy, for an earlier pid holder
        write(dir, "hilight-stop.4321.777", "777\n");      // exact, for that earlier holder
        write(dir, "hilight-stop.4321.777.t99", "777\n");  // a stopper's file still being written
        write(dir, "hilight-stop.4322.123456", "123456\n"); // another pid: not ours to touch
        StopRequest.clearIfStale(self);
        // The stale legacy file stays for the non-deleting reader, which ignores it.
        assertEquals(Arrays.asList("hilight-stop.4321", "hilight-stop.4321.777.t99",
                "hilight-stop.4322.123456"), sorted(dir));
        assertFalse(StopRequest.pendingForThisProcess(self));

        // A request for this very process made while it started is kept and acted on.
        assertTrue(StopRequest.request(dir, 4321, STAT));
        StopRequest.clearIfStale(self);
        assertTrue(StopRequest.pendingForThisProcess(self));
        StopRequest.clear(self);
        assertFalse(StopRequest.pendingForThisProcess(self));
        assertEquals(Arrays.asList("hilight-stop.4321.777.t99", "hilight-stop.4322.123456"),
                sorted(dir));
    }

    @Test
    public void checkingAForeignLegacyRequestDeletesNothing() throws Exception {
        // While watching, nothing is removed, so no request can vanish between read and delete.
        File dir = temporary.newFolder();
        write(dir, "hilight-stop.4321", "777\n");
        assertFalse(StopRequest.pendingForThisProcess(new StopRequest.Target(dir, 4321, "123456")));
        assertTrue(new File(dir, "hilight-stop.4321").exists());
    }

    private static void write(File dir, String name, String content) throws Exception {
        Files.write(new File(dir, name).toPath(), content.getBytes(StandardCharsets.US_ASCII));
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII);
    }

    private static java.util.List<String> sorted(File dir) {
        String[] names = dir.list();
        Arrays.sort(names);
        return Arrays.asList(names);
    }
}
