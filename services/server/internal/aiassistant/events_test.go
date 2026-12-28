package aiassistant

import (
	"encoding/json"
	"errors"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"
)

type assistantEvents struct {
	mu         sync.Mutex
	events     []api.WsEnvelope
	recipients [][]uuid.UUID
}

func (p *assistantEvents) Publish(ids []uuid.UUID, value any) {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.events = append(p.events, value.(api.WsEnvelope))
	p.recipients = append(p.recipients, ids)
}
func (p *assistantEvents) check(t *testing.T, user uuid.UUID, scope string, session *uuid.UUID) {
	t.Helper()
	p.mu.Lock()
	defer p.mu.Unlock()
	if len(p.events) != 1 || len(p.recipients[0]) != 1 || p.recipients[0][0] != user {
		t.Fatalf("wrong recipients or count %+v", p)
	}
	e := p.events[0]
	var payload api.WsAssistantUpdatedPayload
	if json.Unmarshal(e.Payload, &payload) != nil || e.Type != api.WsAssistantUpdated || payload.UserID != user || payload.Scope != scope || (session == nil) != (payload.SessionID == nil) || (session != nil && *session != *payload.SessionID) {
		t.Fatalf("invalid event %+v", e)
	}
	var fields map[string]any
	json.Unmarshal(e.Payload, &fields)
	if len(fields) != 2 && len(fields) != 3 {
		t.Fatal("event leaked private data")
	}
	p.events = nil
	p.recipients = nil
}

func TestPostgresAssistantPublishesCommittedInvalidationsOnly(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	other := assistantUser(t, pool)
	ctx := t.Context()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"已核对"}}]}`))
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIModel: "m", AIOpenAIAPIKey: "secret", AIConfigEncryptionKey: config.DefaultAIConfigEncryptionKey}
	s := NewService(pool, fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: server.Client(), Provider: aicapture.NewProvider(cfg, server.Client())}}, 5*time.Second, 50)
	events := &assistantEvents{}
	s.SetEventPublisher(events)
	session, err := s.CreateSession(ctx, user, "")
	if err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "sessions", nil)
	if _, err = s.Send(ctx, other, session.ID, api.AssistantSendMessageRequest{Text: "invalid", ClientNow: time.Now(), Timezone: "UTC"}); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
	out, err := s.Send(ctx, user, session.ID, api.AssistantSendMessageRequest{Text: "secret-body", ClientNow: time.Now(), Timezone: "UTC"})
	if err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "messages", &session.ID)
	// Persist a pending proposal and a real owned business result to exercise acknowledgements.
	proposal := api.AssistantActionProposal{ID: uuid.New(), Kind: "create_schedule", Status: "pending", Summary: "private"}
	raw, _ := json.Marshal([]api.AssistantActionProposal{proposal})
	if _, err = pool.Exec(ctx, "UPDATE ai_assistant_messages SET action_proposals=$1 WHERE id=$2", raw, out.AssistantMessage.ID); err != nil {
		t.Fatal(err)
	}
	created, _, err := s.calendar.CreateWithKey(ctx, user, proposal.ID.String(), api.CreateScheduleItemRequest{Title: "private", Category: api.CategoryRoutine, CognitiveLoad: api.LoadLow, Flexibility: api.FlexibilityFlexible, StartAt: time.Date(2026, 12, 7, 10, 0, 0, 0, time.UTC), EndAt: time.Date(2026, 12, 7, 11, 0, 0, 0, time.UTC)})
	if err != nil {
		t.Fatal(err)
	}
	resource := created.ID
	for _, status := range []string{"applied", "reverted"} {
		if status == "reverted" {
			if err = s.calendar.Delete(ctx, user, resource); err != nil {
				t.Fatal(err)
			}
		}
		in := api.AssistantUpdateProposalRequest{Status: status, AppliedResourceID: &resource}
		if _, err = s.UpdateProposal(ctx, user, session.ID, out.AssistantMessage.ID, proposal.ID, in); err != nil {
			t.Fatal(err)
		}
		events.check(t, user, "messages", &session.ID)
		if _, err = s.UpdateProposal(ctx, user, session.ID, out.AssistantMessage.ID, proposal.ID, in); err != nil {
			t.Fatal(err)
		}
	}
	if err = s.DeleteSession(ctx, other, session.ID); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
	if err = s.DeleteSession(ctx, user, session.ID); err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "sessions", nil)
	m, err := NewProviderManager(pool, cfg, nil)
	if err != nil {
		t.Fatal(err)
	}
	m.SetEventPublisher(events)
	request := api.AIProviderConfigRequest{Name: "private-profile", ProviderKind: "openai_compat", BaseURL: "https://api.example.com/v1", Model: "m", APIKey: "private-key-1234"}
	provider, err := m.Create(ctx, user, request)
	if err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "providers", nil)
	request.APIKey = ""
	if _, err = m.Update(ctx, user, provider.ID, request); err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "providers", nil)
	if err = m.Activate(ctx, user, provider.ID); err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "providers", nil)
	if err = m.UseSystemDefault(ctx, user); err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "providers", nil)
	if err = m.Delete(ctx, other, provider.ID); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
	if err = m.Delete(ctx, user, provider.ID); err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "providers", nil)
}
