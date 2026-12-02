# 部署与容量

## 部署方式

开发环境仍由 Python API 和 Vite 前端两个独立进程组成，不操作本地 Docker。服务器现在可选 [Docker Compose 与 chat.lovexh.me HTTPS](DOCKER_DEPLOYMENT.md)；本页保留原有的 Nginx、systemd、PostgreSQL、Redis 非容器部署方式。两种入口不能同时占用同一服务器的80/443端口。

## 数据与隐私

- 模型密钥只在后端环境或开发用 `deepseek.txt` 读取；生产模式不读取该文件。不要放入 `VITE_*`、前端 `public/` 或构建产物。
- 用户无需教务密码。当前采用签名 HttpOnly Cookie 的独立浏览器会话，记录保存在服务端，仅会话持有者可访问。它不是学校 SSO、实名认证或跨设备账号系统。
- Cookie 有效期 30 天。清除浏览器 Cookie 或更换设备后不会自动恢复旧会话；公共电脑使用后应清除站点数据。生产部署应根据学校要求增加 SSO 和数据保留策略。
- 默认开放学生版、2024 竞赛目录、班车表，教师版不会出现在工具或 HTTP 可读范围。开放范围由 `HANDBOOK_SOURCES` 在服务器设置，不接受模型或浏览器扩大权限。
- 提问与相关原文会发送给配置的模型供应商。上线前确认学校允许这些资料交给该供应商处理。不要将个人隐私、未批准的内部材料加入公开来源。
- 引用来自本轮实际读取的原文块，附知识版本指纹。回答中的引用标记只会解析为本轮读取过的来源，不伪造出处；模型读了原文但没写标记时，界面列出本轮读取的全部来源。没有读取资料的回答不带来源（闲聊或说明性答复）。合法引用编号不等于语义必然正确，政策答案仍需验收。

## Linux 生产部署

1. 在服务器准备 Python 3.11+、Node.js 20+、Nginx、PostgreSQL 16+、Redis 7+。这些是目标环境要求，本项目不会自动修改你的本机系统。
2. 将项目部署到 `/srv/student-handbook`；安装依赖并构建前端：

```bash
cd /srv/student-handbook
python3 -m venv .venv
.venv/bin/pip install -r requirements.lock
cd frontend
npm ci
npm run build
```

3. 创建独立 PostgreSQL 数据库、最小权限数据库用户及 Redis ACL / 密码。数据库和 Redis 不对公网开放。使用受信连接或 TLS 连接到远程托管实例。
4. 参照 `deploy/production.env.example` 创建 `/etc/handbook/production.env`，填入真实密钥、数据库密码、域名和共享 `SESSION_SECRET`。文件只允许服务账号读取。不同 API worker / 节点必须使用相同会话密钥、Redis 和数据库。
5. 生成随机会话密钥：`.venv/bin/python -c 'import secrets; print(secrets.token_hex(32))'`。不要使用示例占位值。创建 `/srv/student-handbook/.runtime` 并让服务账号拥有写权限。
6. 将原始 PDF 按知识清单中的相对路径放入 `SOURCE_ROOT`：`学生手册类数据/2026学生版.pdf`、`科技竞赛目录（2024）.pdf`、`徐海新学期班车运行表.pdf`。仅放需要公开的 PDF，给服务账号只读权限。知识构建产物 `knowledge/` 不在 git 仓库里，在本机用 `python -m handbook build --source-root <原始资料目录>` 生成后上传；生产查询不需要原始 OCR JSON。
7. 检查 `deploy/handbook.service` 的账号与路径，再由管理员安装到 systemd；检查 `deploy/nginx.conf` 的域名与 TLS 证书，再安装至 Nginx。**仅将 `frontend/dist` 设为静态站点根目录，不要托管整个仓库。**
8. `nginx -t` 通过后启动服务。API 只监听回环地址，由 Nginx 转发 `/api/`。保留 SSE 的 `proxy_buffering off`，并确保所有负载均衡器空闲超时大于心跳间隔。
9. 验证 `/api/health`、新会话、真实问题、引用侧栏、PDF、停止生成、跨浏览器隔离，再开放学校域名。

初始化仅创建缺失的表，PostgreSQL 使用事务 advisory lock 避免 worker 并发建表。现有结构变更需要显式数据库迁移；不要把 `create_all` 当作自动升级工具。

## 并发策略

