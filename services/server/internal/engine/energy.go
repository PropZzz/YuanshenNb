package engine

import (
	"context"
	"fmt"
	"math"
	"sort"
	"strings"
	"time"
)

type energyEngine struct{}

// NewEnergyEngine returns a deterministic, stateless V3 biophysical-cognitive energy engine.
func NewEnergyEngine() EnergyEngine { return energyEngine{} }

const (
	stepMinutes       = 15
	stepHours         = 0.25
	defaultSleepNeed  = 450.0
	debtDecayPerDay   = 0.78
	maxAcuteFatigue   = 38.0
	maxPermLoadDrain  = 28.0
	moodHalfLifeHours = 3.0
)

type robustBaseline struct {
	days      int
	center    float64 // Winsorized-EWMA center (ln(ms) for HRV, bpm for RHR)
	robustSD  float64 // 1.4826 * MAD with floor
	rawValues []float64
}

type sleepEpisode struct {
	sessions        []interval
	start, end      time.Time
	tibMinutes      float64
	tstMinutes      float64
	wasoMinutes     float64
	efficiency      float64
	hasStages       bool
	stageQuality    float64
	effectiveMinute float64
}

type stateSnapshot struct {
	at              time.Time
	score           int
	rHomeo          float64
	autonomic       float64
	circadian       float64
	inertia         float64
	grossDrain      float64
	recovered       float64
	liveStressDrain float64
	focusLoadDrain  float64
	moodAdjust      float64
	contextSwitches int
}

type energyModel struct {
	in             EnergyComputeInput
	loc            *time.Location
	start, end     time.Time
	samples        []BiometricSampleInput
	schedules      []ScheduleItemSnapshot
	focusSessions  []FocusSessionInput
	moodEntries    []MoodEntryInput
	freshness      DataFreshness
	diagnostics    EnergySourceDiagnostics
	todayMainSleep *sleepEpisode
	dayNaps        []sleepEpisode
	napMinutes     int
	prevDebtMin    float64
	totalDebtMin   *int
	rMax           float64
	rSleepWake     float64
	wakeTime       time.Time
	hasSleepData   bool
	hrvBase        robustBaseline // in ln(RMSSD) space
	rhrBase        robustBaseline // in bpm space
	restingHRV     *float64
	latestHRV      *float64
	restingRHR     *float64
	autonomic      float64
	msfHour        float64
	circadianEta   float64
	regularity     *float64
	dayStartQuarters int
	timeline       []stateSnapshot
	nowState       stateSnapshot
}

func (energyEngine) ComputeSnapshot(ctx context.Context, in EnergyComputeInput) (EnergyComputeOutput, error) {
	if err := ctx.Err(); err != nil {
		return EnergyComputeOutput{}, err
	}
	if in.Now.IsZero() {
		return EnergyComputeOutput{}, fmt.Errorf("now must be explicit")
	}
	loc, err := validateProfile(in.Profile.WorkScheduleProfile)
	if err != nil {
		return EnergyComputeOutput{}, err
	}
	start, end, err := LocalDayWindowUTC(in.LocalDay, in.Profile.Timezone)
	if err != nil {
		return EnergyComputeOutput{}, err
	}

	m := energyModel{
		in:           in,
		loc:          loc,
		start:        start,
		end:          end,
		freshness:    FreshnessBaselineOnly,
		rMax:         100.0,
		circadianEta: 1.0,
	}
	m.prepare()
	if err := m.simulate(ctx); err != nil {
		return EnergyComputeOutput{}, err
	}

	out := EnergyComputeOutput{
		LocalDay:      in.LocalDay,
		Timezone:      in.Profile.Timezone,
		ComputedAt:    in.Now.UTC(),
		DataFreshness: m.freshness,
		Diagnostics:   m.diagnostics,
		HourlyCurve:   []HourlyEnergyPoint{},
		FocusShields:  []FocusShieldWindow{},
	}

	out.Score, out.Drivers = m.buildDrivers(m.nowState)
	out.Tier = scoreTier(out.Score)

	for at := start; at.Before(end); at = at.Add(time.Hour) {
		if err := ctx.Err(); err != nil {
			return EnergyComputeOutput{}, err
		}
		st := m.stateAt(at)
		out.HourlyCurve = append(out.HourlyCurve, HourlyEnergyPoint{
			HourStartAt: at.UTC(),
			Score:       st.score,
			Tier:        scoreTier(st.score),
		})
	}

	if m.freshness != FreshnessBaselineOnly && m.freshness != FreshnessReplayDemo {
		if m.hrvBase.days >= 3 {
			v := rounded(math.Exp(m.hrvBase.center))
			out.UpdatedHRVBaseline = &v
		}
		if m.rhrBase.days >= 3 {
			v := rounded(m.rhrBase.center)
			out.UpdatedRHRBaseline = &v
		}
	}

	out.FocusShields = m.shields()
	out.OverloadAlert = m.overload(out.Score)
	return out, nil
}

func sampleTime(s BiometricSampleInput) time.Time {
	if (s.MetricType == MetricSleepSession || s.MetricType == MetricSleepStage) && s.EndAt != nil {
		return *s.EndAt
	}
	return s.RecordedAt
}

func validSample(s BiometricSampleInput, now time.Time) bool {
	if s.SourceType != SourceBLEGATT && s.SourceType != SourceHealthConnect && s.SourceType != SourceReplayDemo {
		return false
	}
	if s.RecordedAt.IsZero() || sampleTime(s).After(now) || s.RecordedAt.After(now) || sampleTime(s).Before(now.AddDate(0, 0, -14)) || math.IsNaN(s.NumericValue) || math.IsInf(s.NumericValue, 0) {
		return false
	}
	switch s.MetricType {
	case MetricHeartRate, MetricRestingHR:
		return s.NumericValue >= 30 && s.NumericValue <= 220
	case MetricHRVRMSSD:
		return s.NumericValue > 0 && s.NumericValue <= 250
	case MetricSleepSession, MetricSleepStage:
		return s.EndAt != nil && s.RecordedAt.Before(*s.EndAt) && s.EndAt.Sub(s.RecordedAt) <= 24*time.Hour
	case MetricActiveCalories:
		return s.NumericValue >= 0 && s.NumericValue <= 20000
	default:
		return false
	}
}

func validFocus(f FocusSessionInput, now time.Time) bool {
	return !f.StartedAt.IsZero() && !f.EndedAt.IsZero() && f.StartedAt.Before(f.EndedAt) && !f.StartedAt.After(now) && f.DurationSeconds > 0
}

func validMood(e MoodEntryInput, now time.Time) bool {
	if e.RecordedAt.IsZero() || e.RecordedAt.After(now) {
		return false
	}
	switch e.Emotion {
	case MoodSerene, MoodFocused, MoodFatigued, MoodAnxious, MoodExhausted:
	default:
		return false
	}
	return e.Kind == "" || e.Kind == MoodKindCheckIn || e.Kind == MoodKindBreathing
}

