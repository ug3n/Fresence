package platform

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"slices"
	"strconv"
	"strings"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
)

const (
	ClientHeader    = "Fresence-Client"
	maxClientHeader = 64
)

var (
	ClientPlatforms = []string{"android", "desktop-linux", "desktop-windows"}

	errBadVersion  = errors.New("want major.minor.patch")
	errBadPlatform = errors.New("unknown platform")
)

// Version is a semver; Pre is the prerelease suffix without the dash, build metadata is dropped.
type Version struct {
	Major, Minor, Patch int
	Pre                 string
}

func ParseVersion(s string) (Version, error) {
	core, _, _ := strings.Cut(s, "+")
	core, pre, hasPre := strings.Cut(core, "-")
	parts := strings.Split(core, ".")
	var nums [3]int
	if len(parts) != len(nums) || hasPre && !validPrerelease(pre) {
		return Version{}, fmt.Errorf("%q: %w", s, errBadVersion)
	}
	for i, p := range parts {
		n, err := strconv.Atoi(p)
		if err != nil || n < 0 {
			return Version{}, fmt.Errorf("%q: %w", s, errBadVersion)
		}
		nums[i] = n
	}
	return Version{Major: nums[0], Minor: nums[1], Patch: nums[2], Pre: pre}, nil
}

func validPrerelease(pre string) bool {
	for id := range strings.SplitSeq(pre, ".") {
		if id == "" || strings.Trim(id, "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ-") != "" {
			return false
		}
	}
	return true
}

// Compare orders by semver precedence: a prerelease is below its release.
func (v Version) Compare(other Version) int {
	core := slices.Compare([]int{v.Major, v.Minor, v.Patch}, []int{other.Major, other.Minor, other.Patch})
	switch {
	case core != 0:
		return core
	case v.Pre == other.Pre:
		return 0
	case v.Pre == "":
		return 1
	case other.Pre == "":
		return -1
	}
	return slices.CompareFunc(strings.Split(v.Pre, "."), strings.Split(other.Pre, "."), compareIdentifier)
}

func compareIdentifier(x, y string) int {
	xn, xerr := strconv.Atoi(x)
	yn, yerr := strconv.Atoi(y)
	switch {
	case xerr == nil && yerr == nil:
		return cmp.Compare(xn, yn)
	case xerr == nil:
		return -1
	case yerr == nil:
		return 1
	}
	return strings.Compare(x, y)
}

func (v Version) String() string {
	s := fmt.Sprintf("%d.%d.%d", v.Major, v.Minor, v.Patch)
	if v.Pre != "" {
		s += "-" + v.Pre
	}
	return s
}

// ParseMinClient reads "android=0.30.0,desktop-linux=0.30.0".
func ParseMinClient(s string) (map[string]Version, error) {
	out := map[string]Version{}
	for entry := range strings.SplitSeq(s, ",") {
		if strings.TrimSpace(entry) == "" {
			continue
		}
		platform, version, _ := strings.Cut(strings.TrimSpace(entry), "=")
		if !slices.Contains(ClientPlatforms, platform) {
			return nil, fmt.Errorf("%q: %w", platform, errBadPlatform)
		}
		v, err := ParseVersion(version)
		if err != nil {
			return nil, err
		}
		out[platform] = v
	}
	return out, nil
}

// ClientVersionGate refuses a client below the minimum of its platform; a dev build counts as its release.
// A call without the header passes, so tools and the health check work.
func ClientVersionGate(minimums map[string]Version) connect.ServerInterceptor {
	return func(next connect.ServerFunc) connect.ServerFunc {
		return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
			if err := checkClientVersion(ctx, minimums); err != nil {
				return err
			}
			return next(ctx, spec, stream)
		}
	}
}

// ClientOf names the platform and the major.minor.patch of the Fresence-Client header of the request in ctx,
// for metrics. An unknown platform counts as "other" and the prerelease is dropped so a client cannot
// mint labels; no header, an oversized or a malformed one gives empty strings.
func ClientOf(ctx context.Context) (platform, version string) {
	info, ok := connect.CallInfoForServerContext(ctx)
	if !ok {
		return "", ""
	}
	header := info.RequestHeader().Get(ClientHeader)
	name, raw, _ := strings.Cut(header, "/")
	parsed, err := ParseVersion(raw)
	if header == "" || len(header) > maxClientHeader || err != nil {
		return "", ""
	}
	if !slices.Contains(ClientPlatforms, name) {
		name = "other"
	}
	parsed.Pre = ""
	return name, parsed.String()
}

func checkClientVersion(ctx context.Context, minimums map[string]Version) error {
	info, ok := connect.CallInfoForServerContext(ctx)
	if !ok {
		return nil
	}
	return checkClientHeader(info.RequestHeader().Get(ClientHeader), minimums)
}

func checkClientHeader(header string, minimums map[string]Version) error {
	if header == "" {
		return nil
	}
	if len(header) > maxClientHeader {
		return connect.NewError(connect.CodeInvalidArgument, ClientHeader+" header is too long")
	}
	platform, raw, _ := strings.Cut(header, "/")
	version, err := ParseVersion(raw)
	if platform == "" || err != nil {
		return connect.NewError(connect.CodeInvalidArgument, "malformed "+ClientHeader+" header, want <platform>/<semver>")
	}
	if version.Pre == "dev" {
		version.Pre = ""
	}
	minimum, ok := minimums[platform]
	if !ok || version.Compare(minimum) >= 0 {
		return nil
	}
	return ErrorWithReason(connect.CodeFailedPrecondition, "client version is too old", errorsv1.ErrorReason_ERROR_REASON_UPGRADE_REQUIRED,
		map[string]string{"platform": platform, "minimum_version": minimum.String()})
}

// ClientCount is a number of devices of one client, the labels of fresence_devices_live; Platform and Version are
// empty for a device that signed in without the Fresence-Client header.
type ClientCount struct {
	Platform string
	Version  string
	Devices  int64
}
