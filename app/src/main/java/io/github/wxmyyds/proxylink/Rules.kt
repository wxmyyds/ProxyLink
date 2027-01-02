package io.github.wxmyyds.proxylink

import kotlinx.coroutines.CancellationException

internal data class RunningRule(val type: String, val payload: String, val target: String, val disabled: Boolean?)

internal sealed interface RuleAction {
    data object Open : RuleAction
    data object Leave : RuleAction
    data object Refresh : RuleAction
    data object Edit : RuleAction
    data object Cancel : RuleAction
    data object Save : RuleAction
    data class Add(val line: String) : RuleAction
    data class Toggle(val id: Int) : RuleAction
    data class Delete(val id: Int) : RuleAction
    data class Move(val id: Int, val to: Int) : RuleAction
}

// The controller doesn't round-trip no-resolve, quoting, or every payload. Never rebuild YAML from it.
internal data class DraftRule(val id: Int, val line: String, val disabled: Boolean)
internal data class RuleDraft(val file: RuleFile, val rows: List<DraftRule>, private val nextId: Int = -1) {
    val insertionIndex get() = rows.indexOfFirst { it.line.substringBefore(',').trim().equals("MATCH", true) }
        .takeIf { it >= 0 } ?: rows.size
    val structural = rows.size != file.lines.size || rows.indices.any { rows[it].line != file.lines[it] }
    fun changed(running: List<RunningRule>) = structural || rows.indices.any { rows[it].disabled != running[it].disabled }

    fun update(action: RuleAction): RuleDraft {
        val items = rows.toMutableList()
        when (action) {
            is RuleAction.Add -> {
                val line = action.line.trim()
                if (!validRuleLine(line)) return this
                items.add(insertionIndex, DraftRule(nextId, line, false))
                return copy(rows = items, nextId = nextId - 1)
            }
            is RuleAction.Toggle -> {
                val i = items.indexOfFirst { it.id == action.id }
                if (i < 0) return this
                items[i] = items[i].copy(disabled = !items[i].disabled)
            }
            is RuleAction.Move -> {
                val i = items.indexOfFirst { it.id == action.id }
                if (i < 0 || i == action.to || action.to !in items.indices) return this
                items.add(action.to, items.removeAt(i))
            }
            is RuleAction.Delete -> if (!items.removeAll { it.id == action.id }) return this
            else -> return this
        }
        return copy(rows = items)
    }
}

internal data class RulePageState(
    val running: List<RunningRule>? = null, val draft: RuleDraft? = null,
    val loading: Boolean = false, val saving: Boolean = false, val error: String? = null,
) {
    val dirty = draft?.changed(running.orEmpty()) == true
    val canEdit = running != null && running.none { it.disabled == null }
}

// Mihomo rewrites AND/OR/NOT payloads into display expressions. Do not add a rule that
// would make the next indexed patch impossible to verify.
private val complexPayload = setOf("SUB-RULE", "DOMAIN-REGEX", "PROCESS-NAME-REGEX", "PROCESS-PATH-REGEX")
private val sourceTypes = setOf("GEOIP", "IP-ASN", "IP-CIDR", "IP-SUFFIX")
private val ruleTypes = setOf("DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "DOMAIN-WILDCARD", "GEOSITE",
    "SRC-GEOIP", "SRC-IP-ASN", "IP-CIDR6", "SRC-IP-CIDR", "SRC-IP-SUFFIX", "SRC-PORT", "DST-PORT", "IN-PORT",
    "DSCP", "PROCESS-NAME", "PROCESS-PATH", "PROCESS-NAME-WILDCARD", "PROCESS-PATH-WILDCARD", "NETWORK", "UID",
    "IN-TYPE", "IN-USER", "IN-NAME", "REMATCH-NAME", "RULE-SET", "MATCH") + sourceTypes + complexPayload

