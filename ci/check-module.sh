#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
for script in module/*.sh; do dash -n "$script"; done
node --check module/webroot/app.js
grep -Fx 'id=proxylink' module/module.prop
grep -Fx 'external-controller: 127.0.0.1:9090' module/config.yaml
if grep -q '^secret:' module/config.yaml; then exit 1; fi

# Redirect all Android paths into a disposable tree; never run a proxy in CI.
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
mod=$root/module
data=$root/adb/proxylink
other=$root/adb/modules/other-service
mkdir -p "$mod/bin" "$other"
touch "$other/start-mihomo.sh"
cp module/config.yaml "$mod/"
printf '#!/bin/sh\nexit 42\n' > "$mod/bin/mihomo"
sed "s|/data/adb|$root/adb|g;s|/dev/net/tun|$root/no-tun|g;s|/proc/|$root/proc/|g" module/control.sh > "$mod/control.sh"
control() { dash "$mod/control.sh" "$@"; }
expect_fail() {
    local match=$1
    shift
    if control "$@" > "$root/result" 2>&1; then echo 'Unexpected success'; exit 1; fi
    grep -Fq "$match" "$root/result"
}
control stop
[[ ! -e $data ]]
touch "$mod/disable"
expect_fail 'disabled' start
rm "$mod/disable"
expect_fail 'conflicting service' start
[[ $(stat -c %a "$data") == 700 && $(stat -c %a "$data/config.yaml") == 600 ]]
grep -Eq '^secret: "[a-f0-9]{32}"$' "$data/config.yaml"
[[ -x $data/bin/mihomo ]]
touch "$other/disable"
expect_fail 'subscription' start
printf 'custom config\n' > "$data/config.yaml"
printf 'preserved\n' > "$data/bin/mihomo"
expect_fail 'TUN device' start
grep -Fx 'custom config' "$data/config.yaml"
grep -Fx 'preserved' "$data/bin/mihomo"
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
