# 独立 App 共享后端联调指南

独立 App 与本仓库 Web 共用 `services/server` Go 服务端；App 不需要依赖本仓库 `apps/android` 的代码。REST 的唯一传输契约是 [`contracts/openapi.json`](../contracts/openapi.json)，应从该文件生成客户端类型。本文说明运行语义，字段最终以当前契约及服务端实现为准；示例是联调数据，不代表真实穿戴测量或生产验收结果。

相关实现：[`api/contracts.go`](../services/server/internal/api/contracts.go)、[`api/planning.go`](../services/server/internal/api/planning.go)、[`api/review.go`](../services/server/internal/api/review.go)、[`api/routes.go`](../services/server/internal/api/routes.go)、[`api/ws.go`](../services/server/internal/api/ws.go)。后端契约更新后，重新获取 OpenAPI 并生成 App 类型，不要复制 Web 私有类型。

## 1. 地址、时间与认证

- 本地 API：`http://localhost:8080/api/v1`；Android 模拟器访问宿主机可使用 `http://10.0.2.2:8080/api/v1`。真机需使用能访问的服务地址。正式环境使用 HTTPS / WSS。
- 除健康检查、注册、登录、刷新外，本文 REST 操作均需 `Authorization: Bearer <accessToken>`；Cookie 本身不能替代受保护 REST 路由的 Bearer 鉴权。
- 起止时刻采用 RFC 3339，App 统一发送 UTC `Z` 时间戳；数据库使用 `TIMESTAMPTZ`。`YYYY-MM-DD` 是用户时区中的日历日期，不能当成 UTC 零点。
- 注册可传 IANA `timezone`，默认 `Asia/Shanghai`；后续可用 `PATCH /auth/me` 更新。显示时间按用户时区转换，禁止通过 UI 高度反推业务时长。

### App JSON 与 Web Cookie 可同时使用

`POST /auth/register`、`POST /auth/login`、`POST /auth/refresh` 均在 JSON 返回 `accessToken`、`refreshToken`、`expiresInSeconds`、`user`，同时写入 `rc_refresh_token` Cookie。App 从 JSON 读取并安全保存令牌；Web 使用浏览器托管的 `HttpOnly; SameSite=Lax; Path=/api/v1/auth` Cookie（`Secure` 由 `COOKIE_SECURE` 控制），并以内存态 Bearer 访问业务接口。

```http
POST /api/v1/auth/login
Content-Type: application/json

{"email":"app-smoke@example.test","password":"change-this-password","deviceName":"Independent App"}
```

App 刷新不要求旧 Access Token；JSON `refreshToken` 应显式发送。刷新成功后原子替换本地的两个 Token。

```http
POST /api/v1/auth/refresh
Content-Type: application/json

{"refreshToken":"<current-refresh-token>","deviceName":"Independent App"}
```

App 注销仍需要有效 Bearer，并在 JSON 传当前 Refresh Token；成功返回 `204`，客户端清除本地会话。

```http
POST /api/v1/auth/logout
Authorization: Bearer <accessToken>
Content-Type: application/json

{"refreshToken":"<current-refresh-token>"}
```

刷新与注销都优先取非空 `body.refreshToken`，为空或省略时回退到 Cookie；App 和 Web 分别登录会创建不同 `family_id`，各自保存自己的会话即可。默认 Access Token 为 15 分钟、Refresh Token 为 14 天，运行环境可修改，客户端以响应 `expiresInSeconds` 为准。

每次刷新立即撤销旧 Refresh Token，并在同一族签发新 Token。再次提交已撤销的 Token 会返回 `401 TOKEN_REUSE_DETECTED`，并吊销该用户的整族 Refresh Token。App 必须将并发 401 合并为一次刷新，排队请求待刷新成功后再重试；不可并发刷新或盲目重放旧 Token。若刷新请求的响应在网络中丢失，重试旧 Token 可能触发整族吊销，需重新登录。明确收到 `500` 不能当成密码错误；不要清除会话或循环刷新。

当前注销仅按当前用户与令牌摘要撤销对应 Refresh Token；令牌不存在也可返回 `204`，不会撤销其他用户令牌，也不会立刻使已签发的无状态 Access Token 失效。刷新失败的 `INVALID_REFRESH_TOKEN` / `TOKEN_REUSE_DETECTED` 则应结束该本地会话。

实现依据：[`apiadapter/auth.go`](../services/server/internal/apiadapter/auth.go)、[`auth/service.go`](../services/server/internal/auth/service.go)、[`config/config.go`](../services/server/internal/config/config.go)。

### 活跃登录会话审计与远程撤销

两个接口均需 Bearer，复用现有 `refresh_tokens`，无需新增迁移。它们只查询或修改当前登录用户的会话族，不接受客户端指定 `userId`。

| 方法与路径（前缀 `/api/v1`） | operationId | 响应 |
| --- | --- | --- |
| `GET /auth/sessions` | `listAuthSessions` | `200 {items: AuthSessionDTO[]}`；无活跃会话时 `items: []` |
| `DELETE /auth/sessions/{familyId}` | `revokeAuthSession` | 成功 `204`；不存在或属于其他用户时 `404 application/problem+json` |

`AuthSessionDTO` 仅含 `familyId`、`deviceName`、`createdAt`、`lastRefreshedAt`、`expiresAt`、`current`。每个未吊销且未过期的会话族返回一条：`createdAt` 为该族最早签发时间，`lastRefreshedAt` 为最近签发时间，设备名与过期时间取当前活跃令牌。三个时间字段均为 RFC 3339。响应绝不包含原始 Refresh Token、Token 摘要或密码哈希；设备名是登录 / 刷新时的客户端描述，不能用作设备身份或在线证明。

GET 可选携带浏览器的 `rc_refresh_token` Cookie；只有摘要匹配当前用户活跃令牌时，该族才标记 `current: true`。独立 App 仅发送 Bearer 时可全部为 `false`，仍会得到完整活跃列表。不要为了标记当前会话在查询参数或日志里传令牌。

DELETE 按 `family_id` 与当前 `user_id` 共同约束，撤销该族全部历史及当前 Refresh Token；与刷新并发时使用同一用户锁。被撤销设备后续刷新返回 `401`，需重新登录。已经签发的无状态 Access Token 仍可使用到自身过期，所以远程撤销不代表立即终止所有在途请求。Web 对非当前会话二次确认后撤销并重新读取列表；游客审计返回本地“当前演示会话”，写操作在本地返回 `403 GUEST_PREVIEW_READONLY`，无真实网络请求。

### Web 周报与账户数据副本的范围

