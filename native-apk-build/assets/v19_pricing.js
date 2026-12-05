// ==================== bbs v19.0 方案B(内屏H5零跳转比价) + 方案A(拼好饭/神抢手/爆品团定向结果页探针) 核心引擎 ====================

window.currentAccHealthState = "off";

function syncAccessibilityHealthFromNative() {
    if (window.AndroidBridge && window.AndroidBridge.getAccessibilityHealth) {
        try {
            const st = window.AndroidBridge.getAccessibilityHealth();
            if (st) {
                window.onAccessibilityHealthChanged(st);
                return;
            }
        } catch (e) {}
    }
    if (window.AndroidBridge && window.AndroidBridge.isAccessibilityEnabled) {
        try {
            const on = !!window.AndroidBridge.isAccessibilityEnabled();
            window.onAccessibilityHealthChanged(on ? "bound" : "off");
        } catch (e) {}
    }
}

window.onAccessibilityHealthChanged = function(healthState) {
    const st = (healthState === "bound" || healthState === "zombie") ? healthState : "off";
    window.currentAccHealthState = st;
    isAccOnline = (st === "bound");
    const bar = document.getElementById("accGuideBar");
    const txt = document.getElementById("accGuideText");
    const btn = bar ? bar.querySelector(".acc-guide-btn") : null;
    if (bar) {
        const isNative = Boolean(window.AndroidBridge && window.AndroidBridge.isNativeApk && window.AndroidBridge.isNativeApk());
        if (!isNative || st === "bound") {
            bar.style.display = "none";
            bar.classList.remove("zombie-alert");
        } else if (st === "zombie") {
            bar.style.display = "flex";
            bar.classList.add("zombie-alert");
            if (txt) {
                txt.textContent = "⚠️ 覆盖安装后系统挂起了无障碍服务（未生效），请点此进设置【先关闭再重开】bbs";
            }
            if (btn) {
                btn.textContent = "重开修复 ▸";
            }
        } else {
            bar.style.display = "flex";
            bar.classList.remove("zombie-alert");
            if (txt) {
                txt.textContent = "⚡ 开启无障碍领航，一键自动探拼好饭/神抢手/爆品团超低实价";
            }
            if (btn) {
                btn.textContent = "一键开启 ▸";
            }
        }
    }
    updateApiStatusBadge();
};

window.onPlatformQuotesUpdated = function(quotesPayload) {
    try {
        if (typeof quotesPayload === "string") {
            const arr = JSON.parse(quotesPayload || "[]");
            capturedPricesList = Array.isArray(arr) ? arr : [];
        } else if (Array.isArray(quotesPayload)) {
            capturedPricesList = quotesPayload;
        } else {
            refreshCapturedPricesFromNative();
        }
    } catch (e) {
        refreshCapturedPricesFromNative();
    }
    const patched = (typeof patchCapturedPriceSlotsInPlace === "function") ? patchCapturedPriceSlotsInPlace() : false;
    if (!patched || currentSort === "lowest_deal") {
        renderUnifiedShopsAndDeals();
    }
};

function getQuoteSourceTtlMs(sourceType) {
    if (sourceType === "probe_result") return 2 * 3600 * 1000;
    if (sourceType === "h5_dom") return 3 * 3600 * 1000;
    return 24 * 3600 * 1000;
}

function getPriceBasisRank(item) {
    const basis = (item && item.priceBasis) ? item.priceBasis : "checkout_paid";
    if (basis === "store_min_order_floor") return 1;
    return 0;
}

function extractShopBranchHintJs(shopName) {
    if (!shopName) return "";
    const m = String(shopName).match(/[（(]([^)）]+)[)）]/);
    if (m && m[1]) {
        const inner = m[1].replace(/分?店$/, "").trim();
        if (inner.length >= 2) return inner;
    }
    return "";
}

function getQuoteSourceBadgeText(item) {
    if (!item) return "实探";
    const src = item.sourceType || "checkout";
    const basis = item.priceBasis || "checkout_paid";
    if (src === "checkout" || basis === "checkout_paid") return "结账实付";
    if (src === "probe_result") return "特价实探";
    if (src === "h5_dom") {
        return basis === "store_min_order_floor" ? "H5起送门槛" : "H5内屏实读";
    }
    return "实探";
}

