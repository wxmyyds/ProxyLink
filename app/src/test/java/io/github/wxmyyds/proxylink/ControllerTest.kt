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

    @Test fun onlyVisibleSelectors() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"version":"v1"}"""))
        server.enqueue(MockResponse().setBody("""{"proxies":{
            "one":{"type":"Selector","now":"A","all":["A","B"]},
            "two":{"type":"Selector","hidden":true},"auto":{"type":"URLTest"}}}"""))
        assertEquals("v1", api.version())
        assertEquals(listOf(Group("one", "A", listOf("A", "B"))), api.groups())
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
        assertEquals("info  first", api.logs().first())
        assertEquals("/logs?level=info", server.takeRequest().path)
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
