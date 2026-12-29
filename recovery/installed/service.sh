#!/system/bin/sh

MODDIR=${0%/*}

. "$MODDIR/start-mihomo.sh"

if [ -f "$MODDIR/disable" ]; then
    update_description "🔴 已停止"
    exit 0
fi

start_mihomo
exit $?