周报读取用户时区最近 7 个本地自然日的 `review/summary`，缺失精力快照保留空缺。个人页另外读取近 7 天日程，按各本地日期与日程相交的分钟数绘制每日计划点图；未安排日期不补点，重叠日程分别计入，不能当作实际专注时长。它与复盘接口按相交日程完整时长统计的周期汇总口径不同。账户副本另外读取 `auth/me`、`auth/preferences`、`energy/profile`、最近 62 个本地自然日的日程（含取消项，分窗读取以适应夏令时）、全部目标、全部微任务（含归档）及全部心境分页。任何读取失败都不下载部分文件；账户切换时停止导出。

副本不是事务快照，仅含近 7 天实际专注汇总，不含专注片段原始明细、更早的日程、完整救援快照、原始生理样本、登录会话、其他用户数据或浏览器偏好 / 草稿，且移除密码哈希与身份令牌。游客导出显式标记 `demo: true`。App 如实现类似导出，应保留这些范围说明，并完整遍历心境 `nextCursor`，不能把单页上限当成全部历史。

## 2. 穿戴样本批量上报

`POST /biometrics/samples/batch` 接收 `samples`，每批 **1–500** 条。本路由请求体限额为 **2 MiB（2,097,152 字节）**，外层 `MAX_REQUEST_BODY_BYTES` 默认同为 2 MiB，调小后会进一步收紧；请将序列化 JSON 的字节数保持低于限额。500 条不代表一定低于字节上限，尤其应限制 `metadata` 大小。

```json
{
  "samples": [
    {
      "sourceType": "health_connect",
      "metricType": "hrv_rmssd",
      "recordedAt": "2026-12-04T01:00:00Z",
      "numericValue": 48.5,
      "unit": "ms",
      "externalId": "hc:record-uid:hrv_rmssd:1796346000",
      "metadata": {"deviceModel": "integration-test"}
    }
  ]
}
```

真实采集只使用 `health_connect` 或 `ble_gatt`。契约也接受 `replay_demo`，它只用于明确标注的测试回放，不能伪装成真穿戴。专用 `POST /biometrics/replay-seed` 可传 `scenario: well_rested | sleep_deprived | high_stress` 与可选本地 `day`，生成的样本同样标为 `replay_demo`。

| `metricType`（完整枚举） | `unit` | 服务端当前值域 / 区间要求 |
| --- | --- | --- |
| `heart_rate` | `bpm` | `30 <= numericValue <= 220` |
| `resting_hr` | `bpm` | `30 <= numericValue <= 220` |
| `hrv_rmssd` | `ms` | `0 < numericValue <= 250` |
| `sleep_session` | `minutes` | `0 < numericValue <= 1440`；必须有 `endAt > recordedAt` |
| `sleep_stage` | `minutes` | 同上；另需顶层 `sleepStage: deep | rem | light | awake` |
| `active_calories` | `kcal` | `0 <= numericValue <= 20000` |

所有样本必需 `sourceType`、`metricType`、`recordedAt`、有限数值 `numericValue`、`unit`、非空且非全空白的 `externalId`；任意已传 `endAt` 不得早于 `recordedAt`。`metadata` 是可选 JSON 对象，不替代强类型 `sleepStage`。

### 离线队列与去重

服务端实际强制的是非空 `externalId`，并按 **`(user_id, source_type, metric_type, external_id)`** 唯一去重；不解析 ID 前缀，不强制某种字符串格式，也不校验 BLE 60 秒对齐。同一键重传执行 `DO NOTHING`，不会用新值覆盖旧样本。

为使跨进程、离线重试仍是同一条样本，建议入队前固定以下确定性格式；不要每次重试生成新 UUID：

| 来源 | App 建议格式 |
| --- | --- |
| Health Connect 单条记录 | 原始 `Record.metadata.id` |
| 一条 Health Connect 记录拆成多点 / 多分期 | `hc:{recordUid}:{subType}:{recordedAtEpochSec}`；必要时加入稳定的片段序号，确保同一指标内子点不碰撞 |
| BLE 分钟聚合 | `ble:{deviceHash}:{metricType}:{windowStartEpochSec}`；窗口建议 60 秒，设备标识先做稳定哈希 |
| 显式回放 | `replay:{scenario}:{day}:{metricType}:{idx}` |

整个批次先校验再在事务中入库；某一点非法时整批拒绝，不部分落库。结构性错误通常为 `422 VALIDATION_FAILED`；单位、值域或睡眠区间错误为 `422 INVALID_BIOMETRIC_SAMPLE`，`errors[].location` 可定位首个坏点，例如 `body.samples[1].numericValue`。将坏点隔离修复后再提交其余数据，不要无限重试同一非法批次。

成功响应含 `acceptedCount`、`deduplicatedCount`、完整 `latestEnergy`。服务端会在同一事务中自动重算并持久化**用户本地今日**精力，提交后向该用户连接广播 `energy.updated`（有过载建议时另发 `energy.overload_alert`）；补传旧样本不等于自动为每个历史日期补快照。完全重复的批次也会重算今日快照，因此重复请求可能产生新的精力事件，不能把事件条数当成新增样本数。

UI 按返回的 `dataFreshness: live_wearable | recent_wearable | replay_demo | baseline_only` 展示来源边界。`GET /energy/today` 的 `diagnostics.primarySource` 可含回放来源；识别“独立 App 真实同步”应使用下节 `review/summary.wearable` 的真实来源字段。

实现依据：[`biometrics/service.go`](../services/server/internal/biometrics/service.go)、[`apiadapter/personal.go`](../services/server/internal/apiadapter/personal.go)、[`0001_init.sql`](../services/server/migrations/0001_init.sql)。

## 3. 日程跨端同步与弱网重试

`GET /schedule/items?from=<RFC3339>&to=<RFC3339>` 使用半开查询窗 `[from,to)`，返回与其相交的日程；`to > from`，实际时长最多 `62 × 24h`，默认不含取消项。它与复盘接口的“最多 62 个本地自然日”限制不同。

创建 / 更新日程传 `startAt`、`endAt`，**不传 `durationMinutes`**；响应的整型 `durationMinutes` 由数据库按 `max(1, floor((endAt-startAt)/60秒))` 生成。会议推荐、救援紧急任务的输入仍各有契约声明的 `durationMinutes`。建议 App 的日程编辑以整分钟为边界。

```json
{
  "title": "App 联调检查",
  "category": "routine",
  "cognitiveLoad": "low",
  "flexibility": "flexible",
  "startAt": "2026-12-04T02:00:00Z",
  "endAt": "2026-12-04T02:30:00Z"
}
```

