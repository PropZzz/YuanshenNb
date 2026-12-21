# 02 · 穿戴设备接入与个人精力保护引擎

> **对应后端模块**：`services/server/internal/biometrics/`、`services/server/internal/engine/energy.go`  
> **物理交接契约**：[services/server/internal/engine/contracts.go](../services/server/internal/engine/contracts.go)  
> **对应 Android 模块**：`apps/android/core/health/`、`apps/android/core/ble/`  
> **目标**：把异构穿戴硬件数据安全、稳定地转为可解释的个人精力电量与 24h 节律曲线，为个人保护与团队协同提供客观输入。

---

## 1. 穿戴设备三路接入架构（统一入库，诚实打标）

所有来源最终标准化为统一的 `BiometricSample` 写入 `biometric_samples` 表，并通过 `source_type` 严格区分数据可信度与展示标签：

```text
┌─────────────────────────────────────────────────────────────────────┐
│                     Android 客户端采集层                             │
│  [1] Health Connect SDK       [2] BLE GATT (0x180D)   [3] Demo Replay│
│  • 睡眠/分期/RHR/HRV/热量     • 实时心率 & RR 间期      • 研发/答辩回放 │
│  • WorkManager 每 15m 增量    • 前台服务/实时流聚合     • 显式标记来源 │
└──────────────┬───────────────────────────┬──────────────────┬────────┘
               │                           │                  │
               └─────────────┬─────────────┴──────────────────┘
                             ▼ POST /api/v1/biometrics/samples/batch
┌─────────────────────────────────────────────────────────────────────┐
│                    Go 服务端入库与标准化层                           │
│  • 物理合理性清洗（剔除 HR < 30 或 > 220、HRV > 250ms 等伪影）        │
│  • 强制非空 external_id + (user_id, source_type, metric_type,        │
│    external_id) 完整唯一索引 uq_biometrics_external 100% 幂等去重    │
│  • 触发用户 energy_profiles 基线更新 & energy_snapshots 同步重算     │
└─────────────────────────────────────────────────────────────────────┘
```

### 1.1 主力生产通道：Android Health Connect SDK
- **接入条件**：来源应用必须实际向 Health Connect 写入记录，本应用再按授权范围读取。不能根据手表品牌、系统已配对名称或 Health Connect 已授权推断已有设备数据；某款厂商应用是否提供写入通道需按手机、应用版本和账户地区实测。
- **申请权限集合（最小必要原则）**：
  - `HeartRateRecord`（READ）
  - `HeartRateVariabilityRmssdRecord`（READ）
  - `RestingHeartRateRecord`（READ）
  - `SleepSessionRecord`（READ，含 `stages` 分期明细）
  - `ActiveCaloriesBurnedRecord`（READ）
- **增量同步机制**：
  - 首次授权拉取最近 **14 天**历史数据用于快速建立个人生理基线（`hrv_baseline_ms`、`rhr_baseline_bpm`）。
  - 保存 Health Connect `ChangesToken` 于本地 `DataStore`；后续由 `WorkManager` 每 15 分钟（以及 App 回到前台时）执行 `getChanges(token)` 增量拉取；若 Token 过期（系统超过 30 天未拉取），自动回退到按最近 48 小时时间窗兜底重拉，依托服务端 `external_id` 唯一索引自动去重。
- **状态与来源展示**：SDK 可用、读取权限、最近一次实际读取、Room 新增入队数、服务端接收/去重确认数及当前待上传数分别呈现；已授权不代表读到记录，读到并入队也不代表已上传。Health Connect 的 `DataOrigin.packageName` 可解析成来源应用名称，无法查询标签时回退显示包名；多个来源并列标为“来源应用”，不解释为手环硬件型号。蓝牙设备名称取自手机系统当前连接状态，不通过来源应用名称猜测硬件型号。

### 1.2 保留但未启用的原生 BLE GATT 管道 (`0x180D`)

