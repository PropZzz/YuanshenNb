package engine

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"math"
	"sort"
	"time"

	"github.com/google/uuid"
)

type rescueEngine struct{}

// NewRescueEngine returns an offline, deterministic, energy-aware preview solver.
// It never persists changes; applying or undoing a plan belongs to the service transaction.
func NewRescueEngine() RescueEngine { return rescueEngine{} }

type rescueJob struct {
	item        ScheduleItemSnapshot
	created     bool
	urgent      bool
	shieldShift bool
}
type rescuePlacement struct {
	job        rescueJob
	start, end time.Time
}
type rescuePlanner struct {
	ctx        context.Context
	in         RescueSolverInput
	loc        *time.Location
	start, end time.Time
	buffer     time.Duration
	originals  []rescueJob
}

func (rescueEngine) BuildOptions(ctx context.Context, in RescueSolverInput) (RescueSolverOutput, error) {
	out := RescueSolverOutput{LocalDay: in.LocalDay, BaselineVersion: in.BaselineVersion, Options: []RescueOptionPlan{}}
	if err := ctx.Err(); err != nil {
		return out, err
	}
	if in.Now.IsZero() {
		return out, fmt.Errorf("now must be explicit")
	}
	loc, err := validateProfile(in.Profile.WorkScheduleProfile)
	if err != nil {
		return out, err
	}
	start, end, err := RescueWindowUTC(in.LocalDay, in.Profile.Timezone)
	if err != nil {
		return out, err
	}
	if !in.Now.Before(end) {
		return out, fmt.Errorf("the selected 48-hour rescue horizon must not already have ended")
	}
	if in.TriggerReason != TriggerUrgentTask && in.TriggerReason != TriggerWearableFatigue && in.TriggerReason != TriggerTeamMeetingOverload {
		return out, fmt.Errorf("invalid rescue trigger")
	}
	if in.TriggerReason == TriggerUrgentTask && in.UrgentTask == nil {
		return out, fmt.Errorf("urgent_task trigger requires urgentTask")
	}
	if in.UrgentTask != nil {
		u := in.UrgentTask
		if u.Title == "" || u.DurationMinutes < 15 || u.DurationMinutes > 480 || !validLoad(u.CognitiveLoad) || !u.DeadlineAt.After(in.Now) {
			return out, fmt.Errorf("urgent task needs a title, a 15–480 minute duration, valid cognitive load and a future deadline")
		}
	}
	strategies := append([]RescueStrategy(nil), in.Strategies...)
	if len(strategies) == 0 {
		strategies = []RescueStrategy{StrategyProtectDeadline, StrategyProtectRecovery, StrategyMinimizeChanges}
	}
	seen := map[RescueStrategy]bool{}
	for _, s := range strategies {
		if s != StrategyProtectDeadline && s != StrategyProtectRecovery && s != StrategyMinimizeChanges {
			return out, fmt.Errorf("unknown rescue strategy %q", s)
		}
		if seen[s] {
			return out, fmt.Errorf("duplicate rescue strategy %q", s)
		}
		seen[s] = true
	}
	buffer := in.Profile.MinRecoveryBufferMin
	if buffer <= 0 {
		buffer = 15
	}
	p := rescuePlanner{ctx: ctx, in: in, loc: loc, start: start, end: end, buffer: time.Duration(buffer) * time.Minute}
	ids := map[uuid.UUID]bool{}
	for _, it := range sortedSchedules(in.WindowSchedules) {
		if it.Status == StatusCancelled {
			continue
		}
		if !activeItem(it) {
			return out, fmt.Errorf("invalid rescue schedule %s", it.ID)
		}
		if !overlaps(it.StartAt, it.EndAt, start, end) {
			continue
		}
		if it.ID == uuid.Nil || ids[it.ID] {
			return out, fmt.Errorf("rescue schedules require unique nonzero IDs")
		}
		ids[it.ID] = true
		p.originals = append(p.originals, rescueJob{item: it})
	}
	for _, s := range strategies {
		if err := ctx.Err(); err != nil {
			return out, err
		}
		placements, missing, reason := p.solve(s)
		if err := ctx.Err(); err != nil {
			return out, err
		}
		option := p.summarize(s, placements, missing, reason)
		out.Options = append(out.Options, option)
	}
	p.markRecommended(out.Options)
	return out, nil
}

func (p *rescuePlanner) urgentJob() rescueJob {
	u := p.in.UrgentTask
	deadline := u.DeadlineAt.UTC()
	return rescueJob{created: true, urgent: true, item: ScheduleItemSnapshot{Title: u.Title, Notes: u.Notes, Category: CategoryUrgent, CognitiveLoad: u.CognitiveLoad, Flexibility: FlexibilityFlexible, Status: StatusPlanned, DurationMinutes: u.DurationMinutes, DeadlineAt: &deadline}}
}
func (p *rescuePlanner) isHardImmutable(job rescueJob) bool {
	return immutableItem(job.item, p.in.Now)
}
func (p *rescuePlanner) isFixed(job rescueJob) bool {
	return immutableItem(job.item, p.in.Now) || job.item.Flexibility == FlexibilityFocusShield
}
func unchangedPlacement(job rescueJob) rescuePlacement {
	return rescuePlacement{job: job, start: job.item.StartAt, end: job.item.EndAt}
}
func jobDuration(job rescueJob) time.Duration {
	if !job.item.StartAt.IsZero() && job.item.StartAt.Before(job.item.EndAt) {
		return job.item.EndAt.Sub(job.item.StartAt)
	}
	return time.Duration(job.item.DurationMinutes) * time.Minute
}

func (p *rescuePlanner) inPreferredFocusWindow(start, end time.Time) bool {
	for _, w := range p.in.Profile.PreferredFocusWindows {
		ws := localMinute(start, w.StartMinute, p.loc)
		we := localMinute(start, w.EndMinute, p.loc)
		if !start.Before(ws) && !end.After(we) {
			return true
		}
	}
	for _, sh := range p.in.FocusShields {
		if !start.Before(sh.StartAt) && !end.After(sh.EndAt) {
			return true
		}
	}
	return false
}

