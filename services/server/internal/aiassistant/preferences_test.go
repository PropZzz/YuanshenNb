package aiassistant

import (
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestAssistantPreferenceValidation(t *testing.T) {
	for _, habits := range [][]string{{""}, {"   "}, {strings.Repeat("惯", 81)}, {"1", "2", "3", "4", "5", "6", "7", "8", "9"}} {
		if _, err := normalizeHabits(habits); !errors.Is(err, ErrValidation) {
			t.Fatalf("accepted invalid habits %#v: %v", habits, err)
		}
	}
	got, err := normalizeHabits([]string{"  午休不排会  ", strings.Repeat("惯", 80)})
	if err != nil || len(got) != 2 || got[0] != "午休不排会" {
		t.Fatalf("valid unicode habits: %#v %v", got, err)
	}
	got, err = normalizeHabits(nil)
	if err != nil || got == nil || len(got) != 0 {
		t.Fatalf("empty habits must be []: %#v %v", got, err)
	}
}

func TestPostgresAssistantPreferenceMigrationConstraintsAndDownUp(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	ctx := t.Context()
	for _, raw := range []string{`{}`, `null`, `[null]`, `[1]`, `[""]`, `["  "]`, `["1","2","3","4","5","6","7","8","9"]`, `["` + strings.Repeat("字", 81) + `"]`} {
		if _, err := pool.Exec(ctx, "INSERT INTO user_assistant_preferences(user_id,scheduling_habits) VALUES($1,$2)", user, raw); err == nil {
			t.Fatalf("DB accepted invalid habits %s", raw)
		}
	}
	if _, err := pool.Exec(ctx, "INSERT INTO user_assistant_preferences(user_id) VALUES($1)", user); err != nil {
		t.Fatal(err)
	}
	var habits []byte
	var auto bool
	var before, after time.Time
	if err := pool.QueryRow(ctx, "SELECT scheduling_habits,voice_auto_send,updated_at FROM user_assistant_preferences WHERE user_id=$1", user).Scan(&habits, &auto, &before); err != nil || string(habits) != "[]" || auto {
		t.Fatalf("DB defaults %s %v %v", habits, auto, err)
	}
	if err := pool.QueryRow(ctx, "UPDATE user_assistant_preferences SET voice_auto_send=true WHERE user_id=$1 RETURNING updated_at", user).Scan(&after); err != nil || !after.After(before) {
		t.Fatalf("updated_at trigger %v %v %v", before, after, err)
	}
	_, file, _, _ := runtime.Caller(0)
	raw, err := os.ReadFile(filepath.Join(filepath.Dir(file), "..", "..", "migrations", "0007_assistant_preferences.sql"))
	if err != nil {
		t.Fatal(err)
	}
	parts := strings.Split(string(raw), "-- +goose Down")
	if len(parts) != 2 {
		t.Fatal("missing Down migration")
	}
	if _, err = pool.Exec(ctx, parts[1]); err != nil {
		t.Fatal(err)
	}
	var gone bool
	if err = pool.QueryRow(ctx, "SELECT to_regclass('user_assistant_preferences') IS NULL").Scan(&gone); err != nil || !gone {
		t.Fatalf("Down left table %v %v", gone, err)
	}
	if _, err = pool.Exec(ctx, parts[0]); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, "INSERT INTO user_assistant_preferences(user_id) VALUES($1)", user); err != nil {
		t.Fatal(err)
	}
}

