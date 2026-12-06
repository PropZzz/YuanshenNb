package config

import "testing"

func TestAICaptureConfig(t *testing.T) {
	t.Setenv("AI_PROVIDER", "")
	t.Setenv("AI_TIMEOUT", "")
	t.Setenv("AI_CAPTURE_MAX_BODY_BYTES", "")
	t.Setenv("AI_RATE_LIMIT_PER_MINUTE", "")
	c := Load()
	if c.AIProvider != "disabled" || c.AICaptureMaxBodyBytes != 6291456 || c.AIRateLimitPerMinute != 12 || c.AITimeout.String() != "20s" {
		t.Fatalf("bad defaults %+v", c)
	}
	for _, tc := range []struct{ k, v string }{{"AI_PROVIDER", "bogus"}, {"AI_TIMEOUT", "0s"}, {"AI_CAPTURE_MAX_BODY_BYTES", "0"}, {"AI_RATE_LIMIT_PER_MINUTE", "-1"}, {"AI_OPENAI_SUPPORTS_VISION", "bogus"}, {"AI_GEMINI_BASE_URL", "file:///secret"}} {
		t.Run(tc.k, func(t *testing.T) {
			t.Setenv(tc.k, tc.v)
			if Load().Validate() == nil {
				t.Fatalf("accepted %s", tc.k)
			}
		})
	}
	t.Setenv("AI_PROVIDER", "gemini")
	t.Setenv("AI_GEMINI_API_KEY", "")
	if err := Load().Validate(); err != nil {
		t.Fatalf("missing key must disable capability, not prevent startup: %v", err)
	}
	t.Setenv("AI_OPENAI_MODEL", "Qwen/Qwen2.5-VL-7B-Instruct")
	if err := Load().Validate(); err != nil {
		t.Fatalf("valid local vLLM model ID rejected: %v", err)
	}
}
