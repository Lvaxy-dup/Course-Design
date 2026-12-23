package com.dshaness.coursetable.ui.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.assistant.AssistantPermissions
import com.dshaness.coursetable.assistant.AssistantShortcut
import com.dshaness.coursetable.assistant.ChatCitation
import com.dshaness.coursetable.assistant.HandbookChat
import com.dshaness.coursetable.assistant.HandbookChatState
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.ui.imeVisible
import com.dshaness.coursetable.ui.primaryTabHeight
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun AssistantScreen(
    chat: HandbookChat,
    permissions: StateFlow<AssistantPermissions>,
    jwCache: JwCache,
    checkJwConnection: suspend () -> Boolean,
    updatePermissions: suspend ((AssistantPermissions) -> AssistantPermissions) -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    standalone: Boolean = false,
    onShortcut: (AssistantShortcut) -> Unit = {},
) = AssistantTheme {
    val state by chat.state.collectAsState()
    val authorized by permissions.collectAsState()
    val c = LocalAssistantColors.current
    var draft by rememberSaveable { mutableStateOf("") }
    var history by rememberSaveable { mutableStateOf(false) }
    var authorization by rememberSaveable { mutableStateOf(false) }
    var permissionError by remember { mutableStateOf(false) }
    var citation by remember { mutableStateOf<ChatCitation?>(null) }
    val list = rememberLazyListState()
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var followTail by remember { mutableStateOf(true) }
    var tailHeight by remember { mutableIntStateOf(0) }
    var dockHeight by remember { mutableIntStateOf(0) }
    val dock = with(LocalDensity.current) { dockHeight.toDp() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val jwConnected by produceState(false, active, jwCache.updatedAtEpochMs, jwCache.sessionExpired, jwCache.showsLoginEntry) {
        if (active) value = checkJwConnection()
    }
    LaunchedEffect(chat, active) {
        if (active) chat.load() else { history = false; authorization = false; citation = null }
    }
    val keyboard = if (active) imeVisible() else false // 不在助手页时不监听键盘开关
    LaunchedEffect(dragging, list.canScrollForward) { if (dragging) followTail = !list.canScrollForward }
    LaunchedEffect(state.scrollEpoch) { followTail = true }
    // 弹出键盘就是要接着问：直接跟到最新一条，哪怕刚才在翻旧消息。
    LaunchedEffect(keyboard) { if (keyboard) followTail = true }
    val tail = state.messages.lastOrNull()?.content.orEmpty()
    // 分页前插不改变 scrollEpoch，也不会强行把正在读旧消息的人拉回最底部。
    LaunchedEffect(tail, state.scrollEpoch, state.progress, tailHeight, dockHeight) {
        if (followTail && state.messages.isNotEmpty()) list.stickToEnd(state.messages.size)
    }
    // 键盘升降时列表逐帧变矮/变高；LazyColumn 默认钉住顶部，最新消息会被挤到键盘后面。
    // 在副作用里跟着视口高度逐帧贴底（不在组合阶段读高度，不会逐帧重组整页）。
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.viewportSize.height }.collect {
            val last = state.messages.size
            // 手指正拖着列表时让给用户；万一程序滚动被用户打断（抛 CancellationException），
            // 吞掉继续监听，否则这个 LaunchedEffect 就此结束，以后键盘升降都不再贴底。
            if (followTail && last > 0 && !list.isScrollInProgress) try {
                list.stickToEnd(last)
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (!currentCoroutineContext().isActive) throw e
            }
        }
    }
    fun ask(text: String) { if (chat.send(text)) { draft = ""; focus.clearFocus() } }
    // 底部留白 =「键盘与导航栏取高者」+「胶囊位」。打字时胶囊淡出（CourseTableApp 同一个 imeVisible 判断），
    // 胶囊位用 220ms 从「胶囊高度 + 16dp」收到 8dp：
    // - 普通键盘：键盘涨得比胶囊位收得快得多，输入框一路平稳上移、贴着键盘；
    // - 悬浮键盘、外接键盘（报告「已打开」但不占底部高度）：输入框落到胶囊原来的位置，不再空出一截。
    // 键盘高度由 windowInsetsPadding、胶囊位由 bottomGap 都在布局阶段读取，不逐帧重组；
    // 只有当前页是助手时才看键盘，别的页面打字不会连带重测这一页（HANDOFF 第 67 节）。
    val gap = animateDpAsState(if (keyboard || standalone) 8.dp else primaryTabHeight() + 16.dp,
        if (reduceMotion()) snap() else tween(220), label = "tab-bar-gap")
    val bottomInsets = if (active) WindowInsets.ime.union(WindowInsets.navigationBars) else WindowInsets.navigationBars
    Column(modifier.background(c.canvas).windowInsetsPadding(bottomInsets.only(WindowInsetsSides.Bottom)).bottomGap(gap)) {
        Header(
            title = if (state.messages.isEmpty()) "徐小海 · 在线助手" else state.title,
            canStartNew = state.ready && !state.busy && state.messages.isNotEmpty(),
            onHistory = { focus.clearFocus(); history = true; chat.refreshHistory() },
            onCapabilities = { focus.clearFocus(); permissionError = false; authorization = true },
            onNewChat = { chat.newConversation() },
        )
        Box(Modifier.height(2.dp).fillMaxWidth()) {
            if (state.loading || state.mutating) LinearProgressIndicator(Modifier.fillMaxSize(), color = c.accent, trackColor = c.fill)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.messages.isEmpty()) Welcome(authorized, jwConnected, drafting = draft.isNotBlank(), enabled = state.ready && !state.busy,
                bottom = dock, onAsk = ::ask, onCapabilities = { focus.clearFocus(); permissionError = false; authorization = true })
            else LazyColumn(state = list, modifier = Modifier.fillMaxSize().testTag("assistant-messages"),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = dock + 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)) {
                item(key = "older") {
                    if (state.hasMore) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { followTail = false; chat.loadOlder() }, enabled = !state.busy && !state.loadingOlder) {
                            if (state.loadingOlder) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = c.secondary)
                            else Icon(AssistantIcons.ChevronUp, null, Modifier.size(16.dp), tint = c.secondary)
                            Spacer(Modifier.width(6.dp)); Text(if (state.loadingOlder) "正在加载…" else "加载更早的消息", fontSize = 12.sp, color = c.secondary)
                        }
                    }
                }
                itemsIndexed(state.messages, key = { _, message -> message.id }) { index, message ->
                    Box(Modifier.onSizeChanged { if (index == state.messages.lastIndex) tailHeight = it.height }) {
                        AssistantMessage(message, live = state.generating && index == state.messages.lastIndex,
                            progress = state.progress, actionsEnabled = state.ready && !state.busy && !state.loadingOlder,
                            feedbackPending = message.id in state.feedbackPending,
                            retry = if (index == state.messages.lastIndex) state.messages.take(index).lastOrNull { it.role == "user" }?.content else null,
                            onRetry = { chat.send(it) }, onFeedback = { chat.feedback(message.id, it) },
                            onCitation = { citation = it }, onShortcut = onShortcut)
                    }
                }
            }
            // 悬浮的底部区：上沿 28dp 渐隐，消息从输入框后面淡出（OpenUI 的 40px 遮罩）。
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { dockHeight = it.height }.drawBehind {
                val fade = 28.dp.toPx()
                drawRect(Brush.verticalGradient(listOf(c.canvas.copy(alpha = 0f), c.canvas), 0f, fade), size = Size(size.width, fade))
                drawRect(c.canvas, Offset(0f, fade), Size(size.width, size.height - fade))
            }.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.error?.let { error -> ErrorCallout(error, enabled = !state.busy) { chat.load(force = true) } }
                if (state.remoteGenerating) Notice(
                    if (state.messages.lastOrNull()?.status == "waiting_tool") "这段对话正在等手机工具结果，可停止后重新提问。"
                    else "这段对话仍在后台生成，可停止或刷新查看进度。",
                    action = "刷新", enabled = !state.stopping && !state.loading,
                ) { chat.load(force = true) }
                state.pendingConfirmation?.let { confirmation ->
                    AssistantConfirmationCard(confirmation,
                        onConfirm = { chat.confirmPendingTool(confirmation.callId) },
                        onDecline = { chat.declinePendingTool(confirmation.callId) },
                    )
                }
                Composer(draft, { if (it.length <= 4000) draft = it }, state, onSend = { ask(draft) }, onStop = chat::stop)
            }
            if (!followTail && list.canScrollForward && state.messages.isNotEmpty()) Surface(
                onClick = { followTail = true; scope.launch { list.animateScrollToItem(state.messages.size) } },
                shape = CircleShape, color = c.surface, border = BorderStroke(1.dp, c.border),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = dock + 4.dp).size(36.dp)
                    .shadow(8.dp, CircleShape, ambientColor = c.ink.copy(alpha = .08f), spotColor = c.ink.copy(alpha = .12f))) {
                Box(contentAlignment = Alignment.Center) { Icon(AssistantIcons.ArrowDown, "回到最新消息", Modifier.size(18.dp), tint = c.ink) }
            }
        }
    }
    if (active && history) AssistantHistory(chat, state) { history = false }
    if (active && authorization) AssistantPermissionSheet(
        permissions = authorized,
        jwConnected = jwConnected,
        jwExpired = jwCache.sessionExpired || jwCache.loginRejected,
        error = permissionError,
        onDismiss = { authorization = false },
        onLogin = { authorization = false; onLogin() },
        onChange = { change -> scope.launch {
            try {
                updatePermissions(change)
                permissionError = false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                permissionError = true
            }
        } },
    )
    if (active) citation?.let { selected -> CitationSheet(selected) { citation = null } }
}

