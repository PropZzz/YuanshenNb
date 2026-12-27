package planning

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/engine"
	"github.com/shixu-app/server/internal/schedule"
)

var (
	ErrScheduleOverlap = errors.New("scheduled session overlaps existing calendar item")
)

// EnergyInputLoader mirrors biometrics.LoadInput without introducing a package cycle.
type EnergyInputLoader func(context.Context, schedule.Querier, uuid.UUID, string, time.Time) (engine.EnergyComputeInput, error)

type DecomposeService struct {
	pool        *pgxpool.Pool
	planning    *Service
	energy      engine.EnergyEngine
	goalPlanner engine.GoalPlannerEngine
	loadEnergy  EnergyInputLoader
	resolver    aicapture.ProviderResolver
	aiTimeout   time.Duration
}

func NewDecomposeService(
	pool *pgxpool.Pool,
	planning *Service,
	energy engine.EnergyEngine,
	goalPlanner engine.GoalPlannerEngine,
	loadEnergy EnergyInputLoader,
	resolver aicapture.ProviderResolver,
	aiTimeout time.Duration,
) *DecomposeService {
	return &DecomposeService{
		pool:        pool,
		planning:    planning,
		energy:      energy,
		goalPlanner: goalPlanner,
		loadEnergy:  loadEnergy,
		resolver:    resolver,
		aiTimeout:   aiTimeout,
	}
}

func (s *DecomposeService) loadHabits(ctx context.Context, user uuid.UUID) []string {
	if s.pool == nil {
		return nil
	}
	var raw []byte
	if err := s.pool.QueryRow(ctx, "SELECT scheduling_habits FROM user_assistant_preferences WHERE user_id=$1", user).Scan(&raw); err != nil {
		return nil
	}
	var habits []string
	if json.Unmarshal(raw, &habits) != nil {
		return nil
	}
	return habits
}

func (s *DecomposeService) goalByID(ctx context.Context, q schedule.Querier, user, id uuid.UUID) (api.GoalDTO, error) {
	return scanGoal(q.QueryRow(ctx, "SELECT "+goalColumns+" FROM goals WHERE user_id=$1 AND id=$2", user, id))
}

