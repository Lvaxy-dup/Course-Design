# 评审记录：第 5 阶段工程化与课设文档交付收口

- 日期：2026-12-04
- 评审对象：
  - 代码与脚本：`server/agent.py`、`server/app.py`（`/api/metrics` 工具与花费统计）、`scripts/eval_suite.py`（54 题评测集）、`scripts/verify_release.py`（`.env` 路径修复）及对应单测（共 121 项）
  - 工程配置与课设文档：`.claude/settings.json`、`.claude/commands/review.md`、`docs/REQUIREMENTS.md`、`docs/ARCHITECTURE.md`、`docs/TEST_REPORT.md`、`README.md`、`AGENTS.md`、`scripts/AGENTS.md`、`tests/AGENTS.md`、`docs/XHAGENT_PLAN.md`
- 依据：[`security-privacy.md`](../security-privacy.md)、[`docs.md`](../docs.md)、[`code.md`](../code.md)、[`testing.md`](../testing.md)、[`api-compat.md`](../api-compat.md)
- 评审人：AI 审查与核对（Antigravity），本人终审待确认

## 检查结果

| 清单维度 | 核查内容 | 结果 |
|---|---|---|
| 安全与隐私 | 检查新增文档、配置与脚本是否包含密钥、真实 IP、学号姓名或学校教师版原文；检查 `.claude/settings.json` 是否拦截 `deepseek.txt` 与 `.env` | 通过。示例课表与成绩均为编造占位符；`/api/metrics` 仅统计次数与 Token，不记录对话内容 |
| 文档与代码一致性 | 逐一核对 `REQUIREMENTS.md`、`ARCHITECTURE.md`、`TEST_REPORT.md`、`README.md` 中引用的相对链接、类名（`ToolRegistry`、`ToolSpec`、`AgentTurn`、`HandbookAgent`）、数据库表名（`conversations`、`messages`、`pending_tool_turns`）及单测数量（`53+34+15+14+5=121`） | 通过。全部文件、字段与测试计数同源码一致 |
| 遗留问题核销 | 核查 `2026-12-02-module-rules.md` 第 13 条（`verify_release.py` 路径写死上一级目录） | 已修复并由 `test_release_scan_uses_dotenv_source_and_provider_paths` 单测覆盖 |
| 付费脚本防护 | 检查 `scripts/eval_suite.py` 默认行为与远程地址保护 | 通过。默认完全离线免费；`--live` 指向非本机地址默认拒绝（退出码 2） |

## 发现的问题

| # | 级别 | 问题 | 处理 |
|---|---|---|---|
| 1 | 建议 | Windows 工具编辑部分 Markdown 文件时可能混入 CRLF 换行符，Git 提示将转为 LF | 已由仓库 `.gitattributes`（`* text=auto eol=lf`）统一规范，提交前归一化为 LF 即可 |

## 结论

通过。第 0 至第 5 阶段全部代码、离线评测集与软件工程课程设计文档交付物已齐备，工作区留待用户本人终审后决定分阶段或统一提交。
