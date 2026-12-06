package aiassistant

import (
	"context"
	"errors"
	"fmt"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestPostgresAssistantStreamCommitsOnlyCompleteMessagePairs(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"完整回复\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
	}))
	defer upstream.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: upstream.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}
	svc := NewService(pool, fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: upstream.Client(), Provider: aicapture.NewProvider(cfg, upstream.Client())}}, time.Second*5, 20)
	session, err := svc.CreateSession(t.Context(), user, "")
	if err != nil {
		t.Fatal(err)
	}
	in := api.AssistantSendMessageRequest{Text: "x", ClientNow: time.Now(), Timezone: "UTC"}
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	err = svc.StreamMessage(ctx, user, session.ID, in, func(e api.AssistantStreamEvent) error {
		if e.Type == "delta" {
			cancel()
		}
		return nil
	})
	if !errors.Is(err, context.Canceled) {
		t.Fatalf("cancel returned %v", err)
	}
	history, err := svc.Messages(t.Context(), user, session.ID)
	if err != nil || len(history) != 0 {
		t.Fatalf("dirty history %d %v", len(history), err)
	}
	var events []string
	err = svc.StreamMessage(t.Context(), user, session.ID, in, func(e api.AssistantStreamEvent) error {
		events = append(events, e.Type)
		if e.Type == "done" && (e.Payload.Response == nil || e.Payload.Response.AssistantMessage.Content != "完整回复") {
			t.Error("invalid done")
		}
		return nil
	})
	if err != nil || strings.Join(events, ",") != "delta,done" {
		t.Fatalf("events=%v err=%v", events, err)
	}
	history, err = svc.Messages(t.Context(), user, session.ID)
	if err != nil || len(history) != 2 {
		t.Fatalf("missing pair %d %v", len(history), err)
	}
}

func TestAssistantUIContextValidation(t *testing.T) {
	in := api.AssistantSendMessageRequest{Text: "x", ClientNow: time.Now(), Timezone: "UTC", UIContext: &api.AssistantUIContext{FocusedDay: "2026-02-30"}}
	if _, err := validateMessage(in, aicapture.Capabilities{Text: true}); err == nil {
		t.Fatal("invalid focusedDay accepted")
	}
	in.UIContext = &api.AssistantUIContext{ActiveRoute: strings.Repeat("界", 101)}
	if _, err := validateMessage(in, aicapture.Capabilities{Text: true}); err == nil {
		t.Fatal("oversize UI context accepted")
	}
}
