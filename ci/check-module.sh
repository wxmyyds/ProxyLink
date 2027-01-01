#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
for script in module/*.sh ci/version.sh; do dash -n "$script"; done
node --check module/webroot/app.js
node ci/check-webui.mjs
# Host tests use only t.TempDir fixtures and the public configuration template.
go -C module/subscription test -mod=readonly -count=1 ./...
go -C module/subscription mod verify
grep -Fx 'id=proxylink' module/module.prop
grep -Fx 'external-controller: 127.0.0.1:9090' module/config.yaml
if grep -q '^secret:' module/config.yaml; then exit 1; fi

# Redirect all Android paths into a disposable tree. No requests to upstream or real proxy process.
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
mod=$root/module
data=$root/adb/proxylink
other=$root/adb/modules/other-service
mkdir -p "$mod" "$other" "$root/adb/ksu/bin"
touch "$other/start-mihomo.sh"
cp module/config.yaml "$mod/"
sed "s|/data/adb|$root/adb|g;s|/dev/net/tun|$root/tun|g;s|/proc/|$root/proc/|g" module/control.sh > "$mod/control.sh"
control() { dash "$mod/control.sh" "$@"; }
expect_fail() {
    local match=$1
    shift
    if control "$@" > "$root/result" 2>&1; then echo 'Unexpected success'; exit 1; fi
    grep -Fq "$match" "$root/result" || { echo "Expected failure: $match"; exit 1; }
    [[ -z $(find "$data/bin" -name '.bootstrap.*' -print -quit 2>/dev/null || :) ]]
}

# Prepare a synthetic pinned payload which fails the config check, never the daemon entry point.
printf '#!/bin/sh\n[ "$1" = -t ] || exit 43\nexit 42\n' > "$root/stub"
gzip -n -c "$root/stub" > "$root/fixture.gz"
sha() { sha256sum "$1" | cut -d' ' -f1; }
installer() {
    sed "s|/system/bin/curl|$root/curl|g;s/^ARCHIVE_SHA256=.*/ARCHIVE_SHA256=$1/;s/^CORE_SHA256=.*/CORE_SHA256=$2/" \
        module/core.sh > "$mod/core.sh"
}
installer "$(sha "$root/fixture.gz")" "$(sha "$root/stub")"
export FIXTURE_DIR=$root
cat > "$root/curl" <<'SH'
#!/bin/sh
set -eu
echo curl >> "$FIXTURE_DIR/requests"
while [ "$1" != -o ]; do shift; done
case "$3" in https://github.com/MetaCubeX/mihomo/releases/download/*) ;; *) exit 2 ;; esac
case "${MODE:-}" in
    offline) exit 28 ;;
    corrupt) printf 'bad archive' > "$2"; exit 0 ;;
    race) printf 'preserve' > "$FIXTURE_DIR/adb/proxylink/bin/mihomo" ;;
    disable) touch "$FIXTURE_DIR/module/disable" ;;
