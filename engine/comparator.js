/**
 * 核心智能比价引擎 (engine/comparator.js)
 * 功能：
 * 1. 同名/同类套餐智能对齐（支持单人/双人/多人餐归类 + 标题Bigram相似度匹配）
 * 2. 代金券折算比价（结合用户预估消费金额，自动计算多张叠加+补差价后的真实实付金额与综合折率）
 * 3. 全平台（美团 / 大众点评 / 抖省省）最低价决策与省钱攻略生成
 */

const PLATFORM_META = {
    meituan: {
        id: "meituan",
        name: "美团",
        color: "#FFB000",
        packageName: "com.sankuai.meituan"
    },
    dianping: {
        id: "dianping",
        name: "大众点评",
        color: "#FF5500",
        packageName: "com.dianping.v1"
    },
    douyin: {
        id: "douyin",
        name: "抖省省(抖音团购)",
        color: "#FE2C55",
        packageName: "com.ss.android.ugc.aweme"
    }
};

/**
 * 清洗套餐名称，去除营销干扰词，保留核心规格与菜品词
 */
function normalizeDealTitle(title) {
    if (!title) return "";
    return title
        .replace(/【.*?】|\[.*?\]|（.*?）|\(.*?\)/g, " ")
        .replace(/限时秒杀|爆款|推荐|店长推荐|超值|特惠|专享|神券|立减|团购|套餐|到店吃|堂食|仅限/g, "")
        .replace(/[^\u4e00-\u9fa5a-zA-Z0-9]/g, "")
        .toLowerCase();
}

/**
 * 识别套餐用餐人数档位（用于同类套餐硬性分组约束，避免单人餐和四人餐错误对齐）
 */
function extractHeadcountTag(title) {
    if (!title) return "other";
    if (/单人|1人|一人|工作餐/.test(title)) return "1p";
    if (/双人|2人|两人|情侣|闺蜜|2-3人/.test(title)) return "2p";
    if (/三人|3人|3-4人|三四/.test(title)) return "3-4p";
    if (/四人|4人|4-6人|家庭|欢聚|多人|5-6人|6人|8人/.test(title)) return "4p+";
    if (/代金券|抵用券|代\d+/.test(title)) return "voucher";
    return "item"; // 单品或未标明人数
}

/**
 * 计算两个套餐名称的 Bigram + 关键词相似度 (0 ~ 1)
 */
function calculateTitleSimilarity(titleA, titleB) {
    const tagA = extractHeadcountTag(titleA);
    const tagB = extractHeadcountTag(titleB);

    // 如果双方都明确了人数档位且不一致，直接降低相似度，防止跨档位误匹配
    if (tagA !== tagB && tagA !== "item" && tagB !== "item") {
        return 0.05;
    }

    const cleanA = normalizeDealTitle(titleA);
    const cleanB = normalizeDealTitle(titleB);

    if (!cleanA || !cleanB) return 0;
    if (cleanA === cleanB) return 1.0;

    // 构造字符集与 Bigram 集合
    const getTokens = (str) => {
        const set = new Set();
        for (let i = 0; i < str.length; i++) {
            set.add(str[i]);
            if (i < str.length - 1) {
                set.add(str.slice(i, i + 2));
            }
        }
        return set;
    };

    const setA = getTokens(cleanA);
    const setB = getTokens(cleanB);

    let intersection = 0;
    setA.forEach(token => {
        if (setB.has(token)) intersection++;
    });

    const union = setA.size + setB.size - intersection;
    let score = union === 0 ? 0 : intersection / union;

    // 如果人数标签一致且非普通单品，给予同档位加权
    if (tagA === tagB && tagA !== "item") {
        score = Math.min(1.0, score + 0.22);
    }

    return score;
}

/**
 * 1. 同名/同类团购套餐智能对齐归组
 * @param {Array} allDeals 三个平台抓取到的所有团购项 [{platform, type:'package'|'voucher', title, finalPrice, originalPrice, couponInfo, rawText, deepLink}]
 * @returns {Array} 对齐后的套餐比价组
 */
