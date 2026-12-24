package com.hilight.studio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as TileIcon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.system.exitProcess
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hilight.core.StopRequest

/**
 * Clears any renderer already holding the array, before a new one is started.
 *
 * Only one renderer may drive the LEDs, but nothing stops a second from opening its own session, and
 * a leftover one goes on pushing black — which wins over the live renderer, so the array stays dark
 * while every status readout insists it is working. Two ways in: running the start command twice
 * without a reboot, and a Shizuku user service, which is a daemon and survives both Shizuku being
 * stopped and this app being uninstalled.
 *
 * The reset enumerates `/proc`, accepts only the exact helper entry point or Shizuku process name,
 * asks each to stop with a [StopRequest] file, and waits up to 6.5 seconds for exact exit. That
 * exceeds Engine's bounded four-second stop path. ART runs no cleanup on SIGTERM, so TERM is only
 * the fallback after 4.5 seconds or when the request file can't be created. Launch is in the same phone-shell command and is skipped on any survivor,
 * so copying the setup command cannot create a second writer after a failed reset.
 *
 * Like the root cleanup in [RootCommand], the scan reads argv with the shell's own NUL-delimited
 * `read` and only forks `readlink` for an empty cmdline that still has an executable. Forking `tr`
 * per process and `readlink` per kernel thread took seconds on every pass. Patterns use `case`, so
 * the body needs no quotes except the empty delimiter, which is the only difference between the
 * POSIX and Windows Command Prompt versions. scripts/start-helper.sh carries the POSIX one.
 */
internal fun adbPhoneReset(emptyDelimiter: String, appId: String = BuildConfig.APPLICATION_ID): String {
    val read = "IFS= read -r -d $emptyDelimiter"
    val appProcess = "app_process|app_process32|app_process64"
    return "live=1; i=0; while [ ${'$'}i -lt 65 ] && [ ${'$'}live = 1 ]; do live=0; " +
        "for d in /proc/[0-9]*; do p=${'$'}{d#/proc/}; a=; b=; c=; " +
        "{ $read a; case ${'$'}{a##*/} in $appProcess) $read b; $read c;; esac; } " +
        "2>/dev/null < ${'$'}d/cmdline; " +
        // Empty argv: a kernel thread (no executable, skipped without a fork) or an unreadable
        // process. An unreadable app_process cannot be proven harmless, so fail closed.
        "case x${'$'}a in x) [ -e ${'$'}d/exe ] || continue; " +
        "e=${'$'}(readlink ${'$'}d/exe 2>/dev/null); " +
        "case ${'$'}{e##*/} in $appProcess) exit 1;; esac; continue;; esac; " +
        "case ${'$'}{a##*/}:${'$'}b:${'$'}c in " +
        "app_process:/:com.hilight.core.AdbHelper|app_process32:/:com.hilight.core.AdbHelper|" +
        "app_process64:/:com.hilight.core.AdbHelper) ;; " +
        "*) case ${'$'}a in $appId:hilight) ;; *) continue;; esac;; esac; " +
        // Ask it to clean up the LEDs and exit (ART runs no cleanup on SIGTERM). TERM is the
        // fallback when the request can't be made or after 4.5 s. A pid that exits between the
        // scan and kill is not a failure.
        "f=${StopRequest.DIR}/${StopRequest.PREFIX}${'$'}p; " +
        // The request is named by the process's start time (field 22 of its stat), so only that
        // exact process acts on it; it is published again each pass (review 3 #10, review 4 #5).
        "if [ ${'$'}i -lt 45 ] && ${RootCommand.shellStopRequest("${'$'}d/stat", "${'$'}f")}; then :; " +
        // A signal goes only to a pid that still has the identity this pass read (review 5 #5).
        "else x=; y=; z=; { $read x; case ${'$'}{x##*/} in $appProcess) $read y; $read z;; esac; } " +
        "2>/dev/null < ${'$'}d/cmdline; case ${'$'}x:${'$'}y:${'$'}z in ${'$'}a:${'$'}b:${'$'}c) " +
        "kill -TERM ${'$'}p 2>/dev/null || [ ! -d ${'$'}d ] || exit 1;; esac; fi; live=1; done; " +
        "[ ${'$'}live = 1 ] && sleep 0.1; i=${'$'}((i + 1)); done; " +
        "rm -f ${StopRequest.DIR}/${StopRequest.PREFIX}* 2>/dev/null; " +
        "[ ${'$'}live = 0 ] || exit 1"
}

/** For a single-quoted `adb shell '...'` argument. */
internal val ADB_PHONE_RESET = adbPhoneReset("\"\"")

/** For a double-quoted Windows Command Prompt argument. */
private val ADB_PHONE_RESET_CMD = adbPhoneReset("''")

private const val DHANANJAY_TECH_URL = "https://twitter.com/Dhananjay_Tech"

val ADB_RESET =
    "adb shell '$ADB_PHONE_RESET'"

private const val PRIVACY_POLICY_URL =
    "https://github.com/DhananjayBhosale/hilight-studio/blob/main/PRIVACY.md"

/**
 * Starts the renderer out of the installed APK.
 *
 * Single quotes matter: they stop the desktop shell touching `$(...)`, so the *phone* resolves the
 * APK path with its own `pm`. Substituting on the desktop instead makes the command shell-specific —
 * it needs a second `adb shell`, it breaks on any adb that ends lines with CRLF (the trailing return
 * lands in CLASSPATH), and it cannot work in a Windows shell at all, where `head` and `cut` are
 * missing. All of those fail silently, with an empty log.
 *
 * Windows Command Prompt has no single quotes; [ADB_COMMAND_CMD] is the same thing with double ones.
 * Quoting keeps `|`, parentheses, redirects, and `&` away from cmd.exe, while cmd.exe leaves `$`
 * alone, so the phone receives and expands the command substitution.
 */
