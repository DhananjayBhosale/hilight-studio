package com.hilight.studio

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A rule's name as it should read now, rather than as it was stored.
 *
 * The catch-all rule has no app to be named after, so its label is written when the rule is created —
 * which means a rule made while the phone was in Japanese would keep its Japanese name after a switch
 * back to English, and the other way round. Resolving it at display time costs nothing and makes the
 * stored label irrelevant for the one rule whose label was never really data.
 */
@Composable
fun ruleLabel(rule: AppRule): String =
    if (rule.isCatchAll) stringResource(R.string.rules_any_app) else rule.label

data class InstalledApp(val pkg: String, val label: String, val info: ApplicationInfo?)

/** [isCopy]: a copied rule, which takes the place of the target app's own rule on save (FAIL-10). */
internal data class RuleEditorState(
    val rule: AppRule,
    val isNew: Boolean,
    val isCopy: Boolean = false,
)

/*
 * The open editor and its unsaved draft survive the activity being recreated (a font size or language
 * change, which the manifest does not handle itself) and process death. A rule already serialises for
 * storage, so the saved form is that JSON.
 */
internal fun encodeRule(rule: AppRule): String = rule.toPrefsJson().toString()

internal fun decodeRule(saved: String): AppRule = AppRule.fromJson(org.json.JSONObject(saved))

internal fun encodeRuleEditor(state: RuleEditorState): String =
    org.json.JSONObject().put("isNew", state.isNew).put("isCopy", state.isCopy)
        .put("rule", state.rule.toPrefsJson()).toString()

internal fun decodeRuleEditor(saved: String): RuleEditorState = org.json.JSONObject(saved).let {
    RuleEditorState(
        AppRule.fromJson(it.getJSONObject("rule")), it.getBoolean("isNew"), it.optBoolean("isCopy"),
    )
}

private val RuleSaver = Saver<AppRule, String>(save = { encodeRule(it) }, restore = ::decodeRule)

private val RuleEditorSaver = Saver<RuleEditorState?, String>(
    save = { it?.let(::encodeRuleEditor) },
    restore = ::decodeRuleEditor,
)