function alignSimilarPackages(allDeals) {
    const packages = allDeals.filter(d => d.type === "package");
    const groups = [];
    const SIMILARITY_THRESHOLD = 0.42;

    packages.forEach(pkg => {
        let bestGroup = null;
        let bestScore = 0;

        for (let i = 0; i < groups.length; i++) {
            const grp = groups[i];
            // 计算与该组代表名称及现有成员的平均最高相似度
            const score = calculateTitleSimilarity(pkg.title, grp.canonicalTitle);
            if (score > bestScore) {
                bestScore = score;
                bestGroup = grp;
            }
        }

        if (bestGroup && bestScore >= SIMILARITY_THRESHOLD) {
            bestGroup.items.push(pkg);
            // 如果新套餐原价信息更完整，更新组原价参考
            if (pkg.originalPrice && (!bestGroup.referenceOriginalPrice || pkg.originalPrice > bestGroup.referenceOriginalPrice)) {
                bestGroup.referenceOriginalPrice = pkg.originalPrice;
            }
        } else {
            groups.push({
                groupId: "GRP_" + (groups.length + 1),
                canonicalTitle: pkg.title,
                headcountTag: extractHeadcountTag(pkg.title),
                referenceOriginalPrice: pkg.originalPrice || pkg.finalPrice,
                items: [pkg]
            });
        }
    });

    // 对每个组内部按“登录态券后到手价”从低到高排序，并计算最高立省差价
    return groups.map(grp => {
        grp.items.sort((a, b) => a.finalPrice - b.finalPrice);
        const lowest = grp.items[0];
        const highest = grp.items[grp.items.length - 1];

        // 找出每个平台在该组中的最低价代表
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

        return {
            ...grp,
            winner: lowest,
            platformComparison: platformPrices,
            crossPlatformSaved: maxPlatformDiff, // 比最贵平台省多少
            saveVsOriginal: saveVsOriginal       // 比门市原价省多少
        };
    }).sort((a, b) => {
        // 优先展示跨平台都有、差价明显的同款套餐，其次按最低价排序
        if (b.platformComparison.length !== a.platformComparison.length) {
            return b.platformComparison.length - a.platformComparison.length;
        }
        return b.crossPlatformSaved - a.crossPlatformSaved;
    });
}

/**
 * 2. 代金券折算比价算法
 * 支持解析如 "79代100"、"88.5代100"、"45代50" 等代金券，结合用户输入的预估消费金额 (estimatedBill)
 * 计算：可买张数、买券支出、未覆盖尾款补差价、最终实付总金额、等效综合折扣
 *
 * @param {Array} allDeals 所有抓取项
 * @param {Number} estimatedBill 用户预估消费总额（例如 200 元）
 */
function evaluateVouchersForBill(allDeals, estimatedBill) {
    const bill = Number(estimatedBill) > 0 ? Number(estimatedBill) : 100;
    const vouchers = allDeals.filter(d => d.type === "voucher");

    const results = vouchers.map(v => {
        const buyPrice = Number(v.finalPrice);
        const faceValue = Number(v.faceValue || v.originalPrice || 100);
        const maxStack = Number(v.maxStack || 5); // 默认支持叠加张数
        const singleDiscountRate = Number(((buyPrice / faceValue) * 10).toFixed(2)); // 几折，例如 7.9 折

        // 方案A：不超额购买（保守买法：张数 = floor(bill / faceValue)）
        const countFloor = Math.min(maxStack, Math.floor(bill / faceValue));
        const outOfPocketFloor = countFloor > 0
            ? Number((countFloor * buyPrice + (bill - countFloor * faceValue)).toFixed(2))
            : bill;

        // 方案B：多买一张不找零（激进买法：如果差一点就凑满下一张，可能直接多买一张不找零更划算）
        const countCeil = Math.min(maxStack, Math.ceil(bill / faceValue));
        const outOfPocketCeil = countCeil > 0
            ? Number((countCeil * buyPrice).toFixed(2))
            : bill;

        let bestCount = countFloor;
        let actualPay = outOfPocketFloor;
        let strategyNote = "";

        if (countCeil > countFloor && outOfPocketCeil < outOfPocketFloor) {
            bestCount = countCeil;
            actualPay = outOfPocketCeil;
            strategyNote = `买${bestCount}张（虽溢出一部分面额不找零，但比补现金更便宜）`;
        } else if (bestCount > 0) {
            const cashRemainder = Number((bill - bestCount * faceValue).toFixed(2));
            strategyNote = cashRemainder > 0
                ? `买${bestCount}张代${bestCount * faceValue}元 + 补差价${cashRemainder}元`
                : `买${bestCount}张刚好抵扣${bestCount * faceValue}元`;
        } else {
            // 预估消费小于单张面额，但如果单张买券价 < 预估消费，依然可以直接买1张当霸王券用
            if (buyPrice < bill) {
                bestCount = 1;
                actualPay = buyPrice;
                strategyNote = `直接买1张（面额${faceValue}元不找零，仍比直接付${bill}元省${(bill - buyPrice).toFixed(1)}元）`;
            } else {
                strategyNote = `消费满${faceValue}元可用（单张折合${singleDiscountRate}折）`;
            }
        }

        const totalSaved = Number(Math.max(0, bill - actualPay).toFixed(2));
        const effectiveDiscount = Number(((actualPay / bill) * 10).toFixed(2));

        return {
            ...v,
            buyPrice,
            faceValue,
            singleDiscountRate, // 单张面额折率（几折）
            estimatedBill: bill,
            recommendedCount: bestCount,
            actualPayForBill: actualPay,
            totalSavedForBill: totalSaved,
            effectiveDiscountRate: effectiveDiscount,
            strategyNote
        };
    });

    // 排序优先级：针对当前预估消费实付最低 > 单张折扣率最低
    results.sort((a, b) => {
        if (a.actualPayForBill !== b.actualPayForBill) {
            return a.actualPayForBill - b.actualPayForBill;
        }
        return a.singleDiscountRate - b.singleDiscountRate;
    });

    return results;
}

