package domain

import "regexp"

const (
	maxTagBytes   = 64
	maxAssetBytes = 128
)

var (
	releaseTagPattern = regexp.MustCompile(`^v[0-9]+\.[0-9]+\.[0-9]+([-.][0-9A-Za-z.]+)?$`)
	// The shape of every name public-release.yml has published.
	releaseAssetPattern = regexp.MustCompile(`^(fresence-[A-Za-z0-9._-]+|checksums\.txt(\.sig)?|mpl-sources-v[0-9A-Za-z.-]+\.tar\.gz)$`)
)

// ValidAsset checks a release tag and file name before they go into a GitHub URL; an empty tag is the latest release.
func ValidAsset(tag, name string) bool {
	if len(tag) > maxTagBytes || len(name) > maxAssetBytes {
		return false
	}
	return (tag == "" || releaseTagPattern.MatchString(tag)) && releaseAssetPattern.MatchString(name)
}
