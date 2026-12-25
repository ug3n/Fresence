// Command qa holds the test accounts of server-qa on the local fresence-server: deterministic keys per
// name, signing of links, events and invite proofs, and per-account proxies that add a session token.
package main

import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"strings"
	"sync"

	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
)

const (
	usage       = "usage: qa [-upstream URL] [-origin URL] {keys <name>|proxy|sign <name> link|auth [-co-sign <name> -account <id>]}"
	errorHeader = "X-QA-Proxy-Error"
)

var (
	errUsage = errors.New(usage)
	errRPC   = errors.New("rpc failed")
)

func main() {
	upstream := flag.String("upstream", "http://127.0.0.1:18080", "server address the proxies forward to")
	origin := flag.String("origin", "http://10.0.2.2:18080", "origin signed into sign-in proofs")
	flag.Parse()
	if err := run(*upstream, *origin, flag.Args()); err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(1)
	}
}

func run(upstream, origin string, args []string) error {
	if len(args) == 1 && args[0] == "proxy" {
		return serve(upstream, origin)
	}
	if len(args) < 2 {
		return errUsage
	}
	switch args[0] {
	case "keys":
		return printKeys(newActor(args[1]))
	case "sign":
		return sign(args[1:])
	}
	return errUsage
}

// actor is a device whose keys follow from its name; a name without "/" is also the genesis device
// of its own account, "alice/phone" is a device that alice can add to her chain.
type actor struct {
	name string
	key  ed25519.PrivateKey
}

func newActor(name string) actor {
	return actor{name: name, key: ed25519.NewKeyFromSeed(seed(name))}
}

func seed(label string) []byte {
	sum := sha256.Sum256([]byte("stand-qa/" + label))
	return sum[:]
}

func (a actor) device() []byte {
	pub, _ := a.key.Public().(ed25519.PublicKey)
	return pub
}

func (a actor) owner() bool { return !strings.Contains(a.name, ":") }

func (a actor) genesis() chain.SignedLink {
	link := &identityv1.Link{Body: &identityv1.Link_Genesis{Genesis: &identityv1.Genesis{
		Device: &identityv1.Device{SignKey: a.device()},
	}}}
	signed, err := chain.Sign(link, a.key)
	if err != nil {
		panic(err)
	}
	return signed
}

func b64(b []byte) string { return base64.StdEncoding.EncodeToString(b) }

func printJSON(v any) error {
	enc := json.NewEncoder(os.Stdout)
	enc.SetIndent("", "  ")
	if err := enc.Encode(v); err != nil {
		return fmt.Errorf("encode output: %w", err)
	}
	return nil
}

func printKeys(a actor) error {
	out := map[string]any{
		"device": map[string]string{"signKey": b64(a.device())},
	}
	if a.owner() {
		g := a.genesis()
		out["account"] = b64(chain.AccountID(g))
		out["genesis"] = signedJSON(g.Link, g.Signer, g.Sig, nil)
	}
	return printJSON(out)
}

func signedJSON(body, signer, sig, verifierSig []byte) map[string]string {
	out := map[string]string{"signer": b64(signer), "sig": b64(sig), "hash": b64(chain.Hash(body))}
	if verifierSig != nil {
		out["verifierSig"] = b64(verifierSig)
	}
	return out
}

func sign(args []string) error {
	fs := flag.NewFlagSet("sign", flag.ContinueOnError)
	coSigner := fs.String("co-sign", "", "name of the added device: fills co_sig of an AddDevice, needs -account")
	account := fs.String("account", "", "account id, base64, for -co-sign")
	if len(args) < 2 {
		return errUsage
	}
	a, kind := newActor(args[0]), args[1]
	if err := fs.Parse(args[2:]); err != nil {
		return fmt.Errorf("sign flags: %w", err)
	}
	input, err := io.ReadAll(os.Stdin)
	if err != nil {
		return fmt.Errorf("read stdin: %w", err)
	}
	switch kind {
	case "link":
		return signLink(a, input, *coSigner, *account)
	case "auth":
		return signAuth(a, input)
	}
	return errUsage
}

