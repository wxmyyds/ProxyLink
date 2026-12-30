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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.launch

private enum class Page(val title: String, val icon: Int) {
    HOME("概览", R.drawable.ic_overview), PROXIES("代理", R.drawable.ic_proxy),
    LOGS("日志", R.drawable.ic_logs), MANAGE("管理", R.drawable.ic_manage),
}

@Composable
internal fun DashboardScreen(state: Dashboard, actions: DashboardActions) {
    val pager = rememberPagerState { Page.entries.size }
    val page = Page.entries[pager.settledPage]
    val focus = LocalFocusManager.current
    LaunchedEffect(page) { focus.clearFocus() }
    val scope = rememberCoroutineScope()
    val navigate: (Page) -> Unit = { target -> scope.launch { pager.animateScrollToPage(target.ordinal) } }
    var pairing by remember(page) { mutableStateOf(false) }
    var paused by rememberSaveable { mutableStateOf(false) }
    val proxies = rememberProxyBrowser()
    val overviewScroll = rememberLazyListState()
    val logScroll = rememberLazyListState()
    val messages = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme
    val feed = when {
        state.version == null -> null
        page == Page.HOME -> Feed.OVERVIEW
        page == Page.LOGS && !paused -> Feed.LOGS
        else -> null
    }
    val barStates = Page.entries.map { key(it) { rememberTopAppBarState() } }
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(barStates[page.ordinal])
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
    BackHandler(pairing || page != Page.HOME) {
        if (pairing) pairing = false else navigate(Page.HOME)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).imePadding()) {
        val wide = maxWidth >= 600.dp
        Row {
            if (wide) WideNavigationRail(
                colors = WideNavigationRailDefaults.colors(containerColor = colors.background),
                arrangement = Arrangement.Center,
            ) {
                Page.entries.forEach { item ->
                    WideNavigationRailItem(page == item, { navigate(item) }, railExpanded = false,
                        icon = { Glyph(item.icon) }, label = { Text(item.title) })
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f).nestedScroll(behavior.nestedScrollConnection),
                containerColor = colors.background,
                snackbarHost = { SnackbarHost(messages) },
                topBar = {
                    LargeFlexibleTopAppBar(
                        modifier = Modifier.testTag("page-title"),
                        title = { Text(if (page == Page.HOME) "ProxyLink" else page.title,
                            Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background,
                            scrolledContainerColor = colors.background),
                        scrollBehavior = behavior,
                    )
                },
                bottomBar = {
                    if (!wide) ShortNavigationBar(containerColor = colors.background) {
                        Page.entries.forEach { item ->
                            ShortNavigationBarItem(selected = pager.currentPage == item.ordinal,
                                onClick = { navigate(item) }, icon = { Glyph(item.icon) },
                                label = { Text(item.title) })
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize(),
                    contentAlignment = Alignment.TopCenter) {
                    HorizontalPager(pager, Modifier.widthIn(max = 960.dp).fillMaxSize(),
                        verticalAlignment = Alignment.Top) { index ->
                        val current = Page.entries[index]
                        val editor: (@Composable () -> Unit)? = if (pairing && current == page) ({
                            SecretEditor(onDismiss = { pairing = false }) {
                                pairing = false
                                proxies.reset()
                                actions.connect(it)
                            }
                        }) else null
                        when {
                            state.version == null && current != Page.MANAGE -> ConnectionPrompt(state, actions, editor) { pairing = true }
                            current == Page.HOME -> Overview(state, overviewScroll, actions)
                            current == Page.PROXIES -> ProxyPage(state, proxies, actions::choose)
                            current == Page.LOGS -> LogsPage(state, actions, logScroll, paused) { paused = !paused }
                            else -> ManagePage(state, actions, editor) { pairing = true }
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
                        onClick: () -> Unit) {
    IconHint(label) {
        val shapes = IconButtonDefaults.shapes()
        if (tonal) FilledTonalIconButton(onClick = onClick, enabled = enabled, shapes = shapes) {
            Glyph(icon, label)
        } else IconButton(onClick = onClick, enabled = enabled, shapes = shapes) {
            Glyph(icon, label)
        }
    }
}

@Composable
internal fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