val ADB_COMMAND =
    "adb shell '$ADB_PHONE_RESET; " +
        "instance=adb-${'$'}(cat /proc/sys/kernel/random/uuid); " +
        "CLASSPATH=${'$'}(pm path ${BuildConfig.APPLICATION_ID} | head -1 | cut -d: -f2) " +
        "nohup app_process / com.hilight.core.AdbHelper --owner adb " +
        "--instance \"${'$'}instance\" --exclusive --dir ${Bridge.DEVICE_DIR} " +
        "> /data/local/tmp/hilight.log 2>&1 &'"

/** The same pair for Windows Command Prompt, which does not understand single quotes. */
val ADB_COMMAND_CMD =
    "adb shell \"$ADB_PHONE_RESET_CMD; " +
        "instance=adb-${'$'}(cat /proc/sys/kernel/random/uuid); " +
        "CLASSPATH=${'$'}(pm path ${BuildConfig.APPLICATION_ID} | head -1 | cut -d: -f2) " +
        "nohup app_process / com.hilight.core.AdbHelper --owner adb " +
        "--instance ${'$'}instance --exclusive --dir ${Bridge.DEVICE_DIR} " +
        "> /data/local/tmp/hilight.log 2>&1 &\""

@Composable
fun SetupScreen(store: Store) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val supportPrompt = rememberSupportPromptState()
    val status by store.status.collectAsStateWithLifecycle()
    val masterEnabled by store.enabled.collectAsStateWithLifecycle()
    val manualCleanupPending by store.manualLedCleanupPending.collectAsStateWithLifecycle()
    val manualCleanupInProgress = manualCleanupPending ||
        (status.blackClearPending && status.blackClearCycleSource == "manual")
    val transport by store.transport.collectAsStateWithLifecycle()
    val active by store.activeTransport.collectAsStateWithLifecycle()
    val shizukuState by store.shizuku.state.collectAsStateWithLifecycle()
    val notifyShizukuLoss by store.shizukuRecovery.enabled.collectAsStateWithLifecycle()
    val rootState by store.root.state.collectAsStateWithLifecycle()
    val priority by store.priority.collectAsStateWithLifecycle()
    val dynamicColor by store.dynamicColor.collectAsStateWithLifecycle()
    val timeoutMs by store.ambientTimeoutMs.collectAsStateWithLifecycle()
    val quietEnabled by store.quietEnabled.collectAsStateWithLifecycle()
    val quietStart by store.quietStart.collectAsStateWithLifecycle()
    val quietEnd by store.quietEnd.collectAsStateWithLifecycle()
    val quietByDay by store.quietByDay.collectAsStateWithLifecycle()
    val quietDays by store.quietDays.collectAsStateWithLifecycle()
    val batteryGuard by store.batteryGuard.collectAsStateWithLifecycle()
    val batteryMinPct by store.batteryMinPct.collectAsStateWithLifecycle()
    val saverGuard by store.saverGuard.collectAsStateWithLifecycle()
    val suppression by store.suppression.collectAsStateWithLifecycle()
    val respectDnd by store.respectDnd.collectAsStateWithLifecycle()
    val quietDim by store.quietDim.collectAsStateWithLifecycle()
    val quietDimPct by store.quietDimPct.collectAsStateWithLifecycle()
    val screenOffOnly by store.screenOffOnly.collectAsStateWithLifecycle()
    val faceDownOnly by store.faceDownOnly.collectAsStateWithLifecycle()
    val faceDownNoticeAccepted by store.faceDownNoticeAccepted.collectAsStateWithLifecycle()
    val faceDownState by store.faceDownState.collectAsStateWithLifecycle()
    val faceDownSensorAvailable = remember(ctx) { ForegroundWatcher.hasFaceDownSensor(ctx) }
    val glowSuppression = suppression?.takeIf {
        it.settingsSection() == SettingsSuppressionSection.GLOW
    }
    val pauseSuppression = suppression?.takeIf {
        it.settingsSection() == SettingsSuppressionSection.PAUSE
    }

    var notifAccess by remember { mutableStateOf(hasNotificationListenerAccess(ctx)) }
    var notificationsOn by remember { mutableStateOf(notificationsAllowed(ctx)) }
    var is24Hour by remember { mutableStateOf(DateFormat.is24HourFormat(ctx)) }
    var usageAccess by remember { mutableStateOf(ForegroundWatcher.hasUsageAccess(ctx)) }
    var inspecting by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf(false) }
    var checkingForUpdates by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var selfTestCountdown by remember { mutableIntStateOf(0) }
    var selfTestWarning by remember { mutableStateOf<String?>(null) }
    var confirmingFaceDown by remember { mutableStateOf(false) }
    val updateScope = rememberCoroutineScope()
    val conversations by store.conversations.collectAsStateWithLifecycle()
    val signalSettings by store.deviceSignals.settings.collectAsStateWithLifecycle()

    val askForNotifications = rememberNotificationRequest()
    val requestNotificationAccess = rememberNotificationAccessRequest()
    val warnAboutTest: (String?) -> Unit = { warning ->
        selfTestWarning = warning
        if (warning != null) Toast.makeText(ctx.applicationContext, warning, Toast.LENGTH_LONG).show()
    }
    val testWarning: (Boolean) -> String? = { scheduling ->
        val reason = store.notificationTestSuppressionReason(scheduling)
        when {
            !store.enabled.value -> resources.getString(R.string.setup_test_blocked_hilight_off)
            !hasNotificationListenerAccess(ctx) -> resources.getString(R.string.setup_test_needs_listener)
            store.ruleForMessage(selfTestMessage(ctx)) == null ->
                resources.getString(R.string.setup_test_needs_rule)
            store.respectDnd.value && store.deviceSignals.inDoNotDisturb ->
                resources.getString(R.string.setup_test_blocked_dnd)
            reason != null -> resources.getString(
                R.string.test_blocked_by_guard, resources.getString(reason.shortRes),
            )
            else -> null
        }
    }
    // Runs [post], or says why it can't. Android's own prompt comes last, once nothing else stops
    // the test.
    val whenTestCanPost: (Boolean, () -> Unit) -> Unit = { scheduling, post ->
        val warning = testWarning(scheduling)
        if (warning != null) {
            warnAboutTest(warning)
        } else {
            askForNotifications {
                val blocked = !notificationsAllowed(ctx) ||
                    selfTestChannel(ctx)?.importance == NotificationManager.IMPORTANCE_NONE
                warnAboutTest(if (blocked) resources.getString(R.string.setup_test_needs_notifications) else null)
                if (!blocked) post()
            }
        }
    }
    val postSelfTest: () -> Unit = {
        whenTestCanPost(false) { postSelfTestNotification(ctx.applicationContext) }
    }

    val checkForUpdates: () -> Unit = {
        checkingForUpdates = true
        updateScope.launch {
            updateResult = withContext(Dispatchers.IO) {
                GitHubUpdateChecker.check(BuildConfig.VERSION_NAME)
            }
            checkingForUpdates = false
        }
    }

    // Only while the screen is started: a plain LaunchedEffect kept polling in the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                notifAccess = hasNotificationListenerAccess(ctx)
                notificationsOn = notificationsAllowed(ctx)
                is24Hour = DateFormat.is24HourFormat(ctx)
                usageAccess = ForegroundWatcher.hasUsageAccess(ctx)
                store.shizuku.refresh()
                delay(1500)
            }
        }
    }

    supportPrompt.Content()

    val rootPresent = rootState in setOf(
        RootBackend.State.AVAILABLE,
        RootBackend.State.REQUESTING,
        RootBackend.State.STARTING,
        RootBackend.State.RUNNING,
    )
    val rendererConnected = store.isRendererConnectedForUi(status)
    val connectionNeedsAttention = !rendererConnected || !notifAccess
    val lightingPause = glowSuppression ?: pauseSuppression
    val signalsNeedAccess = signalSettings.needsNotificationAccess(notifAccess)

    SettingsCategory(
        key = "connection",
        title = stringResource(R.string.setup_category_connection),
        icon = Icons.Rounded.Link,
        initiallyExpanded = connectionNeedsAttention,
        trailing = {
            LivePill(
                stringResource(
                    if (connectionNeedsAttention) R.string.setup_category_needs_attention
                    else R.string.setup_category_connected
                ),
                ok = !connectionNeedsAttention,
            )
        },
    ) {
        if (rootPresent) {
            PixelCard(tone = 2) {
                SectionTitle(
                    stringResource(R.string.setup_privileged_title),
                    trailing = {
                        LivePill(
                            stringResource(
                                if (rootState == RootBackend.State.RUNNING)
                                    R.string.setup_root_active else R.string.setup_root_available
                            ),
                            ok = rootState == RootBackend.State.RUNNING && rendererConnected,
                        )
                    },
                )
                when (rootState) {
                    RootBackend.State.AVAILABLE -> if (masterEnabled && !rendererConnected)
                        R.string.setup_root_disconnected_body else R.string.setup_root_available_body
                    RootBackend.State.REQUESTING -> R.string.setup_root_requesting_body
                    RootBackend.State.STARTING -> R.string.setup_root_starting_body
                    else -> null
                }?.let { Caption(stringResource(it)) }
                if (rootState == RootBackend.State.AVAILABLE) {
                    store.root.errorText()?.let { Caption(it) }
                }
                if (rootRetryVisible(rootState, rendererConnected)) {
                    Caption(stringResource(R.string.setup_led_cleanup_renderer_unavailable))
                    TextButton(onClick = store::retryRoot) {
                        ButtonLabel(stringResource(R.string.setup_root_retry))
                    }
                }
            }
        } else {
            PixelCard(tone = 2) {
                SectionTitle(stringResource(R.string.setup_privileged_title))
                val selectable = listOf(Transport.AUTO, Transport.SHIZUKU, Transport.ADB)
                val transportLabels = selectable.associateWith { stringResource(it.labelRes) }
                SegmentedSelector(
                    options = selectable,
                    selected = transport.takeIf { it in selectable } ?: Transport.AUTO,
                    label = { transportLabels.getValue(it) },
                    onSelect = { store.setTransport(it) },
                )
                if (rootState == RootBackend.State.DENIED || rootState == RootBackend.State.ERROR) {
                    Caption(
                        store.root.errorText()
                            ?: stringResource(R.string.setup_root_error_body)
                    )
                    TextButton(onClick = store::retryRoot) {
                        ButtonLabel(stringResource(R.string.setup_root_retry))
                    }
                }
            }

            Swap(transport, clip = true) { t ->
                Column {
                    if (t != Transport.ADB) ShizukuCard(store, shizukuState)
                    if (t != Transport.SHIZUKU) AdbCard(ctx, store)
                }
            }
        }

        PixelCard {
            ToggleRow(
                stringResource(R.string.shizuku_recovery_setting), notifyShizukuLoss,
                // On, but Android would drop the notice: say so, and lead to where that is allowed.
                trailing = if (!notifyShizukuLoss || notificationsOn) null else ({
                    LivePill(
                        stringResource(R.string.setup_state_needed),
                        ok = false,
                        onClick = { openAppNotificationSettings(ctx) },
                    )
                }),
                onChange = store::setNotifyShizukuLoss,
            )
        }

        PixelCard {
            SectionTitle(
                stringResource(R.string.setup_notif_title),
                trailing = {
                    LivePill(
                        stringResource(
                            if (notifAccess) R.string.setup_state_granted else R.string.setup_state_needed
                        ),
                        notifAccess,
                    )
                },
            )
            Caption(stringResource(R.string.setup_notif_body))
            FilledTonalButton(
                onClick = requestNotificationAccess,
            ) { ButtonLabel(stringResource(R.string.setup_open_notif_access), maxLines = 2) }
            Caption(stringResource(R.string.setup_inspector_body))
            TextButton(onClick = { inspecting = true }) {
                ButtonLabel(stringResource(R.string.setup_inspector_button), maxLines = 2)
            }
            // The chat picker's convenience comes from a list of real contact names held on the device,
            // so there has to be a way to be rid of it without uninstalling. Rules keep their own copy of
            // the name they match on, so clearing this list leaves working rules working.
            Caption(
                if (conversations.isEmpty()) {
                    stringResource(R.string.setup_chats_none)
                } else {
                    pluralStringResource(
                        R.plurals.setup_chats_remembered, conversations.size, conversations.size,
                    )
                }
            )
            if (conversations.isNotEmpty()) {
                TextButton(onClick = { forgetting = true }) {
                    ButtonLabel(stringResource(R.string.setup_forget_chats_button), maxLines = 2)
                }
            }
        }

        PixelCard {
            SectionTitle(
                stringResource(R.string.setup_usage_title),
                trailing = {
                    LivePill(
                        stringResource(
                            if (usageAccess) R.string.setup_state_granted else R.string.setup_state_optional
                        ),
                        usageAccess,
                    )
                },
            )
            Caption(stringResource(R.string.setup_usage_body))
            FilledTonalButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                ButtonLabel(stringResource(R.string.setup_open_usage_access), maxLines = 2)
            }
        }
    }

    SettingsCategory(
        key = "lighting",
        title = stringResource(R.string.setup_category_lighting),
        icon = Icons.Rounded.Schedule,
        trailing = { lightingPause?.let { LivePill(stringResource(it.shortRes), ok = false) } },
    ) {
        PixelCard(tone = 2) {
            SectionTitle(
                stringResource(R.string.setup_auto_off_title),
                trailing = { Caption(formatDuration(timeoutMs)) },
            )
            Caption(stringResource(R.string.setup_auto_off_body))
            Caption(stringResource(R.string.setup_auto_off_protection))
            GatedDurationSlider(
                label = stringResource(R.string.setup_stay_on_for),
                valueMs = timeoutMs,
                minMs = 5_000,
                safeMaxMs = Limits.WARN_ABOVE_MS,
                extendedMaxMs = Limits.AMBIENT_MAX_MS,
                unlockLabel = stringResource(R.string.setup_allow_five_minutes),
                warnFirst = stringResource(R.string.setup_warn_long_title) to
                    stringResource(R.string.setup_warn_long_body),
                warnSecond = stringResource(R.string.setup_warn_long_confirm_title) to
                    stringResource(R.string.setup_warn_long_confirm_body),
                onChange = { store.setAmbientTimeoutMs(it) },
            )
        }

        PixelCard {
            SectionTitle(
                stringResource(R.string.setup_glow_conditions_title),
                trailing = {
                    glowSuppression?.let { LivePill(stringResource(it.shortRes), ok = false) }
                },
            )
            ToggleRow(stringResource(R.string.setup_screen_off_only), screenOffOnly) {
                store.setScreenOffOnly(it)
            }
            Unfold(
                open = faceDownOnly,
                control = {
                    ToggleRow(
                        label = stringResource(R.string.setup_face_down_only),
                        checked = faceDownOnly,
                        // A restored setting still has to be switchable off on hardware without this sensor.
                        enabled = faceDownSensorAvailable || faceDownOnly,
                    ) { wanted ->
                        when {
                            !wanted -> store.setFaceDownOnly(false)
                            faceDownNoticeAccepted -> store.setFaceDownOnly(true)
                            else -> confirmingFaceDown = true
                        }
                    }
                },
            ) {
                Caption(stringResource(R.string.face_down_caution))
                if (faceDownSensorAvailable) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Caption(
                            stringResource(R.string.face_down_status_label),
                            Modifier.weight(1f).padding(end = 8.dp),
                        )
                        LivePill(
                            text = stringResource(
                                when (faceDownState) {
                                    FaceDownState.INACTIVE -> R.string.face_down_state_inactive
                                    FaceDownState.STARTING -> R.string.face_down_state_starting
                                    FaceDownState.CHECKING -> R.string.face_down_state_checking
                                    FaceDownState.FACE_DOWN -> R.string.face_down_state_face_down
                                    FaceDownState.NOT_FACE_DOWN -> R.string.face_down_state_not_face_down
                                    FaceDownState.UNAVAILABLE -> R.string.face_down_state_unavailable
                                    FaceDownState.STALE -> R.string.face_down_state_stale
                                    FaceDownState.START_FAILED -> R.string.face_down_state_start_failed
                                }
                            ),
                            ok = faceDownState == FaceDownState.FACE_DOWN,
                        )
                    }
                }
            }
            if (!faceDownSensorAvailable) Caption(stringResource(R.string.face_down_no_sensor))
        }

        PixelCard {
            SectionTitle(
                stringResource(R.string.setup_pause_conditions_title),
                trailing = {
                    pauseSuppression?.let { LivePill(stringResource(it.shortRes), ok = false) }
                },
            )
            Unfold(
                open = quietEnabled,
                control = {
                    ToggleRow(stringResource(R.string.suppression_quiet_hours), quietEnabled) {
                        store.setQuietHours(it)
                    }
                },
            ) {
                ToggleRow(stringResource(R.string.setup_quiet_by_day), quietByDay, onChange = store::setQuietByDay)
                Swap(quietByDay, clip = true) { byDay ->
                    if (byDay) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Caption(stringResource(R.string.setup_quiet_by_day_note))
                        val dayNames = java.text.DateFormatSymbols.getInstance().weekdays
                        quietDays.forEachIndexed { day, window ->
                            val calendarDay = (day + 1) % 7 + 1
                            Unfold(
                                open = window.enabled,
                                control = {
                                    ToggleRow(dayNames[calendarDay], window.enabled) {
                                        store.setQuietDay(day, window.copy(enabled = it))
                                    }
                                },
                            ) {
                                QuietTimes(
                                    window.startMin, window.endMin, is24Hour,
                                    onStart = { store.setQuietDay(day, window.copy(startMin = it)) },
                                    onEnd = { store.setQuietDay(day, window.copy(endMin = it)) },
                                )
                            }
                        }
                    } else {
                        QuietTimes(
                            quietStart, quietEnd, is24Hour,
                            onStart = { store.setQuietHours(true, startMin = it) },
                            onEnd = { store.setQuietHours(true, endMin = it) },
                        )
                    }
                }
                Unfold(
                    open = quietDim,
                    control = {
                        ToggleRow(stringResource(R.string.setup_quiet_dim), quietDim) { store.setQuietDim(it) }
                    },
                ) {
                    PixelSlider(
                        stringResource(R.string.setup_dim_to),
                        quietDimPct.toFloat(),
                        Limits.DIM_MIN_PCT.toFloat()..Limits.DIM_MAX_PCT.toFloat(),
                        { store.setQuietDim(true, it.toInt()) },
                    ) { stringResource(R.string.setup_percent, it.toInt()) }
                }
            }
            ToggleRow(stringResource(R.string.setup_respect_dnd), respectDnd) { store.setRespectDnd(it) }
            ToggleRow(stringResource(R.string.setup_pause_saver), saverGuard) { store.setSaverGuard(it) }
            Unfold(
                open = batteryGuard,
                control = {
                    ToggleRow(stringResource(R.string.setup_pause_low_battery), batteryGuard) {
                        store.setBatteryGuard(it)
                    }
                },
            ) {
                PixelSlider(
                    stringResource(R.string.setup_pause_below),
                    batteryMinPct.toFloat(),
                    Limits.BATTERY_MIN_PCT.toFloat()..Limits.BATTERY_MAX_PCT.toFloat(),
                    { store.setBatteryGuard(true, it.toInt()) },
                ) { stringResource(R.string.setup_percent, it.toInt()) }
                Caption(stringResource(R.string.setup_battery_note))
            }
        }
    }

    SettingsCategory(
        key = "signals",
        title = stringResource(R.string.device_signals_title),
        icon = Icons.Rounded.BatteryChargingFull,
        trailing = {
            if (signalsNeedAccess) LivePill(stringResource(R.string.setup_state_needed), ok = false)
        },
    ) {
        DeviceSignalsSection(store, signalsNeedAccess, onOpenAccess = requestNotificationAccess)
    }

    SettingsCategory(
        key = "troubleshooting",
        title = stringResource(R.string.setup_category_troubleshooting),
        icon = Icons.Rounded.BugReport,
    ) {
        PixelCard {
            SectionTitle(stringResource(R.string.setup_test_title))
            selfTestWarning?.let { Caption(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = postSelfTest,
                    enabled = selfTestCountdown == 0,
                    modifier = Modifier.weight(1f),
                ) {
                    ButtonLabel(stringResource(R.string.setup_test_button))
                }
                TextButton(
                    onClick = {
                        // State changes synchronously, so a second queued tap cannot launch another job
                        // before Compose has redrawn the disabled button.
                        if (selfTestCountdown != 0) return@TextButton
                        whenTestCanPost(true) {
                            selfTestCountdown = 5
                            updateScope.launch {
                                try {
                                    for (remaining in 5 downTo 1) {
                                        selfTestCountdown = remaining
                                        delay(1_000)
                                    }
                                    postSelfTest()
                                } finally {
                                    selfTestCountdown = 0
                                }
                            }
                        }
                    },
                    enabled = selfTestCountdown == 0,
                    modifier = Modifier.weight(1f),
                ) {
                    ButtonLabel(
                        if (selfTestCountdown > 0) {
                            stringResource(R.string.setup_test_countdown, selfTestCountdown)
                        } else {
                            stringResource(R.string.setup_test_delay_button)
                        }
                    )
                }
            }
        }

        PixelCard(tone = 2) {
            SectionTitle(stringResource(R.string.setup_led_diagnostics_title))
            Caption(stringResource(R.string.setup_led_diagnostics_body))
            FilledTonalButton(
                onClick = {
                    updateScope.launch {
                        val lifecycle = store.lifecycleDiagnostics()
                        val root = store.root.diagnostics()
                        val gates = store.gateDiagnostics(hasNotificationListenerAccess(ctx))
                        val shizuku = withContext(Dispatchers.IO) { store.shizuku.diagnostics() }
                        // The status read writes Store and Shizuku caches that main owns, so it
                        // runs here on main; only the slow binder wait goes to IO first (N-14).
                        withContext(Dispatchers.IO) { store.prefetchStatus() }
                        val snapshot = store.freshRendererStatusSnapshot()
                        val payload = withContext(Dispatchers.IO) {
                            RendererDiagnostics.format(
                                status = snapshot.status,
                                selectedTransport = snapshot.selectedTransport,
                                activeTransport = snapshot.activeTransport,
                                appVersionName = BuildConfig.VERSION_NAME,
                                appVersionCode = BuildConfig.VERSION_CODE.toLong(),
                                deviceModel = Build.MODEL,
                                buildId = Build.ID,
                                sdkInt = Build.VERSION.SDK_INT,
                                capturedAtEpochMs = snapshot.capturedAtEpochMs,
                                root = root,
                                lifecycle = lifecycle,
                                shizuku = shizuku,
                                gates = gates,
                            )
                        }
                        copy(ctx, payload, R.string.setup_led_diagnostics_copied)
                    }
                },
            ) {
                ButtonLabel(stringResource(R.string.setup_led_diagnostics_copy), maxLines = 2)
            }
            Caption(stringResource(R.string.setup_led_cleanup_retry_body))
            if (!status.alive || status.rendererStale) {
                Caption(stringResource(R.string.setup_led_cleanup_renderer_unavailable))
            }
            FilledTonalButton(
                onClick = { store.retryLedCleanup() },
                enabled = store.isLedCleanupRetryEnabled(
                    masterEnabled = masterEnabled,
                    status = status,
                    requestPending = manualCleanupPending,
                ),
            ) {
                ButtonLabel(
                    stringResource(
                        if (manualCleanupInProgress) R.string.setup_led_cleanup_retry_pending
                        else R.string.setup_led_cleanup_retry,
                    )
                )
            }
        }
    }

    SettingsCategory(
        key = "app",
        title = stringResource(R.string.setup_category_app),
        icon = Icons.Rounded.Settings,
    ) {
        PixelCard {
            SectionTitle(stringResource(R.string.setup_appearance_title))
            ToggleRow(stringResource(R.string.setup_wallpaper_colours), dynamicColor) {
                store.setDynamicColor(it)
            }
        }

        PixelCard {
            FilledTonalButton(onClick = { requestQuickSettingsTile(ctx) }) {
                ButtonLabel(stringResource(R.string.setup_add_tile), maxLines = 2)
            }
        }

        if (PLAY_EDITION) PixelCard {
            SectionTitle(stringResource(R.string.setup_privacy_policy_title))
            Caption(stringResource(R.string.setup_privacy_policy_body))
            TextButton(onClick = { openExternalUrl(ctx, PRIVACY_POLICY_URL) }) {
                ButtonLabel(stringResource(R.string.setup_privacy_policy_open))
            }
        }

        if (BuildConfig.UPDATE_CHECK) PixelCard {
            SectionTitle(
                stringResource(R.string.setup_updates_title),
                trailing = {
                    Caption(
                        stringResource(
                            R.string.setup_updates_installed,
                            BuildConfig.VERSION_NAME,
                        )
                    )
                },
            )
            when {
                checkingForUpdates -> Caption(stringResource(R.string.setup_updates_checking))
                updateResult == null -> Unit
                updateResult is UpdateCheckResult.Available -> Caption(
                    stringResource(
                        R.string.setup_updates_available,
                        (updateResult as UpdateCheckResult.Available).release.versionName,
                    )
                )
                updateResult is UpdateCheckResult.Current ->
                    Caption(stringResource(R.string.setup_updates_current))
                updateResult is UpdateCheckResult.NoPublishedRelease ->
                    Caption(stringResource(R.string.setup_updates_none))
                else -> Caption(stringResource(R.string.setup_updates_failed))
            }

            val available = updateResult as? UpdateCheckResult.Available
            if (available != null && !checkingForUpdates) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { openExternalUrl(ctx, available.release.pageUrl) }) {
                        ButtonLabel(stringResource(R.string.setup_updates_view_release))
                    }
                    TextButton(onClick = checkForUpdates) {
                        ButtonLabel(stringResource(R.string.setup_updates_check_again))
                    }
                }
            } else {
                FilledTonalButton(
                    onClick = checkForUpdates,
                    enabled = !checkingForUpdates,
                ) {
                    ButtonLabel(
                        stringResource(
                            if (checkingForUpdates) R.string.setup_updates_checking
                            else R.string.setup_updates_check,
                        )
                    )
                }
            }
        }

        DistributionUpdateCard()

        PixelCard {
            SectionTitle(stringResource(R.string.setup_priority_title))
            Caption(stringResource(R.string.setup_priority_body))
            PixelSlider(
                stringResource(R.string.setup_priority_label),
                priority.toFloat(),
                -10f..10f,
                { store.setPriority(it.toInt()) },
            ) { it.toInt().toString() }
        }
    }

    val attribution = stringResource(R.string.setup_attribution)
    val attributionLink = stringResource(R.string.setup_attribution_external)
    PixelCard(
        modifier = Modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = "$attribution. $attributionLink"
        },
        tone = 0,
        onClick = { openExternalUrl(ctx, DHANANJAY_TECH_URL) },
    ) {
        SectionTitle(attribution)
        Caption(attributionLink)
    }

    if (confirmingFaceDown) {
        FaceDownConsentDialog(
            onAccepted = {
                store.acceptFaceDownNotice()
                store.setFaceDownOnly(true)
                confirmingFaceDown = false
            },
            onDismiss = { confirmingFaceDown = false },
        )
    }

    if (inspecting) {
        NotificationInspectorDialog(store) { inspecting = false }
    }

    if (forgetting) {
        AlertDialog(
            onDismissRequest = { forgetting = false },
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.setup_forget_chats_title)) },
            text = {
                Text(
                    stringResource(R.string.setup_forget_chats_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.forgetConversations()
                        forgetting = false
                    },
                ) { ButtonLabel(stringResource(R.string.setup_forget_chats_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { forgetting = false }) {
                    ButtonLabel(stringResource(R.string.setup_forget_chats_dismiss))
                }
            },
        )
    }
}

