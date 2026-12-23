package com.dshaness.coursetable.data

import com.dshaness.coursetable.parse.JwProfileParser

/**
 * 「我的」页的二级/三级菜单：落点是原生详情，还是「在教务页打开」。
 *
 * 红线：这里的路径**全部**抄自 docs/JW-PORTAL-MAP.md（第 1 节顶栏菜单、第 2 节标签页），
 * 没有一条是编的。报名申请这一组 MAP 只记了路径、没记中文名，所以 title 留空，
 * 运行时用首页 DOM 里读到的真实菜单名（JwMenuParser）补；补不到就显示路径末段（诚实兜底）。
 */
sealed class JwNativeTarget {
    /** 个人信息页里某个标签页的字段列表（标题取自 JW-PORTAL-MAP 第 2 节）。 */
    class ProfileGroup(val title: String) : JwNativeTarget()

    /** 成绩页是表格 → 原生表格视图。 */
    object Grades : JwNativeTarget()

    /** 考试页是表格 → 原生表格视图。 */
    object Exams : JwNativeTarget()

    /** 个人课表：App 自己在「课表」页有原生渲染，这里只切页，不去开网页。 */
    object Timetable : JwNativeTarget()
}

/**
 * 菜单节点。有 [children] 就是「还有下一级」，否则是叶子。
 *
 * [path] 是**相对教务地址**的路径（不带 /jwglxt 前缀；空串 = 原生项）。
 */
data class JwNavItem(
    val id: String,
    val title: String,
    val path: String = "",
    val native: JwNativeTarget? = null,
    val children: List<JwNavItem> = emptyList(),
    /** 教务菜单的 gnmkdm 代码；正方页面缺它会直接回 500。 */
    val gnmkdm: String = "",
) {
    val isLeaf: Boolean get() = children.isEmpty()

    /** 叶子且没有原生落点 → 只能在教务页里打开。 */
    val opensWeb: Boolean get() = isLeaf && native == null

    /** 实际交给 WebView 的路径：保留原有 query，再补 gnmkdm。 */
    fun webPath(): String {
        if (gnmkdm.isBlank()) return path
        val sep = if (path.contains('?')) '&' else '?'
        return path + sep + "gnmkdm=" + gnmkdm
    }
}

data class JwNavSection(val id: String, val title: String, val items: List<JwNavItem>)

/** 菜单标题：优先静态标题，其次从教务首页读到的真实菜单名，最后退化成路径末段。 */
fun JwNavItem.displayTitle(menuTitles: Map<String, String>): String =
    title.ifBlank { menuTitles[path].orEmpty().ifBlank { JwMenuCatalog.fallbackTitle(path) } }

object JwMenuCatalog {

    /** 教务系统所有功能路径都挂在 /jwglxt 下，菜单目录里统一不带这个前缀。 */
    private const val SCOPE_PREFIX = JwUrl.SCOPE_PREFIX

    /** 把运行时拿到的路径（可能带 /jwglxt、可能有前缀域名）归一化成目录里的形式。 */
    fun normalizePath(raw: String): String {
        val trimmed = raw.trim()
        val at = trimmed.indexOf(SCOPE_PREFIX)
        return if (at >= 0) trimmed.substring(at + SCOPE_PREFIX.length) else trimmed
    }

    /** 没有真实菜单名时的兜底标题：路径最后一段，去掉 .html 与 _cx… 尾巴。 */
    fun fallbackTitle(path: String): String {
        val last = path.substringBefore('?').trimEnd('/').substringAfterLast('/')
        val name = last.removeSuffix(".html").substringBefore("_cx")
        return name.ifBlank { "教务功能" }
    }

    // ------------------------------------------------------------ 顶栏 5 组（41 项）

