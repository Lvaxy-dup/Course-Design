# 徐小海 Agent 协作入口

从仓库根目录打开。通用边界见 [根规约](AGENTS.md)，专题按 [评审索引](review/README.md) 选择。执行前定位最近的模块规约。工具协议改动从 `python tools/check_contract.py` 开始，桌面与移动端依赖分别见 [部署说明](docs/deployment.md)。

[项目规则目录](.codebuddy/rules/) 中 core 常驻，api、mobile、quality 由任务描述触发，release 在发布检查时手动引用。修改聊天入口或模拟工具时，加载 [演示规则](.codebuddy/rules/demo.md) 并按 [演示技能](skills/course-demo/SKILL.md) 验收。
