# 在线客户端适配器

本目录按原相对路径保留由 lvaxy 维护的手机工具、跨端对话协议、Android 和 iOS 接入代码及相应用例。服务端工具定义见 [client.py](../../backend/server/tools/client.py)。在线助手的调用顺序如下。

1. [AssistantPermissions.kt](core/src/commonMain/kotlin/com/dshaness/coursetable/assistant/AssistantPermissions.kt) 按授权声明本轮可用能力，服务端与注册表求交集。
2. [HandbookChat.kt](app/src/main/java/com/dshaness/coursetable/assistant/HandbookChat.kt) 等待已保存的暂停帧，随后调度手机工具。手机展示修改前后值，拒绝后不执行写入。
3. [HandbookChat.swift](iosApp/Sources/HandbookChat.swift) 提供 iOS 对应流程。使用前需替换示例域名并适配宿主的账户、课程、存储和授权接口。

宿主工程包含协作开发的独立应用，未随课程项目公开。本目录不参加演示 APK 的 Gradle 构建。静态契约检查读取这里的工具声明。独立 APK 的 [离线工具](../app/src/main/java/com/dshaness/coursetable/demo/CampusAgent.kt) 在本机执行，在线入口使用 Web 客户端。
