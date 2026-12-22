package com.hilight.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class UninstallWatchTest {

    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private File apk;
    private File bridge;

    @Before
    public void install() throws Exception {
        apk = temp.newFile("base.apk");
        bridge = temp.newFolder("hilight");
    }

    @Test
    public void stopsOnceTheApkAndTheBridgeFolderAreBothGone() {
        AdbHelper.UninstallWatch watch = watch();
        assertFalse(watch.uninstalled());
        assertTrue(apk.delete());
        assertTrue(bridge.delete());
        for (int i = 1; i < AdbHelper.UninstallWatch.GONE_CHECKS; i++) {
            assertFalse("check " + i, watch.uninstalled());
        }
        assertTrue(watch.uninstalled());
    }

    @Test
    public void anUpdateMovesOnlyTheApk() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(apk.delete());
        assertNeverUninstalled(watch);
    }

    @Test
    public void aMissingBridgeFolderAloneIsNotAnUninstall() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(bridge.delete());
        assertNeverUninstalled(watch);
    }

    @Test
    public void storageThatComesBackStartsTheCountAgain() {
        AdbHelper.UninstallWatch watch = watch();
        assertTrue(apk.delete());
        assertTrue(bridge.delete());
        for (int i = 1; i < AdbHelper.UninstallWatch.GONE_CHECKS; i++) watch.uninstalled();
        assertTrue(bridge.mkdir());
        assertFalse(watch.uninstalled());
        assertTrue(bridge.delete());
        assertFalse(watch.uninstalled());
    }

    @Test
    public void anUnknownClassPathNeverStopsTheRenderer() {
        assertTrue(bridge.delete());
        assertNeverUninstalled(new AdbHelper.UninstallWatch(null, bridge));
        assertNeverUninstalled(new AdbHelper.UninstallWatch("", bridge));
    }

    private AdbHelper.UninstallWatch watch() {
        return new AdbHelper.UninstallWatch(apk.getPath(), bridge);
    }

    private static void assertNeverUninstalled(AdbHelper.UninstallWatch watch) {
        for (int i = 0; i < 3 * AdbHelper.UninstallWatch.GONE_CHECKS; i++) {
            assertFalse(watch.uninstalled());
        }
    }
}
