package com.hilight.studio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class RootCommandTest {

    @get:Rule val temporary = TemporaryFolder()

    private fun runStop(
        processes: Map<Int, List<String>>,
        executables: Map<Int, String> = emptyMap(),
        states: Map<Int, Char> = emptyMap(),
        instance: String = "root-1",
        owner: String = "root",
        outerShell: String? = null,
        killFunction: String = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
            "rm -r \"\$procRoot/\$2\"; }; ",
        /** Where stop requests go; null keeps the phone path, which a host cannot create. */
        stopDir: java.io.File? = null,
        /** Shell run in the background before the stop, with procRoot and stopDir set. */
        renderer: String = "",
        /** Replaces a process's whole stat line, for broken or short reads. */
        stats: Map<Int, String> = emptyMap(),
    ): Pair<Int, String> {
        val proc = temporary.newFolder()
        for ((pid, args) in processes) {
            val dir = java.io.File(proc, pid.toString()).apply { mkdir() }
            java.io.File(dir, "cmdline").writeBytes(
                if (args.isEmpty()) byteArrayOf() else
                    (args.joinToString("\u0000") + "\u0000").toByteArray(),
            )
            val stat = stats[pid] ?: statLine(pid, states[pid] ?: 'S')
            java.io.File(dir, "stat").writeText(stat)
            executables[pid]?.let { executable ->
                // A real target with the same basename, as /proc/<pid>/exe resolves on a phone.
                val target = java.io.File(temporary.newFolder(), executable.substringAfterLast('/'))
                    .apply { createNewFile() }
                java.nio.file.Files.createSymbolicLink(
                    java.io.File(dir, "exe").toPath(), target.toPath(),
                )
            }
        }
        val signals = temporary.newFile()
        // Exercise the actual phone-shell command against a private /proc fixture. The shell
        // function records TERM and removes only the fixture; no host process can be signalled.
        var body = RootCommand.stopBody(4321, owner, instance).replace("/proc/", "\"\$procRoot\"/")
        if (stopDir != null) body = body.replace("/data/local/tmp/", "\"\$stopDir\"/")
        val script = "procRoot='${proc.absolutePath}'; signals='${signals.absolutePath}'; " +
            "stopDir='${stopDir?.absolutePath.orEmpty()}'; " +
            (if (renderer.isEmpty()) "" else "( $renderer ) & ") +
            killFunction + body
        // Wrap the WHOLE fixture, including signal overrides, so no host PID can be signalled.
        val command = if (outerShell == null) script else
            RootCommand.platformShell(script)
                .replaceFirst("/system/bin/sh", SHELL.takeIf { it.startsWith("/") } ?: "/bin/bash")
        val process = ProcessBuilder(outerShell ?: SHELL, "-c", command).redirectErrorStream(true).start()
        assertTrue("stop command must finish", process.waitFor(15, TimeUnit.SECONDS))
        return process.exitValue() to signals.readText()
    }

    @Test
    fun `scanning unrelated processes does not fork a command per process`() {
        val proc = temporary.newFolder()
        repeat(500) { index ->
            val dir = java.io.File(proc, (10_000 + index).toString()).apply { mkdir() }
            java.io.File(dir, "cmdline").writeBytes("com.example.worker\u0000--background\u0000".toByteArray())
        }
        val calls = temporary.newFile()
        val script = "calls='${calls.absolutePath}'; " +
            "tr() { echo tr >> \"\$calls\"; command tr \"\$@\"; }; " +
            "kill() { echo unexpected-kill >> \"\$calls\"; return 1; }; " +
            RootCommand.stopBody(4321, "root", "root-1").replace("/proc/", "'${proc.absolutePath}'/")
        // Android's mksh and bash both support NUL-delimited read. CI's /bin/sh may be dash.
        val process = ProcessBuilder(SHELL, "-c", script).redirectErrorStream(true).start()
        assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
        assertEquals("ordinary processes must not consume the stop deadline spawning tr", "", calls.readText())
    }

    @Test
    fun `kernel threads with no executable do not fork readlink during the scan`() {
        // Issue #19: a Pixel has hundreds of kernel threads, each with an empty cmdline. One
        // readlink fork per thread exceeded the cleanup deadline under KernelSU after reboot.
        val proc = temporary.newFolder()
        repeat(500) { index ->
            val dir = java.io.File(proc, (20_000 + index).toString()).apply { mkdir() }
            java.io.File(dir, "cmdline").writeBytes(byteArrayOf())
        }
        val calls = temporary.newFile()
        val script = "calls='${calls.absolutePath}'; " +
            "readlink() { echo readlink >> \"\$calls\"; command readlink \"\$@\"; }; " +
            "kill() { echo unexpected-kill >> \"\$calls\"; return 1; }; " +
            RootCommand.stopBody(4321, "root", "root-1").replace("/proc/", "'${proc.absolutePath}'/")
        val process = ProcessBuilder(SHELL, "-c", script).redirectErrorStream(true).start()
        assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
        assertEquals("", calls.readText())
    }

    @Test
    fun `a renderer is asked to stop with a request file instead of TERM`() {
        // O-1: ART runs no cleanup on SIGTERM, so the renderer must be asked and left to exit.
        // Review 4 #5: the request it acts on is named by its own pid and start time.
        val stopDir = temporary.newFolder()
        // The older pid-only file, for renderers from earlier builds, holds the start time.
        val honours = "while [ ! -e \"\$stopDir/hilight-stop.4321.$TICKS\" ] || " +
            "[ ! -e \"\$stopDir/hilight-stop.4321\" ]; do sleep 0.05; done; " +
            "[ \"\$(cat \"\$stopDir/hilight-stop.4321\")\" = $TICKS ] || exit; " +
            "rm -r \"\$procRoot/4321\""
        val (code, signals) = runStop(
            mapOf(4321 to helper("root-1")), stopDir = stopDir, renderer = honours,
        )
        assertEquals(0, code)
        assertEquals("", signals)
        assertTrue("both requests and any temporary file are removed", stopDir.list()!!.isEmpty())
    }

    @Test
    fun `a stat read without a numeric start time publishes nothing and signals instead`() {
        // Review 4 #5: a short or unreadable stat used to leave an empty request and report success.
        val broken = mapOf(
            "short" to "4321 (app_process) S 1 0 0\n",
            "name only" to "4321 (app ) process)\n",
            "not a number" to statLine(4321, 'S').replace(" $TICKS ", " 12x4 "),
            "empty" to "",
        )
        for ((case, stat) in broken) {
            val stopDir = temporary.newFolder()
            val (code, signals) = runStop(
                mapOf(4321 to helper("root-1")), stopDir = stopDir, stats = mapOf(4321 to stat),
            )
            assertEquals(case, 0, code)
            assertEquals(case, "-TERM 4321\n", signals)
            assertTrue(case, stopDir.list()!!.isEmpty())
        }
    }

    @Test
    fun `the exact request alone decides success, and a failed write leaves no temporary file`() {
        // Review 5 #5 (shells5, tempfail): a failed legacy rename turned into total failure, and a
        // failed exact rename left its temporary file behind.
        val stat = temporary.newFile().apply { writeText(statLine(4321, 'S')) }
        fun publish(failing: String): Pair<Int, List<String>> {
            val dir = temporary.newFolder()
            val request = "${dir.absolutePath}/hilight-stop.4321"
            val mv = "mv() { case \$3 in $failing) return 1;; esac; command mv \"\$@\"; }; "
            val writer = RootCommand.shellStopRequest(stat.absolutePath, request)
            val process = ProcessBuilder(SHELL, "-c", "$mv$writer").redirectErrorStream(true).start()
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
            return process.exitValue() to dir.list()!!.sorted()
        }
        assertEquals(0 to listOf("hilight-stop.4321", "hilight-stop.4321.$TICKS"), publish("none"))
        assertEquals(0 to listOf("hilight-stop.4321.$TICKS"), publish("*/hilight-stop.4321"))
        assertEquals(1 to emptyList<String>(), publish("*/hilight-stop.4321.$TICKS"))
    }

    @Test
    fun `a failed legacy copy keeps the grace period and the renderer cleans up itself`() {
        val stopDir = temporary.newFolder()
        val failLegacy = "mv() { case \$3 in */hilight-stop.4321) return 1;; esac; command mv \"\$@\"; }; "
        val honours = "while [ ! -e \"\$stopDir/hilight-stop.4321.$TICKS\" ]; do sleep 0.05; done; " +
            "rm -r \"\$procRoot/4321\""
        val (code, signals) = runStop(
            mapOf(4321 to helper("root-1")), stopDir = stopDir, renderer = honours,
            killFunction = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
                "rm -r \"\$procRoot/\$2\"; }; " + failLegacy,
        )
        assertEquals(0, code)
        assertEquals("", signals)
        assertTrue(stopDir.list()!!.isEmpty())
    }

    @Test
    fun `a failed request signals only while the pid is still the same renderer`() {
        // Review 5 #5: identity is checked again right before the immediate TERM.
        val reused = "mv() { printf 'sleep\\0' > \"\$procRoot/4321/cmdline\"; return 1; }; "
        val (code, signals) = runStop(
            mapOf(4321 to helper("root-1")), stopDir = temporary.newFolder(),
            killFunction = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
                "rm -r \"\$procRoot/\$2\"; }; " + reused,
        )
        assertEquals(0, code)
        assertEquals("", signals)
    }

    @Test
    fun `before a fallback TERM the whole command line is read again and must match`() {
        // Review 6 #1 (legacyIdentity, identity): the recheck reused the saved command line and
        // read only the --instance token again, and nothing at all for a legacy status with no
        // instance, so a pid reused at the moment the request failed could get root's TERM.
        val sources = listOf(
            Triple("root", "root-1", helper("root-1")),
            Triple("root", "", listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "root")),
            Triple("adb", "", listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb")),
        )
        for ((owner, instance, argv) in sources) {
            val replacements = mapOf(
                "an unrelated process" to listOf("sleep", "100"),
                "another executable with the same arguments and token" to
                    listOf("/system/bin/sh") + argv.drop(1),
                "an empty command line" to emptyList(),
            )
            for ((case, replacement) in replacements) {
                val bytes = replacement.joinToString("") { "$it\\0" }
                // The exact rename fails, and at that moment the pid gets its new owner. An empty
                // one exits a moment later so the wait doesn't run to its limit.
                val reused = "mv() { printf '$bytes' > \"\$procRoot/4321/cmdline\"; " +
                    (if (replacement.isEmpty()) "( sleep 1; rm -r \"\$procRoot/4321\" ) & " else "") +
                    "return 1; }; "
                val (code, signals) = runStop(
                    mapOf(4321 to argv), stopDir = temporary.newFolder(),
                    owner = owner, instance = instance,
                    killFunction = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
                        "rm -r \"\$procRoot/\$2\"; }; " + reused,
                )
                val label = "$owner '$instance', $case"
                assertEquals(label, 0, code)
                assertEquals(label, "", signals)
            }
            // The same helper still there gets its fallback TERM.
            val failExact = "mv() { return 1; }; "
            val (code, signals) = runStop(
                mapOf(4321 to argv), stopDir = temporary.newFolder(),
                owner = owner, instance = instance,
                killFunction = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
                    "rm -r \"\$procRoot/\$2\"; }; " + failExact,
            )
            assertEquals("$owner '$instance', unchanged", 0, code)
            assertEquals("$owner '$instance', unchanged", "-TERM 4321\n", signals)
        }
    }

    @Test
    fun `argument boundaries count, at validation and before a fallback TERM`() {
        // Review 7 #1 (exact.log "boundary"): the command line was flattened with spaces, so one
        // argument holding the helper's words, separated by spaces, compared equal to the helper.
        val sources = listOf(
            Triple("root", "root-1", helper("root-1")),
            Triple("root", "", listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "root")),
            Triple("adb", "", listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "adb")),
        )
        val kill = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; rm -r \"\$procRoot/\$2\"; }; "
        for ((owner, instance, argv) in sources) {
            val merged = mapOf(
                "the first three merged into one argument" to
                    listOf(argv.take(3).joinToString(" ")) + argv.drop(3),
                "every argument merged into one" to listOf(argv.joinToString(" ")),
                "the first three merged, instance token dropped" to
                    listOf(argv.take(3).joinToString(" ")) + argv.drop(3).take(2),
            )
            for ((case, replacement) in merged) {
                val bytes = replacement.joinToString("") { "$it\\0" }
                val label = "$owner '$instance', $case"
                // Replaced at the moment the exact rename fails: the recheck must refuse it.
                val reused = "mv() { printf '$bytes' > \"\$procRoot/4321/cmdline\"; return 1; }; "
                val (code, signals) = runStop(
                    mapOf(4321 to argv), stopDir = temporary.newFolder(),
                    owner = owner, instance = instance, killFunction = kill + reused,
                )
                assertEquals("recheck: $label", 0, code)
                assertEquals("recheck: $label", "", signals)
                // Already there when the stop starts: validation must refuse it.
                val (startCode, startSignals) = runStop(
                    mapOf(4321 to replacement), stopDir = temporary.newFolder(),
                    owner = owner, instance = instance, killFunction = kill + "mv() { return 1; }; ",
                )
                assertEquals("validation: $label", 0, startCode)
                assertEquals("validation: $label", "", startSignals)
            }
        }
    }

    @Test
    fun `the start time is field 22 even when the name has spaces and parentheses`() {
        val stopDir = temporary.newFolder()
        val honours = "while [ ! -e \"\$stopDir/hilight-stop.4321.$TICKS\" ]; do sleep 0.05; done; " +
            "rm -r \"\$procRoot/4321\""
        val (code, signals) = runStop(
            mapOf(4321 to helper("root-1")), stopDir = stopDir, renderer = honours,
            stats = mapOf(4321 to statLine(4321, 'S', name = "a ) b (x)")),
        )
        assertEquals(0, code)
        assertEquals("", signals)
    }

    @Test
    fun `a renderer that ignores the stop request is killed after the grace period`() {
        val stopDir = temporary.newFolder()
        val ignores = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
            "[ \"\$1\" = -KILL ] && rm -r \"\$procRoot/\$2\"; return 0; }; "
        val (code, signals) = runStop(
            mapOf(4321 to helper("root-1")), stopDir = stopDir, killFunction = ignores,
        )
        assertEquals(0, code)
        assertEquals("-KILL 4321\n", signals)
    }

    @Test
    fun `a renderer that ignores term is killed only after the grace period`() {
        // TERM is recorded but the fixture process survives; only KILL removes it.
        val ignoresTerm = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
            "[ \"\$1\" = -KILL ] && rm -r \"\$procRoot/\$2\"; return 0; }; "
        val started = System.nanoTime()
        val (code, signals) = runStop(mapOf(4321 to helper("root-1")), killFunction = ignoresTerm)
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertEquals(0, code)
        assertEquals("-TERM 4321\n-KILL 4321\n", signals)
        assertTrue("TERM must get its grace period, took $seconds s", seconds >= 3.5)
    }

    @Test
    fun `a renderer that survives kill is reported as stuck within the deadline`() {
        val survives = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; return 0; }; "
        val (code, signals) = runStop(mapOf(4321 to helper("root-1")), killFunction = survives)
        assertEquals(RootCommand.STOP_RENDERER_STUCK, code)
        assertEquals("-TERM 4321\n-KILL 4321\n", signals)
    }

    @Test
    fun `an exited renderer left as a zombie counts as stopped`() {
        // A zombie keeps /proc/<pid> with an empty cmdline until its parent reaps it.
        val becomesZombie = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
            ": > \"\$procRoot/\$2/cmdline\"; " +
            "printf '%s\\n' \"\$2 (app_process) Z 1 0 0\" > \"\$procRoot/\$2/stat\"; }; "
        val (code, signals) = runStop(mapOf(4321 to helper("root-1")), killFunction = becomesZombie)
        assertEquals(0, code)
        assertEquals("-TERM 4321\n", signals)
    }

    @Test
    fun `an exiting renderer with no argv and no executable left is not reported as stuck`() {
        // After TERM the kernel has released its memory: argv reads empty and exe is gone, but
        // /proc/<pid> remains until the exit completes. KILL must not be wasted on an empty read.
        val exiting = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
            ": > \"\$procRoot/\$2/cmdline\"; return 0; }; "
        val (code, signals) = runStop(mapOf(4321 to helper("root-1")), killFunction = exiting)
        assertEquals(0, code)
        assertEquals("-TERM 4321\n", signals)
    }

    @Test
    fun `stop failures map to fixed diagnostics`() {
        assertEquals(RootFailureCode.RENDERER_STUCK, rootStopFailureCode(RootCommand.STOP_RENDERER_STUCK))
        assertEquals(RootFailureCode.OTHER_RENDERER_RUNNING, rootStopFailureCode(RootCommand.STOP_OTHER_RENDERER))
        assertEquals(RootFailureCode.COMMAND_FAILED, rootStopFailureCode(RootCommand.STOP_IDENTITY_UNREADABLE))
        assertEquals(RootFailureCode.COMMAND_FAILED, rootStopFailureCode(127))
        assertTrue(
            RootStopFailed(RootProcess.Result(RootCommand.STOP_OTHER_RENDERER, ""), "expired renderer").message!!
                .contains("another HiLight renderer"),
        )
        // A denied su or a shell syntax error exits 1 or 2; it must not read as a renderer problem.
        listOf(1, 2).forEach {
            assertEquals(RootFailureCode.COMMAND_FAILED, rootStopFailureCode(it))
            assertTrue(RootStopFailed(RootProcess.Result(it, ""), "expired renderer").message!!.contains("stop command failed"))
        }
    }

    @Test
    fun `launch runs in the same pinned Android shell as cleanup`() {
        val body = RootCommand.startBody("/data/a user's/light", "root-1", "/data/app/base.apk")
        val quoted = "'" + body.replace("'", "'\\''") + "'"
        assertEquals("/system/bin/sh -c $quoted", RootCommand.start("/data/a user's/light", "root-1", "/data/app/base.apk"))
    }

    @Test
    fun `permission check names every root manager folder it finds`() {
        val adb = temporary.newFolder()
        java.io.File(adb, "ksu").mkdir()
        java.io.File(adb, "magisk").mkdir()
        val process = ProcessBuilder("sh", "-c",
            RootCommand.PERMISSION_CHECK.replace("/data/adb/", "'${adb.absolutePath}'/"))
            .redirectErrorStream(true).start()
        assertTrue(process.waitFor(3, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(output.contains("uid="))
        assertEquals(listOf(RootManager.KERNELSU, RootManager.MAGISK), RootCommand.rootManagers(output))
        assertEquals(emptyList<RootManager>(), RootCommand.rootManagers("uid=0(root) gid=0(root)\n"))
        assertEquals(emptyList<RootManager>(), RootCommand.rootManagers("hilight-root-manager:other\n"))
    }

    @Test
    fun `failed cleanup reports the last step it reached`() {
        val proc = temporary.newFolder()
        val dir = java.io.File(proc, "9876").apply { mkdir() }
        java.io.File(dir, "cmdline").writeBytes((helper("root-other").joinToString("\u0000") + "\u0000").toByteArray())
        val script = "kill() { return 1; }; " +
            RootCommand.stopBody(4321, "root", "root-1").replace("/proc/", "'${proc.absolutePath}'/")
        val result = RootProcess.run(listOf("bash", "-c", script), 10)
        assertEquals(RootCommand.STOP_OTHER_RENDERER, result.code)
        assertEquals(RootCleanupStep.SCANNING_OTHERS, RootStopFailed(result, "expired renderer").cleanupStep)
        assertEquals(RootCleanupStep.NONE, RootCommand.cleanupStep("private output\n"))
        assertEquals(RootCleanupStep.WAITING_FOR_EXIT, RootCommand.cleanupStep(
            "HiLight cleanup: checking source identity\nHiLight cleanup: waiting for renderer exit\nother\n"))
    }

    @Test
    fun `cleanup explicitly pins Android shell and quotes the complete body`() {
        val body = RootCommand.stopBody(4321, "root", "root-1")
        val quoted = "'" + body.replace("'", "'\\''") + "'"
        assertEquals("/system/bin/sh -c $quoted", RootCommand.stop(4321, "root", "root-1"))
    }

    @Test
    fun `outer POSIX shell cannot change cleanup reader or bypass ownership checks`() {
        org.junit.Assume.assumeTrue(java.io.File("/bin/dash").canExecute())
        val unrelated = mapOf(9876 to listOf("com.example.app"))
        assertEquals(0, runStop(unrelated, mapOf(9876 to "/system/bin/app_process64"), outerShell = "/bin/dash").first)
        val blocked = runStop(mapOf(9876 to helper("root-other")), outerShell = "/bin/dash")
        assertEquals(RootCommand.STOP_OTHER_RENDERER, blocked.first)
        assertEquals("", blocked.second)
        val stopped = runStop(mapOf(4321 to helper("root-1")), outerShell = "/bin/dash")
        assertEquals(0, stopped.first)
        assertEquals("-TERM 4321\n", stopped.second)
    }

    private fun helper(instance: String) = listOf(
        "app_process", "/", "com.hilight.core.AdbHelper", "--owner", "root", "--instance", instance,
    )

    @Test
    fun `scan rejects surviving helper for every app process executable spelling`() {
        for (executable in listOf("app_process", "/system/bin/app_process32", "/system/bin/app_process64")) {
            val (code, signals) = runStop(mapOf(9876 to helper("root-2").toMutableList().apply {
                this[0] = executable
            }))
            assertEquals(executable, RootCommand.STOP_OTHER_RENDERER, code)
            assertEquals("", signals)
        }
    }

    @Test
    fun `empty cmdline for app process still blocks recovery`() {
        val (code, signals) = runStop(
            mapOf(9876 to emptyList()), mapOf(9876 to "/system/bin/app_process64"),
        )
        assertEquals(RootCommand.STOP_OTHER_RENDERER, code)
        assertEquals("", signals)
    }

    @Test
    fun `other app process classes and helper names inside unrelated arguments are harmless`() {
        val (code, signals) = runStop(mapOf(
            9876 to listOf("/system/bin/app_process64", "/", "another.JavaClass"),
            9877 to listOf("sh", "-c", "app_process / com.hilight.core.AdbHelper"),
            9878 to listOf("app_process / com.hilight.core.AdbHelper"),
        ))
        assertEquals(0, code)
        assertEquals("", signals)
    }

    @Test
    fun `legacy helper without instance is stopped only through the legacy identity path`() {
        val legacy = listOf("app_process", "/", "com.hilight.core.AdbHelper", "--owner", "root", "--dir", "/bridge")
        val (code, signals) = runStop(mapOf(4321 to legacy), instance = "")
        assertEquals(0, code)
        assertEquals("-TERM 4321\n", signals)
    }

    @Test
    fun `expired renderer pid reused by an unrelated process is not killed or a permanent blocker`() {
        val (code, signals) = runStop(mapOf(4321 to listOf("other-application")))
        assertEquals(0, code)
        assertEquals("", signals)
    }

    @Test
    fun `reused pid does not authorize stopping a different helper instance`() {
        val (code, signals) = runStop(mapOf(4321 to helper("root-10")))
        assertEquals(RootCommand.STOP_OTHER_RENDERER, code)
        assertEquals("", signals)
    }

    @Test
    fun `a different surviving helper still blocks recovery after pid reuse`() {
        val (code, signals) = runStop(mapOf(
            4321 to listOf("other-application"), 9876 to helper("root-2"),
        ))
        assertEquals(RootCommand.STOP_OTHER_RENDERER, code)
        assertEquals("", signals)
    }

    @Test
    fun `an unreadable or empty identity cannot prove exit`() {
        // A live user process with an executable but no readable argv could still be the helper.
        val (code, signals) = runStop(mapOf(4321 to emptyList()), mapOf(4321 to "/system/bin/app_process64"))
        assertEquals(RootCommand.STOP_IDENTITY_UNREADABLE, code)
        assertEquals("", signals)
    }

    @Test
    fun `a renderer that already exited as a zombie does not block every retry`() {
        // Seen as an empty cmdline before any signal. It holds no binder session.
        val (code, signals) = runStop(
            mapOf(4321 to emptyList()), mapOf(4321 to "/system/bin/app_process64"), mapOf(4321 to 'Z'),
        )
        assertEquals(0, code)
        assertEquals("", signals)
    }

    @Test
    fun `a stale pid reused by a kernel thread is neither signalled nor a blocker`() {
        val (code, signals) = runStop(mapOf(4321 to emptyList()), states = mapOf(4321 to 'S'))
        assertEquals(0, code)
        assertEquals("", signals)
    }

    @Test
    fun `a renderer that exits between identity check and term still counts as stopped`() {
        val exitsFirst = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
            "rm -r \"\$procRoot/\$2\"; return 1; }; "
        val (code, signals) = runStop(mapOf(4321 to helper("root-1")), killFunction = exitsFirst)
        assertEquals(0, code)
        assertEquals("-TERM 4321\n", signals)
    }

    @Test
    fun `the exact renderer receives term before recovery succeeds`() {
        val (code, signals) = runStop(mapOf(4321 to helper("root-1")))
        assertEquals(0, code)
        assertEquals("-TERM 4321\n", signals)
    }

    @Test
    fun `root launch is detached and explicitly owned`() {
        val start = RootCommand.startBody(
            "/storage/emulated/0/Android/data/com.hilight.studio/files/hilight",
            "root-instance-1",
            "/data/app/play/base.apk",
        )

        assertTrue(start.contains("nohup app_process"))
        assertTrue(start.contains("--owner root"))
        assertTrue(start.contains("--instance 'root-instance-1'"))
        assertTrue(start.contains("& echo \$!"))
        assertFalse(start.contains("pkill"))
        assertTrue(start.contains("CLASSPATH='/data/app/play/base.apk'"))
        assertTrue(start.contains("< /dev/null"))
        assertFalse(start.contains("pm path"))
    }

    @Test
    fun `missing current APK cannot silently launch a renderer from another installed edition`() {
        val missing = java.io.File(temporary.newFolder(), "missing.apk").absolutePath
        val process = ProcessBuilder("sh", "-c", RootCommand.startBody("/unused", "root-1", missing))
            .redirectErrorStream(true).start()
        assertTrue(process.waitFor(3, TimeUnit.SECONDS))
        assertEquals(1, process.exitValue())
        assertTrue(process.inputStream.bufferedReader().readText().contains("APK is not readable"))
    }

    @Test
    fun `bridge path is safely single quoted for the phone shell`() {
        val start = RootCommand.startBody("/data/a user's/light", "root-instance-2", "/data/app/play/base.apk")

        assertTrue(start.contains("'/data/a user'\\''s/light'"))
    }

    @Test
    fun `root stop validates pid and owner before cooperative term`() {
        val stop = RootCommand.stopBody(4321, "root", "root-instance-1")

        assertTrue(stop.contains("/proc/4321/cmdline"))
        // --owner and root as two whole arguments, not a flattened substring (review 7 #1).
        assertTrue(stop.contains("[ \"\$prev\" = --owner ] && [ \"\$arg\" = root ] && ro=1"))
        assertTrue(stop.contains("[ \$ro = 1 ]"))
        assertFalse(stop.contains("tr '\\000'"))
        assertTrue(stop.contains("kill -TERM 4321"))
        assertFalse(stop.contains("kill -TERM \$p"))
        assertTrue(stop.contains("[ \"\$arg\" = \"root-instance-1\" ]"))
        assertTrue(stop.contains("SECONDS + 5"))
        assertTrue(stop.contains("kill -KILL 4321"))
        assertFalse(stop.contains("kill -KILL \$p"))
        assertFalse(stop.contains("pkill"))
    }

    @Test
    fun `renderer instance identity is an exact argv token not a prefix`() {
        val stop = RootCommand.stopBody(4321, "root", "root-1")

        assertTrue(stop.contains("while IFS= read -r -d '' arg"))
        assertTrue(stop.contains("[ \"\$prev\" = --instance ]"))
        assertTrue(stop.contains("[ \"\$arg\" = \"root-1\" ]"))
        assertFalse(stop.contains("grep -Fq -- '--instance root-1'"))
    }

    @Test
    fun `adb stop rejects a root-owned helper with the same entry point`() {
        val stop = RootCommand.stopBody(4321, "adb")

        assertTrue(stop.contains("com.hilight.core.AdbHelper"))
        assertTrue(stop.contains("[ \$ro = 0 ]"))
        assertTrue(stop.contains("kill -TERM 4321"))
        // A root-owned helper at the adb source's pid is not signalled; it is another renderer.
        val (code, signals) = runStop(
            mapOf(4321 to helper("root-1")), stopDir = temporary.newFolder(),
            owner = "adb", instance = "",
            killFunction = "kill() { printf '%s\\n' \"\$*\" >> \"\$signals\"; " +
                "rm -r \"\$procRoot/\$2\"; }; mv() { return 1; }; ",
        )
        assertEquals(RootCommand.STOP_OTHER_RENDERER, code)
        assertEquals("", signals)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `root launch rejects shell metacharacters in renderer identity`() {
        RootCommand.start("/data/local/tmp/hilight", "bad; kill 1", "/data/app/play/base.apk")
    }

    companion object {
        /** The fixture's start time, field 22 of every stat line it writes. */
        const val TICKS = 87654321L

        /**
         * The shell the phone-shell fixtures run under: bash by default, or Android's own mksh
         * when HILIGHT_TEST_SHELL names a host build of it.
         */
        val SHELL: String = System.getenv("HILIGHT_TEST_SHELL") ?: "bash"

        /** A complete /proc/<pid>/stat line: fields 4 to 21 are zero, field 22 is [ticks]. */
        fun statLine(pid: Int, state: Char, name: String = "app_process", ticks: Long = TICKS) =
            "$pid ($name) $state " + List(18) { "0" }.joinToString(" ") + " $ticks 0 0\n"
    }
}
