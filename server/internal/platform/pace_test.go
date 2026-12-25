package platform_test

import (
	"bytes"
	"errors"
	"io"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestAReaderThatPausesDoesNotCutTheBody(t *testing.T) {
	t.Parallel()
	body := platform.NewPacedBody(httptest.NewRecorder(), io.NopCloser(bytes.NewReader(make([]byte, 4))),
		platform.Pace{Rate: 1 << 20, Window: 100 * time.Millisecond}, errors.New("behind"))
	one := make([]byte, 1)

	for range 4 {
		time.Sleep(150 * time.Millisecond)
		if _, err := body.Read(one); err != nil {
			t.Fatal(err)
		}
	}
}

// lastMoment is a connection whose next bytes come just as its read deadline does.
type lastMoment struct {
	*httptest.ResponseRecorder

	deadline chan struct{}
}

func (c lastMoment) SetReadDeadline(time.Time) error {
	close(c.deadline)
	return nil
}

func (c lastMoment) Read(p []byte) (int, error) {
	<-c.deadline
	return len(p), nil
}

func TestABodyWhoseBytesComeWithTheDeadlineIsCutForItsPace(t *testing.T) {
	t.Parallel()
	conn := lastMoment{httptest.NewRecorder(), make(chan struct{})}
	behind := errors.New("behind")
	body := platform.NewPacedBody(conn, io.NopCloser(conn), platform.Pace{Rate: 1 << 10, Window: 50 * time.Millisecond}, behind)

	if _, err := body.Read(make([]byte, 1<<10)); !errors.Is(err, behind) || !body.Cut() {
		t.Fatalf("read %v, cut %t: the connection is past its deadline, so the next read would fail with a timeout", err, body.Cut())
	}
}
