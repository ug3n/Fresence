#!/usr/bin/env bash
set -euo pipefail

REPO="ug3n/Fresence"
INSTALL_DIR="$HOME/.local/bin"
DATA_DIR="${XDG_DATA_HOME:-$HOME/.local/share}"
DESKTOP_DIR="$DATA_DIR/fresence/desktop"
LAUNCHER="$INSTALL_DIR/fresence-desktop"
CLI="$DESKTOP_DIR/lib/app/resources/fresence"
CLI_LINK="$INSTALL_DIR/fresence"
BASH_COMPLETION="$DATA_DIR/bash-completion/completions/fresence"
FISH_COMPLETION="$DATA_DIR/fish/vendor_completions.d/fresence.fish"
MENU_ENTRY="$DATA_DIR/applications/fresence.desktop"
# Keep in agreement with the autostart entry in client/apps/desktop/.../Autostart.kt.
AUTOSTART_ENTRY="${XDG_CONFIG_HOME:-$HOME/.config}/autostart/fresence.desktop"
# Keep in agreement with followFromSession in client/apps/desktop/.../SessionAutostart.kt.
AUTOSTART_UNITS="${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user"
RELEASES="https://github.com/${REPO}/releases"
NOTICES_ASSET="fresence-third-party-notices.txt"
STALL_SECONDS=30
# Keep in agreement with RELEASE_PUBLIC_KEY_B64 in ReleaseUpdater.kt (the same Ed25519 key, wrapped as SubjectPublicKeyInfo).
RELEASE_PUBLIC_KEY_SPKI="MCowBQYDK2VwAyEANjwJv7b0UNifT19wenVYSLlJQgBcWCUlU7v4Z4iLUrw="

# Written by go generate ./cli/fresence from theme.go.
INK="23;20;28"
case "$(date +%m)" in
    12 | 01)
        NEW_YEAR=true
        DARK=("236;230;240" "169;163;181" "50;46;58" "255;107;112" "122;219;165" "255;122;138" "236;230;240")
        LIGHT=("29;26;34" "95;89;105" "221;214;232" "179;32;44" "21;115;71" "179;32;44" "11;106;138")
        RINGS=("47;107;69" "78;154;99" "255;107;112")
        ;;
    *)
        NEW_YEAR=false
        DARK=("236;230;240" "169;163;181" "50;46;58" "255;176;32" "122;219;165" "255;122;138" "236;230;240")
        LIGHT=("29;26;34" "95;89;105" "221;214;232" "143;91;0" "21;115;71" "179;32;44" "143;91;0")
        RINGS=("122;83;16" "196;134;27" "255;176;32")
        ;;
esac
# End of the generated theme.

UI=false
say() { printf '\033[1;38;2;%sm● %-16s\033[0m%s\n' "$1" "$2" "${3^}"; }

error() {
    if $UI && [ -t 2 ]; then
        say "$BAD" "Not installed" "$1" >&2
    else
        echo "error: $1" >&2
    fi
    exit 1
}

have() { command -v "$1" &>/dev/null; }
home() { echo "${1/#$HOME/\~}"; }

