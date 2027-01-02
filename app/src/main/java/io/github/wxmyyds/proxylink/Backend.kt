package io.github.wxmyyds.proxylink

import okhttp3.HttpUrl

internal enum class BackendType(val label: String) { MIHOMO("Mihomo"), SING_BOX("sing-box") }
internal enum class BackendProtocol { HTTPS, HTTP }

// Only canonical, validated endpoints may reach storage or the HTTP/WebSocket client.
internal data class Backend(
    val type: BackendType = BackendType.MIHOMO,
    val protocol: BackendProtocol = BackendProtocol.HTTP,
    val host: String = "127.0.0.1",
    val port: Int = DEFAULT_PORT,
) {
    init {
        require(port in CONTROLLER_PORTS && canonicalHost(host, protocol) == host)
    }

    val base: HttpUrl = HttpUrl.Builder().scheme(protocol.name.lowercase()).host(host).port(port).build()
    val identity get() = "${type.name}|$base"
    val mihomo get() = type == BackendType.MIHOMO
    val localMihomo get() = mihomo && protocol == BackendProtocol.HTTP && host == "127.0.0.1"
    val updates get() = if (mihomo) Update.entries else listOf(Update.PANEL)

    companion object {
        fun parse(type: BackendType, protocol: BackendProtocol, host: String, port: Int): Backend? {
            if (port !in CONTROLLER_PORTS) return null
            return canonicalHost(host, protocol)?.let { Backend(type, protocol, it, port) }
        }

        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

        private fun canonicalHost(input: String, protocol: BackendProtocol): String? {
            if (input.isEmpty() || input.length > 253 || '%' in input || input.any { it.isWhitespace() }) return null
            val host = try {
                HttpUrl.Builder().scheme("https").host(input).build().host
            } catch (_: IllegalArgumentException) { return null }
            if (protocol == BackendProtocol.HTTP) return when (host) {
                "localhost", "127.0.0.1" -> "127.0.0.1"
                "::1" -> host
                else -> null
            }
            if (':' in host) return host // OkHttp parsed a literal IPv6 address.
            val labels = host.split('.')
            if (host.length > 253 || labels.any { !label.matches(it) }) return null
            if (host.all { it.isDigit() || it == '.' } && (labels.size != 4 || labels.any {
                    it.toIntOrNull() !in 0..255 || (it.length > 1 && it.startsWith('0'))
                })) return null
            return host
        }
    }
}
