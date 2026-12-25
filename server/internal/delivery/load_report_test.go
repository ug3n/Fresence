//go:build load

package delivery_test

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"maps"
	"math"
	"math/bits"
	"net/http"
	"os"
	"os/exec"
	"slices"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const loadSample = 2 * time.Second

type loadReady struct {
	synced int
	p50    time.Duration
	p95    time.Duration
	p100   time.Duration
}

type loadContainer struct {
	CPUCores     float64 `json:"cpu_cores_avg"`
	CPUPeakCores float64 `json:"cpu_cores_peak"`
	RSSPeakMiB   float64 `json:"rss_peak_mib"`
	CgroupMiB    float64 `json:"cgroup_peak_mib"`
	OOMKills     int     `json:"oom_kills"`
}

type loadReport struct {
	Phase           string                   `json:"phase"`
	Devices         int                      `json:"devices"`
	Seconds         float64                  `json:"seconds"`
	Synced          int                      `json:"synced"`
	SyncedP50       float64                  `json:"synced_p50_s"`
	SyncedP95       float64                  `json:"synced_p95_s"`
	SyncedP100      float64                  `json:"synced_p100_s"`
	UnaryP95        float64                  `json:"unary_client_p95_ms"`
	ProcedureP95    map[string]float64       `json:"procedure_client_p95_ms"`
	ServerP95       float64                  `json:"unary_server_p95_ms"`
	LagP95          float64                  `json:"delivery_lag_p95_s"`
	SendToReadP95   float64                  `json:"send_to_read_p95_ms"`
	Sent            int                      `json:"messages_sent"`
	Delivered       float64                  `json:"delivered_ratio"`
	PoolWait        float64                  `json:"db_pool_wait_s"`
	StreamsOpen     float64                  `json:"streams_open"`
	ServerExhausted float64                  `json:"server_resource_exhausted"`
	Limited         map[string]int           `json:"limited"`
	Errors          map[string]int           `json:"errors"`
	Containers      map[string]loadContainer `json:"containers"`
	PinnedCPUBusy   float64                  `json:"cpu01_busy_cores"`
	GeneratorCores  float64                  `json:"generator_cores"`
	HostLoadStart   string                   `json:"host_load_start"`
	HostLoadEnd     string                   `json:"host_load_end"`
	ProtocolBytes   float64                  `json:"protocol_bytes_per_device_hour"`
	MediaBytes      float64                  `json:"media_bytes_per_device_hour"`
}

func protocolSum(label string, payload []byte) []byte {
	sum := sha256.Sum256(append([]byte(label), payload...))
	return sum[:]
}

func leadingZeros(sum []byte) int {
	n := 0
	for _, b := range sum {
		n += bits.LeadingZeros8(b)
		if b != 0 {
			break
		}
	}
	return n
}

func base64URL(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }

func hexBytes(s string) ([]byte, error) {
	b, err := hex.DecodeString(s)
	if err != nil {
		return nil, fmt.Errorf("hex: %w", err)
	}
	return b, nil
}

func tusMetadata(values map[string]string) string {
	var pairs []string
	for _, key := range slices.Sorted(maps.Keys(values)) {
		pairs = append(pairs, key+" "+base64.StdEncoding.EncodeToString([]byte(values[key])))
	}
	return strings.Join(pairs, ",")
}

func loadDo(ctx context.Context, d *loadDevice, method, url string, body []byte, header map[string]string) (*http.Response, []byte, error) {
	req, err := http.NewRequestWithContext(ctx, method, url, bytes.NewReader(body))
	if err != nil {
		return nil, nil, fmt.Errorf("request: %w", err)
	}
	d.headers(req.Header)
	req.Header.Set("Tus-Resumable", "1.0.0")
	for k, v := range header {
		req.Header.Set(k, v)
	}
	res, err := d.http.Do(req)
	if err != nil {
		return nil, nil, fmt.Errorf("%s: %w", method, err)
	}
	defer func() { _ = res.Body.Close() }()
	data, err := io.ReadAll(res.Body)
	if err != nil {
		return nil, nil, fmt.Errorf("body: %w", err)
	}
	return res, data, nil
}

