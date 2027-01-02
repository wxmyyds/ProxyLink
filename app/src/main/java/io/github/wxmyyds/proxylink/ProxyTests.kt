package io.github.wxmyyds.proxylink

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
            repeat(minOf(3, names.size)) {
                launch {
                    while (queue.hasNext()) {
                        ensureActive()
                        val name = queue.next()
                        val node = state.value.nodes[name]
                        val delay = if (node == null) null else try {
                            measure(name, node.provider)
                        } catch (_: IOException) {
                            null
                        } catch (_: JSONException) {
                            null
                        }
                        // A stale transport may still return a result after cancellation.
                        ensureActive()
                        state.update { dashboard -> dashboard.recordProbe(name, node, delay) }
                    }
                }
            }
        }
    }

    private fun Dashboard.recordProbe(name: String, node: Node?, delay: Int?): Dashboard {
        val progress = proxyTesting.copy(
            pending = proxyTesting.pending - name,
            failed = proxyTesting.failed + if (node != null && delay == null) 1 else 0,
            skipped = proxyTesting.skipped + if (node == null) 1 else 0,
        )
        if (node == null) return copy(proxyTesting = progress)
        val result = node.copy(delayMs = delay, unavailable = false, delayFailed = delay == null)
        return copy(nodes = nodes + (name to result), proxyTesting = progress)
    }
}
