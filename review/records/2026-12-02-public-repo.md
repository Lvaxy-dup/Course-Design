# 评审记录：仓库公开前的隐私检查

- 日期：2026-12-02
- 评审对象：整个仓库，包括原有 5 个提交的全部 git 历史；推送到公开仓库 https://github.com/Lvaxy-dup/Course-Design 之前
- 依据：[`security-privacy.md`](../security-privacy.md) 第 1、2 节
- 评审人：AI 初审（Claude Code，Claude Opus 5.5），本人终审
- 说明：这次检查发生在评审规范成文之前，是按清单补写的记录。它也是 `security-privacy.md` 第 2 节几条的来源。

## 怎么查的

| 查什么 | 方法 | 结果 |
|---|---|---|
| 密钥 | 在全部历史的改动里搜 `sk-…`、`api_key=`、私钥头、`password=` | 没有。`.env` 和密钥文件从没进过 git |
| IP 地址 | 在全部历史里搜 IPv4 | 只有 `127.0.0.1`、Docker 内部网段 `172.30.84.x`、文档专用地址 `203.0.113.9`，没有服务器 IP |
| 邮箱、手机号 | 在全部历史里搜 | 只有提交作者邮箱 |
| 删过的文件 | 对比历史里出现过的文件和现在的文件 | 没有删过的文件 |
| 学校资料 | 看 `knowledge/` 的内容 | 发现问题 1 |
| 第三方素材 | 看 `frontend/public/` | 发现问题 2 |

## 发现的问题

| # | 级别 | 问题 | 处理 |
|---|---|---|---|
| 1 | 严重 | `knowledge/` 有整理好的手册全文，含只发给教师的制度（如《教学事故认定和处理办法》）。`catalog.json`、`tables.json` 等汇总文件里也混着教师版内容。5 个旧提交里都有 | 改写历史，从每个提交里删掉 `knowledge/`；`.gitignore` 加上 `/knowledge/`，以后本机生成 |
| 2 | 严重 | 7 个 Anthropic Serif 字体文件授权不明，公开就等于在分发它们。5 个旧提交里都有 | 改写历史删掉；CSS 改用系统字体 |
| 3 | 建议 | 提交作者邮箱公开可见 | 本人决定保留，不改 |
| 4 | 一般 | 别人 clone 下来没有 `knowledge/`，`tests/test_server.py` 跑不过 | 不处理：课程评审看文档，不在本机运行项目。已写进 `tests/AGENTS.md` |

## 改写历史的做法

1. 先备份：`git bundle create artifacts/XHAgent-before-rewrite-20261202.bundle --all`。
2. 在临时副本里执行 `git filter-branch --index-filter 'git rm -r --cached --ignore-unmatch -q knowledge frontend/public/fonts/anthropic-serif' -- main`。
3. 主仓库用 `git reset` 指到新历史，工作目录的文件不动。
4. 验证：新的 `main` 历史里 `knowledge/` 和字体文件都是 0 个；83 项单元测试通过；前端能构建，打包结果里没有字体文件。

## 结论

问题 1、2 改完后通过，可以公开。

遗留：原来的 GitHub 仓库 `Lvaxy-dup/-` 里还是没改写过的完整历史，要确认它是私有的（本人负责）。
