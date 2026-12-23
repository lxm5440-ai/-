package com.xlm.circlesearch;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * 两件事，都不读屏幕内容：
 * 1. 截屏（canTakeScreenshot），长按长条时截一张。
 * 2. 看键盘（输入法）窗口在不在，通知长条藏/显（v1.3）。
 *    只看窗口的类型和位置（是不是输入法窗口、多大、在不在屏上），
 *    不取节点、不读文字；配置里没有 canRetrieveWindowContent
 *    （读取窗口内容），系统也不会给内容。
 * 为第 2 件，accessibility_service.xml 里加了
 * typeWindowsChanged（窗口增减事件）和
 * flagRetrieveInteractiveWindows（允许列出窗口清单）——
 * 这是列窗口清单的最小开关，不等于能读屏幕内容。
 */
public class A11yService extends AccessibilityService {
    static volatile A11yService instance;

    /** 键盘显隐回调，长条服务注册。 */
    interface ImeListener {
        void onImeVisible(boolean visible);
    }

    private static volatile ImeListener imeListener;
    private boolean lastImeVisible;

    static void setImeListener(ImeListener listener) {
        imeListener = listener;
        A11yService svc = instance;
        if (svc != null && listener != null) {
            // 注册时立刻报一次当前状态，免得错过已弹出的键盘
            svc.checkIme(true);
        }
    }

    static void clearImeListener(ImeListener listener) {
        if (imeListener == listener) imeListener = null;
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        // 双保险：XML 已声明窗口事件和列窗口清单，这里再补一次，
        // 免得旧版配置缓存导致键盘检测不生效。只加这两项，
        // 不动截屏能力，不开读内容。
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOWS_CHANGED;
                info.flags |= AccessibilityServiceInfo
                        .FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                setServiceInfo(info);
            }
        } catch (Exception ignored) {
        }
        checkIme(true);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            checkIme(false);
        }
    }

    /** 现在键盘窗口在不在屏上（长条启动时查一次用）。 */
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

    /**
     * 扫窗口清单，找输入法窗口：类型是 TYPE_INPUT_METHOD、
     * 高度至少约 48dp、且还在屏幕范围内，就算键盘开着。
     * 键盘收起后该窗口通常被移除，或滑到屏幕外（top 超过屏高），
     * 两种都判为不在。悬浮键盘也在屏上，同样藏长条。
     */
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
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        notifyImeGone();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        notifyImeGone();
        super.onDestroy();
    }

    /** 无障碍被关掉时报“键盘不在”，免得长条被这一路永久藏住。 */
    private void notifyImeGone() {
        lastImeVisible = false;
        ImeListener listener = imeListener;
        if (listener != null) listener.onImeVisible(false);
    }
}
