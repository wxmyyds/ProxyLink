@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

@Composable
internal fun RulesPage(state: Dashboard, bar: TopAppBarState, scroll: LazyListState, modifier: Modifier,
                       active: Boolean, send: (RuleAction) -> Unit) {
    val page = state.rules ?: RulePageState(loading = true)
    val draft = page.draft
    val enabled = active && !state.busy && !page.loading && !page.saving
    var adding by remember(active, draft != null) { mutableStateOf(false) }
    var discard by remember(active, draft != null) { mutableStateOf(false) }
    BackHandler(active && draft != null) {
        if (!page.saving) {
            if (page.dirty) discard = true else send(RuleAction.Cancel)
        }
    }
    PageLayout("规则", bar, 960.dp, modifier, showBack = true, actions = {
        if (draft == null) {
            ActionIcon(R.drawable.ic_refresh, "刷新规则", enabled) { send(RuleAction.Refresh) }
            TextButton(onClick = { send(RuleAction.Edit) }, enabled = enabled && page.canEdit && state.moduleBlocker == null) {
                Text("编辑")
            }
        } else ActionIcon(R.drawable.ic_add, "添加规则", enabled) { adding = true }
    }) {
        Column(Modifier.fillMaxSize()) {
            if (page.loading || page.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            val note = when {
                page.saving -> "正在保存并应用…"
                page.error != null -> page.error
                draft != null -> "勾选启用，拖动右侧手柄排序。停用仅持续到重载或重启。"
                page.loading -> "正在读取规则…"
                !page.canEdit -> "当前核心未提供规则状态，仅可查看"
                else -> state.moduleBlocker
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 124.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val count = draft?.rows?.size ?: page.running?.size
                if (count != null) SectionTitle((if (draft != null) "编辑规则" else "运行规则") + " · $count", inset = 0.dp)
                if (note != null) Text(note, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall, color = if (page.error == null) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error)
            }
            val body = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).testTag("rules-list")
            when {
                draft != null -> {
                    RuleEditor(draft.rows, scroll, body, enabled, send)
                    FormAction("保存并应用", R.drawable.ic_save, Modifier.align(Alignment.End), expanded = !scroll.canScrollBackward,
                        enabled = enabled && page.dirty, busy = page.saving) { send(RuleAction.Save) }
                }
                page.running != null -> {
                    val rows = page.running
                    if (rows.isEmpty()) EmptyState(R.drawable.ic_filter, "暂无运行规则")
                    else LazyColumn(body, state = scroll, verticalArrangement = Arrangement.spacedBy(RowGap),
                        contentPadding = PaddingValues(bottom = 24.dp)) {
                        itemsIndexed(rows) { i, row ->
                            ListItem(modifier = Modifier.clip(rowShapes(i, rows.size).shape),
                                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                                overlineContent = { Text("${i + 1} · ${row.type}" + if (row.disabled == true) " · 已停用" else "") },
                                headlineContent = { Text(row.payload.ifEmpty { "其余流量" }) },
                                supportingContent = { Text(row.target, color = MaterialTheme.colorScheme.primary) })
                        }
                    }
                }
                !page.loading -> TextButton(onClick = { send(RuleAction.Refresh) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text("重新读取")
                }
            }
        }
    }
    if (adding && enabled) AddRuleSheet(dismiss = { adding = false }) { line ->
        adding = false
        send(RuleAction.Add(line))
        val rows = draft?.rows.orEmpty()
        val index = rows.indexOfFirst { it.line.substringBefore(',').trim().equals("MATCH", true) }
        scroll.requestScrollToItem(if (index < 0) rows.size else index)
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false },
        title = { Text("放弃规则修改？") }, text = { Text("尚未保存的修改将丢失，运行规则不会改变。") },
        confirmButton = { TextButton(onClick = { discard = false; send(RuleAction.Cancel) }) { Text("放弃修改") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } })
}

@Composable
private fun AddRuleSheet(dismiss: () -> Unit, add: (String) -> Unit) {
    var line by remember { mutableStateOf("") }
    val valid = validRuleLine(line.trim())
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("添加规则", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(value = line, onValueChange = { if (it.length <= 4096) line = it },
                modifier = Modifier.fillMaxWidth().testTag("rule-input"), label = { Text("Mihomo 规则") },
                isError = line.isNotEmpty() && !valid, singleLine = true,
                supportingText = { Text("示例：DOMAIN-SUFFIX,example.org,DIRECT") })
            Hint("输入一条规则，不含列表短横线。默认插在第一条 MATCH 前，保存前可调整顺序。")
            Button(onClick = { add(line.trim()) }, enabled = valid, modifier = Modifier.align(Alignment.End),
                shapes = ButtonDefaults.shapes()) { Text("加入草稿") }
        }
    }
}

