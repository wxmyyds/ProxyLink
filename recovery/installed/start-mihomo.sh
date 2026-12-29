#!/system/bin/sh

umask 077

MODDIR=${0%/*}
DATA_DIR=/data/adb/mihomo
LOG_FILE=$DATA_DIR/mihomo.log
PID_FILE=$DATA_DIR/mihomo.pid
LOCK_DIR=$DATA_DIR/.lock
MIHOMO_BIN=$DATA_DIR/bin/mihomo
LOG_MAX_BYTES=5242880

log() {
    local msg="[$(date '+%Y-%m-%d %H:%M:%S')] $1"
    echo "$msg" >> "$LOG_FILE" 2>&1
    echo "$msg"
}

find_busybox() {
    if command -v busybox > /dev/null 2>&1; then
        command -v busybox
        return 0
    fi
    if [ -x /data/adb/ksu/bin/busybox ]; then
        echo /data/adb/ksu/bin/busybox
        return 0
    fi
    if [ -x /data/adb/magisk/busybox ]; then
        echo /data/adb/magisk/busybox
        return 0
    fi
    return 1
}

net_raw_gid() {
    GID=$(id -g net_raw 2>/dev/null)
    [ -z "$GID" ] && GID=3004
    echo "$GID"
}

acquire_lock() {
    mkdir -p "$DATA_DIR" || return 1
    if mkdir "$LOCK_DIR" 2>/dev/null; then
        printf '%s\n' "$$" > "$LOCK_DIR/pid"
        return 0
    fi

    local lock_pid
    lock_pid=$(cat "$LOCK_DIR/pid" 2>/dev/null)
    if [ -n "$lock_pid" ] && kill -0 "$lock_pid" 2>/dev/null; then
        return 1
    fi

    rm -rf "$LOCK_DIR"
    mkdir "$LOCK_DIR" 2>/dev/null || return 1
    printf '%s\n' "$$" > "$LOCK_DIR/pid"
}

release_lock() {
    rm -rf "$LOCK_DIR"
}

rotate_log() {
    [ -f "$LOG_FILE" ] || return 0
    local log_size
    log_size=$(wc -c < "$LOG_FILE" 2>/dev/null) || return 0
    if [ "$log_size" -gt "$LOG_MAX_BYTES" ]; then
        mv -f "$LOG_FILE" "$LOG_FILE.1" 2>/dev/null || return 1
    fi
}

missing_geodata() {
    local f missing=""
    for f in geoip.dat geosite.dat country.mmdb GeoLite2-ASN.mmdb; do
        if [ ! -f "$DATA_DIR/$f" ]; then
            missing="$missing $f"
        fi
    done
    printf '%s' "$missing"
}

validate_config() {
    local test_log="$DATA_DIR/.config-test.log"
    if ! "$MIHOMO_BIN" -t -d "$DATA_DIR" > "$test_log" 2>&1; then
        cat "$test_log" >> "$LOG_FILE" 2>/dev/null
        if grep -qiE 'geoip|geosite|mmdb|asn|download|network|timeout' "$test_log" 2>/dev/null; then
            log "FATAL: mihomo config test failed: Geo data missing or network unavailable (see log above). First boot needs network for Geo files."
            update_description "🔴 启动失败(Geo/网络)"
        else
            log "FATAL: mihomo rejected config.yaml; check the configuration error above"
            update_description "🔴 配置错误"
        fi
        rm -f "$test_log"
        return 1
    fi
    rm -f "$test_log"
    return 0
}

pid_is_mihomo() {
    local pid="$1" cmdline
    [ -n "$pid" ] || return 1
    [ -r "/proc/$pid/cmdline" ] || return 1
    cmdline=$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null) || return 1
    case "$cmdline" in
        "$MIHOMO_BIN -d $DATA_DIR"|"$MIHOMO_BIN -d $DATA_DIR "*) return 0 ;;
    esac
    return 1
}

mihomo_pid() {
    local pid
    if [ -r "$PID_FILE" ]; then
        pid=$(cat "$PID_FILE" 2>/dev/null)
        if pid_is_mihomo "$pid"; then
            echo "$pid"
            return 0
        fi
        rm -f "$PID_FILE"
    fi

    for pid in $(pgrep -f "$MIHOMO_BIN -d $DATA_DIR" 2>/dev/null); do
        if pid_is_mihomo "$pid"; then
            echo "$pid"
            return 0
        fi
    done
    return 1
}

mihomo_running() {
    [ -n "$(mihomo_pid)" ]
}

_start_mihomo() {
    if mihomo_running; then
        return 0
    fi

    mkdir -p "$DATA_DIR" || {
        log "FATAL: failed to create data directory: $DATA_DIR"
        update_description "🔴 启动失败"
        return 1
    }

    if [ ! -f "$DATA_DIR/config.yaml" ]; then
        if [ ! -f "$MODDIR/config.yaml" ]; then
            log "FATAL: config template missing: $MODDIR/config.yaml"
            update_description "🔴 启动失败"
            return 1
        fi
        cp "$MODDIR/config.yaml" "$DATA_DIR/config.yaml" 2>/dev/null
        if [ -f "$DATA_DIR/config.yaml" ]; then
            log "config.yaml not found, template copied from module"
        fi
    fi

    if [ ! -f "$DATA_DIR/config.yaml" ]; then
        log "FATAL: no config.yaml in $DATA_DIR"
        update_description "🔴 启动失败"
        return 1
    fi

    if grep -q 'https://example.com/your-subscription-link' "$DATA_DIR/config.yaml" 2>/dev/null; then
        log "warning: subscription URL is still the example placeholder; no proxy nodes will be available"
    fi

    if [ ! -r /dev/net/tun ]; then
        log "FATAL: /dev/net/tun not available, TUN mode cannot start"
        update_description "🔴 启动失败"
        return 1
    fi

    if [ ! -x "$MIHOMO_BIN" ]; then
        chmod 755 "$MIHOMO_BIN"
    fi
    if [ ! -x "$MIHOMO_BIN" ]; then
        log "FATAL: mihomo binary not executable: $MIHOMO_BIN"
        update_description "🔴 启动失败"
        return 1
    fi

    local geo_missing
    geo_missing=$(missing_geodata)
    if [ -n "$geo_missing" ]; then
        log "warning: Geo data missing ($geo_missing); mihomo will download them on start (needs network on first boot)"
    fi

    rotate_log || log "warning: failed to rotate log"
    if ! validate_config; then
        return 1
    fi
    rm -f "$PID_FILE"

    BB=$(find_busybox)
    if [ -n "$BB" ]; then
        GID=$(net_raw_gid)
        nohup "$BB" setuidgid "root:$GID" "$MIHOMO_BIN" -d "$DATA_DIR" >> "$LOG_FILE" 2>&1 &
    else
        nohup "$MIHOMO_BIN" -d "$DATA_DIR" >> "$LOG_FILE" 2>&1 &
    fi
    MIHOMO_PID=$!
    printf '%s\n' "$MIHOMO_PID" > "$PID_FILE"

    local i=0
    while ! pid_is_mihomo "$MIHOMO_PID" && [ "$i" -lt 12 ]; do
        sleep 0.5
        i=$((i + 1))
    done

    if pid_is_mihomo "$MIHOMO_PID"; then
        log "mihomo started, pid=$MIHOMO_PID"
        update_description "🟢 运行中 [PID: $MIHOMO_PID]"
        return 0
    else
        rm -f "$PID_FILE"
        log "mihomo exited immediately, check config or log above"
        update_description "🔴 启动失败"
        return 1
    fi
}

start_mihomo() {
    acquire_lock || {
        log "mihomo start already in progress"
        return 1
    }
    trap 'release_lock' 0 INT TERM
    _start_mihomo
    local result=$?
    release_lock
    trap - 0 INT TERM
    return "$result"
}

_stop_mihomo() {
    local pid
    pid=$(mihomo_pid)
    if [ -z "$pid" ]; then
        log "mihomo already stopped"
        update_description "🔴 已停止"
        return 0
    fi

    log "stopping mihomo, pid=$pid"
    kill "$pid" 2>/dev/null
    local i=0
    while pid_is_mihomo "$pid" && [ "$i" -lt 10 ]; do
        sleep 0.5
        i=$((i + 1))
    done
    if pid_is_mihomo "$pid"; then
        log "warning: mihomo did not stop after $i checks, sending SIGKILL"
        kill -9 "$pid" 2>/dev/null
        sleep 0.5
    fi
    if pid_is_mihomo "$pid"; then
        log "FATAL: mihomo did not stop"
        update_description "🔴 停止失败"
        return 1
    fi

    rm -f "$PID_FILE"
    log "mihomo stopped"
    update_description "🔴 已停止"
    return 0
}

stop_mihomo() {
    acquire_lock || {
        log "mihomo stop already in progress"
        return 1
    }
    trap 'release_lock' 0 INT TERM
    _stop_mihomo
    local result=$?
    release_lock
    trap - 0 INT TERM
    return "$result"
}

restart_mihomo() {
    log "restarting mihomo"
    stop_mihomo || return 1
    start_mihomo
}

update_description() {
    local description="$1" module_id
    module_id=$(grep "^id=" "$MODDIR/module.prop" 2>/dev/null | cut -d'=' -f2)
    [ -n "$module_id" ] || return 0
    if [ -x /data/adb/ksud ]; then
        KSU_MODULE="$module_id" MODULE_ID="$module_id" /data/adb/ksud module config set override.description "$description" 2>/dev/null
    elif [ -x /data/adb/apd ]; then
        KSU_MODULE="$module_id" MODULE_ID="$module_id" /data/adb/apd module config set override.description "$description" 2>/dev/null
    fi
}
