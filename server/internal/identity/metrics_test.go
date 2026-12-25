package identity_test

import (
	"io"
	"net/http"
	"strconv"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	appendLink    = identityv1connect.AccountServiceAppendLinkProcedure
	createAccount = identityv1connect.AccountServiceCreateAccountProcedure
)

var serverFaultCodes = []string{"unknown", "internal", "data_loss", "unavailable"}

type metricsWorld struct {
	*world
	registry *prometheus.Registry
}

func newMetricsWorld(t *testing.T) *metricsWorld {
	t.Helper()
	m := &metricsWorld{}
	m.world = newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&m.registry))
	return m
}

func (m *metricsWorld) calls(t *testing.T, procedure, code string) float64 {
	t.Helper()
	n, _ := platformtest.Sample(t, m.registry, "fresence_rpc_calls_total", map[string]string{"procedure": procedure, "code": code})
	return n
}

func (m *metricsWorld) serverFaults(t *testing.T, procedure string) float64 {
	t.Helper()
	total := 0.0
	for _, code := range serverFaultCodes {
		total += m.calls(t, procedure, code)
	}
	return total
}

func (m *metricsWorld) devices(t *testing.T, platform, version string) (float64, bool) {
	t.Helper()
	return platformtest.Sample(t, m.registry, "fresence_devices_live", map[string]string{"platform": platform, "version": version})
}

func (m *metricsWorld) scrape(t *testing.T) string {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, m.app.MetricsURL+"/metrics", nil)
	if err != nil {
		t.Fatal(err)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	body, err := io.ReadAll(res.Body)
	if err != nil {
		t.Fatal(err)
	}
	if res.StatusCode != http.StatusOK {
		t.Fatalf("/metrics answered %d", res.StatusCode)
	}
	return string(body)
}

// signInAs signs the device in announcing client in the Fresence-Client header; an empty client sends none.
func (m *metricsWorld) signInAs(client string, device testkit.Device, account []byte) error {
	m.t.Helper()
	nonce, err := m.sessions.Challenge(m.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		m.t.Fatal(err)
	}
	proof, sig := testkit.Proof(m.t, device, account, nonce.GetNonce(), platformtest.Origin)
	ctx, info := connect.NewClientContext(m.t.Context())
	if client != "" {
		info.RequestHeader().Set(platform.ClientHeader, client)
	}
	_, err = m.sessions.SignIn(ctx, &identityv1.SignInRequest{DeviceId: device.ID(), Proof: proof, Sig: sig})
	return err
}

func (m *metricsWorld) account(label string) (testkit.Device, []byte) {
	m.t.Helper()
	device := testkit.NewDevice(label)
	return device, m.create(testkit.NewChain(m.t), device)
}

func TestRefusedCallCountsUnderItsCodeAndIsNotAServerFault(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(b))
	w.mustAppend(c, a, testkit.Revoke(b))

	platformtest.Expect(t, w.tryAppend(c, b, testkit.AddDevice(testkit.NewDevice("friend"))), connect.CodePermissionDenied, "signer_inactive")

	if got := w.calls(t, appendLink, "permission_denied"); got != 1 {
		t.Fatalf("permission_denied calls of AppendLink: %v, want 1", got)
	}
	if got := w.calls(t, appendLink, "ok"); got != 2 {
		t.Fatalf("ok calls of AppendLink: %v, want 2", got)
	}
	if got := w.serverFaults(t, appendLink); got != 0 {
		t.Fatalf("%v server faults of AppendLink after a refusal", got)
	}
}

func TestInternalErrorCountsAsAServerFaultOfItsProcedure(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	c := testkit.NewChain(t)
	owner := testkit.NewDevice("a")
	c.Add(owner, testkit.Genesis(owner))
	w.app.DB.Down()

	_, err := w.accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(c.Links[0])})

	if connect.CodeOf(err) != connect.CodeInternal {
		t.Fatalf("create account with the database down: %v, want internal", err)
	}
	if got := w.calls(t, createAccount, "internal"); got != 1 {
		t.Fatalf("internal calls of CreateAccount: %v, want 1", got)
	}
	if got := w.serverFaults(t, createAccount); got != 1 {
		t.Fatalf("%v server faults of CreateAccount, want 1", got)
	}
}

func TestUnaryCallsAreTimedByProcedureInFewBuckets(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	w.account("a")

	count, sum, ok := platformtest.Observations(t, w.registry, "fresence_rpc_duration_seconds", map[string]string{"procedure": createAccount})
	if !ok || count != 1 || sum <= 0 {
		t.Fatalf("CreateAccount duration: count %d, sum %v, present %v, want one positive observation", count, sum, ok)
	}
	buckets := 0
	for line := range strings.SplitSeq(w.scrape(t), "\n") {
		if strings.HasPrefix(line, `fresence_rpc_duration_seconds_bucket{procedure="`+createAccount+`"`) {
			buckets++
		}
	}
	if buckets < 10 || buckets > 12 {
		t.Fatalf("%d duration buckets, want 10-12 covering 5 ms to 10 s", buckets)
	}
}

