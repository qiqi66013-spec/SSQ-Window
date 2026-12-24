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
UPDATE_LOCK="$DATA/.update.lock"
UPDATE_STATUS_FILE="$DATA/update_status"
UPDATE_RESULT_FILE="$DATA/update_result"
UPDATE_LAST_CHECK="$DATA/update_last_check"
KEEP_PID="$DATA/.keepalive.pid"
STOP_FLAG="$DATA/.stopped"
REMOTE_REPO="qiqi66013-spec/SSQ-Window"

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
    cmd activity set-standby-bucket "$PKG" active >/dev/null 2>&1
    cmd activity set-inactive --user 0 "$PKG" false >/dev/null 2>&1
    cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1
    pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
    pm grant "$PKG" android.permission.CAMERA >/dev/null 2>&1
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
    rm -f "$STOP_FLAG"
    grant_perms
    start_app || { echo "start_failed"; return 3; }
    spawn_keepalive
    sleep 2
    if is_running; then echo "ok"; return 0; fi
    echo "not_running"
    return 4
}

cmd_stop() {
    touch "$STOP_FLAG" 2>/dev/null
    if [ -f "$KEEP_PID" ]; then
        _kp=$(cat "$KEEP_PID" 2>/dev/null)
        [ -n "$_kp" ] && kill "$_kp" 2>/dev/null
        rm -f "$KEEP_PID"
    fi
    am force-stop "$PKG" >/dev/null 2>&1
    echo "stopped"
}

cmd_apply() {
    b64=${1:-}
    if [ -z "$b64" ]; then echo "missing_config"; return 1; fi
    case "$b64" in
        *[!A-Za-z0-9+/=]*) echo "bad_config_encoding"; return 1 ;;
    esac
    _old_auto=0
    if [ -s "$CFG" ] && grep -q '"autoUpdate"[[:space:]]*:[[:space:]]*true' "$CFG" 2>/dev/null; then _old_auto=1; fi
    tmp="$CFG.tmp"
    if ! decode_b64 "$b64" > "$tmp" 2>/dev/null; then
        rm -f "$tmp"; echo "decode_failed"; return 1
    fi
    if [ ! -s "$tmp" ] || ! grep -q '{' "$tmp" || ! grep -q '}' "$tmp"; then
        rm -f "$tmp"; echo "bad_config"; return 1
    fi
    _new_auto=0
    if grep -q '"autoUpdate"[[:space:]]*:[[:space:]]*true' "$tmp" 2>/dev/null; then _new_auto=1; fi
    chmod 600 "$tmp" 2>/dev/null
    mv -f "$tmp" "$CFG" 2>/dev/null || { rm -f "$tmp"; echo "write_failed"; return 1; }
    rm -f "$STOP_FLAG"
    grant_perms
    spawn_keepalive
    if ! is_installed; then echo "app_missing"; return 2; fi
    if ! start_app; then echo "start_failed"; return 3; fi
    echo "ok"
    if [ "$_new_auto" = "1" ] && [ "$_old_auto" != "1" ]; then
        spawn_auto_update
    fi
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
    if is_keepalive_running; then echo "keepalive=1"; else echo "keepalive=0"; fi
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
    spawn_keepalive
}

cmd_get_config() {
    if [ -s "$CFG" ]; then cat "$CFG"
    elif [ -s "$DEFAULT" ]; then cat "$DEFAULT"
    else echo "{}"; fi
}

cmd_apps() {
    if [ -s "$APPS" ]; then cat "$APPS"; else echo "[]"; fi
}

cmd_last_rect() {
    if [ -s "$DATA/last_rect.txt" ]; then cat "$DATA/last_rect.txt"; else echo ""; fi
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

current_version() {
    sed -n 's/^version=//p' "$MODDIR/module.prop" 2>/dev/null | head -1
}

auto_update_enabled() {
    [ -s "$CFG" ] && grep -q '"autoUpdate"[[:space:]]*:[[:space:]]*true' "$CFG" 2>/dev/null
}

fetch_url() {
    _url=$1; _out=$2; _t=${3:-20}
    rm -f "$_out"
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL --connect-timeout 8 -m "$_t" -o "$_out" "$_url" >/dev/null 2>&1 && [ -s "$_out" ] && return 0
    fi
    if [ -n "$BB" ]; then
        "$BB" wget -q -T "$_t" -O "$_out" "$_url" >/dev/null 2>&1 && [ -s "$_out" ] && return 0
    fi
    wget -q -T "$_t" -O "$_out" "$_url" >/dev/null 2>&1 && [ -s "$_out" ] && return 0
    rm -f "$_out"
    return 1
}

ver_gt() {
    _a=$1; _b=$2
    [ "$_a" = "$_b" ] && return 1
    case "$_a" in ''|*[!0-9.]*) return 1 ;; esac
    case "$_b" in ''|*[!0-9.]*) return 1 ;; esac
    while [ -n "$_a" ] || [ -n "$_b" ]; do
        _x=${_a%%.*}; [ -z "$_x" ] && _x=0
        _y=${_b%%.*}; [ -z "$_y" ] && _y=0
        if [ "$_x" -gt "$_y" ] 2>/dev/null; then return 0; fi
        if [ "$_x" -lt "$_y" ] 2>/dev/null; then return 1; fi
        case "$_a" in *.*) _a=${_a#*.} ;; *) _a="" ;; esac
        case "$_b" in *.*) _b=${_b#*.} ;; *) _b="" ;; esac
    done
    return 1
}

