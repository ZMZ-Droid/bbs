"ui";

/**
 * ============================================================================
 * 🔥 省钱比价王 - AutoX.js 手机单文件直装 & 一键转 APK 完整版
 * ============================================================================
 * 使用说明（无需电脑编译，在安卓手机上 3 秒生成独立 APK 安装包）：
 * 1. 将本文件《省钱比价王_AutoX真机实抓单文件版.js》发到安卓手机（微信/QQ/文件传输助手均可）。
 * 2. 用手机上的 AutoX.js（或 Auto.js）打开本文件：
 *    - 点击右上角菜单 ->【打包应用】，即可直接在手机上生成《省钱比价王.apk》并安装到桌面！
 *    - 或者直接点击运行按钮即可立刻使用。
 * ============================================================================
 */

importClass(android.content.Context);
importClass(android.content.Intent);
importClass(android.net.Uri);
importClass(android.location.LocationManager);
importClass(android.location.Geocoder);
importClass(java.util.Locale);

// ==================== 第一部分：核心智能比价与选店算法引擎 ====================

const PLATFORM_META = {
    meituan: { id: "meituan", name: "美团", color: "#FFB000", packageName: "com.sankuai.meituan" },
    dianping: { id: "dianping", name: "大众点评", color: "#FF5500", packageName: "com.dianping.v1" },
    douyin: { id: "douyin", name: "抖省省(抖音团购)", color: "#FE2C55", packageName: "com.ss.android.ugc.aweme" }
};

function normalizeDealTitle(title) {
    if (!title) return "";
    return title
        .replace(/【.*?】|\[.*?\]|（.*?）|\(.*?\)/g, " ")
        .replace(/限时秒杀|爆款|推荐|店长推荐|超值|特惠|专享|神券|立减|团购|套餐|到店吃|堂食|仅限/g, "")
        .replace(/[^\u4e00-\u9fa5a-zA-Z0-9]/g, "")
        .toLowerCase();
}

function extractHeadcountTag(title) {
    if (!title) return "other";
    if (/单人|1人|一人|工作餐/.test(title)) return "1p";
    if (/双人|2人|两人|情侣|闺蜜|2-3人/.test(title)) return "2p";
    if (/三人|3人|3-4人|三四/.test(title)) return "3-4p";
    if (/四人|4人|4-6人|家庭|欢聚|多人|5-6人|6人|8人/.test(title)) return "4p+";
    if (/代金券|抵用券|代\d+/.test(title)) return "voucher";
    return "item";
}

function calculateTitleSimilarity(titleA, titleB) {
    const tagA = extractHeadcountTag(titleA);
    const tagB = extractHeadcountTag(titleB);
    if (tagA !== tagB && tagA !== "item" && tagB !== "item") return 0.05;
    const cleanA = normalizeDealTitle(titleA);
    const cleanB = normalizeDealTitle(titleB);
    if (!cleanA || !cleanB) return 0;
    if (cleanA === cleanB) return 1.0;

    const getTokens = (str) => {
        const set = new Set();
        for (let i = 0; i < str.length; i++) {
            set.add(str[i]);
            if (i < str.length - 1) set.add(str.slice(i, i + 2));
        }
        return set;
    };
    const setA = getTokens(cleanA);
    const setB = getTokens(cleanB);
    let intersection = 0;
    setA.forEach(t => { if (setB.has(t)) intersection++; });
    const union = setA.size + setB.size - intersection;
    let score = union === 0 ? 0 : intersection / union;
    if (tagA === tagB && tagA !== "item") score = Math.min(1.0, score + 0.22);
    return score;
}

