#!/system/bin/sh

MODDIR=${0%/*}
DATA_DIR=/data/adb/mihomo

if [ -f "$MODDIR/start-mihomo.sh" ]; then
    . "$MODDIR/start-mihomo.sh"
    stop_mihomo
fi

rm -rf "$DATA_DIR"

exit 0