/**
 * 3. 生成全局最优省钱决策报告
 * @param {String} shopName 搜索的店名
 * @param {Object} location 定位信息 {lat, lng, address}
 * @param {Array} allDeals 三平台抓取结果汇总
 * @param {Number} estimatedBill 预估消费金额
 */
function generateComparisonReport(shopName, location, allDeals, estimatedBill = 150) {
    const packageGroups = alignSimilarPackages(allDeals);
    const voucherEvaluations = evaluateVouchersForBill(allDeals, estimatedBill);

    // 找出全局最具性价比的 Top 1 套餐和 Top 1 代金券
    const bestPackageGroup = packageGroups.length > 0 ? packageGroups[0] : null;
    const bestVoucher = voucherEvaluations.length > 0 ? voucherEvaluations[0] : null;

    // 统计各平台抓取到的商品数与最低起步价
    const platformSummary = {};
    Object.keys(PLATFORM_META).forEach(pKey => {
        const pDeals = allDeals.filter(d => d.platform === pKey);
        const minDeal = pDeals.length > 0
            ? pDeals.reduce((min, cur) => (cur.finalPrice < min.finalPrice ? cur : min), pDeals[0])
            : null;
        platformSummary[pKey] = {
            ...PLATFORM_META[pKey],
            count: pDeals.length,
            lowestPrice: minDeal ? minDeal.finalPrice : null,
            lowestDealTitle: minDeal ? minDeal.title : "未抓到团购"
        };
    });

    // 综合推荐结论
    let overallWinner = null;
    let headline = "";

    if (bestPackageGroup && bestVoucher) {
        const pkgWinner = bestPackageGroup.winner;
        // 比较最佳同款套餐 vs 最佳代金券
        if (bestPackageGroup.crossPlatformSaved > 0) {
            overallWinner = pkgWinner;
            headline = `同款【${bestPackageGroup.canonicalTitle}】在${PLATFORM_META[pkgWinner.platform].name}买最低仅 ¥${pkgWinner.finalPrice}，比其他平台直省 ¥${bestPackageGroup.crossPlatformSaved}！`;
        } else if (bestVoucher.totalSavedForBill > (bestPackageGroup.saveVsOriginal || 0)) {
            overallWinner = bestVoucher;
            headline = `自由点菜推荐用${PLATFORM_META[bestVoucher.platform].name}【${bestVoucher.title}】，消费¥${estimatedBill}实付仅¥${bestVoucher.actualPayForBill}（立省¥${bestVoucher.totalSavedForBill}）！`;
        } else {
            overallWinner = pkgWinner;
            headline = `推荐${PLATFORM_META[pkgWinner.platform].name}【${pkgWinner.title}】，登录态券后到手价 ¥${pkgWinner.finalPrice}！`;
        }
    } else if (bestPackageGroup) {
        overallWinner = bestPackageGroup.winner;
        headline = `推荐${PLATFORM_META[overallWinner.platform].name}【${overallWinner.title}】，到手价 ¥${overallWinner.finalPrice}！`;
    } else if (bestVoucher) {
        overallWinner = bestVoucher;
        headline = `推荐${PLATFORM_META[overallWinner.platform].name}代金券【${overallWinner.title}】（${overallWinner.singleDiscountRate}折），预计立省 ¥${overallWinner.totalSavedForBill}！`;
    } else {
        headline = `未在附近找到【${shopName}】的有效团购信息，请确认店名或先在各App内登录。`;
    }

    return {
        shopName,
        location,
        estimatedBill: Number(estimatedBill) || 150,
        timestamp: new Date().toLocaleString(),
        headline,
        overallWinner,
        platformSummary,
        packageGroups,
        voucherEvaluations
    };
}

