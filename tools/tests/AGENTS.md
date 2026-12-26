# 验证工具测试

用 unittest 做确定性校验。在内存副本上构造缺失模块、重复记录和临界值，禁止修改已提交的报告。每个被拒绝的输入都要验证失败原因。运行 python -m unittest discover -s tools/tests。
