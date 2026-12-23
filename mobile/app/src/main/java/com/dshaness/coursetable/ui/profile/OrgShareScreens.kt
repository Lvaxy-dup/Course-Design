package com.dshaness.coursetable.ui.profile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.MemberQrCode
import com.dshaness.coursetable.data.MemberQrDecode
import com.dshaness.coursetable.data.MemberQrEncode
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.OrgMemberImport
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.shareMemberOf
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 「我的组织」的二维码页与扫码页。
 *
 * - 二维码内容来自 :core 的 [MemberQrCode]（gzip + Base64URL，容量上限 1800 字节）；
 * - 画码用 ZXing core，纠错级别 M；
 * - 扫码用 CameraX 预览 + ZXing core 解 Y 平面；没相机权限时给可读提示，
 *   并始终提供「从相册选择」，截图/图片也能导入（模拟器上就是这么端到端验的）。
 */

// ------------------------------------------------------------------ 我的二维码

@Composable
internal fun OrgQrBody(
    orgs: OrgData,
    data: TimetableData,
    cache: JwCache,
    onSaveIdentity: (String, String) -> Unit,
) {
    val profile = cache.profile
    var name by remember { mutableStateOf(orgs.selfName.ifBlank { profile?.name.orEmpty() }) }
    var className by remember { mutableStateOf(orgs.selfClassName.ifBlank { profile?.className.orEmpty() }) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(name, className) { saved = false }

    // 带上周次 / 开学日期 / 作息起止：对方在课表页看你的课时按真实日期对齐（好友课表）
    val member = shareMemberOf(name, className, data.semester, data.courses)
    val encoded = remember(name, className, data) { MemberQrCode.encode(member) }
    val bitmap = remember(encoded) {
        (encoded as? MemberQrEncode.Encoded)?.let { QrCodeAndroid.encode(it.text, 900) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OrgShareCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "二维码里带什么",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "姓名 + 班级 + 你的 " + data.courses.size + " 门课（含周次）+ 开学日期和作息。" +
                        "只在这台手机上生成，不联网；对方扫到之后，这些内容会存进对方的手机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("姓名") },
                    placeholder = { Text("例如：张三") },
                )
                OutlinedTextField(
                    value = className,
                    onValueChange = { className = it },
                    singleLine = true,
                    label = { Text("班级") },
                    placeholder = { Text("例如：计科2301") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            onSaveIdentity(name, className)
                            saved = true
                        },
                    ) { Text("记住姓名和班级") }
                    if (saved) {
                        Text(
                            text = "已保存",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        when (encoded) {
            is MemberQrEncode.Encoded -> {
                OrgShareCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(264.dp)
                                .background(Color.White, RoundedCornerShape(20.dp))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "我的组织二维码",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text("生成二维码失败", color = Color(0xFFA8746B))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "内容 " + encoded.bytes + " 字节 · 上限 " + MemberQrCode.MAX_CONTENT_BYTES +
                                " 字节（约 1.8 KB）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "加好友：对方在课表页点周次旁的「我 ▾」→「添加朋友课表」，" +
                                "就能切换着看你的课表。\n进组织：对方打开「我的组织 → 导入成员」扫这张码，" +
                                "你会出现在「一周可用性」里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is MemberQrEncode.TooLarge -> {
                OrgShareCard {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "二维码内容太大，没有生成",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "当前 " + encoded.bytes + " 字节，安全上限 " + encoded.limit + " 字节。" +
                                "继续压缩会生成一张扫不出来的码，所以这里直接停下。" +
                                "可以先删掉一些课程再试，或者让对方手动把你的姓名 / 班级记进组织。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is MemberQrEncode.Failed -> {
                OrgShareCard {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "还不能生成二维码",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = encoded.message + "。填上姓名后再看这一页。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 导入成员（扫码）

internal data class ScanOutcome(
    val success: Boolean,
    val title: String,
    val message: String,
    /** 按班级保存后已经离开导入页，只在底部提示条里显示这一句。 */
    val notice: String = title,
)

@Composable
internal fun OrgScanBody(
    onAddMember: (OrgMember) -> OrgMemberImport?,
    onDone: () -> Unit,
    onSaved: (ScanOutcome) -> Unit,
) {
    MemberImportBody(onDone = onDone, saveLabel = "添加到组织", onSaved = onSaved) { member ->
        val className = member.className.ifBlank { "未填班级" }
        val pending = if (member.timeUnconfirmed.isEmpty()) "" else
            "，另有 " + member.timeUnconfirmed.size + " 项时间待确认（未计入可用性）"
        val pendingShort = if (member.timeUnconfirmed.isEmpty()) "" else
            " · " + member.timeUnconfirmed.size + " 项待确认"
        when (onAddMember(member)) {
            null -> ScanOutcome(
                success = false,
                title = "没能加入组织",
                message = "组织可能已经被删除，返回上一级再试。",
            )

            is OrgMemberImport.Added -> ScanOutcome(
                success = true,
                title = "已添加成员",
                message = member.name + "（" + className + "）已加入，" +
                    "他的 " + member.courses.size + " 门课已经进了「一周可用性」。" + pending,
                notice = "已添加成员 " + member.name + " · " + member.courses.size + " 门课" + pendingShort,
            )

            is OrgMemberImport.Updated -> ScanOutcome(
                success = true,
                title = "已更新成员",
                message = member.name + "（" + className + "）之前就在组织里，" +
                    "课表已换成本次导入的（" + member.courses.size + " 门课）" + pending + "。",
                notice = "已更新成员 " + member.name + " 的课表 · " + member.courses.size + " 门课" + pendingShort,
            )
        }
    }
}

/**
 * 扫成员二维码（相机 + 相册兜底）。组织「导入成员」和课表「添加好友」共用：
 * 解码 / 权限 / 相册都在这里，扫到之后怎么落地、结果怎么说由 [onScanned] 决定。
 */
@Composable
internal fun MemberScanBody(
    onDone: () -> Unit,
    onScanned: (OrgMember) -> ScanOutcome,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var outcome by remember { mutableStateOf<ScanOutcome?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { grantedNow -> granted = grantedNow }

    LaunchedEffect(Unit) {
        if (!granted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val handleText: (String) -> Unit = { text ->
        outcome = when (val decoded = MemberQrCode.decode(text)) {
            is MemberQrDecode.Failure -> ScanOutcome(
                success = false,
                title = "没认出这张二维码",
                message = decoded.message,
            )

            is MemberQrDecode.Success -> onScanned(decoded.member)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            val text = QrCodeAndroid.decodeUri(context, uri)
            if (text == null) {
                outcome = ScanOutcome(
                    success = false,
                    title = "这张图片里没有二维码",
                    message = "换一张更清晰、二维码完整的截图试试。",
                )
            } else {
                handleText(text)
            }
        }
    }

    val pickFromGallery: () -> Unit = { galleryLauncher.launch("image/*") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black),
        ) {
            val current = outcome
            when {
                current != null -> ScanResultCard(
                    outcome = current,
                    onRetry = { outcome = null },
                    onDone = onDone,
                    onPickGallery = pickFromGallery,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp),
                )

                !granted -> CameraPermissionCard(
                    onOpenSettings = { openAppSettings(context) },
                    onPickGallery = pickFromGallery,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp),
                )

                else -> {
                    CameraPreview(onDecoded = handleText)
                    // 取景框 + 顶部提示。文字压在相机画面上，加一层半透明底保证可读。
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(230.dp)
                            .border(2.dp, Color.White.copy(alpha = 0.92f), RoundedCornerShape(18.dp)),
                    )
                    Text(
                        text = "把同学的二维码放进取景框",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp)
                            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // 「从相册选择」始终在：没相机权限、或相机坏了时它就是唯一的路；
        // 有相机时也方便直接扫一张截图。
        if (outcome == null && granted) {
            TextButton(
                onClick = pickFromGallery,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("从相册选择二维码截图") }
        }
        if (outcome == null) {
            Text(
                text = "只认「徐小助」生成的成员二维码；扫到别的码会给出提示，不会导入。" +
                    "相机权限被拒绝时，可以在系统设置里重新允许。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun openAppSettings(context: android.content.Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

@Composable
private fun ScanResultCard(
    outcome: ScanOutcome,
    onRetry: () -> Unit,
    onDone: () -> Unit,
    onPickGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (outcome.success) "✓" else "!",
                style = MaterialTheme.typography.headlineMedium,
                color = if (outcome.success) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
            Text(
                text = outcome.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = outcome.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            if (outcome.success) {
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("完成") }
                TextButton(onClick = onRetry) { Text("继续扫下一位") }
            } else {
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("继续扫描") }
                TextButton(onClick = onPickGallery) { Text("从相册选择") }
            }
        }
    }
}

@Composable
private fun CameraPermissionCard(
    onOpenSettings: () -> Unit,
    onPickGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "需要相机权限才能扫码",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "刚才没有拿到相机权限。可以在系统设置里允许「相机」后回来再扫；" +
                    "也可以直接从相册选一张二维码截图。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("去设置") }
            TextButton(onClick = onPickGallery) { Text("从相册选择二维码截图") }
        }
    }
}

@Composable
private fun OrgShareCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        content()
    }
}

/**
 * CameraX 预览 + 逐帧解码。解到第一张码就停（[AtomicBoolean]），
 * 避免同一个码在结果页弹出之前触发多次导入。
 */
@Composable
private fun CameraPreview(onDecoded: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var failure by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val analyzerExecutor = Executors.newSingleThreadExecutor()
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val handled = AtomicBoolean(false)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                        .build()
                    analysis.setAnalyzer(analyzerExecutor) { image ->
                        try {
                            if (!handled.get()) {
                                val text = QrCodeAndroid.decodeImage(image)
                                if (text != null && handled.compareAndSet(false, true)) {
                                    mainExecutor.execute { onDecoded(text) }
                                }
                            }
                        } finally {
                            image.close()
                        }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                } catch (error: Throwable) {
                    mainExecutor.execute {
                        failure = "相机打不开：" + (error.message ?: "设备没有可用相机")
                    }
                }
            },
            mainExecutor,
        )

        onDispose {
            runCatching { future.get().unbindAll() }
            analyzerExecutor.shutdown()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize(),
        )
        failure?.let { message ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.75f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = message + "\n可以用下面的「从相册选择」。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    modifier = Modifier.padding(20.dp),
                )
            }
        }
    }
}
