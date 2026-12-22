# 01 · 领域模型与 PostgreSQL 数据库设计

## 个人排程习惯与语音偏好（2026-12-06）

迁移 [0007_assistant_preferences.sql](../services/server/migrations/0007_assistant_preferences.sql) 新增独立 `user_assistant_preferences`，不改动专注设置所在的 `user_preferences`。`user_id UUID` 为主键，引用 `users(id) ON DELETE CASCADE`；`scheduling_habits JSONB NOT NULL DEFAULT '[]'::jsonb` 通过数据库约束限定为最多8条字符串，每条去首尾空白后1–80个字符；`voice_auto_send BOOLEAN NOT NULL DEFAULT FALSE`；`updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()` 复用 `set_updated_at()` 更新触发器。服务层另外按 Unicode runes 校验习惯并规范化空白。

读取没有偏好记录的用户返回空习惯列表和关闭自动发送的安全默认值；保存使用绑定认证 `user_id` 的 upsert。排程习惯只作为只读用户偏好提供给模型，不能代替真实日程、冲突、精力与权限核验，也不能授权静默写入。会话重命名沿用 `ai_assistant_sessions`，SQL 同时约束 `id` 与 `user_id`，标题去首尾空白后1–100个 Unicode runes。

## 对话助手与用户 AI 配置（2026-12-06）

迁移 [0006_ai_assistant_and_provider_configs.sql](../services/server/migrations/0006_ai_assistant_and_provider_configs.sql) 新增三个用户私有表。`user_ai_provider_configs` 保存服务商协议、地址、模型、能力开关与独立 ASR；主密钥和 ASR 密钥分别保存 AES-256-GCM 密文、随机 nonce 和掩码。`(user_id) WHERE is_active=TRUE` 唯一索引限制每位用户最多一个启用配置，切换在用户行锁下串行完成。所有读取、测试、编辑、删除均绑定认证 user_id。

`ai_assistant_sessions` 保存标题与 UTC 时间；`ai_assistant_messages` 保存 user/assistant 文字、转写、工具名称/耗时/摘要和五种待确认提案。消息对 `(session_id,user_id)` 使用复合外键，禁止跨属主关联。附件只保存 kind/mimeType/sizeBytes，不保存 Base64、文件或媒体 URL。删除会话或账户级联移除历史。工具只能读取日程、已保存精力快照、公开团队投影和计算方案，不直接写入日历。

`schedule_items` 同时新增可空 `idempotency_key` 与 32 字节 `idempotency_fingerprint`，配对 CHECK 与属主部分唯一索引支持新建提案跨设备幂等确认。相同键不同请求拒绝，相同请求返回原资源。修改/取消可传原始 updated_at 精确版本，在事务内用户行锁保护下比较，版本变化拒绝写入。旧调用可继续省略这些保护参数。0006 Down 先删除助手消息/会话/配置，再移除日程幂等字段与索引。

> **对应迁移文件**：[0001_init.sql](../services/server/migrations/0001_init.sql)、[0002_ws_tickets.sql](../services/server/migrations/0002_ws_tickets.sql)、[0003_schedule_presentation.sql](../services/server/migrations/0003_schedule_presentation.sql)、[0004_personal_planning_and_mood.sql](../services/server/migrations/0004_personal_planning_and_mood.sql)
> **物理交接契约**：[services/server/internal/engine/contracts.go](../services/server/internal/engine/contracts.go)、[services/server/internal/db/queries/core.sql](../services/server/internal/db/queries/core.sql)  
> **目标**：定义清晰无歧义的领域限界上下文、零 UI 耦合的数据库表结构、时间区间检索机制与多租户隔离边界。

---

## 1. 限界上下文划分（Bounded Contexts）

系统划分为 7 个高内聚领域，各领域之间通过强类型 ID 与明确接口交互，禁止跨表随意修改状态：

