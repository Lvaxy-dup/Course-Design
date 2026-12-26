# 测试报告

## 当前验收结果

四个实测模块的可执行行合计 **14,226 / 21,492（66.19%）**。模块分别按自身工具统计，再对已覆盖行与可执行行求和。不同工具对可执行行的定义存在差异。该汇总仅覆盖下表范围，未测 iOS 原生 Swift、Apple 专属目标、开发脚本和静态资源。代码规模按物理行计算，不能直接用作覆盖率分母。

| 测量范围 | 覆盖行 / 可执行行 | 行覆盖率 | 本轮测试 |
| --- | ---: | ---: | --- |
| Android app | 7,252 / 13,037 | **55.63%** | 162 项 JVM 和 31 项模拟器测试通过 |
| 共享 Kotlin 核心的 JVM 目标 | 5,136 / 6,120 | **83.92%** | 506 项 JVM 测试通过 |
| Python server、handbook | 1,649 / 2,080 | **79.28%** | 138 项中 113 项通过，25 项缺学校原始材料跳过 |
| Web 可执行 TS/TSX | 189 / 255 | **74.12%** | 10 个源模块，桌面与移动浏览器回归通过 |

Android 与共享核心合计 12,388 / 19,157 行。JaCoCo 0.8.13 的 LINE 数组按已覆盖、未覆盖排列。应用在同一调试构建下只运行 JVM 测试时覆盖 1,531 行（11.74%），再把模拟器探针与 JVM 探针按类合并，净增 5,721 行。CampusAgent 覆盖 223/229 行，ChatSession 覆盖 28/28 行，这两个类已经计入 app。

Python 使用 coverage.py，条件分支覆盖 505/758，语句与分支综合为 75.90%。本次使用代码生成的虚构知识库。缺少 OCR 原件的用例已在 [后端清单](evidence/backend.json) 中单列。Web 用 Istanbul 在 TypeScript 转译前插桩，合并浏览器上下文的计数。无运行代码的 types.ts 和样式文件不计入。原始百分比采取工具自身显示规则，表内百分比按分子分母四舍五入。

## 回归过程与失败处理

- 首轮设备回归暴露了滚动容器中按钮未进入视口、课程地点分行、设置项文案不匹配等问题。调整为滚动到实际控件、检查变化后的周数与保存回调。选课页无会话时核验登录提示与提交入口不可见。
- 聊天历史保留“确认修改”文字，测试改为检查是否仍存在可点击的确认控件。练习用例从实际快捷入口答错、重练并检查错题本清空。最终完整套件在 API 37 专用模拟器上 31 项全部通过。
- 首版样本缺少分节范围，搜索回读和一个离线场景失败。补齐分节元数据，并增加防覆盖、可重复生成、全文检索和篡改拒绝测试。复跑 54 个模拟场景全部通过，12 个工具名称与两项写入确认契约匹配。
- 历史设备演示与脚本见 [现场流程](demo.md)。本轮未使用真实教务、付费模型或个人账户。[需求追踪](traceability.md) 包含实现和验证入口。

## 静态复核与重跑

[机器摘要](evidence/coverage.json) 保存各模块计数、Android 包明细、完整设备测试名和 Web 文件范围。静态阅读时先查 measured，再对照各工具分项。仅需核验提交的数据时运行 `python tools/check_coverage.py`。它要求四项分别严格超过 50%，同时检查移动端分母和测试完整性。负向测试命令为 `python -m unittest discover -s tools/tests -v`。

需要重新采集时，按 [部署指南](deployment.md) 安装 Python、Node、JDK 和 Android SDK，准备一台干净的专用模拟器。下列命令从根目录执行。把示例序列号替换成 adb devices 中的测试模拟器。

```powershell
./tools/demo.ps1 -CheckOnly
Push-Location backend/frontend
npx playwright install chromium
Pop-Location
./tools/verify.ps1
./tools/mobile-coverage.ps1 -Serial emulator-5582
.\.venv\Scripts\python.exe tools/evidence.py --coverage-only
python tools/check_coverage.py
```

设备脚本会在指定模拟器安装带插桩的调试包和测试包，不得用于个人手机。中途失败时停止交付，保留 .work 下的本地记录。正式演示包按部署指南重新构建，不启用 campusCoverage。GitHub 工作流重跑后端与 Web，静态校验已提交的设备结果，云端不代替本机模拟器。

## 补充证据

- [场景明细](evidence/eval.json)。包含闲聊 6、制度 12、班车 4、手机只读 20、确认动作 6、多工具组合 6。提供者沿固定计划发出工具调用，真实模型的意图识别和政策语义需另测。
- [浏览器回归](evidence/browser.json)。使用临时 API 与固定问候回复，浏览器错误列表为空。目录测试同时验证原始 PDF 缺失时返回 404。
- [此前版本的本机压力记录](evidence/load.json)。执行 `python -O scripts/load_test.py`。100 并发、500 次读取，P95 约 2163 毫秒。64 个并发生成请求中 32 个完成，32 个按准入限制返回 503。主动停止约 1.98 秒，断线后取消状态落库。使用模拟模型、SQLite 与回环网络。
- [提示词边界](../security/injection.json)。脚本模拟不合规工具请求以验证执行层约束，详见 [安全报告](../security/README.md)。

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
