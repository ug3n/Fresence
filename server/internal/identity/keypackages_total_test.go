package identity_test

import (
	"crypto/rand"
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"
	"google.golang.org/protobuf/types/known/timestamppb"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestKeyPackagesOfAccountsMadeByOneAddressInAnHourAreCapped(t *testing.T) {
	t.Parallel()
	const accounts, devices, total = 5, 9, 4 << 20
	w := newWorldOn(t, limited(t, false), &fakeClock{now: time.Now()},
		fx.Supply(&identity.Tuning{KeyPackageTotal: total}))
	batch := make([][]byte, 64)
	for i := range batch {
		batch[i] = make([]byte, 1280)
		_, _ = rand.Read(batch[i])
	}
	publish := &identityv1.PublishKeyPackagesRequest{KeyPackages: batch}
	lastResort := &identityv1.PublishKeyPackagesRequest{LastResortKeyPackage: batch[0]}
	refused := 0
	var lastToken string
	for a := range accounts {
		owner := testkit.NewDevice("owner" + strconv.Itoa(a))
		c := testkit.NewChain(t)
		account := w.create(c, owner)
		for i := range devices {
			w.clock.Advance(time.Second)
			d := testkit.NewDevice("d" + strconv.Itoa(a) + "-" + strconv.Itoa(i))
			w.mustAppend(c, owner, testkit.AddDevice(d))
			lastToken = w.token(d, account)
			for range 2 {
				_, err := w.accounts.PublishKeyPackages(w.as(lastToken), publish)
				if err == nil {
					continue
				}
				platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_quota")
				refused++
				if _, err := w.accounts.PublishKeyPackages(w.as(lastToken), lastResort); err != nil {
					t.Fatalf("a last resort KeyPackage alone after a refusal: %v", err)
				}
			}
		}
	}
	var held int64
	w.scan("SELECT coalesce(sum(octet_length(key_package)), 0)::bigint FROM identity.key_packages", &held)
	if refused == 0 || held > total {
		t.Fatalf("one address stored %d bytes of KeyPackages under a total of %d, %d publishes refused", held, total, refused)
	}
	w.counterMatches()
	if _, err := w.accounts.DeleteStaleKeyPackages(w.as(lastToken), &identityv1.DeleteStaleKeyPackagesRequest{
		CreatedBefore: timestamppb.New(w.clock.Now().Add(time.Hour)),
	}); err != nil {
		t.Fatal(err)
	}
	w.counterMatches()
}

func (w *world) counterMatches() {
	w.t.Helper()
	var drift int64
	w.scan(`SELECT (bytes - (SELECT coalesce(sum(octet_length(key_package)), 0) FROM identity.key_packages))::bigint
		FROM identity.key_package_usage`, &drift)
	if drift != 0 {
		w.t.Fatalf("the counter of KeyPackage bytes is off by %d", drift)
	}
}
