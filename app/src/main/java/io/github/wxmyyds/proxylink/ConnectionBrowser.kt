package io.github.wxmyyds.proxylink

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import io.github.wxmyyds.proxylink.ConnectionField.*

// zashboard connection controls, adapted for the single Android session. No traffic data in prefs.
internal enum class ConnectionTab(val label: String) { LIVE("活动"), ALL("全部"), CLOSED("已关闭") }
internal enum class ConnectionLayout(val label: String) { AUTO("自动"), CARDS("卡片"), TABLE("表格") }
internal val cardFields = listOf(HOST, START, TYPE, DOWNLOAD, UPLOAD, CHAIN, DOWN_RATE, UP_RATE)
internal val tableFields = listOf(HOST, TYPE, RULE, CHAIN, DOWN_RATE, UP_RATE, DOWNLOAD, UPLOAD, START)
internal val ConnectionField.numeric get() = this in listOf(START, DOWNLOAD, UPLOAD, DOWN_RATE, UP_RATE, SOURCE_PORT)

internal data class ConnectionOptions(
    val layout: ConnectionLayout = ConnectionLayout.AUTO,
    val sort: ConnectionField = HOST,
    val descending: Boolean = false,
    val group: ConnectionField? = null,
    val compact: Boolean = false,
    val reverse: Boolean = false,
    val fullChain: Boolean = false,
    val searchAll: Boolean = true,
    val regex: Boolean = false,
    val hide: Boolean = false,
    val exclude: String = "direct|dns-out",
    val cards: List<ConnectionField> = cardFields,
    val columns: List<ConnectionField> = tableFields,
) {
    fun fields(table: Boolean) = if (table) columns else cards
    fun sortBy(field: ConnectionField) = copy(sort = field,
        descending = if (field == sort) !descending else field.numeric)
}

internal class ConnectionBrowser(context: Context, backend: Backend) {
    private val prefs = context.getSharedPreferences("connection-view-" +
        java.util.UUID.nameUUIDFromBytes(backend.identity.encodeToByteArray()), Context.MODE_PRIVATE)
    private fun field(name: String?) = ConnectionField.entries.find { it.name == name }
    private fun fields(key: String, fallback: List<ConnectionField>) = prefs.getString(key, null)?.split(',')
        ?.mapNotNull(::field)?.distinct()?.takeIf { it.isNotEmpty() } ?: fallback
    var options by mutableStateOf(ConnectionOptions(
        layout = ConnectionLayout.entries.find { it.name == prefs.getString("layout", null) } ?: ConnectionLayout.AUTO,
        sort = field(prefs.getString("sort", null)) ?: HOST, descending = prefs.getBoolean("descending", false),
        group = field(prefs.getString("group", null)), compact = prefs.getBoolean("compact", false),
        reverse = prefs.getBoolean("reverse", false), fullChain = prefs.getBoolean("full-chain", false),
        searchAll = prefs.getBoolean("search-all", true), regex = prefs.getBoolean("regex", false),
        hide = prefs.getBoolean("hide", false), exclude = prefs.getString("exclude", null) ?: "direct|dns-out",
        cards = fields("cards", cardFields), columns = fields("columns", tableFields),
    ))
        private set
    val scroll = LazyListState()
    var tab by mutableStateOf(ConnectionTab.LIVE)
    var frozen by mutableStateOf<ConnectionSnapshot?>(null)
    var query by mutableStateOf("")
    var source by mutableStateOf<String?>(null)
    var expanded by mutableStateOf(emptySet<String>())

    fun update(value: ConnectionOptions) {
        if (value.group != options.group) expanded = emptySet()
        options = value
        with(value) {
            prefs.edit().putString("layout", layout.name).putString("sort", sort.name)
                .putBoolean("descending", descending).putString("group", group?.name)
                .putBoolean("compact", compact).putBoolean("reverse", reverse).putBoolean("full-chain", fullChain)
                .putBoolean("search-all", searchAll).putBoolean("regex", regex).putBoolean("hide", hide)
                .putString("exclude", exclude).putString("cards", cards.joinToString(",") { it.name })
                .putString("columns", columns.joinToString(",") { it.name }).apply()
        }
        scroll.requestScrollToItem(0)
    }
}

@Composable
internal fun rememberConnectionBrowser(backend: Backend, session: Long): ConnectionBrowser {
    val context = LocalContext.current.applicationContext
    return remember(backend, session) { ConnectionBrowser(context, backend) }
}

internal class ConnectionFilter(query: String, val source: String?, private val options: ConnectionOptions,
                                private val table: Boolean) {
    var invalid = false
        private set
    private fun compile(value: String): Pattern? = try {
        Pattern.compile(value, Pattern.CASE_INSENSITIVE)
    } catch (_: PatternSyntaxException) { invalid = true; null }
    private val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        .mapNotNull { compile(if (options.regex) it else Pattern.quote(it)) }
    private val exclude = if (options.hide && options.exclude.isNotBlank()) compile(options.exclude) else null

    fun highlights(text: String, apply: (Int, Int) -> Unit) {
        for (pattern in terms) {
            val matches = pattern.matcher(text)
            while (matches.find()) if (matches.end() > matches.start()) apply(matches.start(), matches.end())
        }
    }

    fun rows(input: List<ConnectionRow>, now: Long): List<ConnectionRow> {
        val filtered = input.filter { row ->
            if (source != null && source != row.item.source) return@filter false
            if (terms.isEmpty() && exclude == null) return@filter true
            val all = if (options.searchAll || exclude != null) ConnectionField.entries.map { row.value(it, now) } else emptyList()
            if (exclude != null && all.any { exclude.matcher(it).find() }) return@filter false
            val values = if (options.searchAll) all else options.fields(table).map { row.value(it, now) }
            terms.all { term -> values.any { term.matcher(it).find() } }
        }
        val field = options.sort
        fun number(row: ConnectionRow) = when (field) {
            START -> row.started
            DOWNLOAD -> row.item.bytes.down
            UPLOAD -> row.item.bytes.up
            DOWN_RATE -> row.downRate
            UP_RATE -> row.upRate
            SOURCE_PORT -> row.item.sourcePort.toLongOrNull()
            else -> null
        }
        val order = if (field.numeric) {
            val numeric = if (options.descending) reverseOrder<Long>() else naturalOrder<Long>()
            compareBy<ConnectionRow, Long?>(nullsLast(numeric)) { number(it) }
        } else {
            val strings = compareBy<ConnectionRow, String>(String.CASE_INSENSITIVE_ORDER) { it.value(field, now) }
            if (options.descending) strings.reversed() else strings
        }
        return filtered.sortedWith(order.thenBy { it.id })
    }
}