fetch_latest_version() {
    _api="$DATA/.update_api.$$.json"
    if ! fetch_url "https://api.github.com/repos/$REMOTE_REPO/releases/latest" "$_api" 20; then
        rm -f "$_api"
        return 1
    fi
    _ver=$(sed -n 's/.*"tag_name"[[:space:]]*:[[:space:]]*"v\([0-9][0-9.]*\)".*/\1/p' "$_api" 2>/dev/null | head -1)
    rm -f "$_api"
    if [ -n "$_ver" ]; then printf '%s' "$_ver"; return 0; fi
    return 1
}

take_update_lock() {
    if mkdir "$UPDATE_LOCK" 2>/dev/null; then return 0; fi
    _age=$(( $(date +%s) - $(stat -c %Y "$UPDATE_LOCK" 2>/dev/null || echo 0) ))
    if [ "$_age" -ge 600 ]; then
        rm -rf "$UPDATE_LOCK"
        mkdir "$UPDATE_LOCK" 2>/dev/null && return 0
    fi
    return 1
}

release_update_lock() {
    rm -rf "$UPDATE_LOCK"
}

spawn_auto_update() {
    rm -f "$UPDATE_RESULT_FILE"
    printf 'checking' > "$UPDATE_STATUS_FILE"
    if [ -n "$BB" ] && [ -x "$BB" ]; then
        "$BB" setsid sh "$MODDIR/webui.sh" do-auto-update >/dev/null 2>&1 &
    else
        ( sh "$MODDIR/webui.sh" do-auto-update >/dev/null 2>&1 & )
    fi
}

cmd_check_update() {
    _cur=$(current_version)
    _latest=$(fetch_latest_version)
    if [ -z "$_latest" ]; then
        echo "error 检查更新失败（网络不可用或 API 限流）"
        return 1
    fi
    date +%s > "$UPDATE_LAST_CHECK" 2>/dev/null
    echo "current=$_cur"
    echo "latest=$_latest"
    if ver_gt "$_latest" "$_cur"; then echo "has_update=1"; else echo "has_update=0"; fi
}

cmd_request_auto_update() {
    spawn_auto_update
    echo "ok"
}

cmd_get_auto_update() {
    if [ -s "$UPDATE_RESULT_FILE" ]; then
        cat "$UPDATE_RESULT_FILE"
    elif [ -s "$UPDATE_STATUS_FILE" ]; then
        cat "$UPDATE_STATUS_FILE"
    else
        echo "pending"
    fi
}

