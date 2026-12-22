package com.hilight.studio

/** Phone-shell commands used by the direct-root backend. */
object RootCommand {
    /**
     * Launches the renderer in the same pinned shell as [stop], so a root manager that picks a
     * different shell for `su -c` cannot change how the launch line is parsed.
     */
    fun start(bridgeDir: String, rendererInstanceId: String, apkPath: String): String =
        platformShell(startBody(bridgeDir, rendererInstanceId, apkPath))

    internal fun startBody(bridgeDir: String, rendererInstanceId: String, apkPath: String): String {
        require(validInstanceId(rendererInstanceId)) { "invalid renderer instance id" }
        require(apkPath.startsWith("/")) { "APK path must be absolute" }
        return "[ -r ${quote(apkPath)} ] || { echo 'installed APK is not readable'; exit 1; }; " +
            "CLASSPATH=${quote(apkPath)} " +
            "nohup app_process / com.hilight.core.AdbHelper --owner root " +
            "--instance ${quote(rendererInstanceId)} --exclusive --dir ${quote(bridgeDir)} " +
            "> /data/local/tmp/hilight-root.log 2>&1 < /dev/null & echo ${'$'}!"
    }

    private const val MANAGER_MARKER = "hilight-root-manager:"

    /**
     * Root permission check. Also lists which root manager's folder exists under /data/adb, so
     * diagnostics can name KernelSU, APatch or Magisk. Prints folder names only, never contents.
     */
    const val PERMISSION_CHECK = "id; for d in ksu ap magisk; do " +
        "[ -d /data/adb/${'$'}d ] && echo \"$MANAGER_MARKER${'$'}d\"; done; exit 0"

    /** Root managers named by [PERMISSION_CHECK] output, in a fixed order. */
    fun rootManagers(output: String): List<RootManager> {
        val found = output.lineSequence()
            .filter { it.startsWith(MANAGER_MARKER) }
            .map { it.removePrefix(MANAGER_MARKER).trim() }
            .toSet()
        return MANAGER_DIRS.filterKeys(found::contains).values.toList()
    }

    private val MANAGER_DIRS = linkedMapOf(
        "ksu" to RootManager.KERNELSU,
        "ap" to RootManager.APATCH,
        "magisk" to RootManager.MAGISK,
    )

    /** Progress lines [stopBody] prints, so a failure or timeout can say where cleanup stopped. */
    internal val CLEANUP_MARKERS = linkedMapOf(
        "HiLight cleanup: checking source identity" to RootCleanupStep.CHECKING_IDENTITY,
        "HiLight cleanup: waiting for renderer exit" to RootCleanupStep.WAITING_FOR_EXIT,
        "HiLight cleanup: forcing renderer exit" to RootCleanupStep.FORCING_EXIT,
        "HiLight cleanup: scanning remaining renderers" to RootCleanupStep.SCANNING_OTHERS,
    )

    /** Last cleanup step [output] reached; only fixed marker lines count. */
    fun cleanupStep(output: String): RootCleanupStep =
        output.lineSequence().mapNotNull { CLEANUP_MARKERS[it] }.lastOrNull() ?: RootCleanupStep.NONE

    private fun marker(step: RootCleanupStep): String =
        "echo '${CLEANUP_MARKERS.entries.first { it.value == step }.key}'"

    /**
     * Validates and stops only the exact acknowledged source. A final read-only scan fails if a
     * different helper remains, closing the shared-file duplicate hole without signaling it.
     */
    fun stop(pid: Int, owner: String = "root", rendererInstanceId: String = ""): String =
        platformShell(stopBody(pid, owner, rendererInstanceId))

    // su implementations may select a different shell. The NUL reader below requires Android mksh.
    internal fun platformShell(command: String): String = "/system/bin/sh -c ${quote(command)}"

