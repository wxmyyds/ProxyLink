package io.github.wxmyyds.proxylink

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.junit.Assert.*
import org.junit.Test

class ProxyTestsTest {
    private val manual = Group("manual", "A", listOf("A", "auto", "B"))
    private val auto = Group("auto", "B", listOf("B", "C", "unknown"), "URLTest")
    private val initial = Dashboard(
        version = "test", groups = listOf(manual, auto),
        nodes = listOf("manual", "A", "auto", "C").associateWith { Node("Example", 20, false, "") },
    )
    private val state = MutableStateFlow(initial)
    private val tests = ProxyTests(state)

    private fun synthetic(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(5000L, block) }

    @Test fun allWaitsForMetadataDeduplicatesAndPublishesEachResultWithoutReselecting() = synthetic {
        val ready = CompletableDeferred<Unit>()
        val metadata = launch {
            ready.await()
            state.update { it.copy(nodes = it.nodes + ("B" to Node("Example", 22, false, "", provider = "src"))) }
        }
        val requests = mutableListOf<Pair<String, String?>>()
        val release = CompletableDeferred<Unit>()
        tests.start(this, ProxyTarget.All, metadata) { name, source ->
            requests += name to source
            when (name) {
                "C" -> throw ApiError(504)
                "A" -> { release.await(); 60 }
                else -> 42
            }
        }
        tests.start(this, ProxyTarget.Single("C"), null) { _, _ -> error("overlapping batch") }
        yield()
        assertTrue(requests.isEmpty())
        ready.complete(Unit)
        val partial = state.first { it.proxyTesting.completed == 4 }
        assertEquals(setOf("A"), partial.proxyTesting.pending)
        assertEquals(42, partial.nodes.getValue("B").delayMs)
        assertNull(partial.nodes.getValue("C").delayMs)
        assertTrue(partial.nodes.getValue("C").delayFailed)
        release.complete(Unit)
        val result = state.first { !it.proxyTesting.running }
        assertEquals(initial.groups, result.groups)
        assertEquals(60, result.nodes.getValue("A").delayMs)
        assertEquals(ProxyTestState(total = 5, failed = 1, skipped = 1), result.proxyTesting)
        assertEquals(4, requests.size)
        assertEquals(setOf("A" to null, "auto" to null, "B" to "src", "C" to null), requests.toSet())
        tests.start(this, ProxyTarget.Single("C"), null) { name, _ -> assertEquals("C", name); 31 }
        val retried = state.first { !it.proxyTesting.running }
        assertFalse(retried.nodes.getValue("C").delayFailed)
        assertEquals(31, retried.nodes.getValue("C").delayMs)
        assertEquals(60, retried.nodes.getValue("A").delayMs)
        tests.stop()
        assertEquals(retried.proxyTesting, state.value.proxyTesting)
        tests.stop(clearReport = true)
        assertEquals(ProxyTestState(), state.value.proxyTesting)
    }

    @Test fun groupTestsDirectMembersOnlyAndRejectsStaleRequests() = synthetic {
        tests.start(this, ProxyTarget.Members(manual.copy(current = "B")), null) { _, _ -> error("stale group") }
        tests.start(this, ProxyTarget.Single("manual"), null) { _, _ -> error("not a member") }
        assertEquals(initial, state.value)
        val names = mutableListOf<String>()
        tests.start(this, ProxyTarget.Members(manual), null) { name, _ -> names += name; 10 }
        val result = state.first { !it.proxyTesting.running }
        assertEquals(setOf("A", "auto"), names.toSet())
        assertEquals(ProxyTestState(total = 3, groupName = "manual", skipped = 1), result.proxyTesting)
        assertEquals(20, result.nodes.getValue("C").delayMs)
    }

    @Test fun aBurstOfResultsIsPublishedTogetherWithoutMutatingThePreviousSnapshot() = synthetic {
        val names = List(100) { "node-$it" }
        val before = initial.copy(groups = listOf(Group("all", names.first(), names)),
            nodes = names.associateWith { Node("Example", null, false, "") })
        state.value = before
        tests.start(this, ProxyTarget.All, null) { _, _ -> 18 }
        val result = state.first { !it.proxyTesting.running }
        assertEquals(100, result.proxyTesting.completed)
        assertTrue(result.nodes.values.all { it.delayMs == 18 })
        assertTrue(before.nodes.values.all { it.delayMs == null })
    }

    @Test fun stoppingBoundsConcurrencyAndDiscardsLateResultsAfterRestart() = synthetic {
        val names = List(9) { "test-$it" }
        state.value = initial.copy(groups = listOf(Group("batch", names.first(), names)),
            nodes = names.associateWith { Node("Example", null, false, "") })
        val workers = mutableListOf<Job>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        try {
            tests.start(this, ProxyTarget.All, null) { _, _ ->
                workers += currentCoroutineContext().job
                if (workers.size == 3) started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                999
            }
            started.await()
            yield()
            assertEquals(3, workers.size)
            tests.stop()
            assertTrue(workers.all { it.isCancelled })
            assertFalse(state.value.proxyTesting.running)
            tests.start(this, ProxyTarget.Single(names.first()), null) { _, _ -> 12 }
            val updated = state.first { !it.proxyTesting.running }
            assertEquals(12, updated.nodes.getValue(names.first()).delayMs)
            release.complete(Unit)
            workers.forEach { it.join() }
            assertEquals(updated, state.value)
            assertEquals(3, workers.size)
        } finally {
            release.complete(Unit)
        }
    }
}
