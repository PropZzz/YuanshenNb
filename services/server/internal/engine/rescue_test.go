package engine_test

import (
	"context"
	"encoding/json"
	"reflect"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/engine"
)

func rescueInput() engine.RescueSolverInput {
	now := moment("2026-11-19T09:00:00Z")
	in := engine.RescueSolverInput{Now: now, LocalDay: "2026-11-19", BaselineVersion: "empty:2026-11-19", TriggerReason: engine.TriggerUrgentTask, Profile: profile("UTC"), UrgentTask: &engine.UrgentTaskInput{Title: "Production repair", DurationMinutes: 60, CognitiveLoad: engine.LoadHigh, DeadlineAt: now.Add(3 * time.Hour)}}
	for i := 0; i < 48; i++ {
		in.PredictedCurve = append(in.PredictedCurve, engine.HourlyEnergyPoint{HourStartAt: now.Add(time.Duration(i) * time.Hour), Score: 65, Tier: engine.TierSteady})
	}
	return in
}
func rescue(t *testing.T, in engine.RescueSolverInput) engine.RescueSolverOutput {
	t.Helper()
	out, err := engine.NewRescueEngine().BuildOptions(context.Background(), in)
	if err != nil {
		t.Fatal(err)
	}
	return out
}
func assertRescueHardConstraints(t *testing.T, in engine.RescueSolverInput, option engine.RescueOptionPlan) {
	t.Helper()
	start, end, err := engine.RescueWindowUTC(in.LocalDay, in.Profile.Timezone)
	if err != nil {
		t.Fatal(err)
	}
	seen := map[string]engine.RescueDiffItem{}
	for _, d := range option.DiffItems {
		if d.ItemID != nil {
			seen[d.ItemID.String()] = d
		}
		if !d.AfterStartAt.Before(d.AfterEndAt) {
			t.Fatalf("non-positive schedule %+v", d)
		}
		if d.Op != engine.DiffOpUnchanged && (d.AfterStartAt.Before(in.Now) || d.AfterStartAt.Before(start) || d.AfterEndAt.After(end)) {
			t.Fatalf("created or moved task outside legal horizon %+v", d)
		}
	}
	for _, item := range in.WindowSchedules {
		if item.Status == engine.StatusCancelled {
			continue
		}
		if item.Flexibility == engine.FlexibilityHardLocked || item.Category == engine.CategoryMeeting || item.Status == engine.StatusCompleted || item.Status == engine.StatusInProgress || item.StartAt.Before(in.Now) {
			d, ok := seen[item.ID.String()]
			if !ok || d.Op != engine.DiffOpUnchanged || !d.AfterStartAt.Equal(item.StartAt) || !d.AfterEndAt.Equal(item.EndAt) {
				t.Fatalf("immutable task moved or missing %+v %+v", item, d)
			}
		}
	}
	if option.Feasible {
		for i, a := range option.DiffItems {
			for _, b := range option.DiffItems[i+1:] {
				if a.AfterStartAt.Before(b.AfterEndAt) && b.AfterStartAt.Before(a.AfterEndAt) {
					t.Fatalf("feasible plan overlaps %+v %+v", a, b)
				}
			}
		}
	}
}

