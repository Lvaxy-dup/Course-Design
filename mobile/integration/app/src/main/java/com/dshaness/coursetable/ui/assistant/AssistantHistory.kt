package com.dshaness.coursetable.ui.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.assistant.ChatConversationSummary
import com.dshaness.coursetable.assistant.HandbookChat
import com.dshaness.coursetable.assistant.HandbookChatState
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

internal fun historyGroup(timestamp: Double, today: LocalDate, zone: ZoneId): String {
    val day = Instant.ofEpochMilli((timestamp * 1000).toLong()).atZone(zone).toLocalDate()
    return when (ChronoUnit.DAYS.between(day, today)) { 0L -> "今天"; 1L -> "昨天"; in 2L..6L -> "近 7 天"; else -> "更早" }
}

/** 对话记录（参考 OpenUI 线程列表）：胶囊搜索框、墨色「新对话」、按日期分组的单行列表，当前对话用 8% 墨色底标出。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantHistory(chat: HandbookChat, state: HandbookChatState, onDismiss: () -> Unit) {
    val c = LocalAssistantColors.current
    var query by rememberSaveable { mutableStateOf("") }
    var action by remember { mutableStateOf<Pair<ChatConversationSummary, Boolean>?>(null) }
    val rows = state.conversations.filter { it.title.contains(query.trim(), ignoreCase = true) }.sortedByDescending { it.updatedAt }
    val zone = ZoneId.systemDefault()
    val groups = rows.groupBy { historyGroup(it.updatedAt, LocalDate.now(zone), zone) }
    val canStart = state.ready && !state.busy
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.canvas, contentColor = c.ink, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxHeight(.92f).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("对话记录", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = chat::refreshHistory, enabled = !state.loadingHistory) {
                    Icon(AssistantIcons.Refresh, "刷新历史对话", Modifier.size(19.dp), tint = c.secondary)
                }
                IconButton(onClick = onDismiss) { Icon(AssistantIcons.Close, "关闭历史对话", Modifier.size(20.dp), tint = c.secondary) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).height(44.dp).background(c.fillStrong, RoundedCornerShape(50)).padding(start = 14.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(AssistantIcons.Search, null, Modifier.size(17.dp), tint = c.secondary)
                    BasicTextField(query, { query = it }, singleLine = true, modifier = Modifier.weight(1f).testTag("assistant-history-search"),
                        textStyle = TextStyle(color = c.ink, fontSize = 15.sp), cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), decorationBox = { inner ->
                            Box { if (query.isEmpty()) Text("搜索对话", color = c.tertiary, fontSize = 15.sp); inner() }
                        })
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }, modifier = Modifier.size(32.dp)) {
                        Icon(AssistantIcons.Close, "清除搜索", Modifier.size(16.dp), tint = c.secondary)
                    }
                }
                Surface(onClick = { if (chat.newConversation()) onDismiss() }, enabled = canStart, shape = RoundedCornerShape(50),
                    color = if (canStart) c.inverted else c.fillStrong, modifier = Modifier.height(44.dp).testTag("assistant-history-new")) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(AssistantIcons.Plus, null, Modifier.size(17.dp), tint = if (canStart) c.onInverted else c.tertiary)
                        Text("新对话", fontSize = 14.sp, color = if (canStart) c.onInverted else c.tertiary)
                    }
                }
            }
            if (state.generating || state.remoteGenerating || state.stopping) {
                Text("回答正在生成，停止后即可切换或管理对话。", color = c.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            }
            Box(Modifier.padding(top = 12.dp).height(2.dp).fillMaxWidth()) {
                if (state.loadingHistory) LinearProgressIndicator(Modifier.fillMaxSize(), color = c.accent, trackColor = c.fill)
            }
            (state.historyError ?: state.error)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            }
            if (rows.isEmpty() && !state.loadingHistory) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = 48.dp), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(52.dp).background(c.fill, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (query.isBlank()) AssistantIcons.Conversation else AssistantIcons.Search, null, Modifier.size(24.dp), tint = c.tertiary)
                    }
                    Text(if (query.isBlank()) "你的校园问答，会留在这里" else "没有找到相关对话", fontSize = 16.sp, modifier = Modifier.padding(top = 16.dp))
                    Text(if (query.isBlank()) "发起一次对话，就可以随时回来接着聊。" else "试试标题里的其他关键词。",
                        color = c.secondary, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                }
            } else LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("assistant-history-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
                groups.forEach { (group, conversations) ->
                    item(key = "group-$group") {
                        Text(group, color = c.tertiary, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp))
                    }
                    items(conversations, key = { it.id }) { conversation ->
                        HistoryRow(conversation, selected = conversation.id == state.conversationId, enabled = state.ready && !state.busy,
                            onOpen = { if (chat.openConversation(conversation.id)) onDismiss() },
                            onRename = { action = conversation to false }, onDelete = { action = conversation to true })
                    }
                }
                if (state.conversations.size >= 200) item {
                    Text("当前服务展示最近 200 段对话。", color = c.tertiary, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                }
            }
        }
    }
    action?.let { (conversation, deleting) ->
        var title by remember(conversation.id, deleting) { mutableStateOf(conversation.title) }
        AlertDialog(onDismissRequest = { action = null }, containerColor = c.surface,
            title = { Text(if (deleting) "删除这段对话？" else "重命名对话") },
            text = {
                if (deleting) Text("“${conversation.title}”及其中的消息将被删除。", color = c.secondary)
                else OutlinedTextField(title, { if (it.length <= 80) title = it }, label = { Text("对话名称") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("assistant-rename-input"),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = c.borderStrong, focusedBorderColor = c.ink,
                        focusedLabelColor = c.ink, cursorColor = c.accent))
            },
            dismissButton = { TextButton(onClick = { action = null }) { Text("取消", color = c.secondary) } },
            confirmButton = { TextButton(onClick = {
                val accepted = if (deleting) chat.deleteConversation(conversation.id) else chat.renameConversation(conversation.id, title)
                if (accepted) action = null
            }, enabled = !state.busy && (deleting || title.isNotBlank())) {
                Text(if (deleting) "删除" else "保存", color = if (deleting) MaterialTheme.colorScheme.error else c.ink, fontWeight = FontWeight.SemiBold)
            } })
    }
}

@Composable
private fun HistoryRow(conversation: ChatConversationSummary, selected: Boolean, enabled: Boolean,
    onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val c = LocalAssistantColors.current
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp).clip(RoundedCornerShape(12.dp))
        .background(if (selected) c.fillStrong else c.canvas).clickable(enabled = enabled, onClick = onOpen)
        .padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(conversation.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, color = c.ink,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
            val date = remember(conversation.updatedAt) {
                SimpleDateFormat("M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE).format(Date((conversation.updatedAt * 1000).toLong()))
            }
            Text(if (conversation.generating) "正在生成回答" else date, color = if (conversation.generating) c.accent else c.tertiary,
                fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Box {
            IconButton(onClick = { menu = true }, enabled = enabled && !conversation.generating) {
                Icon(AssistantIcons.More, "管理对话：${conversation.title}", Modifier.size(18.dp), tint = c.tertiary)
            }
            DropdownMenu(menu, { menu = false }, containerColor = c.surface, shape = RoundedCornerShape(14.dp)) {
                DropdownMenuItem(text = { Text("重命名") }, leadingIcon = { Icon(AssistantIcons.Rename, null, Modifier.size(17.dp)) },
                    onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("删除对话", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(AssistantIcons.Delete, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onDelete() })
            }
        }
    }
}
