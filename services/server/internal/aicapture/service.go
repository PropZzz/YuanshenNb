package aicapture

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/schedule"
)

const MaxAttachmentBytes = 3 << 20

type rateBucket struct {
	tokens  float64
	updated time.Time
}
type Service struct {
	pool     *pgxpool.Pool
	provider Provider
	resolver ProviderResolver
	timeout  time.Duration
	rate     int
	mu       sync.Mutex
	buckets  map[uuid.UUID]rateBucket
}

func NewServiceWithResolver(pool *pgxpool.Pool, resolver ProviderResolver, timeout time.Duration, rate int) *Service {
	s := NewService(pool, nil, timeout, rate)
	s.resolver = resolver
	return s
}

func (s *Service) resolve(ctx context.Context, user uuid.UUID) (ResolvedProvider, error) {
	if s.resolver != nil {
		return s.resolver.Resolve(ctx, user)
	}
	source := "none"
	available := s.provider.Capabilities().Text
	if available {
		source = "system_default"
	}
	return ResolvedProvider{Provider: s.provider, ConfigSource: source, SystemDefaultAvailable: available}, nil
}

func (s *Service) CapabilitiesFor(ctx context.Context, user uuid.UUID) (api.AICaptureCapabilitiesResponse, error) {
	resolved, err := s.resolve(ctx, user)
	if err != nil {
		return api.AICaptureCapabilitiesResponse{}, err
	}
	return capabilitiesResponse(resolved), nil
}

func capabilitiesResponse(resolved ResolvedProvider) api.AICaptureCapabilitiesResponse {
	p := resolved.Provider
	if p == nil {
		p = disabledProvider{}
	}
	c := p.Capabilities()
	return api.AICaptureCapabilitiesResponse{Enabled: c.Text, Provider: p.Name(), SupportsText: c.Text, SupportsImage: c.Image, SupportsAudio: c.Audio, SupportedAudioMimeTypes: append([]string{}, c.AudioMimeTypes...), MaxAttachments: 3, MaxImageBytes: MaxAttachmentBytes, MaxAudioBytes: MaxAttachmentBytes, MaxAudioSeconds: 60, ConfigSource: resolved.ConfigSource, ActiveProfileID: resolved.ActiveProfileID, ActiveProfileName: resolved.ActiveProfileName, SystemDefaultAvailable: resolved.SystemDefaultAvailable}
}

