# 运行环境与部署步骤

## 本地准备

### 首次演示

Windows 安装 Python 3.13、Node 22 与 Git，在仓库根目录运行 `./tools/demo.ps1`。脚本创建本项目虚拟环境，安装锁定依赖，初始化模拟知识库并运行快照测试，通过后启动本机开发服务。只准备依赖和样本时加 `-CheckOnly`。Web 地址为 http://127.0.0.1:5173 ，后端健康入口为 http://127.0.0.1:8010/api/health 。已有服务占用端口时脚本会提示冲突，不会停止其他项目。

生成器发现 backend/knowledge 已存在就拒绝覆盖。需要改用实际资料时，先在本机另存演示快照，再按原流程部署已授权快照。禁止将合成条款作为学校政策发布。离线 Android 版可独立启动，不依赖 Python 或 Web 服务。

### 手动安装

Windows 验证环境使用 Python 3.13、Node 22、JDK 21 与 Android SDK 36。后端建议 Python 3.11 以上，Web 使用 Node 20 以上。移动端最低 Android 11。以下 PowerShell 命令从仓库根目录执行。

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r backend/requirements-dev.txt
npm.cmd --prefix backend/frontend ci
npm.cmd --prefix backend/frontend run build
python tools/check_contract.py
Push-Location backend
if (!(Test-Path knowledge)) { ..\.venv\Scripts\python.exe -m scripts.demo_snapshot }
Pop-Location
```

仅运行后端可使用 backend/requirements.lock。公开版的 API、测试和评测可读取生成的虚构快照。正式服务需在本机准备授权材料，来源标识为 student_2026、competitions_2024 和 shuttle_20260907。执行 `python -m unittest tests.test_course_snapshot` 复核摘要与访问范围。完整 OCR 测试还需 SOURCE_ROOT 下的原件，缺少时会跳过相应用例。

## 无模型费用的演示

```powershell
Push-Location backend
..\.venv\Scripts\python.exe scripts/eval_suite.py
..\.venv\Scripts\python.exe -m unittest discover -s tests -v
Pop-Location
```

离线评测在临时 SQLite 库中模拟模型工具请求和手机回传，生成 backend/artifacts/eval-report.json。浏览器回归需先构建 Web 并在 backend/frontend 下执行 `npx playwright install chromium`，也可将 CHROMIUM_EXECUTABLE 指向本机 Chromium。随后在 backend 下执行 `..\.venv\Scripts\python.exe -m scripts.web_smoke`。脚本使用临时回环端口，结束时关闭服务。

## 交互运行

1. 复制 backend/.env.example 到 backend/.env，按实际服务配置 OPENAI_BASE_URL、AGENT_MODEL 和 OPENAI_API_KEY。密钥只填在本机文件中。未配置模型时可浏览目录，问答按钮不可用。
2. 从根目录执行 `./backend/scripts/dev.ps1`。脚本返回两个进程的 PID，日志在 backend/.runtime 下。浏览器打开 http://127.0.0.1:5173，检查 http://127.0.0.1:8010/api/health。开发代理把 /api 转给 8010。
3. 如需手动启动，在 backend 下执行 `..\.venv\Scripts\python.exe -m uvicorn server.app:create_app --factory --host 127.0.0.1 --port 8010`，另一个终端在 backend/frontend 执行 `npm.cmd run dev`。退出用 Ctrl+C，脚本启动的进程按其返回 PID 关闭。

## Android 聊天与校园工具

演示时直接安装调试 APK，打开“徐小海 Agent”即可使用本地聊天。无需启动开发服务。通过右上角“演示设置”进入在线助手时，先执行上文的后端配置，并连接 USB 调试，执行下方 adb reverse。系统返回键可以回到离线会话。

设置 COURSETABLE_JDK 为本机 JDK 21 安装目录，ANDROID_HOME 为 SDK 目录。首次构建需要获取 Gradle 和 SDK 依赖。运行以下命令。

```powershell
.\mobile\build.ps1 :core:jvmTest :app:testDebugUnitTest :app:assembleDebug
adb install -r mobile/app/build/outputs/apk/debug/app-debug.apk
# 仅在线助手需要端口转发
adb reverse tcp:8010 tcp:8010
```

调试包标识为 `me.lovexh.xhagent.course.debug`，使用本机调试签名。在线助手默认通过 USB 转发使用 http://127.0.0.1:8010。教务、充电、排名等服务的生产域名已替换为 .invalid 示例地址或关闭，演示无需填写真实账户。

## iOS 接入

在 macOS 准备 Xcode、XcodeGen 和 JDK 21，进入 mobile/iosApp 执行 `xcodegen generate`，用 Xcode 打开生成的 CourseTable.xcodeproj。选择 CourseTable 方案与模拟器。真机调试需自行在本机配置开发团队、应用组和签名，切勿提交证书。服务地址为占位符，iOS 未在本轮 Windows 环境下构建。

## 服务部署与回滚

从 backend 目录执行 [Docker 部署手册](../backend/docs/DOCKER_DEPLOYMENT.md) 中的配置验证、构建与启动步骤。示例域名换成自己的域名，准备外部 PDF、受限配置文件、HTTPS、PostgreSQL 和 Redis。生产环境启用安全 Cookie，所有工作进程共享会话密钥。部署后检查 /api/ready、目录和一轮手机等待恢复。备份数据库与当前知识清单，异常时恢复匹配版本，再重新检查历史引用。部署模板未在公网环境复验。