func (m *energyModel) prepare() {
	// 1. Copy and sort schedules, focus sessions, and mood entries without mutating inputs.
	m.schedules = sortedSchedules(m.in.DaySchedules)
	for _, f := range m.in.DayFocus {
		if validFocus(f, m.in.Now) {
			m.focusSessions = append(m.focusSessions, f)
		}
	}
	sort.Slice(m.focusSessions, func(i, j int) bool {
		a, b := m.focusSessions[i], m.focusSessions[j]
		if !a.StartedAt.Equal(b.StartedAt) {
			return a.StartedAt.Before(b.StartedAt)
		}
		if !a.EndedAt.Equal(b.EndedAt) {
			return a.EndedAt.Before(b.EndedAt)
		}
		return a.ID.String() < b.ID.String()
	})
	for _, e := range m.in.DayMoods {
		if validMood(e, m.in.Now) {
			if e.Kind == "" {
				e.Kind = MoodKindCheckIn
			}
			m.moodEntries = append(m.moodEntries, e)
		}
	}
	sort.Slice(m.moodEntries, func(i, j int) bool {
		a, b := m.moodEntries[i], m.moodEntries[j]
		if !a.RecordedAt.Equal(b.RecordedAt) {
			return a.RecordedAt.Before(b.RecordedAt)
		}
		return a.ID.String() < b.ID.String()
	})

	// 2. Validate, sort, deduplicate biometrics and determine data freshness honestly.
	valid := []BiometricSampleInput{}
	for _, s := range m.in.Samples14Days {
		if validSample(s, m.in.Now) {
			valid = append(valid, s)
		}
	}
	sort.Slice(valid, func(i, j int) bool {
		a, b := valid[i], valid[j]
		if !sampleTime(a).Equal(sampleTime(b)) {
			return sampleTime(a).Before(sampleTime(b))
		}
		if a.SourceType != b.SourceType {
			return a.SourceType < b.SourceType
		}
		if a.MetricType != b.MetricType {
			return a.MetricType < b.MetricType
		}
		if a.ExternalID != b.ExternalID {
			return a.ExternalID < b.ExternalID
		}
		if !a.RecordedAt.Equal(b.RecordedAt) {
			return a.RecordedAt.Before(b.RecordedAt)
		}
		if a.NumericValue != b.NumericValue {
			return a.NumericValue < b.NumericValue
		}
		return a.SleepStage != nil && (b.SleepStage == nil || *a.SleepStage < *b.SleepStage)
	})

	if len(valid) > 0 {
		latest := valid[len(valid)-1]
		age := m.in.Now.Sub(sampleTime(latest))
		if age <= 48*time.Hour {
			if latest.SourceType == SourceReplayDemo {
				m.freshness = FreshnessReplayDemo
			} else if age <= 2*time.Hour {
				m.freshness = FreshnessLiveWearable
			} else {
				m.freshness = FreshnessRecentWearable
			}
			seen := map[string]bool{}
			for _, s := range valid {
				if (s.SourceType == SourceReplayDemo) != (m.freshness == FreshnessReplayDemo) {
					continue
				}
				if s.ExternalID != "" {
					key := string(s.SourceType) + "|" + string(s.MetricType) + "|" + s.ExternalID
					if seen[key] {
						continue
					}
					seen[key] = true
				}
				m.samples = append(m.samples, s)
			}
			last := sampleTime(latest).UTC()
			source := latest.SourceType
			m.diagnostics.LastSyncedAt = &last
			m.diagnostics.PrimarySource = &source
		}
	}

	// 3. Partition 14-day sleep episodes into per-day Main Sleep vs Daytime Naps & compute multi-day sleep debt.
	byDayMain := m.prepareSleepAndCircadian()

	// 4. Compute ln(RMSSD) & RHR robust baselines and resting autonomic readiness modifier.
	m.prepareAutonomic(byDayMain)

	// 5. Compute honest coverage-driven model confidence.
	conf := rounded(m.computeConfidence())
	m.diagnostics.ModelConfidence = &conf
}

func priorChronotypeMidpoint(c Chronotype) (msfHour float64, defaultWakeMin int) {
	switch c {
	case ChronotypeMorningLark:
		return 2.25, 6 * 60
	case ChronotypeNightOwl:
		return 5.0, 8*60 + 45
	default:
		return 3.25, 7 * 60
	}
}

func (m *energyModel) prepareSleepAndCircadian() map[string]sleepEpisode {
	priorMSF, defaultWakeMin := priorChronotypeMidpoint(m.in.Profile.Chronotype)
	m.msfHour = priorMSF
	// Default wake time respects early custom work schedules.
	if m.in.Profile.WorkStartMinute > 0 && defaultWakeMin > m.in.Profile.WorkStartMinute-30 {
		defaultWakeMin = maxInt(0, m.in.Profile.WorkStartMinute-30)
	}
	m.wakeTime = localMinute(m.start, defaultWakeMin, m.loc)

	episodes := m.extractSleepEpisodes()
	byDay := map[string][]sleepEpisode{}
	for _, ep := range episodes {
		wakeDay := ep.end.In(m.loc).Format("2006-01-02")
		byDay[wakeDay] = append(byDay[wakeDay], ep)
	}

	byDayMain := map[string]sleepEpisode{}
	for day, eps := range byDay {
		mainIdx := selectMainSleepIndex(eps, m.loc)
		if mainIdx >= 0 {
			byDayMain[day] = eps[mainIdx]
		}
		if day == m.in.LocalDay {
			if mainIdx >= 0 {
				mainEp := eps[mainIdx]
				// Today's sleep is fresh if it ended within 24h of Now (or on LocalDay when viewing historical day).
				if !mainEp.end.Before(m.in.Now.Add(-24*time.Hour)) || m.in.Now.After(m.end) {
					epCopy := mainEp
					m.todayMainSleep = &epCopy
				}
			}
			for i, ep := range eps {
				if i == mainIdx {
					continue
				}
				if m.todayMainSleep != nil && ep.start.Before(m.todayMainSleep.end) {
					continue
				}
				if ep.tstMinutes >= 10 && ep.tstMinutes <= 180 {
					m.dayNaps = append(m.dayNaps, ep)
					m.napMinutes += int(math.Round(ep.tstMinutes))
				}
			}
		}
	}

	// If LocalDay has no main sleep yet (e.g., querying right after midnight before waking), check prior day if within 24h.
	if m.todayMainSleep == nil {
		prevDay := m.start.In(m.loc).AddDate(0, 0, -1).Format("2006-01-02")
		if prevMain, ok := byDayMain[prevDay]; ok && !prevMain.end.Before(m.in.Now.Add(-24*time.Hour)) {
			// Only use previous day's sleep if Now is still in the pre-wake nocturnal window (< 12:00 local).
			if m.in.Now.In(m.loc).Hour() < 12 {
				epCopy := prevMain
				m.todayMainSleep = &epCopy
			}
		}
	}

	// Accumulate trailing 13-day chronic sleep debt strictly prior to LocalDay (Unified Model / SAFTE rc_adjust).
	prevDebt := 0.0
	priorSleepDays := 0
	for offset := 13; offset >= 1; offset-- {
		d := m.start.In(m.loc).AddDate(0, 0, -offset).Format("2006-01-02")
		if ep, ok := byDayMain[d]; ok {
			priorSleepDays++
			prevDebt = math.Max(0, prevDebt*debtDecayPerDay+(defaultSleepNeed-ep.effectiveMinute))
		} else {
			prevDebt *= debtDecayPerDay
		}
	}
	m.prevDebtMin = prevDebt
	m.rMax = clamp(100.0-18.0*math.Min(1.0, prevDebt/360.0), 72.0, 100.0)

	if m.todayMainSleep != nil {
		m.hasSleepData = true
		if m.todayMainSleep.end.In(m.loc).Format("2006-01-02") == m.in.LocalDay {
			m.wakeTime = m.todayMainSleep.end
		}
		mEff := m.todayMainSleep.effectiveMinute
		recFrac := clamp(0.28+0.69*(1.0-math.Exp(-math.Pow(mEff/250.0, 1.35))), 0.30, 0.97)
		m.rSleepWake = m.rMax * recFrac
		totalDebt := int(math.Round(math.Max(0, prevDebt*debtDecayPerDay+(defaultSleepNeed-mEff))))
		m.totalDebtMin = &totalDebt
	} else {
		// Honest healthy-prior homeostatic reserve when sleep data is absent (e.g. baseline_only).
		recFrac := 0.28 + 0.69*(1.0-math.Exp(-math.Pow(defaultSleepNeed/250.0, 1.35)))
		m.rSleepWake = m.rMax * recFrac
		if priorSleepDays > 0 {
			m.hasSleepData = true
			d := int(math.Round(prevDebt))
			m.totalDebtMin = &d
		}
	}

	// Estimate adaptive circadian sleep midpoint (MSF) & regularity from trailing 7 days of main sleep.
	midHours := []float64{}
	onsetHours := []float64{}
	for offset := 6; offset >= 0; offset-- {
		d := m.start.In(m.loc).AddDate(0, 0, -offset).Format("2006-01-02")
		if ep, ok := byDayMain[d]; ok {
			mid := ep.start.Add(ep.end.Sub(ep.start) / 2).In(m.loc)
			midHours = append(midHours, localHourFloat(mid))
			onsetHours = append(onsetHours, localHourFloat(ep.start.In(m.loc)))
		}
	}
	if len(midHours) >= 3 {
		obsMSF := circularMeanHours(midHours)
		beta := math.Min(0.80, float64(len(midHours))/7.0)
		m.msfHour = blendCircularHours(priorMSF, obsMSF, beta)
		sdMin := circularSDMinutes(onsetHours)
		reg := rounded(clamp(100.0-math.Max(0, sdMin-20.0)*0.65, 40.0, 100.0))
		m.regularity = &reg
		m.circadianEta = clamp(1.0-0.15*math.Max(0, sdMin-60.0)/90.0, 0.85, 1.0)
	}
	msfRounded := rounded(m.msfHour)
	m.diagnostics.EstimatedSleepMidpointHour = &msfRounded
	m.diagnostics.CircadianRegularityScore = m.regularity
	return byDayMain
}

