# Docker 与 HTTPS 部署

目标域名：`https://chat.lovexh.me`。以下命令只在你授权的 Linux 服务器执行，不使用开发电脑的 Docker。

## 范围与前提

- 项目当前基于 `f183028`：保留升级后的界面及模型自主选工具的单循环 Agent。（2026-12-02 公开仓库前改写过 git 历史，这个提交在 XHAgent 里的新编号是 `775dda9`。）
- `web` 是 Caddy 加前端生产构建；`api` 是非 root 的 Uvicorn，默认2个 worker；另有 PostgreSQL 16 和带密码的 Redis 7.4。
- 只有 Caddy 发布80/TCP、443/TCP和443/UDP。数据库与Redis处于内部网络；API不发布宿主机端口，仅信任Caddy固定内部IP转发的客户端地址。
- 需要目标服务器安装 Docker Engine 与 Compose 插件，另需 Python 3.11+ 运行无第三方依赖的配置脚本。没有自动安装系统组件的脚本。
- 这是单服务器部署，不是高可用集群。32个全局生成名额是准入上限，不代表已验证真实模型容量。
- 镜像使用指定主版本系列标签，并非不可变digest。首次服务器验收后记录实际镜像ID/digest，按变更流程更新，不要自动升级PostgreSQL主版本。

## 1. DNS 与端口

将 `chat.lovexh.me` 的A记录指向目标服务器公网IPv4。只有IPv6确实可达时才设置AAAA；错误的AAAA会影响访问和证书验证。开放安全组和主机防火墙的80/TCP、443/TCP；443/UDP用于HTTP/3，可选。

确认80/443没有现有Nginx、宝塔、Caddy或其他网站占用。**不要为了本项目停掉现有网站**；若有占用，需要先决定复用现有网关还是分配独立IP，再调整配置。默认方案让Caddy直接接收公网请求，初次部署时不要同时添加未配置的CDN或第二层反向代理。

Caddy根据域名申请、续期公开证书，并将HTTP重定向到HTTPS。无需手工填证书路径，但DNS与公网验证端口必须可达。证书数据持久化在 `caddy_data`，不要随意删除该卷。

## 2. 项目与资料

把项目上传到 `/srv/student-handbook`，不要上传 `.venv`、`node_modules`、`.runtime`、`artifacts`、本地 `.env` 或 `deepseek.txt`。可以使用你已有的SFTP工具上传，不假定 `git clone` 可用。注意：`knowledge/` 不在 git 仓库里（仓库公开），要从本机把生成好的 `knowledge/` 一起上传到 `/srv/student-handbook/knowledge/`，镜像构建时 `COPY knowledge/` 才有东西可拷。

另外在 `/srv/handbook-sources` 放入以下三个原PDF，保留名称和目录层级：

```text
/srv/handbook-sources/
  学生手册类数据/2026学生版.pdf
  科技竞赛目录（2024）.pdf
  徐海新学期班车运行表.pdf
```

该目录只放本项目允许查阅的PDF，不要把含有模型密钥或其他项目的整个工作区挂载进去。API容器UID为10001，需要可遍历目录、可读取PDF；挂载为只读，不需要赋予写权限。原始OCR JSON、MD不参与生产查询。

`knowledge/` 内含教师版，HTTP白名单仍只开放学生版、竞赛目录、班车表。git 仓库是公开的，所以 `knowledge/` 不入库；但打出来的镜像里有它，镜像不要推到公开的镜像仓库，HTTP白名单不能限制获得镜像的人。

## 3. 生成配置

```bash
cd /srv/student-handbook
python3 scripts/configure_docker.py --source-root /srv/handbook-sources
```

脚本核对三个PDF的SHA-256与知识清单，随后隐藏输入模型API Key，生成 `.env.docker`；文件按0600权限独占创建，已有文件会拒绝覆盖。不会读取开发机的 `deepseek.txt`，不会运行Docker，也不会输出密码。自动化场景可由秘密管理工具注入 `OPENAI_API_KEY` 环境变量，避免在命令行参数或shell历史输入密钥。

配置模板见 `deploy/docker/env.example`。默认API地址为 `https://api.deepseek.com`，模型名保持项目现有值 `deepseek-v4-flash`，是否有权限使用该别名须由供应商和实际请求确认。

数据库管理员、应用数据库账号、Redis、浏览器会话签名、运维接口分别使用独立随机密钥。数据库及Redis密码由脚本生成64位十六进制文本，可安全放入连接URL；手工修改时不要直接填入 `@`、`:`、`/` 等未转义字符。密码存在容器环境中，宿主机root和Docker管理员可读取，应限制服务器管理权限。

