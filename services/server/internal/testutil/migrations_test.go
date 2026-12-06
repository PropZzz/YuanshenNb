package testutil

import (
	"context"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func TestPostgresMigrations0001Through0007AndFocusDownUp(t *testing.T) {
	_, file, _, _ := runtime.Caller(0)
	dir := filepath.Join(filepath.Dir(file), "..", "..", "migrations")
	files, err := filepath.Glob(filepath.Join(dir, "*.sql"))
	if err != nil {
		t.Fatal(err)
	}
	if len(files) != 7 {
		t.Fatalf("expected migrations 0001–0007, found %d", len(files))
	}
	raw, err := os.ReadFile(filepath.Join(dir, "0005_focus_sessions_and_preferences.sql"))
	if err != nil {
		t.Fatal(err)
	}
	parts := strings.Split(string(raw), "-- +goose Down")
	if len(parts) != 2 {
		t.Fatal("missing goose Up/Down")
	}
	pool := Postgres(t)
	ctx := context.Background()
	if _, err = pool.Exec(ctx, parts[1]); err != nil {
		t.Fatal(err)
	}
	var absent bool
	if err = pool.QueryRow(ctx, "SELECT to_regclass('focus_sessions') IS NULL AND to_regclass('user_preferences') IS NULL").Scan(&absent); err != nil || !absent {
		t.Fatalf("0005 Down left tables: %v %v", absent, err)
	}
	var assistantPreserved bool
	if err = pool.QueryRow(ctx, "SELECT to_regclass('user_assistant_preferences') IS NOT NULL").Scan(&assistantPreserved); err != nil || !assistantPreserved {
		t.Fatalf("focus Down affected independent assistant preferences: %v %v", assistantPreserved, err)
	}
	if _, err = pool.Exec(ctx, parts[0]); err != nil {
		t.Fatal(err)
	}
	var found int
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM pg_tables WHERE schemaname=current_schema() AND tablename IN ('users','ws_tickets','goals','focus_sessions','user_preferences','user_assistant_preferences')").Scan(&found); err != nil || found != 6 {
		t.Fatalf("Up did not preserve all schema generations: %d %v", found, err)
	}
}