func selectMainSleepIndex(eps []sleepEpisode, loc *time.Location) int {
	if len(eps) == 0 {
		return -1
	}
	bestIdx := -1
	bestTST := -1.0
	for i, ep := range eps {
		// A lone short daytime nap (starts >= 11:00 local, <= 120 min) must not masquerade as main nocturnal sleep.
		startLocal := ep.start.In(loc)
		isShortDaytimeNap := startLocal.Hour() >= 11 && ep.tstMinutes <= 120
		if isShortDaytimeNap {
			continue
		}
		if ep.tstMinutes > bestTST {
			bestTST = ep.tstMinutes
			bestIdx = i
		}
	}
	return bestIdx
}

func (m *energyModel) extractSleepEpisodes() []sleepEpisode {
	sessions := []interval{}
	for _, s := range m.samples {
		if s.MetricType == MetricSleepSession && s.EndAt != nil && !s.EndAt.After(m.in.Now) {
			sessions = append(sessions, interval{s.RecordedAt, *s.EndAt})
		}
	}
	if len(sessions) == 0 {
		return nil
	}
	sort.Slice(sessions, func(i, j int) bool {
		if !sessions[i].start.Equal(sessions[j].start) {
			return sessions[i].start.Before(sessions[j].start)
		}
		return sessions[i].end.Before(sessions[j].end)
	})

	groups := [][]interval{{sessions[0]}}
	groupEnd := sessions[0].end
	for _, s := range sessions[1:] {
		if s.start.Sub(groupEnd) < time.Hour {
			groups[len(groups)-1] = append(groups[len(groups)-1], s)
			groupEnd = later(groupEnd, s.end)
		} else {
			groups = append(groups, []interval{s})
			groupEnd = s.end
		}
	}

	out := make([]sleepEpisode, 0, len(groups))
	for _, g := range groups {
		epStart := g[0].start
		epEnd := g[0].end
		for _, s := range g[1:] {
			epEnd = later(epEnd, s.end)
		}
		spanMin := epEnd.Sub(epStart).Minutes()
		unionMin := unionDuration(append([]interval(nil), g...)).Minutes()
		gapWASO := math.Max(0, spanMin-unionMin)

		var deep, rem, awake []interval
		hasStages := false
		for _, s := range m.samples {
			if s.MetricType != MetricSleepStage || s.SleepStage == nil || s.EndAt == nil {
				continue
			}
			for _, sess := range g {
				a, b := later(s.RecordedAt, sess.start), earlier(*s.EndAt, sess.end)
				if !a.Before(b) {
					continue
				}
				hasStages = true
				switch *s.SleepStage {
				case SleepStageDeep:
					deep = append(deep, interval{a, b})
				case SleepStageREM:
					rem = append(rem, interval{a, b})
				case SleepStageAwake:
					awake = append(awake, interval{a, b})
				}
			}
		}

		awakeMin := unionDuration(awake).Minutes()
		wasoMin := math.Min(math.Max(0, spanMin-1), gapWASO+awakeMin)
		tstMin := math.Max(0, spanMin-wasoMin)
		eff := 1.0
		if spanMin > 0 {
			eff = clamp(tstMin/spanMin, 0.30, 1.0)
		}

		qStage := 1.0
		if hasStages && tstMin > 0 {
			deepRatio := unionDuration(deep).Minutes() / tstMin
			remRatio := unionDuration(rem).Minutes() / tstMin
			qStage = clamp(0.86+0.11*clamp(deepRatio/0.18, 0, 1)+0.11*clamp(remRatio/0.20, 0, 1), 0.86, 1.08)
		}
		mEff := tstMin * qStage * clamp(eff/0.88, 0.78, 1.04)

		out = append(out, sleepEpisode{
			sessions:        g,
			start:           epStart,
			end:             epEnd,
			tibMinutes:      spanMin,
			tstMinutes:      tstMin,
			wasoMinutes:     wasoMin,
			efficiency:      eff,
			hasStages:       hasStages,
			stageQuality:    qStage,
			effectiveMinute: mEff,
		})
	}
	return out
}

