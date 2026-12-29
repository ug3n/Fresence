package media_test

import (
	"bytes"
	"encoding/hex"
	"maps"
	"net/http"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (d declaration) with(gate map[string]string) declaration {
	d.gate = maps.Clone(d.gate)
	if d.gate == nil {
		d.gate = map[string]string{}
	}
	maps.Copy(d.gate, gate)
	return d
}

func (d declaration) opensFor(p *person) declaration {
	return d.with(map[string]string{"opens-for": hex.EncodeToString(p.actor.Account)})
}

func (d declaration) answering(id []byte, owner *person) declaration {
	return d.with(map[string]string{"answers": hex.EncodeToString(id), "answers-owner": hex.EncodeToString(owner.actor.Account)})
}

func (w *world) wantClosed(what string, id []byte, readers ...*person) {
	w.t.Helper()
	for _, p := range readers {
		_, err := w.getMedia(w.first, p, id)
		if connect.CodeOf(err) != connect.CodeNotFound {
			w.t.Fatalf("%s: account %x got %v, want not found", what, p.actor.Account, err)
		}
	}
}

func (w *world) wantOpen(what string, id []byte, readers ...*person) {
	w.t.Helper()
	for _, p := range readers {
		if _, err := w.getMedia(w.first, p, id); err != nil {
			w.t.Fatalf("%s: account %x got %v", what, p.actor.Account, err)
		}
	}
}

// exchange is a room of three with a photo of Anna that opens for Theo.
type exchange struct {
	*world
	anna, theo, maya *person
	room             room
	photo            []byte
}

func newExchange(w *world) exchange {
	w.t.Helper()
	x := exchange{world: w, anna: w.register("anna"), theo: w.register("theo"), maya: w.register("maya")}
	x.room = w.newRoom(x.anna)
	w.join(x.room, x.anna, x.theo)
	w.join(x.room, x.anna, x.maya)
	x.photo = w.upload(x.anna, photoTo(day, x.room).opensFor(x.theo), payload(1000, 60))
	return x
}

func (x exchange) answer() declaration {
	return photoTo(day, x.room).answering(x.photo, x.anna)
}

func (x exchange) wantRefused(what string, p *person, d declaration) {
	x.t.Helper()
	res := x.tusCreate(x.first, p.token, 100, d)
	if res.status != http.StatusBadRequest || !strings.Contains(string(res.body), "media_answer_invalid") {
		x.t.Errorf("%s: %d %s, want 400 media_answer_invalid", what, res.status, res.body)
	}
}

func TestAnObjectStaysClosedUntilItsAccountFinishesAnAnswer(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))
	x.wantClosed("before the answer", x.photo, x.theo, x.maya)
	x.wantOpen("before the answer", x.photo, x.anna)
	platformtest.Expect(t, x.deleteMedia(x.theo, x.photo), connect.CodeNotFound, "media_not_found")

	data := payload(1000, 61)
	created := x.tusCreate(x.first, x.theo.token, int64(len(data)), x.answer())
	path := locationPath(t, created)
	x.wantClosed("a created answer", x.photo, x.theo, x.maya)
	if res := x.tusPatch(x.first, x.theo.token, path, 0, bytes.NewReader(data[:500])); res.status != http.StatusNoContent {
		t.Fatalf("first half: %d %s", res.status, res.body)
	}
	x.wantClosed("half an answer", x.photo, x.theo, x.maya)

	if res := x.tusPatch(x.first, x.theo.token, path, 500, bytes.NewReader(data[500:])); res.status != http.StatusNoContent {
		t.Fatalf("second half: %d %s", res.status, res.body)
	}
	x.wantOpen("after the answer", x.photo, x.anna, x.theo, x.maya)
	x.wantOpen("the answer itself", created.mediaID, x.anna, x.theo, x.maya)
}

func TestAnUploadWithoutAnAccountToOpenForIsReadableAtOnce(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))

	id := x.upload(x.theo, photoTo(day, x.room), payload(1000, 62))

	x.wantOpen("a plain photo", id, x.anna, x.theo, x.maya)
	x.wantClosed("a plain photo of theo answers nothing", x.photo, x.theo, x.maya)
}

