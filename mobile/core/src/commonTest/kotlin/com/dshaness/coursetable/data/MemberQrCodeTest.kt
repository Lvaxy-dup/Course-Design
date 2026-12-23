package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 二维码内容的编解码（gzip + Base64URL + 短键 JSON）。
 *
 * 这是「扫码导入」能用的前提：容量要够、脏数据要能识别、两端必须解出同一份成员。
 */
class MemberQrCodeTest {

    @Test
    fun `满载课表（23 门）编码后的字节数在安全上限内`() {
        val member = OrgFixtures.member()
        assertEquals(23, member.courses.size)
        val result = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(member))

        // 实测值：给接手的人一个基准，改字段/加字段时能立刻看到容量反弹。
        println("二维码内容实测：" + result.bytes + " 字节（上限 " + MemberQrCode.MAX_CONTENT_BYTES + "）")
        assertTrue(
            result.bytes <= MemberQrCode.MAX_CONTENT_BYTES,
            "满载课表编码后 " + result.bytes + " 字节，超过上限 " + MemberQrCode.MAX_CONTENT_BYTES,
        )
        // 留出余量：二维码 M 级 version 40 的容量是 2331 字节，1800 是刻意的安全线。
        assertTrue(result.bytes > 200, "内容太短，说明压缩/编码路径没跑到")
    }

    @Test
    fun `编码内容只含 URL 安全字符且以格式标记开头`() {
        val result = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(OrgFixtures.member()))
        assertTrue(result.text.startsWith(MemberQrCode.PREFIX))
        val body = result.text.removePrefix(MemberQrCode.PREFIX)
        assertTrue(body.isNotEmpty())
        val allowed = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf('-', '_')
        assertTrue(body.all { it in allowed }, "出现了 URL 不安全字符：" + body.filter { it !in allowed })
        assertFalse(body.contains('='))
    }

    @Test
    fun `编码再解码可以还原姓名班级作息和全部课程`() {
        val original = OrgFixtures.member(name = "李四", className = "软件2302")
        val encoded = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(original))
        val decoded = assertIs<MemberQrDecode.Success>(MemberQrCode.decode(encoded.text))

        assertEquals(original.name, decoded.member.name)
        assertEquals(original.className, decoded.member.className)
        assertEquals(original.periodStarts, decoded.member.periodStarts)
        assertEquals(original.courses.size, decoded.member.courses.size)
        val first = decoded.member.courses.first()
        assertEquals("高等数学（上）", first.name)
        assertEquals("张伟", first.teacher)
        assertEquals("教三-201", first.location)
        assertEquals(1, first.weekday)
        assertEquals(1, first.startPeriod)
        assertEquals(2, first.endPeriod)
        // 课程 id 是接收端重新生成的，不要求相等
        assertTrue(decoded.member.id.isNotBlank())
    }

    @Test
    fun `超过安全上限时明确返回 TooLarge 而不是画一张扫不出来的码`() {
        val huge = (1..200).map { index ->
            Course(
                name = "这是一门名字很长的课程第" + index + "号用于把二维码撑爆",
                teacher = "某某老师",
                location = "某教学楼-非常长的教室名称-" + index,
                weekday = (index % 7) + 1,
                startPeriod = 1,
                endPeriod = 2,
            )
        }
        val result = assertIs<MemberQrEncode.TooLarge>(
            MemberQrCode.encode(OrgFixtures.member(courses = huge)),
        )
        assertEquals(MemberQrCode.MAX_CONTENT_BYTES, result.limit)
        assertTrue(result.bytes > result.limit)
    }

    @Test
    fun `空白姓名拒绝编码`() {
        val result = assertIs<MemberQrEncode.Failed>(MemberQrCode.encode(OrgFixtures.member(name = "   ")))
        assertTrue(result.message.contains("姓名"))
    }

    @Test
    fun `非成员码 乱码 截断都会给出可读失败原因`() {
        assertIs<MemberQrDecode.Failure>(MemberQrCode.decode(""))
        assertIs<MemberQrDecode.Failure>(MemberQrCode.decode("https://example.com"))
        assertIs<MemberQrDecode.Failure>(MemberQrCode.decode("XZ1.这不是base64url"))
        // 合法 base64，但不是 gzip
        assertIs<MemberQrDecode.Failure>(MemberQrCode.decode("XZ1.aGVsbG8"))
        // 合法编码但被截断
        val encoded = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(OrgFixtures.member()))
        val cut = encoded.text.substring(0, encoded.text.length / 2)
        assertIs<MemberQrDecode.Failure>(MemberQrCode.decode(cut))
    }

    @Test
    fun `解码结果直接能参与可用性聚合`() {
        val encoded = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(OrgFixtures.member()))
        val member = assertIs<MemberQrDecode.Success>(MemberQrCode.decode(encoded.text)).member
        val rows = OrgAvailability.table(
            listOf(AvailabilityMember(member.name, member.courses, member.periodStarts)),
        )
        assertEquals(7, rows.size)
        // 周一下午有「数据结构与算法」（第 6 节 14:00）
        assertEquals("张三有课", rows[0].afternoon.text)
        // 周一上午有两门课，但名字只出现一次
        assertEquals("张三有课", rows[0].morning.text)
    }
}