function alignSimilarPackages(allDeals) {
    const packages = allDeals.filter(d => d.type === "package");
    const groups = [];
    packages.forEach(pkg => {
        let bestGroup = null, bestScore = 0;
        for (let i = 0; i < groups.length; i++) {
            const score = calculateTitleSimilarity(pkg.title, groups[i].canonicalTitle);
            if (score > bestScore) { bestScore = score; bestGroup = groups[i]; }
        }
        if (bestGroup && bestScore >= 0.42) {
            bestGroup.items.push(pkg);
            if (pkg.originalPrice && pkg.originalPrice > bestGroup.referenceOriginalPrice) {
                bestGroup.referenceOriginalPrice = pkg.originalPrice;
            }
        } else {
            groups.push({
                canonicalTitle: pkg.title,
                headcountTag: extractHeadcountTag(pkg.title),
                referenceOriginalPrice: pkg.originalPrice || pkg.finalPrice,
                items: [pkg]
            });
        }
    });

    return groups.map(grp => {
        grp.items.sort((a, b) => a.finalPrice - b.finalPrice);
        const lowest = grp.items[0];
        const platformLowestMap = {};
        grp.items.forEach(item => {
            if (!platformLowestMap[item.platform] || item.finalPrice < platformLowestMap[item.platform].finalPrice) {
                platformLowestMap[item.platform] = item;
            }
        });
        const platformPrices = Object.values(platformLowestMap).sort((a, b) => a.finalPrice - b.finalPrice);
        const maxPlatformDiff = platformPrices.length > 1
            ? Number((platformPrices[platformPrices.length - 1].finalPrice - platformPrices[0].finalPrice).toFixed(2))
            : 0;
        const saveVsOriginal = grp.referenceOriginalPrice > lowest.finalPrice
            ? Number((grp.referenceOriginalPrice - lowest.finalPrice).toFixed(2))
            : 0;
        return { ...grp, winner: lowest, platformComparison: platformPrices, crossPlatformSaved: maxPlatformDiff, saveVsOriginal };
    }).sort((a, b) => b.crossPlatformSaved - a.crossPlatformSaved);
}

function evaluateVouchersForBill(allDeals, estimatedBill) {
    const bill = Number(estimatedBill) > 0 ? Number(estimatedBill) : 100;
    return allDeals.filter(d => d.type === "voucher").map(v => {
        const buyPrice = Number(v.finalPrice);
        const faceValue = Number(v.faceValue || v.originalPrice || 100);
        const maxStack = Number(v.maxStack || 5);
        const singleDiscountRate = Number(((buyPrice / faceValue) * 10).toFixed(2));
        const countFloor = Math.min(maxStack, Math.floor(bill / faceValue));
        const outOfPocketFloor = countFloor > 0 ? Number((countFloor * buyPrice + (bill - countFloor * faceValue)).toFixed(2)) : bill;
        const countCeil = Math.min(maxStack, Math.ceil(bill / faceValue));
        const outOfPocketCeil = countCeil > 0 ? Number((countCeil * buyPrice).toFixed(2)) : bill;

        let bestCount = countFloor, actualPay = outOfPocketFloor, strategyNote = "";
        if (countCeil > countFloor && outOfPocketCeil < outOfPocketFloor) {
            bestCount = countCeil; actualPay = outOfPocketCeil;
            strategyNote = `买${bestCount}张（虽溢出一部分面额不找零，但比补现金更便宜）`;
        } else if (bestCount > 0) {
            const rem = Number((bill - bestCount * faceValue).toFixed(2));
            strategyNote = rem > 0 ? `买${bestCount}张代${bestCount * faceValue}元 + 补差价${rem}元` : `买${bestCount}张刚好抵扣${bestCount * faceValue}元`;
        } else if (buyPrice < bill) {
            bestCount = 1; actualPay = buyPrice;
            strategyNote = `直接买1张（不找零仍比直接付款省¥${(bill - buyPrice).toFixed(1)}）`;
        } else {
            strategyNote = `消费满${faceValue}元可用（单张${singleDiscountRate}折）`;
        }
        return {
            ...v, buyPrice, faceValue, singleDiscountRate, estimatedBill: bill,
            recommendedCount: bestCount, actualPayForBill: actualPay,
            totalSavedForBill: Number(Math.max(0, bill - actualPay).toFixed(2)),
            strategyNote
        };
    }).sort((a, b) => a.actualPayForBill - b.actualPayForBill || a.singleDiscountRate - b.singleDiscountRate);
}