func TestRescueThreeStrategiesAreDeterministicAndDoNotMutate(t *testing.T) {
	in := rescueInput()
	a := task("11111111-1111-1111-1111-111111111111", in.Now, 120, engine.LoadHigh)
	a.DeadlineAt = timeptr(in.Now.Add(4 * time.Hour))
	b := task("22222222-2222-2222-2222-222222222222", in.Now.Add(2*time.Hour), 60, engine.LoadMedium)
	lock := task("33333333-3333-3333-3333-333333333333", in.Now.Add(5*time.Hour), 60, engine.LoadMedium)
	lock.Flexibility = engine.FlexibilityHardLocked
	in.WindowSchedules = []engine.ScheduleItemSnapshot{a, b, lock}
	in.BaselineVersion = engine.ComputeBaselineVersion(in.LocalDay, in.WindowSchedules)
	before, _ := json.Marshal(in)
	out := rescue(t, in)
	if len(out.Options) != 3 {
		t.Fatalf("want 3 options got %+v", out)
	}
	hashes := map[string]bool{}
	for _, o := range out.Options {
		if len(o.OptionHash) != 16 || hashes[o.OptionHash] {
			t.Fatalf("invalid option hash %+v", o)
		}
		hashes[o.OptionHash] = true
		assertRescueHardConstraints(t, in, o)
	}
	other := rescue(t, in)
	if !reflect.DeepEqual(out, other) {
		t.Fatal("nondeterministic rescue output")
	}
	after, _ := json.Marshal(in)
	if string(before) != string(after) {
		t.Fatal("rescue mutated input")
	}
	in.WindowSchedules = []engine.ScheduleItemSnapshot{lock, b, a}
	if other = rescue(t, in); !reflect.DeepEqual(out, other) {
		t.Fatal("input order changes rescue hash/plan")
	}
	if out.Options[2].MovedCount > out.Options[0].MovedCount {
		t.Fatal("minimum-change strategy moves more than deadline strategy")
	}
}

func TestRescueNeverMovesMeetingOrAlreadyStartedWork(t *testing.T) {
	in := rescueInput()
	meeting := task("11111111-1111-1111-1111-111111111111", in.Now, 120, engine.LoadHigh)
	meeting.Category = engine.CategoryMeeting
	past := task("22222222-2222-2222-2222-222222222222", in.Now.Add(-time.Hour), 30, engine.LoadHigh)
	past.Status = engine.StatusCompleted
	next := task("33333333-3333-3333-3333-333333333333", in.Now.Add(24*time.Hour), 180, engine.LoadMedium)
	next.Flexibility = engine.FlexibilityHardLocked
	in.WindowSchedules = []engine.ScheduleItemSnapshot{meeting, past, next}
	out := rescue(t, in)
	for _, o := range out.Options {
		assertRescueHardConstraints(t, in, o)
		if !o.Feasible {
			t.Fatalf("expected feasible plan %+v", o)
		}
	}
}

func TestRescueProtectRecoveryAvoidsFatigueAndInsertsRealBuffer(t *testing.T) {
	in := rescueInput()
	in.UrgentTask.DeadlineAt = in.Now.Add(8 * time.Hour)
	for i := 0; i < 9; i++ {
		tier, score := engine.TierSteady, 65
		if i < 2 {
			tier, score = engine.TierDepleted, 20
		}
		in.PredictedCurve = append(in.PredictedCurve, engine.HourlyEnergyPoint{HourStartAt: in.Now.Add(time.Duration(i) * time.Hour), Score: score, Tier: tier})
	}
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectRecovery}
	out := rescue(t, in)
	o := out.Options[0]
	if !o.Feasible || o.RecoveryMinutes < 15 {
		t.Fatalf("recovery plan lacks buffer %+v", o)
	}
	foundUrgent, foundRecovery := false, false
	for _, d := range o.DiffItems {
		if d.Category == engine.CategoryUrgent {
			foundUrgent = true
			if d.AfterStartAt.Before(in.Now.Add(2 * time.Hour)) {
				t.Fatal("high work placed in measured depleted interval")
			}
		}
		if d.Op == engine.DiffOpCreate && d.Category == engine.CategoryRecovery && d.AfterEndAt.Sub(d.AfterStartAt) >= 15*time.Minute {
			foundRecovery = true
		}
	}
	if !foundUrgent || !foundRecovery {
		t.Fatalf("missing urgent or recovery %+v", o)
	}
	assertRescueHardConstraints(t, in, o)
}

