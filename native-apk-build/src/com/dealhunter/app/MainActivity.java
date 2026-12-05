package com.dealhunter.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * bbs v18.0 - 100%真实门店与到店实时套餐比价版 + 本机结账实探回流 + 聚推客抖音团购V2/美团券包/淘宝闪购直连 + 剪贴板零残留自动清理
 * 绝不编造任何虚假套餐、虚假价格、虚假拼好饭/爆品团标签！
 */
public class MainActivity extends Activity {

    private WebView mWebView;
    private H5WorkbenchController mH5Workbench;
    private final ExecutorService mNetExecutor = Executors.newFixedThreadPool(4);
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private static final int REQ_LOCATION = 1001;
    private static final int MAX_HTTP_BYTES = 2 * 1024 * 1024;
    private static final String DOUSHENGSHENG_PKG = "com.ss.android.ugc.lifeservices";
    private static final String JTK_API_BASE = "https://api.jutuike.com";
    private static final long JTK_CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final long JTK_STORE_CACHE_TTL_MS = 3 * 60 * 1000L;
    private volatile boolean mWebPageReady = false;
    private static volatile long sLastReportedOutcomeTs = 0L;
    private static volatile long sLastReportedQuotesRev = 0L;

    // 聚推客官方连锁餐饮在线直点映射（源自聚推客开放平台真实活动列表）
    private static final String[][] JTK_CHAIN_ACTS = new String[][]{
            {"肯德基", "16", "肯德基在线点餐官方优惠"},
            {"KFC", "16", "肯德基在线点餐官方优惠"},
            {"瑞幸", "33", "瑞幸咖啡在线点餐官方优惠"},
            {"库迪", "136", "库迪咖啡在线点餐官方优惠"},
            {"奈雪", "32", "奈雪的茶在线点餐官方优惠"},
            {"星巴克", "34", "星巴克在线点餐官方优惠"},
            {"必胜客", "64", "必胜客在线点餐官方优惠"},
            {"百果园", "31", "百果园水果外送官方优惠"},
            {"喜茶", "37", "喜茶在线点餐官方优惠"},
            {"汉堡王", "46", "汉堡王在线点餐官方优惠"},
            {"华莱士", "96", "华莱士在线点餐官方优惠"}
    };

    // Baidu BD09MC -> BD09 精确多项式系数（与百度官方地图坐标系一致）
    private static final double[] BD_MCBAND = {12890594.86, 8362377.87, 5591021.0, 3481989.83, 1678043.12, 0.0};
    private static final double[][] BD_MC2LL = {
            {1.410526172116255e-8, 0.00000898305509648872, -1.9939833816331, 200.9824383106796, -187.2403703815547, 91.6087516669843, -23.38765649603339, 2.57121317296198, -0.03801003308653, 17337981.2},
            {-7.435856389565537e-9, 0.000008983055097726239, -0.78625201886289, 96.32687599759846, -1.85204757529826, -59.36935905485877, 47.40033549296737, -16.50741931063887, 2.28786674699375, 10260144.86},
            {-3.030883460898826e-8, 0.00000898305509983578, 0.30071316287616, 59.74293618442277, 7.357984074871, -25.38371002664745, 13.45380521110908, -3.29883767235584, 0.32710905363475, 6856817.37},
            {-1.981981304930552e-8, 0.000008983055099779535, 0.03278182852591, 40.31678527705744, 0.65659298677277, -4.44255534477492, 0.85341911805263, 0.12923347998204, -0.04625736007561, 4482777.06},
            {3.09191371068437e-9, 0.000008983055096812155, 0.00006995724062, 23.10934304144901, -0.00023663490511, -0.6321817810242, -0.00663494467273, 0.03430082397953, -0.00466043876332, 2555164.4},
            {2.890871144776878e-9, 0.000008983055095805407, -3.068298e-8, 7.47137025468032, -0.00000353937994, -0.02145144861037, -0.00001234426596, 0.00010322952773, -0.00000323890364, 826088.5}
    };

    // 聚推客实时数据内存缓存（带 epoch 令牌防止清空/换 Key 时在途请求污染新缓存）
    private final Object mJtkLock = new Object();
    private int mJtkCacheEpoch = 0;
    private String mCachedJtkKey = "";
    private long mMtCouponCacheTime = 0L;
    private JSONArray mMtCouponCache = null;
    private long mEleBrandCacheTime = 0L;
    private JSONArray mEleBrandCache = null;
    private String mEleStoreCacheCoordKey = "";
    private long mEleStoreCacheTime = 0L;
    private JSONArray mEleStoreCache = null;
    private String mDyDealCacheKey = "";
    private long mDyDealCacheTime = 0L;
    private JSONArray mDyDealCache = null;
    private volatile long mLastJtkLaunchTime = 0L;

    // 淘宝闪购 /ele/store_list 官方 1.5 级品类代码映射（源自聚推客 /doc/113）
    private static final Map<String, String> ELE_CAT_15_MAP = new HashMap<String, String>();

    // 抖音团购 V2 /douyin/search_product_list 官方二级类目映射（源自聚推客 /doc/125）
    private static final Map<String, String> DOUYIN_CAT_MAP = new HashMap<String, String>();

    private static final Map<String, String> EXACT_CATEGORY_MAP = new HashMap<String, String>();

    static {
        ELE_CAT_15_MAP.put("快餐便当", "10006");
        ELE_CAT_15_MAP.put("汉堡炸鸡", "10015");
        ELE_CAT_15_MAP.put("披萨意面", "10016");
        ELE_CAT_15_MAP.put("西餐牛排", "10016");
        ELE_CAT_15_MAP.put("奶茶果汁", "10004");
        ELE_CAT_15_MAP.put("奶茶店", "10004");
        ELE_CAT_15_MAP.put("咖啡烘焙", "10005");
        ELE_CAT_15_MAP.put("咖啡厅", "10005");
        ELE_CAT_15_MAP.put("面包甜点", "10003");
        ELE_CAT_15_MAP.put("米粉面馆", "10007");
        ELE_CAT_15_MAP.put("粉面馆", "10007");
        ELE_CAT_15_MAP.put("麻辣烫冒菜", "10007");
        ELE_CAT_15_MAP.put("麻辣烫", "10007");
        ELE_CAT_15_MAP.put("烧烤宵夜", "10012");
        ELE_CAT_15_MAP.put("烧烤", "10012");
        ELE_CAT_15_MAP.put("小龙虾海鲜", "10012");
        ELE_CAT_15_MAP.put("小龙虾", "10012");
        ELE_CAT_15_MAP.put("火锅烤鱼", "10013");
        ELE_CAT_15_MAP.put("重庆火锅", "10013");
        ELE_CAT_15_MAP.put("潮汕牛肉火锅", "10013");
        ELE_CAT_15_MAP.put("粥店包子", "10010");
        ELE_CAT_15_MAP.put("粥店", "10010");
        ELE_CAT_15_MAP.put("日韩料理", "10017");
        ELE_CAT_15_MAP.put("日本料理", "10017");
        ELE_CAT_15_MAP.put("川湘菜馆", "10000");
        ELE_CAT_15_MAP.put("粤菜茶点", "10000");
        ELE_CAT_15_MAP.put("茶餐厅", "10000");
        ELE_CAT_15_MAP.put("广式烧腊", "10000");
        ELE_CAT_15_MAP.put("生鲜水果", "90008");
        ELE_CAT_15_MAP.put("轻食沙拉", "10006");

        DOUYIN_CAT_MAP.put("早茶", "1001000");
        DOUYIN_CAT_MAP.put("茶餐厅", "1001000");
        DOUYIN_CAT_MAP.put("大排档", "1001000");
        DOUYIN_CAT_MAP.put("湘菜", "1001000");
        DOUYIN_CAT_MAP.put("川菜", "1001000");
        DOUYIN_CAT_MAP.put("椰子鸡", "1003000");
        DOUYIN_CAT_MAP.put("潮汕牛肉火锅", "1003000");
        DOUYIN_CAT_MAP.put("重庆火锅", "1003000");
        DOUYIN_CAT_MAP.put("火锅", "1003000");
        DOUYIN_CAT_MAP.put("烧烤", "1004000");
        DOUYIN_CAT_MAP.put("小龙虾", "1004000");
        DOUYIN_CAT_MAP.put("烤鱼", "1001000");
        DOUYIN_CAT_MAP.put("烤肉", "1005000");
        DOUYIN_CAT_MAP.put("自助餐", "1009000");
        DOUYIN_CAT_MAP.put("日本料理", "1011000");
        DOUYIN_CAT_MAP.put("日韩料理", "1011000");
        DOUYIN_CAT_MAP.put("西餐牛排", "1012000");
        DOUYIN_CAT_MAP.put("披萨意面", "1012000");
        DOUYIN_CAT_MAP.put("江浙菜", "1001000");
        DOUYIN_CAT_MAP.put("东北菜", "1001000");
        DOUYIN_CAT_MAP.put("面包甜点", "1014000");
        DOUYIN_CAT_MAP.put("奶茶店", "1015000");
        DOUYIN_CAT_MAP.put("咖啡厅", "1015000");
        DOUYIN_CAT_MAP.put("汉堡炸鸡", "1017000");
        DOUYIN_CAT_MAP.put("快餐便当", "1017000");
        DOUYIN_CAT_MAP.put("广式烧腊", "1017000");
        DOUYIN_CAT_MAP.put("粉面馆", "1017000");
        DOUYIN_CAT_MAP.put("麻辣烫", "1017000");
        DOUYIN_CAT_MAP.put("粥店", "1017000");
        DOUYIN_CAT_MAP.put("轻食沙拉", "1012000");
        DOUYIN_CAT_MAP.put("西餐厅", "1012000");
        DOUYIN_CAT_MAP.put("披萨", "1012000");
        DOUYIN_CAT_MAP.put("快餐", "1017000");
        DOUYIN_CAT_MAP.put("奶茶", "1015000");
        DOUYIN_CAT_MAP.put("咖啡", "1015000");
    }

    private static final java.util.regex.Pattern JTK_PRICE_HINT_PATTERN = java.util.regex.Pattern
            .compile("(?<![满减抵省领送值高\\-－\\d.])(\\d+(?:\\.\\d{1,2})?)\\s*元(?:购|抢|买|享|起|秒杀|特惠|拼|入手)");

    static {
        EXACT_CATEGORY_MAP.put("披萨意面", "披萨");
        EXACT_CATEGORY_MAP.put("茶餐厅", "茶餐厅");
        EXACT_CATEGORY_MAP.put("广式烧腊", "广式烧腊");
        EXACT_CATEGORY_MAP.put("快餐便当", "快餐");
        EXACT_CATEGORY_MAP.put("汉堡炸鸡", "汉堡炸鸡");
        EXACT_CATEGORY_MAP.put("奶茶果汁", "奶茶店");
        EXACT_CATEGORY_MAP.put("奶茶店", "奶茶店");
        EXACT_CATEGORY_MAP.put("咖啡烘焙", "咖啡厅");
        EXACT_CATEGORY_MAP.put("咖啡厅", "咖啡厅");
        EXACT_CATEGORY_MAP.put("米粉面馆", "粉面馆");
        EXACT_CATEGORY_MAP.put("粉面馆", "粉面馆");
        EXACT_CATEGORY_MAP.put("麻辣烫冒菜", "麻辣烫");
        EXACT_CATEGORY_MAP.put("麻辣烫", "麻辣烫");
        EXACT_CATEGORY_MAP.put("川湘菜馆", "湘菜");
        EXACT_CATEGORY_MAP.put("粤菜茶点", "早茶");
        EXACT_CATEGORY_MAP.put("烧烤宵夜", "烧烤");
        EXACT_CATEGORY_MAP.put("小龙虾海鲜", "小龙虾");
        EXACT_CATEGORY_MAP.put("粥店包子", "粥店");
        EXACT_CATEGORY_MAP.put("轻食沙拉", "轻食沙拉");
        EXACT_CATEGORY_MAP.put("日韩料理", "日本料理");
        EXACT_CATEGORY_MAP.put("火锅烤鱼", "火锅");
        EXACT_CATEGORY_MAP.put("生鲜水果", "水果店");
        EXACT_CATEGORY_MAP.put("西餐牛排", "西餐厅");
        EXACT_CATEGORY_MAP.put("面包甜点", "面包甜点");
        EXACT_CATEGORY_MAP.put("桌游剧本杀", "剧本杀");
        EXACT_CATEGORY_MAP.put("搏击拳击", "拳击馆");
        EXACT_CATEGORY_MAP.put("SPA水疗", "SPA");
        EXACT_CATEGORY_MAP.put("头疗养生", "头疗");
        EXACT_CATEGORY_MAP.put("美甲美睫", "美甲");
        EXACT_CATEGORY_MAP.put("唱K", "KTV");
    }

    private volatile double mCurrentLat = 0.0;
    private volatile double mCurrentLng = 0.0;
    private volatile String mCurrentProvince = "广东省";
    private volatile String mCurrentCity = "深圳市";
    private volatile String mCurrentDistrict = "龙华区";
    private volatile String mCurrentAddress = "";
    private volatile boolean mHasInitialFix = false;
    private volatile boolean mPendingForceRefresh = false;
    private volatile boolean mLocationPermissionDenied = false;
    private volatile int mLocationSeq = 0;

