package com.hilight.studio

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

/** The Google Play edition, com.highlight.studio. The other one is the GitHub edition. */
internal const val PLAY_EDITION = BuildConfig.FLAVOR == "play"

/**
 * Opens Android's notification access setting. Every button that leads there goes through here:
 * Google Play requires the app to say what it reads first, so the Play edition asks before it opens.
 */
@Composable
internal fun rememberNotificationAccessRequest(): () -> Unit {
    val ctx = LocalContext.current
    var explaining by remember { mutableStateOf(false) }
    val open = remember(ctx) { { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
    if (explaining) {
        NotificationAccessDisclosureDialog(
            onDismiss = { explaining = false },
            onContinue = {
                explaining = false
                open()
            },
        )
    }
    return remember(open) { { if (PLAY_EDITION) explaining = true else open() } }
}

/** Explains sensitive notification access before Android asks the user to grant it. */
@Composable
private fun NotificationAccessDisclosureDialog(
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(R.string.notification_access_disclosure_title)) },
        text = {
            Text(
                stringResource(R.string.notification_access_disclosure_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onContinue) {
                ButtonLabel(stringResource(R.string.notification_access_disclosure_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                ButtonLabel(stringResource(R.string.notification_access_disclosure_cancel))
            }
        },
    )
}
