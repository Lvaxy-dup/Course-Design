package com.dshaness.coursetable

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.dshaness.coursetable.jw.JwDiagnostics
import java.io.File

/**
 * 「导出诊断包」的安卓落地。
 *
 * - 正式文件写到 noBackupFilesDir 下的 jw_diagnostics 目录（任务要求；不参与云备份）；
 * - 分享时复制到 cacheDir/jw_diagnostics/，由 FileProvider 只暴露这一小块，
 *   **不把整个 noBackupFilesDir 开给别的 App**；
 * - 内容由 :core 的 JwDiagnostics 生成：不含密码、账号、Cookie 值。
 */
object JwDiagnosticsExport {

    private const val DIR = "jw_diagnostics"
    private const val AUTHORITY_SUFFIX = ".fileprovider"

    /** 写一份诊断包，返回文件（失败时返回 null，界面给可读提示）。 */
    fun write(context: Context, text: String): File? = runCatching {
        val dir = File(context.noBackupFilesDir, DIR).apply { mkdirs() }
        val file = File(dir, JwDiagnostics.fileName(System.currentTimeMillis()))
        file.writeText(text)
        prune(dir)
        file
    }.getOrNull()

    /** 把诊断包发给微信 / 邮箱 / 文件管理器。 */
    fun share(context: Context, file: File): Boolean = runCatching {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val shareFile = File(dir, file.name)
        file.copyTo(shareFile, overwrite = true)
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, shareFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "徐小助 教务诊断包")
            clipData = ClipData.newRawUri("教务诊断包", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prune(dir)
        context.startActivity(Intent.createChooser(intent, "分享诊断包"))
    }.isSuccess

    /** 诊断包里有教务页面正文，不无限堆积：只留最近 5 份。 */
    private fun prune(dir: File) {
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
    }
}