func (m *energyModel) isRestingHRVSample(s BiometricSampleInput, day string, byDayMain map[string]sleepEpisode) bool {
	if ep, ok := byDayMain[day]; ok {
		if !s.RecordedAt.Before(ep.start.Add(-30*time.Minute)) && !s.RecordedAt.After(ep.end.Add(2*time.Hour)) {
			return true
		}
	}
	local := s.RecordedAt.In(m.loc)
	return local.Hour() < 12
}

func (m *energyModel) prepareAutonomic(byDayMain map[string]sleepEpisode) {
	refDay := m.in.LocalDay
	hrvPriorRest := map[string][]float64{}
	hrvPriorAll := map[string][]float64{}
	rhrPrior := map[string][]float64{}

	var todayRestHRV []float64
	var todayLatestHRV *float64
	var todayRHR *float64

	cutoff24h := m.in.Now.Add(-24 * time.Hour)

	for _, s := range m.samples {
		day := s.RecordedAt.In(m.loc).Format("2006-01-02")
		switch s.MetricType {
		case MetricHRVRMSSD:
			if day < refDay {
				hrvPriorAll[day] = append(hrvPriorAll[day], s.NumericValue)
				if m.isRestingHRVSample(s, day, byDayMain) {
					hrvPriorRest[day] = append(hrvPriorRest[day], s.NumericValue)
				}
			}
			if !s.RecordedAt.Before(cutoff24h) {
				v := s.NumericValue
				todayLatestHRV = &v
				if day == refDay && m.isRestingHRVSample(s, day, byDayMain) {
					todayRestHRV = append(todayRestHRV, s.NumericValue)
				} else if day != refDay && m.todayMainSleep != nil && !s.RecordedAt.Before(m.todayMainSleep.start.Add(-30*time.Minute)) && !s.RecordedAt.After(m.todayMainSleep.end.Add(2*time.Hour)) {
					todayRestHRV = append(todayRestHRV, s.NumericValue)
				}
			}
		case MetricRestingHR:
			if day < refDay {
				rhrPrior[day] = append(rhrPrior[day], s.NumericValue)
			}
			if !s.RecordedAt.Before(cutoff24h) {
				v := s.NumericValue
				todayRHR = &v
			}
		}
	}

	// Build prior-day resting ln(RMSSD) baseline (preferring resting samples per day, falling back to daily all).
	hrvDayKeys := sortedMapKeys(hrvPriorAll)
	lnDaily := make([]float64, 0, len(hrvDayKeys))
	for _, d := range hrvDayKeys {
		vals := hrvPriorRest[d]
		if len(vals) == 0 {
			vals = hrvPriorAll[d]
		}
		med := medianFloat(vals)
		if med > 0 {
			lnDaily = append(lnDaily, math.Log(med))
		}
	}
	m.hrvBase = computeRobustBaseline(lnDaily, 0.08)

	rhrDayKeys := sortedMapKeys(rhrPrior)
	rhrDaily := make([]float64, 0, len(rhrDayKeys))
	for _, d := range rhrDayKeys {
		rhrDaily = append(rhrDaily, medianFloat(rhrPrior[d]))
	}
	m.rhrBase = computeRobustBaseline(rhrDaily, 2.0)

	m.diagnostics.BaselineReadyDays = m.hrvBase.days
	if m.hrvBase.days >= 3 {
		v := rounded(math.Exp(m.hrvBase.center))
		m.diagnostics.HRVBaselineMs = &v
	}
	if m.rhrBase.days >= 3 {
		v := rounded(m.rhrBase.center)
		m.diagnostics.RHRBaselineBpm = &v
	}

	m.latestHRV = todayLatestHRV
	m.restingRHR = todayRHR
	if len(todayRestHRV) > 0 {
		v := rounded(medianFloat(todayRestHRV))
		m.restingHRV = &v
	}

	// Compute asymmetric readiness contribution from resting HRV (ln-space + small-n widening) & RHR.
	var aHRV, aRHR float64
	if m.restingHRV != nil {
		if m.hrvBase.days >= 3 {
			w := smallNBandWidening(m.hrvBase.days)
			z := (math.Log(*m.restingHRV) - m.hrvBase.center) / (m.hrvBase.robustSD * w)
			if z >= 0 {
				aHRV = 6.0 * math.Tanh(z/1.5)
			} else {
				aHRV = 12.0 * math.Tanh(z/1.5)
			}
		} else if *m.restingHRV < 20 {
			aHRV = -8.0
		}
	}
	if m.restingRHR != nil {
		if m.rhrBase.days >= 3 {
			delta := *m.restingRHR - m.rhrBase.center
			if delta > 0 {
				aRHR = -8.0 * math.Tanh(delta/6.0)
			} else {
				aRHR = 3.0 * math.Tanh(-delta/5.0)
			}
		} else if *m.restingRHR > 100 {
			aRHR = -10.0
		}
	}
	m.autonomic = clamp(aHRV+aRHR, -18.0, 9.0)
}

// computeRobustBaseline calculates a Winsorized-EWMA center and MAD-based robust SD.
func computeRobustBaseline(chronological []float64, sdFloor float64) robustBaseline {
	n := len(chronological)
	b := robustBaseline{days: n, rawValues: chronological}
	if n == 0 {
		return b
	}
	med := medianFloat(chronological)
	absDev := make([]float64, n)
	for i, v := range chronological {
		absDev[i] = math.Abs(v - med)
	}
	mad := medianFloat(absDev)
	b.robustSD = math.Max(1.4826*mad, sdFloor)

	// Winsorize extreme nights before EWMA so one sick/drinking night does not poison baseline.
	lo, hi := med-2.5*b.robustSD, med+2.5*b.robustSD
	effN := math.Min(float64(n), 14.0)
	alpha := 2.0 / (effN + 1.0)
	ewma := med
	for _, v := range chronological {
		w := clamp(v, lo, hi)
		ewma = alpha*w + (1.0-alpha)*ewma
	}
	b.center = ewma
	return b
}

// smallNBandWidening widens z-score spread when baseline history is short (Plews/Kiviniemi small-n correction).
func smallNBandWidening(n int) float64 {
	type anchor struct {
		n int
		f float64
	}
	table := []anchor{{3, 2.20}, {4, 1.85}, {5, 1.65}, {7, 1.40}, {10, 1.25}, {14, 1.15}}
	if n <= table[0].n {
		return table[0].f
	}
	last := table[len(table)-1]
	if n >= last.n {
		return 1.0 + (last.f-1.0)*float64(last.n)/float64(n)
	}
	for i := 1; i < len(table); i++ {
		if n <= table[i].n {
			a, b := table[i-1], table[i]
			t := (math.Log(float64(n)) - math.Log(float64(a.n))) / (math.Log(float64(b.n)) - math.Log(float64(a.n)))
			return math.Exp(math.Log(a.f) + t*(math.Log(b.f)-math.Log(a.f)))
		}
	}
	return 1.0
}

