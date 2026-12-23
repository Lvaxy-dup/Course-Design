package com.dshaness.coursetable.data

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 二维码编码结果。 */
sealed interface MemberQrEncode {
    /** [text] 就是要画进二维码的字符串；[bytes] 是它的 UTF-8 字节数（Base64URL 是 ASCII，和字符数相同）。 */
    data class Encoded(val text: String, val bytes: Int) : MemberQrEncode

    /** 内容超过安全上限：**不画码**，界面直接告诉用户。 */
    data class TooLarge(val bytes: Int, val limit: Int) : MemberQrEncode

    data class Failed(val message: String) : MemberQrEncode
}

/** 二维码解码结果。 */
sealed interface MemberQrDecode {
    data class Success(val member: OrgMember) : MemberQrDecode
    data class Failure(val message: String) : MemberQrDecode
}

/**
 * 「我的组织」成员二维码的内容编解码（两端共用）。
 *
 * 内容 = `XZ1.` + Base64URL(gzip(紧凑 JSON))。
 * - 紧凑 JSON：字段名用短键（`n` / `c` / `p` / `s`，课程用 `d/a/b/n/t/l`）；
 * - gzip：中文姓名、课程名重复度很高，压完通常只有原文的 1/3；
 * - Base64URL 无填充：二维码里没有 `+/=` 这些字符，扫出来不会被 URL 编码弄脏。
 *
 * **容量红线**：[MAX_CONTENT_BYTES] = 1800。二维码纠错级别用 M（容量优先），
 * version 40 + M 的字节容量是 2331，1800 留了约 20% 余量（屏幕反光、打印模糊时更好扫）。
 * 超过就返回 [MemberQrEncode.TooLarge]，**绝不生成一张扫不出来的码**。
 */
object MemberQrCode {

    /** 格式标记：以后换内容格式时靠它区分，也避免把普通文本误当成员码。 */
    const val PREFIX = "XZ1."

    /** 二维码内容的安全上限（UTF-8 字节）。 */
    const val MAX_CONTENT_BYTES = 1800

    private const val VERSION = 1

    /**
     * 解码后最多接受 1 MB 的 JSON。二维码原文最大 1.8 KB，正常内容压不到 1 MB；
     * 这里防的是恶意构造的压缩包（gzip bomb）。
     */
    private const val MAX_DECODED_BYTES = 1024 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    @OptIn(ExperimentalEncodingApi::class)
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    // ---- 短键 DTO。字段名就是二维码里的键名，别随手改成中文/长名。 ----

    @Serializable
    private data class PayloadDto(
        @SerialName("v") val version: Int = VERSION,
        @SerialName("n") val name: String,
        @SerialName("c") val className: String = "",
        @SerialName("p") val periodStarts: List<String> = emptyList(),
        @SerialName("s") val courses: List<CourseDto> = emptyList(),
        // 以下三项是「好友课表」加的，都可选：旧版 App 扫到会忽略（ignoreUnknownKeys），
        // 旧版二维码没有它们时按默认值处理，所以 [VERSION] 不升——升了旧版就扫不了新码。
        @SerialName("st") val semesterStart: String = "",
        @SerialName("tw") val totalWeeks: Int = 0,
        @SerialName("e") val periodEnds: List<String> = emptyList(),
        /** 只有周次、没有固定时段的安排；可选字段，旧版 App 会忽略。 */
        @SerialName("u") val timeUnconfirmed: List<UnplacedDto> = emptyList(),
    )

    @Serializable
    private data class CourseDto(
        @SerialName("d") val weekday: Int,
        @SerialName("a") val startPeriod: Int,
        @SerialName("b") val endPeriod: Int,
        @SerialName("n") val name: String,
        @SerialName("t") val teacher: String = "",
        @SerialName("l") val location: String = "",
        /** 上课周次，紧凑区间写法 `1-8,10,12-16`；空 = 每周（和 [Course.weeks] 为空同义）。 */
        @SerialName("w") val weeks: String = "",
    )

    @Serializable
    private data class UnplacedDto(
        @SerialName("n") val name: String,
        @SerialName("t") val teacher: String = "",
        @SerialName("l") val location: String = "",
        @SerialName("w") val weeks: String = "",
        @SerialName("o") val note: String = "",
    )

    /** [1,2,3,5] → `1-3,5`。不带「周」字，省字节。 */
    internal fun packWeeks(weeks: List<Int>): String =
        if (weeks.isEmpty()) "" else Course.formatWeeks(weeks).removeSuffix("周")

