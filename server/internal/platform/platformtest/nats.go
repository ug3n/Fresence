package platformtest

import (
	"net"
	"strconv"
	"testing"
	"time"

	"github.com/nats-io/nats-server/v2/server"
)

type NATSServer struct {
	t    *testing.T
	opts server.Options
	srv  *server.Server
}

// NATS starts an in-process nats-server with JetStream on a temporary directory. Shutdown and
// Start keep the port and the store, so a restart keeps streams and their messages.
func NATS(t *testing.T) *NATSServer {
	t.Helper()
	n := &NATSServer{t: t, opts: server.Options{
		Host:      "127.0.0.1",
		Port:      server.RANDOM_PORT,
		JetStream: true,
		StoreDir:  t.TempDir(),
		NoLog:     true,
		NoSigs:    true,
	}}
	n.Start()
	if addr, ok := n.srv.Addr().(*net.TCPAddr); ok {
		n.opts.Port = addr.Port
	}
	t.Cleanup(n.Shutdown)
	return n
}

func (n *NATSServer) Start() {
	n.t.Helper()
	opts := n.opts
	srv, err := server.NewServer(&opts)
	if err != nil {
		n.t.Fatal(err)
	}
	srv.Start()
	if !srv.ReadyForConnections(10 * time.Second) {
		n.t.Fatal("platformtest: nats-server not ready")
	}
	n.srv = srv
}

func (n *NATSServer) Shutdown() {
	if n.srv != nil {
		n.srv.Shutdown()
		n.srv.WaitForShutdown()
		n.srv = nil
	}
}

// NumSubscriptions is the number of subscriptions the server holds across all connections.
func (n *NATSServer) NumSubscriptions() int { return int(n.srv.NumSubscriptions()) }

func (n *NATSServer) URL() string {
	return "nats://" + net.JoinHostPort(n.opts.Host, strconv.Itoa(n.opts.Port))
}