// 覆盖升级版 getCapturedPricesForShop：支持分源TTL、同城连锁分店防串价、诚实 priceBasis 排序（store_min_order_floor 绝不排在真实菜价之上！）
function getCapturedPricesForShop(shopName, scopeMode, cityOverride) {
    const targetCity = (cityOverride !== undefined ? cityOverride : (currentLocation.city || "")).trim();
    const targetBranch = extractShopBranchHintJs(shopName);
    const now = Date.now();
    const deliveryModes = ["meituan_waimai", "meituan_pinhaofan", "meituan_shenqiangshou", "taobao", "taobao_baopintuan", "jd"];
    const instoreModes = ["meituan", "dianping", "douyin"];
    const matched = (capturedPricesList || []).filter(item => {
        if (!item) return false;
        const basis = item.priceBasis || "checkout_paid";
        const price = Number(item.finalPrice) || 0;
        const minOrd = Number(item.minOrder) || 0;
        if (basis === "store_min_order_floor") {
            if (!(minOrd >= 1.0 || price >= 0.5)) return false;
        } else {
            if (!(price >= 0.5)) return false;
        }
        const ttl = getQuoteSourceTtlMs(item.sourceType || "checkout");
        if (item.capturedAt && (now - Number(item.capturedAt)) > ttl) return false;
        if (targetCity && item.city && item.city !== targetCity) return false;
        if (scopeMode === "delivery" && !deliveryModes.includes(item.mode)) return false;
        if (scopeMode === "instore" && !instoreModes.includes(item.mode)) return false;

        const itemBranch = (item.branchKey || extractShopBranchHintJs(item.fullShopName || "")).trim();
        if (targetBranch && itemBranch && !targetBranch.includes(itemBranch) && !itemBranch.includes(targetBranch)) {
            return false;
        }
        return isBrandHitJs(shopName, item.brand || item.fullShopName)
            || isBrandHitJs(item.brand || item.fullShopName, shopName);
    });
    matched.sort((a, b) => {
        const ra = getPriceBasisRank(a);
        const rb = getPriceBasisRank(b);
        if (ra !== rb) return ra - rb;
        const pa = Number(a.finalPrice) > 0 ? Number(a.finalPrice) : Number(a.minOrder || 99999);
        const pb = Number(b.finalPrice) > 0 ? Number(b.finalPrice) : Number(b.minOrder || 99999);
        return pa - pb;
    });
    return matched;
};

function getShopBestComparablePriceInfo(shopName, avgPrice, scopeMode) {
    const caps = getCapturedPricesForShop(shopName, scopeMode || (masterMode === "delivery" ? "delivery" : "instore"));
    const concrete = caps.filter(c => getPriceBasisRank(c) === 0 && Number(c.finalPrice) >= 0.5);
    if (concrete.length > 0) {
        return {
            tier: 1,
            price: Number(concrete[0].finalPrice),
            quote: concrete[0]
        };
    }
    if (Number(avgPrice) > 0) {
        return {
            tier: 2,
            price: Number(avgPrice),
            quote: null
        };
    }
    const floors = caps.filter(c => getPriceBasisRank(c) === 1 && (Number(c.minOrder) >= 1.0 || Number(c.finalPrice) >= 1.0));
    if (floors.length > 0) {
        return {
            tier: 3,
            price: Number(floors[0].minOrder) || Number(floors[0].finalPrice),
            quote: floors[0]
        };
    }
    return {
        tier: 4,
        price: 99999,
        quote: null
    };
}

