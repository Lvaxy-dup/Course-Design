package com.dshaness.coursetable.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.AvailabilityCell
import com.dshaness.coursetable.data.AvailabilityMember
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.OrgAvailability
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.Organization
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.epochMillisLabel
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import com.dshaness.coursetable.ui.theme.overlayContainer

/**
 * 「我的组织」的三块原生界面（列表 / 详情 / 可用性表）。
 *
 * 视觉沿用「我的」页那套：`contentCardFill` 卡片 + 1dp 描边 + 16dp 内边距，
 * 不新造颜色、不新造圆角。二维码/扫码在 [OrgShareScreens.kt]。
 */

// ------------------------------------------------------------------ 列表

@Composable
internal fun OrgListBody(
    orgs: OrgData,
    onCreate: (String) -> Organization?,
    onOpen: (Organization) -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OrgCard {
            OrgActionRow(
                title = "创建组织",
                subtitle = "起个名字，之后让同学扫码加入",
                onClick = { showCreate = true },
            )
        }

        if (orgs.organizations.isEmpty()) {
            OrgCard {
                Text(
                    text = "还没有组织。创建之后，把你的二维码给同学扫，或者扫同学的二维码，" +
                        "他们的课表就会出现在「一周可用性」里。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            orgs.organizations.forEach { org ->
                OrgCard {
                    OrgActionRow(
                        title = org.name,
                        subtitle = orgSummary(org),
                        onClick = { onOpen(org) },
                    )
                }
            }
        }
    }

    if (showCreate) {
        CreateOrgDialog(
            onDismiss = { showCreate = false },
            onCreate = { name ->
                val created = onCreate(name)
                if (created == null) {
                    false
                } else {
                    showCreate = false
                    onOpen(created)
                    true
                }
            },
        )
    }
}

private fun orgSummary(org: Organization): String {
    val members = "我" + if (org.members.isEmpty()) "" else " + " + org.members.size + " 位成员"
    val created = epochMillisLabel(org.createdAtEpochMs)
    return if (created.isBlank()) members else members + " · 创建于 " + created
}

@Composable
private fun CreateOrgDialog(
    onDismiss: () -> Unit,
    /** 返回 true 表示创建成功（对话框关闭并由调用方跳详情）。 */
    onCreate: (String) -> Boolean,
) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        // 浮层要实心（和「我的」页两个确认框一样，深色下不能透出底下的课表）
        containerColor = overlayContainer(),
        title = { Text("创建组织") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "给这个小组起个名字（最多 30 个字）。所有数据只存在这台手机上。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    singleLine = true,
                    label = { Text("组织名称") },
                    placeholder = { Text("例如：算法小组") },
                    isError = error != null,
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!onCreate(name)) error = "名字不能为空，也不能和已有组织重名"
                },
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ------------------------------------------------------------------ 详情

