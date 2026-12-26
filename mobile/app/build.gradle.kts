import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    // 首次翻周卡顿：课表 / Pager / 手势代码首次运行要解释执行 + JIT。Baseline Profile 让 release
    // 安装后直接 AOT 编译这些路径（debug 包是 debuggable，不会用 profile）。见 HANDOFF 第 74 节。
    id("androidx.baselineprofile")
}

val localManagementTest = providers.gradleProperty("localManagementTest").orNull == "true"

// Public user API only; admin authentication never enters the App. No guessed production domain.
val managementBase = providers.gradleProperty("managementBaseUrl").orElse("").get().trimEnd('/')
if (managementBase.isNotBlank()) {
    val uri = URI(managementBase)
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null && uri.host != null && uri.rawPath.isNullOrEmpty())
    require(uri.scheme == "https" || (localManagementTest && uri.scheme == "http" && uri.host == "127.0.0.1"))
    require(!managementBase.contains('"') && !managementBase.contains('\\'))
}

android {
    testCoverage { jacocoVersion = "0.8.13" }
    namespace = "com.dshaness.coursetable"
    compileSdk = 36

    defaultConfig {
        applicationId = "me.lovexh.xhagent.course"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        // Android 11 起（用户要求）。动态取色从 12 起才有，代码里做了降级。
        minSdk = 30
        targetSdk = 36
        // 个人教务课表同步学校校历，高于已发布的 1.1.0 / 63。
        versionCode = if (localManagementTest) providers.gradleProperty("managementTestVersionCode").orElse("69").get().toInt() else 71
        versionName = "1.4.0"
        buildConfigField("String", "MANAGEMENT_BASE_URL", "\"$managementBase\"")
        buildConfigField("boolean", "LOCAL_MANAGEMENT_TEST", localManagementTest.toString())
        // 底栏「未松手已切页」需要真的按下/移动、不抬手就断言，用 Compose 仪器测试。
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        localeFilters += listOf("zh", "en")
    }

    buildTypes {
        debug {
            enableAndroidTestCoverage = providers.gradleProperty("campusCoverage").orNull == "true"
            if (!localManagementTest) applicationIdSuffix = ".debug"
            versionNameSuffix = if (localManagementTest) "-management-local" else "-debug"
            // 调试通过 adb reverse 连接课程版后端。
            val handbookBase = providers.gradleProperty("handbookTestBaseUrl").orElse("http://127.0.0.1:8010").get()
            require(handbookBase == "https://assistant.example.invalid" || handbookBase.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+")))
            buildConfigField("String", "HANDBOOK_BASE_URL", "\"$handbookBase\"")
            isMinifyEnabled = false

        }
        release {
            if (localManagementTest) versionNameSuffix = "-management-local"

            buildConfigField("String", "HANDBOOK_BASE_URL", "\"https://assistant.example.invalid\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )

        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}",
            "META-INF/DEPENDENCIES",
            "META-INF/INDEX.LIST",
            "META-INF/*.kotlin_module",
            // PdfBox 依赖的 BouncyCastle 里，后量子密码算法的大体积配置用不到。
            "org/bouncycastle/pqc/**",
        )
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // Shared pure-Kotlin logic (parsing, domain, colour math).
    implementation(project(":core"))
    implementation("org.commonmark:commonmark:0.30.1")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.30.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.activity:activity-compose:1.12.4")

    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.navigation:navigation-compose:2.9.5")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    // PDF 解析（文字层 + 坐标，纯 Java，无需原生库）
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // 「我的组织」二维码：只引 ZXing 的 core（编码 + 解码都在这里），
    // **不要**引 android-core / client（那是给旧 Camera 预览和 Activity 用的整套，
    // 会把 APK 撑大且与本项目的 CameraX 预览重复）。相机预览用 CameraX。
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")

    // 桌面小组件用经典 RemoteViews 手写，不用 Glance：
    // 小米规范要求小部件跑在 :widgetProvider 独立进程，而 Glance 的渲染会话
    // 是进程内状态 + WorkManager 驱动，跨进程会直接崩（No session available for key ...）。
    // 小部件内容就是几行文字，手写反而更简单、也能把 Glance + WorkManager 两个依赖省掉。

    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // 新模拟器已移除旧 Espresso 反射调用的 InputManager.getInstance。
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // 侧载（adb install / 文件安装）时由 ProfileInstaller 把 baseline.prof 交给 ART
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    baselineProfile(project(":baselineprofile"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // 单元测试里用上游 PdfBox 取词：pdfbox-android 的静态初始化依赖 Android 资源，
    // 在 JVM 上跑不起来。两者同源，PDFTextStripper 的取词行为一致。
    testImplementation("org.apache.pdfbox:pdfbox:2.0.27")
}