func (s *DecomposeService) Preview(ctx context.Context, user, goalID uuid.UUID, req api.GoalDecomposePreviewRequest) (api.GoalDecomposePreviewResponse, error) {
	goal, err := s.goalByID(ctx, s.pool, user, goalID)
	if err != nil {
		return api.GoalDecomposePreviewResponse{}, err
	}

	now := time.Now().UTC()
	cadence := req.CadenceMode
	if cadence == "" {
		cadence = "weekly_n"
	}
	if cadence != "daily" && cadence != "weekly_n" {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}
	timesPerWeek := req.TimesPerWeek
	if cadence == "daily" {
		timesPerWeek = 7
	} else if timesPerWeek < 1 || timesPerWeek > 7 {
		timesPerWeek = 3
	}
	durationMin := req.SessionDurationMinutes
	if durationMin == 0 {
		durationMin = 45
	}
	if durationMin < 15 || durationMin > 180 {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}
	horizon := req.HorizonDays
	if horizon == 0 {
		horizon = 14
	}
	if horizon < 3 || horizon > 28 {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}
	includeWeekends := true
	if req.IncludeWeekends != nil {
		includeWeekends = *req.IncludeWeekends
	}
	period := req.PreferredPeriod
	if period == "" {
		period = "auto"
	}
	if period != "auto" && period != "morning" && period != "afternoon" && period != "evening" {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}
	useAI := true
	if req.UseAI != nil {
		useAI = *req.UseAI
	}

	// Load Day 1 energy input (provides user timezone + profile + real biometrics).
	firstDayInput, err := s.loadEnergy(ctx, s.pool, user, req.StartDay, now)
	if err != nil {
		return api.GoalDecomposePreviewResponse{}, err
	}
	loc, err := time.LoadLocation(firstDayInput.Profile.Timezone)
	if err != nil {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}
	startDay := req.StartDay
	if startDay == "" {
		startDay = now.In(loc).Format("2006-01-02")
		firstDayInput.LocalDay = startDay
	}
	startDate, err := time.ParseInLocation("2006-01-02", startDay, loc)
	if err != nil || startDate.Format("2006-01-02") != startDay {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}

	effectiveHorizon := horizon
	if goal.Deadline != nil && *goal.Deadline != "" {
		if dlDate, e := time.ParseInLocation("2006-01-02", *goal.Deadline, loc); e == nil && !dlDate.Before(startDate) {
			diff := int(math.Round(dlDate.Sub(startDate).Hours()/24)) + 1
			if diff < effectiveHorizon {
				effectiveHorizon = max(1, diff)
			}
		}
	}

	// Load existing schedules over full horizon.
	winFrom, _, err := engine.LocalDayWindowUTC(startDay, firstDayInput.Profile.Timezone)
	if err != nil {
		return api.GoalDecomposePreviewResponse{}, ErrValidation
	}
	winTo := winFrom.AddDate(0, 0, effectiveHorizon)
	existingDTO, err := schedule.List(ctx, s.pool, user, winFrom, winTo, false)
	if err != nil {
		return api.GoalDecomposePreviewResponse{}, err
	}
	existingEngine := schedule.ToEngine(existingDTO)

	// Build multi-day energy curves (Day 1 uses real biometrics; subsequent days use circadian + existing schedule load).
	multiCurve := []engine.HourlyEnergyPoint{}
	day1Energy, err := s.energy.ComputeSnapshot(ctx, firstDayInput)
	if err == nil {
		multiCurve = append(multiCurve, day1Energy.HourlyCurve...)
	}
	for i := 1; i < effectiveHorizon; i++ {
		dayKey := startDate.AddDate(0, 0, i).Format("2006-01-02")
		dStart, dEnd, e := engine.LocalDayWindowUTC(dayKey, firstDayInput.Profile.Timezone)
		if e != nil {
			continue
		}
		daySched := make([]engine.ScheduleItemSnapshot, 0)
		for _, it := range existingEngine {
			if it.StartAt.Before(dEnd) && it.EndAt.After(dStart) {
				daySched = append(daySched, it)
			}
		}
		daySnap, e := s.energy.ComputeSnapshot(ctx, engine.EnergyComputeInput{
			Now:          now,
			LocalDay:     dayKey,
			Profile:      firstDayInput.Profile,
			DaySchedules: daySched,
		})
		if e == nil {
			multiCurve = append(multiCurve, daySnap.HourlyCurve...)
		}
	}

	targetCount := estimateTargetSessions(startDate, effectiveHorizon, cadence, timesPerWeek, includeWeekends, now, firstDayInput.Profile.WorkScheduleProfile, loc)
	if targetCount < 1 {
		targetCount = 1
	}
	if targetCount > 28 {
		targetCount = 28
	}

	habits := s.loadHabits(ctx, user)
	blueprint := s.buildBlueprint(ctx, user, goal, cadence, timesPerWeek, durationMin, targetCount, firstDayInput.Profile.Chronotype, day1Energy, req.ExtraContext, habits, useAI)

	planOut, err := s.goalPlanner.Plan(ctx, engine.GoalPlanInput{
		Now:               now,
		StartDay:          startDay,
		HorizonDays:       horizon,
		GoalTitle:         goal.Title,
		GoalPriority:      string(goal.Priority),
		GoalDeadline:      goal.Deadline,
		CadenceMode:       engine.GoalCadenceMode(cadence),
		TimesPerWeek:      timesPerWeek,
		IncludeWeekends:   includeWeekends,
		PreferredPeriod:   engine.GoalPreferredPeriod(period),
		Templates:         blueprint.templates,
		Profile:           firstDayInput.Profile,
		MultiDayCurve:     multiCurve,
		ExistingSchedules: existingEngine,
	})
	if err != nil {
		return api.GoalDecomposePreviewResponse{}, err
	}

	steps := make([]api.GoalDecomposeStepPreview, 0, len(blueprint.steps))
	for _, st := range blueprint.steps {
		steps = append(steps, api.GoalDecomposeStepPreview{Title: st})
	}
	sessions := make([]api.GoalDecomposeSessionPreview, 0, len(planOut.Sessions))
	for _, ps := range planOut.Sessions {
		var tier *api.EnergyTier
		if ps.EnergyTier != nil {
			t := api.EnergyTier(*ps.EnergyTier)
			tier = &t
		}
		sessions = append(sessions, api.GoalDecomposeSessionPreview{
			Index:             ps.Index,
			PhaseTitle:        ps.PhaseTitle,
			StepTitle:         ps.StepTitle,
			Title:             ps.Title,
			Notes:             ps.Notes,
			DurationMinutes:   ps.DurationMinutes,
			CognitiveLoad:     api.CognitiveLoad(ps.CognitiveLoad),
			Category:          api.ScheduleCategory(ps.Category),
			AttributeTag:      ps.AttributeTag,
			Rationale:         ps.Rationale,
			Scheduled:         ps.Scheduled,
			StartAt:           ps.StartAt,
			EndAt:             ps.EndAt,
			LocalDay:          ps.LocalDay,
			EnergyScore:       ps.EnergyScore,
			EnergyTier:        tier,
			MatchScore:        ps.MatchScore,
			SlotReasonCode:    ps.ReasonCode,
			SlotReasonLabel:   ps.ReasonLabel,
			UnscheduledReason: ps.UnscheduledReason,
		})
	}
	tags := make([]api.ExplanationTag, 0, len(planOut.Metrics.ExplanationTags))
	for _, t := range planOut.Metrics.ExplanationTags {
		tags = append(tags, api.ExplanationTag{Code: t.Code, Tone: api.TagTone(t.Tone), Label: t.Label})
	}

	return api.GoalDecomposePreviewResponse{
		GoalID:               goal.ID,
		GoalTitle:            goal.Title,
		Source:               blueprint.source,
		Model:                blueprint.model,
		FallbackReason:       blueprint.fallbackReason,
		Overview:             blueprint.overview,
		ScientificPrinciples: blueprint.principles,
		StartDay:             planOut.StartDay,
		EndDay:               planOut.EndDay,
		HorizonDays:          planOut.HorizonDays,
		Steps:                steps,
		Sessions:             sessions,
		Metrics: api.GoalPlanMetricsDTO{
			AvgEnergyMatchScore: planOut.Metrics.AvgEnergyMatchScore,
			SpacingScore:        planOut.Metrics.SpacingScore,
			LoadBalanceScore:    planOut.Metrics.LoadBalanceScore,
			ScheduledCount:      planOut.Metrics.ScheduledCount,
			TotalSessions:       planOut.Metrics.TotalSessions,
			TotalMinutes:        planOut.Metrics.TotalMinutes,
			ExplanationTags:     tags,
		},
	}, nil
}

