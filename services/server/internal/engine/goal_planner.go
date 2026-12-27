package engine

import (
	"context"
	"fmt"
	"math"
	"sort"
	"time"
)

type goalPlannerEngine struct{}

// NewGoalPlannerEngine returns a stateless, deterministic multi-day energy-aware
// auto-scheduler for decomposed goal sessions.
func NewGoalPlannerEngine() GoalPlannerEngine { return goalPlannerEngine{} }

func (goalPlannerEngine) Plan(ctx context.Context, in GoalPlanInput) (GoalPlanOutput, error) {
	if err := ctx.Err(); err != nil {
		return GoalPlanOutput{}, err
	}
	if in.Now.IsZero() {
		return GoalPlanOutput{}, fmt.Errorf("now must be explicit")
	}
	loc, err := validateProfile(in.Profile.WorkScheduleProfile)
	if err != nil {
		return GoalPlanOutput{}, err
	}
	if in.HorizonDays < 1 || in.HorizonDays > 28 {
		return GoalPlanOutput{}, fmt.Errorf("horizonDays must be between 1 and 28")
	}
	if len(in.Templates) == 0 {
		return GoalPlanOutput{}, fmt.Errorf("at least one goal session template is required")
	}
	if in.CadenceMode != GoalCadenceDaily && in.CadenceMode != GoalCadenceWeeklyN {
		return GoalPlanOutput{}, fmt.Errorf("invalid cadence mode %q", in.CadenceMode)
	}
	timesPerWeek := in.TimesPerWeek
	if in.CadenceMode == GoalCadenceDaily {
		timesPerWeek = 7
	}
	if timesPerWeek < 1 || timesPerWeek > 7 {
		return GoalPlanOutput{}, fmt.Errorf("timesPerWeek must be between 1 and 7")
	}
	period := in.PreferredPeriod
	if period == "" {
		period = GoalPeriodAuto
	}
	if period != GoalPeriodAuto && period != GoalPeriodMorning && period != GoalPeriodAfternoon && period != GoalPeriodEvening {
		return GoalPlanOutput{}, fmt.Errorf("invalid preferred period %q", period)
	}

	startDate, err := time.ParseInLocation("2006-01-02", in.StartDay, loc)
	if err != nil || startDate.Format("2006-01-02") != in.StartDay {
		return GoalPlanOutput{}, fmt.Errorf("invalid startDay %q", in.StartDay)
	}

	effectiveDays := in.HorizonDays
	deadlinePassed := false
	deadlineCapped := false
	if in.GoalDeadline != nil && *in.GoalDeadline != "" {
		dlDate, err := time.ParseInLocation("2006-01-02", *in.GoalDeadline, loc)
		if err != nil || dlDate.Format("2006-01-02") != *in.GoalDeadline {
			return GoalPlanOutput{}, fmt.Errorf("invalid goalDeadline %q", *in.GoalDeadline)
		}
		if dlDate.Before(startDate) {
			deadlinePassed = true
		} else {
			diffDays := int(math.Round(dlDate.Sub(startDate).Hours()/24)) + 1
			if diffDays < effectiveDays {
				effectiveDays = maxInt(1, diffDays)
				deadlineCapped = true
			}
		}
	}

	buffer := in.Profile.MinRecoveryBufferMin
	if buffer <= 0 {
		buffer = 15
	}
	gp := goalPlanner{
		ctx:     ctx,
		in:      in,
		loc:     loc,
		buffer:  time.Duration(buffer) * time.Minute,
		period:  period,
		endDate: startDate.AddDate(0, 0, effectiveDays-1),
	}

	// Build eligible days list.
	allDays := make([]time.Time, 0, effectiveDays)
	for i := 0; i < effectiveDays; i++ {
		d := startDate.AddDate(0, 0, i)
		if !in.IncludeWeekends && (d.Weekday() == time.Saturday || d.Weekday() == time.Sunday) {
			continue
		}
		// Skip days that have already completely ended.
		w := workWindow(d, in.Profile.WorkScheduleProfile, loc)
		if !w.end.After(in.Now) {
			continue
		}
		allDays = append(allDays, d)
	}
	if len(allDays) == 0 && !in.IncludeWeekends {
		// Fall back to including weekends if weekday-only leaves zero days before deadline.
		for i := 0; i < effectiveDays; i++ {
			d := startDate.AddDate(0, 0, i)
			w := workWindow(d, in.Profile.WorkScheduleProfile, loc)
			if w.end.After(in.Now) {
				allDays = append(allDays, d)
			}
		}
	}

	// Prepare occupied intervals from active existing schedules.
	occupied := make([]interval, 0, len(in.ExistingSchedules)+len(in.Templates))
	heavyByDay := map[string]int{}
	activeSchedules := []ScheduleItemSnapshot{}
	for _, it := range sortedSchedules(in.ExistingSchedules) {
		if !activeItem(it) {
			continue
		}
		activeSchedules = append(activeSchedules, it)
		occupied = append(occupied, interval{it.StartAt, it.EndAt})
		if it.Category != CategoryRecovery && (it.CognitiveLoad == LoadHigh || it.CognitiveLoad == LoadMedium) {
			dayKey := it.StartAt.In(loc).Format("2006-01-02")
			heavyByDay[dayKey] += int(it.EndAt.Sub(it.StartAt) / time.Minute)
		}
	}
	gp.existing = activeSchedules

	// Group eligible days into 7-day buckets anchored at startDate.
	buckets := [][]time.Time{}
	bucketMap := map[int][]time.Time{}
	bucketOrder := []int{}
	for _, d := range allDays {
		weekIdx := int(math.Floor(d.Sub(startDate).Hours() / (7 * 24)))
		if weekIdx < 0 {
			weekIdx = 0
		}
		if _, ok := bucketMap[weekIdx]; !ok {
			bucketOrder = append(bucketOrder, weekIdx)
		}
		bucketMap[weekIdx] = append(bucketMap[weekIdx], d)
	}
	sort.Ints(bucketOrder)
	for _, idx := range bucketOrder {
		buckets = append(buckets, bucketMap[idx])
	}

	// Determine target days using spacing + daily load + energy peak quality.
	selectedDays := []time.Time{}
	for _, bucket := range buckets {
		var k int
		if in.CadenceMode == GoalCadenceDaily {
			k = len(bucket)
		} else {
			rawK := int(math.Round(float64(timesPerWeek) * float64(len(bucket)) / 7.0))
			if rawK < 1 {
				rawK = 1
			}
			k = rawK
			if k > len(bucket) {
				k = len(bucket)
			}
		}
		chosen := gp.selectDaysInWeek(bucket, k, startDate, heavyByDay, occupied)
		selectedDays = append(selectedDays, chosen...)
	}

	// Cap sessions to the chosen template list if caller explicitly supplied exact session count.
	sessionCount := len(selectedDays)
	if sessionCount == 0 {
		sessionCount = len(in.Templates)
	}
	if len(in.Templates) > 0 && len(selectedDays) > len(in.Templates) {
		// Cycle templates cleanly when planning longer than template list.
		sessionCount = len(selectedDays)
	}

	out := GoalPlanOutput{
		StartDay:    in.StartDay,
		EndDay:      gp.endDate.Format("2006-01-02"),
		HorizonDays: effectiveDays,
		Sessions:    make([]PlannedGoalSession, 0, sessionCount),
		Metrics: GoalPlanMetrics{
			ExplanationTags: []ExplanationTag{},
		},
	}

	var totalMatch, totalMinutes, scheduledCount int
	scheduledDays := []time.Time{}
	scheduledDaySet := map[string]bool{}
	dayLoadCounts := map[string]int{}

	for idx := 0; idx < sessionCount; idx++ {
		if err := ctx.Err(); err != nil {
			return out, err
		}
		tpl := in.Templates[idx%len(in.Templates)]
		durMin := tpl.DurationMinutes
		if durMin < 15 {
			durMin = 15
		}
		if durMin > 180 {
			durMin = 180
		}
		cat := tpl.Category
		if cat == "" {
			cat = CategoryDeepWork
		}
		load := tpl.CognitiveLoad
		if !validLoad(load) {
			load = LoadMedium
		}
		totalMinutes += durMin

		ps := PlannedGoalSession{
			Index:           idx,
			PhaseTitle:      tpl.PhaseTitle,
			StepTitle:       tpl.StepTitle,
			Title:           tpl.Title,
			Notes:           tpl.Notes,
			DurationMinutes: durMin,
			CognitiveLoad:   load,
			Category:        cat,
			AttributeTag:    tpl.AttributeTag,
			Rationale:       tpl.Rationale,
		}

		if idx >= len(selectedDays) {
			ps.UnscheduledReason = "所选周期内没有足够的可用工作日"
			out.Sessions = append(out.Sessions, ps)
			continue
		}

		targetDay := selectedDays[idx]
		slot, placed := gp.findBestSlotOnDay(targetDay, durMin, load, cat, occupied)
		if !placed {
			// Fallback to another day in the same 7-day bucket that doesn't already have this goal's session.
			weekIdx := int(math.Floor(targetDay.Sub(startDate).Hours() / (7 * 24)))
			if weekIdx < 0 {
				weekIdx = 0
			}
			for _, alt := range bucketMap[weekIdx] {
				altKey := alt.Format("2006-01-02")
				if altKey == targetDay.Format("2006-01-02") || scheduledDaySet[altKey] {
					continue
				}
				if s, ok := gp.findBestSlotOnDay(alt, durMin, load, cat, occupied); ok {
					slot, placed = s, true
					targetDay = alt
					break
				}
			}
		}

		if !placed {
			ps.LocalDay = targetDay.Format("2006-01-02")
			ps.UnscheduledReason = fmt.Sprintf("%s 那天排得有点满了，可以试试缩短一点时长或换个时间", ps.LocalDay)
			out.Sessions = append(out.Sessions, ps)
			continue
		}

		sUTC, eUTC := slot.start.UTC(), slot.end.UTC()
		sc := slot.avgEnergy
		t := slot.tier
		dayKey := targetDay.Format("2006-01-02")
		ps.Scheduled = true
		ps.StartAt = &sUTC
		ps.EndAt = &eUTC
		ps.LocalDay = dayKey
		ps.EnergyScore = &sc
		ps.EnergyTier = &t
		ps.MatchScore = slot.matchScore
		ps.ReasonCode = slot.reasonCode
		ps.ReasonLabel = slot.reasonLabel

		occupied = append(occupied, interval{sUTC, eUTC})
		scheduledDays = append(scheduledDays, targetDay)
		scheduledDaySet[dayKey] = true
		dayLoadCounts[dayKey] += durMin
		if load == LoadHigh || load == LoadMedium {
			heavyByDay[dayKey] += durMin
		}
		totalMatch += slot.matchScore
		scheduledCount++
		out.Sessions = append(out.Sessions, ps)
	}

	out.Metrics.TotalSessions = len(out.Sessions)
	out.Metrics.ScheduledCount = scheduledCount
	out.Metrics.TotalMinutes = totalMinutes
	if scheduledCount > 0 {
		out.Metrics.AvgEnergyMatchScore = int(math.Round(float64(totalMatch) / float64(scheduledCount)))
	}
	out.Metrics.SpacingScore = computeSpacingScore(scheduledDays, in.CadenceMode, timesPerWeek)
	out.Metrics.LoadBalanceScore = computeLoadBalanceScore(dayLoadCounts, heavyByDay)

	if out.Metrics.AvgEnergyMatchScore >= 80 {
		out.Metrics.ExplanationTags = append(out.Metrics.ExplanationTags, ExplanationTag{Code: "ENERGY_ALIGNED", Tone: TonePositive, Label: "费脑的事都放进状态好的时段啦"})
	} else if scheduledCount > 0 {
		out.Metrics.ExplanationTags = append(out.Metrics.ExplanationTags, ExplanationTag{Code: "ENERGY_BALANCED", Tone: ToneNeutral, Label: "已经帮你避开了容易犯困的低谷"})
	}
	if in.CadenceMode == GoalCadenceWeeklyN && out.Metrics.SpacingScore >= 80 {
		out.Metrics.ExplanationTags = append(out.Metrics.ExplanationTags, ExplanationTag{Code: "SPACED_REPETITION", Tone: TonePositive, Label: "隔几天安排一次，学得更轻松"})
	}
	if deadlineCapped {
		out.Metrics.ExplanationTags = append(out.Metrics.ExplanationTags, ExplanationTag{Code: "DEADLINE_CAPPED", Tone: ToneNeutral, Label: fmt.Sprintf("已按截止日 %s 贴心收紧了安排", *in.GoalDeadline)})
	}
	if deadlinePassed {
		out.Metrics.ExplanationTags = append(out.Metrics.ExplanationTags, ExplanationTag{Code: "DEADLINE_PASSED", Tone: ToneWarning, Label: "原来的截止日过啦，从今天起帮你重新排"})
	}
	if scheduledCount < len(out.Sessions) {
		out.Metrics.ExplanationTags = append(out.Metrics.ExplanationTags, ExplanationTag{Code: "PARTIAL_CAPACITY", Tone: ToneWarning, Label: fmt.Sprintf("还有 %d 项暂时排不开，可以手动挑个空档", len(out.Sessions)-scheduledCount)})
	}
	return out, nil
}

