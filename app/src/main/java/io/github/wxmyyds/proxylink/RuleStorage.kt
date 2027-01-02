package io.github.wxmyyds.proxylink

import java.security.MessageDigest
import org.snakeyaml.engine.v2.events.SequenceStartEvent

internal data class RuleFile(val revision: String, val lines: List<String>) {
    override fun toString() = "RuleFile(${lines.size} rules)"
}

internal fun ruleRevision(source: String) =
    MessageDigest.getInstance("SHA-256").digest(source.encodeToByteArray()).toHexString()

internal const val RULE_LIMIT = 100_000 // Also bounded by the YAML event budget and file size.

internal fun checkRuleLines(lines: List<String>, status: Int) {
    if (lines.size > RULE_LIMIT) throw WriteRejected(status)
    var remaining = CONFIG_LIMIT
    for (line in lines) {
        if (line.length >= remaining || line.isBlank() || line.any {
                it.isISOControl() || it in "\uFEFF\u2028\u2029\uFFFE\uFFFF"
            }) throw WriteRejected(status)
        remaining -= try { line.encodeToByteArray(throwOnInvalidSequence = true).size + 1 }
            catch (_: java.nio.charset.CharacterCodingException) { throw WriteRejected(status) }
        if (remaining < 0) throw WriteRejected(status)
    }
}

// Positions and original spelling stay inside the privileged process. Only decoded scalar
// values and the revision of the entire file may leave it.
internal class RuleStorage(private val source: String, port: Int) {
    private class Row(val gap: String, val raw: String, val comment: String)
    private val rows = mutableListOf<Row>()
    private val headerStart: Int
    private val header: String
    private val indent: String
    private val end: Int
    val file: RuleFile

    init {
        val root = parseConfig(source, port, captureRules = true)
        compatible("<<" !in root)
        val rules = root["rules"] ?: throw WriteRejected(21)
        val key = rules.ruleKey ?: throw WriteRejected(21)
        val sequence = rules.event as? SequenceStartEvent ?: throw WriteRejected(21)
        val items = rules.ruleItems ?: throw WriteRejected(21)
        compatible(key.isPlain && !key.anchor.isPresent && !sequence.anchor.isPresent && sequence.isFlow == items.isEmpty())
        var line = 0
        var start = 0
        fun seek(target: Int): Int {
            compatible(target >= line)
            while (line < target) {
                start = source.indexOf('\n', start) + 1
                compatible(start != 0)
                line++
            }
            return start
        }
        fun rawLine(): String {
            val stop = source.indexOf('\n', start).let { if (it < 0) source.length else it }
            return source.substring(start, stop).removeSuffix("\r")
        }
        headerStart = seek(key.startMark.get().line)
        header = rawLine()
        val head = header.substringBefore('#').trimEnd()
        compatible(if (items.isEmpty()) head.matches(Regex("rules:[ \\t]+\\[[ \\t]*]")) else head == "rules:")
        val width = if (items.isEmpty()) 2 else sequence.startMark.get().column
        compatible(width in 1..64)
        indent = " ".repeat(width)
        var previous = headerStart + header.length
        for (item in items) {
            val from = item.startMark.get()
            val to = item.endMark.get()
            compatible(from.line > line && from.line == to.line)
            val gap = source.substring(previous, seek(from.line))
            compatible(gap.lineSequence().all { it.isBlank() || it.trimStart().startsWith('#') })
            val raw = rawLine()
            compatible(raw.startsWith("$indent- ") && from.column in (width + 2)..raw.length &&
                raw.substring(width + 2, from.column).all { it == ' ' })
            // SnakeYAML columns count code points, not UTF-16 units.
            compatible(to.column <= Character.codePointCount(raw, 0, raw.length))
            val suffix = raw.substring(Character.offsetByCodePoints(raw, 0, to.column))
            compatible(suffix.isBlank() || suffix.trimStart().startsWith('#'))
            rows.add(Row(gap, raw, suffix.takeIf { '#' in it }.orEmpty()))
            previous = start + raw.length
        }
        end = previous
        file = RuleFile(ruleRevision(source), items.map { it.value })
        checkRuleLines(file.lines, 21)
    }

    fun replace(lines: List<String>): String {
        checkRuleLines(lines, 24)
        if (lines == file.lines) return source
        val nl = if ("\r\n" in source) "\r\n" else "\n"
        // Consume each original occurrence once, including duplicate rules with different comments.
        val available = mutableMapOf<String, ArrayDeque<Row>>()
        file.lines.forEachIndexed { i, value -> available.getOrPut(value) { ArrayDeque() }.add(rows[i]) }
        val kept = mutableSetOf<Row>()
        val result = buildString {
            append(source, 0, headerStart)
            append(when {
                lines.isEmpty() -> header.replaceRange(6, 6, " []")
                rows.isEmpty() -> header.removeRange(6, header.indexOf(']') + 1)
                else -> header
            })
            for (value in lines) {
                val row = available[value]?.removeFirstOrNull()
                if (row == null) append(nl).append(indent).append("- ").append(quote(value))
                else {
                    kept.add(row)
                    append(row.gap).append(row.raw)
                }
            }
            // Removing a rule must not discard standalone or trailing comments.
            for (row in rows) if (row !in kept) {
                if (row.comment.isNotEmpty()) append(row.gap).append(indent).append(row.comment)
                else append(row.gap.removeSuffix("\n").removeSuffix("\r"))
            }
            append(source, end, source.length)
        }
        if (result.encodeToByteArray().size > CONFIG_LIMIT) throw WriteRejected(24)
        return result
    }
}
