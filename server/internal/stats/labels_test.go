package stats_test

import (
	"encoding/hex"
	"net"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"testing"

	dto "github.com/prometheus/client_model/go"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const maxSeriesOfOneLabelValue = 8

var (
	allowedLabels = []string{"procedure", "code", "kind", "platform", "version", "reason", "result", "limit", "consumer", "route", "status"}
	longHex       = regexp.MustCompile(`[0-9a-f]{32,}`)
)

var operationalMetrics = []string{
	"fresence_rpc_calls_total", "fresence_rpc_duration_seconds", "fresence_delivery_lag_seconds",
	"fresence_outbox_pending", "fresence_outbox_oldest_seconds", "fresence_streams_open",
	"fresence_devices_live", "fresence_accounts_online", "fresence_activity_failures_total", "fresence_spans_dropped_total",
	"fresence_db_pool_acquired", "fresence_db_pool_wait_seconds_total",
	"fresence_bus_handled_total", "fresence_bus_retries_total", "fresence_bus_dead_total", "fresence_bus_handle_seconds",
	"fresence_bus_backlog", "fresence_http_requests_total", "fresence_http_request_duration_seconds",
}

var removedUsageMetrics = []string{
	"fresence_accounts", "fresence_devices_active", "fresence_rooms", "fresence_media_bytes",
	"fresence_accounts_created_total", "fresence_rooms_created_total",
}

func leaksIdentity(value string, secrets []string) bool {
	if longHex.MatchString(value) || net.ParseIP(value) != nil || strings.Contains(value, "127.0.0.1") {
		return true
	}
	return slices.ContainsFunc(secrets, func(s string) bool { return strings.Contains(value, s) })
}

func TestNoMetricLabelHoldsAnIdentityOrAnAddress(t *testing.T) {
	t.Parallel()
	w := newWorld(t, func(d *platformtest.Deps) { d.Spans = platformtest.NewSpans() })
	alice, bob := w.register("alice"), w.register("bob")
	log := w.newRoom(alice)
	w.join(log, alice, bob)
	w.pairDevice(alice)
	w.openStream(alice)
	if err := w.putCard(alice, log, 1); err != nil {
		t.Fatal(err)
	}
	w.upload(alice, log.RoomID(), []byte("not really a photo"))
	if _, err := w.rooms.ListRooms(t.Context(), &roomsv1.ListRoomsRequest{}); err == nil {
		t.Fatal("an anonymous call to an authenticated method succeeded")
	}
	w.awaitKinds(alice, "seen", "card_updated", "media_uploaded")
	for i := range maxSeriesOfOneLabelValue + 4 {
		visitor := w.register("visitor-" + strconv.Itoa(i))
		w.signInAs(visitor, "android/0."+strconv.Itoa(200+i)+".0")
	}
	secrets := []string{
		hex.EncodeToString(alice.actor.Account), hex.EncodeToString(alice.actor.Device()), hex.EncodeToString(log.RoomID()),
		hex.EncodeToString(bob.actor.Account), alice.token,
	}

	families, err := w.registry.Gather()
	if err != nil {
		t.Fatal(err)
	}
	names := map[string]bool{}
	for _, f := range families {
		names[f.GetName()] = true
		for _, m := range f.GetMetric() {
			for _, l := range m.GetLabel() {
				if strings.HasPrefix(f.GetName(), "fresence_") && !slices.Contains(allowedLabels, l.GetName()) {
					t.Errorf("%s has label %s", f.GetName(), l.GetName())
				}
				if leaksIdentity(l.GetValue(), secrets) {
					t.Errorf("%s label %s=%q looks like an id or an address", f.GetName(), l.GetName(), l.GetValue())
				}
			}
		}
	}
	assertVersionsBounded(t, families)
	for _, name := range operationalMetrics {
		if !names[name] {
			t.Errorf("%s is not in the registry after real use", name)
		}
	}
	for _, name := range removedUsageMetrics {
		if names[name] {
			t.Errorf("%s is still exported, daily stats carry it now", name)
		}
	}
}

func assertVersionsBounded(t *testing.T, families []*dto.MetricFamily) {
	t.Helper()
	for _, f := range families {
		if f.GetName() == "fresence_devices_live" && len(f.GetMetric()) > maxSeriesOfOneLabelValue+1 {
			t.Errorf("fresence_devices_live has %d series for one platform, want at most %d versions and an overflow", len(f.GetMetric()), maxSeriesOfOneLabelValue)
		}
	}
}