/**
 * 4. 附近美食探索 & 跨平台门店搜索聚合引擎（“帮我选店去哪吃”）
 * 当用户输入品类（如“火锅”、“烤肉”、“川菜”）或商圈关键词时：
 * 将美团、大众点评、抖省省搜出来的附近门店列表按店名+分店名智能合并，
 * 综合计算出每家店的：【距离】、【跨平台综合评分】、【平均人均】、【全网最大折扣力度/最低起步团购】
 * 支持按 "discount"（最省钱/羊毛最厚）、"rating"（口碑最高）、"distance"（距离最近）、"price_asc"（人均最低）排序。
 *
 * @param {Array} rawShops 各平台搜出的门店卡片 [{platform, shopName, branchName, category, rating, avgPrice, distanceMeters, distanceText, bestDealTitle, bestDealPrice, bestDealOriginalPrice, hasExclusiveCoupon, couponTag, deals}]
 * @param {String} sortBy 排序方式: 'smart' | 'discount' | 'rating' | 'distance' | 'price_asc'
 */
function aggregateAndRankShops(rawShops, sortBy = "smart") {
    const cleanShopKey = (name, branch) => {
        const base = (name || "")
            .replace(/（.*?）|\(.*?\)/g, "")
            .replace(/[^\u4e00-\u9fa5a-zA-Z0-9]/g, "")
            .toLowerCase();
        const br = (branch || "")
            .replace(/店|分店|商场|购物中心/g, "")
            .replace(/[^\u4e00-\u9fa5a-zA-Z0-9]/g, "")
            .toLowerCase();
        return br ? `${base}_${br}` : base;
    };

    const shopMap = {};

    rawShops.forEach(s => {
        // 提取主店名与括号内的分店名
        let mainName = s.shopName || "";
        let branch = s.branchName || "";
        const match = mainName.match(/^(.*?)[（(](.*?)[）)]$/);
        if (match) {
            mainName = match[1].trim();
            branch = branch || match[2].trim();
        }

        const key = cleanShopKey(mainName, branch);
        if (!shopMap[key]) {
            shopMap[key] = {
                shopId: "SHOP_" + Object.keys(shopMap).length,
                shopName: mainName,
                branchName: branch,
                fullName: branch ? `${mainName}（${branch}）` : mainName,
                category: s.category || "人气美食",
                distanceMeters: s.distanceMeters || 99999,
                distanceText: s.distanceText || "附近",
                platforms: {},
                allDeals: [],
                tags: new Set()
            };
        }

        const entry = shopMap[key];
        if (s.distanceMeters && s.distanceMeters < entry.distanceMeters) {
            entry.distanceMeters = s.distanceMeters;
            entry.distanceText = s.distanceText || `${s.distanceMeters}m`;
        }
        if (s.category && entry.category === "人气美食") {
            entry.category = s.category;
        }
        if (s.couponTag) {
            entry.tags.add(s.couponTag);
        }

        entry.platforms[s.platform] = {
            platform: s.platform,
            platformName: PLATFORM_META[s.platform] ? PLATFORM_META[s.platform].name : s.platform,
            rating: Number(s.rating) || 0,
            avgPrice: Number(s.avgPrice) || 0,
            bestDealTitle: s.bestDealTitle || "",
            bestDealPrice: Number(s.bestDealPrice) || 0,
            bestDealOriginalPrice: Number(s.bestDealOriginalPrice) || 0,
            couponTag: s.couponTag || ""
        };

        if (Array.isArray(s.deals) && s.deals.length > 0) {
            entry.allDeals.push(...s.deals);
        } else if (s.bestDealTitle && s.bestDealPrice) {
            entry.allDeals.push({
                platform: s.platform,
                type: /代\d+|代金券/.test(s.bestDealTitle) ? "voucher" : "package",
                title: s.bestDealTitle,
                finalPrice: Number(s.bestDealPrice),
                originalPrice: Number(s.bestDealOriginalPrice) || Number(s.bestDealPrice)
            });
        }
    });

    // 计算每家聚合门店的综合指标
    const aggregatedList = Object.values(shopMap).map(shop => {
        const pList = Object.values(shop.platforms);
        const validRatings = pList.filter(p => p.rating > 0).map(p => p.rating);
        const validAvgPrices = pList.filter(p => p.avgPrice > 0).map(p => p.avgPrice);

        const avgRating = validRatings.length > 0
            ? Number((validRatings.reduce((a, b) => a + b, 0) / validRatings.length).toFixed(1))
            : 4.5;
        const avgPerCapita = validAvgPrices.length > 0
            ? Math.round(validAvgPrices.reduce((a, b) => a + b, 0) / validAvgPrices.length)
            : 85;

        // 找出该店在三平台中折扣力度最大/立省最多的王牌优惠
        let bestDiscountRate = 10; // 10折即无折扣
        let maxSavedAmount = 0;
        let cheapestPlatform = pList[0] ? pList[0].platform : "meituan";
        let highlightDeal = null;

        pList.forEach(p => {
            if (p.bestDealPrice > 0 && p.bestDealOriginalPrice > p.bestDealPrice) {
                const rate = Number(((p.bestDealPrice / p.bestDealOriginalPrice) * 10).toFixed(1));
                const saved = Number((p.bestDealOriginalPrice - p.bestDealPrice).toFixed(1));
                if (rate < bestDiscountRate || (rate === bestDiscountRate && saved > maxSavedAmount)) {
                    bestDiscountRate = rate;
                    maxSavedAmount = saved;
                    cheapestPlatform = p.platform;
                    highlightDeal = {
                        platform: p.platform,
                        platformName: p.platformName,
                        title: p.bestDealTitle,
                        price: p.bestDealPrice,
                        originalPrice: p.bestDealOriginalPrice,
                        discountRate: rate,
                        saved
                    };
                }
            }
        });

        // 综合推荐得分 (0-100)：结合口碑评分(35%) + 省钱折扣力度(40%) + 距离近便度(25%)
        const ratingScore = (avgRating / 5.0) * 35;
        const discountScore = Math.max(0, ((10 - bestDiscountRate) / 6) * 40);
        const distKm = shop.distanceMeters / 1000;
        const distanceScore = Math.max(0, (1 - Math.min(distKm, 5) / 5) * 25);
        const smartScore = Number((ratingScore + discountScore + distanceScore).toFixed(1));

        return {
            ...shop,
            tags: Array.from(shop.tags),
            avgRating,
            avgPerCapita,
            bestDiscountRate,
            maxSavedAmount,
            cheapestPlatform,
            cheapestPlatformName: PLATFORM_META[cheapestPlatform] ? PLATFORM_META[cheapestPlatform].name : cheapestPlatform,
            highlightDeal,
            smartScore
        };
    });

    // 排序
    aggregatedList.sort((a, b) => {
        if (sortBy === "discount") {
            if (a.bestDiscountRate !== b.bestDiscountRate) return a.bestDiscountRate - b.bestDiscountRate;
            return b.maxSavedAmount - a.maxSavedAmount;
        }
        if (sortBy === "rating") {
            return b.avgRating - a.avgRating;
        }
        if (sortBy === "distance") {
            return a.distanceMeters - b.distanceMeters;
        }
        if (sortBy === "price_asc") {
            return a.avgPerCapita - b.avgPerCapita;
        }
        // 默认 'smart' 综合省钱+高分+近距离推荐
        return b.smartScore - a.smartScore;
    });

    return aggregatedList;
}

// 兼容 AutoX.js CommonJS 导出与浏览器预览环境
if (typeof module !== "undefined" && module.exports) {
    module.exports = {
        PLATFORM_META,
        normalizeDealTitle,
        extractHeadcountTag,
        calculateTitleSimilarity,
        alignSimilarPackages,
        evaluateVouchersForBill,
        generateComparisonReport,
        aggregateAndRankShops
    };
}
if (typeof window !== "undefined") {
    window.DealComparator = {
        PLATFORM_META,
        normalizeDealTitle,
        extractHeadcountTag,
        calculateTitleSimilarity,
        alignSimilarPackages,
        evaluateVouchersForBill,
        generateComparisonReport,
        aggregateAndRankShops
    };
}
