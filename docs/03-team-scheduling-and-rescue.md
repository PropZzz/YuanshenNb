# 03 · 团队协同排会与个人日程救援算法

> **对应后端模块**：`services/server/internal/engine/team_planner.go`、`services/server/internal/engine/rescue.go`  
> **物理交接契约**：[services/server/internal/engine/contracts.go](../services/server/internal/engine/contracts.go)  
> **目标**：把“个人穿戴精力约束”转化为“团队排会智能求解输入”，并在个人日程被打乱或过载时提供可解释、原子可撤销的重排能力。

---

## 1. 团队隐私投影层（Privacy-Preserving Availability）

在执行任何团队查询或协同排会前，服务端必须按 `workspace_members.privacy_level` 对每位参会者的 `schedule_items` 与 `energy_snapshots` 进行**服务端强制投影脱敏**，在 Go 类型层面保证 `MemberAvailabilityView` **绝不包含任何 HR、HRV、睡眠时长或原始生理样本字段**，并严格按隐私等级裁剪日程标题与精力序列：

| 原始个人数据 | `privacy_level = busy_only` | `privacy_level = energy_tier`（默认） | `privacy_level = full_title` |
| --- | --- | --- | --- |
| 具体 HR / HRV / 睡眠时长 | **永不输出** | **永不输出** | **永不输出** |
| `hard_locked` / `meeting` 时段 | 投影为 `busy`（无标题） | 投影为 `busy`（无标题） | 投影为 `busy` + `title` |
| `focus_shield` 保护时段 | 投影为 `busy`（无标题） | 投影为 `focus_shield`（无标题，可被高优会议协商突破但扣高分） | 投影为 `focus_shield` + `title` |
| `flexible` 弹性个人任务 | 投影为 `available`（或可协商软占用） | 投影为 `soft_busy`（无标题） | 投影为 `soft_busy` + `title` |
| 未来逐小时精力预测 (`energyBuckets`) | 不输出（空数组/省略） | **仅输出带 UTC 时间戳的脱敏档位** `Array<{ hourStartAt: RFC3339, tier: EnergyTier }>`（**绝不输出具体 `score` 分数**） | 输出脱敏档位 `Array<{ hourStartAt: RFC3339, tier: EnergyTier }>` |

### 1.1 跨时区与多日对齐的 `energyBuckets` 结构
- 团队可用性接口返回的成员精力序列统一命名为 `energyBuckets: Array<{ hourStartAt: string, tier: 'peak' | 'steady' | 'strained' | 'depleted' }>`。
- 每个桶均携带显式 RFC 3339 UTC 整点时间戳 `hourStartAt`（如 `"2026-11-18T01:00:00Z"`），既杜绝泄漏具体精力数值（如 `84` 分），又支持跨时区成员及多日查询窗口的零歧义时间轴对齐。

---

## 2. 团队协同排会求解器（Golden Window Solver）

### 2.1 求解输入与输出
- **输入**：
  - `workspace_id`、`participant_ids`（区分 `required` 必选人与 `optional` 可选人）、`duration_minutes`（15–480 分钟，按 15 分钟步长对齐候选槽位）
  - `cognitive_load`（会议认知强度：`high` 脑暴/评审、`medium` 讨论、`low` 例行同步）
  - `search_window`（搜索起止时间范围 `[search_from, search_to)`，默认未来 5 个工作日）
  - `respect_focus_shields`（布尔值，默认 `true`）
- **输出**：按总分降序返回 **Top 3** 候选推荐窗口（`GoldenWindowRecommendation`），每项包含：
  - `rank`（1..3）、`startAt` / `endAt`、总评分 `score`（0–100 归一化）与分项评分 `breakdown`（`{ energyMatchScore, focusShieldScore, compactnessScore, optionalAttendanceRatio, earlinessScore }`）
  - `affectedMembers`（脱敏后的成员状态影响：`{ userId, displayName, required, energyTier?, breaksFocusShield, causesContinuousOverload }`）
  - `explanationTags`（`Array<{ code, tone, label }>`）与可读推荐摘要 `summary`

