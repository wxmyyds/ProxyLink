package io.github.wxmyyds.proxylink

import java.net.InetAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
        api = Controller("test-only", server.port)
    }

    @After fun teardown() = server.shutdown()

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
            assertEquals("v2", Controller("", other.port).version())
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
        assertTrue(providers.usage.isEmpty())
        assertEquals("/providers/proxies", server.takeRequest().path)
        assertTrue(nodes.getValue("a").unavailable)
        assertNull(nodes.getValue("c").delayMs)
        val group = Group("Test", "a", listOf("a", "c", "b"))
        assertEquals(listOf("b", "c", "a"), group.matching("TEST", true, nodes))
        assertEquals(listOf("a"), group.matching("A", false, nodes))
        assertEquals(group.choices, group.matching("", false, nodes))
    }

    @Test fun quotasAreIndependentOfProxyListsAndNeverInventMissingLimits() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "missing":{"vehicleType":"HTTP","subscriptionInfo":{"Upload":3,"Total":0,"Expire":0}},
            "sample":{"vehicleType":"HTTP","subscriptionInfo":{"Upload":1073741824,"Download":4294967296,
                "Total":10737418240,"Expire":2000000000}},
            "virtual":{"vehicleType":"Compatible","subscriptionInfo":{"Total":123}},
            "static":{"vehicleType":"File"},
            "local":{"name":"default","subscriptionInfo":{"Total":10}},
            "https://example.invalid/feed":{"vehicleType":"HTTP","subscriptionInfo":{
                "Upload":4,"Download":5,"Total":8,"Expire":9223372036854775807}}
        }}"""))
        val result = api.providers()
        val usage = result.usage
        assertEquals(2, usage.size)
        assertEquals(SubscriptionUsage("订阅 1", 9, 8, 0), usage.first())
        assertEquals("112.5", usage.first().percentage.toPlainString())
        assertEquals(5368709120L, usage.last().used)
        assertEquals(5368709120L, usage.last().remaining)
        assertFalse(result.toString().contains("example.invalid"))
        assertEquals(1, server.requestCount)
    }

    @Test fun quotasUsePositiveLimitsAndIndependentRemainders() {
        val first = subscriptionUsage("one", JSONObject("""{"Total":3,"Upload":1}"""), 1)!!
        assertEquals("33.33", first.percentage.toPlainString())
        val second = SubscriptionUsage("two", 15, 10)
        assertEquals(SubscriptionUsage("总流量", 16, 13, 2), listOf(first, second).quotaSummary())
        assertNull(listOf(first, second.copy(total = Long.MAX_VALUE)).quotaSummary())
        assertNull(subscriptionUsage("x", JSONObject("""{"Total":3,"Upload":9223372036854775807,"Download":1}"""), 1))
        assertNull(subscriptionUsage("x", JSONObject("""{"Total":0}"""), 1))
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
