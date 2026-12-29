#!/system/bin/sh
# Sourced by KernelSU after extraction. Do not touch either live data directory.
[ "$KSU" = true ] || abort 'ProxyLink requires KernelSU'
[ "$ARCH" = arm64 ] || abort 'Only Android arm64 is packaged'
[ "$API" -ge 34 ] || abort 'This build targets Android 14 and later'
[ -s "$MODPATH/bin/mihomo" ] || abort 'Missing Mihomo payload'
[ -s "$MODPATH/config.yaml" ] || abort 'Missing configuration template'
for script in service action uninstall control; do
    set_perm "$MODPATH/$script.sh" 0 0 0755 || abort 'Script permissions failed'
done
set_perm "$MODPATH/bin/mihomo" 0 0 0700 || abort 'Core permissions failed'
ui_print '- Reboot to prepare /data/adb/proxylink/config.yaml'
ui_print '- Set your subscription and disable the previous service before starting.'
