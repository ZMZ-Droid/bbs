package com.dealhunter.app;

import android.annotation.SuppressLint;
import android.content.ComponentCallbacks2;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * v19.0 方案B底座：单实例复用零跳转内屏 H5 比价工作台（美团外卖 H5 / 饿了么·闪购 H5 / 京东秒送 H5）
 * 安全铁律：
 * 1. 严禁挂载任何 @JavascriptInterface（彻底杜绝第三方远程页面调用原生接口或伪造报价）；
 * 2. 拦截一切拉起外部 App 的 Scheme（imeituan://、eleme://、taobao://、openapp.jdmobile://、intent://），保证查价全程不跳出 bbs；
 * 3. 仅通过 evaluateJavascript(..., ValueCallback) 只读抽取可见门店/菜品价格并检验 CSS PUA 字体混淆。
 */
public class H5WorkbenchController {

    public static final String TAB_MEITUAN = "meituan_waimai";
    public static final String TAB_ELEME = "eleme";
    public static final String TAB_JD = "jd";

    private static final String URL_MEITUAN_HOME = "https://h5.waimai.meituan.com/waimai/mindex/home";
    private static final String URL_ELEME_HOME = "https://h5.ele.me/";
    private static final String URL_JD_HOME = "https://daojia.jd.com/html/index.html";

    private final MainActivity mHost;
    private final FrameLayout mParentContainer;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private LinearLayout mRootOverlay;
    private FrameLayout mWebContainer;
    private WebView mH5WebView;
    private TextView mTabMeituan;
    private TextView mTabEleme;
    private TextView mTabJd;
    private TextView mStatusView;

    private boolean mVisible = false;
    private String mActiveTab = TAB_MEITUAN;
    private String mCurrentKeyword = "";
    private String mCurrentShopName = "";
    private String mCurrentCity = "";
    private String mCurrentPlace = "";

    private final Runnable mAutoExtractRunnable = new Runnable() {
        @Override
        public void run() {
            if (mVisible && mH5WebView != null) {
                extractCurrentScreenQuotes(false);
            }
        }
    };

    public H5WorkbenchController(MainActivity host, FrameLayout parentContainer) {
        this.mHost = host;
        this.mParentContainer = parentContainer;
    }

    public boolean isVisible() {
        return mVisible && mRootOverlay != null && mRootOverlay.getVisibility() == View.VISIBLE;
    }

    public void open(String tabKey, String keyword, String shopName, String city, String place) {
        ensureOverlayCreated();
        this.mActiveTab = normalizeTabKey(tabKey);
        this.mCurrentKeyword = keyword != null ? keyword.trim() : "";
        this.mCurrentShopName = shopName != null ? shopName.trim() : "";
        this.mCurrentCity = city != null ? city.trim() : "";
        this.mCurrentPlace = place != null ? place.trim() : "";

        ensureWebViewCreated();
        mVisible = true;
        mRootOverlay.setVisibility(View.VISIBLE);
        mRootOverlay.bringToFront();
        updateTabStyles();

        String queryTarget = !mCurrentShopName.isEmpty() ? mCurrentShopName : mCurrentKeyword;
        String targetUrl = buildTargetUrl(mActiveTab, queryTarget);
        String label = getTabTitle(mActiveTab);
        setStatusText("⚡ 正在加载 " + label + (queryTarget.isEmpty() ? "" : (" · " + queryTarget)) + "（零跳转内屏）...");
        if (mH5WebView != null) {
            mH5WebView.loadUrl(targetUrl);
        }
    }

    public void switchTab(String tabKey) {
        if (!isVisible()) return;
        this.mActiveTab = normalizeTabKey(tabKey);
        updateTabStyles();
        ensureWebViewCreated();
        String queryTarget = !mCurrentShopName.isEmpty() ? mCurrentShopName : mCurrentKeyword;
        String targetUrl = buildTargetUrl(mActiveTab, queryTarget);
        setStatusText("⚡ 已切换至 " + getTabTitle(mActiveTab) + "，加载中...");
        if (mH5WebView != null) {
            mH5WebView.loadUrl(targetUrl);
        }
    }

