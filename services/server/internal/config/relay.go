package config

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"os/exec"
	"time"
)

func sendRelay(ctx context.Context, to, code string) error {
	return relaySend(ctx, to, code)
}
func relaySend(ctx context.Context, to, code string, extra ...string) error {
	ctx, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, "/usr/bin/ssh", "-F", "/etc/shixu-relay/ssh_config", "-T", "shixu-mail", "send")
	return relayRun(cmd, to, code, extra...)
}
func relayRun(cmd *exec.Cmd, to, code string, extra ...string) error {
	data, err := json.Marshal(append([]string{to, code}, extra...))
	if err != nil {
		return err
	}
	cmd.Stdin = bytes.NewReader(data)
	var out bytes.Buffer
	cmd.Stdout = &out
	if cmd.Run() != nil || string(bytes.TrimSpace(out.Bytes())) != "ACCEPTED" {
		return errors.New("registration relay unavailable")
	}
	return nil
}
