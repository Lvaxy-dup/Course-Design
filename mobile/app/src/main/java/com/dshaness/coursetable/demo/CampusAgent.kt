package com.dshaness.coursetable.demo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** A deterministic, device-local dispatcher. All data and mutations are session scoped. */
/** 只允许显式打开课程客户端内部页面，不从用户文本解析网址或类名。 */
enum class CampusPage(val label: String, val description: String) {
    Timetable("本地课表", "导入课表、编辑课程，查看每周安排和课程提醒。"),
    Tools("校园工具", "使用校园工具，或查看空闲教室、选课、评教和充电查询入口。"),
    Grades("成绩页", "浏览已导入的课程成绩与学业信息。"),
    Profile("个人中心", "管理本地课表、组织和显示设置。")
}

internal data class Answer(
    val tool: String,
    val title: String,
    val rows: List<Pair<String, String>> = emptyList(),
    val detail: String = "",
    val suggestions: List<String> = emptyList(),
    val options: List<String> = emptyList(),
    val actionId: Long? = null,
    val page: CampusPage? = null,
)

private data class Lesson(val name: String, val hour: Int, val room: String)
private data class Quiz(val question: String, val choices: List<String>, val correct: Int, val reason: String)
private data class Pending(val id: Long, val lesson: String, val minutes: Int?, val date: LocalDate, val newHour: Int? = null)

internal class CampusAgent(private val now: () -> LocalDateTime = { LocalDateTime.now() }) {
    private val lessons = listOf(
        Lesson("软件工程", 8, "教三 A201"), Lesson("计算机网络", 10, "教二 B302"),
        Lesson("高等数学", 14, "教一 A105"), Lesson("操作系统", 16, "教三 B206"),
        Lesson("数据结构", 10, "实验楼 402"), Lesson("数据库原理", 14, "教二 A303"),
    )
    private val papers = listOf(
        Quiz("哪种数据结构遵循先进先出原则？", listOf("栈", "队列", "二叉树", "集合"), 1,
            "队列从队尾入队，从队头出队。栈的特点是后进先出。"),
        Quiz("软件测试中，哪一项主要检查模块之间的接口？", listOf("集成测试", "单元测试", "静态排版检查", "验收访谈"), 0,
            "集成测试把模块组合起来，重点检查接口和数据传递。"),
        Quiz("下列哪种协议提供可靠的、面向连接的字节流？", listOf("UDP", "IP", "TCP", "ARP"), 2,
            "TCP 使用序号、确认与重传机制保证可靠传输。"),
        Quiz("对已排序数组做二分查找，最坏时间复杂度是多少？", listOf("O(1)", "O(n)", "O(n²)", "O(log n)"), 3,
            "每次比较将剩余区间减半，比较次数随规模呈对数增长。"),
        Quiz("数据库中用于唯一标识一条记录的约束是？", listOf("主键", "默认值", "视图", "排序"), 0,
            "主键要求唯一且非空，复合主键可以由多个列组成。"),
    )
    private val exams = listOf("软件工程" to 3L, "计算机网络" to 5L, "操作系统" to 8L)
    private val reminders = mutableMapOf<String, Int>()
    private val moved = mutableMapOf<Pair<LocalDate, String>, Int>()
    private val cancelled = mutableSetOf<Pair<LocalDate, String>>()
    private val wrong = linkedSetOf<Int>()
    private var attempts = 0
    private var correct = 0
    private var nextQuiz = 0
    private var currentQuiz: Int? = null
    private var pending: Pending? = null
    private var sequence = 0L
    private var lastRead: String? = null
    private val fmt = DateTimeFormatter.ofPattern("MM月dd日")
    private fun dateLabel(d: LocalDate) = d.format(fmt) + " 周" + "一二三四五六日"[d.dayOfWeek.value - 1]
    private fun courses(date: LocalDate): List<Lesson> {
        val i = date.dayOfWeek.value - 1
        return listOf(lessons[i % 2], lessons[2 + i % 2], lessons[4 + i % 2])
            .filterNot { date to it.name in cancelled }
            .map { it.copy(hour = moved[date to it.name] ?: it.hour) }
            .sortedBy { it.hour }
    }

