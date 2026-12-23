package com.dshaness.coursetable.ui.imports

import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.PageHeading
import com.dshaness.coursetable.ui.theme.PagePadding
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.ui.ImportUiState

private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

@Composable
fun ImportScreen(
    state: ImportUiState,
    onPickPdf: (android.net.Uri) -> Unit,
    onPasteText: (String) -> Unit,
    onCommit: (replace: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onManualAdd: () -> Unit,
    onOpenJwImport: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val pdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(onPickPdf) }

    var showPasteDialog by remember { mutableStateOf(false) }

    // 解析完的预览是可关闭的东西：系统返回先关预览（不要直接弹「再按一次退出」）。
    BackHandler(enabled = active && state.hasPreview) { onDismiss() }

    if (state.hasPreview) {
        ImportPreview(
            state = state,
            onCommit = onCommit,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = PagePadding, top = 16.dp, end = PagePadding, bottom = 16.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { PageHeading("导入课表", "选一种方式，把这学期的课程带进来。", kicker = "IMPORT") }

        if (state.parsing) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.width(20.dp).height(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("正在解析 ${state.sourceName}…")
                }
            }
        }

        state.error?.let { message ->
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Info, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }

        item {
            ImportCard(
                icon = Icons.Filled.Refresh,
                title = "从教务系统导入",
                description = "登录教务账号，直接读取课表并与成绩查询共享会话",
                badge = "推荐",
                onClick = onOpenJwImport,
            )
        }
        item {
            ImportCard(
                icon = Icons.AutoMirrored.Filled.List,
                title = "从 PDF 导入",
                description = "选择教务系统导出的课表 PDF",
                onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
            )
        }
        item {
            ImportCard(
                icon = Icons.AutoMirrored.Filled.List,
                title = "粘贴文本",
                description = "从教务系统网页上复制的课表文字",
                onClick = { showPasteDialog = true },
            )
        }
        item {
            ImportCard(
                icon = Icons.Filled.Add,
                title = "手动添加",
                description = "直接新建一节课",
                onClick = onManualAdd,
            )
        }
        item {
            ComingSoonCard(
                title = "从截图 / 照片导入",
                description = "图片识别功能即将开放",
            )
        }
    }

    if (showPasteDialog) {
        PasteTextDialog(
            onDismiss = { showPasteDialog = false },
            onConfirm = {
                showPasteDialog = false
                onPasteText(it)
            },
        )
    }
}

@Composable
private fun ImportPreview(
    state: ImportUiState,
    onCommit: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val courses = state.result?.courses.orEmpty()
    Column(modifier = modifier.fillMaxSize().padding(bottom = LocalPrimaryTabInset.current)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "识别到 ${courses.size} 节课",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "来源：${state.sourceName}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.result?.warnings?.takeIf { it.isNotEmpty() }?.let { warnings ->
                Spacer(Modifier.height(8.dp))
                warnings.forEach {
                    Text(
                        text = "· $it",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        HorizontalDivider()

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(courses, key = { it.id }) { course ->
                PreviewRow(course)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }

        Surface(tonalElevation = 3.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onCommit(false) }) { Text("追加") }
                Button(onClick = { onCommit(true) }) { Text("覆盖导入") }
            }
        }
    }
}

@Composable
private fun PreviewRow(course: Course) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = course.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${WEEKDAY_LABELS[course.weekday - 1]} ${course.periodText}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val detail = listOf(course.weeksLabel, course.location, course.teacher)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (detail.isNotBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ImportCard(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
    badge: String? = null,
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (badge != null) MaterialTheme.colorScheme.primaryContainer else contentCardFill()),
        border = BorderStroke(1.dp, if (badge != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else contentCardStroke())) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
                    if (badge != null) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ComingSoonCard(title: String, description: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PasteTextDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
        title = { Text("粘贴课表文字") },
        text = {
            Column {
                Text(
                    text = "把教务系统网页上的课表整段复制过来，含「周二」「(1-2节)」这类标记最好认。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    placeholder = { Text("高等数学\n(1-2节)1-16周/场地:教三-201/教师:张三") },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
            ) { Text("解析") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
