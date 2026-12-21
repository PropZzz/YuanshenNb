package engine_test

import (
	"context"
	"encoding/json"
	"math"
	"reflect"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/engine"
)

func moment(s string) time.Time { return timeMust(s) }
func timeMust(s string) time.Time {
	t, err := time.Parse(time.RFC3339, s)
	if err != nil {
		panic(err)
	}
	return t
}
func floatptr(v float64) *float64    { return &v }
func timeptr(v time.Time) *time.Time { return &v }
func profile(zone string) engine.EnergyProfileInput {
	return engine.EnergyProfileInput{WorkScheduleProfile: engine.WorkScheduleProfile{Timezone: zone, WorkStartMinute: 9 * 60, WorkEndMinute: 18 * 60, Chronotype: engine.ChronotypeBalanced, MinRecoveryBufferMin: 15}}
}
func sample(source engine.SourceType, metric engine.MetricType, at time.Time, value float64) engine.BiometricSampleInput {
	return engine.BiometricSampleInput{SourceType: source, MetricType: metric, RecordedAt: at, NumericValue: value}
}
func sleepSample(source engine.SourceType, start, end time.Time) engine.BiometricSampleInput {
	return engine.BiometricSampleInput{SourceType: source, MetricType: engine.MetricSleepSession, RecordedAt: start, EndAt: &end, NumericValue: end.Sub(start).Minutes(), Unit: "minutes"}
}
func task(id string, start time.Time, minutes int, load engine.CognitiveLoad) engine.ScheduleItemSnapshot {
	return engine.ScheduleItemSnapshot{ID: uuid.MustParse(id), Title: "Private task", Category: engine.CategoryDeepWork, CognitiveLoad: load, Flexibility: engine.FlexibilityFlexible, Status: engine.StatusPlanned, StartAt: start, EndAt: start.Add(time.Duration(minutes) * time.Minute), DurationMinutes: minutes, UpdatedAt: start.Add(-time.Hour)}
}
func compute(t *testing.T, in engine.EnergyComputeInput) engine.EnergyComputeOutput {
	t.Helper()
	out, err := engine.NewEnergyEngine().ComputeSnapshot(context.Background(), in)
	if err != nil {
		t.Fatal(err)
	}
	return out
}

func TestEnergyBaselineGoldenAndDST(t *testing.T) {
	for _, tt := range []struct {
		day, zone string
		hours     int
	}{{"2026-11-19", "Asia/Shanghai", 24}, {"2026-03-08", "America/New_York", 23}, {"2026-11-01", "America/New_York", 25}, {"2026-11-19", "Asia/Kathmandu", 24}} {
		t.Run(tt.day+tt.zone, func(t *testing.T) {
			start, end, err := engine.LocalDayWindowUTC(tt.day, tt.zone)
			if err != nil {
				t.Fatal(err)
			}
			in := engine.EnergyComputeInput{Now: start.Add(10 * time.Hour), LocalDay: tt.day, Profile: profile(tt.zone)}
			out := compute(t, in)
			if len(out.HourlyCurve) != tt.hours {
				t.Fatalf("curve has %d points, want %d", len(out.HourlyCurve), tt.hours)
			}
			for i, p := range out.HourlyCurve {
				if !p.HourStartAt.Equal(start.Add(time.Duration(i)*time.Hour)) || !p.HourStartAt.Before(end) {
					t.Fatalf("wrong UTC hour %v", p)
				}
			}
			if out.DataFreshness != engine.FreshnessBaselineOnly || out.Drivers.AutonomicDeltaScore != 0 {
				t.Fatalf("dishonest baseline: %+v", out)
			}
			if out.Diagnostics.LastSyncedAt != nil || out.Diagnostics.PrimarySource != nil || out.Diagnostics.BaselineReadyDays != 0 {
				t.Fatal("baseline exposes stale diagnostics")
			}
			if out.Diagnostics.ModelConfidence == nil || *out.Diagnostics.ModelConfidence > 0.45 {
				t.Fatalf("baseline confidence should remain honestly low: %+v", out.Diagnostics)
			}
			// V3 healthy baseline reaches realistic morning peak (>= 80) instead of capping at 56.
			if out.Score < 80 || out.Tier != engine.TierPeak {
				t.Fatalf("healthy morning baseline should reach peak: score=%d tier=%s drivers=%+v", out.Score, out.Tier, out.Drivers)
			}
			// Glass-box additive decomposition identity holds cleanly.
			sum := out.Drivers.SleepRecoveryScore + out.Drivers.AutonomicDeltaScore + out.Drivers.CircadianScore - out.Drivers.CognitiveLoadDrainScore + out.Drivers.RecoveryBufferBonusScore
			if math.Abs(float64(out.Score)-math.Round(sum)) > 1 {
				t.Fatalf("drivers do not reconcile with score: score=%d sum=%.2f drivers=%+v", out.Score, sum, out.Drivers)
			}
		})
	}
}

