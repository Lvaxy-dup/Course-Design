// 依赖仓库：优先阿里云镜像（国内下载快），未命中时回落到官方仓库。
pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "XHAgentMobile"
include(":app")

// Shared pure-Kotlin core (parsing / domain / colour math), used by Android and, later, iOS.
include(":core")

// Baseline Profile 生成器（Macrobenchmark）：在 API 33+ 设备/模拟器上跑一遍启动 + 翻周 + 切页，
// 把用到的代码写进 app 的 baseline-prof.txt，release 包安装后这些代码直接 AOT 编译。见 HANDOFF 第 74 节。
include(":baselineprofile")
