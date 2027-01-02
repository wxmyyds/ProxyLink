#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
for script in module/*.sh ci/version.sh; do dash -n "$script"; done
node --check module/webroot/app.js
node ci/check-webui.mjs
grep -Fx 'id=proxylink' module/module.prop
grep -Fx 'external-controller: 127.0.0.1:9090' module/config.yaml
if grep -q '^secret:' module/config.yaml; then exit 1; fi
# v1.19.34 compares each ASN payload literally with the numeric MMDB result.
for asn in 4134 4837 9808 45090 37963; do
    grep -Fx "  - IP-ASN,$asn,国内分流" module/config.yaml
done
grep -Fx '  auto-redirect: false' module/config.yaml
grep -Fx '    - any:53' module/config.yaml
grep -Fx '    - tcp://any:53' module/config.yaml
grep -Fx 'ipv6: true' module/config.yaml
grep -Fx '  ipv6: true' module/config.yaml
grep -Fx '  listen: 0.0.0.0:1053' module/config.yaml
grep -Fx '      ports: [80, 8080-8880]' module/config.yaml
for pair in ntp:30 pr:3600 autotest:300; do
    awk -v key="${pair%:*}:" -v value="${pair#*:}" '
        /^[^ ]/ { active = $1 == key }
        active && $1 == "interval:" && $2 == value { found = 1 }
        END { exit !found }
    ' module/config.yaml
done
grep -Fx '  tolerance: 50' module/config.yaml
if grep -Eq '^proxy-providers:|your-subscription-link|proxy_providers/|health-check:' module/config.yaml; then exit 1; fi
for resolver in doh.pub dns.alidns.com; do
    [[ $(grep -Fc -- "- https://$resolver/dns-query" module/config.yaml) == 3 ]]
done
for policy in cn private geolocation-!cn gfw; do
    grep -Fx "    \"geosite:$policy\":" module/config.yaml
done
for resolver in dns.google cloudflare-dns.com; do
    [[ $(grep -Fc "https://$resolver/dns-query#代理设置" module/config.yaml) == 2 ]]
done

# Redirect all Android paths into a disposable tree. No requests to upstream or real proxy process.
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
mod=$root/module
data=$root/adb/proxylink
other=$root/adb/modules/other-service
mkdir -p "$mod" "$other" "$root/adb/ksu/bin"
touch "$other/start-mihomo.sh"
sed "s|/data/adb|$root/adb|g" module/config.yaml > "$mod/config.yaml"
sed "s|/data/adb|$root/adb|g" module/customize.sh > "$mod/customize.sh"
cat > "$root/install" <<'SH'
KSU=true ARCH=arm64 API=34 MODPATH=$FIXTURE_DIR/module
ui_print() { printf '%s\n' "$1"; }
abort() { ui_print "$1"; exit 1; }
set_perm() { :; }
. "$MODPATH/customize.sh"
SH
install_module() { dash "$root/install"; }
install_fail() {
    if install_module > "$root/result" 2>&1; then echo 'Unexpected install success'; exit 1; fi
    grep -Fq "$1" "$root/result" || { echo "Expected install failure: $1"; exit 1; }
    [[ -z $(find "$data/bin" -name '.bootstrap.*' -print -quit 2>/dev/null || :) ]]
}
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
control status | grep -F '已停止'
control version
control logs
[[ ! -e $data ]]
# Only customization downloads the core. Failed installs must leave no executable or temp files.
MODE=offline install_fail 'download failed'
MODE=corrupt install_fail 'archive checksum mismatch'
installer "$(sha "$root/fixture.gz")" incorrect
install_fail 'executable checksum mismatch'
[[ ! -e $data/bin/mihomo ]]
installer "$(sha "$root/fixture.gz")" "$(sha "$root/stub")"
MODE=race install_fail 'Cannot install verified core'
grep -Fx 'preserve' "$data/bin/mihomo"
install_fail 'Invalid existing core'
rm "$data/bin/mihomo"
ln -s "$root/stub" "$data/bin/mihomo"
install_fail 'symbolic link'
expect_fail 'symbolic link' start
rm "$data/bin/mihomo"
install_module
cmp "$root/stub" "$data/bin/mihomo"
[[ $(stat -c %a "$data/bin/mihomo") == 700 && ! -e $data/config.yaml && ! -e $data/ui ]]
rm "$root/curl" "$data/bin/mihomo"
install_module
cmp "$root/stub" "$data/bin/mihomo"
[[ $(tail -1 "$root/requests") == wget && $(wc -l < "$root/requests") == 6 ]]
touch "$mod/disable"
expect_fail 'disabled' start
rm "$mod/disable"
mv "$mod/config.yaml" "$mod/template"
expect_fail 'Cannot deploy configuration' start
[[ ! -e $data/config.yaml && -z $(find "$data" -name '.config.*' -print -quit) ]]
mv "$mod/template" "$mod/config.yaml"
expect_fail 'conflicting service' start
[[ $(stat -c %a "$data") == 700 && $(stat -c %a "$data/config.yaml") == 600 ]]
cmp "$mod/config.yaml" "$data/config.yaml"
touch "$other/disable"
expect_fail 'subscription' start
for empty in 'proxy-providers: {}' 'proxies: []' 'proxy-providers: # empty' \
    'proxy-providers: {old: {type: http, url: "https://example.com/your-subscription-link"}}'; do
    printf '%s\n' "$empty" > "$data/config.yaml"
    expect_fail 'subscription' start
done
for indent in '' '  '; do
    printf 'proxies:\n%s- {name: local, type: direct}\n' "$indent" > "$data/config.yaml"
    expect_fail 'TUN device' start
done
printf 'secret: "test-only"\nexternal-ui: %s/ui\nproxy-providers:\n  test: {type: http, url: "https://example.invalid/test"}\n' "$data" > "$data/config.yaml"
expect_fail 'TUN device' start
touch "$root/tun"
rm "$data/bin/mihomo"
control status | grep -F '核心缺失'
control version
expect_fail 'Core missing' toggle
[[ ! -e $data/bin/mihomo && ! -e $data/ui ]]
# Existing core and settings must survive module upgrade. No download on any lifecycle action.
printf '#!/bin/sh\nexit 44\n' > "$data/bin/mihomo"
chmod 700 "$data/bin/mihomo"
install_module
grep -Fx 'secret: "test-only"' "$data/config.yaml"
grep -Fx 'exit 44' "$data/bin/mihomo"
ln -s "$other" "$data/ui"
expect_fail 'Cannot prepare panel' start
rm "$data/ui"
expect_fail 'Config validation failed' start
[[ -f $data/ui/.manual-install && ! -e $data/ui/index.html ]]
rm "$data/ui/.manual-install"
echo existing > "$data/ui/index.html"
expect_fail 'Config validation failed' start
grep -Fx existing "$data/ui/index.html"
[[ ! -e $data/ui/.manual-install && $(wc -l < "$root/requests") == 6 ]]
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
# The same action must start and then stop the verified process. No actual signals are sent.
rm "$root/stopped"
MODE=valid control toggle
control status | grep -F "PID $(cat "$root/child")"
control toggle | grep -F '已停止'
cmp "$root/child" "$root/stopped"
[[ ! -e $data/mihomo.pid ]]
control status | grep -F '已停止'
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
[[ ! -e $data/mihomo.pid && -e $data/config.yaml && $(wc -l < "$root/requests") == 6 ]]
(
    flock -n 8
    control status | grep -F '已停止'
    control version
    control logs | grep -F '已停止'
    expect_fail 'in progress' clear
    expect_fail 'in progress' toggle
) 8> "$data/.lock"
