package io.github.wxmyyds.proxylink

import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONException
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ControllerTest {
    private val server = MockWebServer()
    private lateinit var api: Controller

    @Before fun setup() {
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        api = Controller(Backend(port = server.port), "test-only")
    }

    @After fun teardown() = server.shutdown()

    @Test fun hostIsNotAnArbitraryUrlAndHttpNeverResolvesRemoteNames() {
        fun parse(host: String, protocol: BackendProtocol) = Backend.parse(BackendType.MIHOMO, protocol, host, 9443)
        for (host in listOf("", "a b", "https://example.org", "a@b", "a/path", "a#b", "a?b", "host:443",
            "::notip", "1.2.3.999", "bad..domain", "a%2eb", "a\nb")) {
            assertNull(parse(host, BackendProtocol.HTTPS))
        }
        for (host in listOf("example.org", "192.168.0.1", "127.0.0.1.invalid", "0.0.0.0", "::")) {
            assertNull(parse(host, BackendProtocol.HTTP))
        }
        assertEquals("127.0.0.1", parse("localhost", BackendProtocol.HTTP)!!.host)
        assertEquals("http://[::1]:9443/", parse("[::1]", BackendProtocol.HTTP)!!.base.toString())
        assertEquals("https://example.org:9443/", parse("EXAMPLE.org", BackendProtocol.HTTPS)!!.base.toString())
    }

    @Test fun singBoxRecognizesItsModesAndRejectsUnsupportedWrites() = runBlocking {
        val box = Controller(Backend(type = BackendType.SING_BOX, port = server.port), "")
        server.enqueue(MockResponse().setBody("""{"version":"sing-box 1.13.14"}"""))
        assertEquals("sing-box 1.13.14", box.version())
        server.enqueue(MockResponse().setBody("""{"mode":"Rule","mode-list":["Rule","Global","Custom"]}"""))
        assertEquals(RoutingInfo(RoutingMode.RULE, listOf(RoutingMode.RULE, RoutingMode.GLOBAL)), box.mode())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { box.upgrade(Update.CORE) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { box.restart() } }
        assertThrows(IOException::class.java) { runBlocking { box.updateProvider("test") } }
        assertEquals(2, server.requestCount)
        server.enqueue(MockResponse().setBody("""{"version":"v1.19.34"}"""))
        assertThrows(BackendMismatch::class.java) { runBlocking { box.version() } }
        Unit
    }

    @Test fun controllerPortsAcceptOnlyDecimalValuesInRange() {
        assertEquals(1, parseControllerPort("1"))
        assertEquals(65535, parseControllerPort("65535"))
        for (text in listOf("", "0", "+80", "-1", "65536", " 80", "９０", "80/", "localhost:80", "1234567890123")) {
            assertNull(parseControllerPort(text))
        }
    }

    @Test fun newControllerDoesNotReuseThePreviousBearerHeader() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"version":"v1"}"""))
        api.version()
        assertNotNull(server.takeRequest().getHeader("Authorization"))
        val other = MockWebServer()
        other.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            other.enqueue(MockResponse().setBody("""{"version":"v2"}"""))
            assertEquals("v2", Controller(Backend(port = other.port), "").version())
            assertNull(other.takeRequest().getHeader("Authorization"))
        } finally {
            other.shutdown()
        }
    }

    @Test fun groupsKeepConfiguredOrderAndAutomaticStrategiesReadOnly() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"version":"v1"}"""))
        server.enqueue(MockResponse().setBody("""{"proxies":{
            "one":{"type":"Selector","now":"A","all":["A","B"]},
            "two":{"type":"Selector","hidden":true},"auto":{"type":"URLTest","all":["B"],"now":"B"},
            "GLOBAL":{"type":"Selector","all":["one","auto"],"now":"one"},
            "A":{"type":"Direct","history":[{"delay":37},{"delay":42}]}}}"""))
        assertEquals("v1", api.version())
        val snapshot = api.proxies()
        assertEquals(listOf("one", "auto", "GLOBAL"), snapshot.groups.map { it.name })
        assertEquals(Group("one", "A", listOf("A", "B")), snapshot.groups.first())
        assertFalse(snapshot.groups[1].manual)
        assertEquals(42, snapshot.nodes["A"]?.delayMs)
        val first = server.takeRequest()
        assertEquals("/version", first.path)
        assertEquals("Bearer test-only", first.getHeader("Authorization"))
        assertEquals("/proxies", server.takeRequest().path)
    }

    @Test fun modeReadsAndPatchesOnlyTheWireValueWithoutAnImplicitRefresh() = runBlocking {
        val modes = mapOf(RoutingMode.RULE to "rule", RoutingMode.DIRECT to "direct", RoutingMode.GLOBAL to "global")
        for ((mode, wire) in modes) {
            server.enqueue(MockResponse().setBody("""{"mode":"$wire","port":7890,"authentication":["private"]}"""))
            assertEquals(RoutingInfo(mode, RoutingMode.entries), api.mode())
            val get = server.takeRequest()
            assertEquals("GET", get.method)
            assertEquals("/configs", get.path)
            assertEquals("Bearer test-only", get.getHeader("Authorization"))

            server.enqueue(MockResponse().setResponseCode(204))
            api.setMode(mode)
            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            assertEquals("/configs", patch.path)
            assertEquals("Bearer test-only", patch.getHeader("Authorization"))
            assertEquals("application/json; charset=utf-8", patch.getHeader("Content-Type"))
            assertEquals("""{"mode":"$wire"}""", patch.body.readUtf8())
        }
        assertEquals(6, server.requestCount)
    }

    @Test fun invalidModeNeverDefaultsOrExposesTheConfiguration() {
        for (body in listOf("{}", """{"mode":null}""", """{"mode":1}""", """{"mode":"private"}""",
            """{"authentication":["private"],"mode":}""")) {
            server.enqueue(MockResponse().setBody(body))
            val error = assertThrows(JSONException::class.java) { runBlocking { api.mode() } }
            assertFalse(error.toString().contains("private"))
        }
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(401, assertThrows(ApiError::class.java) { runBlocking { api.mode() } }.code)
        server.enqueue(MockResponse().setBody("""{"mode":"rule"}"""))
        assertEquals(200, assertThrows(ApiError::class.java) { runBlocking { api.setMode(RoutingMode.RULE) } }.code)
    }

    @Test fun modePatchIsNotReplayedAfterDisconnect() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setResponseCode(204))
        assertThrows(IOException::class.java) { runBlocking { api.setMode(RoutingMode.GLOBAL) } }
        assertEquals("PATCH", server.takeRequest().method)
        assertEquals(1, server.requestCount)
    }

    @Test fun delayEncodesOneSegmentAndAsksOnlyTheControllerToProbe() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"delay":42}"""))
        assertEquals(42, api.delay("组 /?#%2F+"))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("Bearer test-only", request.getHeader("Authorization"))
        val url = checkNotNull(request.requestUrl)
        assertEquals("/proxies/%E7%BB%84%20%2F%3F%23%252F+/delay", url.encodedPath)
        assertEquals(2, url.querySize)
        assertEquals("https://www.gstatic.com/generate_204", url.queryParameter("url"))
        assertEquals("5000", url.queryParameter("timeout"))
        assertEquals(1, server.requestCount)
    }

    @Test fun providerProbeUsesTheProviderKeyAndOneEncodedNodeWithoutFallback() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "源 /%":{"name":"display","vehicleType":"HTTP","proxies":[{"name":"A /?#"}]}}}"""))
        val node = api.providers().nodes.getValue("A /?#")
        assertEquals("源 /%", node.provider)
        server.takeRequest()
        server.enqueue(MockResponse().setBody("""{"delay":123}"""))
        assertEquals(123, api.delay("A /?#", node.provider))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("Bearer test-only", request.getHeader("Authorization"))
        val url = checkNotNull(request.requestUrl)
        assertEquals("/providers/proxies/%E6%BA%90%20%2F%25/A%20%2F%3F%23/healthcheck", url.encodedPath)
        assertEquals("https://www.gstatic.com/generate_204", url.queryParameter("url"))
        assertEquals("5000", url.queryParameter("timeout"))
        server.enqueue(MockResponse().setResponseCode(404))
        val failure = runCatching { api.delay("A /?#", node.provider) }.exceptionOrNull()
        assertEquals(404, (failure as ApiError).code)
        assertEquals(3, server.requestCount)
    }

    @Test fun providerUpdateUsesTheOriginalKeyEvenWithoutNodesAndOnlyAccepts204() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "源 /%":{"name":"display","vehicleType":"HTTP"}}}"""))
        val provider = api.providers().subscriptions.single()
        assertEquals("display", provider.name)
        val key = checkNotNull(provider.updateKey)
        assertEquals("源 /%", key)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(204))
        api.updateProvider(key)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/providers/proxies/%E6%BA%90%20%2F%25", request.path)
        assertEquals("Bearer test-only", request.getHeader("Authorization"))
        assertEquals("", request.body.readUtf8())
        server.enqueue(MockResponse().setBody("private"))
        val failure = runCatching { api.updateProvider(key) }.exceptionOrNull() as ApiError
        assertEquals(200, failure.code)
        assertFalse(failure.toString().contains("private"))
        assertEquals(3, server.requestCount)
    }

    @Test fun ambiguousOrSensitiveProviderKeysAreNotUsedForProbes() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "a":{"vehicleType":"HTTP","proxies":[{"name":"same"},{"name":"unique"}]},
            "b":{"vehicleType":"File","proxies":[{"name":"same"}]},
            "c":{"vehicleType":"Inline","proxies":[{"name":"same"}]},
            "https://example.invalid/feed":{"vehicleType":"HTTP","proxies":[{"name":"url"}]}
        }}"""))
        val result = api.providers()
        assertEquals(setOf("unique"), result.nodes.keys)
        assertEquals(listOf("a", "b", null, null), result.subscriptions.map { it.updateKey })
        assertFalse(result.toString().contains("example.invalid"))
        for (key in listOf("", ".", "..", "https://example.invalid/", "src?secret")) {
            assertTrue(runCatching { api.delay("A", key) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { api.updateProvider(key) }.exceptionOrNull() is IOException)
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun delayRejectsPathNavigationAndNonPositiveOrMalformedSamples() {
        for (name in listOf("", ".", "..")) {
            assertThrows(IOException::class.java) { runBlocking { api.delay(name) } }
        }
        assertEquals(0, server.requestCount)
        for (value in listOf("0", "-1", "1.5", "65536", "4294967297", "\"42\"", "true", "null")) {
            server.enqueue(MockResponse().setBody("""{"delay":$value}"""))
            assertThrows(JSONException::class.java) { runBlocking { api.delay("A") } }
        }
        server.enqueue(MockResponse().setBody("{}"))
        assertThrows(JSONException::class.java) { runBlocking { api.delay("A") } }
    }

    @Test fun delayModeProviderUpdateAndRestartDoNotRetryTimeoutsServiceFailuresOrRedirects() {
        val calls = listOf<suspend () -> Unit>({ api.mode() }, { api.setMode(RoutingMode.DIRECT) },
            { api.delay("A") }, { api.updateProvider("source") }, { api.restart() })
        for (call in calls) {
            for (code in listOf(302, 404, 408, 503, 504)) {
                server.enqueue(MockResponse().setResponseCode(code)
                    .addHeader("Location", server.url("/elsewhere")).addHeader("Retry-After", "0"))
                assertEquals(code, assertThrows(ApiError::class.java) { runBlocking { call() } }.code)
            }
        }
        assertEquals(25, server.requestCount)
    }

    @Test fun selectEncodesOneSegmentAndJson() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val name = "A \"🌐\""
        api.select("组 /?#", name)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/proxies/%E7%BB%84%20%2F%3F%23", request.path)
        assertEquals(name, JSONObject(request.body.readUtf8()).getString("name"))
    }

    @Test fun streamCanBeCancelledAfterFirstLine() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"type\":\"info\",\"payload\":\"first\"}\n{\"type\":\"error\",\"payload\":\"next\"}\n"))
        val entry = api.logs().first()
        assertEquals("info", entry.level)
        assertEquals("first", entry.message)
        assertEquals("/logs?level=info", server.takeRequest().path)
    }

    @Test fun oneTrafficSampleAndMinimalResourceSnapshot() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"up\":123,\"down\":99,\"downTotal\":9876543210}\n"))
        assertEquals(Traffic(123, 99, null, 9876543210), api.traffic().first())
        assertEquals("/traffic", server.takeRequest().path)
        server.enqueue(MockResponse().setBody("{\"inuse\":0}\n{\"inuse\":456789}\n"))
        assertEquals(456789L, api.memory().first())
        assertEquals("/memory", server.takeRequest().path)
        assertEquals("—", bytes(null))
        assertEquals("1.54 kB", bytes(1536L))
        assertEquals("1.5 KiB", bytes(1536L, true))
    }

    @Test fun closeTargetsOneEncodedIdAndNeverRetries() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        api.closeConnection("one/two")
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/connections/one%2Ftwo", request.path)
        assertEquals("Bearer test-only", request.getHeader("Authorization"))
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setResponseCode(204))
        assertThrows(ApiError::class.java) { runBlocking { api.closeConnection("id") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.closeConnection("") } }
        assertEquals(2, server.requestCount)
    }

    @Test fun connectionsUseAuthenticatedWebSocketWithoutUrlToken() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"connections":null,"uploadTotal":321,"downloadTotal":987}""")
                webSocket.close(1000, null)
            }
        }))
        assertEquals(ConnectionFrame(emptyMap(), 321, 987), api.connections().first())
        val request = server.takeRequest()
        assertEquals("/connections", request.path)
        assertEquals("websocket", request.getHeader("Upgrade"))
        assertEquals("Bearer test-only", request.getHeader("Authorization"))
    }

    @Test fun providerHistoryAndStableFiltering() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "source":{"vehicleType":"HTTP","proxies":[
              {"name":"a","type":"Example","history":[{"delay":0}]},
              {"name":"b","type":"Example","history":[{"delay":81}]},
              {"name":"c","type":"Example","history":[]}]}}}"""))
        val providers = api.providers()
        val nodes = providers.nodes
        val source = providers.subscriptions.single()
        assertEquals(ProxyProvider("source", "HTTP", updateKey = "source"), source)
        assertEquals("/providers/proxies", server.takeRequest().path)
        assertTrue(nodes.getValue("a").unavailable)
        assertNull(nodes.getValue("c").delayMs)
        val group = Group("Test", "a", listOf("a", "c", "b"))
        assertEquals(1, group.availableCount(nodes))
        assertEquals(listOf("b", "c", "a"), group.orderedChoices(ProxySort.DELAY_ASC, nodes))
        assertEquals(group.choices, group.orderedChoices(ProxySort.CONFIG, nodes))
    }

    @Test fun proxySortPreservesTiesAndKeepsUnknownAndFailedValuesLast() {
        val original = listOf("D", "c", "B", "A", "f", "E", "G")
        val group = Group("test", "B", original)
        val node = Node("Example", 50, false, "")
        val nodes = mapOf(
            "D" to node.copy(unavailable = true), "c" to node, "B" to node.copy(delayMs = 100),
            "A" to node, "f" to node.copy(delayMs = null), "G" to node.copy(delayFailed = true),
        )
        assertEquals(3, group.availableCount(nodes))
        assertEquals(listOf("A", "B", "c", "D", "E", "f", "G"), group.orderedChoices(ProxySort.NAME_ASC, nodes))
        assertEquals(listOf("G", "f", "E", "D", "c", "B", "A"), group.orderedChoices(ProxySort.NAME_DESC, nodes))
        assertEquals(listOf("c", "A", "B", "f", "E", "D", "G"), group.orderedChoices(ProxySort.DELAY_ASC, nodes))
        assertEquals(listOf("B", "c", "A", "f", "E", "D", "G"), group.orderedChoices(ProxySort.DELAY_DESC, nodes))
        assertEquals(original, group.orderedChoices(ProxySort.CONFIG, nodes))
        val extreme = nodes + ("B" to node.copy(delayMs = Int.MAX_VALUE))
        assertEquals(listOf("c", "A", "B", "f", "E", "D", "G"), group.orderedChoices(ProxySort.DELAY_ASC, extreme))
    }

    @Test fun quotasAreIndependentOfProxyListsAndNeverInventMissingLimits() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "missing":{"vehicleType":"HTTP","subscriptionInfo":{"Upload":3,"Total":0,"Expire":0}},
            "sample":{"vehicleType":"HTTP","updatedAt":"2024-01-01T08:00:00.123456789+08:00",
                "subscriptionInfo":{"Upload":1073741824,"Download":4294967296,
                "Total":10737418240,"Expire":2000000000}},
            "virtual":{"vehicleType":"Compatible","subscriptionInfo":{"Total":123}},
            "static":{"vehicleType":"File","proxies":[],"updatedAt":"0001-01-01T00:00:00Z"},
            "local":{"name":"default","subscriptionInfo":{"Total":10}},
            "https://example.invalid/feed":{"vehicleType":"HTTP","updatedAt":"not-a-date","subscriptionInfo":{
                "Upload":4,"Download":5,"Total":8,"Expire":9223372036854775807}}
        }}"""))
        val result = api.providers()
        val cards = result.subscriptions
        assertEquals(listOf("订阅 1", "missing", "sample", "static"), cards.map { it.name })
        assertEquals(SubscriptionUsage(9, 8, 0), cards.first().usage)
        assertEquals("112.5", cards.first().usage?.percentage?.toPlainString())
        assertNull(cards.first().expire)
        assertNull(cards.first().updatedAt)
        assertEquals(SubscriptionUsage(3, null), cards[1].usage)
        assertNull(cards[1].usage?.percentage)
        assertEquals(0L, cards[1].expire)
        assertEquals(1704067200L, cards[2].updatedAt)
        assertEquals(2000000000L, cards[2].expire)
        assertEquals(5368709120L, cards[2].usage?.used)
        assertEquals(5368709120L, cards[2].usage?.remaining)
        assertEquals(ProxyProvider("static", "File", updateKey = "static"), cards.last())
        assertFalse(result.toString().contains("example.invalid"))
        assertEquals(1, server.requestCount)
    }

    @Test fun quotasUsePositiveLimitsAndIndependentRemainders() {
        val first = subscriptionUsage(JSONObject("""{"Total":3,"Upload":1}"""))!!
        assertEquals("33.33", first.percentage?.toPlainString())
        val second = SubscriptionUsage(15, 10)
        val unknown = SubscriptionUsage(12, null)
        assertEquals(SubscriptionUsage(16, 13, 2), listOf(first, second, unknown).quotaSummary())
        assertNull(listOf(first, unknown).quotaSummary())
        assertNull(listOf(first, second.copy(total = Long.MAX_VALUE)).quotaSummary())
        assertNull(subscriptionUsage(JSONObject("""{"Total":3,"Upload":9223372036854775807,"Download":1}""")))
        assertNull(subscriptionUsage(JSONObject("""{"Total":0}""")))
        assertNull(subscriptionUsage(JSONObject("""{"Total":-1,"Download":42}""")))
    }

    @Test fun versionConfirmationRequiresANonblankString() {
        for (body in listOf("""{"version":null}""", """{"version":42}""", """{"version":" "}""")) {
            server.enqueue(MockResponse().setBody(body))
            assertThrows(JSONException::class.java) { runBlocking { api.version() } }
        }
    }

    @Test fun singBoxCustomModeMustBeListedAndDoesNotInventStandardOptions() {
        val box = Controller(Backend(type = BackendType.SING_BOX, port = server.port), "")
        fun mode(list: String): RoutingInfo {
            server.enqueue(MockResponse().setBody("""{"mode":"Custom","mode-list":$list}"""))
            return runBlocking { box.mode() }
        }
        assertEquals(RoutingInfo(null, listOf(RoutingMode.RULE, RoutingMode.GLOBAL)),
            mode("""["Global","Rule","CUSTOM"]"""))
        assertEquals(RoutingInfo(null, emptyList()), mode("""["Custom"]"""))
        assertThrows(JSONException::class.java) { mode("""["Rule","Global"]""") }
    }

    @Test fun restartUsesCurrentControllerCredentialsAndRequiresExplicitAcceptance() {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        runBlocking { api.restart() }
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/restart", request.path)
        assertEquals("Bearer test-only", request.getHeader("Authorization"))
        assertEquals(0L, request.bodySize)
        server.enqueue(MockResponse().setBody("""{"status":"error"}"""))
        assertThrows(JSONException::class.java) { runBlocking { api.restart() } }
        assertEquals(2, server.requestCount)
    }

    @Test fun updatesUseSeparateRoutesAndCheckStatus() {
        for (target in listOf(Update.PANEL, Update.CORE)) {
            server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
            runBlocking { api.upgrade(target) }
            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals(if (target == Update.PANEL) "/upgrade/ui" else "/upgrade", req.path)
        }
        server.enqueue(MockResponse().setBody("""{"status":"error"}"""))
        assertThrows(JSONException::class.java) { runBlocking { api.upgrade(Update.CORE) } }
    }

    @Test fun doNotFollowRedirectOrRetryDeniedRequest() {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", server.url("/elsewhere")))
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(302, assertThrows(ApiError::class.java) { runBlocking { api.version() } }.code)
        assertEquals(401, assertThrows(ApiError::class.java) { runBlocking { api.upgrade(Update.CORE) } }.code)
        assertEquals(2, server.requestCount)
    }
}