type decomposeBlueprint struct {
	source         string
	model          string
	fallbackReason string
	overview       string
	principles     []string
	steps          []string
	templates      []engine.GoalSessionTemplate
}

func estimateTargetSessions(startDate time.Time, effectiveHorizon int, cadence api.GoalCadenceMode, timesPerWeek int, includeWeekends bool, now time.Time, p engine.WorkScheduleProfile, loc *time.Location) int {
	eligible := 0
	for i := 0; i < effectiveHorizon; i++ {
		d := startDate.AddDate(0, 0, i)
		if !includeWeekends && (d.Weekday() == time.Saturday || d.Weekday() == time.Sunday) {
			continue
		}
		endLocal := time.Date(d.Year(), d.Month(), d.Day(), p.WorkEndMinute/60, p.WorkEndMinute%60, 0, 0, loc)
		if endLocal.After(now.In(loc)) {
			eligible++
		}
	}
	if eligible == 0 {
		eligible = effectiveHorizon
	}
	if cadence == "daily" {
		return eligible
	}
	weeks := float64(eligible) / 7.0
	if !includeWeekends {
		weeks = float64(eligible) / 5.0
	}
	count := int(math.Round(weeks * float64(timesPerWeek)))
	if count < 1 {
		count = 1
	}
	if count > eligible {
		count = eligible
	}
	return count
}

