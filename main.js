"ui";

/**
 * 省钱比价王 - 美团 / 大众点评 / 抖省省 跨平台登录态智能选店与比价助手
 * 运行环境：Android AutoX.js v6 / Auto.js Pro（支持直接打包为独立手机APK）
 */

const comparator = require("./engine/comparator.js");
const locationUtil = require("./utils/location_and_deeplink.js");
const scrapers = require("./scrapers/platform_scrapers.js");

// 全局运行状态
let state = {
    location: {
        lat: 31.230416,
        lng: 121.473701,
        address: "正在获取手机GPS定位..."
    },
    currentSort: "smart",
    discoveredShops: [],
    currentReport: null,
    realAccessibilityMode: false, // false=极速沙盒/兜底预览, true=真机无障碍拉起三大App实抓
    floatyWindow: null
};

// ==================== 原生 Android UI 布局 ====================
ui.statusBarColor("#FF5000");
ui.layout(
    <vertical bg="#F5F6FA">
        {/* 顶部标题与定位状态栏 */}
        <vertical bg="#FF5000" padding="14 10 14 12">
            <horizontal gravity="center_vertical">
                <text text="🔥 省钱比价王" textColor="#FFFFFF" textSize="19sp" textStyle="bold" layout_weight="1" />
                <button id="btnFloaty" text="开启悬浮球" style="Widget.AppCompat.Button.Small" textColor="#FF5000" bg="#FFFFFF" padding="8 2" textSize="11sp" />
            </horizontal>
            <horizontal gravity="center_vertical" marginTop="6">
                <text text="📍 " textColor="#FFE0CC" textSize="12sp" />
                <text id="txtLocation" text="正在获取手机定位权限..." textColor="#FFFFFF" textSize="12sp" layout_weight="1" singleLine="true" ellipsize="end" />
                <text id="btnRefreshLoc" text="[刷新定位]" textColor="#FFF000" textSize="12sp" textStyle="bold" padding="4 0" />
            </horizontal>
        </vertical>

        {/* 核心功能切换 Tab: 1.帮我选店(搜品类/附近)  2.单店比价(抓最低价) */}
        <horizontal bg="#FFFFFF" elevation="2dp">
            <vertical id="tabDiscoverBtn" layout_weight="1" padding="10" gravity="center" bg="#FFF5F0">
                <text id="tabDiscoverTxt" text="🧭 1. 帮我选店 (搜美食)" textColor="#FF5000" textSize="14sp" textStyle="bold" />
            </vertical>
            <View w="1dp" h="match_parent" bg="#EEEEEE" />
            <vertical id="tabCompareBtn" layout_weight="1" padding="10" gravity="center" bg="#FFFFFF">
                <text id="tabCompareTxt" text="💰 2. 单店比价 (算最低价)" textColor="#666666" textSize="14sp" />
            </vertical>
        </horizontal>

        {/* ==================== 页面 1：帮我选店（搜索品类/附近好店） ==================== */}
        <vertical id="pageDiscover" visibility="visible" layout_weight="1">
            <card margin="10 8 10 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                <vertical>
                    <horizontal gravity="center_vertical">
                        <input id="inputCategory" hint="输入想吃的品类/商圈，如：火锅、烤肉" text="火锅" textSize="14sp" layout_weight="1" singleLine="true" />
                        <button id="btnSearchShops" text="搜好店" bg="#FF5000" textColor="#FFFFFF" textSize="13sp" w="72dp" h="38dp" />
                    </horizontal>

                    {/* 热门美食快捷标签 + 随机帮我选一家 */}
                    <horizontal marginTop="6" gravity="center_vertical">
                        <text text="热门：" textSize="11sp" textColor="#888888" />
                        <text id="tagHotpot" text="🍲火锅" textSize="11sp" textColor="#FF5000" bg="#FFF0E8" padding="6 3" margin="2" />
                        <text id="tagBbq" text="🥩烤肉" textSize="11sp" textColor="#FF5000" bg="#FFF0E8" padding="6 3" margin="2" />
                        <text id="tagHunan" text="🌶️湘菜川菜" textSize="11sp" textColor="#FF5000" bg="#FFF0E8" padding="6 3" margin="2" />
                        <text id="tagBuffet" text="🍣日料自助" textSize="11sp" textColor="#FF5000" bg="#FFF0E8" padding="6 3" margin="2" />
                        <View layout_weight="1" />
                        <text id="btnRandomPick" text="🎲 帮我抽一家" textSize="11sp" textColor="#FFFFFF" bg="#7C4DFF" padding="7 4" />
                    </horizontal>

                    {/* 排序筛选栏 */}
                    <horizontal marginTop="8" gravity="center_vertical">
                        <text id="sortSmart" text="综合推荐" textSize="12sp" textColor="#FF5000" textStyle="bold" padding="6 2" />
                        <text id="sortDiscount" text="羊毛最厚" textSize="12sp" textColor="#666666" padding="6 2" />
                        <text id="sortRating" text="口碑最高" textSize="12sp" textColor="#666666" padding="6 2" />
                        <text id="sortDistance" text="离我最近" textSize="12sp" textColor="#666666" padding="6 2" />
                        <text id="sortPrice" text="人均最低" textSize="12sp" textColor="#666666" padding="6 2" />
                    </horizontal>
                </vertical>
            </card>

            {/* 聚合门店推荐列表 */}
            <list id="shopList" layout_weight="1" margin="6 0">
                <card w="*" margin="4 5" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                    <vertical>
                        <horizontal gravity="center_vertical">
                            <text text="{{this.fullName}}" textColor="#222222" textSize="15sp" textStyle="bold" layout_weight="1" />
                            <text text="{{this.distanceText}}" textColor="#888888" textSize="12sp" />
                        </horizontal>

                        <horizontal marginTop="4" gravity="center_vertical">
                            <text text="⭐ {{this.avgRating}}分" textColor="#FF6600" textSize="12sp" textStyle="bold" />
                            <text text="  |  人均 ¥{{this.avgPerCapita}}" textColor="#666666" textSize="12sp" />
                            <text text="  |  {{this.category}}" textColor="#888888" textSize="12sp" />
                        </horizontal>

                        {/* 三平台评分与神券摘要 */}
                        <text text="{{this.platformCompareLine}}" textColor="#555555" textSize="11sp" marginTop="5" bg="#F7F8FA" padding="6 4" />

                        {/* 该店全网最划算的王牌优惠 */}
                        <horizontal marginTop="6" gravity="center_vertical" bg="#FFF5F0" padding="6">
                            <text text="🏆 最低在{{this.cheapestPlatformName}}" textColor="#FFFFFF" bg="#FF5000" textSize="10sp" padding="4 2" />
                            <text text=" {{this.bestDealSummary}}" textColor="#D83900" textSize="12sp" textStyle="bold" layout_weight="1" singleLine="true" ellipsize="end" />
                        </horizontal>

                        <horizontal marginTop="8" gravity="right">
                            <button id="btnSelectShopCompare" text="🔍 选这家 -> 抓取三平台全部套餐&代金券比价" bg="#FF5000" textColor="#FFFFFF" textSize="12sp" w="*" h="36dp" />
                        </horizontal>
                    </vertical>
                </card>
            </list>
        </vertical>

        {/* ==================== 页面 2：单店深度比价（同名套餐对齐 + 代金券折算） ==================== */}
        <vertical id="pageCompare" visibility="gone" layout_weight="1">
            <card margin="10 8 10 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                <vertical>
                    <horizontal gravity="center_vertical">
                        <text text="目标店名：" textSize="13sp" textColor="#333333" textStyle="bold" />
                        <input id="inputShopName" hint="输入店名，如：海底捞火锅" text="海底捞火锅（万达广场店）" textSize="14sp" layout_weight="1" singleLine="true" />
                    </horizontal>

                    <horizontal gravity="center_vertical" marginTop="2">
                        <text text="预估消费(元)：" textSize="13sp" textColor="#333333" textStyle="bold" />
                        <input id="inputEstimatedBill" hint="用于计算代金券叠加最优解" text="220" inputType="number" textSize="14sp" w="80dp" singleLine="true" />
                        <Switch id="switchRealMode" text="真机拉起App实抓" checked="false" textSize="11sp" layout_weight="1" gravity="right|center_vertical" />
                    </horizontal>

                    <button id="btnRunCompare" text="⚡ 立即抓取美团 / 点评 / 抖省省登录态最低价" bg="#FF5000" textColor="#FFFFFF" textSize="13sp" textStyle="bold" marginTop="4" h="40dp" />
                    <text id="txtProgress" text="准备就绪：将对比您手机各平台登录态下的神券、团购套餐及代金券折算最低价" textSize="11sp" textColor="#888888" marginTop="4" />
                </vertical>
            </card>

            <ScrollView layout_weight="1">
                <vertical padding="10 0 20 0">
                    {/* 1. 全局最优省钱决策大卡片 */}
                    <card w="*" margin="0 4" cardCornerRadius="8dp" cardElevation="3dp" contentPadding="12" bg="#FFF9F5">
                        <vertical>
                            <horizontal gravity="center_vertical">
                                <text text="👑 全网最低价省钱结论" textColor="#FF5000" textSize="15sp" textStyle="bold" layout_weight="1" />
                                <text id="txtWinnerPlatformBadge" text="抖省省最低" textColor="#FFFFFF" bg="#FE2C55" textSize="11sp" padding="6 2" />
                            </horizontal>
                            <text id="txtHeadline" text="点击上方按钮开始跨平台比价..." textColor="#222222" textSize="13sp" textStyle="bold" marginTop="6" />
                            <text id="txtPlatformOverview" text="" textColor="#666666" textSize="11sp" marginTop="4" />
                            <button id="btnJumpWinner" text="🚀 一键直达最低价平台购买页" bg="#07C160" textColor="#FFFFFF" textSize="13sp" marginTop="8" h="38dp" />
                        </vertical>
                    </card>

                    {/* 2. 同名/同类套餐智能对齐比价列表 */}
                    <text text="📦 同款/同类团购套餐跨平台对齐比价" textColor="#333333" textSize="14sp" textStyle="bold" margin="4 10 4 4" />
                    <list id="packageGroupList" nestedScrollingEnabled="false">
                        <card w="*" margin="0 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                            <vertical>
                                <horizontal gravity="center_vertical">
                                    <text text="{{this.tagBadge}}" textColor="#FFFFFF" bg="#FF5000" textSize="10sp" padding="4 2" />
                                    <text text=" {{this.canonicalTitle}}" textColor="#222222" textSize="14sp" textStyle="bold" layout_weight="1" />
                                </horizontal>
                                <text text="🏆 最低：{{this.winnerPlatformName}} 到手价 ¥{{this.winnerPrice}}（{{this.saveBadgeText}}）" textColor="#D83900" textSize="12sp" textStyle="bold" marginTop="5" />
                                <text text="{{this.detailLines}}" textColor="#444444" textSize="12sp" marginTop="6" bg="#F7F8FA" padding="8 6" />
                                <button id="btnJumpPkg" text="直达 {{this.winnerPlatformName}} 抢购 (¥{{this.winnerPrice}})" bg="#FF7700" textColor="#FFFFFF" textSize="12sp" marginTop="6" h="34dp" />
                            </vertical>
                        </card>
                    </list>

                    {/* 3. 代金券结合预估消费智能折算榜 */}
                    <text id="txtVoucherHeader" text="🎫 代金券智能折算比价（按预估消费自动算叠加最优解）" textColor="#333333" textSize="14sp" textStyle="bold" margin="4 12 4 4" />
                    <list id="voucherList" nestedScrollingEnabled="false">
                        <card w="*" margin="0 4" cardCornerRadius="8dp" cardElevation="2dp" contentPadding="10">
                            <vertical>
                                <horizontal gravity="center_vertical">
                                    <text text="{{this.platformName}}" textColor="#FFFFFF" bg="{{this.platformColor}}" textSize="11sp" padding="5 2" />
                                    <text text=" {{this.title}}" textColor="#222222" textSize="14sp" textStyle="bold" layout_weight="1" />
                                    <text text="单张{{this.singleDiscountRate}}折" textColor="#FF5000" textSize="12sp" textStyle="bold" />
                                </horizontal>
                                <text text="💡 最优买法：{{this.strategyNote}}" textColor="#333333" textSize="12sp" marginTop="5" />
                                <horizontal marginTop="4" gravity="center_vertical">
                                    <text text="预估吃¥{{this.estimatedBill}} -> 实付仅 ¥{{this.actualPayForBill}}" textColor="#D83900" textSize="13sp" textStyle="bold" layout_weight="1" />
                                    <text text="净省 ¥{{this.totalSavedForBill}}" textColor="#07C160" textSize="12sp" textStyle="bold" />
                                </horizontal>
                                <text text="优惠说明：{{this.couponInfo}}" textColor="#888888" textSize="11sp" marginTop="3" />
                                <button id="btnJumpVoucher" text="去 {{this.platformName}} 买券" bg="#4A90E2" textColor="#FFFFFF" textSize="11sp" marginTop="6" h="34dp" />
                            </vertical>
                        </card>
                    </list>
                </vertical>
            </ScrollView>
        </vertical>
    </vertical>
);

