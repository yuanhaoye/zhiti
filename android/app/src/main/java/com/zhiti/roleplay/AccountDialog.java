package com.zhiti.roleplay;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 登录页：App 自己的返回栏 + 整页 DeepSeek 网页登录。
 *
 * 网页负责收手机号和验证码，应用只负责收尾：
 * 1) 授权页回调到本机 127.0.0.1 的回环端口（Account 里的回环服务），换到令牌；
 * 2) 兜底：平台页登录成功会把令牌写进 localStorage，脚本把它捞出来验证一次。
 */
final class AccountDialog {

    /** 在页面里扫 localStorage / sessionStorage，把像令牌的值交给原生层验证。 */
    private static final String HARVEST = "(function(){var out=[];"
            + "function scan(s){try{for(var i=0;i<s.length;i++){var k=s.key(i);var v=s.getItem(k);"
            + "if(!v||v.length<24||v.length>200)continue;"
            + "if(!/^[A-Za-z0-9+\\/=_.\\-]+$/.test(v))continue;out.push(v);}}catch(e){}}"
            + "scan(localStorage);scan(sessionStorage);"
            + "if(out.length&&window.HarnessLogin){HarnessLogin.token(out.slice(0,6).join('\\n'));}})();";

    private AccountDialog() {
    }

    static void open(Activity host, Runnable onDone) {
        Dialog dialog = new Dialog(host, Theme.fullScreenTheme());
        Window window = dialog.getWindow();
        if (window != null) {
            // 整页都是我们的，别让系统那层变暗遮罩盖住状态栏。
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0f);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Theme.BG));
            window.setGravity(Gravity.FILL);

            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        LinearLayout page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Theme.BG);


        // 网页的配色跟 Activity 的 uiMode 走，而 AppTheme 恒为深色；这里按当前皮肤给 WebView
        // 单独一份 Configuration，浅色皮肤下网页才是浅色。
        android.content.res.Configuration webConfig =
                new android.content.res.Configuration(host.getResources().getConfiguration());
        webConfig.uiMode = (webConfig.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                | android.content.res.Configuration.UI_MODE_NIGHT_NO;
        android.content.Context webContext = host.createConfigurationContext(webConfig);
        WebView web = new WebView(webContext);

        page.addView(header(host, dialog, web));

        TextView hint = new TextView(host);
        hint.setText("用手机号 + 验证码登录。登录成功后自动回到设置，不需要手动填 API Key。");
        hint.setTextSize(12);
        hint.setTextColor(Theme.SUB);
        hint.setLineSpacing(Theme.dp(host, 4), 1f);
        int pad = Theme.dp(host, 20);
        hint.setPadding(pad, Theme.dp(host, 10), pad, Theme.dp(host, 12));
        page.addView(hint);

        web.setBackgroundColor(Theme.dark() ? 0xFF15161A : 0xFFFFFFFF);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            // 别让系统再自动变暗一次，页面自己会跟随下面的 uiMode。
            // 平台登录页只有浅色设计，这里固定用它的原样，不跟着皮肤自动变暗。
            settings.setAlgorithmicDarkeningAllowed(false);
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        LinearLayout.LayoutParams webParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        page.addView(web, webParams);

        final AtomicBoolean done = new AtomicBoolean();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                android.net.Uri uri = request.getUrl();
                String site = uri == null ? "" : String.valueOf(uri.getHost());
                // 登录页只许待在平台上；回环地址是登录完成后的回调。
                if (site.endsWith("deepseek.com") || site.equals("127.0.0.1")
                        || site.equals("localhost")) {
                    return false;
                }
                Toast.makeText(host, "登录页里只能填手机号和验证码", Toast.LENGTH_SHORT).show();
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url == null || !url.startsWith("http")) {
                    return;
                }
                view.evaluateJavascript(HARVEST, null);
            }
        });
        web.setWebChromeClient(new WebChromeClient());

        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void token(final String payload) {
                if (payload == null || payload.length() == 0 || done.get()) {
                    return;
                }
                new Thread(() -> {
                    for (String candidate : payload.split("\n")) {
                        if (done.get()) {
                            return;
                        }
                        if (Account.acceptWebToken(candidate)) {
                            done.set(true);
                            host.runOnUiThread(() -> finish(host, dialog, onDone, "已登录："));
                            return;
                        }
                    }
                }, "account-web-token").start();
            }
        }, "HarnessLogin");

        dialog.setContentView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setOnDismissListener(d -> {
            done.set(true);
            Account.cancel();
            web.stopLoading();
            web.destroy();
        });
        dialog.show();
        Window shown = dialog.getWindow();
        if (shown != null) {
            shown.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            Theme.paintBars(shown);
            // 对话框窗口本身比屏幕顶端多留了一截，往上提一些，让标题和设置页的「设置」齐平。
            android.view.WindowManager.LayoutParams attrs = shown.getAttributes();
            attrs.y = -Theme.dp(host, 45);
            shown.setAttributes(attrs);
        }

        Account.login(new Account.Login() {
            @Override
            public void onUrl(String url) {
                web.loadUrl(url);
            }

            @Override
            public void onProfile(String name, String contact, String balance) {
                done.set(true);
                String who = name.length() > 0 ? name : (contact.length() > 0 ? contact : "账号");
                host.runOnUiThread(() -> finish(host, dialog, onDone, "已登录：" + who));
            }

            @Override
            public void onError(String message) {
                if (done.get()) {
                    return;
                }
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
                Toast.makeText(host, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static void finish(Activity host, Dialog dialog, Runnable onDone, String text) {
        if (dialog.isShowing()) {
            dialog.dismiss();
        }
        Toast.makeText(host, text, Toast.LENGTH_SHORT).show();
        if (onDone != null) {
            onDone.run();
        }
    }

    private static View header(Activity host, Dialog dialog, WebView web) {
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Theme.BG);
        int pad = Theme.dp(host, 8);
        bar.setPadding(pad, Theme.dp(host, 12), pad, Theme.dp(host, 8));

        TextView back = new TextView(host);
        back.setText("‹");
        back.setTextSize(30);
        back.setTypeface(Typeface.DEFAULT);
        back.setTextColor(Theme.FG);
        back.setGravity(Gravity.CENTER);
        back.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 18));
        Theme.pressable(back);
        back.setOnClickListener(v -> dialog.dismiss());
        bar.addView(back, new LinearLayout.LayoutParams(Theme.dp(host, 40), Theme.dp(host, 40)));

        TextView title = new TextView(host);
        title.setText("登录 DeepSeek 账号");
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Theme.FG);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.setMargins(Theme.dp(host, 10), 0, 0, 0);
        bar.addView(title, titleParams);

        TextView refresh = new TextView(host);
        refresh.setText("刷新");
        refresh.setTextSize(13);
        refresh.setTextColor(Theme.PRIMARY);
        refresh.setPadding(Theme.dp(host, 10), Theme.dp(host, 6), Theme.dp(host, 10), Theme.dp(host, 6));
        Theme.pressable(refresh);
        refresh.setOnClickListener(v -> web.reload());
        bar.addView(refresh);

        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(Theme.BG);
        wrap.addView(bar);
        wrap.addView(Theme.divider(host));
        return wrap;
    }
}
