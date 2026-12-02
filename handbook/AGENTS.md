# handbook/：学生手册知识库模块规约

> 全局规约见根目录 [`AGENTS.md`](../AGENTS.md)，评审清单见 [`review/`](../review/README.md)。本文件只写在这个目录里干活要守的规矩。

这个模块做两件事：把学校的原始资料（OCR 识别出的 Markdown / JSON，加上 PDF）整理成 `knowledge/`；再提供 3 个**只读**工具，让模型「先看目录，再按需读原文」。它只用 Python 标准库，不依赖 `server/`。

## 这个目录有什么

| 文件 | 管什么 |
|---|---|
| `build.py` | 构建：`Builder` 读原始资料，按目录拆成一份份制度，做完整性检查，写出 `knowledge/` 和清单 `build_manifest.json` |
| `tables.py` | 解析 OCR 里的 HTML 表格，保留合并单元格；`split_units` 把正文切成「段落」和「整张表」 |
| `store.py` | 查询：`KnowledgeStore` 读 `knowledge/`，核对 SHA-256（文件指纹，改一个字节就变），实现三个工具对应的方法 |
| `tools.py` | 工具定义 `TOOL_DEFINITIONS`（名称、说明、参数 Schema）和分发器 `HandbookTools` |
| `__main__.py` | 命令行：`build` 构建；`tools` 打印工具定义；`call` 在本机试调一个工具 |

和本模块相关、但不在这个目录的：
- `knowledge/`：构建产物，不入库。后端启动时用 `KnowledgeStore` 加载。
- `skills/student-handbook/SKILL.md`：写给模型看的「资料说明和工具语义」。`server/app.py` 读进来，`server/agent.py` 去掉开头的 YAML 后放进系统提示词。
- 调用方：`server/agent.py`（模型调工具，裁剪结果、生成引用）；`server/app.py` 的 `/api/knowledge/catalog`、`/api/knowledge/sections/{section_id}`（网页读原文，直接调 `KnowledgeStore`）。

## 规约

1. **`knowledge/` 不入库，用命令生成。**
   - 为什么：仓库公开，`knowledge/` 里有教师版全文，`catalog.json` 等汇总文件也混着教师版。`.gitignore` 已写 `/knowledge/`。
   - 生成：`./.venv/Scripts/python.exe -m handbook --knowledge <输出目录> build --source-root <原始资料目录>`。`--knowledge` 必须写在 `build` 前面，不写就输出到仓库的 `knowledge/`。
   - `--source-root` 不写时是仓库的上一级目录，**不读 `SOURCE_ROOT`**。本机资料在 `E:/chat.lovexh.me`，要显式写上。
   - 临时输出只放 `artifacts/` 下面或仓库外。`.gitignore` 只忽略 `/knowledge/`，建个 `knowledge-new/` 就可能被提交上去。
2. **原始资料只读。**`Builder` 只读不写，并把每个输入文件的 SHA-256 记进清单的 `sources`。`Builder.write` 写之前再核对一遍，资料中途被改就报错；也拒绝把输出写进资料目录（`test_no_output_over_source_or_untracked_file`）。
3. **构建宁可失败，不猜。**
   - MD 和 JSON 正文对不上、目录和正文对不上、表格标签不配对、竞赛序号断档、班车日期变了，都 `raise ValueError` 停下。
   - 新加的检查也这样做，不准吞掉异常、跳过坏数据（`test_bad_shuttle_row_is_not_silently_skipped`）。
   - 为什么：回答要引用原文。悄悄漏掉一行规定，比构建失败更糟。
4. **构建结果可重复，带版本号。**
   - `build_manifest.json` 记录每个生成文件的 SHA-256；`knowledge_revision` 是对这份摘要表再算一次 SHA-256。三个工具方法的返回里都有这个字段。
   - 同样的资料构建两次，清单要逐字节相同（`test_deterministic_rebuild`）。所以产物里不能写时间戳、绝对路径，顺序要固定。
   - 引用里存了版本号。拿旧版本号读新原文，`/api/knowledge/sections/...` 返回 409，不会拿新原文冒充旧证据。
5. **`knowledge/` 不手改，按字节原样搬运。**
   - `KnowledgeStore._load` 每读一个文件都核对 SHA-256，对不上就报错；`Builder.write` 也拒绝覆盖被改过的文件。
   - `Builder.write` 固定写 LF 换行。上传服务器、拷贝时不能转换换行符，`.gitattributes` 里 `knowledge/** -text` 也是为这个。
   - 内容不对，就改代码或资料，再重新构建。
6. **可读范围由调用方定，教师版不对外。**
   - `KnowledgeStore(root, allowed_source_ids=..., snapshot=...)`：不在 `allowed_source_ids` 里的资料，目录、搜索、读原文都看不到（`test_allowlist_applies_to_all_tools_and_metadata`）。
   - 后端从 `HANDBOOK_SOURCES` 读白名单，默认 `student_2026,competitions_2024,shuttle_20260907`，不含 `teacher_2026`。
   - 注意：`allowed_source_ids` 不传等于**全部开放**。只有本机命令行 `call` 这么用；后端和新代码必须显式传。