日程 `category` 为 `deep_work | meeting | recovery | routine | urgent`，`cognitiveLoad` 为 `high | medium | low`，`flexibility` 为 `hard_locked | flexible | focus_shield`，`status` 为 `planned | in_progress | completed | cancelled`。`endAt <= startAt` 返回 `422 INVALID_TIME_RANGE`；默认不允许与已有未取消的锁定日程 / 会议重叠。团队关联会议应通过会议回执 / 取消接口管理，直接改时间或取消会返回 `409 MEETING_MANAGED_BY_PROPOSAL`。

### 可选 `presentation` 的兼容行为

`presentation` 是已存在的 JSONB 显示元数据，不参与排程算法，也不替代 `category`。旧 App 不支持时可以省略：

- 创建时省略：服务端存 `{}`，正常创建。
- `PATCH /schedule/items/{id}` 省略：保留该日程已有 `presentation`，因此不会抹掉 Web 保存的属性与目标关联。
- 提供对象：**整体替换**，并非按子字段合并；传 `{}` 明确清空显示属性与目标关联。契约未声明 `presentation: null`，不要用 `null` 清除。
- 可选子字段：`attributeTag` 为 `review | collaboration | coding | research | routine | study | homework | exam | meeting | project | recovery`；`goalId` 最长 128 字符，`goalTitle` 最长 240 字符，两者必须同时非空或同时为空。它们是用户选定目标的显示引用，不是服务器新增的目标业务实体。

清除 `deadlineAt` 则使用契约支持的 `deadlineAt: null` 或 `clearDeadline: true`，与 `presentation` 的语义不同。

### `Idempotency-Key` 只在两个写路由生效

| 支持路由 | 去重作用域 | 重传行为 |
| --- | --- | --- |
| `POST /schedule/rescue/apply` | 当前用户 + Key | 返回已存救援快照与其 `after_items`，不再次应用 |
| `POST /workspaces/{id}/meetings/confirm` | 工作区 + 组织者 + Key | 返回已存提案及关联日程计数，不再次创建 |

在第一次发送前生成并持久化一个随机操作 Key；同一操作超时 / 临时 5xx 重试时保持 **相同 Key 和相同请求内容**，采用有上限的退避。新操作必须使用新 Key。当前服务端不比较请求内容指纹，也没有文档化的 Key 自动过期规则；复用旧 Key 发送不同内容可能直接拿到旧结果，不能将它视作冲突检查。

样本批次使用 `externalId` 去重，不使用该 Header；普通 `POST /schedule/items`、救援撤销、其他写路由也不支持该 Header 的通用防重保证。创建日程等请求若结果未知，应先重新读取状态并与本地待办核对，不能仅加 Header 后盲重传。救援 `409 STALE_BASELINE_VERSION` 必须重新获取预演并由用户确认；不要重试过期的方案。即使幂等写未重复落库，HTTP 层仍可能再次广播通知，收到事件后按状态刷新。

实现依据：[`schedule/service.go`](../services/server/internal/schedule/service.go)、[`schedule/rescue.go`](../services/server/internal/schedule/rescue.go)、[`workspace/service.go`](../services/server/internal/workspace/service.go)。

## 4. 周期复盘与真实同步摘要

`GET /review/summary`（`operationId: getReviewSummary`）是 Bearer 保护的只读汇总。`from`、`to` 均必填且为合法 `YYYY-MM-DD`，含首尾两天，要求 `from <= to`，**闭区间最多 62 个自然日**；无效输入返回 `422`，未登录返回 `401`。

```http
GET /api/v1/review/summary?from=2026-12-01&to=2026-12-07
Authorization: Bearer <accessToken>
```

响应结构示例：

```json
{
  "from": "2026-12-01",
  "to": "2026-12-07",
  "timezone": "Asia/Shanghai",
  "schedule": {
    "totalItems": 3,
    "completedItems": 2,
    "pendingItems": 1,
    "cancelledItems": 1,
    "completionRate": 0.6666666666666666,
    "totalPlannedMinutes": 120,
    "completedPlannedMinutes": 90,
    "byCategory": [
      {"category":"deep_work","itemCount":2,"completedCount":1,"plannedMinutes":90},
      {"category":"routine","itemCount":1,"completedCount":1,"plannedMinutes":30}
    ]
  },
  "energy": {
    "daily": [
      {"localDay":"2026-12-01","score":66,"tier":"steady","dataFreshness":"recent_wearable","computedAt":"2026-12-01T12:00:00Z"},
      {"localDay":"2026-12-04","score":74,"tier":"steady","dataFreshness":"live_wearable","computedAt":"2026-12-04T01:00:00Z"}
    ],
    "recordedDays": 2,
    "averageScore": 70,
    "peakDay": {"localDay":"2026-12-04","score":74,"tier":"steady","dataFreshness":"live_wearable","computedAt":"2026-12-04T01:00:00Z"},
    "lowestDay": {"localDay":"2026-12-01","score":66,"tier":"steady","dataFreshness":"recent_wearable","computedAt":"2026-12-01T12:00:00Z"}
  },
  "rescue": {
    "totalCount": 2,
    "appliedCount": 1,
    "revertedCount": 1,
    "byReason": {"urgent_task":1,"team_meeting_overload":0,"wearable_fatigue":1},
    "byStrategy": {"protect_deadline":1,"protect_recovery":1,"minimize_changes":0}
  },
  "wearable": {
    "latestWearableSyncAt": "2026-12-04T01:00:00Z",
    "latestWearableRecordedAt": "2026-12-04T00:59:30Z",
    "latestReplaySeedAt": "2026-12-03T02:00:00Z",
    "primaryWearableSource": "ble_gatt",
    "periodSampleCounts": {"health_connect":24,"ble_gatt":60,"replay_demo":6}
  }
}
```

### 日期边界、缺失值与统计口径

- 服务端读取账号 `users.timezone`（缺失 / 无效时回退 `Asia/Shanghai`），将 `[from 本地00:00, to后一天本地00:00)` 转成精确 UTC 查询窗；DST 日可能为 23 / 25 小时，App 不要固定加减 24 小时来构造本地日边界。响应 `timezone` 是本次实际解释日期的时区。
- `schedule` 按日程与该窗口相交统计，跨边界只计一次。`totalItems` 不含 `cancelled`，`pendingItems` 是 `planned + in_progress`；`completionRate = completedItems / totalItems`，是 **0..1 占比**，显示百分比时乘 100。`totalPlannedMinutes` / `completedPlannedMinutes` 使用相交日程的**完整**时长，不按窗口边界裁剪；`byCategory` 不含取消项，仅返回存在的类别，按 category 排序。
- `energy.daily` 按已存 `local_day` 过滤、日期升序，每天只取 `computed_at` 最新快照；接口不重算精力，不补造缺失日，也不为缺失日补 0。`recordedDays` 是有快照的天数，不是已连接穿戴天数；`averageScore` 是这些日分数的算术均值。保留每点的 `baseline_only` / `replay_demo` 等来源标记，不能把数据库已有快照一概称为真实穿戴实测。
- `peakDay` / `lowestDay` 返回完整每日点对象；分数相同取最早日期。没有任何快照时 `daily: []`、`recordedDays: 0`，`averageScore`、`peakDay`、`lowestDay` 均为显式 `null`。没有非取消日程时 `completionRate: null`，不是 `0`；空类别数组为 `[]`。
- `rescue` 按快照的 `local_day` 汇总周期内**全部**快照，不受最近历史接口的分页条数影响。`appliedCount` / `revertedCount` 是快照当前状态计数；原因和策略分布包含这两种状态，不是 WS 事件数量。