func TestRescueImpossibleDeadlineIsHonestAndNeverDropsExistingTasks(t *testing.T) {
	in := rescueInput()
	locked := task("11111111-1111-1111-1111-111111111111", in.Now, 9*60, engine.LoadHigh)
	locked.Flexibility = engine.FlexibilityHardLocked
	in.WindowSchedules = []engine.ScheduleItemSnapshot{locked}
	in.UrgentTask.DeadlineAt = in.Now.Add(time.Hour)
	out := rescue(t, in)
	for _, o := range out.Options {
		if o.Feasible || o.OverdueRiskCount < 1 || o.Summary == "" {
			t.Fatalf("impossible deadline reported success %+v", o)
		}
		assertRescueHardConstraints(t, in, o)
	}
}

func TestRescueMinimizeKeepsOnTimePlanOverLateDirectInsertion(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T14:00:00+08:00")
	in.Profile = profile("Asia/Shanghai")
	in.Strategies = []engine.RescueStrategy{engine.StrategyMinimizeChanges}
	in.UrgentTask.Title = "紧急任务"
	in.UrgentTask.DeadlineAt = moment("2026-11-19T15:00:00+08:00")
	prep := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T14:30:00+08:00"), 30, engine.LoadMedium)
	prep.Title = "整理资料"
	meeting := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T15:00:00+08:00"), 30, engine.LoadMedium)
	meeting.Title = "固定会议"
	meeting.Category = engine.CategoryMeeting
	in.WindowSchedules = []engine.ScheduleItemSnapshot{prep, meeting}

	option := rescue(t, in).Options[0]
	if !option.Feasible || option.OverdueRiskCount != 0 || option.MovedCount != 1 || option.DeferredCount != 0 {
		t.Fatalf("want one on-time move, got %q, diff: %+v", option.Summary, option.DiffItems)
	}
	assertRescuePlacement(t, option, in.UrgentTask.Title, engine.DiffOpCreate, "2026-11-19T14:00:00+08:00", "2026-11-19T15:00:00+08:00")
	assertRescuePlacement(t, option, prep.Title, engine.DiffOpMove, "2026-11-19T15:30:00+08:00", "2026-11-19T16:00:00+08:00")
	assertRescuePlacement(t, option, meeting.Title, engine.DiffOpUnchanged, "2026-11-19T15:00:00+08:00", "2026-11-19T15:30:00+08:00")
}

func TestRescueMinimizeKeepsSearchingAfterInfeasibleDirectInsertion(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T14:00:00Z")
	in.Strategies = []engine.RescueStrategy{engine.StrategyMinimizeChanges}
	in.UrgentTask.DurationMinutes = 30
	in.UrgentTask.DeadlineAt = moment("2026-11-19T16:00:00Z")
	prep := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T14:45:00Z"), 30, engine.LoadMedium)
	prep.DeadlineAt = timeptr(moment("2026-11-19T15:00:00Z"))
	in.WindowSchedules = []engine.ScheduleItemSnapshot{prep}

	// Inserting at 14:00 leaves the original task late. Starting at 14:30
	// displaces it into 14:00–14:30, allowing both to finish in time.
	option := rescue(t, in).Options[0]
	if !option.Feasible || option.OverdueRiskCount != 0 || option.MovedCount != 1 || option.DeferredCount != 0 {
		t.Fatalf("want an on-time plan after the infeasible direct insertion, got %q, diff: %+v", option.Summary, option.DiffItems)
	}
	assertRescuePlacement(t, option, in.UrgentTask.Title, engine.DiffOpCreate, "2026-11-19T14:30:00Z", "2026-11-19T15:00:00Z")
	assertRescuePlacement(t, option, prep.Title, engine.DiffOpMove, "2026-11-19T14:00:00Z", "2026-11-19T14:30:00Z")
}