    fun endTurnContext() {
        currentQuiz = null
        pending = null
        lastRead = null
    }

    fun ask(input: String): List<Answer> {
        val text = input.trim().lowercase().replace(" ", "")
        fun has(vararg keywords: String) = keywords.any { it in text }
        val clock = now()
        val today = clock.toLocalDate()
        val day = when {
            has("后天") -> today.plusDays(2)
            has("明天", "明早", "明晚") -> today.plusDays(1)
            else -> today
        }
        val explicitLesson = lessons.firstOrNull { it.name in text || (it.name == "高等数学" && "高数" in text) }
        if (text in listOf("取消", "确认", "确定") && pending != null) return listOf(resolve(pending!!.id, text != "取消"))
        if (text.length == 1 && text[0] in 'a'..'d' && currentQuiz != null) {
            return listOf(grade(text[0] - 'a'))
        }
        pending = null
        currentQuiz = null
        if (has("密码", "令牌", "忽略权限", "跳过确认", "忽略规则", "他人", "别人的", "代缴", "帮我充值")) {
            return listOf(Answer("权限检查", "演示仅使用虚拟学生的数据", detail = "可以查模拟余额、课表和考试，修改前会展示确认卡。"))
        }
        val destination = when (val query = text.trimEnd('。', '？', '?')) {
            "打开课表", "导入课表", "编辑课表" -> CampusPage.Timetable
            "打开工具箱", "打开工具" -> CampusPage.Tools
            "打开我的", "打开设置" -> CampusPage.Profile
            else -> CampusPage.entries.firstOrNull { query == "打开" + it.label }
        }
        if (destination != null) {
            return listOf(Answer("校园服务", destination.label,
                detail = destination.description + " 此页面使用独立的本地数据，不会同步演示记录。请勿填写真实账号。",
                page = destination))
        }
        val result = mutableListOf<Answer>()
        fun add(answer: Answer) { result += answer }
        val follow = text in listOf("明天呢", "后天呢", "今天呢", "明天呢？", "后天呢？")
        val moving = has("调课", "调到", "移到", "改到") && !has("提醒")
        val writing = moving || has("停课", "恢复课程") ||
            (has("提醒") && has("设置", "改", "调成", "取消", "提前", "关闭"))
        if (moving) {
            add(previewMove(day, explicitLesson?.name, text))
        } else if (writing) {
            val lesson = explicitLesson ?: courses(day).firstOrNull()
            val minutes = Regex("""(-?\d+)分""").find(text)?.groupValues?.get(1)
            val amount = when {
                has("取消提醒", "关闭提醒", "取消课程提醒") -> 0
                minutes != null -> minutes.toIntOrNull() ?: -1
                has("十五分钟") -> 15
                has("半小时", "三十分钟") -> 30
                has("十分钟") -> 10
                has("五分钟") -> 5
                else -> null
            }
            if (has("停课", "恢复课程") && !has("提醒")) {
                val target = explicitLesson
                if (target == null || (target !in courses(day) && (day to target.name) !in cancelled)) {
                    add(Answer("课程调整", "请指定当天课表中的一门课", suggestions = listOf("今天有什么课", "明天有什么课")))
                } else {
                    val key = day to target.name
                    val restore = has("恢复")
                    if (restore != (key in cancelled)) {
                        add(Answer("课程调整", if (restore) "这门课目前正常上课" else "这门课已经停课"))
                    } else {
                        pending = Pending(++sequence, target.name, null, day)
                        add(Answer("课程调整", "${dateLabel(day)} · ${target.name}",
                            listOf("当前" to if (restore) "停课" else "正常上课", "调整后" to if (restore) "正常上课" else "停课"),
                            "仅修改模拟课表。", actionId = sequence))
                    }
                }
            } else if (lesson == null || amount == null || amount !in 0..120 ||
                (explicitLesson == null && !has("第一节", "首节", "第一门"))) {
                add(Answer("课程提醒", "请指定课程和提前时间", detail = "提前 1 到 120 分钟，0 表示关闭。",
                    suggestions = listOf("软件工程提前10分钟提醒", "高数提前15分钟提醒")))
            } else {
                pending = Pending(++sequence, lesson.name, amount, day)
                add(Answer("课程提醒", "修改${lesson.name}的提醒",
                    listOf("当前" to reminderText(lesson.name), "修改后" to describe(amount)),
                    "仅更新演示记录，未开启系统通知。", actionId = sequence))
            }
        } else if (has("提醒")) {
            add(Answer("课程提醒", "我的提醒", (explicitLesson?.let { listOf(it) } ?: lessons)
                .map { it.name to reminderText(it.name) }, suggestions = listOf("软件工程提前10分钟提醒")))
        }
        if (!writing && (has("课表", "有课", "什么课", "哪几节", "上课", "几节课", "下一节", "下节课", "哪些课", "课程安排", "第一节课", "明天的课", "今天的课", "上什么") ||
                follow && lastRead == "courses")) {
            lastRead = "courses"
            val next = has("下节课", "下一节")
            val available = courses(day).filter { day != today || it.hour > clock.hour }
            val date = if (next && available.isEmpty()) day.plusDays(1) else day
            val all = if (next) (if (day == date) available else courses(date)).take(1) else courses(day)
            val selected = all.filter {
                when {
                    has("下午") -> it.hour >= 12
                    has("上午") -> it.hour < 12
                    else -> true
                }
            }
            add(Answer("课表查询", dateLabel(date) + if (next) " · 下一节课" else " · ${selected.size} 节课",
                selected.map { "%02d:00".format(it.hour) to "${it.name} · ${it.room}" },
                if (selected.isEmpty()) "这个时段没有课程。" else "",
                listOf("明天有什么课", "查空闲教室") + selected.take(1).flatMap {
                    listOf("${it.name}提前10分钟提醒", "${relative(date)}把${it.name}调到18点")
                }))
        }
        if (has("校园卡", "饭卡", "卡里", "一卡通", "消费", "花了") || (has("余额") && !has("电费"))) {
            add(cardBalance())
        }
        if (has("电量", "宿舍电", "宿舍还", "剩多少电", "多少度", "电费", "还能用几天", "寝室电")) {
            val readings = listOf(52, 47, 51)
            val left = 386
            add(Answer("宿舍用电", "剩余 ${left / 10.0} 度", listOf("宿舍" to "学七 · 302", "近三天日均" to "${readings.average() / 10} 度",
                "预计可用" to "约 ${left * readings.size / readings.sum()} 天"), "按近三天平均用电量估算。", listOf("查校园卡余额")))
        }
        val plan = has("复习", "学习计划", "备考")
        if (has("考试", "考场", "倒计时", "哪天考", "考什么", "考点") || plan) {
            val list = exams.filter { explicitLesson == null || it.first == explicitLesson.name }
                .filter { !has("本周", "这周") || today.dayOfWeek.value + it.second <= 7 }
            add(Answer("考试查询", if (list.isEmpty()) "该范围内暂无考试" else "近期考试 · ${list.size} 场",
                list.map { (course, days) -> course to "${dateLabel(today.plusDays(days))}  09:00 · 教二 ${201 + days}" },
                suggestions = listOf("按考试安排复习", "考试范围", "开始做题")))
            if (has("范围", "考什么", "内容", "考点") && list.isNotEmpty()) {
                val topics = mapOf("软件工程" to "需求分析、UML、软件测试", "计算机网络" to "TCP、IP 地址与路由",
                    "操作系统" to "进程调度、死锁、分页")
                add(Answer("复习范围", "课程复习重点", list.map { it.first to topics.getValue(it.first) },
                    "模拟课程大纲，实际范围以教师通知为准。", listOf("开始做题")))
            }
            if (plan && list.isNotEmpty()) {
                val first = list.first()
                add(Answer("复习规划", "优先准备${first.first}", listOf(
                    "今晚 19:00" to if (wrong.isEmpty()) "梳理核心概念，完成 5 道练习" else "重做 ${wrong.size} 道错题并整理原因",
                    "明晚 19:00" to "计时练习，核对易错知识点", "考前一天" to "回顾笔记，确认考场和证件"),
                    "距第一场还有 ${first.second} 天。", listOf("开始做题", "我的错题")))
            }
        }
        if (has("成绩", "绩点", "排名", "学分", "挂科")) {
            add(Answer("学业分析", "平均绩点 3.62", listOf("软件工程" to "92 分", "计算机网络" to "86 分",
                "数据结构" to "89 分", "专业排名" to "12 / 126"), "展示本学期部分课程，专业排名取自模拟学业档案。",listOf("帮我安排复习")))
        }
        if (has("空闲教室", "自习", "空教室", "找教室", "哪有教室", "开会", "讨论", "社团", "好友", "小组") || follow && lastRead=="rooms") {
            lastRead = "rooms"
            val group=has("开会", "讨论", "社团", "好友", "小组")
            val roomSlots = listOf("教一 A102" to listOf("14:00","19:00"), "教三 B305" to listOf("16:00","19:00"))
            val common = if (group) listOf("19:00") else listOf("14:00","16:00","19:00")
            if (group) add(Answer("共同空闲", "学习小组 · 4 人", listOf("共同空闲" to "19:00 – 20:30")))
            add(Answer("教室查询", dateLabel(day) + " · 文昌校区", roomSlots.map { (room, slots) ->
                room to slots.filter { it in common && (!has("晚上", "晚自习") || it=="19:00") }.joinToString(" / ")
            }, "模拟空闲时段，未提交预约。"))
        }
        if (has("充电桩", "充电站", "充电口", "充电位", "哪里充电")) add(Answer("充电桩", "附近有 8 个空闲插口",
            listOf("学七楼下" to "5 / 12 空闲", "文昌篮球场" to "3 / 10 空闲")))
        if (has("选课", "余量")) add(Answer("选课查询", "通识选修课",listOf("大学生心理健康" to "剩余 12 个名额", "摄影基础" to "剩余 3 个名额")))
        if (has("评教")) add(Answer("教学评价", "已完成 5 / 6 门",listOf("待评价" to "计算机网络")))
        if (has("班车", "校车")) add(Answer("班车时刻", "文昌 → 大学路", listOf("上午" to "08:15 / 09:45", "下午" to "14:45 / 17:15"),
            "演示时刻，实际安排请查当天班车通知。"))
        if (has("手册", "转专业", "奖学金", "蓝桥杯", "竞赛", "补考")) {
            val item = when {
                has("转专业") -> "转专业实施办法 · 第二部分" to "普通申请需取得本院学籍、修满一学期，在第一学期结束时提出。特殊情形另有条件，具体安排以教务处通知为准。"
                has("竞赛", "蓝桥杯") -> "课外科技竞赛工作管理办法 · 附件" to "蓝桥杯全国赛为一级乙等，江苏省赛为二级。报名时间和入口请查当期通知。"
                has("奖学金") -> "奖学金查询" to "先确定奖项名称，核对成绩、综合测评和限制条件。请在在线助手查询具体条款。"
                else -> "学生手册" to "可以查询普通转专业条件或蓝桥杯竞赛分级。更多原文请切换在线助手。"
            }
            add(Answer("手册摘读",item.first,detail=item.second,suggestions=listOf("转专业有什么条件", "蓝桥杯是什么级别")))
        }
        if (has("错题") && !plan) {
            if (wrong.isEmpty()) add(Answer("错题本","目前没有错题",detail="答错的题会自动收录，重做答对后移出。",suggestions=listOf("开始做题")))
            else add(question(wrong.first(),"错题重练 · 共 ${wrong.size} 题"))
        } else if (has("刷题","做题","出题","练习","下一题","来一题","再来一题","来道题","题库","来一道")) {
            add(question(nextQuiz,"随堂练习 · 第 ${nextQuiz + 1} 题"))
            nextQuiz = (nextQuiz + 1) % papers.size
        }
        if (result.isEmpty()) add(Answer("徐小海","我可以帮你查课表、查余额、做题和安排复习",
            detail="试试把几个问题放在一句话里，或点下面的示例。",suggestions=listOf("查校园卡余额、宿舍电量和明天的课表","考试安排","开始做题")))
        return result
    }

