---
name: 时序 Shixu Android V2
description: 瓷青精密排版与横向分段标尺
colors:
  porcelain-top: "#EEF2F3"
  porcelain-bottom: "#E6ECEE"
  porcelain-card: "#FFFFFFF2"
  pine-primary: "#0E4D4A"
  obsidian-top: "#090F11"
  obsidian-bottom: "#0E171A"
  obsidian-card: "#132024EB"
  hero-light-start: "#0E4D4A"
  hero-light-end: "#0A3333"
  hero-dark-start: "#123D3B"
  hero-dark-end: "#0A2426"
  hero-text: "#F4FBFA"
  hero-muted-light: "#BFDAD7CC"
  hero-muted-dark: "#CBE4E2B8"
  hero-accent: "#2DD4BF"
  hero-on-accent: "#052220"
rounded:
  card: "22dp"
  hero: "26dp"
  focus-and-sheet: "28dp"
---

# Design System: 时序 Android V2

## Overview

Android Compose 的现行视觉系统：冷瓷雾画布、实感瓷卡、深松青决策主卡，深色切换为黑曜松青。专注、日程、精力、复盘、团队、AI 调度、设置和登录共用此语言。
**单屏单焦点。** 每屏最多一张深色决策主卡；核心数字左对齐，以横向刻度表达量与进度。
权威来源：`app/src/main/kotlin/app/shixu/core/ui/theme/ShixuTheme.kt`；下文组件路径均相对此 Kotlin 包根目录。前言八位色值采用 CSS RRGGBBAA，源码采用 Kotlin AARRGGBB。

## Colors

浅色用瓷白层次和松青主操作；深色用黑曜背景、松青灰卡与亮玉青主操作。`LocalShixuGlassTokens` 提供上表两套 hero 渐层、正文、次文、强调色和强调色上的文字，禁止组件自行替换为固定白色。
`LocalShixuSemanticColors` 区分峰值、平稳、偏累、透支：浅色依次为 `#059669 / #0284C7 / #D97706 / #E11D48`，深色为 `#34D399 / #38BDF8 / #FBBF24 / #FB7185`；用在数据档位与状态，不作装饰彩虹。

## Typography

显式排版角色采用系统 `SansSerif` 和 `tnum`；数字更新保持等宽。`TabularNumeralStyle` 用于组件中的数字补充样式。
`ShixuTypography` 字号/行高（sp）：displayLarge 50/56 Light；headlineMedium 26/32 Bold；headlineSmall 22/28 Bold；titleLarge 19/25 SemiBold；titleMedium 15.5/21 SemiBold；titleSmall 14/20 SemiBold。
正文 bodyLarge 16/24、bodyMedium 14/20、bodySmall 12/18；标签 labelLarge 13/18 SemiBold、labelMedium 12/16 Medium、labelSmall 11.5/14 Medium。
核心数字：专注最大 88sp ExtraLight（随可用宽度与字体缩放收敛），精力 66sp ExtraLight，复盘 62sp ExtraLight；团队窗口 34sp Light、人数 38sp Light。

## Layout

主内容以纵向卡片与紧凑行组织；精力曲线、团队交集时间轴、日程时间图分别保留自己的时间坐标。复盘指标和团队成员采用两列布局。
日历日视图用剩余高度承载独立滚动时间图；底部浮坞避让通过 `LocalShixuDockBottomPadding` 统一分配，避免尾部重复占位。浮坞四入口为专注、日程、精力、团队，右侧独立新增按钮。
交互热区至少 44dp；小图标可小于热区。共享圆钮与选择胶囊在 `core/ui/components/LiquidGlass.kt` 提供最小尺寸，主要操作采用 52–56dp 高度。

## Elevation & Depth

