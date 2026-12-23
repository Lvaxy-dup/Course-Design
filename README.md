# 徐小海 Agent

中国矿业大学徐海学院 · 软件工程课程设计

课程项目作者 · lvaxy

Android 版打开即进入聊天。点击“查校园卡余额、宿舍电量和明天的课表”，同一轮对话会显示三张卡片。切换到随堂练习可以答题、复盘错题，再按考试安排生成复习建议。想修改提醒或临时调课时，先在聊天中核对变更并确认。

默认离线演示采用本地规则和虚构校园数据，可在无网络、无账号、无模型密钥的环境下完成。右上角“演示设置”可重置演示，或切换到依赖已配置后端的在线助手。查看 [现场演示脚本和实测截图](docs/demo.md)。

## 阅读与验收

| 关注点 | 仓库入口 | 核对内容 |
| --- | --- | --- |
| 代码规模与归属 | [贡献与范围](docs/contributions.md) · [分类统计](docs/evidence/lines.json) | 迁移来源、署名、统计方法、第三方边界 |
| 需求与计划 | [需求规格](docs/requirements.md) · [开发计划](docs/plan.md) | 角色、优先级、验收场景和里程碑 |
| 架构与实现 | [架构决策](docs/architecture.md) · [手机协议](mobile/README.md) | 4 个服务端工具、12 个手机工具和暂停恢复 |
| 运行与测试 | [环境和部署](docs/deployment.md) · [测试报告](docs/testing.md) | 本地启动、离线场景、覆盖率、构建与压力测试 |
| 自编技能 | [学习规划](backend/skills/campus-planner/SKILL.md) · [课表操作](backend/skills/schedule-actions/SKILL.md) · [资料查阅](backend/skills/student-handbook/SKILL.md) · [演示验收](skills/course-demo/SKILL.md) | 三项服务端技能与一项开发验收技能 |
| 工程协作 | [根规约](AGENTS.md) · [评审入口](review/README.md) · [CodeBuddy](CODEBUDDY.md) | 模块规约、专题加载、复核记录 |
| 安全 | [安全扫描报告](security/README.md) | SAST、SCA、密钥扫描、提示词注入及复测 |
| 五步开发过程 | [调研](docs/reppit/research.md) · [方案](docs/reppit/proposal.md) · [计划和实现](docs/reppit/plan.md) · [测试](docs/reppit/test.md) | 学生手册引用专题的阶段记录 |
| 现场演示 | [答辩路线](docs/demo.md) | 可展示路径、取消分支、现场故障备选 |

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
