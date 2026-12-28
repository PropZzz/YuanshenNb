package apiadapter

import (
	"context"
	"encoding/json"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"io"
	"net/http"
	"strings"
)

type deviceTransport func(*http.Request) (*http.Response, error)

func (t deviceTransport) RoundTrip(r *http.Request) (*http.Response, error) { return t(r) }

type deviceRound struct {
	user, session uuid.UUID
	result        chan string
}

func (h *AssistantStreamHandler) acceptDeviceReply(w http.ResponseWriter, user, session uuid.UUID, id, raw string) {
	v, ok := h.pending.Load(id)
	if !ok {
		w.WriteHeader(409)
		return
	}
	round := v.(*deviceRound)
	if round.user != user || round.session != session || len(raw) == 0 || len(raw) > 2<<20 || !h.pending.CompareAndDelete(id, v) {
		w.WriteHeader(409)
		return
	}
	round.result <- raw
	w.WriteHeader(204)
}

// Relay only the model JSON. Neither endpoint nor HTTP headers are controlled by the other side.
func (h *AssistantStreamHandler) deviceContext(ctx context.Context, user, session uuid.UUID, kind string, w *streamWriter) context.Context {
	return aicapture.WithDeviceProvider(ctx, user, kind, deviceTransport(func(req *http.Request) (*http.Response, error) {
		defer req.Body.Close()
		body, err := io.ReadAll(io.LimitReader(req.Body, 10<<20))
		if err != nil || !json.Valid(body) {
			return nil, aicapture.ErrPayload
		}
		id := uuid.NewString()
		round := &deviceRound{user, session, make(chan string, 1)}
		h.pending.Store(id, round)
		defer h.pending.Delete(id)
		data, err := json.Marshal(map[string]any{"id": id, "stream": req.Header.Get("Accept") == "text/event-stream", "body": json.RawMessage(body)})
		if err != nil || len(data) > 10<<20 {
			return nil, aicapture.ErrPayload
		}
		if err = w.write("event: device_request\ndata: " + string(data) + "\n\n"); err != nil {
			return nil, err
		}
		select {
		case <-req.Context().Done():
			return nil, req.Context().Err()
		case raw := <-round.result:
			return &http.Response{StatusCode: 200, Header: http.Header{}, Body: io.NopCloser(strings.NewReader(raw)), Request: req}, nil
		}
	}))
}