    /** 信息查询（19 项）。MAP 第 1 节。 */
    val inquiry: List<JwNavItem> = listOf(
        web("q-xgrxx", "查询个人信息", "/xsxxxggl/xsgrxxwh_cxXsgrxx.html", "N100801"),
        JwNavItem("q-cj", "学生成绩查询", "/cjcx/cjcx_cxDgXscj.html", JwNativeTarget.Grades),
        JwNavItem("q-ks", "考试信息查询", "/kwgl/kscx_cxXsksxxIndex.html", JwNativeTarget.Exams),
        JwNavItem("q-kb", "个人课表查询", "/kbcx/xskbcx_cxXskbcxIndex.html", JwNativeTarget.Timetable),
        web("q-bjkb", "班级课表查询", "/kbdy/bjkbdy_cxBjkbdyIndex.html", "N214505"),
        web("q-kxjs", "查询空闲教室", "/cdjy/cdjy_cxKxcdlb.html", "N2155"),
        web("q-xl", "校历查询", "/pkgl/xlglMobile_cxXlIndexForxs.html", "Y210501"),
        web("q-xyyj", "学业预警处理查询", "/xyyjjk/xyyjclcx_cxXyyjclcxxsIndex.html", "N305516"),
        web("q-xyqk", "学生学业情况查询", "/xsxy/xsxyqk_cxXsxyqkIndex.html?echarts=1", "N105515"),
        web("q-xjyd", "学籍异动审批状态", "/xjyd/xjydcxMobile_cxXjydspztForMobile.html", "Y102015"),
        web("q-kbnew", "学生课表查询(新)", "/kbcx/xskbcxMobile_cxTimeTableIndex.html", "Y253511"),
        web("q-kjs-new", "空教室查询", "/cdjy/cdjyMobile_cxKxcdIndex.html", "Y219905"),
        web("q-jcmx", "教材明细查询", "/jcmxcx/jcmxcx_cxJcmxcxIndex.html", "N759020"),
        web("q-jcfy", "教材费用查询", "/jcfycx/jcfycx_cxJcfycxIndex.html", "N759025"),
        web("q-cxkccx", "重修课程查询", "/cxkccx/cxkccx_cxCxkccxIndex.html", "N255720"),
        web("q-xkmd", "选课名单查询", "/xkcx/xkmdcx_cxXkmdcxIndex.html", "N255010"),
        web("q-jxdm", "教学点名情况查询", "/jxdmgl/jxdmqkcx_cxJxdmqkcxIndex.html", "N254315"),
        web("q-zsdy", "学生证书打印", "/xszsdy/xszsdy_cxXszsdyIndex.html", "N109835"),
        web("q-tzgg", "学生通知公告查询", "/xtgl/xwglMobile_cxMoreXwList.html", "Y011010"),
    )

    /** 信息维护（3 项）。MAP 第 1 节。 */
    val maintenance: List<JwNavItem> = listOf(
        web("m-grxx", "学生个人信息维护", "/xsxxxggl/xsgrxxwh_cxXsGrxxxgIndex.html", "N100808"),
        web("m-jhr", "学生监护人信息采集", "/xsxxxggl/xsjhrxxcj_cxXsjhrxxcjIndex.html", "N100802"),
        web("m-byzp", "毕业照片确认", "/byzpqr/byzpqr_cxByzpqrIndex.html", "N109566"),
    )

    /**
     * 报名申请（15 项）。MAP 只给了路径、**没给中文名**，所以 title 留空，
     * 运行时用真实菜单名补（见 JwNavItem.displayTitle）。
     */
    val applications: List<JwNavItem> = listOf(
        web("a-1", "", "/xjyd/xjydsq_cxXjydsq.html?doType=details", "N102020"),
        web("a-2", "", "/cxbm/cxbm_cxXscxbmIndex.html", "N1056"),
        web("a-3", "", "/xszzy/xszzysqgl_cxXszzysqIndex.html?doType=details", "N106204"),
        web("a-4", "", "/kjgl/kjbm_cxXskjbm.html?xmlbfl=1001", "N2510"),
        web("a-5", "", "/jxrwbmgl/jxrwxmbm_cxJxrwxmbmIndex.html", "N2511"),
        web("a-6", "", "/cjxfrdgl/cjxfrdsq_cxCjxfrdsq.html?doType=details", "N306010"),
        web("a-7", "", "/bkgl/bkmdwh_cxBkmdIndex.html", "N352510"),
        web("a-8", "", "/cxfxbj/cxfxbj_cxCxfxbjsqIndex.html", "N4712"),
        web("a-9", "", "/xszgzsgl/xszgzssq_cxXszssqIndex.html", "N783020"),
        web("a-10", "", "/jcdggl/jcck_cxXstssqIndex.html", "N824203"),
        web("a-11", "", "/xsjsgl/xkjssq_cxXsxkjssqIndex.html", "N432043"),
        web("a-12", "", "/xssxgl/xslycgsb_cxXslycgsbIndex.html", "N545006"),
        web("a-13", "", "/fxgl/fxdsghgl_cxFxdsghsqIndex.html", "N105240"),
        web("a-14", "", "/kjgl/kjbmMobile_cxXsdjksbmIndexForMobile.html", "Y2510"),
        web("a-15", "", "/myzg/myzgsq_cxMyzgsqIndex.html", "N309401"),
    )

