@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.launch

internal enum class Page(val title: String, private val filled: Int, private val outline: Int) {
    HOME("概览", R.drawable.ic_overview, R.drawable.ic_overview_outline),
    PROXIES("代理", R.drawable.ic_proxy, R.drawable.ic_proxy_outline),
    SUBSCRIPTIONS("订阅", R.drawable.ic_cloud_download, R.drawable.ic_cloud_download_outline),
    SETTINGS("设置", R.drawable.ic_settings, R.drawable.ic_settings_outline);

    fun icon(selected: Boolean): Int = if (selected) filled else outline
}

@Composable
internal fun DashboardScreen(state: Dashboard, actions: DashboardActions) {
    val pager = rememberPagerState { Page.entries.size }
    val page = Page.entries[pager.settledPage]
    var selectedDetail by rememberSaveable(page, state.session, state.version != null) {
        mutableStateOf<SettingsDetail?>(null)
    }
    val detail = selectedDetail?.takeIf { page == Page.SETTINGS && state.version != null }
    val focus = LocalFocusManager.current
    LaunchedEffect(page, detail) { focus.clearFocus() }
    val scope = rememberCoroutineScope()
    val navigate: (Page) -> Unit = { target -> scope.launch { pager.animateScrollToPage(target.ordinal) } }
    var paused by rememberSaveable(state.session) { mutableStateOf(false) }
    val proxies = rememberProxyBrowser()
    val overviewScroll = rememberLazyListState()
    val settingsScroll = rememberLazyListState()
    val subscriptionScroll = rememberLazyListState()
    val logScroll = rememberLazyListState()
    val overviewSettingsScroll = rememberLazyListState()
    val messages = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme
    val feed = when {
        state.version == null -> null
        page == Page.HOME -> Feed.OVERVIEW
        detail == SettingsDetail.LOGS && !paused -> Feed.LOGS
        else -> null
    }
    val barStates = Page.entries.map { key(it) { rememberTopAppBarState() } }
    val detailBars = SettingsDetail.entries.map { key(it) { rememberTopAppBarState() } }
    val bar = if (detail != null) detailBars[detail.ordinal] else barStates[page.ordinal]
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(bar)
    val title = detail?.title ?: if (page == Page.HOME) "ProxyLink" else page.title
    // An app stop must forget addresses even if the user left Home first.
    LifecycleStartEffect(actions) {
        onStopOrDispose { actions.stopNetwork() }
    }
    // Network checks do not depend on controller login or the lazy card being visible.
    if (page == Page.HOME) LifecycleStartEffect(actions) {
        actions.trackNetwork(true)
        onStopOrDispose { actions.trackNetwork(false) }
    }
    LifecycleStartEffect(actions, state.version != null, state.session) {
        if (state.version != null) actions.trackConnections(true)
        onStopOrDispose { actions.trackConnections(false) }
    }
    // Own subscriptions here, not in the outgoing page while it is still animating.
    LifecycleStartEffect(actions, feed, state.session) {
        actions.observe(feed)
        onStopOrDispose { actions.observe(null) }
    }
    LaunchedEffect(state.message) {
        if (state.message.isNotEmpty() && state.version != null) messages.showSnackbar(state.message)
    }
    BackHandler(page != Page.HOME) {
        if (detail != null) selectedDetail = null else navigate(Page.HOME)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).imePadding()) {
        val wide = maxWidth >= 600.dp
        Row {
            if (wide && detail == null) WideNavigationRail(
                colors = WideNavigationRailDefaults.colors(containerColor = colors.background),
                arrangement = Arrangement.Center,
            ) {
                Page.entries.forEach { item ->
                    val selected = pager.currentPage == item.ordinal
                    WideNavigationRailItem(selected, { navigate(item) }, railExpanded = false,
                        icon = { Glyph(item.icon(selected)) }, label = { Text(item.title) })
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f).nestedScroll(behavior.nestedScrollConnection),
                containerColor = colors.background,
                snackbarHost = { SnackbarHost(messages) },
                topBar = {
                    LargeFlexibleTopAppBar(
                        modifier = Modifier.testTag("page-title"),
                        title = { Text(title,
                            Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background,
                            scrolledContainerColor = colors.background),
                        scrollBehavior = behavior,
                    )
                },
                bottomBar = {
                    if (!wide && detail == null) ShortNavigationBar(containerColor = colors.background) {
                        Page.entries.forEach { item ->
                            val selected = pager.currentPage == item.ordinal
                            ShortNavigationBarItem(selected = selected,
                                onClick = { navigate(item) }, icon = { Glyph(item.icon(selected)) },
                                label = { Text(item.title) })
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize(),
                    contentAlignment = Alignment.TopCenter) {
                    val contentSize = Modifier.widthIn(max = 1120.dp).fillMaxSize()
                    if (detail != null) Box(Modifier.widthIn(max = 960.dp).fillMaxSize()) {
                        when (detail) {
                            SettingsDetail.OVERVIEW -> OverviewSettingsPage(state, actions, overviewSettingsScroll)
                            SettingsDetail.LOGS -> LogsPage(state, actions, logScroll, paused) { paused = !paused }
                        }
                    } else HorizontalPager(pager, contentSize, verticalAlignment = Alignment.Top) { index ->
                        val current = Page.entries[index]
                        val maxPageWidth = if (current == Page.HOME && state.version != null) 1120.dp else 960.dp
                        Box(Modifier.fillMaxSize().wrapContentSize(Alignment.TopCenter).widthIn(max = maxPageWidth)) {
                            when {
                                current == Page.SETTINGS || state.version == null -> SettingsPage(
                                    state, actions, connectionOnly = current != Page.SETTINGS, active = current == page,
                                    scroll = if (current == Page.SETTINGS) settingsScroll else rememberLazyListState(),
                                    openDetail = { selectedDetail = it },
                                ) { port, secret ->
                                    proxies.reset()
                                    actions.connect(port, secret)
                                }
                                current == Page.HOME -> Overview(state, overviewScroll, actions)
                                current == Page.PROXIES -> ProxyPage(
                                    state = state, browser = proxies, choose = actions::choose,
                                    setMode = actions::setRoutingMode,
                                    testAll = actions::testAllProxies,
                                    testGroup = actions::testProxyGroup,
                                    testNode = actions::testProxyNode,
                                )
                                else -> SubscriptionsPage(state, subscriptionScroll)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Glyph(id: Int, description: String? = null, modifier: Modifier = Modifier,
                   size: Dp = 24.dp, color: Color = LocalContentColor.current) {
    Icon(painterResource(id), description, modifier.size(size), tint = color)
}

@Composable
internal fun IconHint(label: String, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState(), content = content,
    )
}

@Composable
internal fun ActionIcon(icon: Int, label: String, enabled: Boolean = true, tonal: Boolean = false,
                        tint: Color? = null, onClick: () -> Unit) {
    IconHint(label) {
        val shapes = IconButtonDefaults.shapes()
        if (tonal) FilledTonalIconButton(onClick = onClick, enabled = enabled, shapes = shapes) {
            Glyph(icon, label)
        } else IconButton(onClick = onClick, enabled = enabled, shapes = shapes) {
            Glyph(icon, label, color = if (enabled && tint != null) tint else LocalContentColor.current)
        }
    }
}

@Composable
internal fun SectionTitle(title: String, modifier: Modifier = Modifier, inset: Dp = 16.dp) {
    Text(title, modifier.padding(start = inset, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Dot(color: Color) = Box(Modifier.size(8.dp).background(color, CircleShape))

@Composable
internal fun SearchField(value: String, placeholder: String, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Glyph(R.drawable.ic_search) },
        trailingIcon = if (value.isEmpty()) null else ({
            ActionIcon(R.drawable.ic_close, "清空搜索") { onChange("") }
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh, unfocusedContainerColor = colors.surfaceBright,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
internal fun EmptyState(icon: Int, text: String) {
    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Glyph(icon, size = 36.dp, color = MaterialTheme.colorScheme.primary)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun ConnectedOptions(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        labels.forEachIndexed { index, label ->
            ToggleButton(checked = index == selected, onCheckedChange = { onSelect(index) },
                modifier = Modifier.weight(1f), shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }) { Text(label, maxLines = 1) }
        }
    }
}
