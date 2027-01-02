package io.github.wxmyyds.proxylink

import java.nio.file.Paths
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.events.*
import org.snakeyaml.engine.v2.nodes.Tag
import org.snakeyaml.engine.v2.resolver.CoreScalarResolver

internal const val PLACEHOLDER = "https://example.com/your-subscription-link"
internal const val CONFIG_LIMIT = 2 * 1024 * 1024

internal fun compatible(ok: Boolean) {
    if (!ok) throw WriteRejected(21)
}

// Read events, never construct arbitrary YAML objects or expand aliases. Keep positions of
// explicit mappings so the rest of the document (including comments and merges) stays intact.
internal class YamlIndex(source: String, private val captureRules: Boolean) {
    // Engine 2.10 fills its spare UTF-16 slot before trying to read a split surrogate.
    // The input is already bounded; read it in one window even when a flag crosses 1025 chars.
    private val events = Parse(LoadSettings.builder().setUseMarks(true)
        .setCodePointLimit(CONFIG_LIMIT).setBufferSize(source.length.coerceAtLeast(1)).build())
        .parseString(source).iterator()
    private val anchors = mutableSetOf<String>()
    private val strings = CoreScalarResolver(true)
    private var remaining = 100_000

    class Value(val event: Event, val text: String? = null) {
        val entries = linkedMapOf<String, Value>()
        lateinit var firstKey: ScalarEvent
        var groupNames: Set<String>? = null
        var ruleKey: ScalarEvent? = null
        var ruleItems: List<ScalarEvent>? = null
        var explicit = true

        fun fields(): Map<String, Value> {
            compatible(event is MappingStartEvent && !event.anchor.isPresent && explicit)
            return entries
        }
    }

    fun document(): Map<String, Value> {
        compatible(events.next() is StreamStartEvent && events.next() is DocumentStartEvent)
        val root = read(events.next(), 0)
        compatible(root.event is MappingStartEvent && !root.event.isFlow && root.event.startMark.get().column == 0)
        compatible(events.next() is DocumentEndEvent && events.next() is StreamEndEvent && !events.hasNext())
        return root.fields()
    }

    private fun read(event: Event, depth: Int, field: String? = null): Value {
        compatible(depth <= 100 && --remaining >= 0)
        if (event is AliasEvent) {
            compatible(event.alias.value in anchors)
            return Value(event)
        }
        if (event is CollectionStartEvent) compatible(!event.tag.isPresent)
        val result = when (event) {
            is ScalarEvent -> {
                compatible(!event.tag.isPresent)
                Value(event, event.value.takeIf { strings.resolve(it, event.isPlain) == Tag.STR })
            }
            is MappingStartEvent -> {
                val map = Value(event)
                while (true) {
                    val key = events.next()
                    if (key is MappingEndEvent) break
                    if (key !is ScalarEvent) throw WriteRejected(21)
                    if (map.entries.isEmpty()) map.firstKey = key
                    if (read(key, depth + 1).text.isNullOrEmpty()) map.explicit = false
                    compatible(key.value !in map.entries)
                    val name = key.value.takeIf { depth == 0 }
                    val child = read(events.next(), depth + 1, name)
                    if (captureRules && name == "rules") child.ruleKey = key
                    map.entries[key.value] = child
                }
                map
            }
            is SequenceStartEvent -> {
                val names = if (field == "proxy-groups" && !captureRules) mutableSetOf<String>() else null
                val rules = if (captureRules && field == "rules") mutableListOf<ScalarEvent>() else null
                while (true) {
                    val item = events.next()
                    if (item is SequenceEndEvent) break
                    val element = read(item, depth + 1)
                    if (rules != null) {
                        if (item !is ScalarEvent || item.anchor.isPresent || element.text == null) throw WriteRejected(21)
                        rules.add(item)
                    }
                    // Groups can use << for options, but their names must be explicit.
                    names?.add(element.entries["name"]?.text ?: throw WriteRejected(21))
                }
                Value(event).also { it.groupNames = names; it.ruleItems = rules }
            }
            else -> throw WriteRejected(21)
        }
        // Only completed nodes can be referenced; reject cycles and reused anchors.
        (event as NodeEvent).anchor.ifPresent { compatible(anchors.add(it.value)) }
        return result
    }
}

