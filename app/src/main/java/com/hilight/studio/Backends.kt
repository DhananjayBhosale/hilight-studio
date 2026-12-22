package com.hilight.studio

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import com.hilight.core.IHiLightService
import com.hilight.core.RendererContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private val SHIZUKU_COMPLETE_STATUS_FIELDS = arrayOf(
    "pid",
    "uid",
    "ledCount",
    "session",
    "blackClearPending",
    "blackClearTerminal",
    "blackClearUnreleasedFatal",
    "blackClearResult",
    "blackClearAttemptResult",
    "blackClearStage",
    "blackClearTimestampElapsedMs",
    "blackClearCycleId",
    "blackClearCycleSource",
    "blackClearAttemptsUsed",
    "blackClearAttemptsRemaining",
    "blackClearStopAttemptAvailable",
    "blackClearCloseFailures",
    "lightMinUpdatePeriodMs",
    "blackClearStrategy",
    "blackClearStrategyVersion",
    "receivedStateRevision",
    "settledStateRevision",
    "releasedStateRevision",
    "lastSeenManualBlackClearRequestId",
    "lastAcceptedManualBlackClearRequestId",
    "privacyObserverEnabled",
    "privacyObserverState",
    "privacyPhase",
    "rendererVersionCode",
    "rendererVersionName",
    "rendererContractVersion",
    "rendererImplementationRevision",
    "rendererStatusSchemaVersion",
    "rendererClearAlgorithmVersion",
    "rendererServiceVersion",
    "rendererReady",
)

/** A partial status must not replace the last internally consistent sample for this binder. */
internal fun isCompleteShizukuRendererStatus(status: JSONObject): Boolean =
    status.optInt("pid", -1) > 0 &&
        SHIZUKU_COMPLETE_STATUS_FIELDS.none { !status.has(it) || status.isNull(it) }

/** Partial/invalid live reads retain the last complete sample from the same binder. */
internal fun retainedShizukuStatus(
    live: JSONObject?,
    lastCompleteForBinder: JSONObject?,
): JSONObject? = if (live != null && isCompleteShizukuRendererStatus(live)) {
    live
} else {
    lastCompleteForBinder
}

internal enum class ShizukuPeekAction { WAIT_FOR_CALLBACK, CREATE_ONCE, FENCE }

internal enum class ShizukuPermission { GRANTED, DENIED, UNAVAILABLE }

/**
 * Shizuku's permission check is a binder call into the manager. When this app holds a binder the
 * manager no longer counts as attached (Shizuku restarted, or attach failed), the manager throws
 * IllegalStateException across the binder ("Not an attached client"). Uncaught on the main thread
 * that crashed the app (Play vitals, 1.0.18-rc.1). Treat any runtime failure as UNAVAILABLE.
 */
internal fun shizukuPermission(check: () -> Int): ShizukuPermission = try {
    if (check() == PackageManager.PERMISSION_GRANTED) ShizukuPermission.GRANTED
    else ShizukuPermission.DENIED
} catch (_: RuntimeException) {
    ShizukuPermission.UNAVAILABLE
}

/** Fixed token for a Shizuku error string; never the free-text exception message. */
internal fun shizukuErrorCode(errorRes: Int?): String = when (errorRes) {
    null -> "none"
    R.string.shizuku_error_too_old -> "too_old"
    R.string.shizuku_error_dead_binder -> "dead_binder"
    R.string.shizuku_error_renderer_incompatible -> "renderer_incompatible"
    R.string.shizuku_error_not_attached -> "not_attached"
    else -> "other"
}

/** Main-thread reconnect work is cancelled by a newer disconnect, handoff or bind intent. */
internal class ShizukuReconnectQueue(private val post: (() -> Unit) -> Unit) {
    private var generation = 0L
    private var pending = false

    fun cancel(): Boolean {
        generation++
        return pending.also { pending = false }
    }

    fun schedule(action: () -> Unit) {
        val expected = ++generation
        pending = true
        post {
            if (generation == expected) {
                pending = false
                action()
            }
        }
    }
}

/** A create is authorized only by the first no-create peek proving that no service exists. */
internal fun shizukuPeekAction(
    result: Int,
    priorPeekReportedExisting: Boolean,
    retry: Boolean,
): ShizukuPeekAction = when {
    result >= 0 -> ShizukuPeekAction.WAIT_FOR_CALLBACK
    retry || priorPeekReportedExisting -> ShizukuPeekAction.FENCE
    else -> ShizukuPeekAction.CREATE_ONCE
}

/**
 * A fence left by a failed peek or bind that never produced a binder (N-2). With no renderer tracked
 * and nothing in flight, a fresh no-create peek that finds no service is proof nothing is running.
 */
internal fun canRepeekUnboundShizukuFence(
    fenced: Boolean,
    rendererTracked: Boolean,
    attemptOrExitInFlight: Boolean,
): Boolean = fenced && !rendererTracked && !attemptOrExitInFlight

/** A late callback may validate only when it still belongs to an intended peek/create attempt. */
internal fun shouldRemoveLateShizukuCandidate(
    disconnectRequested: Boolean,
    ownershipFenced: Boolean,
    expectedPeekOrCreateCallback: Boolean,
): Boolean = disconnectRequested || (ownershipFenced && !expectedPeekOrCreateCallback)

/**
 * Renderers the fence's safe idle goes to (review 4 #2): the rejected one and the live primary,
 * each once. Before, only the rejected one got it, so a primary fenced because an unexpected
 * second service appeared kept showing its last output and missed a switch-off.
 */
internal fun <T : Any> safeIdleTargets(incompatible: T?, primary: T?): List<T> =
    listOfNotNull(incompatible, primary).distinct()

/** Renderer A can release ownership only after A and every quarantined renderer are exactly dead. */
internal fun <T> canCompleteTrackedShizukuExit(
    primary: T?,
    confirmedDead: Set<T>,
    quarantined: Set<T>,
): Boolean = primary != null && primary in confirmedDead && quarantined.isEmpty()

/** A newer handoff may share the exact-death result only for the same proven Shizuku process. */
internal fun canJoinShizukuTermination(
    callbackStillPending: Boolean,
    source: HelperStatus,
    current: HelperStatus,
): Boolean = callbackStillPending && source.owner == "shizuku" && current.owner == "shizuku" &&
    source.identityResolved && current.identityResolved && source.pid > 0 && current.pid == source.pid

/** Null means the daemon is safe to use; any text is a diagnostic-only rejection reason. */
internal fun shizukuRendererCompatibilityFailure(
    status: JSONObject,
    expectedServiceVersion: Int,
    expectedAppVersion: Int,
): String? {
    if (!isCompleteShizukuRendererStatus(status)) {
        val missing = SHIZUKU_COMPLETE_STATUS_FIELDS.filter {
            !status.has(it) || status.isNull(it)
        }
        return "renderer status incomplete (${missing.joinToString()})"
    }
    val contract = status.optInt("rendererContractVersion", -1)
    val implementation = status.optInt("rendererImplementationRevision", -1)
    val schema = status.optInt(
        "rendererStatusSchemaVersion",
        status.optInt("version", -1),
    )
    val clearAlgorithm = status.optInt("rendererClearAlgorithmVersion", -1)
    val actualServiceVersion = status.optInt("rendererServiceVersion", -1)
    val actualAppVersion = status.optInt("rendererVersionCode", -1)

    if (!RendererContract.isCompatible(contract, implementation, schema, clearAlgorithm)) {
        return "renderer contract mismatch " +
            "(contract=$contract, implementation=$implementation, schema=$schema, " +
            "clear=$clearAlgorithm)"
    }
    if (actualServiceVersion != expectedServiceVersion ||
        actualAppVersion != expectedAppVersion
    ) {
        return "renderer build mismatch (service=$actualServiceVersion, app=$actualAppVersion)"
    }
    if (!status.optBoolean("rendererReady", false) || status.optInt("ledCount", 0) <= 0) {
        return "renderer engine is not ready"
    }
    return null
}

internal enum class AdbPushSafety {
    TARGETED_CURRENT,
    BROADCAST_DISABLED,
    SANITIZED_DISABLED,
}

internal data class AdbPushDecision(val json: String, val safety: AdbPushSafety)

/** Exact binder-generation identity delivered only after that user-service process has died. */
internal data class ShizukuServiceExit(
    val connectionGeneration: Long,
    val status: HelperStatus,
)

/**
 * A visible file-bridge document is safe only when addressed to one live, current helper instance.
 * Unknown, malformed and heartbeat-expired identities receive a minimal unscoped idle instead.
 */
internal fun safeAdbPush(json: String, status: HelperStatus): AdbPushDecision {
    val currentInstance = status.owner == "adb" && status.uid == 2_000 && status.alive &&
        status.identityResolved && status.rendererReady &&
        Bridge.BridgeStatusCache.validInstanceId(status.rendererInstanceId) &&
        !status.rendererStale && !status.blackClearUnreleasedFatal
    if (currentInstance) {
        return AdbPushDecision(
            Bridge.targetRenderer(json, status.rendererInstanceId),
            AdbPushSafety.TARGETED_CURRENT,
        )
    }

    val parsed = runCatching { JSONObject(json) }.getOrNull()
    val explicitlyDisabled = parsed?.has("enabled") == true &&
        !parsed.optBoolean("enabled", true) &&
        !parsed.optBoolean("privacyOutputEnabled", false)
    if (explicitlyDisabled) {
        // Deliberately unscoped: every legacy/duplicate bridge renderer must stand down.
        parsed.remove("bridgeRendererInstanceId")
        return AdbPushDecision(parsed.toString(), AdbPushSafety.BROADCAST_DISABLED)
    }

    val revision = parsed?.optLong("stateRevision", 0L)?.coerceAtLeast(0L) ?: 0L
    return AdbPushDecision(
        Bridge.incompatibleRendererSafeIdleJson(revision),
        AdbPushSafety.SANITIZED_DISABLED,
    )
}

