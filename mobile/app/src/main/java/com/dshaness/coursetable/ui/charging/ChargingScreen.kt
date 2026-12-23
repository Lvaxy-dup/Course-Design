package com.dshaness.coursetable.ui.charging

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.dshaness.coursetable.charging.ChargingDeviceStatus
import com.dshaness.coursetable.charging.ChargingLocationStatus
import com.dshaness.coursetable.charging.ChargingPort
import com.dshaness.coursetable.charging.ChargingPortState
import com.dshaness.coursetable.charging.ChargingRepository
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.DesignTokens
import com.dshaness.coursetable.ui.theme.chargeIdleColor
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import com.dshaness.coursetable.ui.theme.Hairline
import com.dshaness.coursetable.ui.theme.Kicker
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 校园充电：按地点看来点电充电桩有几个插口空着。
 *
 * 所有页面顶部下拉都归窗帘（MenuPull），这里不做下拉刷新；进页面 / 回到前台自动查（60 秒节流），
 * 右上角按钮手动刷新。失败、旧数据、未知都单独写出来，不显示成「空闲 0」。
 */
@Composable
internal fun ChargingScreen(
    state: ChargingRepository.State,
    active: Boolean,
    onRefresh: (force: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    // 停在充电页时切回 App 也要查一次；不在当前页时什么都不做（主页面常驻组合）。
    LifecycleResumeEffect(active) {
        if (active) onRefresh(false)
        onPauseOrDispose { }
    }
    val snapshot = state.snapshot
    val deviceCount = snapshot.locations.sumOf { it.devices.size }
    val failedCount = snapshot.locations.sumOf { it.failedDeviceCount }
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 20.dp, top = 22.dp, end = 20.dp, bottom = 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回小工具")
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Kicker("CHARGING", color = MaterialTheme.colorScheme.primary)
                    Text("校园充电", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        text = when {
                            snapshot.refreshedAtEpochMs <= 0L -> if (state.busy) "正在查询充电桩…" else "还没有查询"
                            state.busy -> "正在刷新…"
                            // 刷新时刻不等于数据时刻：失败时不能写「更新于」
                            failedCount > 0 && failedCount >= deviceCount ->
                                timeLabel(snapshot.refreshedAtEpochMs, withSeconds = true) + " 查询失败"
                            failedCount > 0 ->
                                "更新于 " + timeLabel(snapshot.refreshedAtEpochMs, withSeconds = true) + "，部分设备查询失败"
                            else -> "更新于 " + timeLabel(snapshot.refreshedAtEpochMs, withSeconds = true)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onRefresh(true) }, enabled = !state.busy) {
                    if (state.busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = "刷新充电桩状态")
                    }
                }
            }
            Hairline()
            }
        }
        for (area in snapshot.areas) {
            if (area.name.isNotEmpty()) {
                item(key = "area:${area.name}") {
                    Text(
                        area.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp).semantics { heading() },
                    )
                }
            }
            items(area.locations, key = { it.location.id }) { status ->
                LocationCard(status, initiallyExpanded = snapshot.locations.size <= 2)
            }
        }
        item {
            Text(
                "共收录 ${snapshot.locations.size} 处充电点、$deviceCount 台设备，名称沿用各平台登记。" +
                    "数据只表示平台报告的状态，不保证现场插口完好或车位空着。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun LocationCard(status: ChargingLocationStatus, initiallyExpanded: Boolean) {
    var expanded by rememberSaveable(status.location.id) { mutableStateOf(initiallyExpanded) }
    val fetched = status.totalCount > 0
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = BorderStroke(1.dp, contentCardStroke()),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(status.location.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    // 片区已经是分组小标题，这里不再重复
                    val subtitle = listOfNotNull(
                        if (status.deviceCount > 1) "${status.deviceCount} 台" else null,
                        if (fetched) "充电中 ${status.chargingCount}" else null,
                        if (fetched && status.unknownCount > 0) "未知 ${status.unknownCount}" else null,
                    ).joinToString(" · ")
                    if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = muted)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            if (fetched) "${status.idleCount}" else "—",
                            fontSize = 30.sp,
                            lineHeight = 32.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (status.idleCount > 0) chargeIdleColor() else muted,
                        )
                        if (fetched) {
                            Text(
                                " / ${status.totalCount}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = muted,
                                modifier = Modifier.padding(bottom = 3.dp),
                            )
                        }
                    }
                    Text("空闲", style = MaterialTheme.typography.labelSmall, color = muted)
                }
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起插口" else "展开插口",
                    tint = muted,
                    modifier = Modifier.padding(start = 8.dp).size(18.dp),
                )
            }
            // 多台的地点只出一行汇总，不然 11 台一起断网就是 11 行红字
            failureSummary(status)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (expanded) {
                val multiple = status.devices.size > 1
                status.devices.forEachIndexed { index, device ->
                    if (multiple) {
                        Text(
                            "第 ${index + 1} 台 · 尾号 ${device.device.suidTail}" + when {
                                device.stale -> " · 查询失败，下面是 ${timeLabel(device.fetchedAtEpochMs)} 的旧数据"
                                device.failed -> " · 查询失败"
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (device.failed) MaterialTheme.colorScheme.error else muted,
                        )
                    }
                    if (device.ports.isNotEmpty()) PortGrid(device.ports, dimmed = device.stale)
                }
                status.devices.filter { !it.failed }.mapNotNull { it.lastActiveEpochSec }.maxOrNull()?.let { seconds ->
                    Text(
                        "设备最近上报 " + timeLabel(seconds * 1000),
                        style = MaterialTheme.typography.labelSmall,
                        color = muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun PortGrid(ports: List<ChargingPort>, dimmed: Boolean) {
    Column(
        Modifier.fillMaxWidth().alpha(if (dimmed) 0.45f else 1f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (row in ports.chunked(PORTS_PER_ROW)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (port in row) PortCell(port, Modifier.weight(1f).fillMaxHeight())
                repeat(PORTS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PortCell(port: ChargingPort, modifier: Modifier) {
    val (color, label) = when (port.state) {
        ChargingPortState.Idle -> chargeIdleColor() to "空闲"
        ChargingPortState.Charging -> MaterialTheme.colorScheme.primary to "充电中"
        ChargingPortState.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant to "未知"
    }
    // 最小 44dp，大字体时按内容撑高（固定高度在 2.0 倍字体下会把状态字裁掉一半）。
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(DesignTokens.RADIUS_SM.dp))
            .background(color.copy(alpha = 0.12f))
            .clearAndSetSemantics { contentDescription = "${port.number} 号插口，$label" }
            .padding(horizontal = 2.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${port.number}", fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = color)
            Text(label, fontSize = 9.sp, lineHeight = 11.sp, color = color, textAlign = TextAlign.Center)
        }
    }
}

private fun failureSummary(status: ChargingLocationStatus): String? {
    val failed = status.devices.distinctBy { it.device.deviceId }.filter { it.failed }
    if (failed.isEmpty()) return null
    if (status.deviceCount == 1) return failureLabel(failed.single())
    val reasons = failed.map { it.error }.distinct().joinToString("；")
    val stale = if (failed.any { it.stale }) "灰色的是旧数据，不计入空闲数。" else ""
    return "${failed.size} 台查询失败：$reasons。$stale"
}

private fun failureLabel(device: ChargingDeviceStatus): String =
    if (device.stale) "${device.error}。下面是 ${timeLabel(device.fetchedAtEpochMs)} 的旧数据，不计入空闲数。"
    else device.error

private const val PORTS_PER_ROW = 6

private fun timeLabel(epochMs: Long, withSeconds: Boolean = false): String {
    val zone = ZoneId.systemDefault()
    val time = Instant.ofEpochMilli(epochMs).atZone(zone)
    val today = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate()
    val clock = if (withSeconds) "HH:mm:ss" else "HH:mm"
    val pattern = if (time.toLocalDate() == today) clock else "M月d日 $clock"
    return time.format(DateTimeFormatter.ofPattern(pattern))
}
