package aicapture

import (
	"context"
	"encoding/base64"
	"errors"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
)

type fakeProvider struct {
	input  ParseInput
	calls  int
	result ParseResult
	err    error
}

func TestRateLimiterConcurrentUsersAndRefill(t *testing.T) {
	s := NewService(nil, nil, time.Second, 12)
	user := uuid.New()
	now := time.Now()
	var accepted atomic.Int32
	var wg sync.WaitGroup
	for range 100 {
		wg.Add(1)
		go func() {
			defer wg.Done()
			if s.allow(user, now) {
				accepted.Add(1)
			}
		}()
	}
	wg.Wait()
	if accepted.Load() != 12 {
		t.Fatalf("concurrent token bucket granted %d", accepted.Load())
	}
	if !s.allow(uuid.New(), now) {
		t.Fatal("another user shares rate limit")
	}
	if !s.allow(user, now.Add(5*time.Second)) {
		t.Fatal("one token did not refill")
	}
	if s.allow(user, now.Add(5*time.Second)) {
		t.Fatal("extra token granted")
	}
	if !s.allow(user, now.Add(2*time.Minute)) {
		t.Fatal("idle bucket did not expire")
	}
}

func TestCandidateOverlapWarningsAndPresentationValidation(t *testing.T) {
	parsed, err := decodeModel([]byte(validModelJSON))
	if err != nil {
		t.Fatal(err)
	}
	parsed.Drafts = append(parsed.Drafts, parsed.Drafts[0])
	out, err := NewService(nil, &fakeProvider{result: parsed}, time.Second, 12).Parse(context.Background(), uuid.New(), validInput())
	if err != nil || len(out.Warnings) != 1 || out.Drafts[0].SuggestedAction != "confirm_overlap" || out.Drafts[1].SuggestedAction != "confirm_overlap" {
		t.Fatalf("candidate overlaps not flagged %+v %v", out, err)
	}
	raw := parsed.Drafts[0]
	raw.Presentation = &api.SchedulePresentation{GoalID: "foo"}
	if validateDraft(raw) == nil {
		t.Fatal("unpaired goal reference accepted")
	}
}