func (s *DecomposeService) buildBlueprint(
	ctx context.Context,
	user uuid.UUID,
	goal api.GoalDTO,
	cadence api.GoalCadenceMode,
	timesPerWeek, durationMin, targetCount int,
	chronotype engine.Chronotype,
	day1Energy engine.EnergyComputeOutput,
	extraContext string,
	habits []string,
	useAI bool,
) decomposeBlueprint {
	if !useAI {
		return buildScientificFallbackPlan(goal, cadence, timesPerWeek, durationMin, targetCount, "已按你的选择使用规则算法拆解")
	}
	if s.resolver == nil {
		return buildScientificFallbackPlan(goal, cadence, timesPerWeek, durationMin, targetCount, "当前未配置大模型，已使用科学规则算法拆解")
	}

	timeout := s.aiTimeout
	if timeout <= 0 || timeout > 15*time.Second {
		timeout = 15 * time.Second
	}
	callCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	resolved, err := s.resolver.Resolve(callCtx, user)
	if err != nil || resolved.Provider == nil || !resolved.Provider.Capabilities().Text || resolved.Client == nil {
		return buildScientificFallbackPlan(goal, cadence, timesPerWeek, durationMin, targetCount, "当前未启用大模型服务，已回退为科学规则算法")
	}

	systemPrompt := `你是「时序智配」里的贴心规划伙伴，说话温柔、自然、有活人感，像朋友陪用户一起把大目标拆成轻松好上手的小步子，帮用户缓解焦虑、建立成就感。
要求：
1. 生成正好 targetSessionCount 条 sessions，循序渐进地安排阶段（比如：先热身 → 专注推进 → 动手练练 → 轻松回顾）。
2. 每条 session 都要具体好执行（一看就知道打开做什么，别写空泛口号），难易穿插搭配 cognitiveLoad（high/medium/low），别一路都是费脑的硬仗。
3. durationMinutes 取值 15~180，围绕用户期望的 sessionDurationMinutes 灵活调整。
4. category 只能是 deep_work | routine | recovery；attributeTag 只能是 review | coding | research | routine | study | homework | exam | project | recovery。
5. milestones 给出 3~8 个清晰好懂的阶段小目标，与 sessions 阶段相呼应。
6. 表达必须柔和温暖、像真人聊天，overview、rationale 和 scientificPrinciples 严禁出现“认知负荷梯度、最大化产出、核心攻坚、间隔重复、执行闭环、基线估算”等教科书式硬词，多用“好上手、不累人、歇口气、隔几天再巩固”这类亲切说法。
7. 只返回严格 JSON 对象，不要 markdown。`

	existingSteps := make([]string, 0, len(goal.Steps))
	for _, st := range goal.Steps {
		existingSteps = append(existingSteps, st.Title)
	}
	payload := map[string]any{
		"goalTitle":              goal.Title,
		"goalDescription":        goal.Description,
		"goalPriority":           goal.Priority,
		"goalDeadline":           goal.Deadline,
		"existingSteps":          existingSteps,
		"cadenceMode":            cadence,
		"timesPerWeek":           timesPerWeek,
		"sessionDurationMinutes": durationMin,
		"targetSessionCount":     targetCount,
		"chronotype":             chronotype,
		"todayEnergyScore":       day1Energy.Score,
		"todayEnergyTier":        day1Energy.Tier,
		"schedulingHabits":       habits,
		"extraContext":           strings.TrimSpace(extraContext),
	}
	userJSON, _ := json.Marshal(payload)
	schema := map[string]any{
		"type": "object",
		"properties": map[string]any{
			"overview":             map[string]any{"type": "string"},
			"scientificPrinciples": map[string]any{"type": "array", "items": map[string]any{"type": "string"}},
			"milestones":           map[string]any{"type": "array", "items": map[string]any{"type": "string"}},
			"sessions": map[string]any{
				"type": "array",
				"items": map[string]any{
					"type": "object",
					"properties": map[string]any{
						"phaseTitle":      map[string]any{"type": "string"},
						"stepTitle":       map[string]any{"type": "string"},
						"title":           map[string]any{"type": "string"},
						"notes":           map[string]any{"type": "string"},
						"durationMinutes": map[string]any{"type": "integer"},
						"cognitiveLoad":   map[string]any{"type": "string", "enum": []string{"high", "medium", "low"}},
						"category":        map[string]any{"type": "string", "enum": []string{"deep_work", "routine", "recovery"}},
						"attributeTag":    map[string]any{"type": "string", "enum": []string{"review", "coding", "research", "routine", "study", "homework", "exam", "project", "recovery"}},
						"rationale":       map[string]any{"type": "string"},
					},
					"required":             []string{"phaseTitle", "stepTitle", "title", "notes", "durationMinutes", "cognitiveLoad", "category", "attributeTag", "rationale"},
					"additionalProperties": false,
				},
			},
		},
		"required":             []string{"overview", "scientificPrinciples", "milestones", "sessions"},
		"additionalProperties": false,
	}

	res, err := aicapture.CompleteJSON(callCtx, resolved, systemPrompt, string(userJSON), "goal_decomposition", schema, 0.5)
	if err != nil {
		return buildScientificFallbackPlan(goal, cadence, timesPerWeek, durationMin, targetCount, "大模型请求超时或暂不可用，已自动回退为科学规则算法")
	}

	var parsed struct {
		Overview             string   `json:"overview"`
		ScientificPrinciples []string `json:"scientificPrinciples"`
		Milestones           []string `json:"milestones"`
		Sessions             []struct {
			PhaseTitle      string `json:"phaseTitle"`
			StepTitle       string `json:"stepTitle"`
			Title           string `json:"title"`
			Notes           string `json:"notes"`
			DurationMinutes int    `json:"durationMinutes"`
			CognitiveLoad   string `json:"cognitiveLoad"`
			Category        string `json:"category"`
			AttributeTag    string `json:"attributeTag"`
			Rationale       string `json:"rationale"`
		} `json:"sessions"`
	}
	if json.Unmarshal(res.RawJSON, &parsed) != nil || len(parsed.Sessions) == 0 {
		return buildScientificFallbackPlan(goal, cadence, timesPerWeek, durationMin, targetCount, "大模型返回格式未通过校验，已自动回退为科学规则算法")
	}

	templates := make([]engine.GoalSessionTemplate, 0, targetCount)
	for i, raw := range parsed.Sessions {
		if i >= targetCount {
			break
		}
		title := clipText(raw.Title, 200)
		if title == "" {
			continue
		}
		dur := raw.DurationMinutes
		if dur < 15 {
			dur = durationMin
		}
		if dur > 180 {
			dur = 180
		}
		// Snap duration to 5-min multiples for cleaner calendar blocks.
		dur = max(15, int(math.Round(float64(dur)/5.0))*5)
		load := engine.CognitiveLoad(raw.CognitiveLoad)
		if load != engine.LoadHigh && load != engine.LoadMedium && load != engine.LoadLow {
			load = engine.LoadMedium
		}
		cat := engine.ScheduleCategory(raw.Category)
		if cat != engine.CategoryDeepWork && cat != engine.CategoryRoutine && cat != engine.CategoryRecovery {
			cat = engine.CategoryDeepWork
		}
		tag := sanitizeTag(raw.AttributeTag, goal.Title)
		templates = append(templates, engine.GoalSessionTemplate{
			PhaseTitle:      clipText(raw.PhaseTitle, 40),
			StepTitle:       clipText(raw.StepTitle, 120),
			Title:           title,
			Notes:           clipText(raw.Notes, 500),
			DurationMinutes: dur,
			CognitiveLoad:   load,
			Category:        cat,
			AttributeTag:    tag,
			Rationale:       clipText(raw.Rationale, 200),
		})
	}
	if len(templates) == 0 {
		return buildScientificFallbackPlan(goal, cadence, timesPerWeek, durationMin, targetCount, "大模型未生成有效任务项，已回退为科学规则算法")
	}

	steps := make([]string, 0, 12)
	seen := map[string]bool{}
	for _, st := range parsed.Milestones {
		v := clipText(st, 200)
		if v != "" && !seen[v] {
			seen[v] = true
			steps = append(steps, v)
		}
		if len(steps) >= 12 {
			break
		}
	}
	if len(steps) == 0 {
		for _, t := range templates {
			if t.StepTitle != "" && !seen[t.StepTitle] {
				seen[t.StepTitle] = true
				steps = append(steps, t.StepTitle)
			}
			if len(steps) >= 8 {
				break
			}
		}
	}

	principles := make([]string, 0, 6)
	for _, p := range parsed.ScientificPrinciples {
		v := clipText(p, 80)
		if v != "" {
			principles = append(principles, v)
		}
		if len(principles) >= 6 {
			break
		}
	}
	if len(principles) == 0 {
		principles = []string{"渐进式负荷递增", "间隔重复巩固", "高低负荷交替"}
	}
	overview := clipText(parsed.Overview, 300)
	if overview == "" {
		overview = fmt.Sprintf("已经按你的节奏把「%s」拆成了 %d 段小安排，顺手排进了精力比较好的空档。", goal.Title, len(templates))
	}

	return decomposeBlueprint{
		source:     "llm_hybrid",
		model:      res.Model,
		overview:   overview,
		principles: principles,
		steps:      steps,
		templates:  templates,
	}
}

