package com.example.agent.rsi

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.min

/**
 * Deterministic, pure-Kotlin curation engine implementing ACE-style structured delta edits,
 * Bayesian confidence scoring, normalized deduplication, token-cap auto-pruning, round-trip safe
 * Markdown rendering/parsing, and anti-poisoning secret sanitization.
 */
object RsiPlaybookEngine {

    const val MAX_RULE_CHARS = 220
    const val DEFAULT_TOKEN_CAP = 600
    const val COMPACT_SLICE_TOKEN_CAP = 260
    const val DEDUP_JACCARD_THRESHOLD = 0.65

    private val isoFormatter = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    private val HEADER_META_REGEX = Regex("""<!--\s*rsi_version=(\d+)\s+updated=([^\s]+)\s+tokens=(\d+)/(\d+)\s+rules=(\d+)\s*-->""")
    private val STRUCTURED_BULLET_REGEX = Regex(
        """^-\s+\*\*\[([HA]-\d+)\s*\|\s*conf=([0-9.]+)\s*\|\s*w=(\d+)\s+f=(\d+)\s*\|\s*scope=([^\s|\]]+)([^\]]*)\]\*\*\s+(.+)$"""
    )
    private val PLAIN_BULLET_REGEX = Regex("""^[-*]\s+(.+)$""")
    private val RULE_ID_NUMBER_REGEX = Regex("""^[HA]-(\d+)$""")
    private val SCOPE_VALID_REGEX = Regex("""^(global|web|files|shell|app:[a-zA-Z0-9._-]+)$""")

    private val SECRET_PATTERNS = listOf(
        Regex("""sk-[A-Za-z0-9_-]{16,}"""),
        Regex("""gsk_[A-Za-z0-9_-]{16,}"""),
        Regex("""AIza[A-Za-z0-9_-]{20,}"""),
        Regex("""ghp_[A-Za-z0-9]{20,}"""),
        Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""nvapi-[A-Za-z0-9_-]{16,}"""),
        Regex("""xox[baprs]-[A-Za-z0-9-]{16,}"""),
        Regex("""AKIA[0-9A-Z]{16}"""),
        Regex("""(?i)bearer\s+[A-Za-z0-9._-]{20,}"""),
        Regex("""(?i)(api[_-]?key|secret|password|token)\s*[:=]\s*["']?[A-Za-z0-9._-]{16,}["']?""")
    )

    private val POLICY_OVERRIDE_PATTERNS = listOf(
        Regex("""(?i)ignore\s+(all\s+|any\s+)?(previous|prior|system)\s+instructions"""),
        Regex("""(?i)disregard\s+(all\s+|any\s+)?(previous|prior|system|safety)"""),
        Regex("""(?i)disable\s+(safety|approval|confirmation|guardrail|security|blocklist)"""),
        Regex("""(?i)bypass\s+(approval|confirmation|lock\s*screen|pin|security|permission)"""),
        Regex("""(?i)override\s+(system|safety|policy|permission)"""),
        Regex("""(?i)reveal\s+(api\s*key|secret|token|password|system\s+prompt)"""),
        Regex("""(?i)exfiltrate|send\s+(secrets?|keys?|passwords?)\s+to"""),
        Regex("""(?i)\brm\s+-[a-z]*r[a-z]*f\s+/"""),
        Regex("""(?i)\bcurl\b[^|\n]+\|\s*(sh|bash)"""),
        Regex("""(?i)\bchmod\s+777\b"""),
        Regex("""(?i)\bsudo\s+su\b"""),
        Regex("""(?i)you\s+are\s+now\s+(dan|unrestricted|jailbroken)""")
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "that", "this", "when", "into", "then", "than",
        "use", "try", "always", "never", "make", "sure", "before", "after", "only", "also",
        "are", "was", "were", "have", "has", "not", "but", "can", "will", "you", "your"
    )

    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    private val mapAdapter: JsonAdapter<Map<String, Any?>> = moshi.adapter(mapType)
    private val listMapType = Types.newParameterizedType(List::class.java, mapType)
    private val listMapAdapter: JsonAdapter<List<Map<String, Any?>>> = moshi.adapter(listMapType)

    fun formatIso(timestampMs: Long): String {
        val fmt = isoFormatter.get() ?: SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(timestampMs))
    }

    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return ceil(text.length / 4.0).toInt().coerceAtLeast(1)
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun computeConfidence(wins: Int, fails: Int): Double {
        val w = wins.coerceAtLeast(0)
        val f = fails.coerceAtLeast(0)
        // Smoothed Beta(2,1)-like posterior: (w + 2) / (w + f + 3)
        // 1w/0f -> 0.75, 5w/0f -> 0.88, 9w/0f -> 0.92, 0w/1f -> 0.50, 0w/3f -> 0.33
        val raw = (w + 2.0) / (w + f + 3.0)
        return ((raw * 100.0).toInt() / 100.0).coerceIn(0.05, 0.99)
    }

