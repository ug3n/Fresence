//go:build linux

package main

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"crypto/ed25519"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"testing"
)

type installBench struct {
	t      *testing.T
	home   string
	tmp    string
	script string
	key    ed25519.PrivateKey

	mu     sync.Mutex
	tag    string
	assets map[string][]byte
}

func newInstallBench(t *testing.T) *installBench {
	t.Helper()
	if os.Getuid() == 0 {
		t.Skip("root writes into read-only directories")
	}
	public, private, err := ed25519.GenerateKey(nil)
	if err != nil {
		t.Fatal(err)
	}
	spki, err := x509.MarshalPKIXPublicKey(public)
	if err != nil {
		t.Fatal(err)
	}
	b := &installBench{t: t, home: t.TempDir(), tmp: t.TempDir(), key: private}
	server := httptest.NewServer(http.HandlerFunc(b.serve))
	t.Cleanup(server.Close)
	raw, err := os.ReadFile(installer)
	if err != nil {
		t.Fatal(err)
	}
	for name, value := range map[string]string{
		"RELEASES":                server.URL + "/releases",
		"RELEASE_PUBLIC_KEY_SPKI": base64.StdEncoding.EncodeToString(spki),
	} {
		line := regexp.MustCompile(`(?m)^` + name + `=".*"$`)
		if !line.Match(raw) {
			t.Fatalf("install.sh has no %s line", name)
		}
		raw = line.ReplaceAllLiteral(raw, []byte(name+`="`+value+`"`))
	}
	b.script = filepath.Join(t.TempDir(), "install.sh")
	b.must(os.WriteFile(b.script, raw, 0o755))
	b.publish("1.0.0")
	return b
}

func (b *installBench) must(err error) {
	b.t.Helper()
	if err != nil {
		b.t.Fatal(err)
	}
}

// The launcher of the fake app is a shell: the installer runs it without arguments and it exits.
func (b *installBench) publish(version string, moreLaunchers ...string) {
	b.t.Helper()
	shell, err := os.ReadFile("/bin/bash")
	b.must(err)
	var archive bytes.Buffer
	zip := gzip.NewWriter(&archive)
	files := tar.NewWriter(zip)
	add := func(name string, mode int64, body []byte) {
		b.must(files.WriteHeader(&tar.Header{Name: name, Mode: mode, Size: int64(len(body)), Typeflag: tar.TypeReg}))
		_, err := files.Write(body)
		b.must(err)
	}
	for _, launcher := range append([]string{"Fresence"}, moreLaunchers...) {
		add("Fresence/bin/"+launcher, 0o755, shell)
	}
	add("Fresence/lib/app/Fresence.cfg", 0o644, []byte("java-options=-Dfresence.release="+version+"\n"))
	add("Fresence/lib/app/libskiko-linux-x64.so", 0o644, nil)
	add("Fresence/lib/app/resources/fresence", 0o755, shell)
	b.must(files.Close())
	b.must(zip.Close())
	const asset = "fresence-desktop-linux-amd64.tar.gz"
	sums := fmt.Appendf(nil, "release v%s\n%x  %s\n", version, sha256.Sum256(archive.Bytes()), asset)
	b.mu.Lock()
	defer b.mu.Unlock()
	b.tag = "v" + version
	b.assets = map[string][]byte{asset: archive.Bytes(), "checksums.txt": sums, "checksums.txt.sig": ed25519.Sign(b.key, sums)}
}

func (b *installBench) serve(w http.ResponseWriter, r *http.Request) {
	b.mu.Lock()
	defer b.mu.Unlock()
	switch path := r.URL.Path; path {
	case "/releases/latest":
		http.Redirect(w, r, "/releases/tag/"+b.tag, http.StatusFound)
	case "/releases/tag/" + b.tag:
	default:
		body, found := b.assets[strings.TrimPrefix(path, "/releases/download/"+b.tag+"/")]
		if !found {
			http.NotFound(w, r)
			return
		}
		_, _ = w.Write(body)
	}
}

func (b *installBench) path(name string) string { return filepath.Join(b.home, name) }

func (b *installBench) install(env ...string) (string, error) {
	cmd := exec.CommandContext(b.t.Context(), "bash", b.script)
	cmd.Env = append([]string{"HOME=" + b.home, "TMPDIR=" + b.tmp, "PATH=/usr/bin:/bin", "TERM=dumb", "DISPLAY=:99"}, env...)
	out, err := cmd.CombinedOutput()
	return string(out), err
}

