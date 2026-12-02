# XHAgent：给接手的 AI 看的说明

> 先读这份，再读 [`docs/XHAGENT_PLAN.md`](docs/XHAGENT_PLAN.md)（目标、设计方案、进度表）。
> 旧文档 `README.md`、`docs/WORKING_STATE.md`、`docs/ACCEPTANCE.md`、`docs/DEPLOYMENT.md` 写于「学生手册问答」时期，描述现有代码时仍然有效。

## 这是什么

- **XHAgent = 徐海校园智能助手 Agent 平台**。这是用户（lvaxy，学生）的**软件工程课程设计结课项目**：
  - 老师要求是「一个很不错的大项目」；
  - 项目由个人独立完成；
  - 课程的重点是「和 AI 协作做软件工程」，老师主要通过仓库里的开发文档了解项目：
    - 本文件、`docs/XHAGENT_PLAN.md` 的更新记录、git 提交历史，记录了和 AI 协作的全过程；
    - 文档要让没参与开发的人也看得懂：做了什么、为什么这样设计、怎么验证的。
- 2026-12-02 从「徐海学生手册问答平台」复制而来（chat.lovexh.me 的后端，原仓库 6be52db）。
  - 原有 5 个提交都是用户本人。2026-12-02 为了公开仓库改写过一次历史：从每个提交里删掉了 `knowledge/` 和 Anthropic Serif 字体，提交时间和说明不变，哈希变了（新的最早一个是 543555a）。改写前的完整备份在 `artifacts/XHAgent-before-rewrite-20261202.bundle`。
  - 远程仓库：https://github.com/Lvaxy-dup/Course-Design ，**公开**（老师要拉下来看开发文档）。
- 要做成的效果：从「只会查学生手册」升级成校园助手：
  - 什么都能聊；
  - 能查我的课表、考试、成绩、空闲教室、充电桩、班车、学校规定；
  - 用户确认后，能帮着做操作（单周调课、加提醒）。

## 和徐小助 App 的边界（重要）

- 老师不收徐小助 App 当课设，因为那是用户和朋友合做的。所以**课设主体是这个仓库**，徐小助 App 和网页都只是它的客户端。
- **不要把徐小助 App 的代码复制进这个仓库。**
  - 需要 App 配合的部分（收到工具请求后在手机上执行）放在 App 仓库 `E:\APP\CourseTableApp-YYYYMMDD` 里做；
  - 在 App 仓库做事时，遵守 `E:\APP\AGENTS.md` 和该仓库自己的 `AGENTS.md`。
- App 里对话助手的代码位置（App 仓库内）：
  - `core/.../assistant/ChatProtocol.kt`：共享协议和 SSE 解码；
  - 安卓：`app/.../assistant/HandbookClient.kt`、`HandbookChat.kt`，界面在 `app/.../ui/assistant/`；
  - iOS：`iosApp/Sources/HandbookChat.swift`、`AssistantView.swift`；
  - 接口约定见 App 仓库 `docs/ASSISTANT.md`。
- **改这里的接口要保持向后兼容**：已经装在用户手机上的 App 还在用老接口。新字段一律做成可选的。

## 代码地图（2026-12-02 现状）

| 路径 | 作用 |
|---|---|
| `server/app.py` | FastAPI 路由：会话、对话历史、SSE 流式问答 `POST /api/conversations/{id}/stream` |
| `server/agent.py` | **Agent 主循环**：系统提示词、调用工具、校验引用。现在写死只用手册的 3 个工具 |
| `server/provider.py` | 调模型（DeepSeek，OpenAI 兼容接口），支持流式输出和工具调用 |
| `server/config.py` | 配置：先读 `.env`，再读环境变量 |
| `server/db.py`、`security.py`、`limits.py`、`middleware.py` | 数据库；签名会话和 CSRF；限流；中间件 |
| `handbook/` | 学生手册知识库：`build.py` 导入整理，`store.py` 查询，`tools.py` 定义 3 个工具（`list_catalog` / `read_section` / `search_text`） |
| `knowledge/` | 整理好的手册、竞赛目录、班车表（构建产物，**不入库**，本机用 `python -m handbook build --source-root E:/chat.lovexh.me` 生成；`tests/test_server.py` 要用它） |
| `skills/student-handbook/SKILL.md` | 给模型看的资料说明 |
| `frontend/` | React + TypeScript 网页 |
| `tests/` | 单元测试，83 项。`tests/fake_provider.py` 是假模型，跑测试不花钱 |
| `scripts/` | `live_qa.py`：真实模型 8 条用例（**花钱**）；`load_test.py`：压测；`dev.ps1` 等 |
| `deploy/`、`Dockerfile`、`compose.yaml` | 服务器部署（Docker） |

