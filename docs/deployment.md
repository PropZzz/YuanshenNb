# 时序智配 V2 生产部署手册

本文档说明如何通过 `docker-compose.prod.yml` 一键构建并部署 V2 全栈（PostgreSQL 16 + Go API + Web Nginx），并核验 HTTPS Cookie、WebSocket Origin 与静态资源缓存。

## 架构概览

```text
Browser / PWA
   │  HTTPS (宿主机 Caddy / Nginx / 云 LB 终结 TLS)
   ▼
web (Nginx 1.27, 容器端口 80 → 宿主机 127.0.0.1:8088)
   ├── /assets/*, /fonts/*   → 静态产物（immutable 1 年缓存 + gzip）
   ├── /index.html, /manifest.webmanifest → no-cache
   ├── /api/v1/ws            → 反向代理至 api:8080（Upgrade + 3600s 长连接）
   ├── /api/*                → 反向代理至 api:8080（同源保留 HttpOnly Refresh Cookie）
   └── /*                    → SPA try_files 回退至 /index.html
        │
        ▼
api (Go 1.24 / Chi / Huma, 端口 8080, APP_ENV=production)
        │  启动前由 migrate 一次性容器自动执行 goose up
        ▼
postgres (PostgreSQL 16-alpine, 仅容器内网访问)
```

## 1. 准备环境变量

在仓库根目录复制模板并替换所有敏感凭证：

```bash
cp .env.prod.example .env.prod
```

必填检查项：
- `POSTGRES_PASSWORD`：强随机数据库密码。
- `JWT_SECRET`：至少 32 字节的随机密钥（例如 `openssl rand -base64 48`），生产模式若使用开发默认值会拒绝启动。
- `CORS_ALLOWED_ORIGINS`：**必须精确等于浏览器访问的公开 Origin**（如 `https://shixu.example.com`，无末尾斜杠）。服务端 CORS 与 `/api/v1/ws` WebSocket 握手均按此白名单校验 `Origin`。
- `COOKIE_SECURE`：HTTPS 线上环境必须为 `true`；仅纯 HTTP 测试机临时验证时可设为 `false`。
- `WEB_BIND_ADDR` / `WEB_PORT`：若前置宿主机 TLS 反代（推荐），保持 `127.0.0.1:8088`；若直接对外开放 HTTP 端口，可改为 `0.0.0.0`。

## 2. 构建与启动

```bash
docker compose --env-file .env.prod -f docker-compose.prod.yml up -d --build
```

启动顺序由 Compose 健康检查自动编排：
1. `postgres` 就绪（`pg_isready`）；
2. `migrate` 容器执行 `goose -dir /app/migrations postgres "$DATABASE_URL" up` 后退出；
3. `api` 启动并通过 `/api/v1/health` 探针；
4. `web` Nginx 启动并监听 `${WEB_BIND_ADDR}:${WEB_PORT}`。

## 3. 宿主机 HTTPS 反代要点（Caddy / Nginx）

若宿主机前置 Nginx/Caddy 做 TLS 终结并转发至 `http://127.0.0.1:8088`，确保：
- 透传 `Host`、`X-Real-IP`、`X-Forwarded-For`、`X-Forwarded-Proto: https`；
- 对 `/api/v1/ws` 透传 `Upgrade` 与 `Connection: upgrade`，并设置读写超时 ≥ 3600s；
- 保持请求体上限 ≥ 2 MiB（匹配服务端 `MAX_REQUEST_BODY_BYTES=2097152`）。

## 4. 上线后冒烟验收

```bash
# 1. Nginx 容器健康检查
curl -fsS http://127.0.0.1:8088/healthz

# 2. 同源反代 API 与数据库连通性
curl -fsS http://127.0.0.1:8088/api/v1/health

# 3. 核验 PWA 清单与 WOFF2 长缓存响应头
curl -fsSI http://127.0.0.1:8088/manifest.webmanifest
curl -fsSI http://127.0.0.1:8088/fonts/11e1d80f42f9.woff2
```

浏览器验收：
1. 打开 `/login`：确认玻璃拟态认证浮层与「以游客身份预览」正常，未登录时不触发后端受保护请求；
2. 点击「以游客身份预览」：确认全站只读浏览且无真实 API/WS 请求；
3. 注册/登录正式账号：确认 Refresh Token Cookie 带 `HttpOnly`（HTTPS 下含 `Secure`），顶栏显示「实时同步已连接」，刷新页面会话不丢失。

## 5. 常用运维命令

```bash
# 查看各服务状态与健康检查
docker compose --env-file .env.prod -f docker-compose.prod.yml ps

# 查看 API / Web 日志
docker compose --env-file .env.prod -f docker-compose.prod.yml logs -f api web

# 备份 PostgreSQL 数据
docker compose --env-file .env.prod -f docker-compose.prod.yml exec -T postgres \
  pg_dump -U "${POSTGRES_USER:-shixu}" "${POSTGRES_DB:-shixu_v2}" > shixu_backup.sql
```

> **部署边界**：当前 WebSocket 事件广播位于单 `api` 实例进程内，生产请按单 `api` 副本部署；多副本横向扩展前需接入共享发布/订阅通道。
