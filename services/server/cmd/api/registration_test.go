package main

import (
	"bytes"
	"context"
	"encoding/json"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/apiadapter"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"net/http/httptest"
	"testing"
)

func verifiedFixture(t *testing.T, pool *pgxpool.Pool, cfg config.Config, r api.RegisterRequest) api.RegisterRequest {
	t.Helper()
	s := auth.NewService(pool, cfg.JWTSecret, cfg.AccessTokenTTL, cfg.RefreshTokenTTL)
	err := s.SendRegistrationCode(context.Background(), r.Email, func(_ context.Context, _ string, code string) error { r.VerificationCode = code; return nil })
	if err != nil {
		t.Fatal(err)
	}
	return r
}

func TestPostgresCodeHTTP(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	deps := newRuntimeDeps(cfg, pool)
	adapter := deps.Handlers.Auth.(*apiadapter.Auth)
	adapter.SendMail = nil
	router := NewRouter(cfg, deps)
	call := func(path string, data map[string]string, status int) *httptest.ResponseRecorder {
		t.Helper()
		body, _ := json.Marshal(data)
		req := httptest.NewRequest("POST", "/api/v1/auth/"+path, bytes.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code != status {
			t.Fatalf("%s got %d want %d", path, res.Code, status)
		}
		return res
	}
	send := map[string]string{"email": "new@example.com"}
	call("registration-code", send, 503)
	var code string
	adapter.SendMail = func(_ context.Context, to, value string) error {
		if to != send["email"] {
			t.Fatal("recipient")
		}
		code = value
		return nil
	}
	res := call("registration-code", send, 200)
	if len(code) != 6 || bytes.Contains(res.Body.Bytes(), []byte(code)) {
		t.Fatal("response disclosure or missing delivery")
	}
	call("registration-code", send, 429)
	signup := map[string]string{"email": send["email"], "displayName": "Test", "password": "testing-only-123", "timezone": "UTC"}
	call("register", signup, 422)
	signup["verificationCode"] = "123"
	call("register", signup, 422)
	signup["verificationCode"] = code
	call("register", signup, 201)
	call("register", signup, 422)
	call("login", map[string]string{"email": send["email"], "password": signup["password"]}, 200)
	adapter.SendResetMail = adapter.SendMail
	if _, err := pool.Exec(context.Background(), "UPDATE registration_sends SET sent_at=now()-interval '2 minutes'"); err != nil {
		t.Fatal(err)
	}
	code = ""
	call("password-reset-code", send, 200)
	if len(code) != 6 {
		t.Fatal("missing reset code")
	}
	data := map[string]string{"email": send["email"], "verificationCode": code, "newPassword": "next-password"}
	call("password-reset", data, 200)
	call("password-reset", data, 422)
	call("login", map[string]string{"email": send["email"], "password": "next-password"}, 200)
}