    /** Unwrapped body so fixture-only process/signal overrides stay in the same shell. */
    internal fun stopBody(pid: Int, owner: String = "root", rendererInstanceId: String = ""): String {
        require(pid > 0) { "pid must be positive" }
        require(owner == "adb" || owner == "root") { "owner must be adb or root" }
        require(rendererInstanceId.isEmpty() || validInstanceId(rendererInstanceId)) {
            "invalid renderer instance id"
        }
        val d = '$'
        // One NUL-delimited read of the whole argv, with shell built-ins only (no fork). It keeps
        // argument boundaries (review 7 #1): [args] is a lossless record of the command line,
        // each argument as <length>:<text>; and an unterminated last one as <length>!<text>, so
        // one argument holding the helper's words separated by spaces never equals the helper.
        // a0 to a2 are the first three arguments; ro is 1 when an argument --owner is followed by
        // the argument root, and im when --instance is followed by the exact instance id (a
        // flattened substring check would let root-1 match root-10). An unreadable or empty
        // command line leaves args empty.
        val matchInstance = if (rendererInstanceId.isEmpty()) "" else
            "[ \"${d}prev\" = --instance ] && [ \"${d}arg\" = \"$rendererInstanceId\" ] && im=1; "
        val readArgv = "args=''; n=0; a0=''; a1=''; a2=''; ro=0; im=0; prev=''; arg=''; " +
            "{ while IFS= read -r -d '' arg; do args=\"${d}args${d}{#arg}:${d}arg;\"; " +
            "case ${d}n in 0) a0=${d}arg;; 1) a1=${d}arg;; 2) a2=${d}arg;; esac; " +
            "[ \"${d}prev\" = --owner ] && [ \"${d}arg\" = root ] && ro=1; " + matchInstance +
            "prev=${d}arg; n=${d}((n + 1)); arg=''; done; " +
            "[ -z \"${d}arg\" ] || args=\"${d}args${d}{#arg}!${d}arg\"; } 2>/dev/null < /proc/$pid/cmdline"
        // The exact helper entry point, argument by argument, and its owner.
        val identity = "case ${d}{a0##*/} in app_process|app_process32|app_process64) true;; " +
            "*) false;; esac && [ \"${d}a1\" = / ] && [ \"${d}a2\" = com.hilight.core.AdbHelper ] && " +
            (if (owner == "root") "[ ${d}ro = 1 ]" else "[ ${d}ro = 0 ]") +
            (if (rendererInstanceId.isEmpty()) "" else " && [ ${d}im = 1 ]")
        // Android's mksh reads NUL-delimited argv directly. Forking tr for every process made
        // this scan consume the stop deadline even when the recorded renderer was already gone.
        // Keep the empty/unreadable-cmdline executable check and reject every surviving helper.
        // Kernel threads also have an empty cmdline but no executable. Testing exe with a shell
        // builtin first keeps hundreds of kernel threads from each forking readlink (issue #19:
        // on KernelSU that alone exceeded the cleanup deadline after every reboot).
        val rejectOtherHelper =
            "${marker(RootCleanupStep.SCANNING_OTHERS)}; " +
            "for d in /proc/[0-9]*; do a=''; b=''; c=''; " +
                "{ IFS= read -r -d '' a; case \"${'$'}{a##*/}\" in " +
                "app_process|app_process32|app_process64) " +
                "IFS= read -r -d '' b; IFS= read -r -d '' c;; esac; } " +
                "2>/dev/null < \"${'$'}d/cmdline\"; if [ -z \"${'$'}a\" ]; then " +
                "[ -e \"${'$'}d/exe\" ] || continue; " +
                // An exited helper awaiting reaping holds nothing; never let it block takeover.
                "z=''; { IFS= read -r z; } 2>/dev/null < \"${'$'}d/stat\"; z=${'$'}{z##*\") \"}; " +
                "[ \"${'$'}{z%% *}\" = Z ] && continue; " +
                "e=${'$'}(readlink ${'$'}d/exe 2>/dev/null) || e=''; " +
                "x=${'$'}{e##*/}; if [ \"${'$'}x\" = app_process ] || " +
                "[ \"${'$'}x\" = app_process32 ] || " +
                "[ \"${'$'}x\" = app_process64 ]; then exit $STOP_OTHER_RENDERER; fi; continue; fi; " +
                "x=${'$'}{a##*/}; " +
                "if { [ \"${'$'}x\" = app_process ] || " +
                "[ \"${'$'}x\" = app_process32 ] || [ \"${'$'}x\" = app_process64 ]; } && " +
                "[ \"${'$'}b\" = / ] && " +
                "[ \"${'$'}c\" = com.hilight.core.AdbHelper ]; then exit $STOP_OTHER_RENDERER; fi; done"
        // A zombie has exited and released its binder session; only its parent can reap it.
        val readState = "st=''; { IFS= read -r st; } 2>/dev/null < /proc/$pid/stat; " +
            "s=${'$'}{st##*\") \"}; s=${'$'}{s%% *}"
        return "${marker(RootCleanupStep.CHECKING_IDENTITY)}; " +
            "original=''; if [ -d /proc/$pid ]; then $readState; " +
            // An exited renderer waiting to be reaped is a zombie with an empty cmdline. It holds
            // no binder session, so skip it instead of failing every retry until its parent reaps it.
            "if [ \"${'$'}s\" != Z ]; then " +
            "$readArgv; original=${'$'}args; " +
            // An empty cmdline is only safe to pass when the PID vanished, became a zombie, or now
            // belongs to a kernel thread (no executable). Any other live process fails closed.
            "if [ -z \"${'$'}original\" ]; then $readState; " +
            "if [ -d /proc/$pid ] && [ \"${'$'}s\" != Z ] && [ -e /proc/$pid/exe ]; then " +
            "exit $STOP_IDENTITY_UNREADABLE; fi; " +
            // A PID may be reused after the helper dies. Never signal its new owner. The final
            // scan still rejects every surviving helper, including a different instance at this PID.
            // Ask the renderer to clean up and exit. ART runs no cleanup on SIGTERM, so TERM is only
            // the fallback when the request file cannot be created. The whole command line is read
            // again first and must equal the validated original, argument boundaries included: a
            // read that fails or comes back empty, or any other process now at this pid, gets no
            // signal (review 6 #1, review 7 #1). The wait below then sees it gone or changed.
            "elif $identity; then " +
            "${shellStopRequest("/proc/$pid/stat", stopRequest(pid))} || { " +
            "$readArgv; current=${'$'}args; " +
            "[ -z \"${'$'}current\" ] || [ \"${'$'}current\" != \"${'$'}original\" ] || " +
            "kill -TERM $pid 2>/dev/null || [ ! -d /proc/$pid ] || exit $STOP_IDENTITY_UNREADABLE; }; " +
            "else original=''; fi; fi; fi; " +
            "if [ -n \"${'$'}original\" ]; then " +
            "${marker(RootCleanupStep.WAITING_FOR_EXIT)}; " +
            // Wall-clock budgets, not iteration counts: forks are slow on some root managers, and
            // a counted loop plus the scan could outlive the caller's timeout (issue #19).
            "forced=0; end=${'$'}((SECONDS + $TERM_GRACE_SECONDS)); " +
            "hard=${'$'}((SECONDS + $TERM_GRACE_SECONDS + $KILL_GRACE_SECONDS)); " +
            "while [ -d /proc/$pid ]; do $readState; [ \"${'$'}s\" = Z ] && break; " +
            "$readArgv; current=${'$'}args; " +
            "[ -n \"${'$'}current\" ] && [ \"${'$'}current\" != \"${'$'}original\" ] && break; " +
            "[ ${'$'}SECONDS -ge ${'$'}hard ] && break; " +
            // A renderer hung in its LED cleanup, or one too old to see the request, never exits on
            // its own. Only the same exact
            // process identity may be killed; the binder session is released by process death and
            // the next renderer's startup cleanup clears any panel state left behind. A momentary
            // empty read doesn't use up the force: KILL goes on the next read that proves identity.
            "if [ ${'$'}forced = 0 ] && [ ${'$'}SECONDS -ge ${'$'}end ] && " +
            "[ \"${'$'}current\" = \"${'$'}original\" ]; then forced=1; " +
            "hard=${'$'}((SECONDS + $KILL_GRACE_SECONDS)); " +
            "${marker(RootCleanupStep.FORCING_EXIT)}; kill -KILL $pid 2>/dev/null; fi; " +
            "sleep 0.1; done; " +
            // Stuck only if the same renderer provably remains. A process that vanishes during
            // these reads, or is left with no argv and no executable, has exited.
            "if [ -d /proc/$pid ]; then $readState; if [ \"${'$'}s\" != Z ]; then " +
            "$readArgv; current=${'$'}args; " +
            "if [ -n \"${'$'}current\" ]; then " +
            "[ \"${'$'}current\" = \"${'$'}original\" ] && exit $STOP_RENDERER_STUCK; " +
            "elif [ -d /proc/$pid ] && [ -e /proc/$pid/exe ]; then exit $STOP_RENDERER_STUCK; " +
            "fi; fi; fi; fi; " +
            "rm -f ${stopRequest(pid)} ${stopRequest(pid)}.* 2>/dev/null; $rejectOtherHelper; exit 0"
    }

