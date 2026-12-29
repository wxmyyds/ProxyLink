#!/system/bin/sh
MODDIR=${0%/*}
exec /data/adb/ksu/bin/busybox sh -o standalone "$MODDIR/control.sh" toggle