func TestAnAnswerToAnObjectDeletedMeanwhileIsStored(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))
	other := x.upload(x.anna, photoTo(day, x.room).opensFor(x.theo), payload(1000, 63))
	data := payload(1000, 64)
	created := x.tusCreate(x.first, x.theo.token, int64(len(data)), x.answer())
	if err := x.deleteMedia(x.anna, x.photo); err != nil {
		t.Fatal(err)
	}

	done := x.tusPatch(x.first, x.theo.token, locationPath(t, created), 0, bytes.NewReader(data))

	if done.status != http.StatusNoContent || !bytes.Equal(done.mediaID, created.mediaID) {
		t.Fatalf("patch: %d %s", done.status, done.body)
	}
	x.wantOpen("the answer", created.mediaID, x.anna, x.theo, x.maya)
	x.wantClosed("another photo for theo", other, x.theo, x.maya)
}

func TestAStrandedAnswerToADeletedObjectIsFinished(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketTap(t)
	x := newExchange(w)
	data := payload(300_000, 65)
	path, id := w.strandedUpload(bucket, x.theo, x.answer(), data)
	x.wantClosed("a stranded answer", x.photo, x.theo, x.maya)
	if err := x.deleteMedia(x.anna, x.photo); err != nil {
		t.Fatal(err)
	}

	head := w.headOnceFree(x.theo, path)

	if head.status != http.StatusOK || !bytes.Equal(head.mediaID, id) {
		t.Fatalf("head: %d %s, media id %x", head.status, head.body, head.mediaID)
	}
	w.wantTheObject(x.theo, id, data)
}

func TestOnlyAFittingUploadAnswers(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))
	second := x.newRoom(x.anna)
	x.join(second, x.anna, x.theo)
	stranger := x.register("stranger")
	plain := x.upload(x.anna, photoTo(day, x.room), payload(1000, 66))
	mayas := x.upload(x.maya, photoTo(day, x.room).opensFor(x.theo), payload(1000, 67))
	hexOf := func(b []byte) string { return hex.EncodeToString(b) }

	x.wantRefused("somebody else answers", x.maya, x.answer())
	x.wantRefused("the owner answers", x.anna, x.answer())
	x.wantRefused("another member's object", x.theo, photoTo(day, x.room).answering(mayas, x.anna))
	x.wantRefused("an answer in two rooms", x.theo, photoTo(day, x.room, second).answering(x.photo, x.anna))
	x.wantRefused("closed in two rooms", x.anna, photoTo(day, x.room, second).opensFor(x.theo))
	x.wantRefused("an answer in another room", x.theo, photoTo(day, second).answering(x.photo, x.anna))
	x.wantRefused("an object that waits for nobody", x.theo, photoTo(day, x.room).answering(plain, x.anna))
	x.wantRefused("an unknown object", x.theo, photoTo(day, x.room).answering([]byte("no such media id"), x.anna))
	x.wantRefused("opens for a stranger", x.anna, photoTo(day, x.room).opensFor(stranger))
	for what, gate := range map[string]map[string]string{
		"no owner":            {"answers": hexOf(x.photo)},
		"an owner alone":      {"answers-owner": hexOf(x.anna.actor.Account)},
		"an empty object":     {"answers": "", "answers-owner": hexOf(x.anna.actor.Account)},
		"an unreadable owner": {"answers": hexOf(x.photo), "answers-owner": "anna"},
		"an empty account":    {"opens-for": ""},
	} {
		x.wantRefused(what, x.theo, photoTo(day, x.room).with(gate))
	}
	x.wantClosed("after every refusal", x.photo, x.theo, x.maya)
	x.wantClosed("after every refusal", mayas, x.theo, x.anna)

	if err := x.deleteMedia(x.anna, x.photo); err != nil {
		t.Fatal(err)
	}
	x.wantRefused("a deleted object", x.theo, x.answer())
	if _, err := x.setTTL(x.maya, mayas, time.Minute); err != nil {
		t.Fatal(err)
	}
	x.clock.Advance(2 * time.Minute)
	x.wantRefused("an expired object", x.theo, photoTo(day, x.room).answering(mayas, x.maya))
}

