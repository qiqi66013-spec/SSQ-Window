#!/system/bin/sh
# SSQ小窗 WebUI bridge.
# Called by the module WebUI through ksu.exec.
export PATH=/system/bin:/system/xbin:/data/adb/ksu/bin:/data/adb/magisk:$PATH

MODDIR=${FLYMEWIN_MODDIR:-${0%/*}}
[ -d "$MODDIR" ] || MODDIR=/data/adb/modules/flymewin
DATA=${FLYMEWIN_DATA:-/data/adb/flymewin}
CFG="$DATA/config.json"
DEFAULT="$MODDIR/default-config.json"
APK="$MODDIR/app/QingFeng.apk"
APPS="$DATA/apps.json"
ICONS="$DATA/icons.json"
PKG=com.ssq.flymewin
ACT="$PKG/.StartActivity"

mkdir -p "$DATA" 2>/dev/null

BB=""
for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /system/bin/busybox; do
    if [ -x "$b" ]; then BB="$b"; break; fi
done

decode_b64() {
    if command -v base64 >/dev/null 2>&1; then
        printf '%s' "$1" | base64 -d 2>/dev/null && return 0
    fi
    if [ -n "$BB" ]; then
        printf '%s' "$1" | "$BB" base64 -d 2>/dev/null && return 0
    fi
    return 1
}

encode_file_b64() {
    if command -v base64 >/dev/null 2>&1; then
        base64 "$1" 2>/dev/null | tr -d '\n\r'
    elif [ -n "$BB" ]; then
        "$BB" base64 "$1" 2>/dev/null | tr -d '\n\r'
    fi
}

is_installed() { pm path "$PKG" >/dev/null 2>&1; }

is_running() {
    svc=$(dumpsys activity services "$PKG" 2>/dev/null)
    if [ -n "$svc" ]; then
        printf '%s' "$svc" | grep -q 'OverlayService' && return 0
        return 1
    fi
    if command -v pidof >/dev/null 2>&1; then
        pidof "$PKG" >/dev/null 2>&1 && return 0
    fi
    ps -A 2>/dev/null | grep -q "$PKG" && return 0
    return 1
}

grant_perms() {
    appops set "$PKG" SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1
    appops set "$PKG" GET_USAGE_STATS allow >/dev/null 2>&1
    appops set "$PKG" RUN_IN_BACKGROUND allow >/dev/null 2>&1
    appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1
    appops set "$PKG" START_FOREGROUND allow >/dev/null 2>&1
    dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1
    pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
    pm grant "$PKG" android.permission.MANAGE_ACTIVITY_TASKS >/dev/null 2>&1
    pm grant "$PKG" android.permission.START_TASKS_FROM_RECENTS >/dev/null 2>&1
    pm grant "$PKG" android.permission.START_ACTIVITIES_FROM_BACKGROUND >/dev/null 2>&1
    appops set "$PKG" START_ACTIVITIES_FROM_BACKGROUND allow >/dev/null 2>&1
    settings put global enable_freeform_support 1 >/dev/null 2>&1
    settings put global force_resize_activity 1 >/dev/null 2>&1
    settings put global force_resizable_activities 1 >/dev/null 2>&1
    settings put secure force_resizable_activities 1 >/dev/null 2>&1
}

install_apk() {
    [ -f "$APK" ] || return 1
    if pm install -r "$APK" >/dev/null 2>&1; then return 0; fi
    if pm install -r -d "$APK" >/dev/null 2>&1; then return 0; fi
    # Signature changed between builds: keep the module config JSON, reinstall cleanly.
    pm uninstall "$PKG" >/dev/null 2>&1
    pm install "$APK" >/dev/null 2>&1
}

ensure_config() {
    if [ ! -s "$CFG" ] && [ -s "$DEFAULT" ]; then
        cp "$DEFAULT" "$CFG" 2>/dev/null
        chmod 600 "$CFG" 2>/dev/null
    fi
}

start_app() {
    [ -f "$CFG" ] || return 1
    b64=$(encode_file_b64 "$CFG")
    [ -n "$b64" ] || return 1
    am start --user 0 -n "$ACT" --es config_b64 "$b64" >/dev/null 2>&1
}

cmd_start() {
    ensure_config
    if [ ! -s "$CFG" ]; then echo "no_config"; return 1; fi
    if ! is_installed; then echo "app_missing"; return 2; fi
    grant_perms
    start_app || { echo "start_failed"; return 3; }
    sleep 2
    if is_running; then echo "ok"; return 0; fi
    echo "not_running"
    return 4
}

cmd_stop() {
    am force-stop "$PKG" >/dev/null 2>&1
    echo "stopped"
}

cmd_apply() {
    b64=${1:-}
    if [ -z "$b64" ]; then echo "missing_config"; return 1; fi
    case "$b64" in
        *[!A-Za-z0-9+/=]*) echo "bad_config_encoding"; return 1 ;;
    esac
    tmp="$CFG.tmp"
    if ! decode_b64 "$b64" > "$tmp" 2>/dev/null; then
        rm -f "$tmp"; echo "decode_failed"; return 1
    fi
    if [ ! -s "$tmp" ] || ! grep -q '{' "$tmp" || ! grep -q '}' "$tmp"; then
        rm -f "$tmp"; echo "bad_config"; return 1
    fi
    chmod 600 "$tmp" 2>/dev/null
    mv -f "$tmp" "$CFG" 2>/dev/null || { rm -f "$tmp"; echo "write_failed"; return 1; }
    cmd_start
}

cmd_install_app() {
    if [ ! -f "$APK" ]; then echo "apk_missing"; return 1; fi
    install_apk
    if is_installed; then
        grant_perms
        echo "ok"
        return 0
    fi
    echo "install_failed"
    return 1
}

cmd_status() {
    if is_installed; then echo "installed=1"; else echo "installed=0"; fi
    if is_running; then echo "running=1"; else echo "running=0"; fi
    if [ -s "$CFG" ]; then echo "config=1"; else echo "config=0"; fi
    if [ -s "$APPS" ]; then echo "apps=1"; else echo "apps=0"; fi
}

cmd_boot() {
    if [ ! -s "$CFG" ]; then exit 0; fi
    if ! grep -q '"autoStart"[[:space:]]*:[[:space:]]*true' "$CFG"; then exit 0; fi
    if ! is_installed; then
        install_apk
    fi
    if ! is_installed; then exit 0; fi
    grant_perms
    start_app
}

cmd_get_config() {
    if [ -s "$CFG" ]; then cat "$CFG"
    elif [ -s "$DEFAULT" ]; then cat "$DEFAULT"
    else echo "{}"; fi
}

cmd_apps() {
    if [ -s "$APPS" ]; then cat "$APPS"; else echo "[]"; fi
}

cmd_icons() {
    if [ -s "$ICONS" ]; then cat "$ICONS"; else echo "{}"; fi
}

cmd_refresh_apps() {
    # Restart the service once so it regenerates /data/adb/flymewin/apps.json.
    ensure_config
    am force-stop "$PKG" >/dev/null 2>&1
    rm -f "$APPS" 2>/dev/null
    sleep 1
    cmd_start >/dev/null 2>&1
    i=0
    while [ ! -s "$APPS" ] && [ "$i" -lt 25 ]; do
        sleep 0.2
        i=$((i + 1))
    done
    if [ -s "$APPS" ]; then cat "$APPS"; else echo "[]"; fi
}

cmd_open_overlay_settings() {
    am start --user 0 -a android.settings.action.MANAGE_OVERLAY_PERMISSION -d "package:$PKG" >/dev/null 2>&1
    echo "opened"
}

cmd=${1:-}
case "$cmd" in
    get-config) cmd_get_config ;;
    status) cmd_status ;;
    apply) shift; cmd_apply "$@" ;;
    start) cmd_start ;;
    stop) cmd_stop ;;
    install-app) cmd_install_app ;;
    boot) cmd_boot ;;
    apps) cmd_apps ;;
    icons) cmd_icons ;;
    refresh-apps) cmd_refresh_apps ;;
    open-overlay-settings) cmd_open_overlay_settings ;;
    *) echo "unknown command"; exit 1 ;;
esac
