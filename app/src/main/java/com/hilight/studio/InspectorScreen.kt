package com.hilight.studio

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.json.JSONArray
import org.json.JSONObject

/**
 * The answer to "why didn't my rule fire?".
 *
 * A per-conversation rule can only match on what the app actually puts in its notification, and apps
 * differ wildly: some set a `shortcutId` and a MessagingStyle sender, some set nothing but a title
 * with the server and channel packed into it. Nothing about that is visible from the outside, so
 * without this screen a rule that never fires is unexplainable — the user cannot tell a bug from an
 * app that simply gives HiLight no name to match on.
 *
 * **Privacy:** message text must never be shown here or leave the device through this screen. The
 * list holds whole notifications, so `MessageInfo.text` is deliberately absent from both the cards
 * and [peeksToJson]. This is the one screen whose whole purpose is to be pasted into a bug report,
 * which makes it the one screen where a private message would end up in a stranger's inbox. Only
 * names, ids and structural facts are surfaced; anything added here later must clear the same bar.
 *
 * The prose lives in `res/values/strings_inspector.xml`, where the same bar is restated, because a
 * translation is one more place a message could be invited in.
 */

/**
 * The recent notifications HiLight has seen, as a dialog.
 *
 * A dialog rather than a destination because this is a diagnostic the user visits once, from the
 * notification access card, and it needs no navigation of its own.
 */
@Composable
fun NotificationInspectorDialog(store: Store, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val peeks by store.recentPeeks.collectAsStateWithLifecycle()
    val rules by store.rules.collectAsStateWithLifecycle()
    // A title is message text for many apps that aren't chats, so it stays hidden until asked for.
    var showTitles by remember { mutableStateOf(false) }

    // Resolved up here because the taps below are not composable scopes, so stringResource cannot be
    // called inside them. Only this constant prose is hoisted; the JSON still waits for the tap.
    val privacyNote = stringResource(R.string.inspector_privacy_note)
    val exportNote = stringResource(R.string.inspector_export_note, privacyNote)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(R.string.inspector_title)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { ButtonLabel(stringResource(R.string.common_close)) }
        },
        text = {
            // One list for the note and the notifications, so the note scrolls away with them: at a
            // large font it would otherwise take the height the notifications need.
            LazyColumn(Modifier.heightIn(max = 560.dp)) {
                item {
                    PixelCard(tone = 3) {
                        Caption(privacyNote)
                        ToggleRow(stringResource(R.string.inspector_show_titles), showTitles) {
                            showTitles = it
                        }
                        if (peeks.isNotEmpty()) {
                            Caption(
                                if (peeks.size == 1) stringResource(R.string.inspector_seen_one)
                                else stringResource(R.string.inspector_seen_many, peeks.size)
                            )
                            // stacks at a large font, where "Copy" showed as "C…"
                            ButtonGroup { buttonModifier ->
                                // built on the tap rather than on every recomposition: the list changes
                                // while the dialog is open, every time a notification arrives
                                Button(
                                    onClick = { copyJson(ctx, exportJson(peeks, exportNote, showTitles)) },
                                    modifier = buttonModifier,
                                ) { ButtonLabel(stringResource(R.string.inspector_copy_json)) }
                                TextButton(
                                    onClick = { shareJson(ctx, exportJson(peeks, exportNote, showTitles)) },
                                    modifier = buttonModifier,
                                ) { ButtonLabel(stringResource(R.string.inspector_send)) }
                            }
                        }
                    }
                }
                if (peeks.isEmpty()) {
                    item {
                        PixelCard(tone = 3) {
                            SectionTitle(stringResource(R.string.inspector_empty_title))
                            Caption(stringResource(R.string.inspector_empty_body))
                            Caption(stringResource(R.string.inspector_empty_access))
                        }
                    }
                } else {
                    // Keyed by the arrival, never by the notification key: the same notification is
                    // re-posted with the same key every time a chat updates, and duplicate keys are
                    // fatal to a lazy list.
                    items(peeks, key = { it.id }) { peek ->
                        val pkg = peek.info.pkg
                        val installed = remember(pkg) {
                            runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
                        }
                        // Offered where no rule answered and the app, still installed, has no
                        // notification rule yet, so the button never opens a second rule beside a first.
                        val canAdd = peek.outcome?.verdict == PeekVerdict.NO_RULE && installed &&
                            notificationAppRule(rules, pkg) == null
                        PeekCard(
                            peek.info, peek.outcome, showTitles,
                            onAddRule = if (canAdd) ({
                                store.requestRuleFor(pkg)
                                onDismiss()
                            }) else null,
                        )
                    }
                }
            }
        },
    )
}

