package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * 对话流的富文本：Markdown 用 Span 画，HTML 代码块用 WebView 跑。
 *
 * 模型爱写 **加粗**，以前会原样露出星号；这里把它画成真的加粗。
 * ```html 代码块交给 WebView，CSS 动画、SVG、简单 JS 都能动。
 * WebView 只给本地 HTML，禁用网络与文件访问。
 */
final class RichContent {

    private RichContent() {
    }

    /** 一段 HTML 代码块，交给 WebView 渲染。 */
    static final class Html {
        final String code;

        Html(String code) {
            this.code = code;
        }
    }

    /** 按 ```html / ```svg 围栏切分：String 是普通文字，Html 是要渲染的代码块。 */
    static List<Object> parts(String text) {
        List<Object> parts = new ArrayList<Object>();
        if (text == null) {
            return parts;
        }
        int at = 0;
        while (true) {
            int open = text.indexOf("```", at);
            if (open < 0) {
                break;
            }
            String tag = language(text, open + 3);
            boolean render = "html".equals(tag) || "svg".equals(tag) || "css".equals(tag);
            int bodyStart = open + 3 + tag.length();
            int close = text.indexOf("```", bodyStart);
            if (close < 0) {
                break;
            }
            if (open > at) {
                parts.add(text.substring(at, open));
            }
            String body = text.substring(bodyStart, close).trim();
            if (render && !body.isEmpty()) {
                parts.add(new Html(body));
            } else {
                parts.add("```" + body + "```");
            }
            at = close + 3;
        }
        if (at < text.length()) {
            parts.add(text.substring(at));
        }
        return parts;
    }

    /** ``` 后面的语言标记（可为空）。 */
    private static String language(String text, int from) {
        int end = from;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (c == '\n' || c == '\r' || c == ' ') {
                break;
            }
            end++;
        }
        return text.substring(from, end).trim().toLowerCase(java.util.Locale.US);
    }

    /** Markdown 子集：**粗**、*斜*、`代码`、~~删除线~~、# 标题、- 列表、> 引用。 */
    static CharSequence markdown(String text, int color, int sizePx) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (text == null) {
            return out;
        }
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int start = out.length();
            int heading = 0;
            while (heading < 3 && line.startsWith("#")) {
                heading++;
                line = line.substring(1);
            }
            if (heading > 0) {
                line = line.trim();
            }
            boolean bullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ");
            if (bullet) {
                line = "· " + line.substring(2);
            } else if (line.startsWith("> ")) {
                line = line.substring(2);
            }
            int lineStart = out.length();
            inline(out, line, color, sizePx);
            if (heading > 0) {
                out.setSpan(new RelativeSizeSpan(heading == 1 ? 1.25f : heading == 2 ? 1.12f : 1.05f),
                        lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i < lines.length - 1) {
                out.append('\n');
            }
            if (out.length() == start) {
                continue;
            }
        }
        return out;
    }

    private static void inline(SpannableStringBuilder out, String line, int color, int sizePx) {
        int i = 0;
        int plainStart = 0;
        while (i < line.length()) {
            if (line.startsWith("**", i)) {
                int close = line.indexOf("**", i + 2);
                if (close > i) {
                    out.append(line, plainStart, i);
                    int start = out.length();
                    out.append(line, i + 2, close);
                    out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 2;
                    plainStart = i;
                    continue;
                }
            }
            if (line.charAt(i) == '`') {
                int close = line.indexOf('`', i + 1);
                if (close > i) {
                    out.append(line, plainStart, i);
                    int start = out.length();
                    out.append(line, i + 1, close);
                    out.setSpan(new TypefaceSpan("monospace"), start, out.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new BackgroundColorSpan(0x22808080), start, out.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 1;
                    plainStart = i;
                    continue;
                }
            }
            if (line.startsWith("~~", i)) {
                int close = line.indexOf("~~", i + 2);
                if (close > i) {
                    out.append(line, plainStart, i);
                    int start = out.length();
                    out.append(line, i + 2, close);
                    out.setSpan(new StrikethroughSpan(), start, out.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 2;
                    plainStart = i;
                    continue;
                }
            }
            if (line.charAt(i) == '*') {
                int close = line.indexOf('*', i + 1);
                if (close > i + 1) {
                    out.append(line, plainStart, i);
                    int start = out.length();
                    out.append(line, i + 1, close);
                    out.setSpan(new android.text.style.StyleSpan(Typeface.ITALIC), start,
                            out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 1;
                    plainStart = i;
                    continue;
                }
            }
            i++;
        }
        out.append(line, plainStart, line.length());
    }

    /**
     * 用 WebView 跑一段 HTML/CSS。
     * 禁网、禁文件访问，只允许本地内容；高度由页面自己报回来。
     */
    static View html(final Activity host, String code, int widthPx, int maxHeightPx) {
        final WebView web = new WebView(host);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setDomStorageEnabled(false);
        web.setBackgroundColor(Color.TRANSPARENT);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLayoutParams(new LinearLayout.LayoutParams(widthPx, Theme.dp(host, 80)));

        final String body = "html".equalsIgnoreCase(code.trim()) ? "" : code;
        String page = "<!doctype html><html><head><meta name=\"viewport\" "
                + "content=\"width=device-width, initial-scale=1\">"
                + "<style>html,body{margin:0;padding:0;background:transparent;"
                + "color:" + String.format("#%06X", 0xFFFFFF & Theme.FG) + ";"
                + "font-family:sans-serif;font-size:14px;overflow:hidden;}"
                + "img{max-width:100%;} </style></head><body>"
                + body
                + "<script>window.onload=function(){window._h=Math.ceil(document.body.scrollHeight);};</script>"
                + "</body></html>";

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(
                        "(function(){var vw=document.documentElement.clientWidth||window.innerWidth;"
                                + "var mw=0,mh=0,all=document.querySelectorAll('*');"
                                + "for(var i=0;i<all.length;i++){var r=all[i].getBoundingClientRect();"
                                + "if(r.right>mw)mw=r.right;if(r.bottom>mh)mh=r.bottom;}"
                                + "mw=Math.max(mw,document.body.scrollWidth,vw);"
                                + "mh=Math.max(mh,document.body.scrollHeight,"
                                + "document.documentElement.scrollHeight);"
                                + "var k=(mw>vw+1&&mw>0)?(vw/mw):1;"
                                + "if(k<1){var w=document.createElement('div');"
                                + "while(document.body.firstChild)w.appendChild(document.body.firstChild);"
                                + "w.style.transformOrigin='top left';w.style.transform='scale('+k+')';"
                                + "document.body.appendChild(w);document.body.style.height=(mh*k)+'px';}"
                                + "return Math.ceil(mh*k)+'|'+k;})()",
                        value -> {
                            int height = Theme.dp(host, 80);
                            float scale = 1f;
                            try {
                                String raw = value == null ? "" : value.replace("\"", "");
                                int bar = raw.indexOf('|');
                                if (bar > 0) {
                                    scale = Float.parseFloat(raw.substring(bar + 1));
                                    raw = raw.substring(0, bar);
                                }
                                // JS 量出来的是 CSS 像素，要乘 density 才是屏幕像素
                                float density = host.getResources().getDisplayMetrics().density;
                                height = (int) (Double.parseDouble(raw) * density * scale);
                            } catch (Throwable ignored) {
                            }
                            int capped = Math.max(Theme.dp(host, 48), Math.min(height, maxHeightPx));
                            if (height > maxHeightPx) {
                                // 还是比上限高：让它自己滚，别把内容截掉
                                view.setVerticalScrollBarEnabled(true);
                                view.evaluateJavascript(
                                        "document.documentElement.style.overflow='auto';"
                                                + "document.body.style.overflow='auto';", null);
                            }
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                    widthPx, capped);
                            view.setLayoutParams(lp);
                        });
            }
        });
        web.loadDataWithBaseURL(null, page, "text/html", "UTF-8", null);
        return web;
    }

    /** 纯文字消息是否只是普通文本（没有要渲染的代码块）。 */
    static boolean plain(String text) {
        if (text == null) {
            return true;
        }
        int open = text.indexOf("```");
        if (open < 0) {
            return true;
        }
        int close = text.indexOf("```", open + 3);
        return close < 0;
    }
}
