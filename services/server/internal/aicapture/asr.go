package aicapture

import (
	"context"
	"encoding/json"
	"io"
	"mime/multipart"
	"net/http"
	"net/textproto"
	"strings"
)

type asrTranscriber struct {
	client           *http.Client
	key, base, model string
}

func TranscribeAttachment(ctx context.Context, client *http.Client, base, key, model string, attachment Attachment) (string, error) {
	return (&asrTranscriber{client: client, base: base, key: key, model: model}).Transcribe(ctx, attachment)
}

func (p *asrTranscriber) Transcribe(ctx context.Context, a Attachment) (string, error) {
	reader, writer := io.Pipe()
	multipartWriter := multipart.NewWriter(writer)
	done := make(chan error, 1)
	go func() {
		err := multipartWriter.WriteField("model", p.model)
		if err == nil {
			err = multipartWriter.WriteField("response_format", "json")
		}
		if err == nil {
			ext := map[string]string{"audio/mp4": "m4a", "audio/m4a": "m4a", "audio/mpeg": "mp3", "audio/webm": "webm", "audio/ogg": "ogg", "audio/wav": "wav"}[a.MimeType]
			header := textproto.MIMEHeader{}
			header.Set("Content-Disposition", `form-data; name="file"; filename="capture.`+ext+`"`)
			header.Set("Content-Type", a.MimeType)
			var part io.Writer
			part, err = multipartWriter.CreatePart(header)
			if err == nil {
				_, err = part.Write(a.Data)
			}
		}
		if err == nil {
			err = multipartWriter.Close()
		}
		writer.CloseWithError(err)
		done <- err
	}()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, strings.TrimRight(p.base, "/")+"/audio/transcriptions", reader)
	if err != nil {
		reader.CloseWithError(err)
		<-done
		return "", ErrUpstream
	}
	req.Header.Set("Authorization", "Bearer "+p.key)
	req.Header.Set("Content-Type", multipartWriter.FormDataContentType())
	raw, status, requestErr := perform(p.client, req)
	reader.Close()
	writeErr := <-done
	if requestErr != nil {
		return "", requestErr
	}
	if writeErr != nil || status < 200 || status >= 300 {
		return "", ErrUpstream
	}
	var response struct {
		Text string `json:"text"`
	}
	if json.Unmarshal(raw, &response) != nil || strings.TrimSpace(response.Text) == "" || len(response.Text) > 24000 {
		return "", ErrUpstream
	}
	return response.Text, nil
}
