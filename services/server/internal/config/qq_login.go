package config

import (
	"fmt"
	"net/smtp"
	"strings"
)

type qqLogin struct {
	user, password string
	step           int
}

func (a *qqLogin) Start(s *smtp.ServerInfo) (string, []byte, error) {
	if !s.TLS || !strings.EqualFold(s.Name, "smtp.qq.com") {
		return "", nil, fmt.Errorf("QQ SMTP requires TLS and smtp.qq.com")
	}
	a.step = 1
	return "LOGIN", nil, nil
}

func (a *qqLogin) Next(prompt []byte, more bool) ([]byte, error) {
	if !more && a.step == 3 {
		return nil, nil
	}
	if more && a.step == 1 && strings.EqualFold(strings.TrimSpace(string(prompt)), "Username:") {
		a.step++
		return []byte(a.user), nil
	}
	if more && a.step == 2 && strings.EqualFold(strings.TrimSpace(string(prompt)), "Password:") {
		a.step++
		return []byte(a.password), nil
	}
	return nil, fmt.Errorf("unexpected SMTP LOGIN challenge")
}

func registrationAuth(host, user, password string) smtp.Auth {
	if strings.EqualFold(host, "smtp.qq.com") {
		return &qqLogin{user: user, password: password}
	}
	return smtp.PlainAuth("", user, password, host)
}
