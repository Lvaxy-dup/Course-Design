package com.dshaness.coursetable.management

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dshaness.coursetable.BuildConfig
import com.dshaness.coursetable.R
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.profile.IconChip
import com.dshaness.coursetable.ui.theme.DownloadIcon
import com.dshaness.coursetable.ui.theme.Hairline
import com.dshaness.coursetable.ui.theme.HeroCard
import com.dshaness.coursetable.ui.theme.IconTone
import com.dshaness.coursetable.ui.theme.Kicker
import com.dshaness.coursetable.ui.theme.contentCardStroke
import com.dshaness.coursetable.ui.theme.overlayContainer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun VersionCard(manager: AppManagement, state: ManagementState) {
    val bootstrap = state.bootstrap
    val release = bootstrap?.release?.takeIf { bootstrap.hasUpdate(BuildConfig.VERSION_CODE) }
    HeroCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppMark(48.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Kicker("徐小助 · 当前版本")
                    Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.message.ifBlank { "打开 App 时会自动检查" }, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { manager.refresh(manual = true) }, enabled = !state.busy && state.configured) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.Refresh, contentDescription = "检查更新")
                }
            }
            if (release != null) {
                Hairline()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Kicker("新版本 ${release.versionName}", color = MaterialTheme.colorScheme.primary)
                    Text(release.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (release.notes.isNotBlank()) {
                        Text(release.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (bootstrap.mustUpdate(BuildConfig.VERSION_CODE)) ForcedReason(bootstrap.reason)
                }
                val transfer by manager.transfer.collectAsState()
                UpdateProgress(transfer)
                UpdateButton(manager, release, transfer, Modifier.fillMaxWidth())
            }
        }
    }
}

/** 小猫图标：前景图的安全区是 66/108，放大 1.5 倍裁进圆角白底（和新手引导同一个做法）。 */
@Composable
internal fun AppMark(size: androidx.compose.ui.unit.Dp) {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(Modifier.size(size).clip(shape).background(Color.White).border(1.dp, contentCardStroke(), shape), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(size * 1.5f))
    }
}

@Composable
private fun ForcedReason(reason: String) {
    Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.error.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp))
}

/** 「11月2日」；不是今年的带上年份。 */
internal fun dateLabel(epochSeconds: Long): String {
    val date = Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).toLocalDate()
    val md = "${date.monthValue}月${date.dayOfMonth}日"
    return if (date.year == LocalDate.now().year) md else "${date.year}年$md"
}