1. **Identity & Session（身份与会话）**：管理 `users`、`refresh_tokens` 与 `ws_tickets`，负责账号注册、密码校验、多端令牌轮换与一次性实时连接票据。
2. **Biometrics & Energy（穿戴生理与精力）**：管理 `biometric_samples`、`energy_profiles` 与 `energy_snapshots`，归属个人私有，严禁向团队直接暴露原始样本。
3. **Personal Schedule & Rescue（个人日程与救援）**：管理 `schedule_items` 与 `rescue_snapshots`，统一收纳深度工作、团队会议、恢复缓冲、常规例行与突发任务。
4. **Team Workspace（团队空间与隐私边界）**：管理 `workspaces` 与 `workspace_members`，控制成员身份与对外投影颗粒度（`privacy_level`）。
5. **Collaborative Planner（协同排会引擎）**：管理 `meeting_proposals` 与 `meeting_participants`，负责候选窗口推荐、事务落库与全员日程同步写入。
6. **Personal Planning & Mood（个人规划与主观心境）**：`internal/planning` 管理 `goals`、`microtasks`、`mood_entries`。只保存用户明确输入，不生成拆解或排期，不写入生理数据、精力快照或日程。
7. **Measured Focus & Preferences（实际专注与工作台偏好）**：`internal/focus` 通过 [0005_focus_sessions_and_preferences.sql](../services/server/migrations/0005_focus_sessions_and_preferences.sql) 管理 `focus_sessions` 与 `user_preferences`。专注片段保存实际运行秒数，独立于计划日程，不推断生理精力或自动完成关联任务。

`focus_sessions` 以 UUID 为主键、`user_id` 级联归属用户，可选关联当前用户的日程 / 目标（删除关联对象置空）。标题 trim 后 1–240 字符，模式仅 flow/countdown，起止采用 TIMESTAMPTZ，实际秒数 1–86400 且不超过物理区间整秒数。`(user_id, idempotency_key)` 使用非空键的唯一部分索引，另有 `(user_id, started_at DESC)`；内部 `request_fingerprint` 保存规范请求的 SHA-256，避免关联对象删除后相同键的原始请求误判冲突，不对客户端输出。

`user_preferences` 使用 `user_id` 主键，四个整数偏好 default_focus_minutes / short_break_minutes / long_break_minutes / long_break_interval 的默认与范围分别为 25（15–90）、5（1–30）、15（5–60）、4（2–8）；auto_start_next_focus / quiet_during_focus / browser_notifications_enabled 默认 false。`updated_at` 挂载既有 `set_updated_at()`；无记录时 API 返回安全默认而不写入。两表均在 0005 Down 中移除，先删偏好再删专注表，不修改 0001–0004。

---

## 2. 实体关系图（ER Diagram）

```mermaid
erDiagram
    users ||--o{ refresh_tokens : "owns"
    users ||--o{ ws_tickets : "authenticates"
    users ||--o{ biometric_samples : "uploads"
    users ||--|| energy_profiles : "configures"
    users ||--o{ energy_snapshots : "generates"
    users ||--o{ schedule_items : "schedules"
    users ||--o{ rescue_snapshots : "audits"
    users ||--o{ goals : "plans"
    users ||--o{ microtasks : "captures"
    users ||--o{ mood_entries : "records_subjectively"
    goals o|--o{ microtasks : "optional_goal"
    users ||--o{ workspace_members : "joins"
    workspaces ||--o{ workspace_members : "contains"
    workspaces ||--o{ meeting_proposals : "hosts"
    meeting_proposals ||--o{ meeting_participants : "invites"
    meeting_proposals ||--o{ schedule_items : "materializes"
    workspaces ||--o{ schedule_items : "scopes"
```

---

## 3. 全表字段与约束详述

### 3.1 身份与会话：`users` / `refresh_tokens` / `ws_tickets`

