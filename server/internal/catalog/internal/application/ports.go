package application

import (
	"context"
	"errors"
	"io"
	"time"
)

var (
	ErrPackNotFound = errors.New("pack not found")
	ErrPackTaken    = errors.New("pack id holds other bytes")

	ErrUpstream = errors.New("upstream request failed")

	ErrReleaseNotFound = errors.New("release not found")
	ErrReleaseLimited  = errors.New("too many lookups of missing release files")
)

type Pack struct {
	Owner      []byte
	Ciphertext []byte
}

// PackUsage is the bytes of the packs one account and all accounts hold.
type PackUsage struct {
	AccountBytes int64
	TotalBytes   int64
}

type PackStore interface {
	// PackUsage locks nothing; after a write of a pack in the same transaction its total is exact.
	PackUsage(ctx context.Context, owner []byte) (PackUsage, error)
	Pack(ctx context.Context, id []byte) (Pack, error)
	// InsertPack stores a new pack; false when the id is already taken.
	InsertPack(ctx context.Context, id, owner, ciphertext []byte, now time.Time) (bool, error)
	CountPacks(ctx context.Context, owner []byte) (int64, error)
	// LockOwnerPacks serializes the quota check of one account.
	LockOwnerPacks(ctx context.Context, owner []byte) error
	DeletePacks(ctx context.Context, owner []byte) (int64, error)
}

// Asset is the body of a release file with the headers the client needs.
type Asset struct {
	Body   io.ReadCloser
	Length int64
}

// Releases reads GitHub Releases. Both methods return ErrReleaseNotFound for a 404 and ErrUpstream for
// any other failure.
type Releases interface {
	// LatestLocation returns the Location GitHub redirects /releases/latest to.
	LatestLocation(ctx context.Context) (string, error)
	// Asset opens a file of a tag; an empty tag is the latest release. With head the body is empty.
	Asset(ctx context.Context, tag, name string, head bool) (Asset, error)
}
