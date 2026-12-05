package review

import (
	"context"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/db"
)

func loadFocus(ctx context.Context, tx pgx.Tx, user uuid.UUID, from, to time.Time, zone string, last time.Time, out *api.ReviewFocusSummary) error {
	rows, err := tx.Query(ctx, `SELECT (started_at AT TIME ZONE $4)::date, sum(duration_seconds), count(*)
		FROM focus_sessions WHERE user_id=$1 AND started_at >= $2 AND started_at < $3
		GROUP BY 1 ORDER BY 1`, user, from, to, zone)
	if err != nil {
		return err
	}
	var totalSeconds int64
	for rows.Next() {
		var day time.Time
		var seconds int64
		var point api.ReviewFocusDailyPoint
		if err = rows.Scan(&day, &seconds, &point.SessionCount); err != nil {
			rows.Close()
			return err
		}
		point.LocalDay = db.FormatLocalDay(day)
		point.FocusMinutes = float64(seconds) / 60
		out.Daily = append(out.Daily, point)
		out.SessionCount += point.SessionCount
		totalSeconds += seconds
	}
	err = rows.Err()
	rows.Close()
	if err != nil {
		return err
	}
	out.TotalFocusMinutes = float64(totalSeconds) / 60
	rows, err = tx.Query(ctx, `SELECT goal_id,sum(duration_seconds) FROM focus_sessions WHERE user_id=$1 AND started_at >= $2 AND started_at < $3 AND goal_id IS NOT NULL GROUP BY goal_id`, user, from, to)
	if err != nil {
		return err
	}
	for rows.Next() {
		var goal uuid.UUID
		var seconds int64
		if err = rows.Scan(&goal, &seconds); err != nil {
			rows.Close()
			return err
		}
		out.MinutesByGoalID[goal.String()] = float64(seconds) / 60
	}
	err = rows.Err()
	rows.Close()
	if err != nil {
		return err
	}
	// Comparing date offsets with descending row numbers ends the streak at
	// the first missing calendar date, across both DST transitions and from.
	return tx.QueryRow(ctx, `WITH days AS (
		SELECT DISTINCT (started_at AT TIME ZONE $3)::date AS local_day
		FROM focus_sessions WHERE user_id=$1 AND started_at < $2
	), numbered AS (
		SELECT local_day,row_number() OVER (ORDER BY local_day DESC)-1 AS day_index FROM days
	) SELECT count(*) FROM numbered WHERE ($4::date-local_day)=day_index`, user, to, zone, last).Scan(&out.StreakDays)
}