/** How the privileged renderer is reached. */
enum class Transport(@StringRes val labelRes: Int) {
    /** Root is automatic; otherwise prefer Shizuku and fall back to an adb-started helper. */
    AUTO(R.string.transport_auto),
    SHIZUKU(R.string.transport_shizuku),
    ADB(R.string.transport_adb),
    ROOT(R.string.transport_root),
}

/** A privileged renderer the app can push state to. */
interface Backend {
    val transport: Transport
    fun push(json: String)
    fun status(): HelperStatus

    /**
     * [status] for the hot paths (every push and the UI poll): may answer from a read made a moment
     * ago instead of reading again on the main thread (finding 6). Lifecycle fences use [status].
     */
    fun cachedStatus(): HelperStatus = status()
}

/**
 * Talks to the adb-started [com.hilight.core.AdbHelper] through the two JSON files.
 *
 * The app must own the directory and both files: on external storage a file keeps its creator's UID,
 * and a file the shell created is unreadable here.
 */
class AdbBackend(private val ctx: Context) : Backend {

    override val transport = Transport.ADB

    override fun push(json: String) {
        Bridge.writeState(ctx, safeAdbPush(json, status()).json)
    }

    override fun status(): HelperStatus = own(Bridge.readStatus(ctx))

    override fun cachedStatus(): HelperStatus =
        own(Bridge.readStatus(ctx, Bridge.STATUS_REUSE_MS))

    private fun own(status: HelperStatus): HelperStatus =
        if (!status.alive || status.owner == "adb") status
        else HelperStatus(alive = false, owner = "adb")
}

/**
 * Runs a blocking call on [executor] and waits at most [timeoutMs] from the call's start for it.
 *
 * A caller that arrives while a call for the same [key][run] is still running shares that call: it
 * waits for the same answer up to the same deadline (finding 1). Reporting it late at once made a
 * status poll that overlapped the background prefetch look like an unresolved renderer, and Store
 * then turned a healthy renderer dark. Once a call has run past its deadline it is stuck, and every
 * caller is told at once, so a stuck binder costs one timeout rather than one per poll. A call for a
 * different key (a rebound service) is never held up by an old stuck one; [executor] must be able
 * to run them side by side.
 */
