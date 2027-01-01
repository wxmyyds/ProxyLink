package io.github.wxmyyds.proxylink

import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Store closed aggregates only. Live IDs and controller credentials are never serialized.
internal class HistoryStore(directory: File, backend: Backend = Backend()) {
    // Preserve every legacy loopback Mihomo archive. Other endpoints never share a file.
    private val suffix = when {
        backend == Backend() -> ""
        backend == Backend(port = backend.port) -> "-${backend.port}"
        else -> "-" + java.util.UUID.nameUUIDFromBytes(backend.identity.encodeToByteArray())
    }
    private val file = AtomicFile(File(directory, "connection-history-v1$suffix.json"))

    suspend fun load(): HistoryArchive = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                decodeHistory(file.readFully().decodeToString())
            } catch (_: FileNotFoundException) {
                HistoryArchive()
            }
        }
    }

    suspend fun save(archive: HistoryArchive) = lock.withLock {
        withContext(Dispatchers.IO) {
            val content = encodeHistory(archive).encodeToByteArray()
            val output = file.startWrite()
            try {
                output.write(content)
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
        }
    }

    private companion object { val lock = Mutex() }
}

private fun JSONArray.putTotals(value: Totals): JSONArray =
    put(value.count).put(value.up ?: JSONObject.NULL).put(value.down ?: JSONObject.NULL)

private fun JSONArray.totals(offset: Int): Totals = Totals(getLong(offset),
    optLong(offset + 1, -1).takeIf { it >= 0 }, optLong(offset + 2, -1).takeIf { it >= 0 })

internal fun encodeHistory(archive: HistoryArchive): String {
    val root = JSONObject().put("since", archive.since).put("group", archive.dimension.name)
        .put("cleanup", archive.cleanup.name).put("sort", archive.sort.name).put("descending", archive.descending)
    archive.closedTotals?.let { root.put("closedTotals", JSONArray().putTotals(it)) }
    for ((group, rows) in archive.closed) {
        val array = JSONArray()
        for ((key, value) in rows) {
            array.put(JSONArray().put(key).putTotals(value))
        }
        root.put(group.name, array)
    }
    return root.toString()
}

internal fun decodeHistory(json: String): HistoryArchive {
    val root = JSONObject(json)
    val groups = Dimension.entries.associateWith { group ->
        val array = root.optJSONArray(group.name) ?: JSONArray()
        buildMap {
            for (i in 0 until array.length()) {
                val row = array.getJSONArray(i)
                put(row.getString(0), row.totals(1))
            }
        }
    }
    // Earlier v1 archives have no ranking preferences. Unknown preferences must not hide the counters.
    val sort = HistorySort.entries.firstOrNull { it.name == root.opt("sort") } ?: HistorySort.DOWNLOAD
    val descending = root.opt("descending") as? Boolean ?: true
    val closedTotals = if (root.has("closedTotals")) root.getJSONArray("closedTotals").totals(0) else null
    return HistoryArchive(root.getLong("since"), Dimension.valueOf(root.getString("group")),
        Cleanup.valueOf(root.getString("cleanup")), groups, sort, descending, closedTotals)
}
