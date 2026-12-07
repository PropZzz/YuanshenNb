package retention

import (
	"context"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/testutil"
)

// TestValidDaysBoundaries 锁住保留天数的合法区间：0 表示永久保留，非零必须在 30–3650。
func TestValidDaysBoundaries(t *testing.T) {
	for _, tt := range []struct {
		days int
		want bool
	}{
		{-1, false},
		{0, true},
		{1, false},
		{29, false},
		{30, true},
		{365, true},
		{3650, true},
		{3651, false},
	} {
		if got := ValidDays(tt.days); got != tt.want {
			t.Fatalf("ValidDays(%d) = %v，期望 %v", tt.days, got, tt.want)
		}
	}
}

// TestPreviewAndPurgeCountOnlyExpiredSamples 验证计数只包含早于保留期的样本。
func TestPreviewAndPurgeCountOnlyExpiredSamples(t *testing.T) {
	ctx := context.Background()
	pool := testutil.Postgres(t)
	now := time.Date(2026, 12, 7, 12, 0, 0, 0, time.UTC)

	user := uuid.New()
	if _, err := pool.Exec(ctx,
		"INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Retention','hash','UTC')",
		user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}

	// 三条样本：100 天前与 95 天前（均超 90 天保留期）、10 天前（保留期内）
	for _, daysAgo := range []int{100, 95, 10} {
		if _, err := pool.Exec(ctx,
			`INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,numeric_value,unit,external_id)
			 VALUES($1,'health_connect','hrv_rmssd',$2,55,'ms',$3)`,
			user, now.AddDate(0, 0, -daysAgo), uuid.NewString()); err != nil {
			t.Fatal(err)
		}
	}

	svc := NewService(pool)
	if err := svc.UpdatePolicy(ctx, user, 90); err != nil {
		t.Fatal(err)
	}

	count, policy, err := svc.Preview(ctx, user, now)
	if err != nil {
		t.Fatal(err)
	}
	if !policy.Enabled || policy.RetentionDays != 90 {
		t.Fatalf("策略状态错误: %+v", policy)
	}
	if count != 2 {
		t.Fatalf("预览计数 = %d，期望 2（100 天前与 31 天前）", count)
	}

	deleted, err := svc.Purge(ctx, user, TriggerManual, now)
	if err != nil {
		t.Fatal(err)
	}
	if deleted != 2 {
		t.Fatalf("删除条数 = %d，期望 2", deleted)
	}

	// 10 天前那条必须还在。
	var remaining int
	if err := pool.QueryRow(ctx,
		"SELECT count(*) FROM biometric_samples WHERE user_id=$1", user).Scan(&remaining); err != nil {
		t.Fatal(err)
	}
	if remaining != 1 {
		t.Fatalf("剩余样本 = %d，期望 1（保留期内那条）", remaining)
	}
}

// TestPurgeWithoutPolicyDeletesNothing 验证"默认不删"的硬保证。
func TestPurgeWithoutPolicyDeletesNothing(t *testing.T) {
	ctx := context.Background()
	pool := testutil.Postgres(t)
	now := time.Now().UTC()

	user := uuid.New()
	if _, err := pool.Exec(ctx,
		"INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'NoPolicy','hash','UTC')",
		user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	if _, err := pool.Exec(ctx,
		`INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,numeric_value,unit,external_id)
		 VALUES($1,'health_connect','heart_rate',$2,60,'bpm','old')`, user, now.AddDate(0, 0, -1000)); err != nil {
		t.Fatal(err)
	}

	svc := NewService(pool)
	deleted, err := svc.Purge(ctx, user, TriggerScheduled, now)
	if err != nil {
		t.Fatal(err)
	}
	if deleted != 0 {
		t.Fatalf("未启用策略时删除条数 = %d，期望 0", deleted)
	}

	var remaining int
	if err := pool.QueryRow(ctx,
		"SELECT count(*) FROM biometric_samples WHERE user_id=$1", user).Scan(&remaining); err != nil {
		t.Fatal(err)
	}
	if remaining != 1 {
		t.Fatalf("未启用策略时样本 = %d，期望 1（完好保留）", remaining)
	}
}

// TestPurgeKeepsUserOwnedData 是本模块最重要的断言：
// 清理只能删原始生理样本，日程、目标、专注记录等用户成果必须原样保留。
func TestPurgeKeepsUserOwnedData(t *testing.T) {
	ctx := context.Background()
	pool := testutil.Postgres(t)
	now := time.Date(2026, 12, 7, 12, 0, 0, 0, time.UTC)

	user := uuid.New()
	if _, err := pool.Exec(ctx,
		"INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Owner','hash','UTC')",
		user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}

	// 一条超期原始样本
	if _, err := pool.Exec(ctx,
		`INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,numeric_value,unit,external_id)
		 VALUES($1,'health_connect','heart_rate',$2,70,'bpm','old-hr')`, user, now.AddDate(0, 0, -200)); err != nil {
		t.Fatal(err)
	}
	// 一个目标（用户成果）
	if _, err := pool.Exec(ctx,
		`INSERT INTO goals(user_id,title,description,priority,steps)
		 VALUES($1,'长期目标','不该被清理','P1','[]')`, user); err != nil {
		t.Fatal(err)
	}
	// 一条专注记录（用户成果）
	if _, err := pool.Exec(ctx,
		`INSERT INTO focus_sessions(user_id,title,mode,started_at,ended_at,duration_seconds,request_fingerprint)
		 VALUES($1,'深度工作','flow',$2,$3,1500,'fp-1')`, user, now.AddDate(0, 0, -200), now.AddDate(0, 0, -200).Add(25*time.Minute)); err != nil {
		t.Fatal(err)
	}

	svc := NewService(pool)
	if err := svc.UpdatePolicy(ctx, user, 90); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.Purge(ctx, user, TriggerScheduled, now); err != nil {
		t.Fatal(err)
	}

	var goals, sessions, samples int
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM goals WHERE user_id=$1", user).Scan(&goals); err != nil {
		t.Fatal(err)
	}
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM focus_sessions WHERE user_id=$1", user).Scan(&sessions); err != nil {
		t.Fatal(err)
	}
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM biometric_samples WHERE user_id=$1", user).Scan(&samples); err != nil {
		t.Fatal(err)
	}

	if goals != 1 {
		t.Fatalf("目标被误删：剩余 %d，期望 1", goals)
	}
	if sessions != 1 {
		t.Fatalf("专注记录被误删：剩余 %d，期望 1", sessions)
	}
	if samples != 0 {
		t.Fatalf("超期样本未清理：剩余 %d，期望 0", samples)
	}
}