func quantile(values []float64, q float64) float64 {
	if len(values) == 0 {
		return 0
	}
	sorted := slices.Sorted(slices.Values(values))
	return sorted[min(len(sorted)-1, int(math.Ceil(q*float64(len(sorted))))-1)]
}

// waitSynced waits until every device finished a pass that ended after since.
func (r *loadRun) waitSynced(since time.Time) loadReady {
	var took []float64
	for {
		took = took[:0]
		for _, d := range r.devices {
			if at := d.syncedAt.Load(); at > since.UnixNano() {
				took = append(took, time.Unix(0, at).Sub(since).Seconds())
			}
		}
		if len(took) == len(r.devices) || time.Since(since) > loadReadyTimeout {
			break
		}
		time.Sleep(200 * time.Millisecond)
	}
	seconds := func(q float64) time.Duration {
		return time.Duration(quantile(took, q) * float64(time.Second)).Round(100 * time.Millisecond)
	}
	return loadReady{synced: len(took), p50: seconds(0.5), p95: seconds(0.95), p100: seconds(1)}
}

func (r *loadRun) scrape() map[string]float64 {
	r.t.Helper()
	out := map[string]float64{}
	ctx, cancel := context.WithTimeout(r.ctx, loadCallTimeout)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, r.cfg.metricsURL+"/metrics", nil)
	if err != nil {
		r.t.Fatalf("metrics: %v", err)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		r.t.Fatalf("metrics: %v", err)
	}
	defer func() { _ = res.Body.Close() }()
	if res.StatusCode != http.StatusOK {
		r.t.Fatalf("metrics: %s", res.Status)
	}
	lines := bufio.NewScanner(res.Body)
	for lines.Scan() {
		line := lines.Text()
		if i := strings.LastIndexByte(line, ' '); i > 0 && !strings.HasPrefix(line, "#") {
			if v, err := strconv.ParseFloat(line[i+1:], 64); err == nil {
				out[line[:i]] = v
			}
		}
	}
	if err := lines.Err(); err != nil {
		r.t.Fatalf("metrics: %v", err)
	}
	if len(out) == 0 {
		r.t.Fatalf("metrics: empty scrape")
	}
	return out
}

func metricDelta(before, after map[string]float64, name, label string) float64 {
	var total float64
	for series, v := range after {
		if strings.HasPrefix(series, name) && strings.Contains(series, label) {
			total += v - before[series]
		}
	}
	return total
}

// histogramQuantile is Prometheus' histogram_quantile over what the histogram gained, all series summed.
func histogramQuantile(before, after map[string]float64, name string, q float64) float64 {
	buckets := map[float64]float64{}
	for series, v := range after {
		if !strings.HasPrefix(series, name+"_bucket{") {
			continue
		}
		_, rest, _ := strings.Cut(series, `le="`)
		bound, _, _ := strings.Cut(rest, `"`)
		le, err := strconv.ParseFloat(bound, 64)
		if err == nil {
			buckets[le] += v - before[series]
		}
	}
	bounds := slices.Sorted(maps.Keys(buckets))
	if len(bounds) == 0 || buckets[bounds[len(bounds)-1]] == 0 {
		return 0
	}
	rank := q * buckets[bounds[len(bounds)-1]]
	lower, below := 0.0, 0.0
	for _, le := range bounds {
		if buckets[le] >= rank {
			if math.IsInf(le, 1) {
				return lower
			}
			return lower + (le-lower)*(rank-below)/(buckets[le]-below)
		}
		lower, below = le, buckets[le]
	}
	return lower
}

func readFields(path, key string) float64 {
	data, err := os.ReadFile(path) //nolint:gosec // a cgroup or proc file the stand names
	if err != nil {
		return 0
	}
	for line := range strings.Lines(string(data)) {
		if fields := strings.Fields(line); len(fields) > 1 && fields[0] == key {
			v, _ := strconv.ParseFloat(fields[1], 64)
			return v
		}
	}
	return 0
}