/** "Show X for app Y" rules, plus the per-chat rules nested under the app they belong to. */
@Composable
fun AppRulesScreen(store: Store) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val showUndo = rememberUndoBar()
    val showSaved = rememberActionBar(null)
    val launchPreview = rememberPreviewLauncher(store)
    val previewKey by store.previewKey.collectAsStateWithLifecycle()
    val hiLightOn by store.enabled.collectAsStateWithLifecycle()
    val rules by store.rules.collectAsStateWithLifecycle()
    val screenOffOnly by store.screenOffOnly.collectAsStateWithLifecycle()
    val presets by store.presets.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var exportText by remember { mutableStateOf<String?>(null) }
    var confirmExport by remember { mutableStateOf(false) }
    var importedRules by remember { mutableStateOf<List<AppRule>?>(null) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    val exportRules = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val pending = exportText
        exportText = null
        if (uri != null) scope.launch {
            backupMessage = runCatching {
                // The picker has already created the file. If the activity was recreated while it was
                // open (font size, language, a keyboard), the snapshot is gone: export the rules as
                // they are now rather than leave an empty file and say nothing.
                val snapshot = exportSnapshot(pending) { RuleBackup.encode(store.rules.value) }
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(snapshot.toByteArray(Charsets.UTF_8)) }
                        ?: error("Could not open the selected file")
                }
                resources.getString(R.string.rules_backup_exported)
            }.getOrElse { resources.getString(R.string.rules_export_failed) }
        }
    }
    val importRules = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(RuleBackup.MAX_BYTES + 1) }
                        ?: error("Could not open the selected file")
                    require(bytes.size <= RuleBackup.MAX_BYTES)
                    RuleBackup.decode(bytes.toString(Charsets.UTF_8))
                }
            }.onSuccess { decoded ->
                // Say so before asking, when the file is valid but would go past the rule limit
                // (FAIL-3): the confirm used to be followed by the generic "invalid file" message.
                val tooMany = runCatching { RuleBackup.merge(rules, decoded) }
                    .exceptionOrNull() as? RuleBackup.TooManyRules
                if (tooMany != null) backupMessage = tooManyRulesMessage(resources, tooMany)
                else importedRules = decoded
            }.onFailure { backupMessage = resources.getString(R.string.rules_backup_failed) }
        }
    }

    val privacyRules by store.privacyRules.collectAsStateWithLifecycle()
    val conversations by store.conversations.collectAsStateWithLifecycle()
    val lastMatch by store.lastMatch.collectAsStateWithLifecycle()
    val faceDownNoticeAccepted by store.faceDownNoticeAccepted.collectAsStateWithLifecycle()
    val faceDownState by store.faceDownState.collectAsStateWithLifecycle()
    val faceDownSensorAvailable = remember(ctx) { ForegroundWatcher.hasFaceDownSensor(ctx) }
    var picking by remember { mutableStateOf(false) }
    var scoping by remember { mutableStateOf<InstalledApp?>(null) }
    var pickingChatIn by remember { mutableStateOf<InstalledApp?>(null) }
    var editing by rememberSaveable(stateSaver = RuleEditorSaver) { mutableStateOf<RuleEditorState?>(null) }
    var copyingFrom by remember { mutableStateOf<AppRule?>(null) }
    var editingPrivacy by rememberSaveable(stateSaver = OpenPrivacyRuleSaver) { mutableStateOf<PrivacyRule?>(null) }
    var choosingPrivacyActivity by remember { mutableStateOf(false) }
    /** The [ruleTestKey] or [privacyTestKey] of a rule that was just made, until the list has shown it. */
    var madeRule by remember { mutableStateOf<String?>(null) }
    var privacyPrefilledApp by remember { mutableStateOf<InstalledApp?>(null) }
    var pickingPrivacyAppFor by remember { mutableStateOf<PrivacyActivity?>(null) }
    val learnedPackages = remember(conversations) {
        conversations.mapTo(mutableSetOf()) { it.pkg }
    }

    // The inspector's "Add app rule" lands here: it names the app, and this tab owns the editor.
    // An editor that is already open keeps its draft; the request waits until it closes.
    val ruleRequest by store.ruleRequest.collectAsStateWithLifecycle()
    val editorFree = editing == null
    LaunchedEffect(ruleRequest, editorFree) {
        val pkg = ruleRequest ?: return@LaunchedEffect
        if (!editorFree) return@LaunchedEffect
        store.requestRuleFor(null)
        val label = runCatching {
            ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        editing = ruleForNotification(pkg, label, rules)
    }

    val startWholeAppRule: (InstalledApp) -> Unit = { app ->
        val draft = nextWholeAppRule(app.pkg, app.label, rules)
        if (draft == null) {
            Toast.makeText(ctx, R.string.rules_both_triggers_exist, Toast.LENGTH_SHORT).show()
        } else {
            editing = RuleEditorState(draft, isNew = true)
        }
    }

    // A test button starts its own test, or stops it while it plays. The editor of a rule shares the
    // key of the rule's card, so either one stops what the other started.
    val stopTest: (String) -> Unit = { if (store.previewKey.value == it) store.stopPreview() }
    val testRule: (String, AppRule) -> Unit = { key, rule ->
        if (store.previewKey.value == key) store.stopPreview()
        else scope.launch {
            launchPreview(store.litLook(AppColor.applyTo(rule, ctx)), rule.durationMs, key)
        }
    }
    val testPrivacyRule: (String, PrivacyRule) -> Unit = { key, rule ->
        if (store.previewKey.value == key) store.stopPreview()
        else launchPreview(rule.effectiveLook(), rule.lightMs, key)
    }

    // Only while the screen is started, as in Setup: access can change while the app is in view.
    var notifAccess by remember { mutableStateOf(hasNotificationListenerAccess(ctx)) }
    var usageAccess by remember { mutableStateOf(ForegroundWatcher.hasUsageAccess(ctx)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                notifAccess = hasNotificationListenerAccess(ctx)
                usageAccess = ForegroundWatcher.hasUsageAccess(ctx)
                delay(1500)
            }
        }
    }

    // A keyed lazy list composes only the rules on screen (finding 10): an imported set of up to
    // 500 rules used to be composed, previews and all, every time the tab opened. Group state lives
    // out here so it survives a group scrolling out of view.
    var collapsedGroups by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val groups = remember(rules) { rules.groupBy { it.pkg }.toList() }
    val list = rememberLazyListState()
    // A rule that was just made is shown, wherever in the list it landed.
    LaunchedEffect(madeRule, rules, privacyRules) {
        val made = madeRule ?: return@LaunchedEffect
        // Not yet the lists with the new rule in its place; this runs again when they are.
        if (rules != store.rules.value || privacyRules != store.privacyRules.value) return@LaunchedEffect
        try {
            ruleItemIndex(groups, collapsedGroups, privacyRules, made)?.let { list.showItem(it) }
        } finally {
            if (madeRule == made) madeRule = null
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        item(key = "rules-header", contentType = "header") {
            PixelCard(listMotion(), tone = 2) {
                SectionTitle(stringResource(R.string.rules_section_title))
                if (rules.isEmpty()) {
                    Caption(stringResource(R.string.rules_intro_apps))
                    Caption(stringResource(R.string.rules_intro_messaging))
                }
                RuleBlockWarning(
                    ruleBlock(rules, privacyRules, hiLightOn, notifAccess, usageAccess),
                    onTurnOn = { store.setEnabled(true) },
                )
                Button(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    ButtonLabel(stringResource(R.string.rules_add), maxLines = 2)
                }
                // At a large font the second button moves to the next line instead of breaking mid-word.
                FlowRow {
                    TextButton(onClick = { confirmExport = true }, enabled = rules.isNotEmpty()) {
                        Text(stringResource(R.string.rules_export))
                    }
                    TextButton(onClick = { importRules.launch(arrayOf("application/json", "text/plain")) }) {
                        Text(stringResource(R.string.rules_import))
                    }
                }
            }
        }

        // Preserve the existing cards and editors; only apps with several rules need a group header.
        val usedKeys = HashSet<String>()
        groups.forEach { (pkg, group) ->
            val expanded = pkg !in collapsedGroups
            if (group.size > 1) item(key = "group:$pkg", contentType = "group") {
                RuleGroupHeader(
                    stringResource(R.string.rules_group, ruleLabel(group.first()), group.size),
                    expanded,
                    listMotion(),
                ) { collapsedGroups = if (expanded) collapsedGroups + pkg else collapsedGroups - pkg }
            }
            if (expanded) group.forEachIndexed { index, rule ->
                item(key = usedKeys.addUnique("rule:${rule.id}"), contentType = "rule") {
                    val testKey = ruleTestKey(rule)
                    RuleCard(
                        modifier = listMotion(),
                        rule = rule,
                        chat = knownConversation(rule, conversations),
                        lastMatchedMs = lastMatch[rule.id],
                        testing = previewKey == testKey,
                        onToggle = { store.upsertRule(rule.copy(enabled = it)) },
                        onEdit = { editing = RuleEditorState(rule, isNew = false) },
                        onTest = { testRule(testKey, rule) },
                        onDelete = {
                            stopTest(testKey)
                            val removedAt = store.removeRule(rule)
                            showUndo(
                                resources.getString(
                                    R.string.common_rule_deleted,
                                    rule.conversationName ?: rule.label.ifBlank { rule.pkg },
                                ),
                            ) { store.restoreRule(rule, removedAt) }
                        },
                        onMove = if (group.size > 1) ({ store.moveRule(rule, it) }) else null,
                        canMoveUp = index > 0,
                        canMoveDown = index < group.lastIndex,
                    )
                }
            }
        }

        privacyRules(
            rules = privacyRules,
            isTesting = { previewKey == privacyTestKey(it) },
            onAdd = {
                privacyPrefilledApp = null
                choosingPrivacyActivity = true
            },
            onToggle = { store.upsertPrivacyRule(it.copy(enabled = !it.enabled), replacing = it) },
            onEdit = { editingPrivacy = it },
            onTest = { testPrivacyRule(privacyTestKey(it), it) },
            onDelete = { rule ->
                stopTest(privacyTestKey(rule))
                val removedAt = store.removePrivacyRule(rule)
                showUndo(
                    resources.getString(
                        R.string.common_rule_deleted,
                        resources.getString(
                            if (rule.activity == PrivacyActivity.MICROPHONE) R.string.privacy_microphone_active
                            else R.string.privacy_camera_active
                        ),
                    ),
                ) { store.restorePrivacyRule(rule, removedAt) }
            },
        )
        item(key = "bottom-space", contentType = "space") { Spacer(listMotion().height(28.dp)) }
    }

    if (confirmExport) AlertDialog(
        onDismissRequest = { confirmExport = false },
        title = { Text(stringResource(R.string.rules_export)) },
        text = { Text(stringResource(R.string.rules_backup_privacy)) },
        confirmButton = { TextButton(onClick = {
            confirmExport = false
            runCatching { RuleBackup.encode(rules) }.onSuccess {
                exportText = it
                exportRules.launch("hilight-rules.json")
            }.onFailure {
                val blocking = RuleBackup.ruleWithOverlongKeyword(rules)
                backupMessage = if (blocking != null) {
                    resources.getString(R.string.rules_export_keyword_too_long, blocking.label)
                } else {
                    resources.getString(R.string.rules_export_failed)
                }
            }
        }) { Text(stringResource(R.string.rules_export)) } },
        dismissButton = { TextButton(onClick = { confirmExport = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
    importedRules?.let { imported -> AlertDialog(
        onDismissRequest = { importedRules = null },
        title = { Text(stringResource(R.string.rules_import)) },
        text = { Text(pluralStringResource(R.plurals.rules_import_confirm, imported.size, imported.size)) },
        confirmButton = { TextButton(onClick = {
            importedRules = null
            backupMessage = runCatching {
                val result = store.importRules(imported)
                val added = resources.getQuantityString(R.plurals.rules_import_added, result.added, result.added)
                // Japanese sentences run on without a space.
                val done = added + (if (added.endsWith("。")) "" else " ") +
                    resources.getQuantityString(R.plurals.rules_import_skipped, result.skipped, result.skipped)
                if (result.conflicts.isEmpty()) done else done + "\n\n" + resources.getQuantityString(
                    R.plurals.rules_import_conflicts,
                    result.conflicts.size,
                    result.conflicts.size,
                    result.conflicts.joinToString(", ") { it.conversationName ?: it.label.ifBlank { it.pkg } },
                )
            }.getOrElse {
                if (it is RuleBackup.TooManyRules) tooManyRulesMessage(resources, it)
                else resources.getString(R.string.rules_backup_failed)
            }
        }) { Text(stringResource(R.string.rules_import)) } },
        dismissButton = { TextButton(onClick = { importedRules = null }) { Text(stringResource(R.string.common_cancel)) } },
    ) }
    backupMessage?.let { message -> AlertDialog(
        onDismissRequest = { backupMessage = null },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = { backupMessage = null }) { Text(stringResource(R.string.common_close)) } },
    ) }

    if (picking) {
        AppPickerDialog(
            alsoOffer = learnedPackages,
            onDismiss = { picking = false },
            onPick = { app ->
                picking = false
                // The scope step only appears where a per-chat rule could actually fire, so the
                // ordinary "flash for this app" rule still costs one tap for everything else.
                if (offersConversations(store, app)) scoping = app
                else startWholeAppRule(app)
            },
        )
    }

    scoping?.let { app ->
        RuleScopeDialog(
            appLabel = app.label,
            onDismiss = { scoping = null },
            onPick = { scope ->
                scoping = null
                when (scope) {
                    RuleScope.WHOLE_APP -> startWholeAppRule(app)
                    RuleScope.ONE_CHAT -> pickingChatIn = app
                }
            },
        )
    }

    pickingChatIn?.let { app ->
        ConversationPickerDialog(
            store = store,
            pkg = app.pkg,
            appLabel = app.label,
            onDismiss = { pickingChatIn = null },
            onPicked = { ref ->
                pickingChatIn = null
                // The label stays the app's own and the chat travels beside it: the card shows the
                // app as an overline above the chat, and the matcher needs the two kept apart.
                val fresh = AppRule(
                    pkg = app.pkg,
                    label = app.label,
                    conversationKey = ref.key,
                    conversationName = ref.name,
                    conversationIsGroup = ref.isGroup,
                    color = nextRuleColour(rules),
                )
                // A chat that already has a rule opens that rule instead of a blank one. Both share
                // an id, so saving the blank one would overwrite the colour already chosen for them.
                val stored = existingRuleForChat(rules, fresh.pkg, ref, fresh.trigger)
                editing = RuleEditorState(stored ?: fresh.copy(stableId = java.util.UUID.randomUUID().toString()), isNew = stored == null)
            },
        )
    }

    editing?.let { editor ->
        val rule = editor.rule
        val testKey = ruleTestKey(rule)
        // Closed, the editor may leave no Stop button behind, so its test ends with it.
        DisposableEffect(testKey) { onDispose { stopTest(testKey) } }
        // The one way this rule is saved, for Save and for the two buttons that save and go on.
        val save: (AppRule) -> AppRule = { edited ->
            // Exclusions apply only to notifications; a While open catch-all can't use them, so they
            // aren't kept hidden in it (C-10).
            val draft = edited.withoutUnusedExclusions()
            val saved = if (editor.isCopy) placedCopy(draft, rules) else draft
            // The rule being edited is handed over as well: changing the trigger moves it to a
            // different id, and without the old one the edit would leave a duplicate behind.
            store.upsertRule(saved, replacing = rule)
            if (editor.isNew) {
                // Its app's rules may be folded away; a rule just made is there to be seen.
                collapsedGroups = collapsedGroups - saved.pkg
                madeRule = ruleTestKey(saved)
            }
            editing = null
            saved
        }
        val saveAndSay: (AppRule) -> AppRule = { edited ->
            save(edited).also { showSaved(resources.getString(R.string.rules_saved)) {} }
        }
        RuleEditorDialog(
            rule = rule,
            testing = previewKey == testKey,
            isNew = editor.isNew,
            // The whole rule set travels into the editor because rule identity is derived from
            // fields the editor can change, so only the list can say whether the rule being saved
            // is about to land on top of a different one.
            existing = rules,
            presets = presets,
            learnedPackages = learnedPackages,
            chatIsGroup = rule.conversationIsGroup ||
                knownConversation(rule, conversations)?.isGroup == true,
            screenOffOnly = screenOffOnly,
            onDismiss = { editing = null },
            onSave = { save(it) },
            onTest = { testRule(testKey, it) },
            faceDownNoticeAccepted = faceDownNoticeAccepted,
            faceDownSensorAvailable = faceDownSensorAvailable,
            faceDownState = faceDownState,
            onAcceptFaceDownNotice = store::acceptFaceDownNotice,
            isCopy = editor.isCopy,
            onCopy = if (editor.isNew || rule.isConversationRule) null else ({ copyingFrom = saveAndSay(it) }),
            onAddPrivacy = if (rule.isConversationRule || rule.isCatchAll) null else ({
                saveAndSay(it)
                privacyPrefilledApp = InstalledApp(rule.pkg, rule.label, null)
                choosingPrivacyActivity = true
            }),
        )
    }

    copyingFrom?.let { source ->
        AppPickerDialog(
            alsoOffer = learnedPackages,
            excludePackage = source.pkg,
            onDismiss = { copyingFrom = null },
            onPick = { app ->
                copyingFrom = null
                // An app that already has its own rule for this trigger gets that rule replaced, with
                // a warning, rather than a second one that could never fire (FAIL-10).
                editing = RuleEditorState(
                    copyWholeAppRule(source, app.pkg, app.label), isNew = true, isCopy = true,
                )
            },
        )
    }

    if (choosingPrivacyActivity) {
        PrivacyActivityPickerDialog(
            onDismiss = {
                choosingPrivacyActivity = false
                privacyPrefilledApp = null
            },
            onPick = { activity ->
                choosingPrivacyActivity = false
                val app = privacyPrefilledApp
                privacyPrefilledApp = null
                if (app == null) {
                    pickingPrivacyAppFor = activity
                } else {
                    val fresh = PrivacyRule.default(activity, app.pkg, app.label)
                    editingPrivacy = privacyRules.firstOrNull { it.id == fresh.id } ?: fresh
                }
            },
        )
    }

    pickingPrivacyAppFor?.let { activity ->
        AppPickerDialog(
            alsoOffer = learnedPackages,
            onDismiss = { pickingPrivacyAppFor = null },
            onPick = { app ->
                pickingPrivacyAppFor = null
                val fresh = PrivacyRule.default(activity, app.pkg, app.label)
                editingPrivacy = privacyRules.firstOrNull { it.id == fresh.id } ?: fresh
            },
        )
    }

    editingPrivacy?.let { rule ->
        val testKey = privacyTestKey(rule)
        DisposableEffect(testKey) { onDispose { stopTest(testKey) } }
        PrivacyRuleEditorDialog(
            rule = rule,
            testing = previewKey == testKey,
            existing = privacyRules,
            onDismiss = { editingPrivacy = null },
            onSave = {
                val isNew = privacyRules.none { saved -> saved.id == rule.id }
                store.upsertPrivacyRule(it, replacing = rule)
                if (isNew) madeRule = privacyTestKey(it)
                editingPrivacy = null
            },
            onTest = { testPrivacyRule(testKey, it) },
        )
    }
}

/** Lazy keys must be unique; a duplicated id or name (never expected) gets a suffix. */
internal fun MutableSet<String>.addUnique(key: String): String {
    var unique = key
    var n = 1
    while (!add(unique)) unique = "$key#${n++}"
    return unique
}

/**
 * Where the Apps list shows the rule with this [ruleTestKey] or [privacyTestKey]: its own card, or its
 * app's header while that group is collapsed. The list starts with one header card, only an app with
 * several rules has a header of its own, and the privacy rules follow under theirs.
 */
internal fun ruleItemIndex(
    groups: List<Pair<String, List<AppRule>>>,
    collapsed: Collection<String>,
    privacyRules: List<PrivacyRule>,
    key: String,
): Int? {
    var index = 1
    groups.forEach { (pkg, group) ->
        val expanded = pkg !in collapsed
        val header = if (group.size > 1) 1 else 0
        val position = group.indexOfFirst { ruleTestKey(it) == key }
        if (position >= 0) return if (expanded) index + header + position else index
        index += header + if (expanded) group.size else 0
    }
    val position = privacyRules.indexOfFirst { privacyTestKey(it) == key }
    return if (position >= 0) index + 1 + position else null
}

/** An app's name over its rules; a tap folds them away. */
@Composable
private fun RuleGroupHeader(text: String, expanded: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val state = stringResource(
        if (expanded) R.string.setup_category_expanded else R.string.setup_category_collapsed
    )
    TextButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().semantics { stateDescription = state },
    ) {
        Text(text, Modifier.weight(1f, fill = false))
        ExpandChevron(expanded)
    }
}

/** Names a rule's test in [Store.previewKey]; the rule's card and its editor share it. */
internal fun ruleTestKey(rule: AppRule) = "rule:${rule.id}"

internal fun privacyTestKey(rule: PrivacyRule) = "privacy:${rule.id}"

/** Why the rules that are on can't light, with the one button that fixes it. */
@Composable
private fun RuleBlockWarning(block: RuleBlock?, onTurnOn: () -> Unit) {
    val ctx = LocalContext.current
    val warn: @Composable (Int, Int, () -> Unit) -> Unit = { text, button, onClick ->
        CaptionAction(
            text = stringResource(text),
            button = stringResource(button),
            textColor = MaterialTheme.colorScheme.error,
            onClick = onClick,
        )
    }
    when (block) {
        null -> Unit
        RuleBlock.HILIGHT_OFF -> warn(R.string.rules_blocked_off, R.string.style_turn_on, onTurnOn)
        RuleBlock.NOTIFICATION_ACCESS ->
            warn(R.string.rules_blocked_notification, R.string.chat_open_notification_access) {
                ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        RuleBlock.USAGE_ACCESS -> warn(R.string.rules_blocked_usage, R.string.setup_open_usage_access) {
            ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }
}

/**
 * Should picking [app] offer the extra "one contact or chat" step?
 *
 * Never for the catch-all: a conversation rule is only ever resolved within one package, so one
 * attached to the "any app" sentinel could not match anything and would look broken instead.
 */
private fun offersConversations(store: Store, app: InstalledApp): Boolean =
    app.pkg != AppRule.ANY_APP &&
        (store.conversationsFor(app.pkg).isNotEmpty() || MessagingApps.looksLikeMessaging(app.pkg))

/**
 * One rule.
 *
 * [chat] is the conversation this rule names as HiLight last saw it, which is where the group badge
 * comes from — the rule itself stores only what the matcher needs. [lastMatchedMs] is null when the
 * rule has never fired, and saying so plainly matters: a per-contact rule that silently matches
 * nothing looks identical to one that works until the day you need it.
 */
@Composable
private fun RuleCard(
    rule: AppRule,
    chat: ConversationRef?,
    lastMatchedMs: Long?,
    /** Whether this rule's own test is playing, so its button says Stop. */
    testing: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
    /** Moves the rule up (-1) or down (1) among its app's rules; null when it is the only one. */
    onMove: ((Int) -> Unit)?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val perChat = rule.isConversationRule
    val context = LocalContext.current
    val iconColor by produceState<Int?>(null, rule.pkg, rule.useAppColor) {
        value = if (rule.useAppColor && !rule.isCatchAll) AppColor.colorFor(context, rule.pkg) else null
    }
    val shownColor = if (rule.useAppColor) iconColor ?: rule.color else rule.color
    // A per-chat rule is inset and a shade darker than the cards around it, so it reads as hanging
    // off the app above rather than as another app of its own.
    PixelCard(
        modifier = if (perChat) modifier.padding(start = 14.dp) else modifier,
        tone = if (perChat) 0 else 1,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIcon(rule.pkg)
                Column {
                    if (perChat) {
                        Caption(ruleLabel(rule))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                rule.conversationName ?: ruleLabel(rule),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                            )
                            // The rule's own field is consulted alongside the learned chat because
                            // the learned list is not a reliable source for this: it is capped at
                            // ConversationRef.MAX_REMEMBERED, the user can clear it from the setup
                            // screen, and a rule made through the contact picker was never in it at
                            // all. Reading only the list made the badge vanish in all three cases,
                            // which is exactly what conversationIsGroup was added to prevent.
                            when {
                                chat?.isGroup == true || rule.conversationIsGroup ->
                                    ConversationBadge(stringResource(R.string.chat_badge_group))

                                rule.includeGroups ->
                                    ConversationBadge(stringResource(R.string.rules_badge_groups_too))
                            }
                        }
                    } else {
                        Text(
                            ruleLabel(rule),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    // One format string rather than three fragments joined with a separator: the
                    // order of "what it looks like" and "when it fires" is not the same in every
                    // language, and neither is the punctuation between them.
                    val pattern = stringResource(rule.pattern.labelRes)
                    val trigger = stringResource(
                        if (rule.trigger == Trigger.NOTIFICATION) R.string.rules_trigger_notification_short
                        else R.string.rules_trigger_foreground_short
                    )
                    val colour = when {
                        !rule.pattern.usesColor -> null
                        rule.randomColor -> stringResource(R.string.rules_card_random_colour)
                        rule.useAppColor -> stringResource(R.string.rules_card_app_colour)
                        else -> null
                    }
                    Caption(
                        if (colour == null) stringResource(R.string.rules_card_summary, pattern, trigger)
                        else stringResource(R.string.rules_card_summary_colour, pattern, colour, trigger)
                    )
                    val conditions = ruleConditions(rule)
                    if (conditions.isNotEmpty()) {
                        Caption(conditions.map { stringResource(it) }.joinToString(" · "))
                    }
                    if (rule.keyword.isNotBlank()) Caption(stringResource(R.string.rules_keyword_summary, rule.keyword))
                    if (rule.trigger == Trigger.NOTIFICATION) {
                        // "Matched", not "fired": the match is recorded even when a guard — quiet
                        // hours, the battery floor, the master switch — swallowed the flash, and
                        // "your rule matched but quiet hours ate it" is the more useful answer.
                        Caption(
                            if (lastMatchedMs != null) {
                                stringResource(
                                    R.string.rules_last_matched, relativeAgo(lastMatchedMs),
                                )
                            } else {
                                stringResource(R.string.rules_not_matched_yet)
                            }
                        )
                    }
                }
            }
            val switchName = stringResource(
                R.string.common_rule_switch,
                if (perChat) rule.conversationName ?: ruleLabel(rule) else ruleLabel(rule),
            )
            Switch(
                checked = rule.enabled,
                onCheckedChange = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggle(it)
                },
                modifier = Modifier.semantics { contentDescription = switchName },
            )
        }
        LedStrip(
            rule.pattern,
            rule.effectiveLook(shownColor),
            active = rule.enabled,
            heightDp = 34,
        )
        if (onMove == null) {
            ButtonGroup { buttonModifier ->
                FilledTonalButton(onClick = onEdit, modifier = buttonModifier) {
                    ButtonLabel(stringResource(R.string.common_edit))
                }
                TestButton(testing, onTest, buttonModifier)
                TextButton(onClick = onDelete, modifier = buttonModifier) {
                    ButtonLabel(stringResource(R.string.common_delete))
                }
            }
        } else {
            // Five buttons share a phone's width only with narrow padding; where the font is too
            // large even for that, the arrows take the next line.
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val tight = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = onEdit, contentPadding = tight) {
                        ButtonLabel(stringResource(R.string.common_edit))
                    }
                    TestButton(testing, onTest, contentPadding = tight)
                    TextButton(onClick = onDelete, contentPadding = tight) {
                        ButtonLabel(stringResource(R.string.common_delete))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MoveButton(Icons.Rounded.ArrowUpward, R.string.rules_move_up, canMoveUp) { onMove(-1) }
                    MoveButton(Icons.Rounded.ArrowDownward, R.string.rules_move_down, canMoveDown) { onMove(1) }
                }
            }
        }
    }
}

