# 测试报告

## 本次结果

| 对象 | 结果 | 实测覆盖范围 |
| --- | --- | --- |
| Python 后端和知识层 | 最近可用环境 110 项通过，25 项缺原件跳过。此前完整环境 135 项通过 | 完整环境语句 1906/2080（91.63%），分支 626/758（82.59%），合计 89.22% |
| Kotlin 共享核心 | 506 项 JVM 测试通过 | JaCoCo 行覆盖 5136/6120（83.92%） |
| Android 应用 | 162 项 JVM 测试通过，APK 构建成功 | JaCoCo 行覆盖 1531/13037（11.74%），主要缺口为 Compose 视图和设备交互 |
| Android 离线对话 | 18 项用例已计入 Android 总数 | CampusAgent 223/229（97.38%），ChatSession 28/28（100%）。仅统计这两个类 |
| Web | TypeScript 和 Vite 构建成功，浏览器回归通过 | 桌面资料筛选、问候与删除、390 像素深色视图、表格局部滚动、缺 PDF 降级 |
| 工具契约与离线评测 | 12 个名字匹配，2 个动作声明确认，54/54 场景通过 | 模拟模型和合成客户端，验证调度与状态转移 |

Python 完整测试在外部 SOURCE_ROOT 可读时跑通。另以默认目录运行，发现 135 项，110 项执行通过、25 项缺源文件跳过。JVM 测试运行使用 JaCoCo 0.8.13，通过 Gradle 测试进程采集行计数。Web、iOS 和设备仪器测试未采集行覆盖率。各模块使用不同统计器，不能把核心层百分比外推为全仓覆盖率。

## 聊天入口专项回归

本次迁移执行共享核心和 Android 的 JVM 测试、工具契约、静态检查、密钥扫描和 Android 模拟器操作。首次增量构建遇到新页面枚举尚未编入旧类文件，重新构建后两组 JVM 测试共 668 项通过，无失败、错误和跳过。后端没有代码改动，沿用同一后端版本的 Python、Web、依赖、注入、模拟评测和压力记录。[覆盖明细](evidence/coverage.json) 的 LINE 数组依次为已覆盖行和未覆盖行。

Android API 37 只读模拟器上已验证从聊天卡片分别进入校园工具、本地课表、成绩页和个人中心，均能通过系统返回键回到原会话，之后组合查询仍可显示三项结果。演示图只含示例数据。用户点击卡片前不会触发页面跳转。设备交互不计入 JVM 行覆盖。真实模型、教务账号及 iOS 需独立验证。

查看 [现场操作与截图](demo.md)、[离线回归用例](../mobile/app/src/test/java/com/dshaness/coursetable/demo/CampusAgentTest.kt) 和 [专项评审](../review/demo.md)。用例包含临时调课冲突、重复确认、切换对话、跨年查询和错题随复习计划变化。

## 复现与证据

- [后端用例](evidence/backend.json) 与 [覆盖率明细](evidence/coverage.json)。在 backend 运行 `python -m coverage run --branch --source=server,handbook -m unittest discover -s tests -v` 和 `python -m coverage report`，使用根虚拟环境解释器。
- [场景明细](evidence/eval.json)。包含闲聊 6、制度 12、班车 4、手机只读 20、确认动作 6、多工具组合 6。提供者沿固定计划发出工具调用，真实模型的意图识别和政策语义需另测。
- [浏览器回归](evidence/browser.json)。使用临时 API 与固定问候回复，浏览器错误列表为空。目录测试同时验证原始 PDF 缺失时返回 404。
- [本机压力记录](evidence/load.json)。执行 `python -O scripts/load_test.py`。100 并发、500 次读取，P95 约 2163 毫秒。64 个并发生成请求中 32 个完成，32 个按准入限制返回 503。主动停止约 1.98 秒，断线后取消状态落库。使用模拟模型、SQLite 与回环网络。
- [提示词边界](../security/injection.json)。脚本模拟不合规工具请求以验证执行层约束，详见 [安全报告](../security/README.md)。

按 [运行步骤](deployment.md) 准备依赖与浏览器后，根目录运行 `./tools/verify.ps1` 可依次检查协议、后端、离线样本、Web 和 JVM。已缓存 Android 构建依赖时，运行 `./tools/mobile-coverage.ps1` 可生成 .work/jacoco/app.xml 和 core.xml。首次采集需访问 Maven Central 下载代理和 CLI。

## 回归重点

跨平台协议由模拟调用和 JVM 用例验证。iOS 构建和设备行为未在 Windows 上验证。

| 场景 | 预期 | 证据入口 |
| --- | --- | --- |
| 接收 waiting_tool 后换进程恢复 | 延续同一消息，原步骤和引用顺序保持一致 | test_phone_round_trip_can_resume_on_another_worker |
| 恶意工具结果要求新增操作 | 未声明的手机操作不得触发 | test_tool_output_cannot_enable_unadvertised_action |
| 读取后撤销授权 | 丢弃已取得的个人数据 | revokedPermissionDiscardsAnAlreadyReadResult |
| 等待帧未保存 | 手机端不执行该工具 | unsavedWaitingFrameDoesNotExecuteTool |
| 不完整模型流 | 已输出部分文字后不重复请求 | test_partial_answer_is_not_replayed |
| 版本与权限变化 | 旧引用被拒绝，目录不暴露教师原文 | test_old_citation_cannot_silently_read_new_revision、SnapshotTests |

后续优先补齐 Android 确认卡、深色模式和跨页面恢复的设备测试，并安排真实教务和 iOS 验收。