    private final Runnable mLocationTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            stopLocationUpdates();
            boolean forced = mPendingForceRefresh;
            mPendingForceRefresh = false;
            if (forced) {
                evalJs("window.onNativeLocationFailed && window.onNativeLocationFailed('GPS信号较弱，请在室外重试或手动选择省市区/地点');");
            }
        }
    };

    private final LocationListener mLocationListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location loc) {
            if (loc != null) {
                stopLocationUpdates();
                boolean isUserForced = mPendingForceRefresh;
                mPendingForceRefresh = false;
                mHasInitialFix = true;
                updateCachedLocation(loc, isUserForced);
            }
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {}

        @Override
        public void onProviderEnabled(String provider) {}

        @Override
        public void onProviderDisabled(String provider) {}
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(0xFF0F172A);
        }

        FrameLayout rootFrame = new FrameLayout(this);
        mWebView = new WebView(this);
        rootFrame.addView(mWebView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mH5Workbench = new H5WorkbenchController(this, rootFrame);
        setContentView(rootFrame);

        WebSettings settings = mWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);

        CookieManager.getInstance().setAcceptCookie(true);

        mWebView.setWebViewClient(new WebViewClient() {
            private boolean handleUrl(String url) {
                if (url == null || url.isEmpty()) return false;
                if (url.startsWith("tel:")) {
                    try {
                        Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse(url));
                        dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(dial);
                    } catch (Exception ignored) {}
                    return true;
                }
                if (url.startsWith("imeituan://") || url.startsWith("meituanwaimai://")
                        || url.startsWith("dianping://") || url.startsWith("eleme://")
                        || url.startsWith("taobao://") || url.startsWith("tbopen://")
                        || url.startsWith("alipays://")
                        || url.startsWith("openapp.jdmobile://") || url.startsWith("lifeservices://")
                        || url.startsWith("doushengsheng://") || url.startsWith("snssdk1128://")
                        || url.startsWith("amapuri://") || url.startsWith("androidamap://")) {
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "未检测到对应App，请确认已安装", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    try {
                        Intent ext = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        ext.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(ext);
                    } catch (Exception ignored) {}
                    return true;
                }
                return false;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && request != null && request.getUrl() != null) {
                    return handleUrl(request.getUrl().toString());
                }
                return false;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                mWebPageReady = true;
                if (hasWindowFocus()) {
                    handleForegroundReturnIfFocused();
                }
            }
        });

        mWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                boolean localOrigin = origin == null || origin.isEmpty()
                        || origin.startsWith("file://") || "null".equals(origin);
                callback.invoke(origin, localOrigin, false);
            }
        });

        mWebView.addJavascriptInterface(new NativeBridge(), "AndroidBridge");
        mWebView.loadUrl("file:///android_asset/index.html");

        checkAndRequestLocationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean accOn = DealAccessibilityService.isServiceConnected();
        String accHealth = DealAccessibilityService.getAccessibilityHealth(this);
        evalJs("window.onAccessibilityStatusChanged && window.onAccessibilityStatusChanged(" + accOn + ");");
        evalJs("window.onAccessibilityHealthChanged && window.onAccessibilityHealthChanged(" + JSONObject.quote(accHealth) + ");");
        if (DealAccessibilityService.hasPendingTempClipboard()
                || DealAccessibilityService.hasActiveOrObserveTask()
                || DealAccessibilityService.peekLastOutcome() != null) {
            mMainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && hasWindowFocus()) {
                        handleForegroundReturnIfFocused();
                    }
                }
            }, 220L);
        }
        if (!mHasInitialFix && !mLocationPermissionDenied) {
            startSingleShotLocationRequest(false);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            handleForegroundReturnIfFocused();
        }
    }

    private void handleForegroundReturnIfFocused() {
        if (isFinishing() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && isDestroyed())) {
            return;
        }
        if (!hasWindowFocus()) return;
        boolean accOn = DealAccessibilityService.isServiceConnected();
        String accHealth = DealAccessibilityService.getAccessibilityHealth(this);
        if (mWebPageReady) {
            evalJs("window.onAccessibilityStatusChanged && window.onAccessibilityStatusChanged(" + accOn + ");");
            evalJs("window.onAccessibilityHealthChanged && window.onAccessibilityHealthChanged(" + JSONObject.quote(accHealth) + ");");
        }
        // 原子返场握手：在获焦状态下同步收口活动任务/只读观察、落盘实探价并做权威剪贴板清理核验
        NavigationBrain.NavOutcome outcome = DealAccessibilityService.onHostResumedWithFocus(this);
        if (mWebPageReady && QuoteStore.getRevision() != sLastReportedQuotesRev) {
            notifyQuotesUpdatedToJs();
        }
        if (mWebPageReady && outcome != null && outcome.finishedAt > 0L
                && outcome.finishedAt != sLastReportedOutcomeTs
                && (System.currentTimeMillis() - outcome.finishedAt) <= 120000L) {
            sLastReportedOutcomeTs = outcome.finishedAt;
            String json = serializeNavOutcomeToJson(outcome);
            evalJs("window.onNativeNavCompleted && window.onNativeNavCompleted(" + json + ");");
        }
    }

    public void notifyQuotesUpdatedToJs() {
        sLastReportedQuotesRev = QuoteStore.getRevision();
        String quotesJson = QuoteStore.getQuotesJson(this);
        evalJs("window.onPlatformQuotesUpdated && window.onPlatformQuotesUpdated(" + quotesJson + ");");
    }

    public boolean hasLocationPermissionForWorkbench() {
        return hasLocationPermission();
    }

    public void launchProbeFromWorkbench(final String tabKey, final String keyword, final String shopName) {
        String mode = "meituan_pinhaofan";
        if (H5WorkbenchController.TAB_ELEME.equals(tabKey)) {
            mode = "taobao_baopintuan";
        }
        boolean hasShop = shopName != null && !shopName.trim().isEmpty();
        String intentType = hasShop ? "probe_store" : "probe_category";
        String target = hasShop ? shopName.trim() : (keyword != null && !keyword.trim().isEmpty() ? keyword.trim() : "美食");
        startUltraLowPriceProbeInternal(mode, intentType, target, "", mCurrentAddress, mCurrentAddress);
    }

    public void launchNativeAppFromWorkbench(final String tabKey, final String shopName, final String keyword) {
        String platform = "meituan_waimai";
        if (H5WorkbenchController.TAB_ELEME.equals(tabKey)) {
            platform = "taobao";
        } else if (H5WorkbenchController.TAB_JD.equals(tabKey)) {
            platform = "jd";
        }
        String target = (shopName != null && !shopName.trim().isEmpty())
                ? shopName.trim()
                : (keyword != null && !keyword.trim().isEmpty() ? keyword.trim() : "美食");
        openDeepLinkInternal(platform, target, "", mCurrentAddress, mCurrentAddress, "");
    }

    private String extractCityFromAddress(String addr, String fallbackCity) {
        if (addr != null && !addr.isEmpty()) {
            String cleaned = addr.trim()
                    .replace("[手选]", "")
                    .replaceAll("^[\\u4e00-\\u9fa5]{2,6}(?:省|自治区|特别行政区)", "")
                    .trim();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([\\u4e00-\\u9fa5]{2,5}市)").matcher(cleaned);
            if (m.find()) return m.group(1);
        }
        return fallbackCity != null ? fallbackCity : "";
    }

    private static JSONObject serializeCapturedDeal(NavigationBrain.CapturedDeal deal) {
        return QuoteStore.serializeDeal(deal);
    }

    private static String serializeNavOutcomeToJson(NavigationBrain.NavOutcome out) {
        if (out == null) return "null";
        try {
            int clipState = DealAccessibilityService.getTaskClipStateSnapshot();
            JSONObject o = new JSONObject();
            o.put("mode", out.mode != null ? out.mode : "");
            o.put("brand", out.brand != null ? out.brand : "");
            o.put("fullShopName", out.fullShopName != null ? out.fullShopName : "");
            o.put("shopAddress", out.shopAddress != null ? out.shopAddress : "");
            o.put("place", out.place != null ? out.place : "");
            o.put("dealTitle", out.dealTitle != null ? out.dealTitle : "");
            o.put("finalStage", out.finalStage);
            o.put("resultCode", out.resultCode != null ? out.resultCode : "");
            o.put("summary", out.summary != null ? out.summary : "");
            o.put("isSuccess", out.isSuccess);
            o.put("clipboardUsed", clipState != DealAccessibilityService.CLIP_STATE_NONE);
            o.put("clipboardCleaned", clipState == DealAccessibilityService.CLIP_STATE_CLEANED_BY_BBS);
            o.put("finishedAt", out.finishedAt);
            JSONObject dealObj = serializeCapturedDeal(out.capturedDeal);
            if (dealObj != null) {
                o.put("capturedDeal", dealObj);
            }
            return o.toString();
        } catch (Exception e) {
            return "null";
        }
    }

    public static void saveCapturedDealFromService(Context ctx, NavigationBrain.CapturedDeal deal) {
        QuoteStore.saveDeal(ctx, deal);
    }

    private void safeExecuteNet(Runnable task) {
        if (task == null) return;
        try {
            if (!mNetExecutor.isShutdown()) {
                mNetExecutor.execute(task);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (mH5Workbench != null) {
            mH5Workbench.onTrimMemory(level);
        }
    }

    @Override
    protected void onDestroy() {
        stopLocationUpdates();
        mMainHandler.removeCallbacksAndMessages(null);
        mNetExecutor.shutdownNow();
        if (mH5Workbench != null) {
            mH5Workbench.destroy();
            mH5Workbench = null;
        }
        if (mWebView != null) {
            try {
                mWebView.removeJavascriptInterface("AndroidBridge");
                mWebView.stopLoading();
                mWebView.destroy();
            } catch (Exception ignored) {}
            mWebView = null;
        }
        super.onDestroy();
    }

    private void evalJs(final String js) {
        final String safeJs = js == null ? "" : js.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mWebView == null || isFinishing() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && isDestroyed())) {
                    return;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    mWebView.evaluateJavascript(safeJs, null);
                } else {
                    mWebView.loadUrl("javascript:" + safeJs);
                }
            }
        });
    }

    private boolean hasLocationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void checkAndRequestLocationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !hasLocationPermission()) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOCATION);
            return;
        }
        startSingleShotLocationRequest(false);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION) {
            boolean granted = false;
            if (grantResults != null) {
                for (int r : grantResults) {
                    if (r == PackageManager.PERMISSION_GRANTED) {
                        granted = true;
                        break;
                    }
                }
            }
            mLocationPermissionDenied = !granted;
            if (granted) {
                startSingleShotLocationRequest(true);
            } else {
                evalJs("window.onNativeLocationFailed && window.onNativeLocationFailed('未授予手机定位权限，请手动选择省市区/地点');");
            }
        }
    }

    private void stopLocationUpdates() {
        mMainHandler.removeCallbacks(mLocationTimeoutRunnable);
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                lm.removeUpdates(mLocationListener);
            }
        } catch (Exception ignored) {}
    }

    private void startSingleShotLocationRequest(final boolean forceRefresh) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!hasLocationPermission()) {
                        if (forceRefresh && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            requestPermissions(new String[]{
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                            }, REQ_LOCATION);
                        } else if (forceRefresh) {
                            evalJs("window.onNativeLocationFailed && window.onNativeLocationFailed('未授予手机定位权限，请手动选择地点');");
                        }
                        return;
                    }
                    final LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                    if (lm == null) {
                        if (forceRefresh) {
                            evalJs("window.onNativeLocationFailed && window.onNativeLocationFailed('定位服务不可用，请手动选择地点');");
                        }
                        return;
                    }

                    stopLocationUpdates();
                    mPendingForceRefresh = forceRefresh;

                    String[] providers = new String[]{
                            LocationManager.GPS_PROVIDER,
                            LocationManager.NETWORK_PROVIDER
                    };

                    if (!forceRefresh) {
                        Location bestFresh = null;
                        long now = System.currentTimeMillis();
                        for (String p : providers) {
                            try {
                                if (lm.isProviderEnabled(p)) {
                                    Location last = lm.getLastKnownLocation(p);
                                    if (last != null && (now - last.getTime()) < 10 * 60 * 1000L && last.getAccuracy() <= 250f) {
                                        if (bestFresh == null || last.getAccuracy() < bestFresh.getAccuracy()) {
                                            bestFresh = last;
                                        }
                                    }
                                }
                            } catch (SecurityException ignored) {}
                        }
                        if (bestFresh != null) {
                            mHasInitialFix = true;
                            updateCachedLocation(bestFresh, false);
                            return;
                        }
                    }

                    boolean anyProviderRequested = false;
                    for (String p : providers) {
                        try {
                            if (lm.isProviderEnabled(p)) {
                                lm.requestLocationUpdates(p, 1500L, 0f, mLocationListener, Looper.getMainLooper());
                                anyProviderRequested = true;
                            }
                        } catch (SecurityException ignored) {}
                    }
                    if (anyProviderRequested) {
                        mMainHandler.postDelayed(mLocationTimeoutRunnable, 7500L);
                    } else if (forceRefresh) {
                        mPendingForceRefresh = false;
                        evalJs("window.onNativeLocationFailed && window.onNativeLocationFailed('请先开启手机定位开关，或手动选择省市区/地点');");
                    }
                } catch (Exception ignored) {
                    if (forceRefresh) {
                        evalJs("window.onNativeLocationFailed && window.onNativeLocationFailed('定位初始化失败，请手动选择地点');");
                    }
                }
            }
        });
    }

    /**
     * 标准 WGS-84 (Android GPS) -> GCJ-02（高德/淘宝闪购/美团国内坐标系），消除 300~700m 偏移！
     */
    private static double[] wgs84ToGcj02(double wgsLat, double wgsLng) {
        if (wgsLng < 72.004 || wgsLng > 137.8347 || wgsLat < 0.8293 || wgsLat > 55.8271) {
            return new double[]{wgsLat, wgsLng};
        }
        double a = 6378245.0;
        double ee = 0.00669342162296594323;
        double x = wgsLng - 105.0;
        double y = wgsLat - 35.0;
        double dLat = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x))
                + (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0
                + (20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin(y / 3.0 * Math.PI)) * 2.0 / 3.0
                + (160.0 * Math.sin(y / 12.0 * Math.PI) + 320 * Math.sin(y * Math.PI / 30.0)) * 2.0 / 3.0;
        double dLng = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x))
                + (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0
                + (20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin(x / 3.0 * Math.PI)) * 2.0 / 3.0
                + (150.0 * Math.sin(x / 12.0 * Math.PI) + 300.0 * Math.sin(x / 30.0 * Math.PI)) * 2.0 / 3.0;
        double radLat = wgsLat / 180.0 * Math.PI;
        double magic = Math.sin(radLat);
        magic = 1 - ee * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((a * (1 - ee)) / (magic * sqrtMagic) * Math.PI);
        dLng = (dLng * 180.0) / (a / sqrtMagic * Math.cos(radLat) * Math.PI);
        return new double[]{
                Math.round((wgsLat + dLat) * 1000000.0) / 1000000.0,
                Math.round((wgsLng + dLng) * 1000000.0) / 1000000.0
        };
    }

    /**
     * 精确 GCJ-02 -> WGS-84 逆转换（2步迭代，误差 < 0.5米，供聚推客抖音团购 V2 /douyin/search_product_list 使用）
     */
    private static double[] gcj02ToWgs84(double gcjLat, double gcjLng) {
        if (gcjLng < 72.004 || gcjLng > 137.8347 || gcjLat < 0.8293 || gcjLat > 55.8271) {
            return new double[]{gcjLat, gcjLng};
        }
        double wLat = gcjLat;
        double wLng = gcjLng;
        for (int i = 0; i < 2; i++) {
            double[] tmp = wgs84ToGcj02(wLat, wLng);
            wLat += (gcjLat - tmp[0]);
            wLng += (gcjLng - tmp[1]);
        }
        return new double[]{
                Math.round(wLat * 1000000.0) / 1000000.0,
                Math.round(wLng * 1000000.0) / 1000000.0
        };
    }

    private void updateCachedLocation(final Location loc, final boolean userForced) {
        final double rawLat = loc.getLatitude();
        final double rawLng = loc.getLongitude();
        final double[] gcj = wgs84ToGcj02(rawLat, rawLng);
        final double lat = gcj[0];
        final double lng = gcj[1];
        final int mySeq = ++mLocationSeq;

        safeExecuteNet(new Runnable() {
            @Override
            public void run() {
                String addrStr = "";
                String prov = "";
                String city = "";
                String dist = "";
                String street = "";
                try {
                    Geocoder geocoder = new Geocoder(MainActivity.this, Locale.CHINA);
                    List<Address> list = geocoder.getFromLocation(rawLat, rawLng, 1);
                    if (list != null && !list.isEmpty()) {
                        Address a = list.get(0);
                        if (a.getAdminArea() != null) prov = a.getAdminArea().trim();
                        if (a.getLocality() != null) city = a.getLocality().trim();
                        if (a.getSubLocality() != null) dist = a.getSubLocality().trim();
                        // 直辖市兼容（北京市/上海市/重庆市/天津市在 Android Geocoder 中 locality 常为 null！）
                        if (city.isEmpty() && prov.endsWith("市")) {
                            city = prov;
                        }
                        if (a.getThoroughfare() != null && !a.getThoroughfare().trim().isEmpty()) {
                            street = a.getThoroughfare().trim();
                        } else if (a.getFeatureName() != null && !a.getFeatureName().trim().isEmpty()) {
                            String feat = a.getFeatureName().trim();
                            if (!feat.equals(dist) && !feat.equals(city)) street = feat;
                        }
                        StringBuilder sb = new StringBuilder();
                        if (!city.isEmpty()) sb.append(city);
                        if (!dist.isEmpty() && !dist.equals(city)) sb.append(dist);
                        if (!street.isEmpty() && !street.equals(dist)) sb.append(street);
                        addrStr = sb.toString();
                    }
                } catch (Exception ignored) {}

                if (mySeq != mLocationSeq) return;
                if (prov.isEmpty()) prov = mCurrentProvince;
                if (city.isEmpty()) city = mCurrentCity;
                if (dist.isEmpty()) dist = mCurrentDistrict;
                if (addrStr.isEmpty()) addrStr = city + dist;

                mCurrentLat = lat;
                mCurrentLng = lng;
                mCurrentProvince = prov;
                mCurrentCity = city;
                mCurrentDistrict = dist;
                mCurrentAddress = addrStr;

                try {
                    JSONObject obj = new JSONObject();
                    obj.put("lat", lat);
                    obj.put("lng", lng);
                    obj.put("province", prov);
                    obj.put("city", city);
                    obj.put("district", dist);
                    obj.put("street", street);
                    obj.put("address", addrStr);
                    obj.put("userForced", userForced);
                    evalJs("window.onNativeLocationUpdated && window.onNativeLocationUpdated(" + obj.toString() + ");");
                } catch (Exception ignored) {}
            }
        });
    }

    /**
     * 安全读取 Android JSONObject 字符串字段，彻底杜绝 org.json 把 JSON null 返回成字面量 "null" 的坑！
     */
    private static String safeOptStr(JSONObject obj, String... keys) {
        if (obj == null || keys == null) return "";
        for (String k : keys) {
            if (k == null || !obj.has(k) || obj.isNull(k)) continue;
            String v = obj.optString(k, "").trim();
            if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) {
                return v;
            }
        }
        return "";
    }

    private String readStreamUtf8(InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) != -1) {
                sb.append(buf, 0, n);
                if (sb.length() > MAX_HTTP_BYTES) break;
            }
            return sb.toString();
        } finally {
            if (br != null) {
                try { br.close(); } catch (Exception ignored) {}
            } else {
                try { is.close(); } catch (Exception ignored) {}
            }
        }
    }

    private String httpGetText(String apiUrl, int timeoutMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(apiUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/116.0.0.0 Mobile Safari/537.36");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs + 1000);
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStreamUtf8(is);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            return body;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }
    }

    private String httpPostForm(String apiUrl, Map<String, String> params, int timeoutMs) throws Exception {
        StringBuilder body = new StringBuilder();
        if (params != null) {
            for (Map.Entry<String, String> e : params.entrySet()) {
                if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                if (body.length() > 0) body.append('&');
                body.append(URLEncoder.encode(e.getKey(), "UTF-8"))
                        .append('=')
                        .append(URLEncoder.encode(e.getValue(), "UTF-8"));
            }
        }
        byte[] payload = body.toString().getBytes("UTF-8");
        HttpURLConnection conn = null;
        OutputStream os = null;
        try {
            URL url = new URL(apiUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/116.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setRequestProperty("Content-Length", String.valueOf(payload.length));
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs + 1500);
            os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();
            os = null;
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String resp = readStreamUtf8(is);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            return resp;
        } finally {
            if (os != null) {
                try { os.close(); } catch (Exception ignored) {}
            }
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }
    }

    /**
     * 百度 BD09MC 投影坐标（pcmap 返回的 x/y 原始值）精确转换为 GCJ-02 经纬度（供聚推客/淘宝闪购单店接口使用）
     */
    private double[] bd09mcToGcj02(double xRaw, double yRaw) {
        if (Math.abs(xRaw) < 100000 || Math.abs(yRaw) < 100000) return null;
        double x = Math.abs(xRaw / 100.0);
        double y = Math.abs(yRaw / 100.0);
        double[] c = BD_MC2LL[BD_MC2LL.length - 1];
        for (int i = 0; i < BD_MCBAND.length; i++) {
            if (y >= BD_MCBAND[i]) {
                c = BD_MC2LL[i];
                break;
            }
        }
        double bdLng = c[0] + c[1] * x;
        double cc = Math.abs(y) / c[9];
        double bdLat = c[2] + c[3] * cc + c[4] * cc * cc + c[5] * Math.pow(cc, 3)
                + c[6] * Math.pow(cc, 4) + c[7] * Math.pow(cc, 5) + c[8] * Math.pow(cc, 6);
        if (xRaw < 0) bdLng = -bdLng;
        if (yRaw < 0) bdLat = -bdLat;

        // BD-09 -> GCJ-02
        double tx = bdLng - 0.0065;
        double ty = bdLat - 0.006;
        double z = Math.sqrt(tx * tx + ty * ty) - 0.00002 * Math.sin(ty * Math.PI * 3000.0 / 180.0);
        double theta = Math.atan2(ty, tx) - 0.000003 * Math.cos(tx * Math.PI * 3000.0 / 180.0);
        double gcjLat = Math.round(z * Math.sin(theta) * 1000000.0) / 1000000.0;
        double gcjLng = Math.round(z * Math.cos(theta) * 1000000.0) / 1000000.0;
        if (gcjLat < 1.0 || gcjLat > 55.0 || gcjLng < 70.0 || gcjLng > 140.0) return null;
        return new double[]{gcjLat, gcjLng};
    }

    private void resetJtkCachesLocked(String apikey) {
        if (!apikey.equals(mCachedJtkKey)) {
            mJtkCacheEpoch++;
            mCachedJtkKey = apikey;
            mMtCouponCache = null;
            mMtCouponCacheTime = 0L;
            mEleBrandCache = null;
            mEleBrandCacheTime = 0L;
            mEleStoreCache = null;
            mEleStoreCacheTime = 0L;
            mEleStoreCacheCoordKey = "";
            mDyDealCache = null;
            mDyDealCacheTime = 0L;
            mDyDealCacheKey = "";
        }
    }

    private String normalizeMatchText(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.US)
                .replaceAll("[\\s()（）\\[\\]【】·•\\-_.,，。!！?？:：'\"‘’“”]", "");
    }

    private boolean isGenericCategoryWord(String s) {
        if (s == null || s.length() < 2) return true;
        String[] generics = new String[]{
                "美食", "火锅", "烤肉", "奶茶", "咖啡", "快餐", "茶餐厅", "烧烤", "披萨",
                "湘菜", "川菜", "粤菜", "早茶", "小吃", "炸鸡", "汉堡", "面馆", "粉面",
                "水果", "超市", "便利店", "酒店", "电影", "大排档", "餐厅", "饭店", "小馆",
                "料理", "烧腊", "粥店", "包子", "甜品", "烘焙", "饮品", "小龙虾", "海鲜",
                "正宗", "老字号", "深圳", "广州", "北京", "上海"
        };
        for (String g : generics) {
            if (g.equals(s)) return true;
        }
        return false;
    }

    private boolean isStrictBrandMatch(String coreBrand, String candidateText) {
        String brand = normalizeMatchText(coreBrand);
        String cand = normalizeMatchText(candidateText);
        if (brand.length() < 2 || cand.isEmpty() || isGenericCategoryWord(brand)) return false;
        if (cand.contains(brand)) return true;
        String stripped = brand.replaceAll("(咖啡|茶饮|奶茶|餐厅|炸鸡|汉堡|披萨|餐饮|烧烤|火锅|便利店|超市|水果)$", "");
        if (stripped.length() >= 2 && !isGenericCategoryWord(stripped) && cand.contains(stripped)) {
            return true;
        }
        return false;
    }

    /**
     * 100%诚实价格提取：仅提取明确标明购买价的数字（如“9.9元购/抢/享/秒杀/特惠”），绝不把“满30-5元”“领68元红包”误标成购买价！
     */
    private String extractJtkPriceHint(String text) {
        if (text == null || text.isEmpty()) return "";
        String compact = text.replaceAll("([满减抵省领送值高])\\s+(\\d)", "$1$2");
        java.util.regex.Matcher m = JTK_PRICE_HINT_PATTERN.matcher(compact);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    private static String formatYuan(double v) {
        if (v <= 0.0) return "";
        long cents = Math.round(v * 100.0);
        if (cents % 100 == 0) return String.valueOf(cents / 100);
        if (cents % 10 == 0) return String.format(Locale.US, "%.1f", cents / 100.0);
        return String.format(Locale.US, "%.2f", cents / 100.0);
    }

    private boolean isKnownCategoryBrowseKeyword(String cleanKw, String stdKw) {
        if (cleanKw == null || cleanKw.trim().isEmpty() || "全部".equals(cleanKw) || "美食".equals(cleanKw)) {
            return true;
        }
        if (DOUYIN_CAT_MAP.containsKey(cleanKw) || DOUYIN_CAT_MAP.containsKey(stdKw)) return true;
        if (EXACT_CATEGORY_MAP.containsKey(cleanKw)) return true;
        String[] knownCats = new String[]{
                "KTV", "棋牌室", "台球厅", "网咖", "密室逃脱", "电玩城", "清吧",
                "羽毛球馆", "攀岩馆", "健身房", "游泳馆", "篮球场", "网球场", "乒乓球馆", "瑜伽馆",
                "足疗按摩", "洗浴汗蒸", "采耳", "推拿", "电影院", "理发店", "洗车", "宠物店", "干洗店"
        };
        for (String c : knownCats) {
            if (c.equalsIgnoreCase(cleanKw)) return true;
        }
        return false;
    }

    private JSONArray loadJtkMeituanCouponsCached(String apikey, String[] errOut) {
        long now = System.currentTimeMillis();
        final int epoch;
        synchronized (mJtkLock) {
            resetJtkCachesLocked(apikey);
            epoch = mJtkCacheEpoch;
            if (mMtCouponCache != null && (now - mMtCouponCacheTime) < JTK_CACHE_TTL_MS) {
                return mMtCouponCache;
            }
        }
        JSONArray all = new JSONArray();
        try {
            for (int page = 1; page <= 2; page++) {
                Map<String, String> p = new HashMap<String, String>();
                p.put("apikey", apikey);
                p.put("page", String.valueOf(page));
                p.put("pageSize", "50");
                String resp = httpPostForm(JTK_API_BASE + "/Meituan/coupon_ad_list", p, 6000);
                JSONObject root = new JSONObject(resp);
                if (root.optInt("code", 0) != 1) {
                    if (page == 1 && errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                        errOut[0] = safeOptStr(root, "msg");
                        if (errOut[0].isEmpty()) errOut[0] = "聚推客美团券包接口返回异常";
                    }
                    break;
                }
                JSONObject data = root.optJSONObject("data");
                JSONArray list = data != null ? data.optJSONArray("data") : null;
                if (list == null || list.length() == 0) break;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.optJSONObject(i);
                    if (item != null) all.put(item);
                }
                if (page >= data.optInt("last_page", 1)) break;
            }
            if (all.length() > 0) {
                synchronized (mJtkLock) {
                    if (epoch == mJtkCacheEpoch && apikey.equals(mCachedJtkKey)) {
                        mMtCouponCache = all;
                        mMtCouponCacheTime = System.currentTimeMillis();
                    }
                }
            }
        } catch (Exception e) {
            if (errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                errOut[0] = e.getMessage() != null ? e.getMessage() : "美团券包请求失败";
            }
        }
        return all;
    }

    private JSONArray loadJtkEleBrandCouponsCached(String apikey, String[] errOut) {
        long now = System.currentTimeMillis();
        final int epoch;
        synchronized (mJtkLock) {
            resetJtkCachesLocked(apikey);
            epoch = mJtkCacheEpoch;
            if (mEleBrandCache != null && (now - mEleBrandCacheTime) < JTK_CACHE_TTL_MS) {
                return mEleBrandCache;
            }
        }
        JSONArray all = new JSONArray();
        try {
            Map<String, String> p = new HashMap<String, String>();
            p.put("apikey", apikey);
            String resp = httpPostForm(JTK_API_BASE + "/ele/getEleCouponList", p, 6000);
            JSONObject root = new JSONObject(resp);
            if (root.optInt("code", 0) != 1) {
                if (errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                    errOut[0] = safeOptStr(root, "msg");
                    if (errOut[0].isEmpty()) errOut[0] = "聚推客淘宝闪购品牌活动接口异常";
                }
                return all;
            }
            JSONObject data = root.optJSONObject("data");
            JSONArray list = data != null ? data.optJSONArray("data") : null;
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.optJSONObject(i);
                    if (item != null) all.put(item);
                }
            }
            if (all.length() > 0) {
                synchronized (mJtkLock) {
                    if (epoch == mJtkCacheEpoch && apikey.equals(mCachedJtkKey)) {
                        mEleBrandCache = all;
                        mEleBrandCacheTime = System.currentTimeMillis();
                    }
                }
            }
        } catch (Exception e) {
            if (errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                errOut[0] = e.getMessage() != null ? e.getMessage() : "淘宝闪购品牌活动请求失败";
            }
        }
        return all;
    }

    private JSONArray loadJtkEleNearbyStoresCached(String apikey, String sid, double lat, double lng, String[] errOut) {
        return loadJtkEleNearbyStoresByCat(apikey, sid, lat, lng, "", errOut);
    }

    private JSONArray loadJtkEleNearbyStoresByCat(String apikey, String sid, double lat, double lng, String catCode, String[] errOut) {
        if (lat < 1.0 || lng < 70.0) {
            lat = mCurrentLat > 1.0 ? mCurrentLat : 22.6265;
            lng = mCurrentLng > 70.0 ? mCurrentLng : 114.0395;
        }
        String cleanCat = catCode != null ? catCode.trim() : "";
        String coordKey = String.format(Locale.US, "%.3f,%.3f|%s", lat, lng, cleanCat);
        long now = System.currentTimeMillis();
        final int epoch;
        synchronized (mJtkLock) {
            resetJtkCachesLocked(apikey);
            epoch = mJtkCacheEpoch;
            if (mEleStoreCache != null && coordKey.equals(mEleStoreCacheCoordKey)
                    && (now - mEleStoreCacheTime) < JTK_STORE_CACHE_TTL_MS) {
                return mEleStoreCache;
            }
        }
        JSONArray all = new JSONArray();
        try {
            String sessionId = "";
            for (int page = 1; page <= 2; page++) {
                Map<String, String> p = new HashMap<String, String>();
                p.put("apikey", apikey);
                p.put("longitude", String.format(Locale.US, "%.6f", lng));
                p.put("latitude", String.format(Locale.US, "%.6f", lat));
                p.put("page_size", "20");
                p.put("sid", sid.isEmpty() ? "bbs" : sid);
                if (!cleanCat.isEmpty()) p.put("filter_one_point_five_categories", cleanCat);
                if (!sessionId.isEmpty()) p.put("session_id", sessionId);

                String resp = httpPostForm(JTK_API_BASE + "/ele/store_list", p, 7000);
                JSONObject root = new JSONObject(resp);
                if (root.optInt("code", 0) != 1) {
                    if (page == 1 && errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                        errOut[0] = safeOptStr(root, "msg");
                        if (errOut[0].isEmpty()) errOut[0] = "聚推客淘宝闪购单店接口返回异常";
                    }
                    break;
                }
                JSONObject data = root.optJSONObject("data");
                if (data == null) break;
                sessionId = safeOptStr(data, "session_id");
                JSONObject recs = data.optJSONObject("records");
                JSONArray dtoList = recs != null ? recs.optJSONArray("store_promotion_dto") : null;
                if (dtoList == null || dtoList.length() == 0) break;
                for (int i = 0; i < dtoList.length(); i++) {
                    JSONObject item = dtoList.optJSONObject(i);
                    if (item != null) all.put(item);
                }
                if (sessionId.isEmpty() || dtoList.length() < 15) break;
            }
            if (all.length() > 0) {
                synchronized (mJtkLock) {
                    if (epoch == mJtkCacheEpoch && apikey.equals(mCachedJtkKey)) {
                        mEleStoreCache = all;
                        mEleStoreCacheCoordKey = coordKey;
                        mEleStoreCacheTime = System.currentTimeMillis();
                    }
                }
            }
        } catch (Exception e) {
            if (errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                errOut[0] = e.getMessage() != null ? e.getMessage() : "淘宝闪购附近门店请求失败";
            }
        }
        return all;
    }

    private JSONObject convertJtkUnionAct(String apikey, String sid, String actId) {
        if (apikey == null || apikey.isEmpty() || actId == null || actId.isEmpty()) return null;
        try {
            Map<String, String> p = new HashMap<String, String>();
            p.put("apikey", apikey);
            p.put("sid", (sid == null || sid.isEmpty()) ? "bbs" : sid);
            p.put("act_id", actId);
            String resp = httpPostForm(JTK_API_BASE + "/union/act", p, 6500);
            return new JSONObject(resp);
        } catch (Exception e) {
            return null;
        }
    }

    private JSONObject convertJtkMeituanAct(String apikey, String sid, String couponActId) {
        if (apikey == null || apikey.isEmpty() || couponActId == null || couponActId.isEmpty()) return null;
        try {
            String url = JTK_API_BASE + "/Meituan/act?apikey=" + URLEncoder.encode(apikey, "UTF-8")
                    + "&type=15&sid=" + URLEncoder.encode((sid == null || sid.isEmpty()) ? "bbs" : sid, "UTF-8")
                    + "&actId=" + URLEncoder.encode(couponActId, "UTF-8");
            String resp = httpGetText(url, 6500);
            return new JSONObject(resp);
        } catch (Exception e) {
            return null;
        }
    }

    private JSONObject convertJtkEleBrandAct(String apikey, String sid, String activityId) {
        if (apikey == null || apikey.isEmpty() || activityId == null || activityId.isEmpty()) return null;
        try {
            Map<String, String> p = new HashMap<String, String>();
            p.put("apikey", apikey);
            p.put("sid", (sid == null || sid.isEmpty()) ? "bbs" : sid);
            p.put("activity_id", activityId);
            String resp = httpPostForm(JTK_API_BASE + "/ele/kbact", p, 6500);
            return new JSONObject(resp);
        } catch (Exception e) {
            return null;
        }
    }

    private JSONObject queryJtkEleSingleStore(String apikey, String sid, String shopId) {
        if (apikey == null || apikey.isEmpty() || shopId == null || shopId.isEmpty()) return null;
        try {
            Map<String, String> p = new HashMap<String, String>();
            p.put("apikey", apikey);
            p.put("shop_id", shopId);
            p.put("sid", (sid == null || sid.isEmpty()) ? "bbs" : sid);
            String resp = httpPostForm(JTK_API_BASE + "/ele/store_promotion", p, 6500);
            return new JSONObject(resp);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析聚推客 抖音团购分销商品 V2 (/doc/131) 单条真实团购套餐（100%官方实价、原价、菜品明细与适用门店）
     */
    private JSONObject parseDouyinProductItem(JSONObject prod) {
        if (prod == null) return null;
        try {
            JSONObject soldInfo = prod.optJSONObject("sold_info");
            boolean sellOut = prod.optBoolean("sell_out", false)
                    || (soldInfo != null && soldInfo.optBoolean("sell_out", false));
            if (sellOut) return null;

            String productId = safeOptStr(prod, "id");
            String name = safeOptStr(prod, "name");
            long priceFen = prod.optLong("price", 0L);
            if (productId.isEmpty() || name.isEmpty() || priceFen <= 0L) return null;

            long originFen = prod.optLong("origin_price", 0L);
            double priceYuan = priceFen / 100.0;
            double originYuan = originFen > 0L ? (originFen / 100.0) : 0.0;

            String discountText = "";
            if (originYuan > priceYuan && originYuan > 0.01) {
                long zheTenths = Math.round((priceYuan / originYuan) * 100.0);
                if (zheTenths > 0L && zheTenths < 100L) {
                    discountText = (zheTenths % 10L == 0L)
                            ? ((zheTenths / 10L) + "折")
                            : ((zheTenths / 10.0) + "折");
                }
            }

            int pType = prod.optInt("type", 1);
            String typeLabel = "团购套餐";
            if (pType == 11) typeLabel = "代金券";
            else if (pType == 15) typeLabel = "次卡";
            else if (pType == 5) typeLabel = "门票";
            else if (pType == 4) typeLabel = "酒店民宿";

            String soldCount = safeOptStr(prod, "blurred_sold_count");
            if (soldCount.isEmpty() && soldInfo != null) {
                soldCount = safeOptStr(soldInfo, "blurred_sold_count");
            }
            soldCount = soldCount.replaceFirst("^已售\\s*", "").trim();
            if ("0".equals(soldCount)) soldCount = "";

            JSONObject nearestPoi = prod.optJSONObject("nearest_poi");
            String shopName = safeOptStr(nearestPoi, "name");
            String shopAddr = safeOptStr(nearestPoi, "address");
            int poiCount = prod.optInt("poi_count", 0);

            String catName = "";
            JSONObject c3 = prod.optJSONObject("third_category");
            JSONObject c2 = prod.optJSONObject("second_category");
            JSONObject c1 = prod.optJSONObject("first_category");
            if (c3 != null) catName = safeOptStr(c3, "name");
            if (catName.isEmpty() && c2 != null) catName = safeOptStr(c2, "name");
            if (catName.isEmpty() && c1 != null) catName = safeOptStr(c1, "name");

            StringBuilder tagsSb = new StringBuilder();
            JSONArray saleTags = prod.optJSONArray("sale_tags");
            if (saleTags != null) {
                for (int i = 0; i < Math.min(4, saleTags.length()); i++) {
                    JSONObject tagObj = saleTags.optJSONObject(i);
                    String t = tagObj != null
                            ? safeOptStr(tagObj, "content", "name", "text", "label")
                            : saleTags.optString(i, "").trim();
                    if (!t.isEmpty() && !"null".equalsIgnoreCase(t) && !t.startsWith("{")) {
                        if (tagsSb.length() > 0) tagsSb.append(" · ");
                        tagsSb.append(t);
                    }
                }
            }

            String h5Url = safeOptStr(prod, "dy_h5_url");
            if (h5Url.isEmpty()) {
                JSONObject detailPage = prod.optJSONObject("dy_detail_page");
                h5Url = safeOptStr(detailPage, "h5_url");
            }

            // 提取真实套餐菜品构成明细（兼容 JSONArray 及字符串序列化格式）
            JSONArray menuGroups = new JSONArray();
            StringBuilder dishSummary = new StringBuilder();
            int dishCount = 0;
            JSONArray itemDetail = prod.optJSONArray("product_item_detail");
            if (itemDetail == null) {
                String rawDetailStr = safeOptStr(prod, "product_item_detail");
                if (rawDetailStr.startsWith("[")) {
                    try { itemDetail = new JSONArray(rawDetailStr); } catch (Exception ignored) {}
                }
            }
            if (itemDetail != null) {
                for (int g = 0; g < itemDetail.length(); g++) {
                    JSONObject grp = itemDetail.optJSONObject(g);
                    if (grp == null) continue;
                    String gTitle = safeOptStr(grp, "title");
                    JSONArray itemList = grp.optJSONArray("item_list");
                    if (itemList == null || itemList.length() == 0) continue;
                    JSONArray normItems = new JSONArray();
                    for (int k = 0; k < itemList.length(); k++) {
                        JSONObject it = itemList.optJSONObject(k);
                        if (it == null) continue;
                        String dName = safeOptStr(it, "name");
                        if (dName.isEmpty()) continue;
                        int cnt = Math.max(1, it.optInt("count", 1));
                        String unit = safeOptStr(it, "unit");
                        if (unit.isEmpty()) unit = "份";
                        double dPrice = it.optLong("price", 0L) / 100.0;
                        JSONObject ni = new JSONObject();
                        ni.put("name", dName);
                        ni.put("count", cnt);
                        ni.put("unit", unit);
                        ni.put("price", dPrice);
                        normItems.put(ni);
                        if (dishCount < 4) {
                            if (dishSummary.length() > 0) dishSummary.append("、");
                            dishSummary.append(dName);
                            dishCount++;
                        }
                    }
                    if (normItems.length() > 0) {
                        JSONObject ng = new JSONObject();
                        ng.put("group", gTitle.isEmpty() ? "套餐内容" : gTitle);
                        ng.put("items", normItems);
                        menuGroups.put(ng);
                    }
                }
            }

            JSONObject out = new JSONObject();
            out.put("productId", productId);
            out.put("platform", "douyin");
            out.put("platformName", "抖音团购");
            out.put("title", name);
            out.put("typeLabel", typeLabel);
            out.put("finalPrice", priceYuan);
            out.put("originalPrice", originYuan);
            out.put("discountText", discountText);
            out.put("soldCount", soldCount);
            out.put("shopName", shopName);
            out.put("shopAddress", shopAddr);
            out.put("poiCount", poiCount);
            out.put("categoryName", catName);
            out.put("saleTags", tagsSb.toString());
            out.put("dishSummary", dishSummary.toString());
            out.put("menuGroups", menuGroups);
            out.put("h5Url", h5Url);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private JSONArray queryJtkDouyinProductsRaw(String apikey, double wgsLat, double wgsLng,
                                                String keyword, String categoryId, int distanceMax,
                                                int maxPages, String[] errOut) {
        JSONArray out = new JSONArray();
        try {
            String cursor = "";
            for (int page = 1; page <= maxPages; page++) {
                Map<String, String> p = new HashMap<String, String>();
                p.put("apikey", apikey);
                p.put("longitude", String.format(Locale.US, "%.6f", wgsLng));
                p.put("latitude", String.format(Locale.US, "%.6f", wgsLat));
                p.put("distance_max", String.valueOf(distanceMax));
                p.put("count", "20");
                p.put("sort_by", "1");
                p.put("order_by", "1");
                if (keyword != null && !keyword.trim().isEmpty()) {
                    p.put("key_word", keyword.trim());
                }
                if (categoryId != null && !categoryId.trim().isEmpty()) {
                    p.put("category_id", categoryId.trim());
                }
                if (!cursor.isEmpty()) {
                    p.put("cursor", cursor);
                }

                String resp = httpPostForm(JTK_API_BASE + "/douyin/search_product_list", p, 7000);
                JSONObject root = new JSONObject(resp);
                if (root.optInt("code", 0) != 1) {
                    if (page == 1 && errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                        errOut[0] = safeOptStr(root, "msg");
                        if (errOut[0].isEmpty()) errOut[0] = "聚推客抖音团购接口返回异常";
                    }
                    break;
                }
                JSONObject data = root.optJSONObject("data");
                if (data == null) break;
                JSONArray list = data.optJSONArray("product_list");
                if (list == null || list.length() == 0) break;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject parsed = parseDouyinProductItem(list.optJSONObject(i));
                    if (parsed != null) out.put(parsed);
                }
                boolean hasMore = data.optBoolean("has_more", false);
                cursor = safeOptStr(data, "cursor");
                if (!hasMore || cursor.isEmpty() || "0".equals(cursor)) break;
            }
        } catch (Exception e) {
            if (errOut != null && errOut.length > 0 && errOut[0].isEmpty()) {
                errOut[0] = e.getMessage() != null ? e.getMessage() : "抖音团购套餐请求失败";
            }
        }
        return out;
    }

    private JSONArray loadJtkDouyinDealsCached(String apikey, double gcjLat, double gcjLng,
                                               String keyword, boolean allowBroadFallback, String[] errOut) {
        if (gcjLat < 1.0 || gcjLng < 70.0) {
            gcjLat = mCurrentLat > 1.0 ? mCurrentLat : 22.6265;
            gcjLng = mCurrentLng > 70.0 ? mCurrentLng : 114.0395;
        }
        String cleanKw = keyword != null ? keyword.trim() : "";
        String stdKw = (cleanKw.isEmpty() || "全部".equals(cleanKw)) ? "" : normalizeStandardPoiKeyword(cleanKw);
        String catId = DOUYIN_CAT_MAP.containsKey(cleanKw) ? DOUYIN_CAT_MAP.get(cleanKw)
                : (DOUYIN_CAT_MAP.containsKey(stdKw) ? DOUYIN_CAT_MAP.get(stdKw) : "");
        boolean isCategoryBrowse = allowBroadFallback && isKnownCategoryBrowseKeyword(cleanKw, stdKw);
        String cacheKey = String.format(Locale.US, "%.3f,%.3f|%s|%s|%s", gcjLat, gcjLng, stdKw, catId, isCategoryBrowse ? "B" : "S");
        long now = System.currentTimeMillis();
        final int epoch;
        synchronized (mJtkLock) {
            resetJtkCachesLocked(apikey);
            epoch = mJtkCacheEpoch;
            if (allowBroadFallback && mDyDealCache != null && cacheKey.equals(mDyDealCacheKey)
                    && (now - mDyDealCacheTime) < JTK_STORE_CACHE_TTL_MS) {
                return mDyDealCache;
            }
        }

        double[] wgs = gcj02ToWgs84(gcjLat, gcjLng);
        String queryKw = ("美食".equals(stdKw) && cleanKw.isEmpty()) ? "" : stdKw;
        JSONArray results = queryJtkDouyinProductsRaw(apikey, wgs[0], wgs[1], queryKw, "", 5000, isCategoryBrowse ? 2 : 1, errOut);
        // 严格仅在泛品类浏览（绝不对特定店名如“费大厨”泛化！）且接口无鉴权错误时，补充同品类或附近真实团单，且错误隔离！
        if (isCategoryBrowse && results.length() < 4 && (errOut == null || errOut[0].isEmpty())) {
            String[] fbErr = new String[]{""};
            JSONArray extra = !catId.isEmpty()
                    ? queryJtkDouyinProductsRaw(apikey, wgs[0], wgs[1], "", catId, 8000, 1, fbErr)
                    : (cleanKw.isEmpty() || "全部".equals(cleanKw) || "美食".equals(cleanKw)
                        ? queryJtkDouyinProductsRaw(apikey, wgs[0], wgs[1], "", "", 6000, 1, fbErr)
                        : new JSONArray());
            java.util.Set<String> seenIds = new java.util.HashSet<String>();
            for (int i = 0; i < results.length(); i++) {
                JSONObject o = results.optJSONObject(i);
                if (o != null) seenIds.add(safeOptStr(o, "productId"));
            }
            for (int i = 0; i < extra.length(); i++) {
                JSONObject o = extra.optJSONObject(i);
                if (o == null) continue;
                String pid = safeOptStr(o, "productId");
                if (!pid.isEmpty() && !seenIds.contains(pid)) {
                    seenIds.add(pid);
                    results.put(o);
                }
            }
        }

        if (allowBroadFallback && results.length() > 0) {
            synchronized (mJtkLock) {
                if (epoch == mJtkCacheEpoch && apikey.equals(mCachedJtkKey)) {
                    mDyDealCache = results;
                    mDyDealCacheKey = cacheKey;
                    mDyDealCacheTime = System.currentTimeMillis();
                }
            }
        }
        return results;
    }

    private JSONObject convertJtkDouyinDeal(String apikey, String sid, String productId) {
        if (apikey == null || apikey.isEmpty() || productId == null || productId.isEmpty()) return null;
        try {
            Map<String, String> p = new HashMap<String, String>();
            p.put("apikey", apikey);
            p.put("command", productId.trim());
            p.put("sid", (sid == null || sid.isEmpty()) ? "bbs" : sid);
            String resp = httpPostForm(JTK_API_BASE + "/douyin/command_parse_and_share", p, 6500);
            return new JSONObject(resp);
        } catch (Exception e) {
            return null;
        }
    }

    private String httpGetDomesticBaiduMapJson(String queryWd) throws Exception {
        String apiUrl = "https://map.baidu.com/?newmap=1&reqflag=pcmap&biz=1&from=webmap&da_par=direct&pcevaname=pc4.1&qt=s&da_src=searchBox.button&wd="
                + URLEncoder.encode(queryWd, "UTF-8") + "&c=1&src=0";
        return httpGetText(apiUrl, 6000);
    }

    private String md5Upper(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] bytes = md.digest(input.getBytes("UTF-8"));
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            String h = Integer.toHexString(b & 0xFF);
            if (h.length() == 1) hex.append('0');
            hex.append(h);
        }
        return hex.toString().toUpperCase(Locale.US);
    }

    /**
     * 标准淘宝联盟 TOP 官方签名工具（仅在用户填入自己的淘宝联盟 AppKey + AppSecret 时调用官方公开接口）
     */
    private String buildTaobaoOfficialTopUrl(String appKey, String appSecret, Map<String, String> params) throws Exception {
        params.put("app_key", appKey);
        params.put("format", "json");
        params.put("v", "2.0");
        params.put("sign_method", "md5");
        params.put("timestamp", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));

        String[] keys = params.keySet().toArray(new String[0]);
        Arrays.sort(keys);
        StringBuilder signSrc = new StringBuilder(appSecret);
        StringBuilder query = new StringBuilder();
        for (String k : keys) {
            String v = params.get(k);
            if (v != null && !v.isEmpty()) {
                signSrc.append(k).append(v);
                if (query.length() > 0) query.append('&');
                query.append(URLEncoder.encode(k, "UTF-8")).append('=').append(URLEncoder.encode(v, "UTF-8"));
            }
        }
        signSrc.append(appSecret);
        String sign = md5Upper(signSrc.toString());
        return "https://eco.taobao.com/router/rest?" + query.toString() + "&sign=" + sign;
    }

    private String normalizeStandardPoiKeyword(String rawKw) {
        if (rawKw == null) return "美食";
        String kw = rawKw.trim();
        if (kw.isEmpty()) return "美食";
        if (EXACT_CATEGORY_MAP.containsKey(kw)) {
            return EXACT_CATEGORY_MAP.get(kw);
        }
        return kw;
    }

    private boolean isValidCommercialPoi(JSONObject poi) {
        String name = poi.optString("name", "").trim();
        String stdTag = poi.optString("std_tag", "");
        String diTag = poi.optString("di_tag", "");
        String combinedTag = stdTag + " " + diTag;

        if (name.isEmpty()) return false;
        if (combinedTag.contains("房地产") || combinedTag.contains("内部楼栋")
                || combinedTag.contains("住宅区") || combinedTag.contains("道路")
                || combinedTag.contains("门址") || combinedTag.contains("公交")
                || combinedTag.contains("地铁站") || combinedTag.contains("停车场")
                || combinedTag.contains("出入口") || combinedTag.contains("公司企业")) {
            return false;
        }
        if (name.matches(".*(\\d+栋|\\d+号楼|一巷\\d+号|二区\\d+号楼).*")) {
            return false;
        }
        return true;
    }

    private boolean isAppInstalled(String pkgName) {
        if (pkgName == null || pkgName.isEmpty()) return false;
        try {
            getPackageManager().getPackageInfo(pkgName, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isAllowedLaunchScheme(String scheme) {
        if (scheme == null) return false;
        String s = scheme.toLowerCase(Locale.US);
        return "http".equals(s) || "https".equals(s)
                || "imeituan".equals(s) || "meituanwaimai".equals(s)
                || "dianping".equals(s) || "eleme".equals(s)
                || "taobao".equals(s) || "tbopen".equals(s)
                || "alipays".equals(s) || "openapp.jdmobile".equals(s)
                || "lifeservices".equals(s) || "doushengsheng".equals(s)
                || "snssdk1128".equals(s) || "snssdk2329".equals(s) || "aweme".equals(s)
                || "amapuri".equals(s) || "androidamap".equals(s);
    }

    private boolean tryStartViewUri(String uriStr, String lockPkg) {
        if (uriStr == null) return false;
        String clean = uriStr.trim();
        if (clean.isEmpty() || "null".equalsIgnoreCase(clean)) return false;
        try {
            Uri uri = Uri.parse(clean);
            if (!isAllowedLaunchScheme(uri.getScheme())) {
                return false;
            }
            Intent it = new Intent(Intent.ACTION_VIEW, uri);
            if (lockPkg != null && !lockPkg.isEmpty()) {
                it.setPackage(lockPkg);
            }
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // Android 11+ (targetSdk=33) 下不再用 resolveActivity() 预检，直接 startActivity 捕获异常，彻底修复 https:// 与第三方 Scheme 静默失效！
            startActivity(it);
            return true;
        } catch (Exception ignored) {}
        return false;
    }

    private boolean tryLaunchPackage(String pkgName) {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(pkgName);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(it);
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void copyManualBrandToClipboard(String text) {
        if (text == null || text.isEmpty()) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("bbs_manual_shop", text));
            }
        } catch (Exception ignored) {}
    }

    private void launchDouShengShengStandaloneApp(final String shopName, final String shopAddress,
                                                  final String searchAddress, final String specificPlace, final String dealTitle) {
        String coreBrand = DealAccessibilityService.extractCoreBrandName(shopName);
        String kw = Uri.encode(coreBrand);
        String targetPkg = DOUSHENGSHENG_PKG;
        boolean isInstalled = isAppInstalled(targetPkg);
        boolean accReady = DealAccessibilityService.isServiceConnected();

        if (!isInstalled) {
            Toast.makeText(MainActivity.this, "未检测到【抖省省】独立App，请先安装", Toast.LENGTH_LONG).show();
            return;
        }

        String[] candidateSchemes = new String[]{
                "lifeservices://search?keyword=" + kw,
                "doushengsheng://search?keyword=" + kw,
                "snssdk1128://search?keyword=" + kw + "&source=life_service"
        };
        boolean launched = false;
        for (String scheme : candidateSchemes) {
            if (tryStartViewUri(scheme, targetPkg)) {
                launched = true;
                break;
            }
        }
        if (!launched) {
            launched = tryLaunchPackage(targetPkg);
        }
        if (launched) {
            if (accReady) {
                String activeCity = extractCityFromAddress(searchAddress, mCurrentCity);
                DealAccessibilityService.startFullNavigationTaskWithCity("douyin", shopName, shopAddress, searchAddress, specificPlace, dealTitle, activeCity);
                Toast.makeText(MainActivity.this, "正在【抖省省】内查询「" + coreBrand + "」...", Toast.LENGTH_SHORT).show();
            } else {
                DealAccessibilityService.appendDiagnosticLog("[FALLBACK] ACC_UNBOUND(state="
                        + DealAccessibilityService.getAccessibilityHealth(MainActivity.this)
                        + ") mode=douyin brand=" + coreBrand);
                copyManualBrandToClipboard(coreBrand);
                Toast.makeText(MainActivity.this, "已复制「" + coreBrand + "」，正在打开抖省省...", Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(MainActivity.this, "无法打开抖省省App", Toast.LENGTH_SHORT).show();
        }
    }

    public class NativeBridge {

        @JavascriptInterface
        public boolean isNativeApk() {
            return true;
        }

        @JavascriptInterface
        public boolean isAccessibilityEnabled() {
            return DealAccessibilityService.isServiceConnected();
        }

        @JavascriptInterface
        public String getAccessibilityHealth() {
            return DealAccessibilityService.getAccessibilityHealth(MainActivity.this);
        }

        @JavascriptInterface
        public String getLastNavigationLog() {
            return DealAccessibilityService.getLastNavigationLog();
        }

        @JavascriptInterface
        public String getCapturedPricesJson() {
            return QuoteStore.getQuotesJson(MainActivity.this);
        }

        @JavascriptInterface
        public boolean deleteCapturedPrice(final String recordKey) {
            return QuoteStore.deleteQuote(MainActivity.this, recordKey);
        }

        @JavascriptInterface
        public void openH5Workbench(final String tabKey, final String keyword, final String shopName) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (mH5Workbench != null) {
                        mH5Workbench.open(tabKey, keyword, shopName, mCurrentCity, mCurrentAddress);
                    }
                }
            });
        }

        @JavascriptInterface
        public void closeH5Workbench() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (mH5Workbench != null) {
                        mH5Workbench.close();
                    }
                }
            });
        }

        @JavascriptInterface
        public void startUltraLowPriceProbe(final String mode, final String intentType,
                                            final String keywordOrShop, final String shopAddress,
                                            final String searchAddress, final String specificPlace) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startUltraLowPriceProbeInternal(mode, intentType, keywordOrShop, shopAddress, searchAddress, specificPlace);
                }
            });
        }

        @JavascriptInterface
        public String getLastNavOutcomeJson() {
            NavigationBrain.NavOutcome out = DealAccessibilityService.peekLastOutcome();
            return serializeNavOutcomeToJson(out);
        }

        @JavascriptInterface
        public void copyTextToClipboard(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null && text != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("bbs_log", text));
                            Toast.makeText(MainActivity.this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Exception ignored) {}
                }
            });
        }

        @JavascriptInterface
        public void openAccessibilitySettings() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(intent);
                        Toast.makeText(MainActivity.this,
                                "请在无障碍/已下载的应用中开启【bbs · 跨App专区直达领航】",
                                Toast.LENGTH_LONG).show();
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "请在手机设置-无障碍中开启 bbs 领航服务", Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void forceRefreshGpsLocation() {
            startSingleShotLocationRequest(true);
        }

        @JavascriptInterface
        public void dialPhoneNumber(final String phone) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (phone == null || phone.trim().isEmpty()) return;
                    try {
                        String[] parts = phone.split("[,，;；/\\s]+");
                        String firstNum = "";
                        for (String part : parts) {
                            String p = part != null ? part.trim() : "";
                            if (!p.isEmpty()) {
                                firstNum = p;
                                break;
                            }
                        }
                        if (firstNum.isEmpty()) return;
                        Intent intent = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(firstNum)));
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "无法打开拨号盘", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public String getNativeLocationJson() {
            try {
                JSONObject res = new JSONObject();
                if (mCurrentLat != 0.0 && mCurrentLng != 0.0) {
                    res.put("success", true);
                    res.put("lat", mCurrentLat);
                    res.put("lng", mCurrentLng);
                    res.put("province", mCurrentProvince);
                    res.put("city", mCurrentCity);
                    res.put("district", mCurrentDistrict);
                    res.put("address", mCurrentAddress.isEmpty() ? (mCurrentCity + mCurrentDistrict) : mCurrentAddress);
                } else {
                    res.put("success", false);
                    res.put("lat", 22.6265);
                    res.put("lng", 114.0395);
                    res.put("province", mCurrentProvince);
                    res.put("city", mCurrentCity);
                    res.put("district", mCurrentDistrict);
                    res.put("address", mCurrentAddress.isEmpty() ? "深圳市龙华区" : mCurrentAddress);
                }
                return res.toString();
            } catch (Exception e) {
                return "{\"success\":false,\"province\":\"广东省\",\"city\":\"深圳市\",\"district\":\"龙华区\",\"address\":\"深圳市龙华区\"}";
            }
        }

        @JavascriptInterface
        public void openAmapNavigation(final String shopName, final String shopAddress, final String cityName) {
            openAmapNavigationEx(shopName, shopAddress, cityName, 0.0, 0.0);
        }

        @JavascriptInterface
        public void openAmapNavigationEx(final String shopName, final String shopAddress, final String cityName,
                                         final double destLat, final double destLng) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    String cleanShop = (shopName != null ? shopName : "").trim();
                    String cleanAddr = (shopAddress != null ? shopAddress : "").trim();
                    String cleanCity = (cityName != null ? cityName : mCurrentCity).trim();
                    String targetName = (cleanCity + " " + cleanShop + (cleanAddr.isEmpty() ? "" : (" " + cleanAddr))).trim();

                    // 有门店精确 GCJ-02 经纬度时直达高德路线规划，否则直达高德 POI 搜索（绝不传空 dlat/dlon 导致规划失败！）
                    if (destLat > 1.0 && destLng > 70.0) {
                        String amapScheme = "amapuri://route/plan/?sourceApplication=bbs&dlat=" + destLat
                                + "&dlon=" + destLng
                                + "&dname=" + Uri.encode(cleanShop.isEmpty() ? targetName : cleanShop)
                                + "&dev=0&t=0";
                        if (tryStartViewUri(amapScheme, "com.autonavi.minimap") || tryStartViewUri(amapScheme, null)) {
                            return;
                        }
                    }
                    String fallbackScheme = "androidamap://poi?sourceApplication=bbs&keywords="
                            + Uri.encode(targetName) + "&dev=0";
                    if (tryStartViewUri(fallbackScheme, "com.autonavi.minimap") || tryStartViewUri(fallbackScheme, null)) {
                        return;
                    }
                    String webAmap = "https://uri.amap.com/search?keyword=" + Uri.encode(targetName);
                    if (!tryStartViewUri(webAmap, null)) {
                        Toast.makeText(MainActivity.this, "无法打开高德地图导航", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void searchPlaceByName(final String placeQuery) {
            searchPlaceByNameEx(placeQuery, 0);
        }

        @JavascriptInterface
        public void searchPlaceByNameEx(final String placeQuery, final int reqSeq) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONArray candidates = new JSONArray();
                    String q = placeQuery != null ? placeQuery.trim() : "";
                    if (!q.isEmpty()) {
                        try {
                            String rawJson = httpGetDomesticBaiduMapJson(q);
                            JSONObject root = new JSONObject(rawJson);
                            JSONArray content = root.optJSONArray("content");
                            if (content != null) {
                                int limit = Math.min(10, content.length());
                                for (int i = 0; i < limit; i++) {
                                    JSONObject o = content.optJSONObject(i);
                                    if (o == null) continue;
                                    String name = safeOptStr(o, "name");
                                    String addr = safeOptStr(o, "addr");
                                    String areaName = safeOptStr(o, "area_name");
                                    if (name.isEmpty()) continue;

                                    String fullPlace = areaName.isEmpty() ? name : (areaName + name);
                                    double[] gcj = bd09mcToGcj02(o.optDouble("x", 0), o.optDouble("y", 0));
                                    JSONObject item = new JSONObject();
                                    item.put("name", name);
                                    item.put("address", addr.isEmpty() ? fullPlace : (areaName + " · " + addr));
                                    item.put("fullSearchAnchor", fullPlace);
                                    if (gcj != null) {
                                        item.put("lat", gcj[0]);
                                        item.put("lng", gcj[1]);
                                    }
                                    candidates.put(item);
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onPlaceSearchResults && window.onPlaceSearchResults(" + candidates.toString() + ", " + reqSeq + ");");
                }
            });
        }

        @JavascriptInterface
        public void geocodePlaceCenter(final String placeQuery, final int reqSeq) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        out.put("ok", false);
                        out.put("reqSeq", reqSeq);
                        String q = placeQuery != null ? placeQuery.trim() : "";
                        if (!q.isEmpty()) {
                            String rawJson = httpGetDomesticBaiduMapJson(q);
                            JSONObject root = new JSONObject(rawJson);
                            JSONArray content = root.optJSONArray("content");
                            if (content != null) {
                                for (int i = 0; i < Math.min(5, content.length()); i++) {
                                    JSONObject o = content.optJSONObject(i);
                                    if (o == null) continue;
                                    double[] gcj = bd09mcToGcj02(o.optDouble("x", 0), o.optDouble("y", 0));
                                    if (gcj != null) {
                                        out.put("ok", true);
                                        out.put("lat", gcj[0]);
                                        out.put("lng", gcj[1]);
                                        break;
                                    }
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                    evalJs("window.onPlaceGeocoded && window.onPlaceGeocoded(" + out.toString() + ");");
                }
            });
        }

        /**
         * 100% 真实周边商业门店获取（零虚构评分、零虚构人均、零复制假三平台数据）
         */
        @JavascriptInterface
        public void fetchRealNearbyPoisByAnchor(final String anchorAddress, final String keyword, final int reqSeq) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONArray foundShops = new JSONArray();
                    boolean networkOk = false;
                    try {
                        String cleanAnchor = (anchorAddress != null ? anchorAddress : "")
                                .replace("[手选]", "")
                                .replace("·", "")
                                .trim();
                        if (cleanAnchor.isEmpty() || cleanAnchor.contains("正在")) {
                            cleanAnchor = mCurrentAddress.isEmpty() ? "深圳市龙华区" : mCurrentAddress;
                        }
                        String stdKw = normalizeStandardPoiKeyword(keyword);
                        String fullWd = cleanAnchor + "附近的" + stdKw;

                        String rawJson = httpGetDomesticBaiduMapJson(fullWd);
                        JSONObject root = new JSONObject(rawJson);
                        networkOk = true;
                        JSONArray content = root.optJSONArray("content");

                        if (content != null) {
                            int count = content.length();
                            int validAdded = 0;
                            for (int i = 0; i < count && validAdded < 20; i++) {
                                JSONObject poi = content.optJSONObject(i);
                                if (poi == null || !isValidCommercialPoi(poi)) {
                                    continue;
                                }

                                String rawName = safeOptStr(poi, "name");
                                String realAddr = safeOptStr(poi, "addr");
                                String tel = safeOptStr(poi, "tel");
                                String areaName = safeOptStr(poi, "area_name");
                                String stdTag = safeOptStr(poi, "std_tag");
                                String rawDiTag = safeOptStr(poi, "di_tag");
                                if (rawDiTag.isEmpty()) rawDiTag = stdKw;

                                int dis = poi.optInt("dis", -1);
                                String distTxt = dis > 0
                                        ? (dis >= 1000 ? (Math.round(dis / 100.0) / 10.0 + "km") : (dis + "m"))
                                        : "";

                                String diTag = rawDiTag
                                        .replace("美食 ", "")
                                        .replace("中餐馆 ", "")
                                        .replace("休闲娱乐 ", "")
                                        .trim();

                                double realRating = 0.0;
                                int realPrice = 0;
                                int commentNum = 0;
                                String shopHours = "";
                                String distanceTag = "";
                                JSONArray recDishes = new JSONArray();

                                JSONObject ext = poi.optJSONObject("ext");
                                if (ext != null) {
                                    JSONObject detailInfo = ext.optJSONObject("detail_info");
                                    if (detailInfo != null) {
                                        if (tel.isEmpty()) tel = safeOptStr(detailInfo, "phone");
                                        shopHours = safeOptStr(detailInfo, "shop_hours");
                                        commentNum = detailInfo.optInt("comment_num", 0);

                                        String rStr = safeOptStr(detailInfo, "overall_rating");
                                        if (!rStr.isEmpty()) {
                                            try {
                                                double rVal = Double.parseDouble(rStr);
                                                if (rVal >= 1.0 && rVal <= 5.0) realRating = Math.round(rVal * 10.0) / 10.0;
                                            } catch (Exception ignored) {}
                                        }
                                        String pStr = safeOptStr(detailInfo, "price");
                                        if (!pStr.isEmpty()) {
                                            try {
                                                int pVal = (int) Math.round(Double.parseDouble(pStr));
                                                if (pVal >= 1 && pVal <= 5000) realPrice = pVal;
                                            } catch (Exception ignored) {}
                                        }
                                        JSONObject poiTags = detailInfo.optJSONObject("poi_tags");
                                        if (poiTags != null) {
                                            distanceTag = safeOptStr(poiTags, "distance_tag");
                                            JSONArray attrTags = poiTags.optJSONArray("attr_tag");
                                            if (attrTags != null) {
                                                for (int t = 0; t < attrTags.length() && recDishes.length() < 6; t++) {
                                                    JSONObject tagObj = attrTags.optJSONObject(t);
                                                    if (tagObj == null) continue;
                                                    if (tagObj.optInt("type", 0) == 1 || "dptuijiancai".equals(safeOptStr(tagObj, "from"))) {
                                                        String dName = safeOptStr(tagObj, "name");
                                                        if (!dName.isEmpty()) {
                                                            recDishes.put(dName);
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                validAdded++;
                                double[] gcj = bd09mcToGcj02(poi.optDouble("x", 0), poi.optDouble("y", 0));
                                JSONObject item = new JSONObject();
                                item.put("shopName", rawName);
                                item.put("rawAddress", realAddr);
                                item.put("tel", tel);
                                item.put("shopHours", shopHours);
                                item.put("commentNum", commentNum);
                                item.put("distanceTag", distanceTag);
                                item.put("areaName", areaName);
                                item.put("stdTag", stdTag);
                                item.put("rawDiTag", rawDiTag);
                                item.put("categoryTag", diTag.isEmpty() ? stdKw : diTag);
                                item.put("rating", realRating);
                                item.put("avgPrice", realPrice);
                                item.put("distanceMeters", dis > 0 ? dis : 99999);
                                item.put("distanceText", distTxt);
                                item.put("recommendDishes", recDishes);
                                if (gcj != null) {
                                    item.put("lat", gcj[0]);
                                    item.put("lng", gcj[1]);
                                }
                                foundShops.put(item);
                            }
                        }
                    } catch (Exception ignored) {}

                    evalJs("window.onRealNearbyPoisLoaded && window.onRealNearbyPoisLoaded("
                            + foundShops.toString() + ", " + reqSeq + ", " + networkOk + ");");
                }
            });
        }

        @JavascriptInterface
        public void clearJutuikeCaches() {
            synchronized (mJtkLock) {
                mJtkCacheEpoch++;
                mCachedJtkKey = "";
                mMtCouponCache = null;
                mMtCouponCacheTime = 0L;
                mEleBrandCache = null;
                mEleBrandCacheTime = 0L;
                mEleStoreCache = null;
                mEleStoreCacheTime = 0L;
                mEleStoreCacheCoordKey = "";
                mDyDealCache = null;
                mDyDealCacheTime = 0L;
                mDyDealCacheKey = "";
            }
        }

        /**
         * 一键测试聚推客 apikey 连通性（调用官方 /union/act_category 接口）
         */
        @JavascriptInterface
        public void testJutuikeApiKey(final String apikey) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        String key = apikey != null ? apikey.trim() : "";
                        if (key.isEmpty()) {
                            res.put("ok", false);
                            res.put("msg", "请先粘贴聚推客接口秘钥 apikey");
                        } else {
                            String resp = httpGetText(JTK_API_BASE + "/union/act_category?apikey=" + URLEncoder.encode(key, "UTF-8"), 6500);
                            JSONObject root = new JSONObject(resp);
                            int code = root.optInt("code", 0);
                            String msg = safeOptStr(root, "msg");
                            if (code == 1) {
                                JSONArray dataArr = root.optJSONArray("data");
                                int cnt = dataArr != null ? dataArr.length() : 0;
                                res.put("ok", true);
                                res.put("categoryCount", cnt);
                                res.put("msg", "聚推客接口验证通过（已连通 " + cnt + " 个官方业务大类）");
                            } else {
                                res.put("ok", false);
                                res.put("msg", msg.isEmpty() ? "密钥校验未通过，请核对 apikey" : msg);
                            }
                        }
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("msg", "网络异常：" + (e.getMessage() != null ? e.getMessage() : "连接超时"));
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeTestResult && window.onJutuikeTestResult(" + res.toString() + ");");
                }
            });
        }

        /**
         * 聚推客官方通用活动一键转链并直达（覆盖美团/淘宝闪购/京东外卖/抖音生活服务/连锁餐饮）
         */
        @JavascriptInterface
        public void openJutuikeActivityLink(final String configJson, final int actId, final String title) {
            long now = System.currentTimeMillis();
            if (now - mLastJtkLaunchTime < 900L) return;
            mLastJtkLaunchTime = now;
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    final JSONObject res = new JSONObject();
                    try {
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";
                        res.put("title", title != null ? title : "官方领券活动");
                        res.put("actId", actId);

                        if (apikey.isEmpty()) {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", "请先配置聚推客 apikey");
                            evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            return;
                        }

                        JSONObject root = convertJtkUnionAct(apikey, sid, String.valueOf(actId));
                        if (root == null) {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", "聚推客接口请求超时，请重试");
                            evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            return;
                        }
                        if (root.optInt("code", 0) != 1) {
                            res.put("ok", false);
                            res.put("opened", false);
                            String msg = safeOptStr(root, "msg");
                            res.put("msg", msg.isEmpty() ? "活动转链失败" : msg);
                            evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            return;
                        }
                        JSONObject data = root.optJSONObject("data");
                        final String deeplink = safeOptStr(data, "deeplink");
                        final String tbScheme = safeOptStr(data, "tb_scheme_url");
                        final String h5 = safeOptStr(data, "h5", "short_h5");
                        final String longH5 = safeOptStr(data, "long_h5");
                        final String miniCode = safeOptStr(data, "miniCode", "mini_qrcode", "we_app_qrcode");

                        final String primaryUrl = !deeplink.isEmpty() ? deeplink
                                : (!tbScheme.isEmpty() ? tbScheme
                                : (!h5.isEmpty() ? h5 : longH5));

                        res.put("ok", true);
                        res.put("url", primaryUrl);
                        res.put("h5", !h5.isEmpty() ? h5 : longH5);
                        res.put("miniCode", miniCode);

                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                DealAccessibilityService.cancelNavigationTask();
                                boolean opened = false;
                                if (!primaryUrl.isEmpty()) {
                                    opened = tryStartViewUri(primaryUrl, null);
                                    if (!opened && !h5.isEmpty() && !h5.equals(primaryUrl)) {
                                        opened = tryStartViewUri(h5, null);
                                    }
                                    if (!opened && !longH5.isEmpty() && !longH5.equals(primaryUrl)) {
                                        opened = tryStartViewUri(longH5, null);
                                    }
                                }
                                try { res.put("opened", opened); } catch (Exception ignored) {}
                                evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            }
                        });
                        return;
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", e.getMessage() != null ? e.getMessage() : "转链异常");
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                }
            });
        }

        /**
         * 聚推客官方接口：拉取当前定位附近真实的淘宝闪购单店推广门店列表
         */
        @JavascriptInterface
        public void fetchJutuikeNearbyEleStores(final String configJson, final double lat, final double lng) {
            fetchJutuikeNearbyEleStoresEx(configJson, lat, lng, 0);
        }

        @JavascriptInterface
        public void fetchJutuikeNearbyEleStoresEx(final String configJson, final double lat, final double lng, final int reqSeq) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        res.put("reqSeq", reqSeq);
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";
                        if (apikey.isEmpty()) {
                            res.put("ok", false);
                            res.put("msg", "请先配置聚推客 apikey");
                            res.put("stores", new JSONArray());
                        } else {
                            String[] errOut = new String[]{""};
                            JSONArray rawStores = loadJtkEleNearbyStoresCached(apikey, sid, lat, lng, errOut);
                            JSONArray cleanStores = new JSONArray();
                            for (int i = 0; i < rawStores.length(); i++) {
                                JSONObject st = rawStores.optJSONObject(i);
                                if (st == null) continue;
                                JSONObject item = new JSONObject();
                                item.put("shopId", safeOptStr(st, "shop_id"));
                                item.put("title", safeOptStr(st, "title"));
                                item.put("monthlySales", safeOptStr(st, "indistinct_monthly_sales"));
                                item.put("logo", safeOptStr(st, "shop_logo"));
                                cleanStores.put(item);
                            }
                            res.put("ok", errOut[0].isEmpty());
                            res.put("msg", errOut[0]);
                            res.put("stores", cleanStores);
                        }
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("msg", e.getMessage() != null ? e.getMessage() : "附近淘宝闪购门店加载失败");
                            res.put("stores", new JSONArray());
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeEleStoresLoaded && window.onJutuikeEleStoresLoaded(" + res.toString() + ");");
                }
            });
        }

        /**
         * 聚推客官方接口：实时查询某一家淘宝闪购门店的真实单店叠加券、直达链接与二维码海报
         */
        @JavascriptInterface
        public void fetchJutuikeEleStoreDetail(final String configJson, final String shopId, final String title) {
            fetchJutuikeEleStoreDetailEx(configJson, shopId, title, 0);
        }

        @JavascriptInterface
        public void fetchJutuikeEleStoreDetailEx(final String configJson, final String shopId, final String title, final int reqSeq) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        res.put("reqSeq", reqSeq);
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";
                        res.put("shopId", shopId != null ? shopId : "");
                        res.put("title", title != null ? title : "");

                        if (apikey.isEmpty() || shopId == null || shopId.trim().isEmpty()) {
                            res.put("ok", false);
                            res.put("msg", apikey.isEmpty() ? "请先配置聚推客 apikey" : "缺少门店编号");
                            evalJs("window.onJutuikeEleStoreDetailLoaded && window.onJutuikeEleStoreDetailLoaded(" + res.toString() + ");");
                            return;
                        }

                        JSONObject root = queryJtkEleSingleStore(apikey, sid, shopId.trim());
                        if (root != null && root.optInt("code", 0) == 1) {
                            JSONObject data = root.optJSONObject("data");
                            JSONObject link = data != null ? data.optJSONObject("link") : null;
                            JSONObject coupon = data != null ? data.optJSONObject("overlay_coupon") : null;
                            JSONObject h5Obj = link != null ? link.optJSONObject("h5_promotion") : null;
                            String directUrl = safeOptStr(link, "tb_scheme_url", "ele_scheme_url", "alipay_mini_url", "h5_short_link", "h5_url");
                            if (directUrl.isEmpty()) directUrl = safeOptStr(h5Obj, "tj_h5_url", "h5_url");

                            String storeTitle = safeOptStr(data, "title");
                            res.put("ok", true);
                            res.put("storeTitle", storeTitle.isEmpty() ? (title != null ? title : "") : storeTitle);
                            res.put("monthlySales", safeOptStr(data, "indistinct_monthly_sales"));
                            res.put("couponAmount", safeOptStr(coupon, "amount"));
                            res.put("couponEndTime", safeOptStr(coupon, "end_time"));
                            res.put("miniQrcode", safeOptStr(link, "mini_qrcode", "tb_qr_code"));
                            res.put("poster", safeOptStr(link, "picture"));
                            res.put("wxPath", safeOptStr(link, "wx_path"));
                            res.put("directUrl", directUrl);
                        } else {
                            res.put("ok", false);
                            String msg = safeOptStr(root, "msg");
                            res.put("msg", msg.isEmpty() ? (root != null ? "单店查询失败" : "网络超时") : msg);
                        }
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("msg", e.getMessage() != null ? e.getMessage() : "单店查询异常");
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeEleStoreDetailLoaded && window.onJutuikeEleStoreDetailLoaded(" + res.toString() + ");");
                }
            });
        }

        /**
         * 官方开放联盟接口（原生支持聚推客联盟 / 自定义聚合接口 / 淘宝联盟 TOP）真实抓取引擎
         * 仅展示接口真实返回的在售券/活动/单店叠加券；绝不编造任何虚假套餐！
         */
        @JavascriptInterface
        public void fetchRealDealsFromOfficialApi(final String configJson, final String shopName,
                                                  final String shopAddress, final String mode, final int reqSeq) {
            fetchRealDealsFromOfficialApiEx(configJson, shopName, shopAddress, mode, reqSeq, mCurrentLat, mCurrentLng);
        }

        @JavascriptInterface
        public void fetchRealDealsFromOfficialApiEx(final String configJson, final String shopName,
                                                    final String shopAddress, final String mode, final int reqSeq,
                                                    final double shopLat, final double shopLng) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONArray realDeals = new JSONArray();
                    String errMsg = "";
                    try {
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String jtkApiKey = safeOptStr(cfg, "jutuikeApiKey");
                        String jtkPubId = safeOptStr(cfg, "jutuikePubId");
                        String jtkSid = jtkPubId.isEmpty() ? "bbs" : jtkPubId;
                        String customUrl = safeOptStr(cfg, "customApiUrl");
                        String tbAppKey = safeOptStr(cfg, "taobaoAppKey");
                        String tbAppSecret = safeOptStr(cfg, "taobaoAppSecret");
                        String tbAdzoneId = safeOptStr(cfg, "taobaoAdzoneId");
                        String coreBrand = DealAccessibilityService.extractCoreBrandName(shopName);

                        // 0. 聚推客联盟官方真实接口（个人注册即用）
                        if (!jtkApiKey.isEmpty()) {
                            String[] jtkErr = new String[]{""};

                            // 0.1 美团真实超值券包匹配 + 官方 imeituan:// 直链转链
                            JSONArray mtCoupons = loadJtkMeituanCouponsCached(jtkApiKey, jtkErr);
                            int mtMatched = 0;
                            for (int i = 0; i < mtCoupons.length() && mtMatched < 3; i++) {
                                JSONObject c = mtCoupons.optJSONObject(i);
                                if (c == null) continue;
                                String cTitle = safeOptStr(c, "title");
                                String cShort = safeOptStr(c, "xcx_short_title");
                                String couponId = safeOptStr(c, "coupon_id");
                                if (!isStrictBrandMatch(coreBrand, cTitle + " " + cShort)) continue;

                                String officialUrl = "";
                                String fallbackH5 = "";
                                if (!couponId.isEmpty()) {
                                    JSONObject actResp = convertJtkMeituanAct(jtkApiKey, jtkSid, couponId);
                                    if (actResp != null && actResp.optInt("code", 0) == 1) {
                                        JSONObject dObj = actResp.optJSONObject("data");
                                        if (dObj != null) {
                                            officialUrl = safeOptStr(dObj, "deeplink");
                                            fallbackH5 = safeOptStr(dObj, "short_h5", "h5");
                                            if (officialUrl.isEmpty()) officialUrl = fallbackH5;
                                        }
                                    }
                                }
                                JSONObject d = new JSONObject();
                                d.put("platform", "delivery".equals(mode) ? "meituan_waimai" : "meituan");
                                d.put("title", cTitle.isEmpty() ? cShort : cTitle);
                                String actDate = safeOptStr(c, "activity_date");
                                d.put("brief", "聚推客·美团官方券包" + (actDate.isEmpty() ? "" : (" · 有效期 " + actDate)));
                                String priceHint = extractJtkPriceHint(cTitle);
                                if (!priceHint.isEmpty()) {
                                    try { d.put("finalPrice", Double.parseDouble(priceHint)); } catch (Exception ignored) {}
                                }
                                d.put("officialUrl", officialUrl);
                                d.put("fallbackUrl", fallbackH5);
                                d.put("posterUrl", safeOptStr(c, "poster"));
                                JSONArray specs = new JSONArray();
                                specs.put(new JSONObject().put("k", "数据来源").put("v", "聚推客 · 美团官方超值券包接口（100%实时）"));
                                if (!cShort.isEmpty()) specs.put(new JSONObject().put("k", "券包名称").put("v", cShort));
                                if (!actDate.isEmpty()) specs.put(new JSONObject().put("k", "活动时间").put("v", actDate));
                                d.put("detailSpecs", specs);
                                realDeals.put(d);
                                mtMatched++;
                            }

                            // 0.1.5 到店模式：通过聚推客抖音团购 V2 按店名与门店真实坐标精准查询该店真实在售团购套餐与菜单明细！
                            String[] dyErr = new String[]{""};
                            if (!"delivery".equals(mode)) {
                                double qLat = shopLat > 1.0 ? shopLat : mCurrentLat;
                                double qLng = shopLng > 70.0 ? shopLng : mCurrentLng;
                                JSONArray dyItems = loadJtkDouyinDealsCached(jtkApiKey, qLat, qLng, coreBrand, false, dyErr);
                                int dyAdded = 0;
                                for (int i = 0; i < dyItems.length() && dyAdded < 6; i++) {
                                    JSONObject p = dyItems.optJSONObject(i);
                                    if (p == null) continue;
                                    String pShop = safeOptStr(p, "shopName");
                                    String pTitle = safeOptStr(p, "title");
                                    if (!isStrictBrandMatch(coreBrand, pShop + " " + pTitle)
                                            && !isStrictBrandMatch(DealAccessibilityService.extractCoreBrandName(pShop), shopName)) {
                                        continue;
                                    }
                                    JSONObject d = new JSONObject();
                                    d.put("platform", "douyin");
                                    d.put("platformName", "抖音团购");
                                    d.put("productId", safeOptStr(p, "productId"));
                                    d.put("title", pTitle);
                                    d.put("typeLabel", safeOptStr(p, "typeLabel"));
                                    d.put("finalPrice", p.optDouble("finalPrice", 0));
                                    d.put("originalPrice", p.optDouble("originalPrice", 0));
                                    d.put("discountText", safeOptStr(p, "discountText"));
                                    d.put("soldCount", safeOptStr(p, "soldCount"));
                                    d.put("saleTags", safeOptStr(p, "saleTags"));
                                    d.put("dishSummary", safeOptStr(p, "dishSummary"));
                                    d.put("menuGroups", p.optJSONArray("menuGroups"));
                                    d.put("officialUrl", safeOptStr(p, "h5Url"));
                                    d.put("fallbackUrl", safeOptStr(p, "h5Url"));

                                    StringBuilder briefSb = new StringBuilder();
                                    String disc = safeOptStr(p, "discountText");
                                    String sold = safeOptStr(p, "soldCount");
                                    String tags = safeOptStr(p, "saleTags");
                                    String dishSum = safeOptStr(p, "dishSummary");
                                    if (!disc.isEmpty()) briefSb.append(disc);
                                    if (!sold.isEmpty()) {
                                        if (briefSb.length() > 0) briefSb.append(" · ");
                                        briefSb.append("已售").append(sold);
                                    }
                                    if (!dishSum.isEmpty()) {
                                        if (briefSb.length() > 0) briefSb.append(" · ");
                                        briefSb.append("含").append(dishSum);
                                    } else if (!tags.isEmpty()) {
                                        if (briefSb.length() > 0) briefSb.append(" · ");
                                        briefSb.append(tags);
                                    }
                                    d.put("brief", briefSb.length() > 0 ? briefSb.toString() : "聚推客·抖音团购真实在售套餐");

                                    JSONArray specs = new JSONArray();
                                    specs.put(new JSONObject().put("k", "数据来源").put("v", "聚推客 · 抖音团购V2官方实时接口（100%真实）"));
                                    if (!pShop.isEmpty()) {
                                        int poiCnt = p.optInt("poiCount", 0);
                                        specs.put(new JSONObject().put("k", "适用门店").put("v", pShop + (poiCnt > 1 ? (" 等" + poiCnt + "家通用") : "")));
                                    }
                                    if (!tags.isEmpty()) specs.put(new JSONObject().put("k", "使用保障").put("v", tags));
                                    if (!sold.isEmpty()) specs.put(new JSONObject().put("k", "真实销量").put("v", "已售 " + sold));
                                    JSONArray mg = p.optJSONArray("menuGroups");
                                    if (mg != null) {
                                        for (int g = 0; g < mg.length(); g++) {
                                            JSONObject grp = mg.optJSONObject(g);
                                            if (grp == null) continue;
                                            String gName = safeOptStr(grp, "group");
                                            JSONArray items = grp.optJSONArray("items");
                                            if (items == null) continue;
                                            StringBuilder itemLine = new StringBuilder();
                                            for (int k = 0; k < items.length(); k++) {
                                                JSONObject it = items.optJSONObject(k);
                                                if (it == null) continue;
                                                if (itemLine.length() > 0) itemLine.append("；");
                                                itemLine.append(safeOptStr(it, "name"))
                                                        .append(" ×").append(Math.max(1, it.optInt("count", 1))).append(safeOptStr(it, "unit"));
                                                double ip = it.optDouble("price", 0);
                                                if (ip > 0) itemLine.append("(¥").append(formatYuan(ip)).append(")");
                                            }
                                            if (itemLine.length() > 0) {
                                                specs.put(new JSONObject().put("k", gName.isEmpty() ? "套餐明细" : gName).put("v", itemLine.toString()));
                                            }
                                        }
                                    }
                                    d.put("detailSpecs", specs);
                                    realDeals.put(d);
                                    dyAdded++;
                                }
                            }

                            // 0.2 淘宝闪购真实品牌日活动匹配 + 官方 tbopen:// 直链转链（仅外卖模式）
                            if ("delivery".equals(mode)) {
                                JSONArray eleBrands = loadJtkEleBrandCouponsCached(jtkApiKey, jtkErr);
                                int eleBrandMatched = 0;
                                for (int i = 0; i < eleBrands.length() && eleBrandMatched < 2; i++) {
                                    JSONObject b = eleBrands.optJSONObject(i);
                                    if (b == null) continue;
                                    String bTitle = safeOptStr(b, "title");
                                    String bName = safeOptStr(b, "xcx_short_title");
                                    String cid = safeOptStr(b, "coupon_id");
                                    if (!isStrictBrandMatch(coreBrand, bName + " " + bTitle)) continue;

                                    String tbUrl = "";
                                    String h5Url = "";
                                    String qrUrl = "";
                                    if (!cid.isEmpty()) {
                                        JSONObject kbResp = convertJtkEleBrandAct(jtkApiKey, jtkSid, cid);
                                        if (kbResp != null && kbResp.optInt("code", 0) == 1) {
                                            JSONObject dObj = kbResp.optJSONObject("data");
                                            JSONObject link = dObj != null ? dObj.optJSONObject("link") : null;
                                            if (link != null) {
                                                tbUrl = safeOptStr(link, "tb_scheme_url", "alipay_mini_url");
                                                JSONObject h5Obj = link.optJSONObject("h5_promotion");
                                                h5Url = safeOptStr(h5Obj, "tj_h5_url", "h5_url");
                                                qrUrl = safeOptStr(link, "mini_qrcode", "tb_qr_code");
                                                if (tbUrl.isEmpty()) tbUrl = h5Url;
                                            }
                                        }
                                    }
                                    JSONObject d = new JSONObject();
                                    d.put("platform", "taobao");
                                    d.put("title", bName.isEmpty() ? bTitle : (bName + "：" + bTitle));
                                    String endT = safeOptStr(b, "end_time");
                                    d.put("brief", "聚推客·淘宝闪购官方品牌日" + (endT.isEmpty() ? "" : (" · 截止 " + endT)));
                                    d.put("officialUrl", tbUrl);
                                    d.put("fallbackUrl", h5Url);
                                    d.put("qrImageUrl", qrUrl);
                                    JSONArray specs = new JSONArray();
                                    specs.put(new JSONObject().put("k", "数据来源").put("v", "聚推客 · 淘宝闪购官方品牌活动接口（100%实时）"));
                                    specs.put(new JSONObject().put("k", "活动优惠").put("v", bTitle));
                                    if (!endT.isEmpty()) specs.put(new JSONObject().put("k", "截止时间").put("v", endT));
                                    d.put("detailSpecs", specs);
                                    realDeals.put(d);
                                    eleBrandMatched++;
                                }

                                // 0.3 淘宝闪购附近真实单店匹配 + 单店叠加券实时查询
                                double qLat = shopLat > 1.0 ? shopLat : mCurrentLat;
                                double qLng = shopLng > 70.0 ? shopLng : mCurrentLng;
                                JSONArray eleStores = loadJtkEleNearbyStoresCached(jtkApiKey, jtkSid, qLat, qLng, jtkErr);
                                int eleStoreMatched = 0;
                                for (int i = 0; i < eleStores.length() && eleStoreMatched < 2; i++) {
                                    JSONObject st = eleStores.optJSONObject(i);
                                    if (st == null) continue;
                                    String stTitle = safeOptStr(st, "title");
                                    String stId = safeOptStr(st, "shop_id");
                                    String stBrand = DealAccessibilityService.extractCoreBrandName(stTitle);
                                    if (!isStrictBrandMatch(coreBrand, stTitle) && !isStrictBrandMatch(stBrand, shopName)) {
                                        continue;
                                    }
                                    String sales = safeOptStr(st, "indistinct_monthly_sales");
                                    String couponAmt = "";
                                    String qrUrl = "";
                                    String directUrl = "";
                                    if (!stId.isEmpty()) {
                                        JSONObject detailResp = queryJtkEleSingleStore(jtkApiKey, jtkSid, stId);
                                        if (detailResp != null && detailResp.optInt("code", 0) == 1) {
                                            JSONObject dObj = detailResp.optJSONObject("data");
                                            if (dObj != null) {
                                                if (sales.isEmpty()) sales = safeOptStr(dObj, "indistinct_monthly_sales");
                                                JSONObject ov = dObj.optJSONObject("overlay_coupon");
                                                couponAmt = safeOptStr(ov, "amount");
                                                JSONObject lnk = dObj.optJSONObject("link");
                                                qrUrl = safeOptStr(lnk, "mini_qrcode", "tb_qr_code");
                                                directUrl = safeOptStr(lnk, "tb_scheme_url", "ele_scheme_url", "alipay_mini_url", "h5_short_link");
                                                if (directUrl.isEmpty() && lnk != null) {
                                                    directUrl = safeOptStr(lnk.optJSONObject("h5_promotion"), "tj_h5_url");
                                                }
                                            }
                                        }
                                    }
                                    JSONObject d = new JSONObject();
                                    d.put("platform", "taobao");
                                    d.put("title", stTitle + (!couponAmt.isEmpty() ? (" · 实查单店叠加券 ¥" + couponAmt) : " · 淘宝闪购在营推广店"));
                                    d.put("brief", "聚推客·淘宝闪购实时门店" + (!sales.isEmpty() ? (" · " + sales) : ""));
                                    d.put("officialUrl", directUrl);
                                    d.put("qrImageUrl", qrUrl);
                                    JSONArray specs = new JSONArray();
                                    specs.put(new JSONObject().put("k", "数据来源").put("v", "聚推客 · 淘宝闪购单店查询接口（100%实时）"));
                                    specs.put(new JSONObject().put("k", "真实店名").put("v", stTitle));
                                    if (!sales.isEmpty()) specs.put(new JSONObject().put("k", "实时月售").put("v", sales));
                                    if (!couponAmt.isEmpty()) specs.put(new JSONObject().put("k", "单店叠加券").put("v", "¥" + couponAmt + "（可与吃货红包叠加）"));
                                    d.put("detailSpecs", specs);
                                    realDeals.put(d);
                                    eleStoreMatched++;
                                }
                            }

                            // 0.4 聚推客官方全国连锁餐饮在线点餐直达（独立标明 chain_direct 官方直点，绝不误标美团！）
                            for (String[] chain : JTK_CHAIN_ACTS) {
                                if (normalizeMatchText(shopName).contains(normalizeMatchText(chain[0]))) {
                                    JSONObject actResp = convertJtkUnionAct(jtkApiKey, jtkSid, chain[1]);
                                    if (actResp != null && actResp.optInt("code", 0) == 1) {
                                        JSONObject dObj = actResp.optJSONObject("data");
                                        String h5 = safeOptStr(dObj, "deeplink", "h5", "long_h5");
                                        String miniCode = safeOptStr(dObj, "miniCode", "mini_qrcode");
                                        JSONObject d = new JSONObject();
                                        d.put("platform", "chain_direct");
                                        d.put("platformName", "官方直点");
                                        d.put("title", chain[2]);
                                        d.put("brief", "聚推客·连锁大牌官方在线点餐入口（直接点餐享折扣）");
                                        d.put("officialUrl", h5);
                                        d.put("qrImageUrl", miniCode);
                                        JSONArray specs = new JSONArray();
                                        specs.put(new JSONObject().put("k", "数据来源").put("v", "聚推客 · 连锁餐饮官方直点接口（100%实时）"));
                                        specs.put(new JSONObject().put("k", "适用范围").put("v", chain[0] + " 全国门店在线点餐"));
                                        d.put("detailSpecs", specs);
                                        realDeals.put(d);
                                    }
                                    break;
                                }
                            }

                            if (realDeals.length() == 0) {
                                if (!jtkErr[0].isEmpty()) errMsg = jtkErr[0];
                                else if (!dyErr[0].isEmpty()) errMsg = dyErr[0];
                            }
                        }

                        // 1. 若用户配置了自建/第三方标准聚合比价接口 URL（标准 JSON 数组或 {deals:[...]}）
                        if (!customUrl.isEmpty() && (customUrl.startsWith("http://") || customUrl.startsWith("https://"))) {
                            String sep = customUrl.contains("?") ? "&" : "?";
                            String fullUrl = customUrl + sep
                                    + "shop=" + URLEncoder.encode(coreBrand, "UTF-8")
                                    + "&fullShop=" + URLEncoder.encode(shopName, "UTF-8")
                                    + "&address=" + URLEncoder.encode(shopAddress != null ? shopAddress : "", "UTF-8")
                                    + "&city=" + URLEncoder.encode(mCurrentCity, "UTF-8")
                                    + "&mode=" + URLEncoder.encode(mode, "UTF-8");
                            String resp = httpGetText(fullUrl, 6000);
                            if (resp != null && resp.trim().startsWith("[")) {
                                JSONArray arr = new JSONArray(resp);
                                for (int i = 0; i < arr.length(); i++) {
                                    JSONObject item = arr.optJSONObject(i);
                                    if (item != null) realDeals.put(item);
                                }
                            } else if (resp != null && resp.trim().startsWith("{")) {
                                JSONObject obj = new JSONObject(resp);
                                JSONArray arr = obj.optJSONArray("deals");
                                if (arr != null) {
                                    for (int i = 0; i < arr.length(); i++) {
                                        JSONObject item = arr.optJSONObject(i);
                                        if (item != null) realDeals.put(item);
                                    }
                                }
                            }
                        }

                        // 2. 若用户配置了淘宝联盟 / 淘宝闪购（饿了么）官方 TOP API 凭证，调用官方门店推广查询接口
                        if ("delivery".equals(mode) && !tbAppKey.isEmpty() && !tbAppSecret.isEmpty() && !tbAdzoneId.isEmpty()) {
                            JSONObject qReq = new JSONObject();
                            qReq.put("pid", tbAdzoneId);
                            qReq.put("search_content", coreBrand);
                            qReq.put("longitude", String.valueOf(shopLng > 70.0 ? shopLng : (mCurrentLng > 70.0 ? mCurrentLng : 114.0395)));
                            qReq.put("latitude", String.valueOf(shopLat > 1.0 ? shopLat : (mCurrentLat > 1.0 ? mCurrentLat : 22.6265)));
                            qReq.put("page_size", 5);
                            Map<String, String> params = new HashMap<String, String>();
                            params.put("method", "alibaba.alsc.union.eleme.promotion.storepromotion.query");
                            params.put("query_request", qReq.toString());
                            String topUrl = buildTaobaoOfficialTopUrl(tbAppKey, tbAppSecret, params);
                            String resp = httpGetText(topUrl, 6000);
                            if (resp != null && resp.contains("records")) {
                                JSONObject root = new JSONObject(resp);
                                JSONObject r1 = root.optJSONObject("alibaba_alsc_union_eleme_promotion_storepromotion_query_response");
                                JSONObject data = r1 != null ? r1.optJSONObject("data") : null;
                                JSONArray recs = data != null ? data.optJSONArray("records") : null;
                                if (recs != null) {
                                    for (int i = 0; i < recs.length(); i++) {
                                        JSONObject rec = recs.optJSONObject(i);
                                        if (rec == null) continue;
                                        String title = safeOptStr(rec, "title");
                                        String linkUrl = safeOptStr(rec, "tb_scheme_url", "wx_qrcode_url");
                                        if (!title.isEmpty()) {
                                            JSONObject d = new JSONObject();
                                            d.put("platform", "taobao");
                                            d.put("title", title);
                                            String actInfo = safeOptStr(rec, "activity_info");
                                            d.put("brief", actInfo.isEmpty() ? "淘宝闪购官方在售活动" : actInfo);
                                            d.put("finalPrice", rec.optDouble("discount_price", 0));
                                            d.put("originalPrice", rec.optDouble("origin_price", 0));
                                            d.put("officialUrl", linkUrl);
                                            realDeals.put(d);
                                        }
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        errMsg = e.getMessage() != null ? e.getMessage() : "接口请求异常";
                    }

                    try {
                        JSONObject payload = new JSONObject();
                        payload.put("shopName", shopName);
                        payload.put("deals", realDeals);
                        payload.put("error", errMsg);
                        payload.put("reqSeq", reqSeq);
                        evalJs("window.onRealOfficialDealsLoaded && window.onRealOfficialDealsLoaded(" + payload.toString() + ");");
                    } catch (Exception ignored) {}
                }
            });
        }

        /**
         * v17.0 核心：按当前模式精准拉取聚推客 100% 真实在售真优惠与到店团购套餐池（独立错误隔离 + 抖音团购V2实价菜单！）
         */
        @JavascriptInterface
        public void fetchJutuikeLiveCatalog(final String configJson, final String mode, final String category,
                                            final double lat, final double lng, final int reqSeq) {
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    JSONArray eleStoresOut = new JSONArray();
                    JSONArray mtCouponsOut = new JSONArray();
                    JSONArray eleBrandsOut = new JSONArray();
                    JSONArray dyDealsOut = new JSONArray();
                    String[] mtErr = new String[]{""};
                    String[] eleErr = new String[]{""};
                    String[] dyErr = new String[]{""};
                    try {
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";

                        if (!apikey.isEmpty()) {
                            // 1. 拉取美团全网真实券包列表（5分钟缓存，到店比价 + 外卖自动匹配共用）
                            JSONArray rawMt = loadJtkMeituanCouponsCached(apikey, mtErr);
                            boolean invalidKey = !mtErr[0].isEmpty()
                                    && (mtErr[0].contains("无效") || mtErr[0].toLowerCase(Locale.US).contains("apikey") || mtErr[0].contains("秘钥"));
                            for (int i = 0; i < rawMt.length(); i++) {
                                JSONObject c = rawMt.optJSONObject(i);
                                if (c == null) continue;
                                String title = safeOptStr(c, "title");
                                JSONObject item = new JSONObject();
                                item.put("couponId", safeOptStr(c, "coupon_id"));
                                item.put("title", title);
                                item.put("shortTitle", safeOptStr(c, "xcx_short_title"));
                                item.put("activityDate", safeOptStr(c, "activity_date"));
                                item.put("icon", safeOptStr(c, "icon"));
                                item.put("poster", safeOptStr(c, "poster"));
                                item.put("priceHint", extractJtkPriceHint(title));
                                mtCouponsOut.put(item);
                            }

                            // 2. 到店模式：实时拉取周边真实抖音团购 V2 在售套餐（带真实售价/门市价/完整菜单明细/适用门店）
                            if (!invalidKey && !"delivery".equals(mode)) {
                                dyDealsOut = loadJtkDouyinDealsCached(apikey, lat, lng, category, true, dyErr);
                            }

                            // 3. 仅在外卖模式下请求淘宝闪购品牌日 & 附近推广单店（到店模式零多余网络请求！）
                            if (!invalidKey && "delivery".equals(mode)) {
                                JSONArray rawBrands = loadJtkEleBrandCouponsCached(apikey, eleErr);
                                for (int i = 0; i < rawBrands.length(); i++) {
                                    JSONObject b = rawBrands.optJSONObject(i);
                                    if (b == null) continue;
                                    JSONObject item = new JSONObject();
                                    item.put("couponId", safeOptStr(b, "coupon_id"));
                                    item.put("title", safeOptStr(b, "title"));
                                    item.put("brandName", safeOptStr(b, "xcx_short_title"));
                                    item.put("endTime", safeOptStr(b, "end_time"));
                                    item.put("icon", safeOptStr(b, "icon"));
                                    eleBrandsOut.put(item);
                                }

                                String catCode = (category != null && ELE_CAT_15_MAP.containsKey(category.trim()))
                                        ? ELE_CAT_15_MAP.get(category.trim()) : "";
                                JSONArray rawStores = loadJtkEleNearbyStoresByCat(apikey, sid, lat, lng, catCode, eleErr);
                                if (rawStores.length() < 3 && !catCode.isEmpty()) {
                                    String[] fbEleErr = new String[]{""};
                                    JSONArray moreStores = loadJtkEleNearbyStoresByCat(apikey, sid, lat, lng, "", fbEleErr);
                                    JSONArray merged = new JSONArray();
                                    java.util.Set<String> seenShopIds = new java.util.HashSet<String>();
                                    for (int i = 0; i < rawStores.length(); i++) {
                                        JSONObject st = rawStores.optJSONObject(i);
                                        if (st == null) continue;
                                        String id = safeOptStr(st, "shop_id");
                                        if (!id.isEmpty()) seenShopIds.add(id);
                                        merged.put(st);
                                    }
                                    for (int i = 0; i < moreStores.length(); i++) {
                                        JSONObject st = moreStores.optJSONObject(i);
                                        if (st == null) continue;
                                        String id = safeOptStr(st, "shop_id");
                                        if (id.isEmpty() || !seenShopIds.contains(id)) {
                                            if (!id.isEmpty()) seenShopIds.add(id);
                                            merged.put(st);
                                        }
                                    }
                                    rawStores = merged;
                                }
                                for (int i = 0; i < rawStores.length(); i++) {
                                    JSONObject st = rawStores.optJSONObject(i);
                                    if (st == null) continue;
                                    JSONObject item = new JSONObject();
                                    item.put("shopId", safeOptStr(st, "shop_id"));
                                    item.put("title", safeOptStr(st, "title"));
                                    item.put("monthlySales", safeOptStr(st, "indistinct_monthly_sales"));
                                    item.put("logo", safeOptStr(st, "shop_logo"));
                                    eleStoresOut.put(item);
                                }
                            }
                        }

                        String activeErr = "delivery".equals(mode)
                                ? (!eleErr[0].isEmpty() ? eleErr[0] : (eleStoresOut.length() == 0 ? mtErr[0] : ""))
                                : (dyDealsOut.length() == 0 && mtCouponsOut.length() == 0
                                    ? (!mtErr[0].isEmpty() ? mtErr[0] : dyErr[0]) : "");
                        out.put("ok", activeErr.isEmpty() || eleStoresOut.length() > 0 || mtCouponsOut.length() > 0 || eleBrandsOut.length() > 0 || dyDealsOut.length() > 0);
                        out.put("error", activeErr);
                        out.put("dyError", dyErr[0]);
                        out.put("eleStores", eleStoresOut);
                        out.put("mtCoupons", mtCouponsOut);
                        out.put("eleBrands", eleBrandsOut);
                        out.put("dyDeals", dyDealsOut);
                        out.put("reqSeq", reqSeq);
                    } catch (Exception e) {
                        try {
                            out.put("ok", false);
                            out.put("error", e.getMessage() != null ? e.getMessage() : "聚推客真优惠加载失败");
                            out.put("dyError", dyErr[0]);
                            out.put("eleStores", eleStoresOut);
                            out.put("mtCoupons", mtCouponsOut);
                            out.put("eleBrands", eleBrandsOut);
                            out.put("dyDeals", dyDealsOut);
                            out.put("reqSeq", reqSeq);
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeLiveCatalogLoaded && window.onJutuikeLiveCatalogLoaded(" + out.toString() + ");");
                }
            });
        }

        /**
         * 一键转链聚推客 抖音团购真实套餐 (/doc/128)，直接唤起抖音/抖省省进入该套餐下单页（零剪贴板污染！）
         */
        @JavascriptInterface
        public void openJutuikeDouyinDeal(final String configJson, final String productId,
                                          final String fallbackH5Url, final String title) {
            openJutuikeDouyinDealEx(configJson, productId, fallbackH5Url, title, "", "", "");
        }

        @JavascriptInterface
        public void openJutuikeDouyinDealEx(final String configJson, final String productId,
                                            final String fallbackH5Url, final String title,
                                            final String shopName, final String city, final String place) {
            long now = System.currentTimeMillis();
            if (now - mLastJtkLaunchTime < 900L) return;
            mLastJtkLaunchTime = now;
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    final JSONObject res = new JSONObject();
                    try {
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";
                        res.put("title", title != null ? title : "抖音团购套餐");

                        String dyDeeplink = "";
                        String dyZlink = "";
                        String shareLink = "";
                        String qrUrl = "";
                        String errText = "";

                        if (!apikey.isEmpty() && productId != null && !productId.trim().isEmpty()) {
                            JSONObject root = convertJtkDouyinDeal(apikey, sid, productId.trim());
                            if (root != null && root.optInt("code", 0) == 1) {
                                JSONObject data = root.optJSONObject("data");
                                JSONObject pInfo = data != null ? data.optJSONObject("product_info") : null;
                                JSONObject sInfo = (pInfo != null && pInfo.optJSONObject("share_info") != null)
                                        ? pInfo.optJSONObject("share_info")
                                        : ((data != null && data.optJSONObject("share_info") != null)
                                            ? data.optJSONObject("share_info")
                                            : (pInfo != null ? pInfo : data));
                                dyDeeplink = safeOptStr(sInfo, "dy_deeplink");
                                if (dyDeeplink.isEmpty()) dyDeeplink = safeOptStr(data, "dy_deeplink");
                                dyZlink = safeOptStr(sInfo, "dy_zlink");
                                if (dyZlink.isEmpty()) dyZlink = safeOptStr(data, "dy_zlink");
                                shareLink = safeOptStr(sInfo, "share_link");
                                if (shareLink.isEmpty()) shareLink = safeOptStr(data, "share_link", "h5_url");
                                JSONObject qrObj = sInfo != null ? sInfo.optJSONObject("qr_code") : null;
                                if (qrObj == null && data != null) qrObj = data.optJSONObject("qr_code");
                                if (qrObj != null) {
                                    qrUrl = safeOptStr(qrObj, "url", "qr_url", "image_url");
                                } else {
                                    qrUrl = safeOptStr(sInfo, "qr_code", "qr_code_url");
                                    if (qrUrl.isEmpty()) qrUrl = safeOptStr(data, "qr_code", "qr_code_url");
                                }
                                if (qrUrl.startsWith("{")) qrUrl = "";
                            } else if (root != null) {
                                errText = safeOptStr(root, "msg");
                            }
                        }

                        final String fDeeplink = dyDeeplink;
                        final String fZlink = dyZlink;
                        final String fShare = shareLink;
                        final String fFallback = fallbackH5Url != null ? fallbackH5Url.trim() : "";
                        final String fPrimary = !fDeeplink.isEmpty() ? fDeeplink
                                : (!fZlink.isEmpty() ? fZlink : (!fShare.isEmpty() ? fShare : fFallback));

                        if (fPrimary.isEmpty() && qrUrl.isEmpty()) {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", !errText.isEmpty() ? errText : "该抖音团单暂未返回直达链接");
                            evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            return;
                        }

                        res.put("ok", true);
                        res.put("url", fPrimary);
                        res.put("miniCode", qrUrl);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                DealAccessibilityService.cancelNavigationTask();
                                boolean opened = false;
                                if (!fDeeplink.isEmpty()) {
                                    opened = (isAppInstalled("com.ss.android.ugc.aweme") && tryStartViewUri(fDeeplink, "com.ss.android.ugc.aweme"))
                                            || (isAppInstalled("com.ss.android.ugc.aweme.lite") && tryStartViewUri(fDeeplink, "com.ss.android.ugc.aweme.lite"))
                                            || tryStartViewUri(fDeeplink, null);
                                    if (!opened && isAppInstalled(DOUSHENGSHENG_PKG) && fDeeplink.startsWith("snssdk1128://")) {
                                        String suffix = fDeeplink.substring("snssdk1128://".length());
                                        opened = tryStartViewUri("lifeservices://" + suffix, DOUSHENGSHENG_PKG)
                                                || tryStartViewUri("doushengsheng://" + suffix, DOUSHENGSHENG_PKG)
                                                || tryStartViewUri(fDeeplink, DOUSHENGSHENG_PKG);
                                    }
                                }
                                if (!opened && !fZlink.isEmpty()) opened = tryStartViewUri(fZlink, null);
                                if (!opened && !fShare.isEmpty()) opened = tryStartViewUri(fShare, null);
                                if (!opened && !fFallback.isEmpty()) opened = tryStartViewUri(fFallback, null);
                                String cleanShop = shopName != null ? shopName.trim() : "";
                                if (opened && DealAccessibilityService.isServiceConnected() && !cleanShop.isEmpty()) {
                                    String activeCity = (city != null && !city.trim().isEmpty()) ? city.trim() : mCurrentCity;
                                    String cleanPlace = place != null ? place.trim() : "";
                                    String cleanTitle = title != null ? title.trim() : "";
                                    DealAccessibilityService.startPassiveObserveOnly("douyin", cleanShop, "", cleanPlace, activeCity, cleanTitle);
                                }
                                try { res.put("opened", opened); } catch (Exception ignored) {}
                                evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            }
                        });
                        return;
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", e.getMessage() != null ? e.getMessage() : "抖音团购转链异常");
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                }
            });
        }

        /**
         * 一键转链美团官方超值券包，直接通过 imeituan:// 唤起美团 App 购券付款页！
         */
        @JavascriptInterface
        public void openJutuikeMeituanCoupon(final String configJson, final String couponId, final String title) {
            openJutuikeMeituanCouponEx(configJson, couponId, title, "", "", "");
        }

        @JavascriptInterface
        public void openJutuikeMeituanCouponEx(final String configJson, final String couponId, final String title,
                                               final String shopName, final String city, final String place) {
            long now = System.currentTimeMillis();
            if (now - mLastJtkLaunchTime < 900L) return;
            mLastJtkLaunchTime = now;
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    final JSONObject res = new JSONObject();
                    try {
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";
                        res.put("title", title != null ? title : "美团超值券包");

                        if (apikey.isEmpty() || couponId == null || couponId.trim().isEmpty()) {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", apikey.isEmpty() ? "请先配置聚推客 apikey" : "缺少美团券包编号");
                            evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            return;
                        }

                        JSONObject root = convertJtkMeituanAct(apikey, sid, couponId.trim());
                        if (root != null && root.optInt("code", 0) == 1) {
                            JSONObject data = root.optJSONObject("data");
                            final String deeplink = safeOptStr(data, "deeplink");
                            final String shortH5 = safeOptStr(data, "short_h5");
                            final String h5 = safeOptStr(data, "h5");
                            final String miniCode = safeOptStr(data, "miniCode", "mini_qrcode", "we_app_qrcode");
                            final String primary = !deeplink.isEmpty() ? deeplink : (!shortH5.isEmpty() ? shortH5 : h5);
                            res.put("ok", true);
                            res.put("url", primary);
                            res.put("miniCode", miniCode);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    DealAccessibilityService.cancelNavigationTask();
                                    boolean opened = !deeplink.isEmpty() && tryStartViewUri(deeplink, "com.sankuai.meituan");
                                    if (!opened && !deeplink.isEmpty()) opened = tryStartViewUri(deeplink, null);
                                    if (!opened && !shortH5.isEmpty()) opened = tryStartViewUri(shortH5, null);
                                    if (!opened && !h5.isEmpty()) opened = tryStartViewUri(h5, null);
                                    String cleanShop = shopName != null ? shopName.trim() : "";
                                    if (opened && DealAccessibilityService.isServiceConnected() && !cleanShop.isEmpty()) {
                                        String activeCity = (city != null && !city.trim().isEmpty()) ? city.trim() : mCurrentCity;
                                        String cleanPlace = place != null ? place.trim() : "";
                                        String cleanTitle = title != null ? title.trim() : "";
                                        DealAccessibilityService.startPassiveObserveOnly("meituan", cleanShop, "", cleanPlace, activeCity, cleanTitle);
                                    }
                                    try { res.put("opened", opened); } catch (Exception ignored) {}
                                    evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                                }
                            });
                            return;
                        } else {
                            res.put("ok", false);
                            res.put("opened", false);
                            String msg = safeOptStr(root, "msg");
                            res.put("msg", msg.isEmpty() ? (root != null ? "美团券包转链失败" : "网络超时") : msg);
                        }
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", e.getMessage() != null ? e.getMessage() : "美团券包转链异常");
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                }
            });
        }

        /**
         * 一键转链淘宝闪购品牌日满减活动，直接通过 tbopen:// 唤起淘宝下单页！
         */
        @JavascriptInterface
        public void openJutuikeEleBrandActivity(final String configJson, final String activityId, final String title) {
            long now = System.currentTimeMillis();
            if (now - mLastJtkLaunchTime < 900L) return;
            mLastJtkLaunchTime = now;
            safeExecuteNet(new Runnable() {
                @Override
                public void run() {
                    final JSONObject res = new JSONObject();
                    try {
                        JSONObject cfg = new JSONObject(configJson != null ? configJson : "{}");
                        String apikey = safeOptStr(cfg, "jutuikeApiKey");
                        String sid = safeOptStr(cfg, "jutuikePubId");
                        if (sid.isEmpty()) sid = "bbs";
                        res.put("title", title != null ? title : "淘宝闪购品牌日");

                        if (apikey.isEmpty() || activityId == null || activityId.trim().isEmpty()) {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", apikey.isEmpty() ? "请先配置聚推客 apikey" : "缺少活动编号");
                            evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                            return;
                        }

                        JSONObject root = convertJtkEleBrandAct(apikey, sid, activityId.trim());
                        if (root != null && root.optInt("code", 0) == 1) {
                            JSONObject data = root.optJSONObject("data");
                            JSONObject link = data != null ? data.optJSONObject("link") : null;
                            final String tbScheme = safeOptStr(link, "tb_scheme_url");
                            final String alipayUrl = safeOptStr(link, "alipay_mini_url");
                            JSONObject h5Obj = link != null ? link.optJSONObject("h5_promotion") : null;
                            final String h5Url = safeOptStr(h5Obj, "tj_h5_url", "h5_url");
                            final String miniQr = safeOptStr(link, "mini_qrcode", "tb_qr_code");
                            final String primary = !tbScheme.isEmpty() ? tbScheme : (!alipayUrl.isEmpty() ? alipayUrl : h5Url);

                            res.put("ok", true);
                            res.put("url", primary);
                            res.put("miniCode", miniQr);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    DealAccessibilityService.cancelNavigationTask();
                                    boolean opened = false;
                                    if (!primary.isEmpty()) {
                                        opened = !tbScheme.isEmpty() && tryStartViewUri(tbScheme, "com.taobao.taobao");
                                        if (!opened && !tbScheme.isEmpty()) opened = tryStartViewUri(tbScheme, null);
                                        if (!opened && !alipayUrl.isEmpty()) opened = tryStartViewUri(alipayUrl, null);
                                        if (!opened && !h5Url.isEmpty()) opened = tryStartViewUri(h5Url, null);
                                    }
                                    try { res.put("opened", opened); } catch (Exception ignored) {}
                                    evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                                }
                            });
                            return;
                        } else {
                            res.put("ok", false);
                            res.put("opened", false);
                            String msg = safeOptStr(root, "msg");
                            res.put("msg", msg.isEmpty() ? (root != null ? "品牌日转链失败" : "网络超时") : msg);
                        }
                    } catch (Exception e) {
                        try {
                            res.put("ok", false);
                            res.put("opened", false);
                            res.put("msg", e.getMessage() != null ? e.getMessage() : "品牌日转链异常");
                        } catch (Exception ignored) {}
                    }
                    evalJs("window.onJutuikeActivityLinkResult && window.onJutuikeActivityLinkResult(" + res.toString() + ");");
                }
            });
        }

        /**
         * 直接打开官方接口返回的直达商品/门店链接（主链接失败自动回退官方 H5 短链，并完整保留手动预设地址！）
         */
        @JavascriptInterface
        public void openOfficialDeepLinkUrl(final String officialUrl, final String fallbackPlatform, final String shopName) {
            openOfficialDeepLinkUrlFull(officialUrl, "", fallbackPlatform, shopName, "", mCurrentAddress, "", "");
        }

        @JavascriptInterface
        public void openOfficialDeepLinkUrlEx(final String officialUrl, final String fallbackH5Url,
                                              final String fallbackPlatform, final String shopName) {
            openOfficialDeepLinkUrlFull(officialUrl, fallbackH5Url, fallbackPlatform, shopName, "", mCurrentAddress, "", "");
        }

        @JavascriptInterface
        public void openOfficialDeepLinkUrlFull(final String officialUrl, final String fallbackH5Url,
                                                final String fallbackPlatform, final String shopName,
                                                final String shopAddress, final String searchAddress,
                                                final String specificPlace, final String dealTitle) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    DealAccessibilityService.cancelNavigationTask();
                    boolean openedDirect = false;
                    if (officialUrl != null && !officialUrl.trim().isEmpty()) {
                        openedDirect = tryStartViewUri(officialUrl.trim(), null);
                    }
                    if (!openedDirect && fallbackH5Url != null && !fallbackH5Url.trim().isEmpty()) {
                        openedDirect = tryStartViewUri(fallbackH5Url.trim(), null);
                    }
                    if (openedDirect) {
                        if (DealAccessibilityService.isServiceConnected()
                                && fallbackPlatform != null && !"chain_direct".equals(fallbackPlatform)
                                && shopName != null && !shopName.trim().isEmpty()) {
                            String activeCity = extractCityFromAddress(searchAddress, mCurrentCity);
                            DealAccessibilityService.startPassiveObserveOnly(
                                    fallbackPlatform, shopName.trim(),
                                    shopAddress != null ? shopAddress.trim() : "",
                                    specificPlace != null ? specificPlace.trim() : "",
                                    activeCity,
                                    dealTitle != null ? dealTitle.trim() : "");
                        }
                        return;
                    }
                    if (fallbackPlatform != null && !"chain_direct".equals(fallbackPlatform)) {
                        openDeepLinkWithPlace(fallbackPlatform, shopName, shopAddress, searchAddress, specificPlace, dealTitle);
                    } else {
                        Toast.makeText(MainActivity.this, "无法直接打开该官方链接，请尝试扫码领取", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void openDeepLink(final String platform, final String shopName) {
            openDeepLinkWithPlace(platform, shopName, "", mCurrentAddress, "", "");
        }

        @JavascriptInterface
        public void openDeepLinkEx(final String platform, final String shopName,
                                   final String shopAddress, final String searchAddress, final String dealTitle) {
            openDeepLinkWithPlace(platform, shopName, shopAddress, searchAddress, "", dealTitle);
        }

        @JavascriptInterface
        public void openDeepLinkWithPlace(final String platform, final String shopName,
                                          final String shopAddress, final String searchAddress,
                                          final String specificPlace, final String dealTitle) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openDeepLinkInternal(platform, shopName, shopAddress, searchAddress, specificPlace, dealTitle);
                }
            });
        }
    }

    private void startUltraLowPriceProbeInternal(String mode, String intentType, String keywordOrShop,
                                                 String shopAddress, String searchAddress, String specificPlace) {
        String safeMode = (mode != null && !mode.trim().isEmpty()) ? mode.trim() : "meituan_pinhaofan";
        String rawTarget = (keywordOrShop != null && !keywordOrShop.trim().isEmpty()) ? keywordOrShop.trim() : "美食";
        String coreBrand = DealAccessibilityService.extractCoreBrandName(rawTarget);
        String cleanShopAddr = (shopAddress != null ? shopAddress : "").trim();
        String cleanSearchAddr = (searchAddress != null && !searchAddress.trim().isEmpty())
                ? searchAddress.trim() : mCurrentAddress;
        String cleanSpecific = (specificPlace != null ? specificPlace : "").trim();
        String activeCity = extractCityFromAddress(cleanSearchAddr, mCurrentCity);
        int taskIntent = "probe_category".equalsIgnoreCase(intentType)
                ? NavigationBrain.INTENT_PROBE_CATEGORY
                : NavigationBrain.INTENT_PROBE_STORE;

        boolean accReady = DealAccessibilityService.isServiceConnected();
        String accHealth = DealAccessibilityService.getAccessibilityHealth(this);
        if (!accReady) {
            DealAccessibilityService.appendDiagnosticLog("[PROBE_BLOCKED] ACC_UNBOUND(state=" + accHealth
                    + ") mode=" + safeMode + " target=" + coreBrand);
            String tip = "zombie".equals(accHealth)
                    ? "⚠️ 覆盖安装后系统挂起了无障碍服务，请先在设置中关闭再重开【bbs】，即可一键自动探拼好饭/爆品团低价！"
                    : "请先开启【bbs无障碍领航服务】，即可自动去拼好饭/神抢手/爆品团抓实价！";
            Toast.makeText(this, tip, Toast.LENGTH_LONG).show();
            try {
                Intent it = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } catch (Exception ignored) {}
            return;
        }

        boolean launched = false;
        if ("taobao_baopintuan".equals(safeMode) || "taobao".equals(safeMode)) {
            safeMode = "taobao_baopintuan";
            if (isAppInstalled("com.taobao.taobao") && tryLaunchPackage("com.taobao.taobao")) {
                launched = true;
            } else if (isAppInstalled("me.ele") && tryLaunchPackage("me.ele")) {
                launched = true;
            }
            if (!launched) {
                Toast.makeText(this, "未检测到【淘宝】App，请先安装", Toast.LENGTH_SHORT).show();
                return;
            }
        } else {
            if (!"meituan_shenqiangshou".equals(safeMode)) {
                safeMode = "meituan_pinhaofan";
            }
            if (isAppInstalled("com.sankuai.meituan") && tryLaunchPackage("com.sankuai.meituan")) {
                launched = true;
            } else if (isAppInstalled("com.sankuai.meituan.takeoutnew") && tryLaunchPackage("com.sankuai.meituan.takeoutnew")) {
                launched = true;
            }
            if (!launched) {
                Toast.makeText(this, "未检测到【美团】App，请先安装", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        DealAccessibilityService.startProbeNavigationTaskWithCity(
                taskIntent, safeMode, rawTarget, cleanShopAddr, cleanSearchAddr, cleanSpecific, activeCity);
        String chName = "taobao_baopintuan".equals(safeMode) ? "淘宝爆品团"
                : ("meituan_shenqiangshou".equals(safeMode) ? "美团神抢手" : "美团拼好饭");
        Toast.makeText(this, "🔥 bbs探针：正在【" + chName + "】搜索「" + coreBrand + "」结果页实价，抓完自动带回...", Toast.LENGTH_LONG).show();
    }

    private void openDeepLinkInternal(String platform, String shopName, String shopAddress,
                                      String searchAddress, String specificPlace, String dealTitle) {
        String rawShop = (shopName != null ? shopName : "").trim();
        String coreBrand = DealAccessibilityService.extractCoreBrandName(rawShop);
        String cleanShopAddr = (shopAddress != null ? shopAddress : "").trim();
        String cleanSearchAddr = (searchAddress != null && !searchAddress.trim().isEmpty())
                ? searchAddress.trim() : mCurrentAddress;
        String cleanSpecific = (specificPlace != null ? specificPlace : "").trim();
        String cleanDealTitle = (dealTitle != null ? dealTitle : "").trim();
        String activeCity = extractCityFromAddress(cleanSearchAddr, mCurrentCity);
        boolean accReady = DealAccessibilityService.isServiceConnected();
        String accHealth = DealAccessibilityService.getAccessibilityHealth(this);

        // 1. 抖省省独立 App（严格锁定 com.ss.android.ugc.lifeservices）
        if ("douyin".equals(platform)) {
            launchDouShengShengStandaloneApp(rawShop, cleanShopAddr, cleanSearchAddr, cleanSpecific, cleanDealTitle);
            return;
        }

        if (!accReady) {
            DealAccessibilityService.appendDiagnosticLog("[FALLBACK] ACC_UNBOUND(state=" + accHealth
                    + ") mode=" + platform + " brand=" + coreBrand);
        }

        String kw = Uri.encode(coreBrand);
        boolean launched = false;

        // 2. 美团·拼好饭 / 美团·神抢手 / 美团外卖（实机仅装美团主 App com.sankuai.meituan 一等公民直拉）
        if ("meituan_pinhaofan".equals(platform)
                || "meituan_shenqiangshou".equals(platform)
                || "meituan_waimai".equals(platform)) {
            boolean hasMeituanApp = isAppInstalled("com.sankuai.meituan");
            boolean hasTakeoutApp = isAppInstalled("com.sankuai.meituan.takeoutnew");

            if (accReady) {
                if (hasMeituanApp && tryLaunchPackage("com.sankuai.meituan")) {
                    launched = true;
                } else if (hasTakeoutApp && tryLaunchPackage("com.sankuai.meituan.takeoutnew")) {
                    launched = true;
                }
                if (launched) {
                    DealAccessibilityService.startFullNavigationTaskWithCity(
                            platform, rawShop, cleanShopAddr, cleanSearchAddr, cleanSpecific, cleanDealTitle, activeCity);
                    Toast.makeText(MainActivity.this, "bbs领航：正在核对预设地址并查询「" + coreBrand + "」...", Toast.LENGTH_LONG).show();
                    return;
                }
            }

            if ("meituan_pinhaofan".equals(platform)) {
                launched = (hasMeituanApp && (tryStartViewUri("imeituan://www.meituan.com/search?q=" + Uri.encode("拼好饭"), "com.sankuai.meituan") || tryLaunchPackage("com.sankuai.meituan")))
                        || (hasTakeoutApp && tryLaunchPackage("com.sankuai.meituan.takeoutnew"));
            } else if ("meituan_shenqiangshou".equals(platform)) {
                launched = (hasMeituanApp && (tryStartViewUri("imeituan://www.meituan.com/search?q=" + Uri.encode("神抢手"), "com.sankuai.meituan") || tryLaunchPackage("com.sankuai.meituan")))
                        || (hasTakeoutApp && tryLaunchPackage("com.sankuai.meituan.takeoutnew"));
            } else {
                launched = (hasMeituanApp && (tryStartViewUri("imeituan://www.meituan.com/search?q=" + kw, "com.sankuai.meituan") || tryLaunchPackage("com.sankuai.meituan")))
                        || (hasTakeoutApp && tryLaunchPackage("com.sankuai.meituan.takeoutnew"));
            }
            if (launched && !accReady) copyManualBrandToClipboard(coreBrand);
            Toast.makeText(MainActivity.this,
                    launched ? ("已复制「" + coreBrand + "」，正在打开美团" + ("zombie".equals(accHealth) ? "（无障碍挂起未生效，请重开开关）" : "..."))
                            : "未检测到【美团】App，请先安装",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        // 3. 淘宝·爆品团 & 淘宝闪购(饿了么) —— 优先打开淘宝主 App com.taobao.taobao
        if ("taobao_baopintuan".equals(platform) || "taobao".equals(platform)) {
            boolean hasTaobao = isAppInstalled("com.taobao.taobao");
            boolean hasEle = isAppInstalled("me.ele");
            String eleSearchUrl = "https://h5.ele.me/search/#/search?keyword=" + kw;

            if (accReady) {
                if (hasTaobao && tryLaunchPackage("com.taobao.taobao")) {
                    launched = true;
                } else if (hasEle && tryLaunchPackage("me.ele")) {
                    launched = true;
                }
                if (launched) {
                    DealAccessibilityService.startFullNavigationTaskWithCity(
                            platform, rawShop, cleanShopAddr, cleanSearchAddr, cleanSpecific, cleanDealTitle, activeCity);
                    Toast.makeText(MainActivity.this, "bbs领航：正在进入淘宝闪购核对地址并查询「" + coreBrand + "」...", Toast.LENGTH_LONG).show();
                    return;
                }
            }

            if (hasTaobao) {
                String taobaoEleScheme = "taobao://h5.ele.me/search/#/search?keyword=" + kw;
                String tbOpenScheme = "tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=" + Uri.encode(eleSearchUrl);
                launched = tryStartViewUri(taobaoEleScheme, "com.taobao.taobao")
                        || tryStartViewUri(tbOpenScheme, "com.taobao.taobao")
                        || tryLaunchPackage("com.taobao.taobao");
            }
            if (!launched && hasEle) {
                String eleScheme = "eleme://web?url=" + Uri.encode(eleSearchUrl);
                launched = tryStartViewUri(eleScheme, "me.ele") || tryLaunchPackage("me.ele");
            }
            if (launched && !accReady) copyManualBrandToClipboard(coreBrand);
            Toast.makeText(MainActivity.this,
                    launched ? ("已复制「" + coreBrand + "」，正在打开淘宝闪购" + ("zombie".equals(accHealth) ? "（无障碍挂起未生效，请重开开关）" : "..."))
                            : "未检测到【淘宝】App，请先安装",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        // 4. 京东外卖 (京东秒送)
        if ("jd".equals(platform)) {
            if (isAppInstalled("com.jingdong.app.mall")) {
                if (accReady && tryLaunchPackage("com.jingdong.app.mall")) {
                    DealAccessibilityService.startFullNavigationTaskWithCity(
                            platform, rawShop, cleanShopAddr, cleanSearchAddr, cleanSpecific, cleanDealTitle, activeCity);
                    Toast.makeText(MainActivity.this, "bbs领航：正在进入京东秒送核对地址并查询「" + coreBrand + "」...", Toast.LENGTH_LONG).show();
                    return;
                }
                try {
                    JSONObject jdParams = new JSONObject();
                    jdParams.put("category", "jump");
                    jdParams.put("des", "m");
                    jdParams.put("url", "https://daojia.jd.com/html/index.html");
                    String jdScheme = "openapp.jdmobile://virtual?params=" + Uri.encode(jdParams.toString());
                    launched = tryStartViewUri(jdScheme, "com.jingdong.app.mall") || tryStartViewUri(jdScheme, null);
                } catch (Exception ignored) {}
                if (!launched) launched = tryLaunchPackage("com.jingdong.app.mall");
                if (launched) {
                    if (!accReady) copyManualBrandToClipboard(coreBrand);
                    Toast.makeText(MainActivity.this, "已复制「" + coreBrand + "」，正在打开京东秒送...", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Toast.makeText(MainActivity.this, "未检测到【京东】App，请先安装", Toast.LENGTH_SHORT).show();
            return;
        }

        // 5. 美团到店团购 / 大众点评（明确校验平台名，未知平台绝不误跳大众点评！）
        if ("meituan".equals(platform)) {
            String url = "imeituan://www.meituan.com/search?q=" + kw;
            launched = tryStartViewUri(url, "com.sankuai.meituan")
                    || tryStartViewUri(url, null)
                    || (isAppInstalled("com.sankuai.meituan") && tryLaunchPackage("com.sankuai.meituan"));
            if (launched && accReady) {
                DealAccessibilityService.startFullNavigationTaskWithCity(
                        platform, rawShop, cleanShopAddr, cleanSearchAddr, cleanSpecific, cleanDealTitle, activeCity);
            } else if (launched && !accReady) {
                copyManualBrandToClipboard(coreBrand);
            }
            Toast.makeText(MainActivity.this,
                    launched ? (accReady ? ("正在美团查询「" + coreBrand + "」...") : ("已复制「" + coreBrand + "」，正在美团查询门店...")) : "您手机尚未安装美团App",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if ("dianping".equals(platform)) {
            String url = "dianping://searchshoplist?keyword=" + kw;
            launched = tryStartViewUri(url, "com.dianping.v1")
                    || tryStartViewUri(url, null)
                    || (isAppInstalled("com.dianping.v1") && tryLaunchPackage("com.dianping.v1"));
            if (launched && accReady) {
                DealAccessibilityService.startFullNavigationTaskWithCity(
                        platform, rawShop, cleanShopAddr, cleanSearchAddr, cleanSpecific, cleanDealTitle, activeCity);
            } else if (launched && !accReady) {
                copyManualBrandToClipboard(coreBrand);
            }
            Toast.makeText(MainActivity.this,
                    launched ? (accReady ? ("正在大众点评查询「" + coreBrand + "」...") : ("已复制「" + coreBrand + "」，正在大众点评查询门店...")) : "您手机尚未安装大众点评App",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        Toast.makeText(MainActivity.this, "暂不支持的平台标识", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        if (mH5Workbench != null && mH5Workbench.handleBackPressed()) {
            return;
        }
        if (mWebView != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            mWebView.evaluateJavascript("window.tryCloseAnyOpenModal ? window.tryCloseAnyOpenModal() : false;", new ValueCallback<String>() {
                @Override
                public void onReceiveValue(String value) {
                    if (isFinishing() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && isDestroyed())) {
                        return;
                    }
                    if ("true".equals(value)) {
                        return;
                    }
                    if (mWebView != null && mWebView.canGoBack()) {
                        mWebView.goBack();
                    } else {
                        MainActivity.super.onBackPressed();
                    }
                }
            });
            return;
        }
        if (mWebView != null && mWebView.canGoBack()) {
            mWebView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
