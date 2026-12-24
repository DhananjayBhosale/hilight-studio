package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class AdbSetupCommandTest {

    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `setup reset waits past engine stop bound before launch in the same shell`() {
        val finalSurvivorGuard = "[ \$live = 0 ] || exit 1"
        listOf(ADB_COMMAND, ADB_COMMAND_CMD).forEach { command ->
            assertFalse(command.contains("pkill"))
            assertTrue(command.contains("\$i -lt 65"))
            assertTrue(command.contains("kill -TERM \$p"))
            assertTrue(command.contains("|| exit 1"))
            assertTrue(command.indexOf("\$i -lt 65") < command.indexOf("nohup app_process"))
            assertTrue(command.contains(finalSurvivorGuard))
            assertTrue(command.indexOf(finalSurvivorGuard) < command.indexOf("nohup app_process"))
            assertTrue(command.contains("--instance"))
            assertTrue(command.contains("--exclusive"))
            assertTrue(command.contains("pm path ${BuildConfig.APPLICATION_ID}"))
            assertTrue(command.contains("--dir ${Bridge.DEVICE_DIR}"))
        }
    }

    @Test
    fun `each reset version only uses the quote its outer shell allows`() {
        assertFalse(ADB_COMMAND.removePrefix("adb shell '").removeSuffix("'").contains("'"))
        assertFalse(ADB_COMMAND_CMD.removePrefix("adb shell \"").removeSuffix("\"").contains("\""))
    }

    @Test
    fun `standalone reset has no replacement launch`() {
        assertTrue(ADB_RESET.contains("\$i -lt 65"))
        assertFalse(ADB_RESET.contains("nohup app_process"))
    }

    @Test
    fun `start script uses the same reset as the setup command`() {
        val script = File("../scripts/start-helper.sh").readText()
        val line = script.lineSequence().single { it.startsWith("PHONE_RESET='") }
        // The script starts the GitHub edition only.
        assertEquals("PHONE_RESET='${adbPhoneReset("\"\"", "com.hilight.studio")}'", line)
    }

    @Test
    fun `reset stops only exact helpers and the shizuku service`() {
        for (delimiter in listOf("\"\"", "''")) {
            val (code, signals) = runReset(delimiter, mapOf(
                100 to listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb"),
                101 to listOf("/system/bin/app_process64", "/", "com.hilight.core.AdbHelper"),
                102 to listOf("${BuildConfig.APPLICATION_ID}:hilight"),
                200 to listOf("app_process", "/", "com.example.Other", "com.hilight.core.AdbHelper"),
                201 to listOf("com.example.app", "${BuildConfig.APPLICATION_ID}:hilight"),
                202 to listOf("app_process", "/x", "com.hilight.core.AdbHelper"),
                203 to listOf(BuildConfig.APPLICATION_ID),
            ))
            assertEquals(0, code)
            assertEquals(listOf("-TERM 100", "-TERM 101", "-TERM 102"), signals.lines().filter(String::isNotEmpty).sorted())
        }
    }

    @Test
    fun `reset asks each renderer to stop with a request file before any signal`() {
        // O-1: ART runs no cleanup on SIGTERM. A renderer that sees its request exits by itself.
        // Review 4 #5: the request it acts on is named by its own pid and start time.
        val ticks = RootCommandTest.TICKS
        for (delimiter in listOf("\"\"", "''")) {
            val stopDir = temporary.newFolder()
            val renderer = "( while [ ! -e \"\$stopDir/hilight-stop.100.$ticks\" ] || " +
                "[ ! -e \"\$stopDir/hilight-stop.100\" ]; do sleep 0.05; done; " +
                "[ \"\$(cat \"\$stopDir/hilight-stop.100\")\" = $ticks ] || exit; " +
                "rm -r \"\$procRoot/100\" ) & "
            val (code, signals) = runReset(
                delimiter,
                mapOf(100 to listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb")),
                prelude = renderer,
                stopDir = stopDir,
            )
            assertEquals(0, code)
            assertEquals("", signals)
            assertTrue(stopDir.listFiles().isNullOrEmpty())
        }
    }

    @Test
    fun `a process whose start time can't be read is signalled at once, never given another's`() {
        // Review 4 #5: the writer kept the previous process's start time after a failed read and
        // wrote an empty request after a short one, both reported as success.
        val helper = listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb")
        for (stat in listOf(null, "", "101 (app_process) S 1 0 0\n")) {
            val stopDir = temporary.newFolder()
            // 100 reads fine and honours its request; 101, scanned next, can't be read.
            val renderer = "( while [ ! -e \"\$stopDir/hilight-stop.100.${RootCommandTest.TICKS}\" ]; " +
                "do sleep 0.05; done; rm -r \"\$procRoot/100\" ) & "
            val passes = "kill() { printf '%s %s\\n' \"\$*\" \"\$i\" >> \"\$signals\"; " +
                "rm -r \"\$procRoot/\$2\"; }; "
            val (code, signals) = runReset(
                "\"\"",
                mapOf(100 to helper, 101 to helper),
                prelude = renderer,
                killFunction = passes,
                stopDir = stopDir,
                stats = mapOf(101 to stat),
            )
            assertEquals(0, code)
            assertEquals("signalled in the first pass for stat $stat", "-TERM 101 0\n", signals)
        }
    }

    @Test
    fun `a failed legacy copy keeps the grace period instead of signalling`() {
        // Review 5 #5 (shells5): the exact request was in place, but the legacy rename failed and
        // the reset sent TERM at once, skipping the renderer's LED cleanup.
        for (delimiter in listOf("\"\"", "''")) {
            val stopDir = temporary.newFolder()
            val failLegacy = "mv() { case \$3 in */hilight-stop.100) return 1;; esac; command mv \"\$@\"; }; "
            val renderer = "( while [ ! -e \"\$stopDir/hilight-stop.100.${RootCommandTest.TICKS}\" ]; " +
                "do sleep 0.05; done; rm -r \"\$procRoot/100\" ) & "
            val (code, signals) = runReset(
                delimiter,
                mapOf(100 to listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb")),
                prelude = failLegacy + renderer,
                stopDir = stopDir,
            )
            assertEquals(0, code)
            assertEquals("", signals)
        }
    }

    @Test
    fun `a failed exact request falls back to TERM only while the pid is the same helper`() {
        // Review 5 #5: the immediate signal now rechecks identity; here the pid is reused by an
        // unrelated process at the moment the request fails, so nothing is signalled.
        val helper = listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb")
        val failExact = "mv() { case \$3 in */hilight-stop.100.*) return 1;; esac; command mv \"\$@\"; }; "
        val (sameCode, sameSignals) = runReset(
            "\"\"", mapOf(100 to helper), prelude = failExact, stopDir = temporary.newFolder(),
        )
        assertEquals(0, sameCode)
        assertEquals("-TERM 100\n", sameSignals)

        val reused = "mv() { printf 'sleep\\0' > \"\$procRoot/100/cmdline\"; return 1; }; "
        val (reusedCode, reusedSignals) = runReset(
            "\"\"", mapOf(100 to helper), prelude = reused, stopDir = temporary.newFolder(),
        )
        assertEquals(0, reusedCode)
        assertEquals("", reusedSignals)
    }

    @Test
    fun `a renderer that exits between the scan and kill does not fail the reset`() {
        // N-6: Android's sh returns 1 from kill for a pid that is already gone.
        val gone = "kill() { rm -r \"\$procRoot/\$2\"; printf '%s\\n' \"\$*\" >> \"\$signals\"; return 1; }; "
        val (code, _) = runReset(
            "\"\"",
            mapOf(100 to listOf("app_process", "/", "com.hilight.core.AdbHelper")),
            killFunction = gone,
        )
        assertEquals(0, code)
    }

    @Test
    fun `an unreadable app process blocks the reset`() {
        val (code, signals) = runReset("\"\"", mapOf(300 to emptyList()), mapOf(300 to "/system/bin/app_process64"))
        assertEquals(1, code)
        assertEquals("", signals)
    }

    @Test
    fun `kernel threads and ordinary processes are scanned without forking`() {
        // The same cost as issue #19: hundreds of processes, each forking tr or readlink, made one
        // scan pass take seconds. Only shell builtins may run for these.
        val processes = (0 until 300).associate { (1_000 + it) to emptyList<String>() } +
            (0 until 300).associate { (2_000 + it) to listOf("com.example.worker", "--background") }
        val calls = temporary.newFile()
        val (code, _) = runReset("\"\"", processes,
            prelude = "calls='${calls.absolutePath}'; " +
                "tr() { echo tr >> \"\$calls\"; command tr \"\$@\"; }; " +
                "readlink() { echo readlink >> \"\$calls\"; command readlink \"\$@\"; }; ")
        assertEquals(0, code)
        assertEquals("", calls.readText())
    }

    /** Runs the real reset against a private /proc fixture; `kill` only records and removes it. */
    private fun runReset(
        delimiter: String,
        processes: Map<Int, List<String>>,
        executables: Map<Int, String> = emptyMap(),
        prelude: String = "",
        killFunction: String = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; rm -r \"\$procRoot/\$2\"; }; ",
        /** Where stop requests go; null keeps the phone path, which a host cannot create. */
        stopDir: File? = null,
        /** Replaces a process's stat line; null leaves it without one (unreadable). */
        stats: Map<Int, String?> = emptyMap(),
    ): Pair<Int, String> {
        val proc = temporary.newFolder()
        for ((pid, args) in processes) {
            val dir = File(proc, pid.toString()).apply { mkdir() }
            File(dir, "cmdline").writeBytes(
                if (args.isEmpty()) byteArrayOf() else (args.joinToString("\u0000") + "\u0000").toByteArray(),
            )
            val stat = if (pid in stats) stats[pid] else RootCommandTest.statLine(pid, 'S')
            if (stat != null) File(dir, "stat").writeText(stat)
            executables[pid]?.let { executable ->
                val target = File(temporary.newFolder(), executable.substringAfterLast('/')).apply { createNewFile() }
                java.nio.file.Files.createSymbolicLink(File(dir, "exe").toPath(), target.toPath())
            }
        }
        val signals = temporary.newFile()
        var body = adbPhoneReset(delimiter).replace("/proc/", "\"\$procRoot\"/")
        if (stopDir != null) body = body.replace("/data/local/tmp/", "'${stopDir.absolutePath}'/")
        val script = "procRoot='${proc.absolutePath}'; signals='${signals.absolutePath}'; " +
            "stopDir='${stopDir?.absolutePath.orEmpty()}'; " + prelude + killFunction + body
        // Android's mksh and bash both read NUL-delimited input; CI's /bin/sh may be dash.
        val process = ProcessBuilder(RootCommandTest.SHELL, "-c", script).redirectErrorStream(true).start()
        assertTrue("reset must finish", process.waitFor(15, TimeUnit.SECONDS))
        return process.exitValue() to signals.readText()
    }
}
