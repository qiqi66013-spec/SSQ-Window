package com.ssq.flymewin;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** In-app settings entry: loads the same WebUI inside a WebView with a root shell bridge. */
public final class WebSettingsActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int REQ_IMAGE = 1001;
    private volatile boolean touchRunning = false;
    private Thread touchThread;
    private Process touchProc;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            web = new WebView(this);
            WebSettings s = web.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setAllowFileAccess(true);
            s.setAllowContentAccess(true);
            web.setBackgroundColor(0xFF101828);
            web.setOverScrollMode(View.OVER_SCROLL_NEVER);
            // 设置页只允许功能键/开关/按钮响应，长按不弹出文字选择与复制菜单。
            web.setLongClickable(false);
            web.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    return true;
                }
            });
            web.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                    return handleUrl(request.getUrl() == null ? "" : request.getUrl().toString());
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    return handleUrl(url == null ? "" : url);
                }
                @Override
                public void onPageFinished(final WebView view, String url) {
                    view.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                view.evaluateJavascript("(function(){try{return 'title='+document.title+' cards='+document.querySelectorAll('#app>.card').length+' pages='+document.querySelectorAll('.page-modal').length+' save='+(document.getElementById('saveBtn')?1:0)+' status='+(document.getElementById('statusMeta')?document.getElementById('statusMeta').textContent:'null')+' msg='+(document.getElementById('msg')?document.getElementById('msg').className:'null')+' modals='+document.querySelectorAll('.modal').length+' fn='+typeof setMsg+' shell='+typeof shell+' err='+(window.__pageErrors?window.__pageErrors.join('~'):'nohook')}catch(e){return 'ERR:'+e}})()", new ValueCallback<String>() {
                                    @Override
                                    public void onReceiveValue(String v) {
                                        android.util.Log.i("FlymeWinWeb", "PAGEINFO " + v);
                                    }
                                });
                            } catch (Throwable ignored) {
                            }
                        }
                    }, 8000);
                }
            });
            web.addJavascriptInterface(new Bridge(), "ksu");
            web.setWebChromeClient(new WebChromeClient() {
                            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                try {
                    android.util.Log.i("FlymeWinWeb", (m.message() == null ? "" : m.message()) + " @" + m.lineNumber());
                } catch (Throwable ignored) {
                }
                return true;
            }

@Override
                public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                                 FileChooserParams params) {
                    if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                    filePathCallback = callback;
                    try {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("image/*");
                        startActivityForResult(Intent.createChooser(i, "选择热区图片"), REQ_IMAGE);
                        return true;
                    } catch (Throwable t) {
                        filePathCallback = null;
                        callback.onReceiveValue(null);
                        return false;
                    }
                }
            });
            setContentView(web);
            web.loadUrl("file:///android_asset/webui/index.html");
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开设置页：" + t, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private final class Bridge {
        @JavascriptInterface
        public void exec(final String cmd, final String callback) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final Shell.Result r = runCommand(cmd);
                    String cb = callback == null ? "" : callback;
                    final String js = "window[" + JSONObject.quote(cb) + "] && window["
                            + JSONObject.quote(cb) + "](" + r.code + ","
                            + JSONObject.quote(r.out) + "," + JSONObject.quote(r.err) + ");";
                    if (web != null) {
                        web.post(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    web.evaluateJavascript(js, null);
                                } catch (Throwable ignored) {
                                }
                            }
                        });
                    }
                }
            }, "flymewin-webui").start();
        }

        @JavascriptInterface
        public void pullTouchStart() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startPullTouch();
                }
            });
        }

        @JavascriptInterface
        public void pullTouchStop() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    stopPullTouch();
                }
            });
        }
    }

    /** Runs the page command. Falls back to an app-side implementation if the module
     *  script is temporarily missing (APK-only install, module update before reboot, etc.). */
    private Shell.Result runCommand(String cmd) {
        if (cmd == null || !cmd.contains("webui.sh")) {
            return Shell.exec(cmd, 30000);
        }
        String moduleScript = "/data/adb/modules/flymewin/webui.sh";
        String updateScript = "/data/adb/modules_update/flymewin/webui.sh";
        Shell.Result check = Shell.exec("if [ -f " + moduleScript + " ]; then echo MODULE; "
                + "elif [ -f " + updateScript + " ]; then echo UPDATE; else echo NONE; fi", 1500);
        if (check.out.contains("MODULE")) {
            return Shell.exec(cmd, 30000);
        }
        if (check.out.contains("UPDATE")) {
            return Shell.exec(cmd.replace(moduleScript, updateScript), 30000);
        }
        return fallback(cmd);
    }

    private Shell.Result fallback(String cmd) {
        try {
            String tail = cmd.substring(cmd.indexOf("webui.sh") + "webui.sh".length()).trim();
            String sub;
            String arg = "";
            int sp = tail.indexOf(' ');
            if (sp >= 0) {
                sub = tail.substring(0, sp).trim();
                arg = tail.substring(sp + 1).trim();
            } else {
                sub = tail;
            }
            if (arg.startsWith("'") && arg.endsWith("'") && arg.length() >= 2) {
                arg = arg.substring(1, arg.length() - 1);
            }
            String pkg = "com.ssq.flymewin";
            if ("get-config".equals(sub)) {
                Shell.Result r = Shell.exec("cat /data/adb/flymewin/config.json 2>/dev/null", 2000);
                if (r.out.contains("{")) return ok(r.out);
                return ok(Config.load(this).toJson().toString());
            }
            if ("status".equals(sub)) {
                Shell.Result run = Shell.exec("dumpsys activity services " + pkg
                        + " 2>/dev/null | grep -q OverlayService && echo 1 || echo 0", 2500);
                Shell.Result apps = Shell.exec("test -s /data/adb/flymewin/apps.json && echo 1 || echo 0", 1500);
                StringBuilder sb = new StringBuilder();
                sb.append("installed=1\n");
                sb.append("running=").append(run.out.contains("1") ? "1" : "0").append("\n");
                sb.append("config=1\n");
                sb.append("apps=").append(apps.out.contains("1") ? "1" : "0").append("\n");
                return ok(sb.toString());
            }
            if ("apply".equals(sub)) {
                if (arg.length() == 0) return err("missing_config");
                String json;
                try {
                    byte[] data = Base64.decode(arg, Base64.DEFAULT);
                    json = new String(data, "UTF-8");
                } catch (Throwable t) {
                    return err("decode_failed");
                }
                if (json == null || !json.contains("{") || !json.contains("}")) return err("bad_config");
                Config.saveJson(this, json);
                writeRootConfig(arg);
                grantFallbackPerms();
                boolean running = startFallback(arg);
                return ok(running ? "ok" : "not_running");
            }
            if ("start".equals(sub)) {
                String json = Config.load(this).toJson().toString();
                String b64 = Base64.encodeToString(json.getBytes("UTF-8"), Base64.NO_WRAP);
                writeRootConfig(b64);
                grantFallbackPerms();
                boolean running = startFallback(b64);
                return ok(running ? "ok" : "not_running");
            }
            if ("stop".equals(sub)) {
                try {
                    stopService(new Intent(this, OverlayService.class));
                } catch (Throwable ignored) {
                }
                return ok("stopped");
            }
            if ("install-app".equals(sub)) {
                Shell.Result p = Shell.exec("pm path " + pkg, 2500);
                if (!p.out.contains("package:")) return err("install_failed");
                grantFallbackPerms();
                return ok("ok");
            }
            if ("apps".equals(sub)) {
                Shell.Result r = Shell.exec("cat /data/adb/flymewin/apps.json 2>/dev/null", 2500);
                return ok(r.out.contains("[") ? r.out : "[]");
            }
            if ("icons".equals(sub)) {
                Shell.Result r = Shell.exec("cat /data/adb/flymewin/icons.json 2>/dev/null", 2500);
                return ok(r.out.contains("{") ? r.out : "{}");
            }
            if ("refresh-apps".equals(sub)) {
                try {
                    stopService(new Intent(this, OverlayService.class));
                } catch (Throwable ignored) {
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ignored) {
                }
                String json = Config.load(this).toJson().toString();
                String b64 = Base64.encodeToString(json.getBytes("UTF-8"), Base64.NO_WRAP);
                grantFallbackPerms();
                startFallback(b64);
                try {
                    Thread.sleep(1800);
                } catch (InterruptedException ignored) {
                }
                Shell.Result r = Shell.exec("cat /data/adb/flymewin/apps.json 2>/dev/null", 2500);
                return ok(r.out.contains("[") ? r.out : "[]");
            }
            if ("open-overlay-settings".equals(sub)) {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + pkg));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {
                }
                return ok("opened");
            }
            return err("unknown command");
        } catch (Throwable t) {
            return err(String.valueOf(t));
        }
    }

    private synchronized void startPullTouch() {
        stopPullTouchInternal(false);
        touchRunning = true;
        touchThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runPullTouch();
            }
        }, "flymewin-touch");
        touchThread.setDaemon(true);
        touchThread.start();
    }

    private void stopPullTouch() {
        stopPullTouchInternal(true);
        pushTouchJs("window.__ssqTouchReset&&window.__ssqTouchReset();window.__ssqTouchReady&&window.__ssqTouchReady(false);");
    }

    private synchronized void stopPullTouchInternal(boolean notify) {
        touchRunning = false;
        Process p = touchProc;
        touchProc = null;
        if (p != null) {
            try { p.destroy(); } catch (Throwable ignored) { }
        }
        if (touchThread != null) {
            try { touchThread.interrupt(); } catch (Throwable ignored) { }
            touchThread = null;
        }
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private void runPullTouch() {
        Process p = null;
        boolean ready = false;
        try {
            String dev = null;
            int maxX = 0, maxY = 0;
            Shell.Result info = Shell.exec("getevent -lp 2>/dev/null", 2200);
            if (info != null && info.out != null) {
                String cur = null;
                int mx = 0, my = 0;
                Pattern maxPat = Pattern.compile("max\\s+([0-9]+)");
                String[] lines = info.out.split("\\r?\\n");
                for (int i = 0; i <= lines.length; i++) {
                    String line = i < lines.length ? lines[i] : "add device";
                    if (line.startsWith("add device")) {
                        if (cur != null && mx > 0 && my > 0) {
                            dev = cur; maxX = mx; maxY = my;
                            break;
                        }
                        int pos = line.indexOf("/dev/input/");
                        cur = pos >= 0 ? line.substring(pos).trim() : null;
                        mx = 0; my = 0;
                    } else if (cur != null) {
                        boolean isX = line.contains("ABS_MT_POSITION_X");
                        boolean isY = line.contains("ABS_MT_POSITION_Y");
                        if (isX || isY) {
                            Matcher m = maxPat.matcher(line);
                            if (m.find()) {
                                try {
                                    int v = Integer.parseInt(m.group(1));
                                    if (isX) mx = v; else my = v;
                                } catch (Throwable ignored) { }
                            }
                        }
                    }
                }
            }
            if (dev == null || maxX <= 0 || maxY <= 0) {
                Log.w("FlymeWinWeb", "touch recorder: no touch device");
                return;
            }
            ProcessBuilder pb = new ProcessBuilder("su", "-c", "getevent -lt " + dev);
            pb.redirectErrorStream(true);
            p = pb.start();
            synchronized (this) {
                if (!touchRunning) {
                    try { p.destroy(); } catch (Throwable ignored) { }
                    return;
                }
                touchProc = p;
            }
            ready = true;
            publishTouchReady(true);
            Log.i("FlymeWinWeb", "touch recorder started: " + dev + " " + maxX + "x" + maxY);
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            String line;
            int slot = 0;
            boolean active = false, downSent = false, pendingDown = false;
            int rawX = -1, rawY = -1;
            long lastMoveAt = 0;
            while (touchRunning && (line = br.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0) continue;
                String[] tk = line.split("\\s+");
                if (tk.length < 3) continue;
                String type = tk[tk.length - 3];
                String code = tk[tk.length - 2];
                String val = tk[tk.length - 1];
                long num;
                try {
                    num = Long.parseLong(val, 16);
                } catch (Throwable t) {
                    continue;
                }
                if ("EV_ABS".equals(type)) {
                    if ("ABS_MT_SLOT".equals(code)) {
                        slot = (int) num;
                    } else if (slot == 0) {
                        if ("ABS_MT_TRACKING_ID".equals(code)) {
                            if ((int) num == -1) {
                                active = false;
                            } else {
                                active = true;
                                pendingDown = true;
                                downSent = false;
                            }
                        } else if ("ABS_MT_POSITION_X".equals(code)) {
                            rawX = (int) num;
                        } else if ("ABS_MT_POSITION_Y".equals(code)) {
                            rawY = (int) num;
                        }
                    }
                } else if ("EV_SYN".equals(type) && "SYN_REPORT".equals(code)) {
                    if (active && rawX >= 0 && rawY >= 0) {
                        float nx = clamp01(rawX / (float) maxX);
                        float ny = clamp01(rawY / (float) maxY);
                        if (pendingDown && !downSent) {
                            pendingDown = false;
                            downSent = true;
                            pushTouch("down", nx, ny);
                            lastMoveAt = SystemClock.uptimeMillis();
                        } else if (downSent) {
                            long now = SystemClock.uptimeMillis();
                            if (now - lastMoveAt >= 24) {
                                pushTouch("move", nx, ny);
                                lastMoveAt = now;
                            }
                        }
                    } else if (!active && downSent) {
                        float nx = rawX >= 0 ? clamp01(rawX / (float) maxX) : 0.5f;
                        float ny = rawY >= 0 ? clamp01(rawY / (float) maxY) : 0.5f;
                        pushTouch("up", nx, ny);
                        downSent = false;
                        pendingDown = false;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w("FlymeWinWeb", "touch recorder: " + t);
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) { }
            }
            synchronized (this) {
                if (touchProc == p) touchProc = null;
                if (touchThread == Thread.currentThread()) touchRunning = false;
            }
            if (ready) publishTouchReady(false);
        }
    }

    private void publishTouchReady(final boolean ok) {
        pushTouchJs("window.__ssqTouchReady&&window.__ssqTouchReady(" + (ok ? "true" : "false") + ");");
    }

    private void pushTouch(final String type, final float nx, final float ny) {
        String js = String.format(Locale.US,
                "window.__ssqTouch&&window.__ssqTouch('%s',%.5f,%.5f);", type, nx, ny);
        pushTouchJs(js);
    }

    private void pushTouchJs(final String js) {
        final WebView w = web;
        if (w == null) return;
        w.post(new Runnable() {
            @Override
            public void run() {
                try {
                    w.evaluateJavascript(js, null);
                } catch (Throwable ignored) { }
            }
        });
    }

    private void writeRootConfig(String b64) {
        Shell.exec("mkdir -p /data/adb/flymewin; printf '%s' '" + b64
                + "' | base64 -d > /data/adb/flymewin/config.json; chmod 600 /data/adb/flymewin/config.json",
                3000);
    }

    private void grantFallbackPerms() {
        Shell.exec("appops set com.ssq.flymewin SYSTEM_ALERT_WINDOW allow; "
                + "appops set com.ssq.flymewin RUN_IN_BACKGROUND allow; "
                + "appops set com.ssq.flymewin RUN_ANY_IN_BACKGROUND allow; "
                + "appops set com.ssq.flymewin START_FOREGROUND allow; "
                + "appops set com.ssq.flymewin GET_USAGE_STATS allow; "
                + "pm grant com.ssq.flymewin android.permission.POST_NOTIFICATIONS 2>/dev/null; "
                + "pm grant com.ssq.flymewin android.permission.CAMERA 2>/dev/null; "
                + "settings put global enable_freeform_support 1; "
                + "settings put global force_resize_activity 1; "
                + "settings put global force_resizable_activities 1; "
                + "settings put secure force_resizable_activities 1", 4000);
    }

    private boolean startFallback(String b64) {
        Shell.exec("am start --user 0 -n com.ssq.flymewin/.StartActivity --es config_b64 '" + b64 + "'", 4000);
        try {
            Thread.sleep(1400);
        } catch (InterruptedException ignored) {
        }
        Shell.Result run = Shell.exec("dumpsys activity services com.ssq.flymewin 2>/dev/null | grep -q OverlayService && echo 1 || echo 0", 2500);
        return run.out.contains("1");
    }

    private static Shell.Result ok(String out) {
        return new Shell.Result(0, out, "");
    }

    private static Shell.Result err(String out) {
        return new Shell.Result(1, "", out);
    }

    private boolean handleUrl(String url) {
        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("tg://")) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {
            }
            return true;
        }
        return false;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_IMAGE) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
            if (filePathCallback != null) {
                try {
                    filePathCallback.onReceiveValue(results);
                } catch (Throwable ignored) {
                }
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        try { stopPullTouchInternal(false); } catch (Throwable ignored) { }
        if (web != null) {
            try {
                web.destroy();
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }
}
