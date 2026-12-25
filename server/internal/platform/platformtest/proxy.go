package platformtest

import (
	"context"
	"errors"
	"net"
	"sync"
	"testing"
)

type proxyState int

const (
	proxyUp proxyState = iota
	proxyDown
	proxyHung
)

// Proxy forwards TCP to a dependency and can take it down or make it hang, to test how the app
// behaves when Postgres or NATS fails.
type Proxy struct {
	target string
	ln     net.Listener

	mu      sync.Mutex
	state   proxyState
	resumed chan struct{}
	conns   map[net.Conn]struct{}
}

func NewProxy(t *testing.T, target string) *Proxy {
	t.Helper()
	ln, err := new(net.ListenConfig).Listen(t.Context(), "tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	p := &Proxy{target: target, ln: ln, resumed: make(chan struct{}), conns: map[net.Conn]struct{}{}}
	close(p.resumed)
	go p.accept()
	t.Cleanup(func() {
		ln.Close()
		p.Up()
		p.closeAll()
	})
	return p
}

func (p *Proxy) Addr() string { return p.ln.Addr().String() }

// Down closes every connection and refuses new ones.
func (p *Proxy) Down() {
	p.set(proxyDown)
	p.closeAll()
}

// Hang keeps connections open but stops forwarding bytes in both directions.
func (p *Proxy) Hang() { p.set(proxyHung) }

func (p *Proxy) Up() { p.set(proxyUp) }

func (p *Proxy) set(s proxyState) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.state == proxyHung && s != proxyHung {
		close(p.resumed)
	}
	if s == proxyHung && p.state != proxyHung {
		p.resumed = make(chan struct{})
	}
	p.state = s
}

func (p *Proxy) gate() (proxyState, <-chan struct{}) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.state, p.resumed
}

func (p *Proxy) closeAll() {
	p.mu.Lock()
	defer p.mu.Unlock()
	for c := range p.conns {
		c.Close()
	}
	clear(p.conns)
}

func (p *Proxy) track(c net.Conn) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.state == proxyDown {
		return false
	}
	p.conns[c] = struct{}{}
	return true
}

func (p *Proxy) accept() {
	for {
		client, err := p.ln.Accept()
		if errors.Is(err, net.ErrClosed) {
			return
		}
		if err != nil {
			continue
		}
		go p.serve(client)
	}
}

func (p *Proxy) serve(client net.Conn) {
	if !p.track(client) {
		client.Close()
		return
	}
	server, err := new(net.Dialer).DialContext(context.Background(), "tcp", p.target)
	if err != nil || !p.track(server) {
		client.Close()
		return
	}
	go p.pipe(server, client)
	p.pipe(client, server)
}

func (p *Proxy) pipe(dst, src net.Conn) {
	defer dst.Close()
	defer src.Close()
	buf := make([]byte, 32<<10)
	for {
		n, err := src.Read(buf)
		if n > 0 {
			if state, resumed := p.gate(); state == proxyHung {
				<-resumed
			}
			if _, werr := dst.Write(buf[:n]); werr != nil {
				return
			}
		}
		if err != nil {
			return
		}
	}
}
