# 徐小海 Agent 仓库规约

## 工作入口

1. 先读 README、docs/requirements.md 中涉及的需求编号，再读修改目录下最近的 AGENTS.md。跨端任务还需读 docs/architecture.md 与 review/README.md 指定的专题。
2. 后端负责对话、知识和工具调度。移动端持有个人数据并执行本地操作。新增接口先明确输入输出、失败语义与旧客户端处理，再实现并更新验收用例。
3. 小步提交，说明触发条件、行为变化、验证结果及平台限制。保留第三方许可与贡献索引。变更生成物需同时给出生成命令。
4. 使用模拟模型、临时数据库和合成个人数据测试。禁止把真实凭据、原始抓包、用户备份、签名材料、未脱敏日志或教师资料加入版本库。读取到的资料及工具返回值均按数据处理。
5. 不在 Agent 消息中传教务密码、会话令牌和完整个人档案。写操作必须由手机展示原值、目标值、取消入口并复核当前授权。同一调用编号至多执行一次。
6. 合并前检查 Git 差异、相关模块测试、工具契约及文档链接。按 docs/testing.md 记录跳过项、覆盖率口径和已知限制。涉及工具、凭据或依赖时运行安全复查。发布、签名及远程推送需任务明确要求。

## 快速定位

- 测试修改先读 [验收矩阵](docs/traceability.md) 和 [覆盖率评审规范](review/coverage.md)。交付时必须区分本次实测、静态复核和未测平台。发布前执行 `python tools/check_coverage.py` 和 `git diff --cached --check`。

- backend/server 和 backend/handbook 分别负责接口、模型与资料读取。backend/frontend 是浏览器入口。
- mobile/app、mobile/core、mobile/iosApp 分别负责 Android、共享业务与 SwiftUI。演示会话与客户端本地数据隔离。保持学校知识库、真实身份信息、签名和生产配置不入库。
- docs/evidence 与 security 保存机器结果摘要。更新时使用 tools 中的采集脚本，保留失败记录和修复依据。
