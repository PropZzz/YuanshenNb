package schedule

import (
	"context"
	"fmt"
	"strings"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/engine"
)

// RescueAdvisorInput bundles strictly read-only solver results and energy context
// for an optional advisory LLM layer (never invoked during Apply).
type RescueAdvisorInput struct {
	Request          api.RescueOptionsRequest
	Energy           engine.EnergyComputeOutput
	ScheduleCount    int
	Options          []engine.RescueOptionPlan
	Recommended      api.RescueStrategy
	SchedulingHabits []string
}

// RescueAdvisor produces an optional advisory explanation for rescue options.
type RescueAdvisor func(ctx context.Context, user uuid.UUID, in RescueAdvisorInput) (*api.RescueAIAnalysisDTO, error)

func (s *RescueService) analyzeRescue(
	ctx context.Context,
	user uuid.UUID,
	in api.RescueOptionsRequest,
	energy engine.EnergyComputeOutput,
	items []api.ScheduleItemDTO,
	out engine.RescueSolverOutput,
	includeAI bool,
) *api.RescueAIAnalysisDTO {
	rec := recommendedStrategyFromOptions(out.Options)
	fallback := BuildAlgorithmicRescueAnalysis(in, energy, out.Options, rec)

	if !includeAI || s.advisor == nil {
		return fallback
	}

	advisoryIn := RescueAdvisorInput{
		Request:          in,
		Energy:           energy,
		ScheduleCount:    len(items),
		Options:          out.Options,
		Recommended:      rec,
		SchedulingHabits: nil,
	}
	res, err := s.advisor(ctx, user, advisoryIn)
	if err != nil || res == nil {
		return fallback
	}
	return res
}

func recommendedStrategyFromOptions(options []engine.RescueOptionPlan) api.RescueStrategy {
	for _, o := range options {
		if o.Recommended && o.Feasible {
			return api.RescueStrategy(o.Strategy)
		}
	}
	for _, o := range options {
		if o.Feasible {
			return api.RescueStrategy(o.Strategy)
		}
	}
	if len(options) > 0 {
		return api.RescueStrategy(options[0].Strategy)
	}
	return "protect_recovery"
}

func BuildAlgorithmicRescueAnalysis(
	in api.RescueOptionsRequest,
	energy engine.EnergyComputeOutput,
	options []engine.RescueOptionPlan,
	rec api.RescueStrategy,
) *api.RescueAIAnalysisDTO {
	labels := map[api.RescueStrategy]string{
		"protect_deadline": "优先保住截止期",
		"protect_recovery": "优先保留恢复精力",
		"minimize_changes": "尽量少动原计划",
	}
	freshNote := "按平时作息大致估的"
	switch energy.DataFreshness {
	case engine.FreshnessLiveWearable:
		freshNote = "结合实时穿戴数据看"
	case engine.FreshnessRecentWearable:
		freshNote = "结合近期穿戴数据看"
	case engine.FreshnessReplayDemo:
		freshNote = "基于演示数据看"
	}

	var chosen *engine.RescueOptionPlan
	for i := range options {
		if string(options[i].Strategy) == string(rec) {
			chosen = &options[i]
			break
		}
	}

	headline := fmt.Sprintf("这次推荐试试「%s」，相对最舒服", labels[rec])
	if rec == "protect_recovery" && energy.Score < 45 {
		headline = "今天有点累了，优先选「多留休息时间」会舒服些"
	} else if rec == "minimize_changes" {
		headline = "优先选「尽量少动原计划」，改动最少也最顺手"
	}
	if chosen != nil && !chosen.Feasible {
		headline = "这两天排得有点满，稍微放宽点条件会更容易安排开"
	}

	energyAssessment := fmt.Sprintf("%s，你现在精力大约 %d 分（%s）。", freshNote, energy.Score, tierChinese(energy.Tier))
	if energy.OverloadAlert != nil {
		energyAssessment += energy.OverloadAlert.Message
	} else if energy.Score < 45 {
		energyAssessment += "状态已经有点偏累啦，尽量别连着硬扛费脑的事，中间多留点空歇一歇。"
	} else if energy.Score >= 80 {
		energyAssessment += "正好精力在线，趁着状态好把急事一鼓作气办完会很轻松。"
	} else {
		energyAssessment += "整体状态还挺平稳，中间留点小休息就能稳稳推进。"
	}

	reasoning := "已经帮你把近两天的精力起伏、空档和休息时间都一起算进去了。"
	if chosen != nil {
		reasoning = fmt.Sprintf("「%s」只挪了 %d 项、顺延 %d 项，还能留出 %d 分钟歇一歇，整体做起来最顺心。",
			labels[rec], chosen.MovedCount, chosen.DeferredCount, chosen.RecoveryMinutes)
	}

	insights := []api.RescueAITaskInsight{}
	if in.UrgentTask != nil && chosen != nil {
		for _, d := range chosen.DiffItems {
			if d.Op == engine.DiffOpCreate && d.Category == engine.CategoryUrgent && d.AfterEnergyScore != nil {
				insights = append(insights, api.RescueAITaskInsight{
					Title:          d.Title,
					Recommendation: fmt.Sprintf("放在这时精力大约 %d 分，%s", *d.AfterEnergyScore, d.ReasonLabel),
				})
				break
			}
		}
	}

	adjusts := []string{}
	if chosen != nil && !chosen.Feasible {
		adjusts = append(adjusts, "可以试着把时长缩短 15–30 分钟，或者把截止时间稍微往后延一点点。")
		adjusts = append(adjusts, "如果有不着急的安排，也可以先挪到明后天，给自己腾出喘气的时间。")
	} else if energy.Score < 45 {
		adjusts = append(adjusts, "忙完这件急事后，记得离开屏幕喝口水、走动 15 分钟再接着干。")
	}

	return &api.RescueAIAnalysisDTO{
		Source:               "algorithm_only",
		RecommendedStrategy:  rec,
		Headline:             headline,
		Reasoning:            reasoning,
		EnergyAssessment:     energyAssessment,
		TaskInsights:         insights,
		SuggestedAdjustments: adjusts,
	}
}

func tierChinese(t engine.EnergyTier) string {
	switch t {
	case engine.TierPeak:
		return "精力充沛"
	case engine.TierSteady:
		return "状态平稳"
	case engine.TierStrained:
		return "有点累了"
	default:
		return "该歇歇了"
	}
}

func trimRunes(s string, max int) string {
	s = strings.TrimSpace(s)
	if utf8.RuneCountInString(s) <= max {
		return s
	}
	return string([]rune(s)[:max])
}
