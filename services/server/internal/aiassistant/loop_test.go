package aiassistant

import (
	"encoding/json"
	"errors"
	"fmt"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/planning"
	"github.com/shixu-app/server/internal/review"
	"github.com/shixu-app/server/internal/testutil"
)

func TestAssistantPlanningReviewDefinitions(t *testing.T) {
	defs := map[string]map[string]any{}
	for _, d := range toolDefinitions() {
		defs[d["name"].(string)] = d
	}
	for _, name := range []string{"list_planning_backlog", "get_review_summary"} {
		if defs[name] == nil {
			t.Errorf("missing tool %s", name)
		}
		if toolSummary(name) == "未知工具" || toolLabel(name) == "正在核验工具请求…" {
			t.Errorf("missing Chinese trace for %s", name)
		}
	}
	p := scheduleSchema()["properties"].(map[string]any)
	if p["presentation"] == nil {
		t.Error("missing presentation schema")
	}
	for _, s := range []string{"get_energy_context", "goalId", "attributeTag"} {
		if !strings.Contains(assistantPrompt, s) {
			t.Errorf("prompt missing %s", s)
		}
	}
}

func TestPostgresAssistantPlanningBacklogReadOnly(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	ctx := t.Context()
	ps := planning.NewService(pool)
	g, err := ps.CreateGoal(ctx, user, api.CreateGoalRequest{Title: "真实目标", Priority: "P0", Steps: []api.GoalStep{{ID: "1", Title: "完成", Completed: true}, {ID: "2", Title: "未完成"}}})
	if err != nil {
		t.Fatal(err)
	}
	if _, err = ps.CreateGoal(ctx, other, api.CreateGoalRequest{Title: "别人的秘密"}); err != nil {
		t.Fatal(err)
	}
	for i := range 54 {
		_, err = ps.CreateMicrotask(ctx, user, api.CreateMicrotaskRequest{GoalID: &g.ID, Title: fmt.Sprintf("任务%d", i), DurationMinutes: 25, Priority: "P1", CognitiveLoad: "high", Tags: []string{"research"}, Completed: i == 53, Archived: i == 52})
		if err != nil {
			t.Fatal(err)
		}
	}
	_, err = ps.CreateMicrotask(ctx, other, api.CreateMicrotaskRequest{Title: "别人的秘密", DurationMinutes: 25, Priority: "P0", CognitiveLoad: "high"})
	if err != nil {
		t.Fatal(err)
	}
	tools := newDomainTools(NewService(pool, nil, time.Second, 12), user, time.Now())
	for _, include := range []bool{false, true} {
		result, proposals, err := tools.Execute(ctx, "list_planning_backlog", json.RawMessage(fmt.Sprintf(`{"includeCompleted":%t}`, include)))
		if err != nil {
			t.Fatal(err)
		}
		raw, _ := json.Marshal(result)
		var got struct {
			Goals      []api.GoalDTO      `json:"goals"`
			Microtasks []api.MicrotaskDTO `json:"microtasks"`
		}
		if err = json.Unmarshal(raw, &got); err != nil {
			t.Fatal(err)
		}
		if len(proposals) != 0 || len(got.Goals) != 1 || len(got.Microtasks) != 50 || strings.Contains(string(raw), "别人的秘密") {
			t.Fatalf("wrong scoped backlog: %s", raw)
		}
		if !reflect.DeepEqual(got.Goals[0].Steps, g.Steps) {
			t.Fatal("lost actual step progress")
		}
		seenComplete := false
		for _, task := range got.Microtasks {
			if task.Archived || (!include && task.Completed) {
				t.Fatalf("unexpected task %+v", task)
			}
			seenComplete = seenComplete || task.Completed
		}
		if include && !seenComplete {
			t.Fatal("includeCompleted ignored")
		}
	}
	var n int
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM microtasks").Scan(&n); err != nil || n != 55 {
		t.Fatalf("tool changed tasks %d %v", n, err)
	}
	if _, _, err = tools.Execute(ctx, "list_planning_backlog", json.RawMessage(`{"includeCompleted":"yes"}`)); !errors.Is(err, ErrValidation) {
		t.Fatalf("invalid boolean accepted: %v", err)
	}
}