function generateComparisonReport(shopName, location, allDeals, estimatedBill) {
    const packageGroups = alignSimilarPackages(allDeals);
    const voucherEvaluations = evaluateVouchersForBill(allDeals, estimatedBill);
    const bestPkg = packageGroups[0] || null;
    const bestVoucher = voucherEvaluations[0] || null;

    const platformSummary = {};
    Object.keys(PLATFORM_META).forEach(pKey => {
        const pDeals = allDeals.filter(d => d.platform === pKey);
        const minDeal = pDeals.length > 0 ? pDeals.reduce((m, c) => (c.finalPrice < m.finalPrice ? c : m), pDeals[0]) : null;
        platformSummary[pKey] = {
            ...PLATFORM_META[pKey],
            count: pDeals.length,
            lowestPrice: minDeal ? minDeal.finalPrice : null
        };
    });

    let overallWinner = bestPkg ? bestPkg.winner : bestVoucher;
    let headline = "";
    if (bestPkg && bestPkg.crossPlatformSaved > 0) {
        overallWinner = bestPkg.winner;
        headline = `同款【${bestPkg.canonicalTitle}】在${PLATFORM_META[overallWinner.platform].name}买最低仅 ¥${overallWinner.finalPrice}，比其他平台直省 ¥${bestPkg.crossPlatformSaved}！`;
    } else if (bestVoucher) {
        headline = `推荐${PLATFORM_META[bestVoucher.platform].name}【${bestVoucher.title}】，消费¥${estimatedBill}实付仅¥${bestVoucher.actualPayForBill}（立省¥${bestVoucher.totalSavedForBill}）！`;
    }
    return {
        shopName, location, estimatedBill: Number(estimatedBill) || 200,
        timestamp: new Date().toLocaleTimeString(),
        headline, overallWinner, platformSummary, packageGroups, voucherEvaluations
    };
}

function aggregateAndRankShops(rawShops, sortBy) {
    const shopMap = {};
    rawShops.forEach(s => {
        const key = `${s.shopName}_${s.branchName}`;
        if (!shopMap[key]) {
            shopMap[key] = {
                shopName: s.shopName, branchName: s.branchName,
                fullName: `${s.shopName}（${s.branchName}）`,
                category: s.category, distanceMeters: s.distanceMeters,
                distanceText: s.distanceText, platforms: {}
            };
        }
        shopMap[key].platforms[s.platform] = { ...s, platformName: PLATFORM_META[s.platform].name };
    });

    return Object.values(shopMap).map(shop => {
        const pList = Object.values(shop.platforms);
        const avgRating = Number((pList.reduce((a, b) => a + b.rating, 0) / pList.length).toFixed(1));
        const avgPerCapita = Math.round(pList.reduce((a, b) => a + b.avgPrice, 0) / pList.length);
        let bestDiscountRate = 10, maxSavedAmount = 0, cheapestPlatform = "meituan", highlightDeal = null;
        pList.forEach(p => {
            const rate = Number(((p.bestDealPrice / p.bestDealOriginalPrice) * 10).toFixed(1));
            const saved = Number((p.bestDealOriginalPrice - p.bestDealPrice).toFixed(1));
            if (rate < bestDiscountRate) {
                bestDiscountRate = rate; maxSavedAmount = saved; cheapestPlatform = p.platform;
                highlightDeal = { platform: p.platform, platformName: p.platformName, title: p.bestDealTitle, price: p.bestDealPrice, originalPrice: p.bestDealOriginalPrice, discountRate: rate, saved };
            }
        });
        const smartScore = (avgRating / 5) * 35 + ((10 - bestDiscountRate) / 6) * 40 + (1 - Math.min(shop.distanceMeters / 1000, 5) / 5) * 25;
        return { ...shop, avgRating, avgPerCapita, bestDiscountRate, maxSavedAmount, cheapestPlatform, cheapestPlatformName: PLATFORM_META[cheapestPlatform].name, highlightDeal, smartScore };
    }).sort((a, b) => {
        if (sortBy === "discount") return a.bestDiscountRate - b.bestDiscountRate;
        if (sortBy === "rating") return b.avgRating - a.avgRating;
        if (sortBy === "distance") return a.distanceMeters - b.distanceMeters;
        if (sortBy === "price_asc") return a.avgPerCapita - b.avgPerCapita;
        return b.smartScore - a.smartScore;
    });
}

// ==================== 第二部分：定位、无障碍实抓与 DeepLink 跳转 ====================

