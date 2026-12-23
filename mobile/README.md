# 从聊天进入校园服务

Android 启动后先显示聊天。选“更多提问”或用键盘输入指令。模拟工具使用内存中的虚构档案。进入本机页面前，助手会说明该页的数据范围，等待用户点击。页面跳转只接受四个固定目标。

| 指令或能力 | 入口与实现 | 验证重点 |
| --- | --- | --- |
| 打开本地课表 | [对话调度](app/src/main/java/com/dshaness/coursetable/demo/CampusAgent.kt) · [课表视图](app/src/main/java/com/dshaness/coursetable/ui/timetable/TimetableScreen.kt) | 导入、教学周、调停课、提醒与冲突 |
| 打开校园工具 | [工具页](app/src/main/java/com/dshaness/coursetable/ui/tools/ToolsScreen.kt) | 空闲教室、选课、评教、充电和本地工具 |
| 打开成绩页 | [成绩视图](app/src/main/java/com/dshaness/coursetable/ui/profile/GradesScreen.kt) | 学期和缓存状态，不用虚构成绩覆盖本机记录 |
| 打开个人中心 | [个人页](app/src/main/java/com/dshaness/coursetable/ui/profile/ProfileScreen.kt) | 个人资料、设置与本地数据管理 |
| 在线原生助手 | [对话往返](app/src/main/java/com/dshaness/coursetable/assistant/HandbookChat.kt) · [权限](core/src/commonMain/kotlin/com/dshaness/coursetable/assistant/AssistantPermissions.kt) | 工具声明、等待帧、调用编号和写入确认 |
| iOS 适配 | [助手视图](iosApp/Sources/AssistantView.swift) · [共享工程](core/build.gradle.kts) | 需要 macOS 和 Xcode 另验 |

## 数据和运行条件

离线对话直接可用。第三方服务使用示例域名，校园卡余额、宿舍电量与题库使用模拟数据。模拟查询、真实客户端缓存与在线会话隔离。不要在课程演示中填写生产凭据。

构建及端口转发见 [运行指南](../docs/deployment.md)。单元测试中的两份课表 PDF 由 [样本生成器](tools/make_sample_timetable_pdf.py) 创建。安装 ReportLab 后，从 mobile 运行下列命令。

```sh
python tools/make_sample_timetable_pdf.py core/src/jvmTest/resources/sample_timetable.pdf core/src/jvmTest/resources/sample_multipage.pdf
```

[来源与贡献说明](../docs/contributions.md) · [测试范围](../docs/testing.md) · [图标许可](third_party/lucide/LICENSE)
