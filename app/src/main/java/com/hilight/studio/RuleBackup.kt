package com.hilight.studio

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Portable rules only. Callers must warn that package names and matching text can be private. */
internal object RuleBackup {
    const val MAX_BYTES = 1_048_576
    const val MAX_RULES = 500
    /** The longest keyword a backup can hold; the rule editor keeps new text within it. */
    const val MAX_KEYWORD = 4096
    private const val VERSION = 1

    /** [conflicts] are saved rules kept as they were because the backup's copy differs. */
    data class MergeResult(
        val rules: List<AppRule>,
        val added: Int,
        val skipped: Int,
        val conflicts: List<AppRule> = emptyList(),
    )

    fun encode(rules: List<AppRule>): String {
        val text = document(rules)
        decode(text) // Export only files which this version can safely restore.
        return text
    }

    /** Without line breaks, so whatever was read from a file also fits in one again. */
    private fun document(rules: List<AppRule>): String =
        JSONObject().put("format", "hilight-rules").put("version", VERSION)
            .put("rules", JSONArray().also { array -> rules.forEach { array.put(it.toPrefsJson()) } })
            .toString()

    private fun fitsInFile(text: String): Boolean =
        text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES

    /** The first rule whose keyword is too long for a backup, so the export can name it. */
    fun ruleWithOverlongKeyword(rules: List<AppRule>): AppRule? = rules.firstOrNull { it.keyword.length > MAX_KEYWORD }

    /**
     * The keyword field's next value: new text up to [MAX_KEYWORD], and any edit that shortens a
     * keyword saved before the limit, so it can be brought back under it.
     */
    fun keywordEdit(current: String, typed: String): String =
        if (typed.length <= MAX_KEYWORD || typed.length < current.length) typed else current

    fun decode(text: String): List<AppRule> {
        require(fitsInFile(text)) { "Rule backup is larger than 1 MB." }
        try {
            val reader = JSONTokener(text)
            val root = reader.nextValue() as? JSONObject ?: error("Expected an object")
            require(reader.nextClean() == '\u0000')
            require(root.get("format") == "hilight-rules")
            number(root, "version", VERSION.toDouble(), VERSION.toDouble())
            val array = root.getJSONArray("rules")
            require(array.length() <= MAX_RULES)
            val rules = (0 until array.length()).map { index ->
                val value = array.getJSONObject(index)
                validateRule(value)
                AppRule.fromJson(value)
            }
            require(rules.map { it.id }.distinct().size == rules.size) { "Duplicate rule IDs" }
            return rules
        } catch (failure: Exception) {
            throw IllegalArgumentException("Invalid or unsupported rule backup. No rules were changed.", failure)
        }
    }

    /**
     * Atomic, non-destructive import. A rule that already exists is never overwritten: an identical
     * one is skipped, and one whose settings differ keeps the saved version and is reported, so one
     * changed rule no longer blocks the rest of the restore (C-9).
     */
    /** The import would leave more than [MAX_RULES] rules; [total] is how many it would make. */
    class TooManyRules(val total: Int) :
        IllegalArgumentException("A maximum of $MAX_RULES rules can be imported.")

    fun merge(existing: List<AppRule>, imported: List<AppRule>): MergeResult {
        require(imported.map { it.id }.distinct().size == imported.size) { "Duplicate imported rule IDs." }
        val byId = existing.associateBy { it.id }
        val additions = ArrayList<AppRule>()
        val conflicts = ArrayList<AppRule>()
        var skipped = 0
        for (rule in imported) {
            // In a backup from before rules had ids of their own, a rule the app has since healed to a
            // chat key is recognised by its name, when only one saved chat has that name.
            val saved = byId[rule.id] ?: rule.takeIf { it.stableId == null }
                ?.let { old -> existing.filter { ConversationMatch.isHealOf(it, old) }.singleOrNull() }
            when {
                saved == null -> additions += rule
                sameSettings(saved, rule) -> skipped++
                else -> conflicts += saved
            }
        }
        val total = existing.size + additions.size
        if (total > MAX_RULES) throw TooManyRules(total)
        val rules = existing + additions
        // Rules that together no longer fit in one file could be imported but never exported again.
        require(additions.isEmpty() || fitsInFile(document(rules))) { "The rules would be larger than 1 MB." }
        return MergeResult(rules, additions.size, skipped, conflicts)
    }

