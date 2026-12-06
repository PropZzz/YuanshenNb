package aiassistant

import (
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/testutil"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func TestPostgresAssistantMigrationOwnershipCascadeAndDownUp(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	s := NewService(pool, nil, 0, 0)
	session, e := s.CreateSession(t.Context(), user, "")
	if e != nil {
		t.Fatal(e)
	}
	if _, e = pool.Exec(t.Context(), "INSERT INTO ai_assistant_messages(session_id,user_id,role) VALUES($1,$2,'user')", session.ID, other); e == nil {
		t.Fatal("database accepted mismatched session owner")
	}
	if _, e = pool.Exec(t.Context(), "INSERT INTO ai_assistant_messages(session_id,user_id,role) VALUES($1,$2,'user')", session.ID, user); e != nil {
		t.Fatal(e)
	}
	if _, e = pool.Exec(t.Context(), "DELETE FROM users WHERE id=$1", user); e != nil {
		t.Fatal(e)
	}
	var n int
	if e = pool.QueryRow(t.Context(), "SELECT count(*) FROM ai_assistant_sessions WHERE id=$1", session.ID).Scan(&n); e != nil || n != 0 {
		t.Fatalf("session cascade %d %v", n, e)
	}
	if e = pool.QueryRow(t.Context(), "SELECT count(*) FROM ai_assistant_messages WHERE session_id=$1", session.ID).Scan(&n); e != nil || n != 0 {
		t.Fatalf("message cascade %d %v", n, e)
	}
	_, file, _, _ := runtime.Caller(0)
	raw, e := os.ReadFile(filepath.Join(filepath.Dir(file), "..", "..", "migrations", "0006_ai_assistant_and_provider_configs.sql"))
	if e != nil {
		t.Fatal(e)
	}
	parts := strings.Split(string(raw), "-- +goose Down")
	if len(parts) != 2 {
		t.Fatal("missing migration Down")
	}
	if _, e = pool.Exec(t.Context(), parts[1]); e != nil {
		t.Fatal(e)
	}
	var gone bool
	if e = pool.QueryRow(t.Context(), "SELECT to_regclass('ai_assistant_sessions') IS NULL AND to_regclass('ai_assistant_messages') IS NULL AND to_regclass('user_ai_provider_configs') IS NULL").Scan(&gone); e != nil || !gone {
		t.Fatalf("Down left tables %v %v", gone, e)
	}
	if _, e = pool.Exec(t.Context(), parts[0]); e != nil {
		t.Fatal(e)
	}
	if _, e = pool.Exec(t.Context(), "INSERT INTO ai_assistant_sessions(user_id,title) VALUES($1,$2)", other, uuid.NewString()); e != nil {
		t.Fatal(e)
	}
}