/** One notification, as the matcher sees it. */
@Composable
private fun PeekCard(peek: MessageInfo, outcome: PeekOutcome?, showTitle: Boolean, onAddRule: (() -> Unit)?) {
    val name = peek.displayName
    val decision = outcomeLine(outcome)
    PixelCard(tone = 3) {
        // The distinction that decides whether a rule is even writable, so it is the one thing
        // readable at a glance. A failed read gets its own state rather than being folded into
        // "no name": the two look identical in the fields below, and the advice for each is the
        // opposite of the other's.
        val pill: @Composable () -> Unit = {
            when {
                peek.readFailed ->
                    LivePill(stringResource(R.string.inspector_pill_read_failed), ok = false)
                name != null ->
                    LivePill(stringResource(R.string.inspector_pill_name_found), ok = true)
                else ->
                    LivePill(stringResource(R.string.inspector_pill_no_name), ok = false)
            }
        }
        if (largeFont()) {
            // stacked: beside the pill the package wrapped one letter to a line at a large font
            Text(peek.pkg, style = MaterialTheme.typography.titleSmall)
            pill()
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // the package is bounded so a long one wraps instead of squeezing the pill out of the row
                Text(
                    peek.pkg,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                pill()
            }
        }
        // The decision comes first: it is the answer, and the fields below are the reasons for it.
        if (decision != null) {
            val strong = MaterialTheme.colorScheme.onSurface
            if (onAddRule != null) {
                CaptionAction(decision, stringResource(R.string.rules_add), textColor = strong, onClick = onAddRule)
            } else {
                Caption(decision, color = strong)
            }
        }
        // Stated before the fields rather than after them, because it changes how every line below
        // should be read: those are missing values, not values an app chose to leave out.
        if (peek.readFailed) {
            Caption(stringResource(R.string.inspector_read_failed_note))
        }
        Field(R.string.inspector_field_shortcut_id, peek.shortcutId)
        Field(R.string.inspector_field_sender, peek.sender)
        Field(R.string.inspector_field_conversation, peek.conversationTitle)
        if (showTitle || peek.title.isNullOrBlank()) {
            Field(R.string.inspector_field_title, peek.title)
        } else {
            Caption(stringResource(R.string.inspector_field_title, stringResource(R.string.inspector_hidden)))
        }
        // The one field whose value is a state rather than something the app supplied, so both
        // readings are whole lines and a translator can reword either without a value slot.
        Caption(
            stringResource(
                if (peek.isMessagingStyle) R.string.inspector_field_messaging_style_detected
                else R.string.inspector_field_messaging_style_not_detected
            )
        )
        if (peek.isGroupSummary) {
            Caption(stringResource(R.string.inspector_group_summary))
        }
        // Reassurance only where it is true. A failed read has no name either, and telling the user
        // their app simply names nobody would send them away satisfied from a bug.
        if (name == null && !peek.readFailed) {
            Caption(stringResource(R.string.inspector_no_name_note))
        }
    }
}

/**
 * What HiLight decided, as one line. Null where no decision was recorded, and for a group summary,
 * which the card already explains in its own line.
 *
 * A matched rule is named by its kind, never by its label: see [PeekOutcome].
 */
@Composable
private fun outcomeLine(outcome: PeekOutcome?): String? {
    outcome ?: return null
    val kind = outcome.rule?.let {
        stringResource(
            when (it) {
                RuleKind.CHAT -> R.string.inspector_rule_chat
                RuleKind.PHRASE -> R.string.inspector_rule_keyword
                RuleKind.APP -> R.string.inspector_rule_app
                RuleKind.ANY_APP -> R.string.inspector_rule_any_app
            }
        )
    }
    val blockedBy = when (outcome.verdict) {
        PeekVerdict.HILIGHT_OFF -> R.string.inspector_reason_off
        PeekVerdict.SCREEN_ON -> R.string.suppression_screen_on
        PeekVerdict.NOT_FACE_DOWN -> R.string.suppression_not_face_down
        PeekVerdict.DO_NOT_DISTURB -> R.string.inspector_reason_dnd
        PeekVerdict.QUIET_HOURS -> R.string.suppression_quiet_hours
        PeekVerdict.POWER_SAVER -> R.string.suppression_power_saver
        PeekVerdict.LOW_BATTERY -> R.string.suppression_low_battery
        PeekVerdict.SILENT -> R.string.inspector_reason_silent
        PeekVerdict.GONE -> R.string.inspector_reason_gone
        else -> null
    }
    return when {
        blockedBy != null ->
            kind?.let { stringResource(R.string.inspector_result_blocked, it, stringResource(blockedBy)) }
        outcome.verdict == PeekVerdict.REQUESTED ->
            kind?.let { stringResource(R.string.inspector_result_requested, it) }
        else -> when (outcome.verdict) {
            PeekVerdict.RULE_OFF -> R.string.inspector_result_rule_off
            PeekVerdict.PHRASE_MISSING -> R.string.inspector_result_keyword
            PeekVerdict.APP_EXCLUDED -> R.string.inspector_result_excluded
            PeekVerdict.NO_RULE -> R.string.inspector_result_no_rule
            PeekVerdict.UPDATE -> R.string.inspector_result_update
            PeekVerdict.ONGOING -> R.string.inspector_result_ongoing
            else -> null
        }?.let { stringResource(it) }
    }
}

