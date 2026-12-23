package com.xlm.circlesearch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * 右下角长条（v1.8 按用户截图红线移到右下角底部）：
 * 横向贴屏幕右下角，可见长条 84×4dp，触摸区高 18dp、
 * 宽占屏 16%~45%（默认 26%），距右/距底 0~20dp（距底默认
 * 2dp 贴最底），设置页滑杆实时生效。
 * - 长按约 0.32 秒不动才触发圈选；轻点不触发；手指一动超过
 *   约 12dp 立刻取消长按，边缘返回手势不被误触发。
 * - 键盘（输入法）彻底不被带起：窗口用 TOP|END
 *   固定坐标（y 按真实屏高算死贴底，不用 BOTTOM 重力），
 *   SOFT_INPUT_ADJUST_NOTHING，键盘弹出系统没有理由挪它；
 *   同时键盘一出就隐藏+不可触摸，收起自动恢复。
 *   旧版底部条被键盘带上来：BOTTOM 重力 + 三星对悬浮窗套
 *   键盘边距，ADJUST_NOTHING 挡不住；改固定坐标从根上断掉。
 *   键盘检测三路并行、任一路报“在”就藏：
 *   ① WindowInsets（系统边距）IME 监听，API 30+；
 *   ② 无障碍看“输入法窗口在不在”（只看窗口类型和位置，
 *      不读屏幕内容），事件通知；
 *   ③ 每 1 秒主动问一次无障碍（事件偶尔漏发时的兜底，
 *      只查窗口清单，开销很小）。
 *   三路都经 setImeSource 去重，恢复显示延迟 250ms 防抖。
 */
public class BarService extends Service {
    static volatile boolean running;
    private static volatile BarService instance;

    private WindowManager wm;
    private View bar;
    private WindowManager.LayoutParams barLp;
    private View pill;
    private final Handler main = new Handler(Looper.getMainLooper());

    // ---- 长条显隐统一状态（applyBarVisibility 是唯一出口）----
    private boolean imeFromInsets;   // 路①：WindowInsets 报键盘在
    private boolean imeFromA11y;     // 路②：无障碍报键盘窗口在
    private boolean a11yEverTrue;    // 路②曾经报过“在”（证明这路通）
    private boolean imeVisible;      // 两路合并后的键盘状态
    private boolean captureHidden;   // fire() 截屏前临时藏长条
    private Runnable pendingShow;    // 键盘收起后延迟恢复（防抖）
    private A11yService.ImeListener imeListener;