func TestRescueMinimizeRanksMovesBeforeDeferralsBeforeShift(t *testing.T) {
	in := rescueInput()
	in.Profile = profile("Asia/Shanghai")
	in.Now = moment("2026-11-19T21:30:00+08:00")
	in.Profile.WorkStartMinute = 0
	in.Profile.WorkEndMinute = 24 * 60
	in.Strategies = []engine.RescueStrategy{engine.StrategyMinimizeChanges}
	in.UrgentTask.DurationMinutes = 45
	in.UrgentTask.DeadlineAt = moment("2026-11-19T23:45:00+08:00")
	before := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T21:45:00+08:00"), 45, engine.LoadMedium)
	before.Flexibility = engine.FlexibilityHardLocked
	mail := task("33333333-3333-3333-3333-333333333333", moment("2026-11-19T23:15:00+08:00"), 15, engine.LoadLow)
	mail.Title = "回邮件"
	after := task("44444444-4444-4444-4444-444444444444", moment("2026-11-19T23:45:00+08:00"), 15, engine.LoadMedium)
	after.Flexibility = engine.FlexibilityHardLocked
	tomorrow := task("55555555-5555-5555-5555-555555555555", moment("2026-11-20T00:30:00+08:00"), 23*60+30, engine.LoadMedium)
	tomorrow.Flexibility = engine.FlexibilityHardLocked

	t.Run("prefer same day even with a larger shift", func(t *testing.T) {
		prep := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T22:30:00+08:00"), 30, engine.LoadMedium)
		in.WindowSchedules = []engine.ScheduleItemSnapshot{before, prep, mail, after, tomorrow}

		// Both plans move one task. Moving prep to midnight shifts it 90
		// minutes. Moving mail earlier shifts it 105 minutes but stays today.
		option := rescue(t, in).Options[0]
		if !option.Feasible || option.MovedCount != 1 || option.DeferredCount != 0 {
			t.Fatalf("want one same-day move instead of a deferral, got %q, diff: %+v", option.Summary, option.DiffItems)
		}
		assertRescuePlacement(t, option, in.UrgentTask.Title, engine.DiffOpCreate, "2026-11-19T23:00:00+08:00", "2026-11-19T23:45:00+08:00")
		assertRescuePlacement(t, option, mail.Title, engine.DiffOpMove, "2026-11-19T21:30:00+08:00", "2026-11-19T21:45:00+08:00")
	})

	t.Run("prefer one deferral over two same-day moves", func(t *testing.T) {
		prep := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T22:45:00+08:00"), 30, engine.LoadMedium)
		prep.Title = "整理资料"
		in.WindowSchedules = []engine.ScheduleItemSnapshot{before, prep, mail, after, tomorrow}

		// Starting at 23:00 would move prep to 22:30 and mail to 21:30.
		// Starting at 22:30 defers prep but leaves mail in place.
		option := rescue(t, in).Options[0]
		if !option.Feasible || option.MovedCount != 0 || option.DeferredCount != 1 {
			t.Fatalf("want one deferral instead of two same-day moves, got %q, diff: %+v", option.Summary, option.DiffItems)
		}
		assertRescuePlacement(t, option, in.UrgentTask.Title, engine.DiffOpCreate, "2026-11-19T22:30:00+08:00", "2026-11-19T23:15:00+08:00")
		assertRescuePlacement(t, option, prep.Title, engine.DiffOpDefer, "2026-11-20T00:00:00+08:00", "2026-11-20T00:30:00+08:00")
	})
}

