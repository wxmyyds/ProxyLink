package io.github.wxmyyds.proxylink

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConnectionRowsTest {
    private fun frame(items: String = "") = connectionFrame(JSONObject("""{"connections":[$items]}"""))
    private fun row(metadata: String) = ConnectionTracker().update(frame("""{"id":"a","metadata":$metadata}"""))
        .active.single()

    @Test fun liveDetailsUseFullHostButOnlyAggregateKeysReachHistory() {
        val sample = frame("""{"id":"live-id","start":"1970-01-01T08:00:01.250123456+08:00",
            "metadata":{"sourceIP":"192.0.2.1","sourcePort":4567,"host":"api.demo.github.io",
            "sniffHost":"sniff.example.org","destinationIP":"192.0.2.2","destinationPort":"443",
            "remoteDestination":"2001:db8::1","destinationGeoIP":["US","CA"],"network":"tcp","type":"Tun",
            "inboundUser":"demo-user","inboundName":"local-in","inboundPort":7890,"processPath":"/private/bin/app"},
            "chains":["node","middle","group"],"rule":"RuleSet","rulePayload":"demo-rule",
            "download":1200,"upload":12}""")
        val row = ConnectionTracker().update(sample, 4250).active.single()
        fun text(field: ConnectionField) = row.value(field, 4250)
        assertEquals("demo.github.io", row.item.destination)
        assertEquals("api.demo.github.io:443", text(ConnectionField.HOST))
        assertEquals("Tun | TCP", text(ConnectionField.TYPE))
        assertEquals("app", text(ConnectionField.PROCESS))
        assertEquals("sniff.example.org", text(ConnectionField.SNIFF))
        assertEquals("RuleSet:demo-rule", text(ConnectionField.RULE))
        assertEquals(1250L, row.started)
        assertEquals("3 秒", text(ConnectionField.START))
        assertEquals("demo-user", text(ConnectionField.INBOUND))
        assertEquals("192.0.2.1", text(ConnectionField.SOURCE))
        assertEquals("4567", text(ConnectionField.SOURCE_PORT))
        assertEquals("192.0.2.2", text(ConnectionField.DESTINATION))
        assertEquals("IPv4", text(ConnectionField.ADDRESS_TYPE))
        assertEquals("2001:db8::1", text(ConnectionField.REMOTE))
        assertEquals("US, CA", text(ConnectionField.GEO))
        assertEquals(listOf("node", "middle", "group"), row.chains)
        assertEquals("node ← middle ← group", text(ConnectionField.CHAIN))
        val options = ConnectionOptions(searchAll = false)
        assertEquals("node ← middle ← group", options.cardValue(row, ConnectionField.CHAIN, 4250))
        assertEquals("group → middle → node", options.copy(reverse = true).cardValue(row, ConnectionField.CHAIN, 4250))
        val ends = options.copy(fullChain = false)
        assertEquals("node ← group", ends.cardValue(row, ConnectionField.CHAIN, 4250))
        assertEquals("group → node", ends.copy(reverse = true).cardValue(row, ConnectionField.CHAIN, 4250))
        assertEquals("group → middle → node", row.value(ConnectionField.CHAIN, 4250, reverse = true))
        assertEquals(listOf("group", "middle", "node"), row.orderedChain(reverse = true))
        fun matches(view: ConnectionOptions) = ConnectionFilter("middle", null, view).rows(listOf(row), 4250)
        assertTrue(matches(ends).isEmpty())
        assertEquals(listOf(row), matches(ends.copy(searchAll = true)))
        assertEquals("node", text(ConnectionField.OUTBOUND))
        assertEquals("1.2 kB", text(ConnectionField.DOWNLOAD))
        assertEquals("12 B", text(ConnectionField.UPLOAD))
        val detail = JSONObject(row.json())
        assertEquals("api.demo.github.io", detail.getJSONObject("metadata").getString("host"))
        assertEquals("node", detail.getJSONArray("chains").getString(0))
        assertEquals("middle", detail.getJSONArray("chains").getString(1))
        assertEquals("group", detail.getJSONArray("chains").getString(2))
        val book = ConnectionHistory(HistoryArchive(since = 1, cleanup = Cleanup.NEVER))
        book.update(sample)
        book.update(frame())
        val saved = encodeHistory(book.archive())
        assertTrue("demo.github.io" in saved)
        for (value in listOf("api.demo", "live-id", "middle", "demo-rule", "sniff.example", "demo-user",
            "local-in", "2001:db8", "192.0.2.2", "4567", "1970-01-01")) assertFalse(value in saved)
    }

    @Test fun hostProtocolInboundAndDirectDestinationFallbacks() {
        val sniff = row("""{"sniffHost":"app.example.org","network":"udp","destinationPort":8443,
            "inboundName":"listener","inboundPort":"7890"}""")
        assertEquals("app.example.org:8443", sniff.value(ConnectionField.HOST, 0))
        assertEquals("QUIC", sniff.value(ConnectionField.TYPE, 0))
        assertEquals("listener", sniff.value(ConnectionField.INBOUND, 0))
        val direct = ConnectionTracker().update(frame("""{"id":"a","chains":["DIRECT","group"],
            "metadata":{"destinationIP":"2001:db8::2","destinationPort":443,"remoteDestination":"2001:db8::3",
            "inboundPort":"7890","network":"UDP","type":"Mixed"}}""")).active.single()
        assertEquals("[2001:db8::2]:443", direct.value(ConnectionField.HOST, 0))
        assertEquals("2001:db8::3", direct.value(ConnectionField.DESTINATION, 0))
        assertEquals("IPv6", direct.value(ConnectionField.ADDRESS_TYPE, 0))
        assertEquals("Mixed | QUIC", direct.value(ConnectionField.TYPE, 0))
        assertEquals("7890", direct.value(ConnectionField.INBOUND, 0))
        val empty = ConnectionTracker().update(frame("""{"id":"a","start":"invalid"}""")).active.single()
        for (field in ConnectionField.entries) assertEquals(field.name, "—", empty.value(field, 0))
    }

    @Test fun unlistedFieldsPathsUrlsAndCredentialsDoNotReachRowsOrJson() {
        val sample = frame("""{"id":"demo","secret":"private","chains":["node","https://private.invalid/sub","group"],
            "metadata":{"host":"https://private.invalid","sniffHost":"example.org","processPath":"/private/app",
            "inboundUser":"Bearer private","password":"private","inboundName":{"x":"private"},
            "destinationGeoIP":["US","url?private"]},"rulePayload":"x?private","providerChains":["private"]}""")
        val row = ConnectionTracker().update(sample).active.single()
        assertFalse("private" in row.toString())
        assertFalse("private" in row.json())
        assertEquals("app", row.value(ConnectionField.PROCESS, 0))
        assertEquals("example.org", row.value(ConnectionField.HOST, 0))
        assertEquals("US", row.value(ConnectionField.GEO, 0))
        assertEquals(listOf("node", "group"), row.chains)
    }

    @Test fun ratesUseAdjacentCountersAndElapsedMillisThenCloseOnceAtLastTotals() {
        val tracker = ConnectionTracker()
        fun update(time: Long, down: Long, up: Long) = tracker.update(frame("""{"id":"a",
            "start":"1970-01-01T00:00:00Z","download":$down,"upload":$up}"""), now = time, elapsedMillis = time).active.single()
        val first = update(1000, 10, 10)
        assertNull(first.downRate)
        assertNull(first.upRate)
        val next = update(2500, 3010, 40)
        assertEquals(2000L, next.downRate)
        assertEquals(20L, next.upRate)
        assertEquals("2 kB/s", next.value(ConnectionField.DOWN_RATE, 2500))
        assertEquals("20 B/s", next.value(ConnectionField.UP_RATE, 2500))
        val reset = update(3000, 1, 40)
        assertNull(reset.downRate)
        assertEquals(0L, reset.upRate)
        assertNull(update(3000, 2, 41).upRate)
        val last = update(3500, 12, 42)
        assertEquals(20L, last.downRate)
        val closed = tracker.update(frame(), 4000)
        assertEquals(4000L, closed.time)
        assertEquals(last.copy(ended = 4000, downRate = null, upRate = null), closed.closed.single())
        assertEquals("4 秒", closed.closed.single().value(ConnectionField.START, 9000))
        assertEquals(closed.closed, tracker.update(frame(), 9000).closed)
    }

    @Test fun ratesUseMonotonicIntervalsButSnapshotAndEndTimesFollowWallClock() {
        val tracker = ConnectionTracker()
        fun sample(wall: Long, elapsed: Long, bytes: Int) = tracker.update(frame("""{"id":"a",
            "start":"1970-01-01T00:00:00Z","download":$bytes,"upload":$bytes}"""), wall, elapsed)
        val first = sample(1000, 10, 0)
        assertNull(first.active.single().downRate)
        val forward = sample(62000, 1010, 1000)
        assertEquals(62000L, forward.time)
        assertEquals(1000L, forward.active.single().downRate)
        val backward = sample(3000, 2010, 2000)
        assertEquals(3000L, backward.time)
        assertEquals(1000L, backward.active.single().upRate)
        assertEquals("3 秒", backward.active.single().value(ConnectionField.START, backward.time))
        val ended = tracker.update(frame(), now = 4000, elapsedMillis = 3010).closed.single()
        assertEquals(4000L, ended.ended)
        assertEquals("4 秒", ended.value(ConnectionField.START, 9000))
    }

    @Test fun interruptionPreservesClosedRowsWithoutInventingClosuresOrRates() {
        val tracker = ConnectionTracker()
        val live = frame("""{"id":"a","download":1},{"id":"b"}""")
        tracker.update(frame("""{"id":"done"}"""), 1000)
        val before = tracker.update(live, now = 2000, elapsedMillis = 1000)
        tracker.interrupt()
        val resumed = tracker.update(frame("""{"id":"a","download":5000}"""), now = 9000, elapsedMillis = 8000)
        assertNull(resumed.active.single().downRate)
        assertEquals(before.closed, resumed.closed)
        assertEquals(listOf("a", "done"), tracker.update(frame(), 10000).closed.map { it.id })
        assertEquals(listOf("done"), before.closed.map { it.id })
    }

    @Test fun unverifiedStartCannotAuthorizeDisconnectOrCreateRepeatedClosedRows() {
        for (start in listOf("", "invalid")) {
            val tracker = ConnectionTracker()
            val sample = frame("""{"id":"a","start":"$start"}""")
            repeat(3) {
                val snapshot = tracker.update(sample)
                assertTrue(snapshot.liveTargets.isEmpty())
                assertTrue(snapshot.closed.isEmpty())
            }
        }
        assertThrows(org.json.JSONException::class.java) { frame("""{"id":"a"},{"id":"a"}""") }
    }

    @Test fun chainLabelsAreNotGroupIdentities() {
        val rows = ConnectionTracker().update(frame("""{"id":"a","chains":["A ← B","C"]},
            {"id":"b","chains":["A","B ← C"]}""")).active
        assertEquals(1, rows.map { it.value(ConnectionField.CHAIN, 0) }.distinct().size)
        assertEquals(2, rows.groupBy { it.groupKey(ConnectionField.CHAIN, 0) }.size)
    }

    @Test fun onlyContinuousObservationsShareTheSameCloseTarget() {
        val tracker = ConnectionTracker()
        fun step(start: Int) = tracker.update(frame("""{"id":"a","start":"1970-01-01T00:00:0${start}Z"}"""))
        val original = step(1).active.single().target
        assertTrue(original in step(1).liveTargets)
        val reused = step(2)
        assertFalse(original in reused.liveTargets)
        assertSame(original, reused.closed.single().target)
        val second = reused.active.single().target
        tracker.interrupt()
        assertFalse(second in step(2).liveTargets)
        tracker.update(frame())
        assertFalse(second in step(2).liveTargets)
    }

    @Test fun filtersRespectSourceVisibleFieldsRegexAndNumericOrdering() {
        val active = ConnectionTracker().update(frame("""{"id":"a","download":99,"chains":["DIRECT"],
            "metadata":{"host":"api.example.org","sourceIP":"192.0.2.1","process":"reader"}},
            {"id":"b","download":1000,"metadata":{"host":"cdn.example.org","sourceIP":"192.0.2.2"}},
            {"id":"c","metadata":{"host":"empty.example.org"}}""")).active
        val defaults = ConnectionOptions()
        fun filter(query: String, options: ConnectionOptions = defaults, source: String? = null) =
            ConnectionFilter(query, source, options)
        fun ConnectionFilter.ids() = rows(active, 1).map { it.id }
        assertEquals(listOf("a"), filter("API reader").ids())
        assertTrue(filter("reader", defaults.copy(searchAll = false)).ids().isEmpty())
        assertEquals(listOf("b"), filter(".org", source = "192.0.2.2").ids())
        assertTrue(filter("^cdn").ids().isEmpty())
        assertEquals(listOf("b"), filter("^(cdn|api)", defaults.copy(regex = true, hide = true,
            searchAll = false, cards = listOf(ConnectionField.HOST))).ids())
        assertTrue(filter("[", defaults.copy(regex = true)).invalid)
        assertTrue(filter("", defaults.copy(hide = true, exclude = "[")).invalid)
        val order = defaults.sortBy(ConnectionField.DOWNLOAD)
        assertEquals(listOf("b", "a", "c"), filter("", order).ids())
        assertEquals(listOf("a", "b", "c"), filter("", order.sortBy(ConnectionField.DOWNLOAD)).ids())
    }

    @Test fun onlyLatestFiveHundredClosuresSurvive() {
        val tracker = ConnectionTracker()
        val item = Connection("", "", "", "", "", Totals(1, 1, 1))
        tracker.update(ConnectionFrame((0..500).associate { "$it" to item }, null, null), 1)
        val first = tracker.update(frame("""{"id":"latest"}"""), 2)
        assertEquals(500, first.closed.size)
        val closed = tracker.update(frame(), 3).closed
        assertEquals(500, closed.size)
        assertEquals("latest", closed.first().id)
        assertEquals(499, closed.count { it.ended == 2L })
    }
}