    public void close() {
        mHandler.removeCallbacks(mAutoExtractRunnable);
        mVisible = false;
        if (mRootOverlay != null) {
            mRootOverlay.setVisibility(View.GONE);
        }
        if (mH5WebView != null) {
            try {
                mH5WebView.stopLoading();
                mH5WebView.loadUrl("about:blank");
                mH5WebView.clearHistory();
            } catch (Exception ignored) {}
        }
    }

    public boolean handleBackPressed() {
        if (!isVisible()) return false;
        if (mH5WebView != null && mH5WebView.canGoBack()) {
            String curUrl = mH5WebView.getUrl();
            if (curUrl != null && !"about:blank".equals(curUrl)) {
                mH5WebView.goBack();
                return true;
            }
        }
        close();
        return true;
    }

    public void onTrimMemory(int level) {
        if (!isVisible() && level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            destroyWebViewOnly();
        }
    }

    public void destroy() {
        mHandler.removeCallbacksAndMessages(null);
        destroyWebViewOnly();
    }

    private void destroyWebViewOnly() {
        if (mH5WebView != null) {
            try {
                if (mWebContainer != null) {
                    mWebContainer.removeView(mH5WebView);
                }
                mH5WebView.stopLoading();
                mH5WebView.destroy();
            } catch (Exception ignored) {}
            mH5WebView = null;
        }
    }

