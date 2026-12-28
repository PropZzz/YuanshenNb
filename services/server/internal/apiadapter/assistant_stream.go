package apiadapter

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime"
	"net/http"
	"reflect"
	"sync"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
)

type assistantStreamer interface {
	StreamMessage(context.Context, uuid.UUID, uuid.UUID, api.AssistantSendMessageRequest, func(api.AssistantStreamEvent) error) error
}

type AssistantStreamHandler struct {
	service      assistantStreamer
	auth         func(huma.Context, func(huma.Context))
	maxBodyBytes int64
	heartbeat    time.Duration
	registry     huma.Registry
	schema       *huma.Schema
	pending      sync.Map
}

func NewAssistantStreamHandler(service assistantStreamer, auth func(huma.Context, func(huma.Context)), maxBodyBytes int64) *AssistantStreamHandler {
	if maxBodyBytes <= 0 {
		maxBodyBytes = api.DefaultAICaptureMaxBodyBytes
	}
	registry := huma.NewMapRegistry("#/components/schemas/", huma.DefaultSchemaNamer)
	schema := registry.Schema(reflect.TypeOf(api.AssistantSendMessageRequest{}), true, "AssistantSendMessageRequest")
	return &AssistantStreamHandler{service: service, auth: auth, maxBodyBytes: maxBodyBytes, heartbeat: 15 * time.Second, registry: registry, schema: schema}
}

func (h *AssistantStreamHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if h.auth == nil {
		writeAssistantStreamProblem(w, api.NewProblem(401, api.ErrUnauthorized, "valid bearer token required"))
		return
	}
	op := &huma.Operation{OperationID: "streamAssistantMessage", Method: http.MethodPost, Path: "/api/v1/assistant/sessions/{id}/messages/stream"}
	h.auth(humachi.NewContext(op, r, w), func(ctx huma.Context) { h.serve(w, r.WithContext(ctx.Context())) })
}