func TestEnergyFreshnessAndArtifactFiltering(t *testing.T) {
	now := moment("2026-11-19T10:00:00Z")
	for _, tt := range []struct {
		name    string
		samples []engine.BiometricSampleInput
		want    engine.DataFreshness
	}{
		{"live", []engine.BiometricSampleInput{sample(engine.SourceBLEGATT, engine.MetricHeartRate, now.Add(-time.Minute), 65)}, engine.FreshnessLiveWearable},
		{"recent", []engine.BiometricSampleInput{sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.Add(-4*time.Hour), 55)}, engine.FreshnessRecentWearable},
		{"replay", []engine.BiometricSampleInput{sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.Add(-time.Minute), 55)}, engine.FreshnessReplayDemo},
		{"stale", []engine.BiometricSampleInput{sample(engine.SourceBLEGATT, engine.MetricHeartRate, now.Add(-49*time.Hour), 65)}, engine.FreshnessBaselineOnly},
		{"future", []engine.BiometricSampleInput{sample(engine.SourceBLEGATT, engine.MetricHeartRate, now.Add(time.Hour), 65)}, engine.FreshnessBaselineOnly},
		{"artifact", []engine.BiometricSampleInput{sample(engine.SourceBLEGATT, engine.MetricHeartRate, now, 999), sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now, math.NaN())}, engine.FreshnessBaselineOnly},
		{"latest_replay", []engine.BiometricSampleInput{sample(engine.SourceHealthConnect, engine.MetricHeartRate, now.Add(-time.Hour), 65), sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.Add(-time.Minute), 55)}, engine.FreshnessReplayDemo},
	} {
		t.Run(tt.name, func(t *testing.T) {
			out := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: tt.samples})
			if out.DataFreshness != tt.want {
				t.Fatalf("got %s want %s", out.DataFreshness, tt.want)
			}
		})
	}
}

