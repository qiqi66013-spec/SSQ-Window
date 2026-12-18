#!/system/bin/sh
# KernelSU module action button: open the small-window settings page.
MODDIR=${0%/*}
PKG=com.ssq.flymewin
if ! pm path "$PKG" >/dev/null 2>&1; then
    [ -f "$MODDIR/app/QingFeng.apk" ] && pm install -r "$MODDIR/app/QingFeng.apk" >/dev/null 2>&1
fi
am start --user 0 -n "$PKG/.WebSettingsActivity" >/dev/null 2>&1