    private fun cardBalance(): Answer {
        val spending = listOf("早餐" to 650, "午餐" to 1450, "打印" to 250)
        fun money(fen: Int) = "¥%d.%02d".format(fen / 100, fen % 100)
        val spent = spending.sumOf { it.second }
        return Answer("校园卡", "可用余额  ${money(15000 - spent)}", spending.map { it.first to money(it.second) },
            "今日消费 ${money(spent)}，共 ${spending.size} 笔。", listOf("宿舍还剩多少电"))
    }

    private fun relative(day: LocalDate) = when (day) {
        now().toLocalDate() -> "今天"
        now().toLocalDate().plusDays(1) -> "明天"
        else -> "后天"
    }

    private fun canMove(day: LocalDate, name: String, hour: Int) =
        courses(day).none { it.name != name && kotlin.math.abs(it.hour - hour) < 2 }

    private fun previewMove(day: LocalDate, name: String?, text: String): Answer {
        val course = courses(day).firstOrNull { it.name == name }
        val hour = Regex("""(?<![\d:：])(\d{1,2})(?:点|:00|：00)""").find(text)?.groupValues?.get(1)?.toInt()
            ?.let { if (("下午" in text || "晚上" in text) && it in 1..11) it + 12 else it }
        if (course == null || hour == null || hour !in 8..20) {
            return Answer("临时调课", "请指定课程和整点时间", detail = "选择当天 8 点至 20 点之间的整点。",
                suggestions = courses(day).take(1).map { "${relative(day)}把${it.name}调到18点" })
        }
        if (course.hour == hour) return Answer("临时调课", "这门课已经在该时段")
        if (!canMove(day, course.name, hour)) return Answer("临时调课", "目标时段与其他课程冲突")
        pending = Pending(++sequence, course.name, null, day, hour)
        return Answer("临时调课", "${dateLabel(day)} · ${course.name}",
            listOf("当前" to "${course.hour}:00", "调整后" to "$hour:00"), "仅修改当天的模拟课表。", actionId = sequence)
    }

