package planning

import (
	"testing"

	"github.com/shixu-app/server/internal/api"
)

func TestBuildScientificFallbackPlanAlternatesLoads(t *testing.T) {
	goal := api.GoalDTO{
		Title:       "准备数据结构期末考试",
		Description: "复习树、图和动态规划",
		Priority:    "P0",
	}
	bp := buildScientificFallbackPlan(goal, "weekly_n", 3, 60, 6, "未配置大模型")
	if bp.source != "algorithm_fallback" || bp.fallbackReason != "未配置大模型" {
		t.Fatalf("unexpected source metadata: %+v", bp)
	}
	if len(bp.templates) != 6 || len(bp.steps) == 0 {
		t.Fatalf("unexpected blueprint sizes: templates=%d steps=%d", len(bp.templates), len(bp.steps))
	}
	if bp.templates[0].AttributeTag != "exam" {
		t.Fatalf("expected inferred exam tag, got %q", bp.templates[0].AttributeTag)
	}
	if bp.templates[3].CognitiveLoad != "low" {
		t.Fatalf("expected 4th session to be low-load review, got %+v", bp.templates[3])
	}
}

func TestMergeGoalStepsPreservesCompletedState(t *testing.T) {
	existing := []api.GoalStep{
		{ID: "s1", Title: "整理大纲", Completed: true},
		{ID: "s2", Title: "刷真题", Completed: false},
	}
	incoming := []api.GoalDecomposeStepPreview{
		{Title: "整理大纲"},
		{Title: "错题复盘"},
	}
	merged := mergeGoalSteps(existing, incoming, false)
	if len(merged) != 3 || !merged[0].Completed || merged[0].ID != "s1" {
		t.Fatalf("expected completed step preserved without duplicates, got %+v", merged)
	}
	replaced := mergeGoalSteps(existing, incoming, true)
	if len(replaced) != 2 || !replaced[0].Completed || replaced[0].ID != "s1" {
		t.Fatalf("expected replace mode to keep completed state for matching title, got %+v", replaced)
	}
}
