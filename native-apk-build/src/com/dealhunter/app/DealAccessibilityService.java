package com.dealhunter.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * bbs v19.0 跨App领航与超低价探针执行层（薄适配层 + NavigationBrain 决策大脑 + 僵尸无障碍心跳检测 + 虚拟节点活树复核 + BAL通知兜底）
 * 1. 使用物理屏幕真实尺寸（含底部导航栏高度），彻底杜绝底部按钮越界丢失；
 * 2. 严格目标 App 包名白名单 + 点击前实时 refresh() 节点与 MRN/Weex 虚拟节点活树二次安全复核；
 * 3. 支持拼好饭/神抢手/爆品团搜索结果页定向抓价探针，抓完自动尝试返场 + 900ms BAL 拦截通知兜底；
 * 4. 临时剪贴板带专属标签 + IS_SENSITIVE，粘贴后最多 1 次后台即时尝试 + 回前台获焦权威核验，绝不误删用户新复制内容！
 */
public class DealAccessibilityService extends AccessibilityService {

    private static volatile DealAccessibilityService sInstance;
    private static final NavigationBrain sBrain = new NavigationBrain();
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private static final String PROBE_NOTIF_CHANNEL_ID = "bbs_probe_result_ch";
    private static final int PROBE_NOTIF_ID = 19021;

    private static final String BBS_TEMP_CLIP_LABEL = "bbs_nav_temp";
    private static final Object sClipLock = new Object();
    private static final Set<String> sBbsWrittenClips = new LinkedHashSet<String>();
    private static volatile long sLastTempClipWriteTime = 0L;
    private static volatile boolean sPendingForegroundClipVerify = false;
    private static boolean sBgClearAttempted = false;
    public static final int CLIP_STATE_NONE = 0;
    public static final int CLIP_STATE_WRITTEN_PENDING = 1;
    public static final int CLIP_STATE_CLEANED_BY_BBS = 2;
    public static final int CLIP_STATE_REPLACED_BY_USER = 3;
    private static int sTaskClipState = CLIP_STATE_NONE;

    private static final long TASK_TIMEOUT_MS = 45000L;
    private static final long OBSERVE_TIMEOUT_MS = 120000L;
    private static volatile long sActiveTaskTimeoutMs = TASK_TIMEOUT_MS;
    private static volatile long sTaskStartTime = 0L;
    private static volatile long sObserveDeadlineMs = 0L;
    private static volatile long sLastObserveSampleMs = 0L;
    private static volatile long sActionCooldownUntil = 0L;
    private static volatile long sEventDebounceUntil = 0L;
    private static volatile long sLastGestureTime = 0L;
    private static volatile boolean sSawTargetApp = false;
    private static volatile long sLeftTargetSince = 0L;

    private final Runnable mCleanClipboardRunnable = new Runnable() {
        @Override
        public void run() {
            clearBbsClipboardIfOwned(DealAccessibilityService.this, "post_paste");
        }
    };

    private final Runnable mEventStepRunnable = new Runnable() {
        @Override
        public void run() {
            executeStep();
        }
    };

    private final Runnable mPassiveObserveRunnable = new Runnable() {
        @Override
        public void run() {
            executePassiveObserveStep();
        }
    };

    private final Runnable mWatchdogTick = new Runnable() {
        @Override
        public void run() {
            if (sBrain.stage >= NavigationBrain.STAGE_DONE) {
                clearBbsClipboardIfOwned(DealAccessibilityService.this, "watchdog_done", false);
                return;
            }
            if (System.currentTimeMillis() - sTaskStartTime > sActiveTaskTimeoutMs) {
                finalizeTaskAndPersist(DealAccessibilityService.this, "watchdog_timeout",
                        "领航超时，请手动操作或点击重试", "watchdog_timeout", false);
                return;
            }
            executeStep();
            if (sBrain.stage < NavigationBrain.STAGE_DONE) {
                if (System.currentTimeMillis() - sTaskStartTime <= sActiveTaskTimeoutMs) {
                    mHandler.postDelayed(this, 1200L);
                } else {
                    finalizeTaskAndPersist(DealAccessibilityService.this, "watchdog_timeout",
                            "领航超时，请手动操作或点击重试", "watchdog_timeout", false);
                }
            }
        }
    };

    public static DealAccessibilityService getInstance() {
        return sInstance;
    }

    public static boolean isServiceConnected() {
        return sInstance != null;
    }

