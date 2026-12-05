package com.zhiti.roleplay;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 富内容容器：HTML / CSS / canvas / 图片 / 代码，全交给它。
 *
 * 规则只有一条：**尺寸由它自己决定**。父容器给宽度，高度它自己算，
 * 谁都不要在外面再写 WRAP_CONTENT 去覆盖它。
 */
final class RichView extends FrameLayout {

    private static final Pattern IMAGE = Pattern.compile("!\\[[^\\]]*\\]\\(([^)\\s]+)\\)");
    private static final Pattern URL_IMAGE = Pattern.compile(
            "^(https?://\\S+\\.(png|jpe?g|gif|webp|svg)|file://\\S+|/\\S+\\.(png|jpe?g|gif|webp|svg)|data:image/\\S+)$",
            Pattern.CASE_INSENSITIVE);

    private final Activity host;
    private final WebView web;
    private final String page;
    private final int maxHeightPx;
    private int contentHeight;
    private boolean sized;

    private final boolean tale;

    RichView(Activity host, String raw, int widthPx, boolean tale) {
        super(host);
        this.host = host;
        this.tale = tale;
        this.maxHeightPx = (int) (host.getResources().getDisplayMetrics().heightPixels * 3.0f);
        this.page = page(raw, tale);

        web = new WebView(host);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(false);
        settings.setDomStorageEnabled(false);
        settings.setTextZoom(100);
        web.setBackgroundColor(Color.TRANSPARENT);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLayoutParams(new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                measureContent(view);
                // 图片/字体/动画往往比 onPageFinished 晚到：多量几次，取最大的那次
                final WebView target = view;
                for (int delay : new int[]{350, 1000, 2400}) {
                    target.postDelayed(() -> measureContent(target), delay);
                }
            }
        });
        addView(web);
        web.loadDataWithBaseURL("file:///", page, "text/html", "UTF-8", null);

        // 量不出来也别只留一条缝：按 4:3 占位，给一个「展开」的出口
        postDelayed(() -> {
            if (!sized) {
                sized = true;
                contentHeight = getWidth() * 3 / 4;
                requestLayout();
                showExpand();
            }
        }, 1200);
    }

    private void measureContent(WebView view) {
        view.evaluateJavascript(
                "(function(){var vw=document.documentElement.clientWidth||window.innerWidth;"
                        + "var mw=0,mh=0,all=document.querySelectorAll('*');"
                        + "for(var i=0;i<all.length;i++){var r=all[i].getBoundingClientRect();"
                        + "if(r.right>mw)mw=r.right;if(r.bottom>mh)mh=r.bottom;}"
                        + "mw=Math.max(mw,document.body.scrollWidth,vw);"
                        + "mh=Math.max(mh,document.body.scrollHeight,"
                        + "document.documentElement.scrollHeight,"
                        + "document.body.getBoundingClientRect().height,"
                        + "document.documentElement.getBoundingClientRect().height);"
                        + "var k=(mw>vw+1&&mw>0)?(vw/mw):1;"
                        + "if(k<1){var w=document.createElement('div');"
                        + "while(document.body.firstChild)w.appendChild(document.body.firstChild);"
                        + "w.style.transformOrigin='top left';w.style.transform='scale('+k+')';"
                        + "document.body.appendChild(w);document.body.style.height=(mh*k)+'px';}"
                        + "return Math.ceil(mh*k)+'|'+k;})()",
                value -> {
                    try {
                        String raw = value == null ? "" : value.replace("\"", "");
                        int bar = raw.indexOf('|');
                        if (bar <= 0) {
                            return;
                        }
                        float k = Float.parseFloat(raw.substring(bar + 1));
                        float css = Float.parseFloat(raw.substring(0, bar));
                        float density = host.getResources().getDisplayMetrics().density;
                        int px = (int) (css * density * k);
                        if (px <= 0) {
                            return;
                        }
                        sized = true;
                        contentHeight = Math.max(contentHeight, px);
                        requestLayout();
                        if (px > maxHeightPx) {
                            // 比上限高：气泡里先滚，另外给一个全屏看
                            web.setVerticalScrollBarEnabled(true);
                            view.evaluateJavascript(
                                    "document.documentElement.style.overflow='auto';"
                                            + "document.body.style.overflow='auto';", null);
                            showExpand();
                        }
                    } catch (Throwable ignored) {
                    }
                });
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = sized ? Math.min(contentHeight, maxHeightPx) : width * 3 / 4;
        height = Math.max(height, Theme.dp(host, 40));
        setMeasuredDimension(width, height);
        web.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        web.layout(0, 0, width, height);
    }

    /** 右上角一枚「展开」：全屏、可滚、可关。 */
    private void showExpand() {
        if (findViewWithTag("expand") != null) {
            return;
        }
        TextView expand = new TextView(host);
        expand.setTag("expand");
        expand.setText("展开");
        expand.setTextSize(11);
        expand.setTextColor(Theme.PRIMARY);
        expand.setPadding(Theme.dp(host, 8), Theme.dp(host, 4),
                Theme.dp(host, 8), Theme.dp(host, 4));
        expand.setBackground(Theme.rounded(host, Theme.CARD, 10));
        LayoutParams lp = new LayoutParams(Theme.dp(host, 52), Theme.dp(host, 26));
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.topMargin = Theme.dp(host, 6);
        lp.rightMargin = Theme.dp(host, 6);
        expand.setLayoutParams(lp);
        expand.setOnClickListener(v -> openFull());
        addView(expand);
    }

    private void openFull() {
        final Dialog dialog = new Dialog(host, Theme.fullScreenTheme());
        FrameLayout root = new FrameLayout(host);
        root.setBackgroundColor(0xF2000000);
        WebView full = new WebView(host);
        WebSettings settings = full.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setBlockNetworkLoads(false);
        full.setBackgroundColor(Color.TRANSPARENT);
        full.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }
        });
        full.loadDataWithBaseURL("file:///",
                page.replace("overflow:hidden", "overflow:auto"), "text/html", "UTF-8", null);
        root.addView(full, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView close = new TextView(host);
        close.setText("关闭");
        close.setTextSize(13);
        close.setTextColor(0xFFFFFFFF);
        close.setPadding(Theme.dp(host, 14), Theme.dp(host, 8),
                Theme.dp(host, 14), Theme.dp(host, 8));
        close.setBackground(Theme.rounded(host, 0x66000000, 14));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM | Gravity.END;
        clp.bottomMargin = Theme.dp(host, 28);
        clp.rightMargin = Theme.dp(host, 20);
        close.setLayoutParams(clp);
        close.setOnClickListener(v -> dialog.dismiss());
        root.addView(close);
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    // ---------------------------------------------------------------- 页面拼装

    /** 把一条消息变成一页 HTML：代码块、图片、普通文字各归各位。 */
    static String page(String raw, boolean tale) {
        String text = raw == null ? "" : raw.trim();
        StringBuilder body = new StringBuilder();
        String[] fences = text.split("```");
        for (int i = 0; i < fences.length; i++) {
            String chunk = fences[i];
            if (i % 2 == 1) {
                // ``` 围栏内：第一行可能是语言名
                int nl = chunk.indexOf('\n');
                String code = nl >= 0 ? chunk.substring(nl + 1) : chunk;
                String lang = nl >= 0 ? chunk.substring(0, nl).trim() : "";
                if ("html".equalsIgnoreCase(lang) || lang.isEmpty()) {
                    body.append(code);
                } else {
                    body.append("<pre class=\"code\">").append(escape(code)).append("</pre>");
                }
            } else {
                body.append(paragraph(chunk, tale));
            }
        }
        String inner = body.toString();
        // 整条就是一张图：直接铺满宽度
        Matcher m = IMAGE.matcher(text);
        if (m.find() && text.replace(m.group(0), "").trim().isEmpty()) {
            inner = "<img src=\"" + m.group(1) + "\">";
        } else if (URL_IMAGE.matcher(text).matches()) {
            inner = "<img src=\"" + text + "\">";
        }
        return "<!doctype html><html><head><meta name=\"viewport\" "
                + "content=\"width=device-width, initial-scale=1\">"
                + "<style>html,body{margin:0;padding:0;background:transparent;"
                + "color:" + String.format("#%06X", 0xFFFFFF & Theme.FG) + ";"
                + "font-family:sans-serif;font-size:14px;line-height:1.55;"
                + "overflow:hidden;word-break:break-word;}"
                + "img{max-width:100%;height:auto;display:block;}"
                + "svg{max-width:100%;height:auto;}"
                + ".code{white-space:pre-wrap;word-break:break-all;font-family:monospace;"
                + "font-size:13px;background:rgba(0,0,0,.05);padding:8px;border-radius:8px;}"
                + "p{margin:0 0 6px 0;} </style></head><body>" + inner + "</body></html>";
    }

    /** 普通文字段：图片转 <img>，换行转 <br>，其余转义。 */
    private static String paragraph(String chunk, boolean tale) {
        if (chunk == null || chunk.trim().isEmpty()) {
            return "";
        }
        // 气泡里不渲染 markdown，先把记号去掉；台词/旁白仍然分色
        String text = chunk.trim().replace("**", "").replace("__", "").replace("`", "");
        if (!tale) {
            text = text.replaceAll("(?m)^#{1,6}\\s*", "");
        }
        Matcher images = IMAGE.matcher(text);
        StringBuffer out = new StringBuffer();
        while (images.find()) {
            images.appendReplacement(out, "<img src=\"" + images.group(1) + "\">");
        }
        images.appendTail(out);
        String[] lines = out.toString().split("\n");
        StringBuilder html = new StringBuilder();
        for (String line : lines) {
            String one = line.trim();
            if (TextUtils.isEmpty(one)) {
                continue;
            }
            if (one.startsWith("<img")) {
                html.append(one);
            } else if (tale) {
                html.append("<p>").append(taleText(one)).append("</p>");
            } else {
                html.append("<p>").append(one).append("</p>");
            }
        }
        return html.toString();
    }


    /** 台词用正文色、旁白用浅色，跟气泡里的分色规则一致。 */
    private static String taleText(String line) {
        String fg = String.format("#%06X", 0xFFFFFF & Theme.FG);
        String sub = String.format("#%06X", 0xFFFFFF & Theme.SUB);
        StringBuilder out = new StringBuilder();
        boolean quote = false;
        int start = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            boolean open = ch == '「' || ch == '『' || ch == '“';
            boolean close = ch == '」' || ch == '』' || ch == '”';
            if (open && !quote) {
                if (i > start) {
                    out.append("<span style=\"color:").append(sub).append("\">")
                            .append(line, start, i).append("</span>");
                }
                start = i;
                quote = true;
            } else if (close && quote) {
                out.append("<span style=\"color:").append(fg).append("\">")
                        .append(line, start, i + 1).append("</span>");
                start = i + 1;
                quote = false;
            }
        }
        if (start < line.length()) {
            out.append("<span style=\"color:").append(quote ? fg : sub).append("\">")
                    .append(line.substring(start)).append("</span>");
        }
        return out.length() == 0 ? line : out.toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** 这条消息值不值得走富容器（HTML/图片/代码块）。 */
    static boolean wants(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.contains("```")) {
            return true;
        }
        if (t.contains("<div") || t.contains("<span") || t.contains("<img") || t.contains("<svg")
                || t.contains("<style") || t.contains("<canvas") || t.contains("<html")
                || t.contains("<p>")) {
            return true;
        }
        if (IMAGE.matcher(t).find() || URL_IMAGE.matcher(t).matches()) {
            return true;
        }
        return false;
    }
}
