// Package retention 按用户配置清理超期的原始生理样本。
//
// 设计边界（对应 docs/07 的隐私承诺与项目计划书"数据保留期限"条目）：
//   - 只清理 biometric_samples 中早于保留期的原始信号；
//   - 绝不触碰 schedule_items / goals / microtasks / focus_sessions / energy_snapshots，
//     因为那些是用户成果与聚合结论，删除不可逆；
//   - 默认未启用（retention_days = 0 表示永久保留），避免用户被静默删除；
//   - 每次清理写一条 retention_runs 审计记录，可追溯。
package retention

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var (
	ErrValidation = errors.New("invalid retention policy")
	ErrTrigger    = errors.New("invalid retention trigger source")
)

// 保留天数的合法范围：0 表示永久保留；非零时限制在 30–3650 天之间，
// 防止误设成极短周期导致数据瞬间清空。
const (
	Disabled = 0
	MinDays  = 30
	MaxDays  = 3650
)

const (
	TriggerScheduled = "scheduled"
	TriggerManual    = "manual"
)

type Service struct{ pool *pgxpool.Pool }

func NewService(pool *pgxpool.Pool) *Service { return &Service{pool: pool} }

// Policy 是某用户当前的保留策略快照。
type Policy struct {
	Enabled       bool      `json:"enabled"`
	RetentionDays int       `json:"retentionDays"`
	CutoffAt      time.Time `json:"cutoffAt"`
}

// ValidDays 判断保留天数是否在允许范围内。
func ValidDays(days int) bool {
	return days == Disabled || (days >= MinDays && days <= MaxDays)
}

// policy 读取用户的保留策略。没有偏好记录时视为未启用。
func (s *Service) policy(ctx context.Context, user uuid.UUID) (int, error) {
	var days int
	err := s.pool.QueryRow(ctx,
		`SELECT COALESCE(p.biometric_retention_days, 0)
		   FROM users u
		   LEFT JOIN user_preferences p ON p.user_id = u.id
		  WHERE u.id = $1`, user).Scan(&days)
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, nil
	}
	if err != nil {
		return 0, err
	}
	return days, nil
}

// UpdatePolicy 设置保留天数。days = 0 表示关闭（永久保留）。
func (s *Service) UpdatePolicy(ctx context.Context, user uuid.UUID, days int) error {
	if !ValidDays(days) {
		return ErrValidation
	}
	_, err := s.pool.Exec(ctx,
		`INSERT INTO user_preferences (user_id, biometric_retention_days)
		 VALUES ($1, $2)
		 ON CONFLICT (user_id) DO UPDATE
		   SET biometric_retention_days = EXCLUDED.biometric_retention_days,
		       updated_at = NOW()`, user, days)
	return err
}

// Preview 返回"如果此刻清理会删掉多少条原始样本"，不执行删除。
// 未启用保留策略时返回 0，且 Policy.Enabled 为 false。
func (s *Service) Preview(ctx context.Context, user uuid.UUID, now time.Time) (int64, Policy, error) {
	days, err := s.policy(ctx, user)
	if err != nil {
		return 0, Policy{}, err
	}
	if days == Disabled {
		return 0, Policy{Enabled: false, RetentionDays: 0}, nil
	}
	cutoff := now.AddDate(0, 0, -days)
	var count int64
	if err := s.pool.QueryRow(ctx,
		`SELECT count(*) FROM biometric_samples
		  WHERE user_id = $1 AND recorded_at < $2`, user, cutoff).Scan(&count); err != nil {
		return 0, Policy{}, err
	}
	return count, Policy{Enabled: true, RetentionDays: days, CutoffAt: cutoff}, nil
}

// Purge 删除早于保留期的原始生理样本，并在同一事务内写入审计。
// 未启用时直接返回 0，不做任何删除——这是"默认不删"的硬保证。
func (s *Service) Purge(ctx context.Context, user uuid.UUID, trigger string, now time.Time) (int64, error) {
	if trigger != TriggerScheduled && trigger != TriggerManual {
		return 0, ErrTrigger
	}
	days, err := s.policy(ctx, user)
	if err != nil {
		return 0, err
	}
	if days == Disabled {
		return 0, nil
	}
	cutoff := now.AddDate(0, 0, -days)

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return 0, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	tag, err := tx.Exec(ctx,
		`DELETE FROM biometric_samples WHERE user_id = $1 AND recorded_at < $2`, user, cutoff)
	if err != nil {
		return 0, err
	}
	deleted := tag.RowsAffected()

	// 即使本次删了 0 条也写审计，便于确认任务确实跑过。
	if _, err = tx.Exec(ctx,
		`INSERT INTO retention_runs (user_id, retention_days, deleted_samples, cutoff_at, trigger_source)
		 VALUES ($1, $2, $3, $4, $5)`, user, days, deleted, cutoff, trigger); err != nil {
		return 0, err
	}
	if err = tx.Commit(ctx); err != nil {
		return 0, err
	}
	return deleted, nil
}

// Run 遍历所有已启用保留策略的用户并逐个清理，返回总删除条数。
// 供 cmd/retention 定时任务调用。
func (s *Service) Run(ctx context.Context, now time.Time) (int64, error) {
	rows, err := s.pool.Query(ctx,
		`SELECT user_id FROM user_preferences WHERE biometric_retention_days > 0`)
	if err != nil {
		return 0, err
	}
	var users []uuid.UUID
	for rows.Next() {
		var id uuid.UUID
		if err = rows.Scan(&id); err != nil {
			rows.Close()
			return 0, err
		}
		users = append(users, id)
	}
	rows.Close()
	if err = rows.Err(); err != nil {
		return 0, err
	}

	var total int64
	for _, id := range users {
		n, purgeErr := s.Purge(ctx, id, TriggerScheduled, now)
		if purgeErr != nil {
			return total, purgeErr
		}
		total += n
	}
	return total, nil
}