// circadianWave computes the SAFTE-inspired 24h + 12h dual-harmonic alertness wave anchored to MSF.
func circadianWave(at time.Time, msfHour, eta float64, loc *time.Location) float64 {
	h := localHourFloat(at.In(loc))
	p24 := mod24(msfHour + 12.25)
	p12Dip := mod24(msfHour + 10.75)
	c24 := math.Cos(2.0 * math.Pi * (h - p24) / 24.0)
	c12 := -math.Cos(4.0 * math.Pi * (h - p12Dip) / 24.0)
	return eta * (11.5*c24 + 8.5*c12)
}

// baselineScoreAt provides a lightweight V3 baseline estimate for fallbacks when hourlyCurve is absent.
func baselineScoreAt(at time.Time, chronotype Chronotype, loc *time.Location) float64 {
	msf, wakeMin := priorChronotypeMidpoint(chronotype)
	h := localHourFloat(at.In(loc))
	wakeH := float64(wakeMin) / 60.0
	recFrac := 0.28 + 0.69*(1.0-math.Exp(-math.Pow(defaultSleepNeed/250.0, 1.35)))
	rWake := 100.0 * recFrac
	cVal := circadianWave(at, msf, 1.0, loc)
	if h < wakeH {
		return clamp(0.45*rWake+cVal, 5, 50)
	}
	awakeH := h - wakeH
	rHomeo := 10.0 + (rWake-10.0)*math.Exp(-awakeH/24.0)
	inertia := 0.0
	if awakeH < 2.0 {
		inertia = 15.0 * math.Exp(-awakeH/0.50)
	}
	return clamp(rHomeo+cVal-inertia, 0, 100)
}

func (m *energyModel) sleepInertiaAt(at time.Time) float64 {
	if at.Before(m.wakeTime) {
		return 0
	}
	inertia := 0.0
	awakeH := at.Sub(m.wakeTime).Hours()
	if awakeH >= 0 && awakeH < 2.0 {
		inertia += 15.0 * math.Exp(-awakeH/0.50)
	}
	for _, nap := range m.dayNaps {
		if !at.Before(nap.end) {
			sinceNap := at.Sub(nap.end).Hours()
			if sinceNap < 1.0 {
				wNap := 2.0
				if nap.tstMinutes > 25 {
					wNap = 6.0
				}
				inertia += wNap * math.Exp(-sinceNap/0.30)
			}
		}
	}
	return inertia
}

func (m *energyModel) moodOffsetAt(at time.Time) (float64, bool) {
	// Only check-ins recorded <= min(at, Now) can influence state; most recent entry anchors subjective calibration.
	limit := earlier(at, m.in.Now)
	var latest *MoodEntryInput
	for i := range m.moodEntries {
		e := &m.moodEntries[i]
		if e.RecordedAt.After(limit) {
			break
		}
		if at.Sub(e.RecordedAt) > 12*time.Hour {
			continue
		}
		latest = e
	}
	if latest == nil {
		return 0, false
	}
	var base float64
	if latest.Kind == MoodKindBreathing {
		base = 2.0
	} else {
		switch latest.Emotion {
		case MoodExhausted:
			base = -9.0
		case MoodAnxious:
			base = -6.0
		case MoodFatigued:
			base = -5.0
		case MoodSerene:
			base = 2.5
		case MoodFocused:
			base = 4.0
		}
	}
	// When live wearable data with established baseline exists, subjective check-in refines gently (0.75x).
	weight := 1.0
	if m.freshness == FreshnessLiveWearable && m.hrvBase.days >= 3 {
		weight = 0.75
	}
	ageH := math.Max(0, at.Sub(latest.RecordedAt).Hours())
	decay := math.Exp(-ageH * math.Ln2 / moodHalfLifeHours)
	return clamp(base*weight*decay, -10.0, 6.0), true
}

func (m *energyModel) bucketLiveStress(a, b time.Time) float64 {
	if !a.Before(m.in.Now) || m.freshness == FreshnessBaselineOnly {
		return 0
	}
	bucketEnd := earlier(b, m.in.Now)
	if !a.Before(bucketEnd) {
		return 0
	}
	var hrSum float64
	var hrCount int
	var kcalSum float64
	var hrvVals []float64

	rhrRef := 62.0
	if m.rhrBase.days >= 3 {
		rhrRef = m.rhrBase.center
	} else if m.restingRHR != nil {
		rhrRef = *m.restingRHR
	}
	const hrMax = 190.0
	hrrSpan := math.Max(hrMax-rhrRef, 60.0)
	daytimeCutoff := m.wakeTime.Add(2 * time.Hour)

	for _, s := range m.samples {
		switch s.MetricType {
		case MetricHeartRate:
			if !s.RecordedAt.Before(a) && s.RecordedAt.Before(bucketEnd) {
				hrSum += s.NumericValue
				hrCount++
			}
		case MetricActiveCalories:
			if s.EndAt != nil && s.RecordedAt.Before(*s.EndAt) {
				ovStart, ovEnd := later(s.RecordedAt, a), earlier(*s.EndAt, bucketEnd)
				if ovStart.Before(ovEnd) {
					span := s.EndAt.Sub(s.RecordedAt).Seconds()
					if span > 0 {
						kcalSum += s.NumericValue * (ovEnd.Sub(ovStart).Seconds() / span)
					}
				}
			} else if !s.RecordedAt.Before(a) && s.RecordedAt.Before(bucketEnd) {
				kcalSum += s.NumericValue
			}
		case MetricHRVRMSSD:
			if !s.RecordedAt.Before(a) && s.RecordedAt.Before(bucketEnd) && !s.RecordedAt.Before(daytimeCutoff) {
				hrvVals = append(hrvVals, s.NumericValue)
			}
		}
	}

	var hrStress, calStress, hrvStress float64
	if hrCount > 0 {
		meanHR := hrSum / float64(hrCount)
		pctHRR := (meanHR - rhrRef) / hrrSpan
		if pctHRR > 0.35 {
			hrStress = clamp((pctHRR-0.35)/0.45, 0, 1)
		}
	}
	if kcalSum > 20.0 {
		calStress = clamp((kcalSum-20.0)/130.0, 0, 1)
	}
	if len(hrvVals) > 0 {
		medHRV := medianFloat(hrvVals)
		if m.hrvBase.days >= 3 && medHRV > 0 {
			lnVal := math.Log(medHRV)
			// Normal waking HRV is ~15-25% lower than nocturnal baseline; flag acute stress below -0.35 ln units.
			thresh := m.hrvBase.center - math.Max(0.35, 1.3*m.hrvBase.robustSD)
			if lnVal < thresh {
				hrvStress = clamp((thresh-lnVal)/0.45, 0, 1)
			}
		} else if medHRV < 22 {
			hrvStress = clamp((22.0-medHRV)/12.0, 0, 1)
		}
	}
	return clamp(math.Max(hrStress, calStress)+0.65*hrvStress, 0, 1.25)
}

type simState struct {
	rHomeo          float64
	permDrain       float64
	fAcute          float64
	grossDrain      float64
	recovered       float64
	liveStressDrain float64
	focusLoadDrain  float64
	contWorkH       float64
	restStreakMin   float64
	lastWorkKey     string
	lastWorkEnd     time.Time
	contextSwitches int
}

