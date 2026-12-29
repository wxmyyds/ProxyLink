#!/system/bin/sh
# Sourced by control.sh under its lifecycle lock. These pins are only for first deployment.
CORE_VERSION=v1.19.34
CORE_REVISION=0455d0d28c4526937380505153e65a843d8612e8
CORE_URL=https://github.com/MetaCubeX/mihomo/releases/download/$CORE_VERSION/mihomo-android-arm64-v8-$CORE_VERSION.gz
ARCHIVE_SHA256=48a71fc6a68e2909587176e0ab7185d8f2fac298fa96ccdacf30ea86ab2359b5
CORE_SHA256=1369bebba2b7a6fe971fe6ece0cb5aa18c81e49c89dd8340f43e5e7583d3da36

fetch_archive() {
    if [ -x /system/bin/curl ]; then
        /system/bin/curl -q -fsL --proto '=https' --proto-redir '=https' --max-redirs 5 \
            --connect-timeout 15 --max-time 150 --max-filesize 33554432 -o "$1" "$CORE_URL"
    else
        # BusyBox TLS support varies. Never rely on transport alone for authenticity.
        "$BB" timeout -k 5 150 "$BB" wget -q -T 30 -O "$1" "$CORE_URL"
    fi
}

verify_file() {
    local digest
    digest=$(sha256sum "$1") || return 1
    [ "${digest%% *}" = "$2" ]
}

# A subshell keeps cleanup separate from start's status trap. Never expose a partial executable.
deploy_core() (
    stage=$(mktemp -d "$DATA/bin/.bootstrap.XXXXXX") || fail 'Cannot stage core'
    trap 'rm -f "$stage/core.gz" "$stage/core"; rmdir "$stage"' EXIT
    trap 'exit 1' HUP INT TERM
    describe "正在下载核心 · $CORE_VERSION"
    note "Downloading initial core $CORE_VERSION"
    # Limit even a chunked or overlong response before writing to the device.
    (ulimit -f 65536 && fetch_archive "$stage/core.gz") || fail 'Core download failed; check access to GitHub and retry start'
    verify_file "$stage/core.gz" "$ARCHIVE_SHA256" || fail 'Core archive checksum mismatch'
    gzip -dc "$stage/core.gz" > "$stage/core" || fail 'Cannot unpack core'
    verify_file "$stage/core" "$CORE_SHA256" || fail 'Core executable checksum mismatch'
    # Same filesystem, atomic publication, and unlike a plain rename cannot replace an existing file.
    chmod 700 "$stage/core" && ln -T "$stage/core" "$CORE" || fail 'Cannot install verified core'
    note "Installed verified core $CORE_VERSION"
)