func (p *rescuePlanner) intervalEnergy(start, end time.Time) (int, EnergyTier) {
	if !start.Before(end) {
		sc := curveScoreAt(p.in.PredictedCurve, start, p.in.Profile.WorkScheduleProfile, p.loc)
		return sc, scoreTier(sc)
	}
	sum, count := 0, 0
	worst := TierPeak
	for at := start; at.Before(end); at = at.Add(15 * time.Minute) {
		sc := curveScoreAt(p.in.PredictedCurve, at, p.in.Profile.WorkScheduleProfile, p.loc)
		t := curveTierAt(p.in.PredictedCurve, at, p.in.Profile.WorkScheduleProfile, p.loc)
		sum += sc
		count++
		if tierRank(t) < tierRank(worst) {
			worst = t
		}
	}
	avg := int(math.Round(float64(sum) / float64(maxInt(1, count))))
	return avg, worst
}

func tierRank(t EnergyTier) int {
	switch t {
	case TierPeak:
		return 3
	case TierSteady:
		return 2
	case TierStrained:
		return 1
	default:
		return 0
	}
}

func (p *rescuePlanner) highEnergyAllowed(job rescueJob, start, end time.Time) bool {
	if job.item.CognitiveLoad != LoadHigh || job.item.Category == CategoryRecovery {
		return true
	}
	for at := start; at.Before(end); at = at.Add(15 * time.Minute) {
		tier := curveTierAt(p.in.PredictedCurve, at, p.in.Profile.WorkScheduleProfile, p.loc)
		if tier == TierStrained || tier == TierDepleted {
			return false
		}
	}
	return true
}

func placementConflicts(start, end time.Time, placements []rescuePlacement) bool {
	for _, x := range placements {
		if overlaps(start, end, x.start, x.end) {
			return true
		}
	}
	return false
}

// continuousHeavyMinutes measures contiguous medium/high non-recovery work
// around [start, end) where intervening gaps are shorter than p.buffer.
func (p *rescuePlanner) continuousHeavyMinutes(job rescueJob, start, end time.Time, occupied []rescuePlacement) int {
	if job.item.Category == CategoryRecovery {
		return 0
	}
	isHeavy := func(cat ScheduleCategory, load CognitiveLoad) bool {
		return cat != CategoryRecovery && (load == LoadHigh || load == LoadMedium)
	}
	if !isHeavy(job.item.Category, job.item.CognitiveLoad) {
		return 0
	}
	type seg struct{ s, e time.Time }
	segs := []seg{{start, end}}
	for _, x := range occupied {
		if isHeavy(x.job.item.Category, x.job.item.CognitiveLoad) {
			segs = append(segs, seg{x.start, x.end})
		}
	}
	sort.Slice(segs, func(i, j int) bool {
		if !segs[i].s.Equal(segs[j].s) {
			return segs[i].s.Before(segs[j].s)
		}
		return segs[i].e.Before(segs[j].e)
	})
	// Merge segments separated by less than p.buffer.
	type cluster struct{ s, e time.Time; dur time.Duration }
	clusters := []cluster{}
	for _, sg := range segs {
		if len(clusters) == 0 || sg.s.Sub(clusters[len(clusters)-1].e) >= p.buffer {
			clusters = append(clusters, cluster{sg.s, sg.e, sg.e.Sub(sg.s)})
		} else {
			last := &clusters[len(clusters)-1]
			if sg.e.After(last.e) {
				last.dur += sg.e.Sub(last.e)
				last.e = sg.e
			}
		}
	}
	for _, cl := range clusters {
		if overlaps(start, end, cl.s, cl.e) {
			return int(cl.dur / time.Minute)
		}
	}
	return int(end.Sub(start) / time.Minute)
}

func (p *rescuePlanner) compactnessScore(start, end time.Time, occupied []rescuePlacement) float64 {
	w := workWindow(start, p.in.Profile.WorkScheduleProfile, p.loc)
	nearestGap := 120.0
	for _, bound := range []time.Time{w.start, w.end} {
		if d := math.Abs(start.Sub(bound).Minutes()); d < nearestGap {
			nearestGap = d
		}
		if d := math.Abs(end.Sub(bound).Minutes()); d < nearestGap {
			nearestGap = d
		}
	}
	var leftEnd, rightStart time.Time
	hasLeft, hasRight := false, false
	for _, x := range occupied {
		if !x.end.After(start) && (!hasLeft || x.end.After(leftEnd)) {
			leftEnd, hasLeft = x.end, true
		}
		if !x.start.Before(end) && (!hasRight || x.start.Before(rightStart)) {
			rightStart, hasRight = x.start, true
		}
	}
	if hasLeft {
		if d := start.Sub(leftEnd).Minutes(); d < nearestGap {
			nearestGap = d
		}
	}
	if hasRight {
		if d := rightStart.Sub(end).Minutes(); d < nearestGap {
			nearestGap = d
		}
	}
	if nearestGap <= 15 {
		return 100
	}
	// Penalize bisecting a large free gap (> 150m).
	if hasLeft && hasRight && rightStart.Sub(leftEnd).Minutes() >= 150 {
		leftGap := start.Sub(leftEnd).Minutes()
		rightGap := rightStart.Sub(end).Minutes()
		if leftGap >= 30 && rightGap >= 30 {
			return 25
		}
	}
	return clamp(100-nearestGap*0.6, 35, 90)
}

func (p *rescuePlanner) availableSlot(job rescueJob, start time.Time, occupied []rescuePlacement, recovery bool) (rescuePlacement, bool) {
	end := start.Add(jobDuration(job))
	reservedEnd := end
	if recovery && job.item.Category != CategoryRecovery {
		reservedEnd = reservedEnd.Add(p.buffer)
	}
	if start.Before(p.in.Now) || start.Before(p.start) || reservedEnd.After(p.end) || !inWorkWindow(start, reservedEnd, p.in.Profile.WorkScheduleProfile, p.loc, false) || placementConflicts(start, reservedEnd, occupied) {
		return rescuePlacement{}, false
	}
	if recovery && !p.highEnergyAllowed(job, start, end) {
		return rescuePlacement{}, false
	}
	return rescuePlacement{job: job, start: start.UTC(), end: end.UTC()}, true
}