func (m *energyModel) stepForward(st *simState, a, b time.Time) {
	if !a.Before(b) {
		return
	}
	// If inside a recorded main sleep episode, clip out the sleeping portion cleanly.
	if m.todayMainSleep != nil && overlaps(a, b, m.todayMainSleep.start, m.todayMainSleep.end) {
		if !a.Before(m.todayMainSleep.start) && !b.After(m.todayMainSleep.end) {
			return
		}
		if a.Before(m.todayMainSleep.end) && b.After(m.todayMainSleep.end) {
			a = m.todayMainSleep.end
		} else if a.Before(m.todayMainSleep.start) && b.After(m.todayMainSleep.start) {
			b = m.todayMainSleep.start
		}
	}
	dt := b.Sub(a).Hours()
	if dt <= 0 {
		return
	}
	awake := !a.Before(m.wakeTime)

	// Check if currently in a recorded daytime nap.
	inNap := false
	for _, nap := range m.dayNaps {
		if overlaps(a, b, nap.start, nap.end) {
			inNap = true
			break
		}
	}

	if inNap {
		st.rHomeo = math.Min(m.rMax, st.rHomeo+15.0*dt)
		cleared := math.Min(st.fAcute, 24.0*dt)
		st.fAcute -= cleared
		st.recovered += cleared
		st.contWorkH = 0
		st.restStreakMin = 0
		st.lastWorkKey = ""
		return
	}

	// 1. Homeostatic wakefulness decay (Borbely Process S) runs once awake.
	if awake {
		st.rHomeo = 10.0 + (st.rHomeo-10.0)*math.Exp(-dt/24.0)
	}

	// 2. Check active scheduled items overlapping [a, b).
	var hasWork, hasExplicitRecovery bool
	var schedRate float64
	var heavyWork bool
	var activeKey string
	for _, it := range m.schedules {
		if !activeItem(it) || !overlaps(it.StartAt, it.EndAt, a, b) {
			continue
		}
		if it.Category == CategoryRecovery {
			hasExplicitRecovery = true
			continue
		}
		hasWork = true
		base := 1.6
		if it.CognitiveLoad == LoadHigh {
			base = 7.2
			heavyWork = true
		} else if it.CognitiveLoad == LoadMedium {
			base = 4.0
			heavyWork = true
		}
		catMult := 1.0
		switch it.Category {
		case CategoryMeeting:
			catMult = 1.20
		case CategoryUrgent:
			catMult = 1.25
		case CategoryRoutine:
			catMult = 0.80
		}
		rate := base * catMult
		if rate > schedRate {
			schedRate = rate
			activeKey = it.ID.String()
		}
	}

	// 3. Overlay measured focus sessions (past only, no double counting with linked/overlapping schedule).
	var focusExtraRate float64
	var focusKey string
	if a.Before(m.in.Now) {
		fEnd := earlier(b, m.in.Now)
		for _, f := range m.focusSessions {
			ovA, ovB := later(f.StartedAt, a), earlier(f.EndedAt, fEnd)
			if !ovA.Before(ovB) {
				continue
			}
			frac := ovB.Sub(ovA).Seconds() / b.Sub(a).Seconds()
			fRate := 5.2
			if f.Mode == "flow" {
				fRate = 6.4
			}
			effectiveFocusRate := fRate * frac
			if !hasWork {
				if effectiveFocusRate > focusExtraRate {
					focusExtraRate = effectiveFocusRate
					focusKey = "focus:" + f.ID.String()
				}
			} else if f.Mode == "flow" && schedRate < 5.5 {
				delta := (5.5 - schedRate) * frac
				if delta > focusExtraRate {
					focusExtraRate = delta
				}
			}
		}
	}

	totalWorkRate := schedRate + focusExtraRate
	if focusExtraRate > 0 && !hasWork {
		hasWork = true
		heavyWork = true
		activeKey = focusKey
	}

	minBufferMin := float64(m.in.Profile.MinRecoveryBufferMin)
	if minBufferMin < 5 {
		minBufferMin = 15
	}

	if hasWork {
		st.restStreakMin = 0
		// Context-switching tax when jumping to a distinct work item within 30 minutes.
		if st.lastWorkKey != "" && activeKey != "" && st.lastWorkKey != activeKey && !st.lastWorkEnd.IsZero() && a.Sub(st.lastWorkEnd) <= 30*time.Minute {
			switchCost := 2.0
			added := math.Min(maxAcuteFatigue-st.fAcute, switchCost)
			st.fAcute += added
			st.grossDrain += added
			st.contextSwitches++
		}
		if activeKey != "" {
			st.lastWorkKey = activeKey
		}
		st.lastWorkEnd = b

		contMult := math.Min(1.65, 1.0+0.45*math.Pow(math.Max(0, st.contWorkH-1.5), 1.2))
		totalDrain := totalWorkRate * contMult * dt
		if focusExtraRate > 0 {
			st.focusLoadDrain += focusExtraRate * contMult * dt
		}

		permAdd := math.Min(maxPermLoadDrain-st.permDrain, 0.30*totalDrain)
		acuteAdd := math.Min(maxAcuteFatigue-st.fAcute, 0.70*totalDrain)
		st.permDrain += permAdd
		st.fAcute += acuteAdd
		st.grossDrain += permAdd + acuteAdd

		if heavyWork {
			st.contWorkH += dt
		} else {
			st.contWorkH = math.Max(0, st.contWorkH-0.5*dt)
		}
	} else {
		st.restStreakMin += dt * 60.0
		if hasExplicitRecovery {
			cleared := math.Min(st.fAcute, 20.0*dt)
			st.fAcute -= cleared
			st.recovered += cleared
			st.contWorkH = math.Max(0, st.contWorkH-4.0*dt)
			st.lastWorkKey = ""
		} else if st.restStreakMin >= minBufferMin {
			// Passive recovery engages once the gap reaches the user's configured minRecoveryBufferMin.
			nextAcute := st.fAcute * math.Exp(-dt/1.5)
			cleared := st.fAcute - nextAcute
			st.fAcute = nextAcute
			st.recovered += cleared
			st.contWorkH = math.Max(0, st.contWorkH-2.0*dt)
		}
	}

	// 4. Breathing exercise events in mood_entries clear acute cognitive fatigue right when completed.
	if a.Before(m.in.Now) {
		bucketEnd := earlier(b, m.in.Now)
		for _, e := range m.moodEntries {
			if e.Kind == MoodKindBreathing && !e.RecordedAt.Before(a) && e.RecordedAt.Before(bucketEnd) {
				cleared := math.Min(st.fAcute, 5.5)
				st.fAcute -= cleared
				st.recovered += cleared
				st.contWorkH = math.Max(0, st.contWorkH-0.5)
			}
		}
	}

	// 5. Real-time wearable physiological stress (heart_rate, active_calories, daytime hrv_rmssd).
	if liveStress := m.bucketLiveStress(a, b); liveStress > 0 {
		permAdd := math.Min(maxPermLoadDrain-st.permDrain, 3.0*liveStress*dt)
		acuteAdd := math.Min(maxAcuteFatigue-st.fAcute, 5.0*liveStress*dt)
		st.permDrain += permAdd
		st.fAcute += acuteAdd
		st.grossDrain += permAdd + acuteAdd
		st.liveStressDrain += permAdd + acuteAdd
	}
}

