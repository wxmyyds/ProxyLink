package io.github.wxmyyds.proxylink

import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RulesTest {
    private val server = MockWebServer()
    private lateinit var api: Controller
    private val live = listOf(RunningRule("IPCIDR", "10.0.0.0/8", "DIRECT", true),
        RunningRule("DomainSuffix", "example.org", "REJECT", false), RunningRule("Match", "", "线路", false))
    private val file = RuleFile("old", listOf("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve", "DOMAIN-SUFFIX,example.org,REJECT", "MATCH,线路"))
    private val base = RuleDraft(file, file.lines.mapIndexed { i, line -> DraftRule(i, line, live[i].disabled == true) })

    @Before fun start() {
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        api = Controller(Backend(port = server.port), "test-only")
    }
    @After fun stop() = server.shutdown()

    private fun queue(rows: List<RunningRule>) {
        val array = JSONArray()
        rows.forEachIndexed { i, row ->
            array.put(JSONObject().put("index", i).put("type", row.type).put("payload", row.payload)
                .put("proxy", row.target).put("extra", JSONObject().put("disabled", row.disabled).put("hitCount", 12)))
        }
        server.enqueue(MockResponse().setBody(JSONObject().put("rules", array).toString()))
    }

    private fun status(code: Int) = server.enqueue(MockResponse().setResponseCode(code).setHeader("Retry-After", "0"))
    private fun requests(vararg expected: String) {
        assertEquals(expected.size, server.requestCount)
        expected.forEach { value ->
            val request = server.takeRequest()
            assertEquals("Bearer test-only", request.getHeader("Authorization"))
            assertEquals(value, "${request.method} ${request.path}" + request.body.readUtf8())
        }
    }

    @Test fun ruleLinesMustMatchRuntimeOrderWithoutLosingExtraParameters() {
        assertTrue(live.matchesLines(file.lines))
        assertFalse(live.reversed().matchesLines(file.lines))
        assertFalse(live.map { it.copy(disabled = null) }.matchesLines(file.lines))
        assertTrue(validRuleLine("DOMAIN-REGEX,a{2,3},DIRECT"))
        assertFalse(validRuleLine("DOMAIN,invalid"))
        assertFalse(validRuleLine("DOMAIN,a,DIRECT\nsecret: changed"))
        assertFalse(validRuleLine("MATCH,DIRECT,no-resolve"))
        assertFalse(validRuleLine("AND,((DOMAIN,a),(NETWORK,TCP)),DIRECT"))
        val added = base.update(RuleAction.Add("DST-PORT,853,REJECT"))
        assertEquals("MATCH,线路", added.rows.last().line)
        assertEquals(base.rows, added.update(RuleAction.Delete(added.rows[2].id)).rows)
        assertTrue(added.structural)
        assertFalse(base.update(RuleAction.Toggle(1)).structural)
    }

    @Test fun temporaryChangeNeverWritesYamlAndChecksTheResult() = runBlocking {
        queue(live)
        status(204)
        val final = live.map { it.copy(disabled = false) }
        queue(final)
        val result = applyRules(RulePageState(live, base.update(RuleAction.Toggle(0))), api) { _, _ -> error("unexpected write") }
        assertEquals(RulePageState(final), result)
        requests("GET /rules", "PATCH /rules/disable{\"0\":false}", "GET /rules")
    }

    @Test fun structuralSaveReappliesDisabledRowsAtTheirNewIndicesOnlyAfterReload() = runBlocking {
        val draft = base.update(RuleAction.Move(0, 1))
        val final = listOf(live[1], live[0], live[2])
        queue(live)
        status(204)
        queue(final.map { it.copy(disabled = false) })
        status(204)
        queue(final)
        var writes = 0
        val result = applyRules(RulePageState(live, draft), api) { revision, lines ->
            assertEquals("old", revision)
            assertEquals(listOf(file.lines[1], file.lines[0], file.lines[2]), lines)
            writes++
            RuleFile("new", lines)
        }
        assertEquals(1, writes)
        assertEquals(RulePageState(final), result)
        requests("GET /rules", "PUT /configs{}", "GET /rules", "PATCH /rules/disable{\"1\":true}", "GET /rules")
    }

    @Test fun preflightFailurePreservesTheDraftAndAnUnconfirmedPatchIsNotReplayed() = runBlocking {
        val page = RulePageState(live, base.update(RuleAction.Toggle(1)))
        status(503)
        val failed = applyRules(page, api) { _, _ -> error("unexpected write") }
        assertEquals(page.draft, failed.draft)
        assertNotNull(failed.error)
        queue(live)
        status(204)
        queue(live) // controller silently ignored the index
        val unconfirmed = applyRules(page, api) { _, _ -> error("unexpected write") }
        assertNull(unconfirmed.draft)
        assertNotNull(unconfirmed.error)
        requests("GET /rules", "GET /rules", "PATCH /rules/disable{\"1\":true}", "GET /rules")
    }

    @Test fun staleOrderAndExternalFileChangeStopBeforeSubmitting() = runBlocking {
        val page = RulePageState(live, base.update(RuleAction.Delete(1)))
        queue(live.reversed())
        var writes = 0
        val stale = applyRules(page, api) { _, _ -> writes++; file }
        assertNotNull(stale.error)
        assertEquals(0, writes)
        queue(live)
        val conflict = applyRules(page, api) { _, _ -> throw WriteRejected(22) }
        assertNotNull(conflict.error)
        assertEquals(page.draft, conflict.draft)
        requests("GET /rules", "GET /rules")
    }

    @Test fun explicitRejectionUsesRevisionGuardedRollbackAndKeepsDraft() = runBlocking {
        val page = RulePageState(live, base.update(RuleAction.Delete(1)))
        queue(live)
        status(400)
        val saved = mutableListOf<Pair<String, List<String>>>()
        val result = applyRules(page, api) { rev, lines ->
            saved.add(rev to lines)
            RuleFile(if (saved.size == 1) "new" else "restored", lines)
        }
        assertEquals(2, saved.size)
        assertEquals("new" to file.lines, saved.last())
        assertEquals("restored", result.draft!!.file.revision)
        assertTrue(result.dirty)
        assertNotNull(result.error)
        requests("GET /rules", "PUT /configs{}")
    }

    @Test fun ambiguousReloadIsNotRepeatedOrRolledBackAndWrongOrderNeverReceivesPatch() = runBlocking {
        val page = RulePageState(live, base.update(RuleAction.Move(0, 1)))
        var writes = 0
        for (code in listOf(503, 204)) {
            queue(live)
            status(code)
            if (code == 204) queue(live)
            val result = applyRules(page, api) { _, lines -> writes++; RuleFile("new", lines) }
            assertNotNull(result.error)
            assertNull(result.draft)
        }
        assertEquals(2, writes)
        requests("GET /rules", "PUT /configs{}", "GET /rules", "PUT /configs{}", "GET /rules")
    }
}
