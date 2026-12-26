package platform

import (
	"context"
	"errors"
	"fmt"
	"io"
	"math/rand/v2"
	"net/http"
	"os"
	"strconv"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connecthttp"
	"github.com/felixge/httpsnoop"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	optionsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/options/v1"
)

const (
	// The largest message a client sends without a session is a device provisioning message of 16 KiB.
	publicReadMaxBytes  = 64 << 10
	sessionReadMaxBytes = 4 << 20
	// The prefix gRPC and Connect streams put in front of a message.
	envelopeBytes = 5

	noRoomRetry  = time.Second
	noRoomSpread = 2 * time.Second

	// An answer past this size is charged to the pool of large answers.
	smallAnswerBytes = 64 << 10
)

// RPCBodies bounds what a Connect call costs while its peer stalls: how long a request body may take
// to arrive and a unary answer to leave, how large a body may be, and how many bytes all bodies and all
// large answers hold at once.
type RPCBodies struct {
	timeout time.Duration
	address ClientAddress
	public  *bytePool
	session *bytePool
	// Apart from the pools of bodies: neither can use up the other.
	answers *bytePool
}

func NewRPCBodies(cfg Config, address ClientAddress) *RPCBodies {
	timeout := cfg.UnaryTimeout
	if timeout <= 0 {
		timeout = defaultUnaryTimeout
	}
	return &RPCBodies{
		timeout: timeout,
		address: address,
		public:  newPublicBodyPool(),
		session: newSessionBodyPool(),
		answers: newAnswerPool(),
	}
}

type procedureHandlers map[string]http.Handler

func (p procedureHandlers) Handle(pattern string, handler http.Handler) { p[pattern] = handler }

func (b *RPCBodies) mount(mux *http.ServeMux, server *connect.Server) {
	session, public := procedureHandlers{}, procedureHandlers{}
	connecthttp.Mount(session, server, connecthttp.WithReadMaxBytes(sessionReadMaxBytes))
	connecthttp.Mount(public, server, connecthttp.WithReadMaxBytes(publicReadMaxBytes))
	open, unary := map[string]bool{}, map[string]bool{}
	for spec := range server.Specs() {
		open[spec.Procedure] = AccessOf(spec) == optionsv1.Access_ACCESS_PUBLIC
		unary[spec.Procedure] = spec.StreamType == connect.StreamTypeUnary
	}
	for pattern, handler := range session {
		// A stream outlives its request message by hours, so only a unary call holds its bytes until it returns.
		keeps := unary[pattern]
		newBody := func(r *http.Request) *guardedBody {
			// The owner is one shared account until authentication names it.
			return newGuardedBody(r, b.session, []string{""}, sessionReadMaxBytes, keeps)
		}
		if open[pattern] {
			handler = public[pattern]
			newBody = func(r *http.Request) *guardedBody {
				return newGuardedBody(r, b.public, b.address.RequestNetworks(r), publicReadMaxBytes, keeps)
			}
		}
		if unary[pattern] {
			handler = b.answer(handler)
		}
		mux.Handle(pattern, b.guard(handler, newBody))
	}
}

type answerKey struct{}

// answer drops a unary answer its peer does not read within the deadline. Streams run long and are not wrapped.
func (b *RPCBodies) answer(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		answer := &guardedAnswer{writer: w, timeout: b.timeout, hold: byteHold{pool: b.answers}}
		defer answer.hold.leave()
		next.ServeHTTP(answer.boundedWriter(), r.WithContext(context.WithValue(r.Context(), answerKey{}, answer)))
	})
}

type guardedAnswer struct {
	writer  http.ResponseWriter
	timeout time.Duration
	hold    byteHold
	bounded bool
}

// boundedWriter keeps every optional interface of the writer: connect flushes a gRPC answer only through
// http.Flusher, and net/http drops the trailers of an HTTP/1.1 answer that was not flushed.
func (a *guardedAnswer) boundedWriter() http.ResponseWriter {
	return httpsnoop.Wrap(a.writer, httpsnoop.Hooks{
		WriteHeader: func(writeHeader httpsnoop.WriteHeaderFunc) httpsnoop.WriteHeaderFunc {
			return func(status int) {
				a.bound()
				writeHeader(status)
			}
		},
		Write: func(write httpsnoop.WriteFunc) httpsnoop.WriteFunc {
			return func(p []byte) (int, error) {
				a.bound()
				return write(p)
			}
		},
		Flush: func(flush httpsnoop.FlushFunc) httpsnoop.FlushFunc {
			return func() {
				a.bound()
				flush()
			}
		},
	})
}

// The deadline starts with the answer, so a slow handler does not eat the time its peer has to read.
func (a *guardedAnswer) bound() {
	if !a.bounded {
		a.bounded = true
		_ = http.NewResponseController(a.writer).SetWriteDeadline(time.Now().Add(a.timeout))
	}
}