@Composable
private fun MoveButton(icon: ImageVector, @StringRes nameRes: Int, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        // 40 dp wide in the row instead of 48; the touch area still reaches 48 dp.
        modifier = Modifier.size(width = 40.dp, height = 48.dp),
    ) { Icon(icon, contentDescription = stringResource(nameRes)) }
}

@Composable
fun AppPickerDialog(
    onDismiss: () -> Unit,
    onPick: (InstalledApp) -> Unit,
    /** Packages learned from named notifications, beyond those with a launcher activity. */
    alsoOffer: Set<String> = emptySet(),
    /** Used by Copy settings so the source cannot be selected as its own destination. */
    excludePackage: String? = null,
    hidePackages: Set<String> = emptySet(),
) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    // Null until the list has loaded, which is not the same as nothing found.
    val apps by produceState<List<InstalledApp>?>(null, alsoOffer, excludePackage, hidePackages) {
        value = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val launchable = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launcherApps = pm.queryIntentActivities(launchable, 0)
                .mapNotNull { ri ->
                    val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
                    InstalledApp(ai.packageName, pm.getApplicationLabel(ai).toString(), ai)
                }
            val launcherPackages = launcherApps.mapTo(mutableSetOf()) { it.pkg }
            val learnedOnly = (alsoOffer - launcherPackages).mapNotNull { pkg ->
                runCatching {
                    val ai = pm.getApplicationInfo(pkg, 0)
                    InstalledApp(pkg, pm.getApplicationLabel(ai).toString(), ai)
                }.getOrNull()
            }
            (launcherApps + learnedOnly)
                .distinctBy { it.pkg }
                .filterNot { it.pkg == excludePackage || it.pkg in hidePackages }
                .sortedBy { it.label.lowercase() }
        }
    }

    // The catch-all is not an installed app, so its name is HiLight's own word for it rather than
    // something the package manager can be asked for — and it travels into the rule as the label.
    val anyAppLabel = stringResource(R.string.rules_any_app)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        confirmButton = {
            TextButton(onClick = onDismiss) { ButtonLabel(stringResource(R.string.common_cancel)) }
        },
        title = { Text(stringResource(R.string.rules_picker_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.rules_picker_search)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                val shown = apps?.filter { it.label.contains(query, ignoreCase = true) }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    // a rule that covers every app without one of its own
                    if (excludePackage != AppRule.ANY_APP) {
                        item(key = AppRule.ANY_APP) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onPick(InstalledApp(AppRule.ANY_APP, anyAppLabel, null))
                                    }
                                    .padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Apps, contentDescription = null)
                                }
                                Column {
                                    Text(anyAppLabel, style = MaterialTheme.typography.bodyLarge)
                                    Caption(stringResource(R.string.rules_any_app_caption))
                                }
                            }
                        }
                    }
                    if (shown.isNullOrEmpty()) item(key = "status") {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (shown == null) CircularProgressIndicator(Modifier.size(24.dp))
                            else Caption(stringResource(R.string.rules_picker_none))
                        }
                    }
                    items(shown.orEmpty(), key = { it.pkg }) { app ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(app) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            AppIcon(app.pkg)
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
    )
}

