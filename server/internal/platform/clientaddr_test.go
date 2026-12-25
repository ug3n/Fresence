package platform

import (
	"net/netip"
	"testing"
)

func TestResolveClient(t *testing.T) {
	t.Parallel()
	proxies := []netip.Prefix{netip.MustParsePrefix("10.0.0.0/8"), netip.MustParsePrefix("fd00::/8")}
	for _, tc := range []struct {
		name      string
		peer      string
		forwarded []string
		want      string
	}{
		{"direct client", "203.0.113.7:5000", nil, "203.0.113.7"},
		{"forged header from an untrusted peer", "203.0.113.7:5000", []string{"198.51.100.1"}, "203.0.113.7"},
		{"trusted proxy forwards the client", "10.0.0.2:443", []string{"198.51.100.1"}, "198.51.100.1"},
		{"client-supplied entry stays left of the proxy's", "10.0.0.2:443", []string{"1.1.1.1, 198.51.100.1"}, "198.51.100.1"},
		{"chain of trusted proxies", "10.0.0.2:443", []string{"198.51.100.1, 10.0.0.9"}, "198.51.100.1"},
		{"header on two lines", "10.0.0.2:443", []string{"1.1.1.1", "198.51.100.1"}, "198.51.100.1"},
		{"trusted proxy without header", "10.0.0.2:443", nil, "10.0.0.2"},
		{"unparseable entry", "10.0.0.2:443", []string{"nonsense"}, "10.0.0.2"},
		{"ipv6 client", "[fd00::1]:443", []string{"2001:db8:1:2:3:4:5:6"}, "2001:db8:1:2:3:4:5:6"},
		{"ipv4 mapped peer", "[::ffff:10.0.0.2]:443", []string{"198.51.100.1"}, "198.51.100.1"},
		{"no peer", "", []string{"198.51.100.1"}, ""},
	} {
		got := ResolveClient(tc.peer, tc.forwarded, proxies)
		if tc.want == "" && got.IsValid() || tc.want != "" && got.String() != tc.want {
			t.Errorf("%s: got %v, want %q", tc.name, got, tc.want)
		}
	}
}

func TestNetworkKey(t *testing.T) {
	t.Parallel()
	for in, want := range map[string]string{
		"203.0.113.7":                "203.0.113.7",
		"2001:db8:1:2:aaaa:bbbb:c:d": "2001:db8:1:2::/64",
		"2001:db8:1:2:ffff:ffff:f:f": "2001:db8:1:2::/64",
		"2001:db8:1:3:aaaa:bbbb:c:d": "2001:db8:1:3::/64",
	} {
		if got := NetworkKey(netip.MustParseAddr(in)); got != want {
			t.Errorf("%s: got %s, want %s", in, got, want)
		}
	}
	if got := NetworkKey(netip.Addr{}); got != "unknown" {
		t.Errorf("no address: got %s, want unknown", got)
	}
}