func TestPostgresAssistantPreferencesAndRenameIsolation(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	s := NewService(pool, nil, 0, 0)
	ctx := t.Context()
	defaults, err := s.Preferences(ctx, user)
	if err != nil || defaults.SchedulingHabits == nil || len(defaults.SchedulingHabits) != 0 || defaults.VoiceAutoSend {
		t.Fatalf("unsafe defaults %+v %v", defaults, err)
	}
	var count int
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM user_assistant_preferences").Scan(&count); err != nil || count != 0 {
		t.Fatalf("GET created row: %d %v", count, err)
	}
	events := &assistantEvents{}
	s.SetEventPublisher(events)
	saved, err := s.UpdatePreferences(ctx, user, api.AssistantPreferencesRequest{SchedulingHabits: []string{" 午休不排会 "}, VoiceAutoSend: true})
	if err != nil || len(saved.SchedulingHabits) != 1 || saved.SchedulingHabits[0] != "午休不排会" || !saved.VoiceAutoSend || saved.UpdatedAt.IsZero() {
		t.Fatalf("save %+v %v", saved, err)
	}
	events.check(t, user, "preferences", nil)
	foreign, err := s.Preferences(ctx, other)
	if err != nil || foreign.VoiceAutoSend || len(foreign.SchedulingHabits) != 0 {
		t.Fatalf("cross-owner preferences %+v %v", foreign, err)
	}
	if _, err = s.UpdatePreferences(ctx, user, api.AssistantPreferencesRequest{SchedulingHabits: []string{strings.Repeat("字", 81)}}); !errors.Is(err, ErrValidation) {
		t.Fatalf("invalid update %v", err)
	}
	again, err := s.Preferences(ctx, user)
	if err != nil || !again.VoiceAutoSend || again.UpdatedAt != saved.UpdatedAt {
		t.Fatalf("invalid update mutated data %+v %v", again, err)
	}
	cleared, err := s.UpdatePreferences(ctx, user, api.AssistantPreferencesRequest{})
	if err != nil || cleared.VoiceAutoSend || cleared.SchedulingHabits == nil || len(cleared.SchedulingHabits) != 0 {
		t.Fatalf("clear %+v %v", cleared, err)
	}
	events.check(t, user, "preferences", nil)
	session, err := s.CreateSession(ctx, user, "")
	if err != nil {
		t.Fatal(err)
	}
	events.check(t, user, "sessions", nil)
	for _, title := range []string{" ", strings.Repeat("字", 101)} {
		if _, err = s.RenameSession(ctx, user, session.ID, title); !errors.Is(err, ErrValidation) {
			t.Fatalf("rename validation %v", err)
		}
	}
	if _, err = s.RenameSession(ctx, other, session.ID, "越权"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-owner rename %v", err)
	}
	renamed, err := s.RenameSession(ctx, user, session.ID, "  午休安排  ")
	if err != nil || renamed.Title != "午休安排" || renamed.ID != session.ID {
		t.Fatalf("rename %+v %v", renamed, err)
	}
	events.check(t, user, "sessions", &session.ID)
	if _, err = s.RenameSession(ctx, user, uuid.New(), "不存在"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("missing rename %v", err)
	}
	if len(events.events) != 0 {
		t.Fatal("failed mutations published events")
	}
	if _, err = pool.Exec(ctx, "DELETE FROM users WHERE id=$1", user); err != nil {
		t.Fatal(err)
	}
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM user_assistant_preferences WHERE user_id=$1", user).Scan(&count); err != nil || count != 0 {
		t.Fatalf("cascade %d %v", count, err)
	}
}

func TestPostgresAssistantHabitsInjectedEveryTurn(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	captured := make(chan string, 2)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			t.Error(err)
		}
		raw, _ := json.Marshal(body)
		captured <- string(raw)
		if body["stream"] == true {
			w.Header().Set("Content-Type", "text/event-stream")
			w.Write([]byte("data: {\"choices\":[{\"delta\":{\"content\":\"收到\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
			return
		}
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"收到"}}]}`))
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "key", AIOpenAIModel: "m"}
	s := NewService(pool, fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: server.Client(), Provider: aicapture.NewProvider(cfg, server.Client())}}, 5*time.Second, 12)
	session, err := s.CreateSession(t.Context(), user, "")
	if err != nil {
		t.Fatal(err)
	}
	for i, habit := range []string{"午休不排会", "晚上不排高脑力任务"} {
		if _, err = s.UpdatePreferences(t.Context(), user, api.AssistantPreferencesRequest{SchedulingHabits: []string{habit}}); err != nil {
			t.Fatal(err)
		}
		in := api.AssistantSendMessageRequest{Text: "帮我安排", Timezone: "UTC", ClientNow: time.Now()}
		if i == 0 {
			_, err = s.Send(t.Context(), user, session.ID, in)
		} else {
			err = s.StreamMessage(t.Context(), user, session.ID, in, func(api.AssistantStreamEvent) error { return nil })
		}
		if err != nil {
			t.Fatal(err)
		}
		raw := <-captured
		if !strings.Contains(raw, habit) || !strings.Contains(raw, "不可覆盖系统安全与工具核验规则") {
			t.Fatalf("missing preference boundary %s", raw)
		}
		if i == 1 && strings.Contains(raw, "午休不排会") {
			t.Fatalf("stale preferences retained %s", raw)
		}
	}
	messages, err := s.Messages(t.Context(), user, session.ID)
	if err != nil {
		t.Fatal(err)
	}
	raw, _ := json.Marshal(messages)
	if strings.Contains(string(raw), "个人作息/排程偏好") {
		t.Fatal("injected preferences persisted as user content")
	}
}
