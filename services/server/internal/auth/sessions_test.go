package auth

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresSessionAuditListsActiveOwnedFamiliesAndRetainsRotationHistory(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	s := NewService(pool, "a-secret-with-at-least-thirty-two-bytes", 15*time.Minute, 14*24*time.Hour)
	web, err := s.Register(ctx, "sessions@example.com", "Sessions", "password-123", "UTC", "Web browser")
	if err != nil {
		t.Fatal(err)
	}
	app, err := s.Login(ctx, web.User.Email, "password-123", "Independent App")
	if err != nil {
		t.Fatal(err)
	}
	other, err := s.Register(ctx, "other-sessions@example.com", "Other", "password-123", "UTC", "Other device")
	if err != nil {
		t.Fatal(err)
	}
	originalCreatedAt := time.Now().UTC().Add(-48 * time.Hour).Truncate(time.Microsecond)
	var webFamily uuid.UUID
	if err = pool.QueryRow(ctx, "UPDATE refresh_tokens SET created_at=$2 WHERE token_hash=$1 RETURNING family_id", TokenHash(web.RefreshToken), originalCreatedAt).Scan(&webFamily); err != nil {
		t.Fatal(err)
	}
	// Even an accidentally shared family UUID cannot expose another user's history or cookie match.
	if _, err = pool.Exec(ctx, "UPDATE refresh_tokens SET family_id=$1,created_at=$2 WHERE user_id=$3", webFamily, originalCreatedAt.Add(-24*time.Hour), other.User.ID); err != nil {
		t.Fatal(err)
	}
	rotated, err := s.Refresh(ctx, web.RefreshToken, "Web browser")
	if err != nil {
		t.Fatal(err)
	}
	var refreshedAt, expiresAt time.Time
	if err = pool.QueryRow(ctx, "SELECT created_at,expires_at FROM refresh_tokens WHERE token_hash=$1", TokenHash(rotated.RefreshToken)).Scan(&refreshedAt, &expiresAt); err != nil {
		t.Fatal(err)
	}
	for _, inactive := range []struct {
		token   string
		expired bool
	}{{"expired-session", true}, {"revoked-session", false}} {
		expires, revoked := time.Now().Add(time.Hour), (*time.Time)(nil)
		if inactive.expired {
			expires = time.Now().Add(-time.Hour)
		} else {
			now := time.Now()
			revoked = &now
		}
		if _, err = pool.Exec(ctx, "INSERT INTO refresh_tokens(user_id,family_id,token_hash,device_name,expires_at,revoked_at) VALUES($1,$2,$3,$4,$5,$6)", web.User.ID, uuid.New(), TokenHash(inactive.token), inactive.token, expires, revoked); err != nil {
			t.Fatal(err)
		}
	}
	sessions, err := s.ListSessions(ctx, web.User.ID, rotated.RefreshToken)
	if err != nil {
		t.Fatal(err)
	}
	if len(sessions) != 2 {
		t.Fatalf("expected Web and independent App only, got %+v", sessions)
	}
	currentCount := 0
	for _, session := range sessions {
		if session.Current {
			currentCount++
		}
		if session.FamilyID == webFamily {
			if !session.Current || session.DeviceName != "Web browser" || !session.CreatedAt.Equal(originalCreatedAt) || !session.LastRefreshedAt.Equal(refreshedAt) || !session.ExpiresAt.Equal(expiresAt) {
				t.Errorf("rotated family lost its audit metadata: %+v", session)
			}
		} else if session.DeviceName != "Independent App" || session.Current {
			t.Errorf("unexpected App session: %+v", session)
		}
	}
	if currentCount != 1 {
		t.Fatalf("expected one current family, got %d", currentCount)
	}
	for _, cookie := range []string{"", other.RefreshToken, "unknown-cookie", web.RefreshToken} {
		list, err := s.ListSessions(ctx, web.User.ID, cookie)
		if err != nil || len(list) != 2 {
			t.Fatalf("cookie must not restrict the session list: %+v, %v", list, err)
		}
		for _, session := range list {
			if session.Current {
				t.Errorf("unavailable, foreign, or rotated cookie marked current: %+v", session)
			}
		}
	}
	if list, err := s.ListSessions(ctx, uuid.New(), app.RefreshToken); err != nil || len(list) != 0 || list == nil {
		t.Fatalf("empty owned session list must be non-nil: %+v, %v", list, err)
	}
}

func TestPostgresRefreshPreservesDeviceNameUnlessExplicitlyUpdated(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	s := NewService(pool, "a-secret-with-at-least-thirty-two-bytes", 15*time.Minute, 14*24*time.Hour)
	tokens, err := s.Register(ctx, "device-name@example.com", "Device name", "password-123", "UTC", "Web 工作台")
	if err != nil {
		t.Fatal(err)
	}
	initial, err := s.ListSessions(ctx, tokens.User.ID, tokens.RefreshToken)
	if err != nil || len(initial) != 1 {
		t.Fatalf("initial session: %+v %v", initial, err)
	}
	for _, test := range []struct{ requested, want string }{
		{"", "Web 工作台"},
		{"更新后的工作台", "更新后的工作台"},
		{"", "更新后的工作台"},
	} {
		tokens, err = s.Refresh(ctx, tokens.RefreshToken, test.requested)
		if err != nil {
			t.Fatal(err)
		}
		var persisted string
		if err = pool.QueryRow(ctx, "SELECT device_name FROM refresh_tokens WHERE user_id=$1 AND token_hash=$2", tokens.User.ID, TokenHash(tokens.RefreshToken)).Scan(&persisted); err != nil {
			t.Fatal(err)
		}
		if persisted != test.want {
			t.Fatalf("refresh with device %q persisted %q, want %q", test.requested, persisted, test.want)
		}
		sessions, err := s.ListSessions(ctx, tokens.User.ID, tokens.RefreshToken)
		if err != nil || len(sessions) != 1 || sessions[0].DeviceName != test.want || !sessions[0].Current || sessions[0].FamilyID != initial[0].FamilyID || !sessions[0].CreatedAt.Equal(initial[0].CreatedAt) {
			t.Fatalf("refresh lost session identity or device name: %+v %v", sessions, err)
		}
	}
}