func buildScientificFallbackPlan(goal api.GoalDTO, cadence api.GoalCadenceMode, timesPerWeek, durationMin, targetCount int, reason string) decomposeBlueprint {
	tag := inferAttributeTag(goal.Title + " " + goal.Description)
	phases := []struct {
		name      string
		step      string
		action    string
		load      engine.CognitiveLoad
		category  engine.ScheduleCategory
		rationale string
	}{
		{"先热身", "先理清大方向和手头资料", "理清方向与资料", engine.LoadMedium, engine.CategoryDeepWork, "刚开始不用太绷紧，花点时间摸清脉络更容易进入状态"},
		{"专注推进", "挑出重点一块块啃下来", "专注推进重点内容", engine.LoadHigh, engine.CategoryDeepWork, "这段比较费脑，特意放进你精力较好的时候来做"},
		{"动手练练", "试着做点小产出顺便加深印象", "动手练习与输出", engine.LoadHigh, engine.CategoryDeepWork, "亲手做一遍比光看更容易记住，也更有成就感"},
		{"轻松回顾", "回头看看哪里还不熟、顺手整理", "轻松回顾与整理", engine.LoadLow, engine.CategoryRoutine, "排在状态平稳的时候慢慢回顾，不给脑子太大压力"},
	}

	templates := make([]engine.GoalSessionTemplate, 0, targetCount)
	stepSet := map[string]bool{}
	steps := make([]string, 0, 4)

	// Reuse existing incomplete goal steps first when present.
	incompleteSteps := make([]string, 0, len(goal.Steps))
	for _, st := range goal.Steps {
		if !st.Completed && strings.TrimSpace(st.Title) != "" {
			incompleteSteps = append(incompleteSteps, strings.TrimSpace(st.Title))
		}
	}

	for i := 0; i < targetCount; i++ {
		pIdx := 0
		if targetCount > 1 {
			pIdx = min(len(phases)-1, (i*len(phases))/targetCount)
		}
		ph := phases[pIdx]
		// Every 4th session switches to light review to prevent burnout.
		if i > 0 && (i+1)%4 == 0 {
			ph = phases[3]
		}
		stepTitle := ph.step
		title := fmt.Sprintf("%s：%s（第 %d 次）", goal.Title, ph.action, i+1)
		if len(incompleteSteps) > 0 {
			st := incompleteSteps[i%len(incompleteSteps)]
			stepTitle = st
			title = fmt.Sprintf("%s · %s", st, ph.action)
		}
		dur := durationMin
		if ph.load == engine.LoadLow && durationMin >= 45 {
			dur = max(25, durationMin-15)
		}
		if !stepSet[stepTitle] {
			stepSet[stepTitle] = true
			steps = append(steps, stepTitle)
		}
		templates = append(templates, engine.GoalSessionTemplate{
			PhaseTitle:      ph.name,
			StepTitle:       stepTitle,
			Title:           clipText(title, 200),
			Notes:           fmt.Sprintf("所属目标：%s · 阶段：%s", goal.Title, ph.name),
			DurationMinutes: dur,
			CognitiveLoad:   ph.load,
			Category:        ph.category,
			AttributeTag:    tag,
			Rationale:       ph.rationale,
		})
	}

	cadenceDesc := "每天 1 次"
	if cadence == "weekly_n" {
		cadenceDesc = fmt.Sprintf("每周 %d 次", timesPerWeek)
	}
	return decomposeBlueprint{
		source:         "algorithm_fallback",
		fallbackReason: reason,
		overview:       fmt.Sprintf("按你定的「%s · 每次 %d 分钟」，帮你把「%s」拆成了 %d 段好上手的小安排。费脑的放精力好的时候，轻松的穿插着来，慢慢推进不着急。", cadenceDesc, durationMin, goal.Title, len(templates)),
		principles:     []string{"先易后难好上手", "难易穿插不硬扛", "隔几天巩固更稳", "费脑事放精力好时"},
		steps:          steps,
		templates:      templates,
	}
}

