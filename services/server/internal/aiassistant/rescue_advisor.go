package aiassistant

import (
	"context"
	"encoding/json"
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

// NewRescueAdvisor creates a schedule.RescueAdvisor backed by the user's or
// system's configured LLM provider with strict JSON validation and fallback.
func NewRescueAdvisor(pool *pgxpool.Pool, resolver aicapture.ProviderResolver, aiTimeout time.Duration) schedule.RescueAdvisor {
	return func(ctx context.Context, user uuid.UUID, in schedule.RescueAdvisorInput) (*api.RescueAIAnalysisDTO, error) {
		if resolver == nil {
			return nil, aicapture.ErrDisabled
		}
		timeout := aiTimeout
		if timeout <= 0 || timeout > 8*time.Second {
			timeout = 8 * time.Second
		}
		callCtx, cancel := context.WithTimeout(ctx, timeout)
		defer cancel()

		resolved, err := resolver.Resolve(callCtx, user)
		if err != nil || resolved.Provider == nil || !resolved.Provider.Capabilities().Text || resolved.Client == nil {
			return nil, aicapture.ErrDisabled
		}

		var habits []string
		if pool != nil {
			var raw []byte
			if pool.QueryRow(callCtx, "SELECT scheduling_habits FROM user_assistant_preferences WHERE user_id=$1", user).Scan(&raw) == nil && len(raw) > 0 {
				_ = json.Unmarshal(raw, &habits)
			}
		}

		systemPrompt := `你是「时序智配」里的日程小帮手，说话温柔、接地气、像靠谱的朋友一样陪用户化解突发插单的压力。
请严格根据服务端已经算好的三套方案、当前精力状态和现有日程来给建议：
1. 只能从可行的方案（feasible=true）里推荐 recommendedStrategy；如果都排不开，就选风险最小、最让人省心的那套。
2. 没连穿戴设备时，自然地说“按平时作息大致估的”，绝不编造心率等生理数据。
3. 别编造日程标题或时间改动，所有建议都要有数据依据。
4. 语气要柔和有活人感，先体谅用户当下的精力状态，再自然地说清哪套安排更舒服、更省心；严禁使用“认知负荷、确定性求解、综合代价、落位时段、作息节律基线、疲劳区间、弹性日程、执行闭环”等生硬词汇，多用“费脑/轻松、歇一会儿、顺手、挪一下、不打乱节奏”这类日常表达。
5. 只返回严格 JSON 对象，不要 markdown。`

		contextPayload := map[string]any{
			"day":              in.Request.Day,
			"triggerReason":    in.Request.TriggerReason,
			"urgentTask":       in.Request.UrgentTask,
			"schedulingHabits": habits,
			"currentEnergy": map[string]any{
				"score":         in.Energy.Score,
				"tier":          in.Energy.Tier,
				"dataFreshness": in.Energy.DataFreshness,
				"overloadAlert": in.Energy.OverloadAlert,
				"summary":       in.Energy.Drivers.Summary,
			},
			"scheduleCount": in.ScheduleCount,
			"options":       summarizeRescueOptionsForLLM(in.Options),
		}
		userJSON, _ := json.Marshal(contextPayload)
		schema := map[string]any{
			"type": "object",
			"properties": map[string]any{
				"recommendedStrategy": map[string]any{"type": "string", "enum": []string{"protect_deadline", "protect_recovery", "minimize_changes"}},
				"headline":            map[string]any{"type": "string"},
				"reasoning":           map[string]any{"type": "string"},
				"energyAssessment":    map[string]any{"type": "string"},
				"taskInsights": map[string]any{
					"type": "array",
					"items": map[string]any{
						"type": "object",
						"properties": map[string]any{
							"title":          map[string]any{"type": "string"},
							"recommendation": map[string]any{"type": "string"},
						},
						"required":             []string{"title", "recommendation"},
						"additionalProperties": false,
					},
				},
				"suggestedAdjustments": map[string]any{
					"type":  "array",
					"items": map[string]any{"type": "string"},
				},
			},
			"required":             []string{"recommendedStrategy", "headline", "reasoning", "energyAssessment", "taskInsights", "suggestedAdjustments"},
			"additionalProperties": false,
		}

		res, err := aicapture.CompleteJSON(callCtx, resolved, systemPrompt, string(userJSON), "rescue_analysis", schema, 0.45)
		if err != nil {
			return nil, err
		}

		var parsed struct {
			RecommendedStrategy  api.RescueStrategy        `json:"recommendedStrategy"`
			Headline             string                    `json:"headline"`
			Reasoning            string                    `json:"reasoning"`
			EnergyAssessment     string                    `json:"energyAssessment"`
			TaskInsights         []api.RescueAITaskInsight `json:"taskInsights"`
			SuggestedAdjustments []string                  `json:"suggestedAdjustments"`
		}
		if json.Unmarshal(res.RawJSON, &parsed) != nil {
			return nil, aicapture.ErrUpstream
		}
		parsed.Headline = clipRunes(parsed.Headline, 120)
		parsed.Reasoning = clipRunes(parsed.Reasoning, 500)
		parsed.EnergyAssessment = clipRunes(parsed.EnergyAssessment, 300)
		if parsed.Headline == "" || parsed.Reasoning == "" {
			return nil, aicapture.ErrUpstream
		}

		hasFeasible, llmFeasible := false, false
		for _, opt := range in.Options {
			if opt.Feasible {
				hasFeasible = true
				if string(opt.Strategy) == string(parsed.RecommendedStrategy) {
					llmFeasible = true
				}
			}
		}
		if hasFeasible && !llmFeasible {
			parsed.RecommendedStrategy = in.Recommended
		} else if parsed.RecommendedStrategy != "protect_deadline" && parsed.RecommendedStrategy != "protect_recovery" && parsed.RecommendedStrategy != "minimize_changes" {
			parsed.RecommendedStrategy = in.Recommended
		}

		insights := make([]api.RescueAITaskInsight, 0, min(len(parsed.TaskInsights), 6))
		for _, it := range parsed.TaskInsights {
			t, r := clipRunes(it.Title, 80), clipRunes(it.Recommendation, 160)
			if t != "" && r != "" {
				insights = append(insights, api.RescueAITaskInsight{Title: t, Recommendation: r})
			}
			if len(insights) >= 6 {
				break
			}
		}
		adjusts := make([]string, 0, min(len(parsed.SuggestedAdjustments), 5))
		for _, s := range parsed.SuggestedAdjustments {
			v := clipRunes(s, 140)
			if v != "" {
				adjusts = append(adjusts, v)
			}
			if len(adjusts) >= 5 {
				break
			}
		}
		return &api.RescueAIAnalysisDTO{
			Source:               "llm",
			Model:                res.Model,
			RecommendedStrategy:  parsed.RecommendedStrategy,
			Headline:             parsed.Headline,
			Reasoning:            parsed.Reasoning,
			EnergyAssessment:     parsed.EnergyAssessment,
			TaskInsights:         insights,
			SuggestedAdjustments: adjusts,
		}, nil
	}
}

func summarizeRescueOptionsForLLM(options []engine.RescueOptionPlan) []map[string]any {
	out := make([]map[string]any, 0, len(options))
	for _, o := range options {
		changed := []map[string]any{}
		for _, d := range o.DiffItems {
			if d.Op == engine.DiffOpUnchanged {
				continue
			}
			row := map[string]any{
				"op":               d.Op,
				"title":            d.Title,
				"category":         d.Category,
				"cognitiveLoad":    d.CognitiveLoad,
				"afterStartAt":     d.AfterStartAt,
				"afterEndAt":       d.AfterEndAt,
				"afterEnergyScore": d.AfterEnergyScore,
				"reasonLabel":      d.ReasonLabel,
			}
			if d.BeforeStartAt != nil {
				row["beforeStartAt"] = *d.BeforeStartAt
				row["beforeEnergyScore"] = d.BeforeEnergyScore
			}
			changed = append(changed, row)
			if len(changed) >= 12 {
				break
			}
		}
		out = append(out, map[string]any{
			"strategy":         o.Strategy,
			"feasible":         o.Feasible,
			"recommended":      o.Recommended,
			"movedCount":       o.MovedCount,
			"deferredCount":    o.DeferredCount,
			"recoveryMinutes":  o.RecoveryMinutes,
			"overdueRiskCount": o.OverdueRiskCount,
			"energyMatchScore": o.EnergyMatchScore,
			"fatigueRiskLevel": o.FatigueRiskLevel,
			"summary":          o.Summary,
			"changes":          changed,
		})
	}
	return out
}

func clipRunes(s string, max int) string {
	s = strings.TrimSpace(s)
	if utf8.RuneCountInString(s) <= max {
		return s
	}
	return string([]rune(s)[:max])
}
