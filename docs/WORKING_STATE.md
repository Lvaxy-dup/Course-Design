# 精简工作摘要

更新：2026-09-12。用于继续工作时快速恢复状态，不代表已完成生产上线。

## 目标与边界

- 项目根目录：`E:/chat.lovexh.me/student-handbook`。
- 交付校园学生手册问答平台，采用Skill目录导航和原文读取，不使用向量RAG。
- React/TypeScript前端与FastAPI后端分离，界面参考旁边的agent项目和Claude设计资料。
- 用户明确禁止使用本地Docker。不要启动、检查或操作Docker。
- `Date/`、原PDF及参考`agent/`项目不修改。密钥仅后端读取，不打印、不放前端。
- 当前没有学校服务器信息、部署授权和目标同时提问人数，不能宣称公网已上线或生产并发达标。

## 已有功能

- 目录、原文、关键词三个只读工具，版本与来源白名单。
- 流式问答、引用与原文侧栏、表格、PDF、历史、重命名、删除、反馈、停止生成。
- 签名浏览器会话、CSRF、限流、生成任务上限。没有学校SSO或跨设备账号。
- 独立`.venv`与`requirements.lock`，前端`package-lock.json`，无容器部署说明。

## 本轮最新变更

- `server/limits.py`：共享限流使用Redis TIME，不再依赖应用节点墙上时钟。
- `server/db.py`：生成租约使用数据库时间；旧任务不能覆盖恢复后的消息或解除新任务锁。
- `server/app.py`：保存、释放和状态查询均有故障/超时处理；终止事件带`saved`；清理计数可观测。
- `server/config.py`：拒绝错误环境名及非正整数运行预算。
- 测试增加故障注入及两个独立SQLite客户端竞争测试。部署和验收文档已同步。

## 验证

- 独立环境65项测试通过。
- 最新本地压测：100并发读取500请求全部成功，约116.05请求/秒；64个并发生成请求中32完成、32繁忙响应，验证活跃任务上限32。
- 模拟模型压测，停止与断线清理通过；不代表真实供应商配额或生产集群能力。
- 本轮无付费模型调用。此前真实模型五类问题和完整浏览器流程通过。
- 原文件和知识产物哈希通过，交付物未检出用户提供的密钥。
- Redis Lua尚未在真实Redis执行；PostgreSQL仅编译检查，未进行真实集群测试。

## 紧接着的工作

1. 用户要求精简上下文，后续避免长日志和重复读取完整历史。
2. 最新后端修复已重启加载；本次启动日志PID14344，启动包装PID33868，前端上次PID34700。后续操作须重新核对身份，不直接使用旧PID。
3. ready与无模型浏览器回归已通过：资料/PDF、问候/删除、手机深色表格均正常，无页面错误。新记录在`artifacts/runtime-smoke/`，未覆盖此前真实模型验收。入口`http://127.0.0.1:5173/`，API端口8010。
4. 生产部署和生产压测等待用户提供目标服务器与并发指标；目标仍active，不能提前标完成或首轮标blocked。

## 常用命令

```powershell
./.venv/Scripts/python.exe -m unittest discover -s tests -q
./.venv/Scripts/python.exe scripts/load_test.py
./.venv/Scripts/python.exe scripts/verify_release.py
```

详细证据：`docs/ACCEPTANCE.md`、`docs/DEPLOYMENT.md`及`artifacts/`。不需要重复读取大型原始JSON。