func signLink(a actor, input []byte, coSigner, account string) error {
	link := &identityv1.Link{}
	if err := protojson.Unmarshal(input, link); err != nil {
		return fmt.Errorf("parse Link: %w", err)
	}
	if coSigner != "" {
		id, err := base64.StdEncoding.DecodeString(account)
		if err != nil || link.GetAddDevice() == nil {
			return errUsage
		}
		link.GetAddDevice().CoSig = chain.CoSign(id, newActor(coSigner).key)
	}
	signed, err := chain.Sign(link, a.key)
	if err != nil {
		return fmt.Errorf("sign link: %w", err)
	}
	out := signedJSON(signed.Link, signed.Signer, signed.Sig, nil)
	out["link"] = b64(signed.Link)
	return printJSON(out)
}

func signAuth(a actor, input []byte) error {
	proof := &identityv1.AuthProof{}
	if err := protojson.Unmarshal(input, proof); err != nil {
		return fmt.Errorf("parse AuthProof: %w", err)
	}
	raw, err := proto.Marshal(proof)
	if err != nil {
		return fmt.Errorf("marshal proof: %w", err)
	}
	return printJSON(map[string]string{"proof": b64(raw), "sig": b64(protocol.SignBytes(protocol.ContextAuth, a.key, raw))})
}

type session struct {
	actor    actor
	upstream string
	origin   string
	client   *http.Client

	mu    sync.Mutex
	token string
}

func (s *session) rpc(method string, req, resp proto.Message) error {
	body, err := protojson.Marshal(req)
	if err != nil {
		return fmt.Errorf("marshal %s: %w", method, err)
	}
	reqHTTP, err := http.NewRequest(http.MethodPost, s.upstream+"/"+method, bytes.NewReader(body)) //nolint:noctx,gosec // a CLI call to the -upstream flag
	if err != nil {
		return fmt.Errorf("%s: request: %w", method, err)
	}
	reqHTTP.Header.Set("Content-Type", "application/json")
	s.mu.Lock()
	token := s.token
	s.mu.Unlock()
	if token != "" {
		reqHTTP.Header.Set("Authorization", "Bearer "+token)
	}
	client := s.client
	if client == nil {
		client = http.DefaultClient
	}
	r, err := client.Do(reqHTTP) //nolint:gosec // a CLI call to the -upstream flag
	if err != nil {
		return fmt.Errorf("%s: %w", method, err)
	}
	defer r.Body.Close()
	raw, err := io.ReadAll(r.Body)
	if err != nil {
		return fmt.Errorf("%s: read: %w", method, err)
	}
	if r.StatusCode != http.StatusOK {
		return fmt.Errorf("%s: %w: %d %s", method, errRPC, r.StatusCode, raw)
	}
	if err := protojson.Unmarshal(raw, resp); err != nil {
		return fmt.Errorf("%s: parse: %w", method, err)
	}
	return nil
}

func (s *session) register() error {
	g := s.actor.genesis()
	req := &identityv1.CreateAccountRequest{Genesis: &identityv1.SignedLink{Link: g.Link, Signer: g.Signer, Sig: g.Sig}}
	err := s.rpc("fresence.identity.v1.AccountService/CreateAccount", req, &identityv1.CreateAccountResponse{})
	if err != nil && strings.Contains(err.Error(), `"already_exists"`) {
		return nil
	}
	return err
}

