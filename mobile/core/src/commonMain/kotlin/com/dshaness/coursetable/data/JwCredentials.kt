package com.dshaness.coursetable.data

/**
 * 教务系统的账号密码（只在内存里传递，不做任何日志输出）。
 *
 * 连 [baseUrl] 一起存：**只有当前教务系统地址和保存时一致，才会自动填充/自动登录**。
 * 这样换了学校（或地址被改）时，旧账号绝不会被填进另一个域名。
 */
data class JwCredentials(val username: String, val password: String, val baseUrl: String)