当前客户端已移除搜索、连接与重连入口，改为只显示手机系统公开报告的已连接设备名称；精力页与全局协调器不再调用此管道。以下为保留实现的协议说明，不表示当前产品会建立 BLE 连接或采集实时心率。
- **发现与连接边界**：系统已配对/其他应用的 GATT 已连设备可作为候选名称，但不能视为本应用已连接。每轮主动扫描独立保存是否收到该地址广播及广播的可连接标记，与已配对来源分别展示。连接过程区分链路建立、服务发现、通知订阅、实际收到样本；订阅成功仍无样本时显示等待数据，不生成心率或上传成功记录。经典蓝牙通话连接不能证明标准心率 GATT 可连接。
- **适用场景**：支持佩戴标准心率带/支持广播标准 Heart Rate Service (`0x0000180D-0000-1000-8000-00805f9b34fb`) 的运动手表，在现场演示或深度工作期间做**分钟级实时压力监测**。
- **解析协议（Characteristic `0x2A37` Heart Rate Measurement）**：
  - 按蓝牙 SIG 规范解析 Flags 字节：提取 `uint8` 或 `uint16` 心率值，以及可选的 **RR-Interval 列表**（单位 `1/1024` 秒 → 换算为毫秒 `rr_ms = raw * 1000.0 / 1024.0`）。
- **端侧信号去噪与聚合**：
  - 剔除连续 RR 间期跳变超过 25% 的运动/接触伪影；
  - 每 60 秒滑窗计算一次 `RMSSD`：
    $$\text{RMSSD} = \sqrt{\frac{1}{N-1}\sum_{i=1}^{N-1}(RR_{i+1} - RR_i)^2}$$
  - 将 1 分钟均值 `heart_rate` 与计算得到的 `hrv_rmssd` 打包批量上报，避免每跳一次写一次库。

### 1.3 受控测试回放通道：`replay_demo`
- **适用场景**：团队 Web 开发者本地联调、无可用穿戴硬件测试环境或评审试用。
- **红线约束**：必须由用户/开发者显式触发 `POST /api/v1/biometrics/replay-seed`（可选预设场景：`well_rested` 充沛状态、`sleep_deprived` 睡眠不足、`high_stress` 连续高压），所有记录强制标记 `source_type = 'replay_demo'`，且 Web/Android 顶部状态胶囊必须清晰显示 **“回放测试源”** 字样，绝不冒充真实手环。

### 1.4 三路数据源 `external_id` 确定性生成规范（100% 离线重试幂等）
数据库 `biometric_samples.external_id` 为 `TEXT NOT NULL`，并建有非部分唯一索引 `uq_biometrics_external (user_id, source_type, metric_type, external_id)`。为保证 Android Room 离线队列在弱网超时重传、或服务端重跑回放种子时 100% 幂等去重，三路来源必须按以下确定性规范构造 `external_id`：

| `source_type` | `external_id` 格式规范 | 示例 |
| --- | --- | --- |
| `health_connect` | 标量记录直接使用 Health Connect `Record.metadata.id`；拆分的 `sleep_stage` 子片段或 `HeartRateRecord` 内部采样点使用 `hc:{recordUid}:{subType}:{recordedAtEpochSec}` | `hc:9f8e7d6c:stage:1763420400` |
| `ble_gatt` | `ble:{deviceHash}:{metricType}:{recordedAtEpochSec}`（其中 `deviceHash` 为蓝牙设备 MAC/标识符的 SHA-256 前 8 位 hex，`recordedAtEpochSec` 为对齐到 60 秒聚合窗口起点的 Unix 秒级时间戳） | `ble:a1b2c3d4:hrv_rmssd:1763452800` |
| `replay_demo` | `replay:{scenario}:{day}:{metricType}:{idx}`（其中 `scenario` 为预设场景名，`day` 为 `YYYY-MM-DD`，`idx` 为确定性序号） | `replay:high_stress:2026-11-18:hrv_rmssd:0` |

---

## 2. 精力电量与 24h 节律计算模型（V3 双状态生物物理-认知动力学引擎）

后端精力引擎以 $\Delta t = 15\text{ 分钟}$ 状态空间步进，对指定时刻 $t$ 输出统一精力分数 $E(t) \in [0, 100]$（保留整型展示）与四个等级：
- `peak`（$80\text{–}100$）：适合深度创作、复杂架构、高负荷攻关会议
- `steady`（$55\text{–}79$）：适合常规开发、日常评审与协作沟通
- `strained`（$35\text{–}54$）：建议只做低负荷事务或轻量同步，插入恢复缓冲
- `depleted`（$0\text{–}34$）：强制预警，触发过载救援与休息保护