// ==================== 页面切换与状态渲染 ====================

function switchTab(tabName) {
    ui.run(() => {
        if (tabName === "discover") {
            ui.pageDiscover.setVisibility(android.view.View.VISIBLE);
            ui.pageCompare.setVisibility(android.view.View.GONE);
            ui.tabDiscoverBtn.attr("bg", "#FFF5F0");
            ui.tabDiscoverTxt.setTextColor(colors.parseColor("#FF5000"));
            ui.tabCompareBtn.attr("bg", "#FFFFFF");
            ui.tabCompareTxt.setTextColor(colors.parseColor("#666666"));
        } else {
            ui.pageDiscover.setVisibility(android.view.View.GONE);
            ui.pageCompare.setVisibility(android.view.View.VISIBLE);
            ui.tabCompareBtn.attr("bg", "#FFF5F0");
            ui.tabCompareTxt.setTextColor(colors.parseColor("#FF5000"));
            ui.tabDiscoverBtn.attr("bg", "#FFFFFF");
            ui.tabDiscoverTxt.setTextColor(colors.parseColor("#666666"));
        }
    });
}

ui.tabDiscoverBtn.on("click", () => switchTab("discover"));
ui.tabCompareBtn.on("click", () => switchTab("compare"));

// 1. 初始化并获取手机 GPS 定位
function refreshLocation() {
    ui.run(() => {
        ui.txtLocation.setText("正在请求手机定位权限并获取当前坐标...");
    });
    locationUtil.getCurrentPhoneLocation((err, locInfo) => {
        state.location = locInfo;
        ui.run(() => {
            ui.txtLocation.setText(`${locInfo.address}`);
        });
    });
}