/** The icon of [pkg]; the Apps symbol stands in for Any app and for an app that is gone. */
@Composable
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    // Null while it loads, so the symbol doesn't flash before the icon.
    val icon by produceState<Result<ImageBitmap>?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(80, 80).asImageBitmap() }
        }
    }
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        icon?.fold(
            onSuccess = { Image(it, contentDescription = null, modifier = Modifier.size(32.dp)) },
            onFailure = { Icon(Icons.Rounded.Apps, contentDescription = null) },
        )
    }
}

/** A tap beside a rule editor must not throw its changes away; Back and Cancel still do. */
internal val EDITOR_DIALOG = DialogProperties(dismissOnClickOutside = false)

/** The scrolling form of a rule editor, with its test button always in reach right below it. */
@Composable
internal fun RuleEditorForm(
    testing: Boolean,
    onTest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
        TestButton(testing, onTest, Modifier.fillMaxWidth(), stringResource(R.string.rules_test_on_leds))
    }
}

/**
 * The rule editor.
 *
 * [chatIsGroup] says whether the conversation this rule names is itself a group, which decides
 * whether the "also in groups" toggle means anything: a rule naming a group already fires for
 * everything said in it, so the toggle would be a control that does nothing.
 *
 * [existing] is every saved rule, needed because [AppRule.id] is built out of the package, the
 * trigger and the conversation — two of which this dialog can change. Saving is id-keyed, so an edit
 * that walks onto another rule's id replaces it, and only the full list can see that coming.
 */