### 2.1 双状态玻璃盒可解释公式

$$E(t) = \operatorname{clamp}\!\Big(0,\; 100,\; R_{\text{homeo}}(t) + A_{\text{ready}} + \big(C(t) - W(t)\big) - D_{\text{gross}}(t) + R_{\text{recov}}(t) + M_{\text{mood}}(t)\Big)$$

其中 `Drivers` 返回精确对账的拆解值，并附带可选诊断字段（`sleepDebtMinutes`、`sleepEfficiency`、`napDurationMinutes`、`sleepInertiaPenalty`、`liveStressDrainScore`、`focusLoadDrainScore`、`moodAdjustmentScore`、`contextSwitchCount`）：

#### 模块 A：主睡眠/小睡分离、睡眠效率与多日睡眠债 $R_{\text{homeo}}(t)$
- **主睡眠 vs 日间小睡分离**：将 14 天内间隔 $< 60$ 分钟的 `sleep_session` 合并为睡眠片段，每日取有效睡眠时长最长者（排除仅 11:00 后 $\le 120$ 分钟的单独小睡）作为主睡眠；主睡眠醒后出现的 $10\text{–}180$ 分钟片段识别为**日间小睡（Nap）**，正向回充稳态储备并清除急性认知疲劳，不再覆盖主睡眠。
- **睡眠效率（WASO）与分期加权**：结合 `sleep_stage = 'awake'` 与片段间隙计算有效睡眠时长 $\text{TST}$ 与睡眠效率 $\text{SE}=\text{TST}/\text{TIB}$，叠加深睡（目标 $18\%$）与 REM（目标 $20\%$）结构系数得到有效恢复分钟数 $M_{\text{eff}}$。
- **多日累积睡眠债（Unified Model / SAFTE 思路）**：沿过去 13 日按每日衰减系数 $\lambda=0.78$ 累积睡眠债 $\text{Debt}$，动态调节今日储备天花板 $R_{\max} \in [72, 100]$；清醒后按 Borbély Process S（$\tau=24\text{h}$）自然衰减，醒前夜间显示休眠低谷而非虚假高分。

#### 模块 B：晨起静息自主神经准备度 $A_{\text{ready}} \in [-18, +9]$（Plews $\ln\text{RMSSD}$ + RHR）
- **严格隔离静息样本与日内实时样本**：主睡眠时段或上午 12:00 前的 `hrv_rmssd` 用于计算每日静息准备度；工作期日内 HRV 送入模块 D 仅影响当下及后续时段，不反向污染上午历史曲线。
- **$\ln(\text{RMSSD})$ + Winsorized-EWMA + MAD + 小样本展宽**：对历史静息 RMSSD 取自然对数，经截尾 EWMA 中心与稳健离散度（$1.4826\times\text{MAD}$）及小样本展宽系数 $w(n)$（3 天基线 $2.20\times$ 渐进收敛）计算 $z_{\text{HRV}}$，联合静息心率漂移 $\Delta_{\text{RHR}}$ 以非对称 $\tanh$ 映射生成 $A_{\text{ready}}$（历史不足 3 天不臆造相对偏差）。

#### 模块 C：相位自适应双谐波昼夜节律 $C(t)$ 与苏醒惯性 $W(t)$
- **真实作息相位锚定（MSF）**：近 7 日存在 $\ge 3$ 晚主睡眠时，以圆均值计算个人睡眠中点 $\text{MSF}$ 与 `Chronotype` 先验融合，并按入睡时刻标准差（Social Jetlag）评估节律规律度（`circadianRegularityScore`）与振幅衰减系数 $\eta \in [0.85, 1.0]$。
- **24h + 12h 双谐波警觉波**：$C(h) = \eta\big[11.5\cos\frac{2\pi(h-\phi_{24})}{24} - 8.5\cos\frac{4\pi(h-\phi_{12,\text{dip}})}{24}\big]$，自然形成上午主峰、午后低谷（Post-Lunch Dip）、下午次峰与夜间谷底。
- **苏醒惯性 $W(t)$**：主睡眠醒后前 2 小时呈指数衰减（$15\cdot e^{-\Delta t/0.5\text{h}}$）；日间小睡醒后按短/长午睡施加轻量惯性。

