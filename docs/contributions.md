# 代码来源与个人贡献

## 范围声明

课程仓库由 lvaxy 维护。聊天演示、服务端工具编排、跨端协议和用户确认是本次课程设计的重点。课表、导入、教务和基础界面复用了与 dshaness、1nbuhuiwan 等共同开发的客户端模块。总行数是仓库规模，不能作为个人新增代码行数。

| 来源 | 锁定提交 | 本仓库位置 | 迁移方式 |
| --- | --- | --- | --- |
| student-handbook | `a25f9001fd54306bc25b1434bbf6464196b44dc0` | backend | 服务、Web、测试及工具。原始资料和构建后的知识快照均排除。 |
| CourseTableApp | `a337aa7618e991feeb2b3cd7db5ba2ff6ec8b095` | mobile | 将助手、共享核心与两端校园模块接入课程工程。采用独立标识和虚拟样本，移除联系群、生产配置和签名。 |

## 可追溯的个人工作

| 原提交 | 署名 | 可核对的实现 |
| --- | --- | --- |
| e6ef402、f183028 | lvaxy | 学生手册技能、模型工具循环与引用 |
| 8555441、6be52db | lvaxy | Web 资料选择、导航和容器部署 |
| a25f900 | lvaxy | 注册表、手机工具往返与离线评测 |
| 702f88b、1030c36 | lvaxy | 助手聊天和跨端历史对话 |
| 44e885c | lvaxy | 12 项手机工具、授权管理、写操作确认卡和测试 |
| e5a58dd、f0e4178、e5c87b4 | lvaxy | 助手界面与 iOS 手机工具同步、事件字段修复 |

[文件历史索引](evidence/origins.json) 按原工程的相对路径列出非合并提交署名。只保留公开范围内的来源记录。历史未追踪跨文件改名，不能据此认定每行的著作归属。

课程版另完成客户端与后端工具名称校验、技能按能力加载、环境字段过滤、流式模型测试、离线浏览器验收、依赖修复和质量报告。历史数据不包含此次独立仓库的新文件。

独立仓库新增 [Android 聊天入口](../mobile/app/src/main/java/com/dshaness/coursetable/demo/ChatActivity.kt)、[离线调度和会话状态](../mobile/app/src/main/java/com/dshaness/coursetable/demo/CampusAgent.kt) 及相应的 [回归测试](../mobile/app/src/test/java/com/dshaness/coursetable/demo/CampusAgentTest.kt)。余额与用电估算、试题、错题复习、课程调整使用合成数据，演示时不需要学校账号。

## 统计与许可

在根目录执行 `python tools/metrics.py`，Git 跟踪清单中 417 个代码文件合计 73,030 行，其中源码与工具 57,450 行，测试与评测 15,580 行。物理行含注释与空行，非空行共 66,990。排除知识数据、文档、构建目录、第三方库、资源和自动生成图标。按新路径计数，原适配器目录不重复保留。详见 [分项统计](evidence/lines.json)。

保留 [Lucide 许可](../mobile/third_party/lucide/LICENSE) 与 [界面参考材料许可](../backend/docs/DESIGN-LICENSE.txt)。课程包的协作代码和学院资料依各自授权范围使用。