    /** The legacy [com.hilight.core.StopRequest] file for [pid]; the exact one adds its start time. */
    internal fun stopRequest(pid: Int): String =
        "${com.hilight.core.StopRequest.DIR}/${com.hilight.core.StopRequest.PREFIX}$pid"

    /**
     * Shell that publishes a [com.hilight.core.StopRequest] for the process whose stat file is
     * [stat], with [request] its legacy pid-only path (review 4 #5). It succeeds only after a
     * successful read whose start time (field 22, counted after the name in field 2) is a number,
     * and once the exact `<request>.<start ticks>` file is renamed into place: that one is the
     * request current renderers act on. The legacy file holding the start ticks, for older
     * renderers, is published after it on a best-effort basis, so its failure can't cut the
     * grace period short with a signal (review 5 #5). A failed write or rename removes its
     * temporary file. A failed or short read can't reuse an earlier value or publish an empty one;
     * the caller then signals instead. No quotes, so it fits both reset quoting styles; the
     * temporary name never looks like a request.
     */
    internal fun shellStopRequest(stat: String, request: String): String {
        val d = '$'
        val temporary = "$request.t$d$d"
        return "{ t=; read -r t < $stat && t=$d{t##*) } && set -- ${d}t && " +
            "case x$d{20} in x|x*[!0-9]*) false;; esac && " +
            "{ echo $d{20} > $temporary && mv -f $temporary $request.$d{20} || " +
            "{ rm -f $temporary; false; }; } && " +
            "{ echo $d{20} > $temporary && mv -f $temporary $request || rm -f $temporary; :; }; " +
            "} 2>/dev/null"
    }

    /**
     * Exit codes of [stop]. Any other non-zero code is a shell or su failure. Kept clear of 1 and 2,
     * which a denied su or a shell syntax error also return, so diagnostics can't misreport them.
     */
    const val STOP_IDENTITY_UNREADABLE = 41
    const val STOP_RENDERER_STUCK = 42
    const val STOP_OTHER_RENDERER = 43
    private const val TERM_GRACE_SECONDS = 5
    private const val KILL_GRACE_SECONDS = 3

    /** Fixed, user-safe description of a failed [stop]; never includes command output. */
    fun stopFailure(code: Int): String = when (code) {
        STOP_IDENTITY_UNREADABLE -> "the previous renderer's identity could not be read"
        STOP_RENDERER_STUCK -> "the previous renderer did not exit, even after being forced"
        STOP_OTHER_RENDERER -> "another HiLight renderer is still running (for example one started over ADB)"
        else -> "the stop command failed (exit $code)"
    }

    private fun quote(value: String): String = "'${value.replace("'", "'\\''")}'"

    private fun validInstanceId(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9._:-]{1,96}"))

}