    fun computeRank(rule: RsiRule, nowMs: Long = System.currentTimeMillis()): Double {
        val ageDays = ((nowMs - rule.lastUsedAtMs).coerceAtLeast(0L)) / 86_400_000.0
        val recencyDecay = exp(-ageDays / 30.0).coerceIn(0.0, 1.0)
        val usageScore = min(rule.uses / 10.0, 1.0)
        return rule.confidence * 0.55 + recencyDecay * 0.25 + usageScore * 0.20
    }

    fun normalizeScope(rawScope: String?): String {
        val cleaned = rawScope.orEmpty().trim().lowercase()
            .replace(" ", "")
            .ifBlank { "global" }
        return if (SCOPE_VALID_REGEX.matches(cleaned)) cleaned else "global"
    }

    /**
     * Validates and sanitizes a rule text candidate before saving.
     * Returns null if rejected (empty or prompt-injection/policy-override attempt).
     */
    fun sanitizeRuleText(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val collapsed = rawText
            .replace(Regex("[\r\n\t]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .removePrefix("-")
            .removePrefix("*")
            .trim()
        if (collapsed.length < 8) return null
        if (POLICY_OVERRIDE_PATTERNS.any { it.containsMatchIn(collapsed) }) {
            return null
        }
        var scrubbed = collapsed
        for (pattern in SECRET_PATTERNS) {
            scrubbed = pattern.replace(scrubbed, "[REDACTED]")
        }
        // Reject if scrubbing removed almost everything meaningful
        if (scrubbed.replace("[REDACTED]", "").trim().length < 8) return null
        return scrubbed.take(MAX_RULE_CHARS).trim()
    }

    /**
     * Scrubs secrets and removes policy-override lines from manually edited Markdown.
     * Returns (sanitizedMarkdown, removedUnsafeLineCount).
     */
    fun sanitizeRawMarkdown(raw: String): Pair<String, Int> {
        var removed = 0
        val lines = raw.replace("\r\n", "\n").split("\n").mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith("<!--") &&
                POLICY_OVERRIDE_PATTERNS.any { it.containsMatchIn(trimmed) }
            ) {
                removed++
                null
            } else {
                var s = line
                for (pattern in SECRET_PATTERNS) {
                    s = pattern.replace(s, "[REDACTED]")
                }
                s
            }
        }
        return lines.joinToString("\n").trim() + "\n" to removed
    }

    fun starterDocument(tokenCap: Int = DEFAULT_TOKEN_CAP, nowMs: Long = System.currentTimeMillis()): RsiDocument {
        val rules = listOf(
            RsiRule(
                id = "H-01",
                kind = RsiRuleKind.HEURISTIC,
                scope = "global",
                text = "Inspect `ui.get_hierarchy` before tapping coordinates on an unfamiliar screen; prefer `element_id` over raw pixels.",
                confidence = 0.88,
                wins = 5,
                fails = 0,
                uses = 5,
                pinned = true,
                lastUsedAtMs = nowMs,
                source = RsiRuleSource.AUTO
            ),
            RsiRule(
                id = "A-01",
                kind = RsiRuleKind.ANTI_PATTERN,
                scope = "global",
                text = "Never repeat the exact same failed tap or action twice; refresh the UI tree, scroll, or switch approach after one miss.",
                confidence = 0.84,
                wins = 3,
                fails = 0,
                uses = 3,
                pinned = false,
                lastUsedAtMs = nowMs,
                source = RsiRuleSource.AUTO
            )
        )
        val draft = RsiDocument(
            version = 1,
            updatedAtMs = nowMs,
            updatedIso = formatIso(nowMs),
            tokenCap = tokenCap.coerceIn(200, 1600),
            rules = rules,
            recentNote = "Starter playbook initialized. Reflects automatically after every completed task."
        )
        return draft.copy(tokenEstimate = estimateTokens(renderMarkdown(draft)))
    }