func TestEnergySleepMergeStagesAndV3AutonomicDeterminism(t *testing.T) {
	now := moment("2026-11-19T10:00:00Z")
	start := moment("2026-11-18T23:00:00Z")
	deep, rem, awake := engine.SleepStageDeep, engine.SleepStageREM, engine.SleepStageAwake
	samples := []engine.BiometricSampleInput{}
	for i, v := range []float64{40, 50, 60} {
		samples = append(samples, sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.AddDate(0, 0, -i-1), v), sample(engine.SourceHealthConnect, engine.MetricRestingHR, now.AddDate(0, 0, -i-1), 60))
	}
	first := sleepSample(engine.SourceHealthConnect, start, start.Add(4*time.Hour))
	second := sleepSample(engine.SourceHealthConnect, start.Add(4*time.Hour+30*time.Minute), start.Add(8*time.Hour))
	d := sample(engine.SourceHealthConnect, engine.MetricSleepStage, start, 90)
	d.EndAt = timeptr(start.Add(90 * time.Minute))
	d.SleepStage = &deep
	r := sample(engine.SourceHealthConnect, engine.MetricSleepStage, start.Add(2*time.Hour), 100)
	r.EndAt = timeptr(start.Add(220 * time.Minute))
	r.SleepStage = &rem
	aw := sample(engine.SourceHealthConnect, engine.MetricSleepStage, start.Add(5*time.Hour), 15)
	aw.EndAt = timeptr(start.Add(5*time.Hour + 15*time.Minute))
	aw.SleepStage = &awake
	samples = append(samples, first, second, d, r, aw, sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.Add(-time.Minute), 60), sample(engine.SourceHealthConnect, engine.MetricRestingHR, now.Add(-time.Minute), 65))
	in := engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: samples}
	out := compute(t, in)

	// 480m span - 30m gap WASO - 15m awake stage = 435m effective TST.
	if out.Drivers.SleepDurationMinutes == nil || *out.Drivers.SleepDurationMinutes != 435 {
		t.Fatalf("fragment merging & WASO accounting wrong: %+v", out.Drivers)
	}
	if out.Drivers.SleepEfficiency == nil || math.Abs(*out.Drivers.SleepEfficiency-435.0/480.0) > 0.01 {
		t.Fatalf("sleep efficiency wrong: %+v", out.Drivers.SleepEfficiency)
	}
	if out.Diagnostics.BaselineReadyDays != 3 || out.Diagnostics.HRVBaselineMs == nil || *out.Diagnostics.HRVBaselineMs < 40 || *out.Diagnostics.HRVBaselineMs > 60 {
		t.Fatalf("robust lnRMSSD baseline out of bounds: %+v", out.Diagnostics)
	}
	if out.UpdatedHRVBaseline == nil || out.UpdatedRHRBaseline == nil {
		t.Fatal("baseline updates missing")
	}
	// RHR +5 bpm pulls autonomic slightly negative even with modestly elevated HRV.
	if out.Drivers.AutonomicDeltaScore >= 0 {
		t.Fatalf("expected net negative autonomic score with +5 bpm RHR penalty, got %+v", out.Drivers.AutonomicDeltaScore)
	}
	if out.Score < 70 || out.Score > 95 {
		t.Fatalf("unexpected score range: %d (%+v)", out.Score, out.Drivers)
	}

	// Strict determinism under sample permutation and zero input mutation.
	before, _ := json.Marshal(in)
	reversed := append([]engine.BiometricSampleInput(nil), samples...)
	for i, j := 0, len(reversed)-1; i < j; i, j = i+1, j-1 {
		reversed[i], reversed[j] = reversed[j], reversed[i]
	}
	in.Samples14Days = reversed
	if other := compute(t, in); !reflect.DeepEqual(out, other) {
		t.Fatal("sample ordering changed output")
	}
	in.Samples14Days = samples
	after, _ := json.Marshal(in)
	if string(before) != string(after) {
		t.Fatal("input mutated")
	}
}

func TestEnergyNapRechargesInsteadOfOverwritingNightSleep(t *testing.T) {
	now := moment("2026-11-19T14:30:00Z")
	nightSleep := sleepSample(engine.SourceHealthConnect, moment("2026-11-18T23:30:00Z"), moment("2026-11-19T07:00:00Z"))
	afternoonNap := sleepSample(engine.SourceHealthConnect, moment("2026-11-19T13:15:00Z"), moment("2026-11-19T13:45:00Z"))
	work := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T09:00:00Z"), 180, engine.LoadHigh)

	noNap := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		Samples14Days: []engine.BiometricSampleInput{nightSleep},
		DaySchedules:  []engine.ScheduleItemSnapshot{work},
	})
	withNap := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		Samples14Days: []engine.BiometricSampleInput{nightSleep, afternoonNap},
		DaySchedules:  []engine.ScheduleItemSnapshot{work},
	})

	if withNap.Drivers.SleepDurationMinutes == nil || *withNap.Drivers.SleepDurationMinutes != 450 {
		t.Fatalf("nap overwrote main night sleep! got %+v", withNap.Drivers.SleepDurationMinutes)
	}
	if withNap.Drivers.NapDurationMinutes == nil || *withNap.Drivers.NapDurationMinutes != 30 {
		t.Fatalf("nap duration not tracked: %+v", withNap.Drivers.NapDurationMinutes)
	}
	if withNap.Score <= noNap.Score+4 {
		t.Fatalf("30m power nap should meaningfully boost afternoon score: withNap=%d noNap=%d", withNap.Score, noNap.Score)
	}
}

