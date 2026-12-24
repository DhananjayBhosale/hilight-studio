package com.hilight.studio

/**
 * What HiLight decided when one notification arrived, for the inspector.
 *
 * It is the decision, not what the lights did: HiLight asks the renderer for an alert and cannot see
 * the LEDs, so the best outcome reads "light requested" and never "lit". It also covers the first
 * decision only; a reminder that pulses later is not part of it.
 *
 * **Privacy:** the kind of rule, never the rule. A chat rule's label is a contact's name and a phrase
 * rule holds the user's own words, and this value is exported with the rest of the inspector.
 */
data class PeekOutcome(val verdict: PeekVerdict, val rule: RuleKind? = null)

/** One notification the inspector lists. [id] names this one arrival, so a re-post is a new peek. */
data class Peek(val id: Long, val info: MessageInfo, val outcome: PeekOutcome? = null)

/** [code] is what the export carries; it is a diagnostic name, so it is not translated. */
enum class PeekVerdict(val code: String) {
    /** A rule matched and HiLight asked the renderer for its alert. */
    REQUESTED("light_requested"),
    HILIGHT_OFF("hilight_off"),
    /** The rule's own "Only when the screen is off". */
    SCREEN_ON("screen_on"),
    NOT_FACE_DOWN("not_face_down"),
    DO_NOT_DISTURB("do_not_disturb"),
    QUIET_HOURS("quiet_hours"),
    POWER_SAVER("battery_saver"),
    LOW_BATTERY("low_battery"),
    /** The rule that won ignores silent notifications, and this one was silent. */
    SILENT("silent"),
    /** The notification was removed, or a newer alert or a rule edit came, while its colour was read. */
    GONE("gone_first"),
    /** A rule that would have matched is switched off. */
    RULE_OFF("rule_off"),
    /** A rule for this notification asks for a phrase it does not contain. */
    PHRASE_MISSING("phrase_missing"),
    /** The Any app rule excludes this app. */
    APP_EXCLUDED("app_excluded"),
    NO_RULE("no_rule"),
    /** A re-post with nothing new in it, or an update of an only-alert-once notification. */
    UPDATE("update_skipped"),
    ONGOING("ongoing"),
    GROUP_SUMMARY("group_summary"),
}

enum class RuleKind(val code: String) {
    CHAT("chat"), PHRASE("phrase"), APP("app"), ANY_APP("any_app");

    companion object {
        fun of(rule: AppRule): RuleKind = when {
            rule.isConversationRule -> CHAT
            rule.keyword.isNotBlank() -> PHRASE
            rule.isCatchAll -> ANY_APP
            else -> APP
        }
    }
}

internal fun Suppression.asVerdict(): PeekVerdict = when (this) {
    Suppression.QUIET_HOURS -> PeekVerdict.QUIET_HOURS
    Suppression.LOW_BATTERY -> PeekVerdict.LOW_BATTERY
    Suppression.POWER_SAVER -> PeekVerdict.POWER_SAVER
    Suppression.SCREEN_ON -> PeekVerdict.SCREEN_ON
    Suppression.NOT_FACE_DOWN -> PeekVerdict.NOT_FACE_DOWN
}

/**
 * Why no rule answered [info], once [ConversationMatch.resolve] has returned null.
 *
 * A reason is given only when it is the single one that holds. With a switched-off rule and another
 * rule's missing phrase both in play, naming either would point at the wrong rule, so that reads as
 * plain "no rule matches".
 *
 * Null for a notification that could not be read: its name and text are missing, not absent, so
 * nothing can be said about a chat or keyword rule, and the card already reports the failed read.
 */
internal fun missOutcome(rules: List<AppRule>, info: MessageInfo): PeekOutcome? {
    if (info.readFailed) return null
    // resolve() chooses its rule first and asks about silence last, so a winner here is that rule.
    ConversationMatch.winner(rules, info)?.let { (rule, _) ->
        return PeekOutcome(PeekVerdict.SILENT, RuleKind.of(rule))
    }
    fun AppRule.wouldTake(): Boolean = trigger == Trigger.NOTIFICATION &&
        (pkg == info.pkg || isCatchAll) &&
        (!isConversationRule || ConversationMatch.strength(this, info) != null)
    val off = rules.any {
        !it.enabled && it.wouldTake() && matchesRuleKeyword(it, info) &&
            !(it.isCatchAll && info.pkg in it.excludedPackages)
    }
    val live = rules.filter { it.enabled && it.wouldTake() }
    val excluded = live.any {
        it.isCatchAll && info.pkg in it.excludedPackages && matchesRuleKeyword(it, info)
    }
    val phrase = live.any {
        !matchesRuleKeyword(it, info) && !(it.isCatchAll && info.pkg in it.excludedPackages)
    }
    return PeekOutcome(
        when {
            off && !excluded && !phrase -> PeekVerdict.RULE_OFF
            excluded && !off && !phrase -> PeekVerdict.APP_EXCLUDED
            phrase && !off && !excluded -> PeekVerdict.PHRASE_MISSING
            else -> PeekVerdict.NO_RULE
        }
    )
}
