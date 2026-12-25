package platform

import (
	"context"
	"net/http"
	"net/netip"
	"slices"
	"strings"

	"connectrpc.com/connect/v2"
)

const unknownNetwork = "unknown"

// ClientAddress resolves who is calling, trusting X-Forwarded-For only from configured proxies.
type ClientAddress struct {
	trusted []netip.Prefix
}

func NewClientAddress(cfg Config) ClientAddress {
	return ClientAddress{trusted: cfg.TrustedProxies}
}

// Network returns the rate-limit key of the caller of ctx: the IPv4 address or the IPv6 /64.
func (c ClientAddress) Network(ctx context.Context) string {
	return NetworkKey(c.client(ctx))
}

// Networks returns the rate-limit keys of the caller from the narrowest: the IPv4 address, or the
// IPv6 /64 and the /48 of the site that hands out /64s.
func (c ClientAddress) Networks(ctx context.Context) []string {
	return networksOf(c.client(ctx))
}

// RequestNetworks is Networks for a raw HTTP route, where the caller is the request itself.
func (c ClientAddress) RequestNetworks(r *http.Request) []string {
	return networksOf(ResolveClient(r.RemoteAddr, r.Header.Values("X-Forwarded-For"), c.trusted))
}

func networksOf(addr netip.Addr) []string {
	if !addr.IsValid() || addr.Is4() {
		return []string{NetworkKey(addr)}
	}
	site, _ := addr.Prefix(48)
	return []string{NetworkKey(addr), site.String()}
}

func (c ClientAddress) client(ctx context.Context) netip.Addr {
	info, ok := connect.CallInfoForServerContext(ctx)
	if !ok {
		return netip.Addr{}
	}
	forwarded := info.RequestHeader().Values("X-Forwarded-For")
	return ResolveClient(info.PeerAddr, forwarded, c.trusted)
}

// ResolveClient returns the client behind peer ("ip:port"). When peer is a trusted proxy the
// client is the rightmost forwarded address that is not itself a trusted proxy; otherwise it is
// the peer. An invalid Addr means the peer is unknown.
func ResolveClient(peer string, forwarded []string, trusted []netip.Prefix) netip.Addr {
	addr := parsePeer(peer)
	if !addr.IsValid() || !isTrusted(addr, trusted) {
		return addr
	}
	var chain []string
	for _, line := range forwarded {
		for entry := range strings.SplitSeq(line, ",") {
			chain = append(chain, strings.TrimSpace(entry))
		}
	}
	for i, entry := range slices.Backward(chain) {
		hop, err := netip.ParseAddr(entry)
		if err != nil {
			return addr
		}
		hop = hop.Unmap()
		if !isTrusted(hop, trusted) || i == 0 {
			return hop
		}
	}
	return addr
}

func parsePeer(peer string) netip.Addr {
	if ap, err := netip.ParseAddrPort(peer); err == nil {
		return ap.Addr().Unmap()
	}
	if a, err := netip.ParseAddr(peer); err == nil {
		return a.Unmap()
	}
	return netip.Addr{}
}

func isTrusted(addr netip.Addr, trusted []netip.Prefix) bool {
	for _, p := range trusted {
		if p.Contains(addr) {
			return true
		}
	}
	return false
}

// NetworkKey is the IPv4 address or the IPv6 /64 of addr.
func NetworkKey(addr netip.Addr) string {
	switch {
	case !addr.IsValid():
		return unknownNetwork
	case addr.Is4():
		return addr.String()
	default:
		prefix, _ := addr.Prefix(64)
		return prefix.String()
	}
}
