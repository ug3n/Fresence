package domain_test

import (
	"errors"
	"strconv"
	"testing"

	"github.com/ug3n/Fresence/server/internal/identity/internal/domain"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"

	"github.com/ug3n/Fresence/protocol/go/chain"
)

func load(t *testing.T, c *testkit.Chain) *domain.Account {
	t.Helper()
	a, err := domain.LoadAccount(c.Links)
	if err != nil {
		t.Fatal(err)
	}
	return a
}

func TestDeviceQuota(t *testing.T) {
	t.Parallel()
	owner := testkit.NewDevice("owner")
	c := testkit.NewChain(t).Add(owner, testkit.Genesis(owner))
	for i := 1; i < domain.MaxDevices; i++ {
		c.Add(owner, testkit.AddDevice(testkit.NewDevice(strconv.Itoa(i))))
	}
	account := load(t, c)
	if _, err := account.Append(c.Sign(owner, testkit.AddDevice(testkit.NewDevice("eleventh")))); !errors.Is(err, domain.ErrDeviceQuota) {
		t.Fatalf("eleventh device: got %v, want the device quota error", err)
	}
}

func TestChainLengthQuotaLeavesRevokeAndClose(t *testing.T) {
	t.Parallel()
	owner, second := testkit.NewDevice("owner"), testkit.NewDevice("second")
	c := testkit.NewChain(t).Add(owner, testkit.Genesis(owner)).Add(owner, testkit.AddDevice(second))
	for i := 0; len(c.Links) < domain.MaxChainLinks; i++ {
		filler := testkit.NewDevice("filler" + strconv.Itoa(i))
		c.Add(owner, testkit.AddDevice(filler)).Add(owner, testkit.Revoke(filler))
	}
	for _, tc := range []struct {
		name string
		body testkit.Body
		want error
	}{
		{"device", testkit.AddDevice(testkit.NewDevice("third")), domain.ErrChainQuota},
		{"revoke", testkit.Revoke(second), nil},
		{"close", testkit.Close(), nil},
	} {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			if _, err := load(t, c).Append(c.Sign(owner, tc.body)); !errors.Is(err, tc.want) {
				t.Fatalf("link %d: got %v, want %v", domain.MaxChainLinks, err, tc.want)
			}
		})
	}
}

func TestNothingAppendsAfterClose(t *testing.T) {
	t.Parallel()
	owner := testkit.NewDevice("owner")
	c := testkit.NewChain(t).Add(owner, testkit.Genesis(owner)).Add(owner, testkit.Close())
	account := load(t, c)
	if !account.Closed() || account.CanSignIn(owner.ID()) {
		t.Fatal("a closed account must refuse sign-in")
	}
	_, err := account.Append(c.Sign(owner, testkit.AddDevice(testkit.NewDevice("late"))))
	var violation *chain.Violation
	if !errors.As(err, &violation) || violation.Rule != chain.RuleClosed {
		t.Fatalf("got %v, want the closed rule", err)
	}
}

func TestNewAccountRequiresSignedGenesis(t *testing.T) {
	t.Parallel()
	owner, other := testkit.NewDevice("owner"), testkit.NewDevice("other")
	c := testkit.NewChain(t)
	good := c.Sign(owner, testkit.Genesis(owner))
	account, err := domain.NewAccount(good)
	if err != nil {
		t.Fatal(err)
	}
	if string(account.ID()) != string(chain.AccountID(good)) {
		t.Fatal("account id is not derived from the genesis link")
	}
	if _, err := domain.NewAccount(c.Sign(other, testkit.Genesis(owner))); err == nil {
		t.Fatal("genesis signed by another key accepted")
	}
}