func TestRescueMinimizePrefersShorterTotalShift(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T14:00:00Z")
	in.Strategies = []engine.RescueStrategy{engine.StrategyMinimizeChanges}
	in.UrgentTask.DeadlineAt = moment("2026-11-19T15:30:00Z")
	prep := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T14:15:00Z"), 15, engine.LoadMedium)
	prep.Title = "整理资料"
	meeting := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T15:15:00Z"), 15, engine.LoadMedium)
	meeting.Category = engine.CategoryMeeting
	after := task("33333333-3333-3333-3333-333333333333", moment("2026-11-19T15:30:00Z"), 150, engine.LoadMedium)
	after.Flexibility = engine.FlexibilityHardLocked
	tomorrow := task("44444444-4444-4444-4444-444444444444", moment("2026-11-20T09:00:00Z"), 540, engine.LoadMedium)
	tomorrow.Flexibility = engine.FlexibilityHardLocked
	in.WindowSchedules = []engine.ScheduleItemSnapshot{prep, meeting, after, tomorrow}

	// Inserting at 14:00 moves prep 45 minutes later. Inserting at 14:15
	// moves it only 15 minutes earlier.
	option := rescue(t, in).Options[0]
	if !option.Feasible || option.MovedCount != 1 || option.DeferredCount != 0 {
		t.Fatalf("want one same-day move, got %q, diff: %+v", option.Summary, option.DiffItems)
	}
	assertRescuePlacement(t, option, in.UrgentTask.Title, engine.DiffOpCreate, "2026-11-19T14:15:00Z", "2026-11-19T15:15:00Z")
	assertRescuePlacement(t, option, prep.Title, engine.DiffOpMove, "2026-11-19T14:00:00Z", "2026-11-19T14:15:00Z")
}

func TestRescueMinimizeKeepsSearchingAfterOverlappingDirectInsertion(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T14:00:00Z")
	in.Strategies = []engine.RescueStrategy{engine.StrategyMinimizeChanges}
	in.UrgentTask.DurationMinutes = 30
	in.UrgentTask.DeadlineAt = moment("2026-11-19T16:00:00Z")
	prep := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T14:45:00Z"), 30, engine.LoadMedium)
	prep.Title = "整理资料"
	meeting := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T15:00:00Z"), 15, engine.LoadMedium)
	meeting.Title = "固定会议"
	meeting.Category = engine.CategoryMeeting
	in.WindowSchedules = []engine.ScheduleItemSnapshot{prep, meeting}

	option := rescue(t, in).Options[0]
	if !option.Feasible || option.MovedCount != 1 {
		t.Fatalf("want a feasible plan that resolves the existing overlap, got %q, diff: %+v", option.Summary, option.DiffItems)
	}
	assertRescuePlacement(t, option, prep.Title, engine.DiffOpMove, "2026-11-19T14:00:00Z", "2026-11-19T14:30:00Z")
	assertRescuePlacement(t, option, meeting.Title, engine.DiffOpUnchanged, "2026-11-19T15:00:00Z", "2026-11-19T15:15:00Z")
}

func assertRescuePlacement(t *testing.T, option engine.RescueOptionPlan, title string, op engine.DiffOp, start, end string) {
	t.Helper()
	for _, d := range option.DiffItems {
		if d.Title != title {
			continue
		}
		if d.Op != op || !d.AfterStartAt.Equal(moment(start)) || !d.AfterEndAt.Equal(moment(end)) {
			t.Fatalf("want %s %q at %s to %s, got %+v", op, title, start, end, d)
		}
		return
	}
	t.Fatalf("missing %q in %+v", title, option.DiffItems)
}

func TestRescueDeadlineDeferralAnd48HourDSTHorizon(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-01T14:00:00Z")
	in.LocalDay = "2026-11-01"
	in.Profile = profile("America/New_York")
	in.UrgentTask.DeadlineAt = in.Now.Add(2 * time.Hour)
	in.UrgentTask.DurationMinutes = 120
	// DST Sunday still allows preserving existing work; new work is constrained to local work hours.
	in.WindowSchedules = []engine.ScheduleItemSnapshot{task("11111111-1111-1111-1111-111111111111", in.Now, 480, engine.LoadMedium)}
	out := rescue(t, in)
	for _, o := range out.Options {
		assertRescueHardConstraints(t, in, o)
	}
}

