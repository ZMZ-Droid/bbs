package com.dealhunter.app;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * bbs v17.0 纯 Java 跨App领航决策大脑（可直接在 JVM 上做全流程对抗自检！）
 * 彻底杜绝：
 * 1. 误点美团首页「电影/演出（猫眼电影）」等无关频道及淘宝电商首页误搜；
 * 2. 误把预设地址填进主搜索栏、历史芯片或底部「问问美团 / AI助手」；
 * 3. 淘宝闪购跳过地址核对与 Weex/WebView 店名输入框卡死（新增输入回读校验 + 物理点击聚焦 + 临时粘贴自愈）；
 * 4. 严守资金安全红线：绝不触碰任何支付/扣款按钮（含提交订单/去付款/免密支付/微信/支付宝等）！
 */
public class NavigationBrain {

    public static final int STAGE_ENTER_DELIVERY_TAB = 0;
    public static final int STAGE_SYNC_ADDRESS = 1;
    public static final int STAGE_ENTER_SUB_CHANNEL = 2;
    public static final int STAGE_SEARCH_AND_OPEN = 3;
    public static final int STAGE_ENTER_CHECKOUT = 4;
    public static final int STAGE_DONE = 5;

    public static final int INTENT_ORDER_NAV = 0;
    public static final int INTENT_PROBE_STORE = 1;
    public static final int INTENT_PROBE_CATEGORY = 2;

    public static class UiNode {
        public String text = "";
        public String desc = "";
        public String hint = "";
        public String viewId = "";
        public String className = "";
        public boolean clickable = false;
        public boolean editable = false;
        public boolean selected = false;
        public int left, top, right, bottom;
        public int nodeIndex = -1; // 映射回真实 AccessibilityNodeInfo 列表下标

        public int width() { return Math.max(0, right - left); }
        public int height() { return Math.max(0, bottom - top); }
        public int centerX() { return (left + right) / 2; }
        public int centerY() { return (top + bottom) / 2; }

        public String label() {
            if (text != null && !text.trim().isEmpty()) return text.trim();
            if (desc != null && !desc.trim().isEmpty()) return desc.trim();
            return "";
        }

        /**
         * 清洗美团/淘宝/京东/华为无障碍自动追加的朗读后缀（同时兼容逗号与空格分隔，如“搜索，按钮”、“搜索 按钮”、“闪购 未选中”）
         */
        public String cleanLabel() {
            String raw = label();
            if (raw.isEmpty()) return "";
            String c = raw.replaceAll("([，,]\\s*(点击.*|按钮|未选中|已选中|选中|标签|双击.*|进入.*|可点击.*|button|selected|unselected)|\\s+(按钮|未选中|已选中|选中|标签|双击.*|可点击.*|button|selected|unselected)).*$", "").trim();
            return c.isEmpty() ? raw : c;
        }

        public boolean isEditText() {
            return editable || (className != null && className.contains("EditText"));
        }
    }

    public static class Action {
        public static final int NONE = 0;
        public static final int TAP_NODE = 1;
        public static final int SET_TEXT = 2;
        public static final int DONE = 3;
        public static final int TAP_POINT = 4;
        public static final int PRESS_BACK = 5;

        public int type = NONE;
        public UiNode targetNode = null;
        public int tapX = -1;
        public int tapY = -1;
        public String inputText = "";
        public boolean submitSearchAfter = false;
        public boolean forcePaste = false;
        public String toastMessage = "";
        public String logDetail = "";

        public static Action waitOnly(String log) {
            Action a = new Action();
            a.type = NONE;
            a.logDetail = log;
            return a;
        }

        public static Action tap(UiNode node, String toast, String log) {
            Action a = new Action();
            a.type = TAP_NODE;
            a.targetNode = node;
            a.toastMessage = toast != null ? toast : "";
            a.logDetail = log != null ? log : "";
            return a;
        }

        public static Action tapPoint(int x, int y, String toast, String log) {
            Action a = new Action();
            a.type = TAP_POINT;
            a.tapX = x;
            a.tapY = y;
            a.toastMessage = toast != null ? toast : "";
            a.logDetail = log != null ? log : "";
            return a;
        }

        public static Action pressBack(String toast, String log) {
            Action a = new Action();
            a.type = PRESS_BACK;
            a.toastMessage = toast != null ? toast : "";
            a.logDetail = log != null ? log : "";
            return a;
        }

        public static Action setText(UiNode editNode, String text, boolean submit, String toast, String log) {
            Action a = new Action();
            a.type = SET_TEXT;
            a.targetNode = editNode;
            a.inputText = text;
            a.submitSearchAfter = submit;
            a.forcePaste = false;
            a.toastMessage = toast != null ? toast : "";
            a.logDetail = log != null ? log : "";
            return a;
        }

        public static Action setTextForcePaste(UiNode editNode, String text, boolean submit, String toast, String log) {
            Action a = new Action();
            a.type = SET_TEXT;
            a.targetNode = editNode;
            a.inputText = text;
            a.submitSearchAfter = submit;
            a.forcePaste = true;
            a.toastMessage = toast != null ? toast : "";
            a.logDetail = log != null ? log : "";
            return a;
        }

        public static Action done(String toast, String log) {
            Action a = new Action();
            a.type = DONE;
            a.toastMessage = toast != null ? toast : "";
            a.logDetail = log != null ? log : "";
            return a;
        }
    }

    /**
     * v19.0 统一实探/报价记录（向后兼容 v18.0 CapturedDeal，扩展支持搜索结果页探针 dish_actual 与 H5 内屏报价，零PII！）
     */
    public static class CapturedDeal {
        public String recordKey = "";
        public String brand = "";
        public String fullShopName = "";
        public String branchKey = "";
        public String city = "";
        public String place = "";
        public String mode = "";
        public String dealTitle = "";
        public double finalPrice = 0.0;
        public double originalPrice = 0.0;
        public double minOrder = 0.0;
        public double deliveryFee = 0.0;
        public double savedAmount = 0.0;
        public String sourceType = "checkout";
        public String priceBasis = "checkout_paid";
        public long capturedAt = 0L;
    }

    /**
     * v18.0/v19.0 结构化领航回执（统一覆盖全部正常/失败/超时/中断/探针终态，供返场诊断与实探价刷新消费）
     */
    public static class NavOutcome {
        public String mode = "";
        public String brand = "";
        public String fullShopName = "";
        public String shopAddress = "";
        public String place = "";
        public String dealTitle = "";
        public int finalStage = STAGE_DONE;
        public String resultCode = "";
        public String summary = "";
        public boolean isSuccess = false;
        public volatile CapturedDeal capturedDeal = null;
        public volatile long finishedAt = 0L;
    }

    // 任务参数
    public volatile int taskIntent = INTENT_ORDER_NAV;
    public String targetMode = "";
    public String targetCity = "";
    public String fullShopName = "";
    public String coreBrandName = "";
    public String branchHint = "";
    public String shopAddress = "";
    public String searchAddress = "";
    public String specificPlace = "";
    public String dealTitle = "";
    public boolean isDeliveryTask = false;
    public boolean autoAdvanceCheckout = false;

    // 状态机进度（stage=STAGE_DONE 永久终止一切主动点击/输入/返回；passiveObserveActive 为正交只读观察态）
    public volatile int stage = STAGE_DONE;
    public volatile boolean passiveObserveActive = false;
    public volatile boolean passiveObservedNonHome = false;
    public volatile CapturedDeal bestCapturedDeal = null;
    public final List<CapturedDeal> lastProbedDeals = new ArrayList<CapturedDeal>();
    public volatile NavOutcome lastOutcome = null;
    public int probeSettleTicks = 0;
    public int enterTabTicks = 0;
    public int deliveryTabTapAttempts = 0;
    public int ticksSinceDeliveryTabTap = 0;
    public int modalDismissAttempts = 0;
    public int addrTicks = 0;
    public int addrOpenAttempts = 0;
    public int addrBackEscapeAttempts = 0;
    public boolean addrQueryTyped = false;
    public int addrTypeAttempts = 0;
    public int addrQueryWaitTicks = 0;
    public boolean addrSelectionTapped = false;
    public int subChannelTicks = 0;
    public int subChannelTapAttempts = 0;
    public int searchTicks = 0;
    public int searchBarTapAttempts = 0;
    public int searchTypeAttempts = 0;
    public int shopCardTapAttempts = 0;
    public int backEscapeAttempts = 0;
    public boolean searchQuerySubmitted = false;
    public boolean searchSubmitBtnTapped = false;
    public boolean shopCardTapped = false;
    public int checkoutTicks = 0;
    public int settleTapAttempts = 0;
    public int plusAddAttempts = 0;
    public int comboTapAttempts = 0;
    public int specTapAttempts = 0;
    public boolean dealDishTapped = false;

    public List<String> specificTokens = new ArrayList<String>();
    public List<String> broadAreaTokens = new ArrayList<String>();
    public final List<String> traceLogs = new ArrayList<String>();

    private static final String[] FINAL_PAY_FORBIDDEN = new String[]{
            "提交订单", "确认支付", "立即支付", "极速支付", "极速付", "免密支付", "免密下单", "免密",
            "确认付款", "立即付款", "去付款", "去支付", "确认并支付", "提交并支付", "提交并付款", "确认并付款",
            "立即下单", "极速下单", "确认下单", "0元下单", "先用后付", "先享后付", "一键下单", "一键支付",
            "立即结算并支付", "马上支付", "马上付款", "确认扣款", "同意并支付", "开通并支付",
            "确认买单", "立即买单", "去买单",
            "微信支付", "支付宝支付", "美团支付", "美团月付", "抖音支付", "京东支付", "花呗支付", "白条支付",
            "指纹支付", "刷脸支付", "刷脸付", "支付订单"
    };

    private static final String[] PAY_METHOD_PROMO_SENSITIVE = new String[]{
            "微信支付", "支付宝支付", "美团支付", "美团月付", "抖音支付", "京东支付", "花呗支付", "白条支付", "极速付", "免密支付", "免密"
    };

    private static final String[] CHECKOUT_CONFIRM_STRICT = new String[]{
            "提交订单", "确认订单", "订单确认", "核对订单", "填写订单", "收银台", "实付款",
            "支付方式", "付款方式", "去付款", "去支付", "确认支付", "立即支付", "确认付款", "立即付款",
            "确认并支付", "提交并支付", "提交并付款", "确认并付款", "支付订单", "指纹支付", "刷脸支付", "刷脸付",
            "立即下单", "极速下单", "确认下单", "0元下单", "先用后付", "先享后付", "免密下单",
            "一键下单", "一键支付", "立即结算并支付", "马上支付", "马上付款", "确认扣款", "同意并支付", "开通并支付",
            "确认买单", "立即买单", "去买单"
    };

    private static final String[] UNRELATED_PORTAL_FORBIDDEN = new String[]{
            "电影", "演出", "猫眼", "影院", "买票", "购票", "酒店", "民宿",
            "机票", "火车票", "打车", "单车", "借钱", "金融", "月付",
            "问问", "ai助手", "问问小美", "小美ai", "智能助手", "深度思考", "看病买药"
    };

    private static final Pattern CHECKOUT_PRICE_CURRENCY_PATTERN = Pattern.compile("[¥￥]\\s*(\\d+(?:\\.\\d{1,2})?)");
    private static final Pattern CHECKOUT_PRICE_YUAN_PATTERN = Pattern.compile("(\\d+(?:\\.\\d{1,2})?)\\s*元");
    private static final Pattern BARE_PRICE_PATTERN = Pattern.compile("^\\d+(?:\\.\\d{1,2})?$");
    private static final Pattern DECIMAL_PART_PATTERN = Pattern.compile("^\\.\\d{1,2}$");
    private static final Pattern NEGATIVE_PRICE_PATTERN = Pattern.compile("(?s).*(?:^|[^\\d])[\\-−－]\\s*[¥￥\\d].*");
    private static final Pattern FULL_REDUCTION_PATTERN = Pattern.compile("(?s).*满\\s*\\d+.*");
    private static final Pattern PAY_AMOUNT_PATTERN = Pattern.compile("(?:支付|付款|扣款)\\s*[¥￥\\d]");
    private static final Pattern PII_PHONE_PATTERN = Pattern.compile("\\d[\\d\\s\\-*]{6,}\\d");

    public void startTask(String mode, String shopName, String shopAddr,
                          String searchAddr, String specPlace, String deal) {
        startTaskWithCity(mode, shopName, shopAddr, searchAddr, specPlace, deal, "");
    }

    public void startTaskWithCity(String mode, String shopName, String shopAddr,
                                  String searchAddr, String specPlace, String deal, String city) {
        this.targetMode = mode != null ? mode : "";
        this.targetCity = city != null ? city.trim() : "";
        this.fullShopName = shopName != null ? shopName.trim() : "";
        this.coreBrandName = extractCoreBrandName(this.fullShopName);
        this.branchHint = extractBranchHint(this.fullShopName);
        this.shopAddress = shopAddr != null ? shopAddr.trim() : "";
        this.searchAddress = searchAddr != null ? searchAddr.trim() : "";
        this.specificPlace = specPlace != null ? specPlace.trim() : "";
        this.dealTitle = deal != null ? deal.trim() : "";

        this.isDeliveryTask = "meituan_pinhaofan".equals(this.targetMode)
                || "meituan_shenqiangshou".equals(this.targetMode)
                || "meituan_waimai".equals(this.targetMode)
                || "taobao_baopintuan".equals(this.targetMode)
                || "taobao".equals(this.targetMode)
                || "jd".equals(this.targetMode);

        this.autoAdvanceCheckout = "meituan_pinhaofan".equals(this.targetMode)
                || "meituan_shenqiangshou".equals(this.targetMode)
                || "taobao_baopintuan".equals(this.targetMode)
                || !this.dealTitle.isEmpty();

        buildSeparatedLocationTokens();

        this.taskIntent = INTENT_ORDER_NAV;
        this.passiveObserveActive = false;
        this.passiveObservedNonHome = false;
        this.bestCapturedDeal = null;
        this.lastProbedDeals.clear();
        this.lastOutcome = null;
        this.probeSettleTicks = 0;

        this.enterTabTicks = 0;
        this.deliveryTabTapAttempts = 0;
        this.ticksSinceDeliveryTabTap = 0;
        this.modalDismissAttempts = 0;
        this.addrTicks = 0;
        this.addrOpenAttempts = 0;
        this.addrBackEscapeAttempts = 0;
        this.addrQueryTyped = false;
        this.addrTypeAttempts = 0;
        this.addrQueryWaitTicks = 0;
        this.addrSelectionTapped = false;
        this.subChannelTicks = 0;
        this.subChannelTapAttempts = 0;
        this.searchTicks = 0;
        this.searchBarTapAttempts = 0;
        this.searchTypeAttempts = 0;
        this.shopCardTapAttempts = 0;
        this.backEscapeAttempts = 0;
        this.searchQuerySubmitted = false;
        this.searchSubmitBtnTapped = false;
        this.shopCardTapped = false;
        this.checkoutTicks = 0;
        this.settleTapAttempts = 0;
        this.plusAddAttempts = 0;
        this.comboTapAttempts = 0;
        this.specTapAttempts = 0;
        this.dealDishTapped = false;

        this.stage = this.isDeliveryTask ? STAGE_ENTER_DELIVERY_TAB : STAGE_SEARCH_AND_OPEN;
        this.traceLogs.clear();
        log("START mode=" + this.targetMode + " brand=" + this.coreBrandName
                + " place=" + buildCleanAddressQuery() + " autoCheckout=" + this.autoAdvanceCheckout);
    }

    /**
     * v19.0 启动超低价频道（拼好饭 / 神抢手 / 爆品团）搜索结果页定向探针任务（只抓结果页实价，物理隔离进店与结算！）
     */
    public void startProbeTaskWithCity(int intent, String mode, String keywordOrShop, String shopAddr,
                                       String searchAddr, String specPlace, String city) {
        startTaskWithCity(mode, keywordOrShop, shopAddr, searchAddr, specPlace, "", city);
        this.taskIntent = (intent == INTENT_PROBE_CATEGORY) ? INTENT_PROBE_CATEGORY : INTENT_PROBE_STORE;
        this.autoAdvanceCheckout = false;
        this.probeSettleTicks = 0;
        this.lastProbedDeals.clear();
        log("PROBE_TASK_ARMED intent=" + this.taskIntent + " mode=" + this.targetMode + " kw=" + this.coreBrandName);
    }

    /**
     * 启动纯只读观察模式（用于聚推客官方直链打开抖音/美团/饿了么：零自动点击，仅在用户进入确认订单页时记录真实实付价）
     */
    public void startPassiveObserveTask(String mode, String shopName, String shopAddr,
                                        String specPlace, String city, String deal) {
        startTaskWithCity(mode, shopName, shopAddr, specPlace, specPlace, deal, city);
        this.stage = STAGE_DONE;
        this.shopCardTapped = false;
        this.passiveObservedNonHome = false;
        this.passiveObserveActive = true;
        log("PASSIVE_OBSERVE_ONLY_ARMED mode=" + this.targetMode + " brand=" + this.coreBrandName);
    }

    public static String normalizeBrandKey(String raw) {
        if (raw == null) return "";
        String core = extractCoreBrandName(raw);
        return core.toLowerCase(java.util.Locale.US)
                .replaceAll("[\\s()（）\\[\\]【】·•\\-_.,，。!！?？:：'\"‘’“”]", "");
    }

    public static boolean isGenericBrandWord(String norm) {
        if (norm == null || norm.length() < 2) return true;
        String[] generics = new String[]{
                "美食", "火锅", "烤肉", "奶茶", "咖啡", "快餐", "茶餐厅", "烧烤", "披萨",
                "湘菜", "川菜", "粤菜", "早茶", "小吃", "炸鸡", "汉堡", "面馆", "粉面",
                "水果", "超市", "便利店", "酒店", "电影", "大排档", "餐厅", "饭店", "小馆",
                "料理", "烧腊", "粥店", "包子", "甜品", "烘焙", "饮品", "小龙虾", "海鲜",
                "ktv", "棋牌", "棋牌室", "台球", "台球厅", "网咖", "密室", "电玩", "清吧",
                "羽毛球", "羽毛球馆", "攀岩", "攀岩馆", "健身", "健身房", "游泳", "游泳馆",
                "足疗", "按摩", "足疗按摩", "洗浴", "洗浴汗蒸", "采耳", "推拿", "spa",
                "理发", "理发店", "洗车", "宠物", "美甲", "干洗", "外卖", "团购", "全部"
        };
        for (String g : generics) {
            if (g.equals(norm)) return true;
        }
        return false;
    }

    public static String modeDisplayName(String mode) {
        if ("meituan_pinhaofan".equals(mode)) return "美团·拼好饭";
        if ("meituan_shenqiangshou".equals(mode)) return "美团·神抢手";
        if ("meituan_waimai".equals(mode)) return "美团外卖";
        if ("taobao_baopintuan".equals(mode)) return "淘宝·爆品团";
        if ("taobao".equals(mode)) return "淘宝闪购";
        if ("jd".equals(mode)) return "京东外卖";
        if ("meituan".equals(mode)) return "美团团购";
        if ("dianping".equals(mode)) return "大众点评";
        if ("douyin".equals(mode)) return "抖省省";
        return "平台";
    }

