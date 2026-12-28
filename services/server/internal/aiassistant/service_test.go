package aiassistant

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

type fixedResolver struct{ r aicapture.ResolvedProvider }

func (f fixedResolver) Resolve(context.Context, uuid.UUID) (aicapture.ResolvedProvider, error) {
	return f.r, nil
}
func assistantUser(t *testing.T, pool *pgxpool.Pool) uuid.UUID {
	t.Helper()
	id := uuid.New()
	_, err := pool.Exec(context.Background(), "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'assistant','unused','UTC')", id, id.String()+"@assistant.test")
	if err != nil {
		t.Fatal(err)
	}
	_, err = pool.Exec(context.Background(), "INSERT INTO energy_profiles(user_id) VALUES($1)", id)
	if err != nil {
		t.Fatal(err)
	}
	return id
}
func TestPostgresAssistantReadOnlyOwnershipHistoryAndTerminalState(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	other := assistantUser(t, pool)
	count := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		count++
		if count == 1 {
			w.Write([]byte(`{"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"proposal","type":"function","function":{"name":"propose_actions","arguments":"{\"actions\":[{\"kind\":\"create_schedule\",\"create\":{\"title\":\"用户确认前不写入\",\"category\":\"routine\",\"cognitiveLoad\":\"low\",\"flexibility\":\"flexible\",\"startAt\":\"2026-12-07T10:00:00Z\",\"endAt\":\"2026-12-07T11:00:00Z\",\"allowOverlap\":true}}]}"}}]}}]}`))
			return
		}
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"请确认卡片后执行"}}]}`))
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "key", AIOpenAIModel: "m", AIOpenAISupportsVision: true}
	svc := NewService(pool, fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: server.Client(), Provider: aicapture.NewProvider(cfg, server.Client())}}, time.Second*5, 12)
	ctx := context.Background()
	session, err := svc.CreateSession(ctx, user, "")
	if err != nil {
		t.Fatal(err)
	}
	if _, err = svc.Messages(ctx, other, session.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-owner history %v", err)
	}
	in := api.AssistantSendMessageRequest{Text: "截图安排", ClientNow: time.Now(), Timezone: "UTC", Attachments: []api.CaptureAttachment{{Kind: "image", MimeType: "image/png", DataBase64: base64.StdEncoding.EncodeToString([]byte("secret-image-raw"))}}}
	out, err := svc.Send(ctx, user, session.ID, in)
	if err != nil {
		t.Fatal(err)
	}
	if len(out.ActionProposals) != 1 || out.ActionProposals[0].CreateDraft.AllowOverlap {
		t.Fatalf("unsafe proposal %+v", out)
	}
	var n int
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM schedule_items").Scan(&n); err != nil || n != 0 {
		t.Fatalf("tool wrote schedules %d %v", n, err)
	}
	history, err := svc.Messages(ctx, user, session.ID)
	if err != nil || len(history) != 2 {
		t.Fatalf("history %+v %v", history, err)
	}
	raw, _ := json.Marshal(history)
	if strings.Contains(string(raw), in.Attachments[0].DataBase64) || strings.Contains(string(raw), "secret-image-raw") || len(history[0].AttachmentsMeta) != 1 {
		t.Fatalf("media leaked into history %s", raw)
	}
	p := out.ActionProposals[0]
	created, _, err := svc.calendar.CreateWithKey(ctx, user, p.ID.String(), p.CreateDraft.CreateScheduleItemRequest)
	if err != nil {
		t.Fatal(err)
	}
	resource := created.ID
	update := api.AssistantUpdateProposalRequest{Status: "applied", AppliedResourceID: &resource}
	first, err := svc.UpdateProposal(ctx, user, session.ID, out.AssistantMessage.ID, p.ID, update)
	if err != nil || first.Status != "applied" {
		t.Fatalf("apply state %v %+v", err, first)
	}
	if _, err = svc.UpdateProposal(ctx, user, session.ID, out.AssistantMessage.ID, p.ID, update); err != nil {
		t.Fatalf("replay not idempotent %v", err)
	}
	if _, err = svc.UpdateProposal(ctx, user, session.ID, out.AssistantMessage.ID, p.ID, api.AssistantUpdateProposalRequest{Status: "dismissed"}); !errors.Is(err, ErrConflict) {
		t.Fatalf("terminal state changed %v", err)
	}
	if _, err = svc.UpdateProposal(ctx, other, session.ID, out.AssistantMessage.ID, p.ID, update); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-owner proposal %v", err)
	}
	if err = svc.DeleteSession(ctx, other, session.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-owner delete %v", err)
	}
}
func TestPostgresToolsBoundsOwnerAndPrivacy(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	other := assistantUser(t, pool)
	svc := NewService(pool, nil, time.Second, 12)
	tools := newDomainTools(svc, user, time.Now())
	ctx := context.Background()
	if _, _, err := tools.Execute(ctx, "list_schedules", json.RawMessage(`{"from":"2026-12-01T00:00:00Z","to":"2027-01-02T00:00:00Z"}`)); !errors.Is(err, ErrValidation) {
		t.Fatalf("unbounded query %v", err)
	}
	var foreign uuid.UUID
	if err := pool.QueryRow(ctx, "INSERT INTO schedule_items(user_id,title,category,cognitive_load,flexibility,start_at,end_at) VALUES($1,'private','routine','low','flexible','2026-12-07T10:00:00Z','2026-12-07T11:00:00Z') RETURNING id", other).Scan(&foreign); err != nil {
		t.Fatal(err)
	}
	args, _ := json.Marshal(map[string]any{"actions": []any{map[string]any{"kind": "cancel_schedule", "itemId": foreign}}})
	if _, _, err := tools.Execute(ctx, "propose_actions", args); err == nil {
		t.Fatal("cross-owner proposal allowed")
	}
}

func TestPostgresAssistantSerializesTurnsAcrossServiceInstances(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	var active, maxActive atomic.Int32
	var seenMu sync.Mutex
	seen := map[int]bool{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n := active.Add(1)
		for {
			old := maxActive.Load()
			if n <= old || maxActive.CompareAndSwap(old, n) {
				break
			}
		}
		defer active.Add(-1)
		var body struct{ Messages []json.RawMessage }
		json.NewDecoder(r.Body).Decode(&body)
		seenMu.Lock()
		seen[len(body.Messages)] = true
		seenMu.Unlock()
		time.Sleep(10 * time.Millisecond)
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"收到"}}]}`))
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}
	resolver := fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: server.Client(), Provider: aicapture.NewProvider(cfg, server.Client())}}
	one := NewService(pool, resolver, 10*time.Second, 50)
	two := NewService(pool, resolver, 10*time.Second, 50)
	session, e := one.CreateSession(t.Context(), user, "")
	if e != nil {
		t.Fatal(e)
	}
	results := make(chan error, 6)
	var wg sync.WaitGroup
	for i := range 6 {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			s := one
			if i%2 == 1 {
				s = two
			}
			_, e := s.Send(t.Context(), user, session.ID, api.AssistantSendMessageRequest{Text: "并发消息", Timezone: "UTC", ClientNow: time.Now()})
			results <- e
		}(i)
	}
	wg.Wait()
	close(results)
	for e := range results {
		if e != nil {
			t.Fatal(e)
		}
	}
	if maxActive.Load() != 1 || len(seen) != 6 {
		t.Fatalf("turns overlapped or history stale max=%d histories=%v", maxActive.Load(), seen)
	}
	messages, e := one.Messages(t.Context(), user, session.ID)
	if e != nil || len(messages) != 12 {
		t.Fatalf("torn history %d %v", len(messages), e)
	}
	for i, m := range messages {
		want := "user"
		if i%2 == 1 {
			want = "assistant"
		}
		if m.Role != want {
			t.Fatalf("history role[%d]=%s", i, m.Role)
		}
	}
}