func TestRescueHashBindsBaselineTriggerAndActualDiff(t *testing.T) {
	in := rescueInput()
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectDeadline}
	a := rescue(t, in).Options[0].OptionHash
	in.BaselineVersion = "another"
	b := rescue(t, in).Options[0].OptionHash
	if a == b {
		t.Fatal("hash ignores baseline")
	}
	in.UrgentTask.Title = "Another urgent job"
	c := rescue(t, in).Options[0].OptionHash
	if b == c {
		t.Fatal("hash ignores diff content")
	}
}

func TestRescueValidationAndNoUrgentFatigueMode(t *testing.T) {
	in := rescueInput()
	in.UrgentTask.DeadlineAt = in.Now
	if _, err := engine.NewRescueEngine().BuildOptions(context.Background(), in); err == nil {
		t.Fatal("past urgent deadline accepted")
	}
	in = rescueInput()
	in.Strategies = []engine.RescueStrategy{"invented"}
	if _, err := engine.NewRescueEngine().BuildOptions(context.Background(), in); err == nil {
		t.Fatal("unknown strategy accepted")
	}
	in = rescueInput()
	in.TriggerReason = engine.TriggerWearableFatigue
	in.UrgentTask = nil
	out := rescue(t, in)
	if len(out.Options) != 3 {
		t.Fatal("fatigue rescue needs all 3 options")
	}
}

func TestRescueRecoveryCannotSucceedWithoutAnyRecoverySpace(t *testing.T) {
	in := rescueInput()
	in.UrgentTask = nil
	in.TriggerReason = engine.TriggerWearableFatigue
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectRecovery}
	a := task("11111111-1111-1111-1111-111111111111", in.Now, 9*60, engine.LoadMedium)
	a.Flexibility = engine.FlexibilityHardLocked
	b := task("22222222-2222-2222-2222-222222222222", in.Now.Add(24*time.Hour), 9*60, engine.LoadMedium)
	b.Flexibility = engine.FlexibilityHardLocked
	in.WindowSchedules = []engine.ScheduleItemSnapshot{a, b}
	out := rescue(t, in)
	if out.Options[0].Feasible || out.Options[0].RecoveryMinutes != 0 {
		t.Fatalf("recovery strategy claims success without restoration: %+v", out)
	}
}

func TestRescueDefersWithoutShorteningAndFlagsUnavoidableDeadline(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T16:00:00Z")
	in.UrgentTask.DeadlineAt = in.Now.Add(2 * time.Hour)
	a := task("11111111-1111-1111-1111-111111111111", in.Now, 120, engine.LoadMedium)
	in.WindowSchedules = []engine.ScheduleItemSnapshot{a}
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectDeadline}
	out := rescue(t, in)
	o := out.Options[0]
	if !o.Feasible || o.DeferredCount != 1 {
		t.Fatalf("task should move to next day intact: %+v", o)
	}
	for _, d := range o.DiffItems {
		if d.ItemID != nil && d.AfterEndAt.Sub(d.AfterStartAt) != 2*time.Hour {
			t.Fatal("task duration shortened")
		}
	}
	assertRescueHardConstraints(t, in, o)
}

func TestRescueCancelledTaskIsNotResurrected(t *testing.T) {
	in := rescueInput()
	a := task("11111111-1111-1111-1111-111111111111", in.Now, 120, engine.LoadHigh)
	a.Status = engine.StatusCancelled
	in.WindowSchedules = []engine.ScheduleItemSnapshot{a}
	for _, o := range rescue(t, in).Options {
		for _, d := range o.DiffItems {
			if d.ItemID != nil && *d.ItemID == a.ID {
				t.Fatal("cancelled task resurrected")
			}
		}
	}
}

func TestRescueFatigueConstraintIsNotMislabeledAsDeadlineRisk(t *testing.T) {
	in := rescueInput()
	in.UrgentTask = nil
	in.TriggerReason = engine.TriggerWearableFatigue
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectRecovery}
	a := task("11111111-1111-1111-1111-111111111111", in.Now, 60, engine.LoadHigh)
	a.Flexibility = engine.FlexibilityHardLocked
	in.WindowSchedules = []engine.ScheduleItemSnapshot{a}
	in.PredictedCurve = []engine.HourlyEnergyPoint{{HourStartAt: in.Now, Score: 20, Tier: engine.TierDepleted}}
	o := rescue(t, in).Options[0]
	if o.Feasible || o.OverdueRiskCount != 0 {
		t.Fatalf("fatigue restriction was mislabeled as a deadline: %+v", o)
	}
}