| 表名 | 关键字段 | 类型与约束 | 设计意图 |
| --- | --- | --- | --- |
| `users` | `id` | `UUID PK DEFAULT gen_random_uuid()` | 全局唯一用户主键；同时作为并发排会与日程救援的行级互斥锚点 |
| | `email` | `TEXT UNIQUE NOT NULL CHECK (email = lower(btrim(email)))` | 登录账号（入库前统一转小写去空格，DB 层兜底强制小写无首尾空白） |
| | `display_name` | `TEXT NOT NULL` | 展示昵称（1–64 字符） |
| | `password_hash` | `TEXT NOT NULL` | `Argon2id` PHC 字符串格式 |
| | `timezone` | `TEXT NOT NULL DEFAULT 'Asia/Shanghai'` | IANA 时区名，用于解释用户本地工作时段与本地自然日节律起点 |
| | `theme_mode` | `TEXT CHECK IN ('system','light','dark')` | 双端同步外观偏好 |
| | `updated_at` | `TIMESTAMPTZ NOT NULL DEFAULT NOW()` | 由数据库 `BEFORE UPDATE` 触发器 `set_updated_at()` 自动维护（`users`、`energy_profiles`、`workspaces`、`meeting_proposals`、`schedule_items` 均同） |
| `refresh_tokens` | `id`, `user_id` | `UUID PK`, `UUID FK -> users(id) CASCADE` | 会话凭证归属 |
| | `token_hash` | `TEXT UNIQUE NOT NULL` | Refresh Token 原文的 SHA-256 摘要，库内不存明文 |
| | `family_id` | `UUID NOT NULL` | 令牌家族 ID，用于轮换重放盗用检测（若旧令牌被复用则吊销整族） |
| | `device_name` | `TEXT NOT NULL DEFAULT ''` | 标识来源设备（如 `Pixel 8 / Android`、`Chrome / Web`） |
| | `expires_at`, `revoked_at` | `TIMESTAMPTZ` | 过期与主动注销时间戳 |
| `ws_tickets` | `token_hash` | `TEXT PRIMARY KEY` | 30 秒握手票据的 SHA-256 摘要，不保存票据原文；由迁移 `0002_ws_tickets.sql` 引入 |
| | `user_id` | `UUID NOT NULL FK -> users(id) CASCADE` | 票据仅绑定签发时的认证用户 |
| | `expires_at` | `TIMESTAMPTZ NOT NULL` | 配合 `idx_ws_tickets_expiry` 清理过期票据；握手用 `DELETE ... WHERE token_hash = $1 AND expires_at > NOW() RETURNING user_id` 原子消费，共用数据库的多个 API 实例也不能重复消费同一票据 |

### 3.2 穿戴生理与精力：`biometric_samples` / `energy_profiles` / `energy_snapshots`

| 表名 | 关键字段 | 类型与约束 | 设计意图 |
| --- | --- | --- | --- |
| `biometric_samples` | `id`, `user_id` | `UUID PK`, `UUID FK -> users(id) CASCADE` | 生理样本归属 |
| | `source_type` | `CHECK IN ('health_connect','ble_gatt','replay_demo')` | 严格区分真实硬件同步、蓝牙直连与测试回放源 |
| | `metric_type` | `CHECK IN ('heart_rate','hrv_rmssd','resting_hr','sleep_session','sleep_stage','active_calories')` | 标准化指标类型 |
| | `recorded_at`, `end_at` | `TIMESTAMPTZ NOT NULL`, `TIMESTAMPTZ` (`CHECK end_at IS NULL OR end_at >= recorded_at`) | 点指标用 `recorded_at`，睡眠等区间指标同时记录 `end_at` 并校验时间先后 |
| | `numeric_value`, `unit` | `DOUBLE PRECISION NOT NULL`, `TEXT NOT NULL` | 数值与标准单位（`bpm` / `ms` / `minutes` / `kcal`） |
| | `metadata` | `JSONB NOT NULL DEFAULT '{}'::jsonb` | 存设备型号、睡眠分期（`deep`/`rem`/`light`/`awake`）、采样可信度等扩展字段 |
| | `external_id` | `TEXT NOT NULL` | **强制非空确定性幂等键**，与 `(user_id, source_type, metric_type, external_id)` 组成完整唯一索引 `uq_biometrics_external`，彻底杜绝离线队列重试产生重复样本 |
| `energy_profiles` | `user_id` | `UUID PK FK -> users(id) CASCADE` | 每位用户一条精力与节律基线配置 |
| | `work_start_minute` / `work_end_minute` | `INTEGER CHECK [0,1439] / [1,1440]` 且表级约束 `CHECK (work_end_minute > work_start_minute)` | 本地工作日边界（分钟偏移，如 `540` = 09:00，`1110` = 18:30） |
| | `chronotype` | `CHECK IN ('morning_lark','balanced','night_owl')` | 昼夜节律类型，决定冷启动曲线峰值位置 |
| | `preferred_focus_windows` | `JSONB NOT NULL` | 用户自定义心流保护时段数组，例 `[{"startMinute":540,"endMinute":720}]` |
| | `hrv_baseline_ms` / `rhr_baseline_bpm` | `DOUBLE PRECISION` | 近 14 日滑动中位数个人生理基线（定期重算并缓存） |
| | `min_recovery_buffer_min` | `INTEGER DEFAULT 15 CHECK [5,60]` | 连续高负荷后最少预留的恢复缓冲时长 |
| `energy_snapshots` | `local_day` | `DATE NOT NULL` | 用户当前时区下的本地日期（`YYYY-MM-DD`），配合索引 `idx_energy_snapshots_user_day (user_id, local_day, computed_at DESC)` 支持按天极速查询 |
| | `score`, `tier` | `INTEGER [0,100]`, `CHECK IN ('peak','steady','strained','depleted')` | 实时精力分与对应档位 |
| | `data_freshness` | `CHECK IN ('live_wearable','recent_wearable','replay_demo','baseline_only')` | 前端必须据实展示的数据新鲜度与来源标识 |
| | | `hourly_curve`, `drivers` | `JSONB NOT NULL` | 用户本地自然日所有整点带 UTC 时间戳预测曲线（`[{hourStartAt, score, tier}]`，常规 24 点，DST 切换日 23/25 点）及各因子贡献拆解 |
| | `focus_shields` | `JSONB NOT NULL DEFAULT '[]'::jsonb` | 自动识别或推荐的深度专注保护盾时间段列表 |
| | `overload_alert` | `JSONB` | 疲劳过载预警结构（未触发时为 `NULL`） |
| | `diagnostics` | `JSONB NOT NULL DEFAULT '{}'::jsonb` | 穿戴同步与基线诊断元数据（`lastSyncedAt`、`primarySource`、`baselineReadyDays`、`hrvBaselineMs`、`rhrBaselineBpm`） |

