package identity_test

import (
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/types/known/timestamppb"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestOneAccountCannotRepeatKeyPackageCallsWithoutLimit(t *testing.T) {
	t.Parallel()
	const devices, callsEach = 10, 6
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	owner := testkit.NewDevice("owner")
	c := testkit.NewChain(t)
	account := w.create(c, owner)
	tokens := []string{w.token(owner, account)}
	for i := range devices - 1 {
		clock.Advance(3 * time.Second)
		d := testkit.NewDevice("d" + strconv.Itoa(i))
		w.mustAppend(c, owner, testkit.AddDevice(d))
		tokens = append(tokens, w.token(d, account))
	}
	publish := func(token string) error {
		_, err := w.accounts.PublishKeyPackages(w.as(token), &identityv1.PublishKeyPackagesRequest{KeyPackages: [][]byte{{1}}})
		return err
	}
	deleteStale := func(token string) error {
		_, err := w.accounts.DeleteStaleKeyPackages(w.as(token), &identityv1.DeleteStaleKeyPackagesRequest{
			CreatedBefore: timestamppb.New(clock.Now().Add(-time.Hour)),
		})
		return err
	}

	for _, token := range tokens {
		for i := range callsEach {
			call := publish
			if i%2 == 1 {
				call = deleteStale
			}
			if err := call(token); err != nil {
				t.Fatalf("ten devices publishing at once are refused: %v", err)
			}
		}
	}
	for _, err := range []error{publish(tokens[0]), deleteStale(tokens[1])} {
		platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
		if wait := platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]; wait != "1000" {
			t.Fatalf("retry_after_ms %q, want 1000", wait)
		}
	}
	other := testkit.NewDevice("other")
	if err := publish(w.token(other, w.create(testkit.NewChain(t), other))); err != nil {
		t.Fatalf("another account is refused: %v", err)
	}
	clock.Advance(time.Second)
	if err := publish(tokens[0]); err != nil {
		t.Fatalf("refused after the wait it was told: %v", err)
	}
}
