package io.github.wxmyyds.proxylink

import android.content.Intent
import android.net.Uri
import android.os.PatternMatcher
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConfigurationTest {
    @Test fun onlyAlignedPrivateNetworksSupportedByAndroidDhcpAreAccepted() {
        assertEquals("192.168.1.1/24", hotspotGateway("192.168.1.0/24"))
        assertEquals("10.191.92.1/24", hotspotGateway("10.191.92.0/24"))
        assertEquals("172.31.0.1/16", hotspotGateway("172.31.0.0/16"))
        assertEquals("192.168.8.253/30", hotspotGateway("192.168.8.252/30"))
        for (invalid in listOf("", "example.invalid/24", "10.1.2.3/24", "10.0.0.0/8", "10.1.0.0/31",
            "192.168.255.0/23", "192.0.2.0/24", "172.32.0.0/16", "192.168.01.0/24", "10.0.256.0/24")) {
            assertNull(invalid, hotspotGateway(invalid))
        }
    }

    @Test fun onlyDynamicWifiWithSystemDhcpConsultsTheOverride() {
        for (other in 1..8) assertNull(hotspotOverride(other, false, false) { error("non-Wi-Fi") })
        assertNull(hotspotOverride(0, true, false) { error("manual configuration") })
        assertNull(hotspotOverride(0, false, true) { error("legacy DHCP") })
        assertNull(hotspotOverride(0, false, false) { "" })
        assertNull(hotspotOverride(0, false, false) { null })
        assertEquals("192.168.1.1/24", hotspotOverride(0, false, false) { "192.168.1.0/24" })
    }

    @Test fun hotspotRegistrationUsesTheSystemAllocatorAndDoesNotPinAReset() {
        val cache = mutableMapOf("other" to "reserved")
        var calls = 0
        assertEquals("custom", withHotspotCandidate(cache, "wifi", "custom") { calls++; cache["wifi"] })
        assertEquals(1, calls)
        assertEquals(mapOf("other" to "reserved"), cache)
        cache["wifi"] = "previous"
        assertThrows(IllegalStateException::class.java) {
            withHotspotCandidate(cache, "wifi", "custom") { error("allocator failed") }
        }
        assertEquals("previous", cache["wifi"])
        withHotspotCandidate(cache, "wifi", "custom") { cache["wifi"] = "system" }
        assertEquals("system", cache["wifi"])
    }

    @Test fun hotspotSavesAndRestoresWithoutAFrameworkAndResetPersists() {
        val app = RuntimeEnvironment.getApplication()
        val value = "192.168.1.0/24"
        val result = HotspotSettings(app).save(value)
        assertTrue(result.message.contains("尚未同步"))
        assertEquals(value, HotspotSettings(app).subnet)
        HotspotSettings(app).save("")
        assertEquals("", HotspotSettings(app).subnet)
    }

    private fun view(link: String) = subscriptionFrom(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

    @Test fun installConfigDecodesExactlyOnceAndHidesCredentialsInDiagnostics() {
        val address = "https://example.invalid/path?token=demo%2Fpart+1&flag=1"
        assertEquals(address, view("clash://install-config?url=$address&name=Test")?.url)
        assertNull(view("clash://install-config?url=$address&type=clash&b=2&name=Test"))
        assertNull(view("clash://install-config?url=$address&name=inner&x=1"))
        for (scheme in listOf("clash", "clashmeta", "clash-verge", "mihomo")) {
            val draft = checkNotNull(view("$scheme://install-config?url=${Uri.encode(address)}&name=%E7%A4%BA%E4%BE%8B"))
            assertTrue(draft.external)
            assertEquals("示例", draft.name)
            assertEquals(address, draft.url)
            assertFalse(draft.toString().contains("demo"))
            assertFalse(Dashboard(editor = draft).toString().contains("demo"))
        }
    }

    @Test fun yamlIntentFilterAcceptsDottedPathsWithoutTakingOverOtherPages() {
        val app = RuntimeEnvironment.getApplication()
        fun matches(path: String): Boolean {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/$path")).setPackage(app.packageName)
            return app.packageManager.queryIntentActivities(view, 0).any { it.activityInfo.name == MainActivity::class.java.name }
        }
        // Robolectric 4.16.1 uses the legacy PackageParser which ignores pathSuffix. Keep the
        // actual resolver check for simple globs, and exercise the declared API 31+ suffixes
        // with Android's PatternMatcher, as ParsedIntentInfoUtils does on devices.
        assertTrue(matches("profile.yaml"))
        assertTrue(matches("profile.yml"))
        assertFalse(matches("example.v1.html"))
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val filters = manifest.getElementsByTagName("intent-filter")
        val filter = (0 until filters.length).map { filters.item(it) as org.w3c.dom.Element }.single { element ->
            val data = element.getElementsByTagName("data")
            (0 until data.length).any { data.item(it).attributes.getNamedItem("android:host")?.nodeValue == "*" }
        }
        val data = filter.getElementsByTagName("data")
        val suffixes = (0 until data.length).mapNotNull { data.item(it).attributes.getNamedItem("android:pathSuffix")?.nodeValue }
        assertEquals(setOf(".yaml", ".yml"), suffixes.toSet())
        fun suffixMatches(path: String) = suffixes.any { PatternMatcher(it, PatternMatcher.PATTERN_SUFFIX).match(path) }
        assertTrue(suffixMatches("/v1.2/profile.v2.yaml"))
        assertTrue(suffixMatches("/example.v1.yml"))
        assertFalse(suffixMatches("/example.yaml.html"))
    }

    @Test fun exportedYamlAndPlainTextSharesDoNotFetchAnything() {
        val url = "https://example.invalid/my.yaml?key=demo"
        assertEquals("Profile", view("$url#Profile")?.name)
        assertEquals(url, view("$url#Profile")?.url)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "订阅：\n$url")
        assertEquals("example.invalid", subscriptionFrom(share)?.name)
        share.putExtra(Intent.EXTRA_TEXT, "$url https://second.invalid/")
        assertNull(subscriptionFrom(share))
        for (bad in listOf("file:///test.yaml", "content://test/path", "https://name:pass@example.invalid/",
            "clash://other?url=$url", "clash://install-config?url=file:///test", "clash://install-config?type=file&url=$url",
            "clash://install-config?url=$url&url=$url", "clash://install-config?url=https://example.invalid/%0Afoo")) {
            assertNull(view(bad))
        }
    }

    @Test fun onlyGrantedLocalMihomoCanSaveAndNoGrantIsNeededToViewProviders() {
        assertFalse(Dashboard().canAddSubscription)
        assertTrue(SettingsDetail.SUBSCRIPTIONS.available(Dashboard(version = "v1")))
        val offline = Dashboard(hasSu = true)
        assertTrue(offline.canAddSubscription)
        assertTrue(SettingsDetail.SUBSCRIPTIONS.available(offline))
        assertFalse(offline.copy(backend = Backend(type = BackendType.SING_BOX)).canAddSubscription)
        assertFalse(offline.copy(backend = Backend(protocol = BackendProtocol.HTTPS, host = "example.invalid")).canAddSubscription)
        assertFalse(offline.copy(backendReadError = true).canAddSubscription)
        assertFalse(offline.copy(editor = SubscriptionDraft(saving = true)).canAddSubscription)
    }
}