func (*fakeProvider) Name() string { return "gemini" }
func (*fakeProvider) Capabilities() Capabilities {
	return Capabilities{Text: true, Image: true, Audio: true, AudioMimeTypes: allAudioMimeTypes()}
}
func (p *fakeProvider) Parse(_ context.Context, in ParseInput) (ParseResult, error) {
	p.calls++
	p.input = in
	return p.result, p.err
}
func validInput() api.AICaptureParseRequest {
	return api.AICaptureParseRequest{Text: "meeting tomorrow", ClientNow: time.Date(2026, 12, 6, 0, 0, 0, 0, time.UTC), Timezone: "Asia/Shanghai"}
}
func TestServiceValidationRateAndPriorDraftIsolation(t *testing.T) {
	parsed, err := decodeModel([]byte(validModelJSON))
	if err != nil {
		t.Fatal(err)
	}
	p := &fakeProvider{result: parsed}
	svc := NewService(nil, p, time.Second, 1)
	req := validInput()
	prior := api.CaptureDraft{CreateScheduleItemRequest: toCreate(parsed.Drafts[0]), MissingFields: []string{}, Conflicts: []api.CaptureConflict{{Title: "private-forged-conflict"}}, SuggestedAction: "trigger_rescue"}
	req.PreviousDrafts = []api.CaptureDraft{prior}
	req.Text = "Review the meeting duration"
	id := uuid.New()
	out, err := svc.Parse(context.Background(), id, req)
	if err != nil || len(out.Drafts) != 1 {
		t.Fatalf("parse %v %v", out, err)
	}
	if len(p.input.PreviousDrafts) != 1 || p.input.PreviousDrafts[0].Title != "Meeting" {
		t.Fatal("editable prior draft was lost")
	}
	if strings.TrimSpace(p.input.Text) == "" {
		t.Fatal("edit instruction lost")
	}
	if strings.Contains(systemPrompt(p.input), "private-forged-conflict") {
		t.Fatal("client enrichment forwarded to model")
	}
	if out.Drafts[0].SuggestedAction != "create_direct" || out.Drafts[0].Conflicts == nil || out.Warnings == nil || out.Drafts[0].MissingFields == nil {
		t.Fatalf("invalid enrichment %+v", out)
	}
	if _, err = svc.Parse(context.Background(), id, req); !errors.Is(err, ErrRateLimited) {
		t.Fatalf("missing user rate limit %v", err)
	}
	if _, err = svc.Parse(context.Background(), uuid.New(), req); err != nil {
		t.Fatalf("different user rate limited %v", err)
	}
	for _, mutate := range []func(*api.AICaptureParseRequest){
		func(r *api.AICaptureParseRequest) { r.Timezone = "Mars/Base" },
		func(r *api.AICaptureParseRequest) { r.Text = "" },
		func(r *api.AICaptureParseRequest) {
			r.Attachments = []api.CaptureAttachment{{Kind: "image", MimeType: "image/svg+xml", DataBase64: "AA=="}}
		},
		func(r *api.AICaptureParseRequest) {
			r.Attachments = []api.CaptureAttachment{{Kind: "audio", MimeType: "image/jpeg", DataBase64: "AA=="}}
		},
		func(r *api.AICaptureParseRequest) {
			r.Attachments = []api.CaptureAttachment{{Kind: "image", MimeType: "image/jpeg", DataBase64: "%%%"}}
		},
	} {
		r := validInput()
		mutate(&r)
		if _, err = svc.Parse(context.Background(), uuid.New(), r); !errors.Is(err, ErrValidation) {
			t.Fatalf("invalid input accepted %v", err)
		}
	}
	req = validInput()
	req.Attachments = []api.CaptureAttachment{{Kind: "image", MimeType: "image/jpeg", DataBase64: base64.StdEncoding.EncodeToString(make([]byte, 3<<20+1))}}
	if _, err = svc.Parse(context.Background(), uuid.New(), req); !errors.Is(err, ErrPayload) {
		t.Fatalf("oversized attachment accepted %v", err)
	}
	disabled := NewService(nil, disabledProvider{}, time.Second, 12)
	if disabled.Capabilities().Enabled {
		t.Fatal("disabled provider enabled")
	}
	if _, err = disabled.Parse(context.Background(), uuid.New(), validInput()); !errors.Is(err, ErrDisabled) {
		t.Fatal(err)
	}
}

func TestReviewedDraftNeedsNoModel(t *testing.T) {
	parsed, err := decodeModel([]byte(validModelJSON))
	if err != nil {
		t.Fatal(err)
	}
	req := validInput()
	req.Text = ""
	original := toCreate(parsed.Drafts[0])
	original.AllowOverlap = true
	original.Notes = "keep this local"
	req.PreviousDrafts = []api.CaptureDraft{{CreateScheduleItemRequest: original, SuggestedAction: "trigger_rescue", Conflicts: []api.CaptureConflict{{Title: "stale"}}}}
	for _, provider := range []Provider{disabledProvider{}, &fakeProvider{err: ErrUpstream}} {
		s := NewService(nil, provider, time.Second, 12)
		out, err := s.Parse(t.Context(), uuid.New(), req)
		if err != nil || len(out.Drafts) != 1 {
			t.Fatalf("review used provider: %v", err)
		}
		d := out.Drafts[0]
		if d.Notes != original.Notes || !d.StartAt.Equal(original.StartAt) || d.AllowOverlap || len(d.Conflicts) != 0 || d.SuggestedAction != "create_direct" {
			t.Fatal("changed edits or trusted prior approval")
		}
		if p, ok := provider.(*fakeProvider); ok && p.calls != 0 {
			t.Fatal("sent edited fields to provider")
		}
	}
}