/** 有新版本时冷启动弹一次；普通更新点「稍后」当天不再弹，强制更新关不掉。 */
@Composable
fun ManagementUpdatePrompt(manager: AppManagement) {
    val state by manager.state.collectAsState()
    val transfer by manager.transfer.collectAsState()
    val bootstrap = state.bootstrap ?: return
    val release = bootstrap.release ?: return
    if (!bootstrap.hasUpdate(BuildConfig.VERSION_CODE)) return
    val forced = bootstrap.mustUpdate(BuildConfig.VERSION_CODE)
    var dismissed by remember(release.versionCode) { mutableStateOf(manager.snoozed(release.versionCode)) }
    if (!forced && dismissed) return
    val later = { manager.snooze(release.versionCode); dismissed = true }
    Dialog(
        onDismissRequest = { if (!forced) later() },
        properties = DialogProperties(
            dismissOnBackPress = !forced,
            dismissOnClickOutside = !forced,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 400.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = overlayContainer(),
            contentColor = colors.onSurface,
        ) {
            Column {
                val scroll = rememberScrollState()
                // 内容过长时只滚动正文，下载、安装和重新检查始终可操作。
                Column(Modifier.weight(1f, fill = false).heightIn(max = 560.dp).verticalScroll(scroll)) {
                    UpdateHeader(release, forced)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (forced) ForcedReason(bootstrap.reason)
                        if (release.title.isNotBlank()) {
                            Text(release.title, style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                        }
                        if (release.notes.isNotBlank()) {
                            Text(release.notes.trim(), style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (scroll.canScrollForward || scroll.canScrollBackward) {
                    Hairline()
                    Spacer(Modifier.height(12.dp))
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    UpdateProgress(transfer)
                    UpdateButton(manager, release, transfer, Modifier.fillMaxWidth().heightIn(min = 50.dp))
                    if (forced) {
                        TextButton(onClick = { manager.refresh(true) }, enabled = !state.busy) {
                            Text(if (state.busy) "正在检查…" else "重新检查")
                        }
                    } else {
                        TextButton(onClick = later) { Text("稍后再说", color = colors.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateHeader(release: AppRelease, forced: Boolean) {
    val colors = MaterialTheme.colorScheme
    val tint = if (forced) colors.primary else colors.secondary
    BoxWithConstraints(Modifier.fillMaxWidth().background(tint.copy(alpha = 0.10f))) {
        // 优先给标题留空间。放大字体或窄屏时先缩小插画，再隐藏。
        val available = maxWidth - 42.dp - 136.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val art = if (available >= 88.dp) available.coerceAtMost(160.dp) else 0.dp
        if (art > 0.dp) {
            Image(painterResource(R.drawable.update_flight), contentDescription = null,
                modifier = Modifier.align(Alignment.BottomEnd).width(art).aspectRatio(152f / 108))
        }
        Column(Modifier.padding(start = 22.dp, end = art + 10.dp, top = 22.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (forced) "更新后继续使用" else "发现新版本",
                color = tint, style = MaterialTheme.typography.labelLarge)
            Text("徐小助 " + release.versionName, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun UpdateProgress(transfer: UpdateTransfer) {
    val colors = MaterialTheme.colorScheme
    if (transfer.busy) {
        val fraction = (transfer.bytes.toFloat() / transfer.total.coerceAtLeast(1)).coerceIn(0f, 1f)
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (transfer.bytes < transfer.total) "正在下载 · ${(fraction * 100).toInt()}%" else "正在校验安装包…",
                style = MaterialTheme.typography.labelLarge, color = colors.secondary)
            LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth(),
                color = colors.secondary, trackColor = colors.secondaryContainer)
        }
    } else if (transfer.message.isNotBlank()) {
        Text(transfer.message, modifier = Modifier.padding(bottom = 10.dp),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun UpdateButton(manager: AppManagement, release: AppRelease, transfer: UpdateTransfer, modifier: Modifier = Modifier) {
    val ready = transfer.release?.sha256 == release.sha256 && transfer.file != null
    when {
        transfer.busy -> OutlinedButton(onClick = manager::cancelDownload, modifier = modifier) { Text("取消下载") }
        ready -> Button(onClick = manager::install, modifier = modifier) { Text("安装更新") }
        else -> Button(onClick = manager::download, modifier = modifier) {
            Icon(DownloadIcon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("下载更新 · ${"%.1f".format(release.size / 1048576.0)} MB")
        }
    }
}

/** 维护提示卡：功能自己的图标 +「×× 暂时维护中」+ 后台写的原因。 */
@Composable
fun MaintenanceCard(feature: String, message: String, icon: ImageVector, modifier: Modifier = Modifier) {
    HeroCard(modifier) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconChip(icon, IconTone.Ochre, size = 48.dp, iconSize = 26.dp)
            Text("${feature}暂时维护中", style = MaterialTheme.typography.headlineSmall)
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Hairline()
            Text("课表、成绩和其他功能照常使用。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 整页维护：页头和原页面一样（小工具里的带返回箭头），下面一张维护卡。 */
@Composable
fun MaintenancePage(
    kicker: String,
    title: String,
    message: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 20.dp, top = 22.dp, end = 20.dp, bottom = 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // 没有副标题，箭头跟标题那一行对齐（居中会偏到眉标和标题中间）
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    if (onBack != null) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回小工具") }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Kicker(kicker, color = MaterialTheme.colorScheme.primary)
                        Text(title, style = MaterialTheme.typography.headlineLarge)
                    }
                }
                Hairline()
            }
        }
        item { MaintenanceCard(title, message, icon) }
    }
}
