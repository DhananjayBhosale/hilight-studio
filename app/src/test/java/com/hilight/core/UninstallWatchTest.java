package com.hilight.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class UninstallWatchTest {

    private static final int LONG = 20 * AdbHelper.UninstallWatch.RECHECK;

    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private File apk;
    private File bridge;
    /** What Android answers; null is "no clear answer". */
    private Boolean installed = true;
    private int queries;

    @Before
    public void install() throws Exception {
        apk = temp.newFile("base.apk");
        bridge = new File(temp.getRoot(), "emulated/10/Android/data/com.hilight.studio/files/hilight");
        assertTrue(bridge.mkdirs());
    }

    @Test
    public void stopsWhenTheAppIsGoneForThisUserEvenIfAnotherUserKeepsTheApk() {
        AdbHelper.UninstallWatch watch = watch();
        assertFalse(watch.uninstalled());
        assertTrue(bridge.delete());
        installed = false;
        assertEquals(AdbHelper.UninstallWatch.GRACE_CHECKS
                + AdbHelper.UninstallWatch.CONFIRMATIONS - 1, checksUntilStop(watch));
    }

    @Test
    public void stopsWhenTheFolderWasLeftBehind() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(apk.delete());
        installed = false;
        assertTrue(checksUntilStop(watch) > 0);
    }

    @Test
    public void anInstalledAppKeepsItsRendererWhateverPathsAreMissing() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(apk.delete());
        assertTrue(bridge.delete());
        assertNeverStops(watch);
        assertTrue("asked " + queries, queries <= LONG / AdbHelper.UninstallWatch.RECHECK + 1);
    }

    @Test
    public void noClearAnswerNeverStopsTheRenderer() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(apk.delete());
        assertTrue(bridge.delete());
        installed = null;
        assertNeverStops(watch);
    }

    @Test
    public void anAppThatIsBackStartsTheCountAgain() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(bridge.delete());
        installed = false;
        for (int i = 0; i < AdbHelper.UninstallWatch.GRACE_CHECKS; i++) assertFalse(watch.uninstalled());
        assertTrue(bridge.mkdirs());
        assertFalse(watch.uninstalled());
        assertTrue(bridge.delete());
        assertEquals(AdbHelper.UninstallWatch.GRACE_CHECKS
                + AdbHelper.UninstallWatch.CONFIRMATIONS - 1, checksUntilStop(watch));
    }

    @Test
    public void nothingIsAskedWhileBothPathsExistOrTheOwnerIsUnknown() {
        installed = false;
        assertNeverStops(watch());
        assertNeverStops(new AdbHelper.UninstallWatch(
                "/gone/base.apk", new File(temp.getRoot(), "elsewhere"), this::answer));
        assertEquals(0, queries);
    }

    @Test
    public void readsThePackageServicesAnswer() {
        String pkg = "com.hilight.studio";
        assertEquals(true, listed(0, "package:com.hilight.studio.beta\npackage:com.hilight.studio\n", pkg));
        assertEquals(false, listed(0, "", pkg));
        assertEquals(false, listed(0, "package:com.hilight.studio.beta\n", pkg));
        assertNull(listed(1, "", pkg));
        assertNull(listed(0, "cmd: Can't find service: package\n", pkg));
        assertNull(listed(255, "java.lang.SecurityException: no access to user 10\n", pkg));
    }

    private static Boolean listed(int exitCode, String output, String pkg) {
        return AdbHelper.UninstallWatch.listed(exitCode, output, pkg);
    }

    private Boolean answer(int userId, String pkg) {
        queries++;
        assertEquals(10, userId);
        assertEquals("com.hilight.studio", pkg);
        return installed;
    }

    private AdbHelper.UninstallWatch watch() {
        return new AdbHelper.UninstallWatch(apk.getPath(), bridge, this::answer);
    }

    /** Checks made up to and including the one that says stop, or -1. */
    private static int checksUntilStop(AdbHelper.UninstallWatch watch) {
        for (int i = 0; i < LONG; i++) if (watch.uninstalled()) return i + 1;
        return -1;
    }

    private static void assertNeverStops(AdbHelper.UninstallWatch watch) {
        assertEquals(-1, checksUntilStop(watch));
    }
}
