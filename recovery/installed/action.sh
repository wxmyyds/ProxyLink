#!/system/bin/sh

MODDIR=${0%/*}

. "$MODDIR/start-mihomo.sh"

if mihomo_running; then
    stop_mihomo || {
        echo "mihomo failed to stop (see log)"
        exit 1
    }
    echo "mihomo stopped"
else
    start_mihomo || {
        echo "mihomo failed to start (see log)"
        exit 1
    }
fi

exit 0