### 3.3 团队空间与会议提案：`workspaces` / `workspace_members` / `meeting_proposals` / `meeting_participants`

| 表名 | 关键字段 | 类型与约束 | 设计意图 |
| --- | --- | --- | --- |
| `workspaces` | `id`, `name`, `invite_code`, `owner_id` | `UUID PK`, `TEXT`, `TEXT UNIQUE`, `UUID FK` | 真实团队工作区，通过短邀请码或邀请链接加入 |
| `workspace_members` | `(workspace_id, user_id)` | 复合主键 | 成员身份唯一约束 |
| | `role` | `CHECK IN ('owner','admin','member')` | 管理权限控制 |
| | `privacy_level` | `CHECK IN ('busy_only','energy_tier','full_title')` | **团队隐私防火墙**：<br>• `busy_only`：仅暴露空闲/忙碌<br>• `energy_tier`（默认）：空闲/忙碌 + 精力保护状态（不暴露生理数值与任务标题）<br>• `full_title`：额外展示公开日程标题 |
| `meeting_proposals` | `id`, `workspace_id`, `organizer_id` | `UUID PK`, `UUID FK` | 发起一次团队排会请求 |
| | `duration_minutes`, `cognitive_load` | `INTEGER [15,480]`, `CHECK IN ('high','medium','low')` | 会议时长与认知强度，决定求解器匹配高峰还是平稳时段 |
| | `status` | `CHECK IN ('draft','confirmed','cancelled')` | 提案生命周期；若为 `confirmed` 则强制 `confirmed_start_at` 与 `confirmed_end_at` 非空 |
| | `confirmed_start_at`, `confirmed_end_at` | `TIMESTAMPTZ` (`CHECK confirmed_end_at IS NULL OR confirmed_end_at > confirmed_start_at`) | 确认锁定后的起止时间及合法性约束 |
| | `idempotency_key` | `TEXT` | 与 `(workspace_id, organizer_id, idempotency_key)` 组成唯一部分索引，保障 `Idempotency-Key` 确认重放幂等 |
| | `recommendation_meta` | `JSONB` | 记录采纳窗口的评分明细与推荐理由 |
| `meeting_participants` | `(proposal_id, user_id)` | 复合主键 | 记录必选/可选参会人与接受状态 |

### 3.4 统一日程与救援快照：`schedule_items` / `rescue_snapshots`

