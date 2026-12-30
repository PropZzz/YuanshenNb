package auth

import (
	"context"
	"errors"
	"net/mail"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
)

type User struct {
	ID                                      uuid.UUID
	Email, DisplayName, Timezone, ThemeMode string
	CreatedAt, UpdatedAt                    time.Time
}
type Tokens struct {
	AccessToken, RefreshToken string
	ExpiresInSeconds          int
	User                      User
}
type Service struct {
	pool                  *pgxpool.Pool
	secret                string
	accessTTL, refreshTTL time.Duration
}

func NewService(pool *pgxpool.Pool, secret string, accessTTL, refreshTTL time.Duration) *Service {
	return &Service{pool, secret, accessTTL, refreshTTL}
}

const userColumns = "id,email,display_name,timezone,theme_mode,created_at,updated_at"

func scanUser(row pgx.Row) (User, error) {
	var u User
	err := row.Scan(&u.ID, &u.Email, &u.DisplayName, &u.Timezone, &u.ThemeMode, &u.CreatedAt, &u.UpdatedAt)
	return u, err
}
func (s *Service) RegisterVerified(ctx context.Context, email, name, password, zone, device, code string) (Tokens, error) {
	return s.register(ctx, email, name, password, zone, device, &code)
}
func (s *Service) register(ctx context.Context, email, name, password, zone, device string, code *string) (Tokens, error) {
	email = strings.ToLower(strings.TrimSpace(email))
	name = strings.TrimSpace(name)
	if zone == "" {
		zone = "Asia/Shanghai"
	}
	address, e := mail.ParseAddress(email)
	if e != nil || address.Address != email || utf8.RuneCountInString(name) < 1 || utf8.RuneCountInString(name) > 64 || utf8.RuneCountInString(password) < 8 || utf8.RuneCountInString(password) > 128 {
		return Tokens{}, ErrValidation
	}
	if !validAccountZone(zone) {
		return Tokens{}, ErrValidation
	}
	tx, e := s.pool.Begin(ctx)
	if e != nil {
		return Tokens{}, e
	}
	defer tx.Rollback(ctx)
	if code != nil {
		if e = s.verifyCode(ctx, tx, email, *code); e != nil {
			return Tokens{}, e
		}
	}
	hash, e := HashPassword(password)
	if e != nil {
		return Tokens{}, e
	}
	user, e := scanUser(tx.QueryRow(ctx, "INSERT INTO users(email,display_name,password_hash,timezone) VALUES($1,$2,$3,$4) RETURNING "+userColumns, email, name, hash, zone))
	if e != nil {
		var pe *pgconn.PgError
		if errors.As(e, &pe) && pe.Code == "23505" {
			return Tokens{}, ErrEmailExists
		}
		return Tokens{}, e
	}
	if _, e = tx.Exec(ctx, "INSERT INTO energy_profiles(user_id) VALUES($1)", user.ID); e != nil {
		return Tokens{}, e
	}
	out, e := s.issue(ctx, tx, user, uuid.New(), device)
	if e != nil {
		return Tokens{}, e
	}
	if e = tx.Commit(ctx); e != nil {
		return Tokens{}, e
	}
	return out, nil
}
func (s *Service) Login(ctx context.Context, email, password, device string) (Tokens, error) {
	var hash string
	var id uuid.UUID
	e := s.pool.QueryRow(ctx, "SELECT id,password_hash FROM users WHERE email=$1", strings.ToLower(strings.TrimSpace(email))).Scan(&id, &hash)
	if errors.Is(e, pgx.ErrNoRows) {
		return Tokens{}, ErrCredentials
	}
	if e != nil {
		return Tokens{}, e
	}
	if !VerifyPassword(hash, password) {
		return Tokens{}, ErrCredentials
	}
	tx, e := s.pool.Begin(ctx)
	if e != nil {
		return Tokens{}, e
	}
	defer tx.Rollback(ctx)
	user, e := scanUser(tx.QueryRow(ctx, "SELECT "+userColumns+" FROM users WHERE id=$1 AND password_hash=$2 FOR UPDATE", id, hash))
	if errors.Is(e, pgx.ErrNoRows) {
		return Tokens{}, ErrCredentials
	}
	if e != nil {
		return Tokens{}, e
	}
	out, e := s.issue(ctx, tx, user, uuid.New(), device)
	if e != nil {
		return Tokens{}, e
	}
	return out, tx.Commit(ctx)
}

type executor interface {
	Exec(context.Context, string, ...any) (pgconn.CommandTag, error)
}

