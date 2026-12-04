# 评审清单：接口向后兼容

> 总则见 [`README.md`](README.md)。**改了 `server/app.py` 的接口、请求体或 SSE 事件，就要过这份清单。**
> 不符合的条目默认算「严重」：已经装在同学手机上的徐小助 App 不会跟着后端一起更新，接口一改坏，它们就用不了了。

## 现在有哪些接口（以 `server/app.py` 为准）

| 接口 | 作用 |
|---|---|
| `GET /api/session` | 发会话 Cookie 和 CSRF 令牌 |
| `GET` / `POST /api/conversations` | 列出、新建对话 |
| `GET` / `PATCH` / `DELETE /api/conversations/{id}` | 读、改名、删除对话 |
| `POST /api/conversations/{id}/stream` | 提问，返回 SSE 流 |
| `POST /api/conversations/{id}/tool_results` | 回传待执行的手机工具结果，返回续跑 SSE 流 |
| `POST /api/conversations/{id}/stop` | 停止生成 |
| `POST /api/messages/{id}/feedback` | 点赞、点踩 |
| `GET /api/knowledge/catalog`、`/api/knowledge/sections/{id}`、`/api/sources/{id}/pdf` | 资料目录、原文、PDF |
| `GET /api/health`、`/api/ready`、`/api/metrics` | 健康检查和运维 |

提问需要 `request_id`、`message`，可选 `source_id`、`client_tools` 和 `client_context`。网页和旧 App 可以继续只用原字段。

原有 SSE 事件包括 `meta`、`status`、`delta`、`tool_start`、`tool_end`、`citation`、`answer_final`、`error`、`done`。声明了对应手机工具的请求还可收到 `tool_request`，等待时以 `done` 的字符串状态 `waiting_tool` 收尾。

## 老 App 能容忍什么（已核对 App 代码）

App 仓库 `core/.../assistant/ChatProtocol.kt`（2026-11-28 版本）：
- JSON 解码设了 `ignoreUnknownKeys = true`：**多出来的字段会被忽略**；
- 事件处理是 `when (event.type)`，最后一个分支 `else -> this`：**不认识的事件类型会被忽略**；
- 但**已有字段的类型是写死的**：事件里的 `id`、`title`、`message`、`ok` 等字段，App 按固定类型解析，类型不对就解析失败；
- 安卓和 iOS 写请求时带 Cookie `xh_handbook_session` 和 `X-CSRF-Token` 头，**不带 `Origin` 头**。

所以加字段、加事件类型是安全的；**改名、删除、改含义、改类型不安全**。

## 检查

- [ ] **没有删除或改名现有接口、字段、事件类型。**
  - 怎么查：`git diff` 里看 `server/app.py`、`server/agent.py` 中 `"type": "..."` 和 `BaseModel` 字段有没有减少或改名。
- [ ] **请求体的新字段都是可选的，并且有默认值。**
  - 例如 `client_tools` 的默认值为 `None`。
  - 不带这个字段的老 App 和网页，行为必须和以前完全一样。
- [ ] **现有字段的含义没变。**比如 `answer_final` 的 `content` 还是最终回答全文，`status` 还是 `completed` / `failed`。
- [ ] **新事件没有拿已有的字段名装别的类型。**例如新事件里的 `title` 也必须是字符串，不能是对象或数字。
- [ ] **`Origin` 头保持可选。**后端只在请求带了 `Origin` 时才检查白名单，App 不带它。改成必填，所有 App 用户都会被 403。
- [ ] **新事件类型对老客户端是「可以不懂」的。**
  - 老 App 忽略了新事件，也要能得到完整回答。
  - `tool_request` 只发给声明了该工具的客户端。回传必须覆盖本批全部调用编号，续跑继续使用同一助手消息编号。
- [ ] **状态码和错误格式没变。**
  - 现在出错大多返回 `{"detail": "中文提示"}`；
  - 401（会话没有或过期）、403（来源或令牌不对）、404（找不到或不属于你）、408 / 413（请求超时或太大）、409（重复提交、正在生成或资料版本已更新）、429（太频繁）、503（依赖服务不可用）的含义保持不变。
- [ ] **有兼容性测试。**新加可选字段时，至少一个测试**不带**这个字段请求，断言行为和以前一样。
- [ ] **App 仓库的接口文档同步了。**接口有变化时，提醒用户更新 App 仓库的 `docs/ASSISTANT.md`。不要在本仓库里改 App 的代码。
