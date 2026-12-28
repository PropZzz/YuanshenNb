package aiassistant

import (
	"encoding/json"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"strings"
	"testing"
	"unicode/utf8"
)

func TestHistoryWindowUsesRunesAndCompactProposalStates(t *testing.T) {
	resource := uuid.New()
	history := make([]api.AssistantMessageDTO, 30)
	for i := range history {
		history[i] = api.AssistantMessageDTO{Role: "assistant", Content: strings.Repeat("汉🙂", 1000), ActionProposals: []api.AssistantActionProposal{{ID: uuid.New(), Kind: "apply_rescue", Status: "reverted", Summary: "核对状态", AppliedResourceID: &resource, RescueOptions: &api.RescueOptionsResponse{}}}}
	}
	before, _ := json.Marshal(history)
	messages := modelHistory(history)
	total := 0
	if len(messages) > 17 || messages[0].Content != historyOmittedNotice {
		t.Fatalf("unbounded/missing notice: %d", len(messages))
	}
	for _, m := range messages {
		total += utf8.RuneCountInString(m.Content)
		if !utf8.ValidString(m.Content) || strings.Contains(m.Content, "rescueOptions") {
			t.Fatalf("unsafe history %s", m.Content)
		}
	}
	if total > 24000 || !strings.Contains(messages[len(messages)-1].Content, `"proposalId"`) || !strings.Contains(messages[len(messages)-1].Content, resource.String()) {
		t.Fatalf("budget or compact state failed %d", total)
	}
	after, _ := json.Marshal(history)
	if string(before) != string(after) {
		t.Fatal("persisted history was mutated")
	}
}

func TestHistoryExactLimitsAndOversizedLatestMessage(t *testing.T) {
	for _, count := range []int{0, 16, 17} {
		in := make([]api.AssistantMessageDTO, count)
		for i := range in {
			in[i] = api.AssistantMessageDTO{Role: "user", Content: "x"}
		}
		out := modelHistory(in)
		want := min(count, 16)
		if count > 16 {
			want++
		}
		if len(out) != want {
			t.Fatalf("count %d got %d", count, len(out))
		}
	}
	out := modelHistory([]api.AssistantMessageDTO{{Role: "user", Content: strings.Repeat("🙂", 30000) + "latest"}})
	if len(out) != 2 || utf8.RuneCountInString(out[0].Content+out[1].Content) > 24000 || !strings.HasSuffix(out[1].Content, "latest") {
		t.Fatal("oversized latest message not safely retained")
	}
}

func TestToolOutputBudgetIsStructuredAndDeterministic(t *testing.T) {
	small := map[string]any{"items": []any{map[string]any{"id": "one"}}}
	raw := boundedToolResult(small)
	original, _ := json.Marshal(small)
	if string(raw) != string(original) {
		t.Fatal("small output changed")
	}
	large := map[string]any{"items": []any{strings.Repeat("汉🙂", 20000), strings.Repeat("x", 50000)}, "count": 2}
	raw = boundedToolResult(large)
	var got map[string]any
	if len(raw) > 16<<10 || json.Unmarshal(raw, &got) != nil || got["truncated"] != true || got["result"] == nil || !utf8.Valid(raw) {
		t.Fatalf("unsafe large result length=%d", len(raw))
	}
	if string(raw) != string(boundedToolResult(large)) {
		t.Fatal("nondeterministic output")
	}
}

func TestScheduleToolResultOmitsPrivateFields(t *testing.T) {
	owner, id := uuid.New(), uuid.New()
	item := api.ScheduleItemDTO{ID: id, UserID: owner, Title: "Study", Notes: "sensitive notes", Presentation: &api.SchedulePresentation{GoalTitle: "private goal"}}
	text := string(boundedToolResult([]api.ScheduleItemDTO{item}))
	for _, v := range []string{owner.String(), "sensitive notes", "private goal", "updatedAt", "createdAt"} {
		if strings.Contains(text, v) {
			t.Fatal("unneeded calendar metadata sent to model")
		}
	}
	for _, v := range []string{id.String(), "Study", "startAt", "endAt", "flexibility"} {
		if !strings.Contains(text, v) {
			t.Fatal("missing planning context")
		}
	}
}

func TestProposalStatesExcludePrivateDetails(t *testing.T) {
	item := api.ScheduleItemDTO{Notes: "saved-only"}
	p := api.AssistantActionProposal{ID: uuid.New(), Kind: "cancel_schedule", Status: "pending", Summary: "cancel meeting", Item: &item}
	raw := string(boundedToolResult(proposalStates([]api.AssistantActionProposal{p})))
	if strings.Contains(raw, "saved-only") || !strings.Contains(raw, "cancel meeting") || !strings.Contains(raw, "pending") || p.Item.Notes != "saved-only" {
		t.Fatal("unexpected proposal projection")
	}
}