func (s *DecomposeService) Commit(ctx context.Context, user, goalID uuid.UUID, req api.GoalDecomposeCommitRequest) (api.GoalDecomposeCommitResponse, time.Time, time.Time, error) {
	if !req.SyncGoalSteps && !req.CreateMicrotasks && !req.CreateSchedules {
		return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, ErrValidation
	}
	if req.CreateMicrotasks || req.CreateSchedules {
		if len(req.Sessions) == 0 || len(req.Sessions) > 60 {
			return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, ErrValidation
		}
	}
	if req.SyncGoalSteps && len(req.Steps) > 100 {
		return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, ErrValidation
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
	}
	defer tx.Rollback(ctx)

	var lockedUser uuid.UUID
	if err = tx.QueryRow(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", user).Scan(&lockedUser); err != nil {
		return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, notFound(err)
	}
	goal, err := scanGoal(tx.QueryRow(ctx, "SELECT "+goalColumns+" FROM goals WHERE user_id=$1 AND id=$2 FOR UPDATE", user, goalID))
	if err != nil {
		return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
	}

	if req.SyncGoalSteps && len(req.Steps) > 0 {
		merged := mergeGoalSteps(goal.Steps, req.Steps, req.ReplaceExistingSteps)
		goal.Steps = merged
		if err := normalizeGoal(&goal); err != nil {
			return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
		}
		goal, err = scanGoal(tx.QueryRow(ctx, "UPDATE goals SET steps=$3 WHERE user_id=$1 AND id=$2 RETURNING "+goalColumns, user, goalID, goal.Steps))
		if err != nil {
			return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
		}
	}

	createdTasks := []api.MicrotaskDTO{}
	if req.CreateMicrotasks {
		for _, sess := range req.Sessions {
			tags := []string{"目标拆解"}
			for _, t := range sess.Tags {
				tags = append(tags, t)
			}
			taskReq := api.CreateMicrotaskRequest{
				GoalID:          &goal.ID,
				Title:           sess.Title,
				Description:     sess.Notes,
				DurationMinutes: sess.DurationMinutes,
				Priority:        goal.Priority,
				CognitiveLoad:   sess.CognitiveLoad,
				Tags:            tags,
			}
			created, e := insertTask(ctx, tx, user, taskReq)
			if e != nil {
				return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, e
			}
			createdTasks = append(createdTasks, created)
		}
	}

	createdSchedules := []api.ScheduleItemDTO{}
	var minStart, maxEnd time.Time
	var zone string
	if req.CreateSchedules {
		if err = tx.QueryRow(ctx, "SELECT timezone FROM users WHERE id=$1", user).Scan(&zone); err != nil {
			return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
		}
		loc, _ := time.LoadLocation(zone)
		if loc == nil {
			loc = time.UTC
		}
		for _, sess := range req.Sessions {
			if sess.StartAt == nil || sess.EndAt == nil {
				continue
			}
			startUTC, endUTC := sess.StartAt.UTC(), sess.EndAt.UTC()
			if !endUTC.After(startUTC) || strings.TrimSpace(sess.Title) == "" || utf8.RuneCountInString(sess.Title) > 200 {
				return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, ErrValidation
			}
			cat := sess.Category
			if cat != "deep_work" && cat != "meeting" && cat != "recovery" && cat != "routine" && cat != "urgent" {
				cat = "deep_work"
			}
			load := sess.CognitiveLoad
			if load != "high" && load != "medium" && load != "low" {
				load = "medium"
			}
			if !req.AllowOverlap {
				var exists bool
				err = tx.QueryRow(ctx, "SELECT EXISTS(SELECT 1 FROM schedule_items WHERE user_id=$1 AND status<>'cancelled' AND time_range && tstzrange($2,$3,'[)'))", user, startUTC, endUTC).Scan(&exists)
				if err != nil {
					return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
				}
				if exists {
					return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, ErrScheduleOverlap
				}
			}
			var deadline *time.Time
			if goal.Deadline != nil && *goal.Deadline != "" {
				if d, e := time.ParseInLocation("2006-01-02", *goal.Deadline, loc); e == nil {
					dl := d.AddDate(0, 0, 1).Add(-time.Minute).UTC()
					if dl.After(endUTC) {
						deadline = &dl
					}
				}
			}
			pres := &api.SchedulePresentation{
				AttributeTag: sanitizeTag(sess.AttributeTag, goal.Title),
				GoalID:       goal.ID.String(),
				GoalTitle:    goal.Title,
			}
			var item api.ScheduleItemDTO
			err = tx.QueryRow(
				ctx,
				"INSERT INTO schedule_items(user_id,title,notes,category,cognitive_load,flexibility,start_at,end_at,deadline_at,reminder_minutes,presentation) VALUES($1,$2,$3,$4,$5,'flexible',$6,$7,$8,10,$9) RETURNING id,user_id,workspace_id,meeting_proposal_id,title,notes,category,cognitive_load,flexibility,status,start_at,end_at,duration_minutes,deadline_at,reminder_minutes,created_at,updated_at,presentation",
				user, strings.TrimSpace(sess.Title), sess.Notes, cat, load, startUTC, endUTC, deadline, pres,
			).Scan(&item.ID, &item.UserID, &item.WorkspaceID, &item.MeetingProposalID, &item.Title, &item.Notes, &item.Category, &item.CognitiveLoad, &item.Flexibility, &item.Status, &item.StartAt, &item.EndAt, &item.DurationMinutes, &item.DeadlineAt, &item.ReminderMinutes, &item.CreatedAt, &item.UpdatedAt, &item.Presentation)
			if err != nil {
				return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
			}
			createdSchedules = append(createdSchedules, item)
			if minStart.IsZero() || startUTC.Before(minStart) {
				minStart = startUTC
			}
			if endUTC.After(maxEnd) {
				maxEnd = endUTC
			}
		}
	}

	var baselineDay, baselineVersion string
	if !minStart.IsZero() {
		loc, _ := time.LoadLocation(zone)
		if loc == nil {
			loc = time.UTC
		}
		baselineDay = minStart.In(loc).Format("2006-01-02")
		if from, to, e := engine.RescueWindowUTC(baselineDay, zone); e == nil {
			if items, e2 := schedule.List(ctx, tx, user, from, to, false); e2 == nil {
				baselineVersion = engine.ComputeBaselineVersion(baselineDay, schedule.ToEngine(items))
			}
		}
	}

	if err = tx.Commit(ctx); err != nil {
		return api.GoalDecomposeCommitResponse{}, time.Time{}, time.Time{}, err
	}
	return api.GoalDecomposeCommitResponse{
		Goal:              goal,
		CreatedMicrotasks: createdTasks,
		CreatedSchedules:  createdSchedules,
		BaselineLocalDay:  baselineDay,
		BaselineVersion:   baselineVersion,
	}, minStart, maxEnd, nil
}