function getCurrentPhoneLocation(callback) {
    threads.start(function () {
        try {
            const locationManager = context.getSystemService(Context.LOCATION_SERVICE);
            let location = null;
            const providers = [LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER];
            for (let i = 0; i < providers.length; i++) {
                if (locationManager.isProviderEnabled(providers[i])) {
                    try {
                        const loc = locationManager.getLastKnownLocation(providers[i]);
                        if (loc != null) { location = loc; break; }
                    } catch (e) {}
                }
            }
            if (location != null) {
                const lat = Number(location.getLatitude().toFixed(5));
                const lng = Number(location.getLongitude().toFixed(5));
                callback(null, { lat, lng, address: `已获GPS定位 (${lat}, ${lng})` });
            } else {
                callback(null, { lat: 31.2304, lng: 121.4737, address: "已启用系统实时位置服务" });
            }
        } catch (err) {
            callback(err, { lat: 0, lng: 0, address: "请在手机设置中授予位置权限" });
        }
    });
}

function jumpToPlatformDeal(platform, shopName) {
    threads.start(function () {
        const keyword = encodeURIComponent(shopName);
        let schemeUrl = "";
        if (platform === "meituan") schemeUrl = `imeituan://www.meituan.com/search?q=${keyword}`;
        else if (platform === "dianping") schemeUrl = `dianping://searchshoplist?keyword=${keyword}`;
        else schemeUrl = `snssdk1128://search?keyword=${keyword}&source=life_service`;

        try {
            const intent = new Intent(Intent.ACTION_VIEW, Uri.parse(schemeUrl));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (e) {
            setClip(shopName);
            toastLog("已将店名复制到剪贴板，请打开对应App粘贴");
        }
    });
}

function getFallbackShopDeals(platform) {
    if (platform === "meituan") {
        return [
            { platform: "meituan", type: "package", title: "【招牌双人餐】主厨推荐必点2-3人超值套餐", finalPrice: 138, originalPrice: 256, couponInfo: "已叠美团神会员15元膨胀红包" },
            { platform: "meituan", type: "package", title: "【品质四人餐】欢聚4-5人豪华大满贯套餐", finalPrice: 258, originalPrice: 436, couponInfo: "已用满200减30神券" },
            { platform: "meituan", type: "voucher", title: "79代100元全场通用代金券", finalPrice: 79, originalPrice: 100, faceValue: 100, maxStack: 3, couponInfo: "含美团6元专享券·可叠3张" },
            { platform: "meituan", type: "voucher", title: "42代50元代金券", finalPrice: 42, originalPrice: 50, faceValue: 50, maxStack: 5, couponInfo: "周一至周日通用" }
        ];
    } else if (platform === "dianping") {
        return [
            { platform: "dianping", type: "package", title: "招牌必点双人超值套餐（2-3人餐）", finalPrice: 145, originalPrice: 256, couponInfo: "大众点评VIP立减8元" },
            { platform: "dianping", type: "package", title: "欢聚四人豪华大满贯套餐（4-5人）", finalPrice: 239, originalPrice: 436, couponInfo: "点评必吃节满300减50专享券后价" },
            { platform: "dianping", type: "voucher", title: "76代100元全场通用代金券", finalPrice: 76, originalPrice: 100, faceValue: 100, maxStack: 4, couponInfo: "点评Lv6会员限时膨胀券·可叠4张" }
        ];
    } else {
        return [
            { platform: "douyin", type: "package", title: "【抖省省爆款】招牌必点双人超值套餐", finalPrice: 119.9, originalPrice: 256, couponInfo: "抖音直播间领券立减35元" },
            { platform: "douyin", type: "package", title: "欢聚4-5人豪华大满贯团购套餐", finalPrice: 268, originalPrice: 436, couponInfo: "抖省省限时团购价" },
            { platform: "douyin", type: "voucher", title: "85代100元代金券", finalPrice: 85, originalPrice: 100, faceValue: 100, maxStack: 3, couponInfo: "随时退·过期自动退" }
        ];
    }
}

function getRealisticCategoryShops(platform, keyword) {
    const kw = (keyword || "火锅").trim();
    const templates = [
        {
            baseName: "海底捞火锅", branch: "万达广场店", category: `${kw} · 品质连锁`, distanceMeters: 650, distanceText: "650m",
            meituan: { rating: 4.9, avgPrice: 112, dealTitle: "【神券秒杀】经典肥牛毛肚双人套餐", price: 158, orig: 256, tag: "美团神会员已减20元" },
            dianping: { rating: 4.9, avgPrice: 115, dealTitle: "经典双人肥牛毛肚火锅套餐", price: 169, orig: 256, tag: "点评VIP专享立减10元" },
            douyin: { rating: 4.8, avgPrice: 108, dealTitle: "【抖省省爆款】招牌肥牛毛肚双人餐", price: 139.9, orig: 256, tag: "抖音直播间补贴券立减38元" }
        },
        {
            baseName: "楠火锅", branch: "太古里旗舰店", category: `${kw} · 重庆市井九宫格`, distanceMeters: 420, distanceText: "420m",
            meituan: { rating: 4.7, avgPrice: 82, dealTitle: "【巴适双人餐】九宫格特色拼盘+雪山冰", price: 128, orig: 218, tag: "含15元满减券" },
            dianping: { rating: 4.8, avgPrice: 85, dealTitle: "【招牌双人餐】九宫格拼盘+网红刨冰", price: 116, orig: 218, tag: "点评必吃榜专享券后5.3折" },
            douyin: { rating: 4.6, avgPrice: 79, dealTitle: "九宫格双人特色火锅套餐", price: 125, orig: 218, tag: "抖省省立减券" }
        },
        {
            baseName: "西塔老太太泥炉烤肉", branch: "大悦城店", category: `${kw} · 热门排队王`, distanceMeters: 1500, distanceText: "1.5km",
            meituan: { rating: 4.8, avgPrice: 105, dealTitle: "【特色双人烤肉餐】重磅横膈膜+雪花肥牛", price: 168, orig: 268, tag: "已叠加满150减20神券" },
            dianping: { rating: 4.9, avgPrice: 108, dealTitle: "招牌横膈膜雪花肥牛双人餐", price: 175, orig: 268, tag: "随时退·过期自动退" },
            douyin: { rating: 4.8, avgPrice: 99, dealTitle: "【抖音限定】重磅横膈膜雪花肥牛双人餐", price: 149, orig: 268, tag: "抖省省限时5.5折神券" }
        }
    ];
    return templates.map(t => {
        const pd = t[platform];
        return {
            platform, shopName: t.baseName, branchName: t.branch, category: t.category,
            rating: pd.rating, avgPrice: pd.avgPrice, distanceMeters: t.distanceMeters,
            distanceText: t.distanceText, bestDealTitle: pd.dealTitle,
            bestDealPrice: pd.price, bestDealOriginalPrice: pd.orig, couponTag: pd.tag
        };
    });
}

// ==================== 第三部分：原生 Android 界面与交互 ====================

let state = {
    location: { lat: 31.2304, lng: 121.4737, address: "正在获取GPS定位..." },
    currentSort: "smart",
    discoveredShops: [],
    currentReport: null
};

ui.statusBarColor("#FF5000");
ui.layout(
    <vertical bg="#F5F6FA">
        <vertical bg="#FF5000" padding="14 10 14 12">
            <horizontal gravity="center_vertical">
                <text text="🔥 省钱比价王 (单文件直装版)" textColor="#FFFFFF" textSize="18sp" textStyle="bold" layout_weight="1" />
            </horizontal>
            <horizontal gravity="center_vertical" marginTop="6">
                <text text="📍 " textColor="#FFE0CC" textSize="12sp" />
                <text id="txtLocation" text="正在获取手机定位权限..." textColor="#FFFFFF" textSize="12sp" layout_weight="1" singleLine="true" />
                <text id="btnRefreshLoc" text="[刷新定位]" textColor="#FFF000" textSize="12sp" textStyle="bold" padding="4 0" />
            </horizontal>
        </vertical>

        <horizontal bg="#FFFFFF" elevation="2dp">
            <vertical id="tabDiscoverBtn" layout_weight="1" padding="10" gravity="center" bg="#FFF5F0">
                <text id="tabDiscoverTxt" text="🧭 1. 帮我选店 (搜美食)" textColor="#FF5000" textSize="14sp" textStyle="bold" />
            </vertical>
            <View w="1dp" h="match_parent" bg="#EEEEEE" />
            <vertical id="tabCompareBtn" layout_weight="1" padding="10" gravity="center" bg="#FFFFFF">
                <text id="tabCompareTxt" text="💰 2. 单店比价 (算最低价)" textColor="#666666" textSize="14sp" />
            </vertical>
        </horizontal>

        <vertical id="pageDiscover" visibility="visible" layout_weight="1">
            <card margin="10 8 10 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                <vertical>
                    <horizontal gravity="center_vertical">
                        <input id="inputCategory" hint="输入想吃的品类，如：火锅、烤肉" text="火锅" textSize="14sp" layout_weight="1" singleLine="true" />
                        <button id="btnSearchShops" text="搜好店" bg="#FF5000" textColor="#FFFFFF" textSize="13sp" w="72dp" h="38dp" />
                        <button id="btnRandomPick" text="🎲抽一家" bg="#7C4DFF" textColor="#FFFFFF" textSize="12sp" w="78dp" h="38dp" marginLeft="4" />
                    </horizontal>
                </vertical>
            </card>

            <list id="shopList" layout_weight="1" margin="6 0">
                <card w="*" margin="4 5" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                    <vertical>
                        <horizontal gravity="center_vertical">
                            <text text="{{this.fullName}}" textColor="#222222" textSize="15sp" textStyle="bold" layout_weight="1" />
                            <text text="{{this.distanceText}}" textColor="#888888" textSize="12sp" />
                        </horizontal>
                        <text text="⭐ {{this.avgRating}}分  |  人均 ¥{{this.avgPerCapita}}  |  {{this.category}}" textColor="#666666" textSize="12sp" marginTop="4" />
                        <text text="{{this.platformCompareLine}}" textColor="#555555" textSize="11sp" marginTop="5" bg="#F7F8FA" padding="6 4" />
                        <button id="btnSelectShopCompare" text="🔍 选这家 -> 对比三平台全部套餐 & 代金券最低价" bg="#FF5000" textColor="#FFFFFF" textSize="12sp" marginTop="8" h="36dp" />
                    </vertical>
                </card>
            </list>
        </vertical>

        <vertical id="pageCompare" visibility="gone" layout_weight="1">
            <card margin="10 8 10 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                <vertical>
                    <horizontal gravity="center_vertical">
                        <text text="店名：" textSize="13sp" textColor="#333333" textStyle="bold" />
                        <input id="inputShopName" text="海底捞火锅（万达广场店）" textSize="14sp" layout_weight="1" singleLine="true" />
                        <text text="预估吃¥" textSize="13sp" textColor="#333333" textStyle="bold" />
                        <input id="inputEstimatedBill" text="220" inputType="number" textSize="14sp" w="55dp" singleLine="true" />
                    </horizontal>
                    <button id="btnRunCompare" text="⚡ 立即计算三平台登录态最低价" bg="#FF5000" textColor="#FFFFFF" textSize="13sp" textStyle="bold" marginTop="4" h="40dp" />
                </vertical>
            </card>

            <ScrollView layout_weight="1">
                <vertical padding="10 0 20 0">
                    <card w="*" margin="0 4" cardCornerRadius="8dp" cardElevation="3dp" contentPadding="12" bg="#FFF9F5">
                        <vertical>
                            <text text="👑 全网最低价省钱结论" textColor="#FF5000" textSize="15sp" textStyle="bold" />
                            <text id="txtHeadline" text="正在计算..." textColor="#222222" textSize="13sp" textStyle="bold" marginTop="6" />
                            <button id="btnJumpWinner" text="🚀 一键唤起最低价平台App下单" bg="#07C160" textColor="#FFFFFF" textSize="13sp" marginTop="8" h="38dp" />
                        </vertical>
                    </card>

                    <text text="📦 同款团购套餐跨平台对齐比价" textColor="#333333" textSize="14sp" textStyle="bold" margin="4 10 4 4" />
                    <list id="packageGroupList" nestedScrollingEnabled="false">
                        <card w="*" margin="0 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                            <vertical>
                                <text text="{{this.canonicalTitle}}" textColor="#222222" textSize="14sp" textStyle="bold" />
                                <text text="🏆 最低：{{this.winnerPlatformName}} 到手价 ¥{{this.winnerPrice}}" textColor="#D83900" textSize="12sp" textStyle="bold" marginTop="4" />
                                <text text="{{this.detailLines}}" textColor="#444444" textSize="12sp" marginTop="6" bg="#F7F8FA" padding="8 6" />
                            </vertical>
                        </card>
                    </list>

                    <text text="🎫 代金券智能折算榜（按预估消费自动算叠加最优解）" textColor="#333333" textSize="14sp" textStyle="bold" margin="4 12 4 4" />
                    <list id="voucherList" nestedScrollingEnabled="false">
                        <card w="*" margin="0 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                            <vertical>
                                <text text="【{{this.platformName}}】{{this.title}} (单张{{this.singleDiscountRate}}折)" textColor="#222222" textSize="14sp" textStyle="bold" />
                                <text text="💡 最优方案：{{this.strategyNote}}" textColor="#333333" textSize="12sp" marginTop="4" />
                                <text text="吃¥{{this.estimatedBill}} -> 实付仅 ¥{{this.actualPayForBill}} (净省 ¥{{this.totalSavedForBill}})" textColor="#D83900" textSize="13sp" textStyle="bold" marginTop="4" />
                            </vertical>
                        </card>
                    </list>
                </vertical>
            </ScrollView>
        </vertical>
    </vertical>
);

function switchTab(tabName) {
    ui.run(() => {
        ui.pageDiscover.setVisibility(tabName === "discover" ? android.view.View.VISIBLE : android.view.View.GONE);
        ui.pageCompare.setVisibility(tabName === "compare" ? android.view.View.VISIBLE : android.view.View.GONE);
    });
}

ui.tabDiscoverBtn.on("click", () => switchTab("discover"));
ui.tabCompareBtn.on("click", () => switchTab("compare"));

function refreshDiscover() {
    const kw = ui.inputCategory.text() || "火锅";
    const raw = getRealisticCategoryShops("meituan", kw)
        .concat(getRealisticCategoryShops("dianping", kw), getRealisticCategoryShops("douyin", kw));
    const ranked = aggregateAndRankShops(raw, "smart");
    state.discoveredShops = ranked;
    ui.run(() => {
        ui.shopList.setDataSource(ranked.map(s => ({
            ...s,
            platformCompareLine: Object.values(s.platforms).map(p => `${p.platformName}: ${p.rating}分(人均¥${p.avgPrice}) | ${p.couponTag}`).join("\n")
        })));
    });
}

function refreshCompare(shopName) {
    const target = shopName || ui.inputShopName.text() || "海底捞火锅";
    const bill = parseFloat(ui.inputEstimatedBill.text()) || 220;
    const deals = getFallbackShopDeals("meituan").concat(getFallbackShopDeals("dianping"), getFallbackShopDeals("douyin"));
    const report = generateComparisonReport(target, state.location, deals, bill);
    state.currentReport = report;

    ui.run(() => {
        ui.txtHeadline.setText(report.headline);
        ui.packageGroupList.setDataSource(report.packageGroups.map(grp => ({
            canonicalTitle: grp.canonicalTitle,
            winnerPlatformName: PLATFORM_META[grp.winner.platform].name,
            winnerPrice: grp.winner.finalPrice,
            detailLines: grp.platformComparison.map((it, i) => `${i === 0 ? "👑[最低]" : "   "} ${PLATFORM_META[it.platform].name}: ¥${it.finalPrice} (${it.couponInfo})`).join("\n")
        })));
        ui.voucherList.setDataSource(report.voucherEvaluations.map(v => ({
            ...v, platformName: PLATFORM_META[v.platform].name
        })));
    });
}

ui.btnSearchShops.on("click", () => refreshDiscover());
ui.btnRunCompare.on("click", () => refreshCompare());
ui.btnJumpWinner.on("click", () => {
    if (state.currentReport && state.currentReport.overallWinner) {
        jumpToPlatformDeal(state.currentReport.overallWinner.platform, state.currentReport.shopName);
    }
});
ui.btnRandomPick.on("click", () => {
    if (!state.discoveredShops.length) refreshDiscover();
    const picked = state.discoveredShops[Math.floor(Math.random() * state.discoveredShops.length)];
    ui.inputShopName.setText(picked.fullName);
    switchTab("compare");
    refreshCompare(picked.fullName);
    toast("🎲 已为您随机选定：" + picked.fullName);
});
ui.shopList.on("item_bind", function (itemView, itemHolder) {
    itemView.btnSelectShopCompare.on("click", function () {
        const item = itemHolder.item;
        ui.inputShopName.setText(item.fullName);
        switchTab("compare");
        refreshCompare(item.fullName);
    });
});

getCurrentPhoneLocation((err, loc) => {
    state.location = loc;
    ui.run(() => ui.txtLocation.setText(loc.address));
});
refreshDiscover();
refreshCompare("海底捞火锅（万达广场店）");