### 全历史同步状态与周期样本数必须区分

| 字段 | 当前语义 |
| --- | --- |
| `wearable.latestWearableSyncAt` | 全历史真实 `health_connect` / `ble_gatt` 样本 `MAX(created_at)`：服务器最近收到真穿戴样本的时间，不是设备在线状态 |
| `wearable.latestWearableRecordedAt` | 全历史真实样本 `MAX(recorded_at)`：最近采样时刻，与最近入库时刻可能不同 |
| `wearable.primaryWearableSource` | 真穿戴样本按 `created_at DESC, recorded_at DESC, id DESC` 的首条来源；无真穿戴为 `none`，不会是 `replay_demo` |
| `wearable.latestReplaySeedAt` | 全历史 `replay_demo` 样本 `MAX(created_at)`；包括批量接口上报的回放，并非只统计 `replay-seed` 调用 |
| `wearable.periodSampleCounts` | 仅统计 `recorded_at` 落入所选 UTC 半开窗的各来源样本；不是按入库时刻统计 |

上述三个最新时间字段在各自无记录时均显式返回 `null`。即使所选周期计数均为 0，全历史最近时间仍可能非空；重复样本去重不会修改既有 `created_at`，也不会把 `latestWearableSyncAt` 当作“本次请求成功时间”更新。回放不得覆盖真实同步时间或来源。

实现依据：[`api/review.go`](../services/server/internal/api/review.go)、[`review/service.go`](../services/server/internal/review/service.go)。

## 5. RFC 9457 错误处理

业务错误使用 `Content-Type: application/problem+json`，按 `status` 与机器可读 `code` 处理，不解析英文 `detail` 文本。`errors` 可省略；存在时每项含 `message` 和可选 `location`、`value`。

```json
{
  "type": "https://shixu.app/errors/INVALID_BIOMETRIC_SAMPLE",
  "title": "Unprocessable Entity",
  "status": 422,
  "detail": "sample contains invalid units, intervals or physiological values",
  "code": "INVALID_BIOMETRIC_SAMPLE",
  "errors": [{"location":"body.samples[0].numericValue","message":"HRV must be greater than 0 and no more than 250 ms"}]
}
```

下表列出当前错误字典与 Handler 映射中和联调相关的码；不是每个接口都会返回全部错误。

| HTTP | `code` | App 处理 |
| --- | --- | --- |
| 400 | `BAD_REQUEST` | 修复无效 JSON / 请求编码 |
| 401 | `UNAUTHORIZED` | Bearer 缺失 / 无效；合并刷新，失败后重新登录 |
| 401 | `INVALID_CREDENTIALS` | 登录凭据错误，提示用户修正 |
| 401 | `INVALID_REFRESH_TOKEN`, `TOKEN_REUSE_DETECTED` | 令牌无效 / 过期，或重放已吊销整族；结束本地会话 |
| 401 | `INVALID_WS_TICKET` | 票据缺失、过期或已用，获取新票据再握手 |
| 403 | `FORBIDDEN` | WS 的非空 Origin 不在允许列表 |
| 403 | `FORBIDDEN_NOT_WORKSPACE_MEMBER`, `FORBIDDEN_INSUFFICIENT_ROLE`, `FORBIDDEN_NOT_MEETING_PARTICIPANT` | 更新团队成员 / 权限状态；不能靠重试绕过 |
| 404 | `NOT_FOUND`, `INVITE_CODE_NOT_FOUND`, `MEETING_PROPOSAL_NOT_FOUND` | 刷新资源或检查 ID / 邀请码；个人日程与救援快照缺失目前映射 `NOT_FOUND` |
| 409 | `EMAIL_ALREADY_EXISTS`, `ALREADY_WORKSPACE_MEMBER` | 使用已有账号 / 团队状态 |
| 409 | `CONFLICT_SCHEDULE_OVERLAP`, `CONFLICT_MEMBER_BUSY` | 重新读取时间窗并选择其他时间 |
| 409 | `MEETING_MANAGED_BY_PROPOSAL`, `MEETING_ALREADY_CANCELLED` | 使用会议专用接口或接受已取消状态 |
| 409 | `STALE_BASELINE_VERSION`, `CONFLICT` | 重新预演救援；后者也用于不可行方案 |
| 409 | `ALREADY_REVERTED`, `SNAPSHOT_RESTORE_CONFLICT` | 接受已撤销状态，或刷新后提示冲突，不强行覆盖 |
| 413 | `INTERNAL_SERVER_ERROR`（当前通用映射） | 按 HTTP 413 识别请求体超限，缩小批次；不要因该 `code` 原样重试 |
| 422 | `VALIDATION_FAILED` | 修复缺失字段、枚举、格式及 `presentation` 等校验问题 |
| 422 | `INVALID_TIME_RANGE`, `RANGE_TOO_LARGE`, `DEADLINE_IN_PAST` | 修正起止日期 / 时刻、缩小窗口或更新截止时间 |
| 422 | `INVALID_BIOMETRIC_SAMPLE`, `INVALID_WORK_HOURS`, `PARTICIPANT_NOT_IN_WORKSPACE` | 按位置隔离坏样本，或修正工作窗 / 成员集合 |
| 500 | `INTERNAL_SERVER_ERROR` | 服务内部 / 数据库失败；保留请求上下文，按对应操作的重试规则处理 |
| 503 | `SERVICE_UNAVAILABLE` | 健康检查数据库不可用；等待服务恢复 |

完整 `ErrorCode` 组件还声明 `METHOD_NOT_ALLOWED`、`TOO_MANY_REQUESTS`、`SNAPSHOT_NOT_FOUND` 等通用 / 预留码；这不代表当前已实现全局限流，或保证所有未知 URL、HTTP 方法及基础设施错误都经过业务 Handler。不要仅因枚举存在就实现特定业务假设。上限字节数也不应依赖某个未声明的专用错误码，客户端主动拆批。