// HoldLargeAnswer charges an answer of size bytes to the calling account until it has left. It is called
// before the answer is loaded, so a refusal costs none of it; a small one is not charged.
func HoldLargeAnswer(ctx context.Context, size int) error {
	answer, ok := ctx.Value(answerKey{}).(*guardedAnswer)
	principal, signedIn := PrincipalFrom(ctx)
	if !ok || !signedIn || size <= smallAnswerBytes || answer.hold.bytes > 0 {
		return nil
	}
	answer.hold.owner, answer.hold.whole = []string{principal.Account}, int64(size)
	if !answer.hold.coverWhole() {
		return noRoom("too many large answers in flight")
	}
	return nil
}

type bodyKey struct{}

// countBodyAgainst names the account whose share the request body of ctx takes.
func countBodyAgainst(ctx context.Context, account string) {
	if body, ok := ctx.Value(bodyKey{}).(*guardedBody); ok {
		body.hold.owner = []string{account}
	}
}

func (b *RPCBodies) guard(next http.Handler, newBody func(*http.Request) *guardedBody) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Without a body the server is already reading the connection, and a deadline would end the request.
		if r.Body == nil || r.Body == http.NoBody {
			next.ServeHTTP(w, r)
			return
		}
		control := http.NewResponseController(w)
		if err := control.SetReadDeadline(time.Now().Add(b.timeout)); err != nil {
			http.Error(w, "internal error", http.StatusInternalServerError)
			return
		}
		// HTTP/1.1 reads the rest of a body before it answers on a connection it keeps, so the connection is
		// kept only once the body has arrived.
		if r.ProtoMajor == 1 {
			w.Header().Set("Connection", "close")
		}
		body := newBody(r)
		body.arrived = func() {
			w.Header().Del("Connection")
			_ = control.SetReadDeadline(time.Time{})
		}
		defer body.hold.leave()
		r = r.WithContext(context.WithValue(r.Context(), bodyKey{}, body))
		r.Body = body
		next.ServeHTTP(w, r)
	})
}

type guardedBody struct {
	io.ReadCloser
	hold     byteHold
	keeps    bool
	max      int64
	declared int64
	read     int64
	arrived  func()
	refused  error
	whole    bool
	gate     *messageGate
}

func newGuardedBody(r *http.Request, pool *bytePool, owner []string, limit int64, keeps bool) *guardedBody {
	whole := r.ContentLength
	if whole < 0 {
		whole = limit + envelopeBytes
	}
	body := &guardedBody{
		ReadCloser: r.Body, hold: byteHold{pool: pool, owner: owner, whole: whole},
		keeps: keeps, max: limit, declared: r.ContentLength,
	}
	switch {
	case hasCompressedBody(r):
		body.refused = connect.NewError(connect.CodeUnimplemented, "compressed request bodies are not accepted")
	case isGRPC(r):
		body.gate = &messageGate{}
	}
	return body
}

// Close leaves an unread body to the server: closing it here reads the rest of it before the answer.
func (b *guardedBody) Close() error {
	if !b.whole {
		return nil
	}
	return b.ReadCloser.Close() //nolint:wrapcheck // connect reads the error of a body as it is
}

func (b *guardedBody) Read(p []byte) (int, error) {
	if b.gate != nil {
		return b.gate.read(p, b)
	}
	return b.take(p)
}

// take reads from the peer and charges what arrives.
func (b *guardedBody) take(p []byte) (int, error) {
	switch {
	case b.refused != nil:
		return 0, b.refused
	case b.whole:
		return 0, io.EOF
	case b.declared > b.max+envelopeBytes || b.read > b.max+envelopeBytes:
		return b.refuse(bodyTooLarge(b.max))
	case !b.hold.cover(b.read):
		return b.refuse(noRoomForBody())
	}
	n, err := b.ReadCloser.Read(p)
	b.read += int64(n)
	// Bytes past the size limit are not charged: the next read refuses them for their size.
	if !b.hold.cover(min(b.read, b.max+envelopeBytes)) {
		return b.refuse(noRoomForBody())
	}
	switch {
	case errors.Is(err, io.EOF):
		b.whole = true
		if !b.keeps {
			b.hold.leave()
		}
		b.arrived()
		return n, io.EOF
	case errors.Is(err, os.ErrDeadlineExceeded):
		return n, connect.NewError(connect.CodeDeadlineExceeded, "request body did not arrive in time").WithCause(err)
	}
	return n, err //nolint:wrapcheck // connect reads the error of a body as it is
}

func (b *guardedBody) refuse(err error) (int, error) {
	b.refused = err
	b.hold.leave()
	return 0, err
}

// noRoom is a refusal the client waits out: without the reason and the wait it drops the call for good. The
// wait is spread so that refused clients do not return in one instant.
func noRoom(message string) error {
	wait := noRoomRetry + rand.N(noRoomSpread) //nolint:gosec // jitter, not a secret
	return ErrorWithReason(connect.CodeResourceExhausted, message, errorsv1.ErrorReason_ERROR_REASON_RATE_LIMITED,
		map[string]string{"retry_after_ms": strconv.FormatInt(wait.Milliseconds(), 10)})
}

func bodyTooLarge(limit int64) error {
	message := fmt.Sprintf("request body is larger than %d bytes", limit)
	return ErrorWithReason(connect.CodeResourceExhausted, message, errorsv1.ErrorReason_ERROR_REASON_REQUEST_TOO_LARGE, nil)
}

func noRoomForBody() error { return noRoom("too many request bodies in flight") }
