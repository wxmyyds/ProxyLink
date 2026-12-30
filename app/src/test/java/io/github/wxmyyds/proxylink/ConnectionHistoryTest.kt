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

    @Test fun olderArchivesAndUnknownSortValuesKeepCountersAndUseDownloadDescending() {
        val legacy = JSONObject("""{"since":1,"group":"GROUP","cleanup":"WEEK","GROUP":[["demo",2,3,9]]}""")
        val expected = HistoryView(Dimension.GROUP, Cleanup.WEEK, 1, mapOf("demo" to Totals(2, 3, 9)))
        assertEquals(HistorySort.DOWNLOAD, expected.sort)
        assertTrue(expected.descending)
        assertEquals(expected, ConnectionHistory(decodeHistory(legacy.toString())).view())
        legacy.put("sort", "UNKNOWN").put("descending", 123)
        assertEquals(expected, ConnectionHistory(decodeHistory(legacy.toString())).view())
    }

    @Test fun sortingPersistsWithoutExpiringHistoryOrChangingActiveCounters() {
        val book = ConnectionHistory(HistoryArchive(since = 1, cleanup = Cleanup.WEEK))
        book.update(frame(10, 20), 1)
        book.update(idle, 2)
        book.update(frame(1, 2), 3)
        val before = book.view()
        val archive = book.archive()
        book.markSaved()
        book.sortBy(HistorySort.UPLOAD, false)
        assertTrue(book.dirty)
        assertEquals(before.copy(sort = HistorySort.UPLOAD, descending = false), book.view())
        val saved = decodeHistory(encodeHistory(book.archive()))
        assertEquals(archive.copy(sort = HistorySort.UPLOAD, descending = false), saved)
        val next = ConnectionHistory(saved)
        assertEquals(HistorySort.UPLOAD, next.view().sort)
        assertFalse(next.view().descending)
        next.sortBy(HistorySort.UPLOAD, false)
        assertFalse(next.dirty)
        next.sortBy(HistorySort.UPLOAD, true)
        assertTrue(next.dirty)
        next.configure(Dimension.GROUP, Cleanup.MONTH, 4)
        assertEquals(setOf("group", "DIRECT"), next.view().rows.keys)
        next.clear(5)
        val cleared = ConnectionHistory(decodeHistory(encodeHistory(next.archive()))).view()
        assertEquals(HistoryView(Dimension.GROUP, Cleanup.MONTH, 5, sort = HistorySort.UPLOAD), cleared)
    }

    @Test fun rankingUsesTheSelectedCounterWithStableNameTies() {
        val view = HistoryView(rows = mapOf("C" to Totals(2, 1, 9), "B" to Totals(3, 8, 5),
            "A" to Totals(1, 4, 9)))
        fun order(field: HistorySort, descending: Boolean = true) =
            view.copy(sort = field, descending = descending).rankedRows().map { it.key }
        assertEquals(listOf("A", "C", "B"), order(HistorySort.DOWNLOAD))
        assertEquals(listOf("B", "A", "C"), order(HistorySort.DOWNLOAD, false))
        assertEquals(listOf("C", "B", "A"), order(HistorySort.NAME))
        assertEquals(listOf("A", "B", "C"), order(HistorySort.NAME, false))
        assertEquals(listOf("B", "A", "C"), order(HistorySort.UPLOAD))
        assertEquals(listOf("A", "B", "C"), order(HistorySort.TOTAL))
        assertEquals(listOf("B", "C", "A"), order(HistorySort.COUNT))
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
