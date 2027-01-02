@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.focusGroup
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
    CONNECTIONS("连接", R.drawable.ic_connections, R.drawable.ic_connections_outline),
    SETTINGS("设置", R.drawable.ic_settings, R.drawable.ic_settings_outline);

    fun icon(selected: Boolean): Int = if (selected) filled else outline
}

@Composable
internal fun DashboardScreen(state: Dashboard, actions: DashboardActions) {
    val pager = rememberPagerState { Page.entries.size }
    val page = Page.entries[pager.settledPage]
    // A new connection resets the form, not the page displaying its result.
    var selectedDetail by rememberSaveable(page) {
        mutableStateOf<SettingsDetail?>(null)
    }
    val detail = selectedDetail?.takeIf { page == Page.SETTINGS && it.available(state) }
    // An incoming subscription temporarily replaces the composition, not unsaved user input.
    // Keep drafts in memory only and discard them on navigation or a new backend session.
    val form = remember(page, detail, state.session, state.backend, state.hasSecret) {
        mutableStateOf(BackendDraft(state.backend, state.hasSecret))
    }
    val logView = remember(detail, state.session) { LogView() }
    val focus = LocalFocusManager.current
    LaunchedEffect(page, detail, state.session) {
        focus.clearFocus()
        actions.rules(if (detail == SettingsDetail.RULES) RuleAction.Open else RuleAction.Leave)
        // A disconnected log or update page must not reopen by itself after a retry.
        if (selectedDetail?.available(state) == false) selectedDetail = null
    }
    val scope = rememberCoroutineScope()
    val navigate: (Page) -> Unit = { target -> scope.launch { pager.animateScrollToPage(target.ordinal) } }
    var paused by rememberSaveable(state.session) { mutableStateOf(false) }
    val proxies = rememberProxyBrowser()
    val overviewScroll = rememberLazyListState()
    val settingsScroll = rememberLazyListState()
    val browser = rememberConnectionBrowser(state.backend, state.session)
    val detailScrolls = SettingsDetail.entries.map { key(it) { rememberLazyListState() } }
    LaunchedEffect(state.session) { if (state.session > 0) proxies.reset() }
    val messages = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme
    val feed = when {
        state.editor != null || state.version == null -> null
        page == Page.HOME -> Feed.OVERVIEW
        detail == SettingsDetail.LOGS && !paused -> Feed.LOGS
        else -> null
    }
    val barStates = Page.entries.map { key(it) { rememberTopAppBarState() } }
    val detailBars = SettingsDetail.entries.map { key(it) { rememberTopAppBarState() } }
    // Mask addresses and cancel unfinished work even when backgrounded from another tab.
    LifecycleStartEffect(actions) {
        onStopOrDispose { actions.stopNetwork() }
    }
    // Network checks do not depend on controller login or the lazy card being visible.
    if (page == Page.HOME && state.editor == null) LifecycleStartEffect(actions) {
        actions.trackNetwork(true)
        onStopOrDispose { actions.trackNetwork(false) }
    }
    LifecycleStartEffect(actions, state.version != null, state.session, state.streamGeneration) {
        if (state.version != null) actions.trackConnections(true)
        onStopOrDispose { actions.trackConnections(false) }
    }
    // Own subscriptions here, not in the outgoing page while it is still animating.
    val logInterrupted by rememberUpdatedState(state.logError != null)
    LifecycleStartEffect(actions, feed, state.session, state.streamGeneration) {
        if (feed != Feed.LOGS || !logInterrupted) actions.observe(feed)
        onStopOrDispose { actions.observe(null) }
    }
    LaunchedEffect(state.message, state.editor != null) {
        // Offline forms render their own status. A finished upgrade can instead land on Settings.
        if (state.editor == null && state.message.isNotEmpty() && (state.version != null ||
                (!state.busy && page == Page.SETTINGS && detail != SettingsDetail.BACKEND))) {
            messages.showSnackbar(state.message)
        }
    }
    var noticeShown by rememberSaveable(state.subscriptionNotice) { mutableStateOf(false) }
    if (state.editor != null) {
        SubscriptionEditor(state, state.editor, actions)
        return
    }
    LaunchedEffect(state.subscriptionNotice) {
        if (!noticeShown && state.subscriptionNotice != null) {
            noticeShown = true
            messages.showSnackbar(state.subscriptionNotice)
        }
    }
    BackHandler(page != Page.HOME && detail == null) { navigate(Page.HOME) }
    SettingsNavigation(detail, state.appearance.predictiveBack, onBack = { selectedDetail = null }) { shown ->
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).imePadding()) {
            val wide = maxWidth >= 600.dp
            Row {
                if (wide && shown == null) WideNavigationRail(
                    colors = WideNavigationRailDefaults.colors(containerColor = colors.background),
                    arrangement = Arrangement.Center,
                ) {
                    Page.entries.forEach { item ->
                        val selected = pager.currentPage == item.ordinal
                        WideNavigationRailItem(selected, { if (detail == null) navigate(item) }, railExpanded = false,
                            icon = { Glyph(item.icon(selected)) }, label = { Text(item.title) })
                    }
                }
                Scaffold(
                    modifier = Modifier.weight(1f),
                    containerColor = colors.background,
                    snackbarHost = {
                        if (shown == detail) SnackbarHost(messages) { data ->
                            Snackbar(
                                snackbarData = data,
                                containerColor = colors.surfaceContainerHighest,
                                contentColor = colors.onSurface,
                                actionColor = colors.primary,
                                actionContentColor = colors.primary,
                                dismissActionContentColor = colors.onSurfaceVariant,
                            )
                        }
                    },
                    bottomBar = {
                        if (!wide && shown == null) ShortNavigationBar(containerColor = colors.background) {
                            Page.entries.forEach { item ->
                                val selected = pager.currentPage == item.ordinal
                                ShortNavigationBarItem(selected = selected,
                                    onClick = { if (detail == null) navigate(item) }, icon = { Glyph(item.icon(selected)) },
                                    label = { Text(item.title) })
                            }
                        }
                    },
                ) { padding ->
                    val body = Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()
                    if (shown != null) {
                        val scroll = detailScrolls[shown.ordinal]
                        val bar = detailBars[shown.ordinal]
                        @Composable fun Detail(content: @Composable () -> Unit) {
                            PageLayout(shown.title, bar, 960.dp, body, showBack = true, content = content)
                        }
                        when (shown) {
                            SettingsDetail.BACKEND -> Detail {
                                BackendPage(state, scroll, shown == detail, actions::refresh, actions::connect, form, showHeading = false)
                            }
                            SettingsDetail.SUBSCRIPTIONS -> Detail {
                                SubscriptionsPage(state, scroll, active = shown == detail, onUpdate = actions::updateSubscription,
                                    onAdd = { actions.openSubscription() })
                            }
                            SettingsDetail.RULES -> RulesPage(state, bar, scroll, body, shown == detail, actions::rules)
                            SettingsDetail.UPDATES -> Detail { UpdatesPage(state, scroll, actions::upgrade, actions::restartBackend) }
                            SettingsDetail.HOTSPOT -> Detail { HotspotPage(state.hotspot, scroll, actions::saveHotspot) }
                            SettingsDetail.THEME -> Detail { ThemeSettingsPage(state.appearance, scroll, actions::setAppearance) }
                            SettingsDetail.LOGS -> CompositionLocalProvider(LocalMessages provides messages) {
                                key(state.session) {
                                    LogsPage(state, actions, scroll, bar, body, shown == detail, paused, logView) { paused = !paused }
                                }
                            }
                            SettingsDetail.ABOUT -> Detail { AboutPage(scroll) }
                        }
                    } else {
                        HorizontalPager(pager, body, userScrollEnabled = detail == null, verticalAlignment = Alignment.Top) { index ->
                            val current = Page.entries[index]
                            val maxPageWidth = if (current == Page.HOME && state.version != null) 1120.dp else 960.dp
                            val title = if (current == Page.HOME) "ProxyLink" else current.title
                            if (current == Page.CONNECTIONS && state.version != null) {
                                CompositionLocalProvider(LocalMessages provides messages) {
                                    ConnectionsPage(state, browser, actions, barStates[index], active = current == page) { group ->
                                        proxies.reveal(state.groups, group)
                                        navigate(Page.PROXIES)
                                    }
                                }
                            } else PageLayout(title, barStates[index], maxPageWidth, actions = {
                                if (current == Page.HOME && state.version != null) {
                                    OverviewSettingsAction(state, actions, active = page == current && detail == null)
                                }
                            }) {
                                when {
                                    current == Page.SETTINGS -> SettingsPage(state, settingsScroll) {
                                        if (page == Page.SETTINGS && detail == null) selectedDetail = it
                                    }
                                    state.version == null -> BackendPage(state, rememberLazyListState(),
                                        current == page && detail == null, actions::refresh, actions::connect, form)
                                    current == Page.HOME -> Overview(state, overviewScroll, actions)
                                    else -> ProxyPage(state, proxies, actions)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// The title and body share the pager's translation, including a drag that snaps back.
@Composable
internal fun PageLayout(
    title: String, barState: TopAppBarState, contentWidth: Dp, modifier: Modifier = Modifier,
    showBack: Boolean = false, actions: @Composable RowScope.() -> Unit = {}, content: @Composable () -> Unit,
) {
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(barState)
    val background = MaterialTheme.colorScheme.background
    Column(modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection),
        horizontalAlignment = Alignment.CenterHorizontally) {
        LargeFlexibleTopAppBar(
            modifier = Modifier.testTag("page-title"),
            navigationIcon = {
                if (showBack) {
                    // Route through the same dispatcher as system back, including draft cancellation.
                    val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                    IconButton(onClick = dispatcher::onBackPressed) {
                        Glyph(R.drawable.ic_arrow_back, "返回", size = 28.dp)
                    }
                }
            },
            title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = background, scrolledContainerColor = background),
            actions = actions,
            scrollBehavior = behavior,
        )
        Box(Modifier.widthIn(max = contentWidth).fillMaxSize()) { content() }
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
internal fun EmptyState(icon: Int, text: String) {
    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Glyph(icon, size = 36.dp, color = MaterialTheme.colorScheme.primary)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun ConnectedOptions(labels: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    // A connected group selects one option; unlike a standard action group it never
    // stretches its neighbours on press. Tonal surfaces stay visible on surfaceContainer.
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val spacing = ButtonGroupDefaults.ConnectedSpaceBetween
        val width = minOf(maxWidth, 560.dp)
        val cell = (width - spacing * (labels.size - 1)) / labels.size
        val labelWidth = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() *
            (labels.maxOfOrNull { it.length } ?: 0) }
        val showCheck = cell >= labelWidth + ToggleButtonDefaults.IconSize + ToggleButtonDefaults.IconSpacing + 32.dp
        val padding = if (cell >= labelWidth + 32.dp) ToggleButtonDefaults.ContentPadding
            else PaddingValues(horizontal = 4.dp, vertical = 8.dp)
        Row(Modifier.width(width).selectableGroup().focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) {
            labels.forEachIndexed { index, label ->
                val checked = index == selected
                TonalToggleButton(
                    checked = checked, enabled = enabled, onCheckedChange = { if (it) onSelect(index) },
                    modifier = Modifier.weight(1f).semantics {
                        role = Role.RadioButton
                        this.selected = checked
                    },
                    shapes = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                    contentPadding = padding,
                ) {
                    if (checked && showCheck) {
                        Glyph(R.drawable.ic_check, size = ToggleButtonDefaults.IconSize)
                        Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
                    }
                    Text(label, maxLines = 1)
                }
            }
        }
    }
}
