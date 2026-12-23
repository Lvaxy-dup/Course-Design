# 需求规格与验收条件

## 用户与目标

学生在教务网页、课程表和手册之间反复切换，查询结果还可能来自不同学期。系统接受自然语言问题，展示相关信息及其来源，个人操作由手机确认。资料维护者负责来源范围、版本发布与回退。后端运维者负责模型凭据、会话、限流与告警。

## 功能清单

| ID | 用户动作与前置条件 | 成功和失败判据 | 实现与验证 |
| --- | --- | --- | --- |
| R01 | 访客咨询转专业或奖学金 | 读取允许来源，点击引用回到对应原文。过期版本返回 409。 | handbook/store.py、Reader.tsx、SnapshotTests、ServerTests |
| R02 | 查班车并提供方向和日期 | 按时段排序显示发车记录。超出表格日期标明历史参考。 | server/tools/shuttle.py、ShuttleTests |
| R03 | 学生授权个人课表 | 按教学周和调停课记录查询下一节课。当前无课时检查后续课程。 | AssistantToolQueries.kt、AndroidAssistantToolsTest |
| R04 | 查询考试、成绩、排名或预警 | 限本人可用数据，保留学期及缓存状态。拒绝或未登录时返回明确原因。 | AssistantAcademicQueries.kt、AssistantAdvancedQueriesTest |
| R05 | 查教室、评教状态、选课余量、充电空位或组织空闲 | 只返回已授权范围。设备失败或数据过期与真实零值分别显示。 | AndroidAssistantAdvancedTools.kt、AssistantSocialQueries.kt、手机工具评测 |
| R06 | 请求调课、停课、恢复或设置课程提醒 | 展示确认卡，复核原课程和冲突。拒绝、超时、撤权和停止均不得产生未经确认的修改。 | AssistantTimetableEdits.kt、AssistantRoundTripTest |
| R07 | 同一轮组合手机查询和手册阅读 | 等待状态落库后派发，回传后沿用消息和证据。重复提交或错误编号不能覆盖新任务。 | server/db.py、server/app.py、ServerTests |
| R08 | 在浏览器恢复、重命名和删除对话 | 历史按所有者隔离，写入校验 CSRF，删除后列表同步更新。 | store.ts、test_server.py、web_smoke.py |
| R09 | 启动 Android 后连续提问 | 无需登录即可看到离线标识。组合查询显示三项，课表问题可追问“明天呢”。 | ChatActivity、combinedQuestionAndDateFollowUp |
| R10 | 查询校园卡和宿舍用电 | 样例消费按分累计，剩余金额 126.50 元。剩余 38.6 度按近三天均值预测约 7 天。 | CampusAgent、组合查询设备截图 |
| R11 | 查看考试重点、答题和复习 | 五道模拟练习，答错加入错题本，重做答对移出。规划时引用错题数量和考试日期。 | practiceRecordsWrongAnswerAndReviewClearsIt、examTopicsRespectSelectedCourse |
| R12 | 调课、停课、提醒和重置 | 修改前显示原值和目标。取消和过期编号无效，冲突拒绝。重置清空历史与模拟变更。 | cancelClassThenRestore、moveRejectsConflictsAndOnlyChangesTheSelectedDay、historyAndResetHaveDifferentScope |
| R13 | 在聊天中提出“打开本地课表”“打开校园工具”“打开成绩页”或“打开个人中心” | 回复显示目标和数据边界。点击按钮进入对应页面，不能由任意网址打开页面。新请求撤销待确认的操作。 | CampusPage、ChatEntryTest、CourseTableApp |
| R14 | 在本地读取课程表及学业缓存 | 支持单页、多页和跨周课表。授权为空时不得推断真实成绩。 | PdfLayoutTest、JwTimetableParserTest、AssistantAdvancedQueriesTest |

演示优先选择 R09–R14。R01–R08 描述在线助手与平台能力。真实校园卡、宿舍电表和学校题库仍需授权对接，充电桩空闲与宿舍电量为不同查询。

## 质量约束

- 同一会话同一时刻只允许一轮生成。错误保存须返回明确失败状态，断开连接后释放名额。
- 访问数据以服务端校验和手机本机授权为准。工具名称、参数类型、必填字段、日期和请求体大小均须受限。
- 以 32 个并发名额和 64 次同步请求验证准入。预期 32 个成功、32 个受控繁忙响应。供应商配额另行验证。
- 390 像素宽度下页面不产生整体横向溢出。原文表格可局部滚动。资料目录支持键盘退出。
- 新工具要有正常、越权、失败和撤销相关测试。行覆盖率按模块报告，优先提升核心查询与业务状态机的分支覆盖。