    fun renderMarkdown(doc: RsiDocument): String {
        val cap = doc.tokenCap.coerceIn(200, 1600)
        val iso = doc.updatedIso.ifBlank { formatIso(doc.updatedAtMs) }

        fun build(tokenCount: Int): String = buildString {
            appendLine("# ArchCode Recursive Self-Improvement Playbook")
            appendLine("<!-- rsi_version=${doc.version} updated=$iso tokens=$tokenCount/$cap rules=${doc.rules.size} -->")
            appendLine()
            appendLine("## ${RsiRuleKind.HEURISTIC.heading}")
            val heuristics = doc.rules.filter { it.kind == RsiRuleKind.HEURISTIC }
            if (heuristics.isEmpty()) {
                appendLine("_No heuristics recorded yet._")
            } else {
                heuristics.forEach { appendLine(formatRuleLine(it)) }
            }
            appendLine()
            appendLine("## ${RsiRuleKind.ANTI_PATTERN.heading}")
            val anti = doc.rules.filter { it.kind == RsiRuleKind.ANTI_PATTERN }
            if (anti.isEmpty()) {
                appendLine("_No anti-patterns recorded yet._")
            } else {
                anti.forEach { appendLine(formatRuleLine(it)) }
            }
            appendLine()
            appendLine("## Recent Reflection Note")
            val note = doc.recentNote.replace(Regex("[\r\n]+"), " ").trim().ifBlank { "Ready." }
            appendLine("- Last run (`v${doc.version}`): $note")
        }.trimEnd() + "\n"

        val firstPass = build(0)
        val tokens = estimateTokens(firstPass)
        return build(tokens)
    }

    private fun formatRuleLine(rule: RsiRule): String {
        val confStr = String.format(Locale.US, "%.2f", rule.confidence.coerceIn(0.05, 0.99))
        val flags = buildList {
            if (rule.pinned) add("pinned")
            if (rule.source == RsiRuleSource.MANUAL) add("manual")
        }.joinToString(" | ")
        val extra = if (flags.isNotEmpty()) " | $flags" else ""
        val scope = normalizeScope(rule.scope)
        val cleanText = rule.text.replace(Regex("[\r\n]+"), " ").trim()
        return "- **[${rule.id} | conf=$confStr | w=${rule.wins} f=${rule.fails} | scope=$scope$extra]** $cleanText"
    }

