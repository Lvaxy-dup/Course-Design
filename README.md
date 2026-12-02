# XHAgent：徐海校园智能助手 Agent 平台

> 2026-12-02 起，本仓库是软件工程课程设计项目 XHAgent。它由下面的「徐海学生手册问答平台」演进而来，目标是升级成能查课表、考试、充电桩等的校园助手。
> 接手先读 [`AGENTS.md`](AGENTS.md)，再读 [`docs/XHAGENT_PLAN.md`](docs/XHAGENT_PLAN.md)。以下是手册平台时期的说明，对现有代码仍然有效；本机路径以 `AGENTS.md` 为准。

---

# 徐海学生手册问答平台

独立于旁边 `agent/` 参考项目的新平台。React / TypeScript 前端与 FastAPI 后端分离，采用“目录导航 + 按需阅读”的 Skill Agent，不使用向量数据库或 Embedding。支持流式问答、来源引用、原文表格、PDF 查阅、独立浏览器会话、历史对话、重命名、删除、反馈和停止生成。

页面借鉴参考项目，设计说明按提供的设计集合要求复制到 `DESIGN.md`，MIT 许可保留在 `docs/DESIGN-LICENSE.txt`。本应用采用中性浅色阅读界面、衬线标题、陶土色操作按钮和少量青绿状态色，不冒充 Claude 官方服务。后续改版曾引入 Anthropic Serif 字体文件；因授权不明，2026-12-02 仓库公开前已从代码和全部 git 历史中移除，现在只用系统自带字体。

## Git 交付边界

仓库是公开的（https://github.com/Lvaxy-dup/Course-Design），只包含应用代码、部署模板和文档。整理后的 `knowledge/`（含教师版资料）是学校资料，**不入库**，已经从全部 git 历史中移除；在本机用 `python -m handbook build --source-root <原始资料目录>` 从原始资料生成（`--source-root` 不写时默认是仓库上一级目录，不读 `SOURCE_ROOT`）。

原始 `Date/`、原 PDF 和本地密钥文件位于项目外，不随仓库提交。换机器后需要另行配置后端密钥；重新导入、依赖原件的测试及 PDF 查阅还需要按原目录结构提供相应文件。虚拟环境、依赖、构建产物、数据库、日志和验收截图不提交，验收结论保留在 `docs/ACCEPTANCE.md`。

## Docker 与 HTTPS 部署

面向服务器的 Docker Compose 配置位于 `compose.yaml`，默认域名为 `chat.lovexh.me`。Caddy 提供静态前端和自动 HTTPS，API、PostgreSQL、Redis 不发布宿主机端口。配置生成、原 PDF 上传、DNS、启动与备份步骤见 [Docker 部署说明](docs/DOCKER_DEPLOYMENT.md)。不会调用或依赖你的本地 Docker；公网证书和容器运行需在目标服务器验收。

## 启动平台

需要 Python 3.11+、Node.js 20+。不用 Docker。

```powershell
cd E:\APP\XHAgent
python -m venv .venv
./.venv/Scripts/python.exe -m pip install -r requirements.lock
cd frontend
npm ci
cd ..
```

开发模式默认读取父目录的 `deepseek.txt`，也可以在本项目 `.env` 配置 `OPENAI_API_KEY`、`OPENAI_BASE_URL`、`AGENT_MODEL`。密钥仅在后端使用，前端没有设置 API 密钥的入口。默认学生可读范围不含教师版。

分别启动两个终端：

```powershell
# 终端一：API，在项目根目录执行
./.venv/Scripts/python.exe -m uvicorn server.app:create_app --factory --host 127.0.0.1 --port 8010 --no-access-log

# 终端二：前端，在 frontend 目录执行
npm run dev
```

打开 `http://127.0.0.1:5173/`。后端为 `http://127.0.0.1:8010`。也可从项目目录运行 `./scripts/dev.ps1`，该脚本在后台启动两个本地进程并返回 PID，端口占用时拒绝启动，不会杀掉其他服务。启动日志在 `.runtime/`。

开发库是本地 SQLite，浏览器通过签名 HttpOnly Cookie 隔离对话，不需要教务账号。它不是跨设备账号登录系统。生产需要 PostgreSQL、Redis 与 HTTPS，配置及限制详见 [部署与容量说明](docs/DEPLOYMENT.md)。

## 测试

```powershell
./.venv/Scripts/python.exe -m unittest discover -s tests -v
./.venv/Scripts/python.exe scripts/load_test.py
cd frontend
npm run build
npx playwright install chromium
npm run test:e2e
```