# $1 is a glob for what follows the binary in its exe link: " (deleted)" once an install has replaced its files.
app_running() {
    local root line
    root="$(cd "$DATA_DIR/fresence" 2>/dev/null && pwd -P)" || return 1
    while read -r line; do
        [[ $line == *" -> $root"/*/bin/Fresence?(Tray)$1 ]] && return 0
    done < <(ls -l /proc/[0-9]*/exe 2>/dev/null)
    return 1
}

# Removes only what the installer and the app put there: a link with one of our names that points elsewhere stays.
uninstall() {
    local found=false path pair link mimeapps="${XDG_CONFIG_HOME:-$HOME/.config}/mimeapps.list"
    ! app_running "*" || error "Fresence is running, quit it and run the same command again"
    remove() {
        { [ -e "$1" ] || [ -L "$1" ]; } || return 0
        rm -rf -- "$1" || error "could not remove $(home "$1")"
        echo "removed $(home "$1")"
        found=true
    }
    for pair in "$CLI_LINK:$CLI" "$LAUNCHER:$DESKTOP_DIR/bin/Fresence" \
        "$BASH_COMPLETION:$DESKTOP_DIR/lib/app/resources/completions/fresence.bash" \
        "$FISH_COMPLETION:$DESKTOP_DIR/lib/app/resources/completions/fresence.fish"; do
        link="${pair%%:*}"
        if [ "$(readlink "$link" 2>/dev/null)" = "${pair#*:}" ]; then remove "$link"; fi
    done
    for path in "$MENU_ENTRY" "$AUTOSTART_ENTRY" "$AUTOSTART_UNITS/app-fresence@autostart.service.d" \
        "$AUTOSTART_UNITS/graphical-session.target.wants/app-fresence@autostart.service" "$DATA_DIR/fresence"; do
        remove "$path"
    done
    if grep -q '^x-scheme-handler/fresence=' "$mimeapps" 2>/dev/null; then
        sed -i --follow-symlinks '/^x-scheme-handler\/fresence=/d' "$mimeapps"
        echo "removed the fresence:// handler from $(home "$mimeapps")"
        found=true
    fi
    if ! $found; then
        echo "nothing to remove, this installer has put nothing here"
        return
    fi
    if have update-desktop-database && [ -d "$DATA_DIR/applications" ]; then
        update-desktop-database "$DATA_DIR/applications" >/dev/null 2>&1 || true
    fi
    echo "settings and account data stay in ~/.config/fresence, ~/.local/state/fresence and ~/.cache/fresence"
}

FORCE=false
UNINSTALL=false
case "${1:-}" in
    "") ;;
    --force) FORCE=true ;;
    --uninstall) UNINSTALL=true ;;
    *) error "unknown option $1, the options are --force and --uninstall" ;;
esac

[ "$(uname -s)" = Linux ] || error "this installs the Linux app, see the other builds on the Releases page"
if $UNINSTALL; then
    uninstall
    exit 0
fi
MACHINE="$(uname -m)"
case "$MACHINE" in
    x86_64) DESKTOP_ASSET="fresence-desktop-linux-amd64.tar.gz" ;;
    *) error "unsupported architecture: $MACHINE, only x86_64 is built" ;;
esac