func (m *energyModel) snapshotFrom(at time.Time, st simState) stateSnapshot {
	cVal := circadianWave(at, m.msfHour, m.circadianEta, m.loc)
	inertia := m.sleepInertiaAt(at)
	moodAdj, _ := m.moodOffsetAt(at)

	var score float64
	var rDisplay, autoDisplay float64
	if at.Before(m.wakeTime) {
		rDisplay = 0.45 * m.rSleepWake
		autoDisplay = 0.45 * m.autonomic
		score = clamp(rDisplay+autoDisplay+cVal-st.grossDrain+st.recovered+moodAdj, 5, 55)
	} else {
		rDisplay = st.rHomeo
		autoDisplay = m.autonomic
		score = clamp(st.rHomeo+m.autonomic+(cVal-inertia)-st.grossDrain+st.recovered+moodAdj, 0, 100)
	}

	return stateSnapshot{
		at:              at,
		score:           int(math.Round(score)),
		rHomeo:          rDisplay,
		autonomic:       autoDisplay,
		circadian:       cVal,
		inertia:         inertia,
		grossDrain:      st.grossDrain,
		recovered:       st.recovered,
		liveStressDrain: st.liveStressDrain,
		focusLoadDrain:  st.focusLoadDrain,
		moodAdjust:      moodAdj,
		contextSwitches: st.contextSwitches,
	}
}

func (m *energyModel) simulate(ctx context.Context) error {
	quarters := int(m.end.Sub(m.start) / (stepMinutes * time.Minute))
	m.dayStartQuarters = quarters
	m.timeline = make([]stateSnapshot, quarters+1)

	st := simState{rHomeo: m.rSleepWake}
	m.timeline[0] = m.snapshotFrom(m.start, st)

	nowCaptured := false
	if !m.in.Now.After(m.start) {
		m.nowState = m.timeline[0]
		nowCaptured = true
	}

	for k := 0; k < quarters; k++ {
		if err := ctx.Err(); err != nil {
			return err
		}
		a := m.start.Add(time.Duration(k) * stepMinutes * time.Minute)
		b := a.Add(stepMinutes * time.Minute)

		if !nowCaptured && !m.in.Now.Before(a) && m.in.Now.Before(b) {
			partial := st
			m.stepForward(&partial, a, m.in.Now)
			m.nowState = m.snapshotFrom(m.in.Now, partial)
			nowCaptured = true
		}

		m.stepForward(&st, a, b)
		m.timeline[k+1] = m.snapshotFrom(b, st)
	}

	if !nowCaptured {
		m.nowState = m.timeline[quarters]
	}
	return nil
}

func (m *energyModel) stateAt(at time.Time) stateSnapshot {
	if !at.After(m.start) {
		return m.timeline[0]
	}
	if !at.Before(m.end) {
		return m.timeline[len(m.timeline)-1]
	}
	idx := int(at.Sub(m.start) / (stepMinutes * time.Minute))
	if idx < 0 {
		idx = 0
	}
	if idx >= len(m.timeline) {
		idx = len(m.timeline) - 1
	}
	return m.timeline[idx]
}

func (m *energyModel) buildDrivers(st stateSnapshot) (int, EnergyDrivers) {
	circadianNet := rounded(st.circadian - st.inertia)
	d := EnergyDrivers{
		SleepRecoveryScore:       rounded(st.rHomeo),
		AutonomicDeltaScore:      rounded(st.autonomic),
		CircadianScore:           circadianNet,
		CognitiveLoadDrainScore:  rounded(st.grossDrain),
		RecoveryBufferBonusScore: rounded(st.recovered),
		RecentHRVRMSSDMs:         m.latestHRV,
		RecentRestingHRBpm:       m.restingRHR,
		SleepDebtMinutes:         m.totalDebtMin,
	}
	if m.todayMainSleep != nil {
		mins := int(math.Round(m.todayMainSleep.tstMinutes))
		d.SleepDurationMinutes = &mins
		eff := rounded(m.todayMainSleep.efficiency)
		d.SleepEfficiency = &eff
	}
	if m.napMinutes > 0 {
		nap := m.napMinutes
		d.NapDurationMinutes = &nap
	}
	if st.inertia >= 0.5 {
		v := rounded(st.inertia)
		d.SleepInertiaPenalty = &v
	}
	if st.liveStressDrain >= 0.1 {
		v := rounded(st.liveStressDrain)
		d.LiveStressDrainScore = &v
	}
	if st.focusLoadDrain >= 0.1 {
		v := rounded(st.focusLoadDrain)
		d.FocusLoadDrainScore = &v
	}
	if _, hasMood := m.moodOffsetAt(st.at); hasMood {
		v := rounded(st.moodAdjust)
		d.MoodAdjustmentScore = &v
	}
	if st.contextSwitches > 0 {
		c := st.contextSwitches
		d.ContextSwitchCount = &c
	}

	parts := []string{
		fmt.Sprintf("稳态储备 %.1f", d.SleepRecoveryScore),
		fmt.Sprintf("自主神经 %+.1f", d.AutonomicDeltaScore),
		fmt.Sprintf("节律 %+.1f", d.CircadianScore),
		fmt.Sprintf("负荷 -%.1f", d.CognitiveLoadDrainScore),
		fmt.Sprintf("恢复 +%.1f", d.RecoveryBufferBonusScore),
	}
	if d.SleepDebtMinutes != nil && *d.SleepDebtMinutes >= 30 {
		parts = append(parts, fmt.Sprintf("睡眠债 %dm", *d.SleepDebtMinutes))
	}
	if d.NapDurationMinutes != nil {
		parts = append(parts, fmt.Sprintf("小睡 %dm", *d.NapDurationMinutes))
	}
	if d.LiveStressDrainScore != nil {
		parts = append(parts, fmt.Sprintf("实时压力 -%.1f", *d.LiveStressDrainScore))
	}
	if d.MoodAdjustmentScore != nil && math.Abs(*d.MoodAdjustmentScore) >= 0.1 {
		parts = append(parts, fmt.Sprintf("心境校准 %+.1f", *d.MoodAdjustmentScore))
	}
	d.Summary = fmt.Sprintf("%s（%s）", strings.Join(parts, "，"), m.freshness)
	return st.score, d
}

func (m *energyModel) computeConfidence() float64 {
	if m.freshness == FreshnessBaselineOnly {
		c := 0.35
		if len(m.schedules) > 0 {
			c += 0.04
		}
		if len(m.focusSessions) > 0 || len(m.moodEntries) > 0 {
			c += 0.06
		}
		return clamp(c, 0.30, 0.45)
	}
	c := 0.45
	if m.todayMainSleep != nil {
		c += 0.18
		if m.todayMainSleep.hasStages {
			c += 0.05
		}
	}
	c += 0.14 * math.Min(1.0, float64(m.hrvBase.days)/14.0)
	if m.restingHRV != nil {
		c += 0.08
	}
	if m.freshness == FreshnessLiveWearable {
		c += 0.05
	}
	return clamp(c, 0.30, 0.95)
}

