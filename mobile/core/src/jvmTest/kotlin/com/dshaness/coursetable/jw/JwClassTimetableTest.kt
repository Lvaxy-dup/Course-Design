package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.*
import kotlinx.serialization.json.*
import kotlin.test.*

class JwClassTimetableTest {
    @Test fun `真实格式化实践字段保留25级和26级周次且不猜无分隔的教师`() {
        fun schedule(key: String, text: String) = parse(altered { root -> root + ("sjkList" to
            JsonArray(listOf(JsonObject(mapOf(key to JsonPrimitive(text)))))) })
        val practice = schedule("sjkcgs", "认知实习示例老师(共1周)/第15周").timeUnconfirmed.single()
        assertEquals(listOf(15), practice.weeks)
        assertEquals("认知实习示例老师", practice.name)
        assertEquals("", practice.teacher)
        val military = schedule("qtkcgs", "军事技能●示例老师(共2周)/2-3周").timeUnconfirmed.single()
        assertEquals("军事技能", military.name)
        assertEquals("示例老师", military.teacher)
        assertEquals(listOf(2, 3), military.weeks)
        assertEquals((6..14).toList(), schedule("sjkcgs", "军事理论★示例老师(共9周)/6-14周").timeUnconfirmed.single().weeks)
    }

    @Test fun `无法识别的实践记录不能无声消失且越界周次不能保存`() {
        for (value in listOf(JsonObject(emptyMap()), JsonObject(mapOf("sjkcgs" to JsonPrimitive("实践(共1周)/第59周"))))) {
            assertFailsWith<JwProtocolException> { parse(altered { it + ("sjkList" to JsonArray(listOf(value))) }) }
        }
    }
    private val term = JwAcademicTerm(2026, 1)
    private val raw get() = javaClass.getResource("/jw_class_schedule.json")!!.readText()
    private fun parse(text: String = raw) = JwClassTimetableParser.schedule(text, "CLASS_A", "示例班级", term)
    private fun altered(transform: (Map<String, JsonElement>) -> Map<String, JsonElement>) =
        JsonObject(transform(Json.parseToJsonElement(raw).jsonObject)).toString()

    @Test fun `抓包样本的23条课程和19周校历完整保留`() {
        val schedule = parse()
        assertEquals(23, schedule.courses.size)
        assertEquals("2026-09-07", schedule.startDate)
        assertEquals(19, schedule.totalWeeks)
        val early = schedule.courses.first { it.name == "操作系统" && it.weekday == 1 }
        val late = schedule.courses.first { it.name == "软件工程课程设计" && it.weekday == 1 }
        assertTrue(early.inWeek(2)); assertFalse(early.inWeek(10))
        assertFalse(late.inWeek(2)); assertTrue(late.inWeek(10))
        assertEquals(listOf(1, 2, 3, 6, 7, 8, 9), early.weeks)
    }

    @Test fun `显式周次优先于原始文本且单双周不丢失`() {
        val text = altered { root -> root + ("kbList" to JsonArray(listOf(JsonObject(mapOf(
            "kcmc" to JsonPrimitive("单双周"), "xqj" to JsonPrimitive("2"), "jcs" to JsonPrimitive("1-2"),
            "zcd" to JsonPrimitive("1-19周"), "zcds" to JsonPrimitive("1,3,5,7"),
        ))))) }
        assertEquals(listOf(1,3,5,7), parse(text).courses.single().weeks)
    }

    @Test fun `缺周次坏周次和非法节次都不能静默变成每周或少导课程`() {
        for (changes in listOf(mapOf("zcds" to "", "zcd" to ""), mapOf("zcds" to "1,bad,3"), mapOf("jcs" to "25-26"), mapOf("xqj" to "9"))) {
            val text = altered { root -> root + ("kbList" to JsonArray(listOf(JsonObject(
                root.getValue("kbList").jsonArray.first().jsonObject + changes.mapValues { JsonPrimitive(it.value) },
            )))) }
            assertFailsWith<JwProtocolException> { parse(text) }
        }
    }

    @Test fun `缺校历和日期错位拒绝导入`() {
        assertFailsWith<JwProtocolException> { parse(altered { it - "weekNum" }) }
        val text = altered { root -> root + ("weekNum" to JsonArray(listOf(JsonObject(mapOf("zs" to JsonPrimitive("1"), "rq" to JsonPrimitive("2026-09-08/2026-09-14")))))) }
        assertFailsWith<JwProtocolException> { parse(text) }
    }

    @Test fun `缺少显式集合时仍能读取严格的单双周文本而坏文本拒绝`() {
        fun text(label: String) = altered { root -> root + ("kbList" to JsonArray(listOf(JsonObject(
            root.getValue("kbList").jsonArray.first().jsonObject + mapOf("zcds" to JsonPrimitive(""), "zcd" to JsonPrimitive(label)),
        )))) }
        assertEquals(listOf(1,3,5,7), parse(text("1-8周(单)")).courses.single().weeks)
        assertFailsWith<JwProtocolException> { parse(text("1-8周,未知周次")) }
    }

    @Test fun `院系年级从页面读取且缺失时不会伪造默认班级`() {
        val html = """<input name="xnm" value="2026"><input id="xqm" value="3"><select id="jg_id"><option value="D">示例系</option></select><select id="njdm_id"><option value="2024">2024</option></select>"""
        val options = JwClassTimetableParser.options(html)
        assertEquals("D", options.departments.single().id)
        assertEquals("2026", options.years.single().id)
        assertFailsWith<JwProtocolException> { JwClassTimetableParser.options("<html>没有权限</html>") }
    }