func (p *rescuePlanner) needsRecoveryAfter(job rescueJob, start, end time.Time, occupied []rescuePlacement) bool {
	if job.item.Category == CategoryRecovery {
		return false
	}
	if job.item.CognitiveLoad == LoadHigh {
		return true
	}
	return p.continuousHeavyMinutes(job, start, end, occupied) >= 90
}

func (p *rescuePlanner) earliestSlot(job rescueJob, occupied []rescuePlacement, recovery bool) (rescuePlacement, bool) {
	for at := ceilQuarter(later(p.in.Now, p.start)); at.Before(p.end); at = at.Add(15 * time.Minute) {
		if p.ctx.Err() != nil {
			return rescuePlacement{}, false
		}
		if x, ok := p.availableSlot(job, at, occupied, recovery); ok {
			return x, true
		}
	}
	return rescuePlacement{}, false
}

// bestSlot evaluates all feasible 15-min slots and returns the highest-scoring
// candidate with respect to energy affinity, deadline adherence, stability,
// continuous heavy-work penalty, and compactness.
func (p *rescuePlanner) bestSlot(job rescueJob, occupied []rescuePlacement, strategy RescueStrategy, requireOnTime bool) (rescuePlacement, bool) {
	recovery := strategy == StrategyProtectRecovery
	var best rescuePlacement
	bestScore := math.Inf(-1)
	found := false

	dur := jobDuration(job)
	horizonEnd := p.end
	if requireOnTime && job.item.DeadlineAt != nil {
		if d := job.item.DeadlineAt.UTC(); d.Before(horizonEnd) {
			horizonEnd = d
		}
	}
	for at := ceilQuarter(later(p.in.Now, p.start)); at.Add(dur).Compare(horizonEnd) <= 0; at = at.Add(15 * time.Minute) {
		if p.ctx.Err() != nil {
			return rescuePlacement{}, false
		}
		needBuf := recovery && p.needsRecoveryAfter(job, at, at.Add(dur), occupied)
		x, ok := p.availableSlot(job, at, occupied, needBuf)
		if !ok {
			// If strict recovery check failed only because of buffer, also allow
			// no trailing buffer when high-energy constraint passes and a buffer
			// already follows immediately after.
			if recovery && !needBuf {
				continue
			}
			continue
		}
		// High-load tasks in protect_recovery must strictly stay out of strained/depleted windows.
		if recovery && !p.highEnergyAllowed(job, x.start, x.end) {
			continue
		}

		avgScore, worstTier := p.intervalEnergy(x.start, x.end)
		inPref := p.inPreferredFocusWindow(x.start, x.end)
		aff := energyAffinity(job.item.CognitiveLoad, avgScore, worstTier, inPref)
		compact := p.compactnessScore(x.start, x.end, occupied)
		contMin := p.continuousHeavyMinutes(job, x.start, x.end, occupied)
		contPenalty := 0.0
		if contMin > 120 {
			contPenalty = float64(contMin-120) * 0.25
		}

		// Mild earliness preference (0..100 across 48h horizon).
		early := clamp(100-at.Sub(later(p.in.Now, p.start)).Minutes()/28.8, 0, 100)

		// Deadline pressure / safety.
		deadlineBonus := 0.0
		if job.item.DeadlineAt != nil {
			if x.end.After(*job.item.DeadlineAt) {
				deadlineBonus = -250.0
			} else if job.item.DeadlineAt.Sub(x.end) < 30*time.Minute {
				deadlineBonus = 4.0
			} else {
				deadlineBonus = 12.0
			}
		}

		// Stability bonus for keeping an existing item close to its original slot.
		stability := 0.0
		if !job.created {
			shiftMin := x.start.Sub(job.item.StartAt).Abs().Minutes()
			stability = clamp(100-shiftMin*0.25, 0, 100)
			if x.start.Equal(job.item.StartAt) && x.end.Equal(job.item.EndAt) {
				stability = 120
			}
		}

		// Avoid deferring today's task to tomorrow when a reasonable same-day slot exists.
		deferPenalty := 0.0
		if !job.created && x.start.In(p.loc).Format("2006-01-02") > job.item.StartAt.In(p.loc).Format("2006-01-02") {
			deferPenalty = 22.0
		}

		// Penalize depleted high-load slots even in deadline strategy when an alternative exists.
		depletedHighPenalty := 0.0
		if job.item.CognitiveLoad == LoadHigh && worstTier == TierDepleted {
			depletedHighPenalty = 35.0
		}

		var score float64
		switch strategy {
		case StrategyProtectRecovery:
			score = 0.55*aff + 0.15*compact + 0.10*early + 0.20*stability - contPenalty - deferPenalty*0.5 + deadlineBonus*0.4
		default: // StrategyProtectDeadline
			score = 0.35*aff + 0.18*compact + 0.22*early + 0.25*stability - contPenalty*0.5 - deferPenalty - depletedHighPenalty + deadlineBonus
		}

		// Deterministic strict greater-than keeps the earlier start time on ties.
		if !found || score > bestScore+1e-9 {
			best, bestScore, found = x, score, true
		}
	}
	return best, found
}

func (p *rescuePlanner) recoveryAfter(x rescuePlacement) rescuePlacement {
	job := rescueJob{created: true, item: ScheduleItemSnapshot{Title: "恢复缓冲", Category: CategoryRecovery, CognitiveLoad: LoadLow, Flexibility: FlexibilityFlexible, Status: StatusPlanned, DurationMinutes: int(p.buffer / time.Minute)}}
	return rescuePlacement{job: job, start: x.end, end: x.end.Add(p.buffer)}
}

func (p *rescuePlanner) isCurrentFatigued() bool {
	if p.in.ActiveOverload {
		return true
	}
	if p.in.TriggerReason == TriggerWearableFatigue || p.in.TriggerReason == TriggerTeamMeetingOverload {
		return true
	}
	return p.in.CurrentEnergyScore != nil && *p.in.CurrentEnergyScore < 45
}

func (p *rescuePlanner) solve(strategy RescueStrategy) ([]rescuePlacement, int, string) {
	if strategy == StrategyMinimizeChanges {
		return p.minimize()
	}
	if strategy == StrategyProtectRecovery {
		return p.solveRecovery()
	}
	return p.solveDeadline()
}