func TestEnergyMultiDaySleepDebtReducesCapacityCeiling(t *testing.T) {
	now := moment("2026-11-19T10:00:00Z")
	buildHistory := func(priorHours int) []engine.BiometricSampleInput {
		var out []engine.BiometricSampleInput
		for d := 4; d >= 1; d-- {
			wake := moment("2026-11-19T07:00:00Z").AddDate(0, 0, -d)
			out = append(out, sleepSample(engine.SourceHealthConnect, wake.Add(-time.Duration(priorHours)*time.Hour), wake))
		}
		// Identical 7.5h recovery night right before today.
		out = append(out, sleepSample(engine.SourceHealthConnect, moment("2026-11-18T23:30:00Z"), moment("2026-11-19T07:00:00Z")))
		return out
	}

	rested := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: buildHistory(8)})
	indebted := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: buildHistory(4)})

	if indebted.Drivers.SleepDebtMinutes == nil || *indebted.Drivers.SleepDebtMinutes < 150 {
		t.Fatalf("multi-day chronic sleep debt not tracked: %+v", indebted.Drivers.SleepDebtMinutes)
	}
	if indebted.Score >= rested.Score-6 {
		t.Fatalf("chronic sleep debt did not cap recovery ceiling: rested=%d indebted=%d", rested.Score, indebted.Score)
	}
}

func TestEnergyLiveHeartRateCaloriesAndDaytimeHRVAreLocalized(t *testing.T) {
	now := moment("2026-11-19T15:00:00Z")
	baseSamples := []engine.BiometricSampleInput{
		sleepSample(engine.SourceHealthConnect, moment("2026-11-18T23:30:00Z"), moment("2026-11-19T07:00:00Z")),
		sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, moment("2026-11-19T06:30:00Z"), 62),
		sample(engine.SourceHealthConnect, engine.MetricRestingHR, moment("2026-11-19T06:30:00Z"), 58),
	}
	for d := 1; d <= 5; d++ {
		tDay := moment("2026-11-19T06:30:00Z").AddDate(0, 0, -d)
		baseSamples = append(baseSamples,
			sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, tDay, 60),
			sample(engine.SourceHealthConnect, engine.MetricRestingHR, tDay, 58),
		)
	}

	calm := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: baseSamples})

	// Add midday intense workout (HR 168 bpm + 420 kcal over 12:00-13:00) and afternoon acute HRV dip (22 ms at 14:15).
	stressedSamples := append([]engine.BiometricSampleInput(nil), baseSamples...)
	for m := 0; m < 60; m += 10 {
		stressedSamples = append(stressedSamples, sample(engine.SourceBLEGATT, engine.MetricHeartRate, moment("2026-11-19T12:00:00Z").Add(time.Duration(m)*time.Minute), 168))
	}
	calEnd := moment("2026-11-19T13:00:00Z")
	stressedSamples = append(stressedSamples, engine.BiometricSampleInput{
		SourceType: engine.SourceHealthConnect, MetricType: engine.MetricActiveCalories,
		RecordedAt: moment("2026-11-19T12:00:00Z"), EndAt: &calEnd, NumericValue: 420, Unit: "kcal",
	})
	stressedSamples = append(stressedSamples, sample(engine.SourceBLEGATT, engine.MetricHRVRMSSD, moment("2026-11-19T14:15:00Z"), 22))

	stressed := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: stressedSamples})

	if stressed.Drivers.LiveStressDrainScore == nil || *stressed.Drivers.LiveStressDrainScore < 5 {
		t.Fatalf("live HR/calories/HRV stress did not accumulate: %+v", stressed.Drivers)
	}
	if stressed.Score >= calm.Score-4 {
		t.Fatalf("live physiological stress should reduce afternoon score: calm=%d stressed=%d", calm.Score, stressed.Score)
	}
	// Critical V3 guarantee: afternoon BLE stress NEVER retroactively alters morning 09:00 or 10:00 scores!
	if stressed.HourlyCurve[9].Score != calm.HourlyCurve[9].Score || stressed.HourlyCurve[10].Score != calm.HourlyCurve[10].Score {
		t.Fatalf("afternoon live stress retroactively mutated morning curve: calm(9,10)=(%d,%d) stressed=(%d,%d)",
			calm.HourlyCurve[9].Score, calm.HourlyCurve[10].Score, stressed.HourlyCurve[9].Score, stressed.HourlyCurve[10].Score)
	}
}

