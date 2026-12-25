package presentation

import (
	"bytes"
	"encoding/json"
	"log/slog"
	"testing"
)

func TestOnlyTusInternalErrorIsAnError(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct{ event, level string }{
		{"InternalServerError", "ERROR"},
		{"BodyReadError", "WARN"},
		{"UploadStopTerminateError", "WARN"},
	} {
		var out bytes.Buffer
		tusLogger(slog.New(slog.NewJSONHandler(&out, nil))).Error(tc.event, "error", "connection reset")
		var line map[string]any
		if err := json.Unmarshal(out.Bytes(), &line); err != nil {
			t.Fatal(err)
		}
		if line["msg"] != "media_tus_failed" || line["level"] != tc.level {
			t.Errorf("%s: want a %s line, got %v", tc.event, tc.level, line)
		}
	}
}