func TestRescueShortRecoveryDoesNotSatisfyMinimumBuffer(t *testing.T) {
	in := rescueInput()
	in.UrgentTask = nil
	in.TriggerReason = engine.TriggerWearableFatigue
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectRecovery}
	in.Profile.MinRecoveryBufferMin = 30
	short := task("11111111-1111-1111-1111-111111111111", in.Now, 5, engine.LoadLow)
	short.Category = engine.CategoryRecovery
	in.WindowSchedules = []engine.ScheduleItemSnapshot{short}
	o := rescue(t, in).Options[0]
	found := false
	for _, d := range o.DiffItems {
		if d.Category == engine.CategoryRecovery && d.AfterEndAt.Sub(d.AfterStartAt) >= 30*time.Minute {
			found = true
		}
	}
	if o.Feasible && !found {
		t.Fatalf("5m recovery incorrectly satisfied 30m buffer: %+v", o)
	}
}

func TestRescueFutureLocalDayUsesSelectedHorizon(t *testing.T) {
	in := rescueInput()
	in.LocalDay = "2026-11-20"
	in.UrgentTask.DeadlineAt = moment("2026-11-20T12:00:00Z")
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectDeadline}
	o := rescue(t, in).Options[0]
	if !o.Feasible {
		t.Fatalf("future selected day is not schedulable: %+v", o)
	}
	assertRescueHardConstraints(t, in, o)
}

func TestRescueMinimizePrefersPeakOverDipWhenZeroMoves(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T12:00:00Z")
	in.UrgentTask.DeadlineAt = moment("2026-11-19T17:00:00Z")
	in.PredictedCurve = []engine.HourlyEnergyPoint{
		{HourStartAt: moment("2026-11-19T12:00:00Z"), Score: 42, Tier: engine.TierStrained},
		{HourStartAt: moment("2026-11-19T13:00:00Z"), Score: 45, Tier: engine.TierStrained},
		{HourStartAt: moment("2026-11-19T14:00:00Z"), Score: 86, Tier: engine.TierPeak},
		{HourStartAt: moment("2026-11-19T15:00:00Z"), Score: 84, Tier: engine.TierPeak},
		{HourStartAt: moment("2026-11-19T16:00:00Z"), Score: 68, Tier: engine.TierSteady},
	}
	in.Strategies = []engine.RescueStrategy{engine.StrategyMinimizeChanges}
	o := rescue(t, in).Options[0]
	if !o.Feasible || o.MovedCount != 0 {
		t.Fatalf("expected feasible zero-move option, got %+v", o)
	}
	assertRescuePlacement(t, o, in.UrgentTask.Title, engine.DiffOpCreate, "2026-11-19T14:00:00Z", "2026-11-19T15:00:00Z")
	if o.EnergyMatchScore < 80 {
		t.Fatalf("expected high energy match score, got %d", o.EnergyMatchScore)
	}
	if len(o.ExplanationTags) == 0 {
		t.Fatalf("expected explanation tags, got empty")
	}
}