7. **工具只读；参数一律当成不可信输入。**
   - 每个工具对应 `KnowledgeStore` 的同名方法（`HandbookTools` 按名字 `getattr` 取），不写文件、不联网。
   - `HandbookTools.call` 不按 Schema 校验，直接 `**arguments` 传给方法。所以方法的每个参数模型都碰得到：范围要在方法里自己查（参照 `integer()`），也不准加能扩大权限的参数。多传参数会变成 `TypeError`，被挡成错误。
   - `section_id` 只认目录里的 ID，不认文件路径；`search_text` 是字面匹配，不执行正则（`test_invalid_arguments_and_path_traversal`、`test_regex_is_not_executed`）。
8. **定义和实现一一对应；出错返回 `{"error": ...}`，不抛异常。**
   - `TOOL_DEFINITIONS` 每项有 `name`、`description`、`input_schema`，`additionalProperties` 都是 `False`（`test_tool_definitions_match_dispatcher`）。
   - `HandbookTools.call` 的错误码：`unknown_tool`、`invalid_arguments`（参数不是对象）、`invalid_request`（`ValueError` / `TypeError`）、`knowledge_unavailable`（`OSError` / `KeyError`）。为什么：模型看到错误能自己改参数重试，一轮对话不会因此中断。
   - 改了工具行为或返回字段，同一次改动里更新 `SKILL.md` 和 `README.md` 的「三个工具」。
9. **不用向量检索：目录导航 + 按需阅读。**
   - 可读目录直接写进系统提示词；模型按 ID 读整段原文，`search_text` 只做导航。
   - 为什么：资料只有几十份制度，放得下目录；按整段、整表读，条件和例外不会被切掉，引用能落到原文块。不要引入 Embedding（把文字变成向量做相似度搜索）或向量库；表格整张返回，不截断（`test_large_table_is_not_truncated`）。
10. **返回字段只加不删。**`read_section` 的结果被 `server/agent.py` 用来生成引用，引用经 SSE 发给网页和 App；网页阅读器也直接读它（`frontend/src/types.ts` 的 `DocumentRead`）。删字段、改名会让老客户端坏掉。
11. **接入 `server/tools/` 注册表时（计划第 1 阶段，目录还没建），本模块保持这些不变：**
    - `handbook/` 不 import `server/`；注册表去包装 `HandbookTools`，不在 `server/` 里另写一份实现。
    - 工具名不变：`server/agent.py` 按名字定中文标签、`read_section` 的字数上限和引用；`tests/fake_provider.py` 的默认剧本也写死了 `list_catalog`、`read_section`。
    - `TOOL_DEFINITIONS` 保持和模型厂商无关的格式（`input_schema`）。转成 OpenAI 的 `function` / `parameters` 格式由调用方做，现在在 `HandbookAgent.__init__`。
    - 白名单仍在 `KnowledgeStore` 里生效。注册表只能再收窄，不能绕开。
12. **改了本模块要跑的测试。**
    - `tests.test_handbook`（31 项）：`TableTests` 8 项不需要资料；`PreparedDataTests` 23 项会在临时目录完整构建一次，需要原始资料（先读环境变量 `SOURCE_ROOT`，再读 `.env`）。
    - `tests.test_server` 用本机 `knowledge/`。改了 `build.py` 的输出，要先重建本机 `knowledge/` 才测得到。
    - 最后全量跑：`./.venv/Scripts/python.exe -m unittest discover -s tests -q`。

## 常见改动怎么做

**资料更新后重新构建**
1. 构建到忽略目录：`./.venv/Scripts/python.exe -m handbook --knowledge artifacts/knowledge-new build --source-root E:/chat.lovexh.me`。
2. 看 `artifacts/knowledge-new/audit.md`：数量对不对、有没有新警告。`test_counts_and_toc_boundaries` 写死了数量，资料变了要改断言，并在提交说明里写原因。
3. 没问题再换掉本机 `knowledge/`，重启后端。为什么要重启：后端用 `snapshot=True` 启动，可读正文已全部读进内存，运行中不再读磁盘。
4. 上线按 `docs/DEPLOYMENT.md`：先放到新目录验收，再切 `KNOWLEDGE_PATH`、重启。

**换新学期班车表**
- `Builder.standalone` 写死了日期 2026-09-07 到 2026-10-07，日期变了会报 `configure a new version ID`。这是故意的：新表要用新的来源 ID，旧引用才不会被悄悄换掉。
- 用 `git grep -n shuttle_20260907` 找全要改的地方：`build.py` 多处、`server/config.py`、`.env.example`、`compose.yaml`、`deploy/production.env.example`、`scripts/configure_docker.py`、前端 `Library.tsx`、测试。

**加一种新资料来源**
1. 在 `Builder` 里加一步（参照 `standalone`）：`self.read` 读 Markdown（会记指纹）；`self.source(...)` 登记来源，它要求对应 PDF 存在；`self.add_document(...)` 生成正文。然后在 `prepare` 里调用。
2. 要对外开放，就把来源 ID 加进 `HANDBOOK_SOURCES` 的各处配置；不加就看不到。
3. 在 `SKILL.md` 的「资料说明」写清这份资料的范围和限制；补测试：数量、白名单、能读到原文。