@Composable
private fun ShizukuCard(store: Store, state: ShizukuBackend.State) {
    val ctx = LocalContext.current
    PixelCard {
        // The card is named after the transport it is about, so it uses that same name.
        SectionTitle(
            stringResource(R.string.transport_shizuku),
            trailing = {
                val pill = when (state) {
                    ShizukuBackend.State.CONNECTED -> R.string.shizuku_state_connected
                    ShizukuBackend.State.CONNECTING -> R.string.shizuku_state_connecting
                    ShizukuBackend.State.NEEDS_PERMISSION -> R.string.shizuku_state_needs_permission
                    ShizukuBackend.State.NOT_RUNNING -> R.string.shizuku_state_not_running
                    ShizukuBackend.State.NOT_INSTALLED -> R.string.shizuku_state_not_installed
                    ShizukuBackend.State.FAILED -> R.string.shizuku_state_failed
                }
                LivePill(stringResource(pill), state == ShizukuBackend.State.CONNECTED)
            },
        )

        Caption(stringResource(R.string.shizuku_reattach_note))

        Swap(state, clip = true) { s ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (s) {
                    ShizukuBackend.State.NOT_INSTALLED -> {
                        Caption(stringResource(R.string.shizuku_not_installed_body))
                        Button(onClick = { openShizukuListing(ctx) }) {
                            ButtonLabel(stringResource(R.string.shizuku_get))
                        }
                    }

                    ShizukuBackend.State.NOT_RUNNING -> {
                        Caption(stringResource(R.string.shizuku_not_running_body))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { openShizuku(ctx) }) {
                                ButtonLabel(stringResource(R.string.shizuku_open))
                            }
                            TextButton(onClick = { store.shizuku.retry() }) {
                                ButtonLabel(stringResource(R.string.shizuku_check_again))
                            }
                        }
                        TextButton(onClick = { restartApp(ctx) }) {
                            ButtonLabel(stringResource(R.string.shizuku_restart_app))
                        }
                    }

                    ShizukuBackend.State.NEEDS_PERMISSION -> {
                        Caption(stringResource(R.string.shizuku_needs_permission_body))
                        Button(onClick = { store.shizuku.requestPermission() }) {
                            ButtonLabel(stringResource(R.string.shizuku_request_access))
                        }
                    }

                    ShizukuBackend.State.CONNECTED -> {
                        TextButton(onClick = { store.disconnectShizuku() }) {
                            ButtonLabel(stringResource(R.string.shizuku_disconnect))
                        }
                    }

                    else -> {
                        // Two kinds of failure text: the ones HiLight diagnoses itself, which are
                        // translated, and whatever the framework handed back, which is not ours to
                        // translate and is shown as it came.
                        Caption(
                            store.shizuku.errorRes()?.let { stringResource(it) }
                                ?: store.shizuku.errorText()
                                ?: stringResource(R.string.shizuku_unreachable)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { store.shizuku.retry() }) {
                                ButtonLabel(stringResource(R.string.shizuku_retry))
                            }
                            TextButton(onClick = { openShizuku(ctx) }) {
                                ButtonLabel(stringResource(R.string.shizuku_open))
                            }
                        }
                        TextButton(onClick = { restartApp(ctx) }) {
                            ButtonLabel(stringResource(R.string.shizuku_restart_app))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdbCard(ctx: Context, store: Store) {
    val shizukuFenced by store.shizuku.unresolvedIncompatibleRenderer.collectAsStateWithLifecycle()
    val status by store.status.collectAsStateWithLifecycle()
    val active by store.activeTransport.collectAsStateWithLifecycle()
    // The Shizuku card holding these actions is hidden on ADB, yet either fence blocks the LEDs on
    // every connection (O-3, N-5). A new process clears both.
    val fatalOnAdb = active == Transport.ADB && status.blackClearUnreleasedFatal
    if (shizukuFenced || fatalOnAdb) {
        PixelCard(tone = 2) {
            Caption(
                stringResource(
                    if (shizukuFenced) R.string.recovery_blocked_shizuku
                    else R.string.recovery_blocked_fatal
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (shizukuFenced) {
                    Button(onClick = { store.shizuku.retry() }) {
                        ButtonLabel(stringResource(R.string.shizuku_retry))
                    }
                }
                TextButton(onClick = { restartApp(ctx) }) {
                    ButtonLabel(stringResource(R.string.shizuku_restart_app))
                }
            }
        }
    }
    PixelCard {
        SectionTitle(stringResource(R.string.adb_title))
        Caption(stringResource(R.string.adb_body))
        // A tap copies the command and opens it in full; the next one closes it again.
        var open by rememberSaveable { mutableStateOf(false) }
        val openState = stringResource(
            if (open) R.string.setup_category_expanded else R.string.setup_category_collapsed
        )
        Text(
            ADB_COMMAND,
            maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable(
                    onClickLabel = if (open) null else stringResource(R.string.adb_copy),
                    role = Role.Button,
                ) {
                    if (!open) copy(ctx, ADB_COMMAND, R.string.adb_copied)
                    open = !open
                }
                .semantics { stateDescription = openState }
                .padding(14.dp),
        )
        Caption(stringResource(R.string.adb_shells_note))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { copy(ctx, ADB_COMMAND, R.string.adb_copied) }) {
                ButtonLabel(stringResource(R.string.adb_copy))
            }
            TextButton(onClick = { copy(ctx, ADB_COMMAND_CMD, R.string.adb_copied_cmd) }) {
                ButtonLabel(stringResource(R.string.adb_copy_cmd))
            }
        }
        Caption(stringResource(R.string.adb_verify_note))
        TextButton(onClick = { share(ctx, ADB_COMMAND) }) {
            ButtonLabel(stringResource(R.string.adb_send))
        }
    }
}

// The confirmation is a resource rather than a string because these run from a click, outside
// composition. "hilight" is the clipboard's own label for the clip, not something a reader sees.
private fun copy(ctx: Context, text: String, @StringRes toast: Int) {
    ctx.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("hilight", text))
    Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show()
}

private fun share(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.adb_share_title)))
}