func TestEnergyFocusSessionsAndMoodBreathingCalibration(t *testing.T) {
	now := moment("2026-11-19T11:30:00Z")
	base := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC")})

	// 1. Unscheduled real focus session adds load without faking wearable freshness.
	withFocus := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		DayFocus: []engine.FocusSessionInput{{
			ID: uuid.New(), Mode: "flow", StartedAt: moment("2026-11-19T09:00:00Z"), EndedAt: moment("2026-11-19T10:30:00Z"), DurationSeconds: 5400,
		}},
	})
	if withFocus.DataFreshness != engine.FreshnessBaselineOnly {
		t.Fatalf("focus session faked wearable freshness: %s", withFocus.DataFreshness)
	}
	if withFocus.Drivers.FocusLoadDrainScore == nil || *withFocus.Drivers.FocusLoadDrainScore <= 0 || withFocus.Score >= base.Score-4 {
		t.Fatalf("unscheduled focus session should drain energy: base=%d withFocus=%d drivers=%+v", base.Score, withFocus.Score, withFocus.Drivers)
	}

	// 2. Exhausted mood check-in lowers score softly; breathing exercise recovers acute cognitive fatigue.
	withExhausted := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		DayFocus: []engine.FocusSessionInput{{
			ID: uuid.New(), Mode: "flow", StartedAt: moment("2026-11-19T09:00:00Z"), EndedAt: moment("2026-11-19T10:30:00Z"), DurationSeconds: 5400,
		}},
		DayMoods: []engine.MoodEntryInput{{
			ID: uuid.New(), Emotion: engine.MoodExhausted, Kind: engine.MoodKindCheckIn, RecordedAt: moment("2026-11-19T11:00:00Z"),
		}},
	})
	if withExhausted.DataFreshness != engine.FreshnessBaselineOnly {
		t.Fatalf("mood entry faked wearable freshness: %s", withExhausted.DataFreshness)
	}
	if withExhausted.Drivers.MoodAdjustmentScore == nil || *withExhausted.Drivers.MoodAdjustmentScore >= -5 || withExhausted.Score >= withFocus.Score-4 {
		t.Fatalf("exhausted mood should calibrate score down: withFocus=%d withExhausted=%d drivers=%+v", withFocus.Score, withExhausted.Score, withExhausted.Drivers)
	}

	withBreathing := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		DayFocus: []engine.FocusSessionInput{{
			ID: uuid.New(), Mode: "flow", StartedAt: moment("2026-11-19T09:00:00Z"), EndedAt: moment("2026-11-19T10:30:00Z"), DurationSeconds: 5400,
		}},
		DayMoods: []engine.MoodEntryInput{{
			ID: uuid.New(), Emotion: engine.MoodSerene, Kind: engine.MoodKindBreathing, RecordedAt: moment("2026-11-19T10:45:00Z"),
		}},
	})
	if withBreathing.Drivers.RecoveryBufferBonusScore <= withFocus.Drivers.RecoveryBufferBonusScore {
		t.Fatalf("breathing exercise should boost acute fatigue recovery: focus=%+v breathing=%+v", withFocus.Drivers, withBreathing.Drivers)
	}
}

func TestEnergyContextSwitchingTaxAndCategoryMultipliers(t *testing.T) {
	now := moment("2026-11-19T11:00:00Z")
	singleBlock := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		DaySchedules: []engine.ScheduleItemSnapshot{task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T09:00:00Z"), 120, engine.LoadHigh)},
	})
	fragmented := compute(t, engine.EnergyComputeInput{
		Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"),
		DaySchedules: []engine.ScheduleItemSnapshot{
			task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T09:00:00Z"), 30, engine.LoadHigh),
			task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T09:30:00Z"), 30, engine.LoadHigh),
			task("33333333-3333-3333-3333-333333333333", moment("2026-11-19T10:00:00Z"), 30, engine.LoadHigh),
			task("44444444-4444-4444-4444-444444444444", moment("2026-11-19T10:30:00Z"), 30, engine.LoadHigh),
		},
	})
	if fragmented.Drivers.ContextSwitchCount == nil || *fragmented.Drivers.ContextSwitchCount != 3 {
		t.Fatalf("expected 3 context switches, got %+v", fragmented.Drivers.ContextSwitchCount)
	}
	if fragmented.Drivers.CognitiveLoadDrainScore <= singleBlock.Drivers.CognitiveLoadDrainScore+4 {
		t.Fatalf("fragmented switching should cost more than uninterrupted block: single=%.2f fragmented=%.2f",
			singleBlock.Drivers.CognitiveLoadDrainScore, fragmented.Drivers.CognitiveLoadDrainScore)
	}
}

