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

### 场景 A：域名 HTTPS / 场景 B：裸 IP HTTP 测试机

| 配置 | 场景 A：域名 HTTPS | 场景 B：裸 IP HTTP 测试机 |
| --- | --- | --- |
| 用户访问入口 | `https://shixu.example.com` | `http://<服务器IP>:8088` |
| `COOKIE_SECURE` | `true` | `false`（HTTP 浏览器不会回传 Secure Cookie） |
| `CORS_ALLOWED_ORIGINS` | `https://shixu.example.com` | `http://<服务器IP>:8088`（含实际端口） |
| `WEB_BIND_ADDR` | `127.0.0.1` | `0.0.0.0` |
| `WEB_PORT` | `8088`（仅供宿主机反代访问） | `8088`（防火墙仅放行测试来源） |
| 宿主机入口 | Caddy 或 Nginx 监听 80/443 | 直接访问 Web 容器映射的 HTTP 端口 |
| `APP_ENV` | Compose 固定为 `production` | 同样固定为 `production` |
| `POSTGRES_PASSWORD` / `JWT_SECRET` | 必须替换为独立随机凭证 | 同样必须替换；不能沿用开发默认密钥 |
| `MAX_REQUEST_BODY_BYTES` | `2097152` | `2097152` |

Origin 只包含协议、主机和非默认端口，不能附路径或末尾 `/`。多个精确 Origin 用逗号分隔，禁止通配符。场景 B 仅用于受控联调，验收完切回场景 A。独立 App 使用相同公开入口调用 `/api/v1/*`；App 的刷新令牌放在 JSON Body，Web 使用 HttpOnly Cookie，两者创建独立会话。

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

任选一种宿主机反代：

- [Caddyfile 模板](../deploy/Caddyfile.example)：替换公开域名，复制至 `/etc/caddy/Caddyfile`。DNS 的 A/AAAA 记录需指向服务器并开放 TCP 80/443，Caddy 自动签发/续期证书、跳转 HTTPS 和转发 WebSocket。模板包含 `request_body { max_size 2MB }`；使用支持该指令的 Caddy 版本，先执行 `caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile` 再重载。
- [宿主机 Nginx 模板](../deploy/nginx-host.conf.example)：替换域名与已有证书路径，作为 `http {}` 内的配置加载（例如 `/etc/nginx/conf.d/shixu.conf`），先 `nginx -t` 再重载。模板包含 HTTP→HTTPS 301、2 MiB 请求体上限和 `/api/v1/ws` 升级头及 3600 秒读写超时。证书签发与续期由宿主机管理。

若宿主机前置 Nginx/Caddy 做 TLS 终结并转发至 `http://127.0.0.1:8088`，确保：
- 透传 `Host`、`X-Real-IP`、`X-Forwarded-For`、`X-Forwarded-Proto: https`；
- 对 `/api/v1/ws` 透传 `Upgrade` 与 `Connection: upgrade`，并设置读写超时 ≥ 3600s；
- 保持请求体上限 ≥ 2 MiB（匹配服务端 `MAX_REQUEST_BODY_BYTES=2097152`）。

Caddy 的 `2MB` 按十进制为 2,000,000 字节，模板按此限制会略严于 API/Nginx 的 2 MiB；若需允许完整 2 MiB 请求，把模板改为 `max_size 2MiB`（2,097,152 字节）。

## 4. 上线后冒烟验收

在仓库根目录使用 **Node.js 22+**，无需安装第三方脚本依赖。先检查部署文件，再构建发布；发布后从实际公开入口执行冒烟：

```bash
# 发版前：任一部署配置漂移均返回非 0；从其他目录启动脚本也能定位仓库
node scripts/verify-deploy-config.mjs

# 发版后，场景 A：完整检查 Nginx 静态资源、API、双端会话和 WS
node scripts/smoke-prod.mjs --base-url https://shixu.example.com --json

# 场景 B：同样执行完整检查（把占位 IP 替换为实际地址）
node scripts/smoke-prod.mjs --base-url http://<服务器IP>:8088 --json

# 直连 Go API：跳过整个 Nginx 静态/PWA/缓存阶段
node scripts/smoke-prod.mjs --base-url http://127.0.0.1:8080 --api-only

# Vite 开发同源代理：跳过整个 Nginx 阶段（无 /healthz 与生产缓存头）
node scripts/smoke-prod.mjs --base-url http://127.0.0.1:5173 --skip-static-headers

# 工具自身的失败路径、清理及配置漂移回归
node --test scripts/verify-deploy-config.test.mjs scripts/smoke-prod.test.mjs
```

`--base-url` 默认取 `SMOKE_BASE_URL`，未设置时为 `http://127.0.0.1:8088`，自动去掉末尾 `/`。传入的是公开 Origin，不要附加 `/api/v1`。脚本不跟随重定向、不跳过 TLS 证书校验，HTTP 请求超时 15 秒、WS 握手/事件等待超时 10 秒。目标 Origin 必须在 API 的 `CORS_ALLOWED_ORIGINS` 中；直连 API 或本机代理验收时，另行加入对应的精确 Origin。修改环境变量后重启 API。

六阶段依次验证：Nginx `/healthz`、SPA/PWA/字体缓存；数据库健康与匿名 401 Problem JSON；注册及 App Body/Web 空 Body Cookie 刷新与令牌轮换（HTTPS 强制 Secure）；WS Origin 放行 101/拒绝 403 与一次性票据连接；App 写入、WS 推送、Web 查询及周期复盘；最后关闭 WS、删除临时业务记录、分别登出两个会话。事件同时匹配用户、scope 和本次记录 ID，避免旧事件造成误通过。Node 原生 WebSocket 不支持自定义 Origin 请求头，因此脚本用原生 HTTP(S) 升级请求验证白名单，再用原生 WebSocket 收取实时事件。

每项输出 PASS/FAIL 和耗时，失败返回非 0，仍会尝试各项清理；清理失败也返回非 0。`--json` 在表格之后追加一行 JSON（最后一行，可通过 `tail -n 1` 归档），包含状态、逐项结果和清理错误，不包含密码或令牌。脚本注册 `smoke-<timestamp>-<rand>@example.com` 独立测试账号，在该账号内提交带 `metadata.synthetic=true` 的合成 `health_connect` 心率/HRV 样本，用于验证真实来源的接入契约，**不代表真实设备采集证据**。当前 API 无删除账号/生理样本接口，账号与其生理/精力历史会保留；日程按 API 软删除，目标/微任务/心境删除，会话吊销。生产验收账号应纳入测试数据保留策略。本机完整回归使用独立临时数据库，结束后删除整个数据库目录，不访问既有开发库。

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
