# 评审记录：编写模块规约时发现的问题

- 日期：2026-12-02
- 评审对象：编写各目录 `AGENTS.md` 时通读的全部代码和文档：`server/`、`handbook/`、`frontend/`、`scripts/`、`deploy/`，以及 App 仓库 `E:\APP\CourseTableApp-20261128` 的对话客户端（只读）
- 依据：[`code.md`](../code.md)、[`api-compat.md`](../api-compat.md)、[`security-privacy.md`](../security-privacy.md)、[`docs.md`](../docs.md)
- 评审人：AI 初审（Claude Code，Claude Opus 5.5）；本人终审

## 怎么做的

- 4 个 AI 子代理并行，各负责一个目录：通读代码后写模块规约，**每句话都要在代码里核对过**，读代码时发现的问题只报告、不修。
- 主会话逐份审阅这些规约，抽查关键说法：Cookie 名、401 / 404 / 409 状态码、心跳、CSP 策略、App 不带 `Origin` 头等，都和代码对得上。
- 写规约等于把每个模块从头读一遍，所以顺带发现了下面这些问题。

## 本次已改（都是文档）

| # | 级别 | 问题 | 处理 |
|---|---|---|---|
| 1 | 严重 | README 示例 `--knowledge knowledge-review` 会生成一个**没被 git 忽略**、含教师版资料的目录，照做就可能把它提交上去 | 示例改成输出到 `artifacts/`；`handbook/AGENTS.md` 写明临时输出只放 `artifacts/` |
| 2 | 一般 | 多处文档写「用 `python -m handbook build` 生成」，但不带参数时它去仓库上一级目录找资料、不读 `SOURCE_ROOT`，在本机会直接报错 | README、`.gitignore` 注释、`tests/AGENTS.md`、`docs/DEPLOYMENT.md` 都补上 `--source-root` |
| 3 | 一般 | `docs/DEPLOYMENT.md` 说 `npm run test:e2e` 只有加 `--live` 才花钱。实际上不加参数，发「你好！」那一步也会调真实模型 | 改正 |
| 4 | 一般 | 根目录 `AGENTS.md` 只把 `live_qa.py` 标成花钱，漏了 `probe_provider.py` 和 `browser_test.cjs` | 补上 |
| 5 | 建议 | `docs/DOCKER_DEPLOYMENT.md` 引用的提交号 `f183028` 是改写历史之前的编号 | 加注新编号 `775dda9` |
| 6 | 建议 | 根目录 `AGENTS.md` 只写了 Docker 部署，没提备选的 systemd + Nginx | 补上 |
| 7 | 一般 | 接口兼容清单漏了两条 App 约束：App 不带 `Origin` 头；App 对已有字段的类型是写死的 | 补进 [`api-compat.md`](../api-compat.md) |
| 8 | 建议 | 安全清单说「出错只记异常类型」，但 `server/app.py` 的 `Generation failed` 记了完整堆栈 | 在清单里写明这是已知例外 |

## 待处理（代码问题，排进后续阶段）

第 1 阶段已处理 #10、#11、#12、#14、#15、#17、#18，验证结果见[第 1 阶段检查记录](2026-12-04-stage-1.md)。第 2 阶段已处理 #9，见[第 2 阶段检查记录](2026-12-04-stage-2.md)。第 5 阶段已处理 #13，见[第 5 阶段检查记录](2026-12-04-stage-5-delivery.md)。

| # | 级别 | 问题 | 计划 |
|---|---|---|---|
| 9 | 一般 | 计划第 4 节说手机工具那一轮的流以「等待手机」结束。但网页和 App 没收到 `done` 都会当成连接中断 | **第 2 阶段定稿协议时**写明：这一轮也要发 `done`，并带上「等待手机」状态 |
| 10 | 一般 | `tool_end` 的 `title` 取自模型给的 `query`，模型传的不是字符串时，`title` 也不是字符串，老 App 可能解析失败（没有实测） | 第 1 阶段改 `agent.py` 时转成字符串，并补测试 |
| 11 | 一般 | `server/app.py` 的 `produce` 会把任何 `ValueError` 的原文显示给用户，深层库抛出的英文内部信息也会露出去 | 第 1 阶段：只显示自己定义的错误类型 |
| 12 | 一般 | `handbook/__main__.py` 的 `--source-root` 不读 `SOURCE_ROOT`，和后端、测试的做法不一致 | 第 1 阶段：改成先读 `SOURCE_ROOT` |
| 13 | 一般 | `scripts/verify_release.py` 写死「原始资料和密钥文件在仓库上一级」，搬到 XHAgent 后会报错，查密钥泄露也查不到真正的密钥 | 第 5 阶段发布前修好；修好之前不能拿它当发布检查 |
| 14 | 一般 | 网页的界面文字还停在「学生手册」时期：标题、首页、「手册助手」 | 第 1 阶段改提示词时一起改，同步改浏览器测试 |
| 15 | 一般 | 首页推荐问题「周末文昌校区的班车几点发车？」用的是已过期的班车表 | 第 1 阶段换掉 |
| 16 | 一般 | `frontend/public/` 的 4 张图（学院院徽，三份学校资料的首页截图，班车那张印着学校服务电话）没记录来源和许可 | **要本人决定**，见计划第 8 节 |
| 17 | 建议 | `HandbookTools.call` 把 `KeyError` 一律报成「知识文件缺失」，代码 bug 会被误报 | 第 1 阶段接入注册表时处理 |
| 18 | 建议 | `source_id` 和 `section_id` 对不上时，`list_catalog` 报错，`search_text` 却悄悄返回空 | 第 1 阶段统一 |
| 19 | 建议 | `browser_test.cjs` 不加参数也调真实模型，违反「花钱的部分默认关着」 | 待定 |
| 20 | 建议 | 想看页面上的回答效果只能花钱，没有用假模型启动的开发模式 | 待定，可考虑加 |
| 21 | 建议 | `Builder.write` 不删上次构建留下、这次已不再生成的文件 | 待定 |
| 22 | 建议 | `session_days`、`max_history_chars`、`max_context_chars` 不能用环境变量改 | 待定 |
| 23 | 建议 | `style.css` 里约 20 处颜色写死，没用变量 | 待定，改界面时顺手改 |
| 24 | 建议 | `Library.tsx` 写死了 3 份资料的封面，浏览器测试也断言正好 3 张 | 加资料来源时一起改 |

## 结论

文档问题已改完，可以提交。代码问题本次不动：这次只写规约、不改代码，免得一次改动混进太多东西。它们已经排进对应阶段，到时候按 [`code.md`](../code.md)、[`testing.md`](../testing.md) 修复并补测试。

本次的收获：**写规约本身就是一次全面的代码审查**。要求「每句话都在代码里核对」，逼着 AI 把每个模块真正读了一遍。
