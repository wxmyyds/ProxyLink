#!/system/bin/sh
# Invoked by all three KernelSU lifecycle entries and the module WebUI.
umask 077
MODDIR=${0%/*}
DATA=/data/adb/proxylink
CORE=$DATA/bin/mihomo
CONFIG=$DATA/config.yaml
PIDFILE=$DATA/mihomo.pid
LOG=$DATA/mihomo.log
BB=/data/adb/ksu/bin/busybox

describe() {
    # Best effort: not every KernelSU version supports description overrides.
    if [ -x /data/adb/ksud ]; then
        KSU_MODULE=proxylink /data/adb/ksud module config set --temp override.description "$1" >/dev/null 2>&1 || :
    fi
}

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

note() {
    printf '%s\n' "$1"
    printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$1" >> "$LOG"
}

# PID files may survive reboot, and other modules use the same process name.
owned() {
    case "$1" in ''|*[!0-9]*|0|1) return 1 ;; esac
    [ "$(readlink "/proc/$1/exe" 2>/dev/null)" = "$CORE" ] || return 1
    [ "$(tr '\000' '\n' < "/proc/$1/cmdline" 2>/dev/null)" = "$(printf '%s\n-d\n%s' "$CORE" "$DATA")" ]
}

find_pid() {
    local p
    if [ -r "$PIDFILE" ]; then
        read -r p < "$PIDFILE"
        if owned "$p"; then printf '%s\n' "$p"; return; fi
    fi
    for p in $(pidof mihomo 2>/dev/null); do
        if owned "$p"; then printf '%s\n' "$p"; return; fi
    done
    return 1
}

stage_config() (
    # The EXIT handler is scoped to staging, not the lifecycle status trap.
    temp=$(mktemp "$DATA/.config.XXXXXX") || fail 'Cannot stage config'
    trap 'rm -f "$temp"' EXIT
    trap 'exit 1' HUP INT TERM
    cat "$MODDIR/config.yaml" > "$temp" && ln -T "$temp" "$CONFIG" || fail 'Cannot deploy configuration'
)

prepare() {
    [ ! -L "$DATA/bin" ] && [ ! -L "$CORE" ] && [ ! -L "$CONFIG" ] || fail 'Unexpected symbolic link'
    mkdir -p "$DATA/bin" || fail 'Cannot prepare bin directory'
    if [ ! -e "$CONFIG" ]; then
        stage_config || exit 1
    fi
}

check_enabled() {
    [ ! -e "$MODDIR/disable" ] && [ ! -e "$MODDIR/remove" ] || fail 'Module disabled or pending removal'
}

check_start() {
    local entry
    # Check enabled boot launchers before pidof: a competing service may still be starting.
    for entry in /data/adb/modules/*/start-mihomo.sh; do
        if [ -f "$entry" ] && [ ! -e "${entry%/*}/disable" ]; then
            fail 'Disable the conflicting service and reboot first'
        fi
    done
    if [ -n "$(pidof mihomo 2>/dev/null)" ]; then
        fail 'Another Mihomo process is active; refusing to start'
    fi
    [ -s "$CONFIG" ] || fail 'Empty configuration'
    # Check the template's source sections, not nested group members. Leave YAML validation to Mihomo.
    awk '
        index($0, "https://example.com/your-subscription-link") { legacy = 1 }
        /^[[:space:]]*(#|$)/ { next }
        section && /^-[[:space:]]/ { source = 1; next }
        /^[^[:space:]]/ {
            section = /^(proxy-providers|proxies)[[:space:]]*:/
            if (!section) next
            sub(/^[^:]+:[[:space:]]*/, "")
            if (/^(#|$)/) next
        }
        section && !/^[[:space:]]*(\{[[:space:]]*\}|\[[[:space:]]*\]|null|~)[[:space:]]*(#.*)?$/ { source = 1 }
        END { exit (legacy || !source) }
    ' "$CONFIG" || fail 'Set a subscription in /data/adb/proxylink/config.yaml first'
    [ -r /dev/net/tun ] || fail 'TUN device not available'
}

start() {
    local p i size
    check_enabled
    if p=$(find_pid); then printf 'Already running: %s\n' "$p"; return 0; fi
    trap 'describe "启动未完成 · 请检查配置、服务冲突和日志"' EXIT
    prepare
    check_start
    if [ -f "$LOG" ]; then
        size=$(wc -c < "$LOG") || fail 'Cannot read log size'
        if [ "$size" -gt 5242880 ]; then mv -f "$LOG" "$LOG.1" || fail 'Cannot rotate log'; fi
    fi
    [ -f "$CORE" ] && [ -s "$CORE" ] && [ -x "$CORE" ] && [ ! -L "$CORE" ] || fail 'Core missing or invalid; reinstall the module'
    # v1.19.34 skips AutoDownloadUI for nonempty directories. POST /upgrade/ui replaces the marker.
    if grep -Fxq "external-ui: $DATA/ui" "$CONFIG"; then
        [ ! -L "$DATA/ui" ] && mkdir -p "$DATA/ui" || fail 'Cannot prepare panel directory'
        if [ -z "$(ls -A "$DATA/ui")" ]; then
            (set -C; : > "$DATA/ui/.manual-install") || fail 'Cannot reserve manual panel installation'
        fi
    fi
    describe '正在校验配置'
    note 'Validating configuration'
    "$CORE" -t -d "$DATA" >> "$LOG" 2>&1 || fail 'Config validation failed; check module log'
    # Validation may block on external resources. Recheck before actually launching.
    check_enabled
    check_start
    # Do not let the daemon inherit the lock. Keep the executable in DATA for /upgrade.
    nohup "$BB" setuidgid root:3004 "$CORE" -d "$DATA" 9>&- </dev/null >> "$LOG" 2>&1 &
    p=$!
    i=0
    while [ "$i" -lt 12 ]; do
        sleep 0.5
        if owned "$p"; then
            if ! printf '%s\n' "$p" > "$PIDFILE"; then
                # Roll back this child only. Never look up a replacement PID on failure.
                if ! stop_pid "$p"; then
                    trap - EXIT
                    describe '无法记录 PID · 请检查进程状态'
                    fail 'Cannot record PID; rollback not confirmed, check process status'
                fi
                fail 'Cannot record PID; startup rolled back'
            fi
            trap - EXIT
            describe "运行中 · PID $p"
            note "Mihomo started: $p"
            return 0
        fi
        kill -0 "$p" 2>/dev/null || break
        i=$((i + 1))
    done
    fail 'Startup not confirmed; check module log'
}

stop_pid() {
    local p i
    p=$1
    owned "$p" && kill -TERM "$p" || return 1
    i=0
    while owned "$p" && [ "$i" -lt 10 ]; do
        sleep 0.5
        i=$((i + 1))
    done
    if owned "$p"; then
        kill -KILL "$p" || return 1
        sleep 0.5
    fi
    ! owned "$p"
}

stop() {
    local p
    if p=$(find_pid); then
        printf 'Stopping ProxyLink Mihomo (PID %s)…\n' "$p"
        stop_pid "$p" || fail 'Cannot confirm process stopped'
        if find_pid >/dev/null; then fail 'Another ProxyLink instance is still running; check status'; fi
    else
        printf 'No matching ProxyLink process\n'
    fi
    rm -f "$PIDFILE" || fail 'Cannot remove stale PID file'
    describe '已停止'
    note 'ProxyLink 已停止'
}

[ ! -L "$DATA" ] || fail 'Refusing linked data directory'
# Polling must not block an action or uninstall. Writes recheck actual state under the lock.
case "$1" in
    start|stop|toggle|clear)
        if [ "$1" = stop ] && [ ! -d "$DATA" ]; then exit 0; fi
        mkdir -p "$DATA" && chmod 700 "$DATA" || fail 'Cannot secure data directory'
        exec 9> "$DATA/.lock"
        flock -n 9 || fail 'Service operation in progress' ;;
esac
case "$1" in
    start) start ;;
    stop) stop ;;
    toggle)
        if find_pid >/dev/null; then
            stop
        elif [ -n "$(pidof mihomo 2>/dev/null)" ]; then
            fail 'Mihomo identity mismatch; refusing to start or stop an unverified process'
        else
            start
        fi ;;
    status)
        if p=$(find_pid); then printf '运行中 · PID %s\n' "$p"; else printf '已停止\n'; fi
        if [ ! -e "$CORE" ]; then printf '核心缺失，请重新安装模块\n'; fi
        if [ -f "$CONFIG" ]; then awk '/^log-level:/ {print "日志级别：" $2; exit}' "$CONFIG"; fi
        ;;
    version)
        if [ ! -L "$DATA/bin" ] && [ ! -L "$CORE" ] && [ -f "$CORE" ] && [ -x "$CORE" ]; then
            "$CORE" -v 2>/dev/null | head -n 1
        fi
        ;;
    logs) if [ -f "$LOG" ]; then tail -n 100 "$LOG"; fi ;;
    clear) : > "$LOG" ;;
    *) fail 'Unknown command' ;;
esac
