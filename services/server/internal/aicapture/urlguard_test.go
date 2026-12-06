package aicapture

import (
	"context"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/config"
)

func TestProviderURLRejectsUnsafeDestinations(t *testing.T) {
	for _, raw := range []string{"http://example.com", "https://user:pass@example.com", "https://example.com?key=secret", "https://127.0.0.1", "https://10.0.0.1", "https://172.16.0.1", "https://192.168.1.1", "https://169.254.169.254", "https://[::1]", "https://[fc00::1]", "https://[fe80::1]", "https://0.0.0.0", "https://224.0.0.1", "https://100.64.0.1", "https://192.0.0.1", "https://[::ffff:127.0.0.1]", "https://[::127.0.0.1]", "https://[fec0::1]", "https://[64:ff9b::a00:1]"} {
		if ValidateProviderURL(raw, false) == nil {
			t.Errorf("accepted unsafe provider URL %s", raw)
		}
	}
	if err := ValidateProviderURL("https://api.example.com/v1", false); err != nil {
		t.Fatal(err)
	}
	if err := ValidateProviderURL("http://127.0.0.1:11434/v1", true); err != nil {
		t.Fatal(err)
	}
}

func TestNewProviderDefaultsToGuardedClient(t *testing.T) {
	var called atomic.Bool
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		called.Store(true)
		w.WriteHeader(http.StatusUnauthorized)
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIAPIKey: "secret", AIOpenAIBaseURL: server.URL, AIOpenAIModel: "model", AITimeout: time.Second}
	NewProvider(cfg, nil).Parse(context.Background(), ParseInput{Text: "probe"})
	if called.Load() {
		t.Fatal("default provider reached private endpoint without opt-in")
	}
	cfg.AIAllowPrivateURLs = true
	NewProvider(cfg, nil).Parse(context.Background(), ParseInput{Text: "probe"})
	if !called.Load() {
		t.Fatal("development private opt-in ignored")
	}
	called.Store(false)
	cfg.AppEnv = "production"
	NewProvider(cfg, nil).Parse(context.Background(), ParseInput{Text: "probe"})
	if called.Load() {
		t.Fatal("production allowed private opt-in")
	}
}

func TestGuardChecksResolvedIPsAndPinsDialTarget(t *testing.T) {
	guard := &urlGuard{allowPrivate: false, lookupIP: func(context.Context, string) ([]net.IPAddr, error) {
		return []net.IPAddr{{IP: net.ParseIP("169.254.169.254")}}, nil
	}, dial: func(context.Context, string, string) (net.Conn, error) {
		t.Fatal("dial reached metadata IP")
		return nil, nil
	}}
	if _, err := guard.DialContext(context.Background(), "tcp", "rebind.example:443"); err == nil {
		t.Fatal("DNS rebinding destination accepted")
	}
	guard.lookupIP = func(context.Context, string) ([]net.IPAddr, error) {
		return []net.IPAddr{{IP: net.ParseIP("93.184.216.34")}}, nil
	}
	guard.dial = func(_ context.Context, _ string, address string) (net.Conn, error) {
		if address != "93.184.216.34:443" {
			t.Fatalf("un-pinned dial target %s", address)
		}
		return nil, context.Canceled
	}
	guard.DialContext(context.Background(), "tcp", "rebind.example:443")
}

func TestGuardClientDoesNotFollowRedirectsOrProxy(t *testing.T) {
	t.Setenv("HTTP_PROXY", "http://127.0.0.1:1")
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, "http://127.0.0.1:1/private", http.StatusFound)
	}))
	defer server.Close()
	client := NewGuardedHTTPClient(time.Second, true)
	resp, err := client.Get(server.URL)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusFound {
		t.Fatal("redirect followed")
	}
	transport := client.Transport.(*http.Transport)
	if transport.Proxy != nil {
		t.Fatal("environment proxy bypasses address checks")
	}
	_, err = NewGuardedHTTPClient(time.Second, false).Get(server.URL)
	if err == nil || strings.Contains(err.Error(), "secret") {
		t.Fatal("private address reached")
	}
}