internal fun parseConfig(source: String, port: Int, captureRules: Boolean = false): Map<String, YamlIndex.Value> {
    compatible(source.encodeToByteArray().size <= CONFIG_LIMIT &&
        source.none { it in "\uFEFF\u0085\u2028\u2029" } && '\r' !in source.replace("\r\n", ""))
    val root = try { YamlIndex(source, captureRules).document() } catch (_: RuntimeException) { throw WriteRejected(21) }
    val endpoint = root["external-controller"]?.text
    if (endpoint != "127.0.0.1:$port" && endpoint != "localhost:$port") throw WriteRejected(25)
    return root
}

internal fun quote(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

private fun provider(key: String, url: String, path: String, indent: Int, nl: String, timeout: Int): String {
    val pad = " ".repeat(indent)
    return listOf(
        "$key:", "  type: http", "  url: ${quote(url)}", "  interval: 3600", "  health-check:",
        "    enable: true", "    url: https://www.gstatic.com/generate_204", "    timeout: $timeout",
        "    interval: 600", "    lazy: true", "  path: $path",
    ).joinToString(nl, postfix = nl) { pad + it }
}

internal fun addProvider(source: String, request: SubscriptionRequest, cache: String): String {
    val root = parseConfig(source, request.port)
    val endpoint = root["external-controller"]?.text
    // Mihomo can synthesize a Compatible provider under a group's own name.
    root["proxy-groups"]?.let { groups ->
        if (request.name in (groups.groupNames ?: throw WriteRejected(21))) throw WriteRejected(20)
    }
    val section = root["proxy-providers"]
    val existing = section?.fields().orEmpty()
    val replace = PLACEHOLDER in source
    for ((name, value) in existing) {
        val p = value.fields()
        val path = p["path"]?.text
        val url = p["url"]?.text
        compatible(name != "default" && ("path" !in p || !path.isNullOrEmpty()))
        compatible(when (p["type"]?.text) {
            "http" -> !url.isNullOrEmpty()
            "file" -> !path.isNullOrEmpty()
            "inline" -> p["payload"]?.event is SequenceStartEvent
            else -> false
        })
        if (replace) {
            compatible(existing.size == 1 && name == "订阅" && url == PLACEHOLDER)
        } else if (name == request.name || url?.toHttpUrlOrNull()?.toString() == request.url) throw WriteRejected(20)
        if (path != null) compatible('\u0000' !in path && Paths.get(path).normalize() != Paths.get(cache).normalize())
    }

    // SnakeYAML columns count Unicode code points, not UTF-16 offsets. Slice only at line starts.
    fun lineStart(event: Event): Int {
        var offset = 0
        repeat(event.startMark.get().line) { offset = source.indexOf('\n', offset) + 1 }
        return offset
    }
    val nl = if ("\r\n" in source) "\r\n" else "\n"
    var indent = 2
    val start: Int
    var remove = 0
    var prefix = ""
    if (section == null) {
        start = lineStart(root.getValue("external-controller").event)
        prefix = "proxy-providers:$nl"
    } else if (existing.isEmpty()) {
        start = lineStart(section.event)
        val line = source.substring(start).substringBefore('\n').removeSuffix("\r")
        compatible(line.trimEnd() == "proxy-providers: {}")
        remove = line.length
        prefix = "proxy-providers:$nl"
    } else {
        compatible(!(section.event as MappingStartEvent).isFlow)
        val first = section.firstKey
        indent = first.startMark.get().column
        start = lineStart(first)
        compatible(indent in 1..64 && source.startsWith(" ".repeat(indent), start))
        if (replace) {
            val old = provider("订阅", PLACEHOLDER, "./proxy_providers/jichang.yaml", 2, nl, timeout = 1500)
            // Older installations included an ignored provider field. Only accept the exact
            // original spelling and position; never attach custom options to the next entry.
            val legacy = "    client-fingerprint: chrome$nl"
            val size = existing.values.single().entries.size
            compatible(source.startsWith(old, start))
            remove = old.length + when {
                size == 5 -> 0
                size == 6 && source.startsWith(legacy, start + old.length) -> legacy.length
                else -> throw WriteRejected(21)
            }
        }
    }
    val block = provider(quote(request.name), request.url, cache, indent, nl, timeout = 3000)
    val result = source.replaceRange(start, start + remove, prefix + block)
    val check = parseConfig(result, request.port)
    val after = check["proxy-providers"]?.fields().orEmpty()
    val added = after[request.name]?.fields().orEmpty()
    compatible(PLACEHOLDER !in result && check["external-controller"]?.text == endpoint &&
        after.keys == (if (replace) emptySet() else existing.keys) + request.name &&
        added["type"]?.text == "http" && added["url"]?.text == request.url && added["path"]?.text == cache)
    return result
}