实现依据：[`api/errors.go`](../services/server/internal/api/errors.go)、[`apiadapter/auth.go`](../services/server/internal/apiadapter/auth.go)、[`apiadapter/personal.go`](../services/server/internal/apiadapter/personal.go)、[`apiadapter/workspace.go`](../services/server/internal/apiadapter/workspace.go)。

## 6. WebSocket 实时同步

1. 用 Bearer 调用 `POST /auth/ws-ticket`，取得 `{ "ticket": "...", "expiresAt": "...Z" }`；默认有效 **30 秒**（部署可配置 `WS_TICKET_TTL`）。
2. 立即连接 `wss://<host>/api/v1/ws?ticket=<URL编码后的ticket>`；本地 HTTP 对应 `ws://`。票据在数据库中原子删除消费，**一次性**，握手失败也不要复用。
3. 原生 App 不发送 `Origin` 时允许握手；若主动发送，必须精确匹配 `CORS_ALLOWED_ORIGINS`，否则 `403 FORBIDDEN`。这是 Origin 规则，不免除票据验证；不要把 Access Token 放入连接 URL。
4. 服务端每 **30 秒**发 Ping 控制帧；App 的 WS 库应在 **10 秒内回相同 payload 的 Pong 控制帧**。不是发送 JSON 字符串 `"pong"`。当前服务端读取上限为每条客户端消息 4096 字节，下行写超时 5 秒。
5. 每个连接发送队列仅 **32 条**；满时直接丢弃新事件，不补发、不保留游标。当前 Hub 是进程内分发，不能假设不同 API 实例间有事件总线。连接成功 / 重连后必须通过 REST 全量刷新所需状态，前台恢复也应刷新；不要用 WS 事件还原唯一账本。

统一外层信封（版本当前为 1）：

```json
{
  "version": 1,
  "eventId": "11111111-1111-4111-8111-111111111111",
  "type": "energy.updated",
  "occurredAt": "2026-12-04T01:00:01Z",
  "payload": {
    "userId": "22222222-2222-4222-8222-222222222222",
    "localDay": "2026-12-04",
    "score": 70,
    "tier": "steady",
    "dataFreshness": "live_wearable",
    "computedAt": "2026-12-04T01:00:00Z"
  }
}
```

以下为 **8 类**下行 `payload` 的精确字段结构；`?` 表示字段可省略，`UUID[]` 是数组。所有时刻均为 RFC 3339 UTC，日期为 `YYYY-MM-DD`。

| `type` / OpenAPI 组件 | `payload` 字段 |
| --- | --- |
| `energy.updated` / `WsEnergyUpdatedPayload` | `{ userId: UUID, localDay: date, score: int, tier: EnergyTier, dataFreshness: DataFreshness, computedAt: timestamp }` |
| `energy.overload_alert` / `WsEnergyOverloadAlertPayload` | `{ userId: UUID, localDay: date, triggerReason: RescueTriggerReason, severity: "warning"\|"critical", currentScore: int, tier: EnergyTier, message: string, recommendedStrategy: RescueStrategy }` |
| `schedule.updated` / `WsScheduleUpdatedPayload` | `{ userId: UUID, baselineLocalDay: date, baselineVersion: string, reason: ScheduleUpdateReason, affectedFrom: timestamp, affectedTo: timestamp, itemIds: UUID[] }` |
| `workspace.meeting_confirmed` / `WsWorkspaceMeetingConfirmedPayload` | `{ workspaceId: UUID, proposalId: UUID, organizerId: UUID, title: string, cognitiveLoad: "high"\|"medium"\|"low", startAt: timestamp, endAt: timestamp, participantIds: UUID[] }` |
| `workspace.meeting_cancelled` / `WsWorkspaceMeetingCancelledPayload` | `{ workspaceId: UUID, proposalId: UUID, cancelledByUserId: UUID, title: string, startAt: timestamp, endAt: timestamp, reason?: string }` |
| `workspace.meeting_responded` / `WsWorkspaceMeetingRespondedPayload` | `{ workspaceId: UUID, proposalId: UUID, userId: UUID, displayName: string, responseStatus: "accepted"\|"declined", respondedAt: timestamp }` |
| `workspace.availability_changed` / `WsAvailabilityChangedPayload` | `{ workspaceId: UUID, userId: UUID, reason: AvailabilityChangeReason, affectedFrom?: timestamp, affectedTo?: timestamp }` |
| `planning.updated` / `WsPlanningUpdatedPayload` | `{ userId: UUID, scope: PlanningUpdateScope, action: PlanningUpdateAction, itemIds: UUID[] }` |

- `EnergyTier`: `peak | steady | strained | depleted`；`DataFreshness` 见第 2 节。
- `RescueTriggerReason`: `urgent_task | team_meeting_overload | wearable_fatigue`；`RescueStrategy`: `protect_deadline | protect_recovery | minimize_changes`。
- `ScheduleUpdateReason`: `item_created | item_updated | item_cancelled | rescue_applied | rescue_reverted | team_meeting_synced`。
- `AvailabilityChangeReason` 契约为 `schedule_changed | privacy_changed | energy_tier_changed`；当前发射点使用前两种，客户端仍应接受契约中的全部值。
- `PlanningUpdateScope`: `goals | microtasks | mood`；`PlanningUpdateAction`: `created | updated | deleted | batch_created`。

`planning.updated` 在目标创建 / 更新 / 删除、微任务创建 / 批量创建 / 更新 / 删除、心境创建 / 删除、专注片段首次写入、工作台偏好实际变更的数据库提交成功后发送；批量创建必须等整个事务提交后仅发送一次，`itemIds` 包含该批全部新微任务 ID。失败与事务回滚不发送。投递范围严格限定为操作用户自己的全部在线连接，团队成员不会收到。

App 收到后先核对当前会话及 `payload.userId`，再按 `scope` 局部重拉 REST：`goals` 刷新目标与微任务（目标改名 / 删除会影响关联目标显示），`microtasks` 仅刷新微任务，`mood` 仅刷新心境列表及其统计；`focus` 刷新专注历史及复盘（含目标投入）；`preferences` 刷新当前账户偏好。`itemIds` 是受影响记录的 ID，删除事件也携带被删除 ID；事件不携带目标标题或心境正文。Web 采用同样的静默失效策略，不为规划事件额外弹 Toast。断线重连后仍需刷新这些个人域，不能只依赖在线事件。

收到 `energy.updated` 后刷新今日精力及当前复盘；`schedule.updated` 后刷新日程、救援历史、复盘；会议相关事件后刷新相关团队会议、可用性及个人日程；可用性事件刷新对应团队投影。未知事件类型 / 版本应安全忽略并回到 REST 刷新。没有专用 `review.updated` 事件。

