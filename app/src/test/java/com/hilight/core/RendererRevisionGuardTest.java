package com.hilight.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * FAIL-1 of the device pass: core changed for a week while {@link RendererContract#IMPLEMENTATION_REVISION}
 * stayed at 9, so {@code adb install -r} kept the old Shizuku renderer running. This test hashes the
 * code that runs in the privileged renderer and fails until a changed hash is recorded under a new
 * revision in core/renderer-revision.txt.
 */
public final class RendererRevisionGuardTest {

    @Test
    public void rendererSourcesMatchTheRecordedRevision() throws Exception {
        File root = projectRoot();
        String hash = rendererSourceHash(root);
        List<int[]> order = new ArrayList<>();
        Map<Integer, String> recorded = readRecord(new File(root, "core/renderer-revision.txt"), order);
        // One line per revision, strictly increasing, the current one last (review 3 #11): a
        // second line for the same revision would otherwise let changed code pass unbumped.
        for (int i = 1; i < order.size(); i++) {
            if (order.get(i)[0] <= order.get(i - 1)[0]) {
                fail("core/renderer-revision.txt: revision " + order.get(i)[0]
                        + " repeats or goes backwards; never edit or reuse a line");
            }
        }
        if (!order.isEmpty() && order.get(order.size() - 1)[0] != RendererContract.IMPLEMENTATION_REVISION) {
            fail("core/renderer-revision.txt must end with the current revision "
                    + RendererContract.IMPLEMENTATION_REVISION);
        }
        int revision = RendererContract.IMPLEMENTATION_REVISION;
        String expected = recorded.get(revision);
        if (expected == null) {
            fail("No hash recorded for renderer revision " + revision
                    + ". Add this line to core/renderer-revision.txt: " + revision + " " + hash);
        }
        if (!expected.equals(hash)) {
            fail("Renderer code changed since revision " + revision + " was recorded. Bump "
                    + "RendererContract.IMPLEMENTATION_REVISION to " + (revision + 1)
                    + " and add this line to core/renderer-revision.txt: " + (revision + 1)
                    + " <hash this test then prints>. Current hash: " + hash);
        }
        for (Map.Entry<Integer, String> older : recorded.entrySet()) {
            if (older.getKey() < revision && older.getValue().equals(hash)) {
                fail("Revision " + revision + " records the same code as revision " + older.getKey());
            }
        }
        assertEquals(expected, hash);
    }

    /** Every file whose code runs in the renderer process, in a stable order. */
    static String rendererSourceHash(File root) throws Exception {
        List<File> files = new ArrayList<>();
        // Every file under the renderer's source root, nested folders included (review 3 #11).
        File core = new File(root, "core/src");
        assertTrue("core sources not found under " + core, core.isDirectory());
        collect(core, files);
        files.add(new File(root, "app/src/main/java/com/hilight/studio/HiLightUserService.java"));
        files.add(new File(root, "app/src/main/aidl/com/hilight/core/IHiLightService.aidl"));
        files.sort((a, b) -> relative(root, a).compareTo(relative(root, b)));
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (File f : files) {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
            digest.update((relative(root, f) + "\n" + text + "\n").getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    private static void collect(File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) collect(child, out);
            else if (child.isFile() && !child.getName().startsWith(".")) out.add(child);
        }
    }

    private static String relative(File root, File f) {
        return root.toPath().relativize(f.toPath()).toString().replace('\\', '/');
    }

    private static Map<Integer, String> readRecord(File record, List<int[]> order) throws Exception {
        Map<Integer, String> out = new HashMap<>();
        if (!record.isFile()) return out;
        for (String line : Files.readAllLines(record.toPath(), StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            String[] parts = trimmed.split("\\s+");
            int revision = Integer.parseInt(parts[0]);
            order.add(new int[]{revision});
            out.put(revision, parts[1]);
        }
        return out;
    }

    /** Unit tests run in app/; walk up to the folder that holds core/. */
    private static File projectRoot() {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while (dir != null && !new File(dir, "core/src/com/hilight/core").isDirectory()) {
            dir = dir.getParentFile();
        }
        assertNotNull("project root with core/src not found", dir);
        return dir;
    }
}