    public static String sanitizeNoPii(String s) {
        if (s == null) return "";
        String cleaned = PII_PHONE_PATTERN.matcher(s).replaceAll("").trim();
        if (cleaned.length() > 36) cleaned = cleaned.substring(0, 36);
        return cleaned;
    }

    private static double extractFirstValidPrice(String raw, boolean allowYuanSuffix) {
        if (raw == null || raw.isEmpty()) return 0.0;
        Matcher m = CHECKOUT_PRICE_CURRENCY_PATTERN.matcher(raw);
        while (m.find()) {
            try {
                double v = Double.parseDouble(m.group(1));
                if (v >= 0.5 && v <= 5000.0) return Math.round(v * 100.0) / 100.0;
            } catch (Exception ignored) {}
        }
        if (allowYuanSuffix) {
            Matcher m2 = CHECKOUT_PRICE_YUAN_PATTERN.matcher(raw);
            while (m2.find()) {
                try {
                    double v = Double.parseDouble(m2.group(1));
                    if (v >= 0.5 && v <= 5000.0) return Math.round(v * 100.0) / 100.0;
                } catch (Exception ignored) {}
            }
        }
        return 0.0;
    }

    private static boolean isExcludedPayableText(String raw) {
        if (raw == null || raw.isEmpty()) return true;
        if (FULL_REDUCTION_PATTERN.matcher(raw).matches()) return true;
        if (NEGATIVE_PRICE_PATTERN.matcher(raw).matches()) return true;
        String[] excl = new String[]{
                "已优惠", "已省", "共减", "优惠了", "立减", "减¥", "减￥", "起送", "配送费", "打包费",
                "包装费", "运费", "原价", "门市价", "商品小计", "餐品小计", "余额", "额度", "积分", "红包", "代金券",
                "银行", "储蓄卡", "信用卡", "花呗", "白条", "月付"
        };
        for (String w : excl) {
            if (raw.contains(w)) return true;
        }
        return false;
    }

    private static double extractSplitOrSiblingPrice(UiNode anchor, List<UiNode> nodes) {
        int bestScore = Integer.MAX_VALUE;
        double bestPrice = 0.0;
        for (UiNode sib : nodes) {
            if (sib == anchor || sib.isEditText()) continue;
            int dy = Math.abs(sib.centerY() - anchor.centerY());
            if (dy > 90) continue;
            String sibRaw = sib.label();
            if (isExcludedPayableText(sibRaw)) continue;

            double pv = extractFirstValidPrice(sibRaw, true);
            // 兼容拆分布局（"¥" + "13.8" 或 "¥" + "13" + ".8"）
            if (pv <= 0.0 && ("¥".equals(sibRaw) || "￥".equals(sibRaw))) {
                UiNode bestNum = null;
                int bestNumDx = Integer.MAX_VALUE;
                for (UiNode numNode : nodes) {
                    if (numNode == sib || numNode == anchor || numNode.isEditText()) continue;
                    int ndy = Math.abs(numNode.centerY() - sib.centerY());
                    if (ndy > 45 || numNode.left < sib.left - 10) continue;
                    String nr = numNode.label();
                    if (BARE_PRICE_PATTERN.matcher(nr).matches()) {
                        int ndx = numNode.left - sib.left;
                        if (ndx >= -10 && ndx < bestNumDx) {
                            bestNumDx = ndx;
                            bestNum = numNode;
                        }
                    }
                }
                if (bestNum != null) {
                    String combined = bestNum.label();
                    if (!combined.contains(".")) {
                        for (UiNode decNode : nodes) {
                            if (decNode == bestNum || decNode.isEditText()) continue;
                            if (Math.abs(decNode.centerY() - bestNum.centerY()) <= 40
                                    && decNode.left >= bestNum.right - 12 && decNode.left <= bestNum.right + 60
                                    && DECIMAL_PART_PATTERN.matcher(decNode.label()).matches()) {
                                combined = combined + decNode.label();
                                break;
                            }
                        }
                    }
                    try {
                        double parsed = Double.parseDouble(combined);
                        if (parsed >= 0.5 && parsed <= 5000.0) {
                            pv = Math.round(parsed * 100.0) / 100.0;
                        }
                    } catch (Exception ignored) {}
                }
            }
            if (pv > 0.0) {
                int dx = Math.abs(sib.centerX() - anchor.centerX());
                int dirPenalty = (sib.centerX() >= anchor.left - 12) ? 0 : 180;
                int score = dy * 4 + dx + dirPenalty;
                if (score < bestScore) {
                    bestScore = score;
                    bestPrice = pv;
                }
            }
        }
        return bestPrice;
    }

    /**
     * 纯静态、零 PII 的结算确认页实付价提取器：
     * - 仅接受已确认处于结算/确认订单页的快照（绝不盲扫普通门店菜单防 ¥1 米饭误导）；
     * - 实付锚点优先级：实付/实付款/应付/待支付 > 合计/小计，硬排除配送费/原价/优惠/负折扣/余额/银行卡；
     * - 兼容拆分 TextView("¥" + "13" + ".8") 与 "元" 后缀，优先底栏最下方实付行；
     * - 绝不从结算页抽取自由文本作标题（彻底规避姓名/门牌/银行卡 PII 泄露）！
     */
    public static CapturedDeal extractCheckoutPriceSnapshot(String mode, String coreBrand, String fullShopName,
                                                            String city, String place, String dealTitleHint,
                                                            List<UiNode> nodes, int sw, int sh) {
        if (nodes == null || nodes.isEmpty() || !isOnCheckoutConfirmScreen(nodes, sh)) return null;
        String normBrand = normalizeBrandKey(coreBrand);
        if (normBrand.length() < 2 || isGenericBrandWord(normBrand)) return null;
        if (sh <= 0) sh = 2400;

        double tierAPrice = 0.0;
        int bestTierATop = -1;
        double tierBPrice = 0.0;
        int bestTierBTop = -1;
        double savedAmt = 0.0;
        int bestSavedTop = -1;

        String[] tierAKeys = new String[]{"实付款", "实付", "待支付", "应付"};
        String[] tierBKeys = new String[]{"合计", "小计"};
        String[] savedKeys = new String[]{"已优惠", "已省", "共减", "优惠了", "立减"};
        String[] savedPromoReject = new String[]{"满", "最高", "开通", "首绑", "银行", "会员", "省钱卡"};

        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            String raw = n.label();
            if (raw.isEmpty() || raw.length() > 48) continue;

            // 1. 提取已优惠/已省金额（要求在下半区且排除未生效广告条幅，底栏最靠下行优先！）
            if (n.top >= (int) (sh * 0.45f)) {
                String matchedSavedKey = null;
                for (String sk : savedKeys) {
                    if (raw.contains(sk)) { matchedSavedKey = sk; break; }
                }
                if (matchedSavedKey != null && !containsAny(raw, savedPromoReject)) {
                    String savedSlice = raw.substring(raw.indexOf(matchedSavedKey));
                    double sFound = extractFirstValidPrice(savedSlice, true);
                    if (sFound <= 0.0) {
                        int bestSdx = Integer.MAX_VALUE;
                        for (UiNode sib : nodes) {
                            if (sib == n || sib.isEditText()) continue;
                            int dy = Math.abs(sib.centerY() - n.centerY());
                            if (dy > 75) continue;
                            String sRaw = sib.label();
                            if (!containsAny(sRaw, savedPromoReject)
                                    && !sRaw.contains("起送") && !sRaw.contains("实付") && !sRaw.contains("合计")) {
                                double sv = extractFirstValidPrice(sRaw, true);
                                if (sv > 0.0 && sv < 500.0) {
                                    int sc = dy * 4 + Math.abs(sib.centerX() - n.centerX()) + (sib.centerX() >= n.left - 12 ? 0 : 160);
                                    if (sc < bestSdx) {
                                        bestSdx = sc;
                                        sFound = sv;
                                    }
                                }
                            }
                        }
                    }
                    if (sFound > 0.0 && sFound < 500.0 && n.top >= bestSavedTop) {
                        bestSavedTop = n.top;
                        savedAmt = sFound;
                    }
                }
            }

            // 2. 提取实付金额（优先底栏最下方实付行，硬排除配送/优惠/原价/商品小计/余额等噪声行）
            if (n.top < (int) (sh * 0.38f)) continue;
            if (raw.contains("商品小计") || raw.contains("餐品小计")) continue;
            boolean isTierA = false;
            for (String ak : tierAKeys) {
                if (raw.contains(ak)) { isTierA = true; break; }
            }
            boolean isTierB = false;
            if (!isTierA) {
                for (String bk : tierBKeys) {
                    if (raw.contains(bk)) { isTierB = true; break; }
                }
            }
            if (!isTierA && !isTierB) continue;

            double found = 0.0;
            String selfSlice = raw;
            for (String anchor : (isTierA ? tierAKeys : tierBKeys)) {
                int idx = raw.indexOf(anchor);
                if (idx >= 0) {
                    selfSlice = raw.substring(idx).replaceAll("(已优惠|已省|共减|优惠了|立减).*", "");
                    break;
                }
            }
            if (!isExcludedPayableText(selfSlice)) {
                found = extractFirstValidPrice(selfSlice, true);
            }
            if (found <= 0.0) {
                found = extractSplitOrSiblingPrice(n, nodes);
            }
            if (found > 0.0) {
                if (isTierA) {
                    if (tierAPrice <= 0.0 || n.top >= bestTierATop) {
                        tierAPrice = found;
                        bestTierATop = n.top;
                    }
                } else {
                    if (tierBPrice <= 0.0 || n.top >= bestTierBTop) {
                        tierBPrice = found;
                        bestTierBTop = n.top;
                    }
                }
            }
        }

        double bestPrice = tierAPrice > 0.0 ? tierAPrice : tierBPrice;
        if (bestPrice < 0.5 || bestPrice > 5000.0) return null;