| 表名 | 关键字段 | 类型与约束 | 设计意图 |
| --- | --- | --- | --- |
| `schedule_items` | `id`, `user_id` | `UUID PK`, `UUID FK` | 个人全部时间块唯一存储表 |
| | `workspace_id`, `meeting_proposal_id` | `UUID FK ... ON DELETE SET NULL` | 若由团队会议生成，关联来源工作区与提案；受唯一部分索引 `uq_schedule_items_proposal_user (meeting_proposal_id, user_id) WHERE meeting_proposal_id IS NOT NULL` 保护，严防同一提案对同一用户重复落库 |
| | `category` | `CHECK IN ('deep_work','meeting','recovery','routine','urgent')` | 取代旧版割裂的日程/微任务/目标任务三张表 |
| | `cognitive_load` | `CHECK IN ('high','medium','low')` | 任务认知负荷，驱动与精力曲线匹配 |
| | `flexibility` | `CHECK IN ('hard_locked','flexible','focus_shield')` | `hard_locked` 不可移动；`flexible` 允许重排；`focus_shield` 个人深度专注保护块 |
| | `status` | `CHECK IN ('planned','in_progress','completed','cancelled')` | 执行生命周期（严格固定 4 个枚举值） |
| | `start_at`, `end_at` | `TIMESTAMPTZ NOT NULL` (`CHECK end_at > start_at`) | 标准 UTC 起止时间戳 |
| | `duration_minutes` | `INTEGER GENERATED ALWAYS AS (...) STORED NOT NULL` | 数据库自动生成的整型分钟数，零换算误差 |
| | `time_range` | `TSTZRANGE GENERATED ALWAYS AS (tstzrange(start_at, end_at, '[)')) STORED` | 半开区间 `[start, end)`，相邻会议 `10:00-11:00` 与 `11:00-12:00` **不算冲突** |
| `rescue_snapshots` | `local_day` | `DATE NOT NULL` | 救援针对的用户本地日期 |
| | `baseline_version`, `option_hash` | `TEXT NOT NULL`, `TEXT NOT NULL` | 采纳救援时的 48h 日程基线摘要与所选方案确定性哈希，用于乐观锁审计与防篡改追溯 |
| | `idempotency_key` | `TEXT` | 可选请求幂等键（部分唯一索引 `uq_rescue_snapshots_idempotency (user_id, idempotency_key) WHERE idempotency_key IS NOT NULL`） |
| | `strategy` | `CHECK IN ('protect_deadline','protect_recovery','minimize_changes')` | 用户选定的救援权衡策略 |
| | `trigger_reason` | `CHECK IN ('urgent_task','team_meeting_overload','wearable_fatigue')` | 强约束枚举：记录触发重排的根因 |
| | `before_items`, `after_items` | `JSONB NOT NULL` | 救援前后相关日程完整快照，用于原子撤销与复盘审计 |
| | `status` | `CHECK IN ('applied','reverted')` | 防止同一快照被重复撤销 |

---

### 3.5 个人规划与心境：`goals` / `microtasks` / `mood_entries`

`0004` 以新增表迁移保留已有业务数据。三表主键为服务端生成 UUID，`user_id` 引用 `users` 且随账户级联删除。全部读写、删除和关联验证均在 SQL 绑定当前认证 `user_id`。

| 表 | 字段与约束 | 索引 / 生命周期 |
| --- | --- | --- |
| `goals` | 去首尾空白标题 1–240 字符、说明 ≤4000、可空 `deadline DATE`、`priority IN (P0,P1,P2,P3)` 默认 P1、`steps JSONB` 默认 `[]` | `(user_id, created_at DESC)`；`created_at` / `updated_at TIMESTAMPTZ`；挂载 `set_updated_at()` |
| `microtasks` | 同样的标题 / 说明 / 优先级；`duration_minutes` 整数 1–1440 默认 15；`cognitive_load IN (low,medium,high)` 默认 medium；`tags TEXT[]`；`completed` / `archived` 默认 false，`completed_at` 可空 | `(user_id, archived, completed, created_at DESC)`；同目标的时间戳与更新触发器 |
| `mood_entries` | `emotion IN (Serene,Focused,Fatigued,Anxious,Exhausted)`；`note` ≤1000；`kind IN (checkin,breathing)` 默认 checkin；`recorded_at` / `created_at TIMESTAMPTZ` 默认当前时间 | `(user_id, recorded_at DESC)`；独立记录，仅创建 / 查询 / 删除 |

