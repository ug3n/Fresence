package domain_test

import (
	"errors"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
)

func room(b byte) []byte { return []byte{b, b, b, b} }

func TestDeclarationRules(t *testing.T) {
	t.Parallel()
	many := make([][]byte, domain.MaxRooms+1)
	for i := range many {
		many[i] = []byte{byte(i), 1}
	}
	for _, tc := range []struct {
		name  string
		kind  domain.Kind
		rooms [][]byte
		ttl   time.Duration
		size  int64
		want  error
	}{
		{"photo", domain.KindPhoto, [][]byte{room(1)}, time.Hour, 1, nil},
		{"clip at both limits", domain.KindClip, [][]byte{room(1)}, domain.MaxTTL, domain.MaxObjectBytes, nil},
		{"no kind", 0, [][]byte{room(1)}, time.Hour, 1, domain.ErrKind},
		{"no rooms", domain.KindPhoto, nil, time.Hour, 1, domain.ErrRooms},
		{"empty room id", domain.KindPhoto, [][]byte{{}}, time.Hour, 1, domain.ErrRooms},
		{"too many rooms", domain.KindPhoto, many, time.Hour, 1, domain.ErrRooms},
		{"zero lifetime", domain.KindPhoto, [][]byte{room(1)}, 0, 1, domain.ErrTTL},
		{"lifetime over 7 days", domain.KindPhoto, [][]byte{room(1)}, domain.MaxTTL + time.Second, 1, domain.ErrTTL},
		{"no bytes", domain.KindPhoto, [][]byte{room(1)}, time.Hour, 0, domain.ErrEmpty},
		{"object limit plus one byte", domain.KindClip, [][]byte{room(1)}, time.Hour, domain.MaxObjectBytes + 1, domain.ErrTooLarge},
	} {
		if _, err := domain.NewDeclaration(tc.kind, tc.rooms, tc.ttl, tc.size); !errors.Is(err, tc.want) {
			t.Errorf("%s: got %v, want %v", tc.name, err, tc.want)
		}
	}
}

func TestTooLargeRefusalNamesTheRealLimit(t *testing.T) {
	t.Parallel()
	want := strconv.Itoa(domain.MaxObjectBytes>>20) + " MiB"
	if !strings.Contains(domain.ErrTooLarge.Error(), want) {
		t.Errorf("%q does not name %s", domain.ErrTooLarge, want)
	}
}

func TestDeclarationDropsRepeatedRooms(t *testing.T) {
	t.Parallel()
	d, err := domain.NewDeclaration(domain.KindPhoto, [][]byte{room(1), room(2), room(1)}, time.Hour, 1)
	if err != nil || len(d.Rooms) != 2 {
		t.Fatalf("got %v, %v; want two rooms", d.Rooms, err)
	}
}

func TestQuotaIsInclusive(t *testing.T) {
	t.Parallel()
	const mib = 1 << 20
	photo := domain.Declaration{Kind: domain.KindPhoto, Size: 8 * mib}
	if err := (domain.Usage{Expiring: 92 * mib}).CheckQuota(photo, 100*mib); err != nil {
		t.Errorf("exactly 100 MiB: %v", err)
	}
	if err := (domain.Usage{Expiring: 95 * mib}).CheckQuota(photo, 100*mib); !errors.Is(err, domain.ErrQuota) {
		t.Errorf("103 MiB: got %v", err)
	}
}

func TestPicturesAndPhotosHaveSeparateQuotas(t *testing.T) {
	t.Parallel()
	const mib = 1 << 20
	photo := domain.Declaration{Kind: domain.KindPhoto, Size: mib}
	picture := domain.Declaration{Kind: domain.KindPicture, Size: mib}
	if err := (domain.Usage{Pictures: 16 * mib}).CheckQuota(photo, 100*mib); err != nil {
		t.Errorf("a photo beside a full picture quota: %v", err)
	}
	if err := (domain.Usage{Expiring: 100 * mib}).CheckQuota(picture, 100*mib); err != nil {
		t.Errorf("a picture beside a full photo quota: %v", err)
	}
	if err := (domain.Usage{Pictures: 16 * mib}).CheckQuota(picture, 100*mib); !errors.Is(err, domain.ErrPictureQuota) {
		t.Errorf("17 MiB of pictures: got %v", err)
	}
}

func TestObjectLifetimeAndRooms(t *testing.T) {
	t.Parallel()
	now := time.Now()
	o := domain.Object{Owner: []byte("a"), Rooms: [][]byte{room(1), room(2)}, CreatedAt: now, ExpiresAt: now.Add(time.Hour)}
	if !o.Live(now) || o.Live(now.Add(time.Hour)) {
		t.Error("an object lives until its expiry instant")
	}
	extended, err := o.WithTTL(now, domain.MaxTTL)
	if err != nil || !extended.ExpiresAt.Equal(now.Add(domain.MaxTTL)) {
		t.Errorf("extend: %v, %v", extended.ExpiresAt, err)
	}
	if _, err := o.WithTTL(now, domain.MaxTTL+1); !errors.Is(err, domain.ErrTTL) {
		t.Errorf("over the cap: got %v", err)
	}
	later := now.Add(2 * time.Hour)
	if _, err := o.WithTTL(later, domain.MaxTTL); !errors.Is(err, domain.ErrTTLTooLong) {
		t.Errorf("past 7 days from creation: got %v", err)
	}
	capped, err := o.WithTTL(later, domain.MaxTTL-2*time.Hour)
	if err != nil || !capped.ExpiresAt.Equal(now.Add(domain.MaxTTL)) {
		t.Errorf("to the cap from creation: %v, %v", capped.ExpiresAt, err)
	}
	left := o.WithoutRoom(room(1))
	if len(left.Rooms) != 1 || len(o.Rooms) != 2 || left.Orphaned() || !left.WithoutRoom(room(2)).Orphaned() {
		t.Errorf("rooms after leaving: %v, original %v", left.Rooms, o.Rooms)
	}
}

func TestSignatureBindsIDAndExpiry(t *testing.T) {
	t.Parallel()
	s := domain.NewSigner([]byte("secret-secret-secret"))
	now := time.Now()
	exp := now.Add(domain.URLLifetime)
	sig := s.Sign([]byte("id-1"), exp)
	for _, tc := range []struct {
		name string
		id   string
		exp  time.Time
		sig  string
		now  time.Time
		ok   bool
	}{
		{"fresh", "id-1", exp, sig, now, true},
		{"after expiry", "id-1", exp, sig, exp, false},
		{"other id", "id-2", exp, sig, now, false},
		{"later expiry", "id-1", exp.Add(time.Hour), sig, now, false},
		{"garbage", "id-1", exp, "!!", now, false},
		{"another secret", "id-1", exp, domain.NewSigner([]byte("other-other-other")).Sign([]byte("id-1"), exp), now, false},
	} {
		err := s.Verify([]byte(tc.id), tc.exp.Unix(), tc.sig, tc.now)
		if (err == nil) != tc.ok {
			t.Errorf("%s: got %v, want ok=%v", tc.name, err, tc.ok)
		}
	}
}
