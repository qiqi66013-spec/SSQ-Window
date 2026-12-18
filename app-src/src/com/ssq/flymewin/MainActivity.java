package com.ssq.flymewin;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Tiny status page: start/stop the service and open the overlay permission page. */
public final class MainActivity extends Activity {
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(18 * d);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(246, 248, 252));

        TextView title = new TextView(this);
        title.setText("SSQ小窗");
        title.setTextSize(24);
        title.setTextColor(Color.rgb(15, 23, 42));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title, lp(-1, -2, 0, Math.round(6 * d)));

        TextView sub = new TextView(this);
        sub.setText("左下角 / 右下角滑动呼出 · 系统级自由小窗");
        sub.setTextSize(13);
        sub.setTextColor(Color.rgb(100, 116, 139));
        root.addView(sub, lp(-1, -2, 0, Math.round(18 * d)));

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setTextColor(Color.rgb(30, 41, 59));
        statusView.setLineSpacing(4 * d, 1f);
        root.addView(statusView, lp(-1, -2, 0, Math.round(16 * d)));

        Button start = new Button(this);
        start.setText("启动 / 刷新小窗服务");
        start.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    openOverlaySettings();
                    return;
                }
                Intent svc = new Intent(MainActivity.this, OverlayService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
                else startService(svc);
                Toast.makeText(MainActivity.this, "小窗服务已启动", Toast.LENGTH_SHORT).show();
                refresh();
            }
        });
        root.addView(start, lp(-1, Math.round(48 * d), 0, Math.round(6 * d)));

        Button perm = new Button(this);
        perm.setText("悬浮窗权限设置");
        perm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openOverlaySettings();
            }
        });
        root.addView(perm, lp(-1, Math.round(48 * d), 0, Math.round(6 * d)));

        Button stop = new Button(this);
        stop.setText("停止小窗服务");
        stop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, OverlayService.class));
                Toast.makeText(MainActivity.this, "已停止", Toast.LENGTH_SHORT).show();
                refresh();
            }
        });
        root.addView(stop, lp(-1, Math.round(48 * d), 0, Math.round(16 * d)));

        Button settingsBtn = new Button(this);
        settingsBtn.setText("打开设置（WebUI）");
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, WebSettingsActivity.class));
            }
        });
        root.addView(settingsBtn, lp(-1, Math.round(48 * d), 0, Math.round(6 * d)));

        Button channelBtn = new Button(this);
        channelBtn.setText("加入频道");
        channelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openChannel();
            }
        });
        root.addView(channelBtn, lp(-1, Math.round(48 * d), 0, Math.round(6 * d)));

        Button updateBtn = new Button(this);
        updateBtn.setText("软件更新");
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openWeb("https://qiqi66013-spec.github.io/ClickFloat/");
            }
        });
        root.addView(updateBtn, lp(-1, Math.round(48 * d), 0, Math.round(6 * d)));

        Button rootBtn = new Button(this);
        rootBtn.setText("授权 / 检测 Root");
        rootBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(MainActivity.this, "正在请求 root…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final Shell.Result r = Shell.exec("id", 15000);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                String msg = r.ok() && r.out.contains("uid=0") ? "Root 已授权" : "Root 未授权或失败";
                                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }).start();
            }
        });
        root.addView(rootBtn, lp(-1, Math.round(48 * d), 0, Math.round(6 * d)));

        TextView help = new TextView(this);
        help.setText("使用方式\n\n"
                + "1. 在 KernelSU 管理器里给「SSQ小窗」授予 root（第一次打开小窗时会弹出授权）。\n"
                + "2. 点上方「打开设置（WebUI）」或 KernelSU 模块页的 WebUI / 动作按钮，进入设置。\n"
                + "3. 在 WebUI 点「保存并应用」后，角落热区立即生效。\n"
                + "4. 左下/右下角：斜着往屏幕中间滑出扇形预设小窗；向上滑出 A-Z 字母栏；轻点角落打开字母栏。\n"
                + "5. 向上滑到字母后松手会立即用小窗打开该字母关联的应用；在字母栏按住字母向屏幕中间侧滑，会展开该字母下的全部应用列表。\n"
                + "6. 扇形与字母栏的位置、大小、热区颜色和坐标、预设软件与窗口坐标都在设置里调整。\n"
                + "7. 小窗统一使用系统自由小窗（AOSP freeform，模式 5），可同时保留多个应用小窗；已存在的小窗只会被聚焦，不再移动或缩放，避免窗口乱跳。");
        help.setTextSize(13);
        help.setTextColor(Color.rgb(51, 65, 85));
        help.setLineSpacing(4 * d, 1f);
        root.addView(help, lp(-1, -2, 0, 0));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(246, 248, 252));
        scroll.addView(root);
        setContentView(scroll);
        refresh();
    }

    private LinearLayout.LayoutParams lp(int w, int h, int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = top;
        p.bottomMargin = bottom;
        return p;
    }

    private void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private void openChannel() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=SSQDL"));
            startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        openWeb("https://t.me/SSQDL");
    }

    private void openWeb(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private void refresh() {
        boolean overlay = Settings.canDrawOverlays(this);
        Config cfg = Config.load(this);
        statusView.setText("悬浮窗权限：" + (overlay ? "已授予" : "未授予") + "\n"
                + "角落热区：" + (cfg.triggerLeft ? "左下 " : "") + (cfg.triggerRight ? "右下" : "")
                + (cfg.triggerLeft || cfg.triggerRight ? "" : "未开启") + "\n"
                + "预设应用：" + cfg.presets.size() + " 个\n"
                + "英文栏位置：" + Math.round(cfg.letterX) + "dp / " + Math.round(cfg.letterY) + "%");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (statusView != null) refresh();
    }
}