@Composable
private fun Header(title: String, canStartNew: Boolean,
    onHistory: () -> Unit, onCapabilities: () -> Unit, onNewChat: () -> Unit) {
    val c = LocalAssistantColors.current
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onHistory, modifier = Modifier.testTag("assistant-history")) {
            Icon(AssistantIcons.History, "历史对话", Modifier.size(21.dp), tint = c.ink)
        }
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
        IconButton(onClick = onCapabilities, modifier = Modifier.testTag("assistant-permissions")) {
            Icon(AssistantIcons.Capabilities, "AI 能力授权与教务连接", Modifier.size(21.dp), tint = c.ink)
        }
        Spacer(Modifier.width(6.dp))
        Surface(onClick = onNewChat, enabled = canStartNew, shape = CircleShape, color = if (canStartNew) c.inverted else c.fillStrong,
            modifier = Modifier.size(36.dp).testTag("assistant-new-chat")) {
            Box(contentAlignment = Alignment.Center) {
                Icon(AssistantIcons.NewChat, "新建对话", Modifier.size(17.dp), tint = if (canStartNew) c.onInverted else c.tertiary)
            }
        }
    }
}

internal data class Starter(val icon: ImageVector, val text: String)

/** 开场问题跟着已打开的能力走：开了课表就问课，开了充电就问充电桩；点一下直接发出去。 */
internal fun starters(p: AssistantPermissions): List<Starter> = buildList {
    if (p.timetableEnabled) add(Starter(AssistantIcons.NextCourse, "下节课在哪上？"))
    if (p.chargingEnabled) add(Starter(AssistantIcons.Charging, "现在哪里有空的充电桩？"))
    if (p.academicEnabled) add(Starter(AssistantIcons.Exam, "最近有哪些考试？"))
    add(Starter(AssistantIcons.Handbook, "转专业有哪些申请条件？"))
    if (p.timetableEnabled) add(Starter(AssistantIcons.Calendar, "明天有什么课？"))
    add(Starter(AssistantIcons.Shuttle, "周末回市区的班车几点？"))
}.take(4)

