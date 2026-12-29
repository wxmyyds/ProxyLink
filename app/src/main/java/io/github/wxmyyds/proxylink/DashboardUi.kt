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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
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
    var pairing by remember { mutableStateOf(false) }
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
    // Own subscriptions here, not in the outgoing page while it is still animating.
    LifecycleStartEffect(actions, feed, state.session) {
        actions.observe(feed)
        onStopOrDispose { actions.observe(null) }
    }
    LaunchedEffect(state.message) {
        if (state.message.isNotEmpty() && state.version != null) messages.showSnackbar(state.message)
    }
    BackHandler(page != Page.HOME) { navigate(Page.HOME) }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.surface).imePadding()) {
        val wide = maxWidth >= 680.dp
        Row {
            if (wide) NavigationRail(containerColor = colors.surface) {
                Spacer(Modifier.weight(1f))
                Page.entries.forEach { item ->
                    NavigationRailItem(page == item, { navigate(item) },
                        icon = { Glyph(item.icon) }, label = { Text(item.title) })
                }
                Spacer(Modifier.weight(1f))
            }
            Scaffold(
                modifier = Modifier.weight(1f), containerColor = colors.surface,
                snackbarHost = { SnackbarHost(messages) },
                topBar = {
                    TopAppBar(title = {
                        Text(if (page == Page.HOME) "ProxyLink" else page.title,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    }, navigationIcon = {
                        Surface(shape = RoundedCornerShape(15.dp), color = colors.primary,
                            modifier = Modifier.padding(start = 10.dp).size(40.dp)) {
                            Box(contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_link, size = 28.dp) }
                        }
                    }, actions = {
                        IconButton({ pairing = true }, enabled = !state.busy) { Glyph(R.drawable.ic_key, "密钥") }
                        FilledTonalIconButton({
                            if (page == Page.HOME && (state.trafficError != null || state.resources.isEmpty())) {
                                actions.observe(Feed.OVERVIEW)
                            }
                            if (page == Page.LOGS && !paused && state.logError != null) actions.observe(Feed.LOGS)
                            actions.refresh()
                        }, enabled = !state.busy) {
                            if (state.busy) LoadingIndicator(Modifier.size(26.dp))
                            else Glyph(R.drawable.ic_refresh, "刷新")
                        }
                    })
                },
                bottomBar = {
                    if (!wide) ShortNavigationBar {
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
                        when {
                            state.version == null && current != Page.MANAGE -> ConnectionPrompt(state, actions) { pairing = true }
                            current == Page.HOME -> Overview(state, overviewScroll, onGroup = { name ->
                                proxies.open(name)
                                navigate(Page.PROXIES)
                            }, onRetry = { actions.observe(Feed.OVERVIEW) })
                            current == Page.PROXIES -> ProxyPage(state, proxies, actions::choose)
                            current == Page.LOGS -> LogsPage(state, actions, logScroll, paused) { paused = !paused }
                            else -> ManagePage(state, actions) { pairing = true }
                        }
                    }
                }
            }
        }
    }
    if (pairing) SecretDialog(onDismiss = { pairing = false }) {
        pairing = false
        proxies.reset()
        actions.connect(it)
    }
}

@Composable
internal fun Glyph(id: Int, description: String? = null, modifier: Modifier = Modifier,
                   size: Dp = 23.dp, color: Color = LocalContentColor.current) {
    Icon(painterResource(id), description, modifier.size(size), tint = color)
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
        leadingIcon = { Glyph(R.drawable.ic_search, size = 21.dp) },
        trailingIcon = if (value.isEmpty()) null else ({
            IconButton({ onChange("") }) { Glyph(R.drawable.ic_close, "清空搜索") }
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh, unfocusedContainerColor = colors.surfaceContainer,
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
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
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