func (m *energyModel) shields() []FocusShieldWindow {
	out := []FocusShieldWindow{}
	var start time.Time
	total, count := 0, 0
	source := "energy_prediction"
	if len(m.in.Profile.PreferredFocusWindows) > 0 {
		source = "preferred_focus_window"
	}
	flush := func(end time.Time) {
		if !start.IsZero() && end.Sub(start) >= 90*time.Minute {
			out = append(out, FocusShieldWindow{
				StartAt:  start.UTC(),
				EndAt:    end.UTC(),
				AvgScore: int(math.Round(float64(total) / float64(count))),
				Source:   source,
			})
		}
		start = time.Time{}
		total, count = 0, 0
	}

	begin := ceilQuarter(later(m.start, m.in.Now))
	for at := begin; at.Before(m.end); at = at.Add(15 * time.Minute) {
		end := at.Add(15 * time.Minute)
		score := m.stateAt(at).score
		eligible := score >= 75 && inWorkWindow(at, end, m.in.Profile.WorkScheduleProfile, m.loc, false)
		if len(m.in.Profile.PreferredFocusWindows) > 0 {
			within := false
			for _, w := range m.in.Profile.PreferredFocusWindows {
				if !at.Before(localMinute(at, w.StartMinute, m.loc)) && !end.After(localMinute(at, w.EndMinute, m.loc)) {
					within = true
				}
			}
			eligible = eligible && within
		}
		for _, it := range m.schedules {
			if activeItem(it) && hardCollision(it) && overlaps(at, end, it.StartAt, it.EndAt) {
				eligible = false
				break
			}
		}
		if eligible {
			if start.IsZero() {
				start = at
			}
			total += score
			count++
		} else {
			flush(at)
		}
	}
	flush(m.end)
	return out
}

func (m *energyModel) overload(score int) *OverloadAlert {
	hasUpcomingHigh := func(horizon time.Duration) bool {
		for _, it := range m.schedules {
			if activeItem(it) && it.CognitiveLoad == LoadHigh && it.Flexibility == FlexibilityFlexible && overlaps(it.StartAt, it.EndAt, m.in.Now, m.in.Now.Add(horizon)) {
				return true
			}
		}
		return false
	}
	hasUpcomingWork := func(horizon time.Duration) bool {
		for _, it := range m.schedules {
			if activeItem(it) && it.Category != CategoryRecovery && overlaps(it.StartAt, it.EndAt, m.in.Now, m.in.Now.Add(horizon)) {
				return true
			}
		}
		return false
	}

	lowFuture := score < 40 && hasUpcomingHigh(2*time.Hour)

	meetings := []interval{}
	for _, it := range m.schedules {
		if activeItem(it) && it.Category == CategoryMeeting && overlaps(it.StartAt, it.EndAt, m.start, m.end) {
			meetings = append(meetings, interval{later(it.StartAt, m.start), earlier(it.EndAt, m.end)})
		}
	}

	lowDays := 0
	if m.hrvBase.days >= 3 {
		w := smallNBandWidening(m.hrvBase.days)
		thresh := m.hrvBase.center - 1.0*m.hrvBase.robustSD*w
		for offset := 0; offset < 2; offset++ {
			day := m.in.Now.In(m.loc).AddDate(0, 0, -offset).Format("2006-01-02")
			vals := []float64{}
			for _, s := range m.samples {
				local := s.RecordedAt.In(m.loc)
				if s.MetricType == MetricHRVRMSSD && local.Format("2006-01-02") == day && local.Hour() < 12 {
					vals = append(vals, s.NumericValue)
				}
			}
			if len(vals) > 0 && math.Log(medianFloat(vals)) < thresh {
				lowDays++
			}
		}
	}
	repeatedHRVOverload := lowDays == 2 && unionDuration(meetings) > 4*time.Hour
	chronicDebtAlert := m.prevDebtMin >= 180 && score < 50 && hasUpcomingHigh(3*time.Hour)
	liveStressAlert := m.nowState.liveStressDrain >= 8.0 && score < 50 && hasUpcomingWork(2*time.Hour)

	if !lowFuture && !repeatedHRVOverload && !chronicDebtAlert && !liveStressAlert {
		return nil
	}

	var message string
	switch {
	case lowFuture:
		message = "当前预测精力低于 40，未来两小时仍有高负荷弹性任务，建议预览恢复方案"
	case repeatedHRVOverload:
		message = "连续两日晨间 HRV 显著偏低，且当日会议超过四小时，建议减少连续认知负荷"
	case chronicDebtAlert:
		message = fmt.Sprintf("近几日累积睡眠债约 %.0f 分钟，当前精力偏低且后续仍有高负荷任务，建议优先安排恢复", m.prevDebtMin)
	default:
		message = "实时穿戴监测到持续高压消耗且当前精力偏低，建议在下一段工作前插入恢复缓冲"
	}

	severity := "warning"
	if score < 35 {
		severity = "critical"
	}
	return &OverloadAlert{
		TriggerReason:       TriggerWearableFatigue,
		Severity:            severity,
		CurrentScore:        score,
		Tier:                scoreTier(score),
		Message:             message,
		RecommendedStrategy: StrategyProtectRecovery,
	}
}

func localHourFloat(local time.Time) float64 {
	return float64(local.Hour()) + float64(local.Minute())/60.0 + float64(local.Second())/3600.0
}

func mod24(h float64) float64 {
	r := math.Mod(h, 24.0)
	if r < 0 {
		r += 24.0
	}
	return r
}

func circularMeanHours(hours []float64) float64 {
	var sinSum, cosSum float64
	for _, h := range hours {
		rad := h * 2.0 * math.Pi / 24.0
		sinSum += math.Sin(rad)
		cosSum += math.Cos(rad)
	}
	ang := math.Atan2(sinSum, cosSum)
	return mod24(ang * 24.0 / (2.0 * math.Pi))
}

func blendCircularHours(prior, obs, beta float64) float64 {
	diff := obs - prior
	for diff > 12 {
		diff -= 24
	}
	for diff < -12 {
		diff += 24
	}
	return mod24(prior + beta*diff)
}

func circularSDMinutes(hours []float64) float64 {
	if len(hours) < 2 {
		return 0
	}
	var sinSum, cosSum float64
	for _, h := range hours {
		rad := h * 2.0 * math.Pi / 24.0
		sinSum += math.Sin(rad)
		cosSum += math.Cos(rad)
	}
	r := math.Hypot(sinSum, cosSum) / float64(len(hours))
	if r >= 1.0 {
		return 0
	}
	if r <= 1e-6 {
		return 360
	}
	sdRad := math.Sqrt(-2.0 * math.Log(r))
	return sdRad * (24.0 / (2.0 * math.Pi)) * 60.0
}

func medianFloat(xs []float64) float64 {
	if len(xs) == 0 {
		return 0
	}
	cp := append([]float64(nil), xs...)
	sort.Float64s(cp)
	mid := len(cp) / 2
	if len(cp)%2 == 1 {
		return cp[mid]
	}
	return 0.5 * (cp[mid-1] + cp[mid])
}

func sortedMapKeys[V any](m map[string]V) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}
