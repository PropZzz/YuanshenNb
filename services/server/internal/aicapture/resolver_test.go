package aicapture

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"
)

type testResolver struct {
	user   uuid.UUID
	result ResolvedProvider
	err    error
}

func (r *testResolver) Resolve(_ context.Context, user uuid.UUID) (ResolvedProvider, error) {
	if r.user != user {
		return ResolvedProvider{}, errors.New("wrong user")
	}
	return r.result, r.err
}

func TestCaptureDynamicProviderResolution(t *testing.T) {
	user, profile := uuid.New(), uuid.New()
	parsed, err := decodeModel([]byte(validModelJSON))
	if err != nil {
		t.Fatal(err)
	}
	resolver := &testResolver{user: user, result: ResolvedProvider{Provider: &fakeProvider{result: parsed}, ConfigSource: "user_profile", ActiveProfileID: &profile, ActiveProfileName: "My model", SystemDefaultAvailable: true}}
	service := NewServiceWithResolver(nil, resolver, time.Second, 12)
	caps, err := service.CapabilitiesFor(context.Background(), user)
	if err != nil || !caps.Enabled || caps.ConfigSource != "user_profile" || caps.ActiveProfileID == nil || *caps.ActiveProfileID != profile || caps.ActiveProfileName != "My model" || !caps.SystemDefaultAvailable {
		t.Fatalf("invalid resolved capabilities: %+v %v", caps, err)
	}
	if _, err = service.Parse(context.Background(), user, validInput()); err != nil {
		t.Fatal(err)
	}
	resolver.result = ResolvedProvider{Provider: disabledProvider{}, ConfigSource: "none"}
	if _, err = service.Parse(context.Background(), user, validInput()); !errors.Is(err, ErrDisabled) {
		t.Fatalf("resolution not refreshed: %v", err)
	}
}
