package com.dshaness.coursetable.data

/**
 * 「我的」页菜单条目配哪个图标。只给**语义**，画成什么样由各平台自己决定。
 *
 * 按标题关键词挑，不按 id：「报名申请」那 15 项的中文名要登录后从教务菜单读
 * （[JwNavItem.displayTitle]），学校改名或加新项也能自动配上；认不出的退回 [Document]。
 */
enum class JwMenuGlyph {
    Grades, Exam, Timetable, Calendar, Trend, Warning, Swap, Room, Book, Retake,
    Checklist, Award, Bell, Star, Photo, Family, Phone, Route, IdCard, Academic,
    Edit, Form, Search, More, Document,
}

/** 顺序有讲究：先认具体的（「学业预警处理查询」是预警，不是查询），最后才认「查询」「申请」这类泛词。 */
private val GLYPH_RULES: List<Pair<List<String>, JwMenuGlyph>> = listOf(
    listOf("预警") to JwMenuGlyph.Warning,
    listOf("成绩", "学分") to JwMenuGlyph.Grades,
    listOf("考试", "补考", "考级") to JwMenuGlyph.Exam,
    listOf("课表") to JwMenuGlyph.Timetable,
    listOf("校历") to JwMenuGlyph.Calendar,
    listOf("学业情况") to JwMenuGlyph.Trend,
    listOf("异动") to JwMenuGlyph.Swap,
    listOf("教室", "场地") to JwMenuGlyph.Room,
    listOf("教材") to JwMenuGlyph.Book,
    listOf("重修") to JwMenuGlyph.Retake,
    listOf("选课", "名单", "点名") to JwMenuGlyph.Checklist,
    listOf("证书", "奖惩", "资格") to JwMenuGlyph.Award,
    listOf("通知", "公告") to JwMenuGlyph.Bell,
    listOf("评价", "评教") to JwMenuGlyph.Star,
    listOf("照片") to JwMenuGlyph.Photo,
    listOf("监护人", "家庭") to JwMenuGlyph.Family,
    listOf("联系") to JwMenuGlyph.Phone,
    listOf("培养方案") to JwMenuGlyph.Route,
    listOf("个人信息", "基本信息") to JwMenuGlyph.IdCard,
    listOf("学籍") to JwMenuGlyph.Academic,
    listOf("维护") to JwMenuGlyph.Edit,
    listOf("报名", "申请") to JwMenuGlyph.Form,
    listOf("查询") to JwMenuGlyph.Search,
    listOf("其他") to JwMenuGlyph.More,
)

fun jwMenuGlyph(title: String): JwMenuGlyph =
    GLYPH_RULES.firstOrNull { (keys, _) -> keys.any { title.contains(it) } }?.second ?: JwMenuGlyph.Document