### 2.2 前向兼容的 `explanation_tags` 结构
为支持多语言标签渲染、语义着色及未来算法规则扩展，`explanation_tags` 统一采用结构化对象数组：
```json
[
  {
    "code": "ALL_PEAK_OR_STEADY",
    "tone": "positive",
    "label": "全员处于高峰或平稳精力窗"
  },
  {
    "code": "ZERO_FOCUS_SHIELD_INTRUSION",
    "tone": "positive",
    "label": "未打断任何成员的深度专注保护盾"
  },
  {
    "code": "COMPACT_ADJACENT_SLOT",
    "tone": "neutral",
    "label": "紧贴既有日程边界，避免切割整块开发时间"
  }
]
```
- `code`：稳定的机器可读标识码（如 `ALL_PEAK_OR_STEADY`、`LOW_LOAD_SAVES_PEAK`、`ZERO_FOCUS_SHIELD_INTRUSION`、`SHIELD_INTRUSION_PENALTY`、`COMPACT_ADJACENT_SLOT`）。
- `tone`：枚举值 `'positive' | 'warning' | 'neutral'`，前端直接映射为语义色胶囊（Emerald / Amber / Slate），无需在前端硬编码字符串匹配。
- `label`：由服务端根据实时打分因子动态生成的真实可读解释，禁止硬编码假文案。

### 2.3 候选时段生成与硬约束过滤
1. 以 15 分钟为离散时间片（`slot_granularity = 15m`）生成搜索范围内所有连续长度为 `duration_minutes` 的候选窗口 $[s, s + L)$。
2. 对每位**必选参会者**执行工作边界与硬碰撞过滤：
   - 将参会者 `energy_profiles` 的本地工作日窗口（`work_start_minute` ~ `work_end_minute`，按各自 `users.timezone` 换算 UTC）求全员交集；若跨时区交集为空则提示无法在共同工作时间内安排。
   - 若候选窗口 $[s, s + L)$ 与任意必选参会者的 `hard_locked` 或已有 `meeting` 重叠，直接淘汰。
   - 若要求会前/会后保留保护缓冲，检查是否直接压扁了某位成员的强制 `recovery` 块。

### 2.4 多目标打分函数（核心差异化）

对所有通过硬约束的合法候选窗口，计算综合效用分：

$$\text{Score}(s) = W_{\text{energy}} \cdot F_{\text{energy}}(s) + W_{\text{shield}} \cdot F_{\text{shield}}(s) + W_{\text{frag}} \cdot F_{\text{frag}}(s) + W_{\text{opt}} \cdot F_{\text{opt}}(s) + W_{\text{early}} \cdot F_{\text{early}}(s)$$

1. **$F_{\text{energy}}(s)$（团队认知负荷-精力匹配分，权重 35%）**：
   - 查询该时段所有必选参会者在 $s$ 时刻的预测精力档位（无实时穿戴数据的成员取节律基线）：
   - **当会议为 `high` 高认知负荷**（方案评审/脑暴）：全员处于 `peak`/`steady` 比例越高得分越高；若存在成员处于 `strained`/`depleted` 则大幅扣分（不把烧脑会约在全员疲劳期）。
   - **当会议为 `low` 低认知负荷**（站会/进度同步）：若把短平快同步会约在成员 `peak` 高峰时段反而**轻微扣分**（保护宝贵的上午高峰），优先推荐全员处于 `steady` 下午平稳窗口！
2. **$F_{\text{shield}}(s)$（心流保护盾尊重分，权重 30%）**：
   - 未侵占任何成员 `focus_shield` 时段得满分；
   - 每侵占 1 名必选成员的 `focus_shield` 保护窗，按重度扣分（若 `respect_focus_shields = true` 且存在替代时段，几乎不会选出侵占心流区的窗口）。