| 层 | 实现 |
|---|---|
| 知识读取 | 启动时校验并载入只读快照，预先建立字面搜索文本；请求不重复扫描原始大文件 |
| 模型网络 | 全异步 HTTPX 连接池，模型超时、总轮次、总阅读预算、输出长度上限 |
| 生成任务 | Redis 原子脚本使用Redis服务端时间做全局准入；默认最多32个生成任务，满载返回503及 Retry-After，不无限排队 |
| 用户/IP限流 | 脚本依据Redis时间计数；每会话默认12次/分钟，IP阈值可按校园 NAT 情况设置 |
| 会话一致性 | 数据库条件更新与数据库时间控制生成租约；同会话不能同时生成，相同 request_id 不能重复提交；过期任务不能覆盖新状态 |
| 断线和停止 | 同 worker 直接取消任务；跨 worker 用数据库取消标记；断线释放模型请求、连接和准入名额 |
| 写入 | 消息按轮次保存，不逐 token 写库；数据库异步连接池，每 worker 默认10+5个连接 |
| 前端 | 独立静态部署，资源指纹缓存；不经过 Python 分发前端 JS/CSS |

例如4个 worker，数据库池上限为 `4 × (10+5)=60`，需要为运维连接预留 PostgreSQL 容量。`MAX_CONCURRENT_GENERATIONS` 是所有 worker 共享的全局数，不是每个 worker 32。

本地无 Redis 时的限流是单进程内存版本，只用于开发与测试；生产模式会拒绝 SQLite 或未配置 Redis，避免多进程下错误地宣称拥有共享限流。

限流键版本从旧计数器切换到 `xh:rate:v2:*` 后，旧计数器不会自动转移。部署这一变更时应排空旧worker再切换，避免新旧计数器同时接受请求而放宽总限额。Redis ACL 需允许脚本及其使用的 TIME、哈希、排序集合与过期命令；不要未经验证就部署到受限的托管Redis。

生成结束后，保存与名额释放分别有10秒、3秒的超时保护。SSE `done.saved` 只有在数据库确认提交且租约仍属于该任务时为true。保存失败返回失败状态，遗留会话锁在租约到期后按已有恢复逻辑回收；名额释放失败则保留远端租约至过期，不通过清空限流键恢复服务。运行时依赖不可用应返回503并告警，不降级绕过共享限流。

实际吞吐主要取决于模型供应商的请求/Token配额、平均阅读轮次、输出速度、服务器核数和网络。不能用页面访问并发等同于同时生成并发。提高全局上限前，先核实模型配额和数据库连接数，在目标服务器压测后逐步调参。

## 验证范围

- `python scripts/load_test.py` 启动临时回环 HTTP 服务及临时 SQLite 文件，使用模拟模型验证读取、32生成准入、64请求过载、停止与断线清理。不使用密钥、不操作正式会话数据，结束后关闭临时进程并删除临时库。
- `python scripts/live_qa.py` 是真实模型测试，会消耗 API 额度。检查目录导航、按章节阅读、奖项差异、过期资料拒答、手册未覆盖的信息。
- `npm run test:e2e` 做本地页面与资料阅读测试，**不加参数也会消耗 API 额度**：其中发送「你好！」那一步会调用一次真实模型；`npm run test:e2e -- --live` 额外进行一条真实问答、引用、反馈与历史持久化检查。
- 本机未运行 Docker，也未安装 PostgreSQL/Redis 服务。数据库模型的 PostgreSQL DDL 和部署约束可测试，但多节点 PostgreSQL/Redis 的运行容量必须在目标环境验证；不能用本地 SQLite 测试代替该项。

## 运维

按学校政策备份数据库与会话签名密钥，记录访问授权和保留期限。会话密钥变更会使已有浏览器会话失效。API不输出密钥，也不记录问题正文访问日志。Nginx日志应限制保留、权限与个人数据范围。

知识更新先构建到新目录并验收，再切换 `KNOWLEDGE_PATH` 和重启 worker。旧引用携带旧 `knowledge_revision`，不要把新版本正文无提示地当作旧引用证据。保留已发布知识版本以便审计。

关闭服务使用 systemd 的正常停止流程，超时大于一轮问答上限。启动会自动回收已经过期的单会话生成租约，避免进程意外退出后永久锁住对话。

`GET /api/ready` 检查数据库和共享限流依赖是否可访问。`GET /api/metrics` 需 `Authorization: Bearer <ADMIN_TOKEN>`，返回当前 worker 的活跃流、总轮次、失败轮次和 `cleanup_failures`，不包含问题正文或密钥；多 worker 指标应由监控端汇总，不能把单 worker 计数当成集群总数。
