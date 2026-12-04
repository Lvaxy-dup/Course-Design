请作为独立的审查会话（不替原实现辩护），严格按照本仓库 `review/README.md` 的流程对当前改动执行代码与文档评审：

1. 先阅读 `AGENTS.md` 与 `review/README.md`，用 `git status -sb` 和 `git diff`（以及 `git diff --cached`）查看全部待审改动。
2. 必查 `review/security-privacy.md`（确认无密钥、`.env`、`knowledge/`、未授权字体或真实个人信息入库）与 `review/docs.md`（确认提到的文件、函数、命令、测试数量真实一致，链接有效）。
3. 按改动范围核查 `review/code.md`、`review/testing.md`、`review/api-compat.md`（老版徐小助 App 向后兼容）、`review/ai-tools.md`、`review/commit.md`。
4. 运行免费离线验证（禁止运行任何调用真实大模型花钱的命令，禁止操作 Docker）：
   - `./.venv/Scripts/python.exe -m unittest discover -s tests -q`
   - `./.venv/Scripts/python.exe scripts/eval_suite.py`
   - 在 `frontend/` 目录运行 `npm run build`
5. 按 `review/README.md` 规定的「严重 / 一般 / 建议」三级格式输出问题表与评审结论，必要时写入 `review/records/YYYY-MM-DD-<主题>.md`。未经用户明确指示，不要自行执行 `git commit` 或 `git push`。
