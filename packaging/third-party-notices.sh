#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

OUT="${1:-unsynced/dist/fresence-third-party-notices.txt}"
GO_LICENSES="${GO_LICENSES:-go-licenses}"
GO_LICENSE="${GO_LICENSE:-$(go env GOROOT)/LICENSE}"
HELPER="./cli/fresence-helper"
LOCAL_API="./cli/fresence"
OWN_MODULE="github.com/ug3n/Fresence"
SEPARATOR="================================================================================"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

printf '{{range .}}{{.Name}}\t{{.LicenseName}}\t{{.LicensePath}}\n{{end}}' > "$TMP/report.tmpl"
for goos in linux windows; do
    packages=("$HELPER")
    if [ "$goos" = linux ]; then packages+=("$LOCAL_API"); fi
    GOOS="$goos" go list -deps -f '{{with .Module}}{{.Path}}{{"\t"}}{{.Version}}{{end}}' "${packages[@]}" >> "$TMP/modules"
    GOOS="$goos" "$GO_LICENSES" report "${packages[@]}" --ignore "$OWN_MODULE" --template "$TMP/report.tmpl" >> "$TMP/licenses"
done

if unknown="$(awk -F'\t' '$2 == "Unknown" { print $1 }' "$TMP/licenses" | sort -u)" && [ -n "$unknown" ]; then
    echo "error: no license identified for:" >&2
    echo "$unknown" >&2
    exit 1
fi

mkdir -p "$(dirname "$OUT")"
{
    echo "Third-party notices for the Fresence command line and Windows helper"
    echo
    echo "Their binaries for Linux and Windows include the Go standard library and"
    echo "the modules below. Each section names the module, its version and license,"
    echo "followed by the full license text."
    echo
    echo "$SEPARATOR"
    echo "Module: Go standard library"
    echo "Version: $(go env GOVERSION)"
    echo "License: BSD-3-Clause"
    echo
    cat "$GO_LICENSE"
    sort -u "$TMP/modules" | awk -F'\t' -v own="$OWN_MODULE" -v separator="$SEPARATOR" -v licenses="$TMP/licenses" '
        $1 != own && index($1, own "/") != 1 { version[$1] = $2 }
        END {
            while ((getline row < licenses) > 0) {
                split(row, field, "\t")
                module = ""
                for (path in version) {
                    if ((field[1] == path || index(field[1], path "/") == 1) && length(path) > length(module)) module = path
                }
                if (module == "") continue
                if (!((module, field[2]) in named)) {
                    named[module, field[2]] = 1
                    names[module] = names[module] (names[module] == "" ? "" : ", ") field[2]
                }
                if (!((module, field[3]) in seen)) {
                    seen[module, field[3]] = 1
                    texts[module] = texts[module] (texts[module] == "" ? "" : SUBSEP) field[3]
                }
            }
            count = 0
            for (module in names) sorted[++count] = module
            for (i = 2; i <= count; i++) for (j = i; j > 1 && sorted[j - 1] > sorted[j]; j--) {
                swap = sorted[j]; sorted[j] = sorted[j - 1]; sorted[j - 1] = swap
            }
            for (i = 1; i <= count; i++) {
                module = sorted[i]
                printf "\n%s\nModule: %s\nVersion: %s\nLicense: %s\n", separator, module, version[module], names[module]
                files = split(texts[module], file, SUBSEP)
                for (f = 1; f <= files; f++) {
                    print ""
                    while ((getline line < file[f]) > 0) print line
                    close(file[f])
                }
            }
        }
    '
} > "$OUT"

echo "wrote $OUT"
