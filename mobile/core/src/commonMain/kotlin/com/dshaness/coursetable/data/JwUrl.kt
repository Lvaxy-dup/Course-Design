package com.dshaness.coursetable.data

/**
 * 教务系统 URL 的**唯一**拼装入口（安卓 + iOS 共用）。
 *
 * 为什么要有这一层：`docs/JW-PORTAL-MAP.md` 里记的菜单路径，抄进
 * [JwMenuCatalog] 时**统一去掉了** [SCOPE_PREFIX] 前缀（目录里的约定，方便和运行时
 * DOM 里读到的路径对齐）。如果直接 `base + path` 拼出来就是
 * `http://jw.example.invalid/cdjy/cdjy_cxKxcdlb.html` —— 少了那一层 `/jwglxt`，
 * 正方会把它当成不存在的路径。
 *
 * **实测结论（2026-10-16，真实站点只读 GET，未提交任何表单）**：
 * - `http://jw.example.invalid/cdjy/cdjy_cxKxcdlb.html`（不带前缀）→ **404**，
 *   正文就是 **“Sorry, Page Not Found”**（这就是用户看到的那个页面）；
 * - `http://jw.example.invalid/jwglxt/cdjy/cdjy_cxKxcdlb.html`（带前缀）→ **302**
 *   跳 `/jwglxt/xtgl/login_slogin.html`（会话过期时），登录后是 200。
 *   302 或 200 都算对——**关键是不能再出现 Not Found**。
 *
 * 复现脚本：`tools/verify-jw-url-prefix.sh`（只 GET，不提交）。
 */
object JwUrl {

    /** 正方所有功能都挂在这一层下。 */
    const val SCOPE_PREFIX = "/jwglxt"

    /** 登录页（相对 [SCOPE_PREFIX]，交给 [resolve] 补前缀）。 */
    const val LOGIN_PATH = "/xtgl/login_slogin.html"

    /** 没填地址时的默认教务系统（和 AppSettings.jwBaseUrl 的默认值一致）。 */
    const val DEFAULT_BASE_URL = "http://jw.example.invalid"

    /**
     * 把地图里的 [path] 拼成完整 URL。
     *
     * - [baseUrl] 末尾斜杠、末尾误填的 `/jwglxt` 都会被归一化；
     * - [path] 已经是 http(s) 绝对地址时原样返回（照片接口偶尔会给全路径）；
     * - [path] 已经带 `/jwglxt` 时**不重复补**（幂等，原生取数那几步本来就写的是带前缀的）；
     * - 其余相对路径前补一层 `/jwglxt`。
     *
     * 这就是上面那条实测结论的落点：**不能少了 /jwglxt**。
     */
    fun resolve(baseUrl: String, path: String): String {
        val rawPath = path.trim()
        if (rawPath.isEmpty()) return normalizeBase(baseUrl)
        if (rawPath.startsWith("http://") || rawPath.startsWith("https://")) return rawPath
        var base = normalizeBase(baseUrl)
        if (base.isEmpty()) base = DEFAULT_BASE_URL
        val withSlash = if (rawPath.startsWith("/")) rawPath else "/" + rawPath
        return if (withSlash == SCOPE_PREFIX || withSlash.startsWith(SCOPE_PREFIX + "/")) {
            base + withSlash
        } else {
            base + SCOPE_PREFIX + withSlash
        }
    }

    /** 只归一化基地址：去空白、去末尾斜杠、把误填的 /jwglxt 去掉。 */
    fun normalizeBase(baseUrl: String): String {
        var base = baseUrl.trim().trimEnd('/')
        if (base.endsWith(SCOPE_PREFIX)) base = base.dropLast(SCOPE_PREFIX.length).trimEnd('/')
        return base
    }

    /** 登录页的完整 URL。 */
    fun loginUrl(baseUrl: String): String = resolve(baseUrl, LOGIN_PATH)
}
