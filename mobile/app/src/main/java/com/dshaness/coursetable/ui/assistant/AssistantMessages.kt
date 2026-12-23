package com.dshaness.coursetable.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.assistant.AssistantShortcut
import com.dshaness.coursetable.assistant.ChatCitation
import com.dshaness.coursetable.assistant.ChatMessage
import com.dshaness.coursetable.assistant.assistantShortcuts
import kotlinx.coroutines.delay

/** 你的提问：右对齐的墨色胶囊；换行后上下留白加大（OpenUI data-multiline）。 */
@Composable
internal fun UserMessage(message: ChatMessage) {
    val c = LocalAssistantColors.current
    var multiline by remember(message.id) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        Surface(shape = RoundedCornerShape(22.dp), color = c.inverted, modifier = Modifier.widthIn(max = minOf(560.dp, maxWidth * .84f))) {
            SelectionContainer {
                Text(message.content, color = c.onInverted, fontSize = 15.sp, lineHeight = 23.sp,
                    onTextLayout = { multiline = it.lineCount > 1 },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = if (multiline) 12.dp else 9.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantMessage(message: ChatMessage, live: Boolean, progress: String, actionsEnabled: Boolean,
    feedbackPending: Boolean, retry: String?, onRetry: (String) -> Unit,
    onFeedback: (Int) -> Unit, onCitation: (ChatCitation) -> Unit, onShortcut: (AssistantShortcut) -> Unit) {
    if (message.role == "user") return UserMessage(message)
    val c = LocalAssistantColors.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AssistantTimeline(message.steps, live, progress, answering = message.content.isNotBlank())
        if (message.content.isNotBlank()) AnswerMarkdown(message.content, final = !live) { id -> message.citations.firstOrNull { it.id == id }?.let(onCitation) }
        else if (!live) Text("这次没有收到完整回答，可以重新提问。", color = c.secondary, fontSize = 15.sp)
        if (message.status in setOf("cancelled", "interrupted", "failed")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(AssistantIcons.Alert, null, Modifier.size(14.dp), tint = c.tertiary)
                Text(when (message.status) { "cancelled" -> "已停止生成"; "interrupted" -> "连接中断，已保留收到的内容"; else -> "这次回答未完成" },
                    color = c.tertiary, fontSize = 12.sp)
            }
        }
        if (!live && message.citations.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp)) {
            message.citations.forEach { citation -> SourceChip(citation) { onCitation(citation) } }
        }
        val shortcuts = if (live) emptyList() else message.steps.assistantShortcuts()
        if (shortcuts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shortcuts.forEach { shortcut ->
                Surface(onClick = { onShortcut(shortcut) }, shape = RoundedCornerShape(50), color = c.surface,
                    border = BorderStroke(1.dp, c.borderStrong), modifier = Modifier.testTag("assistant-shortcut-${shortcut.name.lowercase()}")) {
                    Row(Modifier.padding(start = 13.dp, end = 11.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(shortcut.label, color = c.ink, fontSize = 13.sp)
                        Icon(AssistantIcons.ArrowUpRight, null, Modifier.size(14.dp), tint = c.secondary)
                    }
                }
            }
        }
        if (!live && message.content.isNotBlank()) AnswerActions(message, actionsEnabled, feedbackPending, retry, onRetry, onFeedback)
    }
}

@Composable
private fun SourceChip(citation: ChatCitation, onClick: () -> Unit) {
    val c = LocalAssistantColors.current
    Surface(onClick = onClick, shape = RoundedCornerShape(10.dp), color = c.fill, border = BorderStroke(1.dp, c.border),
        modifier = Modifier.widthIn(max = 280.dp)) {
        Row(Modifier.padding(start = 8.dp, end = 11.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Surface(shape = RoundedCornerShape(5.dp), color = c.accent.copy(alpha = .14f)) {
                Text(citation.id.removePrefix("S"), color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
            }
            Text(citation.title.removePrefix("中国矿业大学徐海学院"), color = c.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AnswerActions(message: ChatMessage, enabled: Boolean, pending: Boolean, retry: String?,
    onRetry: (String) -> Unit, onFeedback: (Int) -> Unit) {
    val c = LocalAssistantColors.current
    var copied by remember(message.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(copied) { if (copied) { delay(1800); copied = false } }
    Row(Modifier.offset(x = (-10).dp), verticalAlignment = Alignment.CenterVertically) {
        ActionButton(if (copied) AssistantIcons.Check else AssistantIcons.Copy, if (copied) "回答已复制" else "复制回答",
            if (copied) c.accent else c.tertiary) {
            val sources = if (message.citations.isEmpty()) "" else "\n\n资料来源：\n" + message.citations.joinToString("\n") { "[${it.id.removePrefix("S")}] ${it.title}" }
            clipboard.setText(AnnotatedString(message.content.replace(Regex("\\[\\[S(\\d+)]]"), "[$1]") + sources)); copied = true
        }
        if (message.status == "completed") {
            ActionButton(AssistantIcons.ThumbUp, "回答有帮助", if (message.feedback == 1) c.accent else c.tertiary, enabled && !pending) {
                onFeedback(if (message.feedback == 1) 0 else 1)
            }
            ActionButton(AssistantIcons.ThumbDown, "回答需要改进", if (message.feedback == -1) c.accent else c.tertiary, enabled && !pending) {
                onFeedback(if (message.feedback == -1) 0 else -1)
            }
        }
        if (retry != null) ActionButton(AssistantIcons.Retry, "重新回答", c.tertiary, enabled) { onRetry(retry) }
        if (copied) Text("已复制", color = c.accent, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp))
    }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp)) {
        Icon(icon, label, Modifier.size(17.dp), tint = if (enabled) tint else tint.copy(alpha = tint.alpha * .5f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CitationSheet(citation: ChatCitation, onDismiss: () -> Unit) {
    val c = LocalAssistantColors.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.canvas, contentColor = c.ink, tonalElevation = 0.dp) {
        LazyColumn(Modifier.fillMaxHeight(.84f), contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(AssistantIcons.Source, null, Modifier.size(16.dp), tint = c.accent)
                    Text("资料来源 ${citation.id.removePrefix("S")}", fontSize = 13.sp, color = c.accent, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(AssistantIcons.Close, "关闭资料来源", Modifier.size(20.dp), tint = c.secondary) }
                }
                Text(citation.title, fontSize = 22.sp, lineHeight = 31.sp, fontWeight = FontWeight.Medium)
                if (citation.edition.isNotBlank()) Text(citation.edition, fontSize = 12.sp, color = c.secondary, modifier = Modifier.padding(top = 8.dp))
            }
            item { HorizontalDivider(color = c.border) }
            item { if (citation.excerpt.isNotBlank()) AnswerMarkdown(citation.excerpt)
                else Text("这条回答引用了这份资料，暂时没有可显示的摘录。", color = c.secondary, fontSize = 14.sp) }
        }
    }
}