func TestUnknownProcedureAddsNoSeries(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	w.account("a")
	before := w.scrape(t)

	for _, path := range []string{"/fresence.identity.v1.AccountService/NoSuchMethod", "/evil.Service/Method", "/random-" + strings.Repeat("x", 100)} {
		req, err := http.NewRequestWithContext(t.Context(), http.MethodPost, w.app.URL+path, strings.NewReader("{}"))
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Content-Type", "application/json")
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
	}

	after := w.scrape(t)
	if strings.Contains(after, "NoSuchMethod") || strings.Contains(after, "evil.Service") || strings.Contains(after, "xxxx") {
		t.Fatal("an unmounted path reached a label")
	}
	if seriesOf(before, "fresence_rpc_") != seriesOf(after, "fresence_rpc_") {
		t.Fatal("unmounted paths changed the rpc series")
	}
}

func seriesOf(body, prefix string) int {
	n := 0
	for line := range strings.SplitSeq(body, "\n") {
		if strings.HasPrefix(line, prefix) {
			n++
		}
	}
	return n
}

func TestLiveDevicesAreCountedByNormalizedClient(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	for _, client := range []string{"android/0.31.0-rc1", "android/0.31.0", "desktop-linux/0.30.1+build5", "mars-rover/1.2.3", ""} {
		device, account := w.account(client + "-device")
		if err := w.signInAs(client, device, account); err != nil {
			t.Fatal(err)
		}
	}

	for _, want := range []struct {
		platform, version string
		devices           float64
	}{{"android", "0.31.0", 2}, {"desktop-linux", "0.30.1", 1}, {"other", "1.2.3", 1}, {"", "", 1}} {
		if got, ok := w.devices(t, want.platform, want.version); !ok || got != want.devices {
			t.Fatalf("devices of %q %q: %v (present %v), want %v", want.platform, want.version, got, ok, want.devices)
		}
	}
	if body := w.scrape(t); strings.Contains(body, "rc1") || strings.Contains(body, "build5") {
		t.Fatalf("a prerelease or build suffix reached /metrics: %s", body)
	}
}

func TestOversizedClientHeaderNeverReachesALabel(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	device, account := w.account("a")

	err := w.signInAs("android/0.31.0-"+strings.Repeat("x", 1<<20), device, account)

	if connect.CodeOf(err) != connect.CodeInvalidArgument {
		t.Fatalf("sign in with a 1 MB client header: %v, want invalid argument", err)
	}
	if body := w.scrape(t); strings.Contains(body, "xxxx") || len(body) > 1<<16 {
		t.Fatalf("a client header reached /metrics (%d bytes)", len(body))
	}
	if _, ok := w.devices(t, "", ""); ok {
		t.Fatal("a refused sign-in counts as a live device")
	}
}

func TestClientWithoutDevicesLeavesTheSeries(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	w := &metricsWorld{}
	w.world = newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&w.registry, &eraser))
	old, oldAccount := w.account("old")
	if err := w.signInAs("android/0.30.0", old, oldAccount); err != nil {
		t.Fatal(err)
	}
	current, currentAccount := w.account("current")
	if err := w.signInAs("android/0.31.0", current, currentAccount); err != nil {
		t.Fatal(err)
	}

	if err := eraser.Erase(t.Context(), oldAccount); err != nil {
		t.Fatal(err)
	}

	if _, ok := w.devices(t, "android", "0.30.0"); ok {
		t.Fatal("the series of a client without devices is still exported")
	}
	if got, ok := w.devices(t, "android", "0.31.0"); !ok || got != 1 {
		t.Fatalf("devices of android 0.31.0: %v (present %v), want 1", got, ok)
	}
}

func TestVersionLabelsAreBoundedPerPlatform(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	const clients = 12
	for minor := range clients {
		device, account := w.account("device-" + strconv.Itoa(minor))
		if err := w.signInAs("android/0."+strconv.Itoa(100+minor)+".0", device, account); err != nil {
			t.Fatal(err)
		}
	}

	families, err := w.registry.Gather()
	if err != nil {
		t.Fatal(err)
	}
	versions := map[string]float64{}
	for _, f := range families {
		if f.GetName() != "fresence_devices_live" {
			continue
		}
		for _, m := range f.GetMetric() {
			labels := map[string]string{}
			for _, l := range m.GetLabel() {
				labels[l.GetName()] = l.GetValue()
			}
			versions[labels["platform"]+"/"+labels["version"]] = m.GetGauge().GetValue()
		}
	}
	if len(versions) != 9 {
		t.Fatalf("%d series for %d versions of one platform: %v, want 8 versions and an overflow", len(versions), clients, versions)
	}
	if got := versions["android/other"]; got != clients-8 {
		t.Fatalf("overflow series counts %v devices, want %d: %v", got, clients-8, versions)
	}
}

func TestReplicasAgreeOnLiveDevices(t *testing.T) {
	t.Parallel()
	w := newMetricsWorld(t)
	var second *prometheus.Registry
	if _, err := platformtest.Start(t, w.deps, identity.Module, fx.Populate(&second)); err != nil {
		t.Fatal(err)
	}
	device, account := w.account("a")

	if err := w.signInAs("android/0.31.0", device, account); err != nil {
		t.Fatal(err)
	}

	for name, registry := range map[string]*prometheus.Registry{"first": w.registry, "second": second} {
		got, ok := platformtest.Sample(t, registry, "fresence_devices_live", map[string]string{"platform": "android", "version": "0.31.0"})
		if !ok || got != 1 {
			t.Fatalf("%s replica: %v devices (present %v), want 1", name, got, ok)
		}
	}
}
