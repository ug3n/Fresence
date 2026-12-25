// Package fcm sends the data-only wake-up message through the FCM HTTP v1 API.
package fcm

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/google"
)

const (
	defaultEndpoint = "https://fcm.googleapis.com"
	messagingScope  = "https://www.googleapis.com/auth/firebase.messaging"
	maxResponseBody = 64 << 10
	unregistered    = "UNREGISTERED"
)

var (
	ErrNoProject = errors.New("service account has no project_id")
	ErrRejected  = errors.New("fcm rejected the message")
)

const wakeMessage = `{"message":{"fid":%s,"data":{"w":"1"},"android":{"priority":"HIGH","collapse_key":"wake","ttl":"3600s"}}}`

type Option func(*Sender)

// WithEndpoint replaces the FCM base URL.
func WithEndpoint(base string) Option {
	return func(s *Sender) { s.endpoint = base }
}

// WithTokenURL replaces the OAuth token endpoint of the service account.
func WithTokenURL(tokenURL string) Option {
	return func(s *Sender) { s.tokenURL = tokenURL }
}

type Sender struct {
	endpoint  string
	tokenURL  string
	projectID string
	http      *http.Client
	tokens    oauth2.TokenSource
	tokenTurn chan struct{}
}

// New parses a Google service account JSON. The client carries both the OAuth
// token requests and the FCM calls, so its timeout bounds each of them.
func New(credentialsJSON []byte, client *http.Client, opts ...Option) (*Sender, error) {
	var account struct {
		ProjectID string `json:"project_id"`
	}
	if err := json.Unmarshal(credentialsJSON, &account); err != nil {
		return nil, fmt.Errorf("parse service account: %w", err)
	}
	if account.ProjectID == "" {
		return nil, ErrNoProject
	}
	jwtConfig, err := google.JWTConfigFromJSON(credentialsJSON, messagingScope)
	if err != nil {
		return nil, fmt.Errorf("service account credentials: %w", err)
	}
	if client == nil {
		client = http.DefaultClient
	}
	s := &Sender{endpoint: defaultEndpoint, projectID: account.ProjectID, http: client, tokenTurn: make(chan struct{}, 1)}
	for _, opt := range opts {
		opt(s)
	}
	if s.tokenURL != "" {
		jwtConfig.TokenURL = s.tokenURL
	}
	// The token source keeps this context for every refresh, so it must outlive any single push.
	tokenCtx := context.WithValue(context.Background(), oauth2.HTTPClient, client)
	s.tokens = jwtConfig.TokenSource(tokenCtx)
	return s, nil
}

// Push sends one wake-up message to the device's Firebase Installation ID,
// stored as the target token. gone is true when FCM reports it unregistered.
func (s *Sender) Push(ctx context.Context, token string) (gone bool, err error) {
	quoted, err := json.Marshal(token)
	if err != nil {
		return false, fmt.Errorf("encode fid: %w", err)
	}
	accessToken, err := s.accessToken(ctx)
	if err != nil {
		return false, fmt.Errorf("fcm access token: %w", err)
	}
	endpoint := s.endpoint + "/v1/projects/" + url.PathEscape(s.projectID) + "/messages:send"
	body := fmt.Appendf(nil, wakeMessage, quoted)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return false, fmt.Errorf("fcm request: %w", err)
	}
	req.Header.Set("Content-Type", "application/json")
	accessToken.SetAuthHeader(req)
	resp, err := s.http.Do(req)
	if err != nil {
		return false, fmt.Errorf("fcm send: %w", err)
	}
	defer func() { _ = resp.Body.Close() }()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxResponseBody))
	if err != nil {
		return false, fmt.Errorf("fcm read response: %w", err)
	}
	if resp.StatusCode/100 == 2 {
		return false, nil
	}
	failure := parseFailure(raw)
	gone = resp.StatusCode == http.StatusNotFound || failure.errorCode == unregistered
	return gone, fmt.Errorf("%w: http %d status %q error_code %q", ErrRejected, resp.StatusCode, failure.status, failure.errorCode)
}

// accessToken waits for its turn here: the token source fetches under a lock no context ends, so callers queued on
// it would each wait out the whole fetch of every caller ahead.
func (s *Sender) accessToken(ctx context.Context) (*oauth2.Token, error) {
	select {
	case s.tokenTurn <- struct{}{}:
	case <-ctx.Done():
		return nil, fmt.Errorf("waiting for the token: %w", ctx.Err())
	}
	defer func() { <-s.tokenTurn }()
	token, err := s.tokens.Token()
	if err != nil {
		return nil, fmt.Errorf("fetch: %w", err)
	}
	return token, nil
}

type failure struct {
	status    string
	errorCode string
}

func parseFailure(raw []byte) failure {
	var payload struct {
		Error struct {
			Status  string `json:"status"`
			Details []struct {
				ErrorCode string `json:"errorCode"`
			} `json:"details"`
		} `json:"error"`
	}
	if json.Unmarshal(raw, &payload) != nil {
		return failure{}
	}
	f := failure{status: payload.Error.Status}
	for _, d := range payload.Error.Details {
		if d.ErrorCode != "" {
			f.errorCode = d.ErrorCode
		}
	}
	return f
}