        CapturedDeal deal = new CapturedDeal();
        String safeCity = city != null ? city.trim() : "";
        deal.recordKey = normBrand + "|" + (mode != null ? mode : "") + "|" + safeCity;
        deal.brand = coreBrand.trim();
        deal.fullShopName = (fullShopName != null && !fullShopName.trim().isEmpty()) ? fullShopName.trim() : coreBrand.trim();
        deal.branchKey = extractBranchHint(deal.fullShopName);
        deal.city = safeCity;
        deal.place = place != null ? sanitizeNoPii(place) : "";
        deal.mode = mode != null ? mode : "";
        String cleanHint = sanitizeNoPii(dealTitleHint);
        deal.dealTitle = !cleanHint.isEmpty() ? cleanHint : (modeDisplayName(mode) + "实付");
        deal.finalPrice = bestPrice;
        deal.savedAmount = (savedAmt > 0.0 && savedAmt < bestPrice * 5.0) ? savedAmt : 0.0;
        deal.sourceType = "checkout";
        deal.priceBasis = "checkout_paid";
        deal.capturedAt = System.currentTimeMillis();
        return deal;
    }

    private static class PriceToken {
        double val;
        int cx;
        int cy;
        boolean explicitPromo;
        boolean isOriginal;
        boolean isMinOrder;
        boolean isDelivery;
        double deliveryVal;
    }

    /**
     * v19.0 拼好饭 / 神抢手 / 爆品团搜索结果页 & 频道列表页结构化实价提取器（支持单列列表与 2 列瀑布流、拆分 ¥11.9 组装、严密过滤起送/配送/满减/顶栏PII）：
     * - expectedShopBrand 非空时（单店探针）：严格只提取命中目标品牌的卡片，并拦截“为您推荐/更多推荐”分割线下方无关推荐；
     * - expectedShopBrand 为空时（品类扫低价榜）：自动提取当前屏所有有效门店卡片的最低真实套餐价并按价格升序返回。
     */
    public static List<CapturedDeal> extractSearchResultQuotes(String mode, String city, String place,
                                                               String expectedShopBrand, List<UiNode> nodes,
                                                               int sw, int sh) {
        List<CapturedDeal> results = new ArrayList<CapturedDeal>();
        if (nodes == null || nodes.isEmpty()) return results;
        if (sw <= 0) sw = 1080;
        if (sh <= 0) sh = 2400;

        String targetNormBrand = normalizeBrandKey(expectedShopBrand);
        boolean isSingleStoreProbe = targetNormBrand.length() >= 2 && !isGenericBrandWord(targetNormBrand);
        int minTop = (int) (sh * 0.14f);
        int maxBottom = (int) (sh * 0.91f);

        for (UiNode n : nodes) {
            if (n.isEditText() || n.top < minTop) continue;
            String l = n.cleanLabel();
            if (isSingleStoreProbe && ("为您推荐".equals(l) || "更多推荐".equals(l) || "猜你喜欢".equals(l)
                    || "附近推荐".equals(l) || l.startsWith("为您推荐"))) {
                if (n.top > minTop + 80 && n.top < maxBottom) {
                    maxBottom = n.top;
                }
            }
        }

        List<UiNode> viewNodes = new ArrayList<UiNode>();
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            if (n.top < minTop || n.bottom > maxBottom) continue;
            String l = n.label();
            if (l.isEmpty()) continue;
            viewNodes.add(n);
        }
        if (viewNodes.isEmpty()) return results;

        // 1. 提取所有价格 Token（兼容完整 "¥11.9"、"11.9元" 以及拆分节点 "¥" + "11" + ".9"）
        List<PriceToken> priceTokens = new ArrayList<PriceToken>();
        for (UiNode n : viewNodes) {
            String raw = n.label();
            if (raw.contains("免配送") || raw.contains("免运费") || raw.contains("0元配送") || raw.contains("0元起送")) {
                PriceToken dt = new PriceToken();
                dt.cx = n.centerX();
                dt.cy = n.centerY();
                dt.isDelivery = raw.contains("配送") || raw.contains("运费");
                dt.isMinOrder = raw.contains("起送");
                dt.deliveryVal = 0.0;
                priceTokens.add(dt);
            }

            // 拼接同行近邻上下文以准确分类“起送/配送/原价/券后”
            StringBuilder ctxSb = new StringBuilder(raw);
            for (UiNode sib : viewNodes) {
                if (sib == n) continue;
                if (Math.abs(sib.centerY() - n.centerY()) <= 38 && Math.abs(sib.centerX() - n.centerX()) <= 150) {
                    String sl = sib.label();
                    if (sl.length() <= 14) ctxSb.append(' ').append(sl);
                }
            }
            String ctx = ctxSb.toString();

            List<Double> foundNums = new ArrayList<Double>();
            Matcher mc = CHECKOUT_PRICE_CURRENCY_PATTERN.matcher(raw);
            while (mc.find()) {
                try {
                    double v = Double.parseDouble(mc.group(1));
                    if (v >= 0.0 && v <= 3000.0) foundNums.add(Math.round(v * 100.0) / 100.0);
                } catch (Exception ignored) {}
            }
            if (foundNums.isEmpty() && ("¥".equals(raw) || "￥".equals(raw))) {
                UiNode bestNum = null;
                int bestDx = Integer.MAX_VALUE;
                for (UiNode numNode : viewNodes) {
                    if (numNode == n) continue;
                    if (Math.abs(numNode.centerY() - n.centerY()) <= 42
                            && numNode.left >= n.left - 10 && numNode.left - n.left < bestDx
                            && BARE_PRICE_PATTERN.matcher(numNode.label()).matches()) {
                        bestDx = numNode.left - n.left;
                        bestNum = numNode;
                    }
                }
                if (bestNum != null) {
                    String combined = bestNum.label();
                    if (!combined.contains(".")) {
                        for (UiNode decNode : viewNodes) {
                            if (decNode == bestNum) continue;
                            if (Math.abs(decNode.centerY() - bestNum.centerY()) <= 38
                                    && decNode.left >= bestNum.right - 12 && decNode.left <= bestNum.right + 55
                                    && DECIMAL_PART_PATTERN.matcher(decNode.label()).matches()) {
                                combined = combined + decNode.label();
                                break;
                            }
                        }
                    }
                    try {
                        double pv = Double.parseDouble(combined);
                        if (pv >= 0.5 && pv <= 3000.0) foundNums.add(Math.round(pv * 100.0) / 100.0);
                    } catch (Exception ignored) {}
                }
            }
            if (foundNums.isEmpty() && raw.contains("元")) {
                Matcher my = CHECKOUT_PRICE_YUAN_PATTERN.matcher(raw);
                while (my.find()) {
                    try {
                        double v = Double.parseDouble(my.group(1));
                        if (v >= 0.0 && v <= 3000.0) foundNums.add(Math.round(v * 100.0) / 100.0);
                    } catch (Exception ignored) {}
                }
            }
            if (foundNums.isEmpty()) continue;

            // 识别同行“起送¥X”或“配送¥Y”
            Matcher mMin = Pattern.compile("(?:起送\\s*[¥￥]?\\s*(\\d+(?:\\.\\d{1,2})?)|(\\d+(?:\\.\\d{1,2})?)\\s*元?起送)").matcher(raw);
            if (mMin.find()) {
                try {
                    String g = mMin.group(1) != null ? mMin.group(1) : mMin.group(2);
                    PriceToken pt = new PriceToken();
                    pt.cx = n.centerX();
                    pt.cy = n.centerY();
                    pt.isMinOrder = true;
                    pt.val = Double.parseDouble(g);
                    priceTokens.add(pt);
                } catch (Exception ignored) {}
            }
            Matcher mDeliv = Pattern.compile("(?:配送费?|运费|配)\\s*[¥￥]?\\s*(\\d+(?:\\.\\d{1,2})?)").matcher(raw);
            if (mDeliv.find()) {
                try {
                    PriceToken pt = new PriceToken();
                    pt.cx = n.centerX();
                    pt.cy = n.centerY();
                    pt.isDelivery = true;
                    pt.deliveryVal = Double.parseDouble(mDeliv.group(1));
                    priceTokens.add(pt);
                } catch (Exception ignored) {}
            }
            if (raw.contains("起送") || raw.matches(".*(?:配送费?|运费|配)\\s*[¥￥]?\\s*\\d+.*")) {
                continue;
            }
            if (FULL_REDUCTION_PATTERN.matcher(raw).matches() || NEGATIVE_PRICE_PATTERN.matcher(raw).matches()) {
                continue;
            }
            boolean hasPromoExclude = containsAny(raw, new String[]{
                    "立减", "立省", "已省", "共减", "省¥", "省￥", "减¥", "减￥", "红包", "神券", "补贴", "省钱卡", "会员", "最高", "返"
            });
            boolean hasExplicitDealTag = containsAny(ctx, new String[]{
                    "券后", "到手", "拼团价", "抢购价", "秒杀价", "爆品价", "神抢手", "拼好饭"
            });
            if (hasPromoExclude && !hasExplicitDealTag) continue;

            boolean rawIsOrig = containsAny(raw, new String[]{"原价", "门市价", "划线价"});
            for (int i = 0; i < foundNums.size(); i++) {
                double val = foundNums.get(i);
                if (val < 1.0 || val > 2000.0) continue;
                PriceToken pt = new PriceToken();
                pt.val = val;
                pt.cx = n.centerX();
                pt.cy = n.centerY();
                pt.explicitPromo = hasExplicitDealTag && i == 0 && !rawIsOrig;
                pt.isOriginal = rawIsOrig || (foundNums.size() >= 2 && i > 0 && val > foundNums.get(0));
                priceTokens.add(pt);
            }
        }

        // 2. 检测是否为 2 列瀑布流（左右两半屏在同一垂直视野内均存在菜品价格 Token）
        boolean hasLeftColPrice = false;
        boolean hasRightColPrice = false;
        for (PriceToken pt : priceTokens) {
            if (pt.isMinOrder || pt.isDelivery || pt.isOriginal || pt.val < 1.0) continue;
            if (pt.cx < (int) (sw * 0.48f)) hasLeftColPrice = true;
            else if (pt.cx > (int) (sw * 0.52f)) hasRightColPrice = true;
        }
        boolean isTwoColumn = hasLeftColPrice && hasRightColPrice;
        int cardHalfH = (int) (sh * 0.12f);

        // 3. 以每个有效菜品价格为锚点，在同一列 & 卡片高度窗口内配对门店名与套餐名
        java.util.Map<String, CapturedDeal> bestByBrand = new java.util.LinkedHashMap<String, CapturedDeal>();
        for (PriceToken anchor : priceTokens) {
            if (anchor.isMinOrder || anchor.isDelivery || anchor.isOriginal || anchor.val < 1.0) continue;
            int anchorCol = isTwoColumn ? (anchor.cx < sw / 2 ? 0 : 1) : 0;

            double dishPrice = anchor.val;
            double origPrice = 0.0;
            double minOrd = 0.0;
            double delivFee = 0.0;
            for (PriceToken sib : priceTokens) {
                int sibCol = isTwoColumn ? (sib.cx < sw / 2 ? 0 : 1) : 0;
                if (sibCol != anchorCol || Math.abs(sib.cy - anchor.cy) > cardHalfH) continue;
                if (sib.isMinOrder && sib.val > 0.0) minOrd = sib.val;
                else if (sib.isDelivery) delivFee = sib.deliveryVal;
                else if (sib.isOriginal && sib.val > dishPrice) origPrice = Math.max(origPrice, sib.val);
                else if (!sib.isOriginal && sib.val > dishPrice && Math.abs(sib.cy - anchor.cy) <= 45) {
                    origPrice = Math.max(origPrice, sib.val);
                }
            }

            String matchedShopName = "";
            String matchedDishTitle = "";
            int bestShopScore = -1;

            // 以同列相邻价格锚点为自然卡片分界线，杜绝下一张卡片向上越过上一张卡片的价格去偷上一家店名！
            int minCardCenterY = anchor.cy - (int) (cardHalfH * 1.35f);
            int maxCardCenterY = anchor.cy + 90;
            for (PriceToken other : priceTokens) {
                if (other == anchor || other.isMinOrder || other.isDelivery || other.isOriginal || other.val < 1.0) continue;
                int otherCol = isTwoColumn ? (other.cx < sw / 2 ? 0 : 1) : 0;
                if (otherCol != anchorCol) continue;
                if (other.cy < anchor.cy - 55) {
                    minCardCenterY = Math.max(minCardCenterY, other.cy + 15);
                } else if (other.cy > anchor.cy + 55) {
                    maxCardCenterY = Math.min(maxCardCenterY, other.cy - 15);
                }
            }

            for (UiNode u : viewNodes) {
                int uCol = isTwoColumn ? (u.centerX() < sw / 2 ? 0 : 1) : 0;
                if (uCol != anchorCol) continue;
                if (u.centerY() < minCardCenterY || u.centerY() > maxCardCenterY) continue;
                int dy = anchor.cy - u.centerY();
                String cl = u.cleanLabel();
                if (cl.length() < 2 || cl.length() > 34) continue;
                if (cl.startsWith("¥") || cl.startsWith("￥") || BARE_PRICE_PATTERN.matcher(cl).matches()
                        || DECIMAL_PART_PATTERN.matcher(cl).matches()) continue;
                if (containsAny(cl, new String[]{
                        "综合排序", "销量最高", "速度最快", "全部筛选", "历史搜索", "搜索发现",
                        "去拼单", "一键拼单", "马上抢", "立即抢购", "去抢购", "进店", "选规格"
                })) continue;

                String candidateClean = cl
                        .replaceAll("\\s+\\d+(?:\\.\\d+)?分.*", "")
                        .replaceAll("\\s*(?:月售|已售|已拼|已抢)\\s*\\d+\\+?.*", "")
                        .replaceAll("\\s*\\d+分钟.*", "")
                        .replaceAll("\\s*\\d+(?:\\.\\d+)?km.*", "")
                        .trim();
                if (candidateClean.length() < 2) continue;

                String candNorm = normalizeBrandKey(candidateClean);
                if (isSingleStoreProbe) {
                    String shortKey = targetNormBrand.length() > 3 ? targetNormBrand.substring(0, 3) : targetNormBrand;
                    if (candNorm.contains(targetNormBrand) || targetNormBrand.contains(candNorm)
                            || (shortKey.length() >= 2 && candNorm.contains(shortKey))) {
                        int sc = 20 + (candNorm.contains(targetNormBrand) ? 10 : 0);
                        if (sc > bestShopScore) {
                            bestShopScore = sc;
                            matchedShopName = candidateClean;
                        }
                        continue;
                    }
                } else if (!isGenericBrandWord(candNorm)) {
                    int sc = 0;
                    if (containsAny(candidateClean, new String[]{
                            "店", "馆", "坊", "记", "屋", "轩", "居", "茶", "咖啡", "肠粉", "快餐", "烧腊",
                            "汉堡", "炸鸡", "面", "粉", "粥", "火锅", "烧烤", "披萨", "料理", "餐厅", "食堂", "餐饮", "大王", "世家"
                    })) {
                        sc += 10;
                    }
                    for (UiNode metaSib : viewNodes) {
                        if (metaSib == u) continue;
                        int mCol = isTwoColumn ? (metaSib.centerX() < sw / 2 ? 0 : 1) : 0;
                        if (mCol == anchorCol && Math.abs(metaSib.centerY() - u.centerY()) <= 95
                                && containsAny(metaSib.label(), new String[]{"月售", "已售", "已拼", "分", "起送", "配送", "分钟", "km", "进店"})) {
                            sc += 8;
                            break;
                        }
                    }
                    if (dy >= 0) sc += 3;
                    if (sc > bestShopScore && sc >= 8) {
                        if (!matchedShopName.isEmpty() && matchedDishTitle.isEmpty()) {
                            matchedDishTitle = matchedShopName;
                        }
                        bestShopScore = sc;
                        matchedShopName = candidateClean;
                        continue;
                    }
                }

                // 同一卡片内的另一行描述性文本作为套餐/菜品标题（如“招牌瘦肉肠+鸡蛋”）
                if (matchedDishTitle.isEmpty() && candidateClean.length() >= 3
                        && !candidateClean.equals(matchedShopName)
                        && !containsAny(candidateClean, new String[]{"月售", "已售", "已拼", "起送", "配送", "分钟", "免配"})) {
                    matchedDishTitle = candidateClean;
                }
            }

            // 单店探针兜底：若整页已是该店专属结果页（顶栏或页面上方已确认出现目标店名），将该卡片归属目标店
            if (isSingleStoreProbe && matchedShopName.isEmpty()) {
                for (UiNode topNode : viewNodes) {
                    String tn = normalizeBrandKey(topNode.cleanLabel());
                    if (!tn.isEmpty() && (tn.contains(targetNormBrand) || targetNormBrand.contains(tn))) {
                        matchedShopName = expectedShopBrand.trim();
                        break;
                    }
                }
            }
            if (matchedShopName.isEmpty()) continue;

            String coreBrand = extractCoreBrandName(matchedShopName);
            String normBrand = normalizeBrandKey(coreBrand);
            if (normBrand.length() < 2 || isGenericBrandWord(normBrand)) continue;
            if (isSingleStoreProbe && !normBrand.contains(targetNormBrand) && !targetNormBrand.contains(normBrand)) {
                continue;
            }

            String safeCity = city != null ? city.trim() : "";
            String safeMode = mode != null ? mode.trim() : "";
            CapturedDeal d = new CapturedDeal();
            d.recordKey = normBrand + "|" + safeMode + "|" + safeCity;
            d.brand = sanitizeNoPii(coreBrand);
            d.fullShopName = sanitizeNoPii(matchedShopName);
            d.branchKey = extractBranchHint(d.fullShopName);
            d.city = safeCity;
            d.place = place != null ? sanitizeNoPii(place) : "";
            d.mode = safeMode;
            String cleanDish = sanitizeNoPii(matchedDishTitle);
            d.dealTitle = !cleanDish.isEmpty() ? cleanDish : (modeDisplayName(safeMode) + "特价");
            d.finalPrice = dishPrice;
            d.originalPrice = origPrice > dishPrice ? origPrice : 0.0;
            d.minOrder = minOrd;
            d.deliveryFee = delivFee;
            d.savedAmount = (origPrice > dishPrice) ? (Math.round((origPrice - dishPrice) * 100.0) / 100.0) : 0.0;
            d.sourceType = "probe_result";
            d.priceBasis = "dish_actual";
            d.capturedAt = System.currentTimeMillis();

            CapturedDeal existing = bestByBrand.get(normBrand);
            if (existing == null || d.finalPrice < existing.finalPrice
                    || (Math.abs(d.finalPrice - existing.finalPrice) < 0.01 && anchor.explicitPromo)) {
                bestByBrand.put(normBrand, d);
            }
        }

        results.addAll(bestByBrand.values());
        java.util.Collections.sort(results, new java.util.Comparator<CapturedDeal>() {
            @Override
            public int compare(CapturedDeal a, CapturedDeal b) {
                return Double.compare(a.finalPrice, b.finalPrice);
            }
        });
        return results;
    }

    /**
     * TRIZ 只读观察方法（绝不返回 Action、物理隔离一切点击/输入/返回）：
     * 1. 最先检查 isOnCheckoutConfirmScreen（绝不被结算页顶部收货地址误触发 isDeliveryHomeScreen 而提前自毁！）；
     * 2. 在店内选菜期间持续静默等待；仅当确认已离开门店退回主首页/外卖首页/搜索结果页时关闭观察态，彻底杜绝跨店污染！
     */
    public CapturedDeal observeScreenReadOnly(String pkg, List<UiNode> nodes, int sw, int sh) {
        if (!passiveObserveActive || nodes == null || nodes.isEmpty()) return null;
        if (!isExpectedPackage(pkg)) {
            passiveObserveActive = false;
            return null;
        }
        if (sw <= 0) sw = 1080;
        if (sh <= 0) sh = 2400;

        if (isOnCheckoutConfirmScreen(nodes, sh)) {
            passiveObservedNonHome = true;
            CapturedDeal snap = extractCheckoutPriceSnapshot(
                    targetMode, coreBrandName, fullShopName, targetCity,
                    buildCleanAddressQuery(), dealTitle, nodes, sw, sh);
            if (snap != null) {
                boolean changed = (bestCapturedDeal == null
                        || Math.abs(bestCapturedDeal.finalPrice - snap.finalPrice) >= 0.01
                        || Math.abs(bestCapturedDeal.savedAmount - snap.savedAmount) >= 0.01);
                bestCapturedDeal = snap;
                if (lastOutcome != null) {
                    lastOutcome.capturedDeal = snap;
                    lastOutcome.finishedAt = System.currentTimeMillis();
                }
                if (changed) {
                    log("PASSIVE_CAPTURED_CHECKOUT price=" + snap.finalPrice + " saved=" + snap.savedAmount);
                }
                return snap;
            }
            return null;
        }

        if (isDefinitelyInsideStore(nodes, sw, sh)) {
            passiveObservedNonHome = true;
            return null;
        }

        boolean onTaobaoHome = ("taobao".equals(targetMode) || "taobao_baopintuan".equals(targetMode))
                && isTaobaoMainHome(pkg, nodes, sh);
        if ((passiveObservedNonHome || shopCardTapped)
                && (isMeituanMainHome(pkg, nodes) || onTaobaoHome
                || isDeliveryHomeScreen(nodes, sw, sh) || isOnSearchResultsPage(nodes, sw, sh))) {
            passiveObserveActive = false;
            log("PASSIVE_OBSERVE_STOPPED_LEFT_STORE");
            return null;
        }
        return null;
    }

    public NavOutcome finishWithOutcome(String resultCode, String summary, boolean enablePassiveObserve) {
        int prevStage = this.stage;
        this.stage = STAGE_DONE;
        this.passiveObserveActive = enablePassiveObserve;
        NavOutcome out = new NavOutcome();
        out.mode = targetMode;
        out.brand = coreBrandName;
        out.fullShopName = fullShopName;
        out.shopAddress = shopAddress;
        out.place = buildCleanAddressQuery();
        out.dealTitle = dealTitle;
        out.finalStage = prevStage;
        out.resultCode = resultCode != null ? resultCode : "";
        out.summary = summary != null ? summary : "";
        out.isSuccess = "checkout_done".equals(out.resultCode)
                || "store_ready".equals(out.resultCode)
                || "min_order_stop".equals(out.resultCode)
                || "passive_observe_done".equals(out.resultCode)
                || "probe_done".equals(out.resultCode);
        out.capturedDeal = bestCapturedDeal;
        out.finishedAt = System.currentTimeMillis();
        this.lastOutcome = out;
        return out;
    }

    public NavOutcome markUserReturned() {
        this.passiveObserveActive = false;
        if (this.stage < STAGE_DONE) {
            return finishWithOutcome("user_returned",
                    "已返回 bbs（领航中止于阶段 " + this.stage + "）", false);
        }
        if (this.lastOutcome == null && !this.targetMode.isEmpty() && this.bestCapturedDeal != null) {
            return finishWithOutcome("passive_observe_done",
                    "已记录「" + coreBrandName + "」" + modeDisplayName(targetMode) + "实付 ¥" + bestCapturedDeal.finalPrice,
                    false);
        }
        if (this.lastOutcome != null && this.bestCapturedDeal != null) {
            this.lastOutcome.capturedDeal = this.bestCapturedDeal;
            this.lastOutcome.finishedAt = System.currentTimeMillis();
        }
        return this.lastOutcome;
    }

    /**
     * 目标应用包名白名单校验：绝不在微信、支付宝、系统设置、银行App或来电界面上执行任何点击/输入/返回！
     */
    public boolean isExpectedPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || targetMode == null || targetMode.isEmpty()) return false;
        if ("meituan_waimai".equals(targetMode) || "meituan_pinhaofan".equals(targetMode)
                || "meituan_shenqiangshou".equals(targetMode) || "meituan".equals(targetMode)) {
            return pkg.equals("com.sankuai.meituan") || pkg.equals("com.sankuai.meituan.takeoutnew");
        }
        if ("taobao".equals(targetMode) || "taobao_baopintuan".equals(targetMode)) {
            return pkg.equals("com.taobao.taobao") || pkg.equals("me.ele");
        }
        if ("jd".equals(targetMode)) {
            return pkg.equals("com.jingdong.app.mall");
        }
        if ("dianping".equals(targetMode)) {
            return pkg.equals("com.dianping.v1");
        }
        if ("douyin".equals(targetMode)) {
            return pkg.equals("com.ss.android.ugc.lifeservices")
                    || pkg.equals("com.ss.android.ugc.aweme")
                    || pkg.equals("com.ss.android.ugc.aweme.lite");
        }
        return false;
    }

    public void log(String msg) {
        if (traceLogs.size() >= 60) {
            traceLogs.remove(0);
        }
        traceLogs.add("[S" + stage + "] " + msg);
    }

    public String getTraceText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < traceLogs.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(traceLogs.get(i));
        }
        return sb.toString();
    }

    public static String extractCoreBrandName(String rawName) {
        if (rawName == null) return "";
        String s = rawName.trim();
        s = s.replaceAll("[（(].*?[）)]", "").trim();
        int d1 = s.indexOf('·');
        int d2 = s.indexOf('•');
        int dotIdx = (d1 > 0 && d2 > 0) ? Math.min(d1, d2) : Math.max(d1, d2);
        if (dotIdx >= 2) {
            s = s.substring(0, dotIdx).trim();
        }
        int dashIdx = s.indexOf('-');
        if (dashIdx >= 2 && s.endsWith("店")) {
            s = s.substring(0, dashIdx).trim();
        }
        return s.isEmpty() ? rawName.trim() : s;
    }

    public static String extractBranchHint(String shopName) {
        if (shopName == null) return "";
        Matcher m = Pattern.compile("[（(]([^)）]+)[)）]").matcher(shopName);
        if (m.find()) {
            String inner = m.group(1).replaceAll("分?店$", "").trim();
            if (inner.length() >= 2) return inner;
        }
        return "";
    }

    private void buildSeparatedLocationTokens() {
        Set<String> specific = new LinkedHashSet<String>();
        Set<String> broad = new LinkedHashSet<String>();

        String combinedRaw = searchAddress + " " + specificPlace;
        Matcher mArea = Pattern.compile("([\\u4e00-\\u9fa5]{2,5}[市区县])").matcher(combinedRaw);
        while (mArea.find()) {
            String tok = mArea.group(1);
            broad.add(tok);
            broad.add(tok.substring(0, tok.length() - 1));
        }

        String strippedSearch = searchAddress
                .replace("[手选]", "")
                .replaceAll("^[\\u4e00-\\u9fa5]{2,5}省", "")
                .replaceAll("^[\\u4e00-\\u9fa5]{2,5}市", "")
                .replaceAll("^[\\u4e00-\\u9fa5]{2,5}[区县]", "")
                .replaceAll("^[\\u4e00-\\u9fa5]{2,5}(街道|镇|乡)", "")
                .trim();

        // 严格只用用户预设具体地标(specificPlace)生成地址匹配词，有 specificPlace 时绝不用外围街道/道路名稀释，防止匹配到5公里外同路旧地址！
        String[] specificSources = !specificPlace.isEmpty()
                ? new String[]{specificPlace}
                : (!strippedSearch.isEmpty() ? new String[]{strippedSearch} : new String[]{shopAddress, branchHint});
        for (String src : specificSources) {
            if (src == null || src.trim().isEmpty()) continue;
            String clean = src.replaceAll("[\\u4e00-\\u9fa5]{2,5}[省市区县]", " ")
                    .replaceAll("[\\u4e00-\\u9fa5]{2,5}(街道|镇|乡)", " ")
                    .replaceAll("[（()）·•,，。/\\-\\s]+", " ")
                    .trim();
            for (String p : clean.split("\\s+")) {
                String t = p.replaceAll("\\d+号.*|\\d+栋.*|\\d+楼.*|\\d+层.*|[一二三四五六七八九十\\d]+巷.*", "").trim();
                if (t.length() >= 2 && !broad.contains(t)
                        && !t.equals("中国") && !t.equals("街道") && !t.equals("附近") && !t.equals("全城")) {
                    specific.add(t);
                    if (t.length() >= 4) specific.add(t.substring(0, 4));
                    if (t.length() >= 3) specific.add(t.substring(0, 3));
                }
            }
        }
        if (specific.isEmpty() && !broad.isEmpty()) {
            specific.addAll(broad);
        }

        this.specificTokens = new ArrayList<String>(specific);
        this.broadAreaTokens = new ArrayList<String>(broad);
    }

    public String buildCleanAddressQuery() {
        String base = !specificPlace.isEmpty() ? specificPlace : "";
        if (base.isEmpty()) {
            base = searchAddress
                    .replace("[手选]", "")
                    .replaceAll("^[\\u4e00-\\u9fa5]{2,5}省", "")
                    .replaceAll("^[\\u4e00-\\u9fa5]{2,5}市", "")
                    .replaceAll("^[\\u4e00-\\u9fa5]{2,5}[区县]", "")
                    .replace("·", "")
                    .trim();
        }
        if (base.length() < 2) {
            base = searchAddress.replace("[手选]", "").replace("·", "").trim();
        }
        if (base.isEmpty()) base = shopAddress;
        return base;
    }

    public Action decideNextAction(String pkg, List<UiNode> nodes, int sw, int sh) {
        if (stage >= STAGE_DONE || nodes == null || nodes.isEmpty()) {
            return Action.waitOnly("idle");
        }
        if (sw <= 0) sw = 1080;
        if (sh <= 0) sh = 2400;

        // 0. 最优先校验是否已到达提交订单/付款确认页，立刻圆满结束（严守资金安全红线，优先于任何弹窗清理！）
        if (isOnCheckoutConfirmScreen(nodes, sh)) {
            boolean provenStore = shopCardTapped || stage >= STAGE_ENTER_CHECKOUT || hasTargetBrandOnScreen(nodes);
            if (provenStore) {
                CapturedDeal snap = extractCheckoutPriceSnapshot(
                        targetMode, coreBrandName, fullShopName, targetCity,
                        buildCleanAddressQuery(), dealTitle, nodes, sw, sh);
                if (snap != null) {
                    bestCapturedDeal = snap;
                    log("CAPTURED_CHECKOUT_AT_DONE price=" + snap.finalPrice + " saved=" + snap.savedAmount);
                }
            }
            finishWithOutcome("checkout_done",
                    "已直达「" + coreBrandName + "」付款确认页", provenStore);
            log("REACHED_CHECKOUT_CONFIRM -> DONE (proven=" + provenStore + ")");
            return Action.done("bbs领航完成：已直达下单付款页，请核对地址与金额后付款！", "checkout_done");
        }

        // 1. 清理开屏广告与阻挡首页的全屏红包/更新弹窗（设上限防止静态条幅导致45秒死循环点击！）
        if (modalDismissAttempts < 4) {
            Action dismiss = checkSplashOrBlockingModal(nodes, sw, sh);
            if (dismiss != null) {
                modalDismissAttempts++;
                log("DISMISS_MODAL (" + modalDismissAttempts + "): " + dismiss.logDetail);
                return dismiss;
            }
        }

        Action res;
        switch (stage) {
            case STAGE_ENTER_DELIVERY_TAB:
                res = stepEnterDeliveryTab(pkg, nodes, sw, sh);
                break;
            case STAGE_SYNC_ADDRESS:
                res = stepSyncAddress(pkg, nodes, sw, sh);
                break;
            case STAGE_ENTER_SUB_CHANNEL:
                res = stepEnterSubChannel(nodes, sw, sh);
                break;
            case STAGE_SEARCH_AND_OPEN:
                res = stepSearchAndOpen(nodes, sw, sh);
                break;
            case STAGE_ENTER_CHECKOUT:
                res = stepEnterCheckout(nodes, sw, sh);
                break;
            default:
                return Action.waitOnly("done");
        }
        if (res != null && res.type == Action.DONE && lastOutcome == null) {
            boolean enableObs = "store_ready".equals(res.logDetail)
                    || "checkout_done".equals(res.logDetail)
                    || "min_order_stop".equals(res.logDetail)
                    || "checkout_timeout".equals(res.logDetail);
            finishWithOutcome(res.logDetail, res.toastMessage, enableObs);
        }
        return res != null ? res : Action.waitOnly("idle");
    }

    private Action checkSplashOrBlockingModal(List<UiNode> nodes, int sw, int sh) {
        // 1. 顶部“跳过”开屏广告
        for (UiNode n : nodes) {
            String l = n.cleanLabel();
            if (l.length() <= 8 && l.contains("跳过") && n.top < sh * 0.22f && n.width() > 20) {
                return Action.tap(n, "", "skip_splash:" + l);
            }
        }
        // 2. 常见拦截弹窗文字
        String[] dismissWords = new String[]{"暂不开启", "以后再说", "暂不更新", "残忍拒绝", "下次再说", "关闭弹窗"};
        for (String w : dismissWords) {
            for (UiNode n : nodes) {
                String l = n.cleanLabel();
                if (l.length() <= 8 && l.contains(w)) {
                    return Action.tap(n, "", "dismiss:" + l);
                }
            }
        }
        // 3. 居中营销红包弹窗的关闭图标（绝不在选规格弹窗或店内页面误关规格面板！）
        boolean specSheetOpen = hasAnyExactOrSub(nodes, new String[]{"选规格", "选好了", "加入购物车", "加入清单"});
        if (!specSheetOpen
                && hasAnyExactOrSub(nodes, new String[]{"天降红包", "开心收下", "神券膨胀", "专享大额红包", "恭喜获得", "天天领红包"})) {
            for (UiNode n : nodes) {
                String l = n.cleanLabel().toLowerCase();
                String vid = n.viewId != null ? n.viewId.toLowerCase() : "";
                if ((l.equals("关闭") || l.equals("close") || l.equals("×") || l.equals("✕")
                        || vid.contains("close_btn") || vid.contains("dialog_close")
                        || vid.contains("iv_close") || vid.contains("btn_close") || vid.contains("popup_close"))
                        && !vid.contains("search")
                        && n.top > sh * 0.12f && n.bottom < sh * 0.90f
                        && n.width() > 15 && n.width() < sw * 0.22f) {
                    return Action.tap(n, "", "close_promo_modal:" + (l.isEmpty() ? vid : l));
                }
            }
        }
        return null;
    }

    private boolean isMeituanMainHome(String pkg, List<UiNode> nodes) {
        if (pkg != null && pkg.contains("takeoutnew")) return false;
        int mainMarkers = 0;
        String[] markers = new String[]{"电影/演出", "电影演出", "猫眼", "酒店民宿", "酒店/民宿", "休闲玩乐", "休闲/玩乐", "机票", "火车票", "丽人"};
        for (String m : markers) {
            if (hasAnyExactOrSub(nodes, new String[]{m})) {
                if (m.contains("电影") || "猫眼".equals(m) || m.contains("酒店")) return true;
                mainMarkers++;
            }
        }
        return mainMarkers >= 2;
    }

    private boolean isTaobaoMainHome(String pkg, List<UiNode> nodes, int sh) {
        if (pkg != null && pkg.contains("me.ele")) return false;
        boolean shangouSelected = false;
        boolean peerEcomSelected = false;
        for (UiNode n : nodes) {
            if (n.top >= (int) (sh * 0.16f)) continue;
            String raw = (n.text + " " + n.desc).trim();
            String cl = n.cleanLabel();
            if ("闪购".equals(cl) || "淘宝闪购".equals(cl)) {
                if (n.selected || raw.contains("已选中")) shangouSelected = true;
            } else if ("推荐".equals(cl) || "关注".equals(cl) || "直播".equals(cl) || "国补".equals(cl)) {
                if (n.selected || raw.contains("已选中")) peerEcomSelected = true;
            }
        }
        if (shangouSelected) return false;
        if (peerEcomSelected) return true;
        return hasAnyExactOrSub(nodes, new String[]{"拍立淘", "百亿补贴", "聚划算", "猜你喜欢", "天猫国际"});
    }

    private boolean isDefinitelyOnAddressPicker(List<UiNode> nodes, int sh) {
        // 强力反AI助手误判护栏：使用精准短语（不误伤“小美超市/小美公寓”等真实地标！）
        if (hasAnyExactOrSub(nodes, new String[]{"问问美团", "问问小美", "AI助手", "小美AI", "智能助手", "深度思考", "大家都在搜", "搜索发现", "热搜榜"})) {
            return false;
        }
        // 强标题直接放行（兼容淘宝闪购底部弹出式地址选择浮层，此时底层主导航栏仍留在节点树中！）
        if (hasAnyExactOrSub(nodes, new String[]{
                "选择收货地址", "选择配送地址", "新增收货地址", "我的收货地址",
                "重新定位", "使用当前位置", "收货地址管理", "定位到当前位置"
        })) {
            return true;
        }
        if (!isBottomMainNavPresent(nodes, sh)) {
            if (hasAnyExactOrSub(nodes, new String[]{"附近地址", "添加收货地址", "添加地址", "常用地址", "历史地址"})) {
                return true;
            }
            // 淘宝/饿了么地址页短标题必须按 cleanLabel() 精确比对，绝不误伤美团顶栏“东边新村B区，点击可选择地址”的朗读后缀！
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                String cl = n.cleanLabel();
                if ("选择地址".equals(cl) || "切换地址".equals(cl) || "我的地址".equals(cl)
                        || "管理地址".equals(cl) || "送餐地址".equals(cl) || "新增地址".equals(cl)
                        || "收货地址".equals(cl)) {
                    return true;
                }
            }
        }
        // 兼容美团/淘宝/饿了么点击“请输入收货地址”后弹出的全屏地址搜索子页（仅有城市+小区/写字楼/学校输入框+取消，无“选择收货地址”标题！）
        for (UiNode n : nodes) {
            if (!n.isEditText() || n.top < 20 || n.bottom > (int) (sh * 0.38f)) continue;
            String meta = (n.hint + " " + n.desc + " " + n.viewId).toLowerCase();
            if (containsAny(meta, new String[]{"收货地址", "配送地址", "小区", "写字楼", "学校", "大厦", "地点", "addr", "address", "location", "poi_search"})
                    && !containsAny(meta, new String[]{"商家", "美食", "商品", "店铺", "外卖"})) {
                return true;
            }
        }
        return false;
    }

    private boolean isOnAddAddressForm(List<UiNode> nodes) {
        return hasAnyExactOrSub(nodes, new String[]{"保存地址", "保存并使用", "门牌号", "设为默认地址"});
    }

    public static boolean isOnCheckoutConfirmScreen(List<UiNode> nodes) {
        return isOnCheckoutConfirmScreen(nodes, 2400);
    }

    public static boolean isOnCheckoutConfirmScreen(List<UiNode> nodes, int sh) {
        if (nodes == null || nodes.isEmpty()) return false;
        if (sh <= 0) sh = 2400;
        int bottomBarMinTop = (int) (sh * 0.72f);
        for (UiNode n : nodes) {
            String raw = ((n.text != null ? n.text : "") + " " + (n.desc != null ? n.desc : "")).trim();
            if (raw.isEmpty()) continue;
            for (String kw : CHECKOUT_CONFIRM_STRICT) {
                if (raw.contains(kw)) {
                    // 仅对“免密”类防误伤门店促销条（如“开通免密立减3元”），对“提交订单/确认订单/去付款/立即支付”零豁免！
                    if (("免密".equals(kw) || "免密支付".equals(kw) || "先用后付".equals(kw) || "先享后付".equals(kw))
                            && containsAny(raw, new String[]{"立减", "满减", "红包", "优惠", "开通"})) {
                        continue;
                    }
                    return true;
                }
            }
            // 对支付渠道词（如美团月付/抖音支付/微信支付）与“支付 ¥11.9”类直付按钮：
            // 必须位于底栏操作区 (top >= 0.72*sh) 且不含促销词（立减/满减/红包/返/开通/首绑/抢/折），彻底杜绝首页/店内“美团月付”标签误触发提前停机！
            if (n.top >= bottomBarMinTop
                    && !containsAny(raw, new String[]{"立减", "满减", "优惠", "红包", "享", "开通", "首绑", "返", "抢", "最高", "折"})) {
                if (PAY_AMOUNT_PATTERN.matcher(raw).find()) {
                    return true;
                }
                for (String pm : PAY_METHOD_PROMO_SENSITIVE) {
                    if (raw.contains(pm)) return true;
                }
            }
        }
        return false;
    }

    private boolean isBottomMainNavPresent(List<UiNode> nodes, int sh) {
        boolean hasHome = false;
        boolean hasPeer = false;
        for (UiNode n : nodes) {
            if (n.top < (int) (sh * 0.84f)) continue;
            String cl = n.cleanLabel();
            if ("首页".equals(cl)) hasHome = true;
            else if ("我的".equals(cl) || "订单".equals(cl) || "购物车".equals(cl) || "消息".equals(cl) || "发现".equals(cl)) {
                hasPeer = true;
            }
        }
        return hasHome && hasPeer;
    }

    private boolean isDeliveryHomeScreen(List<UiNode> nodes, int sw, int sh) {
        if (isBottomMainNavPresent(nodes, sh)) return true;
        if (findTopDeliveryAddressNode(nodes, sw, sh) != null) return true;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            String cl = n.cleanLabel();
            if (cl.length() > 8) continue;
            if ("拼好饭".equals(cl) || "神抢手".equals(cl) || "天天神券".equals(cl) || "美食外卖".equals(cl)
                    || "拼好饭爆品".equals(cl) || "搜拼好饭".equals(cl) || "神抢手爆品".equals(cl)
                    || "爆品团".equals(cl) || "超值爆品".equals(cl) || "超值爆品团".equals(cl)
                    || "品质外卖".equals(cl) || "秒送好物".equals(cl) || "淘宝闪购".equals(cl)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 精准识别“搜索结果列表页”（进店前一步），杜绝把真实外卖首页或店内菜品标签误判成搜索结果页！
     */
    private boolean isOnSearchResultsPage(List<UiNode> nodes, int sw, int sh) {
        if (isMeituanMainHome("", nodes) || isDeliveryHomeScreen(nodes, sw, sh)) {
            return false;
        }
        // 仅在顶部筛选栏区域(8%~38%)且为短标签(<=6字)才认排序栏，绝不误认店内菜品徽章“门店销量最高”！
        int filterHits = 0;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            if (n.top < (int) (sh * 0.08f) || n.bottom > (int) (sh * 0.38f)) continue;
            String cl = n.cleanLabel();
            if (cl.isEmpty() || cl.length() > 6) continue;
            if ("综合排序".equals(cl) || "智能排序".equals(cl) || "默认排序".equals(cl)
                    || "销量最高".equals(cl) || "距离最近".equals(cl) || "离我最近".equals(cl)
                    || "速度最快".equals(cl) || "好评优先".equals(cl) || "评分最高".equals(cl)
                    || "人气最高".equals(cl) || "筛选条件".equals(cl) || "综合推荐".equals(cl)) {
                return true;
            }
            if ("综合".equals(cl) || "销量".equals(cl) || "距离".equals(cl)
                    || "筛选".equals(cl) || "好评".equals(cl) || "速度".equals(cl)) {
                filterHits++;
            }
        }
        if (filterHits >= 2) return true;

        // 兜底识别：非外卖首页且没有店内菜单/购物车栏，列表区出现>=2条不同高度的门店“月售+分钟/起送”卡片
        if (!hasAnyExactOrSub(nodes, new String[]{"点菜", "点餐", "购物车", "去结算", "领券结算", "差¥", "差￥"})) {
            int firstY = -1;
            int cardRows = 0;
            for (UiNode n : nodes) {
                if (n.top < (int) (sh * 0.16f) || n.bottom > (int) (sh * 0.80f)) continue;
                String l = n.label();
                if (l.contains("月售") && (l.contains("分钟") || l.contains("起送") || l.contains("配送"))) {
                    if (firstY < 0 || Math.abs(n.centerY() - firstY) >= 180) {
                        cardRows++;
                        if (firstY < 0) firstY = n.centerY();
                    }
                }
            }
            if (cardRows >= 2) return true;
        }
        return false;
    }

    /**
     * 精准识别“真正已进入门店/单品页”（绝不把搜索结果列表页或外卖首页误认成店内！）
     */
    private boolean isDefinitelyInsideStore(List<UiNode> nodes, int sw, int sh) {
        if (isOnCheckoutConfirmScreen(nodes, sh)) return true;
        if (isOnSearchResultsPage(nodes, sw, sh) || isBottomMainNavPresent(nodes, sh) || isDefinitelyOnAddressPicker(nodes, sh)) {
            return false;
        }
        if (hasAnyExactOrSub(nodes, new String[]{
                "点菜", "点餐", "购物车", "去结算", "领券结算", "一键结算", "立即结算",
                "加入购物车", "加入清单", "选规格", "选好了", "另需配送费", "未选购商品", "买单"
        })) {
            return true;
        }
        // 拼单/抢购等单品购买按钮：仅在已点进门店或当前不在顶部搜索输入/结果页时才判定已进店，避免被搜索页广告卡片误触发！
        boolean onSearchInputOrSubmitBar = (findTopSafeEditText(nodes, sh, false) != null
                || findTopRightSearchSubmitButton(nodes, sw, sh) != null
                || hasAnyExactOrSub(nodes, new String[]{"历史搜索", "搜索历史", "猜你想搜", "搜索发现"}));
        if ((shopCardTapped || !onSearchInputOrSubmitBar) && hasAnyExactOrSub(nodes, new String[]{
                "去拼单", "一键拼单", "立即抢购", "马上抢", "立即购买", "领券购买", "去下单"
        })) {
            return true;
        }
        // 底部购物车栏显示“差¥20起送 / ¥15起送 / 去凑单”
        for (UiNode n : nodes) {
            if (n.top > (int) (sh * 0.78f)) {
                String cl = n.cleanLabel();
                if (cl.contains("起送") || cl.contains("差¥") || cl.contains("差￥") || cl.contains("去凑单")) {
                    return true;
                }
            }
        }
        // 门店顶部 Tab 组合（评价 + 商家/商品/菜单/团购）
        return hasAnyExactOrSub(nodes, new String[]{"评价"})
                && hasAnyExactOrSub(nodes, new String[]{"商家", "商品", "菜单", "团购", "优惠"});
    }

    /**
     * 严格判定“停留在上次浏览的旧门店页”（即使旧店内自带放大镜搜索图标也能精准逃逸；绝不误退外卖首页/主首页/我的页！）
     */
    private boolean isInsideOldStoreToEscape(List<UiNode> nodes, int sw, int sh) {
        if (isMeituanMainHome("", nodes) || isDeliveryHomeScreen(nodes, sw, sh) || isOnSearchResultsPage(nodes, sw, sh)) {
            return false;
        }
        if (hasAnyExactOrSub(nodes, new String[]{"点菜", "点餐", "另需配送费", "未选购商品"})) {
            return true;
        }
        // 仅当底部非主导航栏时，底栏出现“购物车 / 差¥起送”才属于店内页
        for (UiNode n : nodes) {
            if (n.top > (int) (sh * 0.78f)) {
                String cl = n.cleanLabel();
                if (cl.contains("购物车") || cl.contains("差¥") || cl.contains("差￥")) {
                    return true;
                }
            }
        }
        // 门店顶部 Tab：评价 + 商家/商品
        boolean hasReviewTab = false;
        boolean hasMerchantTab = false;
        for (UiNode n : nodes) {
            if (n.top < (int) (sh * 0.14f) || n.bottom > (int) (sh * 0.52f)) continue;
            String cl = n.cleanLabel();
            if ("评价".equals(cl) || cl.startsWith("评价")) hasReviewTab = true;
            if ("商家".equals(cl) || "商品".equals(cl) || "菜单".equals(cl)) hasMerchantTab = true;
        }
        return hasReviewTab && hasMerchantTab;
    }

    private boolean hasTargetBrandOnScreen(List<UiNode> nodes) {
        if (coreBrandName == null || coreBrandName.isEmpty()) return false;
        String shortKey = coreBrandName.length() > 3 ? coreBrandName.substring(0, 3) : coreBrandName;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            String l = n.cleanLabel();
            if (l.contains(coreBrandName) || (shortKey.length() >= 2 && l.contains(shortKey))) {
                return true;
            }
        }
        return false;
    }

    private Action stepEnterDeliveryTab(String pkg, List<UiNode> nodes, int sw, int sh) {
        enterTabTicks++;
        boolean isMtMode = "meituan_pinhaofan".equals(targetMode)
                || "meituan_shenqiangshou".equals(targetMode)
                || "meituan_waimai".equals(targetMode);
        boolean isTbMode = "taobao_baopintuan".equals(targetMode) || "taobao".equals(targetMode);
        boolean isJdMode = "jd".equals(targetMode);

        // 0. 防热启动卡在上次浏览的旧门店页或旧搜索结果页（如上次看的“霸碗盖码饭”）：
        // 绝不误判真实外卖首页（已由 isInsideOldStoreToEscape & isOnSearchResultsPage 严密排除！）
        if (backEscapeAttempts < 3
                && (isInsideOldStoreToEscape(nodes, sw, sh)
                || (isOnSearchResultsPage(nodes, sw, sh) && !hasTargetBrandOnScreen(nodes)))) {
            backEscapeAttempts++;
            if (enterTabTicks > 0) enterTabTicks--;
            log("S0_ESCAPE_OLD_PAGE (" + backEscapeAttempts + ")");
            return Action.pressBack("bbs领航：正在退出上次浏览的旧页面...", "s0_escape_old_page");
        }

        if (isMtMode) {
            // 严格修复：只要还在美团主App首页（含电影/演出、酒店民宿），绝不允许跳过点「外卖」！
            if (isMeituanMainHome(pkg, nodes)) {
                UiNode waimaiBtn = findExactChannelButton(nodes, new String[]{"外卖", "美团外卖"}, sh, false);
                if (waimaiBtn != null) {
                    log("CLICK_MEITUAN_WAIMAI_TAB at (" + waimaiBtn.centerX() + "," + waimaiBtn.centerY() + ")");
                    return Action.tap(waimaiBtn, "bbs领航 1/4：已进入美团外卖，正在核对预设地址...", "enter_mt_waimai");
                }
            } else {
                // 独立美团外卖 App 也必须确认开屏已结束（页面已渲染出有效内容），绝不在开屏图就跳过地址与子频道！
                boolean takeoutReady = (pkg != null && pkg.contains("takeoutnew"))
                        && (nodes.size() >= 3 && (findTopDeliveryAddressNode(nodes, sw, sh) != null
                        || findTopSearchBarTrigger(nodes, sw, sh) != null
                        || hasAnyExactOrSub(nodes, new String[]{"拼好饭", "神抢手", "天天神券", "美食外卖", "起送", "配送费"})));
                if (takeoutReady
                        || isDefinitelyOnAddressPicker(nodes, sh)
                        || hasAnyExactOrSub(nodes, new String[]{"拼好饭", "神抢手", "天天神券", "美食外卖", "起送", "配送费"})) {
                    stage = STAGE_SYNC_ADDRESS;
                    backEscapeAttempts = 0;
                    log("IN_MEITUAN_WAIMAI -> STAGE_SYNC_ADDRESS");
                    return stepSyncAddress(pkg, nodes, sw, sh);
                }
                if (pkg == null || !pkg.contains("takeoutnew")) {
                    UiNode waimaiBtn = findExactChannelButton(nodes, new String[]{"外卖", "美团外卖"}, sh, false);
                    if (waimaiBtn != null) {
                        log("CLICK_WAIMAI_FALLBACK");
                        return Action.tap(waimaiBtn, "bbs领航 1/4：已进入美团外卖...", "enter_mt_waimai_fb");
                    }
                }
            }
        } else if (isTbMode) {
            if (deliveryTabTapAttempts > 0) ticksSinceDeliveryTabTap++;
            boolean alreadySelectedShangou = false;
            boolean explicitlyUnselectedShangou = false;
            boolean shangouTabVisible = false;
            boolean peerEcomTabSelected = false;
            for (UiNode n : nodes) {
                String raw = (n.text + " " + n.desc).trim();
                String cl = n.cleanLabel();
                if ("闪购".equals(cl) || "淘宝闪购".equals(cl)) {
                    shangouTabVisible = true;
                    if (n.selected || raw.contains("已选中")) {
                        alreadySelectedShangou = true;
                    } else if (raw.contains("未选中")) {
                        explicitlyUnselectedShangou = true;
                    }
                } else if (n.top < (int) (sh * 0.16f)
                        && ("推荐".equals(cl) || "关注".equals(cl) || "直播".equals(cl) || "国补".equals(cl))) {
                    if (n.selected || raw.contains("已选中")) {
                        peerEcomTabSelected = true;
                    }
                }
            }
            if (peerEcomTabSelected && !alreadySelectedShangou) {
                explicitlyUnselectedShangou = true;
            }
            boolean onTbMainEcom = isTaobaoMainHome(pkg, nodes, sh);
            // 仅高置信闪购页面特征才可认定已进入闪购（绝不把淘宝主电商首页的百亿补贴/信息流“起送”误判成已进闪购！）
            boolean strongShangouPage = !onTbMainEcom && (
                    hasAnyExactOrSub(nodes, new String[]{"爆品团", "超值爆品", "爆款团", "美食外卖"})
                    || findTopDeliveryAddressNode(nodes, sw, sh) != null
                    || (!shangouTabVisible && hasAnyExactOrSub(nodes, new String[]{"起送", "配送费", "点外卖"}))
            );
            boolean eleReady = (pkg != null && pkg.contains("me.ele"))
                    && (nodes.size() >= 3 && (findTopDeliveryAddressNode(nodes, sw, sh) != null
                    || findTopSearchBarTrigger(nodes, sw, sh) != null
                    || hasAnyExactOrSub(nodes, new String[]{"爆品团", "美食外卖", "起送", "配送费"})));
            if (eleReady
                    || alreadySelectedShangou
                    || isDefinitelyOnAddressPicker(nodes, sh)
                    || (!explicitlyUnselectedShangou && strongShangouPage)
                    || (deliveryTabTapAttempts >= 1 && ticksSinceDeliveryTabTap >= 2 && !explicitlyUnselectedShangou && !onTbMainEcom)) {
                stage = STAGE_SYNC_ADDRESS;
                backEscapeAttempts = 0;
                log("IN_TAOBAO_SHANGOU -> STAGE_SYNC_ADDRESS");
                return stepSyncAddress(pkg, nodes, sw, sh);
            }
            if (pkg == null || !pkg.contains("me.ele")) {
                // 点击「闪购」后给 Weex 2拍水合缓冲时间，绝不连续重击「闪购」触发刷新回顶！
                if (deliveryTabTapAttempts > 0 && ticksSinceDeliveryTabTap < 2) {
                    return Action.waitOnly("wait_tb_shangou_hydrate");
                }
                if (deliveryTabTapAttempts < 2) {
                    UiNode sgBtn = findExactChannelButton(nodes, new String[]{"闪购", "淘宝闪购", "外卖", "饿了么", "小时达"}, sh, false);
                    if (sgBtn != null) {
                        deliveryTabTapAttempts++;
                        ticksSinceDeliveryTabTap = 0;
                        log("CLICK_TB_SHANGOU (" + deliveryTabTapAttempts + "): " + sgBtn.label() + " at (" + sgBtn.centerX() + "," + sgBtn.centerY() + ")");
                        return Action.tap(sgBtn, "bbs领航 1/4：已进入淘宝闪购，正在核对预设地址...", "enter_tb_shangou");
                    }
                }
            }
        } else if (isJdMode) {
            if (isDefinitelyOnAddressPicker(nodes, sh)
                    || hasAnyExactOrSub(nodes, new String[]{"品质外卖", "秒送好物", "京东外卖", "起送"})) {
                stage = STAGE_SYNC_ADDRESS;
                backEscapeAttempts = 0;
                log("IN_JD_MIAOSONG -> STAGE_SYNC_ADDRESS");
                return stepSyncAddress(pkg, nodes, sw, sh);
            }
            UiNode jdBtn = findExactChannelButton(nodes, new String[]{"秒送", "京东秒送", "外卖", "小时达"}, sh, false);
            if (jdBtn != null) {
                log("CLICK_JD_MIAOSONG: " + jdBtn.label() + " at (" + jdBtn.centerX() + "," + jdBtn.centerY() + ")");
                return Action.tap(jdBtn, "bbs领航 1/4：已进入京东秒送，正在核对预设地址...", "enter_jd_miaosong");
            }
        }

        // 通用热启动回首页兜底（美团/淘宝/京东停在「我的/订单/购物车」页时，点底部「首页」Tab；若连首页Tab都没有且为淘宝子页则按返回键）
        if (enterTabTicks >= 2 && backEscapeAttempts < 2) {
            for (UiNode n : nodes) {
                if ("首页".equals(n.cleanLabel()) && n.top > (int) (sh * 0.84f) && !n.selected && !n.label().contains("已选中")) {
                    backEscapeAttempts++;
                    log("CLICK_BOTTOM_HOME_TAB at (" + n.centerX() + "," + n.centerY() + ")");
                    return Action.tap(n, "", "back_to_home_tab");
                }
            }
            if (isTbMode && !isBottomMainNavPresent(nodes, sh)) {
                backEscapeAttempts++;
                log("TB_PRESS_BACK_TO_HOME (" + backEscapeAttempts + ")");
                return Action.pressBack("", "tb_escape_old_page");
            }
        }

        if (enterTabTicks == 3 || enterTabTicks == 7) {
            logScreenSnapshot("S0", nodes, sh);
        }
        // 任务导向防乱跳：如果超过8拍仍停在美团主首页或淘宝电商首页（未进入外卖/闪购），立刻停止并记录快照，绝不强行乱跳淘宝电商搜索或死循环！
        if (enterTabTicks >= 8) {
            logScreenSnapshot("S0_ABORT", nodes, sh);
            log("STAGE0_ABORT_NO_DELIVERY_TAB -> DONE");
            return Action.done("bbs领航：当前页面未找到外卖/闪购入口，请手动点进外卖后搜「" + coreBrandName + "」", "s0_abort");
        }
        return Action.waitOnly("wait_enter_delivery_tab");
    }

    private Action stepSyncAddress(String pkg, List<UiNode> nodes, int sw, int sh) {
        if (searchAddress.isEmpty() && shopAddress.isEmpty() && specificPlace.isEmpty()) {
            stage = STAGE_ENTER_SUB_CHANNEL;
            return stepEnterSubChannel(nodes, sw, sh);
        }
        // 安全兜底：如果意外回到美团主首页或淘宝主电商首页，绝不在主首页找地址（避免点到电影/百亿补贴/主电商搜索）
        boolean isTbMode = "taobao_baopintuan".equals(targetMode) || "taobao".equals(targetMode);
        if (isMeituanMainHome(pkg, nodes) || (isTbMode && isTaobaoMainHome(pkg, nodes, sh))) {
            enterTabTicks = 0;
            deliveryTabTapAttempts = 0;
            stage = STAGE_ENTER_DELIVERY_TAB;
            log("BACK_TO_MAIN_HOME -> RETRY STAGE_ENTER_DELIVERY_TAB");
            return stepEnterDeliveryTab(pkg, nodes, sw, sh);
        }

        addrTicks++;
        if (addrTicks > 14) {
            // 严防滞留在地址选择页直接进搜索阶段把“餐馆店名”输进地址搜索框！先返回退出地址页！
            if ((isDefinitelyOnAddressPicker(nodes, sh) || isOnAddAddressForm(nodes)) && addrBackEscapeAttempts < 2) {
                addrBackEscapeAttempts++;
                log("S1_TIMEOUT_EXIT_ADDR_PICKER (" + addrBackEscapeAttempts + ")");
                return Action.pressBack("", "exit_addr_picker_timeout");
            }
            logScreenSnapshot("S1_TIMEOUT", nodes, sh);
            stage = STAGE_ENTER_SUB_CHANNEL;
            log("STAGE1_TIMEOUT -> STAGE_ENTER_SUB_CHANNEL");
            return stepEnterSubChannel(nodes, sw, sh);
        }

        // 1. 若处于“新增收货地址”表单页，补填门牌并保存
        if (isOnAddAddressForm(nodes)) {
            for (UiNode n : nodes) {
                if (n.isEditText() && n.label().isEmpty()
                        && containsAny(n.hint, new String[]{"门牌", "楼层", "详细"})) {
                    log("FILL_DOOR_NUMBER");
                    return Action.setText(n, "附近自取点", false, "", "fill_door_num");
                }
            }
            UiNode saveBtn = findExactChannelButton(nodes, new String[]{"保存并使用", "保存地址", "确定", "保存"}, sh, false);
            if (saveBtn != null) {
                addrSelectionTapped = true;
                log("SAVE_NEW_ADDRESS");
                return Action.tap(saveBtn, "bbs领航 2/4：已保存预设收货地址！", "save_new_addr");
            }
            return Action.waitOnly("wait_add_addr_form");
        }

        boolean onPicker = isDefinitelyOnAddressPicker(nodes, sh);

        // 2. 已经选完地址并返回了外卖首页 -> 推进到下一阶段！若地址页正在关闭动画中，等待1拍绝不连点！
        if (addrSelectionTapped) {
            if (!onPicker) {
                stage = STAGE_ENTER_SUB_CHANNEL;
                log("ADDRESS_SWITCH_COMPLETE -> STAGE_ENTER_SUB_CHANNEL");
                return stepEnterSubChannel(nodes, sw, sh);
            }
            return Action.waitOnly("wait_addr_picker_close");
        }

        // 3. 还在外卖首页（绝不能把地址输入到首页搜索栏或AI助手！）
        if (!onPicker) {
            UiNode topAddr = findTopDeliveryAddressNode(nodes, sw, sh);
            if (topAddr != null) {
                String curAddr = topAddr.cleanLabel();
                if (matchesSpecificTargetLocation(curAddr)) {
                    stage = STAGE_ENTER_SUB_CHANNEL;
                    log("TOP_ADDR_ALREADY_MATCHED: " + curAddr);
                    return stepEnterSubChannel(nodes, sw, sh);
                }
                if (addrOpenAttempts < 3) {
                    addrOpenAttempts++;
                    log("TAP_TOP_ADDR (" + addrOpenAttempts + "): " + curAddr + " at (" + topAddr.centerX() + "," + topAddr.centerY() + ")");
                    return Action.tap(topAddr, "bbs领航 2/4：正在切换预设地址「" + buildCleanAddressQuery() + "」...", "open_addr_picker");
                }
            }
            if (addrTicks == 2 || addrTicks == 4) {
                logScreenSnapshot("S1_ADDR", nodes, sh);
            }
            if (addrTicks >= 5 || addrOpenAttempts >= 3) {
                stage = STAGE_ENTER_SUB_CHANNEL;
                log("NO_ADDR_PICKER_OPENED -> STAGE_ENTER_SUB_CHANNEL");
                return stepEnterSubChannel(nodes, sw, sh);
            }
            return Action.waitOnly("wait_top_addr_node");
        }

        // 4. 确认已在【选择收货地址】页面或地址搜索子页内！
        String query = buildCleanAddressQuery();
        if (addrQueryTyped) {
            addrQueryWaitTicks++;
            UiNode addrEditCheck = findTopSafeEditText(nodes, sh, true);
            boolean addrInputConfirmed = (addrEditCheck == null) || editTextContainsQuery(addrEditCheck, query);
            // 仅在输入框确认已落字或已收起时才允许第3拍降级选首条候选，绝不在输入失败时乱点无关旧地址/常用地址/电话行！
            UiNode suggestion = findBestAddressSuggestion(nodes, sw, sh, addrInputConfirmed && addrQueryWaitTicks >= 3);
            if (suggestion != null) {
                addrSelectionTapped = true;
                log("TAP_ADDR_SUGGESTION: " + suggestion.label());
                return Action.tap(suggestion, "bbs领航 2/4：已按预设地址定位「" + suggestion.label() + "」", "pick_addr_poi");
            }
            // 自愈：首次输入等待1拍让联想POI返回；若仍未出匹配POI且输入框仍未含预设词（淘宝/Weex吞字），先物理聚焦再立刻下一拍临时粘贴！
            int neededWait = (addrTypeAttempts <= 1) ? 2 : 1;
            if (addrQueryWaitTicks >= neededWait && addrEditCheck != null && !query.isEmpty()
                    && !editTextContainsQuery(addrEditCheck, query) && addrTypeAttempts < 3) {
                addrTypeAttempts++;
                addrQueryWaitTicks = 0;
                if (addrTypeAttempts == 2) {
                    log("ADDR_EDIT_NOT_FILLED -> FOCUS_TAP (2)");
                    return Action.tap(addrEditCheck, "", "focus_addr_edit_physical");
                } else {
                    log("ADDR_EDIT_RETRY_FORCE_PASTE (3): " + query);
                    return Action.setTextForcePaste(addrEditCheck, query, false, "bbs领航 2/4：正在填入预设地址「" + query + "」...", "type_addr_paste");
                }
            }
            return Action.waitOnly("wait_addr_suggestions");
        }

        // 4a. 优先在【我的收货地址】里找真正命中具体预设地标的常用收货地址
        UiNode bestSaved = findBestSavedCommonAddress(nodes, sh);
        if (bestSaved != null) {
            addrSelectionTapped = true;
            log("TAP_SAVED_COMMON_ADDR (matched preset)");
            return Action.tap(bestSaved, "bbs领航 2/4：已选中预设地附近的常用地址！", "pick_saved_addr");
        }

        // 4b. 附近无常用地址 -> 仅在地址页顶部合法地址输入框内填入预设地址！
        if (!query.isEmpty()) {
            UiNode addrEdit = findTopSafeEditText(nodes, sh, true);
            if (addrEdit != null) {
                addrQueryTyped = true;
                addrTypeAttempts = 1;
                addrQueryWaitTicks = 0;
                log("TYPE_ADDR_QUERY (1): " + query);
                return Action.setText(addrEdit, query, false, "bbs领航 2/4：正在搜索预设地址「" + query + "」...", "type_addr");
            }
            UiNode searchTrigger = findStrictAddressSearchTrigger(nodes, sh);
            if (searchTrigger != null) {
                log("TAP_ADDR_SEARCH_TRIGGER: " + searchTrigger.label());
                return Action.tap(searchTrigger, "", "open_addr_search_input");
            }
        }
        return Action.waitOnly("wait_in_addr_picker");
    }

    private Action stepEnterSubChannel(List<UiNode> nodes, int sw, int sh) {
        subChannelTicks++;
        if ("meituan_pinhaofan".equals(targetMode)) {
            UiNode btn = findExactChannelButton(nodes, new String[]{"拼好饭", "美团拼好饭", "去拼饭"}, sh, subChannelTapAttempts > 0);
            if (hasAnyExactOrSub(nodes, new String[]{"拼单成功", "拼好饭爆品", "搜拼好饭", "一人也免运费"})
                    || (subChannelTapAttempts > 0 && btn == null)) {
                stage = STAGE_SEARCH_AND_OPEN;
                log("IN_PINHAOFAN -> STAGE_SEARCH_AND_OPEN");
                return stepSearchAndOpen(nodes, sw, sh);
            }
            if (btn != null && subChannelTapAttempts < 2) {
                subChannelTapAttempts++;
                log("CLICK_PINHAOFAN (" + subChannelTapAttempts + "): " + btn.label());
                return Action.tap(btn, "bbs领航 3/4：正在进入【拼好饭】...", "enter_pinhaofan");
            }
        } else if ("meituan_shenqiangshou".equals(targetMode)) {
            UiNode btn = findExactChannelButton(nodes, new String[]{"神抢手", "美团神抢手"}, sh, subChannelTapAttempts > 0);
            if (hasAnyExactOrSub(nodes, new String[]{"神抢手爆品", "神抢手直播"})
                    || (subChannelTapAttempts > 0 && btn == null)) {
                stage = STAGE_SEARCH_AND_OPEN;
                log("IN_SHENQIANGSHOU -> STAGE_SEARCH_AND_OPEN");
                return stepSearchAndOpen(nodes, sw, sh);
            }
            if (btn != null && subChannelTapAttempts < 2) {
                subChannelTapAttempts++;
                log("CLICK_SHENQIANGSHOU (" + subChannelTapAttempts + "): " + btn.label());
                return Action.tap(btn, "bbs领航 3/4：正在进入【神抢手】...", "enter_shenqiangshou");
            }
        } else if ("taobao_baopintuan".equals(targetMode)) {
            UiNode btn = findExactChannelButton(nodes, new String[]{"爆品团", "超值爆品团", "大牌爆品", "超值爆品", "爆款团", "天天爆品", "超级爆品"}, sh, subChannelTapAttempts > 0);
            if (hasAnyExactOrSub(nodes, new String[]{"爆品团专享", "搜爆品", "爆品热卖"})
                    || (subChannelTapAttempts > 0 && (btn == null || hasAnyExactOrSub(nodes, new String[]{"超值爆品团"})))) {
                stage = STAGE_SEARCH_AND_OPEN;
                backEscapeAttempts = 0;
                log("IN_BAOPINTUAN -> STAGE_SEARCH_AND_OPEN");
                return stepSearchAndOpen(nodes, sw, sh);
            }
            if (btn != null && subChannelTapAttempts < 2) {
                subChannelTapAttempts++;
                log("CLICK_BAOPINTUAN (" + subChannelTapAttempts + "): " + btn.label());
                return Action.tap(btn, "bbs领航 3/4：正在进入【淘宝爆品团】...", "enter_baopintuan");
            }
        } else if ("jd".equals(targetMode)) {
            if (hasAnyExactOrSub(nodes, new String[]{"搜品质外卖", "外卖商家"})) {
                stage = STAGE_SEARCH_AND_OPEN;
                backEscapeAttempts = 0;
                return stepSearchAndOpen(nodes, sw, sh);
            }
            UiNode btn = findExactChannelButton(nodes, new String[]{"品质外卖", "外卖"}, sh, subChannelTapAttempts > 0);
            boolean validJdTile = btn != null && btn.top >= (int) (sh * 0.14f) && btn.bottom <= (int) (sh * 0.70f);
            if (validJdTile && subChannelTapAttempts < 2) {
                subChannelTapAttempts++;
                log("CLICK_JD_WAIMAI (" + subChannelTapAttempts + "): " + btn.label());
                return Action.tap(btn, "bbs领航 3/4：正在进入【京东品质外卖】...", "enter_jd_waimai");
            }
            if (!validJdTile && subChannelTapAttempts > 0) {
                stage = STAGE_SEARCH_AND_OPEN;
                backEscapeAttempts = 0;
                log("JD_WAIMAI_OPENED -> STAGE_SEARCH_AND_OPEN");
                return stepSearchAndOpen(nodes, sw, sh);
            }
        }

        if (subChannelTicks == 3) {
            logScreenSnapshot("S2", nodes, sh);
        }
        if ("meituan_waimai".equals(targetMode) || "taobao".equals(targetMode)) {
            stage = STAGE_SEARCH_AND_OPEN;
            backEscapeAttempts = 0;
            log("PROCEED_TO_SEARCH_STAGE");
            return stepSearchAndOpen(nodes, sw, sh);
        }
        if (subChannelTicks >= 5) {
            // 探针模式硬能力隔离：若未能进入拼好饭/神抢手/爆品团，绝不静默降级去抓普通外卖冒充特价频道！
            if (taskIntent != INTENT_ORDER_NAV) {
                logScreenSnapshot("S2_PROBE_NO_SUBCHANNEL", nodes, sh);
                log("PROBE_SUBCHANNEL_NOT_FOUND_ABORT -> DONE");
                return Action.done("bbs探价：当前页面未找到" + modeDisplayName(targetMode) + "入口", "subchannel_not_found");
            }
            // 若未能点进特价子频道，降级进普通搜店前必须无条件关闭自动加购结算（绝不在普通外卖店误买正价菜或误点残留购物车！）
            if (subChannelTapAttempts == 0 && autoAdvanceCheckout) {
                autoAdvanceCheckout = false;
                log("SUBCHANNEL_NOT_FOUND -> SAFE_FALLBACK_DISABLE_AUTO_CHECKOUT");
            }
            stage = STAGE_SEARCH_AND_OPEN;
            backEscapeAttempts = 0;
            log("PROCEED_TO_SEARCH_STAGE");
            return stepSearchAndOpen(nodes, sw, sh);
        }
        return Action.waitOnly("wait_sub_channel");
    }

    private Action stepSearchAndOpen(List<UiNode> nodes, int sw, int sh) {
        searchTicks++;
        if (searchTicks > 18) {
            logScreenSnapshot("S3_TIMEOUT", nodes, sh);
            log("STAGE3_TIMEOUT -> DONE");
            return Action.done("bbs领航：未能自动进店，请直接搜索「" + coreBrandName + "」", "search_timeout");
        }

        // 防守：如果意外还停留在地址选择页（例如 S1 切换地址后慢关闭），先按返回退出地址页，绝不把店名输进地址框！
        if (isDefinitelyOnAddressPicker(nodes, sh)) {
            if (addrBackEscapeAttempts < 2) {
                addrBackEscapeAttempts++;
                log("S3_STILL_ON_ADDR_PICKER -> PRESS_BACK (" + addrBackEscapeAttempts + ")");
                return Action.pressBack("bbs领航：正在退出地址页准备搜店...", "s3_exit_addr_picker");
            }
            log("S3_STUCK_ON_ADDR_PICKER -> DONE");
            return Action.done("bbs领航：请先完成地址选择后再搜索「" + coreBrandName + "」", "s3_addr_picker_abort");
        }

        // 0. 防止 App 上次停留在别的旧门店页（如上次看的“霸碗盖码饭”）：严格确认身处无关旧店时，自动按返回键退出旧店！
        if (!searchQuerySubmitted && searchTypeAttempts == 0 && !shopCardTapped && backEscapeAttempts < 2
                && isInsideOldStoreToEscape(nodes, sw, sh) && !hasTargetBrandOnScreen(nodes)) {
            backEscapeAttempts++;
            log("ESCAPE_OLD_UNRELATED_STORE (" + backEscapeAttempts + ")");
            return Action.pressBack("bbs领航：正在退出上次浏览的旧门店...", "escape_old_store");
        }

        // 0.5 输入回读自愈校验（专治淘宝 Weex/UCWebView 输入框静默丢字导致卡在店名输入上！）：
        // 若上一拍刚执行了输入（searchTypeAttempts > 0），先核验店名是否真的落进输入框或已出现真实联想/结果；
        // 未落入则自动升级：第2拍物理点击聚焦输入框 -> 第3拍强制选全并临时粘贴（380ms后自动清空剪贴板）！
        // 若3次仍未能填入，必须安全中止提示用户手动搜索，绝不点击「搜索」空搜/错搜热词！
        if (searchTypeAttempts > 0 && !searchQuerySubmitted) {
            UiNode editCheck = findTopSafeEditText(nodes, sh, false);
            if (editCheck != null) {
                boolean typedConfirmed = editTextContainsQuery(editCheck, coreBrandName)
                        || (findBestMatchingShopCard(nodes, sw, sh) != null)
                        || isOnSearchResultsPage(nodes, sw, sh);
                if (typedConfirmed) {
                    searchQuerySubmitted = true;
                } else if (searchTypeAttempts == 1) {
                    searchTypeAttempts = 2;
                    log("SEARCH_EDIT_NOT_FILLED -> FOCUS_TAP (2) cur=" + editCheck.label());
                    return Action.tap(editCheck, "", "focus_search_edit_physical");
                } else if (searchTypeAttempts == 2) {
                    searchTypeAttempts = 3;
                    log("SEARCH_EDIT_RETRY_FORCE_PASTE (3): " + coreBrandName);
                    return Action.setTextForcePaste(editCheck, coreBrandName, true,
                            "bbs领航 3/4：正在填入店名「" + coreBrandName + "」...", "type_shop_kw_paste");
                } else {
                    logScreenSnapshot("S3_EDIT_ABORT", nodes, sh);
                    log("SEARCH_EDIT_STILL_UNFILLED_ABORT -> DONE");
                    return Action.done("bbs领航：当前搜索框受限未能自动填入，请手动输入「" + coreBrandName + "」搜索", "search_input_failed");
                }
            } else {
                // 输入框消失：只有明确进入搜索结果页/已出现目标店才确认提交；否则可能焦点关闭回到搜索前页，重置尝试重新点开搜索栏！
                if (isOnSearchResultsPage(nodes, sw, sh) || hasTargetBrandOnScreen(nodes)) {
                    searchQuerySubmitted = true;
                } else {
                    log("SEARCH_EDIT_DISAPPEARED_NO_RESULTS -> RESET_TYPE_ATTEMPTS");
                    searchTypeAttempts = 0;
                }
            }
        }

        boolean isProbeTask = (taskIntent == INTENT_PROBE_STORE || taskIntent == INTENT_PROBE_CATEGORY);
        if (taskIntent == INTENT_PROBE_CATEGORY
                && (coreBrandName.isEmpty() || "全部".equals(coreBrandName) || "美食".equals(coreBrandName))) {
            searchQuerySubmitted = true;
            searchSubmitBtnTapped = true;
        }

        // 如果已经确认真正进入门店/单品页（绝不是搜索输入页或搜索结果页），立刻转阶段4！
        if (!isProbeTask
                && (shopCardTapped || (searchQuerySubmitted && findTopSafeEditText(nodes, sh, false) == null))
                && isDefinitelyInsideStore(nodes, sw, sh)) {
            searchQuerySubmitted = true;
            stage = STAGE_ENTER_CHECKOUT;
            log("DETECTED_DEFINITELY_INSIDE_STORE -> STAGE_ENTER_CHECKOUT");
            return stepEnterCheckout(nodes, sw, sh);
        }

        // 1. 未提交搜索词前：若是 URL Scheme 已直达搜索结果页（如大众点评/美团到店/抖省省，哪怕顶栏是 EditText 也绝不重复输入重搜！），直接点进店！
        if (!searchQuerySubmitted) {
            UiNode edit = findTopSafeEditText(nodes, sh, false);
            boolean editAlreadyHasBrand = editTextContainsQuery(edit, coreBrandName);

            UiNode directShop = findBestMatchingShopCard(nodes, sw, sh);
            boolean hasDirectListEvidence = isOnSearchResultsPage(nodes, sw, sh)
                    || ((!isDeliveryTask || editAlreadyHasBrand)
                    && !hasAnyExactOrSub(nodes, new String[]{"历史搜索", "搜索历史", "猜你想搜", "搜索发现"})
                    && hasAnyExactOrSub(nodes, new String[]{"人均", "评价", "团购", "月售", "已售", "km"}));
            if ((directShop != null && hasDirectListEvidence)
                    || (taskIntent == INTENT_PROBE_CATEGORY
                    && edit == null
                    && findTopSearchBarTrigger(nodes, sw, sh) == null
                    && findTopRightSearchSubmitButton(nodes, sw, sh) == null)) {
                if (isProbeTask) {
                    String expectedBrand = (taskIntent == INTENT_PROBE_STORE) ? coreBrandName : "";
                    List<CapturedDeal> directQuotes = extractSearchResultQuotes(
                            targetMode, targetCity, buildCleanAddressQuery(), expectedBrand, nodes, sw, sh);
                    if (!directQuotes.isEmpty() && (taskIntent == INTENT_PROBE_STORE || directQuotes.size() >= 2 || hasDirectListEvidence)) {
                        searchQuerySubmitted = true;
                        lastProbedDeals.clear();
                        lastProbedDeals.addAll(directQuotes);
                        bestCapturedDeal = directQuotes.get(0);
                        log("PROBE_DIRECT_EXTRACTED count=" + directQuotes.size() + " price=" + bestCapturedDeal.finalPrice);
                        return Action.done("bbs探价完成：已抓到" + modeDisplayName(targetMode) + "最低 ¥" + bestCapturedDeal.finalPrice, "probe_done");
                    }
                } else if (directShop != null && hasDirectListEvidence) {
                    searchQuerySubmitted = true;
                    shopCardTapped = true;
                    shopCardTapAttempts++;
                    log("TAP_DIRECT_SHOP_CARD: " + directShop.label());
                    return Action.tap(directShop, "bbs领航 4/4：正在进入「" + coreBrandName + "」门店...", "open_direct_shop");
                }
            }

            if (edit != null && !editAlreadyHasBrand) {
                searchTypeAttempts = 1;
                log("TYPE_SHOP_SEARCH (1): " + coreBrandName);
                return Action.setText(edit, coreBrandName, true, "bbs领航 3/4：正在搜索「" + coreBrandName + "」...", "type_shop_kw");
            }
            if (edit != null && editAlreadyHasBrand) {
                searchQuerySubmitted = true;
            }

            // 通用搜索栏激活：先找顶部显式搜索栏（严格排除历史搜索标签！）-> 否则点顶部右侧「搜索」按钮左侧的搜索胶囊区！
            if (!searchQuerySubmitted && searchBarTapAttempts < 3) {
                UiNode searchBar = findTopSearchBarTrigger(nodes, sw, sh);
                if (searchBar != null) {
                    searchBarTapAttempts++;
                    log("TAP_SEARCH_BAR (" + searchBarTapAttempts + "): " + searchBar.cleanLabel() + " at (" + searchBar.centerX() + "," + searchBar.centerY() + ")");
                    return Action.tap(searchBar, "", "activate_search_bar");
                }
                UiNode topSearchBtn = findTopRightSearchSubmitButton(nodes, sw, sh);
                if (topSearchBtn != null) {
                    searchBarTapAttempts++;
                    // 如果右侧是无文字的放大镜图标（text为空仅desc="搜索"），直接点图标；若是搜索胶囊内的“搜索”按钮，始终点其左侧输入框，绝不误点「搜索」提交热词！
                    boolean isIconOnlySearch = (topSearchBtn.text == null || topSearchBtn.text.trim().isEmpty())
                            && topSearchBtn.width() < (int) (sw * 0.16f);
                    if (isIconOnlySearch) {
                        log("TAP_TOP_SEARCH_ICON_DIRECT at (" + topSearchBtn.centerX() + "," + topSearchBtn.centerY() + ")");
                        return Action.tap(topSearchBtn, "", "tap_top_search_btn");
                    } else {
                        float ratioX = (searchBarTapAttempts == 1) ? 0.38f : 0.26f;
                        int tapX = Math.max((int) (sw * 0.22f), Math.min((int) (sw * ratioX), topSearchBtn.left - 160));
                        int tapY = topSearchBtn.centerY();
                        log("TAP_SEARCH_CAPSULE_LEFT_OF_BTN (" + searchBarTapAttempts + ") at (" + tapX + "," + tapY + ") ref=" + topSearchBtn.label());
                        return Action.tapPoint(tapX, tapY, "", "tap_search_capsule_left");
                    }
                }
            }
            // 终极兜底：如果搜索栏既无显式“搜”字也无“搜索”按钮文字，直接点顶栏地址正下方的搜索胶囊位！
            if (!searchQuerySubmitted && searchTicks >= 2 && searchBarTapAttempts == 0) {
                UiNode refAddr = findTopDeliveryAddressNode(nodes, sw, sh);
                if (refAddr != null) {
                    searchBarTapAttempts++;
                    int tapX = (int) (sw * 0.40f);
                    int tapY = Math.min((int) (sh * 0.32f), refAddr.bottom + (int) (sh * 0.038f));
                    log("TAP_SEARCH_BELOW_ADDR at (" + tapX + "," + tapY + ") addrBottom=" + refAddr.bottom);
                    return Action.tapPoint(tapX, tapY, "", "tap_search_below_addr");
                }
            }
            // 若在旧的无关搜索结果页且未找到搜索框，点最顶部搜索胶囊重新输入
            if (!searchQuerySubmitted && searchTicks >= 2 && searchBarTapAttempts < 2 && isOnSearchResultsPage(nodes, sw, sh)) {
                searchBarTapAttempts++;
                int tapX = (int) (sw * 0.42f);
                int tapY = (int) (sh * 0.068f);
                log("TAP_TOP_OLD_RESULT_SEARCH_BOX at (" + tapX + "," + tapY + ")");
                return Action.tapPoint(tapX, tapY, "", "tap_old_result_search_box");
            }
            if (!searchQuerySubmitted) {
                if (searchTicks == 3) {
                    logScreenSnapshot("S3_WAIT_BAR", nodes, sh);
                }
                if (searchTicks >= 6 && searchBarTapAttempts == 0) {
                    logScreenSnapshot("S3_NO_BAR", nodes, sh);
                    log("S3_NO_SEARCH_BAR_ABORT -> DONE");
                    return Action.done("bbs领航：当前专区页未提供搜店栏，请手动搜索「" + coreBrandName + "」", "no_search_bar");
                }
                return Action.waitOnly("wait_search_bar");
            }
        }

        // 探针模式硬能力隔离墙（置于 !searchQuerySubmitted 之后，覆盖 editAlreadyHasBrand 首拍直落场景）：绝不点击任何门店卡片或进入 STAGE_ENTER_CHECKOUT！
        if (isProbeTask) {
            boolean onInputStill = findTopSafeEditText(nodes, sh, false) != null
                    && findTopRightSearchSubmitButton(nodes, sw, sh) != null
                    && !isOnSearchResultsPage(nodes, sw, sh);
            if (onInputStill && !searchSubmitBtnTapped) {
                UiNode searchBtn = findTopRightSearchSubmitButton(nodes, sw, sh);
                if (searchBtn != null) {
                    searchSubmitBtnTapped = true;
                    log("PROBE_TAP_SEARCH_SUBMIT_BTN");
                    return Action.tap(searchBtn, "", "click_search_submit");
                }
            }
            String expectedBrand = (taskIntent == INTENT_PROBE_STORE) ? coreBrandName : "";
            List<CapturedDeal> quotes = extractSearchResultQuotes(
                    targetMode, targetCity, buildCleanAddressQuery(), expectedBrand, nodes, sw, sh);
            if (!quotes.isEmpty()) {
                lastProbedDeals.clear();
                lastProbedDeals.addAll(quotes);
                bestCapturedDeal = quotes.get(0);
                log("PROBE_EXTRACTED count=" + quotes.size() + " best=" + bestCapturedDeal.brand + " price=" + bestCapturedDeal.finalPrice);
                return Action.done("bbs探价完成：已抓到" + modeDisplayName(targetMode) + "最低 ¥" + bestCapturedDeal.finalPrice, "probe_done");
            }
            probeSettleTicks++;
            if (probeSettleTicks <= 2) {
                return Action.waitOnly("wait_probe_results");
            }
            logScreenSnapshot("S3_PROBE_NO_MATCH", nodes, sh);
            log("PROBE_NO_MATCH_ON_RESULTS -> DONE");
            return Action.done("bbs探价：" + modeDisplayName(targetMode) + "未检出匹配特价", "probe_no_match");
        }

        // 2. 已填入关键词：若顶部输入框与右侧「搜索」提交按钮同时在屏且未出结果列表（仍在联想词页），必须先点「搜索」提交，绝不误点联想词！
        boolean onActiveInputPage = findTopSafeEditText(nodes, sh, false) != null
                && findTopRightSearchSubmitButton(nodes, sw, sh) != null
                && !isOnSearchResultsPage(nodes, sw, sh);
        boolean hasResults = !onActiveInputPage && (isOnSearchResultsPage(nodes, sw, sh)
                || hasAnyExactOrSub(nodes, new String[]{
                "月售", "起送", "分钟", "配送", "去拼单", "抢购", "人均", "评价",
                "已售", "已抢", "进店", "券后", "到手", "马上抢"
        }));
        if (!hasResults && !searchSubmitBtnTapped) {
            UiNode searchBtn = findTopRightSearchSubmitButton(nodes, sw, sh);
            if (searchBtn != null) {
                searchSubmitBtnTapped = true;
                log("TAP_SEARCH_SUBMIT_BTN_FIRST");
                return Action.tap(searchBtn, "", "click_search_submit");
            }
        }

        UiNode shopCard = findBestMatchingShopCard(nodes, sw, sh);
        if (shopCard != null) {
            if (hasResults) {
                shopCardTapped = true;
                shopCardTapAttempts++;
                // 第1次点门店标题；若1.2秒后仍停在搜索结果页（进店前一步），第2次优先点同行拼单/抢购按钮或门店卡片主体区域确保真正进店！
                if (shopCardTapAttempts == 1) {
                    log("TAP_VERIFIED_SHOP_CARD (1): " + shopCard.label() + " at (" + shopCard.centerX() + "," + shopCard.centerY() + ")");
                    return Action.tap(shopCard, "bbs领航 4/4：正在进入「" + coreBrandName + "」门店...", "open_shop_card_1");
                } else if (shopCardTapAttempts == 2) {
                    if (autoAdvanceCheckout) {
                        UiNode bestRowBtn = null;
                        int bestDist = 341;
                        for (UiNode n : nodes) {
                            if (n.isEditText()) continue;
                            int dist = Math.abs(n.centerY() - shopCard.centerY());
                            if (dist >= bestDist) continue;
                            String cl = n.cleanLabel();
                            if (!isForbiddenFinalPayNode(n) && cl.length() <= 14
                                    && containsAny(cl, new String[]{"去拼单", "一键拼单", "立即抢购", "马上抢", "去抢购", "去下单", "进店"})) {
                                bestDist = dist;
                                bestRowBtn = n;
                            }
                        }
                        if (bestRowBtn != null) {
                            log("TAP_SHOP_CARD_ROW_COMBO (2): " + bestRowBtn.cleanLabel() + " at (" + bestRowBtn.centerX() + "," + bestRowBtn.centerY() + ")");
                            return Action.tap(bestRowBtn, "bbs领航 4/4：正在进入「" + coreBrandName + "」特价套餐...", "open_shop_card_row_combo");
                        }
                    }
                    int bodyX = (int) (sw * 0.45f);
                    // 若 shopCard 本身已是整张大卡片(height > 140)，必须点卡片内部而非 bottom+36（防止误点下方下一家错店！）
                    int bodyY = (shopCard.height() > 140)
                            ? shopCard.centerY()
                            : Math.min((int) (sh * 0.85f), shopCard.bottom + 36);
                    log("TAP_VERIFIED_SHOP_CARD_BODY (2): " + shopCard.label() + " at (" + bodyX + "," + bodyY + ")");
                    return Action.tapPoint(bodyX, bodyY, "bbs领航 4/4：再次确认进店「" + coreBrandName + "」...", "open_shop_card_2");
                } else if (isOnSearchResultsPage(nodes, sw, sh)) {
                    // 连续2次点进店仍停在搜索结果页时安全停住，绝不强行切到阶段4去误点结果页上的广告按钮！
                    logScreenSnapshot("S3_STUCK_RESULTS", nodes, sh);
                    log("STILL_ON_RESULTS_AFTER_2_TAPS -> DONE");
                    return Action.done("bbs领航：已定位到「" + coreBrandName + "」搜索结果，请点击门店进入", "stuck_results");
                } else {
                    stage = STAGE_ENTER_CHECKOUT;
                    return stepEnterCheckout(nodes, sw, sh);
                }
            } else {
                searchSubmitBtnTapped = true;
                log("TAP_SEARCH_AUTOCOMPLETE: " + shopCard.label());
                return Action.tap(shopCard, "", "tap_autocomplete");
            }
        }

        if (!searchSubmitBtnTapped) {
            UiNode searchBtn = findTopRightSearchSubmitButton(nodes, sw, sh);
            if (searchBtn != null) {
                searchSubmitBtnTapped = true;
                log("TAP_SEARCH_SUBMIT_BTN_FALLBACK");
                return Action.tap(searchBtn, "", "click_search_submit");
            }
        }
        return Action.waitOnly("wait_shop_results");
    }

    private Action stepEnterCheckout(List<UiNode> nodes, int sw, int sh) {
        checkoutTicks++;
        if (checkoutTicks > 12) {
            logScreenSnapshot("S4_TIMEOUT", nodes, sh);
            log("STAGE4_TIMEOUT -> DONE");
            return Action.done("bbs领航：已停留在「" + coreBrandName + "」页面，请直接选菜结算", "checkout_timeout");
        }

        if (isOnCheckoutConfirmScreen(nodes)) {
            log("ON_CHECKOUT_CONFIRM -> DONE");
            return Action.done("bbs领航完成：已直达下单付款页，请核对地址与金额后付款！", "checkout_done");
        }

        // 防“停在进店前一步”硬护栏：如果当前其实还在搜索结果列表页，立刻退回 S3 点进门店，绝不误判已进店！
        if (isOnSearchResultsPage(nodes, sw, sh) && shopCardTapAttempts < 2) {
            stage = STAGE_SEARCH_AND_OPEN;
            log("STILL_ON_RESULTS_PAGE -> RETRY_ENTER_STORE");
            return stepSearchAndOpen(nodes, sw, sh);
        }

        // 普通外卖/到店整店点餐（autoAdvanceCheckout=false）：绝不帮用户乱点残留购物车的「去结算」或随机加菜，确认真正进店后立刻优雅交还！
        if (!autoAdvanceCheckout) {
            if (isDefinitelyInsideStore(nodes, sw, sh)) {
                log("GENERAL_STORE_READY -> DONE");
                return Action.done("bbs领航完成：已切好预设地址并进店「" + coreBrandName + "」，选菜后点去结算即可！", "store_ready");
            }
            return Action.waitOnly("wait_store_load");
        }

        // 以下仅在单品特价频道（拼好饭/神抢手/爆品团）或带明确官方套餐名时执行，且严守绝不点最终付款按钮红线！
        boolean isSingleDealChannel = "meituan_pinhaofan".equals(targetMode)
                || "meituan_shenqiangshou".equals(targetMode)
                || "taobao_baopintuan".equals(targetMode);

        // 优先级 1：购物车栏已亮的「去结算 / 领券结算 / 一键结算」（严禁包含“去付款”与“差XX起送”！普通店带指定套餐时必须先点目标套餐再结算，绝不误结残留购物车！）
        boolean canClickSettle = isSingleDealChannel
                || plusAddAttempts > 0 || comboTapAttempts > 0 || specTapAttempts > 0 || dealDishTapped;
        if (canClickSettle && settleTapAttempts < 2) {
            UiNode settleBtn = findSafeActionButton(nodes, new String[]{
                    "去结算", "领券结算", "一键结算", "立即结算", "券后结算", "选好了去结算"
            }, sh, 0.50f, 1.0f);
            if (settleBtn != null && !settleBtn.cleanLabel().contains("差") && !settleBtn.cleanLabel().contains("起送")) {
                settleTapAttempts++;
                log("TAP_SETTLE_BTN (" + settleTapAttempts + "): " + settleBtn.cleanLabel());
                return Action.tap(settleBtn, "bbs领航 4/4：正在进入付款确认页...", "tap_settle");
            }
        }

        // 优先级 2：规格弹窗底部的「选好了 / 加入购物车 / 确认选择 / 确定」（限制重试次数防必选项未选时死循环）
        boolean hasSpecContext = hasAnyExactOrSub(nodes, new String[]{"规格", "份量", "口味", "辣度", "温度", "必选"});
        if (specTapAttempts < 3) {
            UiNode specConfirmBtn = findSafeActionButton(nodes, new String[]{
                    "选好了", "加入购物车", "加入清单", "确认选择", "就选这个"
            }, sh, 0.52f, 1.0f);
            if (specConfirmBtn == null && hasSpecContext) {
                UiNode cand = findSafeActionButton(nodes, new String[]{"确定"}, sh, 0.52f, 1.0f);
                if (cand != null && cand.cleanLabel().matches("^[¥￥\\d.\\s]*确定$")) {
                    specConfirmBtn = cand;
                }
            }
            if (specConfirmBtn != null) {
                specTapAttempts++;
                log("TAP_SPEC_CONFIRM (" + specTapAttempts + "): " + specConfirmBtn.cleanLabel());
                return Action.tap(specConfirmBtn, "", "tap_spec_confirm");
            }
        }

        // 优先级 3：单品特价频道自动点单品购买/选规格/加购按钮一路进结算！
        if (!dealTitle.isEmpty() && !dealDishTapped) {
            String dishKw = extractDishKeyword(dealTitle);
            if (!dishKw.isEmpty()) {
                for (UiNode n : nodes) {
                    if (!n.isEditText() && n.top > sh * 0.18f && n.bottom < sh * 0.88f
                            && n.cleanLabel().contains(dishKw) && !isForbiddenFinalPayNode(n)) {
                        dealDishTapped = true;
                        log("TAP_DEAL_DISH: " + n.cleanLabel());
                        return Action.tap(n, "", "tap_deal_dish");
                    }
                }
            }
        }
        if (comboTapAttempts < 4) {
            String[] comboLabels = hasSpecContext
                    ? new String[]{"去拼单", "一键拼单", "发起拼单", "拼单购买", "立即抢购", "马上抢", "去抢购", "领券抢购", "领券购买", "立即购买", "去下单", "加购"}
                    : new String[]{"去拼单", "一键拼单", "发起拼单", "拼单购买", "立即抢购", "马上抢", "去抢购", "领券抢购", "领券购买", "立即购买", "去下单", "选规格", "加购"};
            UiNode comboBtn = findSafeActionButton(nodes, comboLabels, sh, 0.18f, 1.0f);
            if (comboBtn == null) {
                for (UiNode n : nodes) {
                    String cl = n.cleanLabel();
                    if (!n.isEditText() && !isForbiddenFinalPayNode(n)
                            && ("购买".equals(cl) || "抢购".equals(cl))
                            && n.top >= (int) (sh * 0.18f) && n.bottom <= sh) {
                        comboBtn = n;
                        break;
                    }
                }
            }
            if (comboBtn != null) {
                comboTapAttempts++;
                log("TAP_COMBO_ACTION (" + comboTapAttempts + "): " + comboBtn.cleanLabel());
                return Action.tap(comboBtn, "bbs领航 4/4：正在选定特价套餐进入结算...", "tap_combo_action");
            }
        }
        // 若在单品特价店内只有右侧“+ / 增加 / 加一份”加购按钮，最多自动加购1份触发底部去结算栏（绝不重复多加！）
        if (plusAddAttempts < 1) {
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                String cl = n.cleanLabel();
                if (!isForbiddenFinalPayNode(n)
                        && ("+".equals(cl) || "＋".equals(cl) || "增加".equals(cl) || "加一份".equals(cl) || "添加商品".equals(cl))
                        && n.top > (int) (sh * 0.25f) && n.bottom < (int) (sh * 0.84f)
                        && n.left > (int) (sw * 0.65f)) {
                    plusAddAttempts++;
                    log("TAP_PLUS_ADD_TO_CART at (" + n.centerX() + "," + n.centerY() + ") label=" + cl);
                    return Action.tap(n, "bbs领航 4/4：已加入推荐特价单品，准备结算...", "tap_plus_add");
                }
            }
        } else if (checkoutTicks >= 3) {
            // 已加购1份但仍未达起送价（底部提示“差¥xx起送”）：立刻友好停下让用户补选，绝不空等或乱加第2份！
            for (UiNode n : nodes) {
                if (n.top > (int) (sh * 0.78f)) {
                    String cl = n.cleanLabel();
                    if (cl.contains("差") && cl.contains("起送")) {
                        log("MIN_ORDER_NOT_MET_STOP -> DONE (" + cl + ")");
                        return Action.done("bbs领航：已进店并选好首件单品，当前「" + cl + "」，补选后点去结算即可", "min_order_stop");
                    }
                }
            }
        }
        if (checkoutTicks == 4) {
            logScreenSnapshot("S4_WAIT_COMBO", nodes, sh);
        }
        return Action.waitOnly("wait_combo_action");
    }

    // ==================== 精准节点筛选器 ====================

    public static boolean isForbiddenFinalPayText(String label) {
        if (label == null || label.isEmpty()) return false;
        for (String f : FINAL_PAY_FORBIDDEN) {
            if (label.contains(f)) return true;
        }
        return PAY_AMOUNT_PATTERN.matcher(label).find();
    }

    public static boolean isForbiddenFinalPayNode(UiNode n) {
        if (n == null) return false;
        return isForbiddenFinalPayText(n.text)
                || isForbiddenFinalPayText(n.desc)
                || isForbiddenFinalPayText(n.hint);
    }

    private boolean isForbiddenFinalPay(String label) {
        return isForbiddenFinalPayText(label);
    }

    private boolean isUnrelatedPortal(String label) {
        if (label == null) return false;
        String low = label.toLowerCase();
        for (String f : UNRELATED_PORTAL_FORBIDDEN) {
            if (low.contains(f)) return true;
        }
        return false;
    }

    /**
     * 地址专用非业务入口屏蔽（保留“酒店/民宿/影院”等合法真实收货地址地标，仅屏蔽 AI助手/借钱/打车等非地址入口！）
     */
    private boolean isAiOrNonAddressPortal(String label) {
        if (label == null) return false;
        String low = label.toLowerCase();
        return containsAny(low, new String[]{
                "问问", "ai助手", "小美ai", "智能助手", "深度思考",
                "借钱", "金融", "月付", "打车", "单车"
        });
    }

    private static boolean containsAny(String src, String[] words) {
        if (src == null || src.isEmpty()) return false;
        String low = src.toLowerCase();
        for (String w : words) {
            if (low.contains(w.toLowerCase())) return true;
        }
        return false;
    }

    private boolean hasAnyExactOrSub(List<UiNode> nodes, String[] keywords) {
        for (String kw : keywords) {
            for (UiNode n : nodes) {
                if (n.label().contains(kw)) return true;
            }
        }
        return false;
    }

    public boolean matchesSpecificTargetLocation(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String clean = text.replace("...", "").replace("…", "").trim();
        if (clean.length() < 2) return false;
        if (containsAny(clean, new String[]{"定位中", "正在定位", "定位失败", "选择收货地址", "请选择"})) return false;
        for (String tok : specificTokens) {
            if (tok.length() >= 2 && (clean.contains(tok) || (clean.length() >= 3 && tok.startsWith(clean)))) {
                return true;
            }
        }
        return false;
    }

    private int scoreSpecificAddressMatch(String text) {
        if (text == null || text.trim().isEmpty()) return 0;
        int score = 0;
        for (int i = 0; i < specificTokens.size(); i++) {
            String tok = specificTokens.get(i);
            if (tok.length() >= 2 && text.contains(tok)) {
                score += (tok.length() >= 4 ? 12 : (i < 3 ? 8 : 5));
            }
        }
        for (String b : broadAreaTokens) {
            if (b.length() >= 2 && text.contains(b)) score += 1;
        }
        return score;
    }

    private void logScreenSnapshot(String tag, List<UiNode> nodes, int sh) {
        StringBuilder sb = new StringBuilder("SNAP[").append(tag).append("]: ");
        int added = 0;
        for (UiNode n : nodes) {
            if (n.top > (int) (sh * 0.75f)) continue;
            String cl = n.cleanLabel();
            if (cl.isEmpty() && n.isEditText()) cl = "[ET]";
            if (cl.isEmpty() || cl.length() > 14) continue;
            if (PII_PHONE_PATTERN.matcher(cl).find()) continue; // 隐私保护：过滤长数字/带分隔/脱敏手机号
            if (added > 0) sb.append(" | ");
            if (n.isEditText() && !"[ET]".equals(cl)) sb.append("[ET]");
            sb.append(cl).append("@(").append(n.centerX()).append(",").append(n.centerY()).append(")");
            added++;
            if (added >= 14) break;
        }
        log(sb.toString());
    }

    private UiNode findExactChannelButton(List<UiNode> nodes, String[] exactLabels, int sh, boolean excludeTopHeaderTitle) {
        int minTop = excludeTopHeaderTitle ? (int) (sh * 0.14f) : 25;
        String[] channelNoise = new String[]{"订单", "红包", "会员", "打包盒", "餐盒", "购物袋", "优惠券"};
        // 一级匹配：去除无障碍后缀（如“，按钮”“，未选中”“，点击进入”）后的精确匹配（优先选可点击节点）
        for (String target : exactLabels) {
            UiNode fallback = null;
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                String cl = n.cleanLabel();
                if (cl.isEmpty() || cl.length() > 10 || isUnrelatedPortal(cl) || containsAny(cl, channelNoise)) continue;
                if (n.top < minTop || n.bottom > (int) (sh * 0.88f)) continue;
                if (target.equals(cl)) {
                    if (n.clickable) return n;
                    if (fallback == null) fallback = n;
                }
            }
            if (fallback != null) return fallback;
        }
        // 二级匹配：以目标频道名开头的短标签（如“拼好饭 低至6.9”“神抢手 限量抢”“爆品团 限时抢”）
        for (String target : exactLabels) {
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                String cl = n.cleanLabel();
                if (cl.isEmpty() || cl.length() > 12 || isUnrelatedPortal(cl) || containsAny(cl, channelNoise)) continue;
                if (n.top < minTop || n.bottom > (int) (sh * 0.88f)) continue;
                if (cl.startsWith(target)) return n;
            }
        }
        // 三级匹配：极短组合标签（如“美团拼好饭”“超值爆品团”）
        for (String target : exactLabels) {
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                String cl = n.cleanLabel();
                if (cl.isEmpty() || cl.length() > 8 || isUnrelatedPortal(cl) || containsAny(cl, channelNoise)) continue;
                if (n.top < minTop || n.bottom > (int) (sh * 0.88f)) continue;
                if (cl.contains(target)) return n;
            }
        }
        return null;
    }

    private boolean editTextContainsQuery(UiNode edit, String query) {
        if (edit == null || query == null || query.trim().isEmpty()) return false;
        String cur = (edit.text != null ? edit.text.trim() : "");
        if (cur.isEmpty()) return false;
        // 若 cur 与 hint 文本完全一致，说明只是占位提示词而非真正输入的文本！
        if (edit.hint != null && !edit.hint.trim().isEmpty() && cur.equals(edit.hint.trim())) {
            return false;
        }
        String lowCur = cur.toLowerCase();
        String lowQ = query.trim().toLowerCase();
        if (lowCur.contains(lowQ)) return true;
        String prefix = lowQ.length() >= 2 ? lowQ.substring(0, Math.min(3, lowQ.length())) : lowQ;
        return prefix.length() >= 2 && lowCur.contains(prefix);
    }

    private UiNode findTopDeliveryAddressNode(List<UiNode> nodes, int sw, int sh) {
        boolean isTbMode = "taobao".equals(targetMode) || "taobao_baopintuan".equals(targetMode);
        boolean onTbMainEcom = isTbMode && isTaobaoMainHome("", nodes, sh);
        int hardMaxBottom = (int) (sh * (isTbMode ? 0.29f : 0.23f));
        int searchBarTop = (int) (sh * (isTbMode ? 0.32f : 0.25f));
        boolean foundSearchBar = false;
        int tabStripY = -1;

        for (UiNode n : nodes) {
            String l = n.cleanLabel();
            String vid = n.viewId != null ? n.viewId.toLowerCase() : "";
            if (isTbMode && n.top < (int) (sh * 0.14f) && n.bottom <= (int) (sh * 0.16f) && n.height() <= (int) (sh * 0.08f)
                    && ("闪购".equals(l) || "淘宝闪购".equals(l) || "推荐".equals(l) || "关注".equals(l))) {
                tabStripY = Math.max(tabStripY, n.bottom);
            }
            if ((vid.contains("search") || l.contains("搜索") || l.contains("想吃") || l.startsWith("搜"))
                    && n.top > 40 && n.top < searchBarTop) {
                searchBarTop = n.top;
                foundSearchBar = true;
            }
        }

        UiNode best = null;
        int bestScore = 0;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            if (n.top < 20 || n.bottom > hardMaxBottom || n.left > (int) (sw * 0.72f)) continue;
            if (isTbMode && tabStripY > 0 && n.centerY() <= tabStripY) continue;
            String l = n.cleanLabel();
            if (l.length() < 2 || l.length() > 26) continue;
            if (isAiOrNonAddressPortal(l)) continue;

            String vid = n.viewId != null ? n.viewId.toLowerCase() : "";
            String rawCombined = n.label() + " " + (n.desc != null ? n.desc : "");
            boolean hasAddrIdOrCue = vid.contains("address") || vid.contains("addr")
                    || vid.contains("location") || vid.contains("loc_name") || vid.contains("poi_name")
                    || containsAny(rawCombined, new String[]{"地址", "定位", "送至", "配送", "切换地址", "选择地址"});
            boolean strictlyAboveSearchBar = foundSearchBar && n.bottom <= searchBarTop + 20;

            // 仅在缺少地址强特征且不在搜索栏上方时，才排除带括号或“店”的文本（允许“东边新村B区(西门)”“全季酒店”等真实收货地址！）
            if ((l.contains("(") || l.contains("（") || l.endsWith("店")) && !hasAddrIdOrCue && !strictlyAboveSearchBar) {
                continue;
            }
            if (containsAny(l, new String[]{
                    "起送", "配送费", "¥", "￥", "月售", "分钟", "评价", "搜索", "想吃", "红包",
                    "领券", "立减", "免运", "小时达", "爆品", "神券",
                    "百亿补贴", "国家补贴", "国补", "天猫", "聚划算", "拍立淘", "直播", "淘宝直播",
                    "88vip", "淘金币", "有好货", "大牌日", "分类", "待付款", "待收货", "常购", "降价"
            })) continue;
            if (l.matches("^(首页|推荐|关注|外卖|美团外卖|品质外卖|京东外卖|闪购|淘宝闪购|秒送|京东秒送|小时达|饿了么|天猫超市|拼好饭|神抢手|爆品团|超值爆品|搜索|消息|购物车|我的|订单|会员|返回|扫一扫|签到|全部|超市|美食|水果|甜品饮品|天天神券|附近|频道|精选|买药|鲜花|百货|超市便利|美食外卖)$")) {
                continue;
            }

            int sc = 0;
            if (vid.contains("address") || vid.contains("addr") || vid.contains("location") || vid.contains("loc_name") || vid.contains("poi_name")) {
                sc += 16;
            }
            if (containsAny(rawCombined, new String[]{"地址", "定位", "送至", "配送", "切换地址", "选择地址"})) {
                sc += 12;
            }
            if (l.matches(".*(送至|正在定位|定位失败|选择地址|切换地址|当前定位|路|街|村|小区|广场|大厦|花园|栋|号|区|城|站|公寓|苑|园|中心|附近|学校|写字楼|新村|工业|科技|坊|里|巷|湾|府|阁|庭|居|舍|天地|万达|印象|产业园|软件园|医院|大学|中学|小学|地铁|口|汇|荟|天虹|万科|星河|宝能|壹方|海岸|鸿荣源|公馆|商厦|名苑|嘉园|岗|岭|厦|桥|塘|湖|山|坪|洲|镇|道|楼|座|酒店|宾馆|民宿).*")) {
                sc += 10;
            }
            // 位于已探测搜索栏正上方左侧的非导航短文本（淘宝主电商首页绝不靠纯位置给10分！）
            if (strictlyAboveSearchBar && n.top < (int) (sh * (isTbMode ? 0.25f : 0.17f)) && n.left < (int) (sw * 0.58f)) {
                sc += (isTbMode && !onTbMainEcom) ? 10 : 6;
            } else if (n.bottom <= searchBarTop + 15 && n.top < (int) (sh * 0.16f) && n.left < (int) (sw * 0.55f)) {
                sc += 6;
            }
            if (n.left < (int) (sw * 0.45f)) sc += 2;
            if (sc > bestScore) {
                bestScore = sc;
                best = n;
            }
        }
        return bestScore >= 10 ? best : null;
    }

    private UiNode findBestSavedCommonAddress(List<UiNode> nodes, int sh) {
        UiNode best = null;
        int bestSc = 0;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            if (n.top < (int) (sh * 0.16f) || n.bottom > (int) (sh * 0.90f)) continue;
            String l = n.label();
            if (l.length() < 3) continue;
            if (containsAny(l, new String[]{"新增", "搜索", "选择收货地址", "我的收货地址", "附近地址", "重新定位", "当前定位"})) {
                continue;
            }
            if (!matchesSpecificTargetLocation(l)) continue;
            int sc = scoreSpecificAddressMatch(l);
            if (sc > bestSc) {
                bestSc = sc;
                best = n;
            }
        }
        return bestSc >= 5 ? best : null;
    }

    private UiNode findStrictAddressSearchTrigger(List<UiNode> nodes, int sh) {
        String[] strictHints = new String[]{
                "请输入收货地址", "请输入您的收货地址", "输入您的收货地址", "输入收货地址", "输入配送地址",
                "小区/写字楼/学校", "请输入小区、写字楼、学校",
                "搜索小区/写字楼", "搜索小区、写字楼", "搜索收货地址", "搜索地址", "搜地址",
                "请输入地址", "输入地址", "搜索小区", "输入小区", "搜索地点", "查找小区", "写字楼/小区"
        };
        for (String h : strictHints) {
            for (UiNode n : nodes) {
                if (n.top < 35 || n.bottom > (int) (sh * 0.65f) || n.width() < 80) continue;
                String l = n.label();
                if (l.contains(h) && !isAiOrNonAddressPortal(l)) {
                    return n;
                }
            }
        }
        return null;
    }

    private UiNode findBestAddressSuggestion(List<UiNode> nodes, int sw, int sh, boolean allowFallbackFirst) {
        UiNode best = null;
        int bestSc = -1;
        UiNode firstValid = null;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            if (n.top < (int) (sh * 0.16f) || n.bottom > (int) (sh * 0.86f)) continue;
            // 跳过左上角城市选择按钮（如“深圳市 ▾”）
            if (n.top < (int) (sh * 0.22f) && n.left < (int) (sw * 0.28f) && n.label().length() <= 4) continue;
            String l = n.label();
            if (l.length() < 3 || isAiOrNonAddressPortal(l)) continue;
            if (PII_PHONE_PATTERN.matcher(l).find()) continue; // 排除含手机号（含带横杠/空格/星号脱敏）的收货人行
            if (containsAny(l, new String[]{
                    "搜索", "取消", "清空", "重新定位", "当前定位", "定位中", "使用当前位置",
                    "定位到当前位置", "当前位置", "切换城市", "常用地址", "历史地址", "收货人", "为您推荐",
                    "选择收货地址", "我的收货地址", "我的地址", "附近地址", "新增", "管理", "历史", "暂无"
            })) {
                continue;
            }
            if (firstValid == null) firstValid = n;
            // 仅按具体地标词打分，并优先选列表最靠前且以目标地标开头的首位精准POI标题
            int sc = 0;
            String targetQ = buildCleanAddressQuery();
            if (!targetQ.isEmpty() && l.startsWith(targetQ)) sc += 10;
            for (int i = 0; i < specificTokens.size(); i++) {
                String tok = specificTokens.get(i);
                if (tok.length() >= 2 && l.contains(tok)) {
                    sc += (tok.length() >= 4 ? 12 : (i < 3 ? 8 : 5));
                }
            }
            if (sc > 0 && n.top < (int) (sh * 0.32f)) sc += 3;
            if (sc > bestSc) {
                bestSc = sc;
                best = n;
            }
        }
        if (best != null && bestSc > 0) return best;
        return allowFallbackFirst ? firstValid : null;
    }

    /**
     * 顶部安全 EditText 查找器（硬性排除底部 AI 助手 / 问问美团 / 聊天输入框！并在搜店模式下排除地址输入框！）
     */
    private UiNode findTopSafeEditText(List<UiNode> nodes, int sh, boolean forAddress) {
        int maxBottom = (int) (sh * (forAddress ? 0.58f : 0.36f));
        for (UiNode n : nodes) {
            if (!n.isEditText()) continue;
            if (n.top < 20 || n.bottom > maxBottom || n.width() < 60 || n.height() < 18) continue;
            String meta = (n.hint + " " + n.desc + " " + n.text + " " + n.viewId).toLowerCase();
            if (containsAny(meta, new String[]{
                    "问问", "ai助手", "ai搜索", "ai问答", "ai_chat", "ai_input", "ai_box",
                    "小美", "助手", "chatbot", "ai_bot", "robot", "评论", "备注", "留言", "发送"
            })) {
                continue;
            }
            if (forAddress && containsAny(meta, new String[]{"商家", "美食", "商品", "店铺", "外卖"})) {
                continue;
            }
            if (!forAddress && containsAny(meta, new String[]{
                    "收货地址", "配送地址", "小区", "写字楼", "poi_search", "addr", "address"
            })) {
                continue;
            }
            return n;
        }
        return null;
    }

    private UiNode findTopSearchBarTrigger(List<UiNode> nodes, int sw, int sh) {
        // 严格定位“历史搜索/最近搜索”标题的纵坐标，严禁点击该标题下方任何历史搜索芯片（如“霸碗盖码饭点击 发起搜索”）！
        int historyHeaderTop = Integer.MAX_VALUE;
        for (UiNode n : nodes) {
            String raw = n.label();
            if (containsAny(raw, new String[]{"历史搜索", "搜索历史", "最近搜索", "搜索发现", "猜你想搜"})) {
                if (n.top > 80 && n.top < historyHeaderTop) {
                    historyHeaderTop = n.top;
                }
            }
        }

        boolean isTbMode = "taobao".equals(targetMode) || "taobao_baopintuan".equals(targetMode);
        int maxBottom = Math.min((int) (sh * (isTbMode ? 0.33f : 0.28f)), historyHeaderTop - 8);
        UiNode best = null;
        int bestSc = 0;
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            if (n.top < 30 || n.bottom > maxBottom) continue;
            String raw = (n.label() + " " + n.desc).trim();
            // 硬性屏蔽历史搜索/热搜标签的朗读文案（“xxx点击 发起搜索”）
            if (containsAny(raw, new String[]{"发起搜索", "点我搜", "历史", "热搜", "清空", "猜你想搜", "大家都在搜"})) {
                continue;
            }
            String l = n.cleanLabel();
            String vid = n.viewId != null ? n.viewId.toLowerCase() : "";
            if (isUnrelatedPortal(l)) continue;
            if ("搜索".equals(l) && n.left > (int) (sw * 0.55f)) continue;

            boolean explicitSearchPhrase = containsAny(l, new String[]{
                    "搜拼好饭", "搜爆品", "搜商家", "搜索商家", "搜索门店", "搜门店",
                    "搜索想吃", "想吃", "找美食", "找商家", "搜美食", "搜好物", "请输入商家", "商家、商品"
            });
            int minW = explicitSearchPhrase ? (int) (sw * 0.14f) : (int) (sw * 0.34f);
            if (n.width() < minW) continue;

            int sc = 0;
            if (vid.contains("search")) sc += 14;
            if (explicitSearchPhrase) sc += 16;
            else if (containsAny(l, new String[]{"搜", "输入"})) sc += 12;
            if (sc == 0) continue;
            if (n.width() > (int) (sw * 0.45f)) sc += 5;
            if (sc > bestSc) {
                bestSc = sc;
                best = n;
            }
        }
        return best;
    }

    private UiNode findTopRightSearchSubmitButton(List<UiNode> nodes, int sw, int sh) {
        for (UiNode n : nodes) {
            if (n.isEditText()) continue;
            String cl = n.cleanLabel();
            if ("搜索".equals(cl)
                    && n.top >= 25 && n.bottom <= (int) (sh * 0.35f)
                    && n.left >= (int) (sw * 0.50f)) {
                return n;
            }
        }
        return null;
    }

    private UiNode findBestMatchingShopCard(List<UiNode> nodes, int sw, int sh) {
        if (coreBrandName.isEmpty()) return null;
        int minTop = (int) (sh * 0.15f);
        int maxBottom = (int) (sh * 0.90f);

        boolean hasStoreIndicatorsOnScreen = hasAnyExactOrSub(nodes, new String[]{
                "月售", "起送", "分钟", "配送", "去拼单", "抢购", "人均", "已售", "已抢", "进店", "券后", "到手", "马上抢"
        });

        // 若搜索结果页出现“未找到相关商家 / 为您推荐”，严禁点该分界线下方的无关推荐店！
        // 若仍在输入页（无门店列表指标）且出现“历史搜索 / 最近搜索 / 猜你想搜 / 搜索发现”，严禁把历史搜索芯片误判成已出结果或自动点击！
        for (UiNode n : nodes) {
            String raw = n.label();
            if (containsAny(raw, new String[]{"未找到", "没有找到", "暂无相关", "为您推荐"})) {
                if (n.top > 80 && n.top < maxBottom) {
                    maxBottom = n.top;
                }
            } else if (!hasStoreIndicatorsOnScreen
                    && containsAny(raw, new String[]{"历史搜索", "搜索历史", "最近搜索", "猜你想搜", "搜索发现"})) {
                if (n.top > 80 && n.top < maxBottom) {
                    maxBottom = n.top;
                }
            }
        }

        String brandLow = coreBrandName.toLowerCase();
        List<String> queries = new ArrayList<String>();
        queries.add(brandLow);
        if (brandLow.length() > 4) queries.add(brandLow.substring(0, 4));

        UiNode best = null;
        int bestScore = -1;
        for (String q : queries) {
            if (q.isEmpty()) continue;
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                if (n.top <= minTop || n.bottom >= maxBottom) continue;
                String l = n.label();
                String low = l.toLowerCase();
                if (l.isEmpty() || !low.contains(q) || isUnrelatedPortal(l)) continue;
                if (containsAny(l, new String[]{"历史搜索", "大家都在搜", "猜你想搜", "搜索发现", "发起搜索"})) continue;

                int sc = low.contains(brandLow) ? 14 : 7;
                if (!branchHint.isEmpty() && low.contains(branchHint.toLowerCase())) sc += 16;
                sc += scoreSpecificAddressMatch(l);

                if (hasStoreIndicatorsOnScreen) {
                    for (UiNode sib : nodes) {
                        if (Math.abs(sib.centerY() - n.centerY()) <= 240
                                && containsAny(sib.label(), new String[]{"月售", "起送", "分钟", "配送", "去拼单", "抢购", "分", "已售", "已抢", "进店", "券后", "到手", "马上抢"})) {
                            sc += 12;
                            break;
                        }
                    }
                }

                if (sc > bestScore) {
                    bestScore = sc;
                    best = n;
                }
            }
            if (best != null) break;
        }
        return best;
    }

    private UiNode findSafeActionButton(List<UiNode> nodes, String[] labels, int sh, float minTopRatio, float maxBottomRatio) {
        int minTop = (int) (sh * minTopRatio);
        int maxBottom = (int) (sh * maxBottomRatio);
        for (String target : labels) {
            UiNode fallback = null;
            for (UiNode n : nodes) {
                if (n.isEditText()) continue;
                String l = n.cleanLabel();
                if (l.isEmpty() || l.length() > 16) continue;
                if (isForbiddenFinalPayNode(n) || isUnrelatedPortal(l)) continue;
                // 防误点静态说明/备注/收藏/规则/促销角标等无关节点，杜绝多余跳转！
                if (containsAny(l, new String[]{
                        "须知", "说明", "规则", "备注", "地址", "记录", "历史", "详情",
                        "客服", "分享", "收藏", "关注", "取消", "返回", "关闭", "展开", "收起",
                        "限购", "已抢", "开抢", "整点", "提醒", "限时", "爆品抢购", "已加购", "享优惠"
                })) continue;
                if (n.top < minTop || n.bottom > maxBottom) continue;
                if (target.equals(l) || l.contains(target)) {
                    if (n.clickable) return n;
                    if (fallback == null) fallback = n;
                }
            }
            if (fallback != null) return fallback;
        }
        return null;
    }

    private String extractDishKeyword(String title) {
        if (title == null || title.isEmpty()) return "";
        String clean = title.replaceAll("【.*?】", "")
                .replaceAll("(单人|双人|4人|招牌|超值|豪华|套餐|组合|一口价|免运费|免配送费)", " ")
                .replaceAll("[+()（）·\\s]+", " ")
                .trim();
        for (String p : clean.split("\\s+")) {
            if (p.length() >= 2) return p.length() > 4 ? p.substring(0, 4) : p;
        }
        return "";
    }
}
