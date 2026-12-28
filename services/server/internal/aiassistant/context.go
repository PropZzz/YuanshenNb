package aiassistant

import (
	"encoding/json"
	"strings"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
)

const (
	maxHistoryMessages   = 16
	maxHistoryRunes      = 24000
	maxToolResultBytes   = 16 << 10
	historyOmittedNotice = "更早的历史消息已省略，如需核对日程/精力/目标请调用工具查询真实数据"
)

type historyMessage struct{ Role, Content string }
type proposalState struct {
	ProposalID        uuid.UUID  `json:"proposalId"`
	Kind              string     `json:"kind"`
	Status            string     `json:"status"`
	Summary           string     `json:"summary"`
	AppliedResourceID *uuid.UUID `json:"appliedResourceId,omitempty"`
}

// modelHistory never modifies the stored DTOs. The omission notice is included
// in the rune budget, and a single oversized newest message retains its tail.
func modelHistory(history []api.AssistantMessageDTO) []historyMessage {
	omitted := len(history) > maxHistoryMessages
	if omitted {
		history = history[len(history)-maxHistoryMessages:]
	}
	out := make([]historyMessage, 0, len(history)+1)
	total := 0
	for _, m := range history {
		content := m.Content
		if m.Transcript != "" {
			content += "\n语音转写：" + m.Transcript
		}
		if len(m.ActionProposals) > 0 {
			states := proposalStates(m.ActionProposals)
			raw, _ := json.Marshal(states)
			content += "\n提案状态：" + string(raw)
		}
		out = append(out, historyMessage{m.Role, content})
		total += utf8.RuneCountInString(content)
	}
	if total > maxHistoryRunes {
		omitted = true
	}
	if !omitted {
		return out
	}
	budget := maxHistoryRunes - utf8.RuneCountInString(historyOmittedNotice)
	for len(out) > 1 && total > budget {
		total -= utf8.RuneCountInString(out[0].Content)
		out = out[1:]
	}
	if len(out) > 0 && total > budget {
		runes := []rune(out[0].Content)
		out[0].Content = string(runes[len(runes)-budget:])
	}
	return append([]historyMessage{{Role: "system", Content: historyOmittedNotice}}, out...)
}

// Full cards stay in the user's timeline. A model turn only needs the confirmation state.
func proposalStates(proposals []api.AssistantActionProposal) []proposalState {
	states := make([]proposalState, 0, len(proposals))
	for _, p := range proposals {
		states = append(states, proposalState{p.ID, p.Kind, p.Status, p.Summary, p.AppliedResourceID})
	}
	return states
}

// boundedToolResult retains valid JSON structure instead of slicing serialized
// bytes. Only the model-facing copy is reduced; persisted proposals stay intact.
func boundedToolResult(value any) json.RawMessage {
	// Schedule DTOs also contain private notes, owner IDs and presentation
	// metadata. Only expose the fields used for time planning and tool references.
	if items, ok := value.([]api.ScheduleItemDTO); ok {
		rows := make([]map[string]any, 0, len(items))
		for _, item := range items {
			row := map[string]any{"id": item.ID, "title": item.Title, "category": item.Category, "cognitiveLoad": item.CognitiveLoad, "flexibility": item.Flexibility, "status": item.Status, "startAt": item.StartAt, "endAt": item.EndAt, "durationMinutes": item.DurationMinutes}
			if item.DeadlineAt != nil {
				row["deadlineAt"] = item.DeadlineAt
			}
			rows = append(rows, row)
		}
		value = rows
	}
	raw, err := json.Marshal(value)
	if err != nil {
		return json.RawMessage(`{"error":"tool result could not be encoded"}`)
	}
	if len(raw) <= maxToolResultBytes {
		return raw
	}
	var result any
	if json.Unmarshal(raw, &result) != nil {
		return json.RawMessage(`{"truncated":true}`)
	}
	wrapper := map[string]any{"truncated": true, "notice": "结果已截断；请缩小查询范围核对完整数据，不能据此推断没有冲突或没有更多记录。", "result": result}
	for {
		raw, _ = json.Marshal(wrapper)
		if len(raw) <= maxToolResultBytes {
			return raw
		}
		previous, _ := json.Marshal(wrapper["result"])
		result = shrinkToolResult(result)
		next, _ := json.Marshal(result)
		if string(next) == string(previous) {
			wrapper["result"] = nil
			raw, _ = json.Marshal(wrapper)
			return raw
		}
		wrapper["result"] = result
	}
}

func shrinkToolResult(value any) any {
	switch node := value.(type) {
	case string:
		runes := []rune(node)
		if len(runes) > 64 {
			return strings.TrimSuffix(string(runes[:len(runes)/2]), "…") + "…"
		}
	case []any:
		if len(node) > 1 {
			node = node[:(len(node)+1)/2]
		}
		for i := range node {
			node[i] = shrinkToolResult(node[i])
		}
		return node
	case map[string]any:
		for key, child := range node {
			node[key] = shrinkToolResult(child)
		}
		return node
	}
	return value
}