    /** Ignores identity bookkeeping, the on/off switch and a chat key the app learned by itself. */
    private fun sameSettings(saved: AppRule, imported: AppRule): Boolean {
        val key = if (ConversationMatch.isHealOf(saved, imported)) saved.conversationKey
        else imported.conversationKey
        return saved.copy(stableId = null, enabled = true) ==
            imported.copy(stableId = null, enabled = true, conversationKey = key)
    }

    private fun validateRule(o: JSONObject) {
        val pkg = string(o, "pkg", 255)
        require(pkg == AppRule.ANY_APP || isPackage(pkg))
        string(o, "label", 1024)
        string(o, "keyword", MAX_KEYWORD)
        optionalString(o, "conversationKey", 4096)
        optionalString(o, "conversationName", 4096)
        optionalString(o, "stableId", 4608)?.let { require(it.isNotBlank()) }
        require(string(o, "trigger", 32) in Trigger.entries.map { it.name })
        pattern(o)
        booleans(o, "enabled", "randomColor", "onlyWhenScreenOff", "onlyWhenFaceDown",
            "includeGroups", "conversationIsGroup", "ignoreSilent", "repeatWhilePending")
        if (o.has("useAppColor")) booleans(o, "useAppColor")
        number(o, "color", 0.0, 4294967295.0)
        number(o, "durationMs", 250.0, Limits.RULE_MAX_MS.toDouble())
        number(o, "speedMs", 100.0, 10_000.0)
        number(o, "brightness", 0.0, 1.0, integer = false)
        number(o, "repeatIntervalMs", 5_000.0, 60_000.0)
        if (o.has("repeatPulseMs")) number(o, "repeatPulseMs", 1_000.0, 3_000.0)
        val excluded = o.getJSONArray("excludedPackages")
        require(excluded.length() <= MAX_RULES)
        repeat(excluded.length()) { i ->
            val pkgName = excluded.get(i)
            require(pkgName is String && pkgName.length <= 255 && isPackage(pkgName))
        }
        if (o.has("look")) validateLook(o.getJSONObject("look"))
    }

    private fun validateLook(o: JSONObject) {
        pattern(o)
        number(o, "color", 0.0, 4294967295.0)
        number(o, "secondColor", 0.0, 4294967295.0)
        val leds = o.getJSONArray("perLed")
        require(leds.length() == LED_COUNT)
        repeat(leds.length()) { index -> numeric(leds.get(index), 0.0, 4294967295.0, true) }
        number(o, "brightness", 0.0, 1.0, integer = false)
        number(o, "speedMs", 100.0, 10_000.0)
        number(o, "randomIntervalMs", 100.0, 10_000.0)
        number(o, "randomSaturation", 0.0, 1.0, integer = false)
        number(o, "rotateMs", 0.0, 10_000.0)
        booleans(o, "rainbowSpread", "randomPerLed", "randomSmooth")
    }

    private fun pattern(o: JSONObject) {
        require(string(o, "pattern", 32) in Pattern.entries.map { it.key })
    }

    private fun isPackage(value: String) = value.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*"))

    private fun string(o: JSONObject, key: String, max: Int): String {
        val value = o.get(key)
        require(value is String && value.length <= max)
        return value
    }

    private fun optionalString(o: JSONObject, key: String, max: Int): String? =
        if (o.has(key)) string(o, key, max) else null

    private fun booleans(o: JSONObject, vararg keys: String) {
        keys.forEach { require(o.get(it) is Boolean) }
    }

    private fun number(o: JSONObject, key: String, min: Double, max: Double, integer: Boolean = true) =
        numeric(o.get(key), min, max, integer)

    private fun numeric(value: Any, min: Double, max: Double, integer: Boolean) {
        require(value is Number)
        val number = value.toDouble()
        require(number.isFinite() && number in min..max && (!integer || number % 1.0 == 0.0))
    }
}