// pinnedBusy is the busy time of CPUs 0 and 1 in seconds, whoever used it.
func pinnedBusy() float64 {
	data, err := os.ReadFile("/proc/stat")
	if err != nil {
		return 0
	}
	var ticks float64
	for line := range strings.Lines(string(data)) {
		fields := strings.Fields(line)
		if len(fields) < 9 || (fields[0] != "cpu0" && fields[0] != "cpu1") {
			continue
		}
		for _, i := range []int{1, 2, 3, 6, 7, 8} {
			v, _ := strconv.ParseFloat(fields[i], 64)
			ticks += v
		}
	}
	return ticks / 100
}

func ownCPU() float64 {
	var usage syscall.Rusage
	if err := syscall.Getrusage(syscall.RUSAGE_SELF, &usage); err != nil {
		return 0
	}
	return float64(usage.Utime.Nano()+usage.Stime.Nano()) / 1e9
}

func hostLoad() string {
	data, err := os.ReadFile("/proc/loadavg")
	if err != nil {
		return ""
	}
	return strings.Join(strings.Fields(string(data))[:3], " ")
}

// watch samples the containers every loadSample until the returned function is called.
func (r *loadRun) watch() func() map[string]loadContainer {
	out := map[string]loadContainer{}
	used := map[string]float64{}
	last := map[string]float64{}
	kills := map[string]float64{}
	for name, path := range r.cfg.cgroups {
		last[name] = readFields(path+"/cpu.stat", "usage_usec")
		kills[name] = readFields(path+"/memory.events", "oom_kill")
	}
	start, at := time.Now(), time.Now()
	sample := func() {
		elapsed := time.Since(at).Seconds()
		at = time.Now()
		for name, path := range r.cfg.cgroups {
			c := out[name]
			usage := readFields(path+"/cpu.stat", "usage_usec")
			delta := usage - last[name]
			if delta < 0 {
				delta = usage
			}
			last[name] = usage
			used[name] += delta / 1e6
			c.CPUPeakCores = max(c.CPUPeakCores, delta/1e6/max(elapsed, 0.5))
			c.RSSPeakMiB = max(c.RSSPeakMiB, readFields(path+"/memory.stat", "anon")/(1<<20))
			if data, err := os.ReadFile(path + "/memory.current"); err == nil { //nolint:gosec // a cgroup file
				v, _ := strconv.ParseFloat(strings.TrimSpace(string(data)), 64)
				c.CgroupMiB = max(c.CgroupMiB, v/(1<<20))
			}
			c.OOMKills = max(c.OOMKills, int(readFields(path+"/memory.events", "oom_kill")-kills[name]))
			out[name] = c
		}
	}
	stop, done := make(chan struct{}), make(chan struct{})
	go func() {
		defer close(done)
		ticker := time.NewTicker(loadSample)
		defer ticker.Stop()
		for {
			select {
			case <-stop:
				return
			case <-ticker.C:
				sample()
			}
		}
	}()
	return func() map[string]loadContainer {
		close(stop)
		<-done
		sample()
		for name, c := range out {
			c.CPUCores = used[name] / time.Since(start).Seconds()
			out[name] = c
		}
		return out
	}
}

type loadSpan struct {
	start          time.Time
	rx, tx         int64
	up, down       int64
	busy, own      float64
	load           string
	stopContainers func() map[string]loadContainer
}

func (r *loadRun) open() loadSpan {
	return loadSpan{
		start: time.Now(), rx: r.rx.Load(), tx: r.tx.Load(), up: r.mediaUp.Load(), down: r.mediaDown.Load(),
		busy: pinnedBusy(), own: ownCPU(), load: hostLoad(), stopContainers: r.watch(),
	}
}