// 覆盖升级版 renderCapturedPriceSlotHtml：同屏展示跨平台实探/H5内屏价格对比 + 价格基准标签 + 一键「去下单 ▸」
function renderCapturedPriceSlotHtml(shopName, scopeMode) {
    const caps = getCapturedPricesForShop(shopName, scopeMode);
    if (!caps || caps.length === 0) return "";
    const concrete = caps.filter(c => getPriceBasisRank(c) === 0 && Number(c.finalPrice) >= 0.5);
    let headerLine = "";
    if (concrete.length >= 2) {
        const diff = Math.round((Number(concrete[1].finalPrice) - Number(concrete[0].finalPrice)) * 100) / 100;
        headerLine = `<div style="font-weight:800;margin-bottom:3px;">🏆 跨平台实探最低：${escapeHtmlText(getPlatformLabelJs(concrete[0].mode))} ¥${fmtPriceJs(concrete[0].finalPrice)}${diff > 0 ? ("（比" + escapeHtmlText(getPlatformLabelJs(concrete[1].mode)) + "省 ¥" + fmtPriceJs(diff) + "）") : ""}</div>`;
    } else if (concrete.length === 1) {
        headerLine = `<div style="font-weight:800;margin-bottom:2px;">🔥 已探明平台实价（点右侧直接去下单）</div>`;
    } else {
        headerLine = `<div style="font-weight:800;margin-bottom:2px;">⚡ H5内屏起送门槛参考（点下方特价探针可抓单品实价）</div>`;
    }

    const safeShopAttr = escapeHtmlText(shopName || "");
    const rows = caps.slice(0, 4).map((c, idx) => {
        const safeKey = escapeHtmlText(c.recordKey || "");
        const safeMode = escapeHtmlText(c.mode || "meituan_waimai");
        const safeTitle = escapeHtmlText(c.dealTitle || "");
        const basis = c.priceBasis || "checkout_paid";
        const srcBadge = getQuoteSourceBadgeText(c);
        const isLowestConcrete = (idx === 0 && basis !== "store_min_order_floor" && concrete.length >= 2);
        const priceLabel = basis === "store_min_order_floor"
            ? `起送¥${fmtPriceJs(c.minOrder || c.finalPrice)}${Number(c.deliveryFee) > 0 ? ("·配¥" + fmtPriceJs(c.deliveryFee)) : ""}`
            : `¥${fmtPriceJs(c.finalPrice)}`;
        const origTxt = (basis !== "store_min_order_floor" && Number(c.originalPrice) > Number(c.finalPrice))
            ? `<span style="text-decoration:line-through;color:#64748B;font-size:10px;margin-left:2px;">¥${fmtPriceJs(c.originalPrice)}</span>`
            : "";
        const savedTxt = Number(c.savedAmount) > 0 ? ` · 省¥${fmtPriceJs(c.savedAmount)}` : "";
        const dishTxt = (c.dealTitle && basis !== "store_min_order_floor") ? ` · ${c.dealTitle}` : "";
        return `
            <div class="captured-price-row">
                <div style="display:flex;align-items:center;gap:4px;min-width:0;flex:1;">
                    <span class="p-badge ${getPlatformClsJs(c.mode)}">${escapeHtmlText(getPlatformLabelJs(c.mode))}</span>
                    <span style="font-size:10px;background:#D1FAE5;color:#065F46;padding:1px 4px;border-radius:4px;font-weight:700;flex-shrink:0;">${escapeHtmlText(srcBadge)}</span>
                    <span style="font-weight:900;color:#065F46;flex-shrink:0;">${escapeHtmlText(priceLabel)}${origTxt}</span>
                    ${isLowestConcrete ? `<span style="font-size:10px;background:#FEF3C7;color:#B45309;padding:0 4px;border-radius:4px;font-weight:800;flex-shrink:0;">最低</span>` : ""}
                    <span style="font-size:10.5px;color:#047857;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">${escapeHtmlText(dishTxt + savedTxt)} · ${formatTimeAgoJs(c.capturedAt)}</span>
                </div>
                <div style="display:flex;align-items:center;gap:4px;flex-shrink:0;">
                    <button class="cap-order-btn" data-shop-name="${safeShopAttr}" data-mode="${safeMode}" data-deal-title="${safeTitle}" onclick="orderCapturedQuoteFromBtn(this)">去下单 ▸</button>
                    <button class="cap-del-btn" data-record-key="${safeKey}" onclick="deleteCapturedPriceFromBtn(this)">✕</button>
                </div>
            </div>
        `;
    }).join("");
    return `<div class="captured-price-bar">${headerLine}${rows}</div>`;
};

