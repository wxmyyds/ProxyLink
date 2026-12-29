package io.github.wxmyyds.proxylink

import java.net.InetAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
        server.enqueue(MockResponse().setBody("""{"connections":[{},{}],"memory":456789}"""))
        val history = ConnectionHistory()
        assertEquals(Resources(2, 456789), api.connections(history, emptyMap()).resources)
        assertEquals("/connections", server.takeRequest().path)
        server.enqueue(MockResponse().setBody("""{"connections":null}"""))
        assertEquals(Resources(0, null), api.connections(history, emptyMap()).resources)
        assertEquals("—", bytes(null))
        assertEquals("1.5 KB", bytes(1536L))
    }

    @Test fun topologyIsLiveButHistoryCountsOnlyDeltasAndDropsIdentifiers() = runBlocking {
        val history = ConnectionHistory()
        val nodes = mapOf("sample-name" to Node("Example", null, false, ""))
        suspend fun poll(up: Int, down: Int): ConnectionSnapshot {
            server.enqueue(MockResponse().setBody("""{"connections":[
                {"id":"private-id","metadata":{"network":"tcp","host":"private-host"},
                 "chains":["sample-name","sample-group"],"rule":"RuleSet","rulePayload":"private-rule",
                 "upload":$up,"download":$down},
                {"id":"b","metadata":{"network":"udp"},"chains":["DIRECT"],"rule":"GeoIP",
                 "upload":0,"download":2}] }"""))
            return api.connections(history, nodes)
        }
        val proxy = Route("TCP", "规则集", "代理")
        val direct = Route("UDP", "GeoIP", "直连")
        val first = poll(10, 20)
        assertEquals(mapOf(proxy to 1, direct to 1), first.paths)
        val next = poll(15, 25)
        assertEquals(Totals(1, 15, 25), next.history[proxy])
        assertEquals(Totals(1, 0, 2), next.history[direct])
        assertFalse(next.toString().contains("private-"))
        assertFalse(next.toString().contains("sample-"))
        server.enqueue(MockResponse().setBody("""{"connections":null}"""))
        val idle = api.connections(history, nodes)
        assertTrue(idle.paths.isEmpty())
        assertEquals(next.history, idle.history)
        assertEquals(Totals(2, 17, 28), poll(2, 3).history[proxy])
        assertEquals(Totals(1, 10, 20), first.history[proxy])
    }

    @Test fun providerHistoryAndStableFiltering() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":{
            "source":{"vehicleType":"HTTP","proxies":[
              {"name":"a","type":"Example","history":[{"delay":0}]},
              {"name":"b","type":"Example","history":[{"delay":81}]},
              {"name":"c","type":"Example","history":[]}]}}}"""))
        val providers = api.providers()
        val nodes = providers.nodes
        assertEquals(listOf(SubscriptionUsage("source", null, null, null, null)), providers.usage)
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
            "https://example.invalid/feed":{"vehicleType":"HTTP","subscriptionInfo":{
                "Upload":4,"Download":5,"Total":8,"Expire":9223372036854775807}}
        }}"""))
        val result = api.providers()
        val usage = result.usage
        assertEquals(3, usage.size)
        assertEquals("订阅 1", usage.first().name)
        assertEquals(0L, usage.first().remaining)
        assertNull(usage.first().expiresAt)
        assertNull(usage[1].used)
        assertNull(usage[1].total)
        assertNull(usage[1].expiresAt)
        assertEquals(5368709120L, usage.last().used)
        assertEquals(5368709120L, usage.last().remaining)
        assertEquals(2000000000L, usage.last().expiresAt)
        assertFalse(result.toString().contains("example.invalid"))
        assertEquals(1, server.requestCount)
    }

    @Test fun onlyCompleteAndRepresentableQuotasCanBeCombined() {
        val first = SubscriptionUsage("one", 2, 8, 20, null)
        val second = SubscriptionUsage("two", 4, 10, 30, null)
        assertEquals(QuotaSummary(24, 50), listOf(first, second).quotaSummary())
        assertNull(listOf(first, second.copy(total = null)).quotaSummary())
        assertNull(listOf(first, second.copy(download = null)).quotaSummary())
        assertNull(listOf(first, second.copy(total = Long.MAX_VALUE)).quotaSummary())
        assertNull(second.copy(upload = Long.MAX_VALUE).used)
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
