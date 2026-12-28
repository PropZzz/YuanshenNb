package aiassistant

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"sort"
	"strings"

	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
)

var ErrUnsupportedMedia = errors.New("assistant media unsupported")

// Never expose raw provider errors, which may contain user content.
func mediaRejection(status int, raw []byte) error {
	if status != 400 && status != 422 && status != 415 {
		return aicapture.ErrUpstream
	}
	msg := strings.ToLower(string(raw))
	if strings.Contains(msg, "image") || strings.Contains(msg, "audio") || strings.Contains(msg, "图片") || strings.Contains(msg, "语音") || strings.Contains(msg, "音频") {
		for _, hint := range []string{"unsupported", "not support", "doesn't support", "only support", "not allowed", "not enabled", "不支持", "仅支持"} {
			if strings.Contains(msg, hint) {
				return ErrUnsupportedMedia
			}
		}
	}
	return aicapture.ErrUpstream
}

const maxStreamBytes = 2 << 20

// thinkTagFilter strips inline <think>...</think> and <thinking>...</thinking>
// reasoning blocks across arbitrary stream chunk boundaries without delaying normal text.
type thinkTagFilter struct {
	inThink    bool
	closeTag   string
	buf        string
	emittedAny bool
}

func (f *thinkTagFilter) Push(chunk string) string {
	if chunk == "" {
		return ""
	}
	f.buf += chunk
	var out strings.Builder
	emit := func(s string) {
		if !f.emittedAny {
			s = strings.TrimLeft(s, " \t\r\n")
		}
		if s != "" {
			f.emittedAny = true
			out.WriteString(s)
		}
	}
	openTags := [][2]string{{"<think>", "</think>"}, {"<thinking>", "</thinking>"}}
	for len(f.buf) > 0 {
		if f.inThink {
			lower := strings.ToLower(f.buf)
			if idx := strings.Index(lower, f.closeTag); idx >= 0 {
				f.buf = f.buf[idx+len(f.closeTag):]
				f.inThink = false
				continue
			}
			keep := len(f.closeTag) - 1
			if len(f.buf) > keep {
				f.buf = f.buf[len(f.buf)-keep:]
			}
			break
		}
		idx := strings.IndexByte(f.buf, '<')
		if idx < 0 {
			emit(f.buf)
			f.buf = ""
			break
		}
		if idx > 0 {
			emit(f.buf[:idx])
			f.buf = f.buf[idx:]
			continue
		}
		lower := strings.ToLower(f.buf)
		matched, partial := false, false
		for _, pair := range openTags {
			if strings.HasPrefix(lower, pair[0]) {
				f.buf = f.buf[len(pair[0]):]
				f.inThink = true
				f.closeTag = pair[1]
				matched = true
				break
			}
			if len(lower) < len(pair[0]) && strings.HasPrefix(pair[0], lower) {
				partial = true
			}
		}
		if matched {
			continue
		}
		if partial {
			break
		}
		emit(f.buf[:1])
		f.buf = f.buf[1:]
	}
	return out.String()
}

func (f *thinkTagFilter) Flush() string {
	if f.inThink {
		f.buf = ""
		return ""
	}
	s := f.buf
	f.buf = ""
	if !f.emittedAny {
		s = strings.TrimLeft(s, " \t\r\n")
	}
	if s != "" {
		f.emittedAny = true
	}
	return s
}

func stripThinkTags(text string) string {
	var f thinkTagFilter
	return strings.TrimSpace(f.Push(text) + f.Flush())
}

func emitAssistant(ctx context.Context, emit func(api.AssistantStreamEvent) error, kind string, payload api.AssistantStreamPayload) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	if emit == nil {
		return nil
	}
	return emit(api.AssistantStreamEvent{Type: kind, Payload: payload})
}

func toolLabel(name string) string {
	switch name {
	case "list_schedules":
		return "正在查询日程…"
	case "get_energy_context":
		return "正在查看精力…"
	case "list_planning_backlog":
		return "正在读取目标与微任务…"
	case "get_review_summary":
		return "正在读取复盘统计…"
	case "list_workspaces":
		return "正在查看团队…"
	case "find_team_golden_windows":
		return "正在计算团队黄金窗口…"
	case "compute_rescue_options":
		return "正在计算救援方案…"
	case "propose_actions":
		return "正在生成待确认提案…"
	}
	return "正在核验工具请求…"
}

