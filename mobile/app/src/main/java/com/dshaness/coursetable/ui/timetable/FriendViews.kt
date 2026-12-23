package com.dshaness.coursetable.ui.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseDisplay
import com.dshaness.coursetable.data.FriendTimetable
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.ui.theme.overlayContainer
import com.dshaness.coursetable.ui.theme.paletteFor

/**
 * 课表页正在看的是谁。null = 看自己的（平时的样子，可编辑）；
 * 非 null = 看好友的（只读，顶部常驻提示条）。
 */
data class TimetableViewer(
    val id: String,
    val name: String,
    /** 提示条第二行：班级 · 几天前更新。 */
    val detail: String,
)

/** 周次标题旁边的「我 ▾ / 小明 ▾」：点开切换看谁的课表。 */
@Composable
internal fun ViewerChip(viewer: TimetableViewer?, onClick: () -> Unit) {
    val isFriend = viewer != null
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (isFriend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (isFriend) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics {
            contentDescription = if (isFriend) "正在看" + viewer!!.name + "的课表，点按切换" else "切换看谁的课表"
        },
    ) {
        Row(
            modifier = Modifier.heightIn(min = 30.dp).padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = viewer?.name ?: "我",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 84.dp),
            )
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

/** 看好友课表时常驻在周次栏下方：说清楚这是谁的、多久前的，并给一键回到自己的。 */
@Composable
internal fun FriendBanner(viewer: TimetableViewer, onBackToMine: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    // 大字体下「只读」不能被省略号吃掉：文案尽量短，放不下就换行
                    text = "「" + viewer.name + "」的课表 · 只读",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (viewer.detail.isNotBlank()) {
                    Text(
                        text = viewer.detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(onClick = onBackToMine) { Text("回到我的") }
        }
    }
}

/** 好友在提示条 / 列表里的第二行：班级 · 几门课 · 几天前更新。 */
internal fun friendDetail(friend: OrgMember, nowEpochMs: Long, withCourseCount: Boolean): String =
    listOfNotNull(
        if (friend.timetableSource == "class") "班级课表参考 · ${friend.sourceTerm}" else null,
        friend.className.takeIf { it.isNotBlank() },
        if (withCourseCount) friend.courses.size.toString() + " 门课" else null,
        FriendTimetable.updatedLabel(friend.importedAtEpochMs, nowEpochMs).takeIf { it.isNotBlank() },
    ).joinToString(" · ")

/**
 * 「看谁的课表」底部弹层：我 + 好友列表 + 扫码添加 / 出示我的二维码。
 * 删好友要二次确认；删的是正在看的那位时由调用方切回「我」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FriendSwitcherSheet(
    friends: List<OrgMember>,
    selectedId: String?,
    nowEpochMs: Long,
    onSelect: (String?) -> Unit,
    onAddFriend: () -> Unit,
    onShowMyQr: () -> Unit,
    onRemove: (OrgMember) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pendingRemove by remember { mutableStateOf<OrgMember?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // 弹层必须实心，否则底下的课表会透上来（第 33 / 50 节）
        containerColor = overlayContainer(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "看谁的课表",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                text = "课表保存在本机，可离线查看。按班级重新查询或再扫个人二维码，可更新对应课表。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 8.dp),
            )

            ViewerRow(
                name = "我",
                detail = "我的课表（可编辑）",
                avatar = "我",
                selected = selectedId == null,
                onClick = { onSelect(null) },
            )
            friends.forEach { friend ->
                HorizontalDivider(
                    modifier = Modifier.padding(start = 76.dp, end = 24.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                ViewerRow(
                    name = friend.name,
                    detail = friendDetail(friend, nowEpochMs, withCourseCount = true),
                    avatar = friend.name.trim().take(1),
                    selected = selectedId == friend.id,
                    onClick = { onSelect(friend.id) },
                    onRemove = { pendingRemove = friend },
                )
            }

            if (friends.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("还没有好友", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "点「添加朋友课表」按班级查询；也可让同学打开「我的 → 我的课表二维码」后扫码导入个人课表；" +
                                "截图发给你也可以，从相册选。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.size(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(onClick = onAddFriend, modifier = Modifier.weight(1f)) {
                    Text("添加朋友课表", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = onShowMyQr, modifier = Modifier.weight(1f)) {
                    Text("我的二维码", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    pendingRemove?.let { friend ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            containerColor = overlayContainer(),
            title = { Text("删除好友") },
            text = { Text("把「" + friend.name + "」和他的课表从这台手机上删掉？之后可按班级查询或扫码重新添加。") },
            confirmButton = {
                TextButton(onClick = {
                    onRemove(friend)
                    pendingRemove = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { pendingRemove = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ViewerRow(
    name: String,
    detail: String,
    avatar: String,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val palette = paletteFor(name)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp).background(palette.container, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(avatar.ifBlank { "?" }, color = palette.content, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RadioButton(selected = selected, onClick = null)
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Outlined.Close, contentDescription = "删除好友" + name)
            }
        } else {
            // 和带删除按钮的行对齐单选框
            Spacer(Modifier.width(48.dp))
        }
    }
}

/** 好友课程的只读详情：没有编辑、没有删除，免得误以为能改别人的课。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FriendCourseSheet(course: Course, friendName: String, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val palette = paletteFor(course.name, course.colorIndex)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = overlayContainer(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "「" + friendName + "」的课 · 只读",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(palette.container, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = CourseDisplay.title(course),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            DetailLine("时间", CourseDisplay.whenLabel(course))
            DetailLine("周次", CourseDisplay.weeks(course))
            DetailLine("教师", CourseDisplay.value(course.teacher))
            DetailLine("教室", CourseDisplay.value(course.location))
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}
