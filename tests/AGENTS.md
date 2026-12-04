# tests/：测试模块规约

> 全局规约见根目录 [`AGENTS.md`](../AGENTS.md)，评审时用的测试清单见 [`review/`](../review/README.md)。本文件只写在这个目录里干活要守的规矩。

## 这个目录有什么

| 文件 | 测什么 | 项数 |
|---|---|---|
| `fake_provider.py` | **假模型**：按固定剧本假装调工具、写回答。不联网、不花钱 | — |
| `test_server.py` | 接口、会话、CSRF、对话管理、SSE、手机回传、引用校验、限流、运维指标 | 53 |
| `test_handbook.py` | 知识库、表格解析、手册导入、目录查询、原文读取和关键词搜索 | 34 |
| `test_tools.py` | 注册表、参数校验、手机工具白名单、工具超时、手册适配、班车查询和 54 题评测集 Schema | 15 |
| `test_deployment.py` | 部署配置：Compose、Caddy、Dockerfile、密钥生成与发布自检脚本 | 14 |
| `test_generation_failures.py` | 出错时的收尾：生成中断、数据库租约释放 | 5 |

跑法（在仓库根目录）：

```bash
./.venv/Scripts/python.exe -m unittest discover -s tests -q
```

## 规约

1. **测试不花钱，不联网。**
   - 要用模型的地方一律用 `FakeProvider`，不准在测试里创建真实的 `ChatProvider`，也不读密钥。
   - 真实模型的验收放在 `scripts/live_qa.py`，那个花钱，跑之前要问用户。
2. **每个测试自己建临时环境，不碰真实数据。**
   - 数据库用 `tempfile.TemporaryDirectory()` 下的 SQLite（参照 `ServerTests.setUp`），不准连 `.runtime/` 或生产数据库。
   - 要写文件就写到临时目录。
3. **说清楚依赖了哪些不在仓库里的资料。**
   - `test_handbook.py` 要用原始资料：先读环境变量 `SOURCE_ROOT`，再读 `.env`。
   - `test_server.py` 要用本机生成的 `knowledge/`。换电脑先用 `python -m handbook build --source-root <原始资料目录>` 构建，或在环境变量、项目 `.env` 中设置 `SOURCE_ROOT`。
   - `test_tools.py` 的班车数据由测试临时生成。
   - 新测试尽量别再加这类依赖。实在要加，就写进上面的表格。
4. **扩展假模型，不改它的默认剧本。**
   - 默认剧本「查目录 → 读转专业 → 带引用回答」被很多测试用着，改了会牵连一片。
   - 要模拟新情况（调新工具、手机工具请求、出错），就给 `FakeProvider` 加一个默认关闭的开关参数，像现有的 `direct`、`empty`、`preface` 那样。
5. **新功能必须带测试，至少三种情况。**
   - 正常情况；参数不对；出错或超时。
   - 新工具还要测：模型拿到的工具列表里有它（看 `FakeProvider.last_tools`），结果能正确回到对话里。
   - 会改数据的操作，还要测用户拒绝（`user_declined`）。
6. **测试数据用编的。**仓库是公开的，课表、成绩、考试这类个人数据一律编造，不准用真实学生的信息。
7. **断言要说明行为，不只看状态码。**
   - 例如不只断言 `200`，还要断言返回内容里有什么、没有什么。
   - 安全相关的测试要断言「被拒绝」，比如读不到教师版、跨会话读不到别人的对话。
8. **提交前全部通过。**挂了的测试不准用 `skip` 绕过，除非在提交说明里写清原因，并且用户同意了。

## 命名

- 文件：`test_<被测模块>.py`。
- 类：按功能分组，例如 `ServerTests`、`InfrastructureTests`。
- 方法：`test_` 后面写清楚测的行为，不写 `test_1`。现有的好例子：`test_csrf_and_origin_required`、`test_small_talk_is_answered_by_the_model_without_tools`。
