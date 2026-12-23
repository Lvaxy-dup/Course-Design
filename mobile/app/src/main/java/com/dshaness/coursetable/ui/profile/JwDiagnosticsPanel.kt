package com.dshaness.coursetable.ui.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.JwDiagnosticsExport
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 教务失败的「诊断信息」面板（安卓）。
 *
 * 和 iOS 的 JwDiagnosticsView 同一份内容（:core 的 JwDiagnostics 生成）：
 * 最终 URL / HTTP 状态 / 重定向链 / 本次完整参数 / 是否带 CSRF / 响应体前 2000 字。
 * 可以复制，也可以导出 txt（noBackupFilesDir）再分享出去。
 *
 * 默认展开：用户反馈「成绩查询失败」时，希望一眼看到现场，不用再找入口。
 */
@Composable
internal fun JwDiagnosticsPanel(
    text: String,
    onExport: () -> File?,
    modifier: Modifier = Modifier,
    startExpanded: Boolean = true,
) {
    var expanded by rememberSaveable { mutableStateOf(startExpanded) }
    var exporting by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf<File?>(null) }
    var message by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = BorderStroke(1.dp, contentCardStroke()),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("诊断信息", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (expanded) {
                            "最终 URL / 状态 / 重定向 / 参数 / CSRF / 响应体；不含账号密码"
                        } else {
                            "点「展开」查看失败现场，可复制或导出诊断包"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开") }
            }

            if (expanded) {
                // 按钮放正文上方：正文最多 2000 字，别把复制/导出顶到屏幕外。
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        copyText(context, text)
                        message = "诊断信息已复制"
                    }) { Text("复制诊断信息") }

                    TextButton(
                        enabled = !exporting,
                        onClick = {
                            scope.launch {
                                exporting = true
                                message = ""
                                val file = withContext(Dispatchers.IO) { onExport() }
                                exporting = false
                                exported = file
                                message = if (file == null) "导出失败，请稍后重试" else "已导出；点「分享」发出来"
                            }
                        },
                    ) { Text(if (exporting) "正在导出…" else "导出诊断包") }

                    if (exported != null) {
                        TextButton(onClick = {
                            if (!JwDiagnosticsExport.share(context, exported!!)) message = "没有找到可以分享的应用"
                        }) { Text("分享") }
                    }
                }

                Box(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            RoundedCornerShape(11.dp),
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text.ifBlank { "还没有诊断信息。" },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (exported != null) {
                    Text(
                        "文件：" + exported!!.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.isNotBlank()) {
                    Text(message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("教务诊断信息", text))
}
