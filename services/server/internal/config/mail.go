package config

import (
	"context"
	"crypto/tls"
	"encoding/base64"
	"fmt"
	"net"
	"net/mail"
	"net/smtp"
	"strings"
	"time"
)

func (c Config) RegistrationSender() func(context.Context, string, string) error {
	return c.codeSender("注册")
}
func (c Config) ResetSender() func(context.Context, string, string) error {
	return c.codeSender("重置密码")
}
func (c Config) codeSender(purpose string) func(context.Context, string, string) error {
	if c.MailRelay {
		if purpose == "重置密码" {
			return func(ctx context.Context, to, code string) error { return relaySend(ctx, to, code, "reset") }
		}
		return sendRelay
	}
	host, port := c.SMTPHost, c.SMTPPort
	if port == "" {
		port = "465"
	}
	from, err := mail.ParseAddress(c.SMTPFrom)
	if host == "" || c.SMTPUser == "" || c.SMTPPassword == "" || err != nil || from.Address != c.SMTPFrom || strings.ContainsAny(c.SMTPFrom, "\r\n") || (port != "465" && port != "587") {
		return nil
	}
	return func(ctx context.Context, to, code string) error {
		conn, err := (&net.Dialer{Timeout: 5 * time.Second}).DialContext(ctx, "tcp", net.JoinHostPort(host, port))
		if err != nil {
			return err
		}
		defer conn.Close()
		if d, ok := ctx.Deadline(); ok {
			if err = conn.SetDeadline(d); err != nil {
				return err
			}
		}
		cfg := &tls.Config{ServerName: host, MinVersion: tls.VersionTLS12}
		if port == "465" {
			conn = tls.Client(conn, cfg)
		}
		client, err := smtp.NewClient(conn, host)
		if err != nil {
			return err
		}
		defer client.Close()
		if port == "587" {
			if err = client.StartTLS(cfg); err != nil {
				return err
			}
		}
		if err = client.Auth(registrationAuth(host, c.SMTPUser, c.SMTPPassword)); err != nil {
			return err
		}
		if err = client.Mail(c.SMTPFrom); err != nil {
			return err
		}
		if err = client.Rcpt(to); err != nil {
			return err
		}
		w, err := client.Data()
		if err != nil {
			return err
		}
		subject := base64.StdEncoding.EncodeToString([]byte("时序智配 · " + purpose + "验证码"))
		body := base64.StdEncoding.EncodeToString([]byte("你的" + purpose + "验证码是 " + code + "，5 分钟内有效。请勿转发或告诉他人。如非本人操作，请忽略此邮件。"))
		_, err = fmt.Fprintf(w, "From: %s\r\nTo: %s\r\nSubject: =?UTF-8?B?%s?=\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n%s\r\n", c.SMTPFrom, to, subject, body)
		if err != nil {
			return err
		}
		if err = w.Close(); err != nil {
			return err
		}
		_ = client.Quit()
		return nil
	}
}
