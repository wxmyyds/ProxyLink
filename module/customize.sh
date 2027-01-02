#!/system/bin/sh
# Sourced by KernelSU after extraction. Do not start services or modify existing configuration.
[ "$KSU" = true ] || abort 'ProxyLink requires KernelSU'
[ "$ARCH" = arm64 ] || abort 'Only Android arm64 is supported'
[ "$API" -ge 34 ] || abort 'This build targets Android 14 and later'
[ -s "$MODPATH/core.sh" ] || abort 'Missing core installer'
[ -s "$MODPATH/config.yaml" ] || abort 'Missing configuration template'
for script in service action uninstall control; do
    set_perm "$MODPATH/$script.sh" 0 0 0755 || abort 'Script permissions failed'
done
set_perm "$MODPATH/core.sh" 0 0 0644 || abort 'Installer permissions failed'
# Keep the installer environment intact; only publish a missing, verified executable.
(
    umask 077
    DATA=/data/adb/proxylink
    CORE=$DATA/bin/mihomo
    BB=/data/adb/ksu/bin/busybox
    fail() { ui_print "! $1"; exit 1; }
    [ ! -L "$DATA" ] && [ ! -L "$DATA/bin" ] && [ ! -L "$CORE" ] || fail 'Unexpected symbolic link'
    mkdir -p "$DATA/bin" && chmod 700 "$DATA" "$DATA/bin" || fail 'Cannot prepare core directory'
    if [ -e "$CORE" ]; then
        [ -f "$CORE" ] && [ -s "$CORE" ] && [ -x "$CORE" ] || fail 'Invalid existing core'
        ui_print '- Keeping installed Mihomo core'
    else
        . "$MODPATH/core.sh" || exit 1
        deploy_core || exit 1
    fi
) || abort 'Cannot prepare Mihomo core. Check network and installation output.'
ui_print '- Reboot to prepare config.yaml. Add a subscription before starting.'
ui_print '- Web panel is optional. Install it manually from the app.'