func (r *loadRun) close(s loadSpan, report *loadReport, before, after map[string]float64) {
	end := time.Now()
	seconds := end.Sub(s.start).Seconds()
	report.Seconds = seconds
	report.Containers = s.stopContainers()
	report.PinnedCPUBusy = (pinnedBusy() - s.busy) / seconds
	report.GeneratorCores = (ownCPU() - s.own) / seconds
	report.HostLoadStart, report.HostLoadEnd = s.load, hostLoad()
	media := r.mediaUp.Load() - s.up + r.mediaDown.Load() - s.down
	perDeviceHour := 3600 / seconds / float64(report.Devices)
	report.ProtocolBytes = float64(r.rx.Load()-s.rx+r.tx.Load()-s.tx-media) * perDeviceHour
	report.MediaBytes = float64(media) * perDeviceHour
	time.Sleep(loadGrace)
	r.summarize(report, s.start, end)
	report.ServerP95 = histogramQuantile(before, after, "fresence_rpc_duration_seconds", 0.95) * 1000
	report.LagP95 = histogramQuantile(before, after, "fresence_delivery_lag_seconds", 0.95)
	report.PoolWait = metricDelta(before, after, "fresence_db_pool_wait_seconds_total", "")
	report.ServerExhausted = metricDelta(before, after, "fresence_rpc_calls_total", `code="resource_exhausted"`)
	report.StreamsOpen = after["fresence_streams_open"]
}

func (r *loadRun) summarize(report *loadReport, start, end time.Time) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var unary, read []float64
	procedures := map[string][]float64{}
	report.Limited, report.Errors = map[string]int{}, map[string]int{}
	for _, e := range r.events {
		if e.at.Before(start) || e.at.After(end) {
			continue
		}
		kind, name, _ := strings.Cut(e.kind, ":")
		switch kind {
		case "rpc":
			unary = append(unary, e.value)
			procedures[name] = append(procedures[name], e.value)
		case "raw":
			procedures[name] = append(procedures[name], e.value)
		case "sent":
			report.Sent++
		case "got":
			read = append(read, e.value)
		case "limited":
			report.Limited[name]++
		case "error":
			report.Errors[name]++
		}
	}
	report.UnaryP95 = quantile(unary, 0.95)
	report.ProcedureP95 = map[string]float64{}
	for name, values := range procedures {
		report.ProcedureP95[name] = quantile(values, 0.95)
	}
	report.SendToReadP95 = quantile(read, 0.95)
	if report.Sent > 0 {
		report.Delivered = float64(len(read)) / float64(report.Sent*(loadRoomSize-1))
	}
}

func readyReport(phase string, devices int, ready loadReady) loadReport {
	return loadReport{
		Phase: phase, Devices: devices, Synced: ready.synced,
		SyncedP50: ready.p50.Seconds(), SyncedP95: ready.p95.Seconds(), SyncedP100: ready.p100.Seconds(),
	}
}

func (r *loadRun) measure(devices int, ready loadReady) loadReport {
	report := readyReport("steady", devices, ready)
	before := r.scrape()
	span := r.open()
	time.Sleep(r.cfg.window)
	r.close(span, &report, before, r.scrape())
	return report
}

// storm restarts the server and measures until every device has caught up again, and one send period more.
func (r *loadRun) storm(devices int) loadReport {
	span := r.open()
	restart := exec.CommandContext(r.ctx, "sh", "-c", r.cfg.restart) //nolint:gosec // the stand's own command
	if out, err := restart.CombinedOutput(); err != nil {
		r.t.Fatalf("restart: %v: %s", err, out)
	}
	report := readyReport("storm", devices, r.waitSynced(span.start))
	time.Sleep(r.cfg.sendEvery)
	// The restarted process counts from zero.
	r.close(span, &report, map[string]float64{}, r.scrape())
	return report
}

func (r *loadRun) write(reports []loadReport) {
	data, err := json.MarshalIndent(reports, "", "  ")
	if err != nil {
		r.t.Logf("report: %v", err)
		return
	}
	if r.cfg.out == "" {
		r.t.Logf("report: %s", data)
		return
	}
	if err := os.WriteFile(r.cfg.out, data, 0o600); err != nil {
		r.t.Logf("report: %v", err)
	}
}