ui.btnRefreshLoc.on("click", () => {
    refreshLocation();
    toast("已刷新当前手机定位");
});

// 2. 选店搜索功能（帮我决定去哪吃）
function executeShopDiscovery(keyword, sortBy) {
    const kw = (keyword || ui.inputCategory.text() || "火锅").trim();
    state.currentSort = sortBy || state.currentSort;

    threads.start(function () {
        const rawShops = scrapers.searchNearbyShopsAcrossPlatforms(kw, (msg) => {
            // 可选进度提示
        });
        const ranked = comparator.aggregateAndRankShops(rawShops, state.currentSort);
        state.discoveredShops = ranked;

        const listData = ranked.map(s => {
            const pLines = Object.values(s.platforms).map(p => {
                return `${p.platformName}: ${p.rating}分(人均¥${p.avgPrice}) | ${p.couponTag || p.bestDealTitle}`;
            }).join("\n");

            const hd = s.highlightDeal;
            const bestSummary = hd
                ? `【${hd.title}】到手¥${hd.price} (原价¥${hd.originalPrice}, 折合${hd.discountRate}折, 立省¥${hd.saved})`
                : `人均约 ¥${s.avgPerCapita}`;

            return {
                ...s,
                platformCompareLine: pLines,
                bestDealSummary: bestSummary
            };
        });

        ui.run(() => {
            ui.shopList.setDataSource(listData);
        });
    });
}