func (p *rescuePlanner) sortUrgentAndFlexible(jobs []rescueJob) {
	sort.Slice(jobs, func(i, j int) bool {
		a, b := jobs[i], jobs[j]
		if a.urgent != b.urgent {
			return a.urgent
		}
		if a.item.DeadlineAt != nil && b.item.DeadlineAt == nil {
			return true
		}
		if a.item.DeadlineAt == nil && b.item.DeadlineAt != nil {
			return false
		}
		if a.item.DeadlineAt != nil && b.item.DeadlineAt != nil && !a.item.DeadlineAt.Equal(*b.item.DeadlineAt) {
			return a.item.DeadlineAt.Before(*b.item.DeadlineAt)
		}
		// Prefer keeping goal-linked tasks earlier when deadlines tie.
		if (a.item.GoalID != "") != (b.item.GoalID != "") {
			return a.item.GoalID != ""
		}
		if loadWeight(a.item.CognitiveLoad) != loadWeight(b.item.CognitiveLoad) {
			return loadWeight(a.item.CognitiveLoad) > loadWeight(b.item.CognitiveLoad)
		}
		if !a.item.StartAt.Equal(b.item.StartAt) {
			return a.item.StartAt.Before(b.item.StartAt)
		}
		return a.item.ID.String() < b.item.ID.String()
	})
}

func loadWeight(l CognitiveLoad) int {
	switch l {
	case LoadHigh:
		return 3
	case LoadMedium:
		return 2
	default:
		return 1
	}
}

func (p *rescuePlanner) solveDeadline() ([]rescuePlacement, int, string) {
	placements, missing, reason := p.solveDeadlineAttempt(false)
	if missing == 0 && placementOverdue(placements) == 0 {
		return placements, 0, ""
	}
	// If locking focus_shield blocks an urgent deadline, allow shifting focus_shield
	// while still strictly preserving hard_locked / meeting / started / completed items.
	if p.hasMovableFocusShield() {
		alt, altMissing, altReason := p.solveDeadlineAttempt(true)
		if altMissing < missing || (altMissing == missing && placementOverdue(alt) < placementOverdue(placements)) {
			return alt, altMissing, altReason
		}
	}
	return placements, missing, reason
}

func (p *rescuePlanner) hasMovableFocusShield() bool {
	for _, job := range p.originals {
		if !p.isHardImmutable(job) && job.item.Flexibility == FlexibilityFocusShield {
			return true
		}
	}
	return false
}

func (p *rescuePlanner) solveDeadlineAttempt(allowShiftShield bool) ([]rescuePlacement, int, string) {
	occupied := []rescuePlacement{}
	movables := []rescueJob{}
	for _, job := range p.originals {
		locked := p.isHardImmutable(job) || (!allowShiftShield && job.item.Flexibility == FlexibilityFocusShield)
		if locked {
			occupied = append(occupied, unchangedPlacement(job))
		} else {
			if allowShiftShield && job.item.Flexibility == FlexibilityFocusShield {
				job.shieldShift = true
			}
			movables = append(movables, job)
		}
	}

	// Preserve unconflicted, deadline-safe flexible tasks in place whenever they
	// do not overlap fixed items or already-kept items, unless we need to displace
	// them for the urgent task.
	keptFlexible := []rescuePlacement{}
	toPlace := []rescueJob{}
	if p.in.UrgentTask != nil {
		toPlace = append(toPlace, p.urgentJob())
	}

	// Place urgent task first (if present) using energy-aware bestSlot before deadline.
	missing := 0
	reason := ""
	urgentPlaced := false
	if p.in.UrgentTask != nil {
		uJob := toPlace[0]
		toPlace = nil
		// First try placing urgent task without displacing any flexible task.
		trial := append([]rescuePlacement(nil), occupied...)
		for _, job := range movables {
			if !placementConflicts(job.item.StartAt, job.item.EndAt, trial) {
				trial = append(trial, unchangedPlacement(job))
			}
		}
		if x, ok := p.bestSlot(uJob, trial, StrategyProtectDeadline, true); ok {
			occupied = append(occupied, x)
			urgentPlaced = true
		} else if x, ok := p.bestSlot(uJob, occupied, StrategyProtectDeadline, true); ok {
			occupied = append(occupied, x)
			urgentPlaced = true
		} else if x, ok := p.bestSlot(uJob, occupied, StrategyProtectDeadline, false); ok {
			occupied = append(occupied, x)
			urgentPlaced = true
		} else {
			missing++
			reason = "存在任务在工作边界、锁定日程及48小时窗口内无法安置"
		}
		// Optional brief recovery buffer after high-load urgent task if it leaves ample room.
		if urgentPlaced && uJob.item.CognitiveLoad == LoadHigh {
			last := occupied[len(occupied)-1]
			rec := p.recoveryAfter(last)
			if !rec.end.After(p.end) && inWorkWindow(rec.start, rec.end, p.in.Profile.WorkScheduleProfile, p.loc, false) && !placementConflicts(rec.start, rec.end, occupied) {
				// Only keep if total future free time still fits movables roughly.
				occupied = append(occupied, rec)
			}
		}
	}

	for _, job := range movables {
		if placementConflicts(job.item.StartAt, job.item.EndAt, occupied) || placementConflicts(job.item.StartAt, job.item.EndAt, keptFlexible) {
			toPlace = append(toPlace, job)
		} else if job.item.DeadlineAt != nil && job.item.EndAt.After(*job.item.DeadlineAt) && job.item.Status != StatusCompleted {
			toPlace = append(toPlace, job)
		} else {
			keptFlexible = append(keptFlexible, unchangedPlacement(job))
		}
	}
	occupied = append(occupied, keptFlexible...)

	p.sortUrgentAndFlexible(toPlace)
	for _, job := range toPlace {
		if p.ctx.Err() != nil {
			break
		}
		x, ok := p.bestSlot(job, occupied, StrategyProtectDeadline, true)
		if !ok {
			x, ok = p.bestSlot(job, occupied, StrategyProtectDeadline, false)
		}
		if !ok {
			// Fallback: if our optional recovery buffer after urgent task squeezed out a real task,
			// drop created recovery buffers and retry once.
			if p.dropCreatedRecovery(&occupied) {
				x, ok = p.bestSlot(job, occupied, StrategyProtectDeadline, false)
			}
		}
		if !ok {
			missing++
			if !job.created {
				occupied = append(occupied, unchangedPlacement(job))
			}
			reason = "存在任务在工作边界、锁定日程、精力限制及48小时窗口内无法安置"
			continue
		}
		occupied = append(occupied, x)
	}
	return occupied, missing, reason
}