func TestEnergyAdaptiveCircadianPhaseFromSleepMidpoint(t *testing.T) {
	now := moment("2026-11-19T21:00:00Z")
	var lateSamples, earlySamples []engine.BiometricSampleInput
	for d := 4; d >= 0; d-- {
		lateWake := moment("2026-11-19T09:30:00Z").AddDate(0, 0, -d)
		lateSamples = append(lateSamples, sleepSample(engine.SourceHealthConnect, lateWake.Add(-7*time.Hour-30*time.Minute), lateWake))
		earlyWake := moment("2026-11-19T06:00:00Z").AddDate(0, 0, -d)
		earlySamples = append(earlySamples, sleepSample(engine.SourceHealthConnect, earlyWake.Add(-7*time.Hour-30*time.Minute), earlyWake))
	}
	late := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: lateSamples})
	early := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: earlySamples})

	if late.Diagnostics.EstimatedSleepMidpointHour == nil || early.Diagnostics.EstimatedSleepMidpointHour == nil {
		t.Fatal("missing estimated sleep midpoint")
	}
	if *late.Diagnostics.EstimatedSleepMidpointHour <= *early.Diagnostics.EstimatedSleepMidpointHour+1.5 {
		t.Fatalf("sleep midpoint failed to adapt: late=%.2f early=%.2f", *late.Diagnostics.EstimatedSleepMidpointHour, *early.Diagnostics.EstimatedSleepMidpointHour)
	}
	if late.Score <= early.Score+5 {
		t.Fatalf("late sleeper should retain higher late-evening energy: late=%d early=%d", late.Score, early.Score)
	}
}

func TestEnergyInsufficientBaselineDoesNotInventZScore(t *testing.T) {
	now := moment("2026-11-19T10:00:00Z")
	in := engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: []engine.BiometricSampleInput{sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.Add(-time.Minute), 25), sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.Add(-24*time.Hour), 100)}}
	in.Profile.HRVBaselineMs = floatptr(100)
	out := compute(t, in)
	if out.Drivers.AutonomicDeltaScore != 0 {
		t.Fatalf("used unearned relative HRV baseline: %+v", out.Drivers)
	}
}

func TestEnergyLoadContinuousPenaltyRecoveryAndCancellation(t *testing.T) {
	start := moment("2026-11-19T09:00:00Z")
	a := task("11111111-1111-1111-1111-111111111111", start, 180, engine.LoadHigh)
	in := engine.EnergyComputeInput{Now: start.Add(3 * time.Hour), LocalDay: "2026-11-19", Profile: profile("UTC"), DaySchedules: []engine.ScheduleItemSnapshot{a}}
	out := compute(t, in)
	// 3h continuous high load includes smooth nonlinear continuous strain penalty beyond linear 3*7.2=21.6.
	if out.Drivers.CognitiveLoadDrainScore <= 22.0 {
		t.Fatalf("continuous penalty missing: got %v", out.Drivers.CognitiveLoadDrainScore)
	}
	in.Now = start.Add(3*time.Hour + 30*time.Minute)
	afterRest := compute(t, in)
	if afterRest.Drivers.RecoveryBufferBonusScore <= 0 || afterRest.Score <= out.Score {
		t.Fatalf("natural completed rest missing: before=%d after=%d drivers=%+v", out.Score, afterRest.Score, afterRest.Drivers)
	}
	a.Status = engine.StatusCancelled
	in.DaySchedules = []engine.ScheduleItemSnapshot{a}
	out = compute(t, in)
	if out.Drivers.CognitiveLoadDrainScore != 0 || out.Drivers.RecoveryBufferBonusScore != 0 {
		t.Fatal("cancelled task contributes load or free recovery")
	}
}

