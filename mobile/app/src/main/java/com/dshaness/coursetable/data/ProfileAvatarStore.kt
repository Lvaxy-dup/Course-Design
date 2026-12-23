package com.dshaness.coursetable.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** 用户自选的头像：只存本机 noBackupFilesDir，不上传、不参与教务缓存。 */
object ProfileAvatarStore {
    private const val FILE_NAME = "profile_avatar.jpg"
    private const val MAX_SIDE = 512
    private const val QUALITY = 90

    fun file(context: Context): File = File(context.noBackupFilesDir, FILE_NAME)

    fun load(context: Context): Bitmap? =
        runCatching { BitmapFactory.decodeFile(file(context).absolutePath) }.getOrNull()

    fun save(context: Context, uri: Uri): Boolean = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_SIDE) {
                val scale = MAX_SIDE.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        FileOutputStream(file(context)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        }
        true
    }.getOrDefault(false)

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