func (p *rescuePlanner) dropCreatedRecovery(occupied *[]rescuePlacement) bool {
	kept := (*occupied)[:0]
	dropped := false
	for _, x := range *occupied {
		if x.job.created && x.job.item.Category == CategoryRecovery {
			dropped = true
			continue
		}
		kept = append(kept, x)
	}
	if dropped {
		*occupied = kept
	}
	return dropped
}

func (p *rescuePlanner) solveRecovery() ([]rescuePlacement, int, string) {
	occupied := []rescuePlacement{}
	movables := []rescueJob{}
	for _, job := range p.originals {
		if p.isFixed(job) {
			occupied = append(occupied, unchangedPlacement(job))
		} else {
			movables = append(movables, job)
		}
	}

	// Proactively rescue flexible tasks that collide with fixed items OR are high-load
	// sitting inside a strained/depleted window. Keep healthy unconflicted items in place!
	toPlace := []rescueJob{}
	if p.in.UrgentTask != nil {
		toPlace = append(toPlace, p.urgentJob())
	}

	// When current energy is fatigued or overload alert is active, reserve an early
	// recovery buffer before scheduling heavy work (only if space exists).
	earlyRecoveryAdded := false
	if p.isCurrentFatigued() {
		job := rescueJob{created: true, item: ScheduleItemSnapshot{Title: "恢复缓冲", Category: CategoryRecovery, CognitiveLoad: LoadLow, Flexibility: FlexibilityFlexible, Status: StatusPlanned, DurationMinutes: int(p.buffer / time.Minute)}}
		if x, ok := p.earliestSlot(job, occupied, false); ok {
			occupied = append(occupied, x)
			earlyRecoveryAdded = true
		}
	}

	// Place items that already sit in healthy non-conflicting slots into occupied directly
	// unless they violate energy safety or collide.
	for _, job := range movables {
		inFatigueHigh := job.item.CognitiveLoad == LoadHigh && job.item.Category != CategoryRecovery && !p.highEnergyAllowed(job, later(job.item.StartAt, p.in.Now), job.item.EndAt)
		if placementConflicts(job.item.StartAt, job.item.EndAt, occupied) || inFatigueHigh {
			toPlace = append(toPlace, job)
		} else if job.item.Category == CategoryRecovery {
			occupied = append(occupied, unchangedPlacement(job))
		} else {
			// Check if keeping this item keeps it healthy and non-overlapping.
			occupied = append(occupied, unchangedPlacement(job))
		}
	}

	p.sortUrgentAndFlexible(toPlace)
	missing := 0
	reason := ""
	for _, job := range toPlace {
		if p.ctx.Err() != nil {
			break
		}
		x, ok := p.bestSlot(job, occupied, StrategyProtectRecovery, false)
		if !ok && earlyRecoveryAdded {
			// If an optional early buffer blocked a real job, try without it.
			if p.dropCreatedRecovery(&occupied) {
				earlyRecoveryAdded = false
				x, ok = p.bestSlot(job, occupied, StrategyProtectRecovery, false)
			}
		}
		if !ok {
			missing++
			if !job.created {
				occupied = append(occupied, unchangedPlacement(job))
			}
			reason = "存在任务在工作边界、锁定日程、精力限制及48小时窗口内无法安置"
			continue
		}
		occupied = append(occupied, x)
		if p.needsRecoveryAfter(job, x.start, x.end, occupied) {
			rec := p.recoveryAfter(x)
			if !rec.end.After(p.end) && inWorkWindow(rec.start, rec.end, p.in.Profile.WorkScheduleProfile, p.loc, false) && !placementConflicts(rec.start, rec.end, occupied) {
				occupied = append(occupied, rec)
			}
		}
	}

	hasRecovery := false
	for _, x := range occupied {
		if x.job.item.Category == CategoryRecovery && x.end.Sub(later(x.start, p.in.Now)) >= p.buffer {
			hasRecovery = true
			break
		}
	}
	if !hasRecovery && !p.insertFreeRecovery(&occupied) {
		missing++
		reason = "保留锁定日程后没有空间插入最低恢复缓冲"
	}
	for _, x := range occupied {
		if !x.job.created && p.isFixed(x.job) && x.end.After(p.in.Now) && !p.highEnergyAllowed(x.job, later(x.start, p.in.Now), x.end) {
			missing++
			reason = "锁定高负荷日程位于疲劳区间，恢复策略无法越权移动"
		}
	}
	return occupied, missing, reason
}

func (p *rescuePlanner) insertFreeRecovery(occupied *[]rescuePlacement) bool {
	job := rescueJob{created: true, item: ScheduleItemSnapshot{Title: "恢复缓冲", Category: CategoryRecovery, CognitiveLoad: LoadLow, Flexibility: FlexibilityFlexible, DurationMinutes: int(p.buffer / time.Minute), Status: StatusPlanned}}
	x, ok := p.earliestSlot(job, *occupied, false)
	if ok {
		*occupied = append(*occupied, x)
	}
	return ok
}

type rescueMoveCost struct {
	moved, deferred int
	shift           time.Duration
	energyPenalty   float64 // lower is better (100 - energyScore)
}

func (c rescueMoveCost) less(other rescueMoveCost) bool {
	if c.moved != other.moved {
		return c.moved < other.moved
	}
	if c.deferred != other.deferred {
		return c.deferred < other.deferred
	}
	if c.shift != other.shift {
		return c.shift < other.shift
	}
	return c.energyPenalty+1e-6 < other.energyPenalty
}

