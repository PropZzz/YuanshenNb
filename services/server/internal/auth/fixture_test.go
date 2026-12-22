package auth

import "context"

// Fixtures for unrelated auth tests only.
func (s *Service) Register(ctx context.Context, email, name, password, zone, device string) (Tokens, error) {
	return s.register(ctx, email, name, password, zone, device, nil)
}