不要重复生成 `.env.docker`。PostgreSQL初始化脚本仅对空数据卷执行，改环境变量不会修改已有数据库角色密码。轮换密码必须配合数据库命令；轮换 `SESSION_SECRET` 会让现有浏览器会话失效。

默认桥接网段为 `172.30.84.0/24`、Caddy固定IP为 `172.30.84.2`。如与服务器已有网络冲突，在 `.env.docker` 同时修改 `PROXY_SUBNET` 和 `CADDY_INTERNAL_IP`，确保IP位于新网段且可用。Compose会同时更新反向代理信任地址，不能改成 `*`。

Shell同名环境变量会覆盖 `--env-file` 中的值。使用干净的部署shell，避免旧的数据库密码、`SOURCE_ROOT` 或API变量覆盖文件。不要把 `docker compose config` 的完整输出贴入日志或聊天，其中会展开密钥。

## 4. 构建与启动

```bash
cd /srv/student-handbook
docker compose --env-file .env.docker config --quiet
docker compose --env-file .env.docker build --pull
docker compose --env-file .env.docker run --rm --no-deps web caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
docker compose --env-file .env.docker up -d --wait --wait-timeout 180
docker compose --env-file .env.docker ps
```

构建只发送 `.dockerignore` 白名单内的文件，不将开发数据库、API Key、原PDF或整个工作区打进镜像。数据库与Redis先通过健康检查，再启动API和网站。PostgreSQL第一次启动创建非超级用户 `handbook`，API使用该账号，管理员密码不会传给API。

Caddy负责同源 `/api/` 转发，不去掉该路径前缀。对SSE响应不额外压缩或延迟刷新，保持断开连接时取消上游请求的默认行为。不要设置 `flush_interval -1`，它会改变上游的断线取消行为。API最多运行240秒，Uvicorn关闭等待280秒，容器停止宽限300秒。

`up --wait` 只证明容器内部健康，不证明DNS、公开证书、模型或所有业务路径正常。公网证书签发结果还需下一步验证。

## 5. 上线验收

```bash
curl -I http://chat.lovexh.me
curl -I https://chat.lovexh.me
curl --fail --show-error https://chat.lovexh.me/api/ready
docker compose --env-file .env.docker logs --tail 80 web api
```

不要使用 `curl -k` 绕过证书验证。期望HTTP跳转HTTPS、证书匹配域名、`/api/ready`返回 `ready`。日志含证书签发失败时先检查DNS、端口、时间和CAA限制，不要反复删除证书卷重试。

用浏览器验证：新会话、问答流式输出、来源引用、表格、三个原PDF、停止生成、刷新后历史、另一浏览器的会话隔离、手机布局。**升级后的问候语也调用模型，不能把“你好”当作免费测试。** 目录、原文和PDF读取不调用模型。真实问答会消耗API额度。

必须补验真实PostgreSQL和Redis的多worker生成锁、共享名额、限流、停止/断线清理，以及目标并发与模型配额。`/api/ready`成功只检查依赖连通性，并不验证全部Lua脚本或压力容量。

## 6. 更新、备份与停止

更新前记录当前Git提交和镜像ID，备份数据库及 `.env.docker`，保存Caddy数据卷。更新应用使用：

```bash
docker compose --env-file .env.docker build --pull api web
docker compose --env-file .env.docker up -d --wait --wait-timeout 180 api web
```

同一Compose项目名和目录保持不变，才能复用原数据卷。该流程可能有短暂不可用，不承诺无停机更新。数据库 `create_all` 只建缺失表，后续表结构升级仍需显式迁移。

数据库备份示例，在服务器执行并保护生成文件：

```bash
umask 077
mkdir -p backups
docker compose --env-file .env.docker exec -T postgres pg_dump -U postgres -d handbook -Fc > "backups/handbook-$(date +%Y%m%d-%H%M%S).dump"
```

备份含用户会话内容，应按学校要求加密、限制权限、设置保留期限并演练恢复。不要只备份代码，不备份数据库或会话签名密钥。备份使用本机容器内部Unix socket，不发布数据库端口。

正常停止：`docker compose --env-file .env.docker stop`。`down`默认保留命名卷，但 **`down -v` 会删除数据库、Redis与证书卷，不应作为常规重启方式**。不要用清空Redis绕过准入锁。

## 当前验证边界

已提供配置、配置生成脚本、静态部署约束测试和HTTPS会话测试。开发电脑未运行、检查或构建任何Docker容器。目标服务器信息和SSH访问尚未提供，因此不声称镜像已在Linux构建成功、证书已签发、域名已上线或生产容量已达标。