MISSING=()
have curl || have wget || MISSING+=(curl)
have openssl || MISSING+=(openssl)
[ ${#MISSING[@]} -eq 0 ] || error "missing tools: ${MISSING[*]}. Install them and run the same command again"
[[ "$(openssl pkeyutl -help 2>&1)" == *-rawin* ]] || error "openssl is too old to verify the release signature, install OpenSSL 3"

fetch() {
    local show_progress=false
    [ "${3:-}" = progress ] && [ -t 2 ] && show_progress=true
    if have curl; then
        local flags=(-fSL --connect-timeout 15 --retry 3 --speed-limit 1 --speed-time "$STALL_SECONDS")
        if $show_progress; then curl "${flags[@]}" -# -o "$2" "$1"; else curl "${flags[@]}" -s -o "$2" "$1"; fi
    else
        local flags=(--timeout=15 --read-timeout="$STALL_SECONDS" --tries=3)
        if $show_progress; then wget "${flags[@]}" -qO "$2" --show-progress "$1"; else wget "${flags[@]}" -qO "$2" "$1"; fi
    fi
}

# Prints the last redirect target and the size of the final response.
probe() {
    if have curl; then
        curl -fsSLI --connect-timeout 15 "$1"
    else
        wget -q -S --spider --timeout=15 "$1" 2>&1
    fi | tr -d '\r' | awk 'tolower($1) == "location:" { url = $2 } tolower($1) == "content-length:" { size = $2 } END { print url, size + 0 }'
}

if [ -t 1 ] && [ -z "${NO_COLOR:-}" ] && [ "${TERM:-dumb}" != dumb ]; then UI=true; fi

cleanup() {
    if $UI; then printf '\033[0m\033[?25h' || true; fi
    if [ -n "${TYPING:-}" ]; then stty "$TYPING" </dev/tty 2>/dev/null || true; fi
    if [ -n "${WORK_PID:-}" ]; then
        pkill -P "$WORK_PID" 2>/dev/null || true
        kill "$WORK_PID" 2>/dev/null || true
        wait "$WORK_PID" 2>/dev/null || true
    fi
    if [ -n "${STAGE:-}" ]; then
        [ -e "$DESKTOP_DIR" ] || mv "$STAGE/old" "$DESKTOP_DIR" 2>/dev/null || true
        rm -rf "$STAGE" || true
    fi
    rmdir "$DATA_DIR/fresence" 2>/dev/null || true
    rm -rf "${TMP:-}"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

owns_terminal() {
    local group foreground
    read -r _ _ _ _ group _ _ foreground _ <"/proc/$$/stat" && [ "$group" = "$foreground" ]
}

# Every terminal answers the second query, so one that ignores the background query costs no wait.
ask_background() {
    local saved char reply="" hex='([0-9a-fA-F]{2})[0-9a-fA-F]*'
    have stty && owns_terminal && { exec 3<>/dev/tty; } 2>/dev/null || return 1
    if saved="$(stty -g <&3 2>/dev/null)"; then
        stty -echo -icanon min 1 time 0 <&3
        printf '\033]11;?\033\\\033[c' >&3
        while IFS= read -rsn1 -t 1 -u 3 char; do
            reply+=$char
            [[ $reply == *$'\033[?'*c ]] && break
        done
        stty "$saved" <&3
    fi
    exec 3>&-
    [[ $reply =~ rgb:$hex/$hex/$hex ]] || return 1
    BACKGROUND="$((16#${BASH_REMATCH[1]}));$((16#${BASH_REMATCH[2]}));$((16#${BASH_REMATCH[3]}))"
}

is_light() {
    local r g b
    IFS=';' read -r r g b <<<"$1"
    (((r * 299 + g * 587 + b * 114) / 1000 > 127))
}

if $UI; then
    BACKGROUND=$INK
    ask_background || true
    TONES=("${DARK[@]}")
    if is_light "$BACKGROUND"; then TONES=("${LIGHT[@]}"); fi
    TEXT=${TONES[0]} MUTED=${TONES[1]} UNLIT=${TONES[2]} GOOD=${TONES[4]} BAD=${TONES[5]} FLAKE=${TONES[6]}
fi

FRAME_SECONDS=0.05
RESULT_LOGO=30
DRAWN_ROWS=0
FRAME=0

logo_rows() { echo $((($1 * 89 + 100) / 200)); }

# draw <rows> <logo size> <logo column> <logo row> <progress of 1000> <snow of 100>, then per text: <column|row|tone|opacity of 100|bold|text>
draw() {
    local rows=$1 size=$2 left=$3 top=$4 progress=$5 snow=$6
    shift 6
    $NEW_YEAR || snow=0
    printf '\033[?2026h\033[?25l'
    [ "$DRAWN_ROWS" -eq 0 ] || printf '\033[%dA' "$DRAWN_ROWS"
    printf '%s\n' "$@" | LC_ALL=C awk -F'|' -v cols="$((COLS - 1))" -v rows="$rows" -v size="$size" -v tall="$(($(logo_rows "$size") * 2))" \
        -v left="$left" -v top="$((top * 2))" -v progress="$progress" -v snow="$snow" -v time="$FRAME" \
        -v background="$BACKGROUND" -v unlit="$UNLIT" -v flake="$FLAKE" -v ring_tones="${RINGS[*]}" '
    function clamp(v) { return v < 0 ? 0 : (v > 1 ? 1 : v) }
    function mix(from, to, k,    a, b) {
        if (k <= 0) return from
        if (k >= 1) return to
        split(from, a, ";"); split(to, b, ";")
        return int(a[1] + (b[1] - a[1]) * k + 0.5) ";" int(a[2] + (b[2] - a[2]) * k + 0.5) ";" int(a[3] + (b[3] - a[3]) * k + 0.5)
    }
    function hash(i, k,    v) { v = sin(i * i * 12.9898 + i * k * 78.233) * 43758.5453; return v - int(v) + (v < 0) }
    # The radii are those of the three shapes in docs/assets/logo.svg.
    function lighten(tone, k) { return k > 0 ? mix(tone, "255;255;255", k * 0.23) : mix(tone, "0;0;0", -k * 0.42) }
    function logo(    half, unit, unit_y, x, y, dx, dy, d, angle, turn, i, seen, lit, cover, tone, light) {
        split(ring_tones, ring, " ")
        unit = 58 / size; unit_y = 58 / tall
        half = 1.7
        for (y = 0; y < tall; y++) for (x = 0; x < size; x++) {
            dx = (x + 0.5) * unit - 29; dy = 29 - (y + 0.5) * unit_y
            d = sqrt(dx * dx + dy * dy)
            if (d > 28) continue
            angle = atan2(dx, dy); turn = angle / 6.2831853; if (turn < 0) turn++
            light = dy * 0.8 - dx * 0.6
            cover[1] = half - abs(d - 25.07 - 1.21 * cos(12 * angle))
            cover[2] = half - abs(d - 16.63 - 0.76 * cos(9 * angle))
            cover[3] = 10.66 + 0.53 * cos(6 * angle) - d
            for (i = 1; i <= 3; i++) {
                seen = clamp(0.5 + cover[i] / unit)
                if (seen < 0.06) continue
                lit = clamp(progress * 3 / 1000 - i + 1)
                tone = mix(unlit, lighten(ring[i], light / (i < 3 ? d : 10.7)), lit >= 1 ? 1 : clamp((lit - turn) * 30))
                pixel[left + x, top + y] = mix(background, tone, seen)
            }
        }
    }
    function abs(v) { return v < 0 ? -v : v }
    function put(x, y, char, tone, bold) { cell[x, y] = char; style[x, y] = (bold ? "1" : "22") ";38;2;" tone ";49" }
    { for (i = 1; i <= length($6); i++) put($1 + i - 1, $2, substr($6, i, 1), mix(background, $3, $4 / 100), $5) }
    END {
        if (size > 0) logo()
        for (y = 0; y < rows; y++) for (x = 0; x < cols; x++) {
            over = pixel[x, y * 2]; under = pixel[x, y * 2 + 1]
            if (over != "" && under != "") { cell[x, y] = "▀"; style[x, y] = "22;38;2;" over ";48;2;" under }
            else if (over != "") put(x, y, "▀", over)
            else if (under != "") put(x, y, "▄", under)
        }
        for (i = 1; i <= cols * rows / 70 && snow > 0; i++) {
            speed = 0.5 + hash(i, 3) / 2
            y = int(hash(i, 2) * rows + time * speed * 0.18) % rows
            x = int(hash(i, 1) * cols + sin(time * speed * 0.05 + i) * 1.5 + cols) % cols
            near = ""; for (side = x - 3; side <= x + 3; side++) near = near cell[side, y]
            if (near != "") continue
            put(x, y, speed > 0.8 ? "•" : "·", mix(background, flake, (0.35 + 0.9 * (speed - 0.5)) * snow / 100))
        }
        for (y = 0; y < rows; y++) {
            line = ""; gap = ""; last = ""
            for (x = 0; x < cols; x++) {
                if (cell[x, y] == "") { gap = gap " "; continue }
                if (gap != "") { line = line "\033[0m" gap; gap = ""; last = "" }
                if (style[x, y] != last) { last = style[x, y]; line = line "\033[" last "m" }
                line = line cell[x, y]
            }
            print line "\033[0m\033[K"
        }
    }'
    printf '\033[J\033[?2026l'
    DRAWN_ROWS=$rows
    FRAME=$((FRAME + 1))
}

measure() {
    read -r SCREEN_ROWS COLS < <(stty size </dev/tty 2>/dev/null || echo 24 80)
    for LOGO in 40 30 22 0; do
        if [ "$COLS" -gt $((LOGO + 2)) ] && [ "$SCREEN_ROWS" -gt $(($(logo_rows "$LOGO") + 6)) ]; then break; fi
    done
    ROWS=$((SCREEN_ROWS > 1 ? SCREEN_ROWS - 1 : 1))
    LOGO_TOP=$(((ROWS - $(logo_rows "$LOGO") - 4) / 2))
}

draw_progress() {
    local progress=$1 got=$2 note="Only your home folder, no sudo" title="Fresence $VERSION" amount left row
    if [ "$SIZE" -gt 0 ]; then
        printf -v amount '%*d of %d MB' "$((${#SIZE} - 6 > 1 ? ${#SIZE} - 6 : 1))" $((got / 1000000)) $((SIZE / 1000000))
    else
        amount="$((got / 1000000)) MB"
    fi
    left=$(((COLS - ${#title} - 3 - ${#amount}) / 2))
    row=$((LOGO_TOP + $(logo_rows "$LOGO") + 1))
    draw "$ROWS" "$LOGO" $(((COLS - LOGO) / 2)) "$LOGO_TOP" "$progress" 100 \
        "$left|$row|$TEXT|100|1|$title" \
        "$((left + ${#title} + 3))|$row|$MUTED|100||$amount" \
        "$(((COLS - ${#note}) / 2))|$((row + 2))|$MUTED|80||$note"
}

# Unlike a clear, keeps what was on the screen in the scrollback.
scroll_screen_away() {
    local row
    for ((row = 0; row < SCREEN_ROWS; row++)); do echo; done
    printf '\033[H'
}

# Shows the background work until it ends: the logo fills as the partial file grows.
show_work() {
    local file=$1 got=0 real shown=0 working=true
    if have stty && owns_terminal; then
        TYPING="$(stty -g </dev/tty 2>/dev/null || true)"
        [ -z "$TYPING" ] || stty -echo </dev/tty
    fi
    measure
    scroll_screen_away
    trap measure WINCH
    while $working || [ "$shown" -lt 1000 ]; do
        if $working && ! kill -0 "$WORK_PID" 2>/dev/null; then
            working=false
            wait "$WORK_PID" || return 1
        fi
        got="$(stat -c %s "$file" 2>/dev/null || echo "$got")"
        real=1000
        if $working && [ "$SIZE" -gt 0 ]; then real=$((got * 1000 / SIZE)); fi
        shown=$((real - shown > 60 ? shown + 60 : real))
        draw_progress "$shown" "$got"
        sleep "$FRAME_SECONDS"
    done
}

show_result() {
    local state=$1 opening=$2 updates="It updates itself from now on."
    local frames=10 i left size opacity title="Fresence $VERSION" texts
    local final=$((LOGO < RESULT_LOGO ? LOGO : RESULT_LOGO)) start=$(((COLS - LOGO) / 2))
    local column=$((final + 7)) row=$((($(logo_rows "$final") - 2) / 2 + 1)) rows=$(($(logo_rows "$final") + 2))
    trap - WINCH
    if [ "$LOGO" -eq 0 ] || [ "$COLS" -lt 80 ]; then
        LOGO=0 column=0 row=1 rows=4
    fi
    if [ $((column + ${#opening} + ${#updates} + 1)) -lt "$COLS" ]; then opening+=" $updates"; fi
    for ((i = 1; i <= frames * 2; i++)); do
        left=$((i < frames ? frames - i : 0))
        left=$((left * left * left))
        size=$((LOGO == 0 ? 0 : final + (LOGO - final) * left / 1000 / 2 * 2))
        opacity=$((i > frames ? (i - frames) * 100 / frames : 0))
        texts=(
            "$column|$row|$TEXT|$opacity|1|$title"
            "$((column + ${#title} + 2))|$row|$GOOD|$opacity|1|$state"
            "$column|$((row + 1))|$MUTED|$opacity||$opening"
        )
        draw $((i == frames * 2 || ROWS < rows ? rows : ROWS)) \
            "$size" $((3 + (start - 3) * left / 1000)) $((1 + (LOGO_TOP - 1) * left / 1000)) 1000 $((100 - i * 100 / (frames * 2))) "${texts[@]}"
        sleep "$FRAME_SECONDS"
    done
}

ok() { $UI || echo "ok  $1"; }

read -r LATEST_URL _ < <(probe "$RELEASES/latest") || true
TAG="${LATEST_URL##*/}"
[ "${TAG#v}" != "$TAG" ] || error "could not find the latest release on github.com, check the connection"
VERSION="${TAG#v}"
RELEASE="$RELEASES/download/$TAG"
read -r _ SIZE < <(probe "$RELEASE/$DESKTOP_ASSET") || true
INSTALLED="$(grep -o 'fresence\.release=[^ ]*' "$DESKTOP_DIR/lib/app/Fresence.cfg" 2>/dev/null | cut -d= -f2 || true)"

SIZE="${SIZE:-0}"

complete() {
    [ -x "$DESKTOP_DIR/bin/Fresence" ] && [ "$(readlink "$LAUNCHER")" = "$DESKTOP_DIR/bin/Fresence" ] && [ -f "$MENU_ENTRY" ]
}

# The two natives that load before the first window: the Java X11 toolkit and the Skia renderer.
missing_libs() {
    local runtime="$DESKTOP_DIR/lib/runtime/lib" native
    have ldd || return 0
    for native in "$runtime/libawt_xawt.so" "$DESKTOP_DIR"/lib/app/libskiko-*.so; do
        [ ! -f "$native" ] || LD_LIBRARY_PATH="$runtime:$runtime/server" ldd "$native" 2>/dev/null || true
    done | awk '/=> not found/ { print $1 }' | sort -u | paste -sd ' ' -
}

warn_missing_libs() {
    [ -z "$1" ] || echo "warning: Fresence cannot open its window without $1, install them: https://github.com/${REPO}#install" >&2
}

if [ "$INSTALLED" = "$VERSION" ] && ! $FORCE && complete; then
    if $UI; then say "$GOOD" "Installed" "Fresence $VERSION is already here"; else echo "Fresence $VERSION is already installed."; fi
    if app_running " (deleted)"; then echo "Quit the running Fresence and open it again to get $VERSION."; fi
    warn_missing_libs "$(missing_libs)"
    echo "To reinstall: curl -fsSL https://raw.githubusercontent.com/${REPO}/master/packaging/install.sh | bash -s -- --force"
    exit 0
fi

STATE=installed
TITLE="Fresence $VERSION"
if [ -n "$INSTALLED" ] && [ "$INSTALLED" != "$VERSION" ]; then
    STATE="updated from $INSTALLED"
    TITLE="Fresence $INSTALLED -> $VERSION"
fi

refuse() { error "cannot write to $(home "$1"), nothing was installed"; }
writable_dir() { mkdir -p "$1" 2>/dev/null && [ -w "$1" ] || refuse "$1"; }
writable_dir "$INSTALL_DIR"
if [ -e "$MENU_ENTRY" ]; then
    [ -w "$MENU_ENTRY" ] || refuse "$MENU_ENTRY"
else
    writable_dir "$(dirname "$MENU_ENTRY")"
fi
writable_dir "$DATA_DIR/fresence"
if [ -e "$DESKTOP_DIR" ] && [ ! -w "$DESKTOP_DIR" ]; then refuse "$DESKTOP_DIR"; fi

TMP="$(mktemp -d)"
# On the same filesystem as the app, so that the new one is renamed into place.
STAGE="$(mktemp -d "$DATA_DIR/fresence/.install.XXXXXX" 2>/dev/null)" || refuse "$DATA_DIR/fresence"

fetch_notices() {
    fetch "$RELEASE/$NOTICES_ASSET" "$STAGE/$NOTICES_ASSET" &&
        (cd "$STAGE" && grep " ${NOTICES_ASSET}\$" "$TMP/checksums.txt" | sha256sum -c --status -)
}

download() {
    fetch "$RELEASE/checksums.txt" "$TMP/checksums.txt" || error "could not download checksums.txt, check the connection and run the same command again"
    fetch "$RELEASE/checksums.txt.sig" "$TMP/checksums.txt.sig" || error "could not download checksums.txt.sig, check the connection and run the same command again"
    printf -- '-----BEGIN PUBLIC KEY-----\n%s\n-----END PUBLIC KEY-----\n' "$RELEASE_PUBLIC_KEY_SPKI" > "$TMP/release-key.pem"
    openssl pkeyutl -verify -pubin -inkey "$TMP/release-key.pem" -rawin -in "$TMP/checksums.txt" -sigfile "$TMP/checksums.txt.sig" >/dev/null 2>&1 ||
        error "the signature of checksums.txt is not from the Fresence release key, nothing was installed"
    SIGNED_TAG="$(awk '$1 == "release" { print $2 }' "$TMP/checksums.txt")"
    [ "$SIGNED_TAG" = "$TAG" ] || error "the signed checksums.txt is for release ${SIGNED_TAG:-none}, not $TAG, nothing was installed"
    ok "signed by the Fresence release key"

    if ! fetch_notices 2>/dev/null; then
        rm -f "$STAGE/$NOTICES_ASSET"
        echo "warning: could not download ${NOTICES_ASSET}" >&2
    fi

    if ! $UI && [ ! -t 2 ]; then echo "downloading ${DESKTOP_ASSET}..."; fi
    fetch "$RELEASE/$DESKTOP_ASSET" "$STAGE/$DESKTOP_ASSET" progress ||
        error "download failed, check the connection and the free disk space, then run the same command again"
    (cd "$STAGE" && grep " ${DESKTOP_ASSET}\$" "$TMP/checksums.txt" | sha256sum -c --status -) ||
        error "the download is damaged, run the same command again"
    ok "the download matches its checksum"
    tar -C "$STAGE" -xzf "$STAGE/$DESKTOP_ASSET" 2>/dev/null ||
        error "could not unpack the download, check the free disk space, nothing was installed"
    [ -x "$STAGE/Fresence/bin/Fresence" ] && [ -f "$STAGE/Fresence/lib/app/Fresence.cfg" ] ||
        error "the download has no app in it, nothing was installed"
}

if $UI; then
    WORK_LOG="$TMP/work.log"
    download >"$WORK_LOG" 2>&1 &
    WORK_PID=$!
    if ! show_work "$STAGE/$DESKTOP_ASSET"; then
        grep -v '^error: ' "$WORK_LOG" >&2 || true
        error "$(sed -n 's/^error: //p' "$WORK_LOG" | tail -n 1)"
    fi
    WORK_PID=""
    WARNINGS="$(grep '^warning: ' "$WORK_LOG" || true)"
else
    SIZE_NOTE=""
    [ "$SIZE" -gt 0 ] && SIZE_NOTE=" ($((SIZE / 1000000)) MB)"
    echo "$TITLE for Linux $MACHINE$SIZE_NOTE"
    echo
    echo "Files go only to your home folder, no sudo:"
    printf '  %-46s %s\n' \
        "$(home "$DESKTOP_DIR")" "the app" \
        "$(home "$LAUNCHER")" "launcher" \
        "$(home "$CLI_LINK")" "the fresence command" \
        "$(home "$DATA_DIR")/{bash-completion,fish}" "its Tab completion" \
        "$(home "$MENU_ENTRY")" "menu entry and fresence:// links" \
        "$(home "$AUTOSTART_ENTRY")" "autostart, on after your first sign-in"
    echo "To turn autostart off: Start on login in Settings."
    echo
    download
fi
# cleanup puts the old app back while the new one is not in its place.
if [ -e "$DESKTOP_DIR" ]; then mv "$DESKTOP_DIR" "$STAGE/old" 2>/dev/null || refuse "$DESKTOP_DIR"; fi
mv "$STAGE/Fresence" "$DESKTOP_DIR" 2>/dev/null || refuse "$DESKTOP_DIR"
# Keep in agreement with AppImage.staged in client/apps/desktop/.../DesktopUpdate.kt: a running app swaps that update in when it quits.
mv "$DESKTOP_DIR.staged" "$STAGE/staged" 2>/dev/null || true
[ ! -f "$STAGE/$NOTICES_ASSET" ] || mv -f "$STAGE/$NOTICES_ASSET" "$DATA_DIR/fresence/$NOTICES_ASSET"
ln -sfn "$DESKTOP_DIR/bin/Fresence" "$LAUNCHER"
# Keep the launcher names in agreement with client/apps/desktop/.../Launchers.kt, which writes its resolved path into the entry.
if [ ! -x "$DESKTOP_DIR/bin/FresenceTray" ] && [ -w "$AUTOSTART_ENTRY" ]; then
    entry="$(<"$AUTOSTART_ENTRY")"
    for bin in "$DESKTOP_DIR/bin" "$(cd "$DESKTOP_DIR/bin" && pwd -P)"; do
        if [[ $entry == *"$bin/FresenceTray"* ]]; then
            entry="${entry//"$bin/FresenceTray"/"$bin/Fresence"}"
            printf '%s\n' "$entry" > "$AUTOSTART_ENTRY"
        fi
    done
fi
link_own() {
    if [ "$(readlink "$2" 2>/dev/null)" != "$1" ] && { [ -e "$2" ] || [ -L "$2" ]; }; then return 1; fi
    ln -sfn "$1" "$2"
}
if [ -x "$CLI" ]; then
    if link_own "$CLI" "$CLI_LINK"; then
        for pair in "fresence.bash:$BASH_COMPLETION" "fresence.fish:$FISH_COMPLETION"; do
            script="$DESKTOP_DIR/lib/app/resources/completions/${pair%%:*}"
            link="${pair#*:}"
            if [ -f "$script" ] && mkdir -p "$(dirname "$link")"; then link_own "$script" "$link" || true; fi
        done
    else
        LINK_WARNING="warning: $(home "$CLI_LINK") belongs to something else, the fresence command was not linked"
        if $UI; then WARNINGS+=$'\n'"$LINK_WARNING"; else echo "$LINK_WARNING" >&2; fi
    fi
fi
# Keep in agreement with upgradeEntry in client/apps/desktop/.../SchemeHandler.kt.
cat > "$MENU_ENTRY" <<EOF
[Desktop Entry]
Type=Application
Name=Fresence
Exec=$LAUNCHER %u
Icon=$DESKTOP_DIR/lib/Fresence.png
Categories=Network;
MimeType=x-scheme-handler/fresence;
StartupWMClass=fresence
EOF
if have update-desktop-database; then
    update-desktop-database "$(dirname "$MENU_ENTRY")" >/dev/null 2>&1 || true
fi
if have xdg-mime; then
    xdg-mime default fresence.desktop x-scheme-handler/fresence >/dev/null 2>&1 || true
fi

LIBS="$(missing_libs)"
# A second start only opens the window of the running app, which stays on the old version.
RUNNING=false
STARTS=false
STARTED=false
FAILED=false
NO_X=false
# The app exits within a few seconds when it cannot open the X display.
survives_start() {
    local tick
    for ((tick = 0; tick < 40; tick++)); do
        kill -0 "$1" 2>/dev/null || { wait "$1"; return; }
        sleep 0.1
    done
}
start_app() {
    setsid "$LAUNCHER" </dev/null >/dev/null 2>&1 &
    if survives_start $!; then STARTED=true; else FAILED=true; fi
}
if app_running "*"; then
    RUNNING=true
elif [ -z "$LIBS" ] && [ -n "${DISPLAY:-}" ]; then
    STARTS=true
elif [ -z "$LIBS" ] && [ -n "${WAYLAND_DISPLAY:-}" ]; then
    NO_X=true
fi

if $UI; then
    NEXT="Start it from the menu."
    if [ -n "$LIBS" ]; then NEXT="Libraries are missing, see below."; fi
    if $STARTS; then NEXT="The window is opening."; fi
    if $NO_X; then NEXT="Turn on XWayland, then start it."; fi
    if $RUNNING; then NEXT="Quit the running Fresence and open it again."; fi
    show_result "$STATE" "$NEXT"
    # A tiling window manager resizes the terminal when the window opens, so the app starts after the last frame.
    if $STARTS; then start_app; fi
    if $FAILED; then WARNINGS+=$'\n'"Fresence could not start, run $(home "$LAUNCHER") in a terminal to see why"; fi
    printf '%s\n' "$WARNINGS" | sed '/^$/d' >&2
else
    if $STARTS; then start_app; fi
    if $RUNNING; then
        ok "installed, quit the running Fresence and open it again to get $VERSION"
    elif $STARTED; then
        ok "installed, Fresence is starting"
    elif [ -n "$LIBS" ]; then
        ok "installed, libraries are missing, see below"
    elif $FAILED; then
        ok "installed, Fresence could not start, run $(home "$LAUNCHER") in a terminal to see why"
    elif $NO_X; then
        ok "installed, Fresence needs an X display and this session has none, turn on XWayland and start it from the menu"
    else
        ok "installed, start Fresence from the menu or with $(home "$LAUNCHER")"
    fi
    echo "    it updates itself from now on"
    echo "    to remove: curl -fsSL https://raw.githubusercontent.com/${REPO}/master/packaging/install.sh | bash -s -- --uninstall"
fi
warn_missing_libs "$LIBS"
rm -rf "$DATA_DIR/fresence"/.install.*
