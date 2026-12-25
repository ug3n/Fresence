package platform_test

import (
	"os"
	"strings"
	"testing"
)

func TestComposePassesTheCapsAndTheRegistrationProofToTheServer(t *testing.T) {
	t.Parallel()
	compose, err := os.ReadFile("../../compose.yaml")
	if err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{
		"FRESENCE_MEDIA_TOTAL_LIMIT", "FRESENCE_ROOM_LOG_TOTAL_LIMIT", "FRESENCE_ENFORCE_TIERS",
		"FRESENCE_REGISTRATION_PROOF", "FRESENCE_REGISTRATION_KEY",
	} {
		if !strings.Contains(string(compose), name+":") {
			t.Errorf("compose.yaml neither sets nor passes %s", name)
		}
	}
}