func (p *rescuePlanner) isDeferred(x rescuePlacement) bool {
	return x.start.In(p.loc).Format("2006-01-02") > x.job.item.StartAt.In(p.loc).Format("2006-01-02")
}

func (p *rescuePlanner) minimize() ([]rescuePlacement, int, string) {
	original := make([]rescuePlacement, 0, len(p.originals))
	for _, job := range p.originals {
		original = append(original, unchangedPlacement(job))
	}
	if p.in.UrgentTask == nil {
		if p.in.TriggerReason == TriggerWearableFatigue || p.in.TriggerReason == TriggerTeamMeetingOverload {
			if !p.insertFreeRecovery(&original) {
				return original, 1, "现有任务全部保留后没有空间插入恢复缓冲"
			}
		}
		return original, 0, ""
	}
	urgent := p.urgentJob()
	var best, fallback []rescuePlacement
	var bestCost rescueMoveCost
	var fallbackMoved, fallbackOverdue int
	for at := ceilQuarter(later(p.in.Now, p.start)); at.Before(p.end); at = at.Add(15 * time.Minute) {
		if p.ctx.Err() != nil {
			break
		}
		end := at.Add(jobDuration(urgent))
		if end.After(p.end) || !inWorkWindow(at, end, p.in.Profile.WorkScheduleProfile, p.loc, false) {
			continue
		}
		kept := []rescuePlacement{}
		displaced := []rescueJob{}
		blocked := false
		hasOverlap := false
		for _, x := range original {
			if overlaps(at, end, x.start, x.end) {
				if p.isFixed(x.job) {
					blocked = true
					break
				}
				displaced = append(displaced, x.job)
			} else {
				hasOverlap = hasOverlap || (len(kept) > 0 && x.start.Before(kept[len(kept)-1].end))
				kept = append(kept, x)
			}
		}
		if blocked || (best != nil && len(displaced) > bestCost.moved) {
			continue
		}
		uAvg, uTier := p.intervalEnergy(at, end)
		uAff := energyAffinity(urgent.item.CognitiveLoad, uAvg, uTier, p.inPreferredFocusWindow(at, end))
		kept = append(kept, rescuePlacement{job: urgent, start: at, end: end})
		sort.Slice(displaced, func(i, j int) bool {
			a, b := displaced[i], displaced[j]
			if a.item.DeadlineAt != nil && b.item.DeadlineAt == nil {
				return true
			}
			if a.item.DeadlineAt == nil && b.item.DeadlineAt != nil {
				return false
			}
			if a.item.DeadlineAt != nil && b.item.DeadlineAt != nil && !a.item.DeadlineAt.Equal(*b.item.DeadlineAt) {
				return a.item.DeadlineAt.Before(*b.item.DeadlineAt)
			}
			return a.item.ID.String() < b.item.ID.String()
		})
		valid := true
		cost := rescueMoveCost{moved: len(displaced), energyPenalty: 100 - uAff}
		for _, job := range displaced {
			x, ok := p.earliestSlot(job, kept, false)
			if !ok {
				valid = false
				break
			}
			kept = append(kept, x)
			cost.shift += x.start.Sub(job.item.StartAt).Abs()
			if p.isDeferred(x) {
				cost.deferred++
			}
			jAvg, jTier := p.intervalEnergy(x.start, x.end)
			cost.energyPenalty += 100 - energyAffinity(job.item.CognitiveLoad, jAvg, jTier, p.inPreferredFocusWindow(x.start, x.end))
		}
		if !valid {
			continue
		}
		overdue := placementOverdue(kept)
		if hasOverlap || overdue > 0 {
			if best == nil && (fallback == nil || cost.moved < fallbackMoved ||
				(cost.moved == fallbackMoved && overdue < fallbackOverdue)) {
				fallback, fallbackMoved, fallbackOverdue = kept, cost.moved, overdue
			}
			continue
		}
		if best == nil || cost.less(bestCost) {
			best, bestCost = kept, cost
		}
	}
	if best != nil {
		return best, 0, ""
	}
	if fallback != nil {
		return fallback, 0, ""
	}
	return original, 1, "保留锁定日程且不删除既有任务时，48小时内无法放入紧急任务"
}

func placementOverdue(placements []rescuePlacement) int {
	count := 0
	for _, x := range placements {
		if x.job.item.Status != StatusCompleted && x.job.item.DeadlineAt != nil && x.end.After(*x.job.item.DeadlineAt) {
			count++
		}
	}
	return count
}

