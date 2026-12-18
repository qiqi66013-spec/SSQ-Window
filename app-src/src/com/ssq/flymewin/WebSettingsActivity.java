package com.ssq.flymewin;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

/** In-app settings entry: loads the same WebUI inside a WebView with a root shell bridge. */
public final class WebSettingsActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int REQ_IMAGE = 1001;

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
            web.setBackgroundColor(0xFFFFFFFF);
            web.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                    return handleUrl(request.getUrl() == null ? "" : request.getUrl().toString());
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    return handleUrl(url == null ? "" : url);
                }
            });
            web.addJavascriptInterface(new Bridge(), "ksu");
            web.setWebChromeClient(new WebChromeClient() {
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
                    final Shell.Result r = Shell.exec(cmd, 30000);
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
        if (web != null) {
            try {
                web.destroy();
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }
}