    /**
     * v19.0 无障碍真实存活三态心跳自检：
     * - "bound" : 服务真正绑定存活（sInstance != null）
     * - "zombie": 系统设置里开关看似开启，但覆盖安装/系统省电后实际未绑定（导致无日志、无法自动领航）
     * - "off"   : 系统设置未开启
     */
    public static String getAccessibilityHealth(Context ctx) {
        if (sInstance != null) {
            return "bound";
        }
        if (ctx != null) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                int enabledFlag = Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0);
                String services = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                if (enabledFlag == 1 && services != null && !services.isEmpty()) {
                    ComponentName targetCn = new ComponentName(ctx, DealAccessibilityService.class);
                    String pkgName = ctx.getPackageName();
                    String[] parts = services.split(":");
                    for (int i = 0; i < parts.length; i++) {
                        String entry = parts[i] != null ? parts[i].trim() : "";
                        if (entry.isEmpty()) continue;
                        ComponentName cn = ComponentName.unflattenFromString(entry);
                        if ((cn != null && cn.equals(targetCn))
                                || (pkgName != null && entry.startsWith(pkgName + "/"))) {
                            return "zombie";
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        return "off";
    }

    public static void appendDiagnosticLog(String msg) {
        if (msg == null || msg.trim().isEmpty()) return;
        synchronized (sBrain) {
            sBrain.log(msg.trim());
        }
    }

    public static String extractCoreBrandName(String rawName) {
        return NavigationBrain.extractCoreBrandName(rawName);
    }

    public static String getLastNavigationLog() {
        synchronized (sBrain) {
            String txt = sBrain.getTraceText();
            return txt.isEmpty() ? "暂无领航执行记录（开启无障碍并点击一次外卖/到店跳转后即可查看每一步明细）" : txt;
        }
    }

    public static boolean hasPendingTempClipboard() {
        synchronized (sClipLock) {
            return sPendingForegroundClipVerify || !sBbsWrittenClips.isEmpty();
        }
    }

    public static int getTaskClipStateSnapshot() {
        synchronized (sClipLock) {
            return sTaskClipState;
        }
    }

    public static NavigationBrain.NavOutcome peekLastOutcome() {
        synchronized (sBrain) {
            return sBrain.lastOutcome;
        }
    }

    public static boolean hasActiveOrObserveTask() {
        synchronized (sBrain) {
            return sBrain.stage < NavigationBrain.STAGE_DONE
                    || sBrain.passiveObserveActive
                    || !sBrain.lastProbedDeals.isEmpty()
                    || (sBrain.lastOutcome == null && sBrain.bestCapturedDeal != null);
        }
    }

    public static void forgetCapturedDeal(String recordKey) {
        if (recordKey == null || recordKey.trim().isEmpty()) return;
        String rk = recordKey.trim();
        synchronized (sBrain) {
            if ("__ALL__".equals(rk)) {
                sBrain.bestCapturedDeal = null;
                sBrain.lastProbedDeals.clear();
                if (sBrain.lastOutcome != null) {
                    sBrain.lastOutcome.capturedDeal = null;
                }
                return;
            }
            for (int i = sBrain.lastProbedDeals.size() - 1; i >= 0; i--) {
                NavigationBrain.CapturedDeal d = sBrain.lastProbedDeals.get(i);
                if (d != null && d.recordKey != null
                        && (rk.equals(d.recordKey) || d.recordKey.startsWith(rk + "|"))) {
                    sBrain.lastProbedDeals.remove(i);
                }
            }
            if (sBrain.bestCapturedDeal != null && sBrain.bestCapturedDeal.recordKey != null
                    && (rk.equals(sBrain.bestCapturedDeal.recordKey) || sBrain.bestCapturedDeal.recordKey.startsWith(rk + "|"))) {
                sBrain.bestCapturedDeal = null;
            }
            if (sBrain.lastOutcome != null && sBrain.lastOutcome.capturedDeal != null
                    && sBrain.lastOutcome.capturedDeal.recordKey != null
                    && (rk.equals(sBrain.lastOutcome.capturedDeal.recordKey)
                    || sBrain.lastOutcome.capturedDeal.recordKey.startsWith(rk + "|"))) {
                sBrain.lastOutcome.capturedDeal = null;
            }
        }
    }

    /**
     * 前台原子返场握手（由 MainActivity 在 hasWindowFocus()==true 时调用）：
     * 1. 仅在确实需要收口（已出站或超时 >1.5s）时终止活动领航/只读观察并落盘实探价，绝不误杀刚启动任务的看门狗或复活已删价格；
     * 2. 在获焦状态下权威核验并清理 bbs 临时剪贴板，消除 onResume 与无障碍防抖竞态！
     */
    public static NavigationBrain.NavOutcome onHostResumedWithFocus(Context ctx) {
        NavigationBrain.CapturedDeal dealToSave = null;
        List<NavigationBrain.CapturedDeal> probedToSave = null;
        NavigationBrain.NavOutcome outcome;
        boolean finalizedNow = false;
        synchronized (sBrain) {
            long elapsed = System.currentTimeMillis() - sTaskStartTime;
            boolean needsFinalize = sBrain.stage < NavigationBrain.STAGE_DONE
                    || sBrain.passiveObserveActive
                    || !sBrain.lastProbedDeals.isEmpty()
                    || (sBrain.lastOutcome == null && sBrain.bestCapturedDeal != null);
            boolean shouldFinalize = needsFinalize && (sSawTargetApp || elapsed > 1500L);
            if (shouldFinalize) {
                finalizedNow = true;
                if (sBrain.stage < NavigationBrain.STAGE_DONE) {
                    sBrain.log("HOST_RESUMED_WITH_FOCUS -> FINALIZE");
                }
                sObserveDeadlineMs = 0L;
                sBrain.markUserReturned();
                dealToSave = sBrain.bestCapturedDeal;
                if (!sBrain.lastProbedDeals.isEmpty()) {
                    probedToSave = new ArrayList<NavigationBrain.CapturedDeal>(sBrain.lastProbedDeals);
                    sBrain.lastProbedDeals.clear();
                }
            }
            outcome = sBrain.lastOutcome;
        }
        if (finalizedNow) {
            DealAccessibilityService inst = sInstance;
            if (inst != null) {
                inst.mHandler.removeCallbacks(inst.mWatchdogTick);
                inst.mHandler.removeCallbacks(inst.mEventStepRunnable);
                inst.mHandler.removeCallbacks(inst.mPassiveObserveRunnable);
                inst.mHandler.removeCallbacks(inst.mCleanClipboardRunnable);
            }
        }
        if (probedToSave != null && !probedToSave.isEmpty() && ctx != null) {
            QuoteStore.saveDealsBatch(ctx, probedToSave);
        }
        if (dealToSave != null && ctx != null) {
            QuoteStore.saveDeal(ctx, dealToSave);
        }
        if (ctx != null) {
            clearBbsClipboardIfOwned(ctx, "bbs_focus", true);
        }
        return outcome;
    }

    private static void finalizeTaskAndPersist(Context ctx, String resultCode, String summary,
                                               String clipReason, boolean allowObserve) {
        String safeCode = resultCode != null ? resultCode : "done";
        NavigationBrain.CapturedDeal dealToSave;
        List<NavigationBrain.CapturedDeal> probedToSave = null;
        synchronized (sBrain) {
            if (sBrain.stage < NavigationBrain.STAGE_DONE || sBrain.lastOutcome == null) {
                sBrain.log(safeCode.toUpperCase(java.util.Locale.US));
                sBrain.finishWithOutcome(safeCode, summary, allowObserve);
            } else {
                sBrain.passiveObserveActive = allowObserve;
            }
            if (allowObserve) {
                sObserveDeadlineMs = System.currentTimeMillis() + OBSERVE_TIMEOUT_MS;
            } else {
                sObserveDeadlineMs = 0L;
            }
            dealToSave = sBrain.bestCapturedDeal;
            if (!sBrain.lastProbedDeals.isEmpty()) {
                probedToSave = new ArrayList<NavigationBrain.CapturedDeal>(sBrain.lastProbedDeals);
                sBrain.lastProbedDeals.clear();
            }
        }
        DealAccessibilityService inst = sInstance;
        if (inst != null) {
            inst.mHandler.removeCallbacks(inst.mWatchdogTick);
            inst.mHandler.removeCallbacks(inst.mEventStepRunnable);
            if (!allowObserve) {
                inst.mHandler.removeCallbacks(inst.mPassiveObserveRunnable);
            }
        }
        if (probedToSave != null && !probedToSave.isEmpty() && ctx != null) {
            QuoteStore.saveDealsBatch(ctx, probedToSave);
        }
        if (dealToSave != null && ctx != null) {
            QuoteStore.saveDeal(ctx, dealToSave);
        }
        if (ctx != null) {
            clearBbsClipboardIfOwned(ctx, clipReason, false);
        }
    }

    public static boolean clearBbsClipboardIfOwned(Context ctx, String reason) {
        return clearBbsClipboardIfOwned(ctx, reason, false);
    }

    /**
     * 精准自动清理本次领航由 bbs 写入的临时剪贴板内容（兼容 Android 10–15 / 鸿蒙后台剪贴板读取限制，绝不误删用户自己复制的内容！）
     */
    public static boolean clearBbsClipboardIfOwned(Context ctx, String reason, boolean callerHasFocus) {
        if (ctx == null) return false;
        synchronized (sClipLock) {
            try {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null) return false;

                boolean isResetReason = "new_task_reset".equals(reason) || "cancel".equals(reason);
                boolean hasClip = cm.hasPrimaryClip();
                ClipDescription desc = hasClip ? cm.getPrimaryClipDescription() : null;

                if (!hasClip || desc == null) {
                    if (callerHasFocus) {
                        // 前台获焦状态下确认为空剪贴板，若本轮曾写入则权威确认已净化！
                        if (!isResetReason && (sTaskClipState == CLIP_STATE_WRITTEN_PENDING || sPendingForegroundClipVerify)) {
                            sTaskClipState = CLIP_STATE_CLEANED_BY_BBS;
                        }
                        sBbsWrittenClips.clear();
                        sPendingForegroundClipVerify = false;
                        sBgClearAttempted = false;
                        return false;
                    }
                    // Android 10–15/HarmonyOS 后台无法读取剪贴板时：仅允许在粘贴后即时（post_paste/paste_failed 或 <=3s）单次盲清，
                    // 绝不在任务后期/超时/离开目标App时盲清（防止误删用户在第三方App内自己复制的口令或手机号），并保留待前台权威核验状态！
                    boolean immediatePostPaste = "post_paste".equals(reason)
                            || "paste_failed".equals(reason)
                            || (System.currentTimeMillis() - sLastTempClipWriteTime <= 3000L);
                    if (sPendingForegroundClipVerify && !sBgClearAttempted && immediatePostPaste && !isResetReason) {
                        sBgClearAttempted = true;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            cm.clearPrimaryClip();
                        } else {
                            cm.setPrimaryClip(ClipData.newPlainText("", ""));
                        }
                        synchronized (sBrain) {
                            sBrain.log("CLIPBOARD_AUTO_CLEANED_BG_ONCE (" + reason + ")");
                        }
                        return true;
                    }
                    return false;
                }

                boolean ownedByLabel = desc.getLabel() != null
                        && BBS_TEMP_CLIP_LABEL.equals(desc.getLabel().toString());
                boolean ownedByText = false;
                if (!ownedByLabel && !sBbsWrittenClips.isEmpty()) {
                    ClipData cur = cm.getPrimaryClip();
                    if (cur != null && cur.getItemCount() > 0) {
                        CharSequence cs = cur.getItemAt(0).getText();
                        if (cs != null && sBbsWrittenClips.contains(cs.toString())) {
                            ownedByText = true;
                        }
                    }
                }
                if (ownedByLabel || ownedByText) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        cm.clearPrimaryClip();
                    } else {
                        cm.setPrimaryClip(ClipData.newPlainText("", ""));
                    }
                    if (!isResetReason) {
                        sTaskClipState = CLIP_STATE_CLEANED_BY_BBS;
                    }
                    sBbsWrittenClips.clear();
                    sPendingForegroundClipVerify = false;
                    sBgClearAttempted = false;
                    synchronized (sBrain) {
                        sBrain.log("CLIPBOARD_AUTO_CLEANED (" + reason + ")");
                    }
                    return true;
                }
                // 能真实读到非 bbs 内容（即使 label 为 null，说明已被用户自己的新复制内容覆盖），立刻释放跟踪，绝不触碰用户剪贴板！
                if (!isResetReason && (sTaskClipState == CLIP_STATE_WRITTEN_PENDING || sPendingForegroundClipVerify)) {
                    sTaskClipState = CLIP_STATE_REPLACED_BY_USER;
                }
                sBbsWrittenClips.clear();
                sPendingForegroundClipVerify = false;
                sBgClearAttempted = false;
            } catch (Exception ignored) {}
            return false;
        }
    }

    public static void cancelNavigationTask() {
        synchronized (sClipLock) {
            sTaskClipState = CLIP_STATE_NONE;
        }
        synchronized (sBrain) {
            if (sBrain.stage < NavigationBrain.STAGE_DONE) {
                sBrain.stage = NavigationBrain.STAGE_DONE;
                sBrain.log("TASK_CANCELLED");
            }
            sBrain.passiveObserveActive = false;
            sBrain.bestCapturedDeal = null;
            sBrain.lastOutcome = null;
            sObserveDeadlineMs = 0L;
        }
        DealAccessibilityService inst = sInstance;
        if (inst != null) {
            inst.mHandler.removeCallbacks(inst.mWatchdogTick);
            inst.mHandler.removeCallbacks(inst.mEventStepRunnable);
            inst.mHandler.removeCallbacks(inst.mPassiveObserveRunnable);
            inst.mHandler.removeCallbacks(inst.mCleanClipboardRunnable);
            clearBbsClipboardIfOwned(inst, "cancel", false);
        }
    }

    public static void startNavigationTask(String mode, String shopName, String dealTitle) {
        startFullNavigationTaskWithCity(mode, shopName, "", "", "", dealTitle, "");
    }

    public static void startFullNavigationTask(String mode, String shopName, String shopAddress,
                                               String searchAddress, String dealTitle) {
        startFullNavigationTaskWithCity(mode, shopName, shopAddress, searchAddress, "", dealTitle, "");
    }

    public static void startFullNavigationTaskEx(String mode, String shopName, String shopAddress,
                                                 String searchAddress, String specificPlace, String dealTitle) {
        startFullNavigationTaskWithCity(mode, shopName, shopAddress, searchAddress, specificPlace, dealTitle, "");
    }

    public static void startFullNavigationTaskWithCity(String mode, String shopName, String shopAddress,
                                                       String searchAddress, String specificPlace,
                                                       String dealTitle, String city) {
        synchronized (sClipLock) {
            sTaskClipState = CLIP_STATE_NONE;
        }
        // 严格在同步块内先重置时间戳，再启动状态机，彻底消除新旧任务启动瞬间误触 GLOBAL_TIMEOUT 的竞态！
        synchronized (sBrain) {
            long now = System.currentTimeMillis();
            sActiveTaskTimeoutMs = TASK_TIMEOUT_MS;
            sTaskStartTime = now;
            sObserveDeadlineMs = 0L;
            sLastObserveSampleMs = 0L;
            sActionCooldownUntil = now + 850L;
            sEventDebounceUntil = 0L;
            sLastGestureTime = 0L;
            sSawTargetApp = false;
            sLeftTargetSince = 0L;
            sBrain.startTaskWithCity(mode, shopName, shopAddress, searchAddress, specificPlace, dealTitle, city);
        }
        DealAccessibilityService inst = sInstance;
        if (inst != null) {
            inst.startWatchdog();
        }
    }

    /**
     * v19.0 启动超低价频道（拼好饭 / 神抢手 / 爆品团）搜索结果页定向抓价探针（分阶段超时预算 20s~22s，物理隔离进店与结算）
     */
    public static void startProbeNavigationTaskWithCity(int taskIntent, String mode, String keywordOrShop,
                                                        String shopAddress, String searchAddress,
                                                        String specificPlace, String city) {
        synchronized (sClipLock) {
            sTaskClipState = CLIP_STATE_NONE;
        }
        synchronized (sBrain) {
            long now = System.currentTimeMillis();
            sActiveTaskTimeoutMs = "taobao_baopintuan".equals(mode) ? 20000L : 22000L;
            sTaskStartTime = now;
            sObserveDeadlineMs = 0L;
            sLastObserveSampleMs = 0L;
            sActionCooldownUntil = now + 850L;
            sEventDebounceUntil = 0L;
            sLastGestureTime = 0L;
            sSawTargetApp = false;
            sLeftTargetSince = 0L;
            sBrain.startProbeTaskWithCity(taskIntent, mode, keywordOrShop, shopAddress, searchAddress, specificPlace, city);
        }
        DealAccessibilityService inst = sInstance;
        if (inst != null) {
            inst.startWatchdog();
        }
    }

    /**
     * 为官方联盟直链开启纯只读实探观察（零点击/零输入/零看门狗，仅在确认订单页记录实付价）
     */
    public static void startPassiveObserveOnly(String mode, String shopName, String shopAddress,
                                               String specificPlace, String city, String dealTitle) {
        synchronized (sClipLock) {
            sTaskClipState = CLIP_STATE_NONE;
        }
        synchronized (sBrain) {
            long now = System.currentTimeMillis();
            sActiveTaskTimeoutMs = TASK_TIMEOUT_MS;
            sTaskStartTime = now;
            sObserveDeadlineMs = now + OBSERVE_TIMEOUT_MS;
            // 给予目标 App 800ms 冷启动缓冲窗口，避免首帧过渡屏误触发采样
            sLastObserveSampleMs = now + 800L;
            sSawTargetApp = false;
            sLeftTargetSince = 0L;
            sBrain.startPassiveObserveTask(mode, shopName, shopAddress, specificPlace, city, dealTitle);
        }
        DealAccessibilityService inst = sInstance;
        if (inst != null) {
            inst.mHandler.removeCallbacks(inst.mWatchdogTick);
            inst.mHandler.removeCallbacks(inst.mEventStepRunnable);
            inst.mHandler.removeCallbacks(inst.mPassiveObserveRunnable);
            inst.mHandler.removeCallbacks(inst.mCleanClipboardRunnable);
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        long now = System.currentTimeMillis();
        if (sBrain.stage >= NavigationBrain.STAGE_DONE) {
            // TRIZ 只读观察通道：主动领航已永久停止，仅在目标 App 结算页低频采集实付价（零点击/零输入）
            if (!sBrain.passiveObserveActive) return;
            if (sObserveDeadlineMs > 0L && now > sObserveDeadlineMs) {
                synchronized (sBrain) {
                    sBrain.passiveObserveActive = false;
                }
                return;
            }
            int type = event.getEventType();
            if ((type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                    && now - sLastObserveSampleMs >= 900L) {
                sLastObserveSampleMs = now;
                mHandler.removeCallbacks(mPassiveObserveRunnable);
                mHandler.postDelayed(mPassiveObserveRunnable, 200L);
            }
            return;
        }
        if (now - sTaskStartTime > sActiveTaskTimeoutMs) {
            finalizeTaskAndPersist(this, "global_timeout",
                    "领航超时，请手动操作或点击重试", "global_timeout", false);
            return;
        }
        int type = event.getEventType();
        if ((type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                && now >= sActionCooldownUntil
                && now >= sEventDebounceUntil) {
            sEventDebounceUntil = now + 450L;
            mHandler.removeCallbacks(mEventStepRunnable);
            mHandler.postDelayed(mEventStepRunnable, 220L);
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        synchronized (sBrain) {
            sBrain.stage = NavigationBrain.STAGE_DONE;
            sBrain.passiveObserveActive = false;
        }
        mHandler.removeCallbacks(mWatchdogTick);
        mHandler.removeCallbacks(mEventStepRunnable);
        mHandler.removeCallbacks(mPassiveObserveRunnable);
        mHandler.removeCallbacks(mCleanClipboardRunnable);
        clearBbsClipboardIfOwned(this, "service_unbind", false);
        if (sInstance == this) {
            sInstance = null;
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        synchronized (sBrain) {
            sBrain.stage = NavigationBrain.STAGE_DONE;
            sBrain.passiveObserveActive = false;
        }
        mHandler.removeCallbacksAndMessages(null);
        clearBbsClipboardIfOwned(this, "service_destroy", false);
        if (sInstance == this) {
            sInstance = null;
        }
    }

    private void startWatchdog() {
        mHandler.removeCallbacks(mWatchdogTick);
        mHandler.removeCallbacks(mEventStepRunnable);
        mHandler.removeCallbacks(mPassiveObserveRunnable);
        mHandler.removeCallbacks(mCleanClipboardRunnable);
        clearBbsClipboardIfOwned(this, "new_task_reset", false);
        mHandler.postDelayed(mWatchdogTick, 1100L);
    }

    private void showGuideToast(final String msg) {
        if (msg == null || msg.isEmpty()) return;
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(DealAccessibilityService.this, msg, Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {}
            }
        });
    }

    private void copyTempForPaste(String text) {
        synchronized (sClipLock) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && text != null && !text.isEmpty()) {
                    ClipData clip = ClipData.newPlainText(BBS_TEMP_CLIP_LABEL, text);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        PersistableBundle extras = new PersistableBundle();
                        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                        clip.getDescription().setExtras(extras);
                    }
                    sBbsWrittenClips.add(text);
                    sLastTempClipWriteTime = System.currentTimeMillis();
                    sPendingForegroundClipVerify = true;
                    sBgClearAttempted = false;
                    sTaskClipState = CLIP_STATE_WRITTEN_PENDING;
                    cm.setPrimaryClip(clip);
                }
            } catch (Exception ignored) {}
        }
    }

    private int[] getPhysicalScreenSize() {
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Rect b = wm.getMaximumWindowMetrics().getBounds();
                    if (b.width() > 0 && b.height() > 0) {
                        return new int[]{b.width(), b.height()};
                    }
                } else {
                    Display d = wm.getDefaultDisplay();
                    if (d != null) {
                        DisplayMetrics dm = new DisplayMetrics();
                        d.getRealMetrics(dm);
                        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                            return new int[]{dm.widthPixels, dm.heightPixels};
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) {
                return new int[]{dm.widthPixels, dm.heightPixels};
            }
        } catch (Exception ignored) {}
        return new int[]{1080, 2400};
    }

    private AccessibilityNodeInfo getBestActiveAppRoot(Set<AccessibilityNodeInfo> trackNodes) {
        AccessibilityNodeInfo active = null;
        try {
            active = getRootInActiveWindow();
            if (active != null) trackNodes.add(active);
        } catch (Exception ignored) {}

        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null && !windows.isEmpty()) {
                AccessibilityNodeInfo bestFocusedRoot = null;
                int bestFocusedLayer = Integer.MIN_VALUE;
                AccessibilityNodeInfo bestLayerRoot = null;
                int topLayer = Integer.MIN_VALUE;
                for (AccessibilityWindowInfo w : windows) {
                    if (w == null) continue;
                    try {
                        if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r == null) continue;
                        trackNodes.add(r);
                        CharSequence p = r.getPackageName();
                        if (p == null) continue;
                        String pkg = p.toString();
                        if (isTransientSystemPkg(pkg)) continue;
                        int layer = w.getLayer();
                        if ((w.isActive() || w.isFocused()) && layer > bestFocusedLayer) {
                            bestFocusedLayer = layer;
                            bestFocusedRoot = r;
                        }
                        if (layer > topLayer) {
                            topLayer = layer;
                            bestLayerRoot = r;
                        }
                    } finally {
                        try { w.recycle(); } catch (Exception ignored) {}
                    }
                }
                if (bestFocusedRoot != null) return bestFocusedRoot;
                if (bestLayerRoot != null) return bestLayerRoot;
            }
        } catch (Exception ignored) {}
        return active;
    }

    private static boolean isTransientSystemPkg(String pkg) {
        if (pkg == null) return true;
        String p = pkg.toLowerCase();
        return p.contains("launcher") || p.contains("systemui")
                || p.contains("inputmethod") || p.contains("baidu.input")
                || p.contains("wetype") || p.contains("sogou")
                || p.contains("iflytek") || p.contains("gboard") || p.contains("latinime")
                || p.contains("huawei.android.internal")
                || p.contains("permissioncontroller")
                || p.contains("packageinstaller") || p.contains("systemmanager")
                || p.contains("securitycenter") || p.equals("android");
    }

    private void executeStep() {
        long now = System.currentTimeMillis();
        if (sBrain.stage >= NavigationBrain.STAGE_DONE || now - sTaskStartTime > sActiveTaskTimeoutMs) {
            return;
        }
        if (now < sActionCooldownUntil) {
            return;
        }

        Set<AccessibilityNodeInfo> acquiredNodes = Collections.newSetFromMap(new IdentityHashMap<AccessibilityNodeInfo, Boolean>());
        try {
            AccessibilityNodeInfo root = getBestActiveAppRoot(acquiredNodes);
            if (root == null) return;

            CharSequence pkgCs = root.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : "";
            if (pkg.contains("com.dealhunter.app")) {
                if ((sSawTargetApp && now - sTaskStartTime > 1500L) || (now - sTaskStartTime > 6000L)) {
                    finalizeTaskAndPersist(this, "user_returned", "已返回 bbs", "returned_to_bbs", false);
                }
                return;
            }
            if (pkg.isEmpty() || isTransientSystemPkg(pkg)) {
                return;
            }

            // 严格目标应用包名白名单护栏：绝不在微信/支付宝/设置/银行等无关App中执行任何点击、输入或返回！
            boolean expectedPkg;
            synchronized (sBrain) {
                expectedPkg = sBrain.isExpectedPackage(pkg);
            }
            if (!expectedPkg) {
                if (sSawTargetApp) {
                    if (sLeftTargetSince == 0L) {
                        sLeftTargetSince = now;
                    } else if (now - sLeftTargetSince > 2200L) {
                        finalizeTaskAndPersist(this, "left_target_app", "已切换离开目标平台", "left_target_app", false);
                    }
                }
                return;
            }
            sSawTargetApp = true;
            sLeftTargetSince = 0L;

            int[] size = getPhysicalScreenSize();
            int sw = size[0];
            int sh = size[1];
            List<NavigationBrain.UiNode> uiNodes = new ArrayList<NavigationBrain.UiNode>();
            List<AccessibilityNodeInfo> rawNodes = new ArrayList<AccessibilityNodeInfo>();
            collectUiSnapshot(root, uiNodes, rawNodes, acquiredNodes, sw, sh, 0, true);
            // 兼容淘宝闪购等混合原生壳+Weex/WebView/MRN页面（原生顶栏+底栏>=9个可见节点，但中间正文整棵子树误报 isVisibleToUser=false）：
            // 按正文内容区可见节点数 < 3 或总节点数 < 6 触发降级重采！
            int contentAreaCount = 0;
            int contentTop = (int) (sh * 0.13f);
            int contentBottom = (int) (sh * 0.84f);
            for (NavigationBrain.UiNode u : uiNodes) {
                if (u.top >= contentTop && u.bottom <= contentBottom) {
                    contentAreaCount++;
                }
            }
            if (uiNodes.size() < 6 || contentAreaCount < 3) {
                uiNodes.clear();
                rawNodes.clear();
                collectUiSnapshot(root, uiNodes, rawNodes, acquiredNodes, sw, sh, 0, false);
            }

            NavigationBrain.Action action;
            boolean shouldObserveAfterDone = false;
            NavigationBrain.CapturedDeal capturedAtDone = null;
            List<NavigationBrain.CapturedDeal> probedAtDone = null;
            boolean wasProbeTask = false;
            boolean wasProbeSuccess = false;
            String probeSummary = "";
            synchronized (sBrain) {
                action = sBrain.decideNextAction(pkg, uiNodes, sw, sh);
                if (action != null && action.type == NavigationBrain.Action.DONE) {
                    shouldObserveAfterDone = sBrain.passiveObserveActive;
                    capturedAtDone = sBrain.bestCapturedDeal;
                    if (!sBrain.lastProbedDeals.isEmpty()) {
                        probedAtDone = new ArrayList<NavigationBrain.CapturedDeal>(sBrain.lastProbedDeals);
                        sBrain.lastProbedDeals.clear();
                    }
                    wasProbeTask = (sBrain.taskIntent == NavigationBrain.INTENT_PROBE_STORE
                            || sBrain.taskIntent == NavigationBrain.INTENT_PROBE_CATEGORY);
                    if (sBrain.lastOutcome != null) {
                        wasProbeSuccess = sBrain.lastOutcome.isSuccess;
                        probeSummary = sBrain.lastOutcome.summary != null ? sBrain.lastOutcome.summary : action.toastMessage;
                    } else {
                        probeSummary = action.toastMessage;
                    }
                    if (shouldObserveAfterDone) {
                        sObserveDeadlineMs = System.currentTimeMillis() + OBSERVE_TIMEOUT_MS;
                    }
                }
            }
            if (action == null) return;

            if (!action.toastMessage.isEmpty()) {
                showGuideToast(action.toastMessage);
            }

            if (action.type == NavigationBrain.Action.DONE) {
                if (probedAtDone != null && !probedAtDone.isEmpty()) {
                    QuoteStore.saveDealsBatch(this, probedAtDone);
                }
                if (capturedAtDone != null) {
                    QuoteStore.saveDeal(this, capturedAtDone);
                }
                // 链路走完立刻自动清理本次操作写入的临时剪贴板（不影响用户自己的剪贴板）
                clearBbsClipboardIfOwned(this, "task_done", false);
                if (wasProbeTask) {
                    attemptAutoReturnToBbs(wasProbeSuccess, probeSummary);
                }
            } else if (action.type == NavigationBrain.Action.NONE) {
                // 等待态也保持 600ms 最小节奏缓冲，防止目标App连续内容事件在 1.2 秒内烧光冷启动/地址/子频道等待拍数！
                sActionCooldownUntil = System.currentTimeMillis() + 600L;
            } else if (action.type == NavigationBrain.Action.TAP_NODE && action.targetNode != null) {
                int idx = action.targetNode.nodeIndex;
                AccessibilityNodeInfo raw = (idx >= 0 && idx < rawNodes.size()) ? rawNodes.get(idx) : null;
                // 点击前实时刷新节点：
                // - 若处于 S4 进店结算阶段或底栏高危支付区（y>=0.72*sh），refresh()==false 一律严格阻断，守住资金红线！
                // - 若处于 S0~S3 常规导航阶段（美团 MRN / 淘宝 Weex 虚拟节点经常在 refresh() 返回 false），通过活树二次核验确认包名未变、非结算页且目标文本仍在原坐标 ±48px 后，放行物理坐标点击！
                if (raw != null && !raw.refresh()) {
                    boolean highRiskStage;
                    synchronized (sBrain) {
                        highRiskStage = sBrain.stage >= NavigationBrain.STAGE_ENTER_CHECKOUT;
                    }
                    if (highRiskStage
                            || action.targetNode.top >= (int) (sh * 0.72f)
                            || NavigationBrain.isForbiddenFinalPayNode(action.targetNode)) {
                        synchronized (sBrain) {
                            sBrain.log("STALE_NODE_BLOCKED_HIGH_RISK (" + action.logDetail + ")");
                        }
                        sActionCooldownUntil = System.currentTimeMillis() + 600L;
                        return;
                    }
                    if (!isVirtualTapSafeOnLiveTree(pkg, action.targetNode, sw, sh)) {
                        synchronized (sBrain) {
                            sBrain.log("STALE_NODE_REFRESH_FAIL (" + action.logDetail + ")");
                        }
                        sActionCooldownUntil = System.currentTimeMillis() + 600L;
                        return;
                    }
                    synchronized (sBrain) {
                        sBrain.log("VIRTUAL_NODE_LIVE_VERIFIED (" + action.logDetail + ")");
                    }
                    raw = null;
                }
                // 终极资金安全防线（执行层二次拦截）：点击前再核验刷新后的节点、直接子节点与父节点实时文本/desc，绝不触碰任何支付/扣款按钮！
                if (isLiveNodeFinalPay(raw, action.targetNode)) {
                    boolean proven;
                    synchronized (sBrain) {
                        sBrain.log("BLOCKED_FINAL_PAY_GUARD (" + action.logDetail + ")");
                        proven = sBrain.shopCardTapped || sBrain.stage >= NavigationBrain.STAGE_ENTER_CHECKOUT;
                    }
                    finalizeTaskAndPersist(this, "checkout_done",
                            "已到达支付确认页，请自行核对后付款", "task_done", proven);
                    showGuideToast("bbs领航完成：已到达支付确认页，请自行核对后付款！");
                    return;
                }
                boolean ok = tapNodeOrBounds(raw, action.targetNode, sw, sh);
                synchronized (sBrain) {
                    sBrain.log("EXEC_TAP ok=" + ok + " (" + action.logDetail + ")");
                }
                sActionCooldownUntil = System.currentTimeMillis() + 1150L;
            } else if (action.type == NavigationBrain.Action.TAP_POINT && action.tapX > 0 && action.tapY > 0) {
                boolean ok = dispatchPhysicalTap(action.tapX, action.tapY);
                if (ok) sLastGestureTime = System.currentTimeMillis();
                synchronized (sBrain) {
                    sBrain.log("EXEC_TAP_PT ok=" + ok + " (" + action.tapX + "," + action.tapY + " " + action.logDetail + ")");
                }
                sActionCooldownUntil = System.currentTimeMillis() + 1150L;
            } else if (action.type == NavigationBrain.Action.PRESS_BACK) {
                boolean ok = false;
                try {
                    ok = performGlobalAction(GLOBAL_ACTION_BACK);
                } catch (Exception ignored) {}
                synchronized (sBrain) {
                    sBrain.log("EXEC_BACK ok=" + ok + " (" + action.logDetail + ")");
                }
                sActionCooldownUntil = System.currentTimeMillis() + 1100L;
            } else if (action.type == NavigationBrain.Action.SET_TEXT && action.targetNode != null) {
                int idx = action.targetNode.nodeIndex;
                AccessibilityNodeInfo raw = (idx >= 0 && idx < rawNodes.size()) ? rawNodes.get(idx) : null;
                int inputResult = 0; // 0=fail, 1=sent(unverified/paste), 2=verified synced ACTION_SET_TEXT
                if (raw != null && action.inputText != null && !action.inputText.isEmpty()) {
                    inputResult = setTextToNode(raw, action.inputText, action.forcePaste);
                    // 仅当非粘贴模式且实时回读确认已真正落字时才触发 IME Enter，绝不在空框/热词框或粘贴未落稳的0ms误提交！
                    if (action.submitSearchAfter && !action.forcePaste && inputResult == 2) {
                        tryImeSubmit(raw);
                    }
                }
                synchronized (sBrain) {
                    sBrain.log("EXEC_SET_TEXT res=" + inputResult + " paste=" + action.forcePaste
                            + " len=" + (action.inputText != null ? action.inputText.length() : 0) + " (" + action.logDetail + ")");
                }
                sActionCooldownUntil = System.currentTimeMillis() + 1050L;
            }
        } catch (Throwable t) {
            synchronized (sBrain) {
                sBrain.log("STEP_ERR: " + t.getClass().getSimpleName());
            }
        } finally {
            for (AccessibilityNodeInfo n : acquiredNodes) {
                try { n.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    /**
     * S0~S3 阶段 MRN/Weex 虚拟节点 refresh()==false 时的活树二次安全复核：
     * 1. 重新获取当前活动窗口根节点，确认包名仍为 expectedPkg；
     * 2. 确认当前屏幕绝非结算确认页（!isOnCheckoutConfirmScreen）；
     * 3. 确认计划点击坐标 ±48px 范围内仍存在相同文案且非支付禁区的节点。
     */
    private boolean isVirtualTapSafeOnLiveTree(String expectedPkg, NavigationBrain.UiNode target, int sw, int sh) {
        if (target == null || expectedPkg == null || expectedPkg.isEmpty()) return false;
        String targetClean = target.cleanLabel();
        if (targetClean.isEmpty()) return false;
        Set<AccessibilityNodeInfo> verifyNodes = Collections.newSetFromMap(new IdentityHashMap<AccessibilityNodeInfo, Boolean>());
        try {
            AccessibilityNodeInfo liveRoot = getBestActiveAppRoot(verifyNodes);
            if (liveRoot == null || liveRoot.getPackageName() == null) return false;
            if (!expectedPkg.equals(liveRoot.getPackageName().toString())) return false;

            List<NavigationBrain.UiNode> liveUi = new ArrayList<NavigationBrain.UiNode>();
            collectUiSnapshot(liveRoot, liveUi, null, verifyNodes, sw, sh, 0, false);
            if (liveUi.isEmpty() || NavigationBrain.isOnCheckoutConfirmScreen(liveUi, sh)) {
                return false;
            }
            for (int i = 0; i < liveUi.size(); i++) {
                NavigationBrain.UiNode u = liveUi.get(i);
                if (NavigationBrain.isForbiddenFinalPayNode(u)) continue;
                if (Math.abs(u.centerX() - target.centerX()) <= 48
                        && Math.abs(u.centerY() - target.centerY()) <= 48) {
                    String lc = u.cleanLabel();
                    if (targetClean.equals(lc) || lc.contains(targetClean) || targetClean.contains(lc)) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        } finally {
            for (AccessibilityNodeInfo n : verifyNodes) {
                try { n.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    /**
     * 探针完成后自动返场 + 900ms Android 10–15 / 鸿蒙 BAL 后台拉起拦截兜底通知
     */
    private void attemptAutoReturnToBbs(final boolean isSuccess, final String summaryText) {
        final String cleanSummary = (summaryText != null && !summaryText.trim().isEmpty())
                ? summaryText.trim()
                : (isSuccess ? "✅ 已抓到超低价频道实价" : "ℹ️ 超低价探针已完成");
        try {
            Intent backIntent = new Intent(this, MainActivity.class);
            backIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(backIntent);
        } catch (Exception ignored) {}

        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean stillOutsideBbs = true;
                Set<AccessibilityNodeInfo> checkNodes = Collections.newSetFromMap(new IdentityHashMap<AccessibilityNodeInfo, Boolean>());
                try {
                    AccessibilityNodeInfo root = getBestActiveAppRoot(checkNodes);
                    if (root != null && root.getPackageName() != null
                            && root.getPackageName().toString().contains("com.dealhunter.app")) {
                        stillOutsideBbs = false;
                    }
                } catch (Exception ignored) {
                } finally {
                    for (AccessibilityNodeInfo n : checkNodes) {
                        try { n.recycle(); } catch (Exception ignored) {}
                    }
                }
                if (stillOutsideBbs) {
                    postProbeResultNotification(cleanSummary);
                    showGuideToast(cleanSummary + "（请点顶部通知或切回 bbs 查看）");
                }
            }
        }, 900L);
    }

    private void postProbeResultNotification(String summaryText) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        PROBE_NOTIF_CHANNEL_ID,
                        "bbs 实探比价回流提醒",
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("拼好饭/神抢手/爆品团探针抓价完成后点击一键返回 bbs");
                nm.createNotificationChannel(ch);
            }
            Intent tapIntent = new Intent(this, MainActivity.class);
            tapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(this, 1901, tapIntent, piFlags);
            Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(this, PROBE_NOTIF_CHANNEL_ID)
                    : new Notification.Builder(this);
            nb.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("bbs 超低价探针已完成")
                    .setContentText(summaryText + " · 点击返回 bbs 比价")
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                nb.setPriority(Notification.PRIORITY_HIGH);
            }
            nm.notify(PROBE_NOTIF_ID, nb.build());
        } catch (Exception ignored) {}
    }

    /**
     * TRIZ 纯只读被动实探观察循环（物理隔离一切点击、输入、返回与剪贴板写入！仅在确认订单页刷新真实实付价）
     */
    private void executePassiveObserveStep() {
        long now = System.currentTimeMillis();
        if (sBrain.stage < NavigationBrain.STAGE_DONE || !sBrain.passiveObserveActive) return;
        if (sObserveDeadlineMs > 0L && now > sObserveDeadlineMs) {
            synchronized (sBrain) {
                sBrain.passiveObserveActive = false;
            }
            return;
        }
        Set<AccessibilityNodeInfo> acquiredNodes = Collections.newSetFromMap(new IdentityHashMap<AccessibilityNodeInfo, Boolean>());
        try {
            AccessibilityNodeInfo root = getBestActiveAppRoot(acquiredNodes);
            if (root == null) return;
            CharSequence pkgCs = root.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : "";
            if (pkg.isEmpty() || isTransientSystemPkg(pkg)) return;
            if (pkg.contains("com.dealhunter.app")) {
                if ((sSawTargetApp && now - sTaskStartTime > 1500L) || (now - sTaskStartTime > 6000L)) {
                    synchronized (sBrain) {
                        sObserveDeadlineMs = 0L;
                        sBrain.markUserReturned();
                    }
                }
                return;
            }
            boolean expectedPkg;
            synchronized (sBrain) {
                expectedPkg = sBrain.isExpectedPackage(pkg);
            }
            if (!expectedPkg) {
                if (sSawTargetApp) {
                    synchronized (sBrain) {
                        sObserveDeadlineMs = 0L;
                        sBrain.passiveObserveActive = false;
                    }
                }
                return;
            }
            sSawTargetApp = true;

            int[] size = getPhysicalScreenSize();
            int sw = size[0];
            int sh = size[1];
            List<NavigationBrain.UiNode> uiNodes = new ArrayList<NavigationBrain.UiNode>();
            collectUiSnapshot(root, uiNodes, null, acquiredNodes, sw, sh, 0, true);
            int contentAreaCount = 0;
            int contentTop = (int) (sh * 0.13f);
            int contentBottom = (int) (sh * 0.84f);
            for (NavigationBrain.UiNode u : uiNodes) {
                if (u.top >= contentTop && u.bottom <= contentBottom) {
                    contentAreaCount++;
                }
            }
            if (uiNodes.size() < 6 || contentAreaCount < 3) {
                uiNodes.clear();
                collectUiSnapshot(root, uiNodes, null, acquiredNodes, sw, sh, 0, false);
            }

            NavigationBrain.CapturedDeal captured;
            synchronized (sBrain) {
                captured = sBrain.observeScreenReadOnly(pkg, uiNodes, sw, sh);
            }
            if (captured != null) {
                QuoteStore.saveDeal(this, captured);
            }
        } catch (Throwable ignored) {
        } finally {
            for (AccessibilityNodeInfo n : acquiredNodes) {
                try { n.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    private void collectUiSnapshot(AccessibilityNodeInfo node, List<NavigationBrain.UiNode> outUi,
                                   List<AccessibilityNodeInfo> outRaw, Set<AccessibilityNodeInfo> acquiredNodes,
                                   int sw, int sh, int depth, boolean requireVisibleFlag) {
        if (node == null || depth > 42 || outUi.size() >= 1200) return;
        Rect b = new Rect();
        node.getBoundsInScreen(b);
        // 跳过完全在屏幕左右之外的 ViewPager 离屏页面子树，大幅降低无谓的 Binder IPC 开销
        if (depth >= 3 && b.width() > 0 && (b.right <= 0 || b.left >= sw)) {
            return;
        }
        boolean onScreen = b.width() > 4 && b.height() > 4 && b.right > 0 && b.bottom > 0 && b.left < sw && b.top < sh;
        boolean visibleOk = !requireVisibleFlag || node.isVisibleToUser();

        String rawTxt = node.getText() != null ? node.getText().toString().trim() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
        String hint = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.getHintText() != null)
                ? node.getHintText().toString().trim() : "";
        boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText();
        String txt = showingHint ? "" : rawTxt;
        if (showingHint && hint.isEmpty() && !rawTxt.isEmpty()) {
            hint = rawTxt;
        }
        String vid = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        String cls = node.getClassName() != null ? node.getClassName().toString() : "";
        boolean isEdit = node.isEditable() || cls.contains("EditText");

        if (onScreen && visibleOk && (!txt.isEmpty() || !desc.isEmpty() || !hint.isEmpty() || isEdit || vid.toLowerCase().contains("close"))) {
            NavigationBrain.UiNode u = new NavigationBrain.UiNode();
            u.text = txt;
            u.desc = desc;
            u.hint = hint;
            u.viewId = vid;
            u.className = cls;
            u.clickable = node.isClickable();
            u.editable = node.isEditable();
            u.selected = node.isSelected();
            u.left = b.left;
            u.top = b.top;
            u.right = b.right;
            u.bottom = b.bottom;
            u.nodeIndex = outRaw != null ? outRaw.size() : outUi.size();
            outUi.add(u);
            if (outRaw != null) {
                outRaw.add(node);
            }
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                acquiredNodes.add(child);
                collectUiSnapshot(child, outUi, outRaw, acquiredNodes, sw, sh, depth + 1, requireVisibleFlag);
            }
        }
    }

    private boolean isLiveNodeFinalPay(AccessibilityNodeInfo raw, NavigationBrain.UiNode ui) {
        if (ui != null && NavigationBrain.isForbiddenFinalPayNode(ui)) return true;
        if (raw == null) return false;
        AccessibilityNodeInfo parent = null;
        try {
            CharSequence t = raw.getText();
            CharSequence d = raw.getContentDescription();
            CharSequence h = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? raw.getHintText() : null;
            if ((t != null && NavigationBrain.isForbiddenFinalPayText(t.toString()))
                    || (d != null && NavigationBrain.isForbiddenFinalPayText(d.toString()))
                    || (h != null && NavigationBrain.isForbiddenFinalPayText(h.toString()))) {
                return true;
            }
            // 核验直接子节点（拦截外层 clickable 容器内部嵌套「提交订单/支付 ¥XX」TextView 的布局）
            int childCount = Math.min(raw.getChildCount(), 16);
            for (int i = 0; i < childCount; i++) {
                AccessibilityNodeInfo ch = null;
                try {
                    ch = raw.getChild(i);
                    if (ch != null) {
                        CharSequence ct = ch.getText();
                        CharSequence cd = ch.getContentDescription();
                        if ((ct != null && NavigationBrain.isForbiddenFinalPayText(ct.toString()))
                                || (cd != null && NavigationBrain.isForbiddenFinalPayText(cd.toString()))) {
                            return true;
                        }
                    }
                } finally {
                    if (ch != null) {
                        try { ch.recycle(); } catch (Exception ignored) {}
                    }
                }
            }
            parent = raw.getParent();
            if (parent != null) {
                CharSequence pt = parent.getText();
                CharSequence pd = parent.getContentDescription();
                if ((pt != null && NavigationBrain.isForbiddenFinalPayText(pt.toString()))
                        || (pd != null && NavigationBrain.isForbiddenFinalPayText(pd.toString()))) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (parent != null) {
                try { parent.recycle(); } catch (Exception ignored) {}
            }
        }
        return false;
    }

    /**
     * 返回：0=失败，1=已发送（异步/粘贴待下一拍回读核验），2=ACTION_SET_TEXT 已同步回读确认落字
     */
    private int setTextToNode(AccessibilityNodeInfo editNode, String keyword, boolean forcePaste) {
        if (editNode == null || keyword == null || keyword.isEmpty()) return 0;

        if (!forcePaste) {
            // 第1拍严格零剪贴板污染：只发 ACTION_SET_TEXT，绝不在0ms误判而立刻写剪贴板导致重复输入“麦当劳麦当劳”！
            // 若 Weex 异步丢字，由 NavigationBrain 下一拍回读核验并自动升级物理聚焦 -> forcePaste！
            if (!editNode.isFocused()) {
                editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            }
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, keyword);
            boolean ok = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            if (!ok) return 0;

            boolean refreshed = false;
            try { refreshed = editNode.refresh(); } catch (Exception ignored) {}
            boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && editNode.isShowingHintText();
            CharSequence after = (refreshed && !showingHint) ? editNode.getText() : null;
            String prefix = keyword.substring(0, Math.min(2, keyword.length()));
            if (refreshed && after != null && after.toString().contains(prefix)) {
                return 2;
            }
            return 1;
        }

        // 第3拍强制粘贴（专治淘宝 Weex/UCWebView）：先安全清空旧热词（绝不传越界200），再临时粘贴并在380ms后自动清理！
        if (!editNode.isFocused()) {
            editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        }
        boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && editNode.isShowingHintText();
        CharSequence curText = showingHint ? null : editNode.getText();
        int curLen = curText != null ? curText.length() : 0;
        if (curLen > 0) {
            Bundle clearArgs = new Bundle();
            clearArgs.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
            editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs);
            try { editNode.refresh(); } catch (Exception ignored) {}
            showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && editNode.isShowingHintText();
            curText = showingHint ? null : editNode.getText();
            curLen = curText != null ? curText.length() : 0;
            if (curLen > 0) {
                Bundle sel = new Bundle();
                sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, curLen);
                editNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel);
            }
        }

        copyTempForPaste(keyword);
        boolean pasted = editNode.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        mHandler.removeCallbacks(mCleanClipboardRunnable);
        if (!pasted) {
            clearBbsClipboardIfOwned(this, "paste_failed", false);
            return 0;
        }
        mHandler.postDelayed(mCleanClipboardRunnable, 380L);
        return 1;
    }

    private void tryImeSubmit(AccessibilityNodeInfo editNode) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && editNode != null) {
            try {
                editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            } catch (Exception ignored) {}
        }
    }

    private boolean tapNodeOrBounds(AccessibilityNodeInfo rawNode, NavigationBrain.UiNode ui, int sw, int sh) {
        if (ui != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // 对半屏滚出视野的节点先与屏幕可见区域求交，绝不把中心夹到 x=4 系统侧滑返回手势边缘！
            int visL = Math.max(8, ui.left);
            int visR = Math.min(sw - 8, ui.right);
            int visT = Math.max(8, ui.top);
            int visB = Math.min(sh - 8, ui.bottom);
            int cx = visR > visL ? (visL + visR) / 2 : Math.max(8, Math.min(sw - 8, ui.centerX()));
            int cy = visB > visT ? (visT + visB) / 2 : Math.max(8, Math.min(sh - 8, ui.centerY()));
            long now = System.currentTimeMillis();
            if (now - sLastGestureTime >= 400L) {
                if (dispatchPhysicalTap(cx, cy)) {
                    sLastGestureTime = now;
                    return true;
                }
            }
        }
        return rawNode != null && performClickUpward(rawNode);
    }

    private boolean dispatchPhysicalTap(int x, int y) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        try {
            Path path = new Path();
            path.moveTo((float) x, (float) y);
            GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0L, 55L);
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            return dispatchGesture(gesture, null, null);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean performClickUpward(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        List<AccessibilityNodeInfo> parentsToRecycle = new ArrayList<AccessibilityNodeInfo>();
        try {
            for (int i = 0; i < 6 && cur != null; i++) {
                if (cur.isClickable()) {
                    return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                }
                AccessibilityNodeInfo p = cur.getParent();
                if (p != null) parentsToRecycle.add(p);
                cur = p;
            }
            return false;
        } finally {
            for (AccessibilityNodeInfo p : parentsToRecycle) {
                try { p.recycle(); } catch (Exception ignored) {}
            }
        }
    }
}