3. **$F_{\text{frag}}(s)$（反碎片化紧凑度分，权重 20%）**：
   - 衡量会议插入后对各成员整块空闲时间的切割损失：
     - 若新会议起点/终点恰好紧贴成员已有会议或午休边界（间隔 0–15 分钟），或落入原本就小于 60 分钟的碎片空档，得高分（**保护了其他人原本连续的 2–3 小时完整开发块**）；
     - 若把一个 3 小时完整空闲切成了两段各 60 分钟，扣高分。
4. **$F_{\text{opt}}(s)$（可选成员参与度分，权重 10%）**：
   - 统计 `required = false` 的可选参会人同时空闲的比例。
5. **$F_{\text{early}}(s)$（时效性偏好，权重 5%）**：
   - 在效用接近的前提下，适度偏好较早的合法窗口，避免排期无限后拖。

### 2.5 无解与降级诊断
若没有任何满足所有硬约束的窗口，求解器**不能返回空数组糊弄前端**，必须返回具体阻断诊断列表（`blockingDiagnostics`）：
- 每条 `BlockingDiagnostic` 包含：`code`（如 `NO_COMMON_WORK_HOURS`、`REQUIRED_MEMBER_LOCKED`、`SHIELD_BLOCKED_ALL_SLOTS`、`DURATION_TOO_LONG`）、`day?`（`YYYY-MM-DD`）、`message`、涉及阻断成员 `blockingUserIds[]` 与 `blockingDisplayNames[]`，以及可执行替代建议 `suggestedAction`（例如：“缩短至 45 分钟可解锁 周四 15:00” 或 “允许突破心流保护盾可解锁 明日 10:30”）。

---

## 3. 个人日程救援引擎（Urgent & Fatigue Rescue）

当以下事件发生时，调用个人救援引擎：
- 用户新增紧急任务（`triggerReason = 'urgent_task'`，必须提供晚于当前的硬截止时间 `deadline_at`）；
- 接受团队会议后导致某参会者当天连续高负荷或弹性任务被挤出截止期（`triggerReason = 'team_meeting_overload'`）；
- 穿戴监测触发疲劳过载预警（`triggerReason = 'wearable_fatigue'`）。

### 3.1 三套固定权衡策略

所有方案共用同一套硬约束检查（**绝不移动、缩短或篡改 `hard_locked` 与已确认 `meeting`**），仅调整目标权重，产出 **3 个可对比方案**：

| 策略标识 | 中文名 | 算法权重倾向 | 核心代价指标 |
| --- | --- | --- | --- |
| `protect_deadline` | **优先保住截止期** | 允许移动更多 `flexible` 普通任务，将紧急/临近截止任务置顶塞入最早可用窗 | 移动任务数可能较多；恢复缓冲按剩余空档尽力保留 |
| `protect_recovery` | **优先保留恢复精力** | 结合实时穿戴精力曲线，高负荷任务绝不塞入 `strained`/`depleted` 区间；强制保证至少 `min_recovery_buffer_min`（默认 15m）恢复块间隔 | 部分非紧急低优任务可能被顺延至次日 |
| `minimize_changes` | **尽量少动原计划** | 锁定全部既有非阻塞任务位置，只在现有空档内插缝安排新任务或迁移最少数量冲突项 | 如果全天空档紧张，紧急任务可能出现逾期风险警告（明确标红提示，不静默忽略） |

### 3.2 确定性无状态重算协议（`options` → `apply` → `undo`）

为彻底杜绝客户端伪造或篡改 `afterItems[]` 进而覆盖用户的 `hard_locked` / `meeting` 日程，个人救援引擎采用**服务端确定性无状态重算协议**：

