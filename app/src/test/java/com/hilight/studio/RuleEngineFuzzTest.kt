package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/**
 * Seeded property tests for the pure half of the notification rule engine: which rule a notification
 * picks ([resolveNotificationRule]), which guard silences a flash ([GuardState.alertSuppression]) and
 * whether a minute is inside a per-day quiet schedule ([isQuietAt]).
 *
 * Each is compared with [RuleEngineReference], a deliberately plain model written from the README,
 * the docs and the rule editor's strings rather than from the code it checks. A disagreement prints
 * the seed, the case index and the inputs, so it can be replayed by hand.
 *
 * The suite runs a modest, fixed number of cases. For a deeper local run pass
 * `HILIGHT_FUZZ_CASES=200000` in the environment (and optionally `HILIGHT_FUZZ_SEED=<n>`).
 */
class RuleEngineFuzzTest {

    private val seed = fuzzSetting("seed")?.toLongOrNull() ?: 20261211L
    private val cases = fuzzSetting("cases")?.toIntOrNull() ?: 4_000

    @Test
    fun `rule resolution agrees with the reference ladder`() {
        println("RuleEngineFuzzTest seed=$seed cases=$cases")
        val random = Random(seed)
        repeat(cases) { index ->
            val rules = RuleEngineReference.randomRules(random)
            val info = RuleEngineReference.randomMessage(random)
            val expected = RuleEngineReference.resolve(rules, info)
            val actual = resolveNotificationRule(rules, info)
            if (expected?.id != actual?.id) {
                fail(
                    "seed=$seed case=$index\nmessage=$info\nrules=\n" +
                        rules.joinToString("\n") { "  $it" } +
                        "\nexpected=${expected?.id}\nactual=${actual?.id}",
                )
            }
        }
    }

    @Test
    fun `guard suppression agrees with the reference`() {
        val random = Random(seed + 1)
        repeat(cases * 5) { index ->
            val state = GuardState(
                screenOffOnly = random.nextBoolean(),
                screenOn = random.nextBoolean(),
                faceDownOnly = random.nextBoolean(),
                faceDown = random.nextBoolean(),
                quietEnabled = random.nextBoolean(),
                quietDim = random.nextBoolean(),
                inQuietWindow = random.nextBoolean(),
                saverGuard = random.nextBoolean(),
                powerSaveMode = random.nextBoolean(),
                batteryGuard = random.nextBoolean(),
                batteryPct = random.nextInt(0, 101),
                batteryMinPct = random.nextInt(Limits.BATTERY_MIN_PCT, Limits.BATTERY_MAX_PCT + 1),
            )
            assertEquals(
                "seed=$seed case=$index $state may flash",
                RuleEngineReference.flashAllowed(state),
                state.alertSuppression() == null,
            )
            // The global "only while the screen is off" switch governs the always-on look, never a flash.
            assertEquals(
                "seed=$seed case=$index $state",
                state.copy(screenOffOnly = !state.screenOffOnly).alertSuppression(),
                state.alertSuppression(),
            )
        }
    }

    @Test
    fun `per-day quiet schedule agrees with a minute-by-minute week`() {
        val random = Random(seed + 2)
        repeat(cases / 4) { index ->
            val days = List(7) {
                QuietDay(
                    enabled = random.nextInt(4) != 0,
                    startMin = RuleEngineReference.randomMinute(random),
                    endMin = RuleEngineReference.randomMinute(random),
                )
            }
            val week = RuleEngineReference.quietWeek(days)
            repeat(64) {
                val day = random.nextInt(7)
                val minute = RuleEngineReference.randomMinute(random)
                assertEquals(
                    "seed=$seed case=$index days=$days day=$day minute=$minute",
                    week[day * 1440 + minute],
                    isQuietAt(days, day, minute),
                )
            }
        }
    }
}

/** A deeper or differently seeded local run, from the environment; the suite uses the defaults. */
internal fun fuzzSetting(name: String): String? = System.getenv("HILIGHT_FUZZ_${name.uppercase()}")