private fun openShizuku(ctx: Context) {
    val launch = ctx.packageManager.getLaunchIntentForPackage(ShizukuBackend.SHIZUKU_PKG)
    if (launch != null) ctx.startActivity(launch) else openShizukuListing(ctx)
}

/**
 * Shizuku hands its binder to an app only when the app's process starts, and a manager that
 * restarted no longer accepts the old one. A fresh process is the one fix the app can't do by
 * itself, so this relaunches HiLight's task and ends the current process. The privileged renderer
 * runs in its own process and is rediscovered on start. It also clears an ownership fence or a
 * pinned unreleased-renderer status, which live only in this process.
 */
private fun restartApp(ctx: Context) {
    val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return
    ctx.startActivity(Intent.makeRestartActivityTask(launch.component))
    exitProcess(0)
}

private fun openShizukuListing(ctx: Context) {
    val uri = Uri.parse("https://shizuku.rikka.app/")
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { Toast.makeText(ctx, R.string.setup_no_browser, Toast.LENGTH_SHORT).show() }
}

private fun openExternalUrl(ctx: Context, pageUrl: String) {
    val uri = Uri.parse(pageUrl)
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { Toast.makeText(ctx, R.string.setup_no_browser, Toast.LENGTH_SHORT).show() }
}