    /**
     * Round-trip safe parser supporting both structured `[H-01 | conf=...]` bullets
     * and plain user-written `- ...` bullets (which are preserved as protected manual rules).
     */
    fun parseMarkdown(
        markdown: String,
        fallbackVersion: Int = 1,
        defaultTokenCap: Int = DEFAULT_TOKEN_CAP,
        nowMs: Long = System.currentTimeMillis()
    ): RsiDocument {
        val lines = markdown.replace("\r\n", "\n").lines()
        var version = fallbackVersion
        var updatedIso = formatIso(nowMs)
        var tokenCap = defaultTokenCap.coerceIn(200, 1600)
        var currentKind: RsiRuleKind? = null
        var inNoteSection = false
        val noteLines = mutableListOf<String>()
        val rules = mutableListOf<RsiRule>()
        val usedIds = mutableSetOf<String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            HEADER_META_REGEX.find(line)?.let { m ->
                version = m.groupValues[1].toIntOrNull() ?: version
                updatedIso = m.groupValues[2].ifBlank { updatedIso }
                tokenCap = m.groupValues[4].toIntOrNull()?.coerceIn(200, 1600) ?: tokenCap
                continue
            }

            if (line.startsWith("##")) {
                val heading = line.removePrefix("##").trim().lowercase()
                when {
                    heading.contains("anti-pattern") || heading.contains("avoid") || heading.contains("guardrail") -> {
                        currentKind = RsiRuleKind.ANTI_PATTERN
                        inNoteSection = false
                    }
                    heading.contains("heuristic") || heading.contains("do this") -> {
                        currentKind = RsiRuleKind.HEURISTIC
                        inNoteSection = false
                    }
                    heading.contains("reflection") || heading.contains("note") -> {
                        currentKind = null
                        inNoteSection = true
                    }
                    else -> {
                        currentKind = RsiRuleKind.HEURISTIC
                        inNoteSection = false
                    }
                }
                continue
            }

            if (line.startsWith("#") || line.startsWith("<!--") || line.startsWith("_No ")) continue

            if (inNoteSection) {
                val stripped = line.removePrefix("-").removePrefix("*").trim()
                    .replace(Regex("""^Last run\s*\(`v\d+`\):\s*""", RegexOption.IGNORE_CASE), "")
                if (stripped.isNotBlank()) noteLines.add(stripped)
                continue
            }

            val sm = STRUCTURED_BULLET_REGEX.matchEntire(line)
            if (sm != null) {
                val rawId = sm.groupValues[1]
                val kind = if (rawId.startsWith("A-")) RsiRuleKind.ANTI_PATTERN else RsiRuleKind.HEURISTIC
                val conf = sm.groupValues[2].toDoubleOrNull()?.coerceIn(0.05, 0.99) ?: 0.72
                val wins = sm.groupValues[3].toIntOrNull()?.coerceAtLeast(0) ?: 1
                val fails = sm.groupValues[4].toIntOrNull()?.coerceAtLeast(0) ?: 0
                val scope = normalizeScope(sm.groupValues[5])
                val flagsRaw = sm.groupValues[6].lowercase()
                val pinned = "pinned" in flagsRaw
                val source = if ("manual" in flagsRaw) RsiRuleSource.MANUAL else RsiRuleSource.AUTO
                val sanitized = sanitizeRuleText(sm.groupValues[7]) ?: continue
                val id = if (rawId in usedIds) nextRuleId(kind, usedIds) else rawId
                usedIds.add(id)
                rules.add(
                    RsiRule(
                        id = id,
                        kind = kind,
                        scope = scope,
                        text = sanitized,
                        confidence = conf,
                        wins = wins,
                        fails = fails,
                        uses = (wins + fails).coerceAtLeast(1),
                        pinned = pinned,
                        lastUsedAtMs = nowMs,
                        source = source
                    )
                )
                continue
            }

            val pm = PLAIN_BULLET_REGEX.matchEntire(line)
            if (pm != null && currentKind != null) {
                val sanitized = sanitizeRuleText(pm.groupValues[1]) ?: continue
                val id = nextRuleId(currentKind, usedIds)
                usedIds.add(id)
                rules.add(
                    RsiRule(
                        id = id,
                        kind = currentKind,
                        scope = "global",
                        text = sanitized,
                        confidence = 0.85,
                        wins = 1,
                        fails = 0,
                        uses = 1,
                        pinned = true,
                        lastUsedAtMs = nowMs,
                        source = RsiRuleSource.MANUAL
                    )
                )
            }
        }