// Track the centre in viewport coordinates. Keys follow the rule across swaps, never its index.
private class RuleDrag(val id: Int, center: Float) {
    var y by mutableFloatStateOf(center)
}

@Composable
private fun RuleEditor(rows: List<DraftRule>, scroll: LazyListState, modifier: Modifier,
                       enabled: Boolean, send: (RuleAction) -> Unit) {
    var drag by remember(enabled) { mutableStateOf<RuleDrag?>(null) }
    val event by rememberUpdatedState(send)
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    fun move(held: RuleDrag) {
        val visible = scroll.layoutInfo.visibleItemsInfo
        val item = visible.firstOrNull { it.key == held.id } ?: return
        val target = if (held.y > item.offset + item.size / 2f) {
            visible.lastOrNull { it.index > item.index && held.y >= it.offset + it.size / 2f }
        } else {
            visible.firstOrNull { it.index < item.index && held.y <= it.offset + it.size / 2f }
        } ?: return
        if (target.index == scroll.firstVisibleItemIndex || item.index == scroll.firstVisibleItemIndex) {
            scroll.requestScrollToItem(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
        }
        event(RuleAction.Move(held.id, target.index))
    }
    LaunchedEffect(drag) {
        val held = drag ?: return@LaunchedEffect
        while (drag === held) {
            withFrameNanos { }
            val info = scroll.layoutInfo
            val speed = when {
                held.y < info.viewportStartOffset + edge -> -edge / 6
                held.y > info.viewportEndOffset - edge -> edge / 6
                else -> 0f
            }
            if (speed != 0f && scroll.scrollBy(speed) != 0f) move(held)
        }
    }
    LazyColumn(modifier, state = scroll, verticalArrangement = Arrangement.spacedBy(RowGap)) {
        if (rows.isEmpty()) item { EmptyState(R.drawable.ic_filter, "暂无规则，点右上角添加") }
        itemsIndexed(rows, key = { _, row -> row.id }) { i, row ->
            val held = drag?.takeIf { it.id == row.id }
            val placement = if (held == null) Modifier.animateItem() else Modifier.zIndex(1f).graphicsLayer {
                val item = scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == held.id }
                translationY = if (item == null) 0f else held.y - item.offset - item.size / 2f
                shadowElevation = 6.dp.toPx()
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
            }
            SegmentedListItem(checked = !row.disabled, enabled = enabled, onCheckedChange = { send(RuleAction.Toggle(row.id)) },
                modifier = placement.fillMaxWidth().semantics { role = Role.Checkbox },
                shapes = switchRowShapes(i, rows.size), colors = rowColors(), verticalAlignment = Alignment.CenterVertically,
                leadingContent = { Checkbox(!row.disabled, onCheckedChange = null, enabled = enabled) },
                supportingContent = { Text(row.line) },
                trailingContent = {
                    val handle = if (!enabled) Modifier else Modifier.pointerInput(row.id) {
                        // Claim vertical movement before the scrolling parent, without stealing taps
                        // from the menu. Count the initial slop too, so the row follows the finger.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val item = scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == row.id }
                                ?: return@awaitEachGesture
                            val moving = RuleDrag(row.id, item.offset + item.size / 2f)
                            try {
                                while (true) {
                                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                                        .firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed || change.isConsumed) break
                                    if (drag !== moving) {
                                        val dy = change.position.y - down.position.y
                                        if (kotlin.math.abs(dy) < viewConfiguration.touchSlop) continue
                                        moving.y += dy
                                        drag = moving
                                    } else moving.y += change.position.y - change.previousPosition.y
                                    change.consume()
                                    move(moving)
                                }
                            } finally { if (drag === moving) drag = null }
                        }
                    }
                    ActionMenu("规则 ${i + 1} 排序和删除", enabled, listOf(
                        StreamAction("上移", R.drawable.ic_up, i > 0) { send(RuleAction.Move(row.id, i - 1)) },
                        StreamAction("下移", R.drawable.ic_down, i < rows.lastIndex) { send(RuleAction.Move(row.id, i + 1)) },
                        StreamAction("删除", R.drawable.ic_clear) { send(RuleAction.Delete(row.id)) },
                    ), R.drawable.ic_drag, handle)
                }) { Text("规则 ${i + 1}" + if (row.disabled) " · 已停用" else "") }
        }
    }
}