Go 严格校验目标步骤最多 100 项，结构 `{id,title,completed}` 且 ID 唯一、非空；标签最多 20 项、每项最多 40 字符，去除空白并去重。微任务 `goal_id` 可空，引用目标时校验属于同一用户；删除目标使用 `ON DELETE SET NULL`，保留微任务。微任务完成时间仅由服务端维护。批量微任务 1–100 条在一个事务中写入，任一条失败全部回滚。

主观心境不属于穿戴测量，不更新 `biometric_samples`、`energy_snapshots` 或算法输入。`deadline` 表示日历日期；其他时间使用 UTC，展示时按账户时区投影。

## 4. 关键查询与索引设计

### 4.1 亚毫秒级时间碰撞检索（GiST 区间索引）
- `idx_schedule_items_user_range` 基于 `GIST (user_id, time_range) WHERE status <> 'cancelled'`：
  - 判断单个或多个用户某时段是否与不可移动日程冲突：
    ```sql
    SELECT id, user_id, title, category, flexibility, start_at, end_at
    FROM schedule_items
    WHERE user_id = ANY($1::uuid[])
      AND status <> 'cancelled'
      AND (flexibility = 'hard_locked' OR category = 'meeting')
      AND time_range && tstzrange($2, $3, '[)');
    ```
  - 批量查询团队成员在某日窗内的有效日程块（用于协同排会投影）：
    ```sql
    SELECT id, user_id, start_at, end_at, category, cognitive_load, flexibility, status, title
    FROM schedule_items
    WHERE user_id = ANY($1::uuid[])
      AND status <> 'cancelled'
      AND time_range && tstzrange($2, $3, '[)')
    ORDER BY user_id, start_at;
    ```
- 其他核心索引：
  - `uq_biometrics_external`：`(user_id, source_type, metric_type, external_id)` 非部分唯一索引，支撑 `ON CONFLICT DO NOTHING` 批量幂等写入。
  - `idx_energy_snapshots_user_day`：`(user_id, local_day, computed_at DESC)`，支撑 `GET /api/v1/energy/today?day=YYYY-MM-DD` 瞬时命中。
  - `uq_schedule_items_proposal_user`：`(meeting_proposal_id, user_id) WHERE meeting_proposal_id IS NOT NULL`，防止并发重试下同一提案为同一参会者生成多条日程。
  - `idx_ws_tickets_expiry`：`(expires_at)`，支持签发新票据时删除已过期票据；数据库只持有短效票据摘要。

### 4.2 事务一致性规则

#### 4.2.1 团队会议确认事务（防“空日历幻读”与“交叉死锁”）
当 `meeting_proposals` 从 `draft -> confirmed`（或直接确认落库）时，若仅对 `schedule_items` 执行 `SELECT ... FOR UPDATE`，当某参会人当天原本是**空日历（0 条记录）**时，PostgreSQL 无法锁住不存在的行，两个并发排会请求将同时通过冲突检查并插入重叠会议（幻读）；若按前端传入顺序逐个锁表，又可能引发多事务交叉死锁。

**强制标准事务步骤**：
1. 开启数据库事务（`BEGIN`）。
2. 将本次会议全部参会人 `user_id` 去重并在应用层（或 SQL 层）按 UUID 字典序升序排列，执行用户主表行锁：
   ```sql
   SELECT id FROM users
   WHERE id = ANY($1::uuid[])
   ORDER BY id
   FOR UPDATE;
   ```
   - **消除空日历幻读**：每个参会人在 `users` 表中必有一行真实记录，即使其当天 0 条日程，并发确认事务也会在该用户的 `users` 行锁上严格串行化。
   - **消除交叉死锁**：全局统一按 `ORDER BY id` 升序加锁，彻底切断循环等待条件。
3. 执行 GiST 区间重叠查询 `time_range && tstzrange($2, $3, '[)')`，校验所有必选参会者在此窗口内是否存在 `status <> 'cancelled'` 且（`flexibility = 'hard_locked'` 或 `category = 'meeting'`）的冲突项。
   - 若存在冲突，立即 `ROLLBACK` 并返回 `409 CONFLICT_MEMBER_BUSY` 及冲突成员详情。