func TestAnOpenedObjectIsAnsweredAgain(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))
	x.upload(x.theo, x.answer(), payload(1000, 68))
	x.clock.Advance(2 * time.Hour)
	x.sweep()

	again := x.tusCreate(x.first, x.theo.token, 1000, x.answer())
	if again.status != http.StatusCreated {
		t.Fatalf("create: %d %s", again.status, again.body)
	}
	x.wantOpen("while the second answer is unfinished", x.photo, x.theo, x.maya)
	if res := x.tusPatch(x.first, x.theo.token, locationPath(t, again), 0, bytes.NewReader(payload(1000, 69))); res.status != http.StatusNoContent {
		t.Fatalf("patch: %d %s", res.status, res.body)
	}
	x.wantOpen("after the second answer", x.photo, x.anna, x.theo, x.maya)
}

func TestTheReplyNamesTheKeysTheServerActedOn(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))
	for _, tc := range []struct {
		what string
		by   *person
		d    declaration
		want string
	}{
		{"a plain upload", x.anna, photoTo(day, x.room), ""},
		{"an unknown key", x.anna, photoTo(day, x.room).with(map[string]string{"opens-later": "1"}), ""},
		{"a closed upload", x.anna, photoTo(day, x.room).opensFor(x.theo), "opens-for"},
		{"an answer", x.theo, x.answer(), "answers, answers-owner"},
		{"a closed answer", x.theo, x.answer().opensFor(x.maya), "opens-for, answers, answers-owner"},
	} {
		res := x.tusCreate(x.first, tc.by.token, 100, tc.d)
		if got := res.header.Get("Media-Acted-On"); res.status != http.StatusCreated || got != tc.want {
			t.Errorf("%s: %d, Media-Acted-On %q, want %q", tc.what, res.status, got, tc.want)
		}
	}
}

func TestAnswersThatFinishAtOnceOnTwoReplicasBothCount(t *testing.T) {
	t.Parallel()
	x := newExchange(newWorld(t))
	replicas := []*replica{x.first, x.start()}
	data := payload(1000, 70)
	created := make([]reply, len(replicas))
	for i, r := range replicas {
		created[i] = x.tusCreate(r, x.theo.token, int64(len(data)), x.answer())
	}
	release := x.holdObject(x.photo)

	done := make(chan reply, len(replicas))
	for i, r := range replicas {
		path := locationPath(t, created[i])
		go func() { done <- x.tusPatch(r, x.theo.token, path, 0, bytes.NewReader(data)) }()
	}
	platformtest.Eventually(t, "both answers wait in the database", func() bool { return x.lockWaiters() == len(replicas) })
	x.wantClosed("while both finish", x.photo, x.theo, x.maya)
	release()

	for range replicas {
		if res := <-done; res.status != http.StatusNoContent {
			t.Errorf("patch: %d %s", res.status, res.body)
		}
	}
	x.wantOpen("after both answers", x.photo, x.anna, x.theo, x.maya)
	for _, c := range created {
		x.wantOpen("an answer", c.mediaID, x.anna, x.theo, x.maya)
	}
}

func (w *world) connect() *pgx.Conn {
	w.t.Helper()
	conn, err := pgx.Connect(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	return conn
}

// holdObject keeps the row of an object locked until release.
func (w *world) holdObject(id []byte) (release func()) {
	w.t.Helper()
	conn := w.connect()
	if _, err := conn.Exec(w.t.Context(), `BEGIN`); err != nil {
		w.t.Fatal(err)
	}
	if _, err := conn.Exec(w.t.Context(), `SELECT 1 FROM media.objects WHERE id = $1 FOR UPDATE`, id); err != nil {
		w.t.Fatal(err)
	}
	return func() {
		if err := conn.Close(w.t.Context()); err != nil {
			w.t.Error(err)
		}
	}
}

// lockWaiters leaves out the outbox relay of a standby replica, which waits for as long as the other one leads.
func (w *world) lockWaiters() int {
	w.t.Helper()
	conn := w.connect()
	defer conn.Close(w.t.Context())
	var n int
	err := conn.QueryRow(w.t.Context(),
		`SELECT count(*) FROM pg_stat_activity
		 WHERE datname = current_database() AND wait_event_type = 'Lock' AND query NOT LIKE 'SELECT pg_advisory_lock(%'`,
	).Scan(&n)
	if err != nil {
		w.t.Fatal(err)
	}
	return n
}