@Composable
internal fun RuleEditorDialog(
    rule: AppRule,
    isNew: Boolean,
    existing: List<AppRule>,
    presets: List<Preset>,
    learnedPackages: Set<String>,
    chatIsGroup: Boolean,
    /** The global "Only while the screen is off" setting, which While open rules can never pass. */
    screenOffOnly: Boolean,
    testing: Boolean,
    onDismiss: () -> Unit,
    onSave: (AppRule) -> Unit,
    onTest: (AppRule) -> Unit,
    faceDownNoticeAccepted: Boolean,
    faceDownSensorAvailable: Boolean,
    faceDownState: FaceDownState,
    onAcceptFaceDownNotice: () -> Unit,
    onCopy: ((AppRule) -> Unit)?,
    onAddPrivacy: ((AppRule) -> Unit)?,
    /** A copied rule: saving replaces this app's own rule for the same trigger (FAIL-10). */
    isCopy: Boolean = false,
) {
    var r by rememberSaveable(stateSaver = RuleSaver) { mutableStateOf(rule) }
    // Saved with the draft: an open picker or notice survives a font or language change too.
    var confirmingFaceDown by rememberSaveable { mutableStateOf(false) }
    var pickingPreset by rememberSaveable { mutableStateOf(false) }
    var pickingExcludedApp by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    var iconColor by remember(r.pkg) { mutableStateOf<Int?>(null) }
    LaunchedEffect(r.pkg, r.useAppColor) {
        iconColor = if (r.useAppColor && !r.isCatchAll) AppColor.colorFor(ctx, r.pkg) else null
    }
    val previewRule = if (r.useAppColor) r.copy(color = iconColor ?: r.color) else r

    // Store.ruleFor lights only the first enabled While open rule for an app (N-21).
    val replaced = remember(r, existing) { if (isCopy) ruleReplacedByCopy(r, existing) else null }
    val replacesExisting = replaced != null
    val showOrderHint = remember(r, existing) {
        showsRuleOrderHint(r, existing.filterNot { it.id == rule.id || it.id == replaced?.id })
    }
    val shadowsWhileOpen = remember(r, existing) {
        !replacesExisting && duplicatesWhileOpenRule(existing, r)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = EDITOR_DIALOG,
        shape = MaterialTheme.shapes.extraLarge,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (r.isConversationRule) {
                        stringResource(
                            R.string.rules_editor_title_chat,
                            ruleLabel(r),
                            r.conversationName.orEmpty(),
                        )
                    } else {
                        ruleLabel(r)
                    }
                )
                // In the fixed title, not the scrolling form: Save is always visible, so the
                // warning must be too, including when an edit makes it appear.
                if (replacesExisting) {
                    Caption(stringResource(R.string.rules_copy_replace_warning))
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(r) }) {
                ButtonLabel(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { ButtonLabel(stringResource(R.string.common_cancel)) }
        },
        text = {
            RuleEditorForm(testing, onTest = { onTest(r) }) {
                LedStrip(
                    r.pattern,
                    previewRule.effectiveLook(),
                    heightDp = 38,
                )

                if (r.isConversationRule) {
                    // A per-chat rule is resolved from a posted notification, so "while open" has
                    // nothing to read a sender out of. Offering it here would only let the user
                    // build a rule that can never match.
                    Caption(stringResource(R.string.rules_per_chat_notifications_only))
                    ConversationMatchNote(
                        edited = r,
                        stored = rule,
                        onForgetKey = { r = r.copy(conversationKey = null) },
                    )
                } else {
                    // Both labels are read before the selector rather than inside its label lambda,
                    // which is a plain function and so cannot reach a resource itself.
                    val onNotification = stringResource(R.string.rules_trigger_notification)
                    val whileOpen = stringResource(R.string.rules_trigger_foreground)
                    SegmentedSelector(
                        options = listOf(Trigger.NOTIFICATION, Trigger.FOREGROUND),
                        selected = r.trigger,
                        label = { if (it == Trigger.NOTIFICATION) onNotification else whileOpen },
                        onSelect = { r = r.copy(trigger = it, useAppColor = if (it == Trigger.NOTIFICATION) r.useAppColor else false) },
                    )
                    if (showOrderHint) Caption(stringResource(R.string.rules_priority_hint))
                    if (r.trigger == Trigger.FOREGROUND && screenOffOnly) {
                        Caption(stringResource(R.string.rules_while_open_screen_off_warning))
                    }
                }

                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    FilledTonalButton(onClick = { pickingPreset = true }) {
                        ButtonLabel(stringResource(R.string.rules_use_saved_look))
                    }
                }
                Unfold(
                    open = r.pattern != Pattern.CUSTOM && r.pattern.usesColor,
                    gap = 14.dp,
                    control = {
                        PatternCarousel(
                            selected = r.pattern,
                            options = Pattern.entries.filter { it != Pattern.OFF && it != Pattern.CUSTOM },
                            onSelect = { r = r.copy(pattern = it) },
                        )
                    },
                ) {
                    if (r.trigger == Trigger.NOTIFICATION) Unfold(
                        open = r.useAppColor,
                        gap = 14.dp,
                        control = {
                            ToggleRow(stringResource(R.string.rules_app_color), r.useAppColor) {
                                r = r.copy(useAppColor = it, randomColor = if (it) false else r.randomColor)
                            }
                        },
                    ) { Caption(stringResource(R.string.rules_app_color_hint)) }
                    Unfold(
                        open = !r.randomColor,
                        gap = 14.dp,
                        control = {
                            ToggleRow(
                                stringResource(R.string.rules_random_colour_each_time), r.randomColor,
                            ) { r = r.copy(randomColor = it, useAppColor = if (it) false else r.useAppColor) }
                        },
                    ) {
                        Unfold(
                            open = r.pattern == Pattern.GRADIENT,
                            gap = 14.dp,
                            control = { ColorPicker(r.color, { r = r.copy(color = it, useAppColor = false) }) },
                        ) {
                            Caption(stringResource(R.string.rules_gradient_second_colour))
                            ColorPicker(r.effectiveLook().secondColor, {
                                r = r.withLook(r.effectiveLook().copy(secondColor = it))
                            })
                        }
                    }
                }
                if (r.pattern == Pattern.CUSTOM) {
                    Caption(stringResource(R.string.rules_custom_saved_look))
                }

                if (r.pattern.usesSpeed) {
                    PixelSlider(
                        stringResource(R.string.rules_time_per_cycle),
                        r.speedMs.toFloat(),
                        150f..5000f,
                        { r = r.copy(speedMs = it.toInt()) },
                        typeInSeconds = true,
                    ) { formatDuration(it.toInt()) }
                    r.pattern.cycleMeaningRes?.let { Caption(stringResource(it)) }
                }
                PixelSlider(
                    stringResource(R.string.rules_brightness), r.brightness, 0.05f..1f,
                    { r = r.copy(brightness = it) },
                ) { stringResource(R.string.common_percent, (it * 100).toInt()) }

                if (r.trigger == Trigger.NOTIFICATION) {
                    GatedDurationSlider(
                        label = stringResource(R.string.rules_show_for),
                        valueMs = r.durationMs,
                        minMs = 2_000,
                        safeMaxMs = Limits.WARN_ABOVE_MS,
                        extendedMaxMs = Limits.RULE_MAX_MS,
                        unlockLabel = stringResource(R.string.rules_allow_one_minute),
                        warnFirst = stringResource(R.string.rules_duration_warn_first_title) to
                            stringResource(R.string.rules_duration_warn_first_body),
                        warnSecond = stringResource(R.string.rules_duration_warn_second_title) to
                            stringResource(R.string.rules_duration_warn_second_body),
                        onChange = { r = r.copy(durationMs = it) },
                    )
                    val keywordTooLong = r.keyword.length > RuleBackup.MAX_KEYWORD
                    OutlinedTextField(
                        value = r.keyword,
                        onValueChange = { r = r.copy(keyword = RuleBackup.keywordEdit(r.keyword, it)) },
                        label = { Text(stringResource(R.string.rules_keyword_label)) },
                        isError = keywordTooLong,
                        supportingText = if (keywordTooLong) {
                            { Text(stringResource(R.string.rules_keyword_too_long)) }
                        } else null,
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (r.isCatchAll) {
                        TextButton(onClick = { pickingExcludedApp = true }) {
                            ButtonLabel(stringResource(R.string.rules_exclude_app))
                        }
                        Caption(stringResource(R.string.rules_exclude_app_hint))
                        r.excludedPackages.sorted().forEach { pkg ->
                            val label = remember(pkg) {
                                runCatching {
                                    ctx.packageManager.getApplicationLabel(
                                        ctx.packageManager.getApplicationInfo(pkg, 0)
                                    ).toString()
                                }.getOrDefault(pkg)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    r = r.copy(excludedPackages = r.excludedPackages - pkg)
                                }) { ButtonLabel(stringResource(R.string.rules_remove_exclusion)) }
                            }
                        }
                    }
                    if (r.isConversationRule) {
                        if (chatIsGroup) {
                            Caption(stringResource(R.string.rules_chat_is_group))
                        } else {
                            ToggleRow(
                                stringResource(R.string.rules_include_groups), r.includeGroups,
                            ) {
                                r = r.copy(includeGroups = it)
                            }
                        }
                    }
                    ToggleRow(
                        stringResource(R.string.rules_only_screen_off), r.onlyWhenScreenOff,
                    ) {
                        r = r.copy(onlyWhenScreenOff = it)
                    }
                    Unfold(
                        open = r.onlyWhenFaceDown,
                        gap = 14.dp,
                        control = {
                            ToggleRow(
                                label = stringResource(R.string.rules_only_face_down),
                                checked = r.onlyWhenFaceDown,
                                // Keep a restored/copied rule switchable off if this phone lacks the sensor.
                                enabled = faceDownSensorAvailable || r.onlyWhenFaceDown,
                            ) { wanted ->
                                when {
                                    !wanted -> r = r.copy(onlyWhenFaceDown = false)
                                    faceDownNoticeAccepted -> r = r.copy(onlyWhenFaceDown = true)
                                    else -> confirmingFaceDown = true
                                }
                            }
                        },
                    ) {
                        Caption(stringResource(R.string.face_down_caution))
                        if (faceDownSensorAvailable && !isNew) {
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
                                            FaceDownState.NOT_FACE_DOWN ->
                                                R.string.face_down_state_not_face_down
                                            FaceDownState.UNAVAILABLE ->
                                                R.string.face_down_state_unavailable
                                            FaceDownState.STALE -> R.string.face_down_state_stale
                                            FaceDownState.START_FAILED ->
                                                R.string.face_down_state_start_failed
                                        }
                                    ),
                                    ok = faceDownState == FaceDownState.FACE_DOWN,
                                )
                            }
                        }
                    }
                    if (!faceDownSensorAvailable) Caption(stringResource(R.string.face_down_no_sensor))
                    ToggleRow(stringResource(R.string.rules_ignore_silent), r.ignoreSilent) {
                        r = r.copy(ignoreSilent = it)
                    }
                    Unfold(
                        open = r.repeatWhilePending,
                        gap = 14.dp,
                        control = {
                            ToggleRow(stringResource(R.string.rules_repeat_pending), r.repeatWhilePending) {
                                r = r.copy(repeatWhilePending = it)
                            }
                        },
                    ) {
                        Caption(stringResource(R.string.rules_repeat_pending_hint))
                        Caption(stringResource(R.string.rules_repeat_sleep_hint))
                        SegmentedSelector(
                            options = listOf(1000, 2000, 3000), selected = r.safeRepeatPulseMs,
                            label = { formatDuration(it) },
                            onSelect = { r = r.copy(repeatPulseMs = it, repeatIntervalMs = r.repeatIntervalMs.coerceAtLeast(it * 5)) },
                        )
                        Caption(stringResource(R.string.rules_repeat_pulse_hint))
                        PixelSlider(
                            stringResource(R.string.rules_repeat_interval),
                            r.safeRepeatIntervalMs.toFloat(), (r.safeRepeatPulseMs * 5).toFloat()..60_000f,
                            { r = r.copy(repeatIntervalMs = it.toInt()) },
                            typeInSeconds = true,
                        ) { formatDuration(it.toInt()) }
                    }
                }

                if (onCopy != null) {
                    TextButton(onClick = { onCopy(r) }, modifier = Modifier.fillMaxWidth()) {
                        ButtonLabel(stringResource(R.string.rules_copy_settings))
                    }
                }

                if (onAddPrivacy != null) {
                    TextButton(onClick = { onAddPrivacy(r) }, modifier = Modifier.fillMaxWidth()) {
                        ButtonLabel(stringResource(R.string.privacy_add_for_app), maxLines = 3)
                    }
                }

                // Last in the column, so it is the final thing read before Save. The save is not
                // blocked; only the silence was the problem.
                if (shadowsWhileOpen) {
                    Caption(stringResource(R.string.rules_while_open_duplicate_warning))
                }
            }
        },
    )

    if (pickingPreset) {
        AlertDialog(
            onDismissRequest = { pickingPreset = false },
            title = { Text(stringResource(R.string.rules_use_saved_look)) },
            confirmButton = {
                TextButton(onClick = { pickingPreset = false }) {
                    ButtonLabel(stringResource(R.string.common_cancel))
                }
            },
            text = {
                val available = presets.filter { it.ambient.pattern != Pattern.OFF }
                if (available.isEmpty()) {
                    Text(stringResource(R.string.rules_saved_look_empty))
                } else {
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(available, key = { it.name }) { preset ->
                            TextButton(onClick = {
                                r = r.withLook(preset.ambient).copy(useAppColor = false)
                                pickingPreset = false
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(preset.name)
                            }
                        }
                    }
                }
            },
        )
    }
    if (pickingExcludedApp) {
        AppPickerDialog(
            alsoOffer = learnedPackages,
            excludePackage = AppRule.ANY_APP,
            // Already excluded apps would be a silent no-op (N-25).
            hidePackages = r.excludedPackages,
            onDismiss = { pickingExcludedApp = false },
            onPick = {
                r = r.copy(excludedPackages = r.excludedPackages + it.pkg)
                pickingExcludedApp = false
            },
        )
    }

    if (confirmingFaceDown) {
        FaceDownConsentDialog(
            onAccepted = {
                onAcceptFaceDownNotice()
                r = r.copy(onlyWhenFaceDown = true)
                confirmingFaceDown = false
            },
            onDismiss = { confirmingFaceDown = false },
        )
    }
}

