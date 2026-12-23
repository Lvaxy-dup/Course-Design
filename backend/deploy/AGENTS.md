# 部署模板规约

Compose 从 backend 启动。Caddy 对外提供 HTTPS 并代理 SSE。数据库和 Redis 仅在内部网络通信。

## 修改边界

部署者自行配置域名、模型、凭据和原始资料挂载。禁止将密钥写入 Dockerfile 或构建参数。

## 验证

首次发布前校验代理、CSRF、备份恢复和并发限制。
