package com.dshaness.coursetable.data

/**
 * 教务导入的落地方式：追加（保留原课表）还是覆盖（整张换掉）。
 *
 * 为什么做成枚举 + 字符串存取，而不是直接存 `Boolean?`：
 * Kotlin/Native 的可空布尔到 Swift 会变成装箱的 `KotlinBoolean?`，
 * 两边界面都要多一层拆箱；而且「还没选过」和「选过追加」是两种状态，
 * 用空串和 "append" / "replace" 区分最直白（和 [AppSettings.jwLastImportMode] 对应）。
 *
 * 这个「上次的落地方式」放在 :core，安卓和 iOS 共用同一份解析规则与同一个存储字段。
 */
enum class JwImportMode(val storageValue: String) {
    /** 追加：重复的时段被新数据覆盖，其余保留 */
    Append("append"),

    /** 覆盖：整张课表换成这次导入的 */
    Replace("replace"),
}

/**
 * 把 [AppSettings.jwLastImportMode] 里的字符串还原成枚举。
 * 空串（还没选过）或任何不认识的值都返回 null——界面据此决定「第一次要问用户」。
 */
fun jwImportModeOf(raw: String): JwImportMode? =
    JwImportMode.entries.firstOrNull { it.storageValue == raw.trim().lowercase() }