type goalPlanner struct {
	ctx      context.Context
	in       GoalPlanInput
	loc      *time.Location
	buffer   time.Duration
	period   GoalPreferredPeriod
	endDate  time.Time
	existing []ScheduleItemSnapshot
}

type goalSlotCandidate struct {
	start, end  time.Time
	avgEnergy   int
	tier        EnergyTier
	matchScore  int
	totalScore  float64
	reasonCode  string
	reasonLabel string
}

func (gp *goalPlanner) selectDaysInWeek(bucket []time.Time, k int, _ time.Time, heavyByDay map[string]int, occupied []interval) []time.Time {
	if k <= 0 || len(bucket) == 0 {
		return nil
	}
	if k >= len(bucket) {
		return append([]time.Time(nil), bucket...)
	}

	// Score each day individually by free capacity + best energy match.
	dayScores := make([]float64, len(bucket))
	for i, d := range bucket {
		dayKey := d.Format("2006-01-02")
		heavy := float64(heavyByDay[dayKey])
		loadPenalty := clamp((heavy-180)*0.18, 0, 45)
		slot, ok := gp.findBestSlotOnDay(d, 45, LoadHigh, CategoryDeepWork, occupied)
		energyScore := 0.0
		if !ok {
			energyScore = -80.0
		} else {
			energyScore = float64(slot.matchScore)
		}
		dayScores[i] = energyScore - loadPenalty
	}

	// Search best k-subset (len(bucket) <= 7, so at most C(7,3) = 35 subsets).
	idealGap := float64(len(bucket)) / float64(k)
	var bestIdx []int
	bestTotal := math.Inf(-1)
	cur := make([]int, 0, k)
	var dfs func(pos int)
	dfs = func(pos int) {
		if len(cur) == k {
			score := 0.0
			for _, idx := range cur {
				score += dayScores[idx]
			}
			// Spacing bonus/penalty.
			for j := 1; j < len(cur); j++ {
				gap := float64(cur[j] - cur[j-1])
				if k <= 4 && gap == 1 {
					score -= 32.0
				}
				score += 18.0 * (1.0 - math.Min(1.0, math.Abs(gap-idealGap)/idealGap))
			}
			if bestIdx == nil || score > bestTotal+1e-9 {
				bestTotal = score
				bestIdx = append([]int(nil), cur...)
			}
			return
		}
		need := k - len(cur)
		for i := pos; i <= len(bucket)-need; i++ {
			cur = append(cur, i)
			dfs(i + 1)
			cur = cur[:len(cur)-1]
		}
	}
	dfs(0)

	out := make([]time.Time, len(bestIdx))
	for i, idx := range bestIdx {
		out[i] = bucket[idx]
	}
	return out
}

