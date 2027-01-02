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
internal val cardFields = listOf(HOST, START, TYPE, CHAIN, DOWNLOAD, UPLOAD, DOWN_RATE, UP_RATE)
internal val ConnectionField.numeric get() = when (this) {
    START, DOWNLOAD, UPLOAD, DOWN_RATE, UP_RATE, SOURCE_PORT -> true
    else -> false
}

internal data class ConnectionOptions(
    val sort: ConnectionField = HOST,
    val descending: Boolean = false,
    val group: ConnectionField? = null,
    val reverse: Boolean = false,
    val fullChain: Boolean = true,
    val searchAll: Boolean = true,
    val regex: Boolean = false,
    val hide: Boolean = false,
    val exclude: String = "direct|dns-out",
    val cards: List<ConnectionField> = cardFields,
) {
    fun cardValue(row: ConnectionRow, field: ConnectionField, now: Long): String =
        row.value(field, now, reverse, fullChain)

    fun sortBy(field: ConnectionField) = copy(sort = field,
        descending = if (field == sort) !descending else field.numeric)
}

internal class ConnectionBrowser(context: Context, backend: Backend) {
    private val prefs = context.getSharedPreferences("connection-view-" +
        java.util.UUID.nameUUIDFromBytes(backend.identity.encodeToByteArray()), Context.MODE_PRIVATE)
    private fun field(name: String?) = ConnectionField.entries.find { it.name == name }
    var options by mutableStateOf(ConnectionOptions(
        sort = field(prefs.getString("sort", null)) ?: HOST, descending = prefs.getBoolean("descending", false),
        group = field(prefs.getString("group", null)),
        reverse = prefs.getBoolean("reverse", false), fullChain = prefs.getBoolean("full-chain", true),
        searchAll = prefs.getBoolean("search-all", true), regex = prefs.getBoolean("regex", false),
        hide = prefs.getBoolean("hide", false), exclude = prefs.getString("exclude", null) ?: "direct|dns-out",
        cards = prefs.getString("cards", null)?.split(',')?.mapNotNull(::field)?.distinct()
            ?.takeIf { it.isNotEmpty() } ?: cardFields,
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
            prefs.edit().putString("sort", sort.name)
                .putBoolean("descending", descending).putString("group", group?.name)
                .putBoolean("reverse", reverse).putBoolean("full-chain", fullChain)
                .putBoolean("search-all", searchAll).putBoolean("regex", regex).putBoolean("hide", hide)
                .putString("exclude", exclude).putString("cards", cards.joinToString(",") { it.name })
                .remove("compact").remove("layout").remove("columns").apply()
        }
        scroll.requestScrollToItem(0)
    }
}

@Composable
internal fun rememberConnectionBrowser(backend: Backend, session: Long): ConnectionBrowser {
    val context = LocalContext.current.applicationContext
    return remember(backend, session) { ConnectionBrowser(context, backend) }
}

internal class ConnectionFilter(query: String, val source: String?, private val options: ConnectionOptions) {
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
            val values = arrayOfNulls<String>(ConnectionField.entries.size)
            fun value(field: ConnectionField): String = values[field.ordinal] ?: row.value(field, now, options.reverse)
                .also { values[field.ordinal] = it }
            if (exclude != null && ConnectionField.entries.any { exclude.matcher(value(it)).find() }) return@filter false
            val fields = if (options.searchAll) ConnectionField.entries else options.cards
            terms.all { term -> fields.any { field ->
                val text = if (field == CHAIN && !options.searchAll && !options.fullChain) options.cardValue(row, field, now)
                    else value(field)
                term.matcher(text).find()
            } }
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
            val labels = filtered.associate { it.target to it.value(field, now, options.reverse) }
            val strings = compareBy<ConnectionRow, String>(String.CASE_INSENSITIVE_ORDER) { labels.getValue(it.target) }
            if (options.descending) strings.reversed() else strings
        }
        return filtered.sortedWith(order.thenBy { it.id })
    }
}