    @Test fun `实践周与军训保留为时间待确认而不是拒绝整张课表`() {
        val text = altered { root ->
            root + ("sjkList" to JsonArray(listOf(JsonObject(mapOf(
                "kcmc" to JsonPrimitive("认知实习"), "xm" to JsonPrimitive("王老师"),
                "zcd" to JsonPrimitive("第15周"), "cdmc" to JsonPrimitive("实训基地"),
                "kcxzmc" to JsonPrimitive("集中实践"),
            ))))) + ("jxhjkcList" to JsonArray(listOf(JsonObject(mapOf(
                "kcmc" to JsonPrimitive("军事理论"), "xm" to JsonPrimitive("李老师"),
                "zcd" to JsonPrimitive("1-4周"), "kcxzmc" to JsonPrimitive("军训"),
            )))))
        }
        val schedule = parse(text)
        assertEquals(23, schedule.courses.size)
        assertEquals(2, schedule.timeUnconfirmed.size)
        val practice = schedule.timeUnconfirmed.first { it.name == "认知实习" }
        assertEquals(listOf(15), practice.weeks)
        assertEquals("15周", practice.weeksLabel)
        assertEquals("王老师", practice.teacher)
        assertTrue(schedule.timeUnconfirmed.any { it.name == "军事理论" && it.weeks == listOf(1, 2, 3, 4) })
        // 这些安排不能被编成固定星期/节次的课程
        assertTrue(schedule.courses.none { it.name == "认知实习" || it.name == "军事理论" })
    }

    @Test fun `没有周次的实践安排也保留并标记周次待确认`() {
        val text = altered { root ->
            root + ("sjkList" to JsonArray(listOf(JsonObject(mapOf("kcmc" to JsonPrimitive("军事技能训练"))))))
        }
        val schedule = parse(text)
        val item = schedule.timeUnconfirmed.single()
        assertEquals("军事技能训练", item.name)
        assertTrue(item.weeks.isEmpty())
        assertEquals("周次待确认", item.weeksLabel)
    }

    @Test fun `同名异教室的课不能被去重丢掉`() {
        val text = altered { root ->
            val course = root.getValue("kbList").jsonArray.first().jsonObject
            root + ("kbList" to JsonArray(listOf(course, JsonObject(course + ("cdmc" to JsonPrimitive("另一个教室"))))))
        }
        assertEquals(2, parse(text).courses.size)
    }

    @Test fun `班级来源明确标注且个人二维码记录分开保留重复导入稳定更新`() {
        val schedule = parse()
        val member = schedule.member("同学甲", Semester())
        assertEquals("class", member.timetableSource)
        assertEquals(term.label, member.sourceTerm)
        assertEquals("示例班级", schedule.member("", Semester()).name)
        val file = object: TextFileStore {
            var text = ""
            override val exists get() = text.isNotEmpty()
            override fun readText() = text
            override fun writeText(text: String) { this.text = text }
        }
        val store = FriendStore(file)
        store.add(member.copy(timetableSource = ""), 1)
        val added = assertIs<OrgMemberImport.Added>(store.add(member, 2)).member
        val updated = assertIs<OrgMemberImport.Updated>(store.add(member, 3)).member
        assertEquals(added.id, updated.id)
        assertEquals(2, FriendStore(file).current.friends.size)
        val org = Organization(name = "测试", members = listOf(member))
        val mine = TimetableData(semester = Semester(), courses = emptyList())
        assertTrue(OrgAvailability.tableForWeek(org, mine, "我", 2)[0].morning.memberNames.contains("同学甲"))
        assertFalse(OrgAvailability.tableForWeek(org, mine, "我", 19)[0].morning.memberNames.contains("同学甲"))
    }

    @Test fun `筛选条件编码可往返且坏数据回落默认`() {
        val query = JwClassQuery(year = 2026, semester = 2, grade = "2024", department = "D01", major = "ZY9", campus = "")
        assertEquals(query, JwClassQuery.decode(query.encoded()))
        // 老数据 / 字段缺失 / 学期非法都返回 null，由调用方回落默认筛选
        assertNull(JwClassQuery.decode(""))
        assertNull(JwClassQuery.decode("2026\u00011\u0001D01"))
        assertNull(JwClassQuery.decode("x\u00011\u0001D\u00012024\u0001Z\u0001"))
        assertNull(JwClassQuery.decode("2026\u00013\u0001D\u00012024\u0001Z\u0001"))
    }

    @Test fun `组织周次按真实日期对齐且学期外无课程`() {
        val member = OrgMember(name = "晚开学", courses = listOf(Course(name = "第1周", weeks = listOf(1))), semesterStart = "2026-09-14", totalWeeks = 19)
        val org = Organization(name = "组织", members = listOf(member))
        val mine = TimetableData(semester = Semester(startDate = "2026-09-07"))
        assertFalse(OrgAvailability.tableForWeek(org, mine, "我", 1)[0].morning.busy)
        assertTrue(OrgAvailability.tableForWeek(org, mine, "我", 2)[0].morning.busy)
        assertFalse(OrgAvailability.tableForWeek(org, mine, "我", 3)[0].morning.busy)
    }
}