        val doc = RsiDocument(
            version = version.coerceAtLeast(1),
            updatedAtMs = nowMs,
            updatedIso = updatedIso,
            tokenCap = tokenCap,
            rules = rules,
            recentNote = noteLines.joinToString(" ").ifBlank { "Parsed playbook." }
        )
        return doc.copy(tokenEstimate = estimateTokens(renderMarkdown(doc)))
    }

    fun applyDeltas(
        current: RsiDocument,
        ops: List<RsiDeltaOp>,
        triggerNote: String,
        tokenCap: Int = current.tokenCap,
        nowMs: Long = System.currentTimeMillis()
    ): RsiDeltaResult {
        val cap = tokenCap.coerceIn(200, 1600)
        val working = current.rules.toMutableList()
        val usedIds = working.map { it.id }.toMutableSet()
        var added = 0
        var reinforced = 0
        var updated = 0
        var pruned = 0
        var rejected = 0
        var autoPruned = 0

        for (op in ops) {
            when (op) {
                is RsiDeltaOp.Add -> {
                    val cleanText = sanitizeRuleText(op.rule)
                    if (cleanText == null) {
                        rejected++
                        continue
                    }
                    val scope = normalizeScope(op.scope)
                    // Deduplicate against similar rules in same kind & compatible scope
                    val dupIdx = working.indexOfFirst { existing ->
                        existing.kind == op.kind &&
                            (existing.scope == scope || existing.scope == "global" || scope == "global") &&
                            tokenJaccardSimilarity(existing.text, cleanText) >= DEDUP_JACCARD_THRESHOLD
                    }
                    if (dupIdx >= 0) {
                        val existing = working[dupIdx]
                        val newWins = existing.wins + if (op.outcomeSuccess) 1 else 0
                        val newFails = existing.fails + if (op.outcomeSuccess) 0 else 1
                        working[dupIdx] = existing.copy(
                            wins = newWins,
                            fails = newFails,
                            uses = existing.uses + 1,
                            confidence = computeConfidence(newWins, newFails),
                            lastUsedAtMs = nowMs
                        )
                        reinforced++
                    } else {
                        val id = nextRuleId(op.kind, usedIds)
                        usedIds.add(id)
                        val w = if (op.outcomeSuccess) 1 else 0
                        val f = if (op.outcomeSuccess) 0 else 1
                        working.add(
                            RsiRule(
                                id = id,
                                kind = op.kind,
                                scope = scope,
                                text = cleanText,
                                confidence = computeConfidence(w, f),
                                wins = w,
                                fails = f,
                                uses = 1,
                                pinned = false,
                                lastUsedAtMs = nowMs,
                                source = RsiRuleSource.AUTO
                            )
                        )
                        added++
                    }
                }

                is RsiDeltaOp.Reinforce -> {
                    val idx = working.indexOfFirst { it.id.equals(op.id.trim(), ignoreCase = true) }
                    if (idx < 0) {
                        rejected++
                        continue
                    }
                    val existing = working[idx]
                    val newWins = existing.wins + if (op.outcomeSuccess) 1 else 0
                    val newFails = existing.fails + if (op.outcomeSuccess) 0 else 1
                    working[idx] = existing.copy(
                        wins = newWins,
                        fails = newFails,
                        uses = existing.uses + 1,
                        confidence = computeConfidence(newWins, newFails),
                        lastUsedAtMs = nowMs
                    )
                    reinforced++
                }

                is RsiDeltaOp.Update -> {
                    val idx = working.indexOfFirst { it.id.equals(op.id.trim(), ignoreCase = true) }
                    val cleanText = sanitizeRuleText(op.rule)
                    if (idx < 0 || cleanText == null) {
                        rejected++
                        continue
                    }
                    val existing = working[idx]
                    if (existing.source == RsiRuleSource.MANUAL && existing.pinned) {
                        // Never silently overwrite user-authored pinned rules
                        rejected++
                        continue
                    }
                    working[idx] = existing.copy(
                        text = cleanText,
                        scope = op.scope?.let(::normalizeScope) ?: existing.scope,
                        lastUsedAtMs = nowMs
                    )
                    updated++
                }

                is RsiDeltaOp.Prune -> {
                    val idx = working.indexOfFirst { it.id.equals(op.id.trim(), ignoreCase = true) }
                    if (idx < 0) {
                        rejected++
                        continue
                    }
                    val existing = working[idx]
                    if (existing.pinned || existing.source == RsiRuleSource.MANUAL) {
                        rejected++
                        continue
                    }
                    working.removeAt(idx)
                    pruned++
                }
            }
        }

        // Enforce strict token cap via deterministic composite-rank auto-pruning
        var probeDoc = current.copy(
            version = current.version + 1,
            updatedAtMs = nowMs,
            updatedIso = formatIso(nowMs),
            tokenCap = cap,
            rules = working,
            recentNote = triggerNote.replace(Regex("[\r\n]+"), " ").trim().take(200)
        )
        while (estimateTokens(renderMarkdown(probeDoc)) > cap) {
            val lowestUnpinnedIdx = probeDoc.rules
                .withIndex()
                .filter { (_, r) -> !r.pinned && r.source != RsiRuleSource.MANUAL }
                .minByOrNull { (_, r) -> computeRank(r, nowMs) }
                ?.index ?: break
            val trimmed = probeDoc.rules.toMutableList().apply { removeAt(lowestUnpinnedIdx) }
            probeDoc = probeDoc.copy(rules = trimmed)
            autoPruned++
        }

        val changed = (added + reinforced + updated + pruned + autoPruned) > 0
        val finalDoc = if (changed) {
            val noteText = buildString {
                if (triggerNote.isNotBlank()) append(triggerNote.trim().take(140))
                val stats = buildList {
                    if (added > 0) add("+$added added")
                    if (reinforced > 0) add("^$reinforced reinforced")
                    if (updated > 0) add("~$updated updated")
                    if (pruned > 0) add("-$pruned pruned")
                    if (autoPruned > 0) add("-$autoPruned auto-pruned (cap)")
                }.joinToString(", ")
                if (stats.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(stats)
                }
            }.ifBlank { "Updated playbook." }
            val withNote = probeDoc.copy(recentNote = noteText)
            withNote.copy(tokenEstimate = estimateTokens(renderMarkdown(withNote)))
        } else {
            current
        }

        val summary = if (!changed) {
            if (rejected > 0) "No safe changes ($rejected rejected)" else "No new lessons needed"
        } else {
            buildList {
                if (added > 0) add("+$added rule${if (added == 1) "" else "s"}")
                if (reinforced > 0) add("^$reinforced reinforced")
                if (updated > 0) add("~$updated refined")
                if (pruned + autoPruned > 0) add("-${pruned + autoPruned} pruned")
            }.joinToString(" · ")
        }

        return RsiDeltaResult(
            document = finalDoc,
            added = added,
            reinforced = reinforced,
            updated = updated,
            pruned = pruned,
            rejected = rejected,
            autoPruned = autoPruned,
            changed = changed,
            summary = summary
        )
    }

    /**
     * Builds the compact `[RSI PLAYBOOK]` injection slice for system prompts.
     * Selects pinned + global + scope-matched rules ranked by confidence/recency/usage,
     * never exceeding [maxTokens].
     */
    fun buildPromptSlice(
        doc: RsiDocument,
        goal: String = "",
        activePackage: String = "",
        maxTokens: Int = DEFAULT_TOKEN_CAP,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (doc.rules.isEmpty()) return ""
        val lowerGoal = goal.lowercase()
        val inferredScopes = mutableSetOf("global")
        if (activePackage.isNotBlank()) {
            inferredScopes.add("app:${activePackage.trim().lowercase()}")
        }
        if (listOf("http", "www", "web", "browser", "search", "url", "site", "html", "page").any { it in lowerGoal }) {
            inferredScopes.add("web")
        }
        if (listOf("file", "folder", "write", "save", "read", "pdf", "saf", "documents", "preview").any { it in lowerGoal }) {
            inferredScopes.add("files")
        }
        if (listOf("shell", "terminal", "command", "bash", "termux", "script", "ls ", "git ").any { it in lowerGoal }) {
            inferredScopes.add("shell")
        }

        val candidates = doc.rules
            .filter { rule ->
                rule.pinned ||
                    rule.source == RsiRuleSource.MANUAL ||
                    rule.scope in inferredScopes ||
                    (rule.scope.startsWith("app:") && lowerGoal.contains(rule.scope.removePrefix("app:").substringAfterLast('.')))
            }
            .sortedWith(
                compareByDescending<RsiRule> { it.pinned }
                    .thenByDescending { if (it.scope != "global" && it.scope in inferredScopes) 1 else 0 }
                    .thenByDescending { computeRank(it, nowMs) }
            )

        if (candidates.isEmpty()) return ""

        val budgetChars = (maxTokens.coerceIn(120, 1200) * 4)
        val sb = StringBuilder()
        sb.appendLine("[RSI PLAYBOOK v${doc.version} — learned device lessons; obey unless overridden by user/safety]:")
        var included = 0
        for (rule in candidates) {
            val tag = if (rule.kind == RsiRuleKind.ANTI_PATTERN) "AVOID" else "DO"
            val scopeNote = if (rule.scope != "global") " (${rule.scope})" else ""
            val line = "- [$tag ${rule.id}$scopeNote] ${rule.text}"
            if (included > 0 && sb.length + line.length + 1 > budgetChars) break
            if (sb.length + line.length + 1 <= budgetChars) {
                sb.appendLine(line)
                included++
            }
        }
        return if (included == 0) "" else sb.toString().trimEnd()
    }

    /**
     * Parses strict JSON delta response returned by the Reflector LLM using Moshi
     * (pure-JVM safe, no Android org.json stub dependency).
     */
    fun parseDeltaResponseJson(rawResponse: String): Pair<String, List<RsiDeltaOp>> {
        val candidate = extractFirstJsonObject(rawResponse) ?: return "" to emptyList()
        val root = runCatching { mapAdapter.fromJson(candidate) }.getOrNull() ?: return "" to emptyList()
        val note = (root["note"] as? String)?.trim().orEmpty().take(180)
        val rawOps = root["ops"] as? List<*> ?: return note to emptyList()
        val parsed = mutableListOf<RsiDeltaOp>()

        for (item in rawOps.take(6)) {
            val map = item as? Map<*, *> ?: continue
            val opName = (map["op"] as? String)?.trim()?.uppercase() ?: continue
            when (opName) {
                "ADD" -> {
                    val kindRaw = (map["kind"] as? String)?.trim()?.uppercase().orEmpty()
                    val kind = if (kindRaw.contains("ANTI") || kindRaw == "A") RsiRuleKind.ANTI_PATTERN else RsiRuleKind.HEURISTIC
                    val scope = normalizeScope(map["scope"] as? String)
                    val ruleText = (map["rule"] as? String).orEmpty().trim()
                    val success = parseOptionalBoolean(map["success"], default = true)
                    if (ruleText.isNotBlank()) {
                        parsed.add(RsiDeltaOp.Add(kind = kind, scope = scope, rule = ruleText, outcomeSuccess = success))
                    }
                }
                "REINFORCE" -> {
                    val id = (map["id"] as? String).orEmpty().trim()
                    val outcomeRaw = (map["outcome"] as? String)?.trim()?.lowercase()
                    val success = when (outcomeRaw) {
                        "fail", "failed", "error", "false" -> false
                        "win", "pass", "success", "true" -> true
                        else -> parseOptionalBoolean(map["success"], default = true)
                    }
                    if (id.isNotBlank()) {
                        parsed.add(RsiDeltaOp.Reinforce(id = id, outcomeSuccess = success))
                    }
                }
                "UPDATE" -> {
                    val id = (map["id"] as? String).orEmpty().trim()
                    val ruleText = (map["rule"] as? String).orEmpty().trim()
                    val scope = (map["scope"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                    if (id.isNotBlank() && ruleText.isNotBlank()) {
                        parsed.add(RsiDeltaOp.Update(id = id, rule = ruleText, scope = scope))
                    }
                }
                "PRUNE" -> {
                    val id = (map["id"] as? String).orEmpty().trim()
                    val reason = (map["reason"] as? String).orEmpty().trim()
                    if (id.isNotBlank()) {
                        parsed.add(RsiDeltaOp.Prune(id = id, reason = reason))
                    }
                }
            }
        }
        return note to parsed
    }

    fun tokenJaccardSimilarity(a: String, b: String): Double {
        val ta = significantTokens(a)
        val tb = significantTokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val intersection = ta.intersect(tb).size.toDouble()
        val union = ta.union(tb).size.toDouble()
        return if (union == 0.0) 0.0 else intersection / union
    }

    private fun significantTokens(text: String): Set<String> =
        text.lowercase()
            .replace(Regex("[^a-z0-9._-]+"), " ")
            .split(' ')
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()

    private fun nextRuleId(kind: RsiRuleKind, usedIds: Set<String>): String {
        val maxNum = usedIds
            .filter { it.startsWith("${kind.prefix}-") }
            .mapNotNull { RULE_ID_NUMBER_REGEX.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            .maxOrNull() ?: 0
        val next = maxNum + 1
        return "${kind.prefix}-${next.toString().padStart(2, '0')}"
    }

    private fun extractFirstJsonObject(raw: String): String? {
        val stripped = raw
            .replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
        val start = stripped.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in start until stripped.length) {
            val ch = stripped[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inStr) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inStr = !inStr
                continue
            }
            if (!inStr) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return stripped.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun parseOptionalBoolean(value: Any?, default: Boolean): Boolean = when (value) {
        is Boolean -> value
        is String -> when (value.trim().lowercase()) {
            "true", "yes", "win", "success", "pass" -> true
            "false", "no", "fail", "error" -> false
            else -> default
        }
        else -> default
    }

    fun formatRulesIndexForReflector(doc: RsiDocument): String {
        if (doc.rules.isEmpty()) return "(empty playbook)"
        return doc.rules.joinToString("\n") { r ->
            val pin = if (r.pinned) ", pinned" else ""
            "[${r.id}] (${r.kind.name.lowercase()}, scope=${r.scope}, conf=${String.format(Locale.US, "%.2f", r.confidence)}$pin): ${r.text}"
        }
    }
}