func TestPostgresAssistantReviewUsesRealSummaryAndBounds(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	ctx := t.Context()
	for _, id := range []uuid.UUID{user, other} {
		if _, err := pool.Exec(ctx, `INSERT INTO schedule_items(user_id,title,category,cognitive_load,flexibility,start_at,end_at) VALUES($1,'计划','deep_work','high','flexible','2026-12-02T10:00:00Z','2026-12-02T11:00:00Z')`, id); err != nil {
			t.Fatal(err)
		}
		seconds := 1800
		if id == other {
			seconds = 3600
		}
		if _, err := pool.Exec(ctx, `INSERT INTO focus_sessions(user_id,title,mode,started_at,ended_at,duration_seconds,request_fingerprint) VALUES($1,'实际','flow','2026-12-02T10:00:00Z','2026-12-02T11:00:00Z',$2,'fixture')`, id, seconds); err != nil {
			t.Fatal(err)
		}
	}
	tools := newDomainTools(NewService(pool, nil, time.Second, 12), user, time.Now())
	for _, args := range []string{`{"from":"2026-12-01","to":"2026-12-31"}`, `{"from":"2026-12-02","to":"2026-12-02"}`} {
		got, proposals, err := tools.Execute(ctx, "get_review_summary", json.RawMessage(args))
		if err != nil {
			t.Fatal(err)
		}
		var in struct{ From, To string }
		json.Unmarshal([]byte(args), &in)
		want, err := review.NewService(pool).Summary(ctx, user, in.From, in.To)
		if err != nil {
			t.Fatal(err)
		}
		if !reflect.DeepEqual(got, want) || len(proposals) != 0 || want.Focus.TotalFocusMinutes != 30 || want.Focus.AccuracyRatio == nil || *want.Focus.AccuracyRatio != 0.5 {
			t.Fatalf("summary differs: %+v want %+v", got, want)
		}
	}
	for _, args := range []string{`{}`, `{"from":"2026-12-02","to":"2026-12-01"}`, `{"from":"2026-12-01","to":"2027-01-01"}`, `{"from":"2026-12-1","to":"2026-12-02"}`, `{"from":"0000-01-01","to":"0000-01-02"}`, `{"from":"2026-12-01T00:00:00Z","to":"2026-12-02"}`} {
		if _, _, err := tools.Execute(ctx, "get_review_summary", json.RawMessage(args)); !errors.Is(err, ErrValidation) {
			t.Errorf("accepted range %s: %v", args, err)
		}
	}
}

func TestPostgresAssistantGoalPresentationOwnership(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	ctx := t.Context()
	ps := planning.NewService(pool)
	owned, err := ps.CreateGoal(ctx, user, api.CreateGoalRequest{Title: "真实标题"})
	if err != nil {
		t.Fatal(err)
	}
	foreign, err := ps.CreateGoal(ctx, other, api.CreateGoalRequest{Title: "其他用户"})
	if err != nil {
		t.Fatal(err)
	}
	svc := NewService(pool, nil, time.Second, 12)
	tools := newDomainTools(svc, user, time.Now())
	start := time.Date(2026, 12, 8, 10, 0, 0, 0, time.UTC)
	item, err := svc.calendar.Create(ctx, user, api.CreateScheduleItemRequest{Title: "existing", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: start, EndAt: start.Add(time.Hour)})
	if err != nil {
		t.Fatal(err)
	}
	for _, kind := range []string{"create_schedule", "update_schedule"} {
		for _, id := range []string{owned.ID.String(), foreign.ID.String(), uuid.NewString(), "hallucinated", ""} {
			pres := &api.SchedulePresentation{AttributeTag: "study", GoalID: id, GoalTitle: "伪造标题"}
			a := proposedAction{Kind: kind, ItemID: item.ID, Create: &toolCreateSchedule{Title: "new", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: start.Add(2 * time.Hour).Format(time.RFC3339), EndAt: start.Add(3 * time.Hour).Format(time.RFC3339), Presentation: pres}, Update: &toolUpdateSchedule{Presentation: pres}}
			got, err := tools.propose(ctx, a)
			if err != nil {
				t.Fatal(err)
			}
			p := got.Update
			if kind == "create_schedule" {
				pres = got.CreateDraft.Presentation
			} else {
				pres = p.Presentation
			}
			wantID, wantTitle := "", ""
			if id == owned.ID.String() {
				wantID, wantTitle = id, owned.Title
			}
			if pres == nil || pres.GoalID != wantID || pres.GoalTitle != wantTitle || pres.AttributeTag != "study" {
				t.Fatalf("%s %s unsafe presentation %+v", kind, id, pres)
			}
		}
	}
}