// agentStreamRequest converts the incremental native protocol back to the same
// complete native message used by the established tool loop. Deltas are emitted
// while reading, before the upstream response completes.
func agentStreamRequest(ctx context.Context, client *http.Client, endpoint string, payload any, headers map[string]string, gemini bool, delta func(string) error) ([]byte, error) {
	data, err := json.Marshal(payload)
	if err != nil {
		return nil, aicapture.ErrUpstream
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(data))
	if err != nil {
		return nil, aicapture.ErrUpstream
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "text/event-stream")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	response, err := client.Do(req)
	if err != nil {
		return nil, streamRequestError(ctx, err)
	}
	defer response.Body.Close()
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		raw, _ := io.ReadAll(io.LimitReader(response.Body, 16384))
		return nil, mediaRejection(response.StatusCode, raw)
	}
	limited := &io.LimitedReader{R: response.Body, N: maxStreamBytes + 1}
	reader := bufio.NewReader(limited)
	var first byte
	for {
		first, err = reader.ReadByte()
		if err != nil {
			return nil, streamRequestError(ctx, err)
		}
		if first != ' ' && first != '\n' && first != '\r' && first != '\t' {
			break
		}
	}
	var thinkFilter thinkTagFilter
	emitClean := func(chunk string) error {
		if clean := thinkFilter.Push(chunk); clean != "" {
			return delta(clean)
		}
		return nil
	}
	flushClean := func() error {
		if tail := thinkFilter.Flush(); tail != "" {
			return delta(tail)
		}
		return nil
	}
	input := io.MultiReader(bytes.NewReader([]byte{first}), reader)
	if first == '{' {
		raw, err := io.ReadAll(input)
		if err != nil {
			return nil, streamRequestError(ctx, err)
		}
		if limited.N <= 0 {
			return nil, aicapture.ErrUpstream
		}
		_, _, text, err := decodeAgentReply(raw, gemini)
		if err != nil {
			return nil, err
		}
		if text = stripThinkTags(text); text != "" {
			if err = delta(text); err != nil {
				return nil, err
			}
		}
		return raw, nil
	}
	state := nativeStream{gemini: gemini, calls: map[int]*openAIStreamCall{}, message: map[string]any{"role": "assistant"}}
	scanner := bufio.NewScanner(input)
	scanner.Buffer(make([]byte, 4096), maxStreamBytes)
	var frame []string
	flush := func() error {
		if len(frame) == 0 {
			return nil
		}
		value := strings.Join(frame, "\n")
		frame = nil
		if strings.TrimSpace(value) == "[DONE]" {
			state.finished = true
			state.terminal = true
			return nil
		}
		return state.add([]byte(value), emitClean)
	}
	for scanner.Scan() {
		if err = ctx.Err(); err != nil {
			return nil, err
		}
		line := strings.TrimSuffix(scanner.Text(), "\r")
		if line == "" {
			if err = flush(); err != nil {
				return nil, err
			}
			// A valid terminal frame completes the native response even when a
			// gateway keeps its HTTP body open. Closing the body also stops it.
			if state.finished && (gemini || state.terminal) {
				if err = flushClean(); err != nil {
					return nil, err
				}
				return state.reply()
			}
			continue
		}
		if strings.HasPrefix(line, "data:") {
			value := strings.TrimPrefix(line, "data:")
			value = strings.TrimPrefix(value, " ")
			frame = append(frame, value)
		}
	}
	if err = scanner.Err(); err != nil {
		return nil, streamRequestError(ctx, err)
	}
	if limited.N <= 0 {
		return nil, aicapture.ErrUpstream
	}
	if err = flush(); err != nil {
		return nil, err
	}
	if err = flushClean(); err != nil {
		return nil, err
	}
	if err = ctx.Err(); err != nil {
		return nil, err
	}
	if !state.finished {
		return nil, aicapture.ErrUpstream
	}
	return state.reply()
}

func streamRequestError(ctx context.Context, err error) error {
	if errors.Is(ctx.Err(), context.DeadlineExceeded) {
		return aicapture.ErrTimeout
	}
	if ctx.Err() != nil {
		return ctx.Err()
	}
	return aicapture.ErrUpstream
}

type openAIStreamCall struct{ ID, Name, Arguments string }
type nativeStream struct {
	gemini   bool
	finished bool
	terminal bool
	text     strings.Builder
	parts    []map[string]any
	calls    map[int]*openAIStreamCall
	message  map[string]any
}

