package io.github.wxmyyds.proxylink

import android.content.Intent
import android.net.Uri
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class SubscriptionDraft(
    val name: String = "", val url: String = "", val external: Boolean = false,
    val saving: Boolean = false, val error: String? = null,
) {
    val validName get() = name.length in 1..80 && name.trim() == name && safeProviderName(name) &&
        name != "." && name != ".." && !name.equals("default", ignoreCase = true) &&
        name.codePoints().noneMatch { Character.getType(it) == Character.FORMAT.toInt() ||
            Character.getType(it) == Character.SURROGATE.toInt() || it == 0xFFFD || it == 0x2028 || it == 0x2029 }
    val address get() = subscriptionAddress(url)
    override fun toString() = "SubscriptionDraft(redacted)"
}

private fun subscriptionAddress(value: String): HttpUrl? {
    if (value.length !in 1..4096 || value.any { it.isISOControl() || it.isWhitespace() ||
            it.category == CharCategory.FORMAT || it == '\\' } ||
        !(value.startsWith("https://", true) || value.startsWith("http://", true))) return null
    val authority = value.substringAfter("://").substringBefore('/').substringBefore('?')
    if (authority.isEmpty() || authority.endsWith(':') || '@' in authority || '#' in value ||
        '\uFFFD' in value || badEscape.containsMatchIn(value)) return null
    return value.toHttpUrlOrNull()?.takeIf { it.toString().length <= 4096 && PLACEHOLDER !in it.toString() }
}

private val badEscape = Regex("%(?![A-Fa-f0-9]{2})|%(?:0[0-9a-fA-F]|1[0-9a-fA-F]|7[fF])")
private val installSchemes = setOf("clash", "clashmeta", "clash-verge", "mihomo")

// External data is a proposal only. Never load a file, fetch the URL, or accept a target path.
internal fun subscriptionFrom(intent: Intent): SubscriptionDraft? = try {
    when (intent.action) {
        Intent.ACTION_VIEW -> intent.dataString?.let { parseSubscriptionLink(it, null) }
        Intent.ACTION_SEND -> if (intent.type == "text/plain") {
            val content = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.takeIf { it.length <= 16384 }
            val links = content?.toString()?.split(Regex("\\s+"))?.filter { "://" in it }
            links?.singleOrNull()?.let { parseSubscriptionLink(it, intent.getStringExtra(Intent.EXTRA_SUBJECT)) }
        } else null
        else -> null
    }
} catch (_: RuntimeException) { null } // Malformed parcels and URIs must not crash an exported activity.

private fun parseSubscriptionLink(link: String, subject: String?): SubscriptionDraft? {
    if (link.length !in 1..16384 || link.any(Char::isISOControl)) return null
    val uri = Uri.parse(link)
    val install = uri.scheme?.lowercase() in installSchemes
    val raw = if (install) {
        if (!uri.isHierarchical || uri.encodedAuthority != "install-config" ||
            uri.path !in listOf("", "/") || uri.getQueryParameter("type")?.lowercase() == "file") return null
        val params = uri.encodedQuery?.split('&') ?: return null
        val field = params.singleOrNull { it.startsWith("url=") } ?: return null
        val param = field.drop(4)
        // Preserve '+' and nested escapes. Some exporters leave the entire URL unescaped,
        // including '&' between signed query parameters. Do not silently truncate these URLs.
        if (param.startsWith("https://", true) || param.startsWith("http://", true)) {
            val tail = params.drop(params.indexOf(field) + 1)
            // Only an unambiguous trailing display label is stripped. Mixed inner query and
            // install options need a fully encoded URL; never import a truncated subscription.
            val extra = if (tail.lastOrNull()?.startsWith("name=") == true) tail.dropLast(1) else tail
            if (extra.any { it.substringBefore('=') in setOf("name", "type", "update-interval") }) return null
            (listOf(param) + extra).joinToString("&")
        } else Uri.decode(param)
    } else link
    val address = subscriptionAddress(raw.substringBefore('#')) ?: return null
    val name = (if (install) uri.getQueryParameter("name") else null)
        ?: uri.fragment ?: Uri.parse(raw).fragment ?: subject
    val draft = SubscriptionDraft(name?.trim().orEmpty(), address.toString(), external = true)
    return if (draft.validName) draft else draft.copy(name = address.host.take(80))
}