1. **`options` 预览阶段（纯函数计算 + 可选大模型诊断，零数据库副作用）**：
   - 客户端请求 `POST /api/v1/schedule/rescue/options`，提交 `{ day, triggerReason, urgentTask?, includeAiAnalysis? }`（`includeAiAnalysis` 默认 `true`）。
   - 服务端拉取该用户在 `[dayStartUTC, dayStartUTC + 48h)` 内的有效日程，计算 `baselineVersion`（算法见 `docs/01` 4.2.2），并合并 **Day 1 + Day 2 完整 48 小时精力曲线**、当前实时精力分/档位、过载预警状态与专注保护盾。
   - 调用 `RescueEngine.BuildOptions` 针对三套策略执行**精力感知多目标求解**（综合 `energyAffinity` 认知负荷×精力匹配、连续高负荷惩罚 `continuousHeavyMinutes`、反碎片化紧凑度 `compactnessScore`、既有未冲突任务稳定性保护、智能恢复缓冲插入与截止期安全性）：
     - `protect_deadline`：保留未冲突且不延期的弹性日程，优先用精力最优的按期窗口安置紧急任务；若固定专注盾导致紧急任务无法按期完成，才允许协商平移弹性 `focus_shield`（标记 `RESCUE_SHIFT_FOCUS_SHIELD`），绝不移动 `hard_locked`/`meeting`/`in_progress`/`completed`/过往日程。
     - `protect_recovery`：高负荷任务严格避开 `strained`/`depleted` 窗口；主动将被疲劳区间覆盖的弹性高负荷日程迁移至后续平稳/高峰窗；仅在高负荷后或连续中/高负荷 ≥ 90m 且缺乏足够间隔时插入智能恢复缓冲，避免机械刷屏。
     - `minimize_changes`：保持 `(movedCount, deferredCount, totalShift)` 词典序主目标不变，并在同代价下以**精力匹配度最大化**作为平局裁决（例如零位移存在多个时段时优先选精力高峰而非午后低谷）。
   - 每个方案（`RescueOption`）额外输出：`energyMatchScore`（0–100）、`fatigueRiskLevel`（`'low' | 'moderate' | 'high'`）、`recommended`（服务端动态标记综合最优可行方案）、`explanationTags`（结构化解释标签）；每条 `diffItem` 携带 `beforeEnergyScore`、`afterEnergyScore` 与 `afterEnergyTier`。
   - **大模型策略诊断层（`aiAnalysis`）**：`options` 阶段可通过可选 `RescueAdvisor` 调用用户/系统配置的大模型，基于**已求解的三套确定性方案与当前真实精力快照**生成策略推荐理由、任务建议与调参提示；未配置大模型、请求超时/失败或 `includeAiAnalysis=false` 时自动回退 `source: "algorithm_only"` 的诚实算法诊断。**`optionHash` 仅哈希确定性排程变更，严禁纳入大模型文案**。
2. **`apply` 采纳阶段（服务端事务内确定性重算校验，绝不调用大模型）**：
   - 客户端请求 `POST /api/v1/schedule/rescue/apply` 时，**只需提交输入参数与所选策略**：
     ```json
     {
       "day": "2026-11-18",
       "baselineVersion": "9a8b7c6d5e4f3a2b",
       "strategy": "protect_recovery",
       "triggerReason": "urgent_task",
       "urgentTask": {
         "title": "修复生产网关内存泄漏",
         "durationMinutes": 90,
         "cognitiveLoad": "high",
         "deadlineAt": "2026-11-18T10:00:00Z"
       },
       "expectedOptionHash": "f1e2d3c4b5a69788"
     }
     ```
   - 服务端在**单个 PostgreSQL 事务**中：
     1. 执行 `SELECT id FROM users WHERE id = $1 FOR UPDATE;` 锁住用户行；
     2. 重新查询 `[dayStartUTC, dayStartUTC + 48h)` 日程并计算当前 `baselineVersion`：若与请求不一致，立即拒绝并返回 `409 STALE_BASELINE_VERSION`；
     3. 用相同的确定性纯函数 `RescueEngine.BuildOptions` 重新生成所选 `strategy` 的方案（若提供了 `expectedOptionHash` 且与重算出的 `optionHash` 不一致，同样返回 `409 STALE_BASELINE_VERSION`）；
     4. 由服务端严格按照重算得出的 `diffItems` 更新/插入 `schedule_items`，并写入 `rescue_snapshots (local_day, baseline_version, option_hash, strategy, trigger_reason, before_items, after_items, status = 'applied')`。