/**
 * One `label: value` line, where a field the app left empty is worth stating — since its absence is
 * usually the whole answer.
 *
 * [line] is the whole line rather than a label, because a Japanese label takes a particle where
 * English takes a colon, and only the translation can decide where the value sits in it.
 */
@Composable
private fun Field(@StringRes line: Int, value: String?) {
    val shown = value?.takeIf { it.isNotBlank() } ?: stringResource(R.string.common_none)
    Caption(stringResource(line, shown))
}

/**
 * The list as JSON, for pasting into a bug report about a specific app.
 *
 * `MessageInfo.text` is absent by design — see the note at the top of this file — and the same
 * promise is written into the export, so whoever receives it can see what it does not contain. The
 * timestamps are here because they are what the re-post check reads, and a rule that fires once and
 * then never again is diagnosed from them.
 *
 * Every key here is a diagnostic name rather than something a person reads, so the keys stay
 * literals. [note] is the exception: it is prose, so it arrives already resolved from
 * `R.string.inspector_export_note` rather than being read from resources here, which keeps this a
 * plain function over data that a unit test can call without a Context.
 *
 * [outcomes] runs beside [peeks], one decision per notification. It is exported as two fixed codes,
 * the decision and the kind of rule, and never as a rule's name, chat or phrase.
 */
fun peeksToJson(
    peeks: List<MessageInfo>,
    note: String,
    includeTitles: Boolean = false,
    outcomes: List<PeekOutcome?> = emptyList(),
): String {
    val array = JSONArray()
    peeks.forEachIndexed { index, peek ->
        val outcome = outcomes.getOrNull(index)
        array.put(
            JSONObject().apply {
                put("pkg", peek.pkg)
                put("shortcutId", peek.shortcutId ?: JSONObject.NULL)
                put("sender", peek.sender ?: JSONObject.NULL)
                put("conversationTitle", peek.conversationTitle ?: JSONObject.NULL)
                // Titles carry message text for many non-chat apps; exported only when shown.
                put(
                    "title",
                    when {
                        peek.title.isNullOrBlank() -> JSONObject.NULL
                        includeTitles -> peek.title
                        else -> HIDDEN_TITLE
                    },
                )
                put("messagingStyle", peek.isMessagingStyle)
                put("groupSummary", peek.isGroupSummary)
                put("group", peek.isGroup)
                put("usableName", peek.displayName != null)
                // Without this a bug report of a failed read is indistinguishable from an app that
                // names nobody: both arrive as a package and a row of nulls. It is the one field
                // that says which of the two the reader is looking at.
                put("readFailed", peek.readFailed)
                put("messageStampMs", peek.messageStampMs)
                put("postTimeMs", peek.postTimeMs)
                put("result", outcome?.verdict?.code ?: JSONObject.NULL)
                put("rule", outcome?.rule?.code ?: JSONObject.NULL)
            }
        )
    }
    return JSONObject().apply {
        put("note", note)
        put("count", peeks.size)
        put("peeks", array)
    }.toString(2)
}

internal const val HIDDEN_TITLE = "(hidden)"

private fun exportJson(peeks: List<Peek>, note: String, includeTitles: Boolean): String =
    peeksToJson(peeks.map { it.info }, note, includeTitles, peeks.map { it.outcome })

private fun copyJson(ctx: Context, text: String) {
    // the clip label is an identifier the clipboard keys on rather than prose, so it is not a string
    // resource
    val clip = ClipData.newPlainText("hilight-inspector", text).apply {
        // Keeps the keyboard's clipboard preview from showing names and titles.
        description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    Toast.makeText(ctx, ctx.getString(R.string.inspector_copied_toast), Toast.LENGTH_SHORT).show()
}

private fun shareJson(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val title = ctx.getString(R.string.inspector_share_chooser_title)
    ctx.startActivity(Intent.createChooser(send, title))
}