func (s *nativeStream) add(raw []byte, delta func(string) error) error {
	if s.gemini {
		return s.addGemini(raw, delta)
	}
	var body struct {
		Error   json.RawMessage `json:"error"`
		Choices []struct {
			Index        int                        `json:"index"`
			Delta        map[string]json.RawMessage `json:"delta"`
			FinishReason *string                    `json:"finish_reason"`
		} `json:"choices"`
	}
	if json.Unmarshal(raw, &body) != nil || len(body.Error) > 0 {
		return aicapture.ErrUpstream
	}
	for _, choice := range body.Choices {
		if choice.Index != 0 {
			continue
		}
		if choice.FinishReason != nil {
			if *choice.FinishReason != "stop" && *choice.FinishReason != "tool_calls" && *choice.FinishReason != "function_call" {
				return aicapture.ErrUpstream
			}
			s.finished = true
		}
		for key, value := range choice.Delta {
			switch key {
			case "role":
				var role string
				if json.Unmarshal(value, &role) != nil || role != "assistant" {
					return aicapture.ErrUpstream
				}
				s.message["role"] = role
			case "content":
				var text string
				if string(value) == "null" {
					continue
				}
				if json.Unmarshal(value, &text) != nil {
					return aicapture.ErrUpstream
				}
				s.text.WriteString(text)
				if text != "" {
					if err := delta(text); err != nil {
						return err
					}
				}
			case "tool_calls":
				var calls []struct {
					Index    int                              `json:"index"`
					ID       string                           `json:"id"`
					Function struct{ Name, Arguments string } `json:"function"`
				}
				if json.Unmarshal(value, &calls) != nil {
					return aicapture.ErrUpstream
				}
				for _, part := range calls {
					if part.Index < 0 || part.Index >= 12 {
						return aicapture.ErrUpstream
					}
					call := s.calls[part.Index]
					if call == nil {
						call = &openAIStreamCall{}
						s.calls[part.Index] = call
					}
					call.ID += part.ID
					call.Name += part.Function.Name
					call.Arguments += part.Function.Arguments
					if len(call.ID) > 200 || len(call.Name) > 100 || len(call.Arguments) > 64<<10 {
						return aicapture.ErrUpstream
					}
				}
			default:
				// Preserve native reasoning strings and provider-specific context.
				var text string
				if json.Unmarshal(value, &text) == nil {
					previous, _ := s.message[key].(string)
					s.message[key] = previous + text
				} else {
					var field any
					if json.Unmarshal(value, &field) == nil {
						s.message[key] = field
					}
				}
			}
		}
	}
	return nil
}

func (s *nativeStream) addGemini(raw []byte, delta func(string) error) error {
	var body struct {
		Error      json.RawMessage `json:"error"`
		Candidates []struct {
			Content struct {
				Parts []map[string]any `json:"parts"`
			} `json:"content"`
			FinishReason string `json:"finishReason"`
		} `json:"candidates"`
		PromptFeedback struct {
			BlockReason string `json:"blockReason"`
		} `json:"promptFeedback"`
	}
	if json.Unmarshal(raw, &body) != nil || len(body.Error) > 0 || body.PromptFeedback.BlockReason != "" {
		return aicapture.ErrUpstream
	}
	if len(body.Candidates) == 0 {
		return nil
	}
	candidate := body.Candidates[0]
	if candidate.FinishReason != "" {
		if candidate.FinishReason != "STOP" {
			return aicapture.ErrUpstream
		}
		s.finished = true
	}
	for _, part := range candidate.Content.Parts {
		// Thought text is internal provider context, never user-visible output.
		if text, ok := part["text"].(string); ok && part["thought"] != true {
			s.text.WriteString(text)
			if text != "" {
				if err := delta(text); err != nil {
					return err
				}
			}
		}
		merged := false
		if call, ok := part["functionCall"].(map[string]any); ok {
			id, _ := call["id"].(string)
			if id != "" {
				for _, previous := range s.parts {
					priorCall, ok := previous["functionCall"].(map[string]any)
					if !ok || priorCall["id"] != id {
						continue
					}
					mergeGeminiFields(priorCall, call)
					for key, value := range part {
						if key != "functionCall" {
							previous[key] = value
						}
					}
					merged = true
					break
				}
			}
		}
		if !merged {
			s.parts = append(s.parts, part)
		}
		if len(s.parts) > 4096 {
			return aicapture.ErrUpstream
		}
	}
	return nil
}

func mergeGeminiFields(dst, src map[string]any) {
	for key, value := range src {
		if child, ok := value.(map[string]any); ok {
			if prior, ok := dst[key].(map[string]any); ok {
				mergeGeminiFields(prior, child)
				continue
			}
		}
		dst[key] = value
	}
}

func (s *nativeStream) reply() ([]byte, error) {
	if s.gemini {
		content := map[string]any{"role": "model", "parts": s.parts}
		raw, err := json.Marshal(map[string]any{"candidates": []any{map[string]any{"content": content}}})
		if err != nil {
			return nil, aicapture.ErrUpstream
		}
		return raw, nil
	}
	s.message["content"] = s.text.String()
	indexes := make([]int, 0, len(s.calls))
	for index := range s.calls {
		indexes = append(indexes, index)
	}
	sort.Ints(indexes)
	calls := []any{}
	for _, index := range indexes {
		call := s.calls[index]
		if call.Name == "" || !json.Valid([]byte(call.Arguments)) {
			return nil, aicapture.ErrUpstream
		}
		calls = append(calls, map[string]any{"id": call.ID, "type": "function", "function": map[string]any{"name": call.Name, "arguments": call.Arguments}})
	}
	if len(calls) > 0 {
		s.message["tool_calls"] = calls
	}
	raw, err := json.Marshal(map[string]any{"choices": []any{map[string]any{"message": s.message}}})
	if err != nil {
		return nil, aicapture.ErrUpstream
	}
	return raw, nil
}
