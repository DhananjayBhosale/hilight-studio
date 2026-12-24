package com.hilight.studio

/** Prefer the missing trigger for a second rule; additional rules get independent identities. */
internal fun nextWholeAppRule(
    pkg: String,
    label: String,
    existing: List<AppRule>,
): AppRule? {
    val used = existing.filter { it.pkg == pkg && !it.isConversationRule }.map { it.trigger }.toSet()
    val trigger = if (Trigger.NOTIFICATION in used && Trigger.FOREGROUND !in used)
        Trigger.FOREGROUND else Trigger.NOTIFICATION
    return AppRule(
        pkg = pkg, label = label, trigger = trigger, color = nextRuleColour(existing),
        stableId = java.util.UUID.randomUUID().toString(),
    )
}

/** The whole-app notification rule [pkg] already has, with or without a phrase. */
internal fun notificationAppRule(rules: List<AppRule>, pkg: String): AppRule? =
    rules.firstOrNull { it.pkg == pkg && !it.isConversationRule && it.trigger == Trigger.NOTIFICATION }

/**
 * The rule the inspector's "Add app rule" opens for [pkg]. A notification asked for it, so it is a
 * notification rule even where [nextWholeAppRule] would offer While open; an app that has one
 * already gets that rule to edit instead of a second beside it.
 */
internal fun ruleForNotification(pkg: String, label: String, existing: List<AppRule>): RuleEditorState =
    notificationAppRule(existing, pkg)?.let { RuleEditorState(it, isNew = false) }
        ?: RuleEditorState(
            AppRule(
                pkg = pkg, label = label, trigger = Trigger.NOTIFICATION, color = nextRuleColour(existing),
                stableId = java.util.UUID.randomUUID().toString(),
            ),
            isNew = true,
        )

/**
 * The order in which new rules take their colours. Green stays first, so a first rule looks as it
 * always did; after it come the colours that are easiest to tell from the ones already taken. Every
 * entry is one of [PRESET_COLORS], so the editor opens with a swatch selected and a name to read out.
 */
internal val NEW_RULE_COLOURS: List<Int> = listOf(
    0xFF00E676, 0xFF00E5FF, 0xFF7C4DFF, 0xFFFF6D00, 0xFFFF4081,
    0xFF2979FF, 0xFFFFD600, 0xFFFF1744, 0xFFFF80AB, 0xFFFFFFFF,
).map { it.toInt() }

/**
 * The colour a new rule starts with: the first of [NEW_RULE_COLOURS] no rule in [existing] shows,
 * or the least used one once all are taken. Every new rule used to start green, so two contacts or
 * five apps lit alike until each was edited. A rule that makes its own colours (random, app icon,
 * Rainbow, a per-LED preset) takes none from the list; a gradient takes both of its ends.
 */
internal fun nextRuleColour(existing: List<AppRule>): Int {
    val taken = existing.filter { it.showsOwnColour }
        .flatMap { if (it.pattern == Pattern.GRADIENT) setOf(it.color, it.effectiveLook().secondColor) else setOf(it.color) }
        .groupingBy { it }.eachCount()
    return NEW_RULE_COLOURS.minBy { taken[it] ?: 0 }
}

/** True when the rule lights in the colour it stores. */
private val AppRule.showsOwnColour: Boolean
    get() = !randomColor && !useAppColor && pattern.usesColor && pattern != Pattern.CUSTOM

/** Copies portable settings to another app while dropping notification identity tied to the source. */
internal fun copyWholeAppRule(
    source: AppRule,
    targetPkg: String,
    targetLabel: String,
): AppRule {
    require(!source.isConversationRule) { "conversation rules cannot be copied between apps" }
    return source.copy(
        stableId = java.util.UUID.randomUUID().toString(),
        pkg = targetPkg,
        label = targetLabel,
        keyword = "",
        conversationKey = null,
        conversationName = null,
        includeGroups = false,
        conversationIsGroup = false,
    )
}

/**
 * The rule that saving a copied rule replaces (FAIL-10): the target app's own whole-app rule for
 * the trigger and the text [copy] has now, because a second one could never fire (the first always
 * wins). Null when there is none; a copy with a different text stands beside the others. Asked
 * again on every edit, so changing the trigger or the text never replaces an unrelated rule.
 */
internal fun ruleReplacedByCopy(copy: AppRule, existing: List<AppRule>): AppRule? =
    existing.firstOrNull {
        it.pkg == copy.pkg && it.trigger == copy.trigger && !it.isConversationRule &&
            it.matchedText.equals(copy.matchedText, ignoreCase = true)
    }

/** The text condition as it is matched, or empty for a rule without one. */
private val AppRule.matchedText: String
    get() = if (isTextRule) keyword.trim() else ""

/** Only a notification rule has a text condition; While open ignores one left over from an edit. */
private val AppRule.isTextRule: Boolean
    get() = trigger == Trigger.NOTIFICATION && keyword.isNotBlank()

