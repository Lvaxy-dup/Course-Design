# XHAgent 架构与详细设计

> 本文档说明 XHAgent 的技术选型理由、整体架构、核心类结构、手机工具跨进程往返时序以及数据库表设计。
> 代码实现位于 [`server/`](../server/)、[`handbook/`](../handbook/) 与 [`frontend/`](../frontend/)。

---

## 1. 关键架构决策与技术选型

在设计过程中，我们针对校园场景做了四项关键工程取舍：

### 1.1 为什么用「目录导航 + 原文精读」代替向量数据库（RAG）？
- **常见做法的问题**：把学生手册按固定字数切成碎片存进向量数据库（Embedding RAG），经常把「表格上半截表头」和「下半截例外备注」切分家，导致模型漏看关键限制条件（例如一等奖学金和三等奖学金对补考的不同规定）。
- **本项目的选择**：两版手册、竞赛目录和班车表总共只有几十份制度（[`handbook/build.py`](../handbook/build.py) 按完整制度构建 JSON 与表格网格）。把精简制度目录直接放进系统提示词，由模型通过 `list_catalog` / `search_text` 定位后，用 `read_section` 整段、整表读取原文。
- **收益**：零向量库运维成本，完整保留跨行列合并表格（`rowspan` / `colspan`），且每一句政策依据都能精确追溯到制度章节与原文块编号。

### 1.2 为什么把工具拆成「服务器工具」与「手机工具」？
- **公共数据放服务器**（手册、竞赛、班车）：所有人查到的结果一致，由 FastAPI 后端直接读取本地只读知识库 `knowledge/`，网页端与 App 端共享。
- **个人教务数据放手机**（课表、成绩、排名、空教室、社团空闲、调课）：
  1. **隐私安全**：教务账号密码只存在学生自己手机里，服务器不存任何人的密码和 Cookie，从根源上消除拖库风险；
  2. **复用现成能力**：徐小助 App（Kotlin Multiplatform `:core`）已实现成熟的教务 RSA 登录、Cookie 过期自动重登与本地调课存储，后端只需声明 JSON Schema 并转发调用，避免用 Python 重写一套教务爬虫，也不会因所有请求出自同一台云服务器 IP 而被学校防火墙封禁。

### 1.3 为什么手机工具采用「结束当前流 → 存数据库 → 回传开新流」，而不是保持一条长连接干等？
- 生产环境使用 Docker Compose 部署多个 Uvicorn 后端工作进程（Worker），用户在手机确认卡片上思考点击可能需要几十秒：
  1. 如果让第一条 HTTP 流一直挂着等手机，回传请求可能被负载均衡器分发到**另一个 Worker 进程**，内存里的上下文根本拿不到；而且挂着协程会白白占用全站仅有的 32 个大模型并发名额。
  2. 把做到一半的 `AgentTurn` 快照写入数据库的 `pending_tool_turns` 表，先释放大模型并发槽位并以 `done(status="waiting_tool", saved=true)` 正常收尾；手机执行完调 `POST /api/conversations/{id}/tool_results` 时，**任意一个 Worker 进程**都能从数据库原子取出状态接着往下跑。

### 1.4 技术栈选型一览

| 层级 | 选型 | 选择理由 |
|---|---|---|
| 后端框架 | Python 3.13 + FastAPI + Uvicorn | 原生支持异步 `async/await` 与 `StreamingResponse` SSE 流式推送，Pydantic 入参校验严谨 |
| 模型接入 | `httpx` 直连 OpenAI 兼容流式接口（DeepSeek） | 代码集中在 [`server/provider.py`](../server/provider.py) 约百行，不引入厚重的 Agent 框架黑盒，流式增量与重试管控完全透明；离线测试可零成本注入 [`FakeProvider`](../tests/fake_provider.py) |
| 数据存储 | SQLAlchemy 2.0 异步引擎（开发 SQLite / 生产 PostgreSQL 16） | 一套 ORM 模型同时兼容本机零配置开发与生产多进程事务加锁（`test_postgresql_schema_compiles` 保障建表兼容） |
| 限流与并发锁 | Redis Lua 脚本（开发态自动降级内存实现） | 生产多进程共享速率桶与并发名额，且统一使用 Redis / 数据库服务端时钟，避免多节点时钟漂移 |
| 网页前端 | React 18 + TypeScript + Zustand + Vite | 类型严格，状态管理极简（集中在 `frontend/src/store.ts`），安全渲染 Markdown 与来源抽屉 |
| 生产网关 | Docker Compose + Caddy 2 | 自动签发与续期 HTTPS 证书，配置严格 CSP（内容安全策略），后端 API、PostgreSQL、Redis 均置于内网不暴露宿主机端口 |

---

## 2. 总体系统架构图