实现依据：[`api/ws.go`](../services/server/internal/api/ws.go)、[`realtime/hub.go`](../services/server/internal/realtime/hub.go)、[`apiadapter/personal.go`](../services/server/internal/apiadapter/personal.go)、[`apiadapter/workspace.go`](../services/server/internal/apiadapter/workspace.go)、[`apiadapter/planning.go`](../services/server/internal/apiadapter/planning.go)。

## 7. 本地联调冒烟

以下是待联调团队执行的步骤，不是生产环境验证报告。只在专用联调账号 / 测试数据库写样本；不要将演示数据上传到真实用户账号。

### 启动方式（二选一）

**已有本地 8080 服务：** 按 [`services/server/README.md`](../services/server/README.md) 设置 `DATABASE_URL` 等进程环境变量，确保对目标库按序应用 `0001` 至 `0004` 迁移后，在 `services/server` 执行 `go run ./cmd/api`。服务不会自动读取 `.env`、建表或清理数据；不要在已有业务库重建表。

**使用仓库现有 Compose：** 在仓库根目录为本次终端设置下列环境变量，再运行现有文件；不需要修改部署文件。以下是只绑定本机的 HTTP 联调配置，真实 HTTPS 环境保持安全 Cookie 配置并使用自己的密钥。

```powershell
$env:POSTGRES_PASSWORD = 'replace-with-local-test-db-password'
$env:JWT_SECRET = 'replace-with-a-local-test-secret-at-least-32-bytes'
$env:CORS_ALLOWED_ORIGINS = 'http://127.0.0.1:8088'
$env:COOKIE_SECURE = 'false'
docker compose -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.prod.yml ps
```

现有 Compose 的 API 8080 只在容器网络内，宿主机通过 Web 反向代理 `http://127.0.0.1:8088/api/v1` 访问（默认 `WEB_BIND_ADDR=127.0.0.1`、`WEB_PORT=8088`）；不要假设已映射宿主机 8080。

### curl 检查链路

以下使用 Bash / Git Bash、`curl` 与 `jq`。将 `BASE` 设为上面实际启动的地址，日期按账号时区选择；变量中的 Token 仅用于当前终端，不提交到仓库。

```bash
BASE=http://localhost:8080/api/v1
# Compose 方式改为：BASE=http://127.0.0.1:8088/api/v1
curl -fsS "$BASE/health" | jq .

EMAIL="app-smoke-$(date +%s)@example.test"
AUTH=$(jq -n --arg email "$EMAIL" \
  '{email:$email,displayName:"App smoke",password:"local-smoke-password",timezone:"Asia/Shanghai",deviceName:"Independent App smoke"}' |
  curl -fsS "$BASE/auth/register" -H 'Content-Type: application/json' --data-binary @-)
ACCESS=$(printf '%s' "$AUTH" | jq -r .accessToken)
REFRESH=$(printf '%s' "$AUTH" | jq -r .refreshToken)
curl -fsS "$BASE/auth/me" -H "Authorization: Bearer $ACCESS" | jq .

# 先让 App WS 客户端用这个一次性 ticket 建立连接，再执行后续样本写入。
curl -fsS -X POST "$BASE/auth/ws-ticket" -H "Authorization: Bearer $ACCESS" | jq .

STAMP=$(date -u +%Y-%m-%dT%H:%M:%SZ)
BATCH=$(jq -n --arg t "$STAMP" \
  '{samples:[{sourceType:"ble_gatt",metricType:"heart_rate",recordedAt:$t,numericValue:68,unit:"bpm",externalId:("smoke:"+$t)}]}')
printf '%s' "$BATCH" | curl -fsS "$BASE/biometrics/samples/batch" \
  -H "Authorization: Bearer $ACCESS" -H 'Content-Type: application/json' --data-binary @- | jq .
# 原样再发一次：首次 acceptedCount=1；第二次 acceptedCount=0、deduplicatedCount=1。
printf '%s' "$BATCH" | curl -fsS "$BASE/biometrics/samples/batch" \
  -H "Authorization: Bearer $ACCESS" -H 'Content-Type: application/json' --data-binary @- | jq .

DAY=$(TZ=Asia/Shanghai date +%Y-%m-%d)
curl -fsS "$BASE/energy/today?day=$DAY" -H "Authorization: Bearer $ACCESS" | jq .
curl -fsS "$BASE/review/summary?from=$DAY&to=$DAY" -H "Authorization: Bearer $ACCESS" | jq .

# 单次串行刷新：将返回的新令牌同时替换，后续只使用新令牌。
AUTH=$(jq -n --arg r "$REFRESH" '{refreshToken:$r,deviceName:"Independent App smoke"}' |
  curl -fsS "$BASE/auth/refresh" -H 'Content-Type: application/json' --data-binary @-)
ACCESS=$(printf '%s' "$AUTH" | jq -r .accessToken)
REFRESH=$(printf '%s' "$AUTH" | jq -r .refreshToken)
printf '%s' "$(jq -n --arg r "$REFRESH" '{refreshToken:$r}')" |
  curl -sS -i "$BASE/auth/logout" -H "Authorization: Bearer $ACCESS" \
    -H 'Content-Type: application/json' --data-binary @-
```

验收时还应逐项检查：

- 健康检查为 `ok: true`、`dbStatus: up`；无 Bearer 读取复盘返回 `401` Problem Details。
- 样本响应有完整 `latestEnergy`，同账号 Web 收到 `energy.updated` 并刷新；真实样本来源计数与回放计数分开。上述 `68 bpm` 仅是显式联调样本，不能据此声称设备已接入。
- App 创建日程后 Web 可读取；Web 给日程设置 `presentation` 后 App PATCH 仅改 `notes`，再次查询仍保留 `presentation`。
- 同日重复快照在复盘中仅一条；无快照日期缺席；空周期的均值 / 完成率是 `null`。超 62 个自然日或反向日期返回 `422`。
- 使用专用测试账号显式回放后，`latestReplaySeedAt` 改变，真穿戴 `latestWearableSyncAt` 与 `primaryWearableSource` 不被回放污染。
- 同一 WS ticket 第二次握手失败；断线重新取票、重连并全量刷新。确认原生客户端能响应 Ping 控制帧。
- 仅在可丢弃的会话测试 Refresh Token 旧值重放，确认 `TOKEN_REUSE_DETECTED` 后新值也不能再刷新；不要在日常账号重复此破坏性会话测试。

## 8. 目标、微任务与主观心境跨端持久化

这些接口均需 Bearer 登录，按当前账户隔离，Web 与独立 App 读取同一份 PostgreSQL 记录。先通过迁移工具应用 [`0004_personal_planning_and_mood.sql`](../services/server/migrations/0004_personal_planning_and_mood.sql)，再更新 API 与生成客户端类型。接口不会自动拆解目标、智能排期或创建日程。

