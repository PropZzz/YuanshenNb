package engine_test

import (
	"context"
	"reflect"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/engine"
)

func baseGoalPlanInput() engine.GoalPlanInput {
	now := moment("2026-11-16T08:00:00+08:00")
	return engine.GoalPlanInput{
		Now:             now,
		StartDay:        "2026-11-16", // Monday
		HorizonDays:     14,
		GoalTitle:       "系统学习 Go 并发",
		GoalPriority:    "P1",
		CadenceMode:     engine.GoalCadenceWeeklyN,
		TimesPerWeek:    3,
		IncludeWeekends: true,
		PreferredPeriod: engine.GoalPeriodAuto,
		Profile:         profile("Asia/Shanghai"),
		Templates: []engine.GoalSessionTemplate{
			{PhaseTitle: "基础", StepTitle: "理解 Goroutine", Title: "Goroutine 原理", DurationMinutes: 45, CognitiveLoad: engine.LoadHigh, Category: engine.CategoryDeepWork, AttributeTag: "study"},
			{PhaseTitle: "实践", StepTitle: "Channel 模式", Title: "Channel 实战", DurationMinutes: 60, CognitiveLoad: engine.LoadHigh, Category: engine.CategoryDeepWork, AttributeTag: "coding"},
			{PhaseTitle: "复盘", StepTitle: "梳理笔记", Title: "并发错题复盘", DurationMinutes: 30, CognitiveLoad: engine.LoadLow, Category: engine.CategoryRoutine, AttributeTag: "review"},
		},
	}
}

func TestGoalPlannerWeeklyNSpacingAndNoOverlap(t *testing.T) {
	in := baseGoalPlanInput()
	// Fill Monday with heavy meetings so planner prefers less overloaded days.
	mon := moment("2026-11-16T09:00:00+08:00")
	blocker := task("11111111-1111-1111-1111-111111111111", mon, 8*60, engine.LoadHigh)
	blocker.Category = engine.CategoryMeeting
	in.ExistingSchedules = []engine.ScheduleItemSnapshot{blocker}

	out, err := engine.NewGoalPlannerEngine().Plan(context.Background(), in)
	if err != nil {
		t.Fatal(err)
	}
	if out.Metrics.TotalSessions != 6 || out.Metrics.ScheduledCount != 6 {
		t.Fatalf("expected 6 scheduled sessions for 2 weeks x 3/wk, got %+v", out.Metrics)
	}
	if out.Metrics.SpacingScore < 75 {
		t.Fatalf("expected good spacing score, got %d", out.Metrics.SpacingScore)
	}
	// Verify strict zero overlap with existing schedules and between sessions.
	for i, s := range out.Sessions {
		if !s.Scheduled || s.StartAt == nil || s.EndAt == nil {
			t.Fatalf("expected session %d scheduled: %+v", i, s)
		}
		if s.StartAt.Before(blocker.EndAt) && blocker.StartAt.Before(*s.EndAt) {
			t.Fatalf("session overlapped existing meeting: %+v", s)
		}
		for j := i + 1; j < len(out.Sessions); j++ {
			o := out.Sessions[j]
			if o.StartAt != nil && s.StartAt.Before(*o.EndAt) && o.StartAt.Before(*s.EndAt) {
				t.Fatalf("sessions %d and %d overlap", i, j)
			}
		}
	}
	// Determinism check.
	again, err := engine.NewGoalPlannerEngine().Plan(context.Background(), in)
	if err != nil || !reflect.DeepEqual(out, again) {
		t.Fatalf("goal planner is not deterministic")
	}
}

