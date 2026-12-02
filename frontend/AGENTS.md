# frontend/：网页前端模块规约

> 全局规约见根目录 [`AGENTS.md`](../AGENTS.md)，评审清单见 [`review/`](../review/README.md)。本文件只写在这个目录里干活要守的规矩。

网页是 XHAgent 的客户端之一（另一个是徐小助 App），用 React + TypeScript 写，Vite 负责开发和打包。网页只能用服务器工具（手册等公共资料）：它拿不到用户的课表、成绩，手机工具只有 App 能执行（见 [`docs/XHAGENT_PLAN.md`](../docs/XHAGENT_PLAN.md) 第 3 节）。

## 这个目录有什么

| 文件 / 目录 | 管什么 |
|---|---|
| `src/api.ts` | 调后端的唯一入口：`request()` 包普通接口，`stream()` 读流式回答；CSRF 令牌也存在这里 |
| `src/types.ts` | 和后端约定的数据格式：`Message`、`Citation`、`Step`，以及流式事件 `StreamEvent` |
| `src/store.ts` | 全局状态（用 zustand，一个轻量的状态管理库）：会话、对话列表、`send()` 发问题并按事件更新回答 |
| `src/App.tsx` | 主界面：输入框 `Composer`、首页 `Home`、回答 `Answer`（查阅步骤、引用、复制、反馈） |
| `src/Markdown.tsx` | 把回答渲染成 Markdown，把 `[[S1]]` 这样的引用标记变成可点的编号 |
| `src/Reader.tsx` | 原文弹窗：按引用打开手册原文，高亮被引用的段落 |
| `src/Library.tsx`、`Sidebar.tsx`、`SourcePicker.tsx`、`Emblem.tsx` | 资料目录页；侧栏（历史、重命名、删除、主题）；资料范围下拉框；院徽 |
| `src/style.css` | 全部样式。浅色变量在开头的 `:root`，深色在 `[data-theme="dark"]` |
| `public/` | 图片：院徽 `college-emblem.png`；目录页三份资料的封面 `*-cover.png`（对应关系在 `Library.tsx` 的 `covers`） |
| `vite.config.ts` | 开发服务器：固定端口 5173，把 `/api` 转给后端 `127.0.0.1:8010` |

前端没有单元测试，类型检查靠 `npm run build` 里的 `tsc -b`。浏览器验收脚本在 `scripts/browser_test.cjs`（用 Playwright 自动操作浏览器）。常用命令（在 `frontend/` 目录）：

```bash
npm run dev      # 开发，打开 http://127.0.0.1:5173；要先启动后端（8010 端口）
npm run build    # 类型检查 + 打包到 dist/，不花钱
```

## 规约

1. **会调真实模型的操作先问用户，它们花钱。**
   - `npm run test:e2e`：不加参数时，脚本里「发送 `你好！`」那一步就会调一次真实模型；加 `-- --live` 还会再问一道手册题。它还要求后端和 `npm run dev` 都开着、本机有 `knowledge/` 和原始 PDF，截图写到 `artifacts/`（不入库）。
   - 开发时打开页面、看目录、读原文都不调模型；在输入框提问、点首页推荐问题、点「重新回答」都会调。
2. **调后端只走 `src/api.ts`，组件里不写 `fetch`。**
   - 启动时 `api.init()` 先请求 `/api/session`，把 `csrf_token` 存进内存变量；之后每个请求都带 `X-CSRF-Token` 头和 Cookie（`credentials: "include"`）。
   - CSRF 令牌：防止别的网站冒用你的登录状态替你发请求的校验码。后端对所有写操作检查它和 `Origin`，不对就返回 403。集中在一处，新接口就不会漏带。
   - 唯一例外是 `Reader.tsx` 里「原始 PDF」的普通链接，它是 GET，不需要令牌。
   - 会话 Cookie 是 `HttpOnly` 的，JS 读不到；令牌也不放 `localStorage`。`localStorage` 只存界面偏好 `xh:theme`、`xh:sidebar`。
