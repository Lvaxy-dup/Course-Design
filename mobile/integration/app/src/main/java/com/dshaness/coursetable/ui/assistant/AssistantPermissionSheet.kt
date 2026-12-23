package com.dshaness.coursetable.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.assistant.AssistantPermissions

/** AI 能力授权：先说数据去向，再是教务连接状态，最后四个能力开关；每项带 Lucide 图标标签。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantPermissionSheet(
    permissions: AssistantPermissions,
    jwConnected: Boolean,
    jwExpired: Boolean,
    error: Boolean,
    onDismiss: () -> Unit,
    onLogin: () -> Unit,
    onChange: ((AssistantPermissions) -> AssistantPermissions) -> Unit,
) {
    val c = LocalAssistantColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.canvas,
        contentColor = c.ink,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("AI 能力", fontSize = 24.sp, lineHeight = 32.sp, fontFamily = FontFamily.Serif)
                Text("打开后，助手才能在回答时查你的个人数据。", fontSize = 14.sp, color = c.secondary)
            }
            // 数据去向用 OpenUI Callout 的样式：左侧色条，不铺底色。
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(2.dp).fillMaxHeight().background(c.accent.copy(alpha = .7f), RoundedCornerShape(1.dp)))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(AssistantIcons.Lock, null, Modifier.padding(top = 2.dp).size(15.dp), tint = c.secondary)
                    Text("教务账号密码和 Cookie 只留在本机。打开的功能在你提问时，会把回答需要的那次查询结果发给助手服务器和它调用的大模型（DeepSeek），并保存在这段对话里，删除对话会一起删除。",
                        color = c.secondary, fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
            Surface(color = c.surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, c.border)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTag(AssistantIcons.Shield, if (jwConnected) c.accent else c.secondary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("教务连接", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(6.dp).background(if (jwConnected) c.accent else c.tertiary, CircleShape))
                            Text(when {
                                jwConnected -> "已连接，可查询教务数据"
                                jwExpired -> "会话已过期，请重新登录"
                                else -> "尚未连接教务"
                            }, color = c.secondary, fontSize = 13.sp)
                        }
                    }
                    if (!jwConnected) Button(onClick = onLogin, shape = RoundedCornerShape(50), contentPadding = PaddingValues(horizontal = 16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.inverted, contentColor = c.onInverted),
                        modifier = Modifier.height(36.dp).testTag("assistant-jw-login")) {
                        Icon(AssistantIcons.LogIn, null, Modifier.size(15.dp)); Spacer(Modifier.width(6.dp)); Text("登录", fontSize = 14.sp)
                    }
                }
            }
            Surface(color = c.surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, c.border)) {
                Column {
                    PermissionRow(AssistantIcons.Calendar, "个人课表与时间", "查课表与下节课；临时调课、停课或设提醒前会先弹卡确认",
                        permissions.timetableEnabled, "assistant-timetable-permission") { enabled ->
                        onChange { it.copy(timetableEnabled = enabled) }
                    }
                    HorizontalDivider(Modifier.padding(start = 62.dp), color = c.border)
                    PermissionRow(AssistantIcons.Grades, "教务学业与校园查询",
                        "查成绩、考试、排名、空闲教室、评教状态和选课余量" +
                            if (permissions.academicEnabled && !jwConnected) "。实时查询需先登录教务。" else "",
                        permissions.academicEnabled, "assistant-academic-permission") { enabled ->
                        onChange { it.copy(academicEnabled = enabled) }
                    }
                    HorizontalDivider(Modifier.padding(start = 62.dp), color = c.border)
                    PermissionRow(AssistantIcons.Charging, "校园充电桩实时空闲", "查学校各片区充电地点的空闲插口",
                        permissions.chargingEnabled, "assistant-charging-permission") { enabled ->
                        onChange { it.copy(chargingEnabled = enabled) }
                    }
                    HorizontalDivider(Modifier.padding(start = 62.dp), color = c.border)
                    PermissionRow(AssistantIcons.Social, "好友与社团空闲", "查已添加好友的空闲时间，或汇总社团/组织全员无课时段",
                        permissions.socialEnabled, "assistant-social-permission") { enabled ->
                        onChange { it.copy(socialEnabled = enabled) }
                    }
                }
            }
            if (error) Text("授权设置未保存，请重试。", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
    }
}

@Composable
private fun IconTag(icon: ImageVector, tint: androidx.compose.ui.graphics.Color) {
    val c = LocalAssistantColors.current
    Box(Modifier.size(36.dp).background(c.fill, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
    }
}

@Composable
private fun PermissionRow(icon: ImageVector, title: String, caption: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val c = LocalAssistantColors.current
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconTag(icon, if (checked) c.ink else c.tertiary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(caption, color = c.secondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedTrackColor = c.inverted, checkedThumbColor = c.onInverted, checkedBorderColor = c.inverted,
            uncheckedTrackColor = c.fill, uncheckedThumbColor = c.tertiary, uncheckedBorderColor = c.borderStrong,
        ))
    }
}
