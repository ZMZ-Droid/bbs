package com.dealhunter.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/**
 * v19.0 统一平台实探/H5内屏/结算页报价存储中心（向后兼容扩展 bbs_captured_prices，独占同步锁 + 单调 revision + 诚实 priceBasis 优先级保护）
 */
public final class QuoteStore {

    public static final String PREFS_CAPTURED_PRICES = "bbs_captured_prices";
    public static final String KEY_CAPTURED_PRICES_ARR = "items_v1";
    public static final int MAX_CAPTURED_PRICES = 100;

    public static final long TTL_CHECKOUT_MS = 24L * 3600L * 1000L;
    public static final long TTL_PROBE_MS = 2L * 3600L * 1000L;
    public static final long TTL_H5_MS = 3L * 3600L * 1000L;

    private static final Object sLock = new Object();
    private static volatile long sRevision = 1L;

    private QuoteStore() {}

    public static long getRevision() {
        return sRevision;
    }

    public static long getTtlForSource(String sourceType) {
        if ("probe_result".equals(sourceType)) return TTL_PROBE_MS;
        if ("h5_dom".equals(sourceType)) return TTL_H5_MS;
        return TTL_CHECKOUT_MS;
    }

    public static boolean isDealPriceValid(NavigationBrain.CapturedDeal deal) {
        if (deal == null) return false;
        String basis = deal.priceBasis != null ? deal.priceBasis : "checkout_paid";
        if ("store_min_order_floor".equals(basis)) {
            return (deal.minOrder >= 1.0 && deal.minOrder <= 500.0)
                    || (deal.finalPrice >= 0.5 && deal.finalPrice <= 5000.0);
        }
        return deal.finalPrice >= 0.5 && deal.finalPrice <= 5000.0;
    }

    /**
     * 计算防同城连锁跨分店串价的 recordKey：
     * - 无显式分店名时保持 3 段式 "normBrand|mode|city"（100% 向后兼容 v18.0）；
     * - 存在显式分店名（如 "民治" / "东边"）时扩展为 4 段式 "normBrand|mode|city|branchKey"，防止同城不同分店互相覆盖！
     */
    public static String computeRecordKey(NavigationBrain.CapturedDeal deal) {
        if (deal == null) return "";
        String rawBrand = (deal.brand != null && !deal.brand.trim().isEmpty())
                ? deal.brand.trim()
                : (deal.fullShopName != null ? deal.fullShopName.trim() : "");
        String normBrand = NavigationBrain.normalizeBrandKey(rawBrand);
        if (normBrand.length() < 2 || NavigationBrain.isGenericBrandWord(normBrand)) return "";
        String safeMode = deal.mode != null ? deal.mode.trim() : "";
        if (safeMode.isEmpty()) return "";
        String safeCity = deal.city != null ? deal.city.trim() : "";
        String branch = (deal.branchKey != null && !deal.branchKey.trim().isEmpty())
                ? deal.branchKey.trim()
                : NavigationBrain.extractBranchHint(deal.fullShopName);
        if (branch != null && !branch.isEmpty()) {
            return normBrand + "|" + safeMode + "|" + safeCity + "|" + branch;
        }
        return normBrand + "|" + safeMode + "|" + safeCity;
    }

    /**
     * 报价冲突覆盖仲裁器（纯函数，可直接用于字节码单元测试）：
     * 1. 2 小时内的 checkout_paid（结账实付价）绝不被 probe_result 或 h5_dom 覆盖；
     * 2. 1 小时内的 dish_actual（具体单品/套餐实价）绝不被 store_min_order_floor（仅起送门槛）覆盖；
     * 3. 同一扫描批次（60 秒内）同店出现多条 dish_actual 时，保留更低的真实价格。
     */
    public static boolean shouldAllowOverwrite(String existingSourceType,
                                               String existingPriceBasis,
                                               double existingFinalPrice,
                                               long existingCapturedAt,
                                               NavigationBrain.CapturedDeal candidate,
                                               long nowMs) {
        if (candidate == null) return false;
        String candSrc = (candidate.sourceType != null && !candidate.sourceType.isEmpty())
                ? candidate.sourceType : "checkout";
        String candBasis = (candidate.priceBasis != null && !candidate.priceBasis.isEmpty())
                ? candidate.priceBasis
                : ("checkout".equals(candSrc) ? "checkout_paid" : "dish_actual");
        String oldSrc = (existingSourceType != null && !existingSourceType.isEmpty())
                ? existingSourceType : "checkout";
        String oldBasis = (existingPriceBasis != null && !existingPriceBasis.isEmpty())
                ? existingPriceBasis
                : ("checkout".equals(oldSrc) ? "checkout_paid" : "dish_actual");

        // 规则 1：2 小时内的 checkout_paid 结账实付价绝不被探针或 H5 覆盖
        if (("checkout".equals(oldSrc) || "checkout_paid".equals(oldBasis))
                && !"checkout".equals(candSrc)
                && (nowMs - existingCapturedAt) < 7200000L) {
            return false;
        }
        // 规则 2：1 小时内的 dish_actual 具体菜品实价绝不被 store_min_order_floor 覆盖
        if ("dish_actual".equals(oldBasis)
                && "store_min_order_floor".equals(candBasis)
                && (nowMs - existingCapturedAt) < 3600000L) {
            return false;
        }
        // 规则 3：同一批次（60秒内）多条 dish_actual 保留更低有效单价
        if ("dish_actual".equals(oldBasis)
                && "dish_actual".equals(candBasis)
                && Math.abs(nowMs - existingCapturedAt) < 60000L
                && existingFinalPrice >= 0.5
                && candidate.finalPrice > existingFinalPrice + 0.01) {
            return false;
        }
        return true;
    }

