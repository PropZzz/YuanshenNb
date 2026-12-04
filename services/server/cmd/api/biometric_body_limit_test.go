package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresBiometricBatchAcceptsUpToTwoMiBRequestBody(t *testing.T) {
	pool := testutil.Postgres(t)
	user := uuid.New()
	if _, err := pool.Exec(context.Background(), "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'App','hash','UTC');", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	if _, err := pool.Exec(context.Background(), "INSERT INTO energy_profiles(user_id) VALUES($1)", user); err != nil {
		t.Fatal(err)
	}
	cfg := config.Load()
	cfg.MaxRequestBodyBytes = 2 << 20
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	token, err := auth.SignAccessToken(user, cfg.JWTSecret, time.Now(), time.Hour)
	if err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct {
		name    string
		padding int
		status  int
	}{
		{"valid body larger than Huma default 1 MiB", (1 << 20) + 4096, 200},
		{"body exceeds documented 2 MiB limit", (2 << 20) + 4096, 413},
	} {
		t.Run(tc.name, func(t *testing.T) {
			body, err := json.Marshal(api.BiometricBatchRequest{Samples: []api.BiometricSampleDTO{{
				SourceType: api.SourceHealthConnect, MetricType: api.MetricHeartRate,
				RecordedAt: time.Now().UTC().Add(-time.Minute), NumericValue: 65, Unit: "bpm", ExternalID: uuid.NewString(),
				Metadata: map[string]any{"deviceNote": strings.Repeat("a", tc.padding)},
			}}})
			if err != nil {
				t.Fatal(err)
			}
			req := httptest.NewRequest(http.MethodPost, "/api/v1/biometrics/samples/batch", bytes.NewReader(body))
			req.Header.Set("Content-Type", "application/json")
			req.Header.Set("Authorization", "Bearer "+token)
			res := httptest.NewRecorder()
			router.ServeHTTP(res, req)
			if res.Code != tc.status {
				t.Fatalf("body size %d must return %d, got %d: %s", len(body), tc.status, res.Code, res.Body.String())
			}
			if tc.status == 200 {
				var batch api.BiometricBatchResponse
				if err := json.Unmarshal(res.Body.Bytes(), &batch); err != nil || batch.AcceptedCount != 1 || batch.LatestEnergy.DataFreshness != api.FreshnessLiveWearable {
					t.Fatalf("accepted App batch must persist and recompute real-source energy: %s", res.Body.String())
				}
			} else if res.Header().Get("Content-Type") != "application/problem+json" {
				t.Fatalf("oversized body must use RFC 9457: %s", res.Body.String())
			}
		})
	}
}
