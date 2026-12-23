package com.dshaness.coursetable.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.R
import com.dshaness.coursetable.ui.theme.PrimaryTabIcons
import com.dshaness.coursetable.ui.theme.DownloadIcon

/**
 * 页面。
 *
 * [primary] 的五个进**底部标签栏**（课表 / 助手 / 成绩 / 小工具 / 我的）；
 * 下拉窗帘包含「课程 / 导入」，设置放在「我的」页名片右上角。
 *
 * 主页由 PrimaryTabBar 和主 Pager 共享连续切换进度；底栏顺序就是枚举顺序。
 */
internal enum class Tab(val label: String, val icon: ImageVector, val primary: Boolean = false) {
    Timetable("课表", PrimaryTabIcons.Timetable, primary = true),
    Assistant("助手", PrimaryTabIcons.Assistant, primary = true),
    Grades("成绩", PrimaryTabIcons.Grades, primary = true),
    Tools("小工具", PrimaryTabIcons.Tools, primary = true),
    Profile("我的", PrimaryTabIcons.Profile, primary = true),
    Courses("课程", Icons.AutoMirrored.Filled.List),
    // 自绘下载图标（箭头向下 + 托盘），和 iOS 同一个形状；见 :core AppIconGeometry
    Import("导入", DownloadIcon),
}

/**
 * 课表标签下的子页（课程 / 导入）。
 *
 * 它们以前是顶层 Tab，系统返回会直接退出 App（用户真机反馈）；现在和「我的 → 设置」一样
 * 是标签自己的路由栈：返回先回课表，底栏仍高亮「课表」，推进动画复用
 * [com.dshaness.coursetable.ui.profile.secondaryNavTransition]（220ms）。
 */
/** 课表的子页。FriendScan / MyQr 是「看谁的课表」弹层进去的：扫码加好友、出示我的二维码。 */
internal enum class TimetableRoute { Courses, Import, FriendScan, MyQr }

/** 下拉窗帘满开高度：一行（「徐小助 + 问候语」+ 两个图标）。 */
internal val CURTAIN_HEIGHT = 64.dp

/**
 * 下拉「窗帘」：藏在卡片**后面**，卡片往下平移多少就露出多少。
 *
 * 手感全部复用 :core 的 [MenuPullPhysics]（跟手弹簧 / 速度预测 / 橡皮筋 / 松手吸附），
 * 和旧版下拉菜单、以及 iOS 的 `MenuPullModel` 是同一份实现。这里只做两件事：
 * - [menuReveal]：把布局高度设成「当前拉出多少」，内容仍按满开高度测量（文字/图标不会被压扁）；
 * - 一行的内容：左边 App 名 + 问候语，右边「课程 / 导入」两个图标
 *   （默认完全藏在卡片后面）。
 */
@Composable
internal fun CurtainPanel(
    pull: MenuPull,
    greeting: String,
    selected: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            // clip 必须在 menuReveal **外面**：menuReveal 把内容按满开高度测量，
            // 只有外面的 clip 才真的把「还没拉出来」的部分裁掉、也不让它接触摸。
            .clipToBounds()
            .menuReveal(pull),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(CURTAIN_HEIGHT)
                // 面板保持透明，与圆角外共同露出 TableBackground 的暖灰底。
                // 面板本身也能拖（上滑收起），和卡片上的手势共用同一份物理层
                .then(pull.dragModifier)
                // 点面板空白处收起；两个图标是自己的 clickable，会先吃掉点击
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { pull.animateTo(false) }
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                // 「徐小助」字号/样式保持原样
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                // 只放大问候语（16 → 24sp）；行高一起给，面板高度仍是 64dp 一行
                Text(
                    text = greeting.ifBlank { "你好" },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                    ),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            for (tab in Tab.entries) {
                // 「设置」已挪进「我的」页（名片右上角齿轮），面板里只放 课程 / 导入
                if (tab.primary) continue
                HeaderAction(
                    icon = tab.icon,
                    label = tab.label,
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                )
            }
        }
    }
}

/** 课表顶部的小提示：告诉第一次用的人可以下拉。 */
@Composable
internal fun PullHint(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "下拉更多课表功能",
            fontSize = 9.sp,
            lineHeight = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        )
        Icon(
            imageVector = Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.size(11.dp),
        )
    }
}

/** 顶栏里的一个图标按钮。颜色全部走主题令牌，深浅色都不会出现看不见的情况。 */
@Composable
private fun HeaderAction(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(19.dp),
        )
    }
}
