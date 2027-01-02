package io.github.wxmyyds.proxylink

import android.os.Looper
import androidx.lifecycle.viewModelScope
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class DashboardModelTest {
    private val server = MockWebServer()
    private lateinit var model: DashboardModel
    private val state get() = model.state.value
    private val proxies = """{"proxies":{"plan":{"type":"Selector","now":"a","all":["a","b"]}}}"""
    private val providers = """{"providers":{}}"""
    private val rule = """{"mode":"rule"}"""
    private val accepted = """{"status":"ok"}"""
    private val version = """{"version":"v1"}"""

    @Before fun start() = server.start(InetAddress.getByName("127.0.0.1"), 0)

    @After fun stop() {
        if (::model.isInitialized) model.viewModelScope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        server.shutdown()
    }

    private fun json(body: String) = server.enqueue(MockResponse().setBody(body))
    private fun status(code: Int) = server.enqueue(MockResponse().setResponseCode(code))

    // Only advance simulated time for the restart delays, not the live WebSocket timeout.
    private fun await(advance: Boolean = false, ready: () -> Boolean = { !state.busy }) {
        val main = shadowOf(Looper.getMainLooper())
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!ready()) {
            if (System.nanoTime() > limit) fail("Timed out after ${server.requestCount} requests")
            if (advance) main.idleFor(1500, TimeUnit.MILLISECONDS) else main.idle()
            Thread.sleep(5) // Let the real loopback server and OkHttp threads run.
        }
    }

    private fun connect(box: Boolean = false) {
        val app = RuntimeEnvironment.getApplication()
        val type = if (box) BackendType.SING_BOX else BackendType.MIHOMO
        ClientSettings(app).saveBackend(Backend(type = type, port = server.port), "")
        json(if (box) """{"version":"sing-box 1.13.14"}""" else version)
        json(if (box) """{"mode":"Custom","mode-list":["Custom","Rule"]}""" else rule)
        json(proxies)
        if (!box) json(providers)
        model = DashboardModel(app)
        await { !state.busy && state.subscriptions != null }
        assertEquals("a", state.groups.single().current)
        repeat(if (box) 3 else 4) { server.takeRequest() }
    }

    private fun requests(vararg expected: String) {
        for (entry in expected) {
            val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals(entry, "${request.method} ${request.path}")
        }
        assertNull(server.takeRequest(50, TimeUnit.MILLISECONDS))
    }

    @Test fun openingRulesOnlyUsesTheControllerAndLeavingDropsTheSnapshot() {
        connect()
        json("""{"rules":[{"index":0,"type":"Match","payload":"","proxy":"DIRECT","extra":{"disabled":true}}]}""")
        model.rules(RuleAction.Open)
        await { state.rules?.loading == false }
        assertTrue(state.rules!!.running!!.single().disabled == true)
        assertNull(state.rules!!.draft)
        model.rules(RuleAction.Save)
        model.rules(RuleAction.Leave)
        assertNull(state.rules)
        requests("GET /rules")
    }

    @Test fun brokenSettingsDoNotTriggerAnAnonymousConnectionOrImplicitOverwrite() {
        val app = RuntimeEnvironment.getApplication()
        val file = java.io.File(app.noBackupFilesDir, "backend-v1.json")
        file.writeText("{")
        model = DashboardModel(app)
        await()
        assertTrue(state.backendReadError)
        model.connect(Backend(), "")
        assertFalse(state.busy)
        assertEquals("{", file.readText())
        requests()
    }

    @Test fun returningFromManagerChecksLocalServiceAndRestoresAfterOfflineOrUnauthorized() {
        connect()
        val generation = state.streamGeneration
        status(401)
        model.recheckLocalBackend()
        await()
        assertNull(state.version)
        assertTrue(state.message.contains("鉴权失败"))
        requests("GET /version")
        json(version)
        json(rule)
        json(proxies)
        json(providers)
        model.recheckLocalBackend()
        await { !state.busy && state.subscriptions != null }
        assertEquals("v1", state.version)
        assertTrue(state.streamGeneration > generation)
        requests("GET /version", "GET /configs", "GET /proxies", "GET /providers/proxies")
        model.openSubscription(SubscriptionDraft(external = true))
        model.recheckLocalBackend()
        requests()
    }

    @Test fun offscreenConnectionsKeepCountingUntilOverviewRequestsTheView() {
        connect()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"connections":[{"id":"sample","download":100,"upload":20}]}""")
                webSocket.send("""{"connections":[]}""")
            }
        }))
        model.trackConnections(true)
        await { state.connections.closed.size == 1 }
        assertTrue(state.history.rows.isEmpty())
        repeat(2) { json("""{"inuse":5,"up":0,"down":0}""" + "\n") }
        model.observe(Feed.OVERVIEW)
        assertEquals(Totals(1, 20, 100), state.history.summary)
        model.observe(null)
        model.trackConnections(false)
    }

    @Test fun rejectedWritesKeepTheSessionAndTheSameLiveConnection() {
        connect()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"connections":[{"id":"live"}]}""")
            }
        }))
        model.trackConnections(true)
        await { state.connections.active.isNotEmpty() }
        val original = state
        fun checkRejected(code: Int, submit: () -> Unit) {
            status(code)
            submit()
            await()
            assertTrue(state.message.isNotBlank())
            assertEquals(original.version, state.version)
            assertEquals(original.groups, state.groups)
            assertEquals(original.nodes, state.nodes)
            assertEquals(original.routing, state.routing)
            assertSame(original.connections, state.connections)
        }
        checkRejected(404) { model.choose(original.groups.single(), "b") }
        checkRejected(400) { model.setRoutingMode(RoutingMode.GLOBAL) }
        checkRejected(404) { model.upgrade(Update.PANEL) }
        requests("GET /connections", "PUT /proxies/plan", "PATCH /configs", "POST /upgrade/ui")
    }

    @Test fun failedReadbacksNeverReplayAWrittenChoiceOrClaimConfirmation() {
        connect()
        status(204)
        status(503)
        model.choose(state.groups.single(), "b")
        await()
        assertTrue(state.message.contains("回读失败"))
        assertEquals("a", state.groups.single().current)
        status(204)
        status(503)
        model.setRoutingMode(RoutingMode.GLOBAL)
        await()
        assertTrue(state.message.contains("回读失败"))
        assertNull(state.routing)
        model.setRoutingMode(RoutingMode.GLOBAL)
        assertFalse(state.busy)
        assertEquals("v1", state.version)
        requests("PUT /proxies/plan", "GET /proxies", "PATCH /configs", "GET /configs")
    }

    @Test fun customModeAllowsOnlyListedStandardTargets() {
        connect(box = true)
        assertEquals(RoutingInfo(null, listOf(RoutingMode.RULE)), state.routing)
        model.setRoutingMode(RoutingMode.DIRECT)
        assertFalse(state.busy)
        status(204)
        json("""{"mode":"Rule","mode-list":["Custom","Rule"]}""")
        model.setRoutingMode(RoutingMode.RULE)
        await()
        assertEquals(RoutingMode.RULE, state.routing?.current)
        requests("PATCH /configs", "GET /configs")
    }

    @Test fun confirmedVersionSurvivesProxyReadFailure() {
        connect()
        json(accepted)
        status(503)
        json("""{"version":"v2"}""")
        json(rule)
        status(504)
        json(providers)
        model.upgrade(Update.CORE)
        await(advance = true) { !state.busy && state.subscriptions != null }
        assertEquals("v2", state.version)
        assertTrue(state.groups.isEmpty())
        assertNotNull(state.groupsError)
        assertTrue(state.message.contains("核心已更新：v1 → v2"))
        assertTrue(state.message.contains("代理组读取失败"))
        requests("POST /upgrade", "GET /version", "GET /version", "GET /configs", "GET /proxies", "GET /providers/proxies")
    }

    @Test fun restartIsSubmittedOnceAndSameVersionCanRecoverAfterDowntime() {
        connect()
        json(accepted)
        status(503)
        json(version)
        json(rule)
        json(proxies)
        json(providers)
        model.restartBackend()
        model.restartBackend()
        await(advance = true) { !state.busy && state.subscriptions != null }
        assertEquals("v1", state.version)
        assertFalse(state.restarting)
        assertTrue(state.message.contains("后端已响应"))
        requests("POST /restart", "GET /version", "GET /version", "GET /configs", "GET /proxies", "GET /providers/proxies")
    }

    @Test fun rejectedRestartPreservesSessionAndNoRecoveryDoesNotClaimSuccess() {
        connect()
        status(404)
        model.restartBackend()
        await()
        assertEquals("v1", state.version)
        assertTrue(state.message.contains("不支持重启"))
        requests("POST /restart")
        json(accepted)
        repeat(8) { status(502) }
        model.restartBackend()
        await(advance = true)
        assertFalse(state.restarting)
        assertNull(state.version)
        assertTrue(state.message.contains("尚未确认"))
        requests("POST /restart", *Array(8) { "GET /version" })
    }

    @Test fun singBoxHasNoRestartOrModuleImport() {
        connect(box = true)
        model.restartBackend()
        model.openSubscription()
        assertNull(state.editor)
        val incoming = SubscriptionDraft("示例", "https://example.invalid/test", external = true)
        model.openSubscription(incoming)
        model.saveSubscription()
        assertSame(incoming, state.editor)
        model.dismissSubscription()
        assertNull(state.editor)
        requests()
    }

    @Test fun unchangedVersionIsNotSuccessAndOnlyVersionIsPolled() {
        connect()
        json(accepted)
        repeat(8) { json(version) }
        model.upgrade(Update.CORE)
        await(advance = true)
        assertNull(state.updating)
        assertNull(state.version)
        assertTrue(state.message.contains("尚未确认新版本"))
        requests("POST /upgrade", *Array(8) { "GET /version" })
    }
}
