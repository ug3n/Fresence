package platform

import (
	"cmp"
	"net/netip"
	"reflect"
	"strings"
	"testing"
)

func TestLoadConfigReadsAccessSettings(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{
		"FRESENCE_ORIGIN":             "https://fresence.example",
		"FRESENCE_TRUSTED_PROXIES":    "10.0.0.0/8, 2001:db8::1",
		"FRESENCE_MIN_CLIENT":         "android=0.30.0,desktop-linux=1.2.3",
		"FRESENCE_REGISTRATION_LIMIT": "9",
	}))
	if err != nil {
		t.Fatal(err)
	}
	wantProxies := []netip.Prefix{netip.MustParsePrefix("10.0.0.0/8"), netip.MustParsePrefix("2001:db8::1/128")}
	if !reflect.DeepEqual(cfg.TrustedProxies, wantProxies) {
		t.Errorf("trusted proxies %v, want %v", cfg.TrustedProxies, wantProxies)
	}
	wantMin := map[string]Version{"android": {0, 30, 0, ""}, "desktop-linux": {1, 2, 3, ""}}
	if !reflect.DeepEqual(cfg.MinClient, wantMin) {
		t.Errorf("min client %v, want %v", cfg.MinClient, wantMin)
	}
	if cfg.Origin != "https://fresence.example" || cfg.RegistrationLimit != 9 {
		t.Errorf("origin %q limit %d", cfg.Origin, cfg.RegistrationLimit)
	}
}

func TestLoadConfigNamesInvalidAccessVariable(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct{ key, value string }{
		{"FRESENCE_TRUSTED_PROXIES", "not-an-ip"},
		{"FRESENCE_MIN_CLIENT", "ios=1.0.0"},
		{"FRESENCE_MIN_CLIENT", "android=latest"},
		{"FRESENCE_REGISTRATION_LIMIT", "0"},
		{"FRESENCE_REGISTRATION_LIMIT", "many"},
	} {
		_, err := LoadConfig(env(map[string]string{tc.key: tc.value}))
		if err == nil || !strings.Contains(err.Error(), tc.key) {
			t.Errorf("%s=%s: got %v, want an error naming %s", tc.key, tc.value, err, tc.key)
		}
	}
}

func TestParseVersion(t *testing.T) {
	t.Parallel()
	for in, want := range map[string]Version{"0.30.0": {0, 30, 0, ""}, "1.2.3-rc1": {1, 2, 3, "rc1"}, "4.5.6+build7": {4, 5, 6, ""}, "1.0.0-rc.1+b": {1, 0, 0, "rc.1"}} {
		if got, err := ParseVersion(in); err != nil || got != want {
			t.Errorf("%s: got %v %v, want %v", in, got, err, want)
		}
	}
	for _, in := range []string{"", "1.2", "1.2.3.4", "a.b.c", "1.-2.3", "1.2.3-", "1.2.3-rc..1", "1.2.3-r_c"} {
		if _, err := ParseVersion(in); err == nil {
			t.Errorf("%q parsed, want an error", in)
		}
	}
	if (Version{0, 9, 0, ""}).Compare(Version{0, 10, 0, ""}) >= 0 {
		t.Error("0.9.0 must be older than 0.10.0")
	}
}

func TestVersionPrecedence(t *testing.T) {
	t.Parallel()
	ascending := []string{
		"0.30.0-alpha", "0.30.0-alpha.1", "0.30.0-alpha.beta", "0.30.0-beta", "0.30.0-beta.2", "0.30.0-beta.11",
		"0.30.0-rc.1", "0.30.0", "0.30.1-rc1", "0.30.1",
	}
	for i, lo := range ascending {
		for j, hi := range ascending {
			a, err := ParseVersion(lo)
			if err != nil {
				t.Fatal(err)
			}
			b, err := ParseVersion(hi)
			if err != nil {
				t.Fatal(err)
			}
			if got, want := a.Compare(b), cmp.Compare(i, j); got != want {
				t.Errorf("%s vs %s: got %d, want %d", lo, hi, got, want)
			}
		}
	}
}