    private void ensureOverlayCreated() {
        if (mRootOverlay != null) return;

        mRootOverlay = new LinearLayout(mHost);
        mRootOverlay.setOrientation(LinearLayout.VERTICAL);
        mRootOverlay.setBackgroundColor(Color.parseColor("#F8FAFC"));
        mRootOverlay.setClickable(true);
        mRootOverlay.setFocusable(true);
        mRootOverlay.setVisibility(View.GONE);

        // 顶部原生控制区（2行紧凑布局）
        LinearLayout header = new LinearLayout(mHost);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(Color.parseColor("#0F172A"));
        int padH = dp(10);
        int padV = dp(7);
        header.setPadding(padH, padV, padH, padV);

        // 第 1 行：3 个平台 H5 Tab + 关闭按钮
        LinearLayout row1 = new LinearLayout(mHost);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        mTabMeituan = createTabPill("美团外卖 H5", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_MEITUAN);
            }
        });
        mTabEleme = createTabPill("闪购/饿了么 H5", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_ELEME);
            }
        });
        mTabJd = createTabPill("京东秒送 H5", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_JD);
            }
        });

        LinearLayout.LayoutParams tabLp1 = new LinearLayout.LayoutParams(0, dp(32), 1.0f);
        tabLp1.rightMargin = dp(6);
        LinearLayout.LayoutParams tabLp2 = new LinearLayout.LayoutParams(0, dp(32), 1.0f);
        tabLp2.rightMargin = dp(6);
        LinearLayout.LayoutParams tabLp3 = new LinearLayout.LayoutParams(0, dp(32), 1.0f);
        tabLp3.rightMargin = dp(6);
        row1.addView(mTabMeituan, tabLp1);
        row1.addView(mTabEleme, tabLp2);
        row1.addView(mTabJd, tabLp3);

        TextView closeBtn = createActionChip("✕ 关闭", "#334155", "#FFFFFF", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                close();
            }
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        row1.addView(closeBtn, closeLp);
        header.addView(row1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 第 2 行：状态提示 + 📥抓本屏价 + 🔥特价探针 + 🚀去App
        LinearLayout row2 = new LinearLayout(mHost);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = dp(6);

        mStatusView = new TextView(mHost);
        mStatusView.setTextColor(Color.parseColor("#CBD5E1"));
        mStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mStatusView.setSingleLine(true);
        mStatusView.setEllipsize(TextUtils.TruncateAt.END);
        mStatusView.setText("⚡ 内屏 H5 零跳转比价工作台");
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        statusLp.rightMargin = dp(6);
        row2.addView(mStatusView, statusLp);

        TextView extractBtn = createActionChip("📥 抓本屏价", "#059669", "#FFFFFF", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                extractCurrentScreenQuotes(true);
            }
        });
        LinearLayout.LayoutParams actLp1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        actLp1.rightMargin = dp(5);
        row2.addView(extractBtn, actLp1);

        TextView probeBtn = createActionChip("🔥 特价探针", "#D97706", "#FFFFFF", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String active = mActiveTab;
                String kw = mCurrentKeyword;
                String shop = mCurrentShopName;
                close();
                mHost.launchProbeFromWorkbench(active, kw, shop);
            }
        });
        LinearLayout.LayoutParams actLp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        actLp2.rightMargin = dp(5);
        row2.addView(probeBtn, actLp2);

        TextView appBtn = createActionChip("🚀 去App", "#2563EB", "#FFFFFF", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String active = mActiveTab;
                String shop = mCurrentShopName;
                String kw = mCurrentKeyword;
                close();
                mHost.launchNativeAppFromWorkbench(active, shop, kw);
            }
        });
        row2.addView(appBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        header.addView(row2, row2Lp);
        mRootOverlay.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mWebContainer = new FrameLayout(mHost);
        mWebContainer.setBackgroundColor(Color.WHITE);
        mRootOverlay.addView(mWebContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        mParentContainer.addView(mRootOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    private void ensureWebViewCreated() {
        if (mH5WebView != null) return;
        mH5WebView = new WebView(mHost);
        WebSettings ws = mH5WebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setGeolocationEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setSupportMultipleWindows(false);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        if (Build.VERSION.SDK_INT >= 21) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }

        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            if (Build.VERSION.SDK_INT >= 21) {
                cm.setAcceptThirdPartyCookies(mH5WebView, true);
            }
        } catch (Exception ignored) {}

        // 安全红线：严禁在 mH5WebView 上调用 addJavascriptInterface！
        mH5WebView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event != null && (event.getAction() == MotionEvent.ACTION_UP
                        || event.getAction() == MotionEvent.ACTION_CANCEL)) {
                    mHandler.removeCallbacks(mAutoExtractRunnable);
                    mHandler.postDelayed(mAutoExtractRunnable, 950L);
                }
                return false;
            }
        });

        mH5WebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrlIntercept(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (Build.VERSION.SDK_INT >= 21 && request != null && request.getUrl() != null) {
                    return handleUrlIntercept(request.getUrl().toString());
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (!mVisible || url == null || "about:blank".equals(url)) return;
                setStatusText("⚡ " + getTabTitle(mActiveTab) + " 已就绪 · 可直接浏览或点【📥抓本屏价】");
                mHandler.removeCallbacks(mAutoExtractRunnable);
                mHandler.postDelayed(mAutoExtractRunnable, 1200L);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                destroyWebViewOnly();
                if (mVisible) {
                    ensureWebViewCreated();
                    setStatusText("⚠️ H5 渲染器已自动恢复，请重新点击上方平台 Tab");
                }
                return true;
            }
        });

        mH5WebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                if (callback == null) return;
                boolean allow = false;
                if (origin != null && mHost.hasLocationPermissionForWorkbench()) {
                    try {
                        Uri u = Uri.parse(origin);
                        String host = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
                        allow = host.endsWith(".meituan.com") || host.equals("meituan.com")
                                || host.endsWith(".dianping.com") || host.equals("dianping.com")
                                || host.endsWith(".ele.me") || host.equals("ele.me")
                                || host.endsWith(".taobao.com") || host.equals("taobao.com")
                                || host.endsWith(".jd.com") || host.equals("jd.com");
                    } catch (Exception ignored) {}
                }
                callback.invoke(origin, allow, false);
            }
        });

        if (mWebContainer != null) {
            mWebContainer.removeAllViews();
            mWebContainer.addView(mH5WebView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private boolean handleUrlIntercept(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        String low = url.trim().toLowerCase(Locale.US);
        if (low.startsWith("https://") || low.startsWith("http://")) {
            return false;
        }
        // 拦截一切试图拉起外部 App 的 Scheme（防劫持跳出 bbs）
        if (low.startsWith("imeituan://") || low.startsWith("meituanwaimai://")
                || low.startsWith("dianping://") || low.startsWith("eleme://")
                || low.startsWith("taobao://") || low.startsWith("tbopen://")
                || low.startsWith("tmall://") || low.startsWith("alipays://")
                || low.startsWith("openapp.jdmobile://") || low.startsWith("jdmobile://")
                || low.startsWith("intent://") || low.startsWith("market://")) {
            setStatusText("🛡️ 已拦截外部App拉起，保持在 bbs 内屏查价（或点🔥特价探针）");
            return true;
        }
        return true;
    }

    public void extractCurrentScreenQuotes(final boolean userTriggered) {
        if (mH5WebView == null || !isVisible() || Build.VERSION.SDK_INT < 19) return;
        String hintShop = !mCurrentShopName.isEmpty() ? mCurrentShopName : "";
        String safeHintJs = JSONObject.quote(hintShop);
        String js = buildReadOnlyDomExtractorIife(safeHintJs);
        mH5WebView.evaluateJavascript(js, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String rawResult) {
                handleExtractedDomJson(rawResult, userTriggered);
            }
        });
    }

    private static String buildReadOnlyDomExtractorIife(String quotedShopHint) {
        return "(function(shopHint){\n"
                + "  try {\n"
                + "    var bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';\n"
                + "    if (!bodyText || bodyText.length < 8) return JSON.stringify({status:'empty',items:[]});\n"
                + "    if (/[\\uE000-\\uF8FF]/.test(bodyText)) {\n"
                + "      return JSON.stringify({status:'font_obfuscated',items:[]});\n"
                + "    }\n"
                + "    var results = [];\n"
                + "    var seen = {};\n"
                + "    var nodes = document.querySelectorAll('li, article, section, a, div');\n"
                + "    var limit = Math.min(nodes.length, 480);\n"
                + "    for (var i = 0; i < limit; i++) {\n"
                + "      var el = nodes[i];\n"
                + "      if (!el || !el.getBoundingClientRect) continue;\n"
                + "      var r = el.getBoundingClientRect();\n"
                + "      if (r.height < 42 || r.height > 290 || r.width < 130) continue;\n"
                + "      if (r.bottom < 48 || r.top > window.innerHeight - 20) continue;\n"
                + "      var txt = (el.innerText || '').trim();\n"
                + "      if (!txt || txt.length < 6 || txt.length > 260) continue;\n"
                + "      if (!(/[¥￥]\\s*\\d/.test(txt) || /起送\\s*[¥￥]?\\s*\\d/.test(txt))) continue;\n"
                + "      var lines = txt.split(/\\r?\\n/).map(function(s){return s.trim();}).filter(function(s){return s.length >= 2;});\n"
                + "      if (lines.length < 2 || lines.length > 10) continue;\n"
                + "      var minOrder = 0, deliv = 0, dishPrice = 0, origPrice = 0;\n"
                + "      var mMin = txt.match(/(?:起送\\s*[¥￥]?\\s*(\\d+(?:\\.\\d{1,2})?)|(\\d+(?:\\.\\d{1,2})?)\\s*元?起送)/);\n"
                + "      if (mMin) minOrder = parseFloat(mMin[1] || mMin[2] || '0') || 0;\n"
                + "      var mDel = txt.match(/(?:配送费?|运费|配)\\s*[¥￥]?\\s*(\\d+(?:\\.\\d{1,2})?)/);\n"
                + "      if (mDel) deliv = parseFloat(mDel[1] || '0') || 0;\n"
                + "      var cleaned = txt.replace(/(?:起送\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?\\s*元?起送)/g, ' ')\n"
                + "                       .replace(/(?:配送费?|运费|配)\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?/g, ' ')\n"
                + "                       .replace(/满\\s*\\d+(?:\\.\\d+)?\\s*减\\s*\\d+(?:\\.\\d+)?/g, ' ')\n"
                + "                       .replace(/(?:立减|立省|已省|红包|补贴|神券|省钱卡)\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?/g, ' ');\n"
                + "      var pm = cleaned.match(/[¥￥]\\s*(\\d+(?:\\.\\d{1,2})?)/g) || [];\n"
                + "      var nums = [];\n"
                + "      for (var p = 0; p < pm.length; p++) {\n"
                + "        var v = parseFloat(pm[p].replace(/[¥￥\\s]/g, ''));\n"
                + "        if (v >= 1.0 && v <= 1500.0) nums.push(v);\n"
                + "      }\n"
                + "      if (nums.length > 0) {\n"
                + "        nums.sort(function(a,b){return a - b;});\n"
                + "        dishPrice = nums[0];\n"
                + "        if (nums.length > 1 && nums[nums.length - 1] > dishPrice) origPrice = nums[nums.length - 1];\n"
                + "      }\n"
                + "      if (dishPrice <= 0 && minOrder <= 0) continue;\n"
                + "      var titleLine = '';\n"
                + "      var secondLine = '';\n"
                + "      for (var l = 0; l < lines.length; l++) {\n"
                + "        var ln = lines[l];\n"
                + "        if (/^[¥￥\\d.\\s+\\-折起送配送月售已售分钟kmM]+$/.test(ln)) continue;\n"
                + "        if (/^(综合排序|销量|速度|筛选|全部|点菜|评价|商家|去结算|登录|立即登录)$/.test(ln)) continue;\n"
                + "        if (!titleLine) titleLine = ln;\n"
                + "        else if (!secondLine && ln !== titleLine) secondLine = ln;\n"
                + "      }\n"
                + "      if (!titleLine || titleLine.length < 2 || titleLine.length > 32) continue;\n"
                + "      var shopName = titleLine;\n"
                + "      var dishTitle = secondLine;\n"
                + "      if (shopHint && shopHint.length >= 2 && bodyText.indexOf(shopHint.slice(0,2)) >= 0 && !/(店|餐厅|饭店|火锅|奶茶|咖啡|烧烤|肠粉|快餐|汉堡|披萨|料理|粥|粉|面)/.test(titleLine)) {\n"
                + "        shopName = shopHint;\n"
                + "        dishTitle = titleLine;\n"
                + "      }\n"
                + "      var key = shopName + '|' + dishPrice + '|' + minOrder;\n"
                + "      if (seen[key]) continue;\n"
                + "      seen[key] = 1;\n"
                + "      results.push({\n"
                + "        shopName: shopName,\n"
                + "        dishTitle: dishTitle || '',\n"
                + "        dishPrice: dishPrice,\n"
                + "        originalPrice: origPrice,\n"
                + "        minOrder: minOrder,\n"
                + "        deliveryFee: deliv\n"
                + "      });\n"
                + "      if (results.length >= 16) break;\n"
                + "    }\n"
                + "    return JSON.stringify({status:'ok',items:results});\n"
                + "  } catch(e) {\n"
                + "    return JSON.stringify({status:'err',msg:String(e),items:[]});\n"
                + "  }\n"
                + "})(" + quotedShopHint + ");";
    }

    private void handleExtractedDomJson(String rawEvaluateResult, boolean userTriggered) {
        if (rawEvaluateResult == null || "null".equals(rawEvaluateResult)) {
            if (userTriggered) {
                setStatusText("⚠️ 当前屏未读取到价格节点，请先在下方登录/展开门店列表");
            }
            return;
        }
        try {
            Object parsed = new JSONTokener(rawEvaluateResult).nextValue();
            String jsonStr = (parsed instanceof String) ? (String) parsed : rawEvaluateResult;
            JSONObject root = new JSONObject(jsonStr);
            String status = root.optString("status", "");
            if ("font_obfuscated".equals(status)) {
                setStatusText("⚠️ 当前H5页含字体加密，请直接目视比价或点【🔥特价探针】抓实价");
                if (userTriggered) {
                    Toast.makeText(mHost, "当前H5页启用了字体防爬，建议点右上角【🔥特价探针】直接抓App实价", Toast.LENGTH_SHORT).show();
                }
                return;
            }
            JSONArray items = root.optJSONArray("items");
            if (items == null || items.length() == 0) {
                if (userTriggered) {
                    setStatusText("ℹ️ 当前屏暂无可提取的门店/菜品价格（请滑动到有¥价格的区域再试）");
                }
                return;
            }

            String quoteMode = mapTabToQuoteMode(mActiveTab);
            List<NavigationBrain.CapturedDeal> batch = new ArrayList<NavigationBrain.CapturedDeal>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String rawShop = it.optString("shopName", "").trim();
                String rawDish = it.optString("dishTitle", "").trim();
                double dishPrice = it.optDouble("dishPrice", 0.0);
                double origPrice = it.optDouble("originalPrice", 0.0);
                double minOrder = it.optDouble("minOrder", 0.0);
                double delivFee = it.optDouble("deliveryFee", 0.0);

                String cleanShop = NavigationBrain.sanitizeNoPii(rawShop);
                String coreBrand = NavigationBrain.extractCoreBrandName(cleanShop);
                String normBrand = NavigationBrain.normalizeBrandKey(coreBrand);
                if (normBrand.length() < 2 || NavigationBrain.isGenericBrandWord(normBrand)) {
                    if (!mCurrentShopName.isEmpty()) {
                        cleanShop = NavigationBrain.sanitizeNoPii(mCurrentShopName);
                        coreBrand = NavigationBrain.extractCoreBrandName(cleanShop);
                        normBrand = NavigationBrain.normalizeBrandKey(coreBrand);
                        if (rawDish.isEmpty()) rawDish = rawShop;
                    }
                }
                if (normBrand.length() < 2 || NavigationBrain.isGenericBrandWord(normBrand)) continue;

                NavigationBrain.CapturedDeal d = new NavigationBrain.CapturedDeal();
                d.brand = coreBrand;
                d.fullShopName = cleanShop;
                d.branchKey = NavigationBrain.extractBranchHint(cleanShop);
                d.city = mCurrentCity;
                d.place = NavigationBrain.sanitizeNoPii(mCurrentPlace);
                d.mode = quoteMode;
                d.sourceType = "h5_dom";
                d.capturedAt = System.currentTimeMillis();

                if (dishPrice >= 1.0 && dishPrice <= 1500.0) {
                    d.priceBasis = "dish_actual";
                    d.finalPrice = dishPrice;
                    d.originalPrice = origPrice > dishPrice ? origPrice : 0.0;
                    d.savedAmount = origPrice > dishPrice
                            ? (Math.round((origPrice - dishPrice) * 100.0) / 100.0) : 0.0;
                    d.minOrder = minOrder;
                    d.deliveryFee = delivFee;
                    String cleanDish = NavigationBrain.sanitizeNoPii(rawDish);
                    d.dealTitle = !cleanDish.isEmpty() ? cleanDish : (getTabTitle(mActiveTab) + "内屏实读");
                } else if (minOrder >= 1.0 && minOrder <= 300.0) {
                    d.priceBasis = "store_min_order_floor";
                    d.finalPrice = minOrder;
                    d.minOrder = minOrder;
                    d.deliveryFee = delivFee;
                    d.dealTitle = "起送¥" + fmtNum(minOrder) + (delivFee > 0 ? ("·配¥" + fmtNum(delivFee)) : "·免配");
                } else {
                    continue;
                }
                batch.add(d);
            }

            int saved = QuoteStore.saveDealsBatch(mHost, batch);
            if (saved > 0) {
                setStatusText("✅ 已从 " + getTabTitle(mActiveTab) + " 抓入 " + saved + " 条价格并同步到 bbs 卡片");
                mHost.notifyQuotesUpdatedToJs();
                if (userTriggered) {
                    Toast.makeText(mHost, "✅ 已抓入 " + saved + " 条内屏价格，返回卡片即可横向比价", Toast.LENGTH_SHORT).show();
                }
            } else if (userTriggered) {
                setStatusText("ℹ️ 本屏价格已与缓存一致（或低于已有结账实付优先级）");
            }
        } catch (Exception e) {
            if (userTriggered) {
                setStatusText("⚠️ 本屏解析未命中有效门店卡片");
            }
        }
    }

    private static String normalizeTabKey(String raw) {
        if (raw == null) return TAB_MEITUAN;
        String k = raw.trim().toLowerCase(Locale.US);
        if (k.contains("ele") || k.contains("taobao") || k.contains("闪购") || k.contains("饿了么")) {
            return TAB_ELEME;
        }
        if (k.contains("jd") || k.contains("京东")) {
            return TAB_JD;
        }
        return TAB_MEITUAN;
    }

    private static String mapTabToQuoteMode(String tabKey) {
        if (TAB_ELEME.equals(tabKey)) return "taobao";
        if (TAB_JD.equals(tabKey)) return "jd";
        return "meituan_waimai";
    }

    private static String getTabTitle(String tabKey) {
        if (TAB_ELEME.equals(tabKey)) return "闪购/饿了么H5";
        if (TAB_JD.equals(tabKey)) return "京东秒送H5";
        return "美团外卖H5";
    }

    private static String buildTargetUrl(String tabKey, String query) {
        String q = query != null ? query.trim() : "";
        if (TAB_ELEME.equals(tabKey)) {
            if (!q.isEmpty()) {
                try {
                    return "https://h5.ele.me/search/#/search?keyword=" + URLEncoder.encode(q, "UTF-8");
                } catch (Exception ignored) {}
            }
            return URL_ELEME_HOME;
        }
        if (TAB_JD.equals(tabKey)) {
            if (!q.isEmpty()) {
                try {
                    return "https://daojia.jd.com/html/index.html#search?keyWords=" + URLEncoder.encode(q, "UTF-8");
                } catch (Exception ignored) {}
            }
            return URL_JD_HOME;
        }
        return URL_MEITUAN_HOME;
    }

    private void updateTabStyles() {
        styleTabPill(mTabMeituan, TAB_MEITUAN.equals(mActiveTab), "#F59E0B");
        styleTabPill(mTabEleme, TAB_ELEME.equals(mActiveTab), "#0284C7");
        styleTabPill(mTabJd, TAB_JD.equals(mActiveTab), "#DC2626");
    }

    private void styleTabPill(TextView tv, boolean active, String activeHex) {
        if (tv == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        if (active) {
            bg.setColor(Color.parseColor(activeHex));
            tv.setTextColor(Color.WHITE);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            bg.setColor(Color.parseColor("#1E293B"));
            tv.setTextColor(Color.parseColor("#94A3B8"));
            tv.setTypeface(Typeface.DEFAULT);
        }
        if (Build.VERSION.SDK_INT >= 16) {
            tv.setBackground(bg);
        } else {
            tv.setBackgroundDrawable(bg);
        }
    }

    private TextView createTabPill(String text, View.OnClickListener listener) {
        TextView tv = new TextView(mHost);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setSingleLine(true);
        tv.setOnClickListener(listener);
        return tv;
    }

    private TextView createActionChip(String text, String bgHex, String fgHex, View.OnClickListener listener) {
        TextView tv = new TextView(mHost);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(Color.parseColor(bgHex));
        if (Build.VERSION.SDK_INT >= 16) {
            tv.setBackground(bg);
        } else {
            tv.setBackgroundDrawable(bg);
        }
        tv.setOnClickListener(listener);
        return tv;
    }

    private void setStatusText(final String msg) {
        if (mStatusView != null) {
            mStatusView.setText(msg != null ? msg : "");
        }
    }

    private int dp(int val) {
        return Math.round(val * mHost.getResources().getDisplayMetrics().density);
    }

    private static String fmtNum(double v) {
        if (Math.abs(v - Math.round(v)) < 0.01) {
            return String.valueOf(Math.round(v));
        }
        return String.format(Locale.US, "%.1f", v);
    }
}
