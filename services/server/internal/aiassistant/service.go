// Package aiassistant owns user-scoped conversation history and read-only AI tools.
package aiassistant

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/biometrics"
	"github.com/shixu-app/server/internal/engine"
	"github.com/shixu-app/server/internal/planning"
	"github.com/shixu-app/server/internal/review"
	"github.com/shixu-app/server/internal/schedule"
	"github.com/shixu-app/server/internal/workspace"
	"slices"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

var (
	ErrNotFound   = errors.New("assistant resource not found")
	ErrValidation = errors.New("invalid assistant input")
	ErrConflict   = errors.New("proposal already finalized")
)

type assistantBucket struct {
	tokens float64
	at     time.Time
}
type Service struct {
	publisher EventPublisher
	pool      *pgxpool.Pool
	resolver  aicapture.ProviderResolver
	timeout   time.Duration
	rate      int
	calendar  *schedule.Service
	rescue    *schedule.RescueService
	bio       *biometrics.Service
	team      *workspace.Service
	planning  *planning.Service
	decompose *planning.DecomposeService
	review    *review.Service
	mu        sync.Mutex
	buckets   map[uuid.UUID]assistantBucket
}

func NewService(pool *pgxpool.Pool, resolver aicapture.ProviderResolver, timeout time.Duration, rate int) *Service {
	if timeout <= 0 {
		timeout = 20 * time.Second
	}
	if rate <= 0 {
		rate = 12
	}
	energy := engine.NewEnergyEngine()
	bio := biometrics.NewService(pool, energy)
	planningSvc := planning.NewService(pool)
	decomposeSvc := planning.NewDecomposeService(pool, planningSvc, energy, engine.NewGoalPlannerEngine(), biometrics.LoadInput, resolver, timeout)
	rescueSvc := schedule.NewRescueService(pool, energy, engine.NewRescueEngine(), biometrics.LoadInput).WithAdvisor(NewRescueAdvisor(pool, resolver, timeout))
	return &Service{pool: pool, resolver: resolver, timeout: timeout, rate: rate, calendar: schedule.NewService(pool), rescue: rescueSvc, bio: bio, team: workspace.NewService(pool, engine.NewTeamPlannerEngine(), bio), planning: planningSvc, decompose: decomposeSvc, review: review.NewService(pool), buckets: map[uuid.UUID]assistantBucket{}}
}
func (s *Service) allow(user uuid.UUID) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now()
	for id, b := range s.buckets {
		if now.Sub(b.at) > time.Minute {
			delete(s.buckets, id)
		}
	}
	b, ok := s.buckets[user]
	if !ok {
		b = assistantBucket{tokens: float64(s.rate), at: now}
	}
	b.tokens = min(float64(s.rate), b.tokens+now.Sub(b.at).Minutes()*float64(s.rate))
	b.at = now
	allowed := b.tokens >= 1
	if allowed {
		b.tokens--
	}
	s.buckets[user] = b
	return allowed
}
func scanSession(row pgx.Row) (api.AssistantSessionDTO, error) {
	var out api.AssistantSessionDTO
	err := row.Scan(&out.ID, &out.Title, &out.CreatedAt, &out.UpdatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		err = ErrNotFound
	}
	return out, err
}
func (s *Service) Sessions(ctx context.Context, user uuid.UUID) ([]api.AssistantSessionDTO, error) {
	rows, e := s.pool.Query(ctx, "SELECT id,title,created_at,updated_at FROM ai_assistant_sessions WHERE user_id=$1 ORDER BY updated_at DESC,id DESC LIMIT 100", user)
	if e != nil {
		return nil, e
	}
	defer rows.Close()
	out := []api.AssistantSessionDTO{}
	for rows.Next() {
		v, e := scanSession(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, v)
	}
	return out, rows.Err()
}
func (s *Service) CreateSession(ctx context.Context, user uuid.UUID, title string) (api.AssistantSessionDTO, error) {
	title = strings.TrimSpace(title)
	if title == "" {
		title = "新对话"
	}
	if user == uuid.Nil || utf8.RuneCountInString(title) > 100 {
		return api.AssistantSessionDTO{}, ErrValidation
	}
	out, err := scanSession(s.pool.QueryRow(ctx, "INSERT INTO ai_assistant_sessions(user_id,title) VALUES($1,$2) RETURNING id,title,created_at,updated_at", user, title))
	if err == nil {
		publishAssistant(s.publisher, user, "sessions", nil)
	}
	return out, err
}
func (s *Service) DeleteSession(ctx context.Context, user, id uuid.UUID) error {
	tag, e := s.pool.Exec(ctx, "DELETE FROM ai_assistant_sessions WHERE id=$1 AND user_id=$2", id, user)
	if e != nil {
		return e
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	publishAssistant(s.publisher, user, "sessions", nil)
	return nil
}
func (s *Service) owns(ctx context.Context, user, id uuid.UUID) error {
	var found bool
	if e := s.pool.QueryRow(ctx, "SELECT EXISTS(SELECT 1 FROM ai_assistant_sessions WHERE id=$1 AND user_id=$2)", id, user).Scan(&found); e != nil {
		return e
	}
	if !found {
		return ErrNotFound
	}
	return nil
}

const messageColumns = "id,session_id,role,content,transcript,attachments_meta,tool_traces,action_proposals,created_at"

func scanMessage(row pgx.Row) (api.AssistantMessageDTO, error) {
	var m api.AssistantMessageDTO
	var attachments, traces, proposals []byte
	err := row.Scan(&m.ID, &m.SessionID, &m.Role, &m.Content, &m.Transcript, &attachments, &traces, &proposals, &m.CreatedAt)
	if err != nil {
		return m, err
	}
	for _, v := range []struct {
		raw []byte
		dst any
	}{{attachments, &m.AttachmentsMeta}, {traces, &m.ToolTraces}, {proposals, &m.ActionProposals}} {
		if err = json.Unmarshal(v.raw, v.dst); err != nil {
			return m, err
		}
	}
	return m, nil
}
func (s *Service) Messages(ctx context.Context, user, id uuid.UUID) ([]api.AssistantMessageDTO, error) {
	if e := s.owns(ctx, user, id); e != nil {
		return nil, e
	}
	rows, e := s.pool.Query(ctx, "SELECT "+messageColumns+" FROM ai_assistant_messages WHERE session_id=$1 AND user_id=$2 ORDER BY created_at,id", id, user)
	if e != nil {
		return nil, e
	}
	defer rows.Close()
	out := []api.AssistantMessageDTO{}
	for rows.Next() {
		m, e := scanMessage(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, m)
	}
	return out, rows.Err()
}
func validateMessage(in api.AssistantSendMessageRequest, c aicapture.Capabilities) ([]api.AssistantAttachmentMeta, error) {
	if hint := in.UIContext; hint != nil {
		if utf8.RuneCountInString(hint.ActiveRoute) > 100 || utf8.RuneCountInString(hint.SelectedItemTitle) > 200 {
			return nil, ErrValidation
		}
		if hint.FocusedDay != "" {
			if _, err := time.Parse("2006-01-02", hint.FocusedDay); err != nil {
				return nil, ErrValidation
			}
		}
	}
	if utf8.RuneCountInString(in.Text) > 12000 || in.ClientNow.IsZero() || len(in.Timezone) > 100 || in.Timezone == "" || in.Timezone == "Local" || len(in.Attachments) > 3 || (strings.TrimSpace(in.Text) == "" && len(in.Attachments) == 0) {
		return nil, ErrValidation
	}
	if _, e := time.LoadLocation(in.Timezone); e != nil {
		return nil, ErrValidation
	}
	meta := []api.AssistantAttachmentMeta{}
	total := 0
	for _, a := range in.Attachments {
		if (a.Kind != "image" && a.Kind != "audio") || !strings.HasPrefix(a.MimeType, a.Kind+"/") || (a.Kind == "image" && (!c.Image || !slices.Contains([]string{"image/jpeg", "image/png", "image/webp"}, a.MimeType))) || (a.Kind == "audio" && (!c.Audio || !slices.Contains(c.AudioMimeTypes, a.MimeType))) {
			return nil, ErrValidation
		}
		if len(a.DataBase64) > base64.StdEncoding.EncodedLen(aicapture.MaxAttachmentBytes) {
			return nil, aicapture.ErrPayload
		}
		data, e := base64.StdEncoding.Strict().DecodeString(a.DataBase64)
		if e != nil || len(data) == 0 {
			return nil, ErrValidation
		}
		if len(data) > aicapture.MaxAttachmentBytes {
			return nil, aicapture.ErrPayload
		}
		total += len(a.DataBase64)
		if total+len(in.Text) > 6<<20 {
			return nil, aicapture.ErrPayload
		}
		meta = append(meta, api.AssistantAttachmentMeta{Kind: a.Kind, MimeType: a.MimeType, SizeBytes: len(data)})
	}
	return meta, nil
}
func (s *Service) Send(ctx context.Context, user, id uuid.UUID, in api.AssistantSendMessageRequest) (api.AssistantSendMessageResponse, error) {
	return s.send(ctx, user, id, in, nil)
}

// StreamMessage uses the same validation, ownership, session serialization and
// final atomic transaction as Send. No streamed content is stored before success.
func (s *Service) StreamMessage(ctx context.Context, user, id uuid.UUID, in api.AssistantSendMessageRequest, emit func(api.AssistantStreamEvent) error) error {
	if emit == nil {
		return ErrValidation
	}
	out, err := s.send(ctx, user, id, in, emit)
	if err != nil {
		return err
	}
	return emitAssistant(ctx, emit, "done", api.AssistantStreamPayload{Response: &out})
}

func (s *Service) send(ctx context.Context, user, id uuid.UUID, in api.AssistantSendMessageRequest, emit func(api.AssistantStreamEvent) error) (api.AssistantSendMessageResponse, error) {
	var out api.AssistantSendMessageResponse
	if user == uuid.Nil {
		return out, ErrValidation
	}
	if e := s.owns(ctx, user, id); e != nil {
		return out, e
	}
	if !s.allow(user) {
		return out, aicapture.ErrRateLimited
	}
	if s.resolver == nil {
		return out, aicapture.ErrDisabled
	}
	callCtx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()
	resolved, e := s.resolver.Resolve(callCtx, user)
	if e != nil {
		return out, e
	}
	if resolved.Provider == nil || !resolved.Provider.Capabilities().Text {
		return out, aicapture.ErrDisabled
	}
	meta, e := validateMessage(in, resolved.Provider.Capabilities())
	if e != nil {
		return out, e
	}
	// A dedicated connection holds a session advisory lock. No SQL transaction is
	// kept open during ASR, model requests or tool execution. PostgreSQL releases
	// the lock if the process/connection dies, including across API instances.
	conn, e := s.lockSession(callCtx, id)
	if e != nil {
		return out, e
	}
	defer func() {
		cleanup, done := context.WithTimeout(context.Background(), 2*time.Second)
		defer done()
		conn.Exec(cleanup, "SELECT pg_advisory_unlock(hashtextextended($1,912706))", id.String())
		conn.Close(cleanup)
	}()
	history, e := s.Messages(callCtx, user, id)
	if e != nil {
		return out, e
	}
	preferences, e := s.Preferences(callCtx, user)
	if e != nil {
		return out, e
	}
	result, e := runAgentStreamWithHabits(callCtx, resolved, history, in, newDomainTools(s, user, in.ClientNow, in.Timezone), emit, preferences.SchedulingHabits)
	if e != nil {
		return out, normalizeAgentError(callCtx, e)
	}
	// Persist both sides together after success, only metadata for media.
	if e := callCtx.Err(); e != nil {
		return out, normalizeAgentError(callCtx, e)
	}
	tx, e := s.pool.Begin(callCtx)
	if e != nil {
		return out, e
	}
	defer tx.Rollback(context.Background())
	now := time.Now().UTC()
	um := api.AssistantMessageDTO{ID: uuid.New(), SessionID: id, Role: "user", Content: strings.TrimSpace(in.Text), Transcript: result.Transcript, AttachmentsMeta: meta, ToolTraces: []api.AssistantToolTrace{}, ActionProposals: []api.AssistantActionProposal{}, CreatedAt: now}
	am := api.AssistantMessageDTO{ID: uuid.New(), SessionID: id, Role: "assistant", Content: result.Content, AttachmentsMeta: []api.AssistantAttachmentMeta{}, ToolTraces: result.ToolTraces, ActionProposals: result.Proposals, CreatedAt: now.Add(time.Microsecond)}
	for _, m := range []api.AssistantMessageDTO{um, am} {
		a, _ := json.Marshal(m.AttachmentsMeta)
		t, _ := json.Marshal(m.ToolTraces)
		p, _ := json.Marshal(m.ActionProposals)
		_, e = tx.Exec(callCtx, "INSERT INTO ai_assistant_messages(id,session_id,user_id,role,content,transcript,attachments_meta,tool_traces,action_proposals,created_at) SELECT $1,$2,$3,$4,$5,$6,$7,$8,$9,$10 WHERE EXISTS(SELECT 1 FROM ai_assistant_sessions WHERE id=$2 AND user_id=$3)", m.ID, id, user, m.Role, m.Content, m.Transcript, a, t, p, m.CreatedAt)
		if e != nil {
			return out, e
		}
	}
	title := strings.TrimSpace(in.Text)
	if title == "" {
		title = strings.TrimSpace(result.Transcript)
	}
	if title == "" {
		title = "多模态对话"
	}
	runes := []rune(title)
	if len(runes) > 36 {
		title = string(runes[:36])
	}
	tag, e := tx.Exec(callCtx, "UPDATE ai_assistant_sessions SET title=CASE WHEN title='新对话' THEN $3 ELSE title END,updated_at=now() WHERE id=$1 AND user_id=$2", id, user, title)
	if e != nil {
		return out, e
	}
	if tag.RowsAffected() == 0 {
		return out, ErrNotFound
	}
	if e := callCtx.Err(); e != nil {
		return out, normalizeAgentError(callCtx, e)
	}
	if e = tx.Commit(callCtx); e != nil {
		return out, e
	}
	out = api.AssistantSendMessageResponse{UserMessage: um, AssistantMessage: am, ToolTraces: result.ToolTraces, ActionProposals: result.Proposals}
	publishAssistant(s.publisher, user, "messages", &id)
	return out, nil
}

func (s *Service) lockSession(ctx context.Context, id uuid.UUID) (*pgx.Conn, error) {
	// This connection is outside the business pool: even a one-connection pool
	// remains available to history, tools and the final short write transaction.
	conn, err := pgx.ConnectConfig(ctx, s.pool.Config().ConnConfig.Copy())
	if err != nil {
		return nil, normalizeAgentError(ctx, err)
	}
	if _, err = conn.Exec(ctx, "SELECT pg_advisory_lock(hashtextextended($1,912706))", id.String()); err != nil {
		cleanup, cancel := context.WithTimeout(context.Background(), time.Second)
		defer cancel()
		conn.Close(cleanup)
		return nil, normalizeAgentError(ctx, err)
	}
	return conn, nil
}
func normalizeAgentError(ctx context.Context, e error) error {
	if errors.Is(ctx.Err(), context.DeadlineExceeded) {
		return aicapture.ErrTimeout
	}
	return e
}
func (s *Service) UpdateProposal(ctx context.Context, user, session, message, proposal uuid.UUID, in api.AssistantUpdateProposalRequest) (api.AssistantActionProposal, error) {
	var out api.AssistantActionProposal
	if (in.Status != "applied" && in.Status != "dismissed" && in.Status != "reverted") || (in.Status == "dismissed" && in.AppliedResourceID != nil) {
		return out, ErrValidation
	}
	tx, e := s.pool.Begin(ctx)
	if e != nil {
		return out, e
	}
	defer tx.Rollback(ctx)
	var raw []byte
	e = tx.QueryRow(ctx, "SELECT action_proposals FROM ai_assistant_messages WHERE id=$1 AND session_id=$2 AND user_id=$3 AND role='assistant' AND EXISTS(SELECT 1 FROM ai_assistant_sessions WHERE id=$2 AND user_id=$3) FOR UPDATE", message, session, user).Scan(&raw)
	if errors.Is(e, pgx.ErrNoRows) {
		return out, ErrNotFound
	}
	if e != nil {
		return out, e
	}
	var proposals []api.AssistantActionProposal
	if e = json.Unmarshal(raw, &proposals); e != nil {
		return out, e
	}
	found := -1
	for i, p := range proposals {
		if p.ID == proposal {
			found = i
			break
		}
	}
	if found < 0 {
		return out, ErrNotFound
	}
	out = proposals[found]
	if in.Status == "reverted" {
		// Undo acknowledges a completed business operation. Preserve its original
		// resource ID so retries cannot erase or replace the execution audit.
		if out.Status != "applied" && out.Status != "reverted" {
			return out, ErrConflict
		}
		if in.AppliedResourceID != nil && (out.AppliedResourceID == nil || *out.AppliedResourceID != *in.AppliedResourceID) {
			return out, ErrConflict
		}
		if out.Status == "reverted" {
			return out, nil
		}
	} else if out.Status != "pending" {
		same := out.Status == in.Status && ((out.AppliedResourceID == nil && in.AppliedResourceID == nil) || (out.AppliedResourceID != nil && in.AppliedResourceID != nil && *out.AppliedResourceID == *in.AppliedResourceID))
		if same {
			return out, nil
		}
		return out, ErrConflict
	}
	// A status acknowledgement must refer to a real write by this account.
	// Exact replays above intentionally do not depend on later resource changes.
	if in.Status == "applied" && (in.AppliedResourceID == nil || *in.AppliedResourceID == uuid.Nil) {
		return out, ErrValidation
	}
	if in.Status == "reverted" {
		if out.AppliedResourceID == nil {
			return out, ErrConflict
		}
		var completed bool
		switch out.Kind {
		case "create_schedule":
			e = tx.QueryRow(ctx, "SELECT status='cancelled' FROM schedule_items WHERE id=$1 AND user_id=$2 AND idempotency_key=$3 FOR SHARE", *out.AppliedResourceID, user, proposal.String()).Scan(&completed)
		case "apply_rescue":
			e = tx.QueryRow(ctx, "SELECT status='reverted' FROM rescue_snapshots WHERE id=$1 AND user_id=$2 AND idempotency_key=$3 FOR SHARE", *out.AppliedResourceID, user, proposal.String()).Scan(&completed)
		default:
			return out, ErrConflict
		}
		if errors.Is(e, pgx.ErrNoRows) || e == nil && !completed {
			return out, ErrConflict
		}
		if e != nil {
			return out, e
		}
	}
	if in.Status == "applied" && out.Kind != "create_schedule" {
		var valid bool
		resource := *in.AppliedResourceID
		switch out.Kind {
		case "update_schedule", "cancel_schedule":
			if out.Item == nil || out.Item.ID != resource {
				return out, ErrConflict
			}
			if out.Kind == "cancel_schedule" {
				e = tx.QueryRow(ctx, "SELECT status='cancelled' FROM schedule_items WHERE id=$1 AND user_id=$2 FOR SHARE", resource, user).Scan(&valid)
			} else {
				e = tx.QueryRow(ctx, "SELECT updated_at<>$3 FROM schedule_items WHERE id=$1 AND user_id=$2 FOR SHARE", resource, user, out.Item.UpdatedAt).Scan(&valid)
			}
		case "apply_rescue":
			e = tx.QueryRow(ctx, "SELECT true FROM rescue_snapshots WHERE id=$1 AND user_id=$2 AND idempotency_key=$3 FOR SHARE", resource, user, proposal.String()).Scan(&valid)
		case "confirm_meeting":
			if out.WorkspaceID == nil {
				return out, ErrConflict
			}
			e = tx.QueryRow(ctx, "SELECT status<>'draft' FROM meeting_proposals WHERE id=$1 AND organizer_id=$2 AND workspace_id=$3 AND idempotency_key=$4 FOR SHARE", resource, user, *out.WorkspaceID, proposal.String()).Scan(&valid)
		default:
			return out, ErrValidation
		}
		if errors.Is(e, pgx.ErrNoRows) {
			return out, ErrNotFound
		}
		if e != nil {
			return out, e
		}
		if !valid {
			return out, ErrConflict
		}
	}
	if in.Status == "applied" && out.Kind == "create_schedule" {
		// The client may have shifted/reviewed the draft before its explicit
		// business write. Snapshot the owned saved row, never the old model draft
		// or client metadata, so history, navigation and undo use actual times.
		draft := &api.CaptureDraft{MissingFields: []string{}, Conflicts: []api.CaptureConflict{}, SuggestedAction: "create_direct"}
		var reminder int
		e = tx.QueryRow(ctx, `SELECT title,notes,category,cognitive_load,flexibility,start_at,end_at,deadline_at,reminder_minutes,presentation
 FROM schedule_items WHERE id=$1 AND user_id=$2 AND idempotency_key=$3 FOR SHARE`, *in.AppliedResourceID, user, proposal.String()).Scan(
			&draft.Title, &draft.Notes, &draft.Category, &draft.CognitiveLoad, &draft.Flexibility,
			&draft.StartAt, &draft.EndAt, &draft.DeadlineAt, &reminder, &draft.Presentation)
		if errors.Is(e, pgx.ErrNoRows) {
			return out, ErrNotFound
		}
		if e != nil {
			return out, e
		}
		draft.ReminderMinutes = &reminder
		out.CreateDraft = draft
		out.Conflicts = []api.CaptureConflict{}
	}
	out.Status = in.Status
	if in.Status != "reverted" {
		out.AppliedResourceID = in.AppliedResourceID
	}
	proposals[found] = out
	raw, e = json.Marshal(proposals)
	if e != nil {
		return out, e
	}
	if _, e = tx.Exec(ctx, "UPDATE ai_assistant_messages SET action_proposals=$4 WHERE id=$1 AND session_id=$2 AND user_id=$3", message, session, user, raw); e != nil {
		return out, e
	}
	if e = tx.Commit(ctx); e != nil {
		return out, e
	}
	publishAssistant(s.publisher, user, "messages", &session)
	return out, nil
}