/** A key, not a label: the channel's name is what the system's notification settings show. */
private const val SELF_TEST_CHANNEL = "selftest"

/** Null until the first test has created it. */
private fun selfTestChannel(ctx: Context): NotificationChannel? =
    ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(SELF_TEST_CHANNEL)

/** The test notification as the listener will read it, to find out whether any rule answers it. */
internal fun selfTestMessage(pkg: String, title: String, text: String, silent: Boolean) =
    MessageInfo(pkg = pkg, title = title, text = text, isSilent = silent)

private fun selfTestMessage(ctx: Context): MessageInfo {
    val channel = selfTestChannel(ctx)
    return selfTestMessage(
        ctx.packageName,
        ctx.getString(R.string.setup_selftest_title),
        ctx.getString(R.string.setup_selftest_body),
        silent = channel != null &&
            isSilentNotification(channel.importance, channel.sound != null, channel.shouldVibrate()),
    )
}

private fun postSelfTestNotification(ctx: Context) {
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
        NotificationChannel(
            SELF_TEST_CHANNEL,
            ctx.getString(R.string.setup_selftest_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
    )
    // The launcher's own intent, so a tap brings the app back as the user left it.
    val openApp = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
        PendingIntent.getActivity(ctx, SELF_TEST_ID, it, PendingIntent.FLAG_IMMUTABLE)
    }
    nm.notify(
        SELF_TEST_ID,
        Notification.Builder(ctx, SELF_TEST_CHANNEL)
            .setContentTitle(ctx.getString(R.string.setup_selftest_title))
            .setContentText(ctx.getString(R.string.setup_selftest_body))
            .setSmallIcon(R.drawable.hilight_logo)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
    )
}

