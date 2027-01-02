package io.github.wxmyyds.proxylink

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONException

internal sealed interface ProxyTarget {
    data object All : ProxyTarget
    data class Members(val group: Group) : ProxyTarget
    data class Single(val name: String) : ProxyTarget
}

internal data class ProxyTestState(
    val pending: Set<String> = emptySet(),
    val total: Int = 0,
    val groupName: String? = null,
    val failed: Int = 0,
    val skipped: Int = 0,
) {
    val running get() = pending.isNotEmpty()
    val completed get() = total - pending.size
}

// The dashboard owns one foreground batch. All workers resume on the same main dispatcher.
internal class ProxyTests(private val state: MutableStateFlow<Dashboard>) {
    private var job: Job? = null

    fun stop(clearReport: Boolean = false) {
        job?.cancel()
        job = null
        state.update { if (it.proxyTesting.running || clearReport) it.copy(proxyTesting = ProxyTestState()) else it }
    }

    fun start(
        scope: CoroutineScope, target: ProxyTarget, metadata: Job?,
        measure: suspend (String, String?) -> Int,
    ) {
        val snapshot = state.value
        if (!scope.isActive || snapshot.busy || snapshot.version == null || snapshot.proxyTesting.running) return
        val groups = snapshot.groups
        val names = when (target) {
            ProxyTarget.All -> groups.flatMapTo(linkedSetOf()) { it.choices }
            is ProxyTarget.Members -> target.group.takeIf { it in groups }?.choices?.toSet() ?: return
            is ProxyTarget.Single -> setOf(target.name).takeIf { groups.any { target.name in it.choices } } ?: return
        }
        if (names.isEmpty()) return
        val batch = ProxyTestState(names, names.size, (target as? ProxyTarget.Members)?.group?.name)
        state.update { it.copy(proxyTesting = batch) }
        job = scope.launch {
            // Some members exist only in the provider snapshot, which can still be loading.
            if (names.any { it !in snapshot.nodes }) metadata?.join()
            val queue = names.iterator()
            // The batch and its three workers share the main dispatcher. Publish bursts once
            // per frame rather than copying both complete collections for every response.
            val finished = mutableSetOf<String>()
            val results = mutableMapOf<String, Node>()
            var failed = 0
            var skipped = 0
            var publication: Job? = null
            val batchScope = this
            fun publish() {
                state.update { current ->
                    val progress = current.proxyTesting.copy(pending = current.proxyTesting.pending - finished,
                        failed = failed, skipped = skipped)
                    current.copy(nodes = if (results.isEmpty()) current.nodes else current.nodes + results,
                        proxyTesting = progress)
                }
                finished.clear()
                results.clear()
                publication = null
            }
            repeat(minOf(3, names.size)) {
                launch {
                    while (queue.hasNext()) {
                        ensureActive()
                        val name = queue.next()
                        val node = state.value.nodes[name]
                        val latency = if (node == null) null else try {
                            measure(name, node.provider)
                        } catch (_: IOException) {
                            null
                        } catch (_: JSONException) {
                            null
                        }
                        // A stale transport may still return a result after cancellation.
                        ensureActive()
                        finished += name
                        if (node == null) skipped++ else {
                            if (latency == null) failed++
                            results[name] = node.copy(delayMs = latency, unavailable = false, delayFailed = latency == null)
                        }
                        if (finished.size == state.value.proxyTesting.pending.size) {
                            publication?.cancel()
                            publish()
                        } else if (publication == null) {
                            publication = batchScope.launch { delay(16); publish() }
                        }
                    }
                }
            }
        }
    }
}