cmd_do_auto_update() {
    if ! take_update_lock; then
        printf 'error 已有更新任务在运行，请稍后再试' > "$UPDATE_RESULT_FILE"
        return 1
    fi
    trap 'release_update_lock' 0 1 2 15
    _cur=$(current_version)
    rm -f "$UPDATE_RESULT_FILE"
    printf 'checking' > "$UPDATE_STATUS_FILE"
    _latest=$(fetch_latest_version)
    if [ -z "$_latest" ]; then
        printf 'error 检查更新失败（网络不可用）' > "$UPDATE_RESULT_FILE"
        return 0
    fi
    date +%s > "$UPDATE_LAST_CHECK" 2>/dev/null
    if ! ver_gt "$_latest" "$_cur"; then
        printf 'latest %s' "$_cur" > "$UPDATE_RESULT_FILE"
        return 0
    fi
    printf 'downloading %s' "$_latest" > "$UPDATE_STATUS_FILE"
    _url="https://github.com/qiqi66013-spec/SSQ-Window/releases/download/v${_latest}/SSQ-Window-v${_latest}.zip"
    _zip="$DATA/.update.$$.zip"
    _dir="$DATA/.update.$$.dir"
    rm -rf "$_dir" "$_zip"
    mkdir -p "$_dir"
    if ! fetch_url "$_url" "$_zip" 60; then
        rm -rf "$_dir" "$_zip"
        printf 'error 下载更新包失败' > "$UPDATE_RESULT_FILE"
        return 0
    fi
    if [ -n "$BB" ]; then
        "$BB" unzip -o -q "$_zip" -d "$_dir" >/dev/null 2>&1
    else
        unzip -o -q "$_zip" -d "$_dir" >/dev/null 2>&1
    fi
    rm -f "$_zip"
    if [ ! -s "$_dir/module.prop" ] || ! grep -q '^id=flymewin' "$_dir/module.prop" 2>/dev/null || [ ! -s "$_dir/app/QingFeng.apk" ]; then
        rm -rf "$_dir"
        printf 'error 更新包校验失败' > "$UPDATE_RESULT_FILE"
        return 0
    fi
    printf 'installing %s' "$_latest" > "$UPDATE_STATUS_FILE"
    _backup="$DATA/.update_backup"
    rm -rf "$_backup"
    mkdir -p "$_backup"
    cp -a "$MODDIR/." "$_backup/" 2>/dev/null
    _ok=1
    ( cd "$_dir" && for f in $(find . -type f 2>/dev/null); do
        rel=${f#./}
        dest="$MODDIR/$rel"
        mkdir -p "${dest%/*}" 2>/dev/null || exit 1
        cp -f "$f" "$dest.new.$$" 2>/dev/null || exit 1
        mv -f "$dest.new.$$" "$dest" 2>/dev/null || exit 1
    done ) || _ok=0
    if [ "$_ok" != "1" ]; then
        if [ -d "$_backup" ]; then
            ( cd "$_backup" && for f in $(find . -type f 2>/dev/null); do
                rel=${f#./}
                dest="$MODDIR/$rel"
                mkdir -p "${dest%/*}" 2>/dev/null
                cp -f "$f" "$dest" 2>/dev/null
            done ) >/dev/null 2>&1
        fi
        rm -rf "$_dir" "$_backup"
        printf 'error 写入模块目录失败，已回滚' > "$UPDATE_RESULT_FILE"
        return 0
    fi
    rm -rf "$_dir" "$_backup"
    chmod 755 "$MODDIR"/*.sh 2>/dev/null
    if ! pm install -r "$APK" >/dev/null 2>&1; then
        pm uninstall "$PKG" >/dev/null 2>&1
        pm install "$APK" >/dev/null 2>&1
    fi
    grant_perms
    am force-stop "$PKG" >/dev/null 2>&1
    sleep 1
    cmd_start >/dev/null 2>&1
    printf 'ok %s' "$_latest" > "$UPDATE_RESULT_FILE"
    return 0
}

cmd_auto_update_daemon() {
    sleep 60
    while true; do
        if auto_update_enabled; then
            _now=$(date +%s)
            _last=$(cat "$UPDATE_LAST_CHECK" 2>/dev/null || echo 0)
            [ -n "$_last" ] || _last=0
            if [ $((_now - _last)) -ge 21600 ]; then
                cmd_do_auto_update >/dev/null 2>&1
            fi
        fi
        sleep 1800
    done
}

keepalive_enabled() {
    [ -s "$CFG" ] || return 1
    # 与 Config 默认值一致：缺省开启，只有两个开关都显式为 false 才算关闭
    grep -q '"keepAlive"[[:space:]]*:[[:space:]]*false' "$CFG" 2>/dev/null || return 0
    grep -q '"edgeKeepAlive"[[:space:]]*:[[:space:]]*false' "$CFG" 2>/dev/null || return 0
    return 1
}

apply_self_keepalive() {
    appops set "$PKG" RUN_IN_BACKGROUND allow >/dev/null 2>&1
    appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1
    cmd activity set-standby-bucket "$PKG" active >/dev/null 2>&1
    cmd activity set-inactive --user 0 "$PKG" false >/dev/null 2>&1
    dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1
    cmd activity unfreeze --sticky "$PKG" >/dev/null 2>&1
}

is_keepalive_running() {
    [ -f "$KEEP_PID" ] || return 1
    _kp=$(cat "$KEEP_PID" 2>/dev/null)
    [ -n "$_kp" ] || return 1
    kill -0 "$_kp" 2>/dev/null
}

spawn_keepalive() {
    [ -f "$STOP_FLAG" ] && return 1
    keepalive_enabled || return 1
    if [ -f "$KEEP_PID" ]; then
        _kp=$(cat "$KEEP_PID" 2>/dev/null)
        [ -n "$_kp" ] && kill -0 "$_kp" 2>/dev/null && return 0
    fi
    if [ -n "$BB" ] && [ -x "$BB" ]; then
        "$BB" setsid sh "$MODDIR/webui.sh" keepalive-daemon >/dev/null 2>&1 &
    else
        ( sh "$MODDIR/webui.sh" keepalive-daemon >/dev/null 2>&1 & )
    fi
}

cmd_keepalive_daemon() {
    echo $$ > "$KEEP_PID" 2>/dev/null
    while true; do
        sleep 30
        if [ -f "$STOP_FLAG" ]; then
            rm -f "$KEEP_PID"
            exit 0
        fi
        [ -s "$CFG" ] || continue
        keepalive_enabled || continue
        if ! is_running; then
            sh "$MODDIR/webui.sh" start >/dev/null 2>&1
        fi
        apply_self_keepalive
    done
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
    last-rect) cmd_last_rect ;;
    icons) cmd_icons ;;
    refresh-apps) cmd_refresh_apps ;;
    open-overlay-settings) cmd_open_overlay_settings ;;
check-update) cmd_check_update ;;
request-auto-update) cmd_request_auto_update ;;
get-auto-update) cmd_get_auto_update ;;
do-auto-update) cmd_do_auto_update ;;
auto-update-daemon) cmd_auto_update_daemon ;;
    keepalive-daemon) cmd_keepalive_daemon ;;
    keepalive-autostart) keepalive_enabled && spawn_keepalive ;;
    *) echo "unknown command"; exit 1 ;;
esac
