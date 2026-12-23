# Web规约

React 组件只处理显示与交互，API 入口在 src/api.ts，流状态在 src/store.ts。

## 修改边界

新请求需忽略上轮延迟事件。引用按钮只绑定合法引用。表格局部滚动，保留键盘操作与错误提示。

## 验证

npm run build 后运行 scripts.web_smoke，检查 390 像素布局和深色模式。