/**
 * The copy [draft] as it is saved: in the place and identity of the rule it replaces. What belongs to that
 * app rather than to the copied look stays: its excluded apps, and being switched on.
 */
internal fun placedCopy(draft: AppRule, existing: List<AppRule>): AppRule {
    // Text typed before the trigger was switched to While open is hidden there, and is dropped.
    val copy = if (draft.trigger == Trigger.FOREGROUND) draft.copy(keyword = "") else draft
    val own = ruleReplacedByCopy(copy, existing) ?: return copy
    return copy.copy(
        stableId = own.id,
        label = own.label,
        enabled = copy.enabled || own.enabled,
        excludedPackages = own.excludedPackages + copy.excludedPackages,
    )
}

/**
 * Whether the order in which rules win means anything while [edited] is open: its app has another
 * rule, or a keyword rule for Any app exists. [others] are the rules that stay beside it.
 */
internal fun showsRuleOrderHint(edited: AppRule, others: List<AppRule>): Boolean =
    others.any { it.pkg == edited.pkg } ||
        (others + edited).any { it.isCatchAll && it.isTextRule }

/** What stops the rules that are on from lighting. */
internal enum class RuleBlock { HILIGHT_OFF, NOTIFICATION_ACCESS, USAGE_ACCESS }

/** The first reason a rule that is on can't light, or null; the Apps tab shows only this one. */
internal fun ruleBlock(
    rules: List<AppRule>,
    privacyRules: List<PrivacyRule>,
    hiLightOn: Boolean,
    notificationAccess: Boolean,
    usageAccess: Boolean,
): RuleBlock? {
    val on = rules.filter { it.enabled }
    return when {
        !hiLightOn && (on.isNotEmpty() || privacyRules.any { it.enabled }) -> RuleBlock.HILIGHT_OFF
        !notificationAccess && on.any { it.trigger == Trigger.NOTIFICATION } -> RuleBlock.NOTIFICATION_ACCESS
        !usageAccess && on.any { it.trigger == Trigger.FOREGROUND } -> RuleBlock.USAGE_ACCESS
        else -> null
    }
}

/** What a rule waits for besides its trigger, as shown on its card. While open rules ignore these. */
internal fun ruleConditions(rule: AppRule): List<Int> =
    if (rule.trigger != Trigger.NOTIFICATION) emptyList()
    else listOfNotNull(
        R.string.suppression_screen_on.takeIf { rule.onlyWhenScreenOff },
        R.string.suppression_not_face_down.takeIf { rule.onlyWhenFaceDown },
        R.string.rules_card_reminders.takeIf { rule.repeatWhilePending },
    )

/**
 * True when [candidate] is an enabled While open rule and another enabled one already covers the
 * same app. Store.ruleFor lights only the first, so the other would be silently ignored.
 */
internal fun duplicatesWhileOpenRule(existing: List<AppRule>, candidate: AppRule): Boolean {
    fun isWhileOpen(rule: AppRule) =
        rule.enabled && rule.trigger == Trigger.FOREGROUND && !rule.isConversationRule
    return isWhileOpen(candidate) &&
        existing.any { it.id != candidate.id && isWhileOpen(it) && it.pkg == candidate.pkg }
}

/** Exclusions only affect notification rules, so a While open rule doesn't keep a hidden list. */
internal fun AppRule.withoutUnusedExclusions(): AppRule =
    if (trigger == Trigger.FOREGROUND && excludedPackages.isNotEmpty()) copy(excludedPackages = emptySet())
    else this

/** Filter before choosing a winner so a nonmatching text rule cannot swallow a fallback. */
internal fun matchesRuleKeyword(rule: AppRule, info: MessageInfo): Boolean = rule.keyword.isBlank() ||
    listOf(info.title, info.text, info.sender, info.conversationTitle)
        .joinToString(" ") { it.orEmpty() }.contains(rule.keyword.trim(), ignoreCase = true)

internal fun AppRule.withStableIdentity(): AppRule = copy(stableId = id)

/** Chat rules, then text rules (this app or Any app), then the app's own rule, then Any app. */
internal fun resolveNotificationRule(rules: List<AppRule>, info: MessageInfo): AppRule? =
    ConversationMatch.resolve(rules, info)

/**
 * The rule already written for chat [ref] in [pkg], so picking that chat again opens it instead of
 * creating a silent duplicate (N-15). Same ladder as [knownConversation]: the chat key first, then
 * the normalised name. Two different keys are two different chats, whatever their names say.
 */
internal fun existingRuleForChat(
    rules: List<AppRule>,
    pkg: String,
    ref: ConversationRef,
    trigger: Trigger = Trigger.NOTIFICATION,
): AppRule? {
    val chatRules = rules.filter { it.pkg == pkg && it.trigger == trigger && it.isConversationRule }
    val key = ref.key?.takeIf { it.isNotBlank() }
    if (key != null) chatRules.firstOrNull { it.conversationKey == key }?.let { return it }
    return chatRules.firstOrNull { rule ->
        sameChatByName(key, ref.name, rule.conversationKey, rule.conversationName)
    }
}
