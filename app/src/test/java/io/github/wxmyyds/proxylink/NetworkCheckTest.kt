package io.github.wxmyyds.proxylink

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class NetworkCheckTest {
    // Every check below supplies an in-memory transport. No DNS, sockets or controller fixture.
    private fun synthetic(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(5000L, block) }

    @Test fun statisticsIgnoreFailuresAndRoundPositiveAverage() {
        assertNull(latencyStats(emptyList()))
        assertNull(latencyStats(listOf(0, -1)))
        assertEquals(LatencyStats(100, 101, 101), latencyStats(listOf(101, 0, -2, 100)))
    }

    @Test fun fourSchemasOnlyUseCountryAndNeverUseTheAddressAsALabel() {
        val ipip = checkNotNull(parseExit(ExitApi.IPIP,
            """{"ret":"ok","data":{"ip":"192.0.2.2","location":["国家","城市","城市","","机构"]}}"""))
        assertEquals("国家", ipip.country)
        assertEquals("***.***.***.***", ipip.address(false))
        assertEquals("192.0.2.2", ipip.address(true))
        val ipsb = checkNotNull(parseExit(ExitApi.IPSB,
            """{"ip":"2001:0db8::5","country":"XX","organization":null,"asn_organization":"Example"}"""))
        assertEquals("XX", ipsb.country)
        assertEquals("2001:db8:****:****", ipsb.address(false))
        assertEquals("2001:0db8::5", ipsb.address(true))
        val whois = checkNotNull(parseExit(ExitApi.IPWHOIS,
            """{"success":true,"ip":"2001::5","country":"YY","connection":{"org":"Example"}}"""))
        assertEquals("YY", whois.country)
        assertEquals("2001:0:****:****", whois.address(false))
        val ipapi = checkNotNull(parseExit(ExitApi.IPAPI,
            """{"ip":"203.0.113.8","location":{"country":"Japan","country_code":"JP","city":"Tokyo"},"company_name":"Example"}"""))
        assertEquals("日本", ipapi.country)
        assertEquals("法国", parseExit(ExitApi.IPAPI, """{"ip":"203.0.113.8","cc":"fr"}""")?.country)
        assertEquals("", parseExit(ExitApi.IPSB, """{"ip":"192.0.2.1","country":"192.0.2.1"}""")?.country)
        assertEquals("203.0.113.8", ipapi.address(true))
        val bare = checkNotNull(parseExit(ExitApi.IPSB, """{"ip":"192.0.2.1","organization":"192.0.2.1"}"""))
        assertEquals("", bare.country)
        assertEquals("***.***.***.***", bare.address(false))
        assertEquals("192.0.2.1", bare.address(true))
    }

    @Test fun invalidResponsesDoNotBecomeExitAddresses() {
        assertNull(parseExit(ExitApi.IPSB, "not json"))
        assertNull(parseExit(ExitApi.IPIP, """{"ret":"error","data":{"ip":"192.0.2.1"}}"""))
        assertNull(parseExit(ExitApi.IPWHOIS, """{"success":false,"ip":"192.0.2.1"}"""))
        assertNull(parseExit(ExitApi.IPAPI, """{"error":"failed","ip":"192.0.2.1"}"""))
        for (bad in listOf("example.invalid", "256.0.2.1", "192.0.2.1:80", "192.0.2", ":::", "2001::1::1", "fe80::1%wlan0")) {
            assertNull(parseExit(ExitApi.IPSB, """{"ip":"$bad"}"""))
        }
    }

    @Test fun bodyLimitCoversUnknownLengthAndUnsuccessfulStatuses() {
        fun read(body: ResponseBody, status: Int = 200) = Response.Builder()
            .request(Request.Builder().url("https://example.invalid/").build())
            .code(status).protocol(Protocol.HTTP_1_1).message("synthetic").body(body).build()
            .use { it.networkBody(4)?.utf8() }
        assertEquals("1234", read("1234".toResponseBody()))
        assertNull(read("".toResponseBody()))
        assertNull(read("12345".toResponseBody()))
        assertNull(read(Buffer().writeUtf8("12345").asResponseBody()))
        assertNull(read("1234".toResponseBody(), 302))
        assertNull(read("1234".toResponseBody(), 503))
    }

    @Test fun onlyChangingTheApiQueriesOneSlotImmediately() = synthetic {
        val requests = ConcurrentLinkedQueue<Request>()
        val checks = NetworkChecks { request, _ -> requests.add(request); null }
        assertEquals(NetworkState(), checks.state.value)
        checks.start(this, NetworkRequest.ToggleVisibility)
        checks.start(this, NetworkRequest.Select(0, ExitApi.IPIP))
        checks.start(this, NetworkRequest.Select(-1, ExitApi.IPAPI))
        checks.start(this, NetworkRequest.Select(2, ExitApi.IPAPI))
        assertTrue(requests.isEmpty())
        checks.start(this, NetworkRequest.Select(1, ExitApi.IPAPI))
        coroutineContext.job.children.toList().joinAll()
        assertEquals("https://api.ipapi.is/", requests.single().url.toString())
        assertEquals(ExitSlot(ExitApi.IPIP), checks.state.value.exits[0])
        assertEquals(ExitSlot(ExitApi.IPAPI, ExitResult.Failed), checks.state.value.exits[1])
        val completed = checks.state.value
        checks.stop()
        assertEquals(completed, checks.state.value)
        assertEquals(1, requests.size)
    }

    @Test fun fourParallelWorkersEachFinishTenSequentialSamples() = synthetic {
        val requests = ConcurrentLinkedQueue<Request>()
        val started = Channel<String>(4)
        val release = CompletableDeferred<Unit>()
        val checks = NetworkChecks { request, limit ->
            requests.add(request)
            assertEquals(256 * 1024, limit)
            if (!release.isCompleted) {
                started.send(request.url.host)
                release.await()
            }
            when (request.url.host) {
                "apps.bdimg.com" -> null
                "yt3.ggpht.com" -> "<html>".encodeUtf8()
                else -> "000001000100".decodeHex()
            }
        }
        assertTrue(requests.isEmpty())
        checks.start(this, NetworkRequest.Measure)
        val hosts = setOf("apps.bdimg.com", "www.cloudflare.com", "github.githubassets.com", "yt3.ggpht.com")
        assertEquals(hosts, List(4) { started.receive() }.toSet())
        assertTrue(checks.state.value.measuring)
        checks.start(this, NetworkRequest.Measure)
        release.complete(Unit)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(hosts.associateWith { 10 }, requests.groupingBy { it.url.host }.eachCount())
        for (request in requests) {
            assertTrue(request.url.isHttps)
            assertEquals("/favicon.ico", request.url.encodedPath)
            assertEquals(setOf("_"), request.url.queryParameterNames)
            assertNotNull(request.url.queryParameter("_")?.toLongOrNull())
            assertEquals("GET", request.method)
            assertEquals(setOf("Cache-Control"), request.headers.names())
            assertEquals("no-store", request.header("Cache-Control"))
        }
        val state = checks.state.value
        assertFalse(state.measuring)
        assertEquals(4, state.samples.size)
        for ((target, samples) in state.samples) {
            assertEquals(10, samples.size)
            val failed = target == LatencyTarget.BAIDU || target == LatencyTarget.YOUTUBE
            assertTrue(samples.all { if (failed) it == 0 else it > 0 })
        }
    }

    @Test fun selectingReplacesOnlyOneSlotAndIgnoresItsLateResult() = synthetic {
        val old = CompletableDeferred<Job>()
        val release = CompletableDeferred<Unit>()
        val requests = ConcurrentLinkedQueue<String>()
        val checks = NetworkChecks { request, limit ->
            assertEquals(32 * 1024, limit)
            assertEquals(setOf("Cache-Control"), request.headers.names())
            requests.add(request.url.toString())
            when (request.url.host) {
                "myip.ipip.net" -> {
                    old.complete(currentCoroutineContext().job)
                    withContext(NonCancellable) { release.await() }
                    """{"ret":"ok","data":{"ip":"192.0.2.1"}}"""
                }
                "api.ip.sb" -> """{"ip":"192.0.2.2"}"""
                else -> """{"success":true,"ip":"192.0.2.3"}"""
            }.encodeUtf8()
        }
        try {
            checks.start(this, NetworkRequest.Lookup)
            val job = old.await()
            checks.start(this, NetworkRequest.Lookup)
            val partial = checks.state.first { it.exits[1].result is ExitResult.Success }
            assertEquals(ExitResult.Loading, partial.exits[0].result)
            assertFalse(partial.reveal)
            checks.start(this, NetworkRequest.ToggleVisibility)
            assertTrue(checks.state.value.reveal)
            checks.start(this, NetworkRequest.Select(0, ExitApi.IPWHOIS))
            assertTrue(job.isCancelled)
            assertFalse(checks.state.value.reveal)
            val updated = checks.state.first { it.exits[0].result is ExitResult.Success }
            assertSame(partial.exits[1], updated.exits[1])
            assertEquals("192.0.2.3", (updated.exits[0].result as ExitResult.Success).address(true))
            release.complete(Unit)
            job.join()
            assertEquals(updated, checks.state.value)
            assertEquals(listOf("https://api.ip.sb/geoip", "https://ipwho.is/", "https://myip.ipip.net/json"),
                requests.sorted())
            checks.stop()
            assertEquals(updated, checks.state.value)
        } finally {
            release.complete(Unit)
        }
    }

    @Test fun tabsAndBackgroundKeepBothResultsAndSourcesButNeverTheRevealFlag() = synthetic {
        val requests = AtomicInteger()
        val finish = CompletableDeferred<Unit>()
        val session = NetworkSession()
        val checks = NetworkChecks(session) { request, _ ->
            requests.incrementAndGet()
            if (request.url.host == ExitApi.IPWHOIS.host) {
                finish.await()
                """{"success":true,"ip":"192.0.2.10","country":"示例甲"}""".encodeUtf8()
            } else """{"ip":"192.0.2.11","country":"示例乙"}""".encodeUtf8()
        }
        checks.start(this, NetworkRequest.Select(0, ExitApi.IPWHOIS))
        checks.start(this, NetworkRequest.Select(1, ExitApi.IPAPI))
        val partial = checks.state.first { it.exits[1].result is ExitResult.Success }
        checks.start(this, NetworkRequest.ToggleVisibility)
        assertTrue(checks.state.value.reveal)
        checks.leaveOverview()
        assertFalse(checks.state.value.reveal)
        assertSame(partial.exits[1], checks.state.value.exits[1])
        finish.complete(Unit)
        coroutineContext.job.children.toList().joinAll()
        val complete = checks.state.value
        assertEquals(listOf(ExitApi.IPWHOIS, ExitApi.IPAPI), complete.exits.map { it.api })
        assertEquals(listOf("192.0.2.10", "192.0.2.11"),
            complete.exits.map { (it.result as ExitResult.Success).address(true) })
        checks.leaveOverview()
        assertEquals(complete, checks.state.value)
        checks.start(this, NetworkRequest.ToggleVisibility)
        assertTrue(checks.state.value.reveal)
        checks.stop()
        assertEquals(complete, checks.state.value)
        assertEquals(complete, NetworkChecks(session).state.value)
        assertEquals(NetworkState(), NetworkChecks().state.value)
        assertEquals(2, requests.get())
    }

    @Test fun coldLaunchChecksAllTargetsOnlyOnceAcrossForegroundAndModelChanges() = synthetic {
        val requests = ConcurrentLinkedQueue<String>()
        val session = NetworkSession()
        fun modelChecks() = NetworkChecks(session) { request, _ ->
            requests.add(request.url.host)
            when (request.url.host) {
                ExitApi.IPSB.host -> """{"ip":"192.0.2.2"}""".encodeUtf8()
                ExitApi.IPIP.host -> null
                else -> "000001000100".decodeHex()
            }
        }
        val checks = modelChecks()
        checks.startOnce(CoroutineScope(Job().apply { cancel() }))
        assertFalse(session.startupClaimed.get())
        checks.startOnce(this)
        coroutineContext.job.children.toList().joinAll()
        val expected = LatencyTarget.entries.associate { it.host to NETWORK_ROUNDS } +
            mapOf(ExitApi.IPIP.host to 1, ExitApi.IPSB.host to 1)
        assertEquals(expected, requests.groupingBy { it }.eachCount())
        assertFalse(checks.state.value.measuring)
        assertFalse(checks.state.value.checking)
        val samples = checks.state.value.samples
        assertTrue(samples.values.all { row -> row.size == NETWORK_ROUNDS && row.all { it > 0 } })
        checks.start(this, NetworkRequest.ToggleVisibility)
        assertTrue(checks.state.value.reveal)
        checks.leaveOverview()
        assertFalse(checks.state.value.reveal)
        val retained = checks.state.value.exits
        checks.startOnce(this)
        assertEquals(retained, checks.state.value.exits)
        assertTrue(retained[1].result is ExitResult.Success)
        checks.stop()
        checks.startOnce(this)
        val reopened = modelChecks()
        reopened.startOnce(this)
        assertEquals(NetworkState(samples = samples, exits = retained), checks.state.value)
        assertEquals(checks.state.value, reopened.state.value)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(expected, requests.groupingBy { it }.eachCount())
        checks.start(this, NetworkRequest.Lookup)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(2, requests.count { it == ExitApi.IPIP.host })
    }

    @Test fun partialTimingsSurviveLeavingAndCanBeReplacedByAManualRun() = synthetic {
        val session = NetworkSession()
        val first = AtomicBoolean(true)
        val retry = AtomicBoolean(false)
        val checks = NetworkChecks(session) { request, _ ->
            when {
                retry.get() -> null
                request.url.host == LatencyTarget.BAIDU.host && first.compareAndSet(true, false) ->
                    "000001000100".decodeHex()
                else -> awaitCancellation()
            }
        }
        checks.start(this, NetworkRequest.Measure)
        val partial = checks.state.first { it.samples.isNotEmpty() }
        assertTrue(partial.measuring)
        assertTrue(partial.samples.getValue(LatencyTarget.BAIDU).single() > 0)
        checks.leaveOverview()
        coroutineContext.job.children.toList().joinAll()
        val retained = NetworkState(samples = partial.samples)
        assertEquals(retained, checks.state.value)
        assertEquals(retained, NetworkChecks(session).state.value)
        assertFalse(checks.state.value.measuring)
        retry.set(true)
        checks.start(this, NetworkRequest.Measure)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(LatencyTarget.entries.associateWith { List(NETWORK_ROUNDS) { 0 } }, checks.state.value.samples)
        assertFalse(checks.state.value.measuring)
    }

    @Test fun cancelledRefreshRestoresOnlySameSourceResultsAndRejectsLateResponses() = synthetic {
        val session = NetworkSession()
        val refreshing = AtomicBoolean(false)
        val started = Channel<Unit>(3)
        val finish = CompletableDeferred<Unit>()
        val checks = NetworkChecks(session) { request, _ ->
            if (refreshing.get()) {
                started.send(Unit)
                withContext(NonCancellable) { finish.await() }
                null
            } else if (request.url.host == ExitApi.IPIP.host) {
                """{"ret":"ok","data":{"ip":"192.0.2.1"}}""".encodeUtf8()
            } else """{"ip":"192.0.2.2"}""".encodeUtf8()
        }
        checks.start(this, NetworkRequest.Lookup)
        val done = checks.state.first { !it.checking }
        assertTrue(done.exits.all { it.result is ExitResult.Success })
        refreshing.set(true)
        try {
            checks.start(this, NetworkRequest.Lookup)
            repeat(2) { started.receive() }
            checks.start(this, NetworkRequest.Select(1, ExitApi.IPAPI))
            started.receive()
            checks.stop()
        } finally {
            finish.complete(Unit)
        }
        coroutineContext.job.children.toList().joinAll()
        val stopped = checks.state.value
        assertFalse(stopped.checking)
        assertSame(done.exits[0], stopped.exits[0])
        assertEquals(ExitSlot(ExitApi.IPAPI), stopped.exits[1])
        assertEquals(stopped, NetworkChecks(session).state.value)
    }

    @Test fun stopCancelsAllSixInFlightRequestsBeforeAnySampleArrives() = synthetic {
        val started = Channel<Unit>(6)
        val cancelled = AtomicInteger()
        val checks = NetworkChecks { _, _ ->
            try {
                started.send(Unit)
                awaitCancellation()
            } finally {
                cancelled.incrementAndGet()
            }
        }
        checks.startOnce(this)
        checks.startOnce(this)
        repeat(6) { started.receive() }
        checks.stop()
        coroutineContext.job.children.toList().joinAll()
        assertEquals(6, cancelled.get())
        assertEquals(NetworkState(), checks.state.value)
    }
}