esac
cp "$FIXTURE_DIR/fixture.gz" "$2"
SH
cat > "$root/adb/ksu/bin/busybox" <<'SH'
#!/bin/sh
set -eu
[ "$1" = timeout ] && [ "$6" = wget ] && [ "${10}" = -O ] || exit 2
echo wget >> "$FIXTURE_DIR/requests"
cp "$FIXTURE_DIR/fixture.gz" "${11}"
SH
chmod +x "$root/curl" "$root/adb/ksu/bin/busybox"
control stop
[[ ! -e $data ]]
touch "$mod/disable"
expect_fail 'disabled' start
rm "$mod/disable"
mv "$mod/config.yaml" "$mod/template"
expect_fail 'Cannot deploy configuration' start
[[ ! -e $data/config.yaml && -z $(find "$data" -name '.config.*' -print -quit) ]]
mv "$mod/template" "$mod/config.yaml"
expect_fail 'conflicting service' start
[[ $(stat -c %a "$data") == 700 && $(stat -c %a "$data/config.yaml") == 600 ]]
grep -Eq '^secret: "[a-f0-9]{32}"$' "$data/config.yaml"
touch "$other/disable"
expect_fail 'subscription' start
printf 'custom config\n' > "$data/config.yaml"
expect_fail 'TUN device' start
[[ ! -e $data/bin/mihomo && ! -e $root/requests ]]
touch "$root/tun"
control status | grep -F '尚未下载核心'
control version
ln -s "$root/stub" "$data/bin/mihomo"
expect_fail 'symbolic link' start
rm "$data/bin/mihomo"
[[ ! -e $root/requests ]]
MODE=offline expect_fail 'download failed' start
MODE=corrupt expect_fail 'archive checksum mismatch' start
installer "$(sha "$root/fixture.gz")" incorrect
expect_fail 'executable checksum mismatch' start
[[ ! -e $data/bin/mihomo ]]
installer "$(sha "$root/fixture.gz")" "$(sha "$root/stub")"
MODE=race expect_fail 'Cannot install verified core' start
grep -Fx 'preserve' "$data/bin/mihomo"
expect_fail 'Invalid existing core' start
rm "$data/bin/mihomo"
# A completed download must not bypass a disable request made while the transfer was running.
MODE=disable expect_fail 'disabled' start
rm "$mod/disable"
cmp "$root/stub" "$data/bin/mihomo"
expect_fail 'Config validation failed' start
[[ $(stat -c %a "$data/bin/mihomo") == 700 ]]
rm "$root/curl" "$data/bin/mihomo"
expect_fail 'Config validation failed' toggle
cmp "$root/stub" "$data/bin/mihomo"
[[ $(tail -1 "$root/requests") == wget ]]
[[ $(wc -l < "$root/requests") == 6 ]]
# Simulate an upgraded executable. Starting again must not download or downgrade it.
printf '#!/bin/sh\nexit 44\n' > "$data/bin/mihomo"
expect_fail 'Config validation failed' start
[[ $(wc -l < "$root/requests") == 6 ]]
grep -Fx 'custom config' "$data/config.yaml"
grep -Fx 'exit 44' "$data/bin/mihomo"
# Validation can block: recheck disabled, removal and conflict markers before launch.
cat > "$data/bin/mihomo" <<'SH'
#!/bin/sh
[ "$1" = -t ] || exit 43
case "$MODE" in
    disable|remove) touch "$FIXTURE_DIR/module/$MODE" ;;
    conflict) rm "$FIXTURE_DIR/adb/modules/other-service/disable" ;;
esac
SH
for marker in disable remove; do
    MODE=$marker expect_fail 'disabled' start
    rm "$mod/$marker"
done
MODE=conflict expect_fail 'conflicting service' start
touch "$other/disable"
# A fake child publishes only synthetic /proc entries. Intercept kill in the test copy;
# no test signal may reach a process even if a PID is stale or recycled.
cat > "$root/adb/ksu/bin/busybox" <<'SH'
#!/bin/sh
set -eu
[ "$1" = setuidgid ] && [ "$2" = root:3004 ] || exit 2
proc=$FIXTURE_DIR/proc/$$
mkdir -p "$proc"
printf '%s\0' "$3" "$4" "$5" > "$proc/cmdline"
echo "$$" > "$FIXTURE_DIR/child"
ln -s "$3" "$proc/exe"
SH
cat > "$root/mock-signal" <<'SH'
kill() {
    [ "$1" = -TERM ] && [ "$2" = "$(cat "$FIXTURE_DIR/child")" ] || return 1
    echo "$2" >> "$FIXTURE_DIR/stopped"
    rm "$FIXTURE_DIR/proc/$2/exe"
}
SH
sed -i '1a. "$FIXTURE_DIR/mock-signal"' "$mod/control.sh"
mkdir "$data/mihomo.pid"
MODE=valid expect_fail 'startup rolled back' start
cmp "$root/child" "$root/stopped"
rmdir "$data/mihomo.pid"
# Check both executable and exact arguments in a synthetic proc tree.
echo $$ > "$data/mihomo.pid"
mkdir -p "$root/proc/$$"
ln -s "$data/bin/mihomo" "$root/proc/$$/exe"
printf '%s\0' "$data/bin/mihomo" -d "$data" > "$root/proc/$$/cmdline"
control status | grep -F "PID $$"
# A stale PID must not cause an unrelated process to be signalled.
printf '%s\0' "$data/bin/mihomo" -d "$root/other" > "$root/proc/$$/cmdline"
control status | grep -F '已停止'
control stop
kill -0 $$
[[ -e $data/config.yaml ]]
(
    flock -n 8
    expect_fail 'in progress' toggle
) 8> "$data/.lock"