/**
 * What a per-chat rule matches on, and the way out of a chat id that has gone stale.
 *
 * A stored chat id is the better matcher — it survives the contact being renamed — but it is not
 * permanent. Reinstalling the app, restoring a backup, or the OS regenerating a dynamic shortcut all
 * hand the same chat a new id, and the matcher then refuses the notification outright: a key on both
 * sides that differs means a genuinely different chat, which is the right call everywhere except
 * here. The rule goes on looking correct and never fires again, so there has to be a way to say
 * "learn it afresh" without deleting the rule and rebuilding its colour from scratch.
 *
 * [edited] is the rule as this dialog currently has it and [stored] the rule as saved, which is how
 * a cleared key can be reported as pending rather than as a rule that never had one.
 */
@Composable
private fun ConversationMatchNote(edited: AppRule, stored: AppRule, onForgetKey: () -> Unit) {
    val hasKey = !edited.conversationKey.isNullOrBlank()
    val keyDropped = !hasKey && !stored.conversationKey.isNullOrBlank()

    Caption(
        when {
            hasKey -> stringResource(R.string.rules_match_by_id)
            keyDropped -> stringResource(R.string.rules_match_id_dropped)
            else -> stringResource(R.string.rules_match_by_name, edited.label)
        }
    )

    /*
     * The key may only be dropped when a usable name is left behind.
     *
     * ConversationMatch.isMatchable on its own is not enough of a guard: it answers true for a rule
     * with neither key nor name, because such a rule is no longer a conversation rule at all. Saving
     * that would silently widen a colour meant for one person into one for every notification the app
     * posts, which is a far worse outcome than a stale id. So the rule must still be about a chat
     * after the key goes, and that chat's name must still survive normalisation.
     */
    if (hasKey) {
        val withoutKey = edited.copy(conversationKey = null)
        if (withoutKey.isConversationRule && ConversationMatch.isMatchable(withoutKey)) {
            TextButton(onClick = onForgetKey) {
                ButtonLabel(stringResource(R.string.rules_relearn_chat))
            }
            Caption(stringResource(R.string.rules_relearn_hint))
        }
    }
}

/** The real reason an otherwise valid backup was not imported: the total rule limit. */
private fun tooManyRulesMessage(
    resources: android.content.res.Resources,
    error: RuleBackup.TooManyRules,
): String = resources.getQuantityString(
    R.plurals.rules_import_too_many,
    error.total,
    error.total,
    RuleBackup.MAX_RULES,
)

/** The text to write for a rules export: the snapshot taken when it was confirmed, else [encodeNow]. */
internal fun exportSnapshot(pending: String?, encodeNow: () -> String): String = pending ?: encodeNow()
