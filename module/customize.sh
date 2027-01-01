#!/system/bin/sh
# Sourced by KernelSU after extraction. Do not touch either live data directory.
[ "$KSU" = true ] || abort 'ProxyLink requires KernelSU'
[ "$ARCH" = arm64 ] || abort 'Only Android arm64 is supported'
[ "$API" -ge 34 ] || abort 'This build targets Android 14 and later'
[ -s "$MODPATH/core.sh" ] || abort 'Missing core installer'
[ -s "$MODPATH/config.yaml" ] || abort 'Missing configuration template'
[ -s "$MODPATH/subscription-controller" ] || abort 'Missing subscription controller'
set_perm "$MODPATH/subscription-controller" 0 0 0755 || abort 'Controller permissions failed'
for script in service action uninstall control; do
    set_perm "$MODPATH/$script.sh" 0 0 0755 || abort 'Script permissions failed'
done
set_perm "$MODPATH/core.sh" 0 0 0644 || abort 'Installer permissions failed'
ui_print '- Reboot to prepare /data/adb/proxylink/config.yaml'
ui_print '- Set your subscription and disable the previous service before starting.'
ui_print '- First start downloads and verifies the ARM64 core from GitHub if absent.'
