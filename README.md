# 徐小海 Agent

中国矿业大学徐海学院 · 软件工程课程设计

课程项目作者 · lvaxy

Android 版打开即进入聊天。点击“查校园卡余额、宿舍电量和明天的课表”，同一轮对话会显示三张卡片。切换到随堂练习可以答题、复盘错题，再按考试安排生成复习建议。想修改提醒或临时调课时，先在聊天中核对变更并确认。

默认离线演示采用本地规则和虚构校园数据，可在无网络、无账号、无模型密钥的环境下完成。右上角“演示设置”可重置演示，或切换到依赖已配置后端的在线助手。查看 [现场演示脚本和实测截图](docs/demo.md)。

## 课程设计静态评审索引

下表按八项工程要求列出已提交的文件。无需启动程序即可查看实现、验收用例和机器结果。课程版复用了协作项目的客户端模块，个人负责的对话、检索、跨端工具和确认流程可从 [贡献记录](docs/contributions.md) 逐项追溯。

| 评审项目 | 仓库证据 | 静态核对重点 |
| --- | --- | --- |
| 1. 代码工作量 | [统计结果](docs/evidence/lines.json) · [统计脚本](tools/metrics.py) | 417 个代码文件，源码和工具 57,450 行，测试与评测 15,580 行，共 73,030 行 |
| 2. 代码测试 | [测试报告](docs/testing.md) · [分模块明细](docs/evidence/coverage.json) · [设备用例](mobile/app/src/androidTest/java/com/dshaness/coursetable/) | 668 项 JVM、31 项模拟器测试通过。后端 113 项通过，25 项缺原件跳过。另有 54 项离线评测 |
| 3. 规格驱动开发 | [需求](docs/requirements.md) · [计划](docs/plan.md) · [部署](docs/deployment.md) · [架构选型](docs/architecture.md) | [R01–R14 验收矩阵](docs/traceability.md) 将功能与具体测试对应 |
| 4. 自编技能 | [运行时技能](backend/skills/) · [验收技能](skills/) · [技能调度](backend/server/agent.py) | 5 个 SKILL.md，分别覆盖查阅、规划、课表操作、演示验收和覆盖率复核 |
| 5. AI 代理规约 | [根规约](AGENTS.md) · [后端](backend/server/AGENTS.md) · [共享核心](mobile/core/AGENTS.md) · [设备测试](mobile/app/src/androidTest/AGENTS.md) | 共 31 份 AGENTS.md，说明数据权限、模块职责、变更范围及验证方式 |
| 6. 工程评审 | [专题索引](review/README.md) · [覆盖率审查](review/coverage.md) · [迁移记录](review/migration.md) | 按变更路径选择专题，记录风险、修复与复测 |
| 7. CodeBuddy 配置 | [规则入口](CODEBUDDY.md) · [配置目录](.codebuddy/rules/) | 通用约束常驻，接口、客户端、演示、质量和交付规则按任务选取 |
| 8. 安全扫描 | [报告](security/README.md) · [SAST](security/sast.json) · [SCA](security/sca.json) · [密钥](security/secrets.json) · [提示词注入](security/injection.json) | 记录工具、扫描范围、候选复查、依赖修复和注入边界测试 |

## 测试范围与复现

本轮按模块采集可执行行。Android 应用 55.63%，Kotlin 共享核心 83.92%，Python 后端和知识层 79.28%，Web 74.12%。四项按分母加权为 **14,226 / 21,492（66.19%）**。Swift、构建脚本和资源未测。详见 [测试范围与复现步骤](docs/testing.md) 和 [机器摘要](docs/evidence/coverage.json)。

在根目录执行 `python tools/check_coverage.py` 可离线复核已提交的计数和各模块门槛。在 Windows 运行 `./tools/demo.ps1` 可初始化本地教学环境。已有资料目录会得到保留，首次生成的 27 个章节均为虚构内容。未提供模型时仍可浏览示例和使用 Android 离线对话。

学生手册引用专题的 RePPIT 记录包含 [调研](docs/reppit/research.md)、[方案](docs/reppit/proposal.md)、[计划和实现](docs/reppit/plan.md) 和 [测试](docs/reppit/test.md)。另见 [手机端功能索引](mobile/README.md) 和 [自动检查配置](.github/workflows/course-checks.yml)。

## 工程范围

`backend/` 提供 FastAPI、知识工具、Web 及离线评测。移动端由 Android 应用、Kotlin 共享核心与 SwiftUI 客户端构成。详见 [功能与源码索引](mobile/README.md) 和 [协作来源](docs/contributions.md)。

Android 演示不需要外部资料。点“更多提问”选择“打开校园工具”或“打开本地课表”，核对回复后进入对应页面。在线助手需要本地知识库和模型服务。仓库不包含学校知识库、线上账号、生产签名和真实个人档案。

## 一次手机工具调用

以下时序适用于连接本地后端的原生助手。默认离线会话通过规则和模拟数据完成查询、练习和确认。

```mermaid
sequenceDiagram
    participant U as 学生
    participant P as 手机
    participant A as Agent 服务
    U->>P: 设置课程提醒
    P->>A: 问题与可用工具
    A-->>P: tool_request
    A-->>P: done waiting_tool saved=true
    P->>U: 展示原提醒和新提醒
    U->>P: 确认或拒绝
    P->>P: 复核权限与课程状态
    P->>A: tool_results 携带调用编号
    A-->>P: 恢复同一消息并返回终态
```

本地复现从 [部署说明](docs/deployment.md) 开始。项目不随附模型密钥、学校登录凭据、签名文件和原始手册 PDF。

后端原有文件已移入 `backend/`。可查阅 [目录调整前的文档](https://github.com/Lvaxy-dup/Course-Design/tree/28d3f837eb442f2ddeaac946d98f2923d6812323/docs) 和 [早期评审记录](https://github.com/Lvaxy-dup/Course-Design/tree/28d3f837eb442f2ddeaac946d98f2923d6812323/review/records)。
