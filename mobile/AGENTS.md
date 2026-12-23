# 移动端工程规约

从 mobile/build.ps1 或 build.sh 调用 Gradle。固定 JDK 21，检查 Android SDK 36。

## 修改边界

保持 Kotlin 包名与跨端模型兼容，使用独立 applicationId 和本机调试签名。接口字段行为由两端共同验证。

## 验证

运行 :core:jvmTest、:app:testDebugUnitTest 与 :app:assembleDebug，单独记录 iOS 验证条件。
