package testutil

import (
	"context"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func TestPostgresMigrationsReapplyFocusGeneration(t *testing.T) {
	_, file, _, _ := runtime.Caller(0)
	dir := filepath.Join(filepath.Dir(file), "..", "..", "migrations")

	// 迁移会随迭代持续增加，这里只断言关键世代存在，不锁定总数，
	// 避免新增迁移（如 0008 数据保留策略）时产生与本次改动无关的失败。
	for _, name := range []string{
		"0001_init.sql",
		"0002_ws_tickets.sql",
		"0003_schedule_presentation.sql",
		"0004_personal_planning_and_mood.sql",
		"0005_focus_sessions_and_preferences.sql",
		"0006_ai_assistant_and_provider_configs.sql",
		"0007_assistant_preferences.sql",
	} {
		if _, statErr := os.Stat(filepath.Join(dir, name)); statErr != nil {
			t.Fatalf("缺少迁移 %s: %v", name, statErr)
		}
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