## 工具写在哪（核心设计，细节见计划）

- **服务器工具**：查公共数据（手册、班车、竞赛等）。
  - 放在新建的 `server/tools/`，统一注册；
  - 把 `handbook/tools.py` 的 3 个工具也接进来，`server/agent.py` 改成从注册表取工具。
- **手机工具**：查个人数据（课表、考试、成绩、空闲教室、充电桩、校历）。
  - 后端只负责**声明**这些工具、**转发**模型的请求，真正执行在 App 里；
  - 原因：教务账号密码只存在手机上，服务器没有，也不该有；
  - 往返协议见计划第 4 节。
- 新加一个工具的固定步骤：
  1. 写名称、给模型看的说明、参数 JSON Schema；
  2. 实现；
  3. 注册；
  4. 写单元测试（用假模型）；
  5. 往评测集里加题；
  6. 更新计划文档的进度表。

## 本机环境与命令（Windows，Git Bash）

```bash
cd /e/APP/XHAgent
./.venv/Scripts/python.exe -m unittest discover -s tests -q      # 83 项，不调模型
./.venv/Scripts/python.exe -m uvicorn server.app:create_app --factory --host 127.0.0.1 --port 8010 --no-access-log
cd frontend && npm run dev                                         # 打开 http://127.0.0.1:5173
cd frontend && npm run build                                       # 检查前端能否构建
```

**已经装好的东西**
- `.venv`：用 `D:\Python\python.exe`（3.13）建的，装了 `requirements.lock`。
  - 重建：`/d/Python/python.exe -m venv .venv && ./.venv/Scripts/python.exe -m pip install -r requirements.lock`。
- `frontend/node_modules`：用 `npm ci` 装好了。

**`.env`**（不入库）只写了两个路径，没有密钥：
- `PROVIDER_CONFIG_FILE=E:/chat.lovexh.me/deepseek.txt`：模型密钥文件；
- `SOURCE_ROOT=E:/chat.lovexh.me`：原始资料 `Date/` 和三份 PDF。重建知识库、PDF 查阅和部分测试要用。

**停后台进程**
- 用 PowerShell 停；或者在 Git Bash 里写成 `taskkill //PID 1234 //F`（双斜杠）。单斜杠会被 Git Bash 当成路径改坏。

## 红线

- **`E:\chat.lovexh.me\deepseek.txt` 是模型密钥**：
  - 别读、别打印、别复制进仓库；
  - 代码只经 `PROVIDER_CONFIG_FILE` 读取它；
  - 生产环境的密钥放在服务器的环境变量里。
- `.env`、数据库、日志、`artifacts/` 不提交（`.gitignore` 已经写了）。
- **仓库是公开的，提交前想一想「这个能给全世界看吗」**：
  - `knowledge/` 里有教师版资料，手册全文也是学校的文件，**永远不提交**（`.gitignore` 已写 `/knowledge/`）；
  - 不提交授权不明的字体、图片等素材（Anthropic Serif 已因此移除）；
  - 不提交密钥、服务器 IP、真实账号密码、别人的个人信息（课表、成绩之类的测试数据要用编的）；
  - 推送前用 `git diff --cached --stat` 看一眼要提交的文件。
- **花钱的操作先问用户**：
  - 包括 `scripts/live_qa.py`、`npm run test:e2e`（问候那一步就会调真实模型），以及在网页里真实提问；
  - 平时用 `tests/fake_provider.py`。
- 这台电脑上**不操作 Docker**（用户的要求），Docker 只在服务器上用。
- **不改线上那两份原件**，只在 XHAgent 里改：
  - `E:\chat.lovexh.me\student-handbook` 和 `E:\APP\lovexh.me\student-handbook` 都是 chat.lovexh.me 现在跑的 6be52db；
  - `E:\chat.lovexh.me\Date\`、PDF、`agent\`（参考项目）都只读。
- 推送到 GitHub、部署到 chat.lovexh.me，都要用户明确说了才做。

## 工作方式

- 用中文、说大白话：用户是学生，不是专业开发。必要时解释「为什么这样设计」。
- **提交只在用户明确说的时候做**。提交信息正文用中文，前缀 `feat:` / `fix:` / `docs:` / `test:`。
- 大改动先做一块样板给用户看，用户拍板后再铺开。
- **这是课设，用户要能讲清楚每一部分**：
  - 按阶段推进，一次做一块，做完给用户讲明白；
  - 别一口气全写完再丢给用户；
  - 每做完一块，在计划文档的「更新记录」里写清楚：做了什么、为什么这样设计、怎么测的。这些正好是写报告和答辩的素材。
- 每次收工更新 `docs/XHAGENT_PLAN.md` 的进度表。