func (b *installBench) mustInstall() string {
	b.t.Helper()
	out, err := b.install()
	if err != nil {
		b.t.Fatalf("install failed: %v\n%s", err, out)
	}
	return out
}

func (b *installBench) installed() string {
	b.t.Helper()
	cfg, err := os.ReadFile(b.path(".local/share/fresence/desktop/lib/app/Fresence.cfg"))
	b.must(err)
	_, version, _ := strings.Cut(strings.TrimSpace(string(cfg)), "fresence.release=")
	return version
}

func (b *installBench) names(dir string) []string {
	b.t.Helper()
	entries, err := os.ReadDir(dir)
	if !os.IsNotExist(err) {
		b.must(err)
	}
	var names []string
	for _, entry := range entries {
		names = append(names, entry.Name())
	}
	return names
}

func (b *installBench) assertRefused(readOnly, version string) {
	b.t.Helper()
	dir := b.path(readOnly)
	b.must(os.Chmod(dir, 0o500))
	b.t.Cleanup(func() { _ = os.Chmod(dir, 0o700) })
	out, err := b.install()
	if err == nil || !strings.Contains(out, "error: cannot write to ~/"+readOnly) {
		b.t.Errorf("want one refusal about %s, got %v\n%s", readOnly, err, out)
	}
	for _, raw := range []string{"rm:", "mv:", "ln:", "Permission denied"} {
		if strings.Contains(out, raw) {
			b.t.Errorf("a raw %q reached the output:\n%s", raw, out)
		}
	}
	if got := b.installed(); got != version {
		b.t.Errorf("installed version is %q, want the old %q", got, version)
	}
	if _, err := os.Stat(b.path(".local/share/fresence/desktop/bin/Fresence")); err != nil {
		b.t.Errorf("the old app cannot start: %v", err)
	}
	if left := b.names(b.tmp); len(left) != 0 {
		b.t.Errorf("temporary files left: %v", left)
	}
}

func TestReadOnlyDataDirDoesNotEmptyTheInstalledApp(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	b.publish("2.0.0")
	b.assertRefused(".local/share/fresence", "1.0.0")
}

func TestReadOnlyBinDirDoesNotReplaceTheAppHalfway(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	b.publish("2.0.0")
	b.assertRefused(".local/bin", "1.0.0")
}

func TestHalfCopyIsNotCalledAlreadyInstalled(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	b.must(os.Remove(b.path(".local/bin/fresence-desktop")))
	b.must(os.Remove(b.path(".local/share/fresence/desktop/bin/Fresence")))
	out := b.mustInstall()
	if strings.Contains(out, "already installed") {
		t.Fatalf("a half copy passed for an install:\n%s", out)
	}
	if _, err := os.Stat(b.path(".local/bin/fresence-desktop")); err != nil {
		t.Fatalf("the half copy was not repaired: %v", err)
	}
	if out = b.mustInstall(); !strings.Contains(out, "already installed") {
		t.Fatalf("a complete install was installed again:\n%s", out)
	}
}

func TestUpgradeLeavesOnlyTheNewApp(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	b.publish("2.0.0")
	b.must(os.Mkdir(b.path(".local/share/fresence/.install.killed"), 0o700))
	out := b.mustInstall()
	if !strings.Contains(out, "Fresence is starting") {
		t.Errorf("the new app was not started:\n%s", out)
	}
	if got := b.installed(); got != "2.0.0" {
		t.Errorf("installed version is %q", got)
	}
	if left := b.names(b.path(".local/share/fresence")); strings.Join(left, " ") != "desktop" {
		t.Errorf("the data directory holds %v", left)
	}
	if left := b.names(b.tmp); len(left) != 0 {
		t.Errorf("temporary files left: %v", left)
	}
}

func TestQuittingTheOldAppCannotSwapItsStagedUpdateOverTheUpgrade(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	staged := b.path(".local/share/fresence/desktop.staged/Fresence/bin")
	b.must(os.MkdirAll(staged, 0o700))
	b.must(os.WriteFile(filepath.Join(staged, "Fresence"), nil, 0o700))
	b.publish("2.0.0")
	b.mustInstall()
	if left := b.names(b.path(".local/share/fresence")); strings.Join(left, " ") != "desktop" {
		t.Errorf("the data directory holds %v", left)
	}
}

func (b *installBench) start(launcher string) {
	b.t.Helper()
	running := exec.CommandContext(b.t.Context(), b.path(".local/share/fresence/desktop/bin/"+launcher), "-c", "read")
	stdin, err := running.StdinPipe()
	b.must(err)
	b.must(running.Start())
	b.t.Cleanup(func() {
		_ = stdin.Close()
		_ = running.Wait()
	})
}

