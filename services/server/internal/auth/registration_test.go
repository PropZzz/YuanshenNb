package auth

import (
	"context"
	"errors"
	"github.com/shixu-app/server/internal/testutil"
	"testing"
	"time"
)

func TestPostgresRegistrationCode(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	s := NewService(pool, "test-only-registration-secret-for-fixtures", time.Hour, time.Hour)
	var code string
	send := func(_ context.Context, email, value string) error {
		if len(value) != 6 {
			t.Fatal("length")
		}
		code = value
		return nil
	}
	register := func(email, value string) error {
		_, err := s.RegisterVerified(ctx, email, "Test", "example-123", "UTC", "test", value)
		return err
	}
	check := func(got, want error) {
		t.Helper()
		if !errors.Is(got, want) {
			t.Fatalf("got %v want %v", got, want)
		}
	}
	email := "first@example.com"
	check(s.SendRegistrationCode(ctx, email, nil), ErrSendUnavailable)
	check(s.SendRegistrationCode(ctx, email, send), nil)
	check(s.SendRegistrationCode(ctx, "FIRST@example.com", send), ErrSendLimited)
	check(register("another@example.com", code), ErrCodeInvalid)
	ch := make(chan error, 2)
	for range 2 {
		go func(c string) { ch <- register(email, c) }(code)
	}
	e1, e2 := <-ch, <-ch
	if e1 != nil {
		e1, e2 = e2, e1
	}
	check(e1, nil)
	check(e2, ErrCodeInvalid)
	check(register(email, code), ErrCodeInvalid)
	email = "wrong@example.com"
	check(s.SendRegistrationCode(ctx, email, send), nil)
	wrong := "000000"
	if code == wrong {
		wrong = "000001"
	}
	for range 5 {
		check(register(email, wrong), ErrCodeInvalid)
	}
	check(register(email, code), ErrCodeInvalid)
	email = "expired@example.com"
	check(s.SendRegistrationCode(ctx, email, send), nil)
	if _, err := pool.Exec(ctx, "UPDATE registration_codes SET issued_at=now()-interval '6 minutes'"); err != nil {
		t.Fatal(err)
	}
	check(register(email, code), ErrCodeInvalid)
	email = "failed@example.com"
	check(s.SendRegistrationCode(ctx, email, func(_ context.Context, _ string, c string) error { code = c; return errors.New("delivery failed") }), ErrSendUnavailable)
	check(register(email, code), ErrCodeInvalid)
}

func TestPostgresPasswordReset(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	s := NewService(pool, "test-only-registration-secret-for-fixtures", time.Hour, time.Hour)
	var code string
	send := func(_ context.Context, _ string, c string) error { code = c; return nil }
	check := func(err, want error) {
		t.Helper()
		if !errors.Is(err, want) {
			t.Fatalf("got %v want %v", err, want)
		}
	}
	const email = "reset@example.com"
	check(s.SendResetCode(ctx, "unknown@example.com", send), nil)
	if code != "" {
		t.Fatal("unknown recipient")
	}
	check(s.SendRegistrationCode(ctx, email, send), nil)
	check(s.ResetPassword(ctx, email, code, "new-password"), ErrCodeInvalid)
	tokens, e := s.RegisterVerified(ctx, email, "Tester", "old-password", "UTC", "test", code)
	check(e, nil)
	check(s.SendResetCode(ctx, email, send), ErrSendLimited)
	issue := func() {
		_, e := pool.Exec(ctx, "UPDATE registration_sends SET sent_at=now()-interval '2 minutes'")
		check(e, nil)
		check(s.SendResetCode(ctx, email, send), nil)
	}
	issue()
	wrong := "123456"
	if wrong == code {
		wrong = "654321"
	}
	for i := 0; i < 5; i++ {
		check(s.ResetPassword(ctx, email, wrong, "new-password"), ErrCodeInvalid)
	}
	check(s.ResetPassword(ctx, email, code, "new-password"), ErrCodeInvalid)
	issue()
	_, e = pool.Exec(ctx, "UPDATE registration_codes SET issued_at=now()-interval '6 minutes'")
	check(e, nil)
	check(s.ResetPassword(ctx, email, code, "new-password"), ErrCodeInvalid)
	issue()
	_, e = s.RegisterVerified(ctx, email, "Tester", "old-password", "UTC", "test", code)
	check(e, ErrCodeInvalid)
	check(s.ResetPassword(ctx, email, code, "short"), ErrValidation)
	check(s.ResetPassword(ctx, email, code, "new-password"), nil)
	check(s.ResetPassword(ctx, email, code, "other-password"), ErrCodeInvalid)
	_, e = s.Login(ctx, email, "old-password", "test")
	check(e, ErrCredentials)
	_, e = s.Refresh(ctx, tokens.RefreshToken, "test")
	check(e, ErrTokenReuse)
	login, e := s.Login(ctx, email, "new-password", "test")
	check(e, nil)
	if login.User.ID != tokens.User.ID {
		t.Fatal("account changed")
	}
}
