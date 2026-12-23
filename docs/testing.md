# 测试报告

## 本次结果

| 对象 | 结果 | 实测覆盖范围 |
| --- | --- | --- |
| Python 后端和知识层 | 本轮 110 项通过，25 项缺原件跳过。此前完整环境 135 项通过 | 完整环境语句 1906/2080（91.63%），分支 626/758（82.59%），合计 89.22% |
| Android 应用 | 16 项 JVM 测试通过，调试 APK 构建成功 | 独立工程 JaCoCo 行覆盖 289/549（52.64%），主要缺口为 Compose 视图 |
| Android 离线对话逻辑 | 13 项离线逻辑用例和 3 项界面入口用例，已计入上行 | CampusAgent 216/220（98.18%），ChatSession 28/28（100%）。仅统计这两个类 |
| Web | TypeScript 和 Vite 构建成功，浏览器回归通过 | 桌面资料筛选、问候与删除、390 像素深色视图、表格局部滚动、缺 PDF 降级 |
| 工具契约与离线评测 | 12 个名字匹配，2 个动作声明确认，54/54 场景通过 | 模拟模型和合成客户端，验证调度与状态转移 |

Python 完整测试在外部 SOURCE_ROOT 可读时跑通。另以默认目录运行，发现 135 项，110 项执行通过、25 项缺源文件跳过。JVM 测试运行使用 JaCoCo 0.8.13，通过 Gradle 测试进程采集行计数。Web、iOS 和设备仪器测试未采集行覆盖率。各模块使用不同统计器，不能把核心层百分比外推为全仓覆盖率。

## 聊天入口专项回归

公开分支重新执行 Android JVM 测试、后端可用用例、工具契约、54 项模拟评测、静态检查、密钥扫描和 8 项提示词边界测试。Python 覆盖率、Web、依赖审计和压力数据沿用相同后端源码和锁文件的既有记录。依赖外部宿主的 mobile/integration 不计入独立工程 JVM 测试。[覆盖明细](evidence/coverage.json) 的 LINE 数组依次为已覆盖行和未覆盖行。

公开版在 Android API 37 只读模拟器中验证了冷启动、三项组合查询、键盘答题、错题重练和确认提醒。其余交互截图沿用同一离线界面的前次演示记录。在线入口改用浏览器，未验证真实模型和学校服务。设备操作不计入 JVM 覆盖率。

查看 [现场操作与截图](demo.md)、[离线回归用例](../mobile/app/src/test/java/com/dshaness/coursetable/demo/CampusAgentTest.kt) 和 [专项评审](../review/demo.md)。用例包含临时调课冲突、重复确认、切换对话、跨年查询和错题随复习计划变化。

## 复现与证据

- [后端用例](evidence/backend.json) 与 [覆盖率明细](evidence/coverage.json)。在 backend 运行 `python -m coverage run --branch --source=server,handbook -m unittest discover -s tests -v` 和 `python -m coverage report`，使用根虚拟环境解释器。
- [场景明细](evidence/eval.json)。包含闲聊 6、制度 12、班车 4、手机只读 20、确认动作 6、多工具组合 6。提供者沿固定计划发出工具调用，真实模型的意图识别和政策语义需另测。
- [浏览器回归](evidence/browser.json)。使用临时 API 与固定问候回复，浏览器错误列表为空。目录测试同时验证原始 PDF 缺失时返回 404。
- [本机压力记录](evidence/load.json)。执行 `python -O scripts/load_test.py`。100 并发、500 次读取，P95 约 2163 毫秒。64 个并发生成请求中 32 个完成，32 个按准入限制返回 503。主动停止约 1.98 秒，断线后取消状态落库。使用模拟模型、SQLite 与回环网络。
- [提示词边界](../security/injection.json)。脚本模拟不合规工具请求以验证执行层约束，详见 [安全报告](../security/README.md)。

按 [运行步骤](deployment.md) 准备依赖与浏览器后，根目录运行 `./tools/verify.ps1` 可依次检查协议、后端、离线样本、Web 和 JVM。已缓存 Android 构建依赖时，运行 `./tools/mobile-coverage.ps1` 可生成 .work/jacoco/app.xml。首次采集需访问 Maven Central 下载代理和 CLI。

## 回归重点

以下场景中涉及 iOS、跨端工具与授权的用例依赖宿主环境，保留作集成验收参考。

| 场景 | 预期 | 证据入口 |
| --- | --- | --- |
| 接收 waiting_tool 后换进程恢复 | 延续同一消息，原步骤和引用顺序保持一致 | test_phone_round_trip_can_resume_on_another_worker |
| 恶意工具结果要求新增操作 | 未声明的手机操作不得触发 | test_tool_output_cannot_enable_unadvertised_action |
| 读取后撤销授权 | 丢弃已取得的个人数据 | revokedPermissionDiscardsAnAlreadyReadResult |
| 等待帧未保存 | 手机端不执行该工具 | unsavedWaitingFrameDoesNotExecuteTool |
| 不完整模型流 | 已输出部分文字后不重复请求 | test_partial_answer_is_not_replayed |
| 版本与权限变化 | 旧引用被拒绝，目录不暴露教师原文 | test_old_citation_cannot_silently_read_new_revision、SnapshotTests |

后续优先补齐 Android 确认卡、深色模式和跨页面恢复的设备测试，并安排真实教务和 iOS 验收。