3. **`undo` 撤销阶段（带还原冲突检测的原子回滚）**：
   - 客户端调用 `POST /api/v1/schedule/rescue/undo` 提交 `{ snapshotId }`。
   - 服务端在单事务内锁住该用户 `users` 行与 `rescue_snapshots` 行，校验 `status = 'applied'`，并检验 `before_items` 待还原的时间窗是否与快照应用后新产生的 `hard_locked` 或 `meeting` 冲突（冲突返 `409 SNAPSHOT_RESTORE_CONFLICT`）；无冲突则原子恢复 `before_items` 并置 `status = 'reverted', reverted_at = NOW()`。

---

## 4. 目标智能拆解与多日精力自动排程（Goal Decomposition & Auto-Scheduling）

> **对应后端模块**：`services/server/internal/engine/goal_planner.go`、`services/server/internal/planning/decompose.go`  
> **接口契约**：`POST /api/v1/goals/{id}/decompose/preview`、`POST /api/v1/goals/{id}/decompose/commit`

### 4.1 混合协同架构
1. **科学拆解层（大模型优先 + 规则回退）**：
   - 用户选择推进频率（`daily` 每天推进 / `weekly_n` 每周 N 次）、单次时长（15–180 分钟）、排期周期（3–28 天）、偏好时段（`auto` / `morning` / `afternoon` / `evening`）与是否包含周末。
   - 开启 `useAi` 且已配置大模型时，调用 `aicapture.CompleteJSON` 按渐进阶段与高低认知负荷交替原则拆解出 `milestones`、`scientificPrinciples` 与 `sessions[]`（标记 `source = "llm_hybrid"`）；未配置、超时或格式校验未通过时，自动回退为四阶段科学规则算法（`基础奠基 → 核心攻坚 → 实践深化 → 复盘巩固`，标记 `source = "algorithm_fallback"` 与诚实的 `fallbackReason`）。
2. **多日精力自动排程引擎（`GoalPlannerEngine.Plan`）**：
   - 纯 Go 确定性计算，跨 `[startDay, min(startDay + horizonDays - 1, goal.deadline)]` 读取既有日程与逐日精力曲线（Day 1 使用真实 14 日穿戴与心境数据，后续天数基于昼夜节律基线与既有负荷预测）。
   - **选日阶段**：对 `weekly_n` 模式按 7 天周桶搜索最优日期子集，综合**间隔重复距离**（惩罚 `K <= 4` 时的连续两天扎堆）、**当日既有负荷余量**与**高峰精力匹配**。
   - **选槽阶段**：以 15 分钟步长在无冲突工作窗内按综合分（45% 认知负荷×精力匹配、20% 恢复缓冲余量、15% 反碎片化紧凑度、10% 偏好时段、10% 专注盾协调）选取最优落位；若无空闲槽则诚实标为未排期并说明原因。
3. **单事务全链路联动（`commit`）**：
   - 用户预览勾选确认后，服务端在单一 PostgreSQL 事务中按用户锁原子执行：
     - **更新目标步骤**：合并新里程碑并保留既有已完成步骤状态；
     - **生成关联微任务**：批量写入 `microtasks`（绑定 `goal_id`）；
     - **自动排入智能日历**：冲突校验后写入 `schedule_items`（`presentation.goalId` 绑定目标，`flexibility = 'flexible'`），天然联动**专注计时**、**复盘统计**（按 `goal_id` 聚合专注时长）与**日程救援**。
   - 提交后定向推送 `planning.updated` 与 `schedule.updated` / `energy.updated` 实时事件刷新多端视图。