func TestPostgresAssistantProposalRevertedStateMachine(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	ctx := t.Context()
	svc := NewService(pool, nil, time.Second, 12)
	session, err := svc.CreateSession(ctx, user, "")
	if err != nil {
		t.Fatal(err)
	}
	for _, initial := range []string{"pending", "applied", "dismissed", "reverted"} {
		message, proposal, resource := uuid.New(), uuid.New(), uuid.New()
		if initial == "applied" {
			start := time.Now().UTC().Truncate(time.Minute).Add(time.Hour)
			item, _, e := svc.calendar.CreateWithKey(ctx, user, proposal.String(), api.CreateScheduleItemRequest{Title: "prior write", Category: api.CategoryRoutine, CognitiveLoad: api.LoadLow, Flexibility: api.FlexibilityFlexible, StartAt: start, EndAt: start.Add(time.Hour)})
			if e != nil {
				t.Fatal(e)
			}
			resource = item.ID
			if _, e = pool.Exec(ctx, "UPDATE schedule_items SET status='cancelled' WHERE id=$1", resource); e != nil {
				t.Fatal(e)
			}
		}
		p := api.AssistantActionProposal{ID: proposal, Kind: "create_schedule", Status: initial, AppliedResourceID: &resource}
		raw, _ := json.Marshal([]api.AssistantActionProposal{p})
		if _, err = pool.Exec(ctx, `INSERT INTO ai_assistant_messages(id,session_id,user_id,role,content,action_proposals) VALUES($1,$2,$3,'assistant','test',$4)`, message, session.ID, user, raw); err != nil {
			t.Fatal(err)
		}
		if _, err = svc.UpdateProposal(ctx, other, session.ID, message, proposal, api.AssistantUpdateProposalRequest{Status: "reverted"}); !errors.Is(err, ErrNotFound) {
			t.Errorf("cross-owner revert %v", err)
		}
		var wg sync.WaitGroup
		errs := make(chan error, 4)
		for range 4 {
			wg.Add(1)
			go func() {
				defer wg.Done()
				out, e := svc.UpdateProposal(ctx, user, session.ID, message, proposal, api.AssistantUpdateProposalRequest{Status: "reverted"})
				if e == nil && (out.AppliedResourceID == nil || *out.AppliedResourceID != resource || out.Status != "reverted") {
					e = fmt.Errorf("lost resource audit: %+v", out)
				}
				errs <- e
			}()
		}
		wg.Wait()
		close(errs)
		for e := range errs {
			if initial == "applied" || initial == "reverted" {
				if e != nil {
					t.Errorf("%s -> reverted: %v", initial, e)
				}
			} else if !errors.Is(e, ErrConflict) {
				t.Errorf("%s -> reverted must conflict: %v", initial, e)
			}
		}
		if initial == "applied" || initial == "reverted" {
			for _, status := range []string{"applied", "dismissed"} {
				if _, err = svc.UpdateProposal(ctx, user, session.ID, message, proposal, api.AssistantUpdateProposalRequest{Status: status}); !errors.Is(err, ErrConflict) {
					t.Errorf("reverted -> %s: %v", status, err)
				}
			}
			wrong := uuid.New()
			if _, err = svc.UpdateProposal(ctx, user, session.ID, message, proposal, api.AssistantUpdateProposalRequest{Status: "reverted", AppliedResourceID: &wrong}); !errors.Is(err, ErrConflict) {
				t.Errorf("changed audit resource: %v", err)
			}
		}
	}
}
