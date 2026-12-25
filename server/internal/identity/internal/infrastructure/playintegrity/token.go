package playintegrity

import (
	"context"
	"fmt"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/sync/singleflight"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// sharedToken lets one refresh of the access token be in flight for all callers, each waiting under its own
// context, and answers with its failure for OutageRetry.
type sharedToken struct {
	source oauth2.TokenSource
	clock  platform.Clock
	flight singleflight.Group

	// Only the refresh in flight touches these.
	failure error
	retryAt time.Time
}

func (s *sharedToken) Token(ctx context.Context) (*oauth2.Token, error) {
	select {
	case res := <-s.flight.DoChan("", s.refresh):
		token, _ := res.Val.(*oauth2.Token)
		return token, res.Err
	case <-ctx.Done():
		return nil, fmt.Errorf("waiting for the access token: %w", context.Cause(ctx))
	}
}

func (s *sharedToken) refresh() (any, error) {
	if s.failure != nil && s.clock.Now().Before(s.retryAt) {
		return nil, s.failure
	}
	token, err := s.source.Token()
	if err != nil {
		s.failure, s.retryAt = fmt.Errorf("token endpoint: %w", err), s.clock.Now().Add(OutageRetry)
		return nil, s.failure
	}
	s.failure = nil
	return token, nil
}
