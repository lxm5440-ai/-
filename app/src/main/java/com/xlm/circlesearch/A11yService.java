package com.xlm.circlesearch;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.List;

/**
 * 三件事，都不读屏幕内容：
 * 1. 截屏（canTakeScreenshot），触发圈选时截一张。
 * 2. 看键盘（输入法）窗口在不在，通知长条藏/显（v1.3）。
 * 3. 状态栏双击热区（TYPE_ACCESSIBILITY_OVERLAY）：覆盖在顶部电量/信号/Wi-Fi
 *    那一栏，双击直接唤起圈选；向下滑动自动拉起系统通知栏/快捷设置。
 */
public class A11yService extends AccessibilityService {
    static volatile A11yService instance;

    static final String PREF_SB_ENABLE = "statusbar_double_tap";
    static final String PREF_SB_ZONE = "statusbar_zone"; // full / right / left
    static final String PREF_SB_PREVIEW = "statusbar_debug_tint";
    static final String PREF_SB_WIDTH_PCT = "statusbar_zone_width_pct";

    static final String ZONE_FULL = "full";
    static final String ZONE_RIGHT = "right";
    static final String ZONE_LEFT = "left";

    /** 键盘显隐回调，长条服务注册。 */
    interface ImeListener {
        void onImeVisible(boolean visible);
    }

    /** 滚动事件回调（仅监听是否发生滚动，不读屏幕文字），供跟随滚动翻译使用。 */
    interface ScrollListener {
        void onScrolled();
    }

    private static volatile ImeListener imeListener;
    private static volatile ScrollListener scrollListener;

    static void setScrollListener(ScrollListener listener) {
        scrollListener = listener;
    }

    static void clearScrollListener(ScrollListener listener) {
        if (scrollListener == listener) scrollListener = null;
    }
    private boolean lastImeVisible;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View statusBarView;
    private WindowManager.LayoutParams statusBarLp;
    private long lastTapAt;
    private float downX, downY;
    private boolean downMoved;
    private boolean shadeTriggered;
    private boolean temporarilyHidden;
    private final Runnable restoreSb = () -> {
        temporarilyHidden = false;
        updateStatusBarOverlay();
    };

    static void setImeListener(ImeListener listener) {
        imeListener = listener;
        A11yService svc = instance;
        if (svc != null && listener != null) {
            svc.checkIme(true);
        }
    }

    static void clearImeListener(ImeListener listener) {
        if (imeListener == listener) imeListener = null;
    }