func NewService(pool *pgxpool.Pool, provider Provider, timeout time.Duration, rate int) *Service {
	if provider == nil {
		provider = disabledProvider{}
	}
	if timeout <= 0 {
		timeout = 20 * time.Second
	}
	if rate <= 0 {
		rate = 12
	}
	return &Service{pool: pool, provider: provider, timeout: timeout, rate: rate, buckets: map[uuid.UUID]rateBucket{}}
}
func (s *Service) Capabilities() api.AICaptureCapabilitiesResponse {
	resolved, _ := s.resolve(context.Background(), uuid.Nil)
	return capabilitiesResponse(resolved)
}
func (s *Service) allow(user uuid.UUID, now time.Time) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	// Idle entries expire after a minute, bounding retention of user identifiers.
	for id, b := range s.buckets {
		if now.Sub(b.updated) > time.Minute {
			delete(s.buckets, id)
		}
	}
	bucket, ok := s.buckets[user]
	if !ok {
		bucket = rateBucket{tokens: float64(s.rate), updated: now}
	}
	bucket.tokens = min(float64(s.rate), bucket.tokens+now.Sub(bucket.updated).Minutes()*float64(s.rate))
	bucket.updated = now
	if bucket.tokens < 1 {
		s.buckets[user] = bucket
		return false
	}
	bucket.tokens--
	s.buckets[user] = bucket
	return true
}
func (s *Service) Parse(ctx context.Context, user uuid.UUID, request api.AICaptureParseRequest) (api.AICaptureParseResponse, error) {
	out := api.AICaptureParseResponse{Drafts: []api.CaptureDraft{}, Warnings: []string{}}
	if user == uuid.Nil {
		return out, ErrValidation
	}
	// A draft-only request is a deterministic review. It must also work for
	// device-only accounts and must never route edited notes to a cloud provider.
	review := strings.TrimSpace(request.Text) == "" && len(request.Attachments) == 0 && len(request.PreviousDrafts) > 0
	var provider Provider
	var caps Capabilities
	if !review {
		resolved, err := s.resolve(ctx, user)
		if err != nil {
			return out, err
		}
		provider = resolved.Provider
		if provider == nil || !provider.Capabilities().Text {
			return out, ErrDisabled
		}
		caps = provider.Capabilities()
	}
	input, loc, err := validateInput(request, caps)
	if err != nil {
		return out, err
	}
	if !s.allow(user, time.Now()) {
		return out, ErrRateLimited
	}
	if s.pool != nil {
		var userZone string
		if err = s.pool.QueryRow(ctx, "SELECT timezone FROM users WHERE id=$1", user).Scan(&userZone); err != nil {
			return out, err
		}
		if loc, err = time.LoadLocation(userZone); err != nil {
			return out, err
		}
	}
	callCtx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()
	result := ParseResult{Drafts: input.PreviousDrafts}
	if !review {
		result, err = provider.Parse(callCtx, input)
	}
	if err != nil {
		if errors.Is(callCtx.Err(), context.DeadlineExceeded) || errors.Is(err, context.DeadlineExceeded) {
			return out, ErrTimeout
		}
		return out, err
	}
	if len(result.Drafts) == 0 || len(result.Drafts) > 20 {
		return out, ErrUpstream
	}
	out.Transcript = result.Transcript
	if result.Warnings != nil {
		out.Warnings = result.Warnings
	}
	for _, raw := range result.Drafts {
		if validateDraft(raw) != nil {
			return out, ErrUpstream
		}
		draft := api.CaptureDraft{CreateScheduleItemRequest: toCreate(raw), MissingFields: append([]string{}, raw.MissingFields...), Conflicts: []api.CaptureConflict{}, SuggestedAction: "create_direct"}
		// Never authorize an overlapping write, including a previous client choice.
		draft.AllowOverlap = false
		if s.pool != nil {
			if err = s.enrich(ctx, user, loc, request.ClientNow, &draft); err != nil {
				return out, err
			}
		}
		if draft.SuggestedAction == "trigger_rescue" && draft.RescuePrefill == nil {
			out.Warnings = append(out.Warnings, fmt.Sprintf("草稿“%s”需要救援重排；请调整时长为 15–480 分钟并提供未来截止时间后重新解析。", draft.Title))
		}
		out.Drafts = append(out.Drafts, draft)
	}
	for i := range out.Drafts {
		for j := 0; j < i; j++ {
			if out.Drafts[i].StartAt.Before(out.Drafts[j].EndAt) && out.Drafts[j].StartAt.Before(out.Drafts[i].EndAt) {
				out.Warnings = append(out.Warnings, fmt.Sprintf("候选草稿“%s”与“%s”时间重叠，请分别确认。", out.Drafts[j].Title, out.Drafts[i].Title))
				if out.Drafts[i].SuggestedAction == "create_direct" {
					out.Drafts[i].SuggestedAction = "confirm_overlap"
				}
				if out.Drafts[j].SuggestedAction == "create_direct" {
					out.Drafts[j].SuggestedAction = "confirm_overlap"
				}
			}
		}
	}
	return out, nil
}
func validateInput(r api.AICaptureParseRequest, c Capabilities) (ParseInput, *time.Location, error) {
	var in ParseInput
	if utf8.RuneCountInString(r.Text) > 12000 || r.ClientNow.IsZero() || len(r.Timezone) > 100 || len(r.Attachments) > 3 || len(r.PreviousDrafts) > 20 {
		return in, nil, ErrValidation
	}
	loc, err := time.LoadLocation(r.Timezone)
	if err != nil || r.Timezone == "" || r.Timezone == "Local" {
		return in, nil, ErrValidation
	}
	if strings.TrimSpace(r.Text) == "" && len(r.Attachments) == 0 && len(r.PreviousDrafts) == 0 {
		return in, nil, ErrValidation
	}
	in = ParseInput{Text: r.Text, ClientNow: r.ClientNow.UTC(), Timezone: r.Timezone, PreviousDrafts: []RawDraft{}, Attachments: []Attachment{}}
	for _, a := range r.Attachments {
		validMIME := slices.Contains([]string{"image/jpeg", "image/png", "image/webp", "audio/mp4", "audio/m4a", "audio/mpeg", "audio/webm", "audio/ogg", "audio/wav"}, a.MimeType)
		if !validMIME || (a.Kind != "image" && a.Kind != "audio") || !strings.HasPrefix(a.MimeType, a.Kind+"/") || (a.Kind == "image" && !c.Image) || (a.Kind == "audio" && !c.Audio) {
			return in, nil, ErrValidation
		}
		if a.Kind == "audio" && !slices.Contains(c.AudioMimeTypes, a.MimeType) {
			return in, nil, ErrValidation
		}
		if len(a.DataBase64) > base64.StdEncoding.EncodedLen(MaxAttachmentBytes) {
			return in, nil, ErrPayload
		}
		data, e := base64.StdEncoding.Strict().DecodeString(a.DataBase64)
		if e != nil || len(data) == 0 {
			return in, nil, ErrValidation
		}
		if len(data) > MaxAttachmentBytes {
			return in, nil, ErrPayload
		}
		in.Attachments = append(in.Attachments, Attachment{Kind: a.Kind, MimeType: a.MimeType, Data: data})
	}
	for _, d := range r.PreviousDrafts {
		raw := RawDraft{Title: d.Title, Notes: d.Notes, Category: d.Category, CognitiveLoad: d.CognitiveLoad, Flexibility: d.Flexibility, StartAt: d.StartAt, EndAt: d.EndAt, DeadlineAt: d.DeadlineAt, ReminderMinutes: d.ReminderMinutes, Presentation: d.Presentation, MissingFields: d.MissingFields}
		if validateDraft(raw) != nil {
			return in, nil, ErrValidation
		}
		in.PreviousDrafts = append(in.PreviousDrafts, raw)
	}
	return in, loc, nil
}
func validateDraft(d RawDraft) error {
	if strings.TrimSpace(d.Title) == "" || utf8.RuneCountInString(d.Title) > 200 || len(d.Notes) > 12000 || d.StartAt.IsZero() || d.EndAt.IsZero() || !d.EndAt.After(d.StartAt) || d.EndAt.Sub(d.StartAt) > 62*24*time.Hour || d.EndAt.Sub(d.StartAt) < time.Minute {
		return ErrValidation
	}
	if !slices.Contains([]string{"deep_work", "meeting", "recovery", "routine", "urgent"}, string(d.Category)) || !slices.Contains([]string{"high", "medium", "low"}, string(d.CognitiveLoad)) || !slices.Contains([]string{"hard_locked", "flexible", "focus_shield"}, string(d.Flexibility)) {
		return ErrValidation
	}
	if d.ReminderMinutes != nil && (*d.ReminderMinutes < 0 || *d.ReminderMinutes > 525600) {
		return ErrValidation
	}
	if d.DeadlineAt != nil && d.DeadlineAt.IsZero() {
		return ErrValidation
	}
	if len(d.MissingFields) > 10 {
		return ErrValidation
	}
	for _, field := range d.MissingFields {
		if !slices.Contains([]string{"title", "notes", "category", "cognitiveLoad", "flexibility", "startAt", "endAt", "deadlineAt", "reminderMinutes", "presentation"}, field) {
			return ErrValidation
		}
	}
	if p := d.Presentation; p != nil {
		if p.AttributeTag != "" && !slices.Contains([]string{"review", "collaboration", "coding", "research", "routine", "study", "homework", "exam", "meeting", "project", "recovery"}, p.AttributeTag) {
			return ErrValidation
		}
		if utf8.RuneCountInString(p.GoalID) > 128 || utf8.RuneCountInString(p.GoalTitle) > 240 || ((strings.TrimSpace(p.GoalID) == "") != (strings.TrimSpace(p.GoalTitle) == "")) {
			return ErrValidation
		}
	}
	return nil
}
func toCreate(d RawDraft) api.CreateScheduleItemRequest {
	var deadline *time.Time
	if d.DeadlineAt != nil {
		v := d.DeadlineAt.UTC()
		deadline = &v
	}
	return api.CreateScheduleItemRequest{Title: strings.TrimSpace(d.Title), Notes: d.Notes, Category: d.Category, CognitiveLoad: d.CognitiveLoad, Flexibility: d.Flexibility, StartAt: d.StartAt.UTC(), EndAt: d.EndAt.UTC(), DeadlineAt: deadline, ReminderMinutes: d.ReminderMinutes, Presentation: d.Presentation}
}
func (s *Service) enrich(ctx context.Context, user uuid.UUID, loc *time.Location, now time.Time, d *api.CaptureDraft) error {
	items, err := schedule.List(ctx, s.pool, user, d.StartAt, d.EndAt, false)
	if err != nil {
		return err
	}
	for _, it := range items {
		hard := it.Flexibility == "hard_locked" || it.Category == "meeting"
		d.Conflicts = append(d.Conflicts, api.CaptureConflict{ItemID: it.ID, Title: it.Title, StartAt: it.StartAt.UTC(), EndAt: it.EndAt.UTC(), Flexibility: it.Flexibility, IsHardConflict: hard})
		if d.SuggestedAction != "trigger_rescue" {
			d.SuggestedAction = "confirm_overlap"
		}
		if (!hard && it.Flexibility == "flexible" && (d.Category == "urgent" || d.Flexibility == "hard_locked")) || (hard && (d.Category == "urgent" || d.Flexibility == "hard_locked")) {
			d.SuggestedAction = "trigger_rescue"
		}
	}
	if d.SuggestedAction == "trigger_rescue" {
		minutes := int(d.EndAt.Sub(d.StartAt) / time.Minute)
		deadline := d.EndAt
		if d.DeadlineAt != nil {
			deadline = *d.DeadlineAt
		}
		if minutes >= 15 && minutes <= 480 && deadline.After(now) {
			d.RescuePrefill = &api.RescueOptionsRequest{Day: d.StartAt.In(loc).Format("2006-01-02"), TriggerReason: "urgent_task", UrgentTask: &api.UrgentTaskDTO{Title: d.Title, Notes: d.Notes, DurationMinutes: minutes, CognitiveLoad: d.CognitiveLoad, DeadlineAt: deadline.UTC()}}
		}
	}
	var curve []byte
	var freshness api.DataFreshness
	err = s.pool.QueryRow(ctx, "SELECT hourly_curve,data_freshness FROM energy_snapshots WHERE user_id=$1 AND local_day=$2::date ORDER BY computed_at DESC LIMIT 1", user, d.StartAt.In(loc).Format("2006-01-02")).Scan(&curve, &freshness)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil
	}
	if err != nil {
		return err
	}
	var points []struct {
		HourStartAt time.Time      `json:"hourStartAt"`
		Score       int            `json:"score"`
		Tier        api.EnergyTier `json:"tier"`
	}
	if err = json.Unmarshal(curve, &points); err != nil {
		return err
	}
	for _, point := range points {
		if !d.StartAt.Before(point.HourStartAt) && d.StartAt.Before(point.HourStartAt.Add(time.Hour)) {
			if point.Score < 0 || point.Score > 100 || !slices.Contains([]string{"peak", "steady", "strained", "depleted"}, string(point.Tier)) {
				return fmt.Errorf("invalid stored energy curve")
			}
			d.EnergyAdvice = &api.CaptureEnergyAdvice{PredictedScore: point.Score, Tier: point.Tier, DataFreshness: freshness, Summary: fmt.Sprintf("该时段预测精力 %d/100；数据来源：%s。", point.Score, freshness)}
			break
		}
	}
	return nil
}