func mergeGoalSteps(existing []api.GoalStep, incoming []api.GoalDecomposeStepPreview, replace bool) []api.GoalStep {
	completedByTitle := map[string]api.GoalStep{}
	for _, st := range existing {
		completedByTitle[strings.TrimSpace(st.Title)] = st
	}
	out := make([]api.GoalStep, 0, len(existing)+len(incoming))
	seen := map[string]bool{}
	if !replace {
		for _, st := range existing {
			t := strings.TrimSpace(st.Title)
			if t == "" || seen[t] {
				continue
			}
			seen[t] = true
			out = append(out, st)
			if len(out) >= 100 {
				return out
			}
		}
	}
	for _, st := range incoming {
		t := strings.TrimSpace(st.Title)
		if t == "" || seen[t] {
			continue
		}
		seen[t] = true
		if prev, ok := completedByTitle[t]; ok {
			out = append(out, prev)
		} else {
			out = append(out, api.GoalStep{ID: uuid.NewString(), Title: clipText(t, 240), Completed: false})
		}
		if len(out) >= 100 {
			break
		}
	}
	return out
}

func inferAttributeTag(text string) string {
	lower := strings.ToLower(text)
	switch {
	case containsAny(lower, "代码", "编程", "开发", "算法", "工程", "go", "python", "react", "java", "leetcode", "coding"):
		return "coding"
	case containsAny(lower, "考试", "考研", "期末", "刷题", "备考", "cet", "雅思", "托福", "exam"):
		return "exam"
	case containsAny(lower, "论文", "调研", "阅读", "文献", "研究", "research"):
		return "research"
	case containsAny(lower, "复盘", "总结", "回顾", "review"):
		return "review"
	case containsAny(lower, "作业", "练习", "实验", "homework"):
		return "homework"
	case containsAny(lower, "项目", "上线", "交付", "方案", "project"):
		return "project"
	case containsAny(lower, "学习", "课程", "读书", "单词", "英语", "study"):
		return "study"
	default:
		return "project"
	}
}

func sanitizeTag(tag, fallbackText string) string {
	switch tag {
	case "review", "collaboration", "coding", "research", "routine", "study", "homework", "exam", "meeting", "project", "recovery":
		return tag
	default:
		return inferAttributeTag(fallbackText)
	}
}

func containsAny(s string, subs ...string) bool {
	for _, sub := range subs {
		if strings.Contains(s, sub) {
			return true
		}
	}
	return false
}

func clipText(s string, maxRunes int) string {
	s = strings.TrimSpace(s)
	if utf8.RuneCountInString(s) <= maxRunes {
		return s
	}
	return string([]rune(s)[:maxRunes])
}