`scripts/load_test.py` 用临时库与模拟模型测试真实回环 HTTP 并发，不消耗模型额度。真实模型验证使用 `python scripts/live_qa.py`（八个用例：两条闲聊、五个制度问题、一句道谢，检查闲聊不调用工具、制度问题引用预期来源）；浏览器测试的问候一步会调用一次模型，`npm run test:e2e -- --live` 额外进行一条真实问答。这些会消耗已配置 API 的额度。浏览器测试支持环境变量 `CHROMIUM_EXECUTABLE` 指向已有 Chromium，`QA_OUTPUT_DIR` 指定输出目录。

测试报告与截图在 `artifacts/`。实测本地吞吐不等于生产模型配额或多节点容量，不能据此宣称无限并发。

## 数据整理

以下整理工具保持独立，单独使用时仅依赖 Python 标准库，不需要模型密钥或网络。

## 运行

在本目录执行：

```powershell
python -m handbook build
python -m unittest discover -s tests -v
python -m handbook call list_catalog '{"source_id":"student_2026","query":"转专业"}'
python -m handbook call list_catalog '{"section_id":"student_2026_09"}'
python -m handbook call read_section '{"section_id":"student_2026_09","max_chars":2000}'
python -m handbook call search_text '{"source_id":"student_2026","query":"蓝桥杯"}'
python -m handbook tools
```

默认从父目录的 `Date/` 和原始 PDF 读取，输出到本项目的 `knowledge/`。可显式指定：

```powershell
python -m handbook --knowledge artifacts/knowledge-review build --source-root ..   # 输出放 artifacts/，它被 git 忽略；放别处可能把教师版提交上去
```

这是针对本批四类资料的受校验导入器，不是任意 PDF / 任意目录结构的通用解析器。目录页、版本和班车来源发生变化时，应先更新导入配置和测试，再构建。遇到 MD / JSON 正文不一致、目录与正文不匹配、表格结构异常或竞赛序号断档时停止构建，不猜测补齐。

## 输出

| 路径 | 内容 |
|---|---|
| `knowledge/catalog.md` | 可直接查看的总目录，链接到每份正文 |
| `knowledge/catalog.json` | 来源、制度 ID、导航关键词、关联制度和文件路径 |
| `knowledge/documents/` | 按独立制度拆分的 Markdown，以及带来源信息、层级目录和内容块的 JSON |
| `knowledge/sources/` | 单独归档两版原目录，正文不重复收录目录内容 |
| `knowledge/tables.json` | 全部表格的语义 HTML、原始单元格坐标与跨度、展开后的行列 |
| `knowledge/competitions.json` | 按来源分别保存的比赛记录；保留表格 ID 和行号 |
| `knowledge/shuttle.json` | 班车按工作日类型、时间与出发方向展开的记录 |
| `knowledge/audit.md` / `audit.json` | 完整性检查及需要人工核对的问题 |
| `knowledge/build_manifest.json` | 原文件和生成文件的 SHA-256、知识版本指纹 |

两版手册分别保留 24 / 26 个目录条目，以及各自前言；加上竞赛目录和班车表，共 54 份正文。包含法规和学校简介，并不都是学院独立制定的制度。

正文以完整制度为存储单位，不按固定字数切碎。读取时以原始段落和完整表格分页；章节范围包含子节、条款、表格和备注。表格保留 `rowspan` / `colspan`，其展开网格是便于程序查询的派生数据，原单元格及原文仍然保留。

只移除精确匹配的页眉页脚段落、表格显示样式，整理单元格中的换行。政策文字、数字、公式和例外不改写。两版 MD 与 JSON 正文先做忽略空白的一致性检查，再使用 JSON 页记录协助分段；构建检查可见文字、表格数量和正文页覆盖。

## 三个工具

Python 调用示例：

```python
from handbook.store import KnowledgeStore
from handbook.tools import HandbookTools, TOOL_DEFINITIONS

store = KnowledgeStore("knowledge", allowed_source_ids={
    "student_2026", "competitions_2024", "shuttle_20260907"
})
tools = HandbookTools(store)
catalog = tools.call("list_catalog", {"query": "奖学金"})
text = tools.call("read_section", {"section_id": "student_2026_16"})
```

