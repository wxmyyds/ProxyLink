package io.github.wxmyyds.proxylink

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConnectionHistoryTest {
    private fun frame(up: Int, down: Int) = connectionFrame(JSONObject("""{"connections":[
        {"id":"one-id","metadata":{"sourceIP":"192.0.2.7","host":"img.foo.github.io","processPath":"/bin/demo"},
         "chains":["node","middle","group"],"rule":"RuleSet","rulePayload":"sample-rule","upload":$up,"download":$down},
        {"id":"two-id","metadata":{"sourceIP":"192.0.2.7","sniffHost":"api.example.co.uk","process":"demo"},
         "chains":["DIRECT"],"rule":"Match","upload":0,"download":2}] }"""))
    private val idle = connectionFrame(JSONObject("""{"connections":null}"""))

    @Test fun missingChainsDoNotDropConnectionCounters() {
        val book = ConnectionHistory()
        book.update(connectionFrame(JSONObject("""{"connections":[
            {"id":"a","chains":[],"upload":2,"download":3},
            {"id":"b","upload":1,"download":5}] }""")))
        for (dimension in listOf(Dimension.OUTBOUND, Dimension.GROUP)) {
            book.configure(dimension, Cleanup.NEVER)
            assertEquals(mapOf("-" to Totals(2, 3, 8)), book.view().rows)
        }
    }

    @Test fun liveCountersReplacePreviousSampleAndClosedTotalsArePersistedOnce() {
        val book = ConnectionHistory()
        book.update(frame(10, 20))
        book.update(frame(15, 25))
        assertEquals(Totals(2, 15, 27), book.view().rows["192.0.2.7"])
        assertTrue(book.archive().closed.values.all { it.isEmpty() })
        book.update(idle)
        book.update(idle)
        val saved = encodeHistory(book.archive())
        assertFalse(saved.contains("one-id"))
        assertFalse(saved.contains("sample-rule"))
        assertFalse(saved.contains("middle"))
        assertFalse(saved.contains("img.foo"))
        val next = ConnectionHistory(decodeHistory(saved))
        assertEquals(book.view(), next.view())
        next.update(frame(2, 3))
        assertEquals(Totals(4, 17, 32), next.view().rows["192.0.2.7"])
        next.configure(Dimension.DESTINATION, Cleanup.MONTH)
        assertEquals(setOf("foo.github.io", "example.co.uk"), next.view().rows.keys)
        next.configure(Dimension.PROCESS, Cleanup.MONTH)
        assertEquals(Totals(4, 17, 32), next.view().rows["demo"])
        next.configure(Dimension.OUTBOUND, Cleanup.MONTH)
        assertEquals(setOf("node", "DIRECT"), next.view().rows.keys)
        next.configure(Dimension.GROUP, Cleanup.MONTH)
        assertEquals(setOf("group", "DIRECT"), next.view().rows.keys)
        next.clear()
        assertEquals(Totals(1, 2, 3), next.view().rows["group"])
    }

    @Test fun automaticCleanupAndTrimmingApplyOnlyToClosedHistory() {
        val book = ConnectionHistory(HistoryArchive(since = 1, cleanup = Cleanup.WEEK))
        val item = frame(1, 2).active.values.first()
        val many = (0..2000).associate { i -> i.toString() to item.copy(destination = "sample-$i",
            bytes = Totals(1, 0, i.toLong())) }
        book.update(ConnectionFrame(many, null, null), 1)
        book.update(idle, 2)
        book.configure(Dimension.DESTINATION, Cleanup.WEEK, 2)
        assertEquals(1500, book.view().rows.size)
        assertTrue("sample-2000" in book.view().rows)
        assertFalse("sample-0" in book.view().rows)
        book.update(idle, 1 + 7 * 86_400_000L)
        assertTrue(book.view().rows.isEmpty())
        assertEquals(Cleanup.WEEK, decodeHistory(encodeHistory(book.archive())).cleanup)
    }
}
