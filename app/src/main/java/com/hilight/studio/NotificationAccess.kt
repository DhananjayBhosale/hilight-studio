package com.hilight.studio

import android.content.Context
import android.provider.Settings

/** The secure setting that lists the notification listeners the user has allowed. */
internal const val LISTENERS_SETTING = "enabled_notification_listeners"

/** Whether HiLight is currently an enabled notification listener. */
internal fun hasNotificationListenerAccess(ctx: Context): Boolean =
    listenerEnabled(
        Settings.Secure.getString(ctx.contentResolver, LISTENERS_SETTING),
        ctx.packageName,
    )

/**
 * [flat] is the Settings.Secure value: flattened component names ("pkg/cls") joined by ':'.
 * Compares package names exactly. A substring test also matched any package whose name merely
 * starts with ours, such as "com.hilight.studio.other".
 */
internal fun listenerEnabled(flat: String?, packageName: String): Boolean =
    !flat.isNullOrEmpty() && flat.split(':').any { it.substringBefore('/').trim() == packageName }