func (gp *goalPlanner) inPreferredFocus(start, end time.Time) bool {
	for _, w := range gp.in.Profile.PreferredFocusWindows {
		ws := localMinute(start, w.StartMinute, gp.loc)
		we := localMinute(start, w.EndMinute, gp.loc)
		if !start.Before(ws) && !end.After(we) {
			return true
		}
	}
	return false
}

func (gp *goalPlanner) preferredPeriodScore(start time.Time) float64 {
	hour := float64(start.In(gp.loc).Hour()) + float64(start.In(gp.loc).Minute())/60.0
	switch gp.period {
	case GoalPeriodMorning:
		if hour < 12.0 {
			return 100
		}
		if hour < 14.0 {
			return 55
		}
		return 20
	case GoalPeriodAfternoon:
		if hour >= 12.0 && hour < 17.5 {
			return 100
		}
		if hour >= 10.0 && hour < 19.0 {
			return 60
		}
		return 25
	case GoalPeriodEvening:
		if hour >= 17.5 {
			return 100
		}
		if hour >= 15.0 {
			return 65
		}
		return 25
	default: // auto follows chronotype prior softly
		switch gp.in.Profile.Chronotype {
		case ChronotypeMorningLark:
			if hour < 12.0 {
				return 95
			}
			return 65
		case ChronotypeNightOwl:
			if hour >= 14.0 {
				return 95
			}
			return 65
		default:
			return 80
		}
	}
}