private fun capabilityNames(p: AssistantPermissions) = listOfNotNull(
    "课表".takeIf { p.timetableEnabled }, "教务".takeIf { p.academicEnabled },
    "充电桩".takeIf { p.chargingEnabled }, "好友社团".takeIf { p.socialEnabled },
)

@Composable
private fun Welcome(permissions: AssistantPermissions, jwConnected: Boolean, drafting: Boolean, enabled: Boolean,
    bottom: androidx.compose.ui.unit.Dp, onAsk: (String) -> Unit, onCapabilities: () -> Unit) {
    val c = LocalAssistantColors.current
    // 可滚动但至少占满一屏：SpaceBetween 让问候居中、开场问题贴着输入框；小屏或大字体时整体可滚。
    BoxWithConstraints(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
        .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = bottom + 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Spacer(Modifier.height(0.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(52.dp).background(c.accent.copy(alpha = .12f), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Icon(AssistantIcons.Sparkles, null, Modifier.size(26.dp), tint = c.accent)
            }
            Text("想问点什么？", fontSize = 26.sp, lineHeight = 34.sp, fontFamily = FontFamily.Serif, color = c.ink,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
            Text("课表、考试、充电桩、学校规定，都可以直接问我。", fontSize = 14.sp, lineHeight = 21.sp, color = c.secondary,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            val names = capabilityNames(permissions)
            Surface(onClick = onCapabilities, shape = RoundedCornerShape(50), color = c.fill, border = BorderStroke(1.dp, c.border),
                modifier = Modifier.padding(top = 16.dp).testTag("assistant-capability-chip")) {
                Row(Modifier.padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(AssistantIcons.Shield, null, Modifier.size(14.dp), tint = if (names.isEmpty()) c.tertiary else c.accent)
                    val enabled = if (names.size == 4) "已开启全部 4 项能力" else "已开启 ${names.joinToString("、")}"
                    Text(when {
                        names.isEmpty() -> "只用公开资料 · 开启课表等能力"
                        permissions.academicEnabled && !jwConnected -> "$enabled · 教务待登录"
                        else -> enabled
                    }, fontSize = 12.sp, color = c.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(AssistantIcons.ChevronRight, null, Modifier.size(13.dp), tint = c.tertiary)
                }
            }
        }
        AnimatedVisibility(!drafting, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
            Column(Modifier.padding(top = 28.dp)) {
                Text("试试这样问", fontSize = 12.sp, color = c.tertiary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                Surface(shape = RoundedCornerShape(18.dp), color = c.surface, border = BorderStroke(1.dp, c.border)) {
                    Column {
                        starters(permissions).forEachIndexed { index, starter ->
                            if (index > 0) HorizontalDivider(Modifier.padding(start = 48.dp), color = c.border)
                            Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button) { onAsk(starter.text) }
                                .padding(horizontal = 16.dp, vertical = 14.dp).testTag("assistant-starter-$index"),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Icon(starter.icon, null, Modifier.size(18.dp), tint = c.secondary)
                                Text(starter.text, fontSize = 15.sp, color = c.ink, modifier = Modifier.weight(1f))
                                Icon(AssistantIcons.ArrowUpRight, null, Modifier.size(16.dp), tint = c.tertiary)
                            }
                        }
                    }
                }
                Text("回答由 AI 生成，仅供参考，请以学校现行文件为准", fontSize = 11.sp, color = c.tertiary, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        }
    }
    }
}

@Composable
private fun ErrorCallout(message: String, enabled: Boolean, onRetry: () -> Unit) {
    val c = LocalAssistantColors.current
    val danger = MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(IntrinsicSize.Min).testTag("assistant-error"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(danger, RoundedCornerShape(1.dp)))
        Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
            Text("出了点问题", color = danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(message, color = c.secondary, fontSize = 13.sp, lineHeight = 19.sp)
        }
        TextButton(onClick = onRetry, enabled = enabled) { Text("重试", fontSize = 13.sp, color = c.ink) }
    }
}

@Composable
private fun Notice(text: String, action: String, enabled: Boolean, onAction: () -> Unit) {
    val c = LocalAssistantColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = c.secondary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction, enabled = enabled) { Text(action, fontSize = 12.sp, color = c.ink) }
    }
}

@Composable
private fun Composer(draft: String, onDraft: (String) -> Unit, state: HandbookChatState, onSend: () -> Unit, onStop: () -> Unit) {
    val c = LocalAssistantColors.current
    val generating = state.generating || state.remoteGenerating || state.stopping
    val canSend = draft.isNotBlank() && state.ready && !state.busy && !state.loadingOlder
    val shape = RoundedCornerShape(26.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp)) {
        if (draft.length > 3600) Text("${draft.length}/4000", color = c.tertiary, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 4.dp))
        Surface(shape = shape, color = c.surface, border = BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth().shadow(14.dp, shape, ambientColor = c.ink.copy(alpha = .06f), spotColor = c.ink.copy(alpha = .10f))) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f).heightIn(min = 36.dp).padding(end = 8.dp), contentAlignment = Alignment.CenterStart) {
                    BasicTextField(draft, onDraft, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("assistant-input"),
                        textStyle = TextStyle(color = c.ink, fontSize = 15.sp, lineHeight = 22.sp), maxLines = 6,
                        cursorBrush = SolidColor(c.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }), decorationBox = { inner ->
                            Box { if (draft.isEmpty()) Text("问问课表、考试、充电桩…", color = c.tertiary, fontSize = 15.sp, lineHeight = 22.sp, maxLines = 1); inner() }
                        })
                }
                val active = if (generating) !state.stopping else canSend
                Surface(onClick = { if (generating) onStop() else onSend() }, enabled = active, shape = CircleShape,
                    color = if (generating || canSend) c.inverted else c.fillStrong,
                    modifier = Modifier.size(36.dp).testTag(if (generating) "assistant-stop" else "assistant-send")) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.stopping) CircularProgressIndicator(Modifier.size(15.dp), color = c.onInverted, strokeWidth = 1.5.dp)
                        else Icon(if (generating) AssistantIcons.Stop else AssistantIcons.Send, if (generating) "停止生成" else "发送问题",
                            Modifier.size(if (generating) 14.dp else 18.dp), tint = if (generating || canSend) c.onInverted else c.tertiary)
                    }
                }
            }
        }
    }
}

/** 把最后一条消息的底边对齐到可见区底部（扣掉悬浮输入框占的 afterContentPadding）。第 0 项固定是「更早的消息」入口。 */
private suspend fun androidx.compose.foundation.lazy.LazyListState.stickToEnd(last: Int) {
    if (layoutInfo.visibleItemsInfo.none { it.index == last }) scrollToItem(last)
    val info = layoutInfo
    info.visibleItemsInfo.lastOrNull { it.index == last }?.let { item ->
        scrollBy((item.offset + item.size - (info.viewportEndOffset - info.afterContentPadding)).coerceAtLeast(0).toFloat())
    }
}

/** 底部再让出 [gap]；动画值只在布局阶段读取，过渡期间只重新布局、不重组。 */
private fun Modifier.bottomGap(gap: State<androidx.compose.ui.unit.Dp>) = layout { measurable, constraints ->
    val bottom = gap.value.roundToPx().coerceIn(0, constraints.maxHeight)
    val placeable = measurable.measure(constraints.offset(vertical = -bottom))
    layout(placeable.width, (placeable.height + bottom).coerceIn(constraints.minHeight, constraints.maxHeight)) { placeable.place(0, 0) }
}