func TestEnergyShieldsAndFatigueAlert(t *testing.T) {
	now := moment("2026-11-19T08:00:00Z")
	sleep := sleepSample(engine.SourceReplayDemo, now.Add(-9*time.Hour), now.Add(-90*time.Minute))
	samples := []engine.BiometricSampleInput{sleep, sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.Add(-time.Minute), 90)}
	for i := 1; i <= 3; i++ {
		samples = append(samples, sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.AddDate(0, 0, -i), 50))
	}
	in := engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: samples}
	out := compute(t, in)
	if len(out.FocusShields) == 0 {
		t.Fatalf("no continuous high-energy shields: %+v", out)
	}
	for _, s := range out.FocusShields {
		if s.EndAt.Sub(s.StartAt) < 90*time.Minute || s.AvgScore < 75 {
			t.Fatalf("invalid shield %+v", s)
		}
	}

	// Severe sleep deprivation + heavy morning load pushes afternoon score < 40 and triggers overload alert.
	fatigueNow := moment("2026-11-19T14:00:00Z")
	shortSleep := sleepSample(engine.SourceReplayDemo, moment("2026-11-19T03:30:00Z"), moment("2026-11-19T07:00:00Z"))
	morningMarathon := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T09:00:00Z"), 240, engine.LoadHigh)
	morningMarathon.Category = engine.CategoryMeeting
	upcoming := task("22222222-2222-2222-2222-222222222222", fatigueNow.Add(time.Hour), 60, engine.LoadHigh)
	out = compute(t, engine.EnergyComputeInput{
		Now: fatigueNow, LocalDay: "2026-11-19", Profile: profile("UTC"),
		Samples14Days: []engine.BiometricSampleInput{shortSleep},
		DaySchedules:  []engine.ScheduleItemSnapshot{morningMarathon, upcoming},
	})
	if out.Score >= 40 || out.OverloadAlert == nil || out.OverloadAlert.RecommendedStrategy != engine.StrategyProtectRecovery {
		t.Fatalf("fatigue warning missing: %+v", out)
	}
}

func TestEnergyRejectsInvalidTimeAndCancellation(t *testing.T) {
	e := engine.NewEnergyEngine()
	_, err := e.ComputeSnapshot(context.Background(), engine.EnergyComputeInput{Now: moment("2026-11-19T00:00:00Z"), LocalDay: "2026-11-19", Profile: profile("Not/AZone")})
	if err == nil {
		t.Fatal("invalid timezone accepted")
	}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	_, err = e.ComputeSnapshot(ctx, engine.EnergyComputeInput{})
	if err != context.Canceled {
		t.Fatalf("want cancelled got %v", err)
	}
}

func TestEnergyRestResetsContinuousLoadAndClipsLocalDay(t *testing.T) {
	now := moment("2026-11-19T12:15:00Z")
	a := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T09:00:00Z"), 90, engine.LoadHigh)
	b := task("22222222-2222-2222-2222-222222222222", moment("2026-11-19T10:45:00Z"), 90, engine.LoadHigh)
	out := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), DaySchedules: []engine.ScheduleItemSnapshot{b, a}})
	if out.Drivers.RecoveryBufferBonusScore <= 0 {
		t.Fatalf("15m gap did not trigger recovery: %+v", out.Drivers)
	}
	// Task spanning previous day 23:00 -> current day 01:00 only accrues 1 hour on current day (clipped at 00:00).
	a.StartAt = moment("2026-11-18T23:00:00Z")
	a.EndAt = moment("2026-11-19T01:00:00Z")
	a.DurationMinutes = 120
	out = compute(t, engine.EnergyComputeInput{Now: a.EndAt, LocalDay: "2026-11-19", Profile: profile("UTC"), DaySchedules: []engine.ScheduleItemSnapshot{a}})
	if math.Abs(out.Drivers.CognitiveLoadDrainScore-7.2) > 0.05 {
		t.Fatalf("previous day leaked load into current day: got %.2f want 7.20 (%+v)", out.Drivers.CognitiveLoadDrainScore, out.Drivers)
	}
}

func TestEnergyTwoLowMorningHRVDaysAndHeavyMeetingAlert(t *testing.T) {
	now := moment("2026-11-19T14:00:00Z")
	morning := moment("2026-11-19T08:00:00Z")
	samples := []engine.BiometricSampleInput{sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, morning, 10), sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, morning.AddDate(0, 0, -1), 10)}
	for i := 2; i <= 7; i++ {
		samples = append(samples, sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, morning.AddDate(0, 0, -i), 50))
	}
	meeting := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T09:00:00Z"), 5*60, engine.LoadHigh)
	meeting.Category = engine.CategoryMeeting
	meeting.Flexibility = engine.FlexibilityHardLocked
	out := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: samples, DaySchedules: []engine.ScheduleItemSnapshot{meeting}})
	if out.OverloadAlert == nil || out.OverloadAlert.TriggerReason != engine.TriggerWearableFatigue {
		t.Fatalf("repeated low morning HRV and >4h meetings not detected: %+v", out)
	}
}

