# deploy/：部署模块规约

> 全局规约见根目录 [`AGENTS.md`](../AGENTS.md)，评审时用的清单见 [`review/`](../review/README.md)。本文件只写在这个目录里干活要守的规矩。

## 两套部署方式

这里放的是**服务器上用的配置模板**。项目有两套部署方式，文件分开放：

| | 方式一：Docker Compose + Caddy | 方式二：systemd + Nginx |
|---|---|---|
| 用在哪 | **为 chat.lovexh.me 准备的是这套**：`compose.yaml` 的 `ALLOWED_ORIGINS` 和 `Caddyfile` 都写死了这个域名 | 更早的非容器方案，域名还是占位的 `school.example`，留作备选 |
| 本目录的文件 | `docker/Caddyfile`、`docker/env.example`、`docker/init-db.sh` | `handbook.service`、`nginx.conf`、`production.env.example` |
| 根目录的配套文件 | `Dockerfile`、`compose.yaml`、`.dockerignore`、`scripts/configure_docker.py` | 无 |
| 部署文档 | `docs/DOCKER_DEPLOYMENT.md` | `docs/DEPLOYMENT.md` |
| 自动测试 | `tests/test_deployment.py`，13 项 | 没有 |

- Docker Compose：用一个 `compose.yaml` 同时管好几个容器（网关、后端、数据库、Redis）。Caddy：能自动申请 HTTPS 证书的网页服务器。systemd：Linux 管后台服务的系统。
- 两套都要占 80/443 端口，不能同时跑在一台服务器上。

## 这个目录有什么

| 文件 | 做什么 |
|---|---|
| `docker/Caddyfile` | 网关：HTTPS 和安全响应头；请求体最大 64KB；`/api/` 转给 `api:8010`，其余返回前端页面；`/.env*`、`/knowledge`、`/deepseek.txt` 等路径一律 404；另开 `127.0.0.1:8080/healthz` 给容器健康检查 |
| `docker/env.example` | `.env.docker` 的模板，Key 和密码全留空。真实文件由 `scripts/configure_docker.py` 在服务器上生成 |
| `docker/init-db.sh` | PostgreSQL 数据卷为空、第一次启动时执行：建应用专用账号 `handbook`（不是超级用户） |
| `handbook.service` | systemd 服务：用 `handbook` 账号跑 4 个 worker，只听 `127.0.0.1:8010` |
| `nginx.conf` | Nginx 站点：HTTPS、按 IP 限流、`/api/` 转给 8010，只托管 `frontend/dist` |
| `production.env.example` | 方式二的环境变量模板，放到服务器 `/etc/handbook/production.env`；Key 和密码都是 `replace-…` 占位 |

## 规约

1. **只放模板，真实值不进仓库。**
   - Key、密码留空（`docker/env.example`）或写 `replace-…`（`production.env.example`）；不写服务器公网 IP、SSH 账号。Docker 内部网段 `172.30.84.0/24` 和 `127.0.0.1` 不算，可以写。
   - 真实配置只放服务器：方式一是 `.env.docker`（`.gitignore` 的 `.env.*` 已忽略），方式二是 `/etc/handbook/production.env`。
   - 为什么：仓库是公开的，提交过的东西只有改写 git 历史才删得掉。
2. **密钥没配就报错，不给默认值。**
   - `compose.yaml` 里密钥写成 `${名字:?提示}`（如 `OPENAI_API_KEY`、`SESSION_SECRET`），缺了 Compose 直接拒绝启动；普通参数才写 `${名字:-默认值}`。
   - 新增传给应用的环境变量时，名字要和 `server/config.py` 里 `Settings.load()` 读的一致，并同步改 `docker/env.example`、`scripts/configure_docker.py` 的 `make_config` 和部署文档。
3. **`knowledge/` 单独上传；镜像不推到公开的镜像仓库。**
   - `Dockerfile` 里有 `COPY knowledge/ ./knowledge/`，但 `knowledge/` 不在 git 仓库里。部署时要把本机生成好的 `knowledge/` 上传到服务器的 `/srv/student-handbook/knowledge/`，不然构建时拷不到东西。
   - 打出来的 `api` 镜像里有完整的 `knowledge/`，含教师版。`HANDBOOK_SOURCES` 白名单只管网页能读什么，管不了拿到镜像的人。所以镜像只留在服务器上，不推到 Docker Hub 这类公开仓库。
   - 原始 PDF 不进镜像：`.dockerignore` 排除了 `**/*.pdf`，运行时把 `SOURCE_ROOT` 只读挂载到容器的 `/sources`。
4. **不削弱现有的安全设置。**下面这些有 `tests/test_deployment.py` 盯着，改坏了测试会挂：
   - 只有 `web` 发布 80/443 端口；`api`、`postgres`、`redis` 不发布端口，数据库和 Redis 只在 `internal` 的 `data` 网络里；
   - `FORWARDED_ALLOW_IPS` 只信任 Caddy 的固定 IP，不能改成 `*`，否则别人能伪造来源 IP，绕过按 IP 限流；
   - `api` 容器只读（`read_only`）、去掉全部特权（`cap_drop: [ALL]`），用 UID 10001 运行，不用 root；
   - `.dockerignore` 是白名单（第一行 `**` 先排除全部）；`Dockerfile` 不准 `COPY . `，不准用 `ARG` / `ENV` 写密钥；
   - `Caddyfile` 不加 `flush_interval`（用户断线后模型请求会停不下来），不用 `handle_path`（会去掉 `/api` 前缀）。
   - 新加的部署文件要打进镜像，就得在 `.dockerignore` 里单独放行。现在 `deploy/` 下只放行了 `docker/Caddyfile`，`init-db.sh` 是运行时挂载进 `postgres` 容器的。
5. **改了部署文件就跑测试，再同步文档。**
   - 跑：`./.venv/Scripts/python.exe -m unittest tests.test_deployment -q`（13 项，不花钱、不碰 Docker）。
   - 方式二的三个文件没有测试，改完要对照 `docs/DEPLOYMENT.md` 人工核对端口、路径、账号。
   - 端口、路径、环境变量变了，对应的部署文档一起改。
6. **本机不操作 Docker；部署和改线上必须用户明确说了才做。**
   - 本机只改文件、跑单元测试。`docker compose …` 只在服务器上执行；本机验证不了真实构建，所以要靠第 5 条的静态测试兜底。
   - 部署前按 `review/README.md` 过一遍 `review/security-privacy.md` 的全部条目。
   - 不要把 `docker compose config` 的完整输出贴进日志或聊天，它会把密钥展开。
7. **别碰会丢数据的操作。**
   - 不重新生成 `.env.docker`（`configure_docker.py` 本来也拒绝覆盖）：数据库账号密码只在数据卷为空时由 `init-db.sh` 设一次，换了文件里的密码，数据库不跟着变，应用就连不上了。
   - 不用 `docker compose down -v`：会删掉数据库、Redis 和证书的数据卷。
   - 不随手改 `compose.yaml` 的 `name: xuhai-handbook` 和数据卷名：Docker 按项目名找数据卷，改了会新建空卷，看起来就像数据全丢了。
   - 换 `SESSION_SECRET` 会让所有人的浏览器会话失效（网页里的对话记录跟着会话走，会看不到），要提前告诉用户。