ui.btnSearchShops.on("click", () => executeShopDiscovery(ui.inputCategory.text(), state.currentSort));
ui.tagHotpot.on("click", () => { ui.inputCategory.setText("火锅"); executeShopDiscovery("火锅"); });
ui.tagBbq.on("click", () => { ui.inputCategory.setText("烤肉"); executeShopDiscovery("烤肉"); });
ui.tagHunan.on("click", () => { ui.inputCategory.setText("湘菜川菜"); executeShopDiscovery("湘菜川菜"); });
ui.tagBuffet.on("click", () => { ui.inputCategory.setText("日料自助"); executeShopDiscovery("日料自助"); });

// 排序按钮切换
function updateSortUI(activeId, sortKey) {
    const map = {
        sortSmart: ui.sortSmart,
        sortDiscount: ui.sortDiscount,
        sortRating: ui.sortRating,
        sortDistance: ui.sortDistance,
        sortPrice: ui.sortPrice
    };
    Object.keys(map).forEach(k => {
        map[k].setTextColor(colors.parseColor(k === activeId ? "#FF5000" : "#666666"));
    });
    executeShopDiscovery(ui.inputCategory.text(), sortKey);
}

ui.sortSmart.on("click", () => updateSortUI("sortSmart", "smart"));
ui.sortDiscount.on("click", () => updateSortUI("sortDiscount", "discount"));
ui.sortRating.on("click", () => updateSortUI("sortRating", "rating"));
ui.sortDistance.on("click", () => updateSortUI("sortDistance", "distance"));
ui.sortPrice.on("click", () => updateSortUI("sortPrice", "price_asc"));