private const val SELF_TEST_ID = 42

/** Minutes since midnight as the phone shows the time; [twelveHour] is the pattern [locale] uses. */
internal fun clock(minutes: Int, is24Hour: Boolean, locale: Locale, twelveHour: String): String =
    LocalTime.of(minutes / 60 % 24, minutes % 60)
        .format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else twelveHour, locale))

/** The two buttons that set when quiet hours start and end. */
@Composable
private fun QuietTimes(
    startMin: Int,
    endMin: Int,
    is24Hour: Boolean,
    onStart: (Int) -> Unit,
    onEnd: (Int) -> Unit,
) {
    val ctx = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val twelveHour = remember(locale) { DateFormat.getBestDateTimePattern(locale, "hma") }
    ButtonGroup { buttonModifier ->
        FilledTonalButton(onClick = { pickTime(ctx, startMin, onStart) }, modifier = buttonModifier) {
            ButtonLabel(stringResource(R.string.setup_quiet_from, clock(startMin, is24Hour, locale, twelveHour)))
        }
        FilledTonalButton(onClick = { pickTime(ctx, endMin, onEnd) }, modifier = buttonModifier) {
            ButtonLabel(stringResource(R.string.setup_quiet_until, clock(endMin, is24Hour, locale, twelveHour)))
        }
    }
}