func TestMessageValidationMediaAndRateLimits(t *testing.T) {
	caps := aicapture.Capabilities{Text: true, Image: true, Audio: true, AudioMimeTypes: []string{"audio/wav"}}
	in := api.AssistantSendMessageRequest{Text: "x", Timezone: "UTC", ClientNow: time.Now()}
	if _, e := validateMessage(in, caps); e != nil {
		t.Fatal(e)
	}
	in.Attachments = []api.CaptureAttachment{{Kind: "image", MimeType: "image/png", DataBase64: strings.Repeat("a", base64.StdEncoding.EncodedLen(aicapture.MaxAttachmentBytes)+1)}}
	if _, e := validateMessage(in, caps); !errors.Is(e, aicapture.ErrPayload) {
		t.Fatalf("media limit %v", e)
	}
	in.Attachments = []api.CaptureAttachment{{Kind: "audio", MimeType: "audio/webm", DataBase64: "YWJj"}}
	if _, e := validateMessage(in, caps); !errors.Is(e, ErrValidation) {
		t.Fatalf("unsupported audio %v", e)
	}
	s := NewService(nil, nil, time.Second, 1)
	id := uuid.New()
	if !s.allow(id) || s.allow(id) {
		t.Fatal("rate limit not enforced")
	}
}

func TestPostgresAssistantUsesIndependentLockConnection(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	cfgPool := pool.Config()
	cfgPool.MaxConns = 1
	small, e := pgxpool.NewWithConfig(t.Context(), cfgPool)
	if e != nil {
		t.Fatal(e)
	}
	defer small.Close()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"收到"}}]}`))
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}
	resolver := fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: server.Client(), Provider: aicapture.NewProvider(cfg, server.Client())}}
	s := NewService(small, resolver, 5*time.Second, 12)
	session, e := s.CreateSession(t.Context(), user, "")
	if e != nil {
		t.Fatal(e)
	}
	if _, e = s.Send(t.Context(), user, session.ID, api.AssistantSendMessageRequest{Text: "连接池只有一条连接", Timezone: "UTC", ClientNow: time.Now()}); e != nil {
		t.Fatalf("advisory lock exhausted business pool: %v", e)
	}
}