    // ---- 长按触发状态 ----
    private float downX;
    private float downY;
    private boolean fired;
    private final Runnable longPressRunnable = this::fire;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "先给圈搜悬浮窗权限", Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        try {
            startForeground(1, notification());
        } catch (Exception e) {
            // 前台服务被系统拦（后台启动限制等）时不崩，停掉等手动开
            running = false;
            if (instance == this) instance = null;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (bar == null) showBar();
        else applyBarLayout(); // 设置页调位置/宽度后实时生效
        running = true;
        // 记住用户开着长条，重启后由 BootReceiver 恢复
        getSharedPreferences("circle_search", MODE_PRIVATE)
                .edit().putBoolean("bar_on", true).apply();
        return START_STICKY;
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel("bar") == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    "bar", "圈搜长条", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "bar")
                .setContentTitle("圈搜长条运行中")
                .setContentText("长按右下角长条圈选搜索/翻译")
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void showBar() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            running = false;
            stopSelf();
            return;
        }
        FrameLayout touch = new FrameLayout(this);
        pill = new View(this);
        pill.setBackground(Ui.round(Color.argb(200, 40, 55, 70), 3, this));
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 84), Ui.dp(this, 4));
        pillLp.gravity = Gravity.CENTER;
        touch.addView(pill, pillLp);

        // 右下角长条：触摸区高 18dp 贴底、宽占屏 widthPct()。
        // 重力 TOP|END + 固定 y（按真实屏高算死贴底）：不用
        // BOTTOM 重力，键盘弹出时系统套边距也带不起来。
        barLp = new WindowManager.LayoutParams(
                barWidthPx(), Ui.dp(this, 18),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        barLp.gravity = Gravity.TOP | Gravity.END;
        barLp.x = Ui.dp(this, rightDp());
        barLp.y = barTopPx();
        // 键盘弹出时不许系统把长条窗口往上顶/缩放，位置固定贴底；
        // 藏显由下面的键盘检测管
        barLp.softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;

        touch.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_OUTSIDE:
                    main.removeCallbacks(longPressRunnable);
                    pillFeedback(false);
                    return true;
                case MotionEvent.ACTION_DOWN:
                    // 藏着的时候不许触发（正常情况下藏时窗口
                    // 已设不可触摸，根本收不到这里，双保险）
                    if (imeVisible || captureHidden) return false;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    fired = false;
                    pillFeedback(true); // 按住立刻变粗变亮，知道按对了
                    main.postDelayed(longPressRunnable, 320);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    // 一动就取消长按：底部上滑/切应用归系统手势，
                    // 长条不抢、不误触发
                    if (Math.hypot(e.getRawX() - downX, e.getRawY() - downY)
                            > Ui.dp(BarService.this, 12)) {
                        main.removeCallbacks(longPressRunnable);
                        pillFeedback(false);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    main.removeCallbacks(longPressRunnable);
                    pillFeedback(false);
                    return true;
                default:
                    return true;
            }
        });

        // 路①：WindowInsets（系统边距）键盘监听，API 30+ 才有
        // Type.ime()，minSdk 28 要守卫。悬浮窗不一定收到，
        // 收不到就靠路②无障碍；收到了多一层保险。
        if (Build.VERSION.SDK_INT >= 30) {
            touch.setOnApplyWindowInsetsListener((v, insets) -> {
                boolean vis = insets.isVisible(WindowInsets.Type.ime())
                        || insets.getInsets(WindowInsets.Type.ime()).bottom
                                > Ui.dp(this, 48);
                setImeSource(false, vis);
                return insets; // 不消费，不影响长条布局
            });
        }

        // 路②：无障碍报键盘窗口在不在。先查一次当前状态，
        // 免得长条正好在键盘开着时启动、盖到空格键上。
        imeListener = visible -> main.post(() -> setImeSource(true, visible));
        A11yService.setImeListener(imeListener);
        A11yService svc = A11yService.instance;
        if (svc != null) imeFromA11y = svc.isImeVisibleNow();
        imeVisible = imeFromA11y || imeFromInsets;

        bar = touch;
        try {
            wm.addView(touch, barLp);
        } catch (Exception e) {
            // 悬浮窗权限刚被收回等：不崩、不留半成品状态
            bar = null;
            running = false;
            stopSelf();
            return;
        }
        applyBarVisibility();
        if (Build.VERSION.SDK_INT >= 30) touch.requestApplyInsets();
        // 路③：主动轮询兜底，事件漏发也不会被键盘带上来还露着
        main.removeCallbacks(imePoll);
        main.postDelayed(imePoll, 1000);
    }

    private final Runnable imePoll = new Runnable() {
        @Override public void run() {
            if (bar == null) return;
            A11yService svc = A11yService.instance;
            if (svc != null) setImeSource(true, svc.isImeVisibleNow());
            main.postDelayed(this, 500);
        }
    };

    /**
     * 两路键盘检测的唯一入口：去重 + 防抖。
     * 键盘出现立刻藏（不等）；键盘消失延迟 250ms 再恢复，
     * 期间任一路又报“在”就取消恢复，避免闪烁。
     */
    private void setImeSource(boolean fromA11y, boolean visible) {
        if (fromA11y) {
            imeFromA11y = visible;
            if (visible) {
                a11yEverTrue = true;
            } else if (a11yEverTrue) {
                // 无障碍亲眼看到键盘窗口离开 = 键盘确实收了；
                // 路①若还报“在”多半是残留状态，清掉，
                // 免得长条被一路卡住永远不回来。
                // （路②从没报过“在”时不清：那可能是无障碍
                // 没生效，此时路①是唯一依据。）
                imeFromInsets = false;
            }
        } else {
            imeFromInsets = visible;
        }
        boolean now = imeFromA11y || imeFromInsets;
        if (now) {
            cancelPendingShow();
            if (!imeVisible) {
                imeVisible = true;
                // 藏起来的同时取消已排队的长按，防误触发
                main.removeCallbacks(longPressRunnable);
                applyBarVisibility();
            }
        } else if (imeVisible && pendingShow == null) {
            pendingShow = () -> {
                pendingShow = null;
                if (!imeFromA11y && !imeFromInsets) {
                    imeVisible = false;
                    applyBarVisibility();
                }
            };
            main.postDelayed(pendingShow, 250);
        }
    }

    private void cancelPendingShow() {
        if (pendingShow != null) {
            main.removeCallbacks(pendingShow);
            pendingShow = null;
        }
    }

    /**
     * 长条显隐的唯一出口：键盘在、或截屏临时隐藏，任一成立就藏。
     * 藏时同时给窗口加 FLAG_NOT_TOUCHABLE（不可触摸），触摸直接
     * 穿过去落到键盘空格键上，不光是看不见；只设 INVISIBLE 的话
     * 窗口还占着那块触摸区，会挡空格键。
     * fire() 的定时恢复也走这里，键盘还开着时不会被误显示。
     */
    private void applyBarVisibility() {
        if (bar == null || barLp == null || wm == null) return;
        boolean show = !imeVisible && !captureHidden;
        bar.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        int newFlags = show
                ? barLp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : barLp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (newFlags != barLp.flags) {
            barLp.flags = newFlags;
            try { wm.updateViewLayout(bar, barLp); } catch (Exception ignored) {}
        }
    }

    private final Runnable captureRestore = () -> {
        captureHidden = false;
        // 键盘若在这期间弹出，applyBarVisibility 会继续藏着，
        // 不会被这个定时恢复误显示到键盘上
        applyBarVisibility();
    };

    /** 截屏前临时藏长条（长按触发和设置页测试/自由截图都走这里，
     *  免得把长条拍进整屏图）。截图拿到后 CircleService 调
     *  onCaptureDone 立刻恢复；这里的定时只是兜底上限。 */
    static void hideTemporarily(long ms) {
        BarService svc = instance;
        if (svc == null) return;
        svc.main.post(() -> {
            svc.captureHidden = true;
            svc.applyBarVisibility();
            svc.main.removeCallbacks(svc.captureRestore);
            svc.main.postDelayed(svc.captureRestore, ms);
        });
    }

    static void onCaptureDone() {
        BarService svc = instance;
        if (svc == null) return;
        svc.main.post(() -> {
            svc.main.removeCallbacks(svc.captureRestore);
            svc.captureRestore.run();
        });
    }

    private void pillFeedback(boolean pressed) {
        if (pill == null) return;
        pill.setScaleX(pressed ? 1.18f : 1f);
        pill.setScaleY(pressed ? 2.0f : 1f);
        pill.setBackground(Ui.round(pressed
                ? Color.argb(235, 27, 127, 212)
                : Color.argb(200, 40, 55, 70), 3, this));
    }

    private void fire() {
        if (fired || imeVisible || captureHidden) return;
        fired = true;
        vibrate();
        // 先藏长条再截屏，免得截进长条；兜底 3 秒覆盖截屏限流重试
        hideTemporarily(3000);
        main.postDelayed(() -> {
            try {
                startService(new Intent(BarService.this, CircleService.class));
            } catch (Exception e) {
                Toast.makeText(BarService.this, "唤起圈选失败，请打开圈搜重试",
                        Toast.LENGTH_SHORT).show();
            }
        }, 80);
    }

    private int rightDp() {
        int v = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getInt("bar_right_dp", 4);
        return Math.max(0, Math.min(20, v));
    }

    private int bottomDp() {
        int v = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getInt("bar_bottom_dp", 2);
        return Math.max(0, Math.min(20, v));
    }

    private int widthPct() {
        android.content.SharedPreferences sp =
                getSharedPreferences("circle_search", MODE_PRIVATE);
        // 旧版竖条的高度百分比迁过来当长度，用户调过的值不丢
        int v = sp.getInt("bar_width_pct",
                sp.getInt("bar_height_pct", 26));
        return Math.max(16, Math.min(45, v));
    }

    /** 真实屏幕尺寸（含手势条区）：贴最底不能用扣掉导航栏的高度。 */
    private android.graphics.Point screenSize() {
        if (Build.VERSION.SDK_INT >= 30 && wm != null) {
            try {
                android.graphics.Rect b =
                        wm.getCurrentWindowMetrics().getBounds();
                if (b.width() > 0 && b.height() > 0) {
                    return new android.graphics.Point(b.width(), b.height());
                }
            } catch (Exception ignored) {
            }
        }
        android.util.DisplayMetrics dm =
                getResources().getDisplayMetrics();
        return new android.graphics.Point(dm.widthPixels, dm.heightPixels);
    }

    private int barWidthPx() {
        return Math.round(screenSize().x * widthPct() / 100f);
    }

    /** 固定顶坐标：贴右下角底部算死，键盘/边距变化带不起来。 */
    private int barTopPx() {
        return Math.max(0, screenSize().y
                - Ui.dp(this, 18) - Ui.dp(this, bottomDp()));
    }

    private void applyBarLayout() {
        if (bar == null || wm == null || barLp == null) return;
        barLp.width = barWidthPx();
        barLp.height = Ui.dp(this, 18);
        barLp.x = Ui.dp(this, rightDp());
        barLp.y = barTopPx();
        try { wm.updateViewLayout(bar, barLp); } catch (Exception ignored) {}
        // 调位置时若键盘正开着，长条保持藏着，不被这次刷新带出来
        applyBarVisibility();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        applyBarLayout(); // 横竖屏切换后按新屏幕尺寸重算固定坐标
    }

    private void vibrate() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) {
                if (Build.VERSION.SDK_INT >= 26) {
                    v.vibrate(VibrationEffect.createOneShot(30,
                            VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    v.vibrate(30);
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (instance == this) instance = null;
        main.removeCallbacks(captureRestore);
        main.removeCallbacks(imePoll);
        cancelPendingShow();
        main.removeCallbacks(longPressRunnable);
        if (imeListener != null) {
            A11yService.clearImeListener(imeListener);
            imeListener = null;
        }
        if (bar != null && wm != null) {
            try { wm.removeView(bar); } catch (Exception ignored) {}
            bar = null;
        }
        super.onDestroy();
    }
}