    /** 选课（2 项）。MAP 第 1 节。 */
    val courseSelection: List<JwNavItem> = listOf(
        web("s-zzxk", "自主选课", "/xsxk/zzxkyzb_cxZzxkYzbIndex.html", "N253512"),
        web("s-jcdy", "教材预订", "/xsxk/tjxkyzb_cxXkResultTjxkYzb.html", "N253520"),
    )

    /** 教学评价（2 项）。MAP 只给了路径，中文名运行时补。 */
    val evaluation: List<JwNavItem> = listOf(
        web("e-1", "", "/xspjgl/xspj_cxXspjIndex.html?doType=details", "N401605"),
        web("e-2", "", "/xspjgl/xspjMobile_cxXspjxxMobileIndex.html?sfxsPjsm=1", "N401606"),
    )

    // ------------------------------------------------------------ 「我的」页的树

    /** 个人信息 → 10 个标签页（JW-PORTAL-MAP 第 2 节）。 */
    val personalInfo: List<JwNavItem> = JwProfileParser.TAB_TITLES.mapIndexed { index, title ->
        JwNavItem(
            id = "p-" + index,
            title = title,
            native = JwNativeTarget.ProfileGroup(title),
        )
    }

    /** 学业：能读到数据的走原生，其余跳教务页。 */
    val academics: List<JwNavItem> = listOf(
        JwNavItem("y-cj", "我的成绩", "/cjcx/cjcx_cxDgXscj.html", JwNativeTarget.Grades),
        JwNavItem("y-ks", "考试信息", "/kwgl/kscx_cxXsksxxIndex.html", JwNativeTarget.Exams),
        JwNavItem("y-kb", "个人课表", "/kbcx/xskbcx_cxXskbcxIndex.html", JwNativeTarget.Timetable),
        web("y-xyyj", "学业预警", "/xyyjjk/xyyjclcx_cxXyyjclcxxsIndex.html", "N305516"),
        web("y-xyqk", "学生学业情况", "/xsxy/xsxyqk_cxXsxyqkIndex.html?echarts=1", "N105515"),
        web("y-xjyd", "学籍异动审批状态", "/xjyd/xjydcxMobile_cxXjydspztForMobile.html", "Y102015"),
        web("y-xl", "校历查询", "/pkgl/xlglMobile_cxXlIndexForxs.html", "Y210501"),
    )

    /** 教务服务：对应顶栏那 5 组。 */
    val services: List<JwNavItem> = listOf(
        group("g-q", "信息查询", "inquiry", inquiry),
        group("g-m", "信息维护", "maintenance", maintenance),
        group("g-a", "报名申请", "applications", applications),
        group("g-s", "选课", "selection", courseSelection),
        group("g-e", "教学评价", "evaluation", evaluation),
    )

    /**
     * 「我的」页一级菜单（这就是「二级菜单」的入口那一层）。
     *
     * 顺序按**使用频率**排：教务服务最常用，放最上面；个人信息最不常翻，放最后。
     * （2026-10-16 应要求把「教务服务」与「个人信息」对调。）
     */
    val sections: List<JwNavSection> = listOf(
        JwNavSection("service", "教务服务", services),
        JwNavSection("academic", "学业", academics),
        JwNavSection("personal", "个人信息", personalInfo),
    )

    private fun web(id: String, title: String, path: String, gnmkdm: String) =
        JwNavItem(id = id, title = title, path = path, gnmkdm = gnmkdm)

    private fun group(id: String, title: String, key: String, items: List<JwNavItem>) =
        JwNavItem(id = id, title = title, children = items)
}
