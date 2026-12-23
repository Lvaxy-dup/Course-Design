// Baseline Profile 生成器（HANDOFF 第 74 节）。
//
// 运行：./build.sh :app:generateReleaseBaselineProfile（Windows 用 build.ps1 / gradlew.bat 同名任务），
// 需要一台已连接的 API 33+ 设备或模拟器（官方要求：已 root，或 API 33 及以上）。
// 结果写回 app/src/release/generated/baselineProfiles/，随代码入库，正常构建 release 时自动打包。
plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.dshaness.coursetable.baselineprofile"
    compileSdk = 36

    defaultConfig {
        minSdk = 30
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    targetProjectPath = ":app"
}

baselineProfile {
    // 用已连接的模拟器 / 真机（不额外下载 Gradle Managed Device 镜像）
    useConnectedDevices = true
}

dependencies {
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
}
