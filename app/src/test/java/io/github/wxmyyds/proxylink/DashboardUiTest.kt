package io.github.wxmyyds.proxylink

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.materialkolor.PaletteStyle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Render only synthetic data. No Activity model or local controller is used in these previews. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w393dp-h852dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardUiTest {
    init {
        // Register the host only in Robolectric, before the Compose rule launches it.
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class Actions : DashboardActions {
        var onRule: (RuleAction) -> Unit = {}
        override fun rules(action: RuleAction) = onRule(action)
        var feed: Feed? = null
        var tracking = false
        var clearCount = 0
        val sorting = mutableStateOf(HistorySort.DOWNLOAD to true)
        override fun sortHistory(sort: HistorySort, descending: Boolean) { sorting.value = sort to descending }
        var dimension = Dimension.SOURCE
        var cleanup = Cleanup.MONTH
        var probe: NetworkRequest? = null
        val networkLifecycle = mutableListOf<Boolean>()
        var networkStops = 0
        override fun stopNetwork() { networkStops++ }
        override fun trackNetwork(enabled: Boolean) { networkLifecycle.add(enabled) }
        override fun trackConnections(enabled: Boolean) { tracking = enabled }
        override fun configureHistory(group: Dimension, interval: Cleanup) { dimension = group; cleanup = interval }
        override fun clearHistory() { clearCount++ }
        override fun network(request: NetworkRequest) { probe = request }
        var chosen: String? = null
        var selectedMode: RoutingMode? = null
        val proxyTargets = mutableListOf<ProxyTarget>()
        var proxyStops = 0
        val subscriptionUpdates = mutableListOf<ProxyProvider>()
        override fun updateSubscription(provider: ProxyProvider) { subscriptionUpdates += provider }
        var restarts = 0
        var savedSubnet: String? = null
        var opened: SubscriptionDraft? = null
        var additions = 0
        override fun restartBackend() { restarts++ }
        override fun saveHotspot(subnet: String) { savedSubnet = subnet }
        override fun openSubscription(draft: SubscriptionDraft) { opened = draft }
        override fun editSubscription(name: String, url: String) { opened = SubscriptionDraft(name, url) }
        override fun dismissSubscription() { opened = null }
        override fun saveSubscription() { additions++ }
        var update: Update? = null
        override fun observe(feed: Feed?) { this.feed = feed }
        override fun choose(group: Group, node: String) { chosen = node }
        override fun setRoutingMode(mode: RoutingMode) { selectedMode = mode }
        override fun testProxies(target: ProxyTarget) { proxyTargets += target }
        override fun stopProxyTests() { proxyStops++ }
        override fun upgrade(target: Update) { update = target }
        var refreshes = 0
        override fun refresh() { refreshes++ }
        val appearance = mutableStateOf(Appearance())
        var connectedBackend: Backend? = null
        val connectedPort get() = connectedBackend?.port
        var usedKey = false
        var keptKey = false
        override fun connect(backend: Backend, secret: String?, resetUnreadable: Boolean) {
            connectedBackend = backend
            usedKey = !secret.isNullOrEmpty()
            keptKey = secret == null
        }
        override fun setAppearance(value: Appearance) { appearance.value = value }
        var closing: Set<String>? = null
        override fun closeConnections(session: Long, targets: Set<ConnectionTarget>) {
            closing = targets.mapTo(mutableSetOf()) { it.id }
        }
        override fun clearLogs() = Unit
    }

    private fun hasErrorMessage(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.Error, text)

    private val actions = Actions()
    private val light = Appearance(mode = ThemeMode.LIGHT)
    private val dark = Appearance(mode = ThemeMode.DARK)
    private val nodes = listOf("北岸 01", "北岸 02", "晴空 01", "晴空 02", "星港 01", "星港 02")
    private val measured = NetworkState(
        samples = LatencyTarget.entries.associateWith { site -> List(10) { 47 + site.ordinal * 53 + (it * 97) % 180 } },
        exits = listOf(ExitSlot(ExitApi.IPIP, parseExit(ExitApi.IPIP,
            """{"ret":"ok","data":{"ip":"192.0.2.1","location":["新加坡","示例城市"]}}""")),
            ExitSlot(ExitApi.IPSB, parseExit(ExitApi.IPSB,
                """{"ip":"2001:db8::10","country_code":"JP","country":"Japan","organization":"示例机构"}"""))))
    private val sample = Dashboard(
        version = "v1.0.0",
        routing = RoutingInfo(RoutingMode.RULE, RoutingMode.entries),
        groups = listOf(Group("默认线路", nodes[0], nodes), Group("影音", nodes[2], nodes),
            Group("工作", nodes[1], nodes), Group("自动优选", nodes[0], nodes, "URLTest")),
        nodes = nodes.mapIndexed { i, name -> name to Node("Example", 48 + i * 35, false, "") }.toMap(),
        traffic = List(61) { i ->
            Traffic(150000L + (i * i * 2117) % 340000, 2500000L + (i * i * 34711) % 6800000,
                123456789L, 4567890123L)
        },
        resources = List(62) { Resources(35 + (it * 7) % 24, 123456789L, 4567890123L) },
        memory = 56789012L,
        history = HistoryView(since = 1800000000000L, rows = mapOf("192.0.2.7" to Totals(65, 2843601L, 35710032L),
            "192.0.2.8" to Totals(33, 981020L, 28359292L))),
        subscriptions = listOf(ProxyProvider("示例订阅", "HTTP", SubscriptionUsage(42L shl 30, 100L shl 30),
            updatedAt = System.currentTimeMillis() / 1_000 - 9_000, expire = 1893456000L, updateKey = "source-1")),
        logs = listOf(LogEntry("info", "已读取示例配置", 1000), LogEntry("warning", "示例线路暂不可用", 2000),
            LogEntry("info", "正在检查网络状态", 3000)),
    )

    @Test fun closedHistorySurvivesReopeningAndClearRewritesTheFile() = runBlocking {
        val folder = compose.activity.noBackupFilesDir
        val store = HistoryStore(folder)
        val book = ConnectionHistory(store.load())
        val snapshot = Connection("192.0.2.10", "example.invalid", "demo", "DIRECT", "DIRECT", Totals(1, 17, 41))
        book.update(ConnectionFrame(mapOf("live" to snapshot), null, null))
        book.update(ConnectionFrame(emptyMap(), null, null))
        store.save(book.archive())
        val reopened = ConnectionHistory(HistoryStore(folder).load())
        assertEquals(book.view(), reopened.view())
        for (backend in listOf(Backend(type = BackendType.SING_BOX), Backend(protocol = BackendProtocol.HTTPS),
            Backend(protocol = BackendProtocol.HTTPS, host = "example.invalid"))) {
            assertTrue(ConnectionHistory(HistoryStore(folder, backend).load()).view().rows.isEmpty())
        }
        val other = HistoryStore(folder, Backend(port = 9091))
        assertTrue(ConnectionHistory(other.load()).view().rows.isEmpty())
        other.save(book.archive())
        reopened.clear()
        store.save(reopened.archive())
        assertTrue(ConnectionHistory(store.load()).view().rows.isEmpty())
        assertEquals(book.view(), ConnectionHistory(other.load()).view())
    }

    @Test fun brandPaletteUsesBrightCardsOnTintedPage() {
        for (dark in listOf(false, true)) {
            val colors = proxyLinkColors(dark)
            assertEquals(colors.surfaceContainer, colors.background)
            assertTrue(colors.surfaceBright.luminance() > colors.background.luminance())
        }
    }

    @Test fun clientPreferencesRoundTripSeparatelyFromCredentials() {
        val prefs = ClientSettings(compose.activity)
        assertEquals(Backend(), prefs.loadBackend())
        assertEquals(Appearance(), prefs.appearance)
        val choice = Appearance(true, PaletteStyle.FruitSalad, ThemeMode.DARK, predictiveBack = false)
        prefs.appearance = choice
        prefs.saveBackend(Backend(port = 19090), "")
        val reopened = ClientSettings(compose.activity)
        assertEquals(19090, reopened.loadBackend().port)
        assertEquals(choice, reopened.appearance)
        assertEquals(setOf("dynamic", "palette", "mode", "predictive-back"),
            compose.activity.getSharedPreferences("client-settings", 0).all.keys)
    }

    @Test fun palettesAndThemeModesWorkInBothSystemModes() {
        for (systemDark in listOf(true, false)) {
            assertEquals(systemDark, ThemeMode.SYSTEM.isDark(systemDark))
            assertFalse(ThemeMode.LIGHT.isDark(systemDark))
            assertTrue(ThemeMode.DARK.isDark(systemDark))
            for (style in PaletteStyle.entries) {
                val scheme = proxyLinkColors(systemDark, style)
                assertEquals(scheme.surfaceContainer, scheme.background)
                assertEquals(systemDark, scheme.background.luminance() < .5f)
            }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test fun appearanceAppliesWithoutAControllerAndDoesNotRestartNetworkChecks() {
        lateinit var outline: ListItemShapes
        var renderedDark = false
        compose.setContent {
            val appearance = actions.appearance.value
            ProxyLinkTheme(appearance) {
                outline = switchRowShapes(0, 4)
                renderedDark = MaterialTheme.colorScheme.background.luminance() < .5f
                DashboardScreen(Dashboard(appearance = appearance), actions)
            }
        }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("主题模式").assertDoesNotExist()
        compose.onNodeWithText("调色板").assertDoesNotExist()
        compose.onNodeWithText("主题设置").assertIsEnabled().performClick()
        compose.onNodeWithText("订阅").assertDoesNotExist()
        compose.onNodeWithText("跟随系统").assertIsDisplayed()
        compose.onNodeWithText("Tonal Spot").assertIsDisplayed()
        compose.onNodeWithText("深色").assertDoesNotExist()
        compose.onNodeWithText("Expressive").assertDoesNotExist()
        preview("settings-theme", detail = true)
        val dynamic = compose.onNodeWithText("动态取色").assertIsOff()
        val normal = outline.shape
        assertNotEquals(normal, outline.pressedShape)
        dynamic.performClick().assertIsOn()
        assertEquals(normal, outline.selectedShape)
        assertEquals(normal, outline.focusedShape)
        assertEquals(normal, outline.hoveredShape)
        assertEquals(normal, outline.draggedShape)
        compose.onNodeWithText("调色板").performClick()
        compose.onNode(hasText("Tonal Spot") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Expressive").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("Expressive").assertIsDisplayed()
        compose.onNodeWithText("Tonal Spot").assertDoesNotExist()
        compose.onNodeWithText("主题模式").performClick()
        compose.onNode(hasText("跟随系统") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("深色").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.waitForIdle()
        assertTrue(renderedDark)
        assertEquals(Appearance(true, PaletteStyle.Expressive, ThemeMode.DARK), actions.appearance.value)
        preview("settings-theme-dark", detail = true)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("主题模式").assertDoesNotExist()
        compose.onNodeWithText("Expressive").assertDoesNotExist()
        preview("settings-dark")
        compose.onNodeWithText("主题设置").performClick()
        compose.onNodeWithText("动态取色").assertIsOn()
        compose.onNodeWithText("调色板").performClick()
        compose.onNode(hasText("Expressive") and isSelected()).assertIsDisplayed().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("主题模式").performClick()
        compose.onNode(hasText("深色") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("浅色").performClick()
        compose.waitForIdle()
        assertFalse(renderedDark)
        assertEquals(listOf(true, false), actions.networkLifecycle)
        assertNull(actions.connectedPort)
    }

    @Test @Config(sdk = [30])
    fun legacyAndroidDisablesWallpaperOnly() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("主题设置").performClick()
        compose.onNodeWithText("主题模式").assertIsEnabled()
        compose.onNodeWithText("动态取色").assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText("需要 Android 12 或更高版本").assertIsDisplayed()
        compose.onNodeWithText("预测性返回动画").assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText("需要 Android 14 或更高版本").assertIsDisplayed()
        compose.onNodeWithText("调色板").assertIsEnabled().performClick()
        compose.onNode(hasText("Tonal Spot") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Content").performScrollTo().assertIsEnabled().performClick()
        assertEquals(PaletteStyle.Content, actions.appearance.value.palette)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h480dp-port-xhdpi")
    fun shortScreenKeepsPaletteChoicesInAScrollableMenu() {
        compose.setContent {
            val appearance = actions.appearance.value
            ProxyLinkTheme(appearance) { DashboardScreen(Dashboard(appearance = appearance), actions) }
        }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settings").performScrollToIndex(1)
        compose.onNodeWithText("主题设置").performScrollTo().performClick()
        compose.onNodeWithText("Content").assertDoesNotExist()
        compose.onNodeWithText("调色板").performClick()
        compose.onNodeWithText("Content").performScrollTo().assertIsDisplayed().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("Content").assertIsDisplayed()
        compose.onNodeWithText("Tonal Spot").assertDoesNotExist()
        compose.onNodeWithText("跟随系统").assertIsDisplayed()
        assertEquals(Appearance(palette = PaletteStyle.Content), actions.appearance.value)
        preview("settings-theme-compact", detail = true)
    }

    private fun preview(name: String, detail: Boolean = false): Bitmap {
        compose.onNodeWithTag("page-title").assertIsDisplayed()
        val toolbar = hasAnyAncestor(hasTestTag("page-title"))
        val stream = name.startsWith("connections") || name.startsWith("logs")
        val home = name.startsWith("overview")
        val expected = (if (detail) 1 else 0) + when { stream -> 3; home -> 1; else -> 0 }
        compose.onAllNodes(hasClickAction() and toolbar).assertCountEquals(expected)
        if (home) compose.onNode(hasContentDescription("概览设置") and toolbar).assertIsDisplayed()
            .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        if (stream) {
            val title = if (detail) "日志" else "连接"
            val pause = if (detail) "暂停日志" else "暂停显示连接"
            for (label in listOf("搜索$title", pause, "更多${title}操作")) {
                compose.onNode(hasContentDescription(label) and toolbar).assertIsDisplayed()
                    .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
            }
            compose.onNode(hasSetTextAction()).assertDoesNotExist()
            compose.onNodeWithTag("stream-filter").assertIsDisplayed().assertIsSelected()
        }
        if (detail) compose.onNode(hasContentDescription("返回") and toolbar).assertIsDisplayed()
            .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        else compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        compose.onNodeWithContentDescription("密钥").assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新").assertDoesNotExist()
        return captureWindow(name)
    }

    private fun captureWindow(name: String, sheet: Boolean = false): Bitmap {
        // Draw the laid-out test window directly: PixelCopy waits for a hardware frame
        // that the headless Robolectric runner may never present.
        val image = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                val canvas = Canvas(it)
                view.draw(canvas)
                if (sheet) checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window)
                    .decorView.draw(canvas)
            }
        }
        val file = File("build/ui-previews/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return image
    }

    @Test fun proxyPageOffersRoutingModesAndIndependentSpeedTests() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText("规则").assertIsSelected().performClick()
        assertNull(actions.selectedMode)
        compose.onNodeWithText("直连").assertIsNotSelected().performClick()
        assertEquals(RoutingMode.DIRECT, actions.selectedMode)
        compose.onNodeWithText("全局").assertIsOff().performClick()
        assertEquals(RoutingMode.GLOBAL, actions.selectedMode)
        // The UI waits for controller confirmation, even after dispatching a request.
        compose.onNodeWithText("规则").assertIsOn()
        val speed = compose.onNodeWithText("全局测速").getUnclippedBoundsInRoot()
        val reset = compose.onNodeWithContentDescription("恢复配置顺序").getUnclippedBoundsInRoot()
        val arrow = compose.onNodeWithContentDescription("选择排序方案").getUnclippedBoundsInRoot()
        val caption = compose.onNodeWithText("按配置排序", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(caption.left - reset.left >= 12.dp && reset.right - caption.right >= 10.dp)
        assertEquals(10.dp, reset.left - speed.right)
        assertEquals(16.dp, speed.left)
        assertEquals(393.dp - 16.dp, arrow.right)
        assertTrue(speed.bottom - speed.top <= 48.dp)
        assertEquals(40.dp, reset.bottom - reset.top)
        assertEquals(reset.top, arrow.top)
        assertEquals(reset.bottom, arrow.bottom)
        compose.onNodeWithText("全局测速").assertIsEnabled().performClick()
        compose.onNode(hasContentDescription("测速 默认线路") and hasText("48 ms"))
            .assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.onNodeWithText("默认线路").assertValueEquals("已收起").performClick()
        compose.onNode(hasContentDescription("测速 ${nodes[1]}") and hasText("83 ms"))
            .assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        assertNull(actions.chosen)
        compose.onNodeWithText("默认线路").performClick()
        compose.onNodeWithText("自动优选").performClick()
        compose.onNodeWithContentDescription("测速 ${nodes[0]}").performClick()
        assertNull(actions.chosen)
        assertEquals(listOf(ProxyTarget.All, ProxyTarget.Members(sample.groups.first()),
            ProxyTarget.Single(nodes[1]), ProxyTarget.Single(nodes[0])), actions.proxyTargets)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-xhdpi")
    fun narrowPhoneKeepsTheFullSortLabelAndDoesNotCrowdTheSubscriptionHeader() {
        val longName = "示例订阅名称较长时依然保留类型与更新入口"
        val card = sample.subscriptions!!.single().copy(name = longName)
        val data = sample.copy(subscriptions = listOf(card))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        val speed = compose.onNodeWithText("全局测速").getUnclippedBoundsInRoot()
        val reset = compose.onNodeWithText("按配置排序").assertIsDisplayed().getUnclippedBoundsInRoot()
        val arrow = compose.onNodeWithContentDescription("选择排序方案").getUnclippedBoundsInRoot()
        assertTrue(speed.right < reset.left && speed.bottom > reset.top)
        assertTrue(arrow.right - arrow.left >= 48.dp)
        preview("proxies-compact")
        compose.onNodeWithContentDescription("选择排序方案").performClick()
        compose.onNodeWithText("延迟升序").performClick()
        val shorter = compose.onNodeWithText("延迟升序").assertIsDisplayed().getUnclippedBoundsInRoot()
        val widerSpeed = compose.onNodeWithText("全局测速").getUnclippedBoundsInRoot()
        assertTrue(shorter.left > reset.left)
        assertEquals(reset.right, shorter.right)
        assertEquals(shorter.left - reset.left, widerSpeed.right - speed.right)
        openSubscriptions()
        val name = compose.onNodeWithText(longName).getUnclippedBoundsInRoot()
        val type = compose.onNodeWithTag("subscription-type").getUnclippedBoundsInRoot()
        val update = compose.onNodeWithContentDescription("更新订阅 $longName").getUnclippedBoundsInRoot()
        assertTrue(name.right < type.left && type.right < update.left)
        val updated = compose.onNodeWithText("更新于：2 小时前").assertIsDisplayed().getUnclippedBoundsInRoot()
        val used = compose.onNodeWithText("42%").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(used.left > updated.right && used.top < updated.top && used.bottom <= updated.bottom)
        preview("subscriptions-compact", detail = true)
    }

    @Test fun proxyHeaderCountsLiveResultsAndUnknownOrFailedDelaysAreStillButtons() {
        val group = sample.groups.first()
        val idle = sample.nodes.getValue(nodes[0]).copy(delayMs = null)
        val data = mutableStateOf(sample.copy(groups = listOf(group), nodes = sample.nodes + mapOf(
            nodes[0] to idle, nodes[1] to idle.copy(delayFailed = true), nodes[2] to idle.copy(unavailable = true),
        )))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNode(hasText(group.name) and hasText("3/6")).assertIsDisplayed()
        val title = compose.onNodeWithText(group.name, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val count = compose.onNodeWithText("3/6", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(title.right <= count.left && count.left - title.right <= 8.dp)
        compose.onNodeWithText("未测速").performClick()
        compose.onNodeWithText(group.name).assertValueEquals("已收起").performClick()
        compose.onNodeWithText("失败").performTouchInput { click() }
        assertEquals(listOf(ProxyTarget.Members(group), ProxyTarget.Single(nodes[1])), actions.proxyTargets)
        assertNull(actions.chosen)
        data.value = data.value.copy(nodes = sample.nodes)
        compose.onNode(hasText(group.name) and hasText("6/6")).assertIsDisplayed()
    }

    @Test fun proxyMenuChangesTheOrderWithoutChangingSelectionOrExpandingOtherGroups() {
        val group = Group("手动", "B", listOf("B", "C", "A"))
        val data = sample.copy(groups = listOf(group), nodes = mapOf(
            "A" to Node("Demo", 30, false, ""), "B" to Node("Demo", 10, false, ""),
            "C" to Node("Demo", 20, false, ""),
        ))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText(group.name).performClick()
        var current = "按配置排序"
        fun select(label: String, expected: List<String>) {
            compose.onNodeWithContentDescription("选择排序方案").performClick()
            compose.onNode(hasText(current) and isSelected()).assertIsDisplayed()
            compose.onNodeWithText(label).performClick()
            compose.onNode(isPopup()).assertDoesNotExist()
            current = label
            compose.onNodeWithText(label).assertIsDisplayed()
            val position = group.choices.associateWith { compose.onNodeWithText(it).getUnclippedBoundsInRoot() }
            assertEquals(expected, group.choices.sortedWith(compareBy({ position.getValue(it).top },
                { position.getValue(it).left })))
            compose.onNodeWithText("B").assertIsSelected()
        }
        select("名称升序", listOf("A", "B", "C"))
        select("名称降序", listOf("C", "B", "A"))
        select("延迟升序", listOf("B", "C", "A"))
        select("延迟降序", listOf("A", "C", "B"))
        compose.onNodeWithContentDescription("恢复配置顺序").assertValueEquals("延迟降序").performClick()
        compose.onNodeWithContentDescription("选择排序方案").assertValueEquals("按配置排序")
        val restored = group.choices.associateWith { compose.onNodeWithText(it).getUnclippedBoundsInRoot() }
        assertEquals(group.choices, group.choices.sortedWith(compareBy({ restored.getValue(it).top },
            { restored.getValue(it).left })))
        assertNull(actions.chosen)
        assertTrue(actions.proxyTargets.isEmpty())
    }

    @Test fun proxyProgressCanBeStoppedAndAnUnknownModeNeverLooksSelected() {
        val data = mutableStateOf(sample.copy(proxyTesting = ProxyTestState(setOf(nodes[0]), 2)))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("测速 默认线路").assertIsNotEnabled()
        compose.onNodeWithText("停止测速 1/2").performClick()
        assertEquals(1, actions.proxyStops)
        assertTrue(actions.proxyTargets.isEmpty())
        data.value = sample.copy(routing = null, groups = emptyList())
        compose.onNodeWithText("暂无代理组").assertIsDisplayed()
        for (mode in RoutingMode.entries) compose.onNodeWithText(mode.label).assertIsOff().assertIsNotEnabled()
        data.value = sample.copy(routing = RoutingInfo(RoutingMode.DIRECT, RoutingMode.entries), groups = emptyList())
        compose.onNodeWithText("直连").assertIsOn().assertIsEnabled()
    }

    @Test fun customModeOffersOnlyAdvertisedStandardTargetsWithoutSelectingOne() {
        val box = sample.copy(backend = Backend(type = BackendType.SING_BOX),
            routing = RoutingInfo(null, listOf(RoutingMode.RULE, RoutingMode.GLOBAL)))
        val data = mutableStateOf(box)
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText("当前为自定义模式").assertIsDisplayed()
        compose.onNodeWithText("直连").assertDoesNotExist()
        compose.onNodeWithText("规则").assertIsOff().assertIsEnabled()
        compose.onNodeWithText("全局").assertIsOff().assertIsEnabled()
        preview("proxies-custom-mode")
        compose.onNodeWithText("规则").performClick()
        assertEquals(RoutingMode.RULE, actions.selectedMode)
        compose.runOnIdle { data.value = box.copy(routing = RoutingInfo(null, listOf(RoutingMode.GLOBAL))) }
        compose.onNodeWithText("切换为全局模式").assertIsEnabled().performClick()
        assertEquals(RoutingMode.GLOBAL, actions.selectedMode)
        compose.runOnIdle { data.value = box.copy(routing = RoutingInfo(null, emptyList())) }
        compose.onNodeWithText("当前为自定义模式").assertIsDisplayed()
        compose.onNodeWithText("切换为全局模式").assertDoesNotExist()
        compose.runOnIdle { data.value = box.copy(routing = null) }
        compose.onNodeWithText("无法读取代理模式", substring = true).assertIsDisplayed()
        compose.onNodeWithText("规则").assertDoesNotExist()
    }

    @Test fun navigateFilterAndRequireConfirmation() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(network = measured), actions) } }
        compose.onNodeWithText("实时流量").assertIsDisplayed()
        assertEquals(Feed.OVERVIEW, actions.feed)
        assertEquals(listOf(true), actions.networkLifecycle)
        preview("overview")
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText("默认线路").performClick()
        compose.onNodeWithText(nodes[1]).assertIsDisplayed()
        assertNull(actions.feed)
        assertTrue(actions.tracking)
        assertEquals(listOf(true, false), actions.networkLifecycle)
        compose.onNodeWithText("代理组", substring = true).assertDoesNotExist()
        preview("proxies")
        compose.onNodeWithText(nodes[1]).performClick()
        compose.waitForIdle()
        assertEquals(nodes[1], actions.chosen)
        compose.onNodeWithText(nodes[0]).assertIsSelected()
        compose.onNodeWithText("默认线路").performClick()
        compose.onNodeWithText("自动策略").assertDoesNotExist()
        compose.onNodeWithText("手动选择").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("自动优选").performClick()
        compose.onNodeWithText(nodes[1]).assertIsNotEnabled()
        compose.onNodeWithText("日志").assertDoesNotExist()
        openSubscriptions()
        compose.onNodeWithText("示例订阅").assertIsDisplayed()
        assertNull(actions.feed)
        compose.onNodeWithText("代理提供商").assertDoesNotExist()
        val providerName = compose.onNodeWithText("示例订阅").getUnclippedBoundsInRoot()
        val type = compose.onNodeWithTag("subscription-type").assert(hasText("HTTP"))
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val updateButton = compose.onNodeWithContentDescription("更新订阅 示例订阅").assertIsEnabled()
            .getUnclippedBoundsInRoot()
        assertEquals(8.dp, type.left - providerName.right)
        assertTrue(type.right < updateButton.left && updateButton.top <= type.top)
        compose.onNodeWithText("可用节点", substring = true).assertDoesNotExist()
        compose.onNodeWithText("节点状态", substring = true).assertDoesNotExist()
        compose.onNodeWithText("流量额度").assertDoesNotExist()
        compose.onNodeWithText("GiB", substring = true).assertDoesNotExist()
        val percent = compose.onNodeWithText("42%").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bar = compose.onNodeWithContentDescription("流量使用进度").getUnclippedBoundsInRoot()
        assertEquals(percent.right, bar.right)
        // Material expands the accessibility bounds equally above and below the 8dp track.
        val trackTop = (bar.top + bar.bottom) / 2f - 4.dp
        assertTrue(percent.bottom < trackTop)
        val card = compose.onNodeWithTag("subscription-card").getUnclippedBoundsInRoot()
        val expiry = compose.onNodeWithText("到期时间：", substring = true).getUnclippedBoundsInRoot()
        val updated = compose.onNodeWithText("更新于：2 小时前").getUnclippedBoundsInRoot()
        assertEquals(16.dp, providerName.left - card.left)
        assertEquals(providerName.left, expiry.left)
        assertEquals(expiry.left, updated.left)
        assertTrue(expiry.top > providerName.bottom)
        assertEquals(8.dp, updated.top - expiry.bottom)
        assertTrue(percent.left > expiry.right && percent.left > updated.right)
        assertEquals(((expiry.top + updated.bottom) / 2f).value, ((percent.top + percent.bottom) / 2f).value, .5f)
        assertEquals(8.dp, trackTop - updated.bottom)
        assertEquals(16.dp, bar.left - card.left)
        assertEquals(16.dp, card.right - bar.right)
        compose.onNodeWithContentDescription("流量使用进度").assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(.42f, 0f..1f))
            .assert(hasStateDescription("已用 42 GiB / 100 GiB（42%），剩余 58 GiB"))
        compose.onNodeWithContentDescription("添加订阅").assertIsDisplayed().assertIsNotEnabled()
        preview("subscriptions", detail = true)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("主题设置").assertIsEnabled()
        compose.onNodeWithText("127.0.0.1:9090").assertDoesNotExist()
        compose.onNodeWithText("核心版本  v1.0.0").assertDoesNotExist()
        compose.onNodeWithText("刷新").assertDoesNotExist()
        compose.onNodeWithTag("controller-port").assertDoesNotExist()
        compose.onNodeWithTag("controller-secret").assertDoesNotExist()
        compose.onNodeWithText("动态取色").assertDoesNotExist()
        compose.onNodeWithText("更新核心").assertDoesNotExist()
        compose.onNodeWithText("更新面板").assertDoesNotExist()
        preview("settings")
        val settings = compose.onNodeWithTag("settings")
        compose.onNodeWithText("后端").assertIsEnabled().performClick()
        compose.onNodeWithText("127.0.0.1:9090").assertDoesNotExist()
        val fields = listOf("host", "port", "secret").map {
            compose.onNodeWithTag("controller-$it").assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        for ((above, below) in fields.zipWithNext()) assertTrue(above.bottom < below.top)
        preview("settings-backend", detail = true)
        compose.onNodeWithText("通信协议").assertIsDisplayed()
        compose.onNodeWithText("刷新").assertDoesNotExist()
        compose.onNodeWithText("更新核心").assertDoesNotExist()
        compose.onNodeWithText("重启后端").assertDoesNotExist()
        compose.onNodeWithText("域名或 IP 地址", substring = true).assertDoesNotExist()
        compose.onNodeWithText("管理接口端口", substring = true).assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settings.performScrollToIndex(1)
        compose.onNodeWithText("日志").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("订阅").assertDoesNotExist()
        compose.onNodeWithText("示例线路暂不可用").assertIsDisplayed()
        assertEquals(Feed.LOGS, actions.feed)
        preview("logs", detail = true)
        compose.onNodeWithText("警告").assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索日志").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("暂不可用")
        compose.onNodeWithText("正在检查网络状态").assertDoesNotExist()
        compose.onNodeWithContentDescription("清空搜索").performClick()
        compose.onNodeWithText("正在检查网络状态").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        assertEquals(Feed.LOGS, actions.feed)
        selectStreamFilter("全部", "警告")
        compose.onNodeWithText("正在检查网络状态").assertDoesNotExist()
        compose.onNodeWithContentDescription("暂停日志").performClick()
        compose.onNodeWithContentDescription("继续日志").assertIsDisplayed()
        assertNull(actions.feed)
        compose.onNodeWithContentDescription("继续日志").performClick()
        compose.waitForIdle()
        assertEquals(Feed.LOGS, actions.feed)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settings.assertIsDisplayed()
        compose.onNodeWithText("日志").assertIsDisplayed()
        assertNull(actions.feed)
        settings.performScrollToIndex(0)
        compose.onNodeWithText("在线更新").performScrollTo().performClick()
        compose.onNodeWithText("订阅").assertDoesNotExist()
        compose.onNodeWithText("安装或更新面板").assertIsEnabled()
        preview("settings-updates", detail = true)
        compose.onNodeWithText("更新核心").assertIsEnabled().performClick()
        compose.onNodeWithText("确认更新").assertIsDisplayed()
        assertNull(actions.update)
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertNull(actions.update)
        compose.onNodeWithText("安装或更新面板").performClick()
        compose.onNodeWithText("安装或更新 Web 面板？").assertIsDisplayed()
        assertNull(actions.update)
        compose.onNodeWithText("确认下载").performClick()
        assertEquals(Update.PANEL, actions.update)
    }

    @Test @Config(qualifiers = "zh-rCN-w393dp-h1050dp-port-xhdpi")
    fun settingsGroupCoreGeneralAndOtherWithOfflineClientInfo() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(Dashboard(), actions) } }
        compose.onNodeWithText("设置").performClick()
        val labels = listOf("核心", "后端", "订阅", "规则", "在线更新", "通用", "主题设置", "LSP Hook", "日志", "其他", "关于")
        val rows = labels.map { label ->
            compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag("settings")))
                .assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        for ((above, below) in rows.zipWithNext()) assertTrue(above.top < below.top)
        for (entry in SettingsDetail.entries) {
            compose.onNode(hasText(entry.title) and hasText(entry.summary)).assertIsDisplayed()
        }
        for (removed in listOf("个性化", "功能与维护", "端口与密钥", "界面配色", "主题模式", BuildConfig.VERSION_NAME)) {
            compose.onNodeWithText(removed).assertDoesNotExist()
        }
        compose.onNodeWithText("关于").assertIsEnabled().performClick()
        compose.onNodeWithText("订阅").assertDoesNotExist()
        compose.onNodeWithText("ProxyLink").assertIsDisplayed()
        assertEquals(1, BuildConfig.VERSION_CODE)
        assertTrue(BuildConfig.VERSION_NAME.matches(Regex("test-[0-9a-f]{7}")))
        compose.onNodeWithText(BuildConfig.VERSION_NAME).assertIsDisplayed()
        compose.onNodeWithText("MIT License").assertIsDisplayed()
        preview("settings-about", detail = true)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("关于").assertIsDisplayed().assertIsEnabled()
        assertNull(actions.feed)
        assertEquals(0, actions.refreshes)
        assertNull(actions.connectedPort)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-xhdpi")
    fun offlineSettingsAllowConnectionEditingButNotRemoteActions() {
        val data = mutableStateOf(Dashboard(message = "无法连接后端"))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        val settings = compose.onNodeWithTag("settings")
        compose.onNodeWithText("重试").assertDoesNotExist()
        compose.onNodeWithText("在线更新").assertIsNotEnabled()
        compose.onNodeWithText("规则").assertIsNotEnabled()
        compose.onNodeWithText("主题设置").assertIsEnabled()
        preview("settings-compact")
        settings.performScrollToIndex(1)
        compose.onNodeWithText("日志").assertIsNotEnabled()
        compose.onNode(hasText("概览") and hasAnyAncestor(hasTestTag("settings"))).assertDoesNotExist()
        settings.performScrollToIndex(0)
        compose.onNodeWithText("后端").assertIsEnabled().performClick()
        compose.onNodeWithText("订阅").assertDoesNotExist()
        val form = compose.onNodeWithTag("connection")
        val save = compose.onNodeWithContentDescription("保存并连接")
        val expanded = save.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(form.getUnclippedBoundsInRoot().bottom <= expanded.top)
        form.performScrollToIndex(4)
        val compact = save.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(compact.right - compact.left <= expanded.right - expanded.left)
        assertTrue(compose.onNodeWithText("重试").getUnclippedBoundsInRoot().bottom <= compact.top)
        compose.onNodeWithText("重试").assertIsEnabled().performClick()
        assertEquals(1, actions.refreshes)
        compose.onNodeWithTag("controller-port").performTextReplacement("9092")
        compose.onNodeWithTag("controller-secret").performTextInput("a b")
        compose.onNode(isDialog()).assertDoesNotExist()
        save.assertIsNotEnabled()
        compose.onNodeWithText("重试").assertDoesNotExist()
        backGesture()
        compose.onNodeWithTag("background-route").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.onNodeWithTag("controller-port").assert(hasText("9092"))
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("controller-port").assert(hasText("9090"))
        compose.onNodeWithText("取消").assertDoesNotExist()
        assertNull(actions.connectedPort)
        compose.runOnIdle { data.value = sample }
        compose.onNodeWithTag("connection").assertIsDisplayed()
        form.performScrollToIndex(3)
        compose.onNodeWithText("刷新").assertDoesNotExist()
        captureWindow("settings-backend-scrolled")
        form.performScrollToIndex(0)
        val restored = save.getUnclippedBoundsInRoot()
        assertEquals(expanded.right - expanded.left, restored.right - restored.left)
        assertTrue(form.getUnclippedBoundsInRoot().bottom <= restored.top)
        preview("settings-backend-compact", detail = true)
        compose.onNodeWithTag("controller-port").performTextReplacement("9093")
        save.performClick()
        assertEquals(9093, actions.connectedPort)
        assertFalse(actions.usedKey)
        compose.runOnIdle { data.value = Dashboard(session = 1, backend = Backend(port = 9093), message = "连接失败") }
        form.performScrollToIndex(4)
        compose.onNodeWithTag("controller-port").assert(hasText("9093"))
        compose.onNodeWithText("127.0.0.1:9093").assertDoesNotExist()
        compose.onNodeWithText("连接失败").assertIsDisplayed()
        compose.onNodeWithText("重试").assertIsEnabled()
        compose.onNodeWithText("取消").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settings.assertIsDisplayed()
        compose.onNodeWithText("127.0.0.1:9093").assertDoesNotExist()
        compose.onNodeWithTag("controller-secret").assertDoesNotExist()
        assertNull(actions.feed)
    }

    @Test fun backendDropdownsValidateAndNeverMoveCredentialsAcrossEndpoints() {
        val data = mutableStateOf(sample.copy(hasSecret = true))
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("后端").performClick()
        val submit = compose.onNodeWithContentDescription("保存并连接")
        val clear = compose.onNodeWithContentDescription("移除已保存密钥")
        submit.performClick()
        assertTrue(actions.keptKey)
        clear.performClick()
        submit.performClick()
        assertFalse(actions.keptKey)
        assertFalse(actions.usedKey)
        compose.onNodeWithText("取消").performClick()
        clear.assertExists()
        compose.onNodeWithText("sing-box").assertDoesNotExist()
        compose.onNodeWithText("后端类型").performScrollTo().performClick()
        compose.onNode(hasText("Mihomo") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("sing-box").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        clear.assertDoesNotExist()
        compose.onNodeWithTag("controller-host").performTextReplacement("example.invalid")
        compose.onNodeWithTag("controller-host").assert(hasErrorMessage("HTTP 仅限本机，远程连接请选择 HTTPS"))
        submit.assertIsNotEnabled()
        compose.onNodeWithText("通信协议").performClick()
        compose.onNodeWithText("HTTPS").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithTag("controller-secret").performTextInput("temporary")
        compose.onNodeWithTag("controller-port").performTextReplacement("443")
        submit.performClick()
        val endpoint = Backend(BackendType.SING_BOX, BackendProtocol.HTTPS, "example.invalid", 443)
        assertEquals(endpoint, actions.connectedBackend)
        assertFalse(actions.usedKey || actions.keptKey)
        compose.runOnIdle { data.value = sample.copy(session = 2, backend = endpoint) }
        compose.onNodeWithText("example.invalid:443").assertDoesNotExist()
        compose.onNodeWithTag("controller-host").assert(hasText("example.invalid"))
        compose.onNodeWithTag("controller-port").assert(hasText("443"))
        preview("settings-backend-dark", detail = true)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("在线更新").performClick()
        compose.onNodeWithText("更新核心").assertDoesNotExist()
        compose.onNodeWithText("更新面板").assertIsEnabled()
    }

    @Test fun connectedOptionsUseSingleChoiceAndStableAccessibleTargets() {
        val selected = mutableIntStateOf(0)
        var changes = 0
        compose.setContent { ProxyLinkTheme(light) {
            ConnectedOptions(listOf("规则", "直连", "全局"), selected.intValue) {
                changes++
                selected.intValue = it
            }
        } }
        val buttons = listOf("规则", "直连", "全局").map { compose.onNodeWithText(it) }
        fun bounds() = buttons.map {
            it.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role,
                androidx.compose.ui.semantics.Role.RadioButton)).assertTouchHeightIsEqualTo(48.dp)
            it.getUnclippedBoundsInRoot()
        }
        val initial = bounds()
        for ((a, b) in initial.zipWithNext()) {
            assertEquals(2.dp, b.left - a.right)
            assertEquals(a.top, b.top)
        }
        buttons.first().assertIsSelected().performClick()
        assertEquals(0, changes)
        buttons[1].performClick().assertIsSelected()
        buttons.first().assertIsNotSelected()
        assertEquals(1, changes)
        assertEquals(initial, bounds())
    }

    private fun backGesture(progress: Float = .65f, right: Boolean = false, start: Boolean = true, y: Float = 200f) {
        compose.runOnIdle {
            val dispatcher = compose.activity.onBackPressedDispatcher
            val edge = if (right) BackEventCompat.EDGE_RIGHT else BackEventCompat.EDGE_LEFT
            val width = compose.activity.window.decorView.width.toFloat()
            fun event(fraction: Float): BackEventCompat {
                val distance = width * fraction / 3f
                return BackEventCompat(if (right) width - distance else distance, y, fraction, edge)
            }
            if (start) dispatcher.dispatchOnBackStarted(event(0f))
            dispatcher.dispatchOnBackProgressed(event(progress))
        }
    }

    @Test fun predictiveBackPreviewsSettingsWithoutStoppingLogsUntilCommit() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("日志").performClick()
        compose.onNodeWithText("示例线路暂不可用").assertIsDisplayed()
        val arrow = compose.onNodeWithContentDescription("返回")
        arrow.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        val restingWidth = arrow.fetchSemanticsNode().touchBoundsInRoot.width
        backGesture()
        compose.onNodeWithTag("background-route").assertIsDisplayed()
        val previewWidth = arrow.assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot.width
        assertTrue(previewWidth > restingWidth * .8f && previewWidth < restingWidth)
        captureWindow("settings-back")
        assertEquals(Feed.LOGS, actions.feed)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.onNodeWithTag("background-route").assertDoesNotExist()
        arrow.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithText("示例线路暂不可用").assertIsDisplayed()
        assertEquals(Feed.LOGS, actions.feed)
        backGesture()
        compose.onNodeWithTag("background-route").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        assertNull(actions.feed)
    }

    @Test fun backPreviewTracksBothEdgesAndReversesWithoutLeavingTheDetail() {
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(sample, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("主题设置").performClick()
        fun title() = compose.onNodeWithTag("page-title").fetchSemanticsNode().boundsInRoot
        fun cancel() {
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
            compose.onNodeWithTag("background-route").assertDoesNotExist()
        }
        val full = title()
        backGesture(.8f)
        val left = title()
        assertTrue(left.left > full.left && left.right < full.right && left.center.x > full.center.x)
        backGesture(.25f, start = false)
        assertTrue(title().width > left.width && title().width < full.width)
        cancel()
        assertEquals(full, title())

        backGesture(.8f, right = true)
        val right = title()
        assertEquals(left.width, right.width, 1f)
        assertEquals(full.center.x, right.center.x, 1f)
        backGesture(.8f, right = true, start = false, y = 500f)
        val shift = title().top - right.top
        assertTrue(shift > 0f && shift < 100f)
        captureWindow("settings-back-right-dark")
        backGesture(1f, right = true, start = false)
        compose.onNodeWithText("预测性返回动画").assertIsDisplayed()
        cancel()
        assertEquals(full, title())
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("settings").assertIsDisplayed()
    }

    @Test fun switchingOffPredictiveBackSkipsPreviewButStillHandlesBack() {
        compose.setContent {
            val appearance = actions.appearance.value
            ProxyLinkTheme(appearance) { DashboardScreen(Dashboard(appearance = appearance), actions) }
        }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("主题设置").performClick()
        compose.onNodeWithText("预测性返回动画").assertIsOn().performClick().assertIsOff()
        backGesture()
        compose.onNodeWithTag("background-route").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.onNodeWithText("预测性返回动画").assertIsOff()
        backGesture()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("settings").assertIsDisplayed()
        compose.onNodeWithText("主题设置").performClick()
        compose.onNodeWithText("预测性返回动画").assertIsOff().performClick().assertIsOn()
        backGesture()
        compose.onNodeWithTag("background-route").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("settings").assertIsDisplayed()
    }

    @Test fun restartKeepsUpdatesVisibleAndShowsAnUnconfirmedResultEvenWhenOffline() {
        val data = mutableStateOf(sample)
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("在线更新").performScrollTo().performClick()
        compose.onNodeWithText("更新核心").performClick()
        compose.onNodeWithText("确认更新").performClick()
        assertEquals(Update.CORE, actions.update)
        val waiting = "核心正在重启，等待新版本…"
        compose.runOnIdle { data.value = Dashboard(busy = true, updating = Update.CORE, message = waiting) }
        compose.onNodeWithText("更新核心").assertIsNotEnabled()
        compose.onNodeWithText(waiting).assertIsDisplayed()
        assertFalse(actions.tracking)
        val result = "控制器已接受更新，但尚未确认新版本，请稍后刷新"
        compose.runOnIdle { data.value = Dashboard(message = result) }
        compose.onNodeWithTag("settings").assertIsDisplayed()
        compose.onNodeWithText("在线更新").assertIsNotEnabled()
        compose.onNodeWithText(result).assertIsDisplayed()
        preview("settings-update-unconfirmed")
    }

    @Test fun losingTheControllerClosesUpdatesWithoutRestoringAnOldConfirmation() {
        val data = mutableStateOf(sample)
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("在线更新").performScrollTo().performClick()
        compose.runOnIdle { data.value = sample.copy(busy = true, updating = Update.PANEL) }
        compose.onNodeWithText("安装或更新面板").assertIsNotEnabled()
        compose.onNodeWithText("更新核心").assertIsNotEnabled()
        compose.runOnIdle { data.value = sample }
        compose.onNodeWithText("更新核心").performClick()
        compose.onNodeWithText("确认更新").assertIsDisplayed()
        compose.runOnIdle { data.value = sample.copy(version = null) }
        compose.onNodeWithTag("settings").assertIsDisplayed()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.runOnIdle { data.value = sample }
        compose.onNodeWithText("在线更新").assertIsEnabled()
        compose.onNodeWithText("更新核心").assertDoesNotExist()
        assertNull(actions.update)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w840dp-h900dp-port-mdpi")
    fun wideNavigationAndMixedProxyGroupsRemainIndependent() {
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(sample.copy(network = measured), actions) } }
        val latency = compose.onNodeWithText("延迟").getUnclippedBoundsInRoot()
        val exits = compose.onNodeWithText("IP").getUnclippedBoundsInRoot()
        val hero = compose.onNodeWithText("实时流量").getUnclippedBoundsInRoot()
        val history = compose.onNodeWithText("连接统计").getUnclippedBoundsInRoot()
        assertTrue(hero.right <= latency.left && history.right <= latency.left)
        assertTrue(latency.bottom <= exits.top && hero.bottom <= history.top)
        // The right pane at the two-column breakpoint must still fit the longest site name.
        val baidu = compose.onNodeWithText("Baidu").getUnclippedBoundsInRoot()
        val cloudflare = compose.onNodeWithText("Cloudflare").getUnclippedBoundsInRoot()
        assertEquals(baidu.bottom - baidu.top, cloudflare.bottom - cloudflare.top)
        assertEquals(compose.onNodeWithText("Max 200 ms").getUnclippedBoundsInRoot().top,
            compose.onNodeWithText("Max 253 ms").getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("默认线路").assertDoesNotExist()
        compose.onNodeWithText("网络布局").assertDoesNotExist()
        preview("overview-wide-dark")
        compose.onNodeWithTag("overview").performScrollToIndex(1)
        compose.onNodeWithText("延迟").assertIsDisplayed()
        compose.onNodeWithText("机场订阅用量").assertDoesNotExist()
        compose.onNodeWithText("连接统计").assertIsDisplayed()
        compose.onNodeWithText("192.0.2.7").assertIsDisplayed()
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText("默认线路").performClick()
        compose.onNodeWithText(nodes[1]).assertIsDisplayed()
        val tab = compose.onNodeWithText("概览").getUnclippedBoundsInRoot()
        val group = compose.onNodeWithText("默认线路")
        assertTrue(tab.right <= group.getUnclippedBoundsInRoot().left)
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("代理组", substring = true).assertDoesNotExist()
        compose.onNodeWithText("自动优选").assertIsDisplayed()
        preview("proxies-wide-dark")
        compose.onNodeWithContentDescription("全部收起").assertDoesNotExist()
        compose.onNodeWithContentDescription("按延迟排序").assertDoesNotExist()
        compose.onNodeWithContentDescription("选择排序方案").performClick()
        compose.onNode(hasText("按配置排序") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("延迟降序").performClick()
        compose.onNodeWithText("延迟降序").assertIsDisplayed()
        group.assertValueEquals("已展开")
        compose.onNodeWithText("自动优选").performClick()
        compose.onNodeWithText("自动优选").assertValueEquals("已展开")
        group.assertValueEquals("已展开")
        group.performClick().assertValueEquals("已收起")
        compose.onNodeWithText("自动优选").assertValueEquals("已展开").performClick()
        compose.onNodeWithText("自动优选").assertValueEquals("已收起")
        compose.onNodeWithText(nodes[3]).assertDoesNotExist()
        assertNull(actions.chosen)
        openSubscriptions()
        compose.onNodeWithText("示例订阅").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        preview("settings-wide-dark")
        compose.onNode(hasText("概览") and hasAnyAncestor(hasTestTag("settings"))).assertDoesNotExist()
        assertNull(actions.feed)
        compose.onNodeWithText("日志").assertIsDisplayed().performClick()
        compose.onNodeWithText("概览").assertDoesNotExist()
        compose.onNodeWithText("示例线路暂不可用").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("settings").assertIsDisplayed()
        assertNull(actions.feed)
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test fun proxyCornersContinueFromPressToExpansionAndAnimateTheirNeighbours() {
        val pressed = mutableStateOf(false)
        val open = mutableStateOf(false)
        lateinit var header: HeaderCorners
        lateinit var previous: HeaderCorners
        lateinit var next: HeaderCorners
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent { ProxyLinkTheme(light) {
                val count = if (open.value) 1 else 3
                header = animatedHeaderShapes(if (open.value) 0 else 1, count, pressed.value).shape as HeaderCorners
                previous = animatedHeaderShapes(0, count, false).shape as HeaderCorners
                next = animatedHeaderShapes(count - 1, count, false).shape as HeaderCorners
            } }
            val flat = HeaderCorners(4.dp, 4.dp)
            val round = HeaderCorners(16.dp, 16.dp)
            fun frame() {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            // Snapshot delivery and the first frame of a spring can occur on separate frames.
            // Stop at the first changed radius so a single-frame snap still fails the test.
            fun untilChanged(read: () -> HeaderCorners) {
                val before = read()
                repeat(12) {
                    frame()
                    if (read() != before) return
                }
                fail("Corners did not leave $before; pressed=${pressed.value} open=${open.value}")
            }
            frame()
            assertEquals(flat, header)
            compose.runOnIdle { pressed.value = true }
            untilChanged { header }
            assertTrue("Expected a partial press, got $header", header.top > flat.top && header.top < round.top)
            val midPress = header.top
            compose.runOnIdle {
                pressed.value = false
                open.value = true
            }
            frame()
            assertTrue("Release jumped to $header from $midPress", header.top >= midPress && header.top < round.top)
            untilChanged { previous }
            assertTrue("Expected a partial expansion, got $previous", previous.bottom > flat.bottom && previous.bottom < round.bottom)
            assertEquals(previous.bottom, next.top)
            compose.mainClock.advanceTimeBy(1000)
            assertEquals(listOf(round, round, round), listOf(previous, header, next))
            compose.runOnIdle { open.value = false }
            untilChanged { header }
            assertTrue("Expected a partial collapse, got $header", header.bottom > flat.bottom && header.bottom < round.bottom)
            assertEquals(previous.bottom, header.top)
            assertEquals(next.top, header.bottom)
            compose.mainClock.advanceTimeBy(1000)
            assertEquals(flat, header)
            assertEquals(HeaderCorners(16.dp, 4.dp), previous)
            assertEquals(HeaderCorners(4.dp, 16.dp), next)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun expandedGroupHeadersBreakTheListOnBothSides() {
        val groups = sample.groups.map { it.name }
        assertEquals(listOf(0..3), groupHeaderSections(groups, emptySet()))
        assertEquals(listOf(0..0, 1..1, 2..3), groupHeaderSections(groups, setOf("影音")))
        assertEquals(listOf(0..2, 3..3), groupHeaderSections(groups, setOf("自动优选")))
        assertEquals(listOf(0..0, 1..1, 2..2, 3..3), groupHeaderSections(groups, setOf("影音", "工作")))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        val middle = compose.onNodeWithText("影音")
        middle.performClick().assertValueEquals("已展开")
        compose.onNodeWithText("默认线路").assertValueEquals("已收起")
        compose.onNodeWithText("工作").assertValueEquals("已收起")
        compose.onNodeWithText(nodes[2]).assertIsDisplayed()
        preview("proxies-middle")
        middle.performClick().assertValueEquals("已收起")
        compose.onNodeWithText(nodes[2]).assertDoesNotExist()
    }

    @Test fun topBarsTravelWithBothPagesDuringAnUnfinishedHorizontalSwipe() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        val root = compose.onRoot()
        val body = compose.onNodeWithTag("overview")
        val initial = compose.onNodeWithTag("page-title").getUnclippedBoundsInRoot()
        val bodyStart = body.getUnclippedBoundsInRoot().left
        val tab = compose.onNode(hasText("代理") and hasClickAction())
        val tabStart = tab.getUnclippedBoundsInRoot()
        root.performTouchInput {
            val start = center.copy(x = center.x * 1.8f, y = center.y * .18f)
            down(start)
            moveTo(start.copy(x = center.x * 1.55f))
            moveTo(start.copy(x = center.x * .95f))
        }
        val bars = compose.onAllNodesWithTag("page-title").assertCountEquals(2)
        val (outgoing, incoming) = (0..1).map { bars[it].getUnclippedBoundsInRoot() }.sortedBy { it.left }
        assertTrue(outgoing.left < initial.left && incoming.left < initial.right)
        assertEquals(outgoing.right, incoming.left)
        assertEquals(outgoing.left - initial.left, body.getUnclippedBoundsInRoot().left - bodyStart)
        assertEquals(tabStart, tab.getUnclippedBoundsInRoot())
        assertEquals(Feed.OVERVIEW, actions.feed)
        root.performTouchInput {
            moveTo(center.copy(x = center.x * .2f, y = center.y * .18f))
            up()
        }
        compose.onNodeWithText("全局测速").assertIsDisplayed()
        compose.onNodeWithTag("page-title").assertIsDisplayed()
        assertNull(actions.feed)
    }

    @Test fun navigationUsesDistinctRoundedIconsForSelectedDestinations() {
        assertEquals(listOf("概览", "代理", "连接", "设置"), Page.entries.map { it.title })
        for (page in Page.entries) assertNotEquals(page.icon(true), page.icon(false))
        assertEquals(R.drawable.ic_connections, Page.CONNECTIONS.icon(true))
        assertEquals(R.drawable.ic_connections_outline, Page.CONNECTIONS.icon(false))
    }

    @Test fun subscriptionPageDistinguishesLoadingFailureAndNoProviders() {
        val data = mutableStateOf(sample.copy(subscriptions = null))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        openSubscriptions()
        compose.onNodeWithText("正在读取订阅…").assertIsDisplayed()
        val error = "订阅读取失败，请到「设置 → 后端」重新连接"
        compose.runOnIdle { data.value = data.value.copy(subscriptionError = error) }
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.runOnIdle { data.value = sample.copy(subscriptions = emptyList()) }
        compose.onNodeWithText("暂无订阅").assertIsDisplayed()
        assertNull(actions.feed)
    }

    private fun selectStreamFilter(current: String, next: String) {
        val button = compose.onNodeWithTag("stream-filter")
        button.assert(hasText(current)).assertValueEquals("已收起").assertTouchHeightIsEqualTo(48.dp).performClick()
        button.assertValueEquals("已展开")
        compose.onNode(hasText(current) and isSelected() and hasAnyAncestor(isPopup())).assertIsDisplayed()
        compose.onNode(hasText(next) and hasAnyAncestor(isPopup())).performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        button.assert(hasText(next)).assertValueEquals("已收起")
        button.assertIsSelected()
    }

    private fun connectionSample(): ConnectionSnapshot {
        fun row(id: String, host: String, closed: Boolean = false) = ConnectionRow(ConnectionTarget(id),
            Connection("192.0.2.1", host, "demo", "线路 A", "默认线路", Totals(1, 2400, 91000),
                type = "Tun", network = "tcp", destinationPort = "443", rule = "Match"),
            1000L, ended = if (closed) 4000L else null, downRate = 1024L, upRate = 500L)
        return ConnectionSnapshot(listOf(row("one", "api.example.org"), row("two", "cdn.example.org")),
            listOf(row("old", "old.example.org", true)), 6000L)
    }

    @Test fun connectionsAreIndependentOfTheReadOnlyGaugeAndOnlyCloseConfirmedMatches() {
        val original = connectionSample()
        val data = mutableStateOf(sample.copy(connections = original))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("活动连接").assertHasNoClickAction()
        compose.onNodeWithText("订阅").assertDoesNotExist()
        compose.onNodeWithText("连接").performClick()
        compose.onNodeWithText("api.example.org:443").assertIsDisplayed()
        compose.onNodeWithText("old.example.org:443").assertDoesNotExist()
        preview("connections")
        compose.onNodeWithContentDescription("暂停显示连接").performClick()
        compose.runOnIdle { data.value = sample.copy(connections = original.copy(active = original.active.take(1))) }
        compose.onNodeWithText("cdn.example.org:443").assertIsDisplayed()
        compose.onNodeWithContentDescription("继续显示连接").performClick()
        compose.onNodeWithText("cdn.example.org:443").assertDoesNotExist()
        compose.onNodeWithText("已关闭").assertDoesNotExist()
        selectStreamFilter("活动", "已关闭")
        compose.onNodeWithText("old.example.org:443").assertIsDisplayed()
        selectStreamFilter("已关闭", "全部")
        compose.onNodeWithContentDescription("搜索连接").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("api 443")
        compose.onNodeWithText("old.example.org:443").assertDoesNotExist()
        compose.onNodeWithText("1/2 条").assertIsDisplayed()
        captureWindow("connections-search")
        compose.onNodeWithContentDescription("更多连接操作").performClick()
        compose.onNodeWithText("筛选和显示").assertIsDisplayed()
        compose.onNodeWithText("断开筛选结果").performClick()
        compose.onNodeWithText("取消").performClick()
        assertNull(actions.closing)
        compose.onNodeWithContentDescription("断开 api.example.org:443").performClick()
        compose.onNodeWithText("确认断开").performClick()
        assertEquals(setOf("one"), actions.closing)
        assertNull(actions.feed)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-xhdpi")
    fun narrowCardsWrapLongValuesAndKeepTheDisconnectTargetSeparate() {
        val host = "service-0123456789abcdef0123456789abcdef0123456789.example.org"
        val chain = listOf("示例出口节点 · 线路一", "自动选择 · 延迟优先", "应用分流 · 默认策略组")
        val original = connectionSample().active.first()
        val row = original.copy(item = original.item.copy(host = host, chains = chain,
            bytes = Totals(1, 9876543210L, 1234567890L)), downRate = 123456789L, upRate = 98765432L)
        val snapshot = ConnectionSnapshot(active = listOf(row), time = 360000001L)
        val scale = mutableStateOf(1f)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale.value)) {
                ProxyLinkTheme(light) { DashboardScreen(sample.copy(connections = snapshot), actions) }
            }
        }
        compose.onNodeWithText("连接").performClick()
        fun layoutOf(value: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(value, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single().also { assertFalse(value, it.hasVisualOverflow) }
        }
        val address = "$host:443"
        for (large in listOf(false, true)) {
            if (large) compose.runOnIdle { scale.value = 1.5f }
            assertTrue(layoutOf(address).lineCount > 1)
            assertTrue(layoutOf("代理链  " + chain.joinToString(" ← ")).lineCount > 1)
            for (value in listOf("下载量  1.23 GB", "上传量  9.88 GB", "下载速率  123 MB/s", "上传速率  98.8 MB/s")) {
                layoutOf(value)
            }
            val close = compose.onNodeWithContentDescription("断开 $address")
            close.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
            val card = compose.onNodeWithText(address).getUnclippedBoundsInRoot()
            val title = compose.onNodeWithText(address, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val icon = close.getUnclippedBoundsInRoot()
            assertTrue(title.right <= icon.left)
            assertTrue(card.right >= icon.right && card.bottom > icon.bottom)
            captureWindow(if (large) "connections-large-text" else "connections-long")
        }
        compose.onNodeWithContentDescription("断开 $address").performTouchInput { click() }
        compose.onNodeWithText("确认断开").assertIsDisplayed()
        compose.onNodeWithText("连接 ID").assertDoesNotExist()
        assertNull(actions.closing)
    }

    @Test fun chainDirectionFollowsTheSwitchInBothDetailTabs() {
        val snapshot = connectionSample()
        val original = snapshot.active.first()
        val row = original.copy(item = original.item.copy(chains = listOf("线路 A", "影音", "默认线路")))
        compose.setContent { ProxyLinkTheme(light) {
            DashboardScreen(sample.copy(connections = snapshot.copy(active = listOf(row))), actions)
        } }
        compose.onNodeWithText("连接").performClick()
        fun checkPath(reverse: Boolean) {
            val path = if (reverse) "默认线路 → 影音 → 线路 A" else "线路 A ← 影音 ← 默认线路"
            compose.onNodeWithText("代理链  $path").assertIsDisplayed()
            compose.onNodeWithText("api.example.org:443").performClick()
            compose.onNodeWithTag("connection-detail").performScrollToNode(hasText(path))
            compose.onNodeWithText(path).assertIsDisplayed()
            if (reverse) captureWindow("connections-reverse-detail", sheet = true)
            compose.onNode(hasText("代理链") and hasAnySibling(hasText("数据"))).performClick()
            compose.onNodeWithText(path).assertIsDisplayed()
            val first = if (reverse) "默认线路" else "影音"
            compose.onNode(hasText("策略组") and hasText(first)).assertIsDisplayed()
            if (reverse) captureWindow("connections-reverse-chain", sheet = true)
            dismissSheet()
        }
        checkPath(false)
        compose.onNodeWithContentDescription("更多连接操作").performClick()
        compose.onNodeWithText("筛选和显示").performClick()
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("排序字段")))
            .performScrollToNode(hasText("反向显示"))
        compose.onNodeWithText("反向显示").assertIsOff().performClick().assertIsOn()
        dismissSheet()
        captureWindow("connections-reverse")
        checkPath(true)
        assertNull(actions.chosen)
        assertNull(actions.closing)
    }

    @Test fun connectionGroupsUseTheSameExpandableHeadersAsProxies() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(connections = connectionSample()), actions) } }
        compose.onNodeWithText("连接").performClick()
        compose.onNodeWithContentDescription("更多连接操作").performClick()
        compose.onNodeWithText("筛选和显示").performClick()
        compose.onNodeWithText("布局").assertDoesNotExist()
        val controls = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("排序字段")))
        controls.performScrollToNode(hasText("完整代理链"))
        compose.onNodeWithText("完整代理链").assertIsOn()
        compose.onNodeWithText("紧凑显示").assertDoesNotExist()
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("完整代理链"))).performScrollToIndex(0)
        compose.onNodeWithText("分组").performClick()
        compose.onNode(hasText("来源 IP") and hasAnyAncestor(isPopup())).performClick()
        dismissSheet()
        val header = compose.onNode(hasText("192.0.2.1") and hasText("来源 IP"))
        header.assertValueEquals("已收起").performClick()
        header.assertValueEquals("已展开")
        compose.onNodeWithText("api.example.org:443").assertIsDisplayed()
        captureWindow("connections-grouped")
        header.performClick().assertValueEquals("已收起")
        compose.onNodeWithText("api.example.org:443").assertDoesNotExist()
    }

    @Test fun closedConnectionsNeverEnableTheBatchAction() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(connections = connectionSample()), actions) } }
        compose.onNodeWithText("连接").performClick()
        compose.onNodeWithText("断开筛选结果").assertDoesNotExist()
        selectStreamFilter("活动", "已关闭")
        compose.onNodeWithContentDescription("更多连接操作").performClick()
        compose.onNodeWithText("断开筛选结果").assertIsNotEnabled()
        assertNull(actions.closing)
    }

    @Test fun batchConfirmationNeverFollowsReusedIdsOrNewArrivals() {
        val original = connectionSample()
        val data = mutableStateOf(sample.copy(connections = original))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("连接").performClick()
        compose.onNodeWithContentDescription("更多连接操作").performClick()
        compose.onNodeWithText("断开筛选结果").performClick()
        compose.onNodeWithText("断开 2 条连接？").assertIsDisplayed()
        val first = original.active.first()
        val fresh = listOf(first.copy(downRate = 4096), first.copy(target = ConnectionTarget("two")),
            first.copy(target = ConnectionTarget("new")))
        compose.runOnIdle { data.value = sample.copy(connections = original.copy(active = fresh)) }
        compose.onNodeWithText("断开 1 条连接？").assertIsDisplayed()
        compose.onNodeWithText("确认断开").performClick()
        assertEquals(setOf("one"), actions.closing)
    }

    @Test @Config(qualifiers = "zh-rCN-w960dp-h800dp-land-mdpi")
    fun wideConnectionsUseTheSameCardsAndDetail() {
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(sample.copy(connections = connectionSample()), actions) } }
        compose.onNodeWithText("连接").performClick()
        compose.onNodeWithText("主机 ↑").assertDoesNotExist()
        compose.onNodeWithContentDescription("断开 api.example.org:443").assertIsDisplayed()
        preview("connections-wide-dark")
        // In the trailing column, below the button, a touch belongs to the full detail row.
        compose.onNodeWithText("api.example.org:443").performTouchInput {
            click(center.copy(x = width - 12.dp.toPx(), y = height - 12.dp.toPx()))
        }
        compose.onNodeWithText("确认断开").assertDoesNotExist()
        compose.onNodeWithText("连接 ID").assertIsDisplayed()
        compose.onNodeWithText("数据").performClick()
        compose.onNodeWithText("metadata", substring = true).assertExists()
        compose.onNode(hasText("代理链") and hasAnySibling(hasText("数据"))).performClick()
        compose.onNodeWithText("在代理页查看策略组").performClick()
        compose.onNodeWithText("默认线路").assertValueEquals("已展开")
        assertNull(actions.chosen)
        assertTrue(actions.proxyTargets.isEmpty())
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-xhdpi")
    fun narrowLogPageKeepsAllActionsAndHandlesDuplicateTimestamps() {
        val repeated = LogEntry("warn", "同一时刻", 1000)
        val data = sample.copy(logs = listOf(repeated, LogEntry("warn", "同一时刻", 1000), LogEntry("panic", "故障", 1000)))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("日志").performScrollTo().performClick()
        compose.onNodeWithText("导出日志").assertDoesNotExist()
        compose.onNodeWithText("原始视图").assertDoesNotExist()
        preview("logs-compact", detail = true)
        selectStreamFilter("全部", "警告")
        compose.onAllNodesWithText("同一时刻").assertCountEquals(2)
        selectStreamFilter("警告", "错误")
        compose.onNodeWithText("故障").assertIsDisplayed()
        compose.onNodeWithText("同一时刻").assertDoesNotExist()
        captureWindow("logs-filtered")
        selectStreamFilter("错误", "全部")
        compose.onAllNodesWithText("同一时刻").assertCountEquals(2)
    }

    @Test fun interruptedLogsRequireExplicitReconnectEvenWhenReenteringThePage() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(logError = "数据流已结束"), actions) } }
        compose.onNodeWithText("设置").performClick()
        repeat(2) { index ->
            compose.onNodeWithText("日志").performScrollTo().performClick()
            compose.onNodeWithContentDescription("重连日志").assertIsDisplayed()
            assertNull(actions.feed)
            if (index == 0) compose.onNodeWithContentDescription("返回").performClick()
        }
        compose.onNodeWithContentDescription("重连日志").performClick()
        assertEquals(Feed.LOGS, actions.feed)
    }

    @Test fun logLongPressAndRawSelectionKeepTheDisplayedSnapshot() {
        val data = mutableStateOf(sample)
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("日志").performScrollTo().performClick()
        val clipboard = checkNotNull(compose.activity.getSystemService(android.content.ClipboardManager::class.java))
        compose.onNodeWithText("示例线路暂不可用").performTouchInput { longClick() }
        compose.runOnIdle {
            val clip = checkNotNull(clipboard.primaryClip)
            assertTrue(clip.getItemAt(0).text.endsWith("[WARNING] 示例线路暂不可用"))
            assertTrue(clip.description.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true)
        }
        compose.onNodeWithContentDescription("更多日志操作").performClick()
        compose.onNodeWithText("导出日志").assertIsEnabled()
        compose.onNodeWithText("清空日志").assertIsEnabled()
        compose.onNodeWithText("原始视图").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.runOnIdle { data.value = sample.copy(logs = listOf(LogEntry("info", "新记录", 9000))) }
        compose.onNodeWithTag("raw-logs").assert(hasText("正在检查网络状态", substring = true))
            .assert(hasText("示例线路暂不可用", substring = true))
        preview("logs-raw-dark", detail = true)
        compose.onNodeWithContentDescription("更多日志操作").performClick()
        compose.onNodeWithText("原始视图").assertIsSelected()
        compose.onNodeWithText("复制筛选结果").performClick()
        compose.runOnIdle { assertEquals(3, clipboard.primaryClip!!.getItemAt(0).text.lines().size) }
        compose.onNodeWithContentDescription("更多日志操作").performClick()
        compose.onNodeWithText("原始视图").performClick()
        compose.onNodeWithText("新记录").assertIsDisplayed()
        selectStreamFilter("全部", "错误")
        compose.onNodeWithContentDescription("更多日志操作").performClick()
        compose.onNodeWithText("导出日志").assertIsNotEnabled()
        compose.onNodeWithText("复制筛选结果").assertIsNotEnabled()
    }

    private fun openSubscriptions() {
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("订阅").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("subscriptions").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
    }

    private fun openOverviewSettings() {
        compose.onNodeWithContentDescription("概览设置").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithTag("overview-settings").assertIsDisplayed()
    }

    private fun dismissSheet() {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
    }

    @Test fun overviewShowsReadOnlyHistoryAndFollowsTheOrderChosenInSheet() {
        compose.setContent { ProxyLinkTheme(light) {
            val (sort, descending) = actions.sorting.value
            DashboardScreen(sample.copy(history = sample.history.copy(sort = sort, descending = descending)), actions)
        } }
        compose.onNodeWithTag("overview").performScrollToIndex(2)
        compose.onNodeWithText("连接统计").assertIsDisplayed()
        compose.onNodeWithText("67.9 MB").assertIsDisplayed()
        compose.onNodeWithText("下载 64.1 MB · 上传 3.82 MB").assertIsDisplayed()
        compose.onNodeWithText("98").assertIsDisplayed()
        compose.onNodeWithText("来源 IP · 2 项").assertIsDisplayed()
        compose.onNodeWithText("65 次连接").assertIsDisplayed()
        compose.onNodeWithText("33 次连接").assertIsDisplayed()
        compose.onNodeWithText("统计分组").assertDoesNotExist()
        compose.onNodeWithText("自动清理").assertDoesNotExist()
        val first = compose.onNodeWithText("192.0.2.7").assertIsDisplayed()
        val second = compose.onNodeWithText("192.0.2.8").assertIsDisplayed()
        assertTrue(first.getUnclippedBoundsInRoot().top < second.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("清空").assertDoesNotExist()
        compose.onNodeWithText("清空连接统计").assertDoesNotExist()
        compose.onNodeWithText("排序方式").assertDoesNotExist()
        compose.onNodeWithContentDescription("排序方式").assertDoesNotExist()
        compose.onNodeWithContentDescription("切换为升序").assertDoesNotExist()
        preview("overview-history")
        openOverviewSettings()
        compose.onNodeWithText("排序方式").performClick()
        compose.onNode(hasText("下载") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("上传").performClick()
        compose.onNodeWithText("排序方向").performClick()
        compose.onNode(hasText("降序") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("升序").performClick()
        compose.waitForIdle()
        assertEquals(HistorySort.UPLOAD to false, actions.sorting.value)
        assertEquals(0, actions.clearCount)
        dismissSheet()
        compose.onNodeWithTag("overview-settings").assertDoesNotExist()
        compose.onNodeWithTag("overview").performScrollToIndex(2)
        assertTrue(second.getUnclippedBoundsInRoot().top < first.getUnclippedBoundsInRoot().top)
    }

    @Test fun overviewSheetCanRecoverUnreadableHistoryButCannotClearAnEmptyArchive() {
        val data = mutableStateOf(sample.copy(history = HistoryView()))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        openOverviewSettings()
        val clear = compose.onNodeWithText("清空连接统计")
        clear.assertIsNotEnabled()
        compose.runOnIdle { data.value = data.value.copy(historyUnreadable = true, historyError = "历史读取失败") }
        compose.onNode(hasText("历史读取失败") and hasAnyAncestor(hasTestTag("overview-settings"))).assertIsDisplayed()
        clear.assertIsEnabled().performClick()
        compose.onNodeWithText("确认清空").performClick()
        compose.waitForIdle()
        assertEquals(1, actions.clearCount)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-xhdpi")
    fun compactStatisticsScrollWithTheOverviewAndKeepAllCounters() {
        val rows = (1..64).associate { "分组 $it" to Totals(it.toLong(), 100L, 1000L * it) }
        val data = sample.copy(history = sample.history.copy(dimension = Dimension.GROUP, rows = rows))
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(data, actions) } }
        val overview = compose.onNodeWithTag("overview")
        overview.performScrollToIndex(2)
        compose.onNodeWithText("策略组 · 64 项").assertIsDisplayed()
        compose.onNodeWithText("分组 64").assertIsDisplayed()
        compose.onNodeWithText("64 次连接", substring = true).assertIsDisplayed()
        compose.onNodeWithText("分组 1").assertDoesNotExist()
        preview("overview-history-compact")
        overview.performScrollToIndex(3 + rows.size - 1)
        compose.onNodeWithText("分组 1").assertIsDisplayed()
        compose.onNodeWithText("下载 1 kB · 上传 100 B", substring = true).assertIsDisplayed()
    }

    @Test fun overviewSettingsConfigureGroupingAndCleanupAndRequireConfirmationToClear() {
        val data = mutableStateOf(sample)
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        openOverviewSettings()
        val inSheet = hasAnyAncestor(hasTestTag("overview-settings"))
        compose.onNode(hasText("连接统计") and inSheet).assertIsDisplayed()
        compose.onNode(hasText("来源 IP · 2 项") and inSheet).assertDoesNotExist()
        compose.onNodeWithText("清空连接统计").assertIsEnabled()
        assertEquals(Feed.OVERVIEW, actions.feed)
        assertTrue(actions.tracking)
        captureWindow("overview-settings", sheet = true)
        compose.onNodeWithText("清空连接统计").performClick()
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, actions.clearCount)
        compose.onNodeWithText("清空连接统计").performClick()
        compose.onNodeWithText("确认清空").performClick()
        compose.waitForIdle()
        assertEquals(1, actions.clearCount)
        compose.onNodeWithText("统计分组").performClick()
        compose.onNode(hasText("来源 IP") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("策略组").performClick()
        compose.waitForIdle()
        assertEquals(Dimension.GROUP, actions.dimension)
        compose.runOnIdle {
            data.value = sample.copy(history = sample.history.copy(dimension = actions.dimension,
                rows = mapOf("默认线路" to Totals(65, 2843601L, 35710032L))))
        }
        compose.onNodeWithText("自动清理").performClick()
        compose.onNodeWithText("每季度").performClick()
        compose.waitForIdle()
        assertEquals(Cleanup.QUARTER, actions.cleanup)
        assertEquals(Dimension.GROUP, actions.dimension)
        assertEquals(1, actions.clearCount)
        dismissSheet()
        compose.onNodeWithTag("overview-settings").assertDoesNotExist()
        assertEquals(listOf(true), actions.networkLifecycle)
        assertEquals(Feed.OVERVIEW, actions.feed)
        compose.onNodeWithTag("overview").performScrollToIndex(2)
        compose.onNodeWithText("策略组 · 1 项").assertIsDisplayed()
        compose.onNodeWithText("65 次连接").assertIsDisplayed()
        compose.onNodeWithText("默认线路").assertIsDisplayed()
    }

    @Test fun sharedTrafficPlotFreezesBothRatesAndResumesAtTheLatestSample() {
        val samples = List(61) { Traffic(it * 1000L, it * 2000L, null, null) }
        val data = mutableStateOf(sample.copy(traffic = samples))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        val plot = compose.onNodeWithContentDescription("查看过去一分钟的速率")
        compose.onNodeWithText("120 kB/s").assertIsDisplayed()
        compose.onNodeWithText("60 kB/s").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停曲线").performClick()
        compose.onNodeWithText("已暂停").assertIsDisplayed()
        compose.runOnIdle { data.value = sample.copy(traffic = samples + Traffic(123000, 456000, null, null)) }
        plot.performTouchInput { down(center.copy(x = center.x * .5f)) }
        compose.onNodeWithText("45 秒前").assertIsDisplayed()
        compose.onNodeWithText("30 kB/s").assertIsDisplayed()
        compose.onNodeWithText("15 kB/s").assertIsDisplayed()
        plot.performTouchInput { moveTo(center.copy(x = center.x * 1.5f)) }
        compose.onNodeWithText("15 秒前").assertIsDisplayed()
        compose.onNodeWithText("90 kB/s").assertIsDisplayed()
        preview("overview-inspect")
        plot.performTouchInput { up() }
        compose.onNodeWithText("120 kB/s").assertIsDisplayed()
        compose.onNodeWithContentDescription("继续曲线").performClick()
        compose.onNodeWithText("456 kB/s").assertIsDisplayed()
        compose.onNodeWithText("123 kB/s").assertIsDisplayed()
        assertTrue(actions.tracking)
        assertEquals(Feed.OVERVIEW, actions.feed)
        compose.runOnIdle { data.value = data.value.copy(traffic = emptyList(), trafficError = "测试中断") }
        compose.onNodeWithText("流量已中断").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停曲线").assertIsNotEnabled()
        plot.assertDoesNotExist()
    }

    @Test fun overviewShowsNetworkChecksWithoutProxyShortcuts() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        val list = compose.onNodeWithTag("overview")
        compose.onNodeWithText("实时流量").assertIsDisplayed()
        compose.onNodeWithText("近 60 秒").assertIsDisplayed()
        compose.onNodeWithText("累计 4.57 GB").assertIsDisplayed()
        compose.onNodeWithText("累计 123 MB").assertIsDisplayed()
        val connections = compose.onNodeWithText("活动连接").assertHasNoClickAction().getUnclippedBoundsInRoot()
        val memory = compose.onNodeWithText("内存占用").getUnclippedBoundsInRoot()
        assertEquals(connections.top, memory.top)
        compose.onNodeWithText("未检测").assertIsDisplayed()
        compose.onNodeWithText("Cloudflare").assertIsDisplayed()
        compose.onNodeWithText("快捷切换").assertDoesNotExist()
        compose.onNodeWithText("全部代理").assertDoesNotExist()
        compose.onNodeWithText("默认线路").assertDoesNotExist()
        list.performScrollToIndex(1)
        compose.onNodeWithText("网络布局").assertDoesNotExist()
        compose.onNodeWithText("机场订阅用量").assertDoesNotExist()
        compose.onNodeWithContentDescription("流量使用进度").assertDoesNotExist()
        compose.onNodeWithText("公共出口").assertDoesNotExist()
        compose.onNodeWithText("IP").assertIsDisplayed()
        compose.onNodeWithText("延迟").assertIsDisplayed()
        compose.onNodeWithText("检测延迟").assertDoesNotExist()
        compose.onNodeWithText("按需检测").assertDoesNotExist()
        compose.onNodeWithText("第三方", substring = true).assertDoesNotExist()
        val measure = compose.onNodeWithContentDescription("检测延迟")
        measure.assertIsDisplayed().assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        assertNull(actions.probe)
        preview("overview-network")
        measure.performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(NetworkRequest.Measure, actions.probe)
        compose.onNodeWithContentDescription("查询出口").assertTouchWidthIsEqualTo(48.dp)
            .assertTouchHeightIsEqualTo(48.dp).performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(NetworkRequest.Lookup, actions.probe)
        compose.onNodeWithText("IP.SB").performScrollTo().performClick()
        compose.onNode(hasText("IP.SB") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("IPWhois").performClick()
        compose.waitForIdle()
        assertEquals(NetworkRequest.Select(1, ExitApi.IPWHOIS), actions.probe)
        assertNull(actions.chosen)
        assertEquals(Feed.OVERVIEW, actions.feed)
    }

    @Test fun selectingTheCurrentExitApiClosesTheMenuWithoutRequesting() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample, actions) } }
        compose.onNodeWithTag("overview").performScrollToIndex(1)
        val row = compose.onNodeWithText("IPIP.net")
        row.performScrollTo().assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        val current = compose.onNode(hasText("IPIP.net") and isSelected())
        current.assertIsDisplayed()
        val item = current.fetchSemanticsNode()
        with(item.layoutInfo.density) {
            assertTrue(item.touchBoundsInRoot.height >= 48.dp.toPx())
            assertTrue(item.touchBoundsInRoot.width >= 48.dp.toPx())
        }
        assertNull(actions.probe)
        current.performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        assertNull(actions.probe)
    }

    @Test fun latencyBarsGrowAndRescaleWhenPeakChanges() {
        val peak = mutableIntStateOf(100)
        lateinit var height: State<Float>
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent { ProxyLinkTheme(light) {
                height = animatedLatencyBar(100, peak.intValue)
            } }
            compose.mainClock.advanceTimeBy(48)
            assertTrue(height.value > 0f && height.value < 1f)
            compose.mainClock.advanceTimeBy(1000)
            assertEquals(1f, height.value, .001f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle { peak.intValue = 200 }
        compose.runOnIdle { assertEquals(.5f, height.value, .001f) }
    }

    @Test fun returningToOverviewRetainsLatencyAndMaskedAddresses() {
        val data = mutableStateOf(sample.copy(network = measured))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        val list = compose.onNodeWithTag("overview")
        list.performScrollToIndex(1)
        val baidu = compose.onNodeWithText("Baidu").getUnclippedBoundsInRoot()
        val cloudflare = compose.onNodeWithText("Cloudflare").getUnclippedBoundsInRoot()
        val github = compose.onNodeWithText("GitHub").getUnclippedBoundsInRoot()
        assertTrue(baidu.right <= cloudflare.left && baidu.bottom <= github.top)
        assertEquals(baidu.left, github.left)
        val maximum = compose.onNodeWithText("Max 200 ms")
        val minimum = compose.onNodeWithText("Min 47 ms")
        val average = compose.onNodeWithText("124 ms")
        val maxBounds = maximum.assertIsDisplayed().getUnclippedBoundsInRoot()
        val minBounds = minimum.assertIsDisplayed().getUnclippedBoundsInRoot()
        val avgBounds = average.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(maxBounds.bottom <= minBounds.top)
        assertEquals(maxBounds.left, minBounds.left)
        assertTrue(maxBounds.right <= avgBounds.left && minBounds.right <= avgBounds.left)
        compose.onNodeWithText("平均值").assertDoesNotExist()
        compose.onNodeWithText("已检测", substring = true).assertDoesNotExist()
        compose.onNodeWithText("10/10", substring = true).assertDoesNotExist()
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        assertEquals(0, actions.networkStops)
        compose.onNodeWithText("概览").performClick()
        list.performScrollToIndex(1)
        compose.onNodeWithText("查看 IP").assertIsDisplayed()
        compose.onNodeWithText("新加坡").assertIsDisplayed()
        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("***.***.***.***").assertIsDisplayed()
        compose.onNodeWithText("2001:db8:****:****").assertIsDisplayed()
        for (target in LatencyTarget.entries) {
            compose.onNodeWithText(target.title).assertIsDisplayed()
            compose.onNode(hasText(target.title) and hasClickAction()).assertDoesNotExist()
        }
        maximum.assertIsDisplayed()
        minimum.assertIsDisplayed()
        average.assertIsDisplayed()
        assertEquals(listOf(true, false, true), actions.networkLifecycle)
        assertNull(actions.probe)
        compose.onNodeWithContentDescription("检测延迟").assertIsEnabled().performClick()
        assertEquals(NetworkRequest.Measure, actions.probe)
        compose.runOnIdle { data.value = sample.copy(network = measured.copy(samples = emptyMap(), measuring = true)) }
        maximum.assertDoesNotExist()
        minimum.assertDoesNotExist()
        average.assertDoesNotExist()
        compose.onAllNodesWithText("—").assertCountEquals(LatencyTarget.entries.size)
        compose.onNodeWithContentDescription("检测延迟").assertIsNotEnabled()
    }

    @Test fun revealingAnAddressOmitsCityAndProviderAndOtherTabsStillStopBackgroundWork() {
        val visible = mutableStateOf(true)
        val data = sample.copy(network = measured.copy(reveal = true))
        compose.setContent { if (visible.value) ProxyLinkTheme(light) { DashboardScreen(data, actions) } }
        compose.onNodeWithTag("overview").performScrollToIndex(1)
        compose.onNodeWithText("隐藏 IP").assertIsDisplayed()
        compose.onNodeWithText("192.0.2.1").assertIsDisplayed()
        compose.onNodeWithText("新加坡").assertIsDisplayed()
        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("示例城市", substring = true).assertDoesNotExist()
        compose.onNodeWithText("示例机构", substring = true).assertDoesNotExist()
        compose.onNodeWithText("设置").performClick()
        compose.waitForIdle()
        assertEquals(0, actions.networkStops)
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        assertEquals(1, actions.networkStops)
    }

    @Test fun multiProviderSummaryIsOnlyOnSubscriptionsAndExitsRemainMasked() {
        val data = sample.copy(network = measured, subscriptions = sample.subscriptions.orEmpty() +
            ProxyProvider("示例订阅 2", "HTTP", SubscriptionUsage(75L shl 30, 100L shl 30),
                updatedAt = System.currentTimeMillis() / 1_000 - 330, expire = 0L, updateKey = "source-2"))
        compose.setContent { ProxyLinkTheme(dark) { DashboardScreen(data, actions) } }
        val list = compose.onNodeWithTag("overview")
        list.performScrollToIndex(1)
        compose.onNodeWithText("机场订阅用量").assertDoesNotExist()
        compose.onNodeWithText("已知额度合计").assertDoesNotExist()
        compose.onNodeWithContentDescription("流量使用进度").assertDoesNotExist()
        compose.onNodeWithText("示例订阅").assertDoesNotExist()
        compose.onNodeWithText("示例订阅 2").assertDoesNotExist()
        compose.onNodeWithText("新加坡").assertIsDisplayed()
        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("出口 1", substring = true).assertDoesNotExist()
        compose.onNodeWithText("出口 2", substring = true).assertDoesNotExist()
        compose.onNodeWithText("示例机构", substring = true).assertDoesNotExist()
        compose.onNodeWithText("示例城市", substring = true).assertDoesNotExist()
        compose.onNodeWithText("192.0.2.1", substring = true).assertDoesNotExist()
        compose.onNodeWithText("2001:db8:****:****", substring = true).assertExists()
        preview("overview-network-dark")
        assertNull(actions.probe)
        compose.onNodeWithContentDescription("停止并清除").assertDoesNotExist()
        compose.onNodeWithText("查看 IP").performClick()
        compose.waitForIdle()
        assertEquals(NetworkRequest.ToggleVisibility, actions.probe)
        openSubscriptions()
        compose.onNodeWithText("示例订阅").assertIsDisplayed()
        compose.onNodeWithText("示例订阅 2").assertIsDisplayed()
        compose.onNodeWithText("到期时间：不限时").assertIsDisplayed()
        preview("subscriptions-dark", detail = true)
        compose.onNodeWithTag("subscriptions").performScrollToIndex(2)
        compose.onNodeWithText("已知额度合计").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(.585f, 0f..1f))).assertIsDisplayed()
            .assert(hasStateDescription("已用 117 GiB / 200 GiB（58.5%），剩余 83 GiB"))
        val summary = compose.onNodeWithText("已知额度合计").getUnclippedBoundsInRoot()
        val total = compose.onNodeWithText("58.5%").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(summary.right < total.left && total.top < summary.bottom && total.bottom > summary.top)
        compose.onNodeWithText("GiB", substring = true).assertDoesNotExist()
    }

    @Test fun subscriptionsFormOneStaticGroupWithoutIncludingTheSummary() {
        val first = sample.subscriptions!!.single()
        val providers = listOf(first,
            first.copy(name = "备用订阅", usage = SubscriptionUsage(76L shl 30, 100L shl 30),
                expire = 0L, updateKey = "source-2"),
            ProxyProvider("本地配置", "File", updatedAt = first.updatedAt, updateKey = "local"))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(subscriptions = providers), actions) } }
        openSubscriptions()
        val list = compose.onNodeWithTag("subscriptions").getUnclippedBoundsInRoot()
        val cards = compose.onAllNodesWithTag("subscription-card").assertCountEquals(3)
        compose.onAllNodes(hasTestTag("subscription-card") and hasClickAction()).assertCountEquals(0)
        val rows = providers.indices.map { cards[it].getUnclippedBoundsInRoot() }
        assertEquals(8.dp, rows.first().top - list.top)
        for (row in rows) {
            assertEquals(16.dp, row.left - list.left)
            assertEquals(16.dp, list.right - row.right)
        }
        for ((above, below) in rows.zipWithNext()) assertEquals(2.dp, below.top - above.bottom)
        val summary = compose.onNodeWithText("已知额度合计").getUnclippedBoundsInRoot()
        assertTrue(summary.top - rows.last().bottom >= 16.dp)
        preview("subscriptions-grouped", detail = true)
    }

    @Test fun subscriptionUpdateRequiresConfirmationAndTargetsOnlyTheChosenCard() {
        val first = sample.subscriptions!!.single()
        val other = ProxyProvider("另一订阅", "File", updateKey = "source-2")
        val data = mutableStateOf(sample.copy(subscriptions = listOf(first, other, ProxyProvider("内联", "Inline"))))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        openSubscriptions()
        compose.onNodeWithContentDescription("更新订阅 内联").assertDoesNotExist()
        val button = compose.onNodeWithContentDescription("更新订阅 另一订阅")
        button.performClick()
        compose.onNodeWithText("取消").performClick()
        assertTrue(actions.subscriptionUpdates.isEmpty())
        button.performClick()
        compose.onNodeWithText("确认更新").performClick()
        assertEquals(listOf(other), actions.subscriptionUpdates)
        data.value = data.value.copy(busy = true, updatingProvider = other.updateKey)
        compose.onNodeWithContentDescription("更新订阅 示例订阅").assertIsNotEnabled()
        compose.onNodeWithContentDescription("正在更新订阅 另一订阅").assertIsDisplayed()
        button.assertDoesNotExist()
        assertNull(actions.update)
    }

    @Test fun subscriptionFeedbackFollowsThemeWhileTheMessageIsVisible() {
        val data = mutableStateOf(sample.copy(appearance = dark))
        var expected = 0
        compose.setContent {
            ProxyLinkTheme(data.value.appearance) {
                expected = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb()
                DashboardScreen(data.value, actions)
            }
        }
        openSubscriptions()
        compose.onNodeWithContentDescription("更新订阅 示例订阅").performClick()
        compose.onNodeWithText("确认更新").performClick()
        assertEquals(sample.subscriptions, actions.subscriptionUpdates)
        compose.runOnIdle { data.value = data.value.copy(message = "订阅已更新") }
        fun checkBar(name: String) {
            val text = compose.onNodeWithText("订阅已更新").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val image = preview(name, detail = true)
            // The right half of this short message has only the snackbar background.
            assertEquals(expected, image.getPixel(image.width * 3 / 4, text.center.y.toInt()))
        }
        checkBar("subscriptions-feedback-dark")
        val night = expected
        compose.runOnIdle { data.value = data.value.copy(appearance = light) }
        checkBar("subscriptions-feedback-light")
        assertNotEquals(night, expected)
    }

    @Test fun subscriptionUpdateAgeUsesWholeMinutesHoursAndDays() {
        val now = 1_800_000_000L
        assertNull(relativeUpdateTime(now + 1, now))
        assertEquals("刚刚", relativeUpdateTime(now - 59, now))
        assertEquals("1 分钟前", relativeUpdateTime(now - 60, now))
        assertEquals("59 分钟前", relativeUpdateTime(now - 3_599, now))
        assertEquals("1 小时前", relativeUpdateTime(now - 3_600, now))
        assertEquals("23 小时前", relativeUpdateTime(now - 86_399, now))
        assertEquals("1 天前", relativeUpdateTime(now - 86_400, now))
    }

    @Test fun subscriptionProgressSkipsMissingLimitsAndCapsOnlyTheBarOnOverrun() {
        val cards = listOf(ProxyProvider("本地示例"),
            ProxyProvider("无总量", usage = SubscriptionUsage(9, null)),
            ProxyProvider("超额", usage = SubscriptionUsage(9, 8)))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(subscriptions = cards), actions) } }
        openSubscriptions()
        compose.onNodeWithText("本地示例").assertIsDisplayed()
        compose.onNodeWithText("无总量").assertIsDisplayed()
        compose.onNodeWithText("112.5%").assertIsDisplayed()
        compose.onNodeWithText("未提供额度信息").assertDoesNotExist()
        compose.onNodeWithText("已用流量", substring = true).assertDoesNotExist()
        compose.onNodeWithText("更新于", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("流量使用进度").assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(1f, 0f..1f))
            .assert(hasStateDescription("已用 9 B / 8 B（112.5%），剩余 0 B"))
    }

    @Test fun rulePageStartsReadOnlyAndChangesOnlyTheDraftUntilSave() {
        val live = listOf(RunningRule("DomainSuffix", "example.org", "DIRECT", false),
            RunningRule("DstPort", "853", "REJECT", true), RunningRule("Match", "", "代理设置", false))
        val lines = listOf("DOMAIN-SUFFIX,example.org,DIRECT", "DST-PORT,853,REJECT", "MATCH,代理设置")
        val initial = RuleDraft(RuleFile("rev", lines), lines.mapIndexed { i, line -> DraftRule(i, line, i == 1) })
        val data = mutableStateOf(sample.copy(rules = RulePageState(live)))
        var saves = 0
        var opens = 0
        actions.onRule = { action ->
            val page = checkNotNull(data.value.rules)
            when (action) {
                RuleAction.Open -> opens++
                RuleAction.Leave -> Unit
                RuleAction.Save -> saves++
                RuleAction.Edit -> data.value = data.value.copy(rules = page.copy(draft = initial))
                RuleAction.Cancel -> data.value = data.value.copy(rules = page.copy(draft = null))
                else -> data.value = data.value.copy(rules = page.copy(draft = page.draft!!.update(action)))
            }
        }
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("规则").performClick()
        compose.onNodeWithText("example.org").assertIsDisplayed()
        assertEquals(1, opens)
        compose.onNodeWithText("编辑").assertIsNotEnabled()
        compose.onNodeWithContentDescription("保存并应用").assertDoesNotExist()
        compose.runOnIdle { data.value = data.value.copy(hasSu = true) }
        captureWindow("settings-rules")
        compose.onNodeWithText("编辑").performClick()
        val save = compose.onNodeWithContentDescription("保存并应用")
        save.assertIsNotEnabled()
        compose.onNodeWithText(lines[1]).assertIsOff().performClick()
        compose.onNodeWithText(lines[1]).assertIsOn()
        compose.onNodeWithContentDescription("规则 1 排序和删除").assertTouchWidthIsEqualTo(48.dp).performClick()
        compose.onNodeWithText("上移").assertIsNotEnabled()
        compose.onNodeWithText("下移").performClick()
        compose.onNode(hasText("规则 1") and hasText(lines[1])).assertExists()
        compose.onNodeWithContentDescription("规则 1 排序和删除").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText(lines[1]).assertDoesNotExist()
        compose.onNodeWithContentDescription("添加规则").performClick()
        val input = compose.onNodeWithTag("rule-input")
        input.performTextInput("DOMAIN")
        compose.onNodeWithText("加入草稿").assertIsNotEnabled()
        input.performTextReplacement("DOMAIN,example.net,REJECT")
        compose.onNodeWithText("加入草稿").performClick()
        compose.onNodeWithText("DOMAIN,example.net,REJECT").assertIsDisplayed()
        captureWindow("settings-rule-editor")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("继续编辑").performClick()
        assertEquals(0, saves)
        save.assertIsEnabled().performClick()
        assertEquals(1, saves)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("放弃修改").performClick()
        compose.onNodeWithText("example.org").assertIsDisplayed()
    }

    @Test fun draggingRuleHandleMovesTheDraftWithoutTogglingIt() {
        val lines = listOf("DST-PORT,80,DIRECT", "DST-PORT,81,DIRECT", "MATCH,DIRECT")
        val live = lines.map { RunningRule("Rule", it, "DIRECT", false) }
        val original = RuleDraft(RuleFile("rev", lines), lines.mapIndexed { i, line -> DraftRule(i, line, false) })
        val draft = mutableStateOf(original)
        val events = mutableListOf<RuleAction>()
        actions.onRule = { action -> events += action; draft.value = draft.value.update(action) }
        compose.setContent { ProxyLinkTheme(dark) {
            DashboardScreen(sample.copy(hasSu = true, rules = RulePageState(live, draft.value)), actions)
        } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("规则").performClick()
        val first = compose.onNodeWithContentDescription("规则 1 排序和删除")
        val second = compose.onNodeWithContentDescription("规则 2 排序和删除")
        val distance = second.getUnclippedBoundsInRoot().top - first.getUnclippedBoundsInRoot().top
        first.performTouchInput { swipe(center, center.copy(y = center.y + distance.toPx() + 12.dp.toPx()), 360) }
        compose.runOnIdle {
            assertEquals(events.toString(), listOf(1, 0, 2), draft.value.rows.map { it.id })
            assertTrue(draft.value.rows.none { it.disabled })
        }
    }

    @Test fun hotspotFormValidatesNetworkAndOffersExplicitReset() {
        val state = mutableStateOf(sample.copy(hotspot = HotspotState("10.191.92.0/24")))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(state.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("LSP Hook").performScrollTo().performClick()
        compose.onNodeWithText("首次启用").assertIsDisplayed()
        preview("settings-hotspot", detail = true)
        val field = compose.onNodeWithTag("hotspot-subnet")
        field.assert(hasText("10.191.92.0/24")).performTextReplacement("192.168.1.1/24")
        val save = compose.onNodeWithText("保存网段")
        save.assertIsNotEnabled()
        compose.onNodeWithText("主机位须为 0", substring = true).assertIsDisplayed()
        field.performTextReplacement("192.168.1.0/24")
        compose.onNodeWithText("网关预览：192.168.1.1").assertIsDisplayed()
        compose.onNodeWithText("10.191.92.0/24").assertIsDisplayed()
        save.assertIsEnabled().performClick()
        assertEquals("192.168.1.0/24", actions.savedSubnet)
        compose.runOnIdle { state.value = state.value.copy(hotspot = state.value.hotspot.copy(
            failed = true, message = "网段保存失败，请重试")) }
        compose.onNodeWithText("网段保存失败，请重试").assertIsDisplayed()
        field.assert(hasText("192.168.1.0/24"))
        compose.onNodeWithText("恢复系统默认").performClick()
        assertEquals("", actions.savedSubnet)
        field.assert(hasText("192.168.1.0/24"))
        compose.runOnIdle { state.value = state.value.copy(hotspot = HotspotState()) }
        compose.onNodeWithText("系统分配").assertIsDisplayed()
        save.assertIsNotEnabled()
        compose.onNodeWithText("恢复系统默认").assertIsNotEnabled()
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-port-xhdpi")
    fun hotspotActionsRemainReachableWithLargeTextAndPendingSync() {
        val state = HotspotState("192.168.255.252/30", message = "已保存到本机，尚未同步到 LSP。")
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ProxyLinkTheme(dark) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        HotspotPage(state, rememberLazyListState(), actions::saveHotspot)
                    }
                }
            }
        }
        compose.onNodeWithText(state.message).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(state.subnet) and !hasSetTextAction())
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().hasVisualOverflow)
        val save = compose.onNodeWithText("保存网段").performScrollTo().assertIsDisplayed()
        save.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("网关预览：192.168.255.253").assertIsDisplayed()
        captureWindow("settings-hotspot-large-dark")
        compose.onNodeWithText("恢复系统默认").performScrollTo().assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("更改网段后"))
        compose.onNodeWithText("更改网段后").assertIsDisplayed()
        assertNull(actions.savedSubnet)
    }

    @Test fun offlineModuleEditorAndIncomingLinksRequireConfirmationAndPreauthorization() {
        val data = mutableStateOf(Dashboard(hasSu = true))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        openSubscriptions()
        compose.onNodeWithContentDescription("添加订阅").assertIsEnabled().performClick()
        assertEquals(SubscriptionDraft(), actions.opened)
        val incoming = SubscriptionDraft("示例", "https://example.invalid/test", external = true)
        compose.runOnIdle { data.value = Dashboard(editor = incoming) }
        compose.onNodeWithText("导入订阅").assertIsDisplayed()
        compose.onNodeWithTag("subscriptions").assertDoesNotExist()
        compose.onNodeWithTag("subscription-name").assert(hasText("示例")).assertIsNotEnabled()
        val save = compose.onNodeWithContentDescription("保存")
        save.assertIsNotEnabled()
        compose.runOnIdle { data.value = data.value.copy(hasSu = true) }
        save.assertIsEnabled().performClick()
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, actions.additions)
        save.performClick()
        compose.onNodeWithText("确认添加").performClick()
        assertEquals(1, actions.additions)
        compose.runOnIdle { data.value = data.value.copy(editor = incoming.copy(saving = true)) }
        save.assertIsNotEnabled()
    }

    @Test fun restartIsSeparateFromConnectionSettingsAndNeedsConfirmation() {
        val data = mutableStateOf(sample)
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("在线更新").performClick()
        val restart = compose.onNodeWithText("重启后端")
        restart.assertIsEnabled().performClick()
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, actions.restarts)
        restart.performClick()
        compose.onNodeWithText("确认重启").performClick()
        assertEquals(1, actions.restarts)
        compose.runOnIdle { data.value = sample.copy(version = null, busy = true, restarting = true) }
        restart.assertIsNotEnabled()
        compose.onNodeWithText("正在等待后端恢复…").assertIsDisplayed()
        compose.runOnIdle { data.value = sample.copy(backend = Backend(type = BackendType.SING_BOX)) }
        restart.assertDoesNotExist()
    }

    @Test fun subscriptionFabShrinksOnScrollAndReexpandsAtTheTop() {
        val cards = List(8) { index ->
            if (index == 0) ProxyProvider("本地示例", "File", updateKey = "file")
            else sample.subscriptions!!.single().copy(name = "订阅 $index", updateKey = "provider-$index")
        }
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(subscriptions = cards), actions) } }
        compose.onNodeWithContentDescription("添加订阅").assertDoesNotExist()
        openSubscriptions()
        compose.onNodeWithText("本地示例").assertIsDisplayed()
        compose.onNodeWithText("FILE").assertIsDisplayed()
        val list = compose.onNodeWithTag("subscriptions")
        val button = compose.onNodeWithContentDescription("添加订阅")
        val expanded = button.assertIsNotEnabled().getUnclippedBoundsInRoot()
        list.performScrollToIndex(4)
        compose.waitForIdle()
        val collapsed = button.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(collapsed.right - collapsed.left < expanded.right - expanded.left)
        assertEquals(collapsed.bottom - collapsed.top, collapsed.right - collapsed.left)
        preview("subscriptions-scrolled", detail = true)
        list.performScrollToIndex(0)
        compose.waitForIdle()
        val restored = button.getUnclippedBoundsInRoot()
        assertEquals(expanded.right - expanded.left, restored.right - restored.left)
        assertNull(actions.probe)
        assertNull(actions.update)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-xhdpi")
    fun compactLatencyRowsShowRangeAndFailuresWithoutAnExpandAction() {
        val network = measured.copy(measuring = true, samples = measured.samples + mapOf(
            LatencyTarget.BAIDU to listOf(30, 0, 50),
            LatencyTarget.GITHUB to List(NETWORK_ROUNDS) { 0 },
        ))
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(sample.copy(network = network), actions) } }
        compose.onNodeWithTag("overview").performScrollToIndex(1)
        compose.onNodeWithContentDescription("检测延迟").assertIsNotEnabled()
        val first = compose.onNodeWithText("Baidu").getUnclippedBoundsInRoot()
        val next = compose.onNodeWithText("Cloudflare").getUnclippedBoundsInRoot()
        assertTrue(first.bottom <= next.top)
        compose.onNodeWithText("40 ms").assertIsDisplayed()
        compose.onNodeWithText("1 次失败").assertIsDisplayed()
        compose.onNodeWithText("全部失败").assertIsDisplayed()
        compose.onNodeWithText("Max 50 ms").assertIsDisplayed()
        compose.onNodeWithText("Min 30 ms").assertIsDisplayed()
        compose.onNodeWithText("检测中…").assertIsDisplayed()
        compose.onNode(hasText("Baidu") and hasClickAction()).assertDoesNotExist()
        compose.onNodeWithText("已检测", substring = true).assertDoesNotExist()
        compose.onNodeWithText("/10", substring = true).assertDoesNotExist()
        preview("overview-compact")
        assertNull(actions.probe)
        assertEquals(listOf(true), actions.networkLifecycle)
    }

    @Test fun subscriptionsKeepIndividualRowsWithoutATotalWhenAdditionOverflows() {
        val huge = ProxyProvider("大额度", usage = SubscriptionUsage(0, Long.MAX_VALUE))
        val data = sample.copy(subscriptions = sample.subscriptions.orEmpty() + huge)
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data, actions) } }
        openSubscriptions()
        compose.onNodeWithText("已知额度合计").assertDoesNotExist()
        compose.onNodeWithText("大额度").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(.42f, 0f..1f))).assertIsDisplayed()
    }

    @Test fun missingMetricsAndZeroConnectionsAreDistinct() {
        compose.setContent { ProxyLinkTheme(dark) {
            DashboardScreen(Dashboard(version = "v1", resources = listOf(Resources(0, null, null)),
                subscriptions = emptyList()), actions)
        } }
        compose.onNodeWithText("0").assertIsDisplayed()
        compose.onNodeWithTag("overview").performScrollToIndex(1)
        compose.onNodeWithText("机场订阅用量").assertDoesNotExist()
        compose.onNodeWithText("延迟").assertIsDisplayed()
        LatencyTarget.entries.forEach { compose.onNodeWithText(it.title).assertIsDisplayed() }
        assertNull(actions.probe)
        compose.onNodeWithText("0 B").assertDoesNotExist()
        compose.onNodeWithTag("overview").performScrollToIndex(2)
        compose.onNodeWithText("暂无连接统计数据").assertIsDisplayed()
        compose.onNodeWithText("清空").assertDoesNotExist()
    }

    @Test fun unreadableEndpointCannotBeOverwrittenByAnUntouchedForm() {
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(Dashboard(backendReadError = true), actions) } }
        val save = compose.onNodeWithContentDescription("保存并连接")
        save.assertIsNotEnabled()
        compose.onNodeWithContentDescription("重置无法读取的后端设置").performClick()
        save.assertIsEnabled()
        compose.onNodeWithText("取消").performClick()
        save.assertIsNotEnabled()
        assertNull(actions.connectedBackend)
    }

    @Test fun unreadableSecretRequiresAnExplicitReplacementOrRemoval() {
        val state = Dashboard(backendReadError = true, hasSecret = true, message = "密钥读取失败")
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(state, actions) } }
        val save = compose.onNodeWithContentDescription("保存并连接")
        save.assertIsNotEnabled()
        compose.onNodeWithTag("controller-host").performTextReplacement("localhost")
        save.assertIsNotEnabled()
        compose.onNodeWithContentDescription("移除已保存密钥").performClick()
        save.assertIsEnabled().performClick()
        assertFalse(actions.keptKey || actions.usedKey)
    }

    @Test fun controllerFieldsValidateBeforeConnectingAndResetDraft() {
        val data = mutableStateOf(Dashboard())
        compose.setContent { ProxyLinkTheme(light) { DashboardScreen(data.value, actions) } }
        val port = compose.onNodeWithTag("controller-port")
        val field = compose.onNodeWithTag("controller-secret")
        compose.onNodeWithText("127.0.0.1:9090").assertDoesNotExist()
        val save = compose.onNodeWithContentDescription("保存并连接")
        port.performTextReplacement("65536")
        port.assert(hasErrorMessage("请输入 1–65535 的整数端口"))
        save.assertIsNotEnabled()
        port.performTextReplacement("9091")
        compose.onNodeWithText("未启用鉴权", substring = true).assertDoesNotExist()
        field.performTextInput("a b")
        field.assert(hasErrorMessage("不能包含空格、换行或非 ASCII 字符"))
        save.assertIsNotEnabled()
        field.performTextClearance()
        field.assert(!hasErrorMessage("不能包含空格、换行或非 ASCII 字符"))
        save.assertIsEnabled()
        compose.onNodeWithTag("connection").performScrollToIndex(5)
        compose.onNodeWithText("取消").performClick()
        assertNull(actions.connectedPort)
        port.assert(hasText("9090"))
        port.performTextReplacement("9092")
        field.performTextInput("test-only")
        save.performClick()
        compose.waitForIdle()
        assertEquals(9092, actions.connectedPort)
        assertTrue(actions.usedKey)
        compose.runOnIdle { data.value = Dashboard(message = "后端设置保存失败") }
        compose.onNodeWithTag("connection").performScrollToIndex(5)
        compose.onNodeWithText("后端设置保存失败").assertIsDisplayed()
        compose.runOnIdle { data.value = Dashboard(editor = SubscriptionDraft(external = true)) }
        compose.onNodeWithText("导入订阅").assertExists()
        compose.runOnIdle { data.value = Dashboard() }
        port.assert(hasText("9092"))
        compose.onNodeWithText("取消").assertExists()
    }

    @Test fun authErrorOffersPairingInsteadOfFakeMetrics() {
        compose.setContent {
            ProxyLinkTheme(dark) {
                DashboardScreen(Dashboard(message = "鉴权失败，请检查后端密钥"), actions)
            }
        }
        compose.onNodeWithTag("controller-secret").assertIsDisplayed()
        compose.onNodeWithText("实时流量").assertDoesNotExist()
        assertNull(actions.feed)
        assertEquals(listOf(true), actions.networkLifecycle)
        preview("connect-dark")
    }
}
