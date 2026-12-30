package auth

import (
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresAccountTimezone(t *testing.T) {
	pool := testutil.Postgres(t)
	service := NewService(pool, "test-secret-at-least-thirty-two-bytes", time.Minute, time.Hour)
	id := uuid.New()
	if _, err := pool.Exec(t.Context(), "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'test','unused')", id, id.String()+"@zone.test"); err != nil {
		t.Fatal(err)
	}
	zone := "Europe/Paris"
	if _, err := service.Update(t.Context(), id, nil, &zone, nil); err != nil {
		t.Fatal(err)
	}
	for _, invalid := range []string{"", "Local", "+08:00", "Not/AZone"} {
		if _, err := service.Update(t.Context(), id, nil, &invalid, nil); !errors.Is(err, ErrValidation) {
			t.Errorf("accepted zone %q: %v", invalid, err)
		}
	}
	var stored string
	if err := pool.QueryRow(t.Context(), "SELECT timezone FROM users WHERE id=$1", id).Scan(&stored); err != nil || stored != zone {
		t.Fatalf("stored %q: %v", stored, err)
	}
}