func (s *session) signIn() (string, error) {
	nonce := &identityv1.ChallengeResponse{}
	if err := s.rpc("fresence.identity.v1.SessionService/Challenge", &identityv1.ChallengeRequest{}, nonce); err != nil {
		return "", err
	}
	proof := &identityv1.AuthProof{DeviceId: s.actor.device(), Nonce: nonce.GetNonce(), ServerOrigin: s.origin}
	if s.actor.owner() {
		proof.AccountId = chain.AccountID(s.actor.genesis())
	}
	raw, err := proto.Marshal(proof)
	if err != nil {
		return "", fmt.Errorf("marshal proof: %w", err)
	}
	req := &identityv1.SignInRequest{DeviceId: s.actor.device(), Proof: raw, Sig: protocol.SignBytes(protocol.ContextAuth, s.actor.key, raw)}
	resp := &identityv1.SignInResponse{}
	if err := s.rpc("fresence.identity.v1.SessionService/SignIn", req, resp); err != nil {
		return "", err
	}
	s.mu.Lock()
	s.token = resp.GetToken()
	s.mu.Unlock()
	return resp.GetToken(), nil
}

func (s *session) current() (string, error) {
	s.mu.Lock()
	token := s.token
	s.mu.Unlock()
	if token != "" {
		return token, nil
	}
	return s.signIn()
}

// router serves /as/<name>/<path>: the first request of a name registers its account (a name without
// "/") and signs in, later ones reuse the session. A request that already carries Authorization keeps
// it, so a tester can replay an old token. <path> _qa/signin takes a fresh session, _qa/token prints
// the current one.
type router struct {
	upstream, origin string
	proxy            *httputil.ReverseProxy

	mu       sync.Mutex
	sessions map[string]*session
}

func (rt *router) session(name string) (*session, error) {
	rt.mu.Lock()
	defer rt.mu.Unlock()
	if s, ok := rt.sessions[name]; ok {
		return s, nil
	}
	s := &session{actor: newActor(name), upstream: rt.upstream, origin: rt.origin}
	if s.actor.owner() {
		if err := s.register(); err != nil {
			return nil, err
		}
	}
	rt.sessions[name] = s
	return s, nil
}

func (rt *router) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	name, path, ok := splitName(r.URL.Path)
	if !ok {
		fail(w, errUsage)
		return
	}
	s, err := rt.session(name)
	if err != nil {
		fail(w, err)
		return
	}
	switch path {
	case "/_qa/signin", "/_qa/token":
		token, err := s.current()
		if path == "/_qa/signin" {
			token, err = s.signIn()
		}
		if err != nil {
			fail(w, err)
			return
		}
		fmt.Fprintln(w, token) //nolint:gosec // plain text for a local tester
		return
	}
	if r.Header.Get("Authorization") == "" {
		token, err := s.current()
		if err != nil {
			fail(w, err)
			return
		}
		r.Header.Set("Authorization", "Bearer "+token)
	}
	r.URL.Path, r.URL.RawPath = path, ""
	rt.proxy.ServeHTTP(w, r)
}

func splitName(p string) (name, rest string, ok bool) {
	p, ok = strings.CutPrefix(p, "/as/")
	if !ok {
		return "", "", false
	}
	name, rest, _ = strings.Cut(p, "/")
	return name, "/" + rest, name != ""
}

func fail(w http.ResponseWriter, err error) {
	w.Header().Set(errorHeader, "1")
	http.Error(w, err.Error(), http.StatusBadGateway)
}

func serve(upstream, origin string) error {
	target, err := url.Parse(upstream)
	if err != nil {
		return fmt.Errorf("upstream: %w", err)
	}
	proxy := httputil.NewSingleHostReverseProxy(target)
	proxy.FlushInterval = -1
	ln, err := (&net.ListenConfig{}).Listen(context.Background(), "tcp", "127.0.0.1:0")
	if err != nil {
		return fmt.Errorf("listen: %w", err)
	}
	fmt.Printf("http://%s/as/<name>\n", ln.Addr())
	rt := &router{upstream: upstream, origin: origin, proxy: proxy, sessions: map[string]*session{}}
	return fmt.Errorf("serve: %w", http.Serve(ln, rt)) //nolint:gosec // a local test proxy without timeouts
}