func TestSecondRunUnderTheReplacedAppSaysToQuitIt(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	b.start("Fresence")
	if out := b.mustInstall(); strings.Contains(out, "quit the running") || strings.Contains(out, "Quit the running") {
		t.Errorf("the running app is the installed one, yet:\n%s", out)
	}
	b.publish("2.0.0")
	b.mustInstall()
	out := b.mustInstall()
	if !strings.Contains(out, "already installed") || !strings.Contains(out, "Quit the running Fresence and open it again") {
		t.Errorf("second run under the old app said:\n%s", out)
	}
}

func TestARunningTrayLauncherCountsAsTheRunningApp(t *testing.T) {
	b := newInstallBench(t)
	b.publish("1.0.0", "FresenceTray")
	b.mustInstall()
	b.start("FresenceTray")
	b.publish("2.0.0", "FresenceTray")
	if out := b.mustInstall(); !strings.Contains(out, "quit the running Fresence and open it again") {
		t.Errorf("an update under the app in the tray said:\n%s", out)
	}
	if out := b.mustInstall(); !strings.Contains(out, "Quit the running Fresence and open it again") {
		t.Errorf("a second run under the replaced app in the tray said:\n%s", out)
	}
}

func TestAutostartNamesALauncherTheInstalledAppHas(t *testing.T) {
	const autostart = ".config/autostart/fresence.desktop"
	const window, tray = ".local/share/fresence/desktop/bin/Fresence", ".local/share/fresence/desktop/bin/FresenceTray"
	for name, c := range map[string]struct {
		launchers []string
		was, want string
	}{
		"an older app without the tray launcher": {nil, tray, window},
		"a newer app with the tray launcher":     {[]string{"FresenceTray"}, tray, tray},
		"an entry for the window launcher":       {[]string{"FresenceTray"}, window, window},
	} {
		t.Run(name, func(t *testing.T) {
			b := newInstallBench(t)
			b.publish("2.0.0", "FresenceTray")
			b.mustInstall()
			entry := func(launcher string) string {
				return "[Desktop Entry]\nExec=" + b.path(launcher) + " --tray\nHidden=true\n"
			}
			b.write(autostart, entry(c.was))
			b.publish("1.0.0", c.launchers...)
			b.mustInstall()
			got, err := os.ReadFile(b.path(autostart))
			b.must(err)
			if string(got) != entry(c.want) {
				t.Errorf("the entry is\n%s\nwant\n%s", got, entry(c.want))
			}
		})
	}
}

func TestAutostartBehindALinkedDataDirGoesBackToTheWindowLauncher(t *testing.T) {
	b := newInstallBench(t)
	b.must(os.MkdirAll(b.path("disk/share"), 0o755))
	b.must(os.MkdirAll(b.path(".local"), 0o755))
	b.must(os.Symlink(b.path("disk/share"), b.path(".local/share")))
	b.write(".config/autostart/fresence.desktop", "Exec="+b.path("disk/share/fresence/desktop/bin/FresenceTray")+" --tray\n")
	b.mustInstall()
	got, err := os.ReadFile(b.path(".config/autostart/fresence.desktop"))
	b.must(err)
	if want := "Exec=" + b.path("disk/share/fresence/desktop/bin/Fresence") + " --tray\n"; string(got) != want {
		t.Errorf("the entry is %q, want %q", got, want)
	}
}

func TestEveryMissingToolIsNamedAtOnce(t *testing.T) {
	b := newInstallBench(t)
	bin := t.TempDir()
	for _, tool := range []string{"bash", "date", "uname"} {
		path, err := exec.LookPath(tool)
		b.must(err)
		b.must(os.Symlink(path, filepath.Join(bin, tool)))
	}
	out, err := b.install("PATH=" + bin)
	if err == nil || !strings.HasPrefix(out, "error: missing tools: curl openssl. ") {
		t.Errorf("got %v\n%s", err, out)
	}
	if left := b.names(b.home); len(left) != 0 {
		t.Errorf("a refused install wrote %v", left)
	}
}