private fun pickTime(ctx: Context, currentMinutes: Int, onPicked: (Int) -> Unit) {
    android.app.TimePickerDialog(
        ctx,
        { _, hour, minute -> onPicked(hour * 60 + minute) },
        currentMinutes / 60,
        currentMinutes % 60,
        DateFormat.is24HourFormat(ctx),
    ).show()
}

private fun openAppNotificationSettings(ctx: Context) {
    ctx.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
    )
}

/**
 * One collapsible group of Setup cards (issue #73). Only the title, an optional status pill and a
 * chevron are shown while collapsed; the expanded state survives tab switches and rotation.
 */
@Composable
private fun SettingsCategory(
    key: String,
    title: String,
    icon: ImageVector,
    initiallyExpanded: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(key) { mutableStateOf(initiallyExpanded) }
    // Open again only when the section starts needing attention (for example the renderer
    // disconnects). Saved with the section, so returning to the tab keeps a deliberate collapse.
    var neededAttention by rememberSaveable(key) { mutableStateOf(initiallyExpanded) }
    LaunchedEffect(initiallyExpanded) {
        if (initiallyExpanded && !neededAttention) expanded = true
        neededAttention = initiallyExpanded
    }
    val state = stringResource(
        if (expanded) R.string.setup_category_expanded else R.string.setup_category_collapsed
    )
    PixelCard(
        tone = 3,
        onClick = { expanded = !expanded },
    ) {
        // The card's click merges its children, so the state lives here to be read with the title.
        Row(
            Modifier.fillMaxWidth().semantics { stateDescription = state; role = Role.Button },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            if (largeFont()) {
                // At a large font size the badge goes under the title; beside it, it left the
                // title one or two letters per line (U-05).
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    trailing?.invoke()
                }
            } else {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            ExpandChevron(expanded)
        }
    }
    AnimatedVisibility(visible = expanded, enter = Motion.unfold, exit = Motion.fold) {
        Column(Modifier.leaving(!expanded)) { content() }
    }
}

/** Android asks the user itself; the app only has something to say when the tile is already there. */
private fun requestQuickSettingsTile(ctx: Context) {
    ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(ctx, HiLightTile::class.java),
        ctx.getString(R.string.tile_label),
        TileIcon.createWithResource(ctx, R.drawable.hilight_logo),
        ctx.mainExecutor,
    ) { result ->
        when (result) {
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                Toast.makeText(ctx.applicationContext, R.string.setup_tile_already_added, Toast.LENGTH_SHORT).show()
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
            else -> Log.w("HiLightTile", "add tile request failed: $result")
        }
    }
}