internal class BoundedCall<T>(
    private val executor: ExecutorService,
    private val timeoutMs: Long,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var inFlight: Future<T>? = null
    private var inFlightKey: Any? = null
    private var inFlightDeadlineNs = 0L

    /** The call's outcome, or null when it didn't finish in time. */
    fun run(key: Any? = null, block: () -> T): Result<T>? {
        val (future, deadlineNs) = startOrJoin(key, block) ?: return null
        return try {
            val waitNs = (deadlineNs - nanoTime()).coerceAtLeast(0L)
            Result.success(future.get(waitNs, TimeUnit.NANOSECONDS))
        } catch (_: TimeoutException) {
            null
        } catch (e: ExecutionException) {
            Result.failure(e.cause ?: e)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    /** Starts a call for [key] unless one is already running, without waiting for it. */
    fun launch(key: Any?, block: () -> T) {
        startOrJoin(key, block)
    }

    /** True while a call for [key] has run past its deadline without finishing. */
    fun isStuck(key: Any?): Boolean = synchronized(this) {
        inFlightKey == key && inFlight?.isDone == false && nanoTime() - inFlightDeadlineNs >= 0
    }

    private fun startOrJoin(key: Any?, block: () -> T): Pair<Future<T>, Long>? =
        synchronized(this) {
            val current = inFlight
            if (current != null && !current.isDone && inFlightKey == key) {
                if (nanoTime() - inFlightDeadlineNs >= 0) return null
                return current to inFlightDeadlineNs
            }
            val started = executor.submit(Callable(block))
            inFlight = started
            inFlightKey = key
            inFlightDeadlineNs = nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            started to inFlightDeadlineNs
        }
}

/**
 * Talks to [HiLightUserService], which Shizuku launches into a shell-UID process.
 *
 * Shizuku itself is started once per boot by the user, either from on-device wireless debugging (no
 * computer needed) or from adb.
 */
/** The Shizuku renderer's status answer as a [HelperStatus]; [binderAlive] from the binder. */
internal fun shizukuHelperStatusFromJson(o: JSONObject, binderAlive: Boolean): HelperStatus =
    runCatching {
        HelperStatus(
            alive = binderAlive,
            identityResolved = isCompleteShizukuRendererStatus(o),
            ageMs = 0,
            pid = o.optInt("pid", -1),
            uid = o.optInt("uid", -1),
            owner = "shizuku",
            ledCount = o.optInt("ledCount", 0),
            sessionOpen = o.optBoolean("session", false),
            blackClearPending = o.optBoolean("blackClearPending", false),
            blackClearTerminal = o.optBoolean("blackClearTerminal", false),
            blackClearResult = o.optString("blackClearResult", "not_requested"),
            blackClearAttemptResult = o.optString(
                "blackClearAttemptResult",
                "not_requested",
            ),
            blackClearStage = o.optString("blackClearStage", "idle"),
            blackClearTimestampElapsedMs = o.optLong("blackClearTimestampElapsedMs", 0),
            blackClearCycleId = o.optLong("blackClearCycleId", 0),
            blackClearCycleSource = o.optString("blackClearCycleSource", "automatic"),
            blackClearAttemptsUsed = o.optInt("blackClearAttemptsUsed", 0),
            blackClearAttemptsRemaining = o.optInt("blackClearAttemptsRemaining", 0),
            blackClearStopAttemptAvailable = o.optBoolean(
                "blackClearStopAttemptAvailable",
                false,
            ),
            blackClearCloseFailures = o.optInt("blackClearCloseFailures", 0),
            blackClearUnreleasedFatal = o.optBoolean(
                "blackClearUnreleasedFatal",
                false,
            ),
            lightMinUpdatePeriodMs = o.optLong("lightMinUpdatePeriodMs", 0),
            blackClearStrategy = o.optString("blackClearStrategy", "unknown"),
            blackClearStrategyVersion = o.optInt("blackClearStrategyVersion", 0),
            rendererVersionCode = o.optInt("rendererVersionCode", -1),
            rendererVersionName = o.optString("rendererVersionName", ""),
            rendererContractVersion = o.optInt("rendererContractVersion", -1),
            rendererImplementationRevision = o.optInt("rendererImplementationRevision", -1),
            rendererStatusSchemaVersion = o.optInt(
                "rendererStatusSchemaVersion",
                o.optInt("version", -1),
            ),
            rendererClearAlgorithmVersion = o.optInt("rendererClearAlgorithmVersion", -1),
            rendererServiceVersion = o.optInt("rendererServiceVersion", -1),
            rendererReady = o.optBoolean("rendererReady", false),
            mode = o.optString("mode", "-"),
            ambientRemainingMs = o.optLong("ambientRemainingMs", 0),
            ambientHeld = o.optBoolean("ambientHeld", false),
            resting = o.optBoolean("resting", false),
            dutyPct = o.optInt("dutyPct", 0),
            appliedStateRevision = o.optLong("appliedStateRevision", 0),
            receivedStateRevision = o.optLong(
                "receivedStateRevision",
                o.optLong("appliedStateRevision", 0),
            ),
            settledStateRevision = o.optLong("settledStateRevision", 0),
            releasedStateRevision = o.optLong("releasedStateRevision", 0),
            lastSeenManualBlackClearRequestId = o.optLong(
                "lastSeenManualBlackClearRequestId",
                0,
            ),
            lastAcceptedManualBlackClearRequestId = o.optLong(
                "lastAcceptedManualBlackClearRequestId",
                0,
            ),
            privacyObserverEnabled = o.optBoolean("privacyObserverEnabled", false),
            privacyObserverState = o.optString("privacyObserverState", "stopped"),
            privacyPhase = o.optString("privacyPhase", "inactive"),
        )
    }.getOrDefault(
        HelperStatus(alive = binderAlive, identityResolved = false, owner = "shizuku"),
    )

class ShizukuBackend(private val ctx: Context) : Backend {

    enum class State { NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, CONNECTING, CONNECTED, FAILED }

    override val transport = Transport.SHIZUKU

    private val _state = MutableStateFlow(State.NOT_RUNNING)
    val state: StateFlow<State> = _state.asStateFlow()
    private val main = Handler(Looper.getMainLooper())
    private val reconnect = ShizukuReconnectQueue { main.post(it) }

    // Volatile: prefetchStatus reads these two from a background thread; only main writes them.
    @Volatile private var service: IHiLightService? = null
    /** Raw text from a failure. Comes from the framework, so it is not translated. */
    private var lastError: String? = null

    /** Our own explanation of a failure, when we have one to give. */
    @StringRes
    private var lastErrorRes: Int? = null

    /** Latest staged document; Store explicitly decides when ownership makes replay safe. */
    private var pending: String? = null

    /** One automatic remove/rebind is allowed before an incompatible renderer fails closed. */
    private var compatibilityRebindAttempted = false
    private var awaitingCompatibilityDisconnect = false
    private var rebindAfterCompatibilityDisconnect = false

    /** A create-capable bind is issued at most once, and only after a no-create peek proved absent. */
    private var connectionAttemptActive = false
    private var peekAwaitingCallback = false
    private var peekRetryAttempted = false
    private var peekReportedExisting = false
    private var createBindIssued = false

    /** An explicit disconnect request wins over every late peek/create callback. */
    private var startupRemovalPending = false

    /** Reject callbacks from a removed connection epoch until a new bind intent starts a peek. */
    private var connectionRemovalTombstone = false

    /** Normal unbind/manager-death cleanup also waits for exact service-binder death. */
    private var normalExitPending = false
    private var managerDeathExitPending = false

    /**
     * ServiceConnection disconnect callbacks do not identify which binder disconnected. Track each
     * process directly so a late callback from renderer A can never be mistaken for renderer B.
     */
    private var nextConnectionGeneration = 0L
    private val binderGenerations = LinkedHashMap<IBinder, Long>()
    private val binderDeathRecipients = LinkedHashMap<IBinder, IBinder.DeathRecipient>()
    private val confirmedDeadBinders = HashSet<IBinder>()
    private val directDestroyBinders = HashSet<IBinder>()
    private val directDestroyAttempts = HashMap<IBinder, Int>()
    private val quarantinedServices = LinkedHashMap<IBinder, IHiLightService>()
    private var untrackableCandidatePresent = false

    /** A partial status cannot erase the last complete sample for the same exact binder. */
    private var lastCompleteStatusBinder: IBinder? = null
    private var lastCompleteStatus: JSONObject? = null

    /**
     * Status polling runs on the main thread, and a renderer settling a black clear answers only
     * after its engine lock frees. Reading off-thread with a bound keeps a slow or stuck renderer
     * from freezing the app.
     */
    private val statusThreads = Executors.newCachedThreadPool { r ->
        Thread(r, "hilight-shizuku-status").apply { isDaemon = true }
    }
    private val statusRead = BoundedCall<String>(statusThreads, STATUS_READ_TIMEOUT_MS)
    private val connectCheck = BoundedCall<String>(statusThreads, CONNECT_CHECK_TIMEOUT_MS)

    /**
     * A rejected daemon may still own a visible framework session until its binder is confirmed
     * disconnected. Keep both the binder and its last status so FAILED cannot be mistaken for safe
     * fallback availability.
     */
    @Volatile private var incompatibleService: IHiLightService? = null
    private var incompatibleStatus: JSONObject? = null
    private val _unresolvedIncompatibleRenderer = MutableStateFlow(false)
    val unresolvedIncompatibleRenderer: StateFlow<Boolean> =
        _unresolvedIncompatibleRenderer.asStateFlow()

    private var releaseTerminationBinder: IBinder? = null
    private var releaseTerminationCallback: ((Boolean) -> Unit)? = null
    private val releaseTerminationWaiters = ArrayList<(Boolean) -> Unit>()
    private val releaseTerminationTimeout = Runnable {
        if (releaseTerminationBinder == null) return@Runnable
        failReleasedServiceTermination("user-service exit was not confirmed before timeout")
    }

    private val compatibilityRemovalTimeout = Runnable {
        if (!awaitingCompatibilityDisconnect) return@Runnable
        awaitingCompatibilityDisconnect = false
        _state.value = State.FAILED
        (service ?: incompatibleService)?.let { requestDirectDestroy(it) }
        Log.w(
            TAG,
            "user service did not disconnect before timeout; direct destroy requested and " +
                "fallback remains blocked",
        )
        onAvailabilityChanged?.invoke()
    }

    private val peekCallbackTimeout = Runnable {
        if (!connectionAttemptActive || !peekAwaitingCallback) return@Runnable
        if (!peekRetryAttempted) {
            // Shizuku stores ServiceConnection callbacks in a HashSet. A second peek with this same
            // object requests the callback again without registering it twice or creating service.
            peekRetryAttempted = true
            performPeek(retry = true)
        } else {
            fenceUnknownConnection("existing user service did not deliver its binder after two peeks")
        }
    }

    private val startupCallbackTimeout = Runnable {
        if (!connectionAttemptActive || !createBindIssued) return@Runnable
        fenceUnknownConnection("created user service did not deliver its binder")
    }

    /**
     * Called whenever availability changes in either direction.
     *
     * On connect: a fresh user service holds no state, so the current look has to be pushed at once
     * or the LEDs stay dark until the user touches a control. On loss: the store needs to re-push
     * through whatever transport is left, for the same reason.
     */
    var onAvailabilityChanged: (() -> Unit)? = null

    /**
     * Invoked once after the exact tracked service binder dies for normal unbind/removal or a
     * timed-out handoff. The generation and retained status let Store reject a delayed exit from an
     * older renderer. Successful release/fatal handoffs use only their existing per-call callback.
     */
    internal var onConfirmedServiceExit: ((ShizukuServiceExit) -> Unit)? = null

    private val expectedServiceVersion =
        RendererContract.shizukuServiceVersion(BuildConfig.VERSION_CODE)

    private val args = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, HiLightUserService::class.java.name)
    )
        .daemon(true)                       // survive the app process going away
        .processNameSuffix("hilight")
        .debuggable(BuildConfig.DEBUG)
        .version(expectedServiceVersion)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) {
                lastErrorRes = R.string.shizuku_error_dead_binder
                fenceUnknownConnection("Shizuku delivered a null user-service binder")
                return
            }
            val callbackBelongedToAttempt = connectionAttemptActive || peekAwaitingCallback ||
                createBindIssued || peekReportedExisting
            cancelConnectionTimeouts()
            connectionAttemptActive = false
            peekAwaitingCallback = false

            val candidate = IHiLightService.Stub.asInterface(binder)
            if (trackServiceBinder(candidate) == null) {
                fenceUntrackableCandidate(candidate)
                return
            }
            if (releaseTerminationBinder != null) {
                if (releaseTerminationBinder == binder) return
                _state.value = State.FAILED
                Log.w(TAG, "renderer connected while prior service exit was unresolved")
                quarantineUnexpectedCandidate(candidate)
                return
            }
            service?.let { current ->
                if (current.asBinder() == binder) return
                _state.value = State.FAILED
                Log.w(TAG, "second renderer connected while current renderer still owns output")
                quarantineUnexpectedCandidate(candidate)
                return
            }
            incompatibleService?.let { fenced ->
                if (fenced.asBinder() == binder) return
                _state.value = State.FAILED
                Log.w(TAG, "new user service arrived before fenced binder died")
                quarantineUnexpectedCandidate(candidate)
                return
            }
            if (shouldRemoveLateShizukuCandidate(
                    disconnectRequested = startupRemovalPending || connectionRemovalTombstone,
                    ownershipFenced = _unresolvedIncompatibleRenderer.value,
                    expectedPeekOrCreateCallback = callbackBelongedToAttempt,
                )
            ) {
                // A queued callback cannot undo Disconnect or resolve an unrelated binder-less fence.
                retainCandidateForRemoval(
                    candidate,
                    rebindAfterExit = false,
                    normalExit = startupRemovalPending,
                )
                return
            }
            if (!binder.pingBinder()) {
                // pingBinder=false is not exit proof. Keep this identity fenced until its own
                // DeathRecipient fires; a generic ServiceConnection callback is binder-ambiguous.
                lastErrorRes = R.string.shizuku_error_dead_binder
                retainCandidateForRemoval(candidate, rebindAfterExit = true)
                return
            }
            val check = checkRenderer(candidate)
            if (check.failure != null || check.status == null) {
                rejectIncompatibleRenderer(
                    candidate,
                    check.status,
                    check.failure ?: "renderer identity unavailable",
                )
                return
            }

            service = candidate
            incompatibleService = null
            incompatibleStatus = null
            _unresolvedIncompatibleRenderer.value = false
            rebindAfterCompatibilityDisconnect = false
            awaitingCompatibilityDisconnect = false
            main.removeCallbacks(compatibilityRemovalTimeout)
            normalExitPending = false
            managerDeathExitPending = false
            startupRemovalPending = false
            compatibilityRebindAttempted = false
            clearConnectionAttemptState()
            lastCompleteStatusBinder = binder
            lastCompleteStatus = JSONObject(check.status.toString())
            lastError = null
            lastErrorRes = null
            _state.value = State.CONNECTED
            val rendererStatus = check.status
            val rendererBuild = rendererStatus.optInt("rendererVersionCode", -1)
            val rendererName = rendererStatus.optString("rendererVersionName", "")
            val buildLabel = if (rendererBuild >= 0) "$rendererName ($rendererBuild)" else "unknown"
            Log.i(
                TAG,
                "user service connected, ${rendererStatus.optInt("ledCount", -1)} LEDs, " +
                    "renderer build=$buildLabel, app build=${BuildConfig.VERSION_NAME} " +
                    "(${BuildConfig.VERSION_CODE}), renderer service=$expectedServiceVersion",
            )
            // Store replays only after fencing and terminating any previous renderer. Replaying the
            // cached visible document here would race that ownership handoff.
            onAvailabilityChanged?.invoke()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // Shizuku does not include the disconnected binder in this callback. It is useful only
            // as an advisory signal; exact process-death authority comes from each binder's own
            // DeathRecipient, otherwise renderer B could accidentally release renderer A's fence.
            Log.d(TAG, "user-service connection reported disconnect; awaiting exact binder death")
        }
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            if (grantResult == PackageManager.PERMISSION_GRANTED) bind() else {
                _state.value = State.NEEDS_PERMISSION
            }
        }

    init {
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            handleManagerBinderDeath()
        }
        refresh()
    }

    fun isInstalled(): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    }.getOrDefault(false)

    /**
     * The user's Retry. Also clears a fence that holds no renderer (N-2): every other path returns
     * early while fenced, so before this only restarting the app could clear it.
     */
    fun retry() {
        val unbound = canRepeekUnboundShizukuFence(
            fenced = _unresolvedIncompatibleRenderer.value,
            rendererTracked = service != null || incompatibleService != null ||
                releaseTerminationBinder != null || quarantinedServices.isNotEmpty() ||
                untrackableCandidatePresent,
            attemptOrExitInFlight = connectionAttemptActive || awaitingCompatibilityDisconnect ||
                normalExitPending || managerDeathExitPending || startupRemovalPending,
        )
        if (unbound && runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            // An existing service answers through the connection callback, which removes it as an
            // unexpected candidate while the fence stays up. Only proven absence clears it here.
            val peek = runCatching { Shizuku.peekUserService(args, connection) }.getOrNull()
            if (peek != null && peek < 0) {
                Log.i(TAG, "no Shizuku renderer exists; clearing the unbound ownership fence")
                _unresolvedIncompatibleRenderer.value = false
                lastError = null
                lastErrorRes = null
                _state.value = State.NOT_RUNNING
                onAvailabilityChanged?.invoke()
            }
        }
        refresh()
    }

    /** Re-evaluates availability, and connects when it can be done without user interaction. */
    fun refresh() {
        if (_unresolvedIncompatibleRenderer.value || releaseTerminationBinder != null) return
        service?.let { current ->
            // A complete status answer in the last second already proves the binder answers; the
            // poll's refresh then skips another transaction on main (review 3 #9).
            val binder = current.asBinder()
            // A background ping in that second counts the same way (review 3 #9, still open in review 4).
            if ((answeredRecently(binder) || pingedRecently(binder)) && binder.isBinderAlive ||
                binder.pingBinder()
            ) return
            // A failed ping is not a confirmed process exit. Preserve the binder as an ownership
            // fence and remove it before attempting any replacement.
            service = null
            incompatibleService = current
            incompatibleStatus = lastCompleteStatus.takeIf {
                lastCompleteStatusBinder == current.asBinder()
            }
            awaitingCompatibilityDisconnect = true
            rebindAfterCompatibilityDisconnect = true
            _unresolvedIncompatibleRenderer.value = true
            _state.value = State.CONNECTING
            onAvailabilityChanged?.invoke()
            requestTrackedRemoval(current)
            return
        }
        if (connectionAttemptActive || _state.value == State.CONNECTING) return
        if (!Shizuku.pingBinder()) {
            if (!isInstalled()) {
                _state.value = State.NOT_INSTALLED
                return
            }
            // Shizuku hands its binder to an app when that app's process starts. A Shizuku started
            // *after* this process therefore stays invisible until the app is reopened — verified on
            // device, and the reason the Setup card says so. There is no app-side pull for this:
            // ShizukuProvider.requestBinderForNonProviderProcess() only talks to the app's own
            // provider, not to the manager.
            _state.value = State.NOT_RUNNING
            return
        }
        val serverVersion = runCatching { Shizuku.getVersion() }.getOrElse {
            _state.value = State.FAILED
            lastError = it.message
            lastErrorRes = null
            return
        }
        if (serverVersion < MIN_SHIZUKU_SERVER_VERSION) {
            _state.value = State.FAILED
            lastErrorRes = R.string.shizuku_error_too_old
            return
        }
        when (shizukuPermission(Shizuku::checkSelfPermission)) {
            ShizukuPermission.GRANTED -> bind()
            ShizukuPermission.DENIED -> _state.value = State.NEEDS_PERMISSION
            ShizukuPermission.UNAVAILABLE -> markNotAttached()
        }
    }

    /**
     * Shizuku is running but refuses this process. Not CONNECTING: that would block every later
     * refresh. No ownership fence either: nothing was bound, so nothing can be left running.
     */
    private fun markNotAttached() {
        Log.w(TAG, "Shizuku is running but rejected this app's binder calls")
        lastError = null
        lastErrorRes = R.string.shizuku_error_not_attached
        _state.value = State.FAILED
    }

    /** Fixed-vocabulary Shizuku snapshot for copied LED diagnostics. */
    fun diagnostics(): ShizukuConnectionDiagnostics {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val version = if (alive) runCatching { Shizuku.getVersion() }.getOrDefault(-1) else -1
        val permission = if (alive && version >= MIN_SHIZUKU_SERVER_VERSION) {
            shizukuPermission(Shizuku::checkSelfPermission).name.lowercase(Locale.ROOT)
        } else {
            "unknown"
        }
        return ShizukuConnectionDiagnostics(
            state = _state.value,
            installed = isInstalled(),
            managerAlive = alive,
            serverVersion = version,
            permission = permission,
            fenced = _unresolvedIncompatibleRenderer.value,
            error = shizukuErrorCode(lastErrorRes),
        )
    }

    /** Asks Shizuku for access; the user confirms in Shizuku's own dialog. */
    fun requestPermission() {
        if (_unresolvedIncompatibleRenderer.value || releaseTerminationBinder != null) return
        if (!Shizuku.pingBinder()) {
            refresh()
            return
        }
        if (runCatching { Shizuku.getVersion() }.getOrDefault(-1) <
            MIN_SHIZUKU_SERVER_VERSION
        ) {
            _state.value = State.FAILED
            lastErrorRes = R.string.shizuku_error_too_old
            return
        }
        when (shizukuPermission(Shizuku::checkSelfPermission)) {
            ShizukuPermission.GRANTED -> bind()
            ShizukuPermission.DENIED -> runCatching { Shizuku.requestPermission(PERMISSION_REQUEST) }
                .onFailure { markNotAttached() }
            ShizukuPermission.UNAVAILABLE -> markNotAttached()
        }
    }

    private fun bind() {
        if (_unresolvedIncompatibleRenderer.value || releaseTerminationBinder != null) return
        if (connectionAttemptActive || _state.value == State.CONNECTED) return
        beginConnectionAttempt(keepOwnershipFence = false)
    }

    /** Every create-capable bind is preceded by a no-create peek using this same connection. */
    private fun beginConnectionAttempt(keepOwnershipFence: Boolean) {
        reconnect.cancel()
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            if (keepOwnershipFence) {
                fenceUnknownConnection("Shizuku manager unavailable before replacement peek")
            } else {
                _state.value = State.NOT_RUNNING
            }
            return
        }
        if (runCatching { Shizuku.getVersion() }.getOrDefault(-1) <
            MIN_SHIZUKU_SERVER_VERSION
        ) {
            if (keepOwnershipFence) _unresolvedIncompatibleRenderer.value = true
            _state.value = State.FAILED
            lastErrorRes = R.string.shizuku_error_too_old
            return
        }
        cancelConnectionTimeouts()
        connectionAttemptActive = true
        peekAwaitingCallback = false
        peekRetryAttempted = false
        peekReportedExisting = false
        createBindIssued = false
        startupRemovalPending = false
        connectionRemovalTombstone = false
        if (!keepOwnershipFence) _unresolvedIncompatibleRenderer.value = false
        _state.value = State.CONNECTING
        performPeek(retry = false)
    }

    private fun performPeek(retry: Boolean) {
        if (!connectionAttemptActive) return
        peekAwaitingCallback = true
        main.removeCallbacks(peekCallbackTimeout)
        val result = runCatching { Shizuku.peekUserService(args, connection) }.getOrElse {
            fenceUnknownConnection("peekUserService failed: ${it.javaClass.simpleName}")
            return
        }
        // The framework may deliver an existing binder inline before peekUserService returns.
        if (!connectionAttemptActive) return
        when (shizukuPeekAction(result, peekReportedExisting, retry)) {
            ShizukuPeekAction.CREATE_ONCE -> {
                peekAwaitingCallback = false
                issueSingleCreateBind()
            }
            ShizukuPeekAction.FENCE -> {
                peekAwaitingCallback = false
                // If a prior peek saw a process, later absence without its actual disconnect
                // callback is not authority to create a replacement.
                fenceUnknownConnection("peek result changed before disconnect was confirmed")
            }
            ShizukuPeekAction.WAIT_FOR_CALLBACK -> {
                peekReportedExisting = true
                main.postDelayed(peekCallbackTimeout, PEEK_CALLBACK_TIMEOUT_MS)
            }
        }
    }

    private fun issueSingleCreateBind() {
        if (!connectionAttemptActive || createBindIssued) return
        createBindIssued = true
        main.removeCallbacks(peekCallbackTimeout)
        val result = runCatching { Shizuku.bindUserService(args, connection) }
        if (result.isFailure) {
            // A RemoteException can happen after the manager accepted the create request. Keep the
            // route fenced instead of assuming there is no service process.
            fenceUnknownConnection(
                "bindUserService failed: ${result.exceptionOrNull()?.javaClass?.simpleName}",
            )
            return
        }
        // A newly created service may likewise connect before bindUserService returns.
        if (!connectionAttemptActive) return
        main.postDelayed(startupCallbackTimeout, STARTUP_CALLBACK_TIMEOUT_MS)
    }

    private fun fenceUnknownConnection(reason: String) {
        reconnect.cancel()
        cancelConnectionTimeouts()
        connectionAttemptActive = false
        peekAwaitingCallback = false
        _unresolvedIncompatibleRenderer.value = true
        _state.value = State.FAILED
        lastError = reason
        lastErrorRes = null
        Log.w(TAG, "$reason; fallback remains blocked")
        onAvailabilityChanged?.invoke()
    }

    private fun cancelConnectionTimeouts() {
        main.removeCallbacks(peekCallbackTimeout)
        main.removeCallbacks(startupCallbackTimeout)
    }

    private fun clearConnectionAttemptState() {
        connectionAttemptActive = false
        peekAwaitingCallback = false
        peekRetryAttempted = false
        peekReportedExisting = false
        createBindIssued = false
    }

    /** Stable identity Store records alongside a Shizuku source before beginning a handoff. */
    /** True while any renderer of [generation] is still tracked (not yet proved dead). */
    fun isTrackingGeneration(generation: Long): Boolean = binderGenerations.containsValue(generation)

    fun currentConnectionGeneration(): Long {
        val binder = service?.asBinder() ?: incompatibleService?.asBinder()
            ?: releaseTerminationBinder ?: return 0L
        return binderGenerations[binder] ?: 0L
    }

    private fun trackServiceBinder(candidate: IHiLightService): Long? {
        val binder = candidate.asBinder()
        binderGenerations[binder]?.let { return it }

        val generation = ++nextConnectionGeneration
        val recipient = IBinder.DeathRecipient {
            main.post { handleExactServiceBinderDeath(binder) }
        }
        binderGenerations[binder] = generation
        binderDeathRecipients[binder] = recipient
        confirmedDeadBinders.remove(binder)
        try {
            binder.linkToDeath(recipient, 0)
        } catch (_: RemoteException) {
            // linkToDeath reports RemoteException only when the exact binder is already dead.
            main.post { handleExactServiceBinderDeath(binder) }
        } catch (t: Throwable) {
            // Without a binder-specific death signal the route must remain fenced; a generic
            // ServiceConnection disconnect cannot identify this process.
            Log.e(TAG, "could not track exact user-service binder death", t)
            binderDeathRecipients.remove(binder)
            binderGenerations.remove(binder)
            confirmedDeadBinders.remove(binder)
            directDestroyBinders.remove(binder)
            directDestroyAttempts.remove(binder)
            return null
        }
        return generation
    }

    /** A non-dead binder that cannot install DeathRecipient can never authorize fallback. */
    private fun fenceUntrackableCandidate(candidate: IHiLightService) {
        val rawStatus = runCatching { JSONObject(candidate.status()) }.getOrNull()
        untrackableCandidatePresent = true
        connectionRemovalTombstone = true
        if (service == null && incompatibleService == null && releaseTerminationBinder == null) {
            incompatibleService = candidate
            incompatibleStatus = rawStatus?.let { JSONObject(it.toString()) }
        }
        _unresolvedIncompatibleRenderer.value = true
        _state.value = State.FAILED
        lastError = "could not track exact user-service binder death"
        lastErrorRes = null
        pushSafeIdleTo(candidate, rawStatus)
        onAvailabilityChanged?.invoke()
        Thread({
            runCatching { candidate.destroy() }.onFailure {
                Log.w(TAG, "untrackable user-service direct destroy failed", it)
            }
        }, "hilight-shizuku-untrackable-destroy").apply { isDaemon = true }.start()
    }

    private fun handleExactServiceBinderDeath(binder: IBinder) {
        if (!confirmedDeadBinders.add(binder)) return
        directDestroyBinders.remove(binder)

        if (quarantinedServices.remove(binder) != null) {
            clearBinderTracking(binder)
            if (!maybeCompleteExactServiceExit()) restoreActiveServiceAfterQuarantine()
            return
        }
        maybeCompleteExactServiceExit()
    }

    /** Completes only when the primary and every unexpected candidate are proved dead. */
    private fun maybeCompleteExactServiceExit(): Boolean {
        val primary = releaseTerminationBinder ?: incompatibleService?.asBinder()
            ?: service?.asBinder() ?: return false
        if (untrackableCandidatePresent) return false
        if (!canCompleteTrackedShizukuExit(
                primary,
                confirmedDeadBinders,
                quarantinedServices.keys,
            )
        ) return false

        val exit = exactExitFor(primary)
        if (releaseTerminationBinder == primary) {
            completeReleasedServiceTermination(exit)
        } else {
            completeNormalServiceExit(primary, exit)
        }
        return true
    }

    /** Brings back a primary that outlived a quarantine (review 5 #3). */
    private val primaryRestore = PrimaryRestoreRecheck<IBinder>(
        onMain = { delayMs, task -> main.postDelayed(task, delayMs) },
        offMain = { task -> statusThreads.execute(task) },
    )

    /**
     * A stayed compatible and live while unexpected B was destroyed; restore A only after B dies.
     * The liveness ping runs off main and a failed one is retried, never taken as A's exit; A is
     * restored only if, at that moment, it is still the same tracked primary with nothing else in
     * the way (review 5 #3).
     */
    private fun restoreActiveServiceAfterQuarantine() {
        val binder = service?.asBinder() ?: return
        val generation = binderGenerations[binder] ?: return
        val eligible = {
            quarantinedServices.isEmpty() && !untrackableCandidatePresent &&
                releaseTerminationBinder == null && incompatibleService == null &&
                !startupRemovalPending && !connectionRemovalTombstone &&
                service?.asBinder() == binder && binder !in confirmedDeadBinders &&
                binderGenerations[binder] == generation
        }
        if (!eligible()) return
        primaryRestore.begin(
            key = binder,
            generation = generation,
            ping = { binder.pingBinder() },
            eligible = eligible,
        ) {
            _unresolvedIncompatibleRenderer.value = false
            _state.value = State.CONNECTED
            onAvailabilityChanged?.invoke()
        }
    }

    private fun exactExitFor(binder: IBinder): ShizukuServiceExit {
        val raw = when {
            incompatibleService?.asBinder() == binder -> incompatibleStatus
            lastCompleteStatusBinder == binder -> lastCompleteStatus
            else -> null
        }
        val status = raw?.let { shizukuHelperStatusFromJson(it, binderAlive = false) }
            ?: HelperStatus(
                alive = false,
                identityResolved = false,
                owner = "shizuku",
            )
        return ShizukuServiceExit(
            connectionGeneration = binderGenerations[binder] ?: 0L,
            status = status.copy(alive = false),
        )
    }

    private fun clearBinderTracking(binder: IBinder) {
        binderDeathRecipients.remove(binder)?.let { recipient ->
            runCatching { binder.unlinkToDeath(recipient, 0) }
        }
        binderGenerations.remove(binder)
        confirmedDeadBinders.remove(binder)
        directDestroyBinders.remove(binder)
        directDestroyAttempts.remove(binder)
    }

    private data class RendererCheck(val status: JSONObject?, val failure: String?)

    /**
     * Reads and validates identity before the renderer can receive pending LED state. Bounded: a
     * renderer that cannot answer is treated like one that failed (finding 6), instead of holding
     * the main thread on its binder.
     */
    private fun checkRenderer(candidate: IHiLightService): RendererCheck {
        val binder = candidate.asBinder()
        val raw = connectCheck.run(binder, statusReadFor(candidate, binder))
            ?.getOrElse {
                return RendererCheck(null, "renderer status failed: ${it.javaClass.simpleName}")
            }
            ?: return RendererCheck(null, "renderer status timed out")
        val status = runCatching { JSONObject(raw) }.getOrElse {
            return RendererCheck(null, "renderer status was not valid JSON")
        }
        val failure = shizukuRendererCompatibilityFailure(
            status,
            expectedServiceVersion,
            BuildConfig.VERSION_CODE,
        )
        return RendererCheck(status, failure)
    }

    private fun rejectIncompatibleRenderer(
        candidate: IHiLightService,
        status: JSONObject?,
        reason: String,
    ) {
        cancelConnectionTimeouts()
        connectionAttemptActive = false
        service = null
        incompatibleService = candidate
        incompatibleStatus = status?.let { JSONObject(it.toString()) }
        if (lastCompleteStatusBinder != candidate.asBinder()) clearLastCompleteStatus()
        _unresolvedIncompatibleRenderer.value = true
        lastError = null
        lastErrorRes = R.string.shizuku_error_renderer_incompatible
        rebindAfterCompatibilityDisconnect = !compatibilityRebindAttempted
        if (rebindAfterCompatibilityDisconnect) compatibilityRebindAttempted = true
        awaitingCompatibilityDisconnect = true
        _state.value = State.CONNECTING
        Log.w(TAG, "$reason; sending safe idle and removing exact old user service")
        pushSafeIdleTo(candidate, status)
        // Fence every other transport before asking Shizuku to remove the rejected daemon.
        onAvailabilityChanged?.invoke()
        requestTrackedRemoval(candidate)
    }

    /** Retains a late/dead candidate as the sole primary fence until that exact binder dies. */
    private fun retainCandidateForRemoval(
        candidate: IHiLightService,
        rebindAfterExit: Boolean,
        normalExit: Boolean = false,
    ) {
        val binder = candidate.asBinder()
        val rawStatus = runCatching { JSONObject(candidate.status()) }.getOrNull()
        service = null
        incompatibleService = candidate
        incompatibleStatus = rawStatus?.let { JSONObject(it.toString()) }
        if (lastCompleteStatusBinder != binder) clearLastCompleteStatus()
        normalExitPending = normalExit || normalExitPending
        awaitingCompatibilityDisconnect = true
        rebindAfterCompatibilityDisconnect = rebindAfterExit && !startupRemovalPending
        _unresolvedIncompatibleRenderer.value = true
        _state.value = if (normalExitPending) State.CONNECTING else State.FAILED
        pushSafeIdleTo(candidate, rawStatus)
        onAvailabilityChanged?.invoke()
        requestTrackedRemoval(candidate)
    }

    fun unbind() {
        val cancelledExitReconnect = reconnect.cancel()
        if (releaseTerminationBinder != null) return
        connectionRemovalTombstone = true
        if (cancelledExitReconnect && !connectionAttemptActive && !peekAwaitingCallback &&
            !peekReportedExisting && !createBindIssued && service == null &&
            incompatibleService == null && quarantinedServices.isEmpty() &&
            !untrackableCandidatePresent
        ) {
            // Only exact exit schedules a reconnect. No new peek/create has begun, so cancelling
            // that intent must not turn its temporary replacement fence into unknown ownership.
            _unresolvedIncompatibleRenderer.value = false
            _state.value = State.NOT_RUNNING
            onAvailabilityChanged?.invoke()
            return
        }
        val fenced = incompatibleService
        if (fenced != null) {
            startupRemovalPending = true
            rebindAfterCompatibilityDisconnect = false
            normalExitPending = true
            awaitingCompatibilityDisconnect = true
            _unresolvedIncompatibleRenderer.value = true
            _state.value = State.CONNECTING
            requestTrackedRemoval(fenced)
            return
        }
        val current = service
        if (current != null) {
            startupRemovalPending = true
            service = null
            incompatibleService = current
            incompatibleStatus = lastCompleteStatus.takeIf {
                lastCompleteStatusBinder == current.asBinder()
            }
            normalExitPending = true
            awaitingCompatibilityDisconnect = true
            rebindAfterCompatibilityDisconnect = false
            _unresolvedIncompatibleRenderer.value = true
            _state.value = State.CONNECTING
            pushSafeIdleTo(current, incompatibleStatus)
            onAvailabilityChanged?.invoke()
            requestTrackedRemoval(current)
            return
        }
        if (connectionAttemptActive || _unresolvedIncompatibleRenderer.value) {
            startupRemovalPending = true
            normalExitPending = true
            awaitingCompatibilityDisconnect = true
            fenceUnknownConnection("unbind requested while user-service startup was unresolved")
            _state.value = State.CONNECTING
            main.removeCallbacks(compatibilityRemovalTimeout)
            main.postDelayed(compatibilityRemovalTimeout, REMOVE_CONFIRM_TIMEOUT_MS)
            runCatching { Shizuku.unbindUserService(args, connection, true) }.onFailure {
                Log.w(TAG, "could not cancel unresolved user-service startup", it)
            }
            return
        }
        _state.value = State.NOT_RUNNING
    }

    private fun pushSafeIdleTo(candidate: IHiLightService, status: JSONObject?) {
        val lastRevision = maxOf(
            status?.optLong("receivedStateRevision", 0L) ?: 0L,
            status?.optLong("settledStateRevision", 0L) ?: 0L,
            status?.optLong("releasedStateRevision", 0L) ?: 0L,
        )
        val revision = if (lastRevision == Long.MAX_VALUE) lastRevision else lastRevision + 1L
        val idle = Bridge.incompatibleRendererSafeIdleJson(revision)
        pending = idle
        sendState(candidate, idle) {
            Log.w(TAG, "best-effort safe idle push failed", it)
        }
    }

    private fun requestTrackedRemoval(candidate: IHiLightService) {
        main.removeCallbacks(compatibilityRemovalTimeout)
        main.postDelayed(compatibilityRemovalTimeout, REMOVE_CONFIRM_TIMEOUT_MS)
        val managerAvailable = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (managerAvailable) {
            val result = runCatching { Shizuku.unbindUserService(args, connection, true) }
            if (result.isSuccess) return
            Log.w(TAG, "removeUserService failed; trying direct binder destroy", result.exceptionOrNull())
        }
        requestDirectDestroy(candidate)
    }

    private fun requestDirectDestroy(candidate: IHiLightService) {
        val binder = candidate.asBinder()
        if (binder !in binderGenerations || binder in confirmedDeadBinders) return
        val attempts = directDestroyAttempts[binder] ?: 0
        if (attempts >= MAX_DIRECT_DESTROY_ATTEMPTS) return
        if (!directDestroyBinders.add(binder)) return
        directDestroyAttempts[binder] = attempts + 1
        Thread({
            val result = runCatching { candidate.destroy() }.onFailure {
                Log.w(TAG, "direct destroy failed; waiting for exact service-binder death", it)
            }
            main.post {
                directDestroyBinders.remove(binder)
                val stillTracked = binder in binderGenerations &&
                    binder !in confirmedDeadBinders
                if (stillTracked && directDestroyAttempts.getOrDefault(binder, 0) <
                    MAX_DIRECT_DESTROY_ATTEMPTS
                ) {
                    if (result.isFailure) {
                        Log.w(TAG, "retrying direct user-service destroy after transient failure")
                    }
                    main.postDelayed(
                        { requestDirectDestroy(candidate) },
                        DIRECT_DESTROY_RETRY_MS,
                    )
                }
            }
        }, "hilight-shizuku-destroy").apply { isDaemon = true }.start()
    }

    private fun quarantineUnexpectedCandidate(candidate: IHiLightService) {
        val binder = candidate.asBinder()
        trackServiceBinder(candidate)
        quarantinedServices[binder] = candidate
        _unresolvedIncompatibleRenderer.value = true
        _state.value = State.FAILED
        pushSafeIdleTo(candidate, null)
        onAvailabilityChanged?.invoke()
        requestDirectDestroy(candidate)
    }

    private fun handleManagerBinderDeath() {
        reconnect.cancel()
        cancelConnectionTimeouts()
        connectionAttemptActive = false

        if (releaseTerminationBinder != null) {
            _state.value = State.FAILED
            (service ?: incompatibleService)?.let { requestDirectDestroy(it) }
            return
        }

        val candidate = service ?: incompatibleService
        if (candidate != null) {
            val snapshot = if (service != null) {
                lastCompleteStatus.takeIf { lastCompleteStatusBinder == candidate.asBinder() }
            } else {
                incompatibleStatus
            }
            service = null
            incompatibleService = candidate
            incompatibleStatus = snapshot?.let { JSONObject(it.toString()) }
            managerDeathExitPending = true
            normalExitPending = false
            awaitingCompatibilityDisconnect = true
            rebindAfterCompatibilityDisconnect = false
            _unresolvedIncompatibleRenderer.value = true
            _state.value = State.FAILED
            Log.w(TAG, "Shizuku manager died; retaining and directly destroying service binder")
            pushSafeIdleTo(candidate, snapshot)
            onAvailabilityChanged?.invoke()
            main.removeCallbacks(compatibilityRemovalTimeout)
            main.postDelayed(compatibilityRemovalTimeout, REMOVE_CONFIRM_TIMEOUT_MS)
            requestDirectDestroy(candidate)
            return
        }

        if (_unresolvedIncompatibleRenderer.value || peekReportedExisting || createBindIssued) {
            fenceUnknownConnection("Shizuku manager died while service existence was unresolved")
            return
        }
        _state.value = State.NOT_RUNNING
        onAvailabilityChanged?.invoke()
    }

    private fun completeNormalServiceExit(binder: IBinder, exit: ShizukuServiceExit) {
        val shouldRebind = rebindAfterCompatibilityDisconnect && !startupRemovalPending
        val shouldRefreshManager = managerDeathExitPending &&
            !startupRemovalPending && !normalExitPending
        connectionRemovalTombstone = true
        clearConnectionAttemptState()
        main.removeCallbacks(compatibilityRemovalTimeout)
        if (service?.asBinder() == binder) service = null
        if (incompatibleService?.asBinder() == binder) {
            incompatibleService = null
            incompatibleStatus = null
        }
        if (lastCompleteStatusBinder == binder) clearLastCompleteStatus()
        clearBinderTracking(binder)
        awaitingCompatibilityDisconnect = false
        rebindAfterCompatibilityDisconnect = false
        normalExitPending = false
        managerDeathExitPending = false
        startupRemovalPending = false

        if (shouldRebind) {
            _state.value = State.CONNECTING
            _unresolvedIncompatibleRenderer.value = true
        } else {
            _unresolvedIncompatibleRenderer.value = false
            _state.value = if (lastErrorRes == R.string.shizuku_error_renderer_incompatible) {
                State.FAILED
            } else {
                State.NOT_RUNNING
            }
            compatibilityRebindAttempted = false
        }
        // Notify Store with the dead process identity even when an in-transport replacement follows.
        // The unresolved fence stays raised until that replacement itself validates as current.
        notifyConfirmedNormalExit(exit)
        if (shouldRebind || shouldRefreshManager) reconnect.schedule {
            if (startupRemovalPending || service != null || incompatibleService != null ||
                releaseTerminationBinder != null || quarantinedServices.isNotEmpty() ||
                untrackableCandidatePresent
            ) return@schedule
            // This exit set the tombstone itself; a later Disconnect cancels this queued intent.
            // Re-check manager availability after exact exit: its arrival may have been fenced.
            if (shouldRebind) beginConnectionAttempt(keepOwnershipFence = true) else refresh()
        }
    }

    private fun notifyConfirmedNormalExit(exit: ShizukuServiceExit) {
        val callback = onConfirmedServiceExit
        if (callback != null) callback(exit) else onAvailabilityChanged?.invoke()
    }

    private fun clearLastCompleteStatus() {
        lastCompleteStatusBinder = null
        lastCompleteStatus = null
    }

    /**
     * Uses the bound shell-UID service to stop the exact release-acknowledged adb source. The RPC is
     * intentionally not a command runner: it can only identify and stop HiLight adb helpers.
     */
    fun stopReleasedAdbRenderers(
        source: HelperStatus,
        revision: Long,
        onComplete: (Boolean) -> Unit,
    ) {
        val destination = service
        if (destination == null || source.owner != "adb" || source.pid <= 0 ||
            !Bridge.BridgeStatusCache.validInstanceId(source.rendererInstanceId) ||
            !source.provesReleasedRevision(revision, source.rendererInstanceId)
        ) {
            main.post { onComplete(false) }
            return
        }
        Thread({
            val stopped = runCatching {
                destination.stopAdbRenderers(source.pid, source.rendererInstanceId)
            }.getOrDefault(false)
            if (stopped) Bridge.forgetStatusInstance(source.rendererInstanceId)
            main.post { onComplete(stopped) }
        }, "hilight-adb-exit").apply { isDaemon = true }.start()
    }

    /** Upgrade path for v1.0.8: exact legacy PID only, then RPC verifies no helper remains. */
    fun stopLegacyAdbRenderer(source: HelperStatus, onComplete: (Boolean) -> Unit) {
        val destination = service
        if (destination == null || source.owner != "adb" || source.pid <= 0 ||
            source.rendererInstanceId.isNotEmpty() || !source.rendererStale
        ) {
            main.post { onComplete(false) }
            return
        }
        Thread({
            val stopped = runCatching {
                destination.stopAdbRenderers(source.pid, "")
            }.getOrDefault(false)
            main.post { onComplete(stopped) }
        }, "hilight-legacy-adb-exit").apply { isDaemon = true }.start()
    }

    /** A heartbeat-expired identity is never absence proof; the RPC confirms exact process exit. */
    fun stopUnresponsiveAdbRenderers(source: HelperStatus, onComplete: (Boolean) -> Unit) {
        val destination = service
        val instance = source.rendererInstanceId
        if (destination == null || source.owner != "adb" || source.pid <= 0 || source.alive ||
            (instance.isNotEmpty() && !Bridge.BridgeStatusCache.validInstanceId(instance))
        ) {
            main.post { onComplete(false) }
            return
        }
        Thread({
            val stopped = runCatching {
                destination.stopAdbRenderers(source.pid, instance)
            }.getOrDefault(false)
            if (stopped && instance.isNotEmpty()) Bridge.forgetStatusInstance(instance)
            main.post { onComplete(stopped) }
        }, "hilight-unresponsive-adb-exit").apply { isDaemon = true }.start()
    }

    fun stopFatalAdbRenderers(source: HelperStatus, onComplete: (Boolean) -> Unit) {
        val destination = service
        if (destination == null || source.owner != "adb" || source.pid <= 0 ||
            !source.blackClearUnreleasedFatal ||
            !Bridge.BridgeStatusCache.validInstanceId(source.rendererInstanceId)
        ) {
            main.post { onComplete(false) }
            return
        }
        Thread({
            val stopped = runCatching {
                destination.stopAdbRenderers(source.pid, source.rendererInstanceId)
            }.getOrDefault(false)
            if (stopped) Bridge.forgetStatusInstance(source.rendererInstanceId)
            main.post { onComplete(stopped) }
        }, "hilight-fatal-adb-exit").apply { isDaemon = true }.start()
    }

    /** Removes this exact released Shizuku process and completes only after binder disconnect. */
    @Synchronized
    fun stopReleasedService(
        source: HelperStatus,
        revision: Long,
        onComplete: (Boolean) -> Unit,
    ) {
        if (releaseTerminationBinder != null) {
            val current = status()
            if (canJoinShizukuTermination(
                    callbackStillPending = releaseTerminationCallback != null,
                    source = source,
                    current = current,
                )
            ) {
                releaseTerminationWaiters += onComplete
            } else {
                main.post { onComplete(false) }
            }
            return
        }
        val current = status()
        val binder = service?.asBinder()
        if (binder == null || !binder.pingBinder() || source.owner != "shizuku" ||
            source.pid <= 0 ||
            current.pid != source.pid || !current.provesReleasedRevision(revision)
        ) {
            main.post { onComplete(false) }
            return
        }
        reconnect.cancel()
        service?.let { trackServiceBinder(it) }
        pending = null
        connectionRemovalTombstone = true
        releaseTerminationBinder = binder
        releaseTerminationCallback = onComplete
        _unresolvedIncompatibleRenderer.value = true
        _state.value = State.CONNECTING
        main.removeCallbacks(releaseTerminationTimeout)
        main.postDelayed(releaseTerminationTimeout, RELEASE_CONFIRM_TIMEOUT_MS)
        val removed = runCatching { Shizuku.unbindUserService(args, connection, true) }
        if (removed.isFailure) {
            service?.let { requestDirectDestroy(it) }
            failReleasedServiceTermination("removeUserService failed during release handoff")
        }
    }

    @Synchronized
    fun stopFatalService(source: HelperStatus, onComplete: (Boolean) -> Unit) {
        if (releaseTerminationBinder != null) {
            val current = status()
            if (canJoinShizukuTermination(
                    callbackStillPending = releaseTerminationCallback != null,
                    source = source,
                    current = current,
                )
            ) {
                releaseTerminationWaiters += onComplete
            } else {
                main.post { onComplete(false) }
            }
            return
        }
        val current = status()
        val binder = service?.asBinder()
        if (binder == null || !binder.pingBinder() || source.owner != "shizuku" ||
            source.pid <= 0 ||
            current.pid != source.pid || !current.blackClearUnreleasedFatal
        ) {
            main.post { onComplete(false) }
            return
        }
        reconnect.cancel()
        service?.let { trackServiceBinder(it) }
        pending = null
        connectionRemovalTombstone = true
        releaseTerminationBinder = binder
        releaseTerminationCallback = onComplete
        _unresolvedIncompatibleRenderer.value = true
        _state.value = State.CONNECTING
        main.removeCallbacks(releaseTerminationTimeout)
        main.postDelayed(releaseTerminationTimeout, RELEASE_CONFIRM_TIMEOUT_MS)
        val removed = runCatching { Shizuku.unbindUserService(args, connection, true) }
        if (removed.isFailure) {
            service?.let { requestDirectDestroy(it) }
            failReleasedServiceTermination("removeUserService failed during fatal handoff")
        }
    }

    @Synchronized
    private fun completeReleasedServiceTermination(exit: ShizukuServiceExit) {
        val callback = releaseTerminationCallback
        val timedOut = callback == null
        val callbacks = buildList {
            if (callback != null) add(callback)
            addAll(releaseTerminationWaiters)
        }
        val binder = releaseTerminationBinder ?: return
        main.removeCallbacks(releaseTerminationTimeout)
        releaseTerminationBinder = null
        releaseTerminationCallback = null
        releaseTerminationWaiters.clear()
        clearConnectionAttemptState()
        service = null
        incompatibleService = null
        incompatibleStatus = null
        _unresolvedIncompatibleRenderer.value = false
        clearLastCompleteStatus()
        clearBinderTracking(binder)
        startupRemovalPending = false
        connectionRemovalTombstone = true
        awaitingCompatibilityDisconnect = false
        normalExitPending = false
        managerDeathExitPending = false
        _state.value = State.NOT_RUNNING
        if (callbacks.isNotEmpty()) callbacks.forEach { it(true) }
        else if (timedOut) notifyConfirmedNormalExit(exit)
    }

    @Synchronized
    private fun failReleasedServiceTermination(reason: String) {
        val callback = releaseTerminationCallback ?: return
        val callbacks = buildList {
            add(callback)
            addAll(releaseTerminationWaiters)
        }
        main.removeCallbacks(releaseTerminationTimeout)
        // Keep the exact binder/service identity. Timeout and ping failure are not exit proof.
        releaseTerminationCallback = null
        releaseTerminationWaiters.clear()
        _state.value = State.FAILED
        Log.w(TAG, reason)
        (service ?: incompatibleService)?.let { requestDirectDestroy(it) }
        callbacks.forEach { it(false) }
    }

    /**
     * Stages and best-effort sends the strictly disabled compatibility document. Even a successful
     * Binder call is not release proof, so the unresolved ownership fence remains in place.
     */
    fun stageAndTryPushSafeIdle(json: String) {
        val safe = runCatching { JSONObject(json) }.getOrNull()?.let { o ->
            o.keys().asSequence().toSet() == setOf(
                "v",
                "stateRevision",
                "enabled",
                "arm",
                "privacyObserverEnabled",
                "privacyOutputEnabled",
            ) && o.optBoolean("enabled", true).not() &&
                o.optBoolean("arm", true).not() &&
                o.optBoolean("privacyObserverEnabled", true).not() &&
                o.optBoolean("privacyOutputEnabled", true).not()
        } == true
        if (!safe) {
            Log.e(TAG, "refusing non-idle state for incompatible renderer")
            return
        }
        pending = json
        if (!_unresolvedIncompatibleRenderer.value) return
        // Every tracked renderer that may still hold output goes dark: the rejected one, and a
        // live primary whose ownership is fenced only because an unexpected second service
        // appeared (review 4 #2). Quarantined candidates got their own idle when they arrived.
        for (target in safeIdleTargets(incompatibleService, service)) {
            sendState(target, json) {
                Log.w(TAG, "best-effort idle push to a fenced renderer failed", it)
            }
        }
    }

    /** Our own explanation, as a resource id, or null when the failure came with its own text. */
    fun errorRes(): Int? = lastErrorRes

    /** Untranslated text straight from the failure, when there is any. */
    fun errorText(): String? = lastError

    /**
     * Sends [json] to [target] off the main thread (C-4). Keyed by binder, so a safe idle sent to a
     * renderer replaces any older visible document still waiting for it. [onFailure] runs on main.
     */
    private fun sendState(target: IHiLightService, json: String, onFailure: (Throwable) -> Unit) {
        LatestWinsQueue.pushes.submit(target.asBinder(), json) { doc ->
            runCatching { target.setState(doc) }.onFailure { main.post { onFailure(it) } }
        }
    }

    override fun push(json: String) {
        pending = json
        val s = service ?: return
        sendState(s, json) {
            // A rebind or another failure may already have replaced this service.
            if (service !== s) return@sendState
            Log.w(TAG, "setState failed", it)
            service = null
            incompatibleService = s
            incompatibleStatus = lastCompleteStatus.takeIf {
                lastCompleteStatusBinder == s.asBinder()
            }
            awaitingCompatibilityDisconnect = true
            rebindAfterCompatibilityDisconnect = true
            _unresolvedIncompatibleRenderer.value = true
            _state.value = State.CONNECTING
            onAvailabilityChanged?.invoke()
            requestTrackedRemoval(s)
        }
    }

    /** The newest finished status read for one binder, from whichever thread made it. */
    private class StatusRead(val binder: IBinder, val read: Result<String>, val atMs: Long)

    @Volatile private var lastRead: StatusRead? = null

    /**
     * Called on main after any status read finishes, so Store can act on an answer it was waiting
     * for (a deferred output, finding 1) without a poll.
     */
    var onStatusRead: (() -> Unit)? = null

    /** Complete status answers received so far, from any binder; Store compares counts. */
    private val completeReads = java.util.concurrent.atomic.AtomicLong()

    fun completeReadCount(): Long = completeReads.get()

    /**
     * The bounded read, recording its answer even when the caller stopped waiting for it. Only a
     * complete answer counts as a read and tells Store (finding 3 of review 2): a failed or partial
     * call must never confirm a renderer through the last good sample.
     */
    private fun statusReadFor(s: IHiLightService, binder: IBinder): () -> String = {
        val raw = runCatching { s.status() }
        lastRead = StatusRead(binder, raw, SystemClock.elapsedRealtime())
        val complete = raw.getOrNull()?.let { text ->
            runCatching { isCompleteShizukuRendererStatus(JSONObject(text)) }.getOrDefault(false)
        } == true
        if (complete) {
            completeReads.incrementAndGet()
            main.post { onStatusRead?.invoke() }
        }
        raw.getOrThrow()
    }

    /**
     * Waits for the renderer's status on the calling background thread, so the main-thread poll
     * that follows uses the answer instead of waiting up to [STATUS_READ_TIMEOUT_MS] itself (N-13).
     * Only the bounded call runs here; every cached field is still written by [status] on main.
     */
    fun prefetchStatus() {
        val s = service ?: incompatibleService ?: return
        val binder = s.asBinder()
        statusRead.run(binder, statusReadFor(s, binder))
        // Without a fresh answer, the poll's refresh would ping on main; ping here instead, off
        // main, and let it use this result (review 3 #9, still open in review 4).
        if (!answeredRecently(binder)) {
            val alive = runCatching { binder.pingBinder() }.getOrDefault(false)
            lastPing = Ping(binder, alive, SystemClock.elapsedRealtime())
        }
    }

    /** The newest background liveness check of one binder. */
    private class Ping(val binder: IBinder, val alive: Boolean, val atMs: Long)

    @Volatile private var lastPing: Ping? = null

    /** A background ping of [binder] in the last [STATUS_FRESH_MS] answered. */
    private fun pingedRecently(binder: IBinder): Boolean {
        val last = lastPing ?: return false
        return last.binder == binder && last.alive &&
            SystemClock.elapsedRealtime() - last.atMs in 0..STATUS_FRESH_MS
    }

    /** A fresh read, sharing one already in flight for this binder. Used by lifecycle fences. */
    override fun status(): HelperStatus = statusFor(useRecent = false)

    /**
     * A read from the last [STATUS_FRESH_MS] is used as is. An older one, up to
     * [STATUS_REUSE_MAX_MS], is used while a background read replaces it, unless the renderer is
     * stuck on a read that already ran out of time. Only with nothing recent does main wait.
     */
    override fun cachedStatus(): HelperStatus = statusFor(useRecent = true)

    private fun answeredRecently(binder: IBinder): Boolean {
        val last = lastRead ?: return false
        return last.binder == binder && last.read.isSuccess &&
            SystemClock.elapsedRealtime() - last.atMs in 0..STATUS_FRESH_MS
    }

    private fun recentRead(s: IHiLightService, binder: IBinder): Result<String>? {
        val last = lastRead?.takeIf { it.binder == binder } ?: return null
        val age = SystemClock.elapsedRealtime() - last.atMs
        if (age in 0..STATUS_FRESH_MS) return last.read
        if (age !in 0..STATUS_REUSE_MAX_MS || statusRead.isStuck(binder)) return null
        statusRead.launch(binder, statusReadFor(s, binder))
        return last.read
    }

    private fun statusFor(useRecent: Boolean): HelperStatus {
        val s = service ?: incompatibleService ?: return HelperStatus(alive = false)
        val binder = s.asBinder()
        // The hot path only asks whether death was already reported (no transaction); lifecycle
        // fences still ping (finding 9 of review 2).
        val binderAlive = if (useRecent) binder.isBinderAlive else binder.pingBinder()
        val recent = if (useRecent) recentRead(s, binder) else null
        val read = recent
            ?: statusRead.run(binder, statusReadFor(s, binder))
            ?: return lateStatus(s, binder, binderAlive)
        val liveStatus = read.mapCatching { JSONObject(it) }.getOrNull()
        val o = if (s === service) {
            val previous = lastCompleteStatus.takeIf { lastCompleteStatusBinder == binder }
            val retained = retainedShizukuStatus(liveStatus, previous)
            if (liveStatus != null && retained === liveStatus) {
                lastCompleteStatusBinder = binder
                lastCompleteStatus = JSONObject(liveStatus.toString())
            }
            retained
        } else if (liveStatus != null && isCompleteShizukuRendererStatus(liveStatus)) {
            incompatibleStatus = JSONObject(liveStatus.toString())
            liveStatus
        } else {
            incompatibleStatus ?: liveStatus
        }
        val liveComplete = liveStatus != null && isCompleteShizukuRendererStatus(liveStatus)
        return when {
            o == null -> HelperStatus(alive = binderAlive, identityResolved = false, owner = "shizuku")
            // A failed or partial read keeps the last identity for fencing but proves nothing now.
            !liveComplete -> shizukuHelperStatusFromJson(o, binderAlive).copy(identityResolved = false)
            else -> shizukuHelperStatusFromJson(o, binderAlive)
        }
    }

    /**
     * The renderer didn't answer in time. Report its last known status as unresolved: the UI and
     * every fence treat the renderer as unconfirmed until it answers again.
     */
    private fun lateStatus(s: IHiLightService, binder: IBinder, binderAlive: Boolean): HelperStatus {
        val cached = if (s === service) {
            lastCompleteStatus.takeIf { lastCompleteStatusBinder == binder }
        } else incompatibleStatus
        Log.w(TAG, "Renderer status read timed out")
        return cached?.let { shizukuHelperStatusFromJson(it, binderAlive).copy(identityResolved = false) }
            ?: HelperStatus(alive = binderAlive, identityResolved = false, owner = "shizuku")
    }

    companion object {
        const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
        const val PERMISSION_REQUEST = 4242
        internal const val MIN_SHIZUKU_SERVER_VERSION = 12
        internal const val PEEK_CALLBACK_TIMEOUT_MS = 4_000L
        /** Well above one black-clear settle step (250 ms), far below an ANR. */
        internal const val STATUS_READ_TIMEOUT_MS = 1_000L
        /** A status read this recent answers [cachedStatus] without another read. */
        internal const val STATUS_FRESH_MS = 1_000L
        /** Up to this age a read still answers [cachedStatus] while a new one is made. */
        internal const val STATUS_REUSE_MAX_MS = 5_000L
        /** First identity check of a newly connected renderer; generous, but never an ANR. */
        private const val CONNECT_CHECK_TIMEOUT_MS = 2_000L
        internal const val STARTUP_CALLBACK_TIMEOUT_MS = 15_000L
        internal const val REMOVE_CONFIRM_TIMEOUT_MS = 12_000L
        /** Engine stop is bounded at four seconds; Store's handoff remains the outer fence. */
        internal const val RELEASE_CONFIRM_TIMEOUT_MS = 6_500L
        private const val DIRECT_DESTROY_RETRY_MS = 5_000L
        private const val MAX_DIRECT_DESTROY_ATTEMPTS = 2
        private const val TAG = "HiLightShizuku"
    }
}
