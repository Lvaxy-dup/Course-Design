package com.dshaness.coursetable.ui.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.charging.ChargingRepository
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.charging.ChargingScreen
import com.dshaness.coursetable.ui.theme.PrimaryTabIcons
import com.dshaness.coursetable.ui.theme.ToolIcons
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke

internal const val TOOL_CHARGING = "charging"
private const val TOOL_SNORE = "snore"
internal const val TOOL_SELECTION = "selection"
internal const val TOOL_EVALUATION = "evaluation"
internal const val TOOL_ROOMS = "rooms"

/**
 * 「小工具」页：先放充电，后面再加别的。每个工具自己是一页，返回回到工具列表。
 */
@Composable
internal fun ToolsScreen(
    chargingState: ChargingRepository.State,
    active: Boolean,
    onRefreshCharging: (force: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    chargingMaintenance: String? = null,
    onShowMessage: (String) -> Unit = {},
    openingTool: String? = null,
    onToolOpened: () -> Unit = {},
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(active, openingTool) {
        if (active && openingTool != null) {
            selected = openingTool
            onToolOpened()
        }
    }
    BackHandler(enabled = active && selected != null) { selected = null }

    when (selected) {
        TOOL_ROOMS -> RoomScreen(active = active, onBack = { selected = null }, modifier = modifier)
        TOOL_EVALUATION -> EvaluationScreen(active = active, onBack = { selected = null }, modifier = modifier)
        TOOL_SELECTION -> SelectionScreen(active = active, onBack = { selected = null }, onShowMessage = onShowMessage, modifier = modifier)
        TOOL_CHARGING -> if (chargingMaintenance != null) {
            com.dshaness.coursetable.management.MaintenancePage(
                kicker = "CHARGING", title = "校园充电", message = chargingMaintenance,
                icon = com.dshaness.coursetable.ui.profile.ProfileIcons.of(com.dshaness.coursetable.ui.theme.ProfileIconGeometry.CHARGE), modifier = modifier, onBack = { selected = null },
            )
        } else ChargingScreen(
            state = chargingState,
            active = active,
            onRefresh = onRefreshCharging,
            modifier = modifier,
            onBack = { selected = null },
        )
        TOOL_SNORE -> SnoreMeterScreen(
            active = active,
            modifier = modifier,
            onBack = { selected = null },
        )
        else -> ToolsHome(
            modifier = modifier,
            onOpenCharging = { selected = TOOL_CHARGING },
            onOpenSnore = { selected = TOOL_SNORE },
            onOpenSelection = { selected = TOOL_SELECTION },
            onOpenEvaluation = { selected = TOOL_EVALUATION },
            onOpenRooms = { selected = TOOL_ROOMS },
        )
    }
}

@Composable
private fun ToolsHome(
    modifier: Modifier,
    onOpenCharging: () -> Unit,
    onOpenSnore: () -> Unit,
    onOpenSelection: () -> Unit,
    onOpenEvaluation: () -> Unit,
    onOpenRooms: () -> Unit,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = 20.dp,
            top = 22.dp,
            end = 20.dp,
            bottom = 24.dp + LocalPrimaryTabInset.current,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("小工具", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "课表之外的小帮手",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            ToolCard("选课助手", "选教学班、整理待选清单，在开放时间内选课", ToolIcons.Selection, onOpenSelection)
        }
        item {
            ToolCard("教学评价", "读取本学期问卷，逐位老师填写并确认提交", ToolIcons.Evaluation, onOpenEvaluation)
        }
        item {
            ToolCard("空闲教室", "按校区、周次与节次，找一间自习空间", ToolIcons.Rooms, onOpenRooms)
        }
        item {
            ToolCard(
                title = "校园充电",
                subtitle = "看教学楼、宿舍区充电桩有几个插口空着",
                icon = PrimaryTabIcons.Charging,
                onClick = onOpenCharging,
            )
        }
        item {
            ToolCard(
                title = "舍友呼噜分贝仪",
                subtitle = "用麦克风估算呼噜声有多响，记录峰值和平均",
                icon = PrimaryTabIcons.Mic,
                onClick = onOpenSnore,
            )
        }
        item {
            Text(
                "更多小工具会陆续放进来。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun ToolCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
