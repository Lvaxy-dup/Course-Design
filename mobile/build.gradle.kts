// 顶层构建文件。compileSdk 36 需要 AGP 8.9+；Compose 编译器由 Kotlin 2.x 插件提供。
plugins {
    id("com.android.application") version "8.9.2" apply false
    // Baseline Profile 生成模块（:baselineprofile）用：测试模块 + 官方 baselineprofile 插件
    id("com.android.test") version "8.9.2" apply false
    id("androidx.baselineprofile") version "1.4.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.2.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.20" apply false
}