4. 更新或插入 `meeting_proposals (status = 'confirmed', confirmed_start_at = $2, confirmed_end_at = $3)`，为必选成员和当前无硬冲突的可选成员写入 `schedule_items`（受 `uq_schedule_items_proposal_user` 保护），提交事务（`COMMIT`）。忙碌的可选成员仍保留邀请，可在冲突释放后接受；同一成员同时出现在必选和可选列表时以必选为准。`createdScheduleCount` 及幂等重试响应均统计实际已落库的日程行，不能直接使用邀请人数。
5. 事务提交后，异步触发参会人当天 `energy_snapshots` 重算与 WebSocket `workspace.meeting_confirmed` 广播。

#### 4.2.2 救援乐观锁口径与撤销冲突检测规则
1. **`baselineVersion` 确定性计算口径**：
   - 给定用户本地日期 `day`（`YYYY-MM-DD`）及其所在时区换算的当日零点 `dayStartUTC`，查询时间窗覆盖 **`[dayStartUTC, dayStartUTC + 48h)`**（同时涵盖当日及次日顺延窗口）内该用户所有 `status <> 'cancelled'` 的 `schedule_items`（即 `time_range && tstzrange(dayStartUTC, dayStartUTC + interval '48 hours', '[)')`）。
   - 若窗口内无任何记录，则 `baselineVersion = "empty:" + day`（例如 `"empty:2026-11-18"`）。
   - 若有记录，按 `id` 字典序升序排序后，逐条以固定格式拼接 `(id, start_at_utc_rfc3339_nano, end_at_utc_rfc3339_nano, status, flexibility, updated_at_utc_rfc3339_nano)`，计算 SHA-256 并取前 16 位小写十六进制字符串（16-char hex）。
2. **`apply` 采纳事务规则**：
   - 开启事务后先执行 `SELECT id FROM users WHERE id = $1 FOR UPDATE;` 锁住当前用户行。
   - 重新拉取 `[dayStartUTC, dayStartUTC + 48h)` 内的有效日程并计算当前 `currentBaselineVersion`：若与请求携带的 `baselineVersion` 不一致（例如期间刚有新团队会议确认落库），立即回滚并返回 `409 STALE_BASELINE_VERSION`。
   - 调用纯函数引擎重新求解对应 `strategy` 的方案（若请求携带 `expectedOptionHash` 则一并比对 `optionHash`），在单事务内写入 `schedule_items` 变更与 `rescue_snapshots (status = 'applied', local_day, baseline_version, option_hash, before_items, after_items)`。
3. **`undo` 撤销冲突检测规则**：
   - 开启事务后首先锁住该用户主表行：`SELECT id FROM users WHERE id = $1 FOR UPDATE;`，并锁定目标快照行 `SELECT * FROM rescue_snapshots WHERE id = $2 AND user_id = $1 FOR UPDATE;`。
   - 校验快照 `status`：若已为 `'reverted'`，回滚并返回 `409 ALREADY_REVERTED`。
   - **还原时间窗冲突校验**：提取 `before_items` 中每条待还原日程的原始时间区间 `[start_at, end_at)`，在数据库中检查该用户在相应时段内是否存在**快照应用之后新产生**（即不属于本次快照 `after_items` 集合）且 `status <> 'cancelled'` 的 `hard_locked` 或 `category = 'meeting'` 日程重叠。
   - 若存在冲突，严禁强行覆盖新确认的会议或硬锁定日程，立即回滚并返回 `409 SNAPSHOT_RESTORE_CONFLICT`（附带冲突日程详情）；若无冲突，则按 `before_items` 原子还原 `schedule_items`（并将快照新增的紧急任务标记为 `cancelled` 或回退），同时更新 `rescue_snapshots` 为 `status = 'reverted', reverted_at = NOW()`。

### 日程自动专注偏好（0009）

迁移 0009_focus_auto_start_preferences.sql 为 user_preferences 新增 auto_start_scheduled_focus BOOLEAN NOT NULL DEFAULT TRUE 与 focus_lead_notice_minutes INTEGER NOT NULL DEFAULT 5，数据库约束为 1..30。Up 为既有行补齐默认值；Down 仅移除新增两列。日程到点只修改归属当前用户的状态；专注开始时间仍是客户端实际开始测量的物理时间，不以计划 start_at 回填。


## 邮箱验证码注册

迁移 0010_registration_codes.sql 增加 registration_codes 与 registration_sends。前者保存邮箱键、验证码摘要、时间、尝试次数与发信状态，后者记录发送频率。每次申请时清理过期记录。
