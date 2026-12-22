package auth

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"errors"
	"fmt"
	"github.com/jackc/pgx/v5"
	"math/big"
	"net/mail"
	"strings"
	"time"
)

var (
	ErrCodeInvalid     = errors.New("invalid or expired verification code")
	ErrSendLimited     = errors.New("too many requests")
	ErrSendUnavailable = errors.New("mail unavailable")
)

type CodeSender func(ctx context.Context, email, code string) error

func (s *Service) registrationKey(email, code string) []byte {
	mac := hmac.New(sha256.New, []byte(s.secret))
	fmt.Fprintf(mac, "shixu/register/v1\x00%s\x00%s", email, code)
	return mac.Sum(nil)
}

func (s *Service) SendRegistrationCode(ctx context.Context, email string, send CodeSender) error {
	return s.sendCode(ctx, email, send, false)
}
func (s *Service) SendResetCode(ctx context.Context, email string, send CodeSender) error {
	return s.sendCode(ctx, email, send, true)
}
func (s *Service) sendCode(ctx context.Context, email string, send CodeSender, reset bool) error {
	email = strings.ToLower(strings.TrimSpace(email))
	addr, err := mail.ParseAddress(email)
	if err != nil || addr.Address != email || len(email) > 254 || strings.ContainsAny(email, "\r\n") {
		return ErrValidation
	}
	if send == nil {
		return ErrSendUnavailable
	}
	value, err := rand.Int(rand.Reader, big.NewInt(1000000))
	if err != nil {
		return ErrSendUnavailable
	}
	code := fmt.Sprintf("%06d", value.Int64())
	quota := s.registrationKey(email, "")
	identity := email
	if reset {
		var id string
		err = s.pool.QueryRow(ctx, "SELECT id::text FROM users WHERE email=$1", email).Scan(&id)
		if err != nil && !errors.Is(err, pgx.ErrNoRows) {
			return err
		}
		identity = "reset:" + id
	}
	key, digest := s.registrationKey(identity, ""), s.registrationKey(identity, code)
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	// Serialize only quota reservation. Never hold the lock during SMTP.
	if _, err = tx.Exec(ctx, "SELECT pg_advisory_xact_lock(470112311)"); err != nil {
		return err
	}
	if _, err = tx.Exec(ctx, "DELETE FROM registration_sends WHERE sent_at <= now()-interval '1 hour'"); err != nil {
		return err
	}
	if _, err = tx.Exec(ctx, "DELETE FROM registration_codes WHERE issued_at <= now()-interval '5 minutes'"); err != nil {
		return err
	}
	var limited bool
	err = tx.QueryRow(ctx, `SELECT count(*)>=100 OR count(*) FILTER(WHERE recipient=$1)>=5 OR
 count(*) FILTER(WHERE recipient=$1 AND sent_at > now()-interval '60 seconds')>0 FROM registration_sends`, quota).Scan(&limited)
	if err != nil {
		return err
	}
	if limited {
		return ErrSendLimited
	}
	if _, err = tx.Exec(ctx, "INSERT INTO registration_sends(recipient) VALUES($1)", quota); err != nil {
		return err
	}
	if identity == "reset:" {
		return tx.Commit(ctx)
	}
	if _, err = tx.Exec(ctx, `INSERT INTO registration_codes(recipient,digest) VALUES($1,$2)
 ON CONFLICT(recipient) DO UPDATE SET digest=excluded.digest, issued_at=excluded.issued_at, attempts=0,delivered=false`, key, digest); err != nil {
		return err
	}
	if err = tx.Commit(ctx); err != nil {
		return err
	}
	delivery, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	if send(delivery, email, code) != nil {
		return ErrSendUnavailable
	}
	result, err := s.pool.Exec(ctx, "UPDATE registration_codes SET delivered=true WHERE recipient=$1 AND digest=$2", key, digest)
	if err != nil || result.RowsAffected() != 1 {
		return ErrSendUnavailable
	}
	return nil
}

// The caller commits failed attempts, or consumes the code atomically with account creation.
func (s *Service) verifyCode(ctx context.Context, tx pgx.Tx, email, code string) error {
	key := s.registrationKey(email, "")
	var digest []byte
	err := tx.QueryRow(ctx, `SELECT digest FROM registration_codes WHERE recipient=$1 AND delivered
 AND attempts<5 AND issued_at>clock_timestamp()-interval '5 minutes' FOR UPDATE`, key).Scan(&digest)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrCodeInvalid
	}
	if err != nil {
		return err
	}
	if len(code) != 6 || !hmac.Equal(s.registrationKey(email, code), digest) {
		if _, err = tx.Exec(ctx, "UPDATE registration_codes SET attempts=attempts+1 WHERE recipient=$1", key); err != nil {
			return err
		}
		if err = tx.Commit(ctx); err != nil {
			return err
		}
		return ErrCodeInvalid
	}
	_, err = tx.Exec(ctx, "DELETE FROM registration_codes WHERE recipient=$1", key)
	return err
}