`LiquidGlassSurface` 默认 3dp 阴影、0.85dp 细边与轻微内高光，默认 `prismEdge = false`。瓷卡靠填充、细线和层次区分。
`core/ui/components/WorkbenchSurfaces.kt` 的 `WorkbenchHero` 使用主题渐层、右上角 18% 强调色径向光、白色 16%→4% 细边与 3dp 阴影；主卡内正文继承 hero 内容色。

## Shapes

主题阶梯为 10/14/18/22/28dp；常规 `WorkbenchCard` 使用 card，通用 `WorkbenchHero` 使用 hero，专注主卡与主要抽屉使用 focus-and-sheet。成员卡 16dp、登录输入框 14dp；胶囊负责轻操作与分段选择。

## Components

- `core/ui/components/WorkbenchSurfaces.kt`、`LiquidGlass.kt`：瓷卡、主卡、细分隔线、选择胶囊、抽屉头；`WorkbenchMotion.kt` 提供共享分段器 `WorkbenchSegments`。
- `feature/focus/FocusHeroCard.kt`：`FocusHeroCard`、逐位计时、`FocusTickRuler`、`FocusActionRow`。空闲为瓷卡，计时启动或已有进度后转为深色；分钟刻度取代圆球与环。
- `feature/schedule/CalendarControls.kt`、`CalendarTimeMap.kt`：双行工具栏、周条、真实精力色轨、当前时刻线与带语义侧条的日程块。`feature/schedule/RescueBottomSheet.kt` 展示选中方案的旧/新时段对比。
- `feature/energy/EnergyPrecisionCards.kt`：`EnergyScoreHero` 与 `EnergySegmentedRuler`，0/35/60/75/100 四段边界、白色游标。`HourlyEnergyCurveCard.kt` 支持点按/横拖查分，仅绘制实际点，缺失小时断开；保护窗来自真实 shields。
- `feature/review/ReviewCards.kt`：`ReviewCompletionCard` 用 20 格完成刻度；`ReviewEnergyCard` 为可选日期柱图，缺失记录留空；`ReviewMetricsGrid` 汇总真实响应字段。
- `feature/team/TeamPrecisionCards.kt`：`TeamWindowHero`、成员交集时间轴、`SanitizedMemberCard`；`TeamScreen.kt` 提供工作区、邀请码复制及共享档位。`TeamPresentation.kt` 控制忙闲、精力档位和标题的授权可见性。
- `feature/assistant/AssistantSheetContent.kt`、`AssistantProposalCard.kt`：主题化消息气泡、紧凑工具状态、语义侧条、独立时段对比槽与确认操作。
- `feature/settings/SettingsPreferenceCards.kt`、`SettingsScreen.kt`：身份与主题在前，随后是自动专注和 3/5/10/15 分钟提示胶囊、折叠偏好组；云端非预设分钟值保留自己的选项。
- `feature/auth/AuthScreen.kt`：左对齐品牌和四柱节律图标、登录/注册分段、显式字段标签、瓷卡输入与全宽主操作。

## Do's and Don'ts

- 使用真实会话、日程、精力、复盘和团队状态。没有完成率显示 `—`，没有忙闲数据明确说明；不补造分数、推荐、时间窗或平滑曲线。
- 保留同步新鲜度、来源与错误状态；云端偏好未读取时明确显示不可保存。推荐先展示，执行由对应确认操作触发。
- 团队只显示已授权的脱敏状态；`busy_only` 不显示精力档位，只有 `full_title` 可显示日程标题。原始心率与 HRV 不对团队公开；不将界面文案扩大为未经验证的存储保证。
- 不绘制圆形核心指标、计时球或彩虹描边；普通头像与圆形操作钮仍有用途。不要在同屏叠放第二张决策主卡。
- `rememberReducedMotion()` 读取系统动画时长缩放为零的设置：专注颜色切换立即完成、逐位滚动取消、水波/呼吸静止；精力游标立即定位，设置和登录展开取消过渡。
- 组件截图只证明组件级呈现；本文件不声明设备级验收、最终构建或单元测试通过。
