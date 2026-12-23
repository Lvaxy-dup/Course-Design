# iOS 客户端规约

SwiftUI 负责展示和系统权限，SharedCore 处理课程与工具数据，HandbookChat.swift 管理流状态。

## 修改边界

避免在界面层保存登录凭据。工具权限与确认行为应和共享契约对齐。保留通知权限拒绝分支。

## 验证

macOS 下检查 Xcode 工程、模拟器构建与 UI 测试，Windows 环境只报告源码检查。
