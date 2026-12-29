package io.github.wxmyyds.proxylink

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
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
        var feed: Feed? = null
        var chosen: String? = null
        var update: Update? = null
        override fun observe(feed: Feed?) { this.feed = feed }
        override fun choose(group: Group, node: String) { chosen = node }
        override fun upgrade(target: Update) { update = target }
        override fun refresh() = Unit
        override fun connect(secret: String) = Unit
        override fun clearLogs() = Unit
    }

    private val actions = Actions()
    private val nodes = listOf("北岸 01", "北岸 02", "晴空 01", "晴空 02", "星港 01", "星港 02")
    private val sample = Dashboard(
        version = "v1.0.0",
        groups = listOf(Group("默认线路", nodes[0], nodes), Group("影音", nodes[2], nodes),
            Group("工作", nodes[1], nodes), Group("自动优选", nodes[0], nodes, "URLTest")),
        nodes = nodes.mapIndexed { i, name -> name to Node("Example", 48 + i * 35, false, "") }.toMap(),
        traffic = List(61) { i ->
            Traffic(150000L + (i * i * 2117) % 340000, 2500000L + (i * i * 34711) % 6800000,
                123456789L, 4567890123L)
        },
        resources = List(13) { Resources(35 + (it * 7) % 24, 56789012L + it * 120000L) },
        paths = mapOf(Route("TCP", "GeoIP", "直连") to 31, Route("TCP", "规则集", "代理") to 11,
            Route("UDP", "兜底", "代理") to 5),
        history = mapOf(Route("TCP", "GeoIP", "直连") to Totals(65, 2843601L, 35710032L),
            Route("TCP", "规则集", "代理") to Totals(21, 981020L, 28359292L),
            Route("UDP", "兜底", "代理") to Totals(12, 103244L, 120300L)),
        subscriptions = listOf(SubscriptionUsage("示例订阅", 4L shl 30, 38L shl 30, 100L shl 30, 2000000000L)),
        network = LocalNetwork("Wi-Fi", true, false, "wlan0", "192.0.2.7", null, listOf("192.0.2.1")),
        logs = listOf(LogEntry("info", "已读取示例配置", 1000), LogEntry("warning", "示例线路暂不可用", 2000),
            LogEntry("info", "正在检查网络状态", 3000)),
    )

    private fun preview(name: String) {
        // Draw the laid-out test window directly: PixelCopy waits for a hardware frame
        // that the headless Robolectric runner may never present.
        val image = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }
        val file = File("build/ui-previews/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun navigateFilterAndRequireConfirmation() {
        compose.setContent { ProxyLinkTheme(dark = false, dynamic = false) { DashboardScreen(sample, actions) } }
        compose.onNodeWithText("实时流量").assertIsDisplayed()
        assertEquals(Feed.OVERVIEW, actions.feed)
        preview("overview")
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText("默认线路").performClick()
        compose.onNodeWithText(nodes[1]).assertIsDisplayed()
        assertNull(actions.feed)
        preview("proxies")
        compose.onNodeWithText(nodes[1]).performClick()
        compose.waitForIdle()
        assertEquals(nodes[1], actions.chosen)
        compose.onNodeWithText(nodes[0]).assertIsSelected()
        compose.onNodeWithText("自动策略").performClick()
        compose.onNodeWithText("自动优选").performClick()
        compose.onNodeWithText(nodes[1]).assertIsNotEnabled()
        compose.onNodeWithText("日志").performClick()
        compose.onNodeWithText("示例线路暂不可用").assertIsDisplayed()
        assertEquals(Feed.LOGS, actions.feed)
        preview("logs")
        compose.onNodeWithText("警告").performClick()
        compose.onNodeWithText("正在检查网络状态").assertDoesNotExist()
        compose.onNodeWithContentDescription("暂停日志").performClick()
        compose.onNodeWithContentDescription("继续日志").assertIsDisplayed()
        assertNull(actions.feed)
        compose.onNodeWithText("管理").performClick()
        compose.onNodeWithText("更新核心").assertIsDisplayed()
        preview("manage")
        assertEquals(1, BuildConfig.VERSION_CODE)
        assertTrue(BuildConfig.VERSION_NAME.matches(Regex("test-[0-9a-f]{7}")))
        compose.onNodeWithText(BuildConfig.VERSION_NAME).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("更新核心").performClick()
        compose.onNodeWithText("确认更新").assertIsDisplayed()
        assertNull(actions.update)
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertNull(actions.update)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w840dp-h900dp-port-mdpi")
    fun wideDarkOverviewAndProxySearchAreIndependent() {
        compose.setContent { ProxyLinkTheme(dark = true, dynamic = false) { DashboardScreen(sample, actions) } }
        compose.onNodeWithText("默认线路").assertDoesNotExist()
        compose.onNodeWithText("网络布局").assertIsDisplayed()
        compose.onNodeWithText("机场订阅用量").assertIsDisplayed()
        preview("overview-wide-dark")
        compose.onNode(hasText("代理") and hasClickAction()).performClick()
        compose.onNodeWithText("默认线路").performClick()
        compose.onNodeWithText(nodes[1]).assertIsDisplayed()
        val tab = compose.onNodeWithText("概览").getUnclippedBoundsInRoot()
        val search = compose.onNode(hasSetTextAction())
        assertTrue(tab.right <= search.getUnclippedBoundsInRoot().left)
        preview("proxies-wide-dark")
        search.performTextInput(nodes[1])
        compose.onAllNodesWithText(nodes[1]).onFirst().assertIsDisplayed()
        compose.onNodeWithText(nodes[3]).assertDoesNotExist()
        compose.onNodeWithContentDescription("全部收起").performClick()
        search.assertTextEquals(nodes[1])
        val group = compose.onNodeWithText("默认线路")
        group.assertValueEquals("已收起").performClick()
        group.assertValueEquals("已展开")
        compose.onNodeWithText(nodes[3]).assertDoesNotExist()
        group.performClick()
        compose.onNodeWithContentDescription("清空搜索").performClick()
        group.assertValueEquals("已展开")
        compose.onNodeWithText(nodes[3]).assertIsDisplayed()
        assertNull(actions.chosen)
    }

    @Test fun overviewIsReadOnlyAndShowsRealSectionsInsteadOfShortcuts() {
        compose.setContent { ProxyLinkTheme(dark = false, dynamic = false) { DashboardScreen(sample, actions) } }
        val list = compose.onNodeWithTag("overview")
        compose.onNodeWithText("连接").assertIsDisplayed()
        compose.onNodeWithText("快捷切换").assertDoesNotExist()
        compose.onNodeWithText("全部代理").assertDoesNotExist()
        compose.onNodeWithText("默认线路").assertDoesNotExist()
        list.performScrollToIndex(1)
        compose.onNodeWithText("TCP 42").assertIsDisplayed()
        compose.onNodeWithText("代理 16").assertIsDisplayed()
        compose.onNodeWithText("42.0%").assertIsDisplayed()
        compose.onNodeWithText("58.0 GB").assertIsDisplayed()
        preview("overview-usage")
        list.performScrollToIndex(3)
        compose.onNodeWithText("连接统计").assertIsDisplayed()
        compose.onNodeWithText("98").assertIsDisplayed()
        compose.onNodeWithText("协议").performClick()
        compose.onNodeWithText("UDP").assertIsDisplayed()
        compose.onNodeWithText("网络信息").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("192.0.2.7").assertDoesNotExist()
        preview("overview-network")
        compose.onNodeWithText("查看本机地址与 DNS").performScrollTo().performClick()
        compose.onNodeWithText("192.0.2.7").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("隐藏地址").performScrollTo().performClick()
        compose.onNodeWithText("192.0.2.7").assertDoesNotExist()
        assertNull(actions.chosen)
        assertEquals(Feed.OVERVIEW, actions.feed)
    }

    @Test fun missingMetricsAndZeroConnectionsAreDistinct() {
        compose.setContent { ProxyLinkTheme(dark = true, dynamic = false) {
            DashboardScreen(Dashboard(version = "v1", resources = listOf(Resources(0, null)),
                subscriptions = emptyList()), actions)
        } }
        compose.onNodeWithTag("overview").performScrollToIndex(1)
        compose.onNodeWithText("当前没有活动连接").assertIsDisplayed()
        compose.onNodeWithText("暂无机场订阅").assertIsDisplayed()
        compose.onNodeWithText("暂无连接统计数据").assertIsDisplayed()
        compose.onNodeWithText("暂无可用的默认网络信息").assertIsDisplayed()
        compose.onNodeWithText("0 B").assertDoesNotExist()
    }

    @Test fun authErrorOffersPairingInsteadOfFakeMetrics() {
        compose.setContent {
            ProxyLinkTheme(dark = true, dynamic = false) {
                DashboardScreen(Dashboard(message = "鉴权失败，请设置控制器密钥"), actions)
            }
        }
        compose.onNodeWithText("设置密钥").assertIsDisplayed()
        compose.onNodeWithText("实时流量").assertDoesNotExist()
        assertNull(actions.feed)
        preview("connect-dark")
    }
}