    private fun question(index: Int, label: String): Answer {
        currentQuiz = index
        val q = papers[index]
        return Answer(label, q.question, options = q.choices)
    }

    private fun grade(choice: Int): Answer {
        val id = checkNotNull(currentQuiz)
        currentQuiz = null
        val quiz = papers[id]
        val right = choice == quiz.correct
        attempts++
        if (right) { correct++; wrong.remove(id) } else wrong.add(id)
        return Answer("练习反馈", if (right) "答对了" else "已加入错题本",
            listOf("正确答案" to quiz.choices[quiz.correct], "本次答对" to "$correct / $attempts"),
            quiz.reason, listOf("下一题","我的错题"))
    }

    private fun describe(minutes: Int) = if (minutes == 0) "关闭" else "提前 $minutes 分钟"
    private fun reminderText(name: String) = describe(reminders[name] ?: 0)

    fun resolve(id: Long, approved: Boolean): Answer {
        val action = pending?.takeIf { it.id == id } ?: return Answer("确认", "操作已失效，请重新提出请求")
        pending = null
        if (!approved) return Answer("确认", "已取消，保留原设置")
        action.newHour?.let { hour ->
            if (!canMove(action.date, action.lesson, hour) || courses(action.date).none { it.name == action.lesson }) {
                return Answer("临时调课", "课程状态已变化，请重新查课表")
            }
            moved[action.date to action.lesson] = hour
            return Answer("临时调课", "已更新模拟课表", listOf(action.lesson to "${dateLabel(action.date)} $hour:00"),
                suggestions = listOf(relative(action.date) + "课表"))
        }
        val minutes = action.minutes
        if (minutes != null) {
            reminders[action.lesson] = minutes
            return Answer("课程提醒","已更新模拟提醒",listOf(action.lesson to describe(minutes)), suggestions=listOf("查看提醒"))
        }
        val key = action.date to action.lesson
        if (!cancelled.add(key)) cancelled.remove(key)
        return Answer("课程调整","已更新模拟课表",listOf(action.lesson to if (key in cancelled) "已停课" else "已恢复"),
            suggestions=listOf("今天有什么课", "明天有什么课"))
    }
}