func TestPostgresRevokeSessionEnforcesOwnershipAndRevokesEntireFamily(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	s := NewService(pool, "a-secret-with-at-least-thirty-two-bytes", 15*time.Minute, 14*24*time.Hour)
	owner, err := s.Register(ctx, "revoke@example.com", "Owner", "password-123", "UTC", "Web")
	if err != nil {
		t.Fatal(err)
	}
	other, err := s.Register(ctx, "other-revoke@example.com", "Other", "password-123", "UTC", "App")
	if err != nil {
		t.Fatal(err)
	}
	rotated, err := s.Refresh(ctx, owner.RefreshToken, "Web")
	if err != nil {
		t.Fatal(err)
	}
	var family uuid.UUID
	var oldRevokedAt time.Time
	if err = pool.QueryRow(ctx, "SELECT family_id,revoked_at FROM refresh_tokens WHERE token_hash=$1", TokenHash(owner.RefreshToken)).Scan(&family, &oldRevokedAt); err != nil {
		t.Fatal(err)
	}
	for _, target := range []struct{ user, family uuid.UUID }{{other.User.ID, family}, {owner.User.ID, uuid.New()}} {
		if err = s.RevokeSession(ctx, target.user, target.family); !errors.Is(err, ErrSessionNotFound) {
			t.Fatalf("unknown or unowned family must be not found: %v", err)
		}
	}
	if err = s.RevokeSession(ctx, owner.User.ID, family); err != nil {
		t.Fatal(err)
	}
	if err = s.RevokeSession(ctx, owner.User.ID, family); err != nil {
		t.Fatalf("repeated revoke must remain idempotent: %v", err)
	}
	var active int
	var preserved time.Time
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM refresh_tokens WHERE user_id=$1 AND family_id=$2 AND revoked_at IS NULL", owner.User.ID, family).Scan(&active); err != nil || active != 0 {
		t.Fatalf("family still active: %d, %v", active, err)
	}
	if err = pool.QueryRow(ctx, "SELECT revoked_at FROM refresh_tokens WHERE token_hash=$1", TokenHash(owner.RefreshToken)).Scan(&preserved); err != nil || !preserved.Equal(oldRevokedAt) {
		t.Fatalf("existing revoke audit timestamp changed: %v, %v", preserved, err)
	}
	if _, err = s.Refresh(ctx, rotated.RefreshToken, "Web"); !errors.Is(err, ErrTokenReuse) {
		t.Fatalf("remotely revoked session refreshed: %v", err)
	}
	if _, err = s.Refresh(ctx, other.RefreshToken, "App"); err != nil {
		t.Fatalf("another user's session was revoked: %v", err)
	}
	if sessions, err := s.ListSessions(ctx, owner.User.ID, rotated.RefreshToken); err != nil || len(sessions) != 0 {
		t.Fatalf("revoked family remained in audit: %+v, %v", sessions, err)
	}
}

func TestPostgresRevokeSessionWaitsForInFlightRefreshAndRevokesItsNewToken(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	s := NewService(pool, "a-secret-with-at-least-thirty-two-bytes", 15*time.Minute, 14*24*time.Hour)
	owner, err := s.Register(ctx, "revoke-race@example.com", "Owner", "password-123", "UTC", "Web")
	if err != nil {
		t.Fatal(err)
	}
	var family uuid.UUID
	if err = pool.QueryRow(ctx, "SELECT family_id FROM refresh_tokens WHERE token_hash=$1", TokenHash(owner.RefreshToken)).Scan(&family); err != nil {
		t.Fatal(err)
	}
	// Hold the same lock as Refresh while it replaces the old token.
	tx, err := pool.Begin(ctx)
	if err != nil {
		t.Fatal(err)
	}
	defer tx.Rollback(ctx)
	if _, err = tx.Exec(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", owner.User.ID); err != nil {
		t.Fatal(err)
	}
	revoked := make(chan error, 1)
	go func() { revoked <- s.RevokeSession(ctx, owner.User.ID, family) }()
	select {
	case err := <-revoked:
		t.Fatalf("remote revoke bypassed the in-flight refresh lock: %v", err)
	case <-time.After(100 * time.Millisecond):
	}
	if _, err = tx.Exec(ctx, "UPDATE refresh_tokens SET revoked_at=NOW() WHERE user_id=$1 AND token_hash=$2", owner.User.ID, TokenHash(owner.RefreshToken)); err != nil {
		t.Fatal(err)
	}
	rotated, err := s.issue(ctx, tx, owner.User, family, "Web")
	if err != nil {
		t.Fatal(err)
	}
	if err = tx.Commit(ctx); err != nil {
		t.Fatal(err)
	}
	select {
	case err = <-revoked:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("remote revoke did not finish after refresh committed")
	}
	if _, err = s.Refresh(ctx, rotated.RefreshToken, "Web"); !errors.Is(err, ErrTokenReuse) {
		t.Fatalf("in-flight refresh escaped family revocation: %v", err)
	}
}
