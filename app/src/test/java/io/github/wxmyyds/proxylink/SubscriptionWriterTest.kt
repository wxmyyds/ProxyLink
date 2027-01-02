package io.github.wxmyyds.proxylink

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SubscriptionWriterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val endpoint = "external-controller: 127.0.0.1:9090\n"
    private val cache = "./proxy_providers/test.yaml"
    private val url = "https://example.invalid/a?q=1&b=%2B+%23"
    private val template get() = Files.readAllBytes(Paths.get("../module/config.yaml")).decodeToString()
    private val legacyTemplate = endpoint + """
        proxy-providers:
          订阅:
            type: http
            url: "$PLACEHOLDER"
            interval: 3600
            health-check:
              enable: true
              url: https://www.gstatic.com/generate_204
              timeout: 1500
              interval: 600
              lazy: true
            path: ./proxy_providers/jichang.yaml
    """.trimIndent() + "\n"
    private fun request(name: String = "Alpha", address: String = url) =
        requireNotNull(SubscriptionRequest.from(SubscriptionDraft(name, address), 9090))

    private fun rejected(code: Int, block: () -> Unit) {
        assertEquals(code, assertThrows(WriteRejected::class.java) { block() }.status)
    }

    @Test fun protocolIsBoundedStrictAndPathFree() {
        val data = request("中文 # 1").encode()
        val req = SubscriptionRequest.read(data.inputStream())
        assertEquals("中文 # 1", req.name)
        assertEquals(url, req.url)
        assertEquals(9090, req.port)
        for (invalid in listOf("", "9090\nA", "9090\nA\n$url\npath", "0\nA\n$url", "65536\nA\n$url",
            "9090\ndefault\n$url", "9090\nA\nfile:///tmp/test", "9090\nA\nhttps://u@host/",
            "9090\nA\n$PLACEHOLDER", "x".repeat(8193))) {
            rejected(24) { SubscriptionRequest.read(invalid.byteInputStream()) }
        }
        rejected(24) { SubscriptionRequest.read((data + 0xff.toByte()).inputStream()) }
    }

    @Test fun preservesFormattingAnchorsAndEscapes() {
        val source = "# 🌐\n" + endpoint + "pr: &g {type: select}\nproxy-providers: # keep\n" +
            "    old: {type: file, path: ./old}\nproxy-groups:\n  - <<: *g\n    name: G\n...\n"
        val req = request("*key: \"name\" # /..\\x")
        for (nl in listOf("\n", "\r\n")) {
            val original = source.replace("\n", nl)
            val result = addProvider(original, req, cache)
            val pos = original.indexOf("    old:")
            assertEquals(original, result.removeRange(pos, result.indexOf("    old:")))
            assertTrue(result.contains("      url: \"$url\"$nl"))
            rejected(20) { addProvider(result, req, "./other") }
        }
        for (initial in listOf(endpoint, endpoint + "proxy-providers: {}\n", "---\n$endpoint...\n")) {
            assertTrue(addProvider(initial, req, cache).contains("proxy-providers:\n"))
        }
    }

    @Test fun supplementaryCharactersAtReaderBoundarySurviveInsertion() {
        // The first UTF-16 unit of the flag lands at the end of the default 1025-char window.
        val source = "#" + "x".repeat(1023) + "🇯🇵\n" + endpoint
        val result = addProvider(source, request(), cache)
        assertTrue(result.startsWith(source.substringBefore(endpoint)))
    }

    @Test fun rejectsAmbiguousOrUnsafeConfiguration() {
        for (bad in listOf("bad: [x", endpoint, "---\n$endpoint", "key: !custom x", "<<: {a: x}", "a: &a [*a]",
            "proxy-providers: []", "proxy-providers: {x: {type: file, path: f}}", "# $PLACEHOLDER",
            "proxy-providers:\n  a: {type: http}", "proxy-providers:\n  a: {type: file, path: f, path: x}",
            "proxy-providers:\n  a: {type: file, path: f}\n  a: {type: file, path: g}",
            "p: &a {type: file, path: f}\nproxy-providers:\n  a: *a", "proxy-providers:\n  a: {type: file, path: $cache}")) {
            rejected(21) { addProvider(endpoint + bad, request(), cache) }
        }
        for (bad in listOf("", "[]", " ".repeat(CONFIG_LIMIT + 1), legacyTemplate.replace("jichang.yaml", "custom.yaml"),
            legacyTemplate.replace("jichang.yaml", "jichang.yaml\n    proxy: DIRECT"),
            legacyTemplate.replace("jichang.yaml", "jichang.yaml\n    client-fingerprint: other"))) {
            rejected(21) { addProvider(bad, request(), cache) }
        }
        for (address in listOf("localhost:9091", "[::1]:9090", "0.0.0.0:9090", "host:9090", ":9090")) {
            rejected(25) { addProvider("external-controller: '$address'\n", request(), cache) }
        }
    }

    private inner class Fixture(source: String = endpoint) {
        val adb: Path = tmp.newFolder().toPath()
        val mod: Path = Files.createDirectories(adb.resolve("modules/proxylink"))
        val data: Path = Files.createDirectory(adb.resolve("proxylink"))
        val config: Path = data.resolve("config.yaml")
        val prop: Path = mod.resolve("module.prop")
        val store = SubscriptionStore(adb, Files.getAttribute(adb, "unix:uid") as Int)
        init {
            Files.setPosixFilePermissions(data, PosixFilePermissions.fromString("rwx------"))
            Files.write(prop, "id=proxylink\n".encodeToByteArray())
            Files.write(config, source.encodeToByteArray())
        }
        fun read(): String {
            assertEquals(listOf("config.yaml"), data.toFile().list()!!.toList())
            return Files.readAllBytes(config).decodeToString()
        }
    }

    @Test fun templateAndSubsequentAddsNeedNoLockOrHelper() {
        val original = "secret: synthetic\n" + template
        val s = Fixture(original)
        val key = Files.getAttribute(s.config, "basic:fileKey")
        s.store.add(request())
        val first = s.read()
        assertNotEquals(key, Files.getAttribute(s.config, "basic:fileKey"))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(s.config)))
        assertFalse(PLACEHOLDER in first)
        assertFalse("proxy-providers:" in original)
        assertFalse(PLACEHOLDER in original)
        val start = first.indexOf("proxy-providers:\n")
        assertEquals(original, first.removeRange(start, first.indexOf("external-controller:")))
        assertTrue("      timeout: 3000\n" in first)
        assertFalse("client-fingerprint:" in first)
        rejected(20) { s.store.add(request(address = "https://example.invalid/b")) }
        rejected(20) { s.store.add(request("Beta")) }
        assertEquals(first, s.read())
        s.store.add(request("Beta", "https://example.invalid/b"))
        val lines = s.read().lines()
        assertEquals(1, lines.count { it == "proxy-providers:" })
        assertEquals(2, lines.count { it == "      timeout: 3000" })
        assertEquals(2, lines.filter { "path: ./proxy_providers/proxylink-" in it }.distinct().size)
    }

    @Test fun exactLegacyPlaceholderStillWorksWithoutCopyingIgnoredFields() {
        val legacy = legacyTemplate.replace("jichang.yaml", "jichang.yaml\n    client-fingerprint: chrome")
        for (source in listOf(legacyTemplate, legacy)) {
            val result = addProvider(source, request(), cache)
            assertTrue("      timeout: 3000\n" in result)
            assertFalse("client-fingerprint:" in result || PLACEHOLDER in result || "timeout: 1500" in result)
        }
        rejected(21) { addProvider(legacyTemplate.replace("timeout: 1500", "timeout: 3000"), request(), cache) }
    }

    @Test fun groupNamesAndEquivalentProviderUrlsAreRejectedBeforePublishing() {
        val original = template
        val s = Fixture(original)
        for (group in listOf("代理设置", "国内分流", "屏蔽", "🇭🇰 香港")) {
            rejected(20) { s.store.add(request(group)) }
            assertEquals(original, s.read())
        }
        val stored = endpoint + "proxy-providers:\n  first: {type: http, url: 'https://EXAMPLE.invalid:443/sub?a=1&b=2'}\n"
        rejected(20) { addProvider(stored, request(address = "https://example.invalid/sub?a=1&b=2"), cache) }
        assertTrue(addProvider(stored, request(address = "https://example.invalid/sub?b=2&a=1"), cache).contains(cache))
        rejected(21) { addProvider(endpoint + "proxy-groups: [{type: select}]", request(), cache) }
    }

    @Test fun rejectsDisabledWrongModuleAndUnsafePaths() {
        val s = Fixture()
        for (marker in listOf("disable", "remove")) {
            val file = Files.createFile(s.mod.resolve(marker))
            rejected(23) { s.store.add(request()) }
            Files.delete(file)
        }
        for (id in listOf("id=other", "# id=proxylink", "id=proxylink\nid=other")) {
            Files.write(s.prop, id.encodeToByteArray())
            rejected(23) { s.store.add(request()) }
        }
        assertEquals(endpoint, s.read())
        for (path in listOf("proxylink", "proxylink/config.yaml", "modules", "modules/proxylink", "modules/proxylink/module.prop")) {
            val f = Fixture()
            val link = f.adb.resolve(path)
            val target = Files.move(link, f.adb.resolve("original"))
            Files.createSymbolicLink(link, target)
            rejected(23) { f.store.add(request()) }
            Files.delete(link)
            Files.move(target, link)
            assertEquals(endpoint, f.read())
        }
        val f = Fixture()
        Files.createLink(f.adb.resolve("other"), f.config)
        rejected(23) { f.store.add(request()) }
        assertEquals(endpoint, f.read())
    }

    @Test fun optimisticCheckRejectsReplacementAndSameSizeRewriteEvenWithRestoredTimestamp() {
        for (replace in listOf(true, false)) {
            val s = Fixture()
            val original = s.store.load()
            val time = Files.getLastModifiedTime(s.config, NOFOLLOW_LINKS)
            val expected = if (replace) endpoint else endpoint.replace("9090", "9091")
            if (replace) Files.move(Files.copy(s.config, s.adb.resolve("new")), s.config, REPLACE_EXISTING)
            else Files.write(s.config, expected.encodeToByteArray())
            Files.setLastModifiedTime(s.config, time)
            rejected(22) { s.store.save(original, request()) }
            assertEquals(expected, s.read())
        }
        val s = Fixture()
        val original = s.store.load()
        s.store.add(request())
        val saved = s.read()
        rejected(22) { s.store.save(original, request("Beta", "https://example.invalid/b")) }
        assertEquals(saved, s.read())
    }
}
