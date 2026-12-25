// Package faultinject arms faults on chosen RPCs for tests: fail a call before it runs, lose the
// reply of a call that already committed, cut a log page at an entry boundary. Nothing in the
// release build imports it; only the faults-tagged file of cmd/fresence-server links it into the
// test server binary that :core tests start, and an unarmed hook passes every call through.
package faultinject

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"sync"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type Kind string

const (
	// Fail returns Unavailable without running the handler.
	Fail Kind = "fail"
	// ReplyLost runs the handler to the end, then drops its reply and returns Unavailable: the
	// effect is stored, the client saw an error.
	ReplyLost Kind = "reply_lost"
	// CutPage keeps the first Keep entries of a GetLog reply and drops the rest.
	CutPage Kind = "cut_page"
)

// Fault is armed for Procedure (a method name such as "SendCommit" or a full "/pkg.Service/Method")
// and fires on the next Times calls (1 when zero).
type Fault struct {
	Procedure string `json:"procedure"`
	Kind      Kind   `json:"kind"`
	Times     int    `json:"times,omitempty"`
	Keep      int    `json:"keep,omitempty"`
}

var (
	errInjected = errors.New("injected fault")
	errBadFault = errors.New("bad fault")
)

type Injector struct {
	mu     sync.Mutex
	faults []Fault
}

func New() *Injector { return &Injector{} }

func (i *Injector) Arm(f Fault) error {
	switch f.Kind {
	case Fail, ReplyLost, CutPage:
	default:
		return fmt.Errorf("%w: kind %q", errBadFault, f.Kind)
	}
	if f.Procedure == "" || f.Keep < 0 || f.Times < 0 {
		return fmt.Errorf("%w: needs a procedure and non-negative times and keep", errBadFault)
	}
	if f.Times == 0 {
		f.Times = 1
	}
	i.mu.Lock()
	defer i.mu.Unlock()
	i.faults = append(i.faults, f)
	return nil
}

func (i *Injector) Clear() {
	i.mu.Lock()
	defer i.mu.Unlock()
	i.faults = nil
}

func (i *Injector) take(procedure string) (Fault, bool) {
	i.mu.Lock()
	defer i.mu.Unlock()
	for n := range i.faults {
		f := &i.faults[n]
		if f.Procedure != procedure && !strings.HasSuffix(procedure, "/"+f.Procedure) {
			continue
		}
		taken := *f
		if f.Times--; f.Times == 0 {
			i.faults = append(i.faults[:n], i.faults[n+1:]...)
		}
		return taken, true
	}
	return Fault{}, false
}

// Interceptor sits innermost in the chain, so the handler's own work is what the fault wraps.
func (i *Injector) Interceptor(next connect.ServerFunc) connect.ServerFunc {
	return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
		f, ok := i.take(spec.Procedure)
		if !ok {
			return next(ctx, spec, stream)
		}
		switch f.Kind {
		case Fail:
			return connect.NewError(connect.CodeUnavailable, "injected fault").WithCause(errInjected)
		case ReplyLost:
			if err := next(ctx, spec, discardReply{stream}); err != nil {
				return err
			}
			return connect.NewError(connect.CodeUnavailable, "injected fault: reply lost").WithCause(errInjected)
		case CutPage:
			return next(ctx, spec, cutPage{ServerStream: stream, keep: f.Keep})
		}
		return next(ctx, spec, stream)
	}
}

type discardReply struct{ connect.ServerStream }

func (discardReply) Send(any) error { return nil }

type cutPage struct {
	connect.ServerStream
	keep int
}

func (s cutPage) Send(msg any) error {
	if r, ok := msg.(*roomsv1.GetLogResponse); ok && len(r.GetEntries()) > s.keep {
		entries := r.GetEntries()
		r.Entries = entries[:s.keep]
	}
	return s.ServerStream.Send(msg)
}

// Route arms with POST /_fault (a JSON Fault) and clears with DELETE /_fault.
func (i *Injector) Route() platform.Route {
	return platform.Route{Pattern: "/_fault", Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case http.MethodPost:
			var f Fault
			if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&f); err != nil {
				http.Error(w, err.Error(), http.StatusBadRequest)
				return
			}
			if err := i.Arm(f); err != nil {
				http.Error(w, err.Error(), http.StatusBadRequest)
				return
			}
		case http.MethodDelete:
			i.Clear()
		default:
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})}
}

// Module adds the injector to the server: its interceptor joins the chain and its route is mounted.
var Module = fx.Module("faultinject",
	fx.Provide(
		New,
		fx.Annotate(func(i *Injector) connect.ServerInterceptor { return i.Interceptor }, fx.ResultTags(`group:"interceptors"`)),
	),
	platform.ProvideRoute((*Injector).Route),
)