func (s *Service) issue(ctx context.Context, q executor, user User, family uuid.UUID, device string) (Tokens, error) {
	refresh, e := RandomToken()
	if e != nil {
		return Tokens{}, e
	}
	now := time.Now().UTC()
	_, e = q.Exec(ctx, "INSERT INTO refresh_tokens(user_id,family_id,token_hash,device_name,expires_at) VALUES($1,$2,$3,$4,$5)", user.ID, family, TokenHash(refresh), device, now.Add(s.refreshTTL))
	if e != nil {
		return Tokens{}, e
	}
	access, e := SignAccessToken(user.ID, s.secret, now, s.accessTTL)
	return Tokens{access, refresh, int(s.accessTTL.Seconds()), user}, e
}
func (s *Service) Refresh(ctx context.Context, token, device string) (Tokens, error) {
	if token == "" {
		return Tokens{}, ErrRefresh
	}
	tx, e := s.pool.Begin(ctx)
	if e != nil {
		return Tokens{}, e
	}
	defer tx.Rollback(ctx)
	// Lock the user before the token so simultaneous rotations and family revocation serialize.
	var id, family uuid.UUID
	var expires time.Time
	var revoked *time.Time
	var previousDevice string
	e = tx.QueryRow(ctx, "SELECT user_id FROM refresh_tokens WHERE token_hash=$1", TokenHash(token)).Scan(&id)
	if errors.Is(e, pgx.ErrNoRows) {
		return Tokens{}, ErrRefresh
	}
	if e != nil {
		return Tokens{}, e
	}
	if _, e = tx.Exec(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", id); e != nil {
		return Tokens{}, e
	}
	e = tx.QueryRow(ctx, "SELECT family_id,expires_at,revoked_at,device_name FROM refresh_tokens WHERE token_hash=$1 AND user_id=$2 FOR UPDATE", TokenHash(token), id).Scan(&family, &expires, &revoked, &previousDevice)
	if errors.Is(e, pgx.ErrNoRows) {
		return Tokens{}, ErrRefresh
	}
	if e != nil {
		return Tokens{}, e
	}
	if revoked != nil {
		if _, e = tx.Exec(ctx, "UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,NOW()) WHERE family_id=$1 AND user_id=$2", family, id); e != nil {
			return Tokens{}, e
		}
		if e = tx.Commit(ctx); e != nil {
			return Tokens{}, e
		}
		return Tokens{}, ErrTokenReuse
	}
	if !time.Now().Before(expires) {
		return Tokens{}, ErrRefresh
	}
	if _, e = tx.Exec(ctx, "UPDATE refresh_tokens SET revoked_at=NOW() WHERE token_hash=$1 AND user_id=$2", TokenHash(token), id); e != nil {
		return Tokens{}, e
	}
	user, e := scanUser(tx.QueryRow(ctx, "SELECT "+userColumns+" FROM users WHERE id=$1", id))
	if e != nil {
		return Tokens{}, e
	}
	if device == "" {
		device = previousDevice
	}
	out, e := s.issue(ctx, tx, user, family, device)
	if e != nil {
		return Tokens{}, e
	}
	if e = tx.Commit(ctx); e != nil {
		return Tokens{}, e
	}
	return out, nil
}
func (s *Service) Logout(ctx context.Context, id uuid.UUID, token string) error {
	_, err := s.pool.Exec(ctx, "UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,NOW()) WHERE user_id=$1 AND token_hash=$2", id, TokenHash(token))
	return err
}
func (s *Service) Me(ctx context.Context, id uuid.UUID) (User, error) {
	u, e := scanUser(s.pool.QueryRow(ctx, "SELECT "+userColumns+" FROM users WHERE id=$1", id))
	if errors.Is(e, pgx.ErrNoRows) {
		return User{}, ErrUnauthorized
	}
	return u, e
}

// LoadLocation accepts "" as UTC and "Local" as the server's timezone.
// Neither is a portable user preference.
func validAccountZone(zone string) bool {
	if zone == "" || zone == "Local" {
		return false
	}
	_, err := time.LoadLocation(zone)
	return err == nil
}

func (s *Service) Update(ctx context.Context, id uuid.UUID, name, zone, theme *string) (User, error) {
	if name != nil {
		v := strings.TrimSpace(*name)
		if utf8.RuneCountInString(v) < 1 || utf8.RuneCountInString(v) > 64 {
			return User{}, ErrValidation
		}
		name = &v
	}
	if zone != nil && !validAccountZone(*zone) {
		return User{}, ErrValidation
	}
	if theme != nil && *theme != "system" && *theme != "light" && *theme != "dark" {
		return User{}, ErrValidation
	}
	return scanUser(s.pool.QueryRow(ctx, "UPDATE users SET display_name=COALESCE($2,display_name),timezone=COALESCE($3,timezone),theme_mode=COALESCE($4,theme_mode) WHERE id=$1 RETURNING "+userColumns, id, name, zone, theme))
}

func (s *Service) ResetPassword(ctx context.Context, email, code, password string) error {
	if n := utf8.RuneCountInString(password); n < 8 || n > 128 {
		return ErrValidation
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	var id uuid.UUID
	err = tx.QueryRow(ctx, "SELECT id FROM users WHERE email=$1 FOR UPDATE", strings.ToLower(strings.TrimSpace(email))).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrCodeInvalid
	}
	if err != nil {
		return err
	}
	if err = s.verifyCode(ctx, tx, "reset:"+id.String(), code); err != nil {
		return err
	}
	hash, err := HashPassword(password)
	if err != nil {
		return err
	}
	if _, err = tx.Exec(ctx, "UPDATE users SET password_hash=$1,updated_at=now() WHERE id=$2", hash, id); err != nil {
		return err
	}
	if _, err = tx.Exec(ctx, "UPDATE refresh_tokens SET revoked_at=now() WHERE user_id=$1 AND revoked_at IS NULL", id); err != nil {
		return err
	}
	return tx.Commit(ctx)
}
