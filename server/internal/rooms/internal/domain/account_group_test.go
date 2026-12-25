package domain_test

import (
	"bytes"
	"encoding/hex"
	"testing"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

func TestAccountGroupIsTheHashTheClientDerives(t *testing.T) {
	t.Parallel()
	account := bytes.Repeat([]byte{1}, 32)
	group, err := hex.DecodeString("8c936bf427a11b282af5207c0efd1946fc8bb81a00c960ffd69c8e4cf854c779")
	if err != nil {
		t.Fatal(err)
	}

	if !domain.IsAccountGroup(group, account) {
		t.Fatal("the derived id is not recognised")
	}
	if domain.IsAccountGroup(group, bytes.Repeat([]byte{2}, 32)) {
		t.Fatal("the id is recognised for another account")
	}
	if domain.IsAccountGroup(account, account) {
		t.Fatal("the account id itself is taken for the account group")
	}
}