/**
 * The intended behaviour, written plainly.
 *
 * Sources: README ("Per-contact rules", "Quiet hours, Do Not Disturb, Battery Saver, and low-battery
 * controls"), docs/FEEDBACK-2026-09.md (#51: exclusions apply to the Any app rule only; a
 * silent-filtered specific rule cannot leak through a less-specific fallback), the rule editor's
 * strings (keyword: "only fire when the title or text contains this, case-insensitive"; Pause below N%)
 * and the matcher's documented ladder (chat id, then name, then title-contains; text rule; app rule; Any app).
 */
internal object RuleEngineReference {

    // ------------------------------------------------------------------ resolution

    fun resolve(rules: List<AppRule>, info: MessageInfo): AppRule? {
        if (info.isGroupSummary) return null
        data class Candidate(val rule: AppRule, val tier: Int, val strength: Int, val exactApp: Boolean, val index: Int)
        // The order the Rules screen shows: one group per app, in the order the apps first appear.
        val shown = rules.sortedBy { rule -> rules.indexOfFirst { it.pkg == rule.pkg } }
        val candidates = shown.mapIndexedNotNull { index, rule ->
            if (!rule.enabled || rule.trigger != Trigger.NOTIFICATION) return@mapIndexedNotNull null
            if (!keywordMatches(rule.keyword, info)) return@mapIndexedNotNull null
            val anyApp = rule.pkg == AppRule.ANY_APP
            if (anyApp && info.pkg in rule.excludedPackages) return@mapIndexedNotNull null
            if (!anyApp && rule.pkg != info.pkg) return@mapIndexedNotNull null
            val chatRule = !rule.conversationKey.isNullOrBlank() || !rule.conversationName.isNullOrBlank()
            when {
                chatRule -> chatStrength(rule, info)?.let { Candidate(rule, 4, it, !anyApp, index) }
                // A text rule for this app or for Any app alike.
                rule.keyword.isNotBlank() -> Candidate(rule, 3, 0, false, index)
                !anyApp -> Candidate(rule, 2, 0, true, index)
                else -> Candidate(rule, 1, 0, false, index)
            }
        }
        // Chat rules, then text rules, then the app rule, then Any app; inside a tier the stronger chat
        // match, then the rule naming this app, then the order on screen.
        val winner = candidates.sortedWith(
            compareByDescending<Candidate> { it.tier }
                .thenByDescending { it.strength }
                .thenByDescending { it.exactApp }
                .thenBy { it.index },
        ).firstOrNull() ?: return null
        return if (winner.rule.ignoreSilent && info.isSilent) null else winner.rule
    }

    fun keywordMatches(keyword: String, info: MessageInfo): Boolean {
        val wanted = keyword.trim().lowercase()
        if (wanted.isEmpty()) return true
        return listOf(info.title, info.text, info.sender, info.conversationTitle)
            .any { it != null && it.lowercase().contains(wanted) } ||
            // the engine searches the fields joined by single spaces; a keyword that spans two fields
            // is an accepted quirk rather than a behaviour anyone relies on
            listOf(info.title, info.text, info.sender, info.conversationTitle)
                .joinToString(" ") { it.orEmpty() }.lowercase().contains(wanted)
    }

