package com.hilight.studio

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The features that post a notification of their own. The self test asks by itself, on its button. */
internal enum class PostingFeature {
    /** "Notify when Shizuku stops". */
    SHIZUKU_NOTICE,

    /** The status notification Android requires while HiLight watches the open app or face-down. */
    BACKGROUND_WATCHER,
}

/**
 * What is switched on, whether or not HiLight itself is on: the master switch can also be flipped
 * from the Quick Settings tile, where nothing can ask for a permission.
 */
internal fun postingFeatures(
    rules: List<AppRule>,
    faceDownOnly: Boolean,
    shizukuNotice: Boolean,
): Set<PostingFeature> = buildSet {
    if (shizukuNotice) add(PostingFeature.SHIZUKU_NOTICE)
    if (ForegroundWatchPolicy.plan(enabled = true, rules, faceDownOnly).shouldRun) {
        add(PostingFeature.BACKGROUND_WATCHER)
    }
}

internal fun notificationsAllowed(ctx: Context): Boolean =
    ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

/**
 * Returns a function that runs its argument once the user has answered Android's notification
 * prompt: at once when notifications are allowed already, and also after a refusal, so the caller
 * decides what a refusal means. Android shows no prompt once it was refused twice.
 */
@Composable
internal fun rememberNotificationRequest(): (then: () -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending?.invoke()
        pending = null
    }
    return remember(ctx, launcher) {
        { then ->
            if (notificationsAllowed(ctx)) {
                then()
            } else {
                pending = then
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

/**
 * Asks for the notification permission when a feature that needs it is switched on, wherever in the
 * app that happens (a switch, a saved rule, an import), and never merely because the app opened.
 * Closing the prompt resumes the activity, which starts the watcher again and so shows its
 * notification.
 */
@Composable
internal fun AskWhenNotificationsAreNeeded(store: Store) {
    val rules by store.rules.collectAsStateWithLifecycle()
    val faceDownOnly by store.faceDownOnly.collectAsStateWithLifecycle()
    val shizukuNotice by store.shizukuRecovery.enabled.collectAsStateWithLifecycle()
    val ask = rememberNotificationRequest()
    val posting = postingFeatures(rules, faceDownOnly, shizukuNotice)
    var before by remember { mutableStateOf(posting) }
    LaunchedEffect(posting) {
        val added = posting - before
        before = posting
        if (added.isNotEmpty()) ask {}
    }
}
