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

    @Test fun realChainsAndRulePayloadDriveLayeredLogWeightedLinks() {
        val records = frame(10, 20).active.values.toList()
        val proxy = Route("192.0.2.7", "RuleSet: sample-rule", "group", "node")
        val direct = Route("192.0.2.7", "Match", "DIRECT", "DIRECT")
        assertEquals(listOf(proxy, direct), records.map { it.route })
        val edges = topology(mapOf(proxy to 9, direct to 1, proxy.copy(exit = "") to 50))
        assertEquals(5, edges.size)
        assertEquals(10f, edges.first().weight, 0.001f)
        assertTrue(edges.contains(Link(Vertex(2, "group"), Vertex(3, "node"), 9)))
        assertTrue(edges.contains(Link(Vertex(1, "Match"), Vertex(3, "DIRECT"), 1)))
        val combined = topology(mapOf(proxy to 3, proxy.copy(exit = "node2") to 4))
        assertEquals(7, combined.first().count)
        assertEquals(4, combined.size)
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