```mermaid
flowchart TB
    subgraph Clients["客户端层"]
        Web["React + TypeScript 网页前端\n(仅使用公共服务器工具)"]
        subgraph App["徐小助 App (Android / iOS)"]
            AppUI["助手对话页 + 权限面板 + 确认卡片"]
            AppExec["手机工具执行器 (AndroidAssistantTools)"]
            LocalStore["本地加密存储\n(课表 / 提醒 / 好友 / 社团 / 教务凭据)"]
        end
    end

    subgraph Gateway["接入与网关层"]
        Caddy["Caddy 2 HTTPS 网关\n(静态资源 / CSP / 反向代理)"]
    end

    subgraph Backend["XHAgent 后端服务层 (FastAPI 多 Worker)"]
        API["HTTP 与 SSE 路由 (server/app.py)\nCSRF校验 / 会话签名 / 隐私字段拦截"]
        Limiter["限流与并发准入 (server/limits.py)"]
        Agent["Agent 核心循环 (server/agent.py)\n系统提示词 / 多轮工具编排 / 引用校验"]
        Registry["统一工具注册表 (server/tools/registry.py)\nJSON Schema 参数校验 / 超时隔离"]
        ServerTools["服务器工具实现\nhandbook_tools.py + shuttle.py"]
        Provider["模型流式客户端 (server/provider.py)"]
    end

    subgraph Storage["数据与外部服务层"]
        DB[("PostgreSQL / SQLite\nconversations / messages / pending_tool_turns")]
        Redis[("Redis\n限流桶与全局并发名额")]
        Knowledge[("只读知识库 knowledge/\n学生手册 / 竞赛目录 / 班车表")]
        LLM["DeepSeek 大语言模型 API"]
        School["学校教务系统 / 排名服务 / 来点电接口"]
    end

    Web -->|"HTTPS + SSE"| Caddy
    AppUI -->|"HTTPS + SSE (/stream & /tool_results)"| Caddy
    Caddy --> API
    API --> Limiter
    Limiter --> Redis
    API --> DB
    API --> Agent
    Agent --> Registry
    Agent --> Provider
    Provider --> LLM
    Registry -->|"location = server"| ServerTools
    ServerTools --> Knowledge
    API -.->|"SSE tool_request 事件"| AppUI
    AppUI --> AppExec
    AppExec --> LocalStore
    AppExec -->|"手机端直连 (Cookie 不经后端)"| School
```

---

## 3. 核心模块类设计

工具注册表与 Agent 可暂停循环位于 [`server/tools/registry.py`](../server/tools/registry.py) 和 [`server/agent.py`](../server/agent.py)：

```mermaid
classDiagram
    class ToolContext {
        +KnowledgeStore store
        +str|None source_id
    }

    class ToolSpec {
        +str name
        +str description
        +dict input_schema
        +str label
        +Literal location
        +bool requires_confirmation
        +float timeout
        +Callable|None handler
    }

    class ToolRegistry {
        -dict~str, ToolSpec~ _specs
        +register(spec: ToolSpec) None
        +get(name: str) ToolSpec|None
        +openai_specs(client_tools: Collection~str~|None) list~dict~
        +prepare_arguments(spec: ToolSpec, arguments: Any) tuple~dict, str|None~
        +validate_arguments(spec: ToolSpec, arguments: Any) str|None
        +execute(name: str, arguments: Any, context: ToolContext) dict
    }

    class AgentTurn {
        +str|None source_id
        +list~str~ client_tools
        +dict client_context
        +list~dict~ messages
        +int context_chars
        +list~dict~ pending_calls
        +list~dict~ citations
        +dict warnings
        +dict usage
        +int round_index
        +int call_count
        +bool nudged
        +restore(saved: PendingToolTurn)$ AgentTurn
    }

    class HandbookAgent {
        +Settings settings
        +KnowledgeStore store
        +ChatProvider provider
        +ToolRegistry registry
        +int prompt_tokens
        +int completion_tokens
        +dict~str, int~ tool_calls
        +dict~str, int~ tool_errors
        +system(source_id, client_tools) str
        +start_events(question, history, source_id, client_tools, client_context) AsyncIterator
        +resume_events(turn: AgentTurn, submitted_results: dict) AsyncIterator
        +metrics_snapshot() dict
    }

    HandbookAgent --> ToolRegistry : 持有并查询
    ToolRegistry "1" *-- "16" ToolSpec : 管理 4 项服务器工具 + 12 项手机工具
    ToolRegistry ..> ToolContext : 注入资料范围上下文
    HandbookAgent ..> AgentTurn : 跨流序列化与恢复
```

---

## 4. 详细交互时序图（手机工具往返与二次确认）

下图展示用户在徐小助 App 中发起一个涉及手机工具（含确认卡片操作或多跳组合查询）的完整生命周期：