#### 模块 D：认知负荷、切换税、实时穿戴压力与站内行为闭环
- **二维日程消耗与平滑连续加速**：基础速率（`high=7.2`、`medium=4.0`、`low=1.6` / 小时）× 类别倍率（`urgent=1.25×`、`meeting=1.20×`、`deep_work=1.0×`、`routine=0.8×`）× 平滑连续无休倍率（90 分钟后平滑递增至 `1.65×`，消除硬断崖）；30 分钟内跨任务切换叠加 `+2.0` 上下文切换税。总负荷按 **30% 永久稳态消耗 + 70% 可恢复急性认知疲劳** 分流。
- **实时心率 / 活动热量 / 日内 HRV 生理压力**：对已发生时段（$\le \text{Now}$）落入 15 分钟桶内的 `heart_rate`（Karvonen $\% \text{HRR} > 35\%$）、`active_calories`（按区间比例分摊）与显著抑制的日内 `hrv_rmssd` 折算局部生理压力，实时扣减当前及后续储备。
- **实测专注与心境/呼吸闭环**：
  - `focus_sessions`：未排程的真实专注会话自动计入认知消耗（`flow=6.4/h`、`countdown=5.2/h`），与既有日程重叠时不重复双扣；
  - `mood_entries`：完成的 `breathing` 呼吸练习即时清除急性认知疲劳（`-5.5`）；主观心境打卡按 3 小时半衰期提供温和软校准（`[-10, +6]`，有实时穿戴基线时权重降至 `0.75×`），且**绝不伪装或修改 `data_freshness`**。
- **差异化恢复**：显式 `recovery` 块即时高效清零急性疲劳；自然空闲空档达到用户配置的 `min_recovery_buffer_min` 后按指数衰减温和回补（由于急性疲劳非负，休息天然不会凭空制造睡眠恢复）。

### 2.2 `energy_snapshots` 重算的四类触发源
为保证精力分数与 24h 曲线不仅反映清晨生理基线，还能实时响应日内日程、实测专注与心境/呼吸恢复，服务端在以下 **4 类事件** 发生时触发 `EnergyEngine.ComputeSnapshot` 并持久化最新 `energy_snapshots`：

1. **触发源 ①：生理样本批量入库或回放种子写入**（下发 `energy.updated`）
   - 接口：`POST /api/v1/biometrics/samples/batch`、`POST /api/v1/biometrics/replay-seed`
   - 影响：更新近 14 日稳健滑动生理基线（`hrv_baseline_ms`、`rhr_baseline_bpm`），重算睡眠债、准备度、实时心率/热量压力与 `data_freshness`。
2. **触发源 ②：个人日程变更、救援采纳/撤销或团队会议确认/回执**（下发 `energy.updated`）
   - 接口：`POST/PATCH/DELETE /api/v1/schedule/items`、`POST /api/v1/schedule/rescue/apply`、`POST /api/v1/schedule/rescue/undo`、`POST /api/v1/workspaces/{id}/meetings/confirm`、`POST /api/v1/workspaces/{id}/meetings/{proposalId}/respond`
   - 影响：实时改变认知负荷、切换税、恢复缓冲与 `focus_shields`/`overload_alert`。
3. **触发源 ③：个人精力与节律档案修改**（下发 `energy.updated`）
   - 接口：`PUT /api/v1/energy/profile`（或修改 `users.timezone`）
   - 影响：改变昼夜节律先验、工作日边界、自定义心流窗与最小恢复缓冲时长。
4. **触发源 ④：实测专注会话落库与心境/呼吸记录变更**（通过既有 `planning.updated` 静默触发客户端刷新）
   - 接口：`POST /api/v1/focus/sessions`、`POST/DELETE /api/v1/mood/entries`
   - 影响：将真实专注消耗、呼吸恢复与主观心境软校准同步持久化至对应本地日期的 `energy_snapshots`。