    private fun clean(raw: String?): String {
        if (raw == null) return ""
        val sb = StringBuilder()
        for (ch in raw) sb.append(if (Character.isLetterOrDigit(ch) || ch == ' ' || ch == '\t' || ch == '\n') ch.lowercaseChar() else ' ')
        return sb.toString().split(' ', '\t', '\n').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** 4 = chat id, 3 = name, 2 = title contains the name, null = a different chat. */
    private fun chatStrength(rule: AppRule, info: MessageInfo): Int? {
        val ruleKey = rule.conversationKey?.takeIf { it.isNotBlank() }
        val infoKey = info.shortcutId?.takeIf { it.isNotBlank() }
        val name = clean(rule.conversationName)
        val group = !info.conversationTitle.isNullOrBlank()
        if (ruleKey != null && infoKey != null) {
            if (ruleKey == infoKey) return 4
            // A group's id is never the person's, so there their name decides.
            val personInGroup = group && rule.includeGroups && !rule.conversationIsGroup
            return if (personInGroup && name.isNotEmpty() && clean(info.sender) == name) 3 else null
        }
        if (name.isEmpty()) return null
        val personAllowed = !group || rule.includeGroups
        return when {
            group && clean(info.conversationTitle) == name -> 3
            personAllowed && clean(info.sender) == name -> 3
            !group && clean(info.title) == name -> 3
            personAllowed && name.length >= 3 && clean(info.title).contains(name) -> 2
            else -> null
        }
    }

    // ------------------------------------------------------------------ guards

    /** Quiet hours (unless dimmed), Battery Saver, the low-battery pause and the global face-down switch. */
    fun flashAllowed(state: GuardState): Boolean {
        if (state.faceDownOnly && !state.faceDown) return false
        if (state.quietEnabled && state.inQuietWindow && !state.quietDim) return false
        if (state.saverGuard && state.powerSaveMode) return false
        if (state.batteryGuard && state.batteryPct < state.batteryMinPct) return false
        return true
    }

    /** One boolean per minute of the week, Monday 00:00 first; a window belongs to the day it starts. */
    fun quietWeek(days: List<QuietDay>): BooleanArray {
        val week = BooleanArray(7 * 1440)
        days.forEachIndexed { day, quiet ->
            if (!quiet.enabled || quiet.startMin == quiet.endMin) return@forEachIndexed
            val length = (quiet.endMin - quiet.startMin + 1440) % 1440
            for (offset in 0 until length) week[(day * 1440 + quiet.startMin + offset) % week.size] = true
        }
        return week
    }

    // ------------------------------------------------------------------ generators

    val packages = listOf("com.example.chat", "com.example.mail", "com.example.news")
    private val names = listOf(
        "Robin", "robin 🇮🇳", "Robin (work)", "Casey", "Morgan", "Ro", "Team Rocket", "team-rocket",
        "😀", "  ", "Robin Sample", "アキラ", "Ana", "Bob",
    )
    private val keys = listOf("chat-1", "chat-2", "chat-3", " ")
    private val words = listOf("", "", "", "urgent", "URGENT", " urgent ", "otp", "Robin", "rocket", "x", "  ")

    fun randomMinute(random: Random): Int = when (random.nextInt(6)) {
        0 -> 0
        1 -> 1439
        2 -> 23 * 60
        3 -> 7 * 60
        else -> random.nextInt(1440)
    }

    private fun <T> Random.pick(list: List<T>): T = list[nextInt(list.size)]
    private fun Random.chance(percent: Int) = nextInt(100) < percent

    fun randomRules(random: Random, count: Int = random.nextInt(0, 7)): List<AppRule> = List(count) { i ->
        val pkg = if (random.chance(25)) AppRule.ANY_APP else random.pick(packages)
        val chat = random.chance(45)
        AppRule(
            pkg = pkg,
            label = "rule$i",
            enabled = random.chance(85),
            trigger = if (random.chance(85)) Trigger.NOTIFICATION else Trigger.FOREGROUND,
            keyword = random.pick(words),
            conversationKey = if (chat && random.chance(40)) random.pick(keys) else null,
            conversationName = if (chat && random.chance(80)) random.pick(names) else null,
            includeGroups = random.nextBoolean(),
            ignoreSilent = random.chance(30),
            onlyWhenScreenOff = random.chance(20),
            onlyWhenFaceDown = random.chance(15),
            stableId = "r$i",
            excludedPackages = if (pkg == AppRule.ANY_APP && random.chance(40)) {
                packages.filter { random.nextBoolean() }.toSet()
            } else emptySet(),
        )
    }

    fun randomMessage(random: Random): MessageInfo {
        val group = random.chance(30)
        val sender = if (random.chance(70)) random.pick(names) else null
        val title = when (random.nextInt(4)) {
            0 -> null
            1 -> sender
            2 -> "${random.pick(names)} (#general, Server)"
            else -> random.pick(names)
        }
        return MessageInfo(
            pkg = random.pick(packages),
            notifKey = "0|pkg|${random.nextInt(5)}|null|10000",
            shortcutId = if (random.chance(50)) random.pick(keys) else null,
            sender = sender,
            conversationTitle = if (group) random.pick(names) else null,
            title = title,
            text = if (random.chance(70)) "text ${random.pick(words)} ${random.pick(names)}" else null,
            isGroupSummary = random.chance(5),
            isMessagingStyle = sender != null,
            isSilent = random.chance(25),
        )
    }
}
