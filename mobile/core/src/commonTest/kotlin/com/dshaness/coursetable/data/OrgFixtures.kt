package com.dshaness.coursetable.data

/** 组织/二维码测试用的假数据——**不要**把真实姓名课表写进仓库。 */
internal object OrgFixtures {

    val periods: List<PeriodTime> = listOf(
        PeriodTime(1, "08:00", "08:40"),
        PeriodTime(2, "08:45", "09:25"),
        PeriodTime(3, "09:45", "10:25"),
        PeriodTime(4, "10:30", "11:10"),
        PeriodTime(5, "11:15", "11:55"),
        PeriodTime(6, "14:00", "14:40"),
        PeriodTime(7, "14:45", "15:25"),
        PeriodTime(8, "15:45", "16:25"),
        PeriodTime(9, "16:30", "17:10"),
        PeriodTime(10, "17:15", "17:55"),
        PeriodTime(11, "19:00", "19:40"),
        PeriodTime(12, "19:45", "20:25"),
    )

    val periodStarts: List<String> = OrgAvailability.periodStarts(periods)

    /**
     * 一张「满载」课表：23 门课，名字/教师/地点都按常见长度取（不是真实信息）。
     * 二维码容量测试就用它量字节数。
     */
    val fullCourses: List<Course> = listOf(
        Course(name = "高等数学（上）", teacher = "张伟", location = "教三-201", weekday = 1, startPeriod = 1, endPeriod = 2),
        Course(name = "大学英语（三）", teacher = "王芳", location = "外语楼-305", weekday = 1, startPeriod = 3, endPeriod = 4),
        Course(name = "数据结构与算法", teacher = "李文", location = "信息楼-402", weekday = 1, startPeriod = 6, endPeriod = 7),
        Course(name = "计算机网络", teacher = "陈静", location = "信息楼-205", weekday = 1, startPeriod = 11, endPeriod = 12),
        Course(name = "操作系统", teacher = "教师22", location = "信息楼-301", weekday = 2, startPeriod = 1, endPeriod = 2),
        Course(name = "线性代数", teacher = "赵强", location = "教三-105", weekday = 2, startPeriod = 3, endPeriod = 3),
        Course(name = "概率论与数理统计", teacher = "周敏", location = "教二-303", weekday = 2, startPeriod = 8, endPeriod = 9),
        Course(name = "大学物理", teacher = "李娜", location = "理科楼-108", weekday = 3, startPeriod = 1, endPeriod = 2),
        Course(name = "电路分析基础", teacher = "吴涛", location = "实验楼-201", weekday = 3, startPeriod = 4, endPeriod = 5),
        Course(name = "数字逻辑", teacher = "郑凯", location = "信息楼-110", weekday = 3, startPeriod = 6, endPeriod = 6),
        Course(name = "马克思主义基本原理", teacher = "何静", location = "人文楼-401", weekday = 3, startPeriod = 10, endPeriod = 10),
        Course(name = "大学体育（三）", teacher = "刘伟", location = "体育馆", weekday = 4, startPeriod = 3, endPeriod = 4),
        Course(name = "编译原理", teacher = "许诺", location = "信息楼-403", weekday = 4, startPeriod = 6, endPeriod = 7),
        Course(name = "软件工程", teacher = "林芳", location = "信息楼-208", weekday = 4, startPeriod = 11, endPeriod = 11),
        Course(name = "数据库系统", teacher = "黄磊", location = "信息楼-302", weekday = 5, startPeriod = 1, endPeriod = 2),
        Course(name = "人工智能导论", teacher = "徐宁", location = "信息楼-501", weekday = 5, startPeriod = 6, endPeriod = 7),
        Course(name = "机器学习", teacher = "马超", location = "信息楼-502", weekday = 5, startPeriod = 8, endPeriod = 9),
        Course(name = "深度学习", teacher = "高远", location = "信息楼-503", weekday = 5, startPeriod = 12, endPeriod = 12),
        Course(name = "计算机图形学", teacher = "罗静", location = "信息楼-405", weekday = 6, startPeriod = 3, endPeriod = 4),
        Course(name = "嵌入式系统", teacher = "袁磊", location = "实验楼-305", weekday = 6, startPeriod = 8, endPeriod = 9),
        Course(name = "英语听说", teacher = "唐雪", location = "外语楼-201", weekday = 6, startPeriod = 11, endPeriod = 11),
        Course(name = "创新创业基础", teacher = "邓辉", location = "创业楼-101", weekday = 7, startPeriod = 3, endPeriod = 4),
        Course(name = "计算机组成原理", teacher = "傅强", location = "信息楼-206", weekday = 7, startPeriod = 6, endPeriod = 7),
    )

    fun member(
        name: String = "张三",
        className: String = "计科2301",
        courses: List<Course> = fullCourses,
    ): OrgMember = OrgMember(
        name = name,
        className = className,
        periodStarts = periodStarts,
        courses = courses,
    )

    fun availabilityMember(
        name: String = "张三",
        courses: List<Course> = listOf(
            Course(name = "高等数学", weekday = 1, startPeriod = 1, endPeriod = 2),
            Course(name = "数据结构", weekday = 1, startPeriod = 6, endPeriod = 7),
        ),
        periodStarts: List<String> = OrgFixtures.periodStarts,
    ): AvailabilityMember = AvailabilityMember(name = name, courses = courses, periodStarts = periodStarts)
}
