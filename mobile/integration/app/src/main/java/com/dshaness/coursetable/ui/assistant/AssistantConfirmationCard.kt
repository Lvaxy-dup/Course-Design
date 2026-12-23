package com.dshaness.coursetable.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.assistant.AssistantConfirmationUi
import com.dshaness.coursetable.ui.theme.LucideIconGeometry

/** 写操作确认卡：图标标签 + 标题 + 课程，下面是改动摘要；「确认执行」用反色主按钮。 */
@Composable
internal fun AssistantConfirmationCard(
    confirmation: AssistantConfirmationUi,
    onConfirm: () -> Unit,
    onDecline: () -> Unit,
) {
    val c = LocalAssistantColors.current
    val shape = RoundedCornerShape(20.dp)
    val icon = AssistantIcons.of(if ("提醒" in confirmation.title) LucideIconGeometry.REMINDER else LucideIconGeometry.ADJUST)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .shadow(12.dp, shape, ambientColor = c.ink.copy(alpha = .06f), spotColor = c.ink.copy(alpha = .10f))
            .testTag("assistant-confirm-card"),
        shape = shape, color = c.surface, border = BorderStroke(1.dp, c.borderStrong),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).background(c.accent.copy(alpha = .12f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(18.dp), tint = c.accent)
                }
                Column(Modifier.weight(1f)) {
                    Text(confirmation.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                    Text(confirmation.courseName, fontSize = 13.sp, color = c.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(confirmation.summary, fontSize = 14.sp, lineHeight = 21.sp, color = c.ink)
                Text(confirmation.footnote, fontSize = 12.sp, lineHeight = 18.sp, color = c.tertiary)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDecline, modifier = Modifier.weight(1f).height(42.dp).testTag("assistant-confirm-decline"),
                    border = BorderStroke(1.dp, c.borderStrong), shape = RoundedCornerShape(50)) {
                    Text("取消", color = c.ink, fontSize = 14.sp)
                }
                Button(onClick = onConfirm, modifier = Modifier.weight(1f).height(42.dp).testTag("assistant-confirm-accept"), shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = c.inverted, contentColor = c.onInverted)) {
                    Text("确认执行", fontSize = 14.sp)
                }
            }
        }
    }
}
