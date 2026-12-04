# scripts/：脚本模块规约

> 全局规约见根目录 [`AGENTS.md`](../AGENTS.md)，评审时用的清单见 [`review/`](../review/README.md)。本文件只写在这个目录里干活要守的规矩。

## 这个目录有什么

这里是**手动运行**的工具脚本，不是单元测试，`unittest` 不会自动跑它们。目录里的脚本都不调用 `docker` 命令。

| 文件 | 做什么 | 花钱吗 | 读密钥吗 | 在哪跑 |
|---|---|---|---|---|
| `dev.ps1` | 在后台启动本机后端（8010）和前端（5173），返回两个进程号；端口被占就拒绝启动；日志写到 `.runtime/` | 启动不花钱；但后端连的是真实模型，在网页里提问就花钱 | 后端读（开发模式经 `PROVIDER_CONFIG_FILE`） | 本机 |
| `load_test.py` | 压测（模拟很多人同时访问）：临时起一个本机服务 + 临时 SQLite + 假模型，测并发读取、32 个生成名额、停止和断线清理。要本机有 `knowledge/`。结果写 `artifacts/load-test.json` | 不花钱 | 不读 | 本机 |
| `eval_suite.py` | 54 题校园助手评测集（覆盖闲聊、手册、班车、10 项手机只读工具、跨源多跳、2 项确认操作）。默认离线用假模型与合成手机回传跑通全链路，结果写 `artifacts/eval-report.json` | 默认不花钱；加 `--live` 才调真实模型 | 默认不读 | 本机 |
| `live_qa.py` | 对运行中的后端（`--base` 默认 `http://127.0.0.1:8010`）问 9 个问题，检查闲聊、制度引用、班车工具和过期提醒。结果写入 `artifacts/live-qa.json` | **花钱**，默认 9 轮问答。用 `--cases N` 只跑前 N 条 | 脚本不读，后端读 | 本机，先启动后端 |
| `browser_test.cjs` | 浏览器验收（`npm run test:e2e`）：用 Playwright（自动操作浏览器的工具）点网页、截图，结果写 `artifacts/` | **花钱**：每次都发一句「你好！」；加 `--live` 再问一条手册问题 | 脚本不读，后端读 | 本机，先启动前后端 |
| `probe_provider.py` | 检查模型接口通不通：查模型列表，再调 2 次模型（一次带工具，一次只回 OK） | **花钱**（少量） | 读（经 `Settings.load()`） | 本机 |
| `configure_docker.py` | 生成服务器的 `.env.docker`：核对 3 份公开 PDF 的哈希，拿到模型 Key，再生成 5 个随机密钥（数据库、Redis、会话签名、运维令牌） | 不花钱，不联网 | Key 从环境变量 `OPENAI_API_KEY` 或隐藏输入拿，写进 `.env.docker` | **只在服务器** |
| `verify_release.py` | 发布前自检：按 `SOURCE_ROOT` 和 `PROVIDER_CONFIG_FILE`（或 `.env`）核对原始资料和 `knowledge/` 哈希，扫描密钥是否混进仓库文件和前端打包结果。结果写 `artifacts/release-integrity.json` | 不花钱 | 读（只拿来比对，不打印） | 本机 |

常用跑法（在仓库根目录）：

```bash
./.venv/Scripts/python.exe scripts/load_test.py           # 不花钱，随时可跑
./.venv/Scripts/python.exe scripts/live_qa.py --cases 2   # 花钱，先问用户；要先启动后端
cd frontend && npm run test:e2e                           # 花钱，先问用户；要先启动前后端
```

## 规约

1. **花钱的脚本，跑之前必须问用户。**
   - `live_qa.py`、`browser_test.cjs`（不加 `--live` 也算）、`probe_provider.py` 都会调真实模型；在 `dev.ps1` 起来的网页里提问也算。
   - 问的时候说清楚：跑哪个、大概调几轮模型、连的是哪个后端。用户同意了才跑。
   - 只想确认代码没坏，就用单元测试（`tests/`，假模型）或 `load_test.py`。
2. **花钱的部分默认关着，加开关才开。**
   - 新脚本如果只有一部分要用真实模型，就放在显式参数后面（像 `browser_test.cjs` 的 `--live`），不加参数就不花钱。
   - 为什么：跑脚本的人（包括 AI）常常看名字就跑了。现有的 `browser_test.cjs` 不符合这条：问候那步不加参数也调模型，所以整个脚本算花钱。
3. **不准把脚本指向线上 chat.lovexh.me。**
   - `live_qa.py` 的 `--base`、`browser_test.cjs` 的 `FRONTEND_URL` 都能改地址，默认是本机。
   - 指向线上会在生产数据库里建对话（`live_qa.py` 跑完不删），还占线上的限流名额。要这么做，必须用户明确同意。
4. **本机不碰 Docker；`configure_docker.py` 只在服务器上用。**
   - 新脚本也不准调用 `docker`。部署用的 `docker compose …` 命令写在 `docs/DOCKER_DEPLOYMENT.md`，由人在服务器上敲。
   - `.env.docker` 里有真实 Key 和数据库密码，本机用不上，生成在本机只会多一份泄露的可能。本机最多跑 `--check-sources`（只核对 PDF，不要 Key，不写文件）。
5. **不打印密钥。**照现有脚本的做法：
   - 只需要说明「配没配」时，打印布尔值（`probe_provider.py` 打印 `"configured": true/false`）；
   - 查泄露时只报文件路径，不报内容（`verify_release.py`）；
   - Key 不从命令行参数传，会留在 shell 历史里；用环境变量或隐藏输入（`configure_docker.py` 用 `getpass`）。
6. **结果写到 `artifacts/`。**
   - 现有脚本的报告、截图都放这里，它在 `.gitignore` 里，不会被提交。新脚本也写这里，别往仓库其他地方写。
   - `live-qa.json` 里有完整的模型回答，同样不能提交。
7. **路径从配置读，不假设目录结构。**
   - 找原始资料用 `SOURCE_ROOT`，找密钥文件用 `PROVIDER_CONFIG_FILE`（或者直接用 `Settings.load()`）。
   - 历史教训：`verify_release.py` 早期曾写死「原始资料和 `deepseek.txt` 在仓库上一级目录」，搬到 `E:\APP\XHAgent` 后会找不到文件；现已修复为优先读取环境变量和 `.env` 中的 `SOURCE_ROOT`、`PROVIDER_CONFIG_FILE`。新脚本照此处理。
8. **新脚本开头写说明。**Python 写 docstring（文件开头的说明字符串），其他语言写注释，讲清：
   - 用途；花不花钱、大概调几轮模型；读不读密钥；
   - 要什么前提（运行中的后端、本机 `knowledge/`、`SOURCE_ROOT`）；会写哪些文件。
   - 写完把它加进上面的表格。现有脚本大多有一行说明，`dev.ps1` 还没有，下次改它时补上。
9. **被测试引用的脚本保持能 import。**
   - `tests/test_deployment.py` 直接导入 `configure_docker.py` 的 `PUBLIC_SOURCES`、`SECRET_NAMES`、`env_literal`、`make_config`、`verify_pdfs`、`write_config`，还调用 `verify_release.main()`。改名要连测试一起改。
   - 入口放在 `if __name__ == "__main__":` 下面，被 import 时不能自己开跑。