```mermaid
sequenceDiagram
    actor User as 学生用户
    participant App as 徐小助 App
    participant API as XHAgent (app.py / agent.py)
    participant DB as 数据库 (db.py)
    participant LLM as DeepSeek 模型

    User->>App: 输入问题（如「把第15周周三高数调到周五3-4节」）
    App->>API: POST /api/conversations/{id}/stream\n(附带已授权 client_tools 与 client_context)
    API->>DB: begin_turn() 加对话租约锁，占全局并发槽位
    API-->>App: SSE: meta
    API->>LLM: chat(messages, server_specs + allowed_client_specs)
    LLM-->>API: 返回 tool_calls: adjust_course_schedule(...)
    API->>API: prepare_arguments() 校验参数并剔除可选 null
    API-->>App: SSE: tool_start + tool_request(requires_confirmation=true)
    API->>DB: pause_turn() 写入 pending_tool_turns，状态设为 waiting_tool (租约 180s)
    API->>API: 立即释放全局大模型并发槽位
    API-->>App: SSE: done(status="waiting_tool", saved=true)

    App->>App: 本机预检课程存在且目标时段无撞课冲突
    App->>User: 弹出原生确认卡片（展示原时段 → 新时段）
    alt 用户点击「确认执行」
        User->>App: 点击确认
        App->>App: 原子写入本机课表，重排提醒闹钟并刷新桌面小组件
        App->>API: POST /api/conversations/{id}/tool_results\n(results: [{call_id, result: {changed: true}}])
    else 用户点击「取消」
        User->>App: 点击取消
        App->>API: POST /api/conversations/{id}/tool_results\n(results: [{call_id, error: "user_declined"}])
    end

    API->>DB: take_pending_turn() 校验 call_id 并原子消费挂起记录
    API-->>App: 新 SSE 流: meta + tool_end
    API->>LLM: 携带工具执行结果继续对话循环
    LLM-->>API: 流式生成最终自然语言回复
    API-->>App: SSE: delta... + answer_final
    API->>DB: finish_turn() 保存最终回答并释放对话锁
    API-->>App: SSE: done(status="completed", saved=true)
```

---

## 5. 数据库表结构设计

数据库定义在 [`server/db.py`](../server/db.py)。遵循「线上已有表不改列、新增状态独立建表并通过外键级联清理」的演进原则，共包含 3 张核心表：

```mermaid
erDiagram
    CONVERSATIONS ||--o{ MESSAGES : "1对多 (ON DELETE CASCADE)"
    CONVERSATIONS ||--o| PENDING_TOOL_TURNS : "1对0..1 (ON DELETE CASCADE)"

    CONVERSATIONS {
        varchar(36) id PK "对话 UUID"
        varchar(64) owner "会话拥有者签名哈希（带索引）"
        varchar(120) title "对话标题（首问自动生成）"
        float created_at "创建时间戳"
        float updated_at "更新时间戳"
        varchar(36) active_turn "当前活跃轮次 request_id（空表示空闲）"
        float lease_until "生成/等待租约到期时间戳（服务端时钟）"
        boolean cancel_requested "是否收到 /stop 停止信号"
    }

    MESSAGES {
        varchar(36) id PK "消息 UUID"
        varchar(36) conversation_id FK "所属对话 ID"
        varchar(36) request_id "幂等请求编号（防重复扣费）"
        varchar(16) role "user 或 assistant"
        text content "消息正文"
        varchar(20) status "generating / waiting_tool / completed / failed / cancelled"
        json citations "经核实的原文引用列表"
        json steps "工具执行步骤列表 (tool_start / tool_end)"
        int feedback "用户反馈 (-1 / 0 / 1)"
        float created_at "排序时间戳"
    }

    PENDING_TOOL_TURNS {
        varchar(36) conversation_id PK,FK "对话 ID（一段对话最多一个挂起轮次）"
        varchar(36) request_id "所属请求编号"
        varchar(36) message_id "关联的 assistant 消息 ID"
        varchar(80) source_id "本轮限定的资料范围"
        json client_tools "本轮客户端已授权工具名列表"
        json client_context "本轮客户端非敏感环境状态"
        json messages "OpenAI 格式上下文消息栈（含待填槽位）"
        json pending_calls "待手机回传的调用清单与槽位下标"
        json citations "本轮已累积的引用"
        json steps "本轮已累积的步骤"
        json warnings "本轮收集的资料过期警告"
        json usage "本轮已累计的 token 用量"
        int round_index "当前进行到的循环轮次"
        int call_count "本轮已累计工具调用次数"
        int context_chars "当前上下文累计字符数"
        boolean nudged "是否已触发空回复追问"
        float created_at "挂起时间戳"
    }
```

### 并发与容错机制小结
- **防重复计费**：`messages` 表在 `(conversation_id, request_id, role)` 上建有唯一约束，重复提交相同 `request_id` 直接返回 `409`。
- **防并发双消费**：`take_pending_turn()` 先对 `conversations` 行执行条件写锁定（检查 `active_turn`、未取消且 `lease_until` 未过期），验证 `call_id` 集合完全一致后删除 `pending_tool_turns` 记录；多线程并发回传同一批结果时保证只有一次返回 `200`，其余返回 `409`。
- **超时自愈**：若手机断网或用户直接划掉 App，`lease_until`（180 秒）到期后，下次访问对话时 `recover_expired()` 自动清除残留 `pending_tool_turns`，将挂起消息标为 `failed` 并解锁对话。