| 方法与路径（前缀 `/api/v1`） | operationId | 请求与响应 |
| --- | --- | --- |
| `GET /goals` | `listGoals` | `{items: GoalDTO[]}`，按 `createdAt` 倒序 |
| `POST /goals` | `createGoal` | `CreateGoalRequest` → `201 GoalDTO` |
| `PATCH /goals/{id}` | `updateGoal` | `UpdateGoalRequest` → 更新后的 `GoalDTO` |
| `DELETE /goals/{id}` | `deleteGoal` | `204`；关联微任务保留，`goalId` 置 `null` |
| `GET /microtasks` | `listMicrotasks` | `includeArchived` 默认 `true`；`{items: MicrotaskDTO[]}`，按 `createdAt` 倒序 |
| `POST /microtasks` | `createMicrotask` | `CreateMicrotaskRequest` → `201 MicrotaskDTO` |
| `POST /microtasks/batch` | `createMicrotasksBatch` | `{items: CreateMicrotaskRequest[]}`，1–100 条；`201 {items: MicrotaskDTO[]}`，单事务全成或全回滚 |
| `PATCH /microtasks/{id}` | `updateMicrotask` | `UpdateMicrotaskRequest` → 更新后的 `MicrotaskDTO` |
| `DELETE /microtasks/{id}` | `deleteMicrotask` | `204` |
| `GET /mood/entries` | `listMoodEntries` | 可选 `from` / `to` 为 RFC 3339，含两端；`limit` 默认 100、范围 1–500；可选不透明 `cursor`；按 `(recordedAt, id)` 倒序返回 `{items: MoodEntryDTO[], nextCursor?: string}` |
| `POST /mood/entries` | `createMoodEntry` | `CreateMoodEntryRequest` → `201 MoodEntryDTO` |
| `DELETE /mood/entries/{id}` | `deleteMoodEntry` | `204` |

共享枚举：`Priority = P0 | P1 | P2 | P3`；`CognitiveLoad = low | medium | high`；`Emotion = Serene | Focused | Fatigued | Anxious | Exhausted`；`MoodEntryKind = checkin | breathing`。

心境分页首次省略 `cursor`，收到 `nextCursor` 后原样传入下一次请求，直到响应不再包含它；整次遍历保持 `from`、`to`、`limit` 不变。游标按时间与 ID 共同定位，因此同一时刻超过 500 条也不会因时间相等而漏页；非法游标返回 `422`。分页不是事务快照，遍历期间的并发增删可能需要重新读取；不要解析或自行拼接游标。

目标创建必填 `title`，其余字段为 `description`（默认空）、`deadline`（可空 `YYYY-MM-DD`）、`priority`（默认 `P1`）、`steps`（默认空）。标题去除首尾空白后为 1–240 字符，说明最多 4000 字符。步骤最多 100 个，每项为 `{id, title, completed}`；`id` 1–128 字符且同一目标内唯一，步骤标题 1–240 字符。PATCH 省略字段保持原值，`deadline: null` 清空日期，传 `steps` 完整替换步骤数组，勾选里程碑时保留其他步骤。

微任务创建必填 `title`，可选 `description`、`goalId`、`durationMinutes`（默认 15，整数 1–1440）、`priority`（默认 `P1`）、`cognitiveLoad`（默认 `medium`）、`tags`（默认空）、`completed` / `archived`（默认 `false`）。标题与说明限制同目标。标签最多 20 个、单个最多 40 字符，服务端去除空白并去重。`goalId` 必须属于当前账户；不存在或不属于当前账户的目标返回 `422 VALIDATION_FAILED`，不能引用其他账户的目标。PATCH `goalId: null` 解除关联，省略保留原值。`completedAt` 由服务端在首次完成时设置；重复设为已完成保留时间，恢复未完成时清空，不接收客户端伪造时间。

心境创建必填 `emotion`，可选 `note`（最多 1000 字符）、`kind`（默认 `checkin`）、`recordedAt`（默认服务端当前时间；导入旧记录时可保留原始时间）。`recordedAt`、`createdAt`、`updatedAt` 均按 UTC RFC 3339 传输；`deadline` 是日历日期，不做时区转换。对象 ID 由服务端生成，响应带 `userId`；账户身份始终取认证上下文，不能由请求体指定。

**主观心境独立云端保存，不作为生理测量或调度算法输入。** 打卡、呼吸完成记录的写入与删除均不修改 `biometric_samples`、精力推理分数或日程；界面应说明仅本人可见。呼吸练习需计时完成且用户确认后才创建完成记录。

无效枚举、空白标题、超长备注、非法日期 / 范围或超过 100 条批量请求返回 `422 application/problem+json`；跨账户更新 / 删除返回 `404`，未登录返回 `401`。每次成功写入后重新拉取对应集合；在线设备可按第 6 节的 `planning.updated` scope 刷新，断线重连或回到前台仍须重新读取。新建 POST 没有通用幂等键保证，遇到响应丢失先重新查询确认，避免盲目重复提交。

Web 对旧本机记录仅展示导入提示，用户明确确认后才上传。确认所有条目保存成功后清理该域旧数据，保留编辑器草稿与其他域；部分失败保留原始记录并记录已确认的导入进度；响应结果未知时保留待核对状态，避免盲目重复上传。旧目标 / 微任务的创建和完成时间由服务端重新维护；心境导入保留原始 recordedAt。游客只读取本地固定演示样本，所有写操作在本地返回 `403 GUEST_PREVIEW_READONLY`，不发送真实网络请求。

## 9. 实际专注片段、工作台偏好与浏览器提醒

应用 [0005_focus_sessions_and_preferences.sql](../services/server/migrations/0005_focus_sessions_and_preferences.sql)，完整迁移为 `0001`–`0005`。以下接口均需 Bearer，用户身份只取认证上下文。

| 方法与路径（前缀 `/api/v1`） | operationId | 请求与响应 |
| --- | --- | --- |
| `GET /focus/sessions` | `listFocusSessions` | 可选 RFC 3339 `from` / `to`，按 `startedAt` 半开区间 `[from,to)` 过滤；`limit` 默认 100，1–500；`{items: FocusSessionDTO[]}`，按开始时间 / ID 倒序 |
| `POST /focus/sessions` | `recordFocusSession` | `RecordFocusSessionRequest`，可选 `Idempotency-Key`；`201 FocusSessionDTO` |
| `GET /auth/preferences` | `getUserPreferences` | `200 UserPreferencesDTO`；未保存时返回安全默认值，`updatedAt: null` |
| `PUT /auth/preferences` | `updateUserPreferences` | 全量 `UpdateUserPreferencesRequest`；`200 UserPreferencesDTO`，UPSERT 当前用户 |