func TestMissingLibraryIsNamedAndTheAppIsNotStarted(t *testing.T) {
	b := newInstallBench(t)
	bin := t.TempDir()
	ldd := "#!/bin/bash\nprintf '\\tlibX11.so.6 => not found\\n\\tlibc.so.6 => /usr/lib/libc.so.6\\n\\tlibGL.so.1 => not found\\n'\n"
	b.must(os.WriteFile(filepath.Join(bin, "ldd"), []byte(ldd), 0o755))
	for range 2 {
		out, err := b.install("PATH=" + bin + ":/usr/bin:/bin")
		if err != nil || !strings.Contains(out, "cannot open its window without libGL.so.1 libX11.so.6, install them") {
			t.Errorf("got %v\n%s", err, out)
		}
		if strings.Contains(out, "Fresence is starting") {
			t.Errorf("an app that cannot open a window was called starting:\n%s", out)
		}
	}
}

func TestASessionWithoutXIsNotToldTheAppIsStarting(t *testing.T) {
	out, err := newInstallBench(t).install("DISPLAY=", "WAYLAND_DISPLAY=wayland-1")
	if err != nil || strings.Contains(out, "Fresence is starting") || !strings.Contains(out, "turn on XWayland") {
		t.Errorf("got %v\n%s", err, out)
	}
}

func TestAnAppThatExitsAtOnceIsNotCalledStarting(t *testing.T) {
	b := newInstallBench(t)
	refuse := filepath.Join(t.TempDir(), "refuse")
	b.must(os.WriteFile(refuse, []byte("[[ $BASH != */fresence-desktop ]] || exit 1\n"), 0o644))
	out, err := b.install("BASH_ENV=" + refuse)
	if err != nil || strings.Contains(out, "Fresence is starting") || !strings.Contains(out, "Fresence could not start") {
		t.Errorf("got %v\n%s", err, out)
	}
}

func TestDamagedDownloadPrintsOneError(t *testing.T) {
	b := newInstallBench(t)
	b.mu.Lock()
	b.assets["fresence-desktop-linux-amd64.tar.gz"] = []byte("damaged")
	b.mu.Unlock()
	out, err := b.install()
	if err == nil || !strings.Contains(out, "error: the download is damaged") {
		t.Errorf("got %v\n%s", err, out)
	}
	for _, raw := range []string{"FAILED", "sha256sum:"} {
		if strings.Contains(out, raw) {
			t.Errorf("a raw %q reached the output:\n%s", raw, out)
		}
	}
}

func TestUpgradeUnderARunningAppDoesNotClaimItIsStarting(t *testing.T) {
	b := newInstallBench(t)
	b.mustInstall()
	b.start("Fresence")
	for _, version := range []string{"2.0.0", "3.0.0"} {
		b.publish(version)
		out := b.mustInstall()
		if strings.Contains(out, "Fresence is starting") || !strings.Contains(out, "quit the running Fresence and open it again") {
			t.Errorf("upgrade to %s under a running app said:\n%s", version, out)
		}
		if got := b.installed(); got != version {
			t.Errorf("installed version is %q, want %q", got, version)
		}
	}
}

func (b *installBench) uninstall() string {
	b.t.Helper()
	cmd := exec.CommandContext(b.t.Context(), "bash", b.script, "--uninstall")
	cmd.Env = []string{"HOME=" + b.home, "PATH=/usr/bin:/bin", "TERM=dumb"}
	out, err := cmd.CombinedOutput()
	if err != nil {
		b.t.Fatalf("uninstall failed: %v\n%s", err, out)
	}
	return string(out)
}

func (b *installBench) write(name, body string) {
	b.t.Helper()
	b.must(os.MkdirAll(filepath.Dir(b.path(name)), 0o755))
	b.must(os.WriteFile(b.path(name), []byte(body), 0o644))
}

func (b *installBench) assertGone(names ...string) {
	b.t.Helper()
	for _, name := range names {
		if _, err := os.Lstat(b.path(name)); !os.IsNotExist(err) {
			b.t.Errorf("%s is left after the removal: %v", name, err)
		}
	}
}