    public static JSONObject serializeDeal(NavigationBrain.CapturedDeal deal) {
        if (!isDealPriceValid(deal)) return null;
        try {
            String src = (deal.sourceType != null && !deal.sourceType.isEmpty()) ? deal.sourceType : "checkout";
            String basis = (deal.priceBasis != null && !deal.priceBasis.isEmpty())
                    ? deal.priceBasis
                    : ("checkout".equals(src) ? "checkout_paid" : "dish_actual");
            String fullShop = (deal.fullShopName != null && !deal.fullShopName.trim().isEmpty())
                    ? deal.fullShopName.trim()
                    : (deal.brand != null ? deal.brand.trim() : "");
            String coreBrand = (deal.brand != null && !deal.brand.trim().isEmpty())
                    ? deal.brand.trim()
                    : NavigationBrain.extractCoreBrandName(fullShop);
            String branch = (deal.branchKey != null && !deal.branchKey.trim().isEmpty())
                    ? deal.branchKey.trim()
                    : NavigationBrain.extractBranchHint(fullShop);
            String rk = computeRecordKey(deal);
            if (rk.isEmpty() && deal.recordKey != null) {
                rk = deal.recordKey.trim();
            }

            JSONObject d = new JSONObject();
            d.put("recordKey", rk);
            d.put("brand", NavigationBrain.sanitizeNoPii(coreBrand));
            d.put("fullShopName", NavigationBrain.sanitizeNoPii(fullShop));
            d.put("branchKey", NavigationBrain.sanitizeNoPii(branch));
            d.put("city", deal.city != null ? deal.city.trim() : "");
            d.put("place", deal.place != null ? NavigationBrain.sanitizeNoPii(deal.place) : "");
            d.put("mode", deal.mode != null ? deal.mode.trim() : "");
            d.put("dealTitle", deal.dealTitle != null ? NavigationBrain.sanitizeNoPii(deal.dealTitle) : "");
            d.put("finalPrice", Math.round(Math.max(0.0, deal.finalPrice) * 100.0) / 100.0);
            d.put("originalPrice", Math.round(Math.max(0.0, deal.originalPrice) * 100.0) / 100.0);
            d.put("minOrder", Math.round(Math.max(0.0, deal.minOrder) * 100.0) / 100.0);
            d.put("deliveryFee", Math.round(Math.max(0.0, deal.deliveryFee) * 100.0) / 100.0);
            d.put("savedAmount", Math.round(Math.max(0.0, deal.savedAmount) * 100.0) / 100.0);
            d.put("sourceType", src);
            d.put("priceBasis", basis);
            d.put("capturedAt", deal.capturedAt > 0L ? deal.capturedAt : System.currentTimeMillis());
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONArray loadValidQuotesLocked(Context ctx) {
        JSONArray valid = new JSONArray();
        if (ctx == null) return valid;
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_CAPTURED_PRICES, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY_CAPTURED_PRICES_ARR, "[]");
            JSONArray arr = new JSONArray(raw);
            long now = System.currentTimeMillis();
            boolean pruned = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) {
                    pruned = true;
                    continue;
                }
                long ts = item.optLong("capturedAt", 0L);
                double price = item.optDouble("finalPrice", 0.0);
                double minOrd = item.optDouble("minOrder", 0.0);
                String rk = item.optString("recordKey", "");
                String src = item.optString("sourceType", "checkout");
                String basis = item.optString("priceBasis", "checkout_paid");
                long ttl = getTtlForSource(src);
                boolean priceOk = (price >= 0.5 && price <= 5000.0)
                        || ("store_min_order_floor".equals(basis) && minOrd >= 1.0 && minOrd <= 500.0);
                if (rk.isEmpty() || !priceOk || ts <= 0L || (now - ts) > ttl) {
                    pruned = true;
                    continue;
                }
                valid.put(item);
            }
            if (pruned) {
                sp.edit().putString(KEY_CAPTURED_PRICES_ARR, valid.toString()).apply();
                sRevision++;
            }
        } catch (Exception ignored) {}
        return valid;
    }

    public static String getQuotesJson(Context ctx) {
        synchronized (sLock) {
            return loadValidQuotesLocked(ctx).toString();
        }
    }

    public static boolean saveDeal(Context ctx, NavigationBrain.CapturedDeal deal) {
        if (ctx == null || deal == null) return false;
        return saveDealsBatch(ctx, Collections.singletonList(deal)) > 0;
    }

    public static int saveDealsBatch(Context ctx, List<NavigationBrain.CapturedDeal> deals) {
        if (ctx == null || deals == null || deals.isEmpty()) return 0;
        synchronized (sLock) {
            int savedCount = 0;
            try {
                JSONArray current = loadValidQuotesLocked(ctx);
                long now = System.currentTimeMillis();
                for (int dIdx = 0; dIdx < deals.size(); dIdx++) {
                    NavigationBrain.CapturedDeal deal = deals.get(dIdx);
                    if (!isDealPriceValid(deal)) continue;
                    String rk = computeRecordKey(deal);
                    if (rk.isEmpty()) continue;

                    String legacyRk = NavigationBrain.normalizeBrandKey(
                            (deal.brand != null && !deal.brand.isEmpty()) ? deal.brand : deal.fullShopName)
                            + "|" + (deal.mode != null ? deal.mode.trim() : "")
                            + "|" + (deal.city != null ? deal.city.trim() : "");

                    long capTs = deal.capturedAt > 0L ? deal.capturedAt : now;
                    deal.recordKey = rk;
                    deal.capturedAt = capTs;
                    JSONObject newItem = serializeDeal(deal);
                    if (newItem == null) continue;

                    boolean blockedByPriority = false;
                    JSONArray next = new JSONArray();
                    for (int i = 0; i < current.length(); i++) {
                        JSONObject old = current.optJSONObject(i);
                        if (old == null) continue;
                        String oldKey = old.optString("recordKey", "");
                        String oldBranch = old.optString("branchKey", "");
                        String newBranch = newItem.optString("branchKey", "");
                        boolean sameRecord = rk.equals(oldKey)
                                || (legacyRk.equals(oldKey) && (oldBranch.isEmpty() || newBranch.isEmpty() || oldBranch.equals(newBranch)));
                        if (sameRecord) {
                            String oldSrc = old.optString("sourceType", "checkout");
                            String oldBasis = old.optString("priceBasis", "checkout_paid");
                            double oldPrice = old.optDouble("finalPrice", 0.0);
                            long oldTs = old.optLong("capturedAt", 0L);
                            if (!shouldAllowOverwrite(oldSrc, oldBasis, oldPrice, oldTs, deal, now)) {
                                blockedByPriority = true;
                                next.put(old);
                                continue;
                            }
                            // 允许覆盖旧记录：跳过 old
                            continue;
                        }
                        next.put(old);
                    }
                    if (!blockedByPriority) {
                        if (next.length() >= MAX_CAPTURED_PRICES) {
                            // 容量达上限 100 条时：优先淘汰最旧的 h5_dom / probe_result，保护 checkout_paid
                            int evictIdx = next.length() - 1;
                            for (int i = next.length() - 1; i >= 0; i--) {
                                JSONObject cand = next.optJSONObject(i);
                                if (cand != null && !"checkout_paid".equals(cand.optString("priceBasis", ""))) {
                                    evictIdx = i;
                                    break;
                                }
                            }
                            JSONArray trimmed = new JSONArray();
                            for (int i = 0; i < next.length(); i++) {
                                if (i != evictIdx) trimmed.put(next.optJSONObject(i));
                            }
                            next = trimmed;
                        }
                        JSONArray reordered = new JSONArray();
                        reordered.put(newItem);
                        for (int i = 0; i < next.length() && reordered.length() < MAX_CAPTURED_PRICES; i++) {
                            reordered.put(next.optJSONObject(i));
                        }
                        current = reordered;
                        savedCount++;
                    }
                }
                if (savedCount > 0) {
                    SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_CAPTURED_PRICES, Context.MODE_PRIVATE);
                    sp.edit().putString(KEY_CAPTURED_PRICES_ARR, current.toString()).apply();
                    sRevision++;
                }
            } catch (Exception ignored) {}
            return savedCount;
        }
    }

    public static boolean deleteQuote(Context ctx, String recordKey) {
        if (ctx == null || recordKey == null || recordKey.trim().isEmpty()) return false;
        final String cleanKey = recordKey.trim();
        DealAccessibilityService.forgetCapturedDeal(cleanKey);
        synchronized (sLock) {
            try {
                SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_CAPTURED_PRICES, Context.MODE_PRIVATE);
                if ("__ALL__".equals(cleanKey)) {
                    sp.edit().putString(KEY_CAPTURED_PRICES_ARR, "[]").apply();
                    sRevision++;
                    return true;
                }
                JSONArray existing = loadValidQuotesLocked(ctx);
                JSONArray updated = new JSONArray();
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject it = existing.optJSONObject(i);
                    if (it == null) continue;
                    String itKey = it.optString("recordKey", "");
                    if (cleanKey.equals(itKey) || itKey.startsWith(cleanKey + "|")) continue;
                    updated.put(it);
                }
                sp.edit().putString(KEY_CAPTURED_PRICES_ARR, updated.toString()).apply();
                sRevision++;
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