func TestGoalPlannerMatchesHighToPeakAndLowToSteady(t *testing.T) {
	in := baseGoalPlanInput()
	in.CadenceMode = engine.GoalCadenceDaily
	in.HorizonDays = 1
	in.Templates = []engine.GoalSessionTemplate{
		{Title: "核心攻坚", DurationMinutes: 60, CognitiveLoad: engine.LoadHigh, Category: engine.CategoryDeepWork},
	}
	in.MultiDayCurve = []engine.HourlyEnergyPoint{
		{HourStartAt: moment("2026-11-16T09:00:00+08:00"), Score: 45, Tier: engine.TierStrained},
		{HourStartAt: moment("2026-11-16T10:00:00+08:00"), Score: 90, Tier: engine.TierPeak},
		{HourStartAt: moment("2026-11-16T11:00:00+08:00"), Score: 66, Tier: engine.TierSteady},
		{HourStartAt: moment("2026-11-16T14:00:00+08:00"), Score: 62, Tier: engine.TierSteady},
		{HourStartAt: moment("2026-11-16T15:00:00+08:00"), Score: 68, Tier: engine.TierSteady},
		{HourStartAt: moment("2026-11-16T16:00:00+08:00"), Score: 60, Tier: engine.TierSteady},
		{HourStartAt: moment("2026-11-16T17:00:00+08:00"), Score: 52, Tier: engine.TierStrained},
	}

	out, err := engine.NewGoalPlannerEngine().Plan(context.Background(), in)
	if err != nil {
		t.Fatal(err)
	}
	if !out.Sessions[0].StartAt.Equal(moment("2026-11-16T10:00:00+08:00")) {
		t.Fatalf("expected high-load session at 10:00 peak, got %v", out.Sessions[0].StartAt)
	}

	in.Templates[0] = engine.GoalSessionTemplate{Title: "轻量整理", DurationMinutes: 60, CognitiveLoad: engine.LoadLow, Category: engine.CategoryRoutine}
	outLow, err := engine.NewGoalPlannerEngine().Plan(context.Background(), in)
	if err != nil {
		t.Fatal(err)
	}
	if outLow.Sessions[0].StartAt.Equal(moment("2026-11-16T10:00:00+08:00")) {
		t.Fatalf("expected low-load session to avoid 10:00 peak and save it for deep work, got %v", outLow.Sessions[0].StartAt)
	}
}

func TestGoalPlannerDeadlineCapsAndUnscheduledIsHonest(t *testing.T) {
	in := baseGoalPlanInput()
	dl := "2026-11-18"
	in.GoalDeadline = &dl
	in.CadenceMode = engine.GoalCadenceDaily
	in.ExistingSchedules = []engine.ScheduleItemSnapshot{
		{ID: uuid.New(), Title: "Full Mon", Category: engine.CategoryMeeting, CognitiveLoad: engine.LoadMedium, Flexibility: engine.FlexibilityHardLocked, Status: engine.StatusPlanned, StartAt: moment("2026-11-16T09:00:00+08:00"), EndAt: moment("2026-11-16T18:00:00+08:00")},
		{ID: uuid.New(), Title: "Full Tue", Category: engine.CategoryMeeting, CognitiveLoad: engine.LoadMedium, Flexibility: engine.FlexibilityHardLocked, Status: engine.StatusPlanned, StartAt: moment("2026-11-17T09:00:00+08:00"), EndAt: moment("2026-11-17T18:00:00+08:00")},
		{ID: uuid.New(), Title: "Full Wed", Category: engine.CategoryMeeting, CognitiveLoad: engine.LoadMedium, Flexibility: engine.FlexibilityHardLocked, Status: engine.StatusPlanned, StartAt: moment("2026-11-18T09:00:00+08:00"), EndAt: moment("2026-11-18T18:00:00+08:00")},
	}
	out, err := engine.NewGoalPlannerEngine().Plan(context.Background(), in)
	if err != nil {
		t.Fatal(err)
	}
	if out.EndDay != "2026-11-18" || out.HorizonDays != 3 {
		t.Fatalf("expected deadline to cap horizon to 3 days ending 2026-11-18, got %+v", out)
	}
	if out.Metrics.ScheduledCount != 0 || out.Sessions[0].UnscheduledReason == "" {
		t.Fatalf("expected honest unscheduled result when all days full, got %+v", out)
	}
	_ = time.UTC
}