    /** 主页开关/切换区域后立即刷新状态栏热区。 */
    static void refreshStatusBarOverlay() {
        A11yService svc = instance;
        if (svc != null) {
            svc.main.post(svc::updateStatusBarOverlay);
        }
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOWS_CHANGED
                        | AccessibilityEvent.TYPE_VIEW_SCROLLED;
                info.flags |= AccessibilityServiceInfo
                        .FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                setServiceInfo(info);
            }
        } catch (Exception ignored) {
        }
        checkIme(true);
        main.post(this::updateStatusBarOverlay);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            checkIme(false);
        } else if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            ScrollListener sl = scrollListener;
            if (sl != null) sl.onScrolled();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        main.post(this::updateStatusBarOverlay);
    }

    // ---------- 状态栏双击热区 ----------

    private SharedPreferences prefs() {
        return getSharedPreferences("circle_search", Context.MODE_PRIVATE);
    }

    private int statusBarHeightPx() {
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int h = resId > 0 ? getResources().getDimensionPixelSize(resId) : 0;
        int minH = Ui.dp(this, 26);
        int maxH = Ui.dp(this, 56);
        if (h < minH) h = Ui.dp(this, 32);
        if (h > maxH) h = maxH;
        return h;
    }

    private void removeStatusBarOverlay() {
        if (statusBarView != null && wm != null) {
            try { wm.removeView(statusBarView); } catch (Exception ignored) {}
        }
        statusBarView = null;
        statusBarLp = null;
    }

    private void updateStatusBarOverlay() {
        if (wm == null) return;
        boolean enabled = prefs().getBoolean(PREF_SB_ENABLE, true);
        if (!enabled || temporarilyHidden) {
            removeStatusBarOverlay();
            return;
        }
        String zone = prefs().getString(PREF_SB_ZONE, ZONE_FULL);
        boolean preview = prefs().getBoolean(PREF_SB_PREVIEW, false);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int barH = statusBarHeightPx();

        int widthPct = Math.max(15, Math.min(45, prefs().getInt(PREF_SB_WIDTH_PCT, 28)));
        int width;
        int gravity = Gravity.TOP | Gravity.LEFT;
        if (ZONE_RIGHT.equals(zone)) {
            width = Math.round(screenW * (widthPct / 100f));
            gravity = Gravity.TOP | Gravity.RIGHT;
        } else if (ZONE_LEFT.equals(zone)) {
            width = Math.round(screenW * (widthPct / 100f));
            gravity = Gravity.TOP | Gravity.LEFT;
        } else {
            width = WindowManager.LayoutParams.MATCH_PARENT;
        }

        if (statusBarView == null) {
            statusBarView = new View(this);
            statusBarView.setOnTouchListener(this::onStatusBarTouch);
            statusBarLp = new WindowManager.LayoutParams(
                    width, barH,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            if (Build.VERSION.SDK_INT >= 28) {
                statusBarLp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            statusBarLp.gravity = gravity;
            statusBarLp.x = 0;
            statusBarLp.y = 0;
            statusBarView.setBackgroundColor(preview ? Color.argb(95, 66, 133, 244) : Color.TRANSPARENT);
            try {
                wm.addView(statusBarView, statusBarLp);
            } catch (Exception ignored) {
                statusBarView = null;
                statusBarLp = null;
            }
        } else {
            statusBarLp.width = width;
            statusBarLp.height = barH;
            statusBarLp.gravity = gravity;
            statusBarView.setBackgroundColor(preview ? Color.argb(95, 66, 133, 244) : Color.TRANSPARENT);
            try {
                wm.updateViewLayout(statusBarView, statusBarLp);
            } catch (Exception ignored) {
                // 窗口已不在了（系统回收等）：清掉旧引用，
                // 下次刷新重新 addView，不然热区永远回不来
                statusBarView = null;
                statusBarLp = null;
                main.post(this::updateStatusBarOverlay);
            }
        }
    }

    private boolean onStatusBarTouch(View v, MotionEvent e) {
        int slop = Ui.dp(this, 12);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                downMoved = false;
                shadeTriggered = false;
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - downX;
                float dy = e.getRawY() - downY;
                if (Math.hypot(dx, dy) > slop) downMoved = true;
                // 向下滑：模拟系统下拉通知栏（右侧 40% 下滑开快捷设置）
                if (!shadeTriggered && dy > Ui.dp(this, 16) && Math.abs(dy) > Math.abs(dx)) {
                    shadeTriggered = true;
                    lastTapAt = 0;
                    int screenW = getResources().getDisplayMetrics().widthPixels;
                    boolean rightSide = downX > screenW * 0.6f;
                    // 临时放开热区，避免遮挡刚拉下来的通知栏顶边
                    temporarilyHidden = true;
                    removeStatusBarOverlay();
                    main.removeCallbacks(restoreSb);
                    main.postDelayed(restoreSb, 900);
                    try {
                        performGlobalAction(rightSide
                                ? GLOBAL_ACTION_QUICK_SETTINGS
                                : GLOBAL_ACTION_NOTIFICATIONS);
                    } catch (Exception ignored) {
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                if (shadeTriggered || downMoved) {
                    lastTapAt = 0;
                    return true;
                }
                long now = System.currentTimeMillis();
                if (now - lastTapAt > 0 && now - lastTapAt <= 340) {
                    lastTapAt = 0;
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    triggerCircleSearch();
                } else {
                    lastTapAt = now;
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return false;
        }
    }

    private void triggerCircleSearch() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "先给圈搜开启悬浮窗权限", Toast.LENGTH_SHORT).show();
            return;
        }
        BarService.hideTemporarily(3500);
        // 截屏前先隐藏热区（尤其开了热区预览高亮时，避免拍进截图）
        temporarilyHidden = true;
        removeStatusBarOverlay();
        main.removeCallbacks(restoreSb);
        main.postDelayed(restoreSb, 1200);
        Intent circle = new Intent(this, CircleService.class);
        circle.putExtra("delay_ms", 100L);
        try {
            startService(circle);
        } catch (Exception e) {
            Toast.makeText(this, "唤起圈选失败，请打开圈搜重试", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- 键盘显隐检测 ----------

    boolean isImeVisibleNow() {
        return computeImeVisible();
    }

    private void checkIme(boolean forceNotify) {
        boolean visible = computeImeVisible();
        if (forceNotify || visible != lastImeVisible) {
            lastImeVisible = visible;
            ImeListener listener = imeListener;
            if (listener != null) listener.onImeVisible(visible);
        }
    }

    private boolean computeImeVisible() {
        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (Exception e) {
            return false;
        }
        if (windows == null) return false;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int minH = Ui.dp(this, 48);
        boolean found = false;
        Rect bounds = new Rect();
        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            try {
                if (window.getType()
                        == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    window.getBoundsInScreen(bounds);
                    if (bounds.height() >= minH
                            && bounds.top < screenH - Ui.dp(this, 40)
                            && bounds.bottom > 0) {
                        found = true;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try { window.recycle(); } catch (Exception ignored) {}
            }
        }
        return found;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        main.removeCallbacks(restoreSb);
        removeStatusBarOverlay();
        if (instance == this) instance = null;
        notifyImeGone();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(restoreSb);
        removeStatusBarOverlay();
        if (instance == this) instance = null;
        notifyImeGone();
        super.onDestroy();
    }

    private void notifyImeGone() {
        lastImeVisible = false;
        ImeListener listener = imeListener;
        if (listener != null) listener.onImeVisible(false);
    }
}
