package config

import (
	"net/smtp"
	"testing"
)

func TestQQLogin(t *testing.T) {
	a := registrationAuth("smtp.qq.com", "test-user", "test-pass")
	for _, s := range []smtp.ServerInfo{{Name: "smtp.qq.com"}, {TLS: true, Name: "example.org"}} {
		if _, _, err := a.Start(&s); err == nil {
			t.Fatal("unsafe connection accepted")
		}
	}
	s := &smtp.ServerInfo{Name: "smtp.qq.com", TLS: true}
	if m, b, e := a.Start(s); e != nil || m != "LOGIN" || b != nil {
		t.Fatal("invalid initial response")
	}
	if b, e := a.Next([]byte("Password:"), true); e == nil || b != nil {
		t.Fatal("out of order")
	}
	a.Start(s)
	for _, v := range [][2]string{{"Username:", "test-user"}, {"Password:", "test-pass"}, {"", ""}} {
		if b, e := a.Next([]byte(v[0]), v[0] != ""); e != nil || string(b) != v[1] {
			t.Fatal("invalid response")
		}
	}
	s.Name = "smtp.example.org"
	if m, _, e := registrationAuth(s.Name, "u", "p").Start(s); e != nil || m != "PLAIN" {
		t.Fatal("other provider")
	}
}