// 🎲 随机帮我决定去哪家吃
ui.btnRandomPick.on("click", () => {
    if (!state.discoveredShops || state.discoveredShops.length === 0) {
        toast("请先搜索附近的美食门店");
        return;
    }
    const idx = Math.floor(Math.random() * state.discoveredShops.length);
    const picked = state.discoveredShops[idx];
    dialogs.build({
        title: "🎲 命运之轮帮您选定！",
        content: `今天去吃：【${picked.fullName}】\n\n` +
            `📍 距离您：${picked.distanceText}\n` +
            `⭐ 三平台综合评分：${picked.avgRating} 分（人均 ¥${picked.avgPerCapita}）\n` +
            `💰 最大羊毛在【${picked.cheapestPlatformName}】：\n` +
            `${picked.highlightDeal ? picked.highlightDeal.title + " 仅 ¥" + picked.highlightDeal.price + " (立省¥" + picked.highlightDeal.saved + ")" : ""}`,
        positive: "就吃这家！看三平台比价详情",
        negative: "再抽一次"
    }).on("positive", () => {
        ui.inputShopName.setText(picked.fullName);
        switchTab("compare");
        runSingleShopComparison(picked.fullName);
    }).on("negative", () => {
        ui.btnRandomPick.performClick();
    }).show();
});

// 点击门店列表中的【选这家 -> 深度比价】
ui.shopList.on("item_bind", function (itemView, itemHolder) {
    itemView.btnSelectShopCompare.on("click", function () {
        const item = itemHolder.item;
        ui.inputShopName.setText(item.fullName);
        switchTab("compare");
        runSingleShopComparison(item.fullName);
    });
});

// ==================== 3. 单店三平台深度抓取与比价 ====================

function runSingleShopComparison(targetShopName) {
    const shopName = (targetShopName || ui.inputShopName.text() || "海底捞火锅").trim();
    const estimatedBill = parseFloat(ui.inputEstimatedBill.text()) || 200;
    const isRealScrape = ui.switchRealMode.isChecked();

    if (isRealScrape && auto.service == null) {
        toastLog("请先在系统设置中开启本工具的【无障碍服务】以读取各App登录态价格");
        app.startActivity({ action: "android.settings.ACCESSIBILITY_SETTINGS" });
        return;
    }

    threads.start(function () {
        let allDeals = [];
        const platforms = ["meituan", "dianping", "douyin"];

        for (let i = 0; i < platforms.length; i++) {
            const p = platforms[i];
            const pName = comparator.PLATFORM_META[p].name;
            ui.run(() => {
                ui.txtProgress.setText(`[${i + 1}/3] 正在抓取【${pName}】登录态下的优惠券与团购套餐...`);
            });

            if (isRealScrape) {
                const deals = scrapers.scrapeSinglePlatformShopDeals(p, shopName, (msg) => {
                    ui.run(() => ui.txtProgress.setText(msg));
                });
                allDeals = allDeals.concat(deals);
            } else {
                sleep(250);
                const deals = scrapers.getFallbackShopDeals(p, shopName);
                allDeals = allDeals.concat(deals);
            }
        }

        // 若开启了真机拉起App，抓取完毕后自动切回本比价小程序展示结果
        if (isRealScrape) {
            app.launchPackage(context.getPackageName());
            sleep(600);
        }

        const report = comparator.generateComparisonReport(shopName, state.location, allDeals, estimatedBill);
        state.currentReport = report;
        renderComparisonReportUI(report);
    });
}

