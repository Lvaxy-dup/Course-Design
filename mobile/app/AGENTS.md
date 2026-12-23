# Android 客户端规约

Compose 页面通过状态层接收查询结果。手机工具在 assistant 目录，确认与授权界面在 ui/assistant。

## 修改边界

读取前及回传前检查权限。调课与提醒确认后重新校验冲突。停止生成时关闭卡片并拒绝迟到结果。

## 验证

运行 AssistantRoundTripTest，检查 110 秒确认超时、拒绝、无保存回执及中断。
