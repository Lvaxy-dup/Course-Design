package com.dshaness.coursetable.ui.tools

import android.Manifest
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 舍友呼噜分贝仪：用手机麦克风估算环境声压级。
 *
 * 手机麦克风没有校准，所以显示的是相对估算值（dBFS + 固定偏移），不是专业声级计。
 * 只在本页可见、正在录音时读麦克风，离开页面或停止就释放 AudioRecord。
 */
@Composable
internal fun SnoreMeterScreen(
    active: Boolean,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted = it }

    var recording by remember { mutableStateOf(false) }
    var decibel by remember { mutableFloatStateOf(30f) }
    var peak by remember { mutableFloatStateOf(0f) }
    var average by remember { mutableFloatStateOf(0f) }
    var sampleCount by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }

    // 离开小工具标签时不能继续占用麦克风。
    LaunchedEffect(active) {
        if (!active) recording = false
    }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { recording = false }
    }

    LaunchedEffect(recording, granted) {
        if (!recording || !granted) return@LaunchedEffect
        error = ""
        withContext(Dispatchers.IO) {
            val minBuffer = AudioRecord.getMinBufferSize(
                44_100,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)
            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    44_100,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 2,
                )
            }.getOrNull()
            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                record?.release()
                withContext(Dispatchers.Main) {
                    error = "麦克风打不开，可能被其他应用占用"
                    recording = false
                }
                return@withContext
            }
            val buffer = ShortArray(2048)
            var lastUpdate = 0L
            var sumDb = 0.0
            var samples = 0
            try {
                record.startRecording()
                while (isActive && recording) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    var sumSquares = 0.0
                    for (i in 0 until read) {
                        val v = buffer[i].toDouble()
                        sumSquares += v * v
                    }
                    val rms = sqrt(sumSquares / read)
                    val dbfs = 20.0 * log10(max(rms, 1.0) / 32767.0)
                    val spl = (dbfs + 100.0).coerceIn(30.0, 110.0)
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 120) {
                        lastUpdate = now
                        sumDb += spl
                        samples += 1
                        val avg = (sumDb / samples).toFloat()
                        withContext(Dispatchers.Main) {
                            decibel = spl.toFloat()
                            peak = max(peak, spl.toFloat())
                            average = avg
                            sampleCount = samples
                        }
                    }
                }
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = 20.dp,
            top = 14.dp,
            end = 20.dp,
            bottom = 24.dp + LocalPrimaryTabInset.current,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回小工具")
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("舍友呼噜分贝仪", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        "手机麦克风估算，不是专业声级计",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!granted) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = contentCardFill()),
                    border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("需要麦克风权限", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "分贝仪只读取环境音量，不录音、不上传、不保存音频。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                            Text("允许使用麦克风")
                        }
                        OutlinedButton(onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }) { Text("去系统设置") }
                    }
                }
            }
        } else {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = contentCardFill()),
                    border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            val progress = ((decibel - 30f) / 80f).coerceIn(0f, 1f)
                            val trackColor = MaterialTheme.colorScheme.surfaceVariant
                            val activeColor = MaterialTheme.colorScheme.primary
                            Canvas(Modifier.size(220.dp)) {
                                val stroke = 18.dp.toPx()
                                val inset = stroke / 2
                                val arcSize = Size(size.width - stroke, size.height - stroke)
                                drawArc(
                                    color = trackColor,
                                    startAngle = 135f,
                                    sweepAngle = 270f,
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                                )
                                drawArc(
                                    color = activeColor,
                                    startAngle = 135f,
                                    sweepAngle = 270f * progress,
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "${decibel.toInt()}",
                                    style = MaterialTheme.typography.displayLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "dB（估算）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            text = snoreLabel(decibel),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        LinearProgressIndicator(
                            progress = { ((decibel - 30f) / 80f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("峰值", "${peak.toInt()} dB", Modifier.weight(1f))
                    StatCard("平均", if (sampleCount == 0) "—" else "${average.toInt()} dB", Modifier.weight(1f))
                    StatCard("采样", if (sampleCount == 0) "—" else "${sampleCount}", Modifier.weight(1f))
                }
            }

            item {
                Button(
                    onClick = { recording = !recording },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(if (recording) "停止测量" else "开始测量")
                }
            }
            if (error.isNotBlank()) {
                item {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (peak > 0f && !recording) {
                item {
                    OutlinedButton(onClick = {
                        peak = 0f
                        average = 0f
                        sampleCount = 0
                        decibel = 30f
                    }) { Text("清零") }
                }
            }
        }

        item {
            Text(
                "读数来自麦克风增益，受手机型号、距离和风噪影响，只能用来比较「吵不吵」；" +
                    "舍友睡觉时请别把手机贴太近。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun snoreLabel(db: Float): String = when {
    db < 40f -> "安静，舍友还没开始"
    db < 55f -> "轻微，像正常呼吸"
    db < 70f -> "呼噜声已经很明显"
    else -> "雷鸣级，建议戴耳塞"
}