func TestUninstallRemovesFresenceAndNothingElse(t *testing.T) {
	b := newInstallBench(t)
	if out := b.mustInstall(); !strings.Contains(out, "bash -s -- --uninstall") {
		t.Errorf("the installer does not say how to remove:\n%s", out)
	}
	added := []string{
		".config/autostart/fresence.desktop",
		".config/systemd/user/app-fresence@autostart.service.d/fresence.conf",
		".config/systemd/user/graphical-session.target.wants/app-fresence@autostart.service",
	}
	for _, name := range added {
		b.write(name, "")
	}
	others := []string{
		".local/share/applications/other.desktop",
		".config/autostart/other.desktop",
		".config/systemd/user/graphical-session.target.wants/other.service",
		".config/fresence/settings.json",
	}
	for _, name := range others {
		b.write(name, "")
	}
	b.write(".config/mimeapps.list", "[Default Applications]\nx-scheme-handler/fresence=fresence.desktop\ntext/plain=nvim.desktop\n")

	b.uninstall()

	b.assertGone(append(added, ".local/share/fresence", ".local/bin/fresence", ".local/bin/fresence-desktop",
		".local/share/applications/fresence.desktop", ".local/share/bash-completion/completions/fresence",
		".local/share/fish/vendor_completions.d/fresence.fish")...)
	for _, name := range others {
		if _, err := os.Stat(b.path(name)); err != nil {
			t.Errorf("%s was removed: %v", name, err)
		}
	}
	list, err := os.ReadFile(b.path(".config/mimeapps.list"))
	b.must(err)
	if got, want := string(list), "[Default Applications]\ntext/plain=nvim.desktop\n"; got != want {
		t.Errorf("mimeapps.list is %q, want %q", got, want)
	}
	if out := b.uninstall(); !strings.Contains(out, "nothing to remove") {
		t.Errorf("a second removal says %q", out)
	}
}

func TestUninstallLeavesACommandThatBelongsToSomethingElse(t *testing.T) {
	b := newInstallBench(t)
	b.write(".local/bin/fresence", "mine")
	b.mustInstall()
	b.uninstall()
	if body, err := os.ReadFile(b.path(".local/bin/fresence")); err != nil || string(body) != "mine" {
		t.Errorf("the other fresence command is %q, %v", body, err)
	}
}

func TestTheAppStartsAfterTheClosingAnimation(t *testing.T) {
	recorder, err := exec.LookPath("script")
	if err != nil {
		t.Skip("no script command to give the installer a terminal")
	}
	b := newInstallBench(t)
	probe := filepath.Join(t.TempDir(), "probe")
	const started, frame = "APP-STARTED", "\x1b[?2026h"
	b.must(os.WriteFile(probe, []byte("case $BASH in\n*/fresence-desktop) echo "+started+" >\"$TERMINAL\"; exit 1 ;;\n*) export TERMINAL=\"${TERMINAL:-$(tty)}\" ;;\nesac\n"), 0o644))
	cmd := exec.CommandContext(t.Context(), recorder, "-qec", "stty rows 40 cols 120; exec bash "+b.script, "/dev/null")
	cmd.Env = []string{"HOME=" + b.home, "TMPDIR=" + b.tmp, "PATH=/usr/bin:/bin", "TERM=xterm-256color", "DISPLAY=:99", "SHELL=/bin/bash", "BASH_ENV=" + probe}
	raw, err := cmd.CombinedOutput()
	before, after, found := strings.Cut(string(raw), started)
	if err != nil || !found || !strings.Contains(before, frame) {
		t.Fatalf("no animation or no start: %v\n%q", err, raw)
	}
	if n := strings.Count(after, frame); n > 0 {
		t.Errorf("%d frames were drawn after the app had started", n)
	}
	if !strings.Contains(after, "Fresence could not start") {
		t.Errorf("a failed start was not said: %q", after)
	}
}

func TestTheClosingScreenOffersNoCommandBeforeThereIsAnAccount(t *testing.T) {
	recorder, err := exec.LookPath("script")
	if err != nil {
		t.Skip("no script command to give the installer a terminal")
	}
	b := newInstallBench(t)
	cmd := exec.CommandContext(t.Context(), recorder, "-qec", "stty rows 40 cols 120; exec bash "+b.script, "/dev/null")
	cmd.Env = []string{"HOME=" + b.home, "TMPDIR=" + b.tmp, "PATH=/usr/bin:/bin", "TERM=xterm-256color", "SHELL=/bin/bash"}
	raw, err := cmd.CombinedOutput()
	if err != nil {
		t.Fatalf("%v\n%q", err, raw)
	}
	if _, err := os.Lstat(b.path(".local/bin/fresence")); err != nil {
		t.Fatalf("the command was not linked: %v", err)
	}
	screen := regexp.MustCompile("\x1b\\[[0-9;?]*[a-zA-Z]").ReplaceAllString(string(raw), "")
	if !strings.Contains(screen, "Start it from the menu.") {
		t.Fatalf("the closing screen was not drawn: %q", screen)
	}
	for _, command := range []string{"fresence watch", "fresence help"} {
		if strings.Contains(screen, command) {
			t.Errorf("the closing screen offers %q", command)
		}
	}
}