专注写入示例（不包含请求用户 ID）：

```http
POST /api/v1/focus/sessions
Authorization: Bearer <accessToken>
Idempotency-Key: 20261205-app-focus-9b77
Content-Type: application/json

{"title":"阅读方法章节","mode":"countdown","scheduleItemId":null,"goalId":null,"startedAt":"2026-12-05T01:00:00Z","endedAt":"2026-12-05T01:25:00Z","durationSeconds":1500,"completedTask":false}
```

`title` 去除首尾空白后为 1–240 字符；`mode` 为 `flow | countdown`；`endedAt > startedAt`；`durationSeconds` 为 1–86400 整数，且不得大于起止物理时间差的整秒数。关联 `scheduleItemId` / `goalId` 可省略或 `null`，非空时必须属于当前用户，否则 `422 VALIDATION_FAILED`。DTO 另外含 `id`、`userId`、`createdAt`；时间均为 UTC RFC 3339。保存片段不会自行修改日程状态，`completedTask` 是客户端本次完成动作的记录，不能当作数据库日程已完成的替代证明。

建议每个连续运行片段开始时固定一个随机 UUID 作为幂等键，暂停时冻结请求内容；恢复后建立新片段，休息不计时。键最多 200 字符、按用户隔离。同用户同键同内容重试返回原记录 `201`，不重复计次、不再次推送；同键不同内容返回 `409 CONFLICT`。关联对象删除置空后，同键原始请求仍可重试。请求摘要仅在数据库内部用于重试判定，不输出。不要在响应未知时生成新键重交。列表没有分页游标；500 条是单次上限，不能当作无限历史的完整导出。

`UserPreferencesDTO` 包含 `userId`、`updatedAt` 及以下七项；PUT 必须完整提交七项，不能用局部 PUT 覆盖其他设备的配置：

| 字段 | 默认值 | 合法范围 / 含义 |
| --- | --- | --- |
| `defaultFocusMinutes` | 25 | 整数 15–90，无日程关联的自定义专注默认时长 |
| `shortBreakMinutes` | 5 | 整数 1–30 |
| `longBreakMinutes` | 15 | 整数 5–60 |
| `longBreakInterval` | 4 | 整数 2–8，每几轮选择长休息 |
| `autoStartNextFocus` | false | 当前工作台的休息倒计时结束后自动开始下一轮；关闭时等待用户操作 |
| `quietDuringFocus` | false | 专注运行时静默普通工作台实时 Toast，保留过载预警及数据刷新 |
| `browserNotificationsEnabled` | false | 账户的浏览器桌面提醒意愿，不代表本机已有通知权限 |

无记录的 GET 不创建偏好行；UPSERT 触发 `updated_at` 更新。真实变更提交后仅向当前用户发送 `planning.updated`，scope 为 `preferences`、action 为 `updated`、`itemIds` 为用户 ID；相同值保存不再发送。新专注记录的 scope 为 `focus`、action 为 `created`、`itemIds` 为片段 ID。新字段与 scope 扩展均应重新生成 App 类型，旧客户端须安全忽略未知 scope。

### `review/summary.focus` 统计口径

既有 schedule / energy / rescue / wearable 字段保持不变，新增：

- `totalFocusMinutes`：所选本地日期范围内片段的 `sum(durationSeconds) / 60`，保留秒精度，不以计划时长填充。
- `sessionCount`：所选周期的真实片段数。
- `streakDays`：截至 `to` 连续有片段的本地自然日天数，向前查询完整历史，不截断在 `from`；`to` 没有记录时为 0。
- `accuracyRatio`：实际分钟 / `schedule.totalPlannedMinutes`；两者都大于 0 时有值，否则 `null`。它可以超过 1，是时长比值，不是正确率或绩效评分。
- `daily`：`[{localDay, focusMinutes, sessionCount}]`，只返回真实有片段的日期，升序；空周期为 `[]`。
- `minutesByGoalId`：当前周期按非空目标 ID 汇总的分钟映射；无关联记录为 `{}`。

完整片段按 `startedAt` 在**用户当前时区**对应的日期归属，跨午夜时也不拆分到结束日。例如纽约 23:50–次日 00:15 的 25 分钟全部归开始日期；连续天数按本地日历递减，DST 的 23/25 小时日不会被当成固定 24 小时。用户修改时区后历史日期归属会随当前统计时区改变。复盘日程仍按相交日程的完整计划时长计入，因此精准度的计划与实际归属规则必须如实说明。个人页实际总量标注近 7 天，目标投入标注近 62 天，均不是终身累计。

### Web 计时与通知边界

Web 在实际运行至少 60 秒后暂停，或完成且运行大于 0 秒时，冻结片段并使用原键提交；失败保留可重试项。切换账户会隔离旧身份和迟到响应。计时状态与未保存项只在当前页面进程内保留，关闭标签页不会自动保证上传；离开前应暂停并确认保存状态。游客可以体验本地计时，片段不写入云端统计。

单次连续运行超过 24 小时时，停止后拆成合法片段保留全部实际秒数，每个片段固定自己的重试键。日程移出当前读取区间不代表关联失效，首次提交保留原 ID；只有服务端明确返回关联归属校验的 `422` 后，才提供用户主动“解除失效关联后另存”，使用新键并清空日程与目标关联，原拒绝载荷保留。超时、断网或响应未知时只允许原键原载荷重试。

浏览器权限仅在用户主动开启“浏览器桌面提醒”时请求；进入页面、读取云偏好、计时启动、WS 推送均不得触发权限弹窗。每个浏览器分别授权，拒绝、不支持或不安全上下文时显示实际状态，不假装开启。首次授权并保存后立即调度；等待授权期间的新编辑会保留，恢复默认、关闭或保存会取消迟到的授权结果。已授权且云开关开启时，页面打开期间可按大于 0 的 `reminderMinutes` 发送日程开始前提醒（0 表示不提醒），以及每轮倒计时到期一次提醒；同轮暂停 / 续跑沿用 `countdownCycleId`，写入片段仍各用独立幂等键。完成 / 取消 / 已过时日程不提醒，同一账户的同一日程发生时间去重。导航页面不重建会话，不应重复提醒。

这使用浏览器 Notification API，未新增 Web Push 或 Service Worker 后台推送。关闭页面、浏览器休眠、操作系统限制或移动端不支持时无法保证桌面送达；返回前台先刷新日程状态。提醒开关不会修改系统免打扰，也不拦截其他应用。App 可复用云偏好与记录协议，但本机通知权限及原生提醒由各端自行实现；本批未修改 Android。
