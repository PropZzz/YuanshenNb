package auth

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
)

var ErrSessionNotFound = errors.New("session family not found")

// Session contains audit metadata only. Token hashes remain in the database.
type Session struct {
	FamilyID        uuid.UUID
	DeviceName      string
	CreatedAt       time.Time
	LastRefreshedAt time.Time
	ExpiresAt       time.Time
	Current         bool
}

func (s *Service) ListSessions(ctx context.Context, id uuid.UUID, currentToken string) ([]Session, error) {
	rows, err := s.pool.Query(ctx, `
		WITH active AS (
			SELECT DISTINCT ON (family_id) family_id, device_name, expires_at
			FROM refresh_tokens
			WHERE user_id=$1 AND revoked_at IS NULL AND expires_at > NOW()
			ORDER BY family_id, created_at DESC, id DESC
		)
		SELECT active.family_id, active.device_name, MIN(history.created_at), MAX(history.created_at), active.expires_at,
			BOOL_OR(history.token_hash=$2 AND history.revoked_at IS NULL AND history.expires_at > NOW())
		FROM active
		JOIN refresh_tokens history ON history.family_id=active.family_id AND history.user_id=$1
		GROUP BY active.family_id, active.device_name, active.expires_at
		ORDER BY MAX(history.created_at) DESC, active.family_id`, id, TokenHash(currentToken))
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := make([]Session, 0)
	for rows.Next() {
		var session Session
		if err = rows.Scan(&session.FamilyID, &session.DeviceName, &session.CreatedAt, &session.LastRefreshedAt, &session.ExpiresAt, &session.Current); err != nil {
			return nil, err
		}
		result = append(result, session)
	}
	return result, rows.Err()
}

func (s *Service) RevokeSession(ctx context.Context, id, family uuid.UUID) error {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	// Refresh takes the same user lock before rotating, so no new family token can escape revocation.
	if _, err = tx.Exec(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", id); err != nil {
		return err
	}
	tag, err := tx.Exec(ctx, "UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,NOW()) WHERE family_id=$1 AND user_id=$2", family, id)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrSessionNotFound
	}
	return tx.Commit(ctx)
}
