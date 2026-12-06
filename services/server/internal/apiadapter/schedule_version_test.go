package apiadapter

import (
	"context"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/api"
)

func TestScheduleExpectedVersionHeaderValidation(t *testing.T) {
	for _, value := range []string{"not-a-timestamp", "2026-12-06", " 2026-12-06T01:02:03Z", "0001-01-01T00:00:00Z"} {
		if _, err := expectedScheduleVersion(value); err == nil {
			t.Errorf("accepted invalid version %q", value)
		}
	}
	expected, err := expectedScheduleVersion("2026-12-06T01:02:03.123456Z")
	if err != nil || expected == nil || expected.Nanosecond() != 123456000 {
		t.Fatalf("exact PG precision lost: %v", err)
	}
	if _, err = time.Parse(time.RFC3339Nano, expected.Format(time.RFC3339Nano)); err != nil {
		t.Fatal(err)
	}
	personal := &Personal{}
	if _, err = personal.UpdateScheduleItem(context.Background(), &api.UpdateScheduleItemInput{ExpectedUpdatedAt: "secret-malformed"}); err == nil {
		t.Fatal("invalid header reached database")
	}
	if _, err = personal.DeleteScheduleItem(context.Background(), &api.ScheduleItemIDInput{ExpectedUpdatedAt: "secret-malformed"}); err == nil {
		t.Fatal("invalid delete header reached database")
	}
}
