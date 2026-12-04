# XHAgent 测试、评测与质量报告

> 由于课程评审主要通过阅读仓库文档了解工程质量，本文档汇总 XHAgent 的自动化测试体系、分模块测试覆盖情况、54 题智能体离线评测集结果、并发压测设计以及双端真机模拟器联调结论。
> 所有离线测试均注入 [`tests/fake_provider.py`](../tests/fake_provider.py) 假模型，零 API 费用、零外部网络依赖即可复现。

---

## 1. 测试体系总览

项目构建了四层验证防线，从底层数据解析一直覆盖到跨仓库 App 端到端交互：

| 测试层级 | 入口命令 / 位置 | 规模 | 是否花钱 | 验证目标 |
|---|---|---|---|---|
| 后端与知识库单元测试 | `./.venv/Scripts/python.exe -m unittest discover -s tests -q` | **121 项** | 否 | 工具注册与 Schema 校验、SSE 流式协议、手机工具挂起与跨进程恢复、CSRF/会话安全、异常收尾、手册表格解析与 Docker 配置 |
| 智能体场景评测集 | `./.venv/Scripts/python.exe scripts/eval_suite.py` | **54 题**（6 大类） | 默认否（`--live` 才花钱） | 验证全部 16 个工具（4 服务器 + 12 手机）的参数合规性、多跳组合、制度引用核验、过期警告与二次确认/拒绝闭环 |
| 前端静态类型与打包检查 | `cd frontend && npm run build` | 全量 TS 模块 | 否 | TypeScript 严格模式（`tsc -b`）类型一致性与 Vite 生产打包产物完整性 |
| HTTP 回环并发压测 | `./.venv/Scripts/python.exe scripts/load_test.py` | 32 并发槽 / 64 过载冲击 | 否 | 验证并发读取、32 路生成准入控制、超额 503 背压保护、主动停止与断线槽位回收 |
| 徐小助 App 协同与模拟器联调 | App 仓库 `./gradlew.bat :core:jvmTest :app:testDebugUnitTest` + 本地联调 | **638 项** + 模拟器实测 | 否 | 验证 Android 端 12 个工具执行器、敏感字段拦截、确认卡片落盘与取消、真实连接 XHAgent 后端的完整往返 |

---

## 2. 单元测试分布与覆盖矩阵（121 项全绿）

最新运行结果：`Ran 121 tests in 7.08s — OK`（退出码 `0`）。各测试套件职责与用例如下：

| 测试文件 | 用例数 | 覆盖的源码模块 | 核心验证点（正常路径 + 异常与安全边界） |
|---|---|---|---|
| [`tests/test_server.py`](../tests/test_server.py) | **53** | `server/app.py`、`agent.py`、`db.py`、`security.py`、`limits.py`、`config.py` | 会话签名与防篡改（401）、CSRF 与 Origin 校验（403）、跨会话隔离（404/409）、幂等防重扣费、引用防伪造、班车过期警告保留、**手机工具单跳/多跳/跨进程续跑、并发回传防双消费、用户拒绝（`user_declined`）、等待期 `/stop` 解锁、租约过期回收、级联删除、敏感键名拦截（422）、`/api/metrics` 工具计数与花费估算** |
| [`tests/test_handbook.py`](../tests/test_handbook.py) | **34** | `handbook/build.py`、`store.py`、`tables.py`、`tools.py`、`__main__.py` | `rowspan`/`colspan` 复杂表格展开、跨页续表合并、目录与正文一致性校验、产物篡改哈希拦截、字面搜索与跨来源章节冲突报错、`SOURCE_ROOT` 路径解析 |
| [`tests/test_tools.py`](../tests/test_tools.py) | **15** | `server/tools/registry.py`、`handbook_tools.py`、`shuttle.py`、`client.py`、`scripts/eval_suite.py` | 工具重名拒绝、`client_tools` 白名单可见性、JSON Schema 严格校验（`bool` 冒充 `int`、`NaN`、缺必填、多未知字段、可选参数传 `null` 归一化）、同步工具超时隔离、班车方向归一化与跨有效期警告、12 项手机工具定义与 54 道评测题 Schema 核验 |
| [`tests/test_deployment.py`](../tests/test_deployment.py) | **14** | `compose.yaml`、`Dockerfile`、`Caddyfile`、`scripts/configure_docker.py`、`verify_release.py` | 仅网关暴露 80/443 端口、API 容器只读根文件系统与非 root 运行、PostgreSQL 最小权限账号、构建上下文白名单防泄露 `.env`/`deepseek.txt`、发布前哈希与密钥扫描 |
| [`tests/test_generation_failures.py`](../tests/test_generation_failures.py) | **5** | `server/app.py`、`server/db.py` | 生成中途崩溃、客户端断连、数据库租约竞争与超时回收下的槽位归还和状态一致性 |

### 核心模块代码规模与验证覆盖对照