function renderComparisonReportUI(report) {
    const headcountLabels = {
        "1p": "单人餐",
        "2p": "双人/2-3人餐",
        "3-4p": "3-4人餐",
        "4p+": "多人欢聚餐",
        "item": "特色套餐"
    };

    const pkgListData = report.packageGroups.map(grp => {
        const w = grp.winner;
        const wMeta = comparator.PLATFORM_META[w.platform];
        const lines = grp.platformComparison.map((item, idx) => {
            const meta = comparator.PLATFORM_META[item.platform];
            const crown = idx === 0 ? "👑 [最低] " : "     ";
            const diffTxt = idx === 0 ? "" : ` (贵 ¥${(item.finalPrice - w.finalPrice).toFixed(1)})`;
            return `${crown}${meta.name}: 到手 ¥${item.finalPrice} (原价¥${item.originalPrice})${diffTxt}\n       └ ${item.couponInfo || "登录态团购价"}`;
        }).join("\n");

        return {
            canonicalTitle: grp.canonicalTitle,
            tagBadge: headcountLabels[grp.headcountTag] || "同款比价",
            winnerPlatform: w.platform,
            winnerPlatformName: wMeta.name,
            winnerPrice: w.finalPrice,
            saveBadgeText: grp.crossPlatformSaved > 0
                ? `比最贵平台省 ¥${grp.crossPlatformSaved} | 比原价省 ¥${grp.saveVsOriginal}`
                : `比门市原价直省 ¥${grp.saveVsOriginal}`,
            detailLines: lines
        };
    });

    const voucherListData = report.voucherEvaluations.map(v => {
        const meta = comparator.PLATFORM_META[v.platform];
        return {
            ...v,
            platformName: meta.name,
            platformColor: meta.color
        };
    });

    const pSum = report.platformSummary;
    const overviewText = `📊 三平台抓取汇总：美团(${pSum.meituan.count}项，最低¥${pSum.meituan.lowestPrice || "--"}) | ` +
        `大众点评(${pSum.dianping.count}项，最低¥${pSum.dianping.lowestPrice || "--"}) | ` +
        `抖省省(${pSum.douyin.count}项，最低¥${pSum.douyin.lowestPrice || "--"})`;

    ui.run(() => {
        ui.txtProgress.setText(`✅ 比价完成（更新时间：${report.timestamp}）`);
        ui.txtHeadline.setText(report.headline);
        ui.txtPlatformOverview.setText(overviewText);
        ui.txtVoucherHeader.setText(`🎫 代金券智能折算榜（按预估消费 ¥${report.estimatedBill} 自动算最优买法）`);

        if (report.overallWinner) {
            const wMeta = comparator.PLATFORM_META[report.overallWinner.platform];
            ui.txtWinnerPlatformBadge.setText(`${wMeta.name} 最划算`);
            ui.txtWinnerPlatformBadge.attr("bg", wMeta.color);
        }

        ui.packageGroupList.setDataSource(pkgListData);
        ui.voucherList.setDataSource(voucherListData);
    });
}

ui.btnRunCompare.on("click", () => runSingleShopComparison());

// 绑定一键直达对应平台购买页
ui.btnJumpWinner.on("click", () => {
    if (!state.currentReport || !state.currentReport.overallWinner) {
        toast("请先点击开始比价");
        return;
    }
    const w = state.currentReport.overallWinner;
    locationUtil.jumpToPlatformDeal(w.platform, state.currentReport.shopName, w.title);
});

ui.packageGroupList.on("item_bind", function (itemView, itemHolder) {
    itemView.btnJumpPkg.on("click", function () {
        const item = itemHolder.item;
        locationUtil.jumpToPlatformDeal(item.winnerPlatform, state.currentReport.shopName, item.canonicalTitle);
    });
});

ui.voucherList.on("item_bind", function (itemView, itemHolder) {
    itemView.btnJumpVoucher.on("click", function () {
        const item = itemHolder.item;
        locationUtil.jumpToPlatformDeal(item.platform, state.currentReport.shopName, item.title);
    });
});

// ==================== 4. 全局悬浮球（随时在任意App内呼出比价） ====================
ui.btnFloaty.on("click", () => {
    if (!floaty.checkPermission()) {
        toast("请授予悬浮窗权限，以便在浏览美团/抖音时随时一键比价");
        floaty.requestPermission();
        return;
    }
    if (state.floatyWindow) {
        state.floatyWindow.close();
        state.floatyWindow = null;
        ui.btnFloaty.setText("开启悬浮球");
        return;
    }

    state.floatyWindow = floaty.window(
        <card cardCornerRadius="22dp" cardElevation="6dp" bg="#FF5000">
            <text id="floatBtn" text="💰比价" textColor="#FFFFFF" textSize="13sp" textStyle="bold" padding="12 8" />
        </card>
    );
    state.floatyWindow.setPosition(device.width - 220, device.height * 0.45);
    ui.btnFloaty.setText("关闭悬浮球");

    state.floatyWindow.floatBtn.on("click", () => {
        app.launchPackage(context.getPackageName());
    });
});

// 启动时自动初始化定位、加载默认附近好店与比价样本
refreshLocation();
executeShopDiscovery("火锅", "smart");
runSingleShopComparison("海底捞火锅（万达广场店）");