function orderCapturedQuoteFromBtn(btn) {
    if (!btn || !btn.getAttribute) return;
    const shopName = btn.getAttribute("data-shop-name") || "";
    const mode = btn.getAttribute("data-mode") || "meituan_waimai";
    const dealTitle = btn.getAttribute("data-deal-title") || "";
    if (!shopName) return;
    openAppDeepLink(mode, shopName, "", dealTitle);
}

// ==================== 方案 B：内屏 H5 零跳转比价工作台入口 ====================

function openH5WorkbenchForCurrentKeyword(defaultTabKey) {
    const kwInput = document.getElementById("categoryInput");
    const kw = ((kwInput && kwInput.value) || currentCategory || "美食").trim();
    const tab = defaultTabKey || "meituan_waimai";
    if (window.AndroidBridge && window.AndroidBridge.openH5Workbench) {
        window.AndroidBridge.openH5Workbench(tab, kw, "");
        return;
    }
    showToast("⚡ 已打开内屏 H5 零跳转比价工作台（" + kw + "）", 2200);
}

function openH5WorkbenchForShopByIdx(tabKey, shopIdx) {
    const shop = renderedShopsRegistry[shopIdx];
    if (!shop) return;
    const shopName = shop.shopName || "";
    const kw = (document.getElementById("categoryInput").value || currentCategory || "").trim();
    if (window.AndroidBridge && window.AndroidBridge.openH5Workbench) {
        window.AndroidBridge.openH5Workbench(tabKey || "meituan_waimai", kw, shopName);
        return;
    }
    showToast("⚡ 内屏H5查价：" + shopName, 2000);
}

function openH5WorkbenchForJtkEleStoreByIdx(tabKey, idx) {
    const st = (jtkCatalogViewRegistries.eleStores || [])[idx];
    if (!st) return;
    const shopName = st.title || "";
    const kw = (document.getElementById("categoryInput").value || currentCategory || "").trim();
    if (window.AndroidBridge && window.AndroidBridge.openH5Workbench) {
        window.AndroidBridge.openH5Workbench(tabKey || "eleme", kw, shopName);
        return;
    }
    showToast("⚡ 内屏H5查价：" + shopName, 2000);
}

// ==================== 方案 A：拼好饭 / 神抢手 / 爆品团搜索结果页定向抓价探针入口 ====================

function triggerUltraLowPriceProbe(mode, intentType, targetShopOrKw, shopAddress) {
    const safeMode = mode || "meituan_pinhaofan";
    const safeIntent = intentType || "probe_store";
    const target = (targetShopOrKw || "").trim() || "美食";
    const searchAddr = buildFullAddress(currentLocation.city, currentLocation.district, currentLocation.specificPlace);
    const specPlace = (currentLocation.specificPlace || currentLocation.streetDetail || currentLocation.district || "").trim();

    if (window.AndroidBridge && window.AndroidBridge.startUltraLowPriceProbe) {
        window.AndroidBridge.startUltraLowPriceProbe(
            safeMode,
            safeIntent,
            target,
            shopAddress || "",
            searchAddr,
            specPlace
        );
        return;
    }
    showToast("🔥 已启动超低价探针：" + getPlatformLabelJs(safeMode) + " · " + target, 2400);
}

function probeStoreUltraLowByIdx(mode, shopIdx) {
    const shop = renderedShopsRegistry[shopIdx];
    if (!shop) return;
    triggerUltraLowPriceProbe(mode, "probe_store", shop.shopName || "", shop.rawAddress || "");
}

function probeJtkEleStoreUltraLowByIdx(mode, idx) {
    const st = (jtkCatalogViewRegistries.eleStores || [])[idx];
    if (!st) return;
    triggerUltraLowPriceProbe(mode, "probe_store", st.title || "", "");
}

