package fcm_test

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/json"
	"encoding/pem"
	"io"
	"net/http"
	"net/http/httptest"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure/fcm"
)

const (
	projectID          = "fresence-test"
	accessToken        = "ya29.test-access-token"
	deviceToken        = "device-token:APA91b"
	unregisteredDetail = `[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]`
)

type fakeFCM struct {
	status int
	reply  string

	mu     sync.Mutex
	path   string
	auth   string
	method string
	body   string
	tokens int
}

func (f *fakeFCM) start(t *testing.T) *fcm.Sender {
	t.Helper()
	mux := http.NewServeMux()
	mux.HandleFunc("/token", func(w http.ResponseWriter, _ *http.Request) {
		f.mu.Lock()
		f.tokens++
		f.mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"access_token": accessToken, "token_type": "Bearer", "expires_in": 3600})
	})
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		f.mu.Lock()
		defer f.mu.Unlock()
		f.path, f.auth, f.method, f.body = r.URL.Path, r.Header.Get("Authorization"), r.Method, string(raw)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(f.status)
		_, _ = io.WriteString(w, f.reply)
	})
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	sender, err := fcm.New(serviceAccount(t), srv.Client(), fcm.WithEndpoint(srv.URL), fcm.WithTokenURL(srv.URL+"/token"))
	if err != nil {
		t.Fatal(err)
	}
	return sender
}

func serviceAccount(t *testing.T) []byte {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	raw, err := json.Marshal(map[string]string{
		"type":         "service_account",
		"project_id":   projectID,
		"private_key":  string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
		"client_email": "push@fresence-test.iam.gserviceaccount.com",
	})
	if err != nil {
		t.Fatal(err)
	}
	return raw
}

func sameJSON(t *testing.T, got, want string) {
	t.Helper()
	var g, w any
	if err := json.Unmarshal([]byte(got), &g); err != nil {
		t.Fatalf("body is not JSON: %v: %s", err, got)
	}
	if err := json.Unmarshal([]byte(want), &w); err != nil {
		t.Fatal(err)
	}
	if !reflect.DeepEqual(g, w) {
		t.Fatalf("body = %s, want %s", got, want)
	}
}

func TestPushSendsExactlyTheWakeMessage(t *testing.T) {
	t.Parallel()
	f := &fakeFCM{status: http.StatusOK, reply: `{"name":"projects/fresence-test/messages/1"}`}
	sender := f.start(t)

	gone, err := sender.Push(t.Context(), deviceToken)
	if err != nil || gone {
		t.Fatalf("Push = %v, %v, want false, nil", gone, err)
	}

	f.mu.Lock()
	defer f.mu.Unlock()
	if f.method != http.MethodPost || f.path != "/v1/projects/"+projectID+"/messages:send" {
		t.Fatalf("request = %s %s", f.method, f.path)
	}
	if f.auth != "Bearer "+accessToken {
		t.Fatalf("authorization = %q", f.auth)
	}
	sameJSON(t, f.body, `{"message":{"fid":"`+deviceToken+`","data":{"w":"1"},"android":{"priority":"HIGH","collapse_key":"wake","ttl":"3600s"}}}`)
}

func TestPushReusesTheAccessToken(t *testing.T) {
	t.Parallel()
	f := &fakeFCM{status: http.StatusOK, reply: `{}`}
	sender := f.start(t)

	for range 3 {
		if _, err := sender.Push(t.Context(), deviceToken); err != nil {
			t.Fatal(err)
		}
	}

	f.mu.Lock()
	defer f.mu.Unlock()
	if f.tokens != 1 {
		t.Fatalf("token requests = %d, want 1", f.tokens)
	}
}

func TestPushFailures(t *testing.T) {
	t.Parallel()
	tests := []struct {
		name   string
		status int
		reply  string
		gone   bool
	}{
		{"server error", http.StatusInternalServerError, `{"error":{"code":500,"status":"INTERNAL"}}`, false},
		{"server error with an html body", http.StatusBadGateway, `<html>bad gateway</html>`, false},
		{"not found", http.StatusNotFound, `{"error":{"code":404,"status":"NOT_FOUND"}}`, true},
		{"not found without a body", http.StatusNotFound, ``, true},
		{"unregistered on 400", http.StatusBadRequest, `{"error":{"code":400,"status":"INVALID_ARGUMENT","details":` + unregisteredDetail + `}}`, true},
		{"unregistered on 403", http.StatusForbidden, `{"error":{"code":403,"status":"PERMISSION_DENIED","details":` + unregisteredDetail + `}}`, true},
		{
			"invalid argument", http.StatusBadRequest,
			`{"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.BadRequest","errorCode":"INVALID_ARGUMENT"}]}}`,
			false,
		},
		{"permission denied", http.StatusForbidden, `{"error":{"code":403,"status":"PERMISSION_DENIED"}}`, false},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			f := &fakeFCM{status: tc.status, reply: tc.reply}
			sender := f.start(t)

			gone, err := sender.Push(t.Context(), deviceToken)

			if err == nil {
				t.Fatal("Push returned no error")
			}
			if gone != tc.gone {
				t.Fatalf("gone = %v, want %v", gone, tc.gone)
			}
			if strings.Contains(err.Error(), deviceToken) {
				t.Fatalf("error leaks the device token: %v", err)
			}
		})
	}
}

func TestPushesDoNotQueueBehindAHungTokenEndpoint(t *testing.T) {
	t.Parallel()
	const bound = 2 * time.Second
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		select {
		case <-release:
		case <-r.Context().Done():
		}
	}))
	t.Cleanup(srv.Close)
	t.Cleanup(func() { close(release) })
	sender, err := fcm.New(serviceAccount(t), &http.Client{Timeout: bound}, fcm.WithEndpoint(srv.URL), fcm.WithTokenURL(srv.URL))
	if err != nil {
		t.Fatal(err)
	}

	start := time.Now()
	var pushes sync.WaitGroup
	for range 16 {
		pushes.Go(func() {
			ctx, cancel := context.WithTimeout(t.Context(), bound)
			defer cancel()
			if _, err := sender.Push(ctx, deviceToken); err == nil {
				t.Error("Push returned no error")
			}
		})
	}
	pushes.Wait()

	if took := time.Since(start); took > 6*bound {
		t.Fatalf("16 pushes with a 2 s bound each took %s", took)
	}
}

func TestNewRejectsBadCredentials(t *testing.T) {
	t.Parallel()
	for name, raw := range map[string]string{
		"not json":            `nope`,
		"no project":          `{"type":"service_account","private_key":"x","client_email":"a@b"}`,
		"not service account": `{"type":"authorized_user","project_id":"p"}`,
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			if _, err := fcm.New([]byte(raw), nil); err == nil {
				t.Fatal("New accepted the credentials")
			}
		})
	}
}
