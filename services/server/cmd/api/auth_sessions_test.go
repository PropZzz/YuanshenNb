package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresAuthSessionHTTPAuditAndRemoteRevocation(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	call := func(method, path, access, cookie string, body any, status int) *httptest.ResponseRecorder {
		t.Helper()
		var data []byte
		if body != nil {
			var err error
			data, err = json.Marshal(body)
			if err != nil {
				t.Fatal(err)
			}
		}
		req := httptest.NewRequest(method, "/api/v1"+path, bytes.NewReader(data))
		if body != nil {
			req.Header.Set("Content-Type", "application/json")
		}
		if access != "" {
			req.Header.Set("Authorization", "Bearer "+access)
		}
		if cookie != "" {
			req.AddCookie(&http.Cookie{Name: "rc_refresh_token", Value: cookie})
		}
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code != status {
			t.Fatalf("%s %s expected %d got %d: %s", method, path, status, res.Code, res.Body.String())
		}
		if status >= 400 {
			var problem api.ProblemDetail
			if err := json.Unmarshal(res.Body.Bytes(), &problem); err != nil || problem.Status != status || problem.Code == "" || !strings.HasPrefix(res.Header().Get("Content-Type"), "application/problem+json") {
				t.Fatalf("session error lost RFC 9457 contract: %s (%v)", res.Body.String(), err)
			}
		}
		return res
	}
	decodeTokens := func(res *httptest.ResponseRecorder) api.AuthTokensResponse {
		t.Helper()
		var tokens api.AuthTokensResponse
		if err := json.Unmarshal(res.Body.Bytes(), &tokens); err != nil {
			t.Fatal(err)
		}
		return tokens
	}
	web := decodeTokens(call("POST", "/auth/register", "", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: "session-http@example.com", DisplayName: "Session HTTP", Password: "password-123", Timezone: "UTC", DeviceName: "Web browser"}), 201))
	app := decodeTokens(call("POST", "/auth/login", "", "", api.LoginRequest{Email: web.User.Email, Password: "password-123", DeviceName: "Independent App"}, 200))
	other := decodeTokens(call("POST", "/auth/register", "", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: "foreign-session-http@example.com", DisplayName: "Other", Password: "password-123", Timezone: "UTC", DeviceName: "Foreign device"}), 201))
	expired := decodeTokens(call("POST", "/auth/login", "", "", api.LoginRequest{Email: web.User.Email, Password: "password-123", DeviceName: "Expired device"}, 200))
	if _, err := pool.Exec(context.Background(), "UPDATE refresh_tokens SET expires_at=NOW()-interval '1 second' WHERE user_id=$1 AND token_hash=$2", web.User.ID, auth.TokenHash(expired.RefreshToken)); err != nil {
		t.Fatal(err)
	}
	revoked := decodeTokens(call("POST", "/auth/login", "", "", api.LoginRequest{Email: web.User.Email, Password: "password-123", DeviceName: "Logged out device"}, 200))
	call("POST", "/auth/logout", revoked.AccessToken, revoked.RefreshToken, nil, 204)
	call("GET", "/auth/sessions", "", web.RefreshToken, nil, 401)
	call("DELETE", "/auth/sessions/"+uuid.NewString(), "", web.RefreshToken, nil, 401)
	var appFamily uuid.UUID
	for _, cookie := range []string{web.RefreshToken, "", other.RefreshToken} {
		res := call("GET", "/auth/sessions", web.AccessToken, cookie, nil, 200)
		var list api.AuthSessionListResponse
		if err := json.Unmarshal(res.Body.Bytes(), &list); err != nil || len(list.Items) != 2 {
			t.Fatalf("expected active Web and App sessions only: %s (%v)", res.Body.String(), err)
		}
		for _, item := range list.Items {
			if item.DeviceName != "Web browser" && item.DeviceName != "Independent App" {
				t.Fatalf("foreign or inactive session leaked: %+v", item)
			}
			if item.Current != (cookie == web.RefreshToken && item.DeviceName == "Web browser") {
				t.Fatalf("incorrect current session: %+v", item)
			}
			if item.DeviceName == "Independent App" {
				appFamily = item.FamilyID
			}
		}
		var raw struct {
			Items []map[string]any `json:"items"`
		}
		if err := json.Unmarshal(res.Body.Bytes(), &raw); err != nil {
			t.Fatal(err)
		}
		for _, item := range raw.Items {
			if len(item) != 6 {
				t.Fatalf("audit must return only the six approved metadata fields: %v", item)
			}
			for _, field := range []string{"familyId", "deviceName", "createdAt", "lastRefreshedAt", "expiresAt", "current"} {
				if _, ok := item[field]; !ok {
					t.Fatalf("missing safe field %s in %v", field, item)
				}
			}
		}
		for _, token := range []string{web.RefreshToken, app.RefreshToken, other.RefreshToken, web.AccessToken, auth.TokenHash(web.RefreshToken), auth.TokenHash(app.RefreshToken)} {
			if strings.Contains(res.Body.String(), token) {
				t.Fatal("session audit leaked credential material")
			}
		}
		if len(res.Result().Cookies()) != 0 {
			t.Fatal("session audit must not issue cookies")
		}
	}
	call("DELETE", "/auth/sessions/"+appFamily.String(), other.AccessToken, "", nil, 404)
	call("DELETE", "/auth/sessions/"+uuid.NewString(), web.AccessToken, "", nil, 404)
	call("DELETE", "/auth/sessions/not-a-uuid", web.AccessToken, "", nil, 422)
	deleted := call("DELETE", "/auth/sessions/"+appFamily.String(), web.AccessToken, web.RefreshToken, nil, 204)
	if deleted.Body.Len() != 0 || len(deleted.Result().Cookies()) != 0 {
		t.Fatal("remote revoke must return empty 204 without changing this browser's cookie")
	}
	call("POST", "/auth/refresh", "", "", api.RefreshTokenRequest{RefreshToken: app.RefreshToken}, 401)
	remaining := call("GET", "/auth/sessions", web.AccessToken, web.RefreshToken, nil, 200)
	var list api.AuthSessionListResponse
	if err := json.Unmarshal(remaining.Body.Bytes(), &list); err != nil || len(list.Items) != 1 || list.Items[0].DeviceName != "Web browser" || !list.Items[0].Current {
		t.Fatalf("revoke affected the wrong session: %s (%v)", remaining.Body.String(), err)
	}
	for _, body := range []any{nil, map[string]any{}, map[string]any{"deviceName": ""}} {
		web = decodeTokens(call("POST", "/auth/refresh", "", web.RefreshToken, body, 200))
		afterRefresh := call("GET", "/auth/sessions", web.AccessToken, web.RefreshToken, nil, 200)
		if err := json.Unmarshal(afterRefresh.Body.Bytes(), &list); err != nil || len(list.Items) != 1 || list.Items[0].DeviceName != "Web browser" || !list.Items[0].Current {
			t.Fatalf("Cookie refresh with body %#v lost the Web device name: %s (%v)", body, afterRefresh.Body.String(), err)
		}
	}
	call("POST", "/auth/refresh", "", other.RefreshToken, nil, 200)
}