### 2.3 `hourly_curve` 与 `diagnostics` 结构规范
- **`hourly_curve`（用户本地自然日整点带 UTC 时间戳点位）**：
  - `hourlyCurve` 严格覆盖目标 `localDay` 在 `profile.timezone` 下的**本地自然日所有整点小时** `[dayStartLocal, nextDayStartLocal)`（通过 `engine.LocalDayWindowUTC` 计算；常规日期 24 个点位，DST 切换日 23 或 25 个点位），每个元素均包含显式 RFC 3339 UTC 整点起始时间戳：
  - `BiometricSampleInput` / `BiometricSampleDTO` 对 `metricType = 'sleep_stage'` 提供强类型可选字段 `sleepStage?: 'deep' | 'rem' | 'light' | 'awake'`。
  ```json
  [
    {
      "hourStartAt": "2026-11-18T01:00:00Z",
      "score": 84,
      "tier": "peak"
    }
  ]
  ```
- **`diagnostics`（穿戴同步与基线诊断对象）**：
  供客户端顶部穿戴状态抽屉展示真实同步诊断信息，结构固定为：
  ```json
  {
    "lastSyncedAt": "2026-11-18T00:45:12Z",
    "primarySource": "health_connect",
    "baselineReadyDays": 14,
    "hrvBaselineMs": 58.4,
    "rhrBaselineBpm": 59.0,
    "modelConfidence": 0.95,
    "estimatedSleepMidpointHour": 3.25,
    "circadianRegularityScore": 91.5
  }
  ```
  - 当无任何穿戴样本（`data_freshness = 'baseline_only'`）时，`lastSyncedAt`、`primarySource`、`hrvBaselineMs`、`rhrBaselineBpm` 为 `null`（或省略），`baselineReadyDays` 为 `0`，`modelConfidence` 诚实反映低置信度（`0.35–0.45`）。

---

## 3. 数据新鲜度降级规则（永不伪造）

| 判定条件 | `data_freshness` | 计算行为 | 前端展示要求 |
| --- | --- | --- | --- |
| 过去 2 小时内有 `health_connect` 或 `ble_gatt` 样本 | `live_wearable` | 启用全量 V3 动力学 + 实时心率/热量/HRV 压力 | 绿点徽标：“穿戴实时同步中” |
| 过去 24–48 小时内有真实睡眠/晨起 HRV 样本 | `recent_wearable` | 24h 内睡眠与静息 HRV 生效；超 24h 过期不伪装当日实测 | 蓝绿徽标：“今日穿戴基线已加载” |
| 最新有效样本来自 `replay_demo` | `replay_demo` | 使用回放数据跑全量 V3 公式 | 琥珀徽标：“模拟回放数据（仅供演示）” |
| 账号无任何生理样本或超过 48 小时无新数据 | `baseline_only` | 按健康作息先验（7.5h 睡眠、中性 HRV）+ 节律/日程/专注/心境推演 | 灰标：“未连接穿戴，当前为节律基线估算” |

---

## 4. 保护窗口生成与过载预警触发条件

1. **自动推荐“深度专注保护盾”（Focus Shield）**：
   - 每日扫描未来 24 小时预测曲线，找出 $E(t) \ge 75$ 且连续 $\ge 90$ 分钟的峰值区间，结合用户 `preferred_focus_windows`，若未被硬锁定日程占用，则标记为推荐保护窗口并存入 `energy_snapshots.focus_shields`；在团队视图投影中展示为 `focus_shield` 状态。
2. **穿戴疲劳过载触发救援（`wearable_fatigue`）**：
   - 当满足以下任意一条时，后端写入 `energy_snapshots.overload_alert` 并向用户推送**精力保护建议**（不静默改表，弹窗给用户确认）：
     - 当前精力分 $E(\text{now}) < 40$，且未来 2 小时内排有 `high` 负荷的 `flexible` 任务；
     - 连续 2 天晨间 $\ln(\text{RMSSD})$ 显著低于个人稳健基线（经小样本展宽），且当日计划会议总时长超过 4 小时；
     - 近几日累积睡眠债 $\ge 180$ 分钟、当前精力 $< 50$ 且未来 3 小时内仍有高负荷弹性任务；
     - 实时穿戴生理压力累计消耗 $\ge 8.0$ 分、当前精力 $< 50$ 且未来 2 小时内仍有工作日程。
   - 触发后用户可一键打开救援对比抽屉，由救援引擎生成 `protect_recovery` 等三套预演方案，建议将高负荷任务延后至下一高峰窗或插入恢复缓冲。
