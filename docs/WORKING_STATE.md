# 精简工作摘要

更新：2026-09-12。用于继续工作时快速恢复状态，不代表已完成生产上线。

## 目标与边界

- 项目根目录：`E:/chat.lovexh.me/student-handbook`（手册时期）。2026-12-02 起在 `E:/APP/XHAgent` 继续开发，新进度看 `docs/XHAGENT_PLAN.md`。
- 交付校园学生手册问答平台，采用Skill目录导航和原文读取，不使用向量RAG。
- React/TypeScript前端与FastAPI后端分离，界面参考旁边的agent项目和Claude设计资料。
- 用户禁止操作本地Docker，但已要求目标服务器采用Docker部署，域名为`chat.lovexh.me`。不要在开发电脑启动、检查或操作Docker。
- `Date/`、原PDF及参考`agent/`项目不修改。密钥仅后端读取，不打印、不放前端。
- 当前没有学校服务器信息、部署授权和目标同时提问人数，不能宣称公网已上线或生产并发达标。

## 已有功能

- 目录、原文、关键词三个只读工具，版本与来源白名单。
- 流式问答、引用与原文侧栏、表格、PDF、历史、重命名、删除、反馈、停止生成。
- 签名浏览器会话、CSRF、限流、生成任务上限。没有学校SSO或跨设备账号。
- 独立`.venv`与`requirements.lock`、前端`package-lock.json`；同时提供服务器Docker和原systemd部署说明。

## Docker交付新增

- 基于`f183028`保留现有业务代码，新增`Dockerfile`、`.dockerignore`、`compose.yaml`和`deploy/docker/`：Caddy自动HTTPS、非root API、独立数据库角色、Redis认证、持久卷与健康检查。
- `scripts/configure_docker.py`校验三份公开PDF并独占创建`.env.docker`，不调用Docker、不输出密钥、不自动读取开发机配置。
- 全量83项测试和前端构建通过，Compose官方JSON Schema校验通过；三个公开PDF哈希一致。尚未执行Docker构建、Compose运行或Caddy运行时解析。
- 目标服务器系统/IP/SSH、80/443占用和DNS状态仍待用户提供；没有发布域名或申请证书。本轮无付费模型调用，变更未提交Git。
- 服务器操作与验收步骤在`docs/DOCKER_DEPLOYMENT.md`；升级后的“你好”也调用模型，勿用旧浏览器脚本宣称无付费调用。

## 本轮最新变更（2026-09-12 下午）

- 前端改版已提交：院徽、自绘来源下拉、桌面侧栏收起、Anthropic Serif 字体（授权待确认）、回答排版对齐 408 项目。
- `server/agent.py` 重写为单一工具循环：目录内联进系统提示，模型自行决定是否查资料；闲聊直接回答；工具调用前的过场话只作进度提示；引用标记按本轮实际读取的来源校验，忘写标记时列出读取过的来源；轮次用尽时最后一轮禁用工具强制作答；每轮记录 token 用量。
- `server/provider.py` 改为流式统一接口 `chat()`，支持流式工具调用与 reasoning_content 累积；首个字节前失败自动重试一次。
- `skills/student-handbook/SKILL.md` 改为纯模型侧说明（资料语义与工具语义），移除 CLI 段落和“回答里写 block.id”的要求。
- 单次读取上限从 6000 字提升到 12000 字（默认 6000）。
- `scripts/live_qa.py` 扩展到八个用例并检查闲聊不调用工具；`scripts/browser_test.cjs` 的问候一步改为真实模型；封面图片断言改为等待加载。

## 验证

- 70 项单元测试通过；前端构建通过；模拟模型压测 32/32 准入、137 请求/秒读取。
- 真实模型八用例全部通过，记录在 `artifacts/agent-v2/live-qa.json`：闲聊约 1.2 秒零工具调用，制度问题 5 至 8 秒、1 至 4 次工具调用。
- 浏览器回归（含真实问答）记录在 `artifacts/agent-v2/`。
- 本地后端已重启加载新代码；重启用 PowerShell 按命令行匹配 `uvicorn server.app` 的 python 进程，Git Bash 下 `taskkill /PID` 会被路径转换破坏。

## 紧接着的工作

1. 字体授权：Anthropic Serif 已入库但 README 声明不用专有字体，推远程前确认或替换。
2. 上线阻断项未变：目标服务器与授权、真实 PostgreSQL/Redis、并发与模型配额、学校对公开范围和关键答案的复核。
3. 建议项见评估：按会话而非 IP 限流以应对校园 NAT、全局每日额度熔断、迎新内容与常见问题卡片、提问数据导出、手机端免责声明、微信内置浏览器实测、对话保留期、班车表 10 月 7 日到期后的更新流程。

## 常用命令

```powershell
./.venv/Scripts/python.exe -m unittest discover -s tests -q
./.venv/Scripts/python.exe scripts/load_test.py
./.venv/Scripts/python.exe scripts/verify_release.py
```

详细证据：`docs/ACCEPTANCE.md`、`docs/DEPLOYMENT.md`及`artifacts/`。不需要重复读取大型原始JSON。
