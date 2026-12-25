package feedback

import (
	"cmp"
	"context"
	"fmt"
	"net/http"
	"regexp"
	"slices"
	"strconv"
)

var releaseTag = regexp.MustCompile(`^v(\d+)\.(\d+)\.(\d+)$`)

type release struct {
	tag     string
	version [3]int
}

// releases lists the repository's release tags once per sync and answers which of them first contains a
// commit. Releases are cut from one linear branch, so a tag that contains the commit is followed only by
// tags that contain it too.
type releases struct {
	syncer *Syncer
	loaded bool
	tags   []release
}

func (r *releases) firstContaining(ctx context.Context, commit string) (string, error) {
	if err := r.load(ctx); err != nil {
		return "", err
	}
	if len(r.tags) == 0 {
		return "", nil
	}
	if ok, err := r.contains(ctx, r.tags[len(r.tags)-1].tag, commit); err != nil || !ok {
		return "", err
	}
	lo, hi := 0, len(r.tags)-1
	for lo < hi {
		mid := (lo + hi) / 2
		ok, err := r.contains(ctx, r.tags[mid].tag, commit)
		if err != nil {
			return "", err
		}
		if ok {
			hi = mid
		} else {
			lo = mid + 1
		}
	}
	return r.tags[lo].tag[1:], nil
}

func (r *releases) load(ctx context.Context) error {
	if r.loaded {
		return nil
	}
	for page := 1; ; page++ {
		var tags []struct {
			Name string `json:"name"`
		}
		path := fmt.Sprintf("/repos/%s/tags?per_page=100&page=%d", r.syncer.cfg.Repo, page)
		if err := r.syncer.github(ctx, http.MethodGet, path, nil, &tags); err != nil {
			return fmt.Errorf("list tags: %w", err)
		}
		for _, t := range tags {
			if m := releaseTag.FindStringSubmatch(t.Name); m != nil {
				rel := release{tag: t.Name}
				for i := range rel.version {
					rel.version[i], _ = strconv.Atoi(m[i+1])
				}
				r.tags = append(r.tags, rel)
			}
		}
		if len(tags) < 100 {
			break
		}
	}
	slices.SortFunc(r.tags, func(a, b release) int {
		for i := range a.version {
			if c := cmp.Compare(a.version[i], b.version[i]); c != 0 {
				return c
			}
		}
		return 0
	})
	r.loaded = true
	return nil
}

func (r *releases) contains(ctx context.Context, tag, commit string) (bool, error) {
	var out struct {
		Status string `json:"status"`
	}
	path := fmt.Sprintf("/repos/%s/compare/%s...%s?per_page=1", r.syncer.cfg.Repo, tag, commit)
	if err := r.syncer.github(ctx, http.MethodGet, path, nil, &out); err != nil {
		return false, fmt.Errorf("compare %s with %s: %w", commit, tag, err)
	}
	return out.Status == "behind" || out.Status == "identical", nil
}
