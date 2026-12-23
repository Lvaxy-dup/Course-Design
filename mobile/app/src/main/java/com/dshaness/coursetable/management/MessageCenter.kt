package com.dshaness.coursetable.management

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.BuildConfig
import com.dshaness.coursetable.ui.assistant.AssistantIcons
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.*
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun AppAnnouncement.date() = Instant.ofEpochSecond(startsAt).atZone(ZoneId.systemDefault())

@Composable
fun ManagementScreen(manager: AppManagement, navigate: (String) -> Unit) {
    val state by manager.state.collectAsState()
    var selected by remember { mutableStateOf<AppAnnouncement?>(null) }
    LaunchedEffect(state.announcements) {
        if (selected != null && selected !in state.announcements) selected = null
    }
    var category by rememberSaveable { mutableIntStateOf(0) }
    val unread = state.announcements.count { it.id !in state.readIds }
    val today = LocalDate.now()
    val groups = remember(state.announcements, category, today) {
        state.announcements.filter { category == 0 || (it.category == "product") == (category == 2) }
            .sortedByDescending { it.startsAt }.groupBy {
                when (it.date().toLocalDate()) {
                    today -> "今天"
                    today.minusDays(1) -> "昨天"
                    else -> "更早"
                }
            }
    }
    LaunchedEffect(Unit) { manager.refresh() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding, 6.dp, PagePadding, 24.dp + LocalPrimaryTabInset.current)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("消息中心", fontSize = 29.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                if (unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    Badge(containerColor = MaterialTheme.colorScheme.primary.copy(.12f), contentColor = MaterialTheme.colorScheme.primary) {
                        Text("$unread 未读", modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { manager.markRead(state.announcements.map { it.id }) }, enabled = unread > 0) {
                    Text(if (state.nextCursor == null) "全部已读" else "本页已读", fontSize = 13.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                listOf("全部", "系统公告", "产品更新").forEachIndexed { i, label ->
                    Column(Modifier.clickable { category = i }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, Modifier.padding(vertical = 13.dp), fontWeight = if (i == category) FontWeight.Bold else FontWeight.Normal,
                            color = if (i == category) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.width(28.dp).height(3.dp).background(if (category == i) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape))
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (state.announcementError.isNotBlank()) Text(state.announcementError, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
        }
        if (groups.isEmpty()) item {
            Text(if (state.busy) "正在读取消息…" else "这里暂时没有消息", Modifier.padding(vertical = 28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        groups.forEach { (label, rows) ->
            item { Text(label, Modifier.padding(top = 21.dp, bottom = 2.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(rows, key = { it.id }) { item ->
                NoticeRow(item, unread = item.id !in state.readIds) { manager.markRead(item.id); selected = item }
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(.5f))
            }
        }
        if (state.nextCursor != null) item {
            TextButton(onClick = manager::loadMore, enabled = !state.loadingMore && !state.busy) {
                Text(if (state.loadingMore) "正在加载…" else "看更早的消息")
            }
        }
        item { Spacer(Modifier.height(24.dp)); VersionCard(manager, state) }
    }
    selected?.let { NoticeSheet(it, manager, navigate) { selected = null } }
}

@Composable
private fun NoticeRow(item: AppAnnouncement, unread: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        item.priority == 2 -> colors.error
        item.action == "rooms" -> colors.primary
        item.category == "product" -> if (isSystemInDarkTheme()) Color(0xffafc5ed) else Color(0xff4c6590)
        else -> if (isSystemInDarkTheme()) Color(0xff84ae99) else Color(0xff49745d)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 15.dp),
        verticalAlignment = if (compact) Alignment.CenterVertically else Alignment.Top) {
        Box(Modifier.size(39.dp).background(tint.copy(.12f), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            val path = when {
                item.priority == 2 -> LucideIconGeometry.ALERT
                item.action == "rooms" -> LucideIconGeometry.FREE_ROOM
                item.category == "product" -> LucideIconGeometry.SPARKLES
                else -> LucideIconGeometry.REMINDER
            }
            val icon = AssistantIcons.of(path, 1.8f)
            Icon(icon, if (item.priority == 2) "紧急" else null, Modifier.size(20.dp), tint = tint)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (unread) Box(Modifier.size(7.dp).background(colors.primary, CircleShape).semantics { contentDescription = "未读" })
                Text(item.title, Modifier.weight(1f), fontWeight = if (unread || compact) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 21.sp)
                if (!compact) Text(if (item.date().toLocalDate() == LocalDate.now()) item.date().format(DateTimeFormatter.ofPattern("HH:mm")) else dateLabel(item.startsAt),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            Text(remember(item) { item.summary }, fontSize = 13.sp, lineHeight = 20.sp, color = colors.onSurfaceVariant,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ManagementAnnouncementPrompt(manager: AppManagement, navigate: (String) -> Unit) {
    val state by manager.state.collectAsState()
    val update = state.bootstrap
    if (update != null && update.hasUpdate(BuildConfig.VERSION_CODE) &&
        (update.mustUpdate(BuildConfig.VERSION_CODE) || !manager.snoozed(update.release!!.versionCode))) return
    var banner by remember { mutableStateOf<AppAnnouncement?>(null) }
    var sheet by remember { mutableStateOf<AppAnnouncement?>(null) }
    LaunchedEffect(state.announcements, state.foreground, state.busy) {
        if (state.busy) return@LaunchedEffect
        if (sheet != null && sheet !in state.announcements) sheet = null
        if (banner != null && banner !in state.announcements) banner = null
        if (sheet == null && banner == null) manager.nextPrompt()?.let {
            if (it.priority == 0) banner = it else sheet = it
        }
    }
    LaunchedEffect(banner) { if (banner != null) { delay(4500); banner = null } }
    AnimatedContent(banner, transitionSpec = { (slideInVertically { -it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) },
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp), label = "notification") { item ->
        if (item != null) Surface(shape = RoundedCornerShape(21.dp), color = overlayContainer(), shadowElevation = 6.dp) {
            Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    NoticeRow(item, unread = false, compact = true) { manager.markRead(item.id); banner = null; sheet = item }
                }
                IconButton(onClick = { banner = null }) { Icon(Icons.Default.Close, "收起", Modifier.size(18.dp)) }
            }
        } else Spacer(Modifier.height(0.dp))
    }
    sheet?.let { NoticeSheet(it, manager, navigate) { sheet = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoticeSheet(item: AppAnnouncement, manager: AppManagement, navigate: (String) -> Unit, dismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var held by remember(item) { mutableStateOf<String?>(null) }
    var copied by remember(item) { mutableStateOf("") }
    LaunchedEffect(copied) {
        if (copied.isNotEmpty()) {
            kotlinx.coroutines.delay(1800)
            copied = ""
        }
    }
    val copy: (String, String) -> Unit = { text, label ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        copied = label + "已复制"
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = overlayContainer(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(Modifier.padding(top = 2.dp)) }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AppMark(24.dp)
                Text(copied.ifEmpty { "徐小助团队 · " + dateLabel(item.startsAt) },
                    Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = if (copied.isEmpty()) colors.onSurfaceVariant else colors.primary)
                if (item.priority == 2) Text("紧急", color = colors.error, fontSize = 12.sp)
                NoticeActions(item, copy)
                IconButton(onClick = dismiss) { Icon(Icons.Default.Close, "关闭", Modifier.size(19.dp)) }
            }
            Spacer(Modifier.height(10.dp))
            if (item.hasCover) NoticeImage(manager, item, true)
            Text(item.title, fontSize = 25.sp, lineHeight = 34.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            SelectionContainer {
                Column {
                    val lines = remember(item.body) { item.body.lines() }
                    lines.forEach { line ->
                        if (line == "![配图](image)" && item.hasImage) NoticeImage(manager, item, false)
                        else if (line.isBlank()) Spacer(Modifier.height(12.dp))
                        else {
                            val quote = line.startsWith("> ")
                            val heading = line.startsWith("## ")
                            val frame = if (quote) Modifier.fillMaxWidth().background(colors.primary.copy(.07f), RoundedCornerShape(9.dp)).padding(10.dp) else Modifier
                            NoticeLine(line, frame, heading) { held = it }
                        }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            fun accept() { manager.markRead(item.id); dismiss() }
            val action = item.destination
            val web = item.externalUrl
            val hasAction = action.isNotBlank() || web.isNotBlank()
            Button(onClick = {
                if (web.isNotBlank()) { manager.markRead(item.id); openWeb(context, web) }
                else { accept(); if (action.isNotBlank()) navigate(action) }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (hasAction) item.actionLabel else "我知道了", fontWeight = FontWeight.SemiBold)
                if (hasAction) { Spacer(Modifier.width(8.dp)); Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp)) }
            }
            if (web.isNotBlank()) Text(Uri.parse(web).host.orEmpty(), Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), fontSize = 12.sp, color = colors.onSurfaceVariant)
            if (hasAction) TextButton(onClick = { accept() }, modifier = Modifier.fillMaxWidth()) { Text("我知道了", color = colors.onSurfaceVariant) }
        }
        held?.let { NoticeLinkMenu(it, copy) { held = null } }
    }
}

@Composable
private fun NoticeImage(manager: AppManagement, item: AppAnnouncement, cover: Boolean) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, item.id, item.revision, cover) {
        value = manager.noticeImage(item.id, cover, item.revision)
    }
    val frame = Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(RoundedCornerShape(15.dp))
    val image = bitmap
    if (image != null) Image(image.asImageBitmap(), if (cover) "公告封面" else "正文配图",
        modifier = if (cover) frame.aspectRatio(2.38f) else frame, contentScale = if (cover) ContentScale.Crop else ContentScale.FillWidth)
}

private fun shareNotice(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(intent, "分享至")) }
        .onFailure { Toast.makeText(context, "暂时无法分享", Toast.LENGTH_SHORT).show() }
}

private fun openWeb(context: Context, address: String) {
    val safe = NoticeLinks.safeUrl(address)
    if (safe.isEmpty()) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE))
    }.onFailure { Toast.makeText(context, "无法打开网页，请长按复制链接", Toast.LENGTH_SHORT).show() }
}

@Composable
private fun NoticeActions(item: AppAnnouncement, copy: (String, String) -> Unit) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val links = remember(item) { NoticeLinks.urls(item) }
    Box {
        IconButton(onClick = { expanded = true }) { Icon(AssistantIcons.More, "公告操作", Modifier.size(21.dp)) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("复制全文") }, onClick = {
                expanded = false; copy(NoticeLinks.shareText(item), "公告全文")
            })
            if (links.size == 1) DropdownMenuItem(text = { Text("复制链接") }, onClick = {
                expanded = false; copy(links.single(), "链接")
            })
            DropdownMenuItem(text = { Text("分享公告") }, onClick = {
                expanded = false; shareNotice(context, NoticeLinks.shareText(item))
            })
        }
    }
}

@Composable
private fun NoticeLinkMenu(url: String, copy: (String, String) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = close, containerColor = overlayContainer(),
        title = { Text("链接操作") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(url, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                DropdownMenuItem(text = { Text("打开链接") }, onClick = { close(); openWeb(context, url) })
                DropdownMenuItem(text = { Text("复制链接") }, onClick = { close(); copy(url, "链接") })
                DropdownMenuItem(text = { Text("分享链接") }, onClick = { close(); shareNotice(context, url) })
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
private fun NoticeLine(line: String, modifier: Modifier, heading: Boolean, onHold: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val runs = remember(line) { NoticeLinks.runs(line) }
    val style = TextLinkStyles(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))
    val text = remember(runs, style, context) {
        buildAnnotatedString {
            for (run in runs) {
                withStyle(SpanStyle(fontWeight = if (run.bold) FontWeight.Bold else null)) {
                    if (run.url.isBlank()) append(run.text)
                    else withLink(LinkAnnotation.Clickable(run.url, style) { openWeb(context, run.url) }) { append(run.text) }
                }
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val hold by rememberUpdatedState(onHold)
    val gestures = if (runs.none { it.url.isNotEmpty() }) Modifier else Modifier.pointerInput(text) {
        // 只接管点在链接字形内的手势，其他位置仍可选字，超过滑动阈值交回滚动容器。
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val measured = layout ?: return@awaitEachGesture
            // 最近的插入点可能在字形右边，左右两个字都要检查。
            val cursor = measured.getOffsetForPosition(down.position)
            val offset = intArrayOf(cursor, cursor - 1).firstOrNull {
                it in text.indices && measured.getBoundingBox(it).contains(down.position)
            } ?: return@awaitEachGesture
            val url = (text.getLinkAnnotations(offset, offset + 1).firstOrNull()?.item as? LinkAnnotation.Clickable)?.tag
                ?: return@awaitEachGesture
            down.consume()
            val timeout = viewConfiguration.longPressTimeoutMillis
            var longPress = false
            val tapped = withTimeoutOrNull(timeout) {
                var tap = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: break
                    if (change.isConsumed || change.id != down.id ||
                        (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    // 主线程繁忙时，抬手事件可能先于超时回调抵达。
                    if (change.uptimeMillis - down.uptimeMillis >= timeout) {
                        change.consume()
                        longPress = true
                        break
                    }
                    if (!change.pressed) { change.consume(); tap = true; break }
                }
                tap
            }
            if (tapped == null || longPress) hold(url) else if (tapped) openWeb(context, url)
        }
    }
    Text(text, modifier.then(gestures), fontSize = if (heading) 18.sp else 15.sp, lineHeight = 26.sp,
        fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal,
        color = if (heading) colors.onSurface else colors.onSurfaceVariant,
        onTextLayout = { layout = it })
}