// Match Mihomo's ParseRulePayload split for an unquoted YAML scalar. The core validates the
// target and type-specific syntax during reload; the editor only checks the outer format.
private fun parseRuleLine(line: String): RunningRule? {
    if (line.isBlank() || line.any { it.isISOControl() || it in "\u2028\u2029\uFEFF" }) return null
    val fields = line.split(',').map { it.trim(' ') }
    val type = fields.first().uppercase()
    if (type !in ruleTypes) return null
    if (type == "MATCH") return if (fields.size == 2 && fields[1].isNotBlank())
        RunningRule(type, "", fields[1], false) else null
    if (fields.size < 3) return null
    val last = if (type in complexPayload) fields.lastIndex else 2
    val payload = fields.subList(1, last).joinToString(",")
    val params = fields.drop(last + 1)
    if (payload.isBlank() || fields[last].isBlank() || params.any { it != "no-resolve" && it != "src" }) return null
    val base = if (type == "IP-CIDR6") "IP-CIDR" else type
    val key = if (base in sourceTypes && "src" in params) "SRC-$base" else base
    return RunningRule(if (key == "SUB-RULE") "SUB-RULES" else key, payload, fields[last], false)
}

internal fun validRuleLine(line: String) = line.length <= 4096 && parseRuleLine(line) != null

internal fun List<RunningRule>.matchesLines(lines: List<String>): Boolean = size == lines.size && indices.all { i ->
    val parsed = parseRuleLine(lines[i]) ?: return@all false
    val actual = this[i]
    val insensitive = when (parsed.type) {
        "DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "GEOIP", "SRC-GEOIP", "NETWORK" -> true
        else -> false
    }
    actual.type.equals(parsed.type.replace("-", ""), true) && actual.target == parsed.target &&
        actual.payload.equals(parsed.payload, ignoreCase = insensitive) && actual.disabled != null
}

internal fun ruleStorageError(code: Int) = when (code) {
    21 -> "不支持当前规则格式，未修改配置"
    22 -> "配置已在其他位置更改，请退出编辑并重新读取"
    23 -> "无法安全访问本机模块，请检查模块和 SU 授权"
    24 -> "请检查规则内容和大小"
    25 -> "模块控制器与当前后端不匹配"
    else -> "无法确认配置操作结果，请先核对配置，勿重复提交"
}

// A successful file replacement, configuration reload and temporary patch are distinct outcomes.
// Once a write might have reached the core, don't offer a blind retry from stale indices.
internal suspend fun applyRules(
    page: RulePageState, api: Controller, write: suspend (String, List<String>) -> RuleFile,
): RulePageState {
    val draft = requireNotNull(page.draft)
    fun failed(message: String) = RulePageState(error = message)
    val lines = draft.rows.map { it.line }
    var live = try {
        api.rules()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return page.copy(error = "无法重新核对运行规则，未提交，请重试")
    }
    if (live != page.running) return page.copy(error = "运行规则已变化，请退出编辑并刷新")
    var phase = "无法确认写入结果，请先核对配置，勿重复提交"
    try {
        if (draft.structural) {
            val updated = try {
                write(draft.file.revision, lines)
            } catch (e: WriteRejected) {
                return if (e.status == 26) failed(ruleStorageError(26)) else page.copy(error = ruleStorageError(e.status))
            }
            phase = "规则已写入，未确认重载结果。请核对配置和运行规则，勿重复提交"
            try {
                api.reloadRules()
            } catch (e: ApiError) {
                if (e.code !in setOf(400, 401, 403, 404, 405)) throw e
                // The core rejected the request before ApplyConfig. Restore only our own revision.
                phase = "核心拒绝重载，无法确认原规则已恢复，请检查模块配置"
                val restored = write(updated.revision, draft.file.lines)
                return page.copy(draft = draft.copy(file = restored), error = "重载被拒绝（HTTP ${e.code}），已恢复原规则")
            }
            phase = "配置已重载，运行规则未核实，未提交临时状态"
            live = api.rules()
            if (!live.matchesLines(lines)) return failed(phase)
        }
        val changes = draft.rows.indices.filter { live[it].disabled != draft.rows[it].disabled }
            .associateWith { draft.rows[it].disabled }
        if (changes.isNotEmpty()) {
            phase = (if (draft.structural) "配置已重载，" else "") + "临时状态未确认，请刷新核对，勿重复提交"
            api.disableRules(changes)
            val after = api.rules()
            if (after != live.mapIndexed { i, rule -> rule.copy(disabled = draft.rows[i].disabled) }) return failed(phase)
            live = after
        }
        return RulePageState(running = live)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return failed(phase)
    }
}