func TestEnergyPhysiologyExpiresAfter24HoursAndReplayCannotPoisonLive(t *testing.T) {
	now := moment("2026-11-19T10:00:00Z")
	samples := []engine.BiometricSampleInput{sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.Add(-25*time.Hour), 10)}
	out := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: samples})
	if out.DataFreshness != engine.FreshnessRecentWearable || out.Drivers.RecentHRVRMSSDMs != nil || out.Drivers.AutonomicDeltaScore != 0 || out.Drivers.SleepDurationMinutes != nil {
		t.Fatalf("stale physiological drivers survived: %+v", out)
	}
	samples = append(samples, sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.Add(-time.Hour), 1), sample(engine.SourceHealthConnect, engine.MetricHRVRMSSD, now.Add(-time.Minute), 50))
	out = compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: profile("UTC"), Samples14Days: samples})
	if out.DataFreshness != engine.FreshnessLiveWearable || out.Drivers.RecentHRVRMSSDMs == nil || *out.Drivers.RecentHRVRMSSDMs != 50 || out.Drivers.AutonomicDeltaScore != 0 {
		t.Fatalf("old replay contaminated live source: %+v", out)
	}
}

func TestEnergyChronotypeAndPreferredShieldCannotOverlapMeetings(t *testing.T) {
	now := moment("2026-11-19T08:00:00Z")
	p := profile("UTC")
	p.Chronotype = engine.ChronotypeMorningLark
	lark := compute(t, engine.EnergyComputeInput{Now: moment("2026-11-19T08:30:00Z"), LocalDay: "2026-11-19", Profile: p})
	p.Chronotype = engine.ChronotypeNightOwl
	owl := compute(t, engine.EnergyComputeInput{Now: moment("2026-11-19T08:30:00Z"), LocalDay: "2026-11-19", Profile: p})
	if lark.Score <= owl.Score {
		t.Fatalf("chronotype preference ignored: lark=%d owl=%d", lark.Score, owl.Score)
	}
	p = profile("UTC")
	p.PreferredFocusWindows = []engine.DailyMinuteWindow{{StartMinute: 9 * 60, EndMinute: 12 * 60}}
	sleep := sleepSample(engine.SourceReplayDemo, now.Add(-9*time.Hour), now.Add(-90*time.Minute))
	samples := []engine.BiometricSampleInput{sleep, sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.Add(-time.Minute), 90)}
	for i := 1; i <= 3; i++ {
		samples = append(samples, sample(engine.SourceReplayDemo, engine.MetricHRVRMSSD, now.AddDate(0, 0, -i), 50))
	}
	meeting := task("11111111-1111-1111-1111-111111111111", moment("2026-11-19T10:00:00Z"), 60, engine.LoadLow)
	meeting.Category = engine.CategoryMeeting
	out := compute(t, engine.EnergyComputeInput{Now: now, LocalDay: "2026-11-19", Profile: p, Samples14Days: samples, DaySchedules: []engine.ScheduleItemSnapshot{meeting}})
	for _, s := range out.FocusShields {
		if s.StartAt.Before(moment("2026-11-19T09:00:00Z")) || s.EndAt.After(moment("2026-11-19T12:00:00Z")) || (s.StartAt.Before(meeting.EndAt) && meeting.StartAt.Before(s.EndAt)) {
			t.Fatalf("shield escaped preference or overlaps confirmed meeting: %+v", s)
		}
	}
}

func TestEnergyContiguousRestMergesNaturalAndExplicitRecovery(t *testing.T) {
	start := moment("2026-11-19T09:00:00Z")
	a := task("11111111-1111-1111-1111-111111111111", start, 90, engine.LoadHigh)
	rest := task("22222222-2222-2222-2222-222222222222", start.Add(100*time.Minute), 10, engine.LoadLow)
	rest.Category = engine.CategoryRecovery
	b := task("33333333-3333-3333-3333-333333333333", start.Add(120*time.Minute), 90, engine.LoadHigh)
	out := compute(t, engine.EnergyComputeInput{Now: start.Add(210 * time.Minute), LocalDay: "2026-11-19", Profile: profile("UTC"), DaySchedules: []engine.ScheduleItemSnapshot{a, rest, b}})
	if out.Drivers.RecoveryBufferBonusScore <= 3.0 {
		t.Fatalf("explicit recovery within rest window did not recover cognitive fatigue: %+v", out.Drivers)
	}
}