// TestPurgeWritesAuditAndIsIdempotent 验证审计留痕，且重复执行不会重复计数。
func TestPurgeWritesAuditAndIsIdempotent(t *testing.T) {
	ctx := context.Background()
	pool := testutil.Postgres(t)
	now := time.Date(2026, 12, 7, 12, 0, 0, 0, time.UTC)

	user := uuid.New()
	if _, err := pool.Exec(ctx,
		"INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Audit','hash','UTC')",
		user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	if _, err := pool.Exec(ctx,
		`INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,numeric_value,unit,external_id)
		 VALUES($1,'health_connect','heart_rate',$2,70,'bpm','expired')`, user, now.AddDate(0, 0, -200)); err != nil {
		t.Fatal(err)
	}

	svc := NewService(pool)
	if err := svc.UpdatePolicy(ctx, user, 60); err != nil {
		t.Fatal(err)
	}

	first, err := svc.Purge(ctx, user, TriggerScheduled, now)
	if err != nil {
		t.Fatal(err)
	}
	second, err := svc.Purge(ctx, user, TriggerScheduled, now)
	if err != nil {
		t.Fatal(err)
	}
	if first != 1 || second != 0 {
		t.Fatalf("删除条数 first=%d second=%d，期望 1 与 0（幂等）", first, second)
	}

	var runs, total int
	if err := pool.QueryRow(ctx,
		"SELECT count(*), COALESCE(sum(deleted_samples),0) FROM retention_runs WHERE user_id=$1",
		user).Scan(&runs, &total); err != nil {
		t.Fatal(err)
	}
	if runs != 2 {
		t.Fatalf("审计记录 = %d 条，期望 2（每次都留痕）", runs)
	}
	if total != 1 {
		t.Fatalf("审计累计删除 = %d，期望 1", total)
	}
}

// TestPolicyRejectsOutOfRangeDays 验证非法保留天数被拒。
func TestPolicyRejectsOutOfRangeDays(t *testing.T) {
	ctx := context.Background()
	pool := testutil.Postgres(t)
	user := uuid.New()
	if _, err := pool.Exec(ctx,
		"INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Bad','hash','UTC')",
		user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	svc := NewService(pool)
	for _, days := range []int{-1, 1, 29, 3651} {
		if err := svc.UpdatePolicy(ctx, user, days); err != ErrValidation {
			t.Fatalf("days=%d 期望 ErrValidation，实际 %v", days, err)
		}
	}
}

// TestRunOnlyProcessesEnabledUsers 验证批量入口只处理启用了保留策略的用户。
// Run 是定时任务实际调用的方法，必须保证它不会误伤未启用的用户。
func TestRunOnlyProcessesEnabledUsers(t *testing.T) {
	ctx := context.Background()
	pool := testutil.Postgres(t)
	now := time.Date(2026, 12, 7, 12, 0, 0, 0, time.UTC)

	mkUser := func(name string) uuid.UUID {
		id := uuid.New()
		if _, err := pool.Exec(ctx,
			"INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,$3,'hash','UTC')",
			id, id.String()+"@example.com", name); err != nil {
			t.Fatal(err)
		}
		if _, err := pool.Exec(ctx,
			`INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,numeric_value,unit,external_id)
			 VALUES($1,'health_connect','heart_rate',$2,70,'bpm',$3)`,
			id, now.AddDate(0, 0, -100), uuid.NewString()); err != nil {
			t.Fatal(err)
		}
		return id
	}

	enabled := mkUser("Enabled")
	disabled := mkUser("Disabled")

	svc := NewService(pool)
	if err := svc.UpdatePolicy(ctx, enabled, 60); err != nil {
		t.Fatal(err)
	}
	// disabled 用户不设置策略，应保持默认永久保留

	total, err := svc.Run(ctx, now)
	if err != nil {
		t.Fatal(err)
	}
	if total != 1 {
		t.Fatalf("批量清理总数 = %d，期望 1（只处理启用用户）", total)
	}

	var enabledLeft, disabledLeft int
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM biometric_samples WHERE user_id=$1", enabled).Scan(&enabledLeft); err != nil {
		t.Fatal(err)
	}
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM biometric_samples WHERE user_id=$1", disabled).Scan(&disabledLeft); err != nil {
		t.Fatal(err)
	}
	if enabledLeft != 0 {
		t.Fatalf("启用用户的超期样本未清理：剩 %d", enabledLeft)
	}
	if disabledLeft != 1 {
		t.Fatalf("未启用用户的样本被误删：剩 %d，期望 1", disabledLeft)
	}
}
