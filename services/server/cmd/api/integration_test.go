package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"net/http"
	"net/http/httptest"
	"regexp"
	"strings"
	"testing"
	"time"
)

func TestPostgresRuntimeAuthScheduleEnergyAndWorkspaceHTTP(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	provider := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		json.NewEncoder(w).Encode(map[string]any{"candidates": []any{map[string]any{"content": map[string]any{"parts": []any{map[string]any{"text": `{"transcript":"","drafts":[{"title":"HTTP captured draft","notes":"","category":"routine","cognitiveLoad":"low","flexibility":"flexible","startAt":"2026-12-07T09:00:00Z","endAt":"2026-12-07T09:30:00Z","deadlineAt":null,"reminderMinutes":10,"presentation":null,"missingFields":[]}],"warnings":[]}`}}}}}})
	}))
	defer provider.Close()
	cfg.AIProvider = "gemini"
	cfg.AIGeminiAPIKey = "test-only"
	cfg.AIGeminiBaseURL = provider.URL
	cfg.AIAllowPrivateURLs = true
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	successfulOperations := map[string]bool{}
	idsInPath := regexp.MustCompile(`[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}`)
	call := func(method, path, token string, body any) *httptest.ResponseRecorder {
		var data []byte
		if body != nil {
			var err error
			data, err = json.Marshal(body)
			if err != nil {
				t.Fatal(err)
			}
		}
		req := httptest.NewRequest(method, path, bytes.NewReader(data))
		if body != nil {
			req.Header.Set("Content-Type", "application/json")
		}
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code >= 200 && res.Code < 300 {
			operation := method + " " + idsInPath.ReplaceAllString(strings.SplitN(path, "?", 2)[0], "{id}")
			successfulOperations[operation] = true
		}
		return res
	}
	expect := func(res *httptest.ResponseRecorder, status int) {
		t.Helper()
		if res.Code != status {
			t.Fatalf("HTTP expected %d got %d: %s", status, res.Code, res.Body.String())
		}
	}
	id := "00000000-0000-0000-0000-000000000001"
	protected := [][2]string{{"GET", "/auth/me"}, {"PATCH", "/auth/me"}, {"POST", "/auth/logout"}, {"POST", "/auth/ws-ticket"}, {"POST", "/biometrics/samples/batch"}, {"POST", "/biometrics/replay-seed"}, {"GET", "/energy/today"}, {"GET", "/energy/profile"}, {"PUT", "/energy/profile"}, {"GET", "/schedule/items"}, {"POST", "/schedule/items"}, {"PATCH", "/schedule/items/" + id}, {"DELETE", "/schedule/items/" + id}, {"POST", "/schedule/rescue/options"}, {"POST", "/schedule/rescue/apply"}, {"POST", "/schedule/rescue/undo"}, {"GET", "/schedule/rescue/history"}, {"POST", "/workspaces"}, {"GET", "/workspaces"}, {"POST", "/workspaces/join"}, {"PATCH", "/workspaces/" + id + "/me"}, {"GET", "/workspaces/" + id + "/members"}, {"GET", "/workspaces/" + id + "/availability"}, {"POST", "/workspaces/" + id + "/meetings/recommend"}, {"POST", "/workspaces/" + id + "/meetings/confirm"}, {"GET", "/workspaces/" + id + "/meetings"}, {"POST", "/workspaces/" + id + "/meetings/" + id + "/respond"}, {"POST", "/workspaces/" + id + "/meetings/" + id + "/cancel"}}
	protected = append(protected, [2]string{"GET", "/review/summary"}, [2]string{"GET", "/goals"}, [2]string{"POST", "/goals"}, [2]string{"PATCH", "/goals/" + id}, [2]string{"DELETE", "/goals/" + id}, [2]string{"GET", "/microtasks"}, [2]string{"POST", "/microtasks"}, [2]string{"POST", "/microtasks/batch"}, [2]string{"PATCH", "/microtasks/" + id}, [2]string{"DELETE", "/microtasks/" + id}, [2]string{"GET", "/mood/entries"}, [2]string{"POST", "/mood/entries"}, [2]string{"DELETE", "/mood/entries/" + id})
	protected = append(protected, [2]string{"GET", "/auth/sessions"}, [2]string{"DELETE", "/auth/sessions/" + id})
	protected = append(protected, [2]string{"GET", "/focus/sessions"}, [2]string{"POST", "/focus/sessions"}, [2]string{"GET", "/auth/preferences"}, [2]string{"PUT", "/auth/preferences"})
	protected = append(protected, [2]string{"GET", "/schedule/capture/capabilities"}, [2]string{"POST", "/schedule/capture/parse"})
	if len(protected) != 49 {
		t.Fatalf("expected all 49 protected operations, got %d", len(protected))
	}
	for _, route := range protected {
		res := call(route[0], "/api/v1"+route[1], "", nil)
		expect(res, 401)
		if res.Result().Header.Get("Content-Type") != "application/problem+json" {
			t.Fatal("authentication rejection lost RFC 9457 content type")
		}
	}
	reviewUnauthenticated := call("GET", "/api/v1/review/summary?from=2026-11-01&to=2026-11-01", "", nil)
	expect(reviewUnauthenticated, 401)
	if reviewUnauthenticated.Header().Get("Content-Type") != "application/problem+json" {
		t.Fatal("review authentication rejection lost RFC 9457 content type")
	}
	expect(call("GET", "/api/v1/health", "", nil), 200)
	register := call("POST", "/api/v1/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: "runtime@example.com", DisplayName: "Runtime", Password: "runtime-password", Timezone: "UTC"}))
	expect(register, 201)
	var tokens api.AuthTokensResponse
	if err := json.Unmarshal(register.Body.Bytes(), &tokens); err != nil {
		t.Fatal(err)
	}
	if len(register.Result().Cookies()) != 1 || !register.Result().Cookies()[0].HttpOnly {
		t.Fatal("secure refresh cookie missing")
	}
	login := call("POST", "/api/v1/auth/login", "", api.LoginRequest{Email: "runtime@example.com", Password: "runtime-password"})
	expect(login, 200)
	if err := json.Unmarshal(login.Body.Bytes(), &tokens); err != nil {
		t.Fatal(err)
	}
	expect(call("GET", "/api/v1/auth/me", tokens.AccessToken, nil), 200)
	expect(call("GET", "/api/v1/schedule/capture/capabilities", tokens.AccessToken, nil), 200)
	expect(call("POST", api.CaptureParsePath, tokens.AccessToken, api.AICaptureParseRequest{Text: "tomorrow routine", ClientNow: time.Now().UTC(), Timezone: "UTC"}), 200)
	sessionList := call("GET", "/api/v1/auth/sessions", tokens.AccessToken, nil)
	expect(sessionList, 200)
	var sessions api.AuthSessionListResponse
	if err := json.Unmarshal(sessionList.Body.Bytes(), &sessions); err != nil || len(sessions.Items) != 2 {
		t.Fatalf("registered and logged-in session families must be listed: %s (%v)", sessionList.Body.String(), err)
	}
	expect(call("POST", "/api/v1/auth/ws-ticket", tokens.AccessToken, nil), 200)
	now := time.Now().UTC()
	start := now.Truncate(time.Hour).Add(25 * time.Hour)
	create := call("POST", "/api/v1/schedule/items", tokens.AccessToken, api.CreateScheduleItemRequest{Title: "HTTP task", Category: "deep_work", CognitiveLoad: "high", Flexibility: "flexible", StartAt: start, EndAt: start.Add(time.Hour)})
	expect(create, 201)
	var item api.ScheduleMutationResponse
	json.Unmarshal(create.Body.Bytes(), &item)
	updatedTitle := "Updated HTTP task"
	expect(call("PATCH", "/api/v1/schedule/items/"+item.Item.ID.String(), tokens.AccessToken, api.UpdateScheduleItemRequest{Title: &updatedTitle}), 200)
	expect(call("GET", "/api/v1/schedule/items?from="+start.Add(-time.Hour).Format(time.RFC3339)+"&to="+start.Add(3*time.Hour).Format(time.RFC3339), tokens.AccessToken, nil), 200)
	expect(call("GET", "/api/v1/energy/today", tokens.AccessToken, nil), 200)
	review := call("GET", "/api/v1/review/summary?from="+now.Format("2006-01-02")+"&to="+start.Format("2006-01-02"), tokens.AccessToken, nil)
	expect(review, 200)
	var reviewBody api.ReviewSummaryResponse
	if err := json.Unmarshal(review.Body.Bytes(), &reviewBody); err != nil || reviewBody.Schedule.TotalItems != 1 || reviewBody.Schedule.CompletionRate == nil || *reviewBody.Schedule.CompletionRate != 0 || reviewBody.Wearable.PrimaryWearableSource != "none" {
		t.Fatalf("review runtime did not return stored owned aggregates: %s", review.Body.String())
	}
	expect(call("GET", "/api/v1/energy/profile", tokens.AccessToken, nil), 200)
	sample := api.BiometricSampleDTO{SourceType: "replay_demo", MetricType: "hrv_rmssd", RecordedAt: now.Add(-time.Minute), NumericValue: 55, Unit: "ms", ExternalID: "http-sample"}
	invalid := sample
	invalid.NumericValue = 400
	invalid.ExternalID = "http-invalid-sample"
	badBatch := call("POST", "/api/v1/biometrics/samples/batch", tokens.AccessToken, api.BiometricBatchRequest{Samples: []api.BiometricSampleDTO{sample, invalid}})
	expect(badBatch, 422)
	var invalidProblem api.ProblemDetail
	if err := json.Unmarshal(badBatch.Body.Bytes(), &invalidProblem); err != nil || invalidProblem.Code != api.ErrInvalidBiometricSample || len(invalidProblem.Errors) != 1 || invalidProblem.Errors[0].Location != "body.samples[1].numericValue" {
		t.Fatalf("invalid batch must identify the offending queue sample: %s", badBatch.Body.String())
	}
	expect(call("POST", "/api/v1/biometrics/samples/batch", tokens.AccessToken, api.BiometricBatchRequest{Samples: []api.BiometricSampleDTO{sample}}), 200)
	replay := call("POST", "/api/v1/biometrics/replay-seed", tokens.AccessToken, api.ReplaySeedRequest{Scenario: "well_rested"})
	expect(replay, 200)
	var replayBody api.ReplaySeedResponse
	json.Unmarshal(replay.Body.Bytes(), &replayBody)
	if replayBody.LatestEnergy.DataFreshness != "replay_demo" {
		t.Fatal("replay not honestly labelled")
	}
	team := call("POST", "/api/v1/workspaces", tokens.AccessToken, api.CreateWorkspaceRequest{Name: "HTTP team"})
	expect(team, 201)
	var workspace api.WorkspaceDTO
	json.Unmarshal(team.Body.Bytes(), &workspace)
	invitee := call("POST", "/api/v1/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: "invitee@example.com", DisplayName: "Invitee", Password: "runtime-password", Timezone: "Asia/Shanghai"}))
	expect(invitee, 201)
	var inviteeTokens api.AuthTokensResponse
	if err := json.Unmarshal(invitee.Body.Bytes(), &inviteeTokens); err != nil {
		t.Fatal(err)
	}
	expect(call("POST", "/api/v1/workspaces/join", inviteeTokens.AccessToken, api.JoinWorkspaceRequest{InviteCode: workspace.InviteCode}), 200)
	expect(call("GET", "/api/v1/workspaces", tokens.AccessToken, nil), 200)
	expect(call("GET", fmt.Sprintf("/api/v1/workspaces/%s/members", workspace.ID), tokens.AccessToken, nil), 200)
	teamPath := fmt.Sprintf("/api/v1/workspaces/%s", workspace.ID)
	for _, res := range []*httptest.ResponseRecorder{
		call("GET", teamPath+"/availability?from="+start.Format(time.RFC3339)+"&to="+start.Add(15*24*time.Hour).Format(time.RFC3339), tokens.AccessToken, nil),
		call("POST", teamPath+"/meetings/recommend", tokens.AccessToken, api.RecommendMeetingRequest{Title: "Too far", DurationMinutes: 30, CognitiveLoad: "medium", ParticipantIDs: []uuid.UUID{tokens.User.ID}, SearchFrom: start, SearchTo: start.Add(15 * 24 * time.Hour)}),
	} {
		expect(res, 422)
		var rangeProblem api.ProblemDetail
		if err := json.Unmarshal(res.Body.Bytes(), &rangeProblem); err != nil || rangeProblem.Code != api.ErrRangeTooLarge {
			t.Fatalf("team range over 14 days must return RANGE_TOO_LARGE: %s", res.Body.String())
		}
	}
	expect(call("PATCH", teamPath+"/me", tokens.AccessToken, api.UpdateWorkspaceMemberConfigRequest{PrivacyLevel: "busy_only"}), 200)
	expect(call("GET", teamPath+"/availability?from="+start.Add(-time.Hour).Format(time.RFC3339)+"&to="+start.Add(3*time.Hour).Format(time.RFC3339), tokens.AccessToken, nil), 200)
	expect(call("POST", teamPath+"/meetings/recommend", tokens.AccessToken, api.RecommendMeetingRequest{Title: "HTTP meeting", DurationMinutes: 30, CognitiveLoad: "medium", ParticipantIDs: []uuid.UUID{tokens.User.ID, tokens.User.ID}, OptionalIDs: []uuid.UUID{tokens.User.ID}, SearchFrom: start, SearchTo: start.Add(6 * time.Hour)}), 200)
	meeting := call("POST", teamPath+"/meetings/confirm", tokens.AccessToken, api.ConfirmMeetingRequest{Title: "HTTP meeting", CognitiveLoad: "medium", ParticipantIDs: []uuid.UUID{tokens.User.ID}, StartAt: start.Add(3 * time.Hour), EndAt: start.Add(4 * time.Hour)})
	expect(meeting, 201)
	var confirmed api.ConfirmMeetingResponse
	json.Unmarshal(meeting.Body.Bytes(), &confirmed)
	expect(call("GET", teamPath+"/meetings", tokens.AccessToken, nil), 200)
	proposalPath := teamPath + "/meetings/" + confirmed.Proposal.ID.String()
	expect(call("POST", proposalPath+"/respond", tokens.AccessToken, api.RespondMeetingRequest{ResponseStatus: "declined"}), 200)
	expect(call("POST", proposalPath+"/cancel", tokens.AccessToken, nil), 200)
	day := now.Format("2006-01-02")
	urgent := &api.UrgentTaskDTO{Title: "HTTP rescue", DurationMinutes: 30, CognitiveLoad: "high", DeadlineAt: now.Add(30 * time.Hour)}
	preview := call("POST", "/api/v1/schedule/rescue/options", tokens.AccessToken, api.RescueOptionsRequest{Day: day, TriggerReason: "urgent_task", UrgentTask: urgent})
	expect(preview, 200)
	var options api.RescueOptionsResponse
	json.Unmarshal(preview.Body.Bytes(), &options)
	var chosen *api.RescueOptionPlan
	for i := range options.Options {
		if options.Options[i].Feasible {
			chosen = &options.Options[i]
			break
		}
	}
	if chosen == nil {
		t.Fatal("unconstrained rescue did not provide a feasible option")
	}
	applied := call("POST", "/api/v1/schedule/rescue/apply", tokens.AccessToken, api.RescueApplyRequest{Day: day, TriggerReason: "urgent_task", UrgentTask: urgent, Strategy: chosen.Strategy, BaselineVersion: options.BaselineVersion, ExpectedOptionHash: chosen.OptionHash})
	expect(applied, 200)
	var apply api.RescueApplyResponse
	json.Unmarshal(applied.Body.Bytes(), &apply)
	expect(call("POST", "/api/v1/schedule/rescue/undo", tokens.AccessToken, api.RescueUndoRequest{SnapshotID: apply.SnapshotID}), 200)
	expect(call("GET", "/api/v1/schedule/rescue/history", tokens.AccessToken, nil), 200)
	newName := "Updated runtime"
	expect(call("PATCH", "/api/v1/auth/me", tokens.AccessToken, api.UpdateMeRequest{DisplayName: &newName}), 200)
	expect(call("PUT", "/api/v1/energy/profile", tokens.AccessToken, api.UpdateEnergyProfileRequest{WorkStartMinute: 540, WorkEndMinute: 1080, Chronotype: "balanced", PreferredFocusWindows: []api.DailyMinuteWindow{}, MinRecoveryBufferMin: 15}), 200)
	expect(call("DELETE", "/api/v1/schedule/items/"+item.Item.ID.String(), tokens.AccessToken, nil), 204)
	refreshed := call("POST", "/api/v1/auth/refresh", "", api.RefreshTokenRequest{RefreshToken: tokens.RefreshToken})
	expect(refreshed, 200)
	if err := json.Unmarshal(refreshed.Body.Bytes(), &tokens); err != nil {
		t.Fatal(err)
	}
	goalCreated := call("POST", "/api/v1/goals", tokens.AccessToken, map[string]any{"title": "HTTP goal"})
	expect(goalCreated, 201)
	var goal api.GoalDTO
	if err := json.Unmarshal(goalCreated.Body.Bytes(), &goal); err != nil {
		t.Fatal(err)
	}
	expect(call("GET", "/api/v1/goals", tokens.AccessToken, nil), 200)
	expect(call("PATCH", "/api/v1/goals/"+goal.ID.String(), tokens.AccessToken, map[string]any{"priority": "P0"}), 200)
	taskCreated := call("POST", "/api/v1/microtasks", tokens.AccessToken, map[string]any{"title": "HTTP microtask", "goalId": goal.ID.String()})
	expect(taskCreated, 201)
	var task api.MicrotaskDTO
	if err := json.Unmarshal(taskCreated.Body.Bytes(), &task); err != nil {
		t.Fatal(err)
	}
	expect(call("POST", "/api/v1/microtasks/batch", tokens.AccessToken, map[string]any{"items": []any{map[string]any{"title": "HTTP batch"}}}), 201)
	expect(call("GET", "/api/v1/microtasks", tokens.AccessToken, nil), 200)
	expect(call("PATCH", "/api/v1/microtasks/"+task.ID.String(), tokens.AccessToken, map[string]any{"completed": true}), 200)
	expect(call("DELETE", "/api/v1/microtasks/"+task.ID.String(), tokens.AccessToken, nil), 204)
	expect(call("DELETE", "/api/v1/goals/"+goal.ID.String(), tokens.AccessToken, nil), 204)
	moodCreated := call("POST", "/api/v1/mood/entries", tokens.AccessToken, map[string]any{"emotion": "Serene"})
	expect(moodCreated, 201)
	var mood api.MoodEntryDTO
	if err := json.Unmarshal(moodCreated.Body.Bytes(), &mood); err != nil {
		t.Fatal(err)
	}
	expect(call("GET", "/api/v1/mood/entries", tokens.AccessToken, nil), 200)
	expect(call("DELETE", "/api/v1/mood/entries/"+mood.ID.String(), tokens.AccessToken, nil), 204)
	expect(call("GET", "/api/v1/auth/preferences", tokens.AccessToken, nil), 200)
	expect(call("PUT", "/api/v1/auth/preferences", tokens.AccessToken, api.UpdateUserPreferencesRequest{AutoStartScheduledFocus: true, FocusLeadNoticeMinutes: 5, DefaultFocusMinutes: 25, ShortBreakMinutes: 5, LongBreakMinutes: 15, LongBreakInterval: 4}), 200)
	focusStart := time.Now().UTC().Add(-time.Minute)
	expect(call("POST", "/api/v1/focus/sessions", tokens.AccessToken, api.RecordFocusSessionRequest{Title: "HTTP measured focus", Mode: "flow", StartedAt: focusStart, EndedAt: focusStart.Add(time.Minute), DurationSeconds: 60}), 201)
	expect(call("GET", "/api/v1/focus/sessions", tokens.AccessToken, nil), 200)
	expect(call("DELETE", "/api/v1/auth/sessions/"+sessions.Items[0].FamilyID.String(), tokens.AccessToken, nil), 204)
	expect(call("POST", "/api/v1/auth/logout", tokens.AccessToken, api.LogoutRequest{RefreshToken: tokens.RefreshToken}), 204)
	if len(successfulOperations) != 53 {
		t.Fatalf("expected successful database-backed coverage of all 53 HTTP operations; got %d: %v", len(successfulOperations), successfulOperations)
	}
}