func (p *rescuePlanner) summarize(strategy RescueStrategy, placements []rescuePlacement, missing int, reason string) RescueOptionPlan {
	option := RescueOptionPlan{
		Strategy:        strategy,
		Feasible:        missing == 0,
		DiffItems:       []RescueDiffItem{},
		ExplanationTags: []ExplanationTag{},
		OverdueRiskCount: placementOverdue(placements),
	}
	if p.in.UrgentTask != nil {
		urgentPlaced := false
		for _, x := range placements {
			if x.job.urgent {
				urgentPlaced = true
				break
			}
		}
		if !urgentPlaced {
			option.OverdueRiskCount++
		}
	}
	sort.Slice(placements, func(i, j int) bool {
		a, b := placements[i], placements[j]
		if !a.start.Equal(b.start) {
			return a.start.Before(b.start)
		}
		if !a.end.Equal(b.end) {
			return a.end.Before(b.end)
		}
		if a.job.item.ID != b.job.item.ID {
			return a.job.item.ID.String() < b.job.item.ID.String()
		}
		if a.job.item.Category != b.job.item.Category {
			return a.job.item.Category < b.job.item.Category
		}
		return a.job.item.Title < b.job.item.Title
	})

	var weightedAff, totalWorkMin float64
	highInDepleted, highInStrained := false, false
	urgentPeak := false
	avoidedTrough := false
	shiftedShield := false
	maxStreakMin := 0
	var streakStart, streakEnd time.Time
	streakDurMin := 0

	for i, x := range placements {
		for _, y := range placements[i+1:] {
			if !y.start.Before(x.end) {
				break
			}
			if overlaps(x.start, x.end, y.start, y.end) {
				option.Feasible = false
				if reason == "" {
					reason = "原有锁定冲突或无法安置的任务仍需人工处理"
				}
			}
		}
		job := x.job
		afterScore, afterWorstTier := p.intervalEnergy(x.start, x.end)
		afterTier := scoreTier(afterScore)
		diff := RescueDiffItem{
			Op:               DiffOpCreate,
			Title:            job.item.Title,
			Category:         job.item.Category,
			CognitiveLoad:    job.item.CognitiveLoad,
			Flexibility:      job.item.Flexibility,
			AfterStartAt:     x.start.UTC(),
			AfterEndAt:       x.end.UTC(),
			AfterEnergyScore: &afterScore,
			AfterEnergyTier:  &afterTier,
			ReasonCode:       "RESCUE_INSERT_URGENT",
			ReasonLabel:      "帮你给这件急事腾出了合适的空档",
		}
		if job.urgent && afterTier == TierPeak {
			urgentPeak = true
			diff.ReasonLabel = "放在你精力最在线的时段，办起来更利落"
		} else if job.urgent && afterTier == TierSteady {
			diff.ReasonLabel = "放在状态平稳的空档，稳稳把它搞定"
		}

		if job.item.Category != CategoryRecovery && x.end.After(p.in.Now) {
			durMin := x.end.Sub(later(x.start, p.in.Now)).Minutes()
			if durMin > 0 {
				aff := energyAffinity(job.item.CognitiveLoad, afterScore, afterWorstTier, p.inPreferredFocusWindow(x.start, x.end))
				weightedAff += aff * durMin
				totalWorkMin += durMin
			}
			if job.item.CognitiveLoad == LoadHigh {
				if afterWorstTier == TierDepleted {
					highInDepleted = true
				} else if afterWorstTier == TierStrained {
					highInStrained = true
				}
			}
			if job.item.CognitiveLoad == LoadHigh || job.item.CognitiveLoad == LoadMedium {
				if streakStart.IsZero() || x.start.Sub(streakEnd) >= p.buffer {
					streakStart, streakEnd = x.start, x.end
					streakDurMin = int(x.end.Sub(x.start) / time.Minute)
				} else if x.end.After(streakEnd) {
					streakDurMin += int(x.end.Sub(streakEnd) / time.Minute)
					streakEnd = x.end
				}
				if streakDurMin > maxStreakMin {
					maxStreakMin = streakDurMin
				}
			}
		}

		if !job.created {
			id := job.item.ID
			beforeStart, beforeEnd := job.item.StartAt.UTC(), job.item.EndAt.UTC()
			beforeScore, beforeWorstTier := p.intervalEnergy(beforeStart, beforeEnd)
			diff.ItemID = &id
			diff.BeforeStartAt = &beforeStart
			diff.BeforeEndAt = &beforeEnd
			diff.BeforeEnergyScore = &beforeScore
			diff.Op = DiffOpMove
			diff.ReasonCode = "RESCUE_PROTECT_DEADLINE"
			diff.ReasonLabel = "往旁边轻轻挪一下，好稳稳赶上截止时间"
			if x.start.Equal(job.item.StartAt) && x.end.Equal(job.item.EndAt) {
				diff.Op = DiffOpUnchanged
				diff.ReasonCode = "RESCUE_PRESERVE_EXISTING"
				diff.ReasonLabel = "保持原样不动，稳稳当当"
			} else if p.isDeferred(x) {
				diff.Op = DiffOpDefer
				option.DeferredCount++
				diff.ReasonCode = "RESCUE_DEFER_TO_NEXT_WORKDAY"
				diff.ReasonLabel = "今天有点满啦，先挪到后面的空档"
			} else {
				option.MovedCount++
			}
			if diff.Op != DiffOpUnchanged && job.item.CognitiveLoad == LoadHigh && tierRank(afterWorstTier) > tierRank(beforeWorstTier) {
				avoidedTrough = true
			}
			if diff.Op != DiffOpUnchanged && job.shieldShift {
				shiftedShield = true
				diff.ReasonCode = "RESCUE_SHIFT_FOCUS_SHIELD"
				diff.ReasonLabel = "为了赶上截止时间，顺手把专注时段挪了个位置"
			} else if diff.Op != DiffOpUnchanged && strategy == StrategyProtectRecovery {
				diff.ReasonCode = "RESCUE_AVOID_FATIGUE"
				diff.ReasonLabel = "避开容易累的时段，留点歇口气的空档"
			} else if diff.Op != DiffOpUnchanged && strategy == StrategyMinimizeChanges {
				diff.ReasonCode = "RESCUE_MINIMAL_DISPLACEMENT"
				diff.ReasonLabel = "只轻轻挪开了正好撞车的安排"
			}
		}
		if job.item.Category == CategoryRecovery {
			option.RecoveryMinutes += int(x.end.Sub(x.start) / time.Minute)
			if job.created {
				diff.ReasonCode = "RESCUE_INSERT_RECOVERY"
				diff.ReasonLabel = fmt.Sprintf("留出 %d 分钟歇口气、喝口水", int(x.end.Sub(x.start)/time.Minute))
			}
		}
		if job.item.DeadlineAt != nil && x.end.After(*job.item.DeadlineAt) && job.item.Status != StatusCompleted {
			diff.ReasonCode = "RESCUE_DEADLINE_RISK"
			diff.ReasonLabel = "这个时间会稍微晚于截止点，你再看看怎么处理"
		}
		option.DiffItems = append(option.DiffItems, diff)
	}
	if option.OverdueRiskCount > 0 {
		option.Feasible = false
	}

	if totalWorkMin > 0 {
		option.EnergyMatchScore = int(clamp(math.Round(weightedAff/totalWorkMin), 0, 100))
	} else {
		option.EnergyMatchScore = 80
	}

	lowNow := p.in.CurrentEnergyScore != nil && *p.in.CurrentEnergyScore < 35
	switch {
	case highInDepleted || maxStreakMin > 180 || (lowNow && option.RecoveryMinutes == 0):
		option.FatigueRiskLevel = "high"
	case highInStrained || maxStreakMin > 120:
		option.FatigueRiskLevel = "moderate"
	default:
		option.FatigueRiskLevel = "low"
	}

	if urgentPeak {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "URGENT_IN_PEAK_WINDOW", Tone: TonePositive, Label: "急事放在精力最足时"})
	}
	if avoidedTrough {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "HIGH_LOAD_AVOIDED_TROUGH", Tone: TonePositive, Label: "费脑的事避开了犯困时段"})
	}
	if option.RecoveryMinutes >= int(p.buffer/time.Minute) {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "RECOVERY_BUFFER_GUARDED", Tone: TonePositive, Label: fmt.Sprintf("留出 %d 分钟歇口气", option.RecoveryMinutes)})
	}
	if strategy == StrategyMinimizeChanges && option.MovedCount == 0 && option.DeferredCount == 0 && option.Feasible {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "ZERO_DISPLACEMENT", Tone: TonePositive, Label: "原有安排一点没动"})
	} else if option.MovedCount <= 1 && option.DeferredCount == 0 && option.Feasible {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "PRESERVED_UNCONFLICTED_TASKS", Tone: ToneNeutral, Label: "只轻轻挪了一下"})
	}
	if shiftedShield {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "FOCUS_SHIELD_NEGOTIATED", Tone: ToneWarning, Label: "顺手挪了下专注时段"})
	}
	if option.OverdueRiskCount > 0 {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "DEADLINE_RISK_DETECTED", Tone: ToneWarning, Label: fmt.Sprintf("有 %d 项可能赶不及", option.OverdueRiskCount)})
	} else if p.in.UrgentTask != nil && option.Feasible {
		option.ExplanationTags = append(option.ExplanationTags, ExplanationTag{Code: "DEADLINE_PROTECTED", Tone: TonePositive, Label: "截止时间都稳稳保住了"})
	}

	label := map[RescueStrategy]string{StrategyProtectDeadline: "优先保住截止期", StrategyProtectRecovery: "多留休息时间", StrategyMinimizeChanges: "少动原有安排"}[strategy]
	option.Summary = fmt.Sprintf("%s：挪动 %d 项，顺延 %d 项，留出 %d 分钟休息，状态契合 %d 分", label, option.MovedCount, option.DeferredCount, option.RecoveryMinutes, option.EnergyMatchScore)
	if option.OverdueRiskCount > 0 {
		option.Summary += fmt.Sprintf("，%d 项可能赶不及", option.OverdueRiskCount)
	}
	if reason != "" {
		option.Summary += "；" + reason
	}

	// OptionHash intentionally excludes advisory/derived fields so Apply remains
	// bound strictly to deterministic placement changes.
	hashDiffs := make([]struct {
		Op            DiffOp           `json:"op"`
		ItemID        *uuid.UUID       `json:"itemId,omitempty"`
		Title         string           `json:"title"`
		Category      ScheduleCategory `json:"category"`
		CognitiveLoad CognitiveLoad    `json:"cognitiveLoad"`
		Flexibility   Flexibility      `json:"flexibility"`
		BeforeStartAt *time.Time       `json:"beforeStartAt,omitempty"`
		BeforeEndAt   *time.Time       `json:"beforeEndAt,omitempty"`
		AfterStartAt  time.Time        `json:"afterStartAt"`
		AfterEndAt    time.Time        `json:"afterEndAt"`
		ReasonCode    string           `json:"reasonCode"`
		ReasonLabel   string           `json:"reasonLabel"`
	}, len(option.DiffItems))
	for i, d := range option.DiffItems {
		hashDiffs[i] = struct {
			Op            DiffOp           `json:"op"`
			ItemID        *uuid.UUID       `json:"itemId,omitempty"`
			Title         string           `json:"title"`
			Category      ScheduleCategory `json:"category"`
			CognitiveLoad CognitiveLoad    `json:"cognitiveLoad"`
			Flexibility   Flexibility      `json:"flexibility"`
			BeforeStartAt *time.Time       `json:"beforeStartAt,omitempty"`
			BeforeEndAt   *time.Time       `json:"beforeEndAt,omitempty"`
			AfterStartAt  time.Time        `json:"afterStartAt"`
			AfterEndAt    time.Time        `json:"afterEndAt"`
			ReasonCode    string           `json:"reasonCode"`
			ReasonLabel   string           `json:"reasonLabel"`
		}{d.Op, d.ItemID, d.Title, d.Category, d.CognitiveLoad, d.Flexibility, d.BeforeStartAt, d.BeforeEndAt, d.AfterStartAt, d.AfterEndAt, d.ReasonCode, d.ReasonLabel}
	}
	payload := struct {
		BaselineVersion string              `json:"baselineVersion"`
		Strategy        RescueStrategy      `json:"strategy"`
		TriggerReason   RescueTriggerReason `json:"triggerReason"`
		DiffItems       any                 `json:"diffItems"`
	}{p.in.BaselineVersion, strategy, p.in.TriggerReason, hashDiffs}
	data, _ := json.Marshal(payload)
	sum := sha256.Sum256(data)
	option.OptionHash = hex.EncodeToString(sum[:])[:16]
	return option
}

func (p *rescuePlanner) markRecommended(options []RescueOptionPlan) {
	bestIdx := -1
	bestScore := math.Inf(-1)
	fatigued := p.isCurrentFatigued()
	for i := range options {
		o := &options[i]
		o.Recommended = false
		if !o.Feasible {
			continue
		}
		score := float64(o.EnergyMatchScore)
		score -= float64(o.MovedCount) * 4.0
		score -= float64(o.DeferredCount) * 7.0
		if o.FatigueRiskLevel == "high" {
			score -= 22.0
		} else if o.FatigueRiskLevel == "moderate" {
			score -= 8.0
		}
		if o.RecoveryMinutes >= int(p.buffer/time.Minute) {
			score += 6.0
		}
		if fatigued && o.Strategy == StrategyProtectRecovery {
			score += 18.0
		}
		if !fatigued && o.Strategy == StrategyMinimizeChanges && o.MovedCount == 0 && o.DeferredCount == 0 && o.EnergyMatchScore >= 65 {
			score += 16.0
		}
		if bestIdx == -1 || score > bestScore+1e-9 {
			bestIdx = i
			bestScore = score
		}
	}
	if bestIdx >= 0 {
		options[bestIdx].Recommended = true
	}
}