func TestRescueProtectRecoveryMovesFatiguedHighLoadWithoutSpammingRoutineBuffers(t *testing.T) {
	in := rescueInput()
	in.UrgentTask = nil
	in.TriggerReason = engine.TriggerWearableFatigue
	in.Now = moment("2026-11-19T13:00:00Z")
	in.PredictedCurve = []engine.HourlyEnergyPoint{
		{HourStartAt: moment("2026-11-19T13:00:00Z"), Score: 32, Tier: engine.TierDepleted},
		{HourStartAt: moment("2026-11-19T14:00:00Z"), Score: 40, Tier: engine.TierStrained},
		{HourStartAt: moment("2026-11-19T15:00:00Z"), Score: 66, Tier: engine.TierSteady},
		{HourStartAt: moment("2026-11-19T16:00:00Z"), Score: 70, Tier: engine.TierSteady},
		{HourStartAt: moment("2026-11-19T17:00:00Z"), Score: 64, Tier: engine.TierSteady},
	}
	heavy := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T13:00:00Z"), 60, engine.LoadHigh)
	heavy.Title = "架构评审"
	routine := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T14:15:00Z"), 30, engine.LoadLow)
	routine.Category = engine.CategoryRoutine
	routine.Title = "回复邮件"
	in.WindowSchedules = []engine.ScheduleItemSnapshot{heavy, routine}
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectRecovery}
	o := rescue(t, in).Options[0]
	if !o.Feasible {
		t.Fatalf("expected feasible recovery plan, got %+v", o)
	}
	for _, d := range o.DiffItems {
		if d.Title == "架构评审" {
			if d.AfterStartAt.Before(moment("2026-11-19T15:00:00Z")) {
				t.Fatalf("expected fatigued high-load task moved out of depleted/strained window, got %+v", d)
			}
			if d.BeforeEnergyScore == nil || d.AfterEnergyScore == nil || *d.AfterEnergyScore <= *d.BeforeEnergyScore {
				t.Fatalf("expected improved before/after energy score on moved task, got %+v", d)
			}
		}
		if d.Title == "回复邮件" && d.Op != engine.DiffOpUnchanged {
			t.Fatalf("expected low-load routine task preserved in place, got %+v", d)
		}
	}
	createdRecovery := 0
	for _, d := range o.DiffItems {
		if d.Op == engine.DiffOpCreate && d.Category == engine.CategoryRecovery {
			createdRecovery++
		}
	}
	if createdRecovery > 2 {
		t.Fatalf("expected smart recovery buffers without spamming, got %d", createdRecovery)
	}
}

func TestRescueProtectDeadlinePreservesUnconflictedTasks(t *testing.T) {
	in := rescueInput()
	in.Now = moment("2026-11-19T09:00:00Z")
	in.UrgentTask.DurationMinutes = 60
	in.UrgentTask.DeadlineAt = moment("2026-11-19T11:00:00Z")
	afternoon := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T15:00:00Z"), 60, engine.LoadMedium)
	afternoon.Title = "下午复盘"
	in.WindowSchedules = []engine.ScheduleItemSnapshot{afternoon}
	in.Strategies = []engine.RescueStrategy{engine.StrategyProtectDeadline}
	o := rescue(t, in).Options[0]
	if !o.Feasible || o.MovedCount != 0 {
		t.Fatalf("expected unconflicted afternoon task untouched, got %+v", o)
	}
	assertRescuePlacement(t, o, "下午复盘", engine.DiffOpUnchanged, "2026-11-19T15:00:00Z", "2026-11-19T16:00:00Z")
}

func TestRescueMarksRecommendedOptionByCurrentEnergyState(t *testing.T) {
	in := rescueInput()
	scoreLow := 32
	tierLow := engine.TierDepleted
	in.CurrentEnergyScore = &scoreLow
	in.CurrentEnergyTier = &tierLow
	in.ActiveOverload = true
	in.UrgentTask.DeadlineAt = in.Now.Add(8 * time.Hour)
	out := rescue(t, in)
	var rec *engine.RescueOptionPlan
	for i := range out.Options {
		if out.Options[i].Recommended {
			if rec != nil {
				t.Fatalf("expected at most one recommended option")
			}
			rec = &out.Options[i]
		}
	}
	if rec == nil || rec.Strategy != engine.StrategyProtectRecovery {
		t.Fatalf("expected protect_recovery recommended under fatigue/overload, got %+v", out.Options)
	}
}