function probeCurrentCategoryUltraLow(mode) {
    closeCategoryProbeSelectorModal();
    const kwInput = document.getElementById("categoryInput");
    const kw = ((kwInput && kwInput.value) || currentCategory || "快餐").trim();
    triggerUltraLowPriceProbe(mode, "probe_category", kw, "");
}

function openCategoryProbeSelectorModal() {
    const modal = document.getElementById("ultraProbeModal");
    if (!modal) return;
    const kwInput = document.getElementById("categoryInput");
    const kw = ((kwInput && kwInput.value) || currentCategory || "快餐").trim();
    const kwSpan = document.getElementById("ultraProbeKwLabel");
    if (kwSpan) kwSpan.textContent = kw;
    renderUltraLowLeaderboardInModal();
    modal.classList.add("show");
}

function closeCategoryProbeSelectorModal() {
    const modal = document.getElementById("ultraProbeModal");
    if (modal) modal.classList.remove("show");
}

function renderUltraLowLeaderboardInModal() {
    const box = document.getElementById("ultraProbeLeaderboardBox");
    if (!box) return;
    const targetCity = (currentLocation.city || "").trim();
    const now = Date.now();
    const valid = (capturedPricesList || []).filter(item => {
        if (!item) return false;
        if (getPriceBasisRank(item) !== 0 || !(Number(item.finalPrice) >= 0.5)) return false;
        const ttl = getQuoteSourceTtlMs(item.sourceType || "checkout");
        if (item.capturedAt && (now - Number(item.capturedAt)) > ttl) return false;
        if (targetCity && item.city && item.city !== targetCity) return false;
        return true;
    });
    valid.sort((a, b) => Number(a.finalPrice) - Number(b.finalPrice));
    if (valid.length === 0) {
        box.innerHTML = `<div style="font-size:11.5px;color:var(--slate-500);padding:8px 0;">暂无已抓到的单品实价，点击上方任一特价频道按钮即可自动去搜索结果页抓回低价榜！</div>`;
        return;
    }
    box.innerHTML = valid.slice(0, 8).map((c, i) => {
        const safeShop = escapeHtmlText(c.fullShopName || c.brand || "");
        const safeMode = escapeHtmlText(c.mode || "meituan_pinhaofan");
        const safeTitle = escapeHtmlText(c.dealTitle || "");
        return `
            <div class="captured-price-row" style="padding:6px 0;border-bottom:1px dashed #E2E8F0;">
                <div style="display:flex;align-items:center;gap:5px;min-width:0;flex:1;">
                    <span style="font-weight:900;color:${i < 3 ? '#DC2626' : '#475569'};width:16px;">${i + 1}.</span>
                    <span class="p-badge ${getPlatformClsJs(c.mode)}">${escapeHtmlText(getPlatformLabelJs(c.mode))}</span>
                    <span style="font-weight:800;color:#0F172A;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">${safeShop}</span>
                    <span style="font-size:11px;color:#64748B;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">${safeTitle}</span>
                </div>
                <div style="display:flex;align-items:center;gap:6px;flex-shrink:0;">
                    <span style="font-weight:900;color:#059669;font-size:13px;">¥${fmtPriceJs(c.finalPrice)}</span>
                    <button class="cap-order-btn" data-shop-name="${safeShop}" data-mode="${safeMode}" data-deal-title="${safeTitle}" onclick="closeCategoryProbeSelectorModal();orderCapturedQuoteFromBtn(this)">去下单 ▸</button>
                </div>
            </div>
        `;
    }).join("");
}

function syncDeliveryDualEngineUI() {
    const budgetRow = document.getElementById("budgetCompactRow");
    const engineRow = document.getElementById("deliveryPriceEngineRow");
    const sortLowest = document.getElementById("sort_lowest_deal");
    if (masterMode === "delivery") {
        if (budgetRow) budgetRow.style.display = "none";
        if (engineRow) engineRow.style.display = "flex";
        if (sortLowest) sortLowest.textContent = "🔥 实探最低";
    } else {
        if (budgetRow) budgetRow.style.display = "flex";
        if (engineRow) engineRow.style.display = "none";
        if (sortLowest) sortLowest.textContent = "人均从低到高";
    }
}
