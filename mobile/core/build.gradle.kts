// Shared Kotlin Multiplatform core: parsing + domain + colour maths.
//
// commonMain is platform-free (CorePurityTest guards that), so adding the iOS targets below is
// all it takes to share this code with the SwiftUI app.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest
import java.util.Base64

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// iOS 的回归测试要拿和 JVM 完全相同的样本 PDF 跑。Kotlin/Native 没有 Java 那种 classpath
// 资源，所以把样本以 base64 形式生成成一个 Kotlin 源文件——只写进 build/，不入库，
// 也就不会出现「两边的样本悄悄不一致」。
val generateIosTestSamples by tasks.registering {
    val sampleNames = listOf("sample_timetable", "sample_multipage")
    val samplesDir = layout.projectDirectory.dir("src/jvmTest/resources")
    val targetDir = layout.buildDirectory.dir("generated/iosTestSamples")
    inputs.files(sampleNames.map { samplesDir.file("$it.pdf") }).withPropertyName("samples")
    outputs.dir(targetDir).withPropertyName("output")
    doLast {
        val out = targetDir.get().asFile
        out.mkdirs()
        val encoder = Base64.getEncoder()
        out.resolve("TestPdfSamples.kt").writeText(
            buildString {
                appendLine("package com.dshaness.coursetable.parse")
                appendLine()
                appendLine("// 由 core/build.gradle.kts 的 generateIosTestSamples 生成，不要手改。")
                appendLine("internal object TestPdfSamples {")
                for (name in sampleNames) {
                    val field = name.split('_').joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
                        .replaceFirstChar(Char::lowercaseChar)
                    val bytes = samplesDir.file("$name.pdf").asFile.readBytes()
                    append("    val ${field}Base64: String = \"")
                    append(encoder.encodeToString(bytes))
                    appendLine("\"")
                }
                appendLine("}")
            }
        )
    }
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    // iOS targets. Building these needs Xcode's iOS SDK; only the JVM target can be built until
    // Xcode is installed. Declaring them does not affect the Android build.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "SharedCore"
            isStatic = true
        }
    }

    // 显式应用默认层级模板。不写这一句本来也会自动应用，但那是「稍后」——
    // 下面的 sourceSets {} 里要按名字拿 iosTest 时它还不在，会报
    // "KotlinSourceSet with name 'iosTest' not found"。
    applyDefaultHierarchyTemplate()

    // iOS 的模拟器测试：KGP 默认走 `xcrun simctl spawn --standalone`，那会临时造一台设备，
    // 而本机 CoreSimulator 目录不允许这么写（报 "You don't have permission to save the file
    // … in the folder CoreSimulator"）。改成加到一台已经启动的设备上跑：
    //   xcrun simctl boot "iPhone 16"
    //   ./build.sh :core:iosSimulatorArm64Test
    // 这两个属性在「任务」上而不是 testRuns 上，别写错地方。
    tasks.withType<KotlinNativeSimulatorTest>().configureEach {
        standalone.set(false)
        device.set("iPhone 16")
    }

    sourceSets {
        commonMain.dependencies {
            // Exposed as `api` because these types appear in :core public signatures.
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.6.2")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation("junit:junit:4.13.2")
            // The PDF end-to-end test extracts text with upstream PdfBox on the JVM;
            // pdfbox-android's static init needs Android assets. Same source tree.
            implementation("org.apache.pdfbox:pdfbox:2.0.27")
            // 只给测试：把「组织成员二维码」真的画成 QR 再扫回来。
            // 主源码不用 ZXing（安卓 app 自己引 core，iOS 用 CoreImage），:core 依旧纯 Kotlin。
            implementation("com.google.zxing:core:3.5.3")
            // JwHttp 的重定向 / Cookie / 同源检查用本地 MockWebServer 验，不碰真实站点。
            implementation("com.squareup.okhttp3:mockwebserver:4.12.0")
        }
        // iosTest 是 iosArm64 / iosSimulatorArm64 的公共测试源集。
        // PDFKit 取词层的回归测试放这儿，跑 :core:iosSimulatorArm64Test 即可。
        getByName("iosTest").kotlin.srcDir(generateIosTestSamples)
    }
}