| 工具 | 主要参数 | 行为 |
|---|---|---|
| `list_catalog` | `source_id`, `query`, `section_id`, `offset`, `limit` | 默认列制度；传制度 ID 列内部层级目录，返回 `next_offset` |
| `read_section` | `section_id`, `subsection_id`, `cursor`, `max_chars` | 返回有出处的内容块及 `next_cursor`；目录 ID 是白名单，不接受文件路径 |
| `search_text` | `query`, `source_id`, `section_id`, `offset`, `limit` | 对原文做字面关键词搜索，结果附读取位置、条款路径和父级 ID |

三个工具均支持 `as_of`，格式 `YYYY-MM-DD`；省略时按中国标准时间今天判断资料的已知日期范围。日期判断不自动证明政策现行有效或班车实际运行。没有明确生效日期的手册返回 `not_established`。

`read_section` 的 `max_chars` 是正文软上限（200 至 24000），不是完整 JSON 的硬长度上限。单个段落 / 表格超长时完整返回并设置 `exceeds_soft_limit`。`next_cursor` 是绝对内容块下标，应搭配同一制度和子章节续读；`reached_scope_end` 只表示到达末尾，`scope_complete` 表示本次响应包含整个所选范围。不要在模型接入层再次按字符硬截断 JSON。

搜索片段及目录说明都标记 `navigation_only`。搜索命中后按返回的 `subsection_id` 及 `parent_subsection_id` 读取完整上下文，不以片段代替政策依据。

`TOOL_DEFINITIONS` 提供与模型供应商无关的名称、说明及 JSON Schema。这些工具由 `server/agent.py` 调度；模型只能访问已注册工具及可读来源。没有改动或自动注册到参考项目。

## 引用与有效性

- `knowledge_revision` 标识本次知识构建；`block.id` 标识制度内的原文块。线上应保存二者以便追溯。
- `generated_lines` 是整理后 Markdown 行范围；`source_markdown_lines` 是原始 MD 中对应页记录的行范围，可能覆盖多个内容块。
- `ocr_pdf_page` 是 JSON 记录的页序号，不必然是合并表格每行所在页。8 处续表合并已记录候选来源范围，不按丢表修复；精确行页映射仍需核对 PDF。
- 学生版印刷第 102 页的页码混入正文疑点保留，不凭正则删除政策末尾数字。
- 2024 竞赛目录 136 条；2026 两版手册各 160 条。各自序号连续，但这不是逐格 OCR 正确性证明，也不表示 456 场互不重复的比赛。
- 同名不同等级比赛保持独立。资料版本冲突需要读取原文并明确说明，不能自动合并或认定新年份必然覆盖全部旧记录。
- 班车来源仅限 2026-09-07 至 2026-10-07。21:00 单向的出发校区由非空校区列推断，8:45 则有明确出发校区；派生记录保留判断依据。不得据此推断学生乘车资格、临时调度或节假日安排。

## 接入边界

来源白名单是调用端设置，不是模型工具参数；本地 CLI 不传白名单时可查四个来源。HTTP 默认仅开放学生版、竞赛目录和班车，已实现签名会话、CSRF、来源白名单和限流，但不包含学校 SSO。生产上线前仍需根据学校公开范围与模型供应商数据处理要求验收。

项目级问答工作说明位于 `skills/student-handbook/SKILL.md`，后端启动时读取并并入系统提示；未安装到全局 Codex Skills，也不会影响旁边的参考项目。

## 问答 Agent

`server/agent.py` 是单一的工具循环：系统提示内联学生可读的制度目录，模型自行决定本轮是否需要查阅资料。打招呼、闲聊、问助手能做什么时直接回答，不调用工具；涉及学校规定时必须先 `read_section` 读到原文再作答，回答中的 `[[S1]]` 标记只会解析为本轮实际读取过的来源。模型读了原文但忘记写标记时，界面列出本轮读取过的全部来源；没有读取任何资料的回答不带来源，属于闲聊或说明性答复。工具调用前的过场话（例如“我先看看原文”）只作为进度提示显示，不进入回答正文。每轮结束在后端日志记录轮次、工具调用数、引用数和 token 用量。

构建器保护原文件并检测生成物是否被手工修改；发现修改时拒绝覆盖。需要调整正文时保留原件并修订输入或导入逻辑，或输出到新目录。重复构建结果确定一致。删除的旧条目可能仍留在输出目录，但不在新清单中的文件不可通过工具读取。

当前采用先写生成物、最后写清单的构建流程，不承诺在线原子热更新。发布时应构建到新目录，通过检查后切换知识路径并重新创建 Store；读取工具会校验清单哈希，拒绝使用混合或被修改的数据。
