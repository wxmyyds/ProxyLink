package io.github.wxmyyds.proxylink

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuleStorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private val prefix = "external-controller: 127.0.0.1:9090\nsecret: synthetic\n"
    private val initial = prefix + "rules:\n  - MATCH,DIRECT\n"
    private val port = 9090

    private fun rejected(status: Int, block: () -> Unit) {
        assertEquals(status, assertThrows(WriteRejected::class.java) { block() }.status)
    }

    private inner class Fixture(source: String = initial) {
        val adb = tmp.newFolder().toPath()
        val module = Files.createDirectories(adb.resolve("modules/proxylink"))
        val data = Files.createDirectory(adb.resolve("proxylink"))
        val config = data.resolve("config.yaml")
        val store = SubscriptionStore(adb, Files.getAttribute(adb, "unix:uid") as Int)
        init {
            Files.setPosixFilePermissions(data, PosixFilePermissions.fromString("rwx------"))
            Files.write(module.resolve("module.prop"), "id=proxylink\n".encodeToByteArray())
            Files.write(config, source.encodeToByteArray())
        }
        fun read(): String {
            assertEquals(listOf("config.yaml"), data.toFile().list()!!.toList())
            return Files.readAllBytes(config).decodeToString()
        }
        fun execute(bytes: ByteArray) = RuleProtocol.execute(bytes.inputStream(), store)
    }

    @Test fun templateReadIsPrivateAndReadOnlyAndWritesUseWholeFileRevision() {
        val original = "secret: synthetic\n" + Files.readAllBytes(Paths.get("../module/config.yaml")).decodeToString()
        val s = Fixture(original)
        val key = Files.getAttribute(s.config, "basic:fileKey")
        val body = s.execute(RuleProtocol.request(port, null))
        assertFalse("synthetic" in body || "proxy-groups" in body || "external-controller" in body)
        val before = RuleProtocol.decode(body, 26)
        assertEquals("MATCH,代理设置", before.lines.last())
        assertEquals(ruleRevision(original), before.revision)
        assertEquals(key, Files.getAttribute(s.config, "basic:fileKey"))
        assertEquals(original, s.read())
        val draft = before.copy(lines = listOf("DOMAIN,example.invalid,REJECT") + before.lines)
        val request = RuleProtocol.request(port, draft)
        val after = RuleProtocol.decode(s.execute(request), 26)
        assertEquals(draft.lines, after.lines)
        assertEquals(ruleRevision(s.read()), after.revision)
        assertNotEquals(key, Files.getAttribute(s.config, "basic:fileKey"))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(s.config)))
        rejected(22) { s.execute(request) }
        val restored = s.store.writeRules(port, after.copy(lines = before.lines))
        assertEquals(before, restored)
        assertEquals(original, s.read())
        val edited = original.replace("synthetic", "different")
        Files.write(s.config, edited.encodeToByteArray())
        rejected(22) { s.execute(request) }
        assertEquals(edited, s.read())
    }

    @Test fun preservesCommentsDuplicatesAndUnicodeAndQuotesNewScalars() {
        val first = "    - 'MATCH,🌐'  # first"
        val second = "    - MATCH,🌐 # second"
        val other = "    - DOMAIN,old,DIRECT # removed"
        val new = "DOMAIN,\"x\\y\",# : [*alias]"
        for (nl in listOf("\n", "\r\n")) {
            val start = (prefix + "nested: {rules: [ignored]}\nrules: # header\n").replace("\n", nl)
            val tail = "${nl}# tail${nl}mode: rule"
            val text = start + "  # keep$nl$first$nl$other$nl$second" + tail
            val index = RuleStorage(text, port)
            assertEquals(text, index.replace(index.file.lines))
            val lines = listOf(new, "MATCH,🌐", "MATCH,🌐")
            val result = index.replace(lines)
            assertTrue(result.startsWith(start) && result.endsWith(tail))
            assertTrue("  # keep$nl$first$nl$second" in result && "# removed" in result)
            assertFalse("DOMAIN,old" in result)
            assertEquals(lines, RuleStorage(result, port).file.lines)
            assertTrue("    - \"DOMAIN,\\\"x\\\\y\\\",# : [*alias]\"" in result)
        }
    }

    @Test fun zeroRulesRoundTripAndReorderingKeepsOriginalSpelling() {
        val direct = "  - 'MATCH,DIRECT'  # A"
        val reject = "  - DOMAIN,a,REJECT # B"
        val index = RuleStorage(prefix + "rules: # top\n$direct\n$reject", port)
        val reversed = index.replace(index.file.lines.reversed())
        assertEquals(prefix + "rules: # top\n$reject\n$direct", reversed)
        val empty = index.replace(emptyList())
        assertTrue(empty.startsWith(prefix + "rules: [] # top") && "# A" in empty && "# B" in empty)
        assertTrue(RuleStorage(empty, port).file.lines.isEmpty())
        for (source in listOf(empty, prefix + "rules: []", prefix + "rules: [ ] # keep\nmode: rule\n")) {
            val added = RuleStorage(source, port).replace(listOf("MATCH,DIRECT"))
            assertEquals(listOf("MATCH,DIRECT"), RuleStorage(added, port).file.lines)
        }
        val s = Fixture()
        val request = RuleProtocol.request(port, s.store.readRules(port).copy(lines = emptyList()))
        assertTrue(RuleProtocol.decode(s.execute(request), 26).lines.isEmpty())
        assertEquals(prefix + "rules: []\n", s.read())
    }

    @Test fun rejectsAmbiguousYamlWrongPortUnsafePathsAndInvalidDrafts() {
        for (suffix in listOf("", "rules:", "rules: ['MATCH,DIRECT']", "rules: []\nrules: []",
            "<<: {rules: []}\nrules: []", "rules: &r []", "rules: &r\n  - MATCH,DIRECT", "rules:\n  - &a MATCH,DIRECT",
            "r: &a 'MATCH,DIRECT'\nrules:\n  - *a", "r: &a []\nrules: *a", "rules:\n  - key: value",
            "rules:\n  - DOMAIN,foo,\n    DIRECT", "rules:\n  - |-\n    MATCH,DIRECT",
            "rules:\n  - \"MATCH,\\nDIRECT\"", "rules:\n  - false", "rules: []\n---\nrules: []")) {
            rejected(21) { RuleStorage(prefix + suffix, port) }
        }
        val s = Fixture()
        val file = s.store.readRules(port)
        rejected(25) { s.store.readRules(9091) }
        rejected(25) { s.store.writeRules(9091, file) }
        for (bad in listOf("", " ", "a\nsecret: injected", "a\rb", "\u0000", "\u2028", "\uD800", "x".repeat(CONFIG_LIMIT))) {
            val draft = file.copy(lines = listOf(bad))
            rejected(24) { RuleProtocol.request(port, draft) }
            rejected(24) { s.store.writeRules(port, draft) }
        }
        Files.createFile(s.module.resolve("disable"))
        rejected(23) { s.store.readRules(port) }
        rejected(23) { s.store.writeRules(port, file) }
        assertEquals(initial, s.read())
        Files.delete(s.module.resolve("disable"))
        Files.createLink(s.adb.resolve("alias"), s.config)
        rejected(23) { s.store.readRules(port) }
        rejected(23) { s.store.writeRules(port, file) }
    }

    @Test fun rejectsTruncationExtraInputBadEncodingAndPreservesLegacySubscriptionProtocol() {
        val s = Fixture()
        val file = s.store.readRules(port)
        val request = RuleProtocol.request(port, file).decodeToString()
        for (bad in listOf("R\n0", "R\n09090", "R\n9090\npath", "W\n9090", "W\n9090\nx\n0\n",
            request.dropLast(1), request + "extra\n", request.replace("\n1\n", "\n0\n"),
            "W\n9090\n${file.revision}\n1\n\n", "R".repeat(RULE_WIRE_LIMIT + 1))) {
            rejected(24) { s.execute(bad.encodeToByteArray()) }
        }
        rejected(24) { s.execute(request.encodeToByteArray() + 0xff.toByte()) }
        rejected(26) { RuleProtocol.decode("${file.revision}\n1\n", 26) }
        assertEquals(initial, s.read())
        assertEquals("", s.execute("9090\nAlpha\nhttps://example.invalid/sub".encodeToByteArray()))
        assertTrue("proxy-providers:" in s.read())
        rejected(22) { s.execute(request.encodeToByteArray()) }
    }

    // Simulate a child that cannot exit until all three pipes are serviced. No executable or SU.
    private class Pipes(body: String, val code: Int = 0, val hang: Boolean = false) : Process() {
        val waiting = CompletableDeferred<Unit>()
        val input = ByteArrayOutputStream()
        private val drained = CountDownLatch(3)
        private val stdout = body.byteInputStream()
        @Volatile var destroyed = false
        override fun getInputStream(): InputStream = stdout.also { if (it.available() > 0) drained.countDown() }
        override fun getErrorStream(): InputStream = ByteArray(0).inputStream().also { drained.countDown() }
        override fun getOutputStream(): OutputStream = input.also { drained.countDown() }
        override fun waitFor(): Int {
            waiting.complete(Unit)
            if (hang) CountDownLatch(1).await() else drained.await()
            return code
        }
        override fun exitValue() = code
        override fun isAlive() = !destroyed && (hang || drained.count != 0L)
        override fun destroy() { destroyed = true }
    }

    @Test fun drainsLargeRepliesChecksStatusAndReleasesOnCancellation() {
        val lines = List(6000) { "DOMAIN,$it.invalid,DIRECT" }
        val file = RuleFile(ruleRevision(initial), lines)
        val bytes = RuleProtocol.request(port, file)
        val body = bytes.decodeToString().substringAfter("W\n9090\n")
        val pipes = Pipes("proxylink:0\n$body")
        val reply = runBlocking { moduleExchange(pipes, bytes, true) }
        assertEquals(file, RuleProtocol.decode(reply, 26))
        assertArrayEquals(bytes, pipes.input.toByteArray())
        rejected(26) { runBlocking { moduleExchange(Pipes("proxylink:0\n", 22), bytes, true) } }
        rejected(22) { runBlocking { moduleExchange(Pipes("proxylink:22\n", 22), bytes, true) } }
        rejected(26) { runBlocking { moduleExchange(Pipes("proxylink:0\nextra"), bytes, false) } }
        val stuck = Pipes("unused", hang = true)
        runBlocking {
            val job = launch { moduleExchange(stuck, bytes, true) }
            stuck.waiting.await()
            job.cancelAndJoin()
        }
        assertTrue(stuck.destroyed)
    }
}
