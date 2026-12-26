# 从需求到验收

[需求规格](requirements.md) 界定每项功能的前置条件与成功判据。[测试报告](testing.md) 提供按模块统计的运行结果。本表列出可以优先复核的调用路径。

| 需求 | 代码入口 | 验收动作或用例 | 重点边界 |
| --- | --- | --- | --- |
| R01 资料引用 | [知识读取](../backend/handbook/store.py) | SnapshotTests、DemoSnapshotTests | 拒绝未知来源或修改过的文档 |
| R02 班车 | [时刻查询](../backend/server/tools/shuttle.py) | ShuttleTests | 保留过期警示，不把示例当作乘车依据 |
| R03 课表 | [工具查询](../mobile/core/src/commonMain/kotlin/com/dshaness/coursetable/assistant/AssistantToolQueries.kt) | CampusUiTest、AndroidAssistantToolsTest | 切换周次、编辑并保存原课程标识 |
| R04 学业 | [成绩界面](../mobile/app/src/main/java/com/dshaness/coursetable/ui/profile/GradesScreen.kt) | ServiceUiTest 的成绩和排名用例 | 分学期读缓存，不自动提交登录信息 |
| R05 校园查询 | [校园工具](../mobile/app/src/main/java/com/dshaness/coursetable/ui/tools/ToolsScreen.kt) | ServiceUiTest 的选课、教室、组织与充电用例 | 未登录不得提交，未知端口不得计为空闲 |
| R06 课程操作 | [调整预览](../mobile/core/src/commonMain/kotlin/com/dshaness/coursetable/assistant/AssistantTimetableEdits.kt) | AssistantRoundTripTest、ChatFlowTest | 明确确认、取消和重复回执 |
| R07 多工具 | [服务端调度](../backend/server/agent.py) | [离线评测](evidence/eval.json) 与 ServerTests | 回传前保留等待状态，按编号恢复 |
| R08 Web 历史 | [浏览器回归](../backend/scripts/browser_test.cjs) | 问候、删除、窄屏深色模式 | 检查删除结果、无 PDF 降级与表格滚动 |
| R09–R10 组合查询 | [聊天流程测试](../mobile/app/src/androidTest/java/com/dshaness/coursetable/ChatFlowTest.kt) | 同时查课表、校园卡和电量，重开历史再重置 | 三项卡片，重置后旧结果不可见 |
| R11–R12 学习与提醒 | [离线逻辑](../mobile/app/src/main/java/com/dshaness/coursetable/demo/CampusAgent.kt) | 答错后重练，先取消再确认提醒 | 错题移除、确认按钮失效 |
| R13–R14 页面与导入 | [设备界面测试](../mobile/app/src/androidTest/java/com/dshaness/coursetable/CampusUiTest.kt) | ChatEntryTest、PdfLayoutTest、导入预览 | 页面白名单、追加导入不覆盖原课表 |

## 交互与确认流程

```mermaid
flowchart TD
    Input[学生提问] --> Mode{会话模式}
    Mode -->|离线| Local[CampusAgent 解析请求]
    Mode -->|在线| Agent[服务端筛选授权工具]
    Local -->|只读| Data[读取模拟数据]
    Local -->|修改| Card[展示原值和目标值]
    Agent -->|资料查询| Evidence[读取段落和引用]
    Agent -->|手机操作| Wait[保存等待帧和调用编号]
    Wait --> Permission{权限仍有效}
    Permission -->|是| Card
    Permission -->|否| Abort[终止并保留原值]
    Card --> Confirm{用户确认}
    Confirm -->|取消或过期| Abort
    Confirm -->|通过复核| Write[按调用编号只执行一次]
    Data --> Reply[聊天展示结果]
    Evidence --> Reply
    Write --> Reply
    Abort --> Reply
```

## 涉及的证据

静态复核可直接读取 [覆盖率明细](evidence/coverage.json)、[接口测试清单](evidence/backend.json)、[浏览器结果](evidence/browser.json) 和 [安全扫描](../security/README.md)。需要重跑时按 [部署指南](deployment.md) 准备环境。
