#!/system/bin/sh
# SSQ小窗 KernelSU installer
MODDIR=${0%/*}
PKG=com.ssq.flymewin
APK="$MODPATH/app/QingFeng.apk"
DATA=/data/adb/flymewin

set_perm "$MODPATH/service.sh" 0 0 0755 2>/dev/null
set_perm "$MODPATH/webui.sh" 0 0 0755 2>/dev/null
set_perm "$MODPATH/uninstall.sh" 0 0 0755 2>/dev/null
set_perm "$MODPATH/action.sh" 0 0 0755 2>/dev/null
set_perm "$MODPATH/customize.sh" 0 0 0755 2>/dev/null
set_perm "$MODPATH/app/QingFeng.apk" 0 0 0644 2>/dev/null

mkdir -p "$DATA" 2>/dev/null
if [ ! -s "$DATA/config.json" ] && [ -s "$MODPATH/default-config.json" ]; then
    cp "$MODPATH/default-config.json" "$DATA/config.json"
    chmod 600 "$DATA/config.json"
fi

ui_print "SSQ小窗 v1.22"
ui_print "正在安装角落小窗组件…"
install_apk() {
    [ -f "$APK" ] || return 1
    pm install -r "$APK" >/dev/null 2>&1 && return 0
    pm install -r -d "$APK" >/dev/null 2>&1 && return 0
    pm uninstall "$PKG" >/dev/null 2>&1
    pm install "$APK" >/dev/null 2>&1
}

if [ -f "$APK" ]; then
    if install_apk; then
        ui_print "组件已安装"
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
    else
        ui_print "组件安装失败；重启后在 WebUI 里点「安装/修复组件」"
    fi
else
    ui_print "缺少 app/QingFeng.apk"
fi

# Start once with the default config so the corner overlay is ready and the app list
# is written to /data/adb/flymewin/apps.json for the WebUI picker.
if [ -s "$DATA/config.json" ]; then
    b64=$(base64 "$DATA/config.json" 2>/dev/null | tr -d '\n\r')
    if [ -n "$b64" ]; then
        am start --user 0 -n "$PKG/.StartActivity" --es config_b64 "$b64" >/dev/null 2>&1
    fi
fi

ui_print "安装完成。"
ui_print "第一次打开小窗时请在 KernelSU 管理器里给「SSQ小窗」授予 root。"
ui_print "模块页点「动作 / Action」或「WebUI」，或打开应用点「打开设置」，都能进入设置页。"
