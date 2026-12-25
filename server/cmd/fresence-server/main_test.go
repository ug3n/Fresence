package main

import (
	"testing"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestAppGraphIsComplete(t *testing.T) {
	t.Parallel()
	if err := fx.ValidateApp(modules...); err != nil {
		t.Fatal(err)
	}
}

func TestIdentityGetsRoomsToLinkAccounts(t *testing.T) {
	t.Parallel()
	var rooms identity.Rooms
	if err := fx.ValidateApp(append(modules, fx.Populate(&rooms))...); err != nil {
		t.Fatal(err)
	}
}

func TestEveryMountedMethodHasAccessPolicy(t *testing.T) {
	t.Parallel()
	var server *connect.Server
	unstarted := platform.Config{
		DSN: "postgres://unused/fresence", Origin: "https://fresence.test", MediaURLSecret: "0123456789abcdef",
		S3: platform.S3Config{Endpoint: "http://unused", Bucket: "unused", AccessKey: "unused", SecretKey: "unused"},
	}
	app := fx.New(append(modules, fx.NopLogger, fx.Replace(unstarted), fx.Populate(&server))...)
	if err := app.Err(); err != nil {
		t.Fatal(err)
	}
	if err := platform.CheckAccessPolicies(server); err != nil {
		t.Fatal(err)
	}
}
