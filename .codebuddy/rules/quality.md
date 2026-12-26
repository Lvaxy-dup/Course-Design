---
description: 新增测试、修改 Web 客户端、处理安全发现与分析覆盖率时读取
alwaysApply: false
enabled: true
---
# 验收

涉及采集器时加载 review/coverage.md。要求 Android、共享核心、Web、Python 分别超过 50%，不复用部分设备运行记录。运行 python tools/check_coverage.py 并执行 tools/tests 下的边界测试。合成快照只在缺少目录时初始化。

按 docs/testing.md 选择复现命令。核对输入、可见结果、数据库副作用与授权。Web 改动验证窄屏及键盘操作。覆盖率报告列出测量模块、分子、分母和未测平台。安全结果仅保留类别与脱敏定位。