| 模块目录 | Python 文件数 | 代码总行数 | 对应验证手段 |
|---|---|---|---|
| `server/`（含 `server/tools/`） | 14 | 1,936 行 | `test_server.py`（53 项）+ `test_tools.py`（15 项）+ `test_generation_failures.py`（5 项）+ `eval_suite.py`（54 题）全链路覆盖；仅真实外部 OpenAI 网络传输层 `ChatProvider` 由手动探测脚本 `probe_provider.py` 覆盖 |
| `handbook/` | 6 | 875 行 | `test_handbook.py`（34 项）直接覆盖构建器、表格解析器、存储读取器与 CLI 入口 |
| `frontend/src/` | 11 | TypeScript / TSX | `npm run build`（`tsc -b` 零错误，Vite 转换 1,907 个模块生成生产包）+ `scripts/browser_test.cjs` E2E 脚本 |

---

## 3. 智能体 54 题评测集报告（`scripts/eval_suite.py`）

为验证 Agent 在 16 个工具下的调度协议、引用核实、权限隔离与确认流转，编写了 [`scripts/eval_suite.py`](../scripts/eval_suite.py)。离线基准实测耗时 **1.34 秒**，**54 题全部通过（通过率 100%）**：

| 场景类别 | 题数 | 通过数 | 覆盖工具与考察重点 |
|---|---|---|---|
| `chitchat`（日常交流与规划） | 6 | **6 / 6** | 问候、自我介绍、班会策划、番茄钟复习计划、英文润色、道谢 —— 验证**零多余工具调用** |
| `handbook`（手册制度与竞赛） | 12 | **12 / 12** | 转专业、绩点计算、学位授予、重修、缓考旷考、学业预警、蓝桥杯分级、2024 竞赛目录、国家/优秀奖学金、处分申诉、违章电器 —— 验证 `search_text` / `read_section` 及 `[[S1]]` **真实出处引用** |
| `shuttle`（校区班车与有效期） | 4 | **4 / 4** | 工作日/周末双向班车、过期日期查询强制保留「历史参考」警告、限定学生手册范围下拦截越界查询 |
| `phone_readonly`（手机只读工具） | 20 | **20 / 20** | 完整覆盖 `get_my_courses`、`get_next_course`、`get_exams`、`get_grades`、`get_academic_ranking`、`get_charging_status`、`find_free_rooms`、`get_teaching_evaluations`、`query_course_selection`、`get_social_availability` 共 10 项手机只读工具 |
| `multi_hop`（跨源多跳与权限隔离） | 6 | **6 / 6** | 「个人排名 + 手册奖学金条件」「挂科预警 + 手册帮扶细则」「社团全员无课 + 教务空闲教室」「下节课教学楼 + 附近充电桩」，以及网页端/未授权端询问个人数据的礼貌拒绝与权限隔离 |
| `confirmed_action`（写操作确认与拒绝） | 6 | **6 / 6** | 单周调课、跨周调课、本周停课、**用户点击取消（`user_declined`）安全回退**、新增「带实验报告」提醒、批量关闭同名课提醒 |
| **合计** | **54** | **54 / 54 (100%)** | `/api/metrics` 同步准确记录 54 轮对话、15 类实际触发工具的成功/错误计数及估算 Token 花费 |

---

## 4. 端到端联调与代码评审闭环

除自动化单测外，每个开发阶段均执行了「独立 AI 会话初审 + 问题修复 + 本人终审」的双重质量门禁，完整记录保存在 [`review/records/`](../review/records/)：

1. [`2026-12-02-public-repo.md`](../review/records/2026-12-02-public-repo.md)：公开仓库前全历史隐私与版权清查，彻底剥离含教师版内容的 `knowledge/` 与未授权商业字体。
2. [`2026-12-02-module-rules.md`](../review/records/2026-12-02-module-rules.md)：通读全仓代码编写模块规约，提前识别出 24 项文档与代码边界问题并按阶段建档。
3. [`2026-12-04-stage-1.md`](../review/records/2026-12-04-stage-1.md)：第 1 阶段工具注册表与班车工具审查，发现并排期修复「模型对可选参数传 `null`」与「过期警告重复拼接」两项细节。
4. [`2026-12-04-stage-2.md`](../review/records/2026-12-04-stage-2.md)：第 2 阶段手机工具往返协议与 `pending_tool_turns` 并发安全审查，验证跨实例续跑与敏感键拦截。
5. [`2026-12-04-stage-3-4-app.md`](../review/records/2026-12-04-stage-3-4-app.md)：将徐小助 Android 客户端连上本机运行的真实 XHAgent 后端在模拟器中逐项联调，抓出并修复了空闲连接复用超时（OkHttp 空闲保活调至 10s 低于 Uvicorn 15s）、跨学期选课冲突误报、周末查下节课跨周兜底等 9 个唯有真机联调才能暴露的工程问题。
