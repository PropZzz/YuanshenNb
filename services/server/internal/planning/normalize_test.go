package planning

import (
	"strings"
	"testing"

	"github.com/shixu-app/server/internal/api"
)

// validGoal 返回一份刚好合法的目标，供各用例在它基础上改一处字段。
func validGoal() api.GoalDTO {
	return api.GoalDTO{Title: "重构日程引擎", Priority: "P1"}
}

// TestNormalizeGoalRejectsInvalidInput 逐条覆盖目标校验的拒绝路径。
// 这些规则与数据库 CHECK 约束（0004 迁移里的 valid_goal_steps）必须一致，
// 否则会出现"服务层放行、数据库拒绝"的 500 错误。
func TestNormalizeGoalRejectsInvalidInput(t *testing.T) {
	for _, tt := range []struct {
		name   string
		mutate func(*api.GoalDTO)
	}{
		{"标题为空", func(g *api.GoalDTO) { g.Title = "" }},
		{"标题只有空白", func(g *api.GoalDTO) { g.Title = "   \t " }},
		{"标题超出 240 字符", func(g *api.GoalDTO) { g.Title = strings.Repeat("字", 241) }},
		{"描述超出 4000 字符", func(g *api.GoalDTO) { g.Description = strings.Repeat("a", 4001) }},
		{"优先级不在 P0-P3", func(g *api.GoalDTO) { g.Priority = "P9" }},
		{"步骤超过 100 条", func(g *api.GoalDTO) { g.Steps = make([]api.GoalStep, 101) }},
		{"步骤 ID 重复", func(g *api.GoalDTO) {
			g.Steps = []api.GoalStep{{ID: "step-1", Title: "第一步"}, {ID: "step-1", Title: "重复"}}
		}},
		{"步骤标题为空", func(g *api.GoalDTO) { g.Steps = []api.GoalStep{{ID: "step-1", Title: "  "}} }},
		{"截止日期格式错误", func(g *api.GoalDTO) { bad := "2026/01/01"; g.Deadline = &bad }},
	} {
		t.Run(tt.name, func(t *testing.T) {
			goal := validGoal()
			tt.mutate(&goal)
			if err := normalizeGoal(&goal); err != ErrValidation {
				t.Fatalf("期望 ErrValidation，实际 %v", err)
			}
		})
	}
}

// TestNormalizeGoalAcceptsRuneCountedTitle 验证长度按字符数而非字节数计算。
// 240 个汉字是 720 字节，若按字节判断会被误拒，因此这条用例锁住 utf8 语义。
func TestNormalizeGoalAcceptsRuneCountedTitle(t *testing.T) {
	goal := validGoal()
	goal.Title = strings.Repeat("字", 240)
	if err := normalizeGoal(&goal); err != nil {
		t.Fatalf("240 个字符应通过，实际被拒: %v", err)
	}
}

// TestNormalizeGoalTrimsAndInitializesSteps 验证规范化副作用：
// 标题首尾空白被去掉，nil 步骤变成空数组（避免 JSON 输出 null，前端不必判空）。
// 注意：描述按现状刻意不做 trim——数据库约束只校验其长度，不校验 btrim 后的长度，
// 保留原始文本可以保留用户输入的换行与缩进。此处锁住这一行为，若将来改为 trim 需明确确认。
func TestNormalizeGoalTrimsAndInitializesSteps(t *testing.T) {
	goal := validGoal()
	goal.Title = "  带空白的标题  "
	goal.Description = "  说明  "
	goal.Steps = []api.GoalStep{{ID: " step-1 ", Title: " 第一步 "}}

	if err := normalizeGoal(&goal); err != nil {
		t.Fatalf("合法输入被拒: %v", err)
	}
	if goal.Title != "带空白的标题" {
		t.Fatalf("标题未 trim: %q", goal.Title)
	}
	if goal.Description != "  说明  " {
		t.Fatalf("描述行为已变化（当前不做 trim）: %q", goal.Description)
	}
	if goal.Steps[0].ID != "step-1" || goal.Steps[0].Title != "第一步" {
		t.Fatalf("步骤未 trim: %+v", goal.Steps[0])
	}

	empty := validGoal()
	empty.Steps = nil
	if err := normalizeGoal(&empty); err != nil {
		t.Fatalf("合法输入被拒: %v", err)
	}
	if empty.Steps == nil {
		t.Fatal("nil 步骤应初始化为空数组")
	}
	if len(empty.Steps) != 0 {
		t.Fatalf("空数组长度应为 0，实际 %d", len(empty.Steps))
	}
}

// validTask 返回一份刚好合法的微任务。
func validTask() api.MicrotaskDTO {
	return api.MicrotaskDTO{Title: "写周报", DurationMinutes: 30, Priority: "P2", CognitiveLoad: "medium"}
}

// TestNormalizeTaskRejectsInvalidInput 逐条覆盖微任务校验的拒绝路径。
func TestNormalizeTaskRejectsInvalidInput(t *testing.T) {
	for _, tt := range []struct {
		name   string
		mutate func(*api.MicrotaskDTO)
	}{
		{"标题超长", func(x *api.MicrotaskDTO) { x.Title = strings.Repeat("a", 241) }},
		{"时长为零", func(x *api.MicrotaskDTO) { x.DurationMinutes = 0 }},
		{"时长超过一天", func(x *api.MicrotaskDTO) { x.DurationMinutes = 1441 }},
		{"非法优先级", func(x *api.MicrotaskDTO) { x.Priority = "urgent" }},
		{"非法认知负荷", func(x *api.MicrotaskDTO) { x.CognitiveLoad = "extreme" }},
		{"标签超过 20 个", func(x *api.MicrotaskDTO) { x.Tags = make([]string, 21) }},
		{"单个标签超长", func(x *api.MicrotaskDTO) { x.Tags = []string{strings.Repeat("a", 41)} }},
	} {
		t.Run(tt.name, func(t *testing.T) {
			task := validTask()
			tt.mutate(&task)
			if err := normalizeTask(&task); err != ErrValidation {
				t.Fatalf("期望 ErrValidation，实际 %v", err)
			}
		})
	}
}

// TestNormalizeTaskTrimsDeduplicatesAndDropsEmptyTags 验证标签规范化：
// 去首尾空白、丢弃空标签、去掉重复项，同时保持首次出现的顺序。
func TestNormalizeTaskTrimsDeduplicatesAndDropsEmptyTags(t *testing.T) {
	task := validTask()
	task.Tags = []string{" 研发 ", "", "研发", "   ", "复盘"}

	if err := normalizeTask(&task); err != nil {
		t.Fatalf("合法输入被拒: %v", err)
	}
	want := []string{"研发", "复盘"}
	if len(task.Tags) != len(want) {
		t.Fatalf("标签数量 = %d，期望 %d（%v）", len(task.Tags), len(want), task.Tags)
	}
	for i := range want {
		if task.Tags[i] != want[i] {
			t.Fatalf("第 %d 个标签 = %q，期望 %q", i, task.Tags[i], want[i])
		}
	}
}

// TestNormalizeTaskAcceptsDurationBoundaries 验证时长上下界是闭区间。
func TestNormalizeTaskAcceptsDurationBoundaries(t *testing.T) {
	for _, minutes := range []int{1, 1440} {
		task := validTask()
		task.DurationMinutes = minutes
		if err := normalizeTask(&task); err != nil {
			t.Fatalf("%d 分钟应通过，实际被拒: %v", minutes, err)
		}
	}
}
