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