func (h *AssistantStreamHandler) serve(w http.ResponseWriter, r *http.Request) {
	user, err := assistantUser(r.Context())
	if err != nil {
		writeAssistantStreamProblem(w, err)
		return
	}
	id, err := uuid.Parse(chi.URLParam(r, "id"))
	if err != nil {
		writeAssistantStreamProblem(w, api.NewProblem(422, api.ErrValidationFailed, "session id must be a UUID"))
		return
	}
	media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || media != "application/json" {
		writeAssistantStreamProblem(w, api.NewProblem(415, api.ErrBadRequest, "application/json request required"))
		return
	}
	raw, err := io.ReadAll(http.MaxBytesReader(w, r.Body, h.maxBodyBytes))
	if err != nil {
		var tooLarge *http.MaxBytesError
		if errors.As(err, &tooLarge) {
			writeAssistantStreamProblem(w, api.NewProblem(413, api.ErrPayloadTooLarge, "assistant media exceeds the size limit"))
		} else {
			writeAssistantStreamProblem(w, api.NewProblem(400, api.ErrBadRequest, "could not read request body"))
		}
		return
	}
	// The envelope cannot be mistaken for a normal message by pre-direct servers.
	var device struct {
		DirectProtocol string
		Input          json.RawMessage
		ReplyID        string
		Raw            string
	}
	if json.Unmarshal(raw, &device) != nil {
		writeAssistantStreamProblem(w, api.NewProblem(400, api.ErrBadRequest, "invalid JSON request body"))
		return
	}
	if device.ReplyID != "" {
		h.acceptDeviceReply(w, user, id, device.ReplyID, device.Raw)
		return
	}
	if device.DirectProtocol != "" {
		if device.DirectProtocol != "openai_compat" && device.DirectProtocol != "gemini" {
			writeAssistantStreamProblem(w, api.NewProblem(422, api.ErrValidationFailed, "unsupported device protocol"))
			return
		}
		raw = device.Input
	}
	var value any
	if json.Unmarshal(raw, &value) != nil {
		writeAssistantStreamProblem(w, api.NewProblem(400, api.ErrBadRequest, "invalid JSON request body"))
		return
	}
	validation := &huma.ValidateResult{}
	huma.Validate(h.registry, h.schema, huma.NewPathBuffer([]byte("body"), 0), huma.ModeWriteToServer, value, validation)
	if len(validation.Errors) > 0 {
		details := make([]api.ErrorDetailItem, 0, len(validation.Errors))
		for _, err := range validation.Errors {
			var detail *huma.ErrorDetail
			if errors.As(err, &detail) {
				details = append(details, api.ErrorDetailItem{Location: detail.Location, Message: detail.Message})
			}
		}
		writeAssistantStreamProblem(w, api.NewProblem(422, api.ErrValidationFailed, "assistant input is invalid", details...))
		return
	}
	var in api.AssistantSendMessageRequest
	if json.Unmarshal(raw, &in) != nil {
		writeAssistantStreamProblem(w, api.NewProblem(422, api.ErrValidationFailed, "assistant input is invalid"))
		return
	}
	controller := http.NewResponseController(w)
	if err = controller.SetWriteDeadline(time.Time{}); err != nil && !errors.Is(err, http.ErrNotSupported) {
		writeAssistantStreamProblem(w, api.NewProblem(500, api.ErrInternalServer, "stream could not be started"))
		return
	}
	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()
	writer := streamWriter{w: w, controller: controller, cancel: cancel, ctx: ctx}
	if device.DirectProtocol != "" {
		ctx = h.deviceContext(ctx, user, id, device.DirectProtocol, &writer)
	}
	stop := make(chan struct{})
	stopped := make(chan struct{})
	go func() {
		defer close(stopped)
		ticker := time.NewTicker(h.heartbeat)
		defer ticker.Stop()
		for {
			select {
			case <-stop:
				return
			case <-ctx.Done():
				return
			case <-ticker.C:
				if writer.write(": keepalive\n\n") != nil {
					return
				}
			}
		}
	}()
	err = h.service.StreamMessage(ctx, user, id, in, func(event api.AssistantStreamEvent) error {
		data, err := json.Marshal(event)
		if err != nil {
			return err
		}
		return writer.write(fmt.Sprintf("event: %s\ndata: %s\n\n", event.Type, data))
	})
	close(stop)
	<-stopped
	if err != nil && ctx.Err() == nil {
		mapped := assistantProblem(err)
		var detail *api.ProblemDetail
		if !errors.As(mapped, &detail) {
			detail = api.NewProblem(500, api.ErrInternalServer, "request could not be completed")
		}
		if writer.started {
			raw, _ := json.Marshal(api.AssistantStreamEvent{Type: "error", Payload: api.AssistantStreamPayload{Code: string(detail.Code), Message: detail.Detail}})
			_ = writer.write("event: error\ndata: " + string(raw) + "\n\n")
		} else {
			writeAssistantStreamProblem(w, detail)
		}
	}
}

// All writes, including heartbeats, use one lock. The heartbeat exits before the
// handler returns, so no goroutine can touch a finished response writer.
type streamWriter struct {
	mu         sync.Mutex
	w          http.ResponseWriter
	controller *http.ResponseController
	cancel     context.CancelFunc
	ctx        context.Context
	started    bool
}

func (s *streamWriter) write(frame string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ctx.Err(); err != nil {
		return err
	}
	if !s.started {
		headers := s.w.Header()
		headers.Set("Content-Type", "text/event-stream; charset=utf-8")
		headers.Set("Cache-Control", "no-cache, no-transform")
		headers.Set("Connection", "keep-alive")
		headers.Set("X-Accel-Buffering", "no")
		s.started = true
	}
	if _, err := io.WriteString(s.w, frame); err != nil {
		s.cancel()
		return err
	}
	if err := s.controller.Flush(); err != nil {
		s.cancel()
		return err
	}
	return nil
}
func writeAssistantStreamProblem(w http.ResponseWriter, err error) {
	var detail *api.ProblemDetail
	if !errors.As(err, &detail) {
		detail = api.NewProblem(500, api.ErrInternalServer, "request could not be completed")
	}
	w.Header().Set("Content-Type", "application/problem+json")
	w.WriteHeader(detail.Status)
	_ = json.NewEncoder(w).Encode(detail)
}