func (gp *goalPlanner) findBestSlotOnDay(day time.Time, durMin int, load CognitiveLoad, cat ScheduleCategory, occupied []interval) (goalSlotCandidate, bool) {
	w := workWindow(day, gp.in.Profile.WorkScheduleProfile, gp.loc)
	dur := time.Duration(durMin) * time.Minute
	begin := ceilQuarter(later(w.start, gp.in.Now))
	if begin.Add(dur).After(w.end) {
		return goalSlotCandidate{}, false
	}
	var best goalSlotCandidate
	found := false

	for at := begin; !at.Add(dur).After(w.end); at = at.Add(15 * time.Minute) {
		end := at.Add(dur)
		conflict := false
		for _, occ := range occupied {
			if overlaps(at, end, occ.start, occ.end) {
				conflict = true
				break
			}
		}
		if conflict {
			continue
		}

		// Compute average & worst energy across interval.
		sum, count := 0, 0
		worst := TierPeak
		for step := at; step.Before(end); step = step.Add(15 * time.Minute) {
			sc := curveScoreAt(gp.in.MultiDayCurve, step, gp.in.Profile.WorkScheduleProfile, gp.loc)
			t := curveTierAt(gp.in.MultiDayCurve, step, gp.in.Profile.WorkScheduleProfile, gp.loc)
			sum += sc
			count++
			if tierRank(t) < tierRank(worst) {
				worst = t
			}
		}
		avgScore := int(math.Round(float64(sum) / float64(maxInt(1, count))))
		avgTier := scoreTier(avgScore)
		inPref := gp.inPreferredFocus(at, end)
		aff := energyAffinity(load, avgScore, worst, inPref)

		// Recovery margin score: reward >= buffer gap from neighbors.
		gapBefore, gapAfter := 240.0, 240.0
		shieldOverlap := false
		for _, it := range gp.existing {
			if it.Flexibility == FlexibilityFocusShield && overlaps(at, end, it.StartAt, it.EndAt) {
				shieldOverlap = true
			}
		}
		for _, occ := range occupied {
			if !occ.end.After(at) {
				if d := at.Sub(occ.end).Minutes(); d < gapBefore {
					gapBefore = d
				}
			}
			if !occ.start.Before(end) {
				if d := occ.start.Sub(end).Minutes(); d < gapAfter {
					gapAfter = d
				}
			}
		}
		bufMin := float64(gp.buffer / time.Minute)
		recScore := 100.0
		if gapBefore < bufMin {
			recScore -= 30
		}
		if gapAfter < bufMin {
			recScore -= 30
		}
		recScore = clamp(recScore, 20, 100)

		// Anti-fragmentation compactness: prefer touching work boundary or keeping clean gap.
		compact := 80.0
		minEdge := math.Min(at.Sub(w.start).Minutes(), w.end.Sub(end).Minutes())
		if minEdge <= 15 || gapBefore == bufMin || gapAfter == bufMin {
			compact = 100.0
		} else if gapBefore >= 60 && gapAfter >= 60 && (gapBefore+gapAfter) >= 180 {
			compact = 45.0
		}

		periodScore := gp.preferredPeriodScore(at)
		shieldScore := 80.0
		if shieldOverlap {
			shieldScore = 10.0
		} else if load == LoadHigh && inPref && cat == CategoryDeepWork {
			shieldScore = 100.0
		}

		total := 0.45*aff + 0.20*recScore + 0.15*compact + 0.10*periodScore + 0.10*shieldScore
		if !found || total > best.totalScore+1e-9 {
			code, label := slotReason(load, avgTier, avgScore, inPref, gp.period)
			best = goalSlotCandidate{
				start:       at,
				end:         end,
				avgEnergy:   avgScore,
				tier:        avgTier,
				matchScore:  int(math.Round(clamp(aff, 0, 100))),
				totalScore:  total,
				reasonCode:  code,
				reasonLabel: label,
			}
			found = true
		}
	}
	return best, found
}