@Composable
internal fun OrgDetailBody(
    org: Organization?,
    data: TimetableData,
    cache: JwCache,
    orgs: OrgData,
    onOpenQr: () -> Unit,
    onOpenScan: () -> Unit,
    onRemoveMember: (String) -> Unit,
    onDeleteOrg: () -> Unit,
) {
    if (org == null) {
        OrgCard {
            Text(
                text = "这个组织已经不在了，返回上一级重新选择。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }

    val myName = myDisplayName(orgs, cache)
    val myClass = orgs.selfClassName.ifBlank { cache.profile?.className.orEmpty() }
    var memberToRemove by remember { mutableStateOf<OrgMember?>(null) }
    var confirmExit by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OrgCard {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = org.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "我 + " + org.members.size + " 位成员 · 全部存在本机",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OrgCard {
            OrgActionRow(
                title = "我的课表二维码",
                subtitle = "同学扫我：姓名 + 班级 + 我的课表",
                onClick = onOpenQr,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            OrgActionRow(
                title = "导入成员",
                subtitle = "按班级查询，或扫描个人课表二维码",
                onClick = onOpenScan,
            )
        }

        OrgCard {
            MemberRow(name = myName, className = myClass, isMe = true)
            org.members.forEach { member ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MemberRow(
                    name = member.name,
                    className = member.className + if (member.timetableSource == "class") " · 班级课表参考 · ${member.sourceTerm}" else "",
                    isMe = false,
                    onRemove = { memberToRemove = member },
                )
            }
        }

        AvailabilityCard(data = data, org = org, myName = myName)

        OrgCard {
            Surface(
                onClick = { confirmExit = true },
                color = Color.Transparent,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "退出组织",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "会把这台手机上的组织与成员数据一起清掉",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    memberToRemove?.let { member ->
        AlertDialog(
            onDismissRequest = { memberToRemove = null },
            containerColor = overlayContainer(),
            title = { Text("移除成员") },
            text = { Text("把「" + member.name + "」和他的课表从「" + org.name + "」里删掉？删掉之后可用性表会立刻更新。") },
            confirmButton = {
                TextButton(onClick = {
                    onRemoveMember(member.id)
                    memberToRemove = null
                }) { Text("移除") }
            },
            dismissButton = { TextButton(onClick = { memberToRemove = null }) { Text("取消") } },
        )
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            containerColor = overlayContainer(),
            title = { Text("退出组织") },
            text = { Text("「" + org.name + "」和里面的成员课表会从这台手机删掉，不能恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmExit = false
                    onDeleteOrg()
                }) { Text("退出并删除") }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("取消") } },
        )
    }
}

private fun myDisplayName(orgs: OrgData, cache: JwCache): String {
    val fromOrg = orgs.selfName
    if (fromOrg.isNotBlank()) return fromOrg
    val fromProfile = cache.profile?.name.orEmpty()
    return fromProfile.ifBlank { "我" }
}

@Composable
private fun MemberRow(
    name: String,
    className: String,
    isMe: Boolean,
    onRemove: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 头像位置放姓名首字，和「我的」名片同一套观感
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.trim().take(1).ifBlank { "?" },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isMe && name != "我") {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "我",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            if (className.isNotBlank()) {
                Text(
                    text = className,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!isMe && onRemove != null) {
            TextButton(onClick = onRemove) {
                Text("移除", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

// ------------------------------------------------------------------ 可用性表

@Composable
private fun AvailabilityCard(data: TimetableData, org: Organization, myName: String) {
    var week by remember(data.semester.startDate) { mutableStateOf(OrgAvailability.currentWeek(data.semester, System.currentTimeMillis())) }
    val selectedWeek = week.coerceIn(1, data.semester.totalWeeks.coerceAtLeast(1))
    val rows = OrgAvailability.tableForWeek(org, data, myName, selectedWeek)

    OrgCard {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "一周可用性",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { week = selectedWeek - 1 }, enabled = selectedWeek > 1) { Text("上一周") }
                Text("第 $selectedWeek 周")
                TextButton(onClick = { week = selectedWeek + 1 }, enabled = selectedWeek < data.semester.totalWeeks) { Text("下一周") }
            }
            Text(
                text = "行 = 周一到周日，列 = 上午 / 下午；列出这个时间段有课的成员",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))

            // 表头：左边窄标签格 + 上午/下午两列
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(40.dp))
                Text(
                    text = "上午",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "下午",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            rows.forEachIndexed { index, row ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 9.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(40.dp),
                    )
                    AvailabilityCellText(row.morning, Modifier.weight(1f))
                    AvailabilityCellText(row.afternoon, Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "上午 = 12:00 前；下午 = 12:00 起（18:00 后的课暂归下午）。" +
                    "按所选周和各成员开学日期计算。班级课表仅作参考，可能不含个人选课差异；旧二维码缺周次的数据仍需重新导入。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AvailabilityCellText(cell: AvailabilityCell, modifier: Modifier = Modifier) {
    Text(
        text = cell.text,
        style = MaterialTheme.typography.bodySmall,
        color = if (cell.busy) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier.padding(end = 6.dp),
    )
}

// ------------------------------------------------------------------ 小零件

@Composable
private fun OrgCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(content = content)
    }
}

@Composable
private fun OrgActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
