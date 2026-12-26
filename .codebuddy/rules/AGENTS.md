---
description: 管理 CodeBuddy 规则文件的加载条件和安全边界
enabled: true
alwaysApply: false
---

# 规则维护

只修改涉及的规则。保持单一职责，使用 UTF-8 Markdown、YAML 前置元数据和布尔型 enabled、alwaysApply。自动匹配的非全局规则应写清 description。
检查 core 通用边界、api 工具参数、mobile 客户端权限、demo 离线流程、quality 覆盖率、release 发布复核是否仍能按需组合。禁止加入自动批准、隐藏失败或跳过安全检查的指令。