func slotReason(load CognitiveLoad, tier EnergyTier, score int, inPref bool, period GoalPreferredPeriod) (string, string) {
	if load == LoadHigh && tier == TierPeak {
		if inPref {
			return "GOAL_SLOT_PREF_PEAK", fmt.Sprintf("正好在你喜欢的专注时段，精力也很足（大约 %d 分）", score)
		}
		return "GOAL_SLOT_PEAK", fmt.Sprintf("挑了你精力最足的时候来做这件费脑的事（大约 %d 分）", score)
	}
	if load == LoadLow && tier == TierSteady {
		return "GOAL_SLOT_STEADY_SAVE_PEAK", fmt.Sprintf("放在轻松平稳的空档，把精力好的时段留给更难的事（大约 %d 分）", score)
	}
	if period != GoalPeriodAuto {
		return "GOAL_SLOT_PREFERRED_PERIOD", fmt.Sprintf("顺着你偏好的时间挑的空档，不和别的安排撞车（大约 %d 分）", score)
	}
	return "GOAL_SLOT_ENERGY_MATCH", fmt.Sprintf("帮你挑了个有缓冲、做起来比较舒服的空档（大约 %d 分）", score)
}

func computeSpacingScore(days []time.Time, mode GoalCadenceMode, timesPerWeek int) int {
	if len(days) <= 1 || mode == GoalCadenceDaily || timesPerWeek >= 5 {
		return 95
	}
	sorted := append([]time.Time(nil), days...)
	sort.Slice(sorted, func(i, j int) bool { return sorted[i].Before(sorted[j]) })
	ideal := 7.0 / float64(maxInt(1, timesPerWeek))
	total := 0.0
	for i := 1; i < len(sorted); i++ {
		gap := sorted[i].Sub(sorted[i-1]).Hours() / 24.0
		if gap < 1.5 {
			total += 45.0
		} else {
			total += clamp(100.0-math.Abs(gap-ideal)*18.0, 55, 100)
		}
	}
	return int(math.Round(total / float64(len(sorted)-1)))
}

func computeLoadBalanceScore(dayGoalMin map[string]int, heavyByDay map[string]int) int {
	if len(dayGoalMin) == 0 {
		return 0
	}
	penalty := 0.0
	for day, total := range heavyByDay {
		if dayGoalMin[day] == 0 {
			continue
		}
		if total > 360 {
			penalty += 25
		} else if total > 270 {
			penalty += 12
		}
	}
	return int(clamp(math.Round(100-penalty/float64(len(dayGoalMin))), 40, 100))
}
