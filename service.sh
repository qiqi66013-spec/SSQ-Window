#!/system/bin/sh
# FlymeWin: wait for boot, then restore the service from the saved config.
MODDIR=${0%/*}
(
    i=0
    while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 240 ]; do
        sleep 1
        i=$((i + 1))
    done
    sleep 3
    [ -f "$MODDIR/webui.sh" ] && sh "$MODDIR/webui.sh" boot
[ -f "$MODDIR/webui.sh" ] && sh "$MODDIR/webui.sh" auto-update-daemon &
) >/dev/null 2>&1 &