    /**
     * `1-3,5` → [1,2,3,5]。只认自己写出去的格式；坏片段直接丢掉，
     * 整段都坏就返回空（= 每周），宁可多显示也不让课凭空消失。
     */
    internal fun unpackWeeks(text: String): List<Int> {
        if (text.isBlank()) return emptyList()
        val weeks = mutableSetOf<Int>()
        for (part in text.split(',')) {
            val bounds = part.trim().split('-')
            val start = bounds.getOrNull(0)?.toIntOrNull() ?: continue
            val end = if (bounds.size == 2) bounds[1].toIntOrNull() ?: continue else if (bounds.size == 1) start else continue
            if (start < 1 || end < start || end > MAX_WEEK) continue
            weeks.addAll(start..end)
        }
        return weeks.sorted()
    }

    /** 周次上限：防一张手搓的码写 `1-999999` 把列表撑爆。 */
    private const val MAX_WEEK = 60

    /** 把「我」编码成二维码内容。 */
    fun encode(member: OrgMember): MemberQrEncode {
        if (member.name.isBlank()) return MemberQrEncode.Failed("还没有姓名，先在二维码页填上")
        val payload = PayloadDto(
            name = member.name.trim(),
            className = member.className.trim(),
            periodStarts = member.periodStarts,
            courses = member.courses.map {
                CourseDto(
                    weekday = it.weekday,
                    startPeriod = it.startPeriod,
                    endPeriod = it.endPeriod,
                    name = it.name,
                    teacher = it.teacher,
                    location = it.location,
                    weeks = packWeeks(it.weeks),
                )
            },
            semesterStart = member.semesterStart,
            totalWeeks = member.totalWeeks,
            periodEnds = member.periodEnds,
            timeUnconfirmed = member.timeUnconfirmed.map {
                UnplacedDto(
                    name = it.name,
                    teacher = it.teacher,
                    location = it.location,
                    weeks = packWeeks(it.weeks),
                    note = it.note,
                )
            },
        )
        return runCatching {
            val packed = base64.encode(GzipCodec.compress(json.encodeToString(PayloadDto.serializer(), payload).encodeToByteArray()))
            val text = PREFIX + packed
            val bytes = text.encodeToByteArray().size
            if (bytes > MAX_CONTENT_BYTES) {
                MemberQrEncode.TooLarge(bytes, MAX_CONTENT_BYTES)
            } else {
                MemberQrEncode.Encoded(text, bytes)
            }
        }.getOrElse { error ->
            MemberQrEncode.Failed("生成二维码内容失败：" + (error.message ?: "未知错误"))
        }
    }

    /** 扫到的字符串 → 成员。任何一步不对都给可读的中文原因，不抛异常。 */
    fun decode(raw: String): MemberQrDecode {
        val text = raw.trim()
        if (text.isEmpty()) return MemberQrDecode.Failure("没有扫到内容")
        if (!text.startsWith(PREFIX)) {
            return MemberQrDecode.Failure("这不是「徐小助」的课表二维码")
        }
        val body = text.removePrefix(PREFIX)
        return try {
            val compressed = base64.decode(body)
            val bytes = GzipCodec.decompress(compressed, MAX_DECODED_BYTES)
            val dto = json.decodeFromString(PayloadDto.serializer(), bytes.decodeToString())
            if (dto.version > VERSION) {
                return MemberQrDecode.Failure("二维码来自更新版本的 App，请先升级")
            }
            if (dto.name.isBlank()) return MemberQrDecode.Failure("二维码里没有姓名")
            MemberQrDecode.Success(
                OrgMember(
                    name = dto.name.trim(),
                    className = dto.className.trim(),
                    periodStarts = dto.periodStarts,
                    courses = dto.courses.map {
                        Course(
                            name = it.name,
                            teacher = it.teacher,
                            location = it.location,
                            weekday = it.weekday,
                            startPeriod = it.startPeriod,
                            endPeriod = it.endPeriod,
                            weeks = unpackWeeks(it.weeks),
                        )
                    },
                    semesterStart = dto.semesterStart.takeIf { it.toLocalDateOrNull() != null }.orEmpty(),
                    totalWeeks = dto.totalWeeks.takeIf { it in 1..MAX_WEEK } ?: 0,
                    periodEnds = dto.periodEnds,
                    timeUnconfirmed = dto.timeUnconfirmed.map {
                        WeekOnlyCourse(
                            name = it.name,
                            teacher = it.teacher,
                            location = it.location,
                            weeks = unpackWeeks(it.weeks),
                            note = it.note,
                        )
                    },
                ),
            )
        } catch (error: Throwable) {
            // 压缩/编码/JSON 任一环失败都算「内容坏了」；不把异常栈暴露给用户。
            MemberQrDecode.Failure("二维码内容已损坏或不是成员码")
        }
    }
}