3. **流式事件在 `store.ts` 的 `send()` 里统一处理，不认识的直接忽略。**
   - 回答用 SSE（服务器一条条往下推消息）边生成边显示。现在认识 9 种：`meta`、`status`、`delta`、`citation`、`tool_start`、`tool_end`、`answer_final`、`error`、`done`。
   - 现状：`switch` 没有 `default` 分支，新类型会被跳过；多出的字段也不影响（后端的 `done` 已经带着前端没用的 `saved`）。`api.ts` 只读 `data:` 行，后端的 `: heartbeat` 心跳行被跳过。
   - 要保持这样：后端会加新东西，老页面不能因此报错。
   - 每条流必须以 `done` 结束；收不到 `done`，`stream()` 会提示「连接中断」。
4. **引用只显示后端给的。**
   - 编号、标题、原文位置都来自后端的 `citations`。`Markdown.tsx` 只把 `citations` 里有的 `[[Sn]]` 变成编号按钮，没有的直接删掉。
   - 不准在前端拼来源、猜页码、补引用。理由：后端只把模型这一轮真正读过的原文算作引用，前端加的就可能是编的。
   - 查阅步骤的文字（`Step` 的 `label`、`title`）也由后端给，前端只显示。
5. **模型写的内容当不可信文本。**只经 `react-markdown` 渲染；不用 `dangerouslySetInnerHTML`，不加允许原始 HTML 的插件（如 `rehype-raw`）。理由：模型可能写出 `<script>`，当 HTML 插进页面就是 XSS（跨站脚本攻击）。
6. **网页不发 `client_tools` 字段（计划第 4 节，后端还没实现）。**按计划，App 用这个字段声明自己能执行哪些手机工具。网页执行不了，所以 `stream()` 的请求体保持只有 `request_id`、`message`、`source_id`，后端就不会让模型对网页调手机工具。
7. **只用来源和许可清楚的素材。**
   - 仓库公开，`public/` 里的文件等于对外分发。Anthropic Serif 字体就因授权不明，已从代码和全部 git 历史中删掉。
   - 现在只用系统字体（`style.css` 的 `--font-sans`、`--font-display`、`--font-mono`）。不准加字体文件；`DESIGN.md` 里写的 Copernicus、Tiempos、StyreneB 不是开源字体，不能拿来用。
   - 新图片要在提交说明里写清来源和许可。配色参考 `DESIGN.md`（MIT 许可，见 `docs/DESIGN-LICENSE.txt`），但不用 Anthropic / Claude 的标志，不冒充 Claude 官方服务。
   - 不从外部网站（CDN）引字体、图片、脚本：生产环境 `deploy/docker/Caddyfile` 的 CSP（浏览器安全策略）只允许本站资源，会被拦下。
8. **颜色、字体用 `style.css` 的变量，不写死。**
   - 浅色在 `:root`，深色在 `[data-theme="dark"]`，新变量两处都要加，否则切到深色就露馅。
   - 现状：字体全用变量；颜色大部分用变量，但还有约 20 行阴影、遮罩写死了 `rgb(...)`，2 处 `#fff`。新代码不再这样写。
9. **改界面文字，同步改浏览器测试。**`browser_test.cjs` 按按钮名和 `aria-label` 找元素，比如「输入你的校园问题」「发送问题」「停止生成」「问答资料范围」。改了字，测试就找不到。
10. **开发端口别随便改。**`vite.config.ts` 固定 5173（`strictPort`）；后端默认的 `ALLOWED_ORIGINS` 只放行 `127.0.0.1:5173` 和 `localhost:5173`，换端口后写操作会被 403。
11. **提交前 `npm run build` 必须通过。**它先跑 `tsc -b`（严格模式类型检查）再打包。生产镜像（`Dockerfile`）也用它构建，本机过不了，部署也过不了。

## 常见改动怎么做

**显示一种新的流式事件**（比如以后后端加的进度提示）：
1. 先在后端定好事件格式并写后端测试；新字段做成可选的，老 App 不认识也不受影响。
2. 在 `src/types.ts` 的 `StreamEvent` 里加这一种。
3. 在 `src/store.ts` 的 `send()` 里加一个 `case`，把数据记到 `bot`（正在生成的那条回答）上。
4. 在 `src/App.tsx` 的 `Answer` 里显示。
5. 想刷新后还看得到，后端要把它存进消息（像 `steps`、`citations` 那样）：刷新时是从 `/api/conversations/{id}` 读历史，不会重放事件。
6. 跑 `npm run build`。要在页面上看真实效果就得提问，按第 1 条先问用户。

**加一个后端接口调用**：在 `api.ts` 的 `api` 对象里加方法，用 `request()`；返回的数据格式写进 `types.ts`。
