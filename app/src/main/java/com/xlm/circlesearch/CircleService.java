package com.xlm.circlesearch;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.accessibilityservice.AccessibilityService;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 截屏 → 圈选层 → 底部结果卡（搜索 Lens / 翻译 / 全屏翻译）。 */
public class CircleService extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private FrameLayout root;
    private DrawView drawView;
    private View dimView; // 圈选暗色遮罩，全屏翻译时藏掉只留内容
    private LinearLayout card;
    private FrameLayout cardContent;
    private Button tabSearch;
    private Button tabTranslate;
    private Button tabShot;
    private TextView topHint;
    private Button topShotBtn;
    private LinearLayout topBar;
    private LinearLayout adjustBar;
    private TextView adjustStatus;
    private Button adjustSaveBtn;
    private FrameLayout.LayoutParams cardParams;
    private RectF lastRect; // 最近圈选/调节的方框（圈选层坐标），截图可再调节
    private boolean screenshotMode;
    private boolean shotSaved;
    private String shotSavedName;
    private WebView webView;
    private TextView searchStatus;
    private TextView searchEngine; // 当前引擎明示：谷歌 Lens / 必应识图 / Yandex / TinEye
    private LinearLayout searchEngineBar;
    private Button[] searchEngineChips;
    private Button desktopToggleBtn;
    private boolean desktopMode;
    private boolean uploadConfirmedForCrop;
    private LinearLayout smartScanStrip;
    private static final String[] SEARCH_MODES = {
            Net.SEARCH_AUTO, Net.SEARCH_LENS, Net.SEARCH_BING,
            Net.SEARCH_YANDEX, Net.SEARCH_TINEYE};
    private static final String[] SEARCH_LABELS = {
            "自动", "Lens", "必应", "Yandex", "TinEye"};
    private LinearLayout searchActions;
    private TextView translateText;
    private TextView translateEngine; // 当前翻译引擎明示
    private Boolean cardAtTopOverride; // 用户点换边后自由上下，null=自动避让
    private Button cardExpandBtn; // 展开/还原：卡片一键全屏或回原高
    private float cardHeightFrac; // 用户拖定的卡高占屏比，0=自动避让；存 prefs 记住
    private boolean cardFullscreen; // 卡片全屏展开中（与全屏翻译无关）
    private float cardFracBeforeFull; // 进全屏前的高度比，还原用
    private boolean cardTopBeforeFull; // 进全屏前卡在顶部还是底部，收起时回原边
    private float cardFracBeforeCollapse; // 收起到小卡前的正常高度比，再展开还原
    private View cardGrabber; // 顶部拖拽条（其下整条头部都可上下滑动展开/收起）
    private ValueAnimator cardAnim; // 卡片展开/收起高度动画
    private int cardAnimGen; // 动画代次：手势打断时旧动画收尾作废，不跳高
    // 头部上下滑动手势状态（内容区不拦截，网页/译文滚动不受影响）
    private boolean swipeTracking;
    private boolean swipeActive;
    private float swipeDownX;
    private float swipeDownY;
    private int swipeStartH;
    private boolean swipeStartTop;
    private boolean swipeWasFullscreen;
    private VelocityTracker swipeTracker;
    // 共用线程池：旧版每次搜索/翻译/截屏新建单线程池从不关，线程越攒越多
    private static final ExecutorService IO = Executors.newCachedThreadPool();
    private LinearLayout translateActions;
    private Button[] engineBtns; // 翻译引擎手动切换：自动/智谱/有道/必应/MyMemory/谷歌/Lens
    private LinearLayout engineRow; // 引擎按钮两排：自动模式默认藏起，内容区更大
    private Button engineToggleBtn; // 「换引擎/收起」小钮，点开才出引擎按钮
    private boolean engineExpanded; // 引擎按钮是否展开（手动模式默认展开）
    private Button fullEngineBtn; // 整屏底栏换引擎（循环切换）
    private static final String[] ENGINE_MODES = {
            Net.MODE_AUTO, Net.MODE_ZHIPU, Net.MODE_YOUDAO, Net.MODE_BING,
            Net.MODE_MYMEMORY, Net.MODE_GOOGLE, Net.MODE_LENS};
    private static final String[] ENGINE_LABELS = {
            "自动", "智谱", "有道", "必应", "MyMemory", "谷歌", "Lens"};

    private Bitmap shot;
    private Bitmap crop;
    private String lensUrl;
    private String ocrText;
    private String translated;
    private boolean searchStarted;
    private boolean translateStarted;
    private int tab; // 0 搜索 1 翻译 2 截图
    private boolean captureScheduled;
    private boolean destroyed;
    private boolean captureRetried;
    private int cropGen; // 每次新圈选递增，旧裁剪的异步回调作废
    private FrameLayout fullPanel;
    private FullView fullView;
    private TextView fullStatus;
    private TextView fullEngineBadge; // 全屏小字引擎角标：只报实际所用引擎，不占卡片
    private Button fullToggle;
    private Button fullRetry;
    private final List<FullItem> fullItems = new ArrayList<>();
    private boolean fullShowingTranslated = true;
    private boolean fullStarted;
    private EdgeGlowView edgeGlowView;
    private boolean scrollFollowOn;
    private Button fullScrollBtn;
    private final TranslationCache fullLineCache = new TranslationCache();
    private WindowManager.LayoutParams rootParams;
    private LinearLayout scrollMiniBar;
    private android.widget.EditText aiInput;
    private final Runnable scrollRetranslateTask = this::reCaptureForFullTranslate;
    private final A11yService.ScrollListener fullScrollListener = () -> {
        if (destroyed || !scrollFollowOn || fullPanel == null
                || fullPanel.getVisibility() != View.VISIBLE) return;
        main.removeCallbacks(scrollRetranslateTask);
        main.postDelayed(scrollRetranslateTask, 900);
    };
    // 全屏翻译代次：返回/重圈/重进全屏递增，旧一轮的 OCR/
    // 翻译回调作废，不往新一轮 fullItems 里重复塞行
    private int fullGen;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (root != null || captureScheduled) return START_NOT_STICKY;
        if (!Settings.canDrawOverlays(this)) {
            toastLong("先给圈搜悬浮窗权限");
            stopSelf();
            return START_NOT_STICKY;
        }
        screenshotMode = intent != null
                && "screenshot".equals(intent.getStringExtra("mode"));
        String imagePath = intent != null ? intent.getStringExtra("image_path") : null;
        if (imagePath != null && !imagePath.isEmpty()) {
            captureScheduled = true;
            IO.execute(() -> {
                Bitmap b = null;
                try {
                    b = BitmapFactory.decodeFile(imagePath);
                } catch (Throwable ignored) {
                    // 大图内存不足等：走读取失败兜底，不崩进程
                }
                try { new java.io.File(imagePath).delete(); } catch (Exception ignored) {}
                Bitmap decoded = b;
                main.post(() -> {
                    captureScheduled = false;
                    if (destroyed) {
                        if (decoded != null) decoded.recycle();
                        return;
                    }
                    if (decoded == null) {
                        toastLong("读取拍照图片失败");
                        stopSelf();
                        return;
                    }
                    shot = decoded;
                    showLayer();
                });
            });
            return START_NOT_STICKY;
        }
        // delay_ms：测试按钮先启动本服务再回桌面，延迟截屏截到桌面
        long delay = intent != null ? intent.getLongExtra("delay_ms", 60) : 60;
        captureScheduled = true;
        main.postDelayed(this::capture, Math.max(60, Math.min(delay, 5000)));
        return START_NOT_STICKY;
    }

    // ---------- 截屏 ----------
    private void capture() {
        if (destroyed) return;
        A11yService svc = A11yService.instance;
        if (svc != null && Build.VERSION.SDK_INT >= 30) {
            try {
            svc.takeScreenshot(0, getMainExecutor(),
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(AccessibilityService.ScreenshotResult result) {
                            if (result == null || result.getHardwareBuffer() == null) {
                                if (!destroyed) captureBySu();
                                return;
                            }
                            if (destroyed) {
                                try { result.getHardwareBuffer().close(); }
                                catch (Exception ignored) {}
                                return;
                            }
                            Bitmap bmp = null;
                            try {
                                Bitmap hw = Bitmap.wrapHardwareBuffer(
                                        result.getHardwareBuffer(), result.getColorSpace());
                                if (hw != null) bmp = hw.copy(Bitmap.Config.ARGB_8888, false);
                            } catch (Exception ignored) {
                            }
                            try { result.getHardwareBuffer().close(); } catch (Exception ignored) {}
                            if (bmp != null) {
                                shot = bmp;
                                showLayer();
                            } else {
                                captureBySu();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            if (destroyed) return;
                            // 系统截屏限流（约 1 秒一次）：等一下重试无障碍，
                            // 不要直接走 root 弹窗让用户白折腾
                            if (errorCode == AccessibilityService
                                    .ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                                    && !captureRetried && !destroyed) {
                                captureRetried = true;
                                main.postDelayed(CircleService.this::capture, 1100);
                            } else {
                                captureBySu();
                            }
                        }
                    });
            } catch (Exception e) {
                captureBySu();
            }
        } else {
            captureBySu();
        }
    }

    private void captureBySu() {
        IO.execute(() -> {
            Bitmap bmp = null;
            Process p = null;
            try {
                p = Runtime.getRuntime().exec(
                        new String[]{"su", "-c", "screencap -p"});
                // 读流放子线程+8秒超时杀进程：su 弹窗没人点/卡住时
                // 旧版永久阻塞，captureScheduled 不清，之后长按再也
                // 触发不了（服务成僵尸），只能杀进程
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                Process proc = p;
                Thread reader = new Thread(() -> {
                    try (InputStream in = proc.getInputStream()) {
                        byte[] buf = new byte[65536];
                        int n;
                        // 上限 64MB：异常输出把内存吃光前先停
                        while ((n = in.read(buf)) > 0
                                && bos.size() < 64 * 1024 * 1024) {
                            bos.write(buf, 0, n);
                        }
                    } catch (Exception ignored) {
                    }
                });
                reader.start();
                if (!p.waitFor(8, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
                reader.join(2000);
                byte[] bytes = bos.toByteArray();
                if (bytes.length > 0) {
                    bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                }
            } catch (Throwable ignored) {
                if (p != null) p.destroyForcibly();
            }
            Bitmap result = bmp;
            main.post(() -> {
                captureScheduled = false;
                if (destroyed) {
                    if (result != null) result.recycle();
                    return;
                }
                if (result != null) {
                    shot = result;
                    showLayer();
                } else {
                    BarService.onCaptureDone();
                    toastLong("截屏失败：开无障碍「圈搜截屏」或给 root 后再试");
                    stopSelf();
                }
            });
        });
    }

    // ---------- 圈选层 ----------
    private void showLayer() {
        if (destroyed) return;
        captureScheduled = false;
        if (shot == null || shot.isRecycled()
                || shot.getWidth() <= 0 || shot.getHeight() <= 0) {
            BarService.onCaptureDone();
            toastLong("截屏图已失效，重新触发一次");
            stopSelf();
            return;
        }
        if (root != null) return; // 已在显示，不重复挂层
        // 截图已拿到，长条可以恢复（它在圈选层下面，不挡操作）
        BarService.onCaptureDone();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        root = new FrameLayout(this);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK
                    && event.getAction() == KeyEvent.ACTION_UP) {
                // 返回分层：全屏/结果卡/调节先退回圈选，不直接全关（防误触丢结果）
                if (fullPanel != null && fullPanel.getVisibility() == View.VISIBLE) {
                    fullPanel.setVisibility(View.GONE);
                    fullStarted = false;
                    fullGen++;
                    setCircleChromeVisible(true);
                    drawView.clear();
                    showTop(true);
                } else if (card != null && card.getVisibility() == View.VISIBLE
                        && cardFullscreen) {
                    toggleCardFullscreen(); // 全屏卡先还原，不直接丢结果
                } else if (card != null && card.getVisibility() == View.VISIBLE
                        && lastRect != null) {
                    enterAdjust(new RectF(lastRect)); // 卡片缩回，方框再调节
                } else if (drawView != null && drawView.isAdjusting()) {
                    enterScreenshotMode();
                } else {
                    close();
                }
                return true;
            }
            return false;
        });

        ImageView img = new ImageView(this);
        img.setImageBitmap(shot);
        img.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(img, match());

        dimView = new View(this);
        dimView.setBackgroundColor(Color.argb(70, 10, 25, 45));
        root.addView(dimView, match());

        drawView = new DrawView(this);
        root.addView(drawView, match());

        // 屏幕边缘流光：只画不接触摸，手势照常落到圈选层
        root.addView(new EdgeGlowView(this), match());

        LinearLayout top = new LinearLayout(this);
        topBar = top;
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        top.setBackground(Ui.round(Color.argb(240, 255, 255, 255), 32, this));
        top.setClickable(true);
        topHint = Ui.text(this, screenshotMode
                ? "对角拖选要截的，松手调方框" : "圈选或涂抹", 15, Ui.INK, true);
        topHint.setMaxLines(1);
        topHint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(topHint, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topShotBtn = Ui.button(this, "截图", screenshotMode);
        topShotBtn.setOnClickListener(v -> enterScreenshotMode());
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        shotLp.rightMargin = Ui.dp(this, 8);
        top.addView(topShotBtn, shotLp);
        Button fullBtn = Ui.button(this, "翻译", !screenshotMode);
        fullBtn.setContentDescription("全屏翻译");
        fullBtn.setOnClickListener(v -> startFullTranslate());
        LinearLayout.LayoutParams fullLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        fullLp.rightMargin = Ui.dp(this, 8);
        top.addView(fullBtn, fullLp);
        for (Button b : new Button[]{topShotBtn, fullBtn}) {
            b.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
            b.setMaxLines(1);
        }
        Button cancel = Ui.button(this, "✕", false);
        cancel.setContentDescription("取消");
        cancel.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        cancel.setMaxLines(1);
        cancel.setOnClickListener(v -> close());
        top.addView(cancel);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        // 底部胶囊栏
        topLp.gravity = Gravity.BOTTOM;
        topLp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 48));
        root.addView(top, topLp);

        try {
            buildCard();
            buildAdjustBar();
        } catch (Throwable t) {
            // WebView 被停用/组件缺失等：明说并收尾，不崩
            root = null;
            if (webView != null) {
                try { webView.destroy(); } catch (Throwable ignored) {}
                webView = null;
            }
            BarService.onCaptureDone();
            toastLong("圈选层打开失败（WebView 异常），重启手机再试");
            stopSelf();
            return;
        }

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        // 固定左上坐标铺满整屏：键盘边距挪不动圈选层（同长条修法）
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;
        // 同类问题一并修（v1.3）：键盘还开着时打开圈选层，
        // 不许系统把整屏层顶起/压缩，否则截图和圈选坐标对不齐、
        // 结果卡错位。层本身铺满整屏盖住键盘，不需要跟着键盘动。
        lp.softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        try {
            edgeGlowView = new EdgeGlowView(this);
            root.addView(edgeGlowView, match());
            rootParams = lp;
            wm.addView(root, lp);
            main.post(() -> {
                if (destroyed) return;
                if (root != null) root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (edgeGlowView != null) edgeGlowView.play();
            });
        } catch (Exception e) {
            // 截屏期间悬浮窗权限被收回等：明说，不崩
            root = null;
            rootParams = null;
            toastLong("悬浮窗权限没了，先给圈搜悬浮窗权限再试");
            stopSelf();
            return;
        }
        root.requestFocus();
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
    }

    private void buildCard() {
        card = new CardLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.cardDrawable(this));
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 12));
        card.setVisibility(View.GONE);
        card.setClickable(true);
        // 不再点卡片空白就缩回调节（误触丢结果）；调节走「调节」页签/返回键
        cardHeightFrac = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getFloat("card_h_frac", 0f);
        cardGrabber = buildCardGrabber();
        cardGrabber.setMinimumHeight(Ui.dp(this, 26));
        card.addView(cardGrabber, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 26)));

        // 一排：搜索｜翻译｜重圈｜⋯｜✕；不常用的收进「⋯」下面那排
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        tabSearch = Ui.button(this, "搜索", true);
        tabTranslate = Ui.button(this, "翻译", false);
        tabShot = Ui.button(this, "调节", false);
        tabSearch.setOnClickListener(v -> switchTab(0));
        tabTranslate.setOnClickListener(v -> switchTab(1));
        tabShot.setOnClickListener(v -> { if (lastRect != null) enterAdjust(new RectF(lastRect)); });
        Button again = Ui.button(this, "重圈", false);
        again.setOnClickListener(v -> recircle());
        Button more = Ui.button(this, "⋯", false);
        more.setContentDescription("更多");
        Button closeBtn = Ui.button(this, "✕", false);
        closeBtn.setContentDescription("关闭");
        closeBtn.setOnClickListener(v -> close());
        Button flip = Ui.button(this, "换边", false);
        flip.setOnClickListener(v -> {
            // 卡片自由上下：点换边去另一侧，不挡截取片段自己说了算
            // 全屏时 gravity 恒为 TOP，要按进全屏前的原边算换边
            boolean curTop = cardFullscreen ? cardTopBeforeFull
                    : cardParams != null
                    && cardParams.gravity == Gravity.TOP;
            cardAtTopOverride = !curTop;
            if (cardFullscreen) cardTopBeforeFull = cardAtTopOverride;
            positionCard(tab);
        });
        Button cardFull = Ui.button(this, "全屏翻译", false);
        cardFull.setOnClickListener(v -> startFullTranslate());
        cardExpandBtn = Ui.button(this, "展开", false);
        cardExpandBtn.setOnClickListener(v -> toggleCardFullscreen());

        LinearLayout moreRow = new LinearLayout(this);
        moreRow.setOrientation(LinearLayout.HORIZONTAL);
        moreRow.setVisibility(View.GONE);
        more.setOnClickListener(v -> moreRow.setVisibility(
                moreRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        Button[] mainBtns = {tabSearch, tabTranslate, again, more, closeBtn};
        Button[] moreBtns = {flip, tabShot, cardFull, cardExpandBtn};
        for (Button[] group : new Button[][]{mainBtns, moreBtns}) {
            for (int i = 0; i < group.length; i++) {
                Button btn = group[i];
                btn.setTextSize(13);
                btn.setMinHeight(Ui.dp(this, 40));
                btn.setMinimumHeight(Ui.dp(this, 40));
                btn.setMinimumWidth(0);
                btn.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
                boolean icon = btn == more || btn == closeBtn;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        icon ? Ui.dp(this, 44) : 0, Ui.dp(this, 40), icon ? 0f : 1f);
                if (i > 0) lp.leftMargin = Ui.dp(this, 6);
                (group == mainBtns ? head : moreRow).addView(btn, lp);
            }
        }
        card.addView(head);
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        moreLp.topMargin = Ui.dp(this, 6);
        card.addView(moreRow, moreLp);
        // 当前引擎明示条：只在搜索页显示，谷歌/必应一眼看清，不装
        searchEngine = Ui.text(this, "当前引擎：检测中…", 12.5f, Ui.primary(this), true);
        searchEngine.setBackground(Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.BTN_R, this));
        searchEngine.setPadding(Ui.dp(this, 10), Ui.dp(this, 6),
                Ui.dp(this, 10), Ui.dp(this, 6));
        searchEngine.setMaxLines(1);
        searchEngine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams seLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        seLp.topMargin = Ui.dp(this, 8);
        card.addView(searchEngine, seLp);

        // 多引擎切换 + 桌面版 / 复制链接 / 外部打开 工具条
        searchEngineBar = new LinearLayout(this);
        searchEngineBar.setOrientation(LinearLayout.VERTICAL);
        LinearLayout seChipRow = new LinearLayout(this);
        seChipRow.setOrientation(LinearLayout.HORIZONTAL);
        searchEngineChips = new Button[SEARCH_MODES.length];
        for (int i = 0; i < SEARCH_MODES.length; i++) {
            final String sm = SEARCH_MODES[i];
            Button b = Ui.chipButton(this, SEARCH_LABELS[i], false);
            b.setTextSize(11.5f);
            b.setMinHeight(Ui.dp(this, 32));
            b.setPadding(Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4));
            b.setOnClickListener(v -> {
                getSharedPreferences("circle_search", MODE_PRIVATE)
                        .edit().putString("search_engine", sm).apply();
                uploadConfirmedForCrop = true;
                searchStarted = false;
                refreshSearchEngineChips();
                startSearch();
            });
            searchEngineChips[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, Ui.dp(this, 32), 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 4);
            seChipRow.addView(b, lp);
        }
        searchEngineBar.addView(seChipRow);
        LinearLayout seUtilRow = new LinearLayout(this);
        seUtilRow.setOrientation(LinearLayout.HORIZONTAL);
        Button copyUrlBtn = Ui.chipButton(this, "复制链接", false);
        copyUrlBtn.setTextSize(11.5f);
        copyUrlBtn.setMinHeight(Ui.dp(this, 30));
        copyUrlBtn.setOnClickListener(v -> {
            String cur = webView != null && webView.getUrl() != null
                    ? webView.getUrl() : lensUrl;
            if (cur == null || cur.isEmpty()) { toast("暂无结果链接"); return; }
            ClipboardManager cm2 = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm2 != null) {
                cm2.setPrimaryClip(ClipData.newPlainText("CircleSearch URL", cur));
                toast("已复制链接");
            }
        });
        Button openExtBtn = Ui.chipButton(this, "外部打开", false);
        openExtBtn.setTextSize(11.5f);
        openExtBtn.setMinHeight(Ui.dp(this, 30));
        openExtBtn.setOnClickListener(v -> {
            String cur = webView != null && webView.getUrl() != null
                    ? webView.getUrl() : lensUrl;
            if (cur == null || cur.isEmpty()) { toast("暂无结果链接"); return; }
            try {
                Intent out = new Intent(Intent.ACTION_VIEW, Uri.parse(cur));
                out.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(out);
            } catch (Exception e) { toast("打不开外部浏览器"); }
        });
        desktopMode = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getBoolean("desktop_ua", false);
        desktopToggleBtn = Ui.chipButton(this, desktopMode ? "桌面版 ✓" : "桌面版", desktopMode);
        desktopToggleBtn.setTextSize(11.5f);
        desktopToggleBtn.setMinHeight(Ui.dp(this, 30));
        desktopToggleBtn.setOnClickListener(v -> {
            desktopMode = !desktopMode;
            desktopToggleBtn.setText(desktopMode ? "桌面版 ✓" : "桌面版");
            desktopToggleBtn.setBackground(desktopMode
                    ? Ui.round(Ui.primary(this), Ui.PILL_R, this)
                    : Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.PILL_R, this));
            desktopToggleBtn.setTextColor(desktopMode ? Ui.onPrimary(this) : Ui.ink(this));
            if (webView != null) {
                webView.getSettings().setUserAgentString(desktopMode ? Net.DESK_UA : Net.UA);
                if (webView.getUrl() != null) webView.reload();
            }
        });
        seUtilRow.addView(copyUrlBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 30), 1f));
        LinearLayout.LayoutParams oeLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 30), 1f);
        oeLp.leftMargin = Ui.dp(this, 4);
        seUtilRow.addView(openExtBtn, oeLp);
        LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 30), 1f);
        dtLp.leftMargin = Ui.dp(this, 4);
        seUtilRow.addView(desktopToggleBtn, dtLp);
        Button aiAskBtn = Ui.chipButton(this, "AI 问", false);
        aiAskBtn.setTextSize(11.5f);
        aiAskBtn.setMinHeight(Ui.dp(this, 30));
        aiAskBtn.setOnClickListener(v -> triggerAiExplain());
        LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 30), 1f);
        aiLp.leftMargin = Ui.dp(this, 4);
        seUtilRow.addView(aiAskBtn, aiLp);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        uLp.topMargin = Ui.dp(this, 5);
        searchEngineBar.addView(seUtilRow, uLp);
        LinearLayout.LayoutParams sebLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sebLp.topMargin = Ui.dp(this, 6);
        card.addView(searchEngineBar, sebLp);
        // 引擎按钮默认收起，点「当前引擎」那条展开/收起
        searchEngineBar.setVisibility(View.GONE);
        searchEngine.setCompoundDrawablesWithIntrinsicBounds(
                0, 0, android.R.drawable.arrow_down_float, 0);
        searchEngine.setOnClickListener(v -> {
            boolean show = searchEngineBar.getVisibility() != View.VISIBLE;
            searchEngineBar.setVisibility(show ? View.VISIBLE : View.GONE);
            searchEngine.setCompoundDrawablesWithIntrinsicBounds(0, 0, show
                    ? android.R.drawable.arrow_up_float
                    : android.R.drawable.arrow_down_float, 0);
        });
        refreshSearchEngineChips();

        cardContent = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        contentLp.topMargin = Ui.dp(this, 10);
        card.addView(cardContent, contentLp);

        // 搜索页
        FrameLayout searchPane = new FrameLayout(this);
        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        // 结果页字小：允许双指缩放（不显示缩放按钮），卡片展开+缩放一起看清
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        desktopMode = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getBoolean("desktop_ua", false);
        ws.setUserAgentString(desktopMode ? Net.DESK_UA : Net.UA);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                    android.webkit.WebResourceRequest req) {
                String url = req.getUrl() == null ? "" : req.getUrl().toString();
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    return false;
                }
                // intent://、market:// 等外链交给系统，WebView 里打开只会白屏报错
                try {
                    Intent out = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    out.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(out);
                } catch (Exception e) {
                    toast("这个链接打不开");
                }
                return true;
            }

            @Override
            public void onReceivedError(WebView view,
                    android.webkit.WebResourceRequest req,
                    android.webkit.WebResourceError err) {
                // 主页面加载失败别留白屏：明说+重试/分享兜底
                if (req != null && req.isForMainFrame()) {
                    searchStarted = false;
                    setSearchStatus("结果页加载失败（网络不通或被拦）。"
                            + "点重试，或分享到 Lens 应用。", false);
                    showSearchFallback();
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view,
                    android.webkit.RenderProcessGoneDetail detail) {
                // WebView 渲染进程崩了不连带整个应用崩：明说+重试兜底
                searchStarted = false;
                if (!destroyed) {
                    setSearchStatus("结果页渲染进程崩了。点重试，或分享到 Lens 应用。",
                            false);
                    showSearchFallback();
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 登录/会话 Cookie 立刻落盘：只等系统周期同步的话，
                // 关层后进程被杀，谷歌登录态会丢、又要重登
                CookieManager.getInstance().flush();
                // 谷歌会话对不齐时会出「图片未找到」：明说并给兜底，不装成功
                view.evaluateJavascript(
                        "(function(){return document.body?document.body.innerText.slice(0,2000):''})()",
                        value -> {
                            if (url != null && url.contains("google.")
                                    && value != null && (value.contains("图片未找到")
                                    || value.contains("Image not found")
                                    || value.contains("未与")
                                    && value.contains("关联"))) {
                                searchStarted = false;
                                setSearchStatus("谷歌没认这张图（会话对不齐）。"
                                        + "点重试（谷歌不通会自动切必应），"
                                        + "或分享到 Lens 应用。", false);
                                showSearchFallback();
                            }
                        });
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        searchPane.addView(webView, match());
        LinearLayout searchOverlay = new LinearLayout(this);
        searchOverlay.setOrientation(LinearLayout.VERTICAL);
        searchOverlay.setGravity(Gravity.CENTER);
        searchOverlay.setBackgroundColor(Ui.cardBg(this));
        searchStatus = Ui.text(this, "", 14.5f, Ui.ink(this), false);
        searchStatus.setGravity(Gravity.CENTER);
        searchStatus.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 12));
        searchOverlay.addView(searchStatus);
        searchActions = new LinearLayout(this);
        searchActions.setOrientation(LinearLayout.HORIZONTAL);
        searchActions.setGravity(Gravity.CENTER);
        searchActions.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        searchOverlay.addView(searchActions, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        searchPane.addView(searchOverlay, match());
        searchPane.setTag("search");
        cardContent.addView(searchPane, match());

        // 翻译页
        LinearLayout translatePane = new LinearLayout(this);
        translatePane.setOrientation(LinearLayout.VERTICAL);
        translateEngine = Ui.text(this, "当前翻译：检测中…", 13, Ui.BLUE, true);
        translateEngine.setBackground(Ui.round(Ui.CHIP, Ui.BTN_R, this));
        translateEngine.setPadding(Ui.dp(this, 10), Ui.dp(this, 6),
                Ui.dp(this, 10), Ui.dp(this, 6));
        translateEngine.setMaxLines(2);
        translateEngine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // 引擎明示条 + 「换引擎」小钮同一行，不额外占高
        LinearLayout teRow = new LinearLayout(this);
        teRow.setOrientation(LinearLayout.HORIZONTAL);
        teRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams teLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        teRow.addView(translateEngine, teLp);
        engineToggleBtn = Ui.button(this, "换引擎 ▾", false);
        engineToggleBtn.setTextSize(13);
        engineToggleBtn.setMaxLines(1);
        engineToggleBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 6),
                Ui.dp(this, 10), Ui.dp(this, 6));
        engineToggleBtn.setOnClickListener(v -> {
            engineExpanded = !engineExpanded;
            refreshEngineBtns();
        });
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        etLp.leftMargin = Ui.dp(this, 6);
        teRow.addView(engineToggleBtn, etLp);
        LinearLayout.LayoutParams teRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        teRowLp.bottomMargin = Ui.dp(this, 8);
        translatePane.addView(teRow, teRowLp);
        // 手动切换入口：点哪个走哪个（自动=有道→必应→MyMemory→谷歌→Lens），
        // 选完立刻用新引擎重译当前圈选，不用重新圈
        // 7 个引擎分两排（4+3），一排挤压会把 MyMemory 挤成省略号
        // 自动模式默认藏起这两排（用户：都自动了别留在界面，内容看不全），
        // 点「换引擎」才展开；选回自动自动收起，译文区随之变大。
        engineExpanded = !Net.MODE_AUTO.equals(translateMode());
        engineRow = new LinearLayout(this);
        engineRow.setOrientation(LinearLayout.VERTICAL);
        engineBtns = new Button[ENGINE_MODES.length];
        LinearLayout row = null;
        for (int i = 0; i < ENGINE_MODES.length; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = Ui.dp(this, 6);
                engineRow.addView(row, rlp);
            }
            final String mode = ENGINE_MODES[i];
            Button b = Ui.button(this, ENGINE_LABELS[i], false);
            b.setTextSize(13);
            b.setPadding(Ui.dp(this, 2), Ui.dp(this, 8),
                    Ui.dp(this, 2), Ui.dp(this, 8));
            b.setOnClickListener(v -> selectEngine(mode));
            engineBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 4 > 0) lp.leftMargin = Ui.dp(this, 6);
            row.addView(b, lp);
        }
        LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        erLp.bottomMargin = Ui.dp(this, 8);
        translatePane.addView(engineRow, erLp);
        refreshEngineBtns();
        ScrollView scroll = new ScrollView(this);
        translateText = Ui.text(this, "", 16, Ui.INK, false);
        translateText.setTextIsSelectable(true);
        translateText.setPadding(Ui.dp(this, 4), Ui.dp(this, 4),
                Ui.dp(this, 4), Ui.dp(this, 12));
        scroll.addView(translateText);
        translatePane.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        smartScanStrip = new LinearLayout(this);
        smartScanStrip.setOrientation(LinearLayout.HORIZONTAL);
        smartScanStrip.setVisibility(View.GONE);
        android.widget.HorizontalScrollView smartScroll = new android.widget.HorizontalScrollView(this);
        smartScroll.setHorizontalScrollBarEnabled(false);
        smartScroll.addView(smartScanStrip);
        LinearLayout.LayoutParams smLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        smLp.bottomMargin = Ui.dp(this, 6);
        translatePane.addView(smartScroll, smLp);
        translateActions = new LinearLayout(this);
        translateActions.setOrientation(LinearLayout.HORIZONTAL);
        translatePane.addView(translateActions);

        // AI 自定义追问输入条（复用智谱密钥；未填密钥时降级打开必应搜索）
        LinearLayout aiRow = new LinearLayout(this);
        aiRow.setOrientation(LinearLayout.HORIZONTAL);
        aiRow.setGravity(Gravity.CENTER_VERTICAL);
        aiInput = new android.widget.EditText(this);
        aiInput.setHint("追问 AI（如：总结要点 / 翻成口语）");
        aiInput.setHintTextColor(Ui.muted(this));
        aiInput.setTextColor(Ui.ink(this));
        aiInput.setTextSize(13);
        aiInput.setSingleLine(true);
        aiInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        aiInput.setBackground(Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.7f, Ui.PILL_R, this));
        aiInput.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        aiInput.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                submitAiQuestion();
                return true;
            }
            return false;
        });
        Button aiSendBtn = Ui.chipButton(this, "发送", true);
        aiSendBtn.setTextSize(12);
        aiSendBtn.setMinHeight(Ui.dp(this, 34));
        aiSendBtn.setOnClickListener(v -> submitAiQuestion());
        aiRow.addView(aiInput, new LinearLayout.LayoutParams(
                0, Ui.dp(this, 36), 1f));
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 36));
        asLp.leftMargin = Ui.dp(this, 6);
        aiRow.addView(aiSendBtn, asLp);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = Ui.dp(this, 8);
        translatePane.addView(aiRow, arLp);
        translatePane.setTag("translate");
        cardContent.addView(translatePane, match());

        // 截图不进大卡（v1.7）：点截图页签直接回可调节方框+底部小条，
        // 大卡挡住下半屏、方框没法对着原图调节，用户截图反馈挡住了。

        int screenH = getResources().getDisplayMetrics().heightPixels;
        cardParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.round(screenH * 0.60f));
        cardParams.gravity = Gravity.BOTTOM;
        // 四边留缝不贴手势条，圆角完整露出，少挡一圈
        cardParams.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 16));
        root.addView(card, cardParams);
    }

    /** 全屏翻译只留译文内容：圈选框/手柄与暗色遮罩一并藏，退出恢复。 */
    private void setCircleChromeVisible(boolean show) {
        int v = show ? View.VISIBLE : View.GONE;
        if (drawView != null) drawView.setVisibility(v);
        if (dimView != null) dimView.setVisibility(v);
    }

    private void showTop(boolean show) {
        if (topBar != null) topBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** 退回圈选状态：藏大卡/调节条/全屏，顶部条回来。 */
    private void recircle() {
        cropGen++;
        cancelCardAnim();
        swipeActive = false;
        swipeTracking = false;
        cardFullscreen = false;
        if (card != null) card.setVisibility(View.GONE);
        if (adjustBar != null) adjustBar.setVisibility(View.GONE);
        if (fullPanel != null) fullPanel.setVisibility(View.GONE);
        fullStarted = false;
        fullGen++;
        setCircleChromeVisible(true);
        showTop(true);
        if (topHint != null) topHint.setText(screenshotMode
                ? "对角拖选要截的，松手调方框" : "圈选或涂抹");
        if (drawView != null) drawView.clear();
        crop = null;
        lastRect = null;
        lensUrl = null;
        ocrText = null;
        translated = null;
        uploadConfirmedForCrop = false;
        if (smartScanStrip != null) { smartScanStrip.removeAllViews(); smartScanStrip.setVisibility(View.GONE); }
        searchStarted = false;
        translateStarted = false;
        shotSaved = false;
        shotSavedName = null;
    }

    /** 按方框（圈选层坐标）裁剪；view 尺寸取 drawView 当前尺寸。 */
    private boolean updateCrop(RectF rect) {
        if (rect == null || shot == null || shot.isRecycled()
                || shot.getWidth() <= 0 || shot.getHeight() <= 0
                || drawView == null
                || drawView.getWidth() == 0 || drawView.getHeight() == 0) return false;
        RectF r = new RectF(rect);
        r.sort();
        float sx = (float) shot.getWidth() / drawView.getWidth();
        float sy = (float) shot.getHeight() / drawView.getHeight();
        int x = clamp(Math.round(r.left * sx), 0, shot.getWidth() - 1);
        int y = clamp(Math.round(r.top * sy), 0, shot.getHeight() - 1);
        int w = clamp(Math.round(r.width() * sx), 1, shot.getWidth() - x);
        int h = clamp(Math.round(r.height() * sy), 1, shot.getHeight() - y);
        try {
            crop = Bitmap.createBitmap(shot, x, y, w, h);
        } catch (Throwable t) {
            return false; // 内存不足等：不崩，用户调小方框再试
        }
        if (crop == null) return false;
        lastRect = r;
        return true;
    }

    private void onCircled(RectF rect, int viewW, int viewH) {
        if (!updateCrop(rect)) return;
        // 新圈选必须重置搜索/翻译状态：不重置的话卡外重新圈一张，
        // startSearch/startTranslate 直接返回，显示的是上一张的旧结果
        cropGen++;
        searchStarted = false;
        translateStarted = false;
        lensUrl = null;
        ocrText = null;
        translated = null;
        shotSaved = false;
        shotSavedName = null;
        if (fullPanel != null) fullPanel.setVisibility(View.GONE);
        // v2.1：圈好自动弹出卡片（上次页签，默认翻译），卡片按方框
        // 上下空位自动避让、不挡截取片段，点换边可自由上下；
        // 截图模式进来不弹大卡，只出方框+操作小条
        boolean wasShot = screenshotMode;
        cardAtTopOverride = null;
        enterAdjust(new RectF(rect));
        if (!wasShot) {
            int last = getSharedPreferences("circle_search", MODE_PRIVATE)
                    .getInt("last_tab", 1);
            openCard(last == 0 ? 0 : 1);
        }
    }

    private int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void switchTab(int which) {
        if (which == 2) { // 截图：回方框+底部小条，不弹大卡挡屏
            if (lastRect == null) { toast("先圈一次再截图"); return; }
            enterAdjust(new RectF(lastRect));
            return;
        }
        if (tabSearch == null || tabTranslate == null || tabShot == null
                || cardContent == null) return;
        tab = which;
        getSharedPreferences("circle_search", MODE_PRIVATE)
                .edit().putInt("last_tab", which).apply();
        positionCard(which);
        tabSearch.setBackground(Ui.round(
                which == 0 ? Ui.BLUE : Ui.CHIP, 14, this));
        tabSearch.setTextColor(which == 0 ? Color.WHITE : Ui.BLUE);
        tabTranslate.setBackground(Ui.round(
                which == 1 ? Ui.BLUE : Ui.CHIP, 14, this));
        tabTranslate.setTextColor(which == 1 ? Color.WHITE : Ui.BLUE);
        tabShot.setBackground(Ui.round(
                which == 2 ? Ui.BLUE : Ui.CHIP, 14, this));
        tabShot.setTextColor(which == 2 ? Color.WHITE : Ui.BLUE);
        for (int i = 0; i < cardContent.getChildCount(); i++) {
            View child = cardContent.getChildAt(i);
            boolean show = (which == 0 && "search".equals(child.getTag()))
                    || (which == 1 && "translate".equals(child.getTag()));
            child.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (searchEngine != null) {
            searchEngine.setVisibility(which == 0 ? View.VISIBLE : View.GONE);
        }
        // 离开搜索页时收起引擎按钮，翻译页不再显示它
        if (which != 0 && searchEngineBar != null) {
            searchEngineBar.setVisibility(View.GONE);
            if (searchEngine != null) searchEngine.setCompoundDrawablesWithIntrinsicBounds(
                    0, 0, android.R.drawable.arrow_down_float, 0);
        }
        if (which == 0) startSearch();
        else startTranslate();
    }

    /** 点操作行搜索/翻译：卡片弹出，方框保持可调状态不清除。 */
    private void openCard(int which) {
        if (adjustBar != null) adjustBar.setVisibility(View.GONE);
        showTop(false);
        if (card != null) card.setVisibility(View.VISIBLE);
        switchTab(which);
    }

    /** 卡片本体：头部（拖拽条以下、内容区以上，含页签/展开按钮行）
     *  上下滑动展开/收起。内容区（网页/译文）不拦截，滚动照常；
     *  头部按钮轻点照常，滑过阈值才接管并取消按钮按下。 */
    private class CardLayout extends LinearLayout {
        CardLayout(Context c) { super(c); }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            return interceptCardSwipe(e);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (swipeActive) return handleCardSwipe(e);
            return super.onTouchEvent(e);
        }
    }

    private boolean interceptCardSwipe(MotionEvent e) {
        if (cardParams == null || cardContent == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float y = e.getY();
                int grabBottom = cardGrabber != null ? cardGrabber.getBottom() : 0;
                // 只认头部：拖拽条归它自己拖改高，内容区归网页/译文滚动
                swipeTracking = y > grabBottom && cardContent.getTop() > 0
                        && y < cardContent.getTop();
                swipeActive = false;
                swipeDownX = e.getX();
                swipeDownY = e.getRawY();
                swipeStartH = cardParams.height;
                swipeWasFullscreen = cardFullscreen;
                swipeStartTop = cardFullscreen ? cardTopBeforeFull
                        : cardParams.gravity == Gravity.TOP;
                if (swipeTracker != null) swipeTracker.recycle();
                swipeTracker = VelocityTracker.obtain();
                swipeTracker.addMovement(e);
                return false; // 先放行按钮，滑过阈值再接管
            }
            case MotionEvent.ACTION_MOVE: {
                if (!swipeTracking) return false;
                if (swipeTracker != null) swipeTracker.addMovement(e);
                float dy = e.getRawY() - swipeDownY;
                float dx = e.getX() - swipeDownX;
                int slop = Math.max(Ui.dp(this, 16),
                        ViewConfiguration.get(this).getScaledTouchSlop());
                if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx) * 1.2f) {
                    swipeActive = true;
                    beginCardGesture();
                    return true; // 子按钮收到取消，不会误点
                }
                return false;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                swipeTracking = false;
                if (swipeTracker != null) {
                    swipeTracker.recycle();
                    swipeTracker = null;
                }
                return false;
            default:
                return false;
        }
    }

    private boolean handleCardSwipe(MotionEvent e) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        if (swipeTracker != null) swipeTracker.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                float dy = e.getRawY() - swipeDownY;
                // 底卡上滑变高、顶卡下滑变高，跟手
                int h = swipeStartH + Math.round(swipeStartTop ? dy : -dy);
                applyCardHeight(h, screenH);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float dy = e.getRawY() - swipeDownY;
                float velY = 0;
                if (swipeTracker != null) {
                    swipeTracker.computeCurrentVelocity(1000);
                    velY = swipeTracker.getYVelocity();
                    swipeTracker.recycle();
                    swipeTracker = null;
                }
                swipeActive = false;
                swipeTracking = false;
                if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    snapBackCard(swipeWasFullscreen, swipeStartH);
                } else {
                    snapCardSwipe(dy, velY, swipeStartH,
                            swipeWasFullscreen, swipeStartTop);
                }
                return true;
            }
            default:
                return true;
        }
    }

    /** 手势接管卡片：停掉展开动画；全屏态先回原边锚定，
     *  收起时底卡往下收、顶卡往上收，不贴着顶部怪缩。 */
    private void beginCardGesture() {
        cancelCardAnim();
        if (cardFullscreen && cardParams != null && card != null) {
            cardFullscreen = false;
            cardParams.gravity = cardTopBeforeFull ? Gravity.TOP : Gravity.BOTTOM;
            cardParams.setMargins(Ui.dp(this, 12),
                    cardTopBeforeFull ? Ui.dp(this, 36) : 0,
                    Ui.dp(this, 12), cardTopBeforeFull ? 0 : Ui.dp(this, 16));
            card.setLayoutParams(cardParams);
            refreshExpandBtn();
        }
    }

    private void cancelCardAnim() {
        cardAnimGen++;
        if (cardAnim != null) {
            cardAnim.cancel();
            cardAnim = null;
        }
    }

    /** 卡高平滑过渡到目标，收尾再 positionCard 精确落位。 */
    private void animateCardHeight(int targetH) {
        if (cardParams == null || card == null) return;
        cancelCardAnim();
        final int gen = cardAnimGen;
        int from = cardParams.height;
        if (Math.abs(targetH - from) < Ui.dp(this, 4)) {
            positionCard(tab);
            return;
        }
        ValueAnimator anim = ValueAnimator.ofInt(from, targetH);
        anim.setDuration(220);
        anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            if (gen != cardAnimGen || cardParams == null || card == null) return;
            cardParams.height = (Integer) a.getAnimatedValue();
            card.setLayoutParams(cardParams);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                if (gen != cardAnimGen) return;
                cardAnim = null;
                positionCard(tab);
            }
        });
        cardAnim = anim;
        anim.start();
    }

    private int compactCardHeight(int screenH) {
        return Math.max(Math.round(screenH * 0.44f), Ui.dp(this, 300));
    }

    /** 正常（非全屏非小卡）高度：拖定过按拖定的，没拖定自动避让保底半屏。 */
    private int normalCardHeight(int screenH, boolean atTop) {
        if (cardHeightFrac > 0.15f) {
            return clamp(Math.round(screenH * cardHeightFrac),
                    Ui.dp(this, 180), screenH - Ui.dp(this, 24));
        }
        float spaceTop = lastRect != null ? lastRect.top - Ui.dp(this, 48) : 0;
        float spaceBottom = lastRect != null
                ? screenH - lastRect.bottom - Ui.dp(this, 28) : screenH;
        float avail = atTop ? spaceTop : spaceBottom;
        float maxPct = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getInt("card_max_h_pct", 78) / 100f;
        float cap = Math.max(0.45f, Math.min(0.95f, maxPct));
        return Math.round(Math.max(screenH * 0.48f,
                Math.min(screenH * cap, avail)));
    }

    private void setCardAnchorMargins(boolean atTop) {
        if (cardParams == null || card == null) return;
        cardParams.gravity = atTop ? Gravity.TOP : Gravity.BOTTOM;
        cardParams.setMargins(Ui.dp(this, 12),
                atTop ? Ui.dp(this, 36) : 0,
                Ui.dp(this, 12), atTop ? 0 : Ui.dp(this, 16));
        card.setLayoutParams(cardParams);
    }

    private void hapticCard() {
        if (card != null) {
            card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /** 展开到全屏：记住原边与原高，下滑/还原回得去。 */
    private void expandCardToFullscreen(boolean atTop, float fracToRestore) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        cardTopBeforeFull = atTop;
        cardFracBeforeFull = fracToRestore;
        cardFullscreen = true;
        if (cardParams != null && card != null) {
            cardParams.gravity = Gravity.TOP;
            cardParams.setMargins(0, Ui.dp(this, 28), 0, 0);
            card.setLayoutParams(cardParams);
        }
        refreshExpandBtn();
        hapticCard();
        animateCardHeight(screenH - Ui.dp(this, 28));
    }

    /** 回到正常高（全屏下滑一档 / 小卡上滑一档）。 */
    private void expandCardToNormal(boolean atTop, float fracToRestore) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        cardFullscreen = false;
        cardHeightFrac = fracToRestore;
        saveCardHeightFrac();
        setCardAnchorMargins(atTop);
        refreshExpandBtn();
        hapticCard();
        animateCardHeight(normalCardHeight(screenH, atTop));
    }

    /** 收起到小卡：记住正常高，再上滑展开还原；小卡高也记住下次。 */
    private void collapseCardToCompact(boolean atTop, float normalFrac) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        cardFullscreen = false;
        if (normalFrac > 0.48f) cardFracBeforeCollapse = normalFrac;
        cardHeightFrac = (float) compactCardHeight(screenH) / screenH;
        saveCardHeightFrac();
        setCardAnchorMargins(atTop);
        refreshExpandBtn();
        hapticCard();
        animateCardHeight(compactCardHeight(screenH));
    }

    /** 小滑动没够展开/收起：弹回手势前状态，不丢高度。 */
    private void snapBackCard(boolean wasFullscreen, int startH) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        if (wasFullscreen) {
            cardFullscreen = true;
            if (cardParams != null && card != null) {
                cardParams.gravity = Gravity.TOP;
                cardParams.setMargins(0, Ui.dp(this, 28), 0, 0);
                card.setLayoutParams(cardParams);
            }
            refreshExpandBtn();
            animateCardHeight(screenH - Ui.dp(this, 28));
        } else {
            animateCardHeight(startH);
        }
    }

    /**
     * 上下滑动松手吸附，一档一档来（跟底部抽屉一个手感）：
     * 底卡上滑展开（小卡→正常→全屏）、下滑收起（全屏→正常→小卡），
     * 顶卡方向相反；滑得远（超三成屏）可跨档。收起到小卡为止，
     * 不直接关掉丢结果，关闭走「关闭」按钮。
     */
    private void snapCardSwipe(float dy, float velY, int startH,
            boolean wasFullscreen, boolean atTop) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        float expandDy = atTop ? dy : -dy;
        float expandVel = atTop ? velY : -velY;
        boolean flingExpand = expandVel > 850f;
        boolean flingCollapse = expandVel < -850f;
        boolean bigExpand = expandDy > screenH * 0.32f;
        boolean bigCollapse = expandDy < -screenH * 0.32f;
        boolean wantExpand = expandDy > Ui.dp(this, 56) || flingExpand;
        boolean wantCollapse = expandDy < -Ui.dp(this, 56) || flingCollapse;
        boolean startCompact = !wasFullscreen
                && startH <= compactCardHeight(screenH) + Ui.dp(this, 24);
        float startFrac = (float) startH / screenH;
        if (wantExpand && !wantCollapse) {
            if (wasFullscreen) {
                snapBackCard(true, startH);
            } else if (startCompact && !bigExpand) {
                float restore = cardFracBeforeCollapse > 0.48f
                        ? cardFracBeforeCollapse : 0f;
                expandCardToNormal(atTop, restore);
            } else if (startCompact) {
                float restore = cardFracBeforeCollapse > 0.48f
                        ? cardFracBeforeCollapse : 0f;
                expandCardToFullscreen(atTop, restore);
            } else {
                expandCardToFullscreen(atTop,
                        cardHeightFrac > 0.15f ? cardHeightFrac : 0f);
            }
        } else if (wantCollapse && !wantExpand) {
            if (wasFullscreen && bigCollapse) {
                collapseCardToCompact(atTop, cardFracBeforeFull);
            } else if (wasFullscreen) {
                expandCardToNormal(atTop, cardFracBeforeFull);
            } else if (startCompact) {
                snapBackCard(false, startH); // 已是小卡，再收不关卡
            } else {
                collapseCardToCompact(atTop, startFrac);
            }
        } else {
            snapBackCard(wasFullscreen, startH);
        }
    }

    /** 卡片拖拽条：顶部小横条，慢拖自由改高并记住（v2.6），
     *  快甩上下一档展开/收起（v2.7），双击全屏/还原。 */
    private View buildCardGrabber() {
        FrameLayout grab = new FrameLayout(this);
        View pill = new View(this);
        pill.setBackground(Ui.round(Color.rgb(190, 212, 232), 999, this));
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 52), Ui.dp(this, 5));
        pillLp.gravity = Gravity.CENTER;
        grab.addView(pill, pillLp);
        grab.setContentDescription("上下滑动展开收起卡片，拖动改高，双击全屏");
        final float[] downY = {0};
        final int[] startH = {0};
        final long[] lastTapAt = {0};
        final boolean[] moved = {false};
        final boolean[] wasFull = {false};
        final boolean[] startTop = {false};
        final VelocityTracker[] tracker = {null};
        grab.setOnTouchListener((v, e) -> {
            int screenH = getResources().getDisplayMetrics().heightPixels;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY[0] = e.getRawY();
                    startH[0] = cardParams != null ? cardParams.height : 0;
                    moved[0] = false;
                    wasFull[0] = cardFullscreen;
                    startTop[0] = cardFullscreen ? cardTopBeforeFull
                            : cardParams != null
                            && cardParams.gravity == Gravity.TOP;
                    if (tracker[0] != null) tracker[0].recycle();
                    tracker[0] = VelocityTracker.obtain();
                    tracker[0].addMovement(e);
                    if (v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (tracker[0] != null) tracker[0].addMovement(e);
                    float dy = e.getRawY() - downY[0];
                    if (Math.abs(dy) > Ui.dp(this, 6)) moved[0] = true;
                    if (!moved[0] || cardParams == null) return true;
                    beginCardGesture();
                    int h = startH[0] + Math.round(startTop[0] ? dy : -dy);
                    applyCardHeight(h, screenH);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float dy = e.getRawY() - downY[0];
                    float velY = 0;
                    if (tracker[0] != null) {
                        tracker[0].addMovement(e);
                        tracker[0].computeCurrentVelocity(1000);
                        velY = tracker[0].getYVelocity();
                        tracker[0].recycle();
                        tracker[0] = null;
                    }
                    if (moved[0]
                            && e.getActionMasked() == MotionEvent.ACTION_UP
                            && Math.abs(velY) > 850f
                            && Math.abs(dy) > Ui.dp(this, 40)) {
                        // 快甩：一档展开/收起，不按拖定高记住
                        snapCardSwipe(dy, velY, startH[0],
                                wasFull[0], startTop[0]);
                    } else if (moved[0]) {
                        // 慢拖：自由改高，拖到接近满屏吸附全屏，其余记住
                        if (cardParams != null
                                && cardParams.height > screenH * 0.93f) {
                            expandCardToFullscreen(startTop[0],
                                    wasFull[0] ? cardFracBeforeFull
                                            : cardHeightFrac);
                        } else if (cardParams != null) {
                            cardHeightFrac = (float) cardParams.height / screenH;
                            saveCardHeightFrac();
                            positionCard(tab);
                        }
                    } else {
                        long now = System.currentTimeMillis();
                        if (now - lastTapAt[0] < 350) {
                            lastTapAt[0] = 0;
                            toggleCardFullscreen();
                        } else {
                            lastTapAt[0] = now;
                        }
                    }
                    return true;
                }
                default:
                    return true;
            }
        });
        return grab;
    }

    private void saveCardHeightFrac() {
        getSharedPreferences("circle_search", MODE_PRIVATE).edit()
                .putFloat("card_h_frac", cardHeightFrac).apply();
    }

    /** 直接按像素设卡高（拖动中实时跟手），夹在 180dp~满屏。 */
    private void applyCardHeight(int h, int screenH) {
        if (cardParams == null || card == null) return;
        cardParams.height = clamp(h, Ui.dp(this, 180), screenH);
        card.setLayoutParams(cardParams);
        refreshExpandBtn();
    }

    /** 一键展开全屏/还原（按钮/双击/返回键）：平滑过渡，
     *  还原回进全屏前的高度与原边。 */
    private void toggleCardFullscreen() {
        boolean atTop = cardFullscreen ? cardTopBeforeFull
                : cardParams != null && cardParams.gravity == Gravity.TOP;
        if (cardFullscreen) {
            expandCardToNormal(atTop, cardFracBeforeFull);
        } else {
            expandCardToFullscreen(atTop,
                    cardHeightFrac > 0.15f ? cardHeightFrac : 0f);
        }
    }

    private void refreshExpandBtn() {
        if (cardExpandBtn != null) {
            cardExpandBtn.setText(cardFullscreen ? "还原" : "展开");
        }
    }

    /** 卡片位置/高度：全屏铺满；用户拖定/收起过的高度按记住的；
     *  没拖定过自动避让但保底半屏高。 */
    private void positionCard(int which) {
        if (cardParams == null || card == null) return;
        cancelCardAnim(); // 切页签/换边直接落位，不与展开动画打架
        int screenH = getResources().getDisplayMetrics().heightPixels;
        if (cardFullscreen) {
            // 顶部留状态栏位，按钮不被状态图标/挖孔压住
            cardParams.height = screenH - Ui.dp(this, 28);
            cardParams.gravity = Gravity.TOP;
            cardParams.setMargins(0, Ui.dp(this, 28), 0, 0);
            card.setLayoutParams(cardParams);
            refreshExpandBtn();
            return;
        }
        float spaceTop = lastRect != null
                ? lastRect.top - Ui.dp(this, 48) : 0;
        float spaceBottom = lastRect != null
                ? screenH - lastRect.bottom - Ui.dp(this, 28) : screenH;
        boolean atTop = cardAtTopOverride != null
                ? cardAtTopOverride : spaceTop > spaceBottom;
        cardParams.height = normalCardHeight(screenH, atTop);
        setCardAnchorMargins(atTop);
        refreshExpandBtn();
    }

    /** 操作行「复制」：本机 OCR 选区文字直接复制，不用先开翻译卡。 */
    private void copyCropText() {
        if (crop == null) { toast("先圈选区域"); return; }
        if (ocrText != null && !ocrText.isEmpty()) { copy(ocrText); return; }
        toast("正在识别文字…");
        final int gen = cropGen;
        TextRecognizer recognizer;
        try {
            recognizer = TextRecognition.getClient(
                    new ChineseTextRecognizerOptions.Builder().build());
        } catch (Exception e) {
            toast("识别启动失败，再试一次");
            return;
        }
        try {
        recognizer.process(InputImage.fromBitmap(crop, 0))
                .addOnSuccessListener(result -> {
                    recognizer.close();
                    if (destroyed || gen != cropGen) return;
                    ocrText = result == null || result.getText() == null
                            ? "" : result.getText().trim();
                    main.post(() -> refreshSmartScan(ocrText));
                    if (ocrText.isEmpty()) {
                        toast("没识别到文字，调大方框再复制");
                    } else {
                        copy(ocrText);
                    }
                })
                .addOnFailureListener(e -> {
                    recognizer.close();
                    if (!destroyed && gen == cropGen) {
                        toast("识别失败，再试一次");
                    }
                });
        } catch (Throwable t) {
            try { recognizer.close(); } catch (Throwable ignored) {}
            toast("识别启动失败，再试一次");
        }
    }

    // ---------- 自由截图（单独一块，与搜索/翻译并列） ----------
    private void enterScreenshotMode() {
        screenshotMode = true;
        if (card != null) card.setVisibility(View.GONE);
        if (adjustBar != null) adjustBar.setVisibility(View.GONE);
        if (fullPanel != null) fullPanel.setVisibility(View.GONE);
        setCircleChromeVisible(true);
        if (drawView != null) drawView.clear();
        showTop(true);
        if (topHint != null) topHint.setText("对角拖选要截的，松手调方框");
        if (topShotBtn != null) {
            topShotBtn.setBackground(Ui.round(Ui.BLUE, 14, this));
            topShotBtn.setTextColor(Color.WHITE);
        }
    }

    /** 截图调节小条（v1.7 代替大卡）：一行状态 + 一行短按钮，
     *  方框始终对着原图可调；位置按方框上下空位自动选顶/底，
     *  不压住要调的那条边。 */
    private void buildAdjustBar() {
        adjustBar = new LinearLayout(this);
        adjustBar.setOrientation(LinearLayout.VERTICAL);
        adjustBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 8),
                Ui.dp(this, 10), Ui.dp(this, 10));
        adjustBar.setBackground(Ui.round(Color.argb(242, 255, 255, 255), Ui.CARD_R, this));
        adjustBar.setClickable(true);
        adjustBar.setVisibility(View.GONE);
        adjustStatus = Ui.text(this, "", 14, Ui.MUTED, false);
        adjustStatus.setGravity(Gravity.CENTER);
        adjustStatus.setMaxLines(1);
        adjustStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        adjustStatus.setPadding(0, 0, 0, Ui.dp(this, 6));
        adjustBar.addView(adjustStatus);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 一排操作：搜索/翻译/保存/复制/分享/关闭，圈好直接点，
        // 不用先切模式；保存长按=整屏保存
        Button searchBtn = Ui.button(this, "搜索", true);
        searchBtn.setOnClickListener(v -> {
            if (drawView != null && updateCrop(drawView.adjustRect())) openCard(0);
        });
        Button translateBtn = Ui.button(this, "翻译", false);
        translateBtn.setOnClickListener(v -> {
            if (drawView != null && updateCrop(drawView.adjustRect())) openCard(1);
        });
        adjustSaveBtn = Ui.button(this, "保存", false);
        adjustSaveBtn.setOnClickListener(v -> {
            if (drawView != null && updateCrop(drawView.adjustRect())) saveCropToGallery();
        });
        adjustSaveBtn.setOnLongClickListener(v -> {
            saveFullToGallery();
            return true;
        });
        Button copyBtn = Ui.button(this, "复制", false);
        copyBtn.setOnClickListener(v -> {
            if (drawView != null && updateCrop(drawView.adjustRect())) copyCropText();
        });
        Button share = Ui.button(this, "分享", false);
        share.setOnClickListener(v -> {
            if (drawView != null && updateCrop(drawView.adjustRect())) shareCrop();
        });
        Button closeBtn = Ui.button(this, "关闭", false);
        closeBtn.setOnClickListener(v -> close());
        Button[] btns = {searchBtn, translateBtn, adjustSaveBtn,
                copyBtn, share, closeBtn};
        for (int i = 0; i < btns.length; i++) {
            btns[i].setTextSize(14);
            btns[i].setPadding(Ui.dp(this, 2), Ui.dp(this, 10),
                    Ui.dp(this, 2), Ui.dp(this, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 5);
            row.addView(btns[i], lp);
        }
        adjustBar.addView(row);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 24));
        root.addView(adjustBar, lp);
    }

    /** 小条放方框空位大的一侧：框靠底小条去顶部，框靠顶小条在底部。 */
    private void positionAdjustBar(RectF rect) {
        if (adjustBar == null || root == null) return;
        int h = root.getHeight();
        if (h == 0) h = getResources().getDisplayMetrics().heightPixels;
        float spaceTop = rect.top;
        float spaceBottom = h - rect.bottom;
        boolean atTop = spaceTop > spaceBottom; // 选下方操作行去顶部，反之底部
        FrameLayout.LayoutParams lp =
                (FrameLayout.LayoutParams) adjustBar.getLayoutParams();
        lp.gravity = atTop ? Gravity.TOP : Gravity.BOTTOM;
        lp.setMargins(Ui.dp(this, 12), atTop ? Ui.dp(this, 36) : 0,
                Ui.dp(this, 12), atTop ? 0 : Ui.dp(this, 24));
        adjustBar.setLayoutParams(lp);
    }

    private void updateAdjustStatus() {
        if (adjustStatus == null) return;
        if (crop == null) {
            adjustStatus.setText("拖四角对角缩放，拖边/框内移动");
        } else if (shotSaved) {
            adjustStatus.setText("已保存到相册 Pictures/圈搜/" + shotSavedName);
        } else {
            adjustStatus.setText("方框 " + crop.getWidth() + "×" + crop.getHeight()
                    + "，拖四角缩放，点搜索/保存/复制");
        }
        if (adjustSaveBtn != null) {
            adjustSaveBtn.setText(shotSaved ? "已存" : "保存");
            adjustSaveBtn.setEnabled(!shotSaved);
            adjustSaveBtn.setAlpha(shotSaved ? 0.55f : 1f);
        }
    }

    /** 圈选松手（截图模式）或截图页点调节：方框=圈选包围框，
     *  自动贴合，可拖四边/四角缩放、拖框内移动。 */
    private void enterAdjust(RectF rect) {
        screenshotMode = true;
        if (card != null) card.setVisibility(View.GONE);
        if (fullPanel != null) fullPanel.setVisibility(View.GONE);
        setCircleChromeVisible(true);
        showTop(false); // 顶部条会压住方框上边，调节时藏掉
        boolean sameRect = lastRect != null
                && Math.abs(lastRect.left - rect.left) < 1
                && Math.abs(lastRect.top - rect.top) < 1
                && Math.abs(lastRect.right - rect.right) < 1
                && Math.abs(lastRect.bottom - rect.bottom) < 1;
        if (!updateCrop(rect)) return;
        if (!sameRect) {
            // 新框才作废旧结果/旧保存；同框从搜索切过来不重复上传、不重复存
            cropGen++;
            searchStarted = false;
            translateStarted = false;
            shotSaved = false;
            shotSavedName = null;
        }
        drawView.startAdjust(rect);
        if (adjustBar != null) adjustBar.setVisibility(View.VISIBLE);
        positionAdjustBar(rect);
        updateAdjustStatus();
    }

    /** 调节中方框变了：重裁，旧保存状态作废（可再保存新框）。 */
    private void onAdjustChanged(RectF rect) {
        if (updateCrop(rect)) {
            shotSaved = false;
            shotSavedName = null;
            // 方框变了旧搜索/翻译/OCR 作废，不拿旧结果冒充新选区
            cropGen++;
            searchStarted = false;
            translateStarted = false;
            ocrText = null;
            translated = null;
            lensUrl = null;
            positionAdjustBar(rect); // 松手后操作行让开刚调的那条边
            updateAdjustStatus();
            if (card != null && card.getVisibility() == View.VISIBLE) {
                // 卡外调了方框：卡片重新避让并按新选区刷新当前页
                positionCard(tab);
                switchTab(tab);
            }
        }
    }

    private void saveCropToGallery() {
        if (crop == null) { toast("还没圈选区域"); return; }
        if (shotSaved) { toast("这张已保存到相册"); return; }
        String name = "圈搜截图-" + System.currentTimeMillis() + ".png";
        Uri uri = saveToGallery(crop, name);
        if (uri != null) {
            shotSaved = true;
            shotSavedName = name;
            updateAdjustStatus();
            toast("已保存到相册");
        } else {
            if (adjustStatus != null) {
                adjustStatus.setText("保存失败，再试一次，或点分享发出去");
            }
            toast("保存失败");
        }
    }

    private void saveFullToGallery() {
        if (shot == null) { toast("没有整屏图"); return; }
        String name = "圈搜整屏-" + System.currentTimeMillis() + ".png";
        Uri uri = saveToGallery(shot, name);
        if (uri != null) {
            if (adjustStatus != null) {
                adjustStatus.setText("整屏已保存到相册 Pictures/圈搜/" + name);
            }
            toast("整屏已保存到相册");
        } else {
            if (adjustStatus != null) adjustStatus.setText("整屏保存失败，再试一次");
            toast("保存失败");
        }
    }

    /** PNG 无损存相册 Pictures/圈搜；失败返回 null，不装成功。 */
    private Uri saveToGallery(Bitmap bmp, String name) {
        Uri uri = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/圈搜");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
            }
            uri = getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null || !bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    getContentResolver().delete(uri, null, null);
                    return null;
                }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                // 必须确认真的解除 pending：没解除相册里看不到，
                // 不能报保存成功
                if (getContentResolver().update(uri, done, null, null) <= 0) {
                    getContentResolver().delete(uri, null, null);
                    return null;
                }
            }
            return uri;
        } catch (Exception e) {
            // 异常时清掉 pending 孤儿行，不在相册留看不见的残留
            if (uri != null) {
                try { getContentResolver().delete(uri, null, null); }
                catch (Exception ignored) {}
            }
            return null;
        }
    }

    /** 分享走缓存文件，不往相册塞图；用户点保存才进相册。 */
    private void shareCrop() {
        if (crop == null) { toast("还没圈选区域"); return; }
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "screenshots");
            if (!dir.exists()) dir.mkdirs();
            java.io.File file = new java.io.File(dir,
                    "圈搜截图-" + System.currentTimeMillis() + ".png");
            try (OutputStream out = new java.io.FileOutputStream(file)) {
                if (!crop.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new Exception("compress");
                }
            }
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            // 只加 FLAG 不够：经系统分享面板转发时授权会丢，
            // 接收方读不到图。ClipData 带上 Uri 授权才跟得过去
            send.setClipData(ClipData.newUri(getContentResolver(), "圈搜截图", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent chooser = Intent.createChooser(send, "分享截图");
            chooser.setClipData(ClipData.newUri(getContentResolver(), "圈搜截图", uri));
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(chooser);
            close();
        } catch (Exception e) {
            if (adjustStatus != null) {
                adjustStatus.setText("分享失败，可先保存到相册再从相册分享");
            }
            toast("分享失败");
        }
    }

    // ---------- 搜索 ----------
    private void refreshSearchEngineChips() {
        if (searchEngineChips == null) return;
        String cur = SearchCoordinator.currentMode(this);
        for (int i = 0; i < searchEngineChips.length; i++) {
            boolean on = SEARCH_MODES[i].equals(cur);
            searchEngineChips[i].setBackground(on
                    ? Ui.round(Ui.primary(this), Ui.PILL_R, this)
                    : Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.PILL_R, this));
            searchEngineChips[i].setTextColor(on ? Ui.onPrimary(this) : Ui.ink(this));
        }
    }

    private void refreshSmartScan(String text) {
        if (smartScanStrip == null) return;
        smartScanStrip.removeAllViews();
        List<SmartScan.Item> items = SmartScan.scan(text);
        if (items.isEmpty()) {
            smartScanStrip.setVisibility(View.GONE);
            return;
        }
        smartScanStrip.setVisibility(View.VISIBLE);
        for (int i = 0; i < items.size(); i++) {
            final SmartScan.Item item = items.get(i);
            Button chip = Ui.chipButton(this, item.label, false);
            chip.setTextSize(11.5f);
            chip.setMinHeight(Ui.dp(this, 30));
            chip.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
            chip.setOnClickListener(v -> SmartScan.trigger(this, item));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 30));
            if (i > 0) lp.leftMargin = Ui.dp(this, 6);
            smartScanStrip.addView(chip, lp);
        }
    }

    private void startSearch() {
        if (crop == null || searchStarted) return;
        String mode = SearchCoordinator.currentMode(this);
        boolean needConfirm = getSharedPreferences("circle_search", MODE_PRIVATE)
                .getBoolean("confirm_upload", false);
        if (needConfirm && !uploadConfirmedForCrop) {
            setSearchStatus("即将上传裁剪区域到「" + Net.searchEngineName(mode)
                    + "」进行识图（已开启上传前确认）", false);
            searchActions.removeAllViews();
            Button go = Ui.button(this, "确认上传搜图", true);
            go.setOnClickListener(v -> {
                uploadConfirmedForCrop = true;
                startSearch();
            });
            searchActions.addView(go, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button toTrans = Ui.button(this, "改用离线识别", false);
            toTrans.setOnClickListener(v -> switchTab(1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = Ui.dp(this, 10);
            searchActions.addView(toTrans, lp);
            return;
        }
        searchStarted = true;
        refreshSearchEngineChips();
        Bitmap img = crop;
        final int gen = cropGen;
        SearchCoordinator.execute(IO, mode, img, new SearchCoordinator.Callback() {
            @Override
            public void onProgress(String engineLabel, String statusText) {
                main.post(() -> {
                    if (destroyed || gen != cropGen) return;
                    if (searchEngine != null) searchEngine.setText(engineLabel);
                    setSearchStatus(statusText, false);
                });
            }

            @Override
            public void onSuccess(Net.SearchResult r, String note) {
                main.post(() -> {
                    if (destroyed || gen != cropGen || webView == null) return;
                    if (r == null || r.url == null || r.url.isEmpty()) {
                        searchStarted = false;
                        setSearchStatus("没拿到结果页，点重试。", false);
                        showSearchFallback();
                        return;
                    }
                    lensUrl = r.url;
                    SearchCoordinator.syncCookies(r);
                    if (searchEngine != null) {
                        searchEngine.setText("当前引擎：" + r.engine
                                + (note != null ? "（" + note + "）" : ""));
                    }
                    setSearchStatus("", true);
                    try {
                        webView.loadUrl(r.url);
                    } catch (Throwable t) {
                        searchStarted = false;
                        setSearchStatus("结果页打开失败，点重试。", false);
                        showSearchFallback();
                    }
                });
            }

            @Override
            public void onFailure(String engineLabel, String errorMessage) {
                main.post(() -> {
                    if (destroyed || gen != cropGen) return;
                    searchStarted = false;
                    if (searchEngine != null) searchEngine.setText(engineLabel);
                    setSearchStatus(errorMessage, false);
                    showSearchFallback();
                });
            }
        });
    }

    private void setSearchStatus(String text, boolean hideOverlay) {
        if (searchStatus == null) return;
        searchStatus.setText(text == null ? "" : text);
        View overlay = (View) searchStatus.getParent();
        if (overlay != null) {
            overlay.setVisibility(hideOverlay ? View.GONE : View.VISIBLE);
        }
        if (!hideOverlay && searchActions != null) {
            searchActions.removeAllViews();
        }
    }

    private void showSearchFallback() {
        if (searchActions == null) return;
        searchActions.removeAllViews();
        Button retry = Ui.button(this, "重试", true);
        retry.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
        retry.setOnClickListener(v -> startSearch());
        searchActions.addView(retry, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button share = Ui.button(this, "分享到 Lens", false);
        share.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
        share.setOnClickListener(v -> shareToLens());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f);
        lp.leftMargin = Ui.dp(this, 10);
        searchActions.addView(share, lp);
    }


    /** 结果 WebView 的 Cookie：上传必须带同一会话，否则图片未找到。
     *  hosts 顺序靠后的同名 Cookie 优先（上传去的站放最后）。 */
    private String cookiesFor(String... hosts) {
        CookieManager cm = CookieManager.getInstance();
        Map<String, String> merged = new LinkedHashMap<>();
        for (String host : hosts) {
            String raw = cm.getCookie(host);
            if (raw == null) continue;
            for (String part : raw.split(";")) {
                String kv = part.trim();
                int eq = kv.indexOf('=');
                if (eq > 0) merged.put(kv.substring(0, eq), kv);
            }
        }
        return String.join("; ", merged.values());
    }

    private void syncCookies(Net.SearchResult result) {
        CookieManager cm = CookieManager.getInstance();
        for (String c : result.setCookies) {
            cm.setCookie(result.cookieHost, c);
            if (result.cookieHost.contains("google")) {
                cm.setCookie("https://www.google.com", c);
            }
        }
        cm.flush();
    }

    // ---------- 全屏翻译 ----------
    private static class FullItem {
        final String original;
        final android.graphics.Rect box;
        String translated;
        FullItem(String original, android.graphics.Rect box) {
            this.original = original;
            this.box = box;
        }
    }

    private void startFullTranslate() {
        if (shot == null) return;
        screenshotMode = false;
        if (topShotBtn != null) {
            topShotBtn.setBackground(Ui.round(Ui.CHIP, 14, this));
            topShotBtn.setTextColor(Ui.BLUE);
        }
        card.setVisibility(View.GONE);
        if (adjustBar != null) adjustBar.setVisibility(View.GONE);
        showTop(false); // 全屏只留译文+流光玻璃取消钮，卡片/底栏/圈选框全藏
        setCircleChromeVisible(false);
        if (fullPanel == null) buildFullPanel();
        fullPanel.setVisibility(View.VISIBLE);
        if (fullStarted) return;
        fullStarted = true;
        final int gen = ++fullGen;
        fullItems.clear();
        fullShowingTranslated = true;
        fullToggle.setText("看原文");
        fullRetry.setVisibility(View.GONE);
        fullStatus.setText("正在识别整屏文字…");
        setFullEngineBadge("翻译引擎：" + engineShortLabel(translateMode()));
        fullView.invalidate();
        TextRecognizer recognizer;
        try {
            recognizer = TextRecognition.getClient(
                    new ChineseTextRecognizerOptions.Builder().build());
        } catch (Exception e) {
            fullStarted = false;
            fullStatus.setText("整屏识别启动失败，再试一次。");
            toastLong("整屏识别启动失败，点取消后重试");
            fullRetry.setVisibility(View.VISIBLE);
            return;
        }
        try {
        recognizer.process(InputImage.fromBitmap(shot, 0))
                .addOnSuccessListener(result -> {
                    if (destroyed || gen != fullGen) {
                        recognizer.close(); return;
                    }
                    recognizer.close();
                    if (result == null || result.getTextBlocks() == null) {
                        fullStarted = false;
                        fullStatus.setText("整屏没识别到文字，重新圈选试试。");
                        fullRetry.setVisibility(View.VISIBLE);
                        return;
                    }
                    for (com.google.mlkit.vision.text.Text.TextBlock block
                            : result.getTextBlocks()) {
                        if (block == null || block.getLines() == null) continue;
                        for (com.google.mlkit.vision.text.Text.Line line
                                : block.getLines()) {
                            if (line == null || line.getText() == null) continue;
                            String text = line.getText().trim();
                            android.graphics.Rect box = line.getBoundingBox();
                            if (!text.isEmpty() && box != null
                                    && box.width() > 4 && box.height() > 4) {
                                fullItems.add(new FullItem(text, box));
                            }
                        }
                    }
                    if (fullItems.isEmpty()) {
                        fullStarted = false;
                        fullStatus.setText("整屏没识别到文字，重新圈选试试。");
                        toastLong("整屏没识别到文字");
                        fullRetry.setVisibility(View.VISIBLE);
                        return;
                    }
                    List<FullItem> need = new ArrayList<>();
                    List<String> lines = new ArrayList<>();
                    int cacheHits = 0;
                    for (FullItem it : fullItems) {
                        if (needsTranslate(it.original)) {
                            String cached = fullLineCache.get(it.original);
                            if (cached != null) {
                                it.translated = cached;
                                cacheHits++;
                            } else {
                                need.add(it);
                                lines.add(it.original);
                            }
                        } else {
                            it.translated = it.original;
                        }
                    }
                    if (need.isEmpty()) {
                        setFullEngineBadge(cacheHits > 0
                                ? "缓存命中 " + cacheHits + " 行 · 秒开" : "");
                        fullStatus.setText(cacheHits > 0
                                ? "全部命中缓存（" + cacheHits + " 行），无需重复请求。"
                                : "整屏基本是中文，不用翻译。共 " + fullItems.size() + " 行。");
                        fullView.invalidate();
                        return;
                    }
                    String key = KeyVault.load(this);
                    String mode = translateMode();
                    fullStatus.setText("识别到 " + fullItems.size()
                            + " 行，翻译中 " + need.size() + " 行（当前翻译："
                            + (Net.MODE_AUTO.equals(mode)
                                    ? autoChainText(key)
                                    : Net.engineName(mode) + "（手动选择）")
                            + "）…");
                    fullView.invalidate();
                    IO.execute(() -> {
                        try {
                            Net.LinesResult res =
                                    Net.translateLinesAdaptive(key, lines, mode);
                            if (res == null || res.lines == null) {
                                throw new Net.Fail("整屏译文对不齐，再试一次");
                            }
                            List<String> out = res.lines;
                            main.post(() -> {
                                if (destroyed || gen != fullGen) return;
                                int done = 0;
                                for (int i = 0; i < need.size(); i++) {
                                    String orig = need.get(i).original;
                                    String trText = i < out.size()
                                            && out.get(i) != null
                                            ? out.get(i) : orig;
                                    need.get(i).translated = trText;
                                    if (!trText.equals(orig)) {
                                        done++;
                                        fullLineCache.put(orig, trText);
                                    }
                                }
                                // 部分行没对齐就明说几行，不装全译好
                                setFullEngineBadge("翻译引擎：" + res.engine
                                        + (res.note == null || res.note.isEmpty() ? "" : "（" + res.note + "）"));
                                fullStatus.setText("当前翻译：" + res.engine
                                        + (res.note == null || res.note.isEmpty() ? "" : "（" + res.note + "）")
                                        + (done >= need.size()
                                        ? "。全屏翻译好了，共 " + fullItems.size()
                                                + " 行。"
                                        : "。译好 " + done + "/" + need.size()
                                                + " 行，其余显示原文，取消后重新全屏翻译可重试。"));
                                if (done < need.size()) {
                                    toastLong("译好 " + done + "/" + need.size()
                                            + " 行，其余显示原文");
                                    fullStarted = false;
                                    fullRetry.setVisibility(View.VISIBLE);
                                }
                                fullView.invalidate();
                            });
                        } catch (Throwable t) {
                            String msg = t instanceof Net.Fail
                                    ? t.getMessage() : "整屏翻译处理失败，再试一次";
                            main.post(() -> {
                                if (destroyed || gen != fullGen) return;
                                fullStarted = false;
                                setFullEngineBadge("翻译失败，点取消重试");
                                fullStatus.setText(msg);
                                toastLong(msg);
                                fullRetry.setVisibility(View.VISIBLE);
                                fullView.invalidate();
                            });
                        }
                    });
                })
                .addOnFailureListener(e -> {
                    recognizer.close();
                    if (destroyed || gen != fullGen) return;
                    fullStarted = false;
                    fullStatus.setText("整屏识别失败，再试一次。");
                    toastLong("整屏识别失败，点取消后重试");
                    fullRetry.setVisibility(View.VISIBLE);
                });
        } catch (Throwable t) {
            try { recognizer.close(); } catch (Throwable ignored) {}
            fullStarted = false;
            fullStatus.setText("整屏识别启动失败，再试一次。");
            fullRetry.setVisibility(View.VISIBLE);
        }
    }

    private boolean needsTranslate(String text) {
        int cjk = 0, other = 0;
        for (char c : text.toCharArray()) {
            // 日文假名/韩文出现就必须译：日文行汉字多时会被误判成中文漏译
            if ((c >= '\u3040' && c <= '\u30ff')
                    || (c >= '\uac00' && c <= '\ud7a3')) return true;
            if (c >= '\u4e00' && c <= '\u9fff') cjk++;
            else if (Character.isLetter(c)) other++;
        }
        return other > 0 && other >= cjk;
    }

    /** 全屏引擎角标更新：翻译中报模式，译完报实际引擎（自动切换也看得见）。 */
    private void setFullEngineBadge(String text) {
        if (fullEngineBadge == null) return;
        fullEngineBadge.setText(text);
        fullEngineBadge.setVisibility(
                text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void submitAiQuestion() {
        String q = aiInput != null ? aiInput.getText().toString().trim() : "";
        if (aiInput != null) aiInput.setText("");
        triggerAiExplain(q.isEmpty() ? null : q);
    }

    /** 一键用 AI 解释/自定义追问当前圈选文字（有智谱密钥走直连，无密钥打开网页搜索）。 */
    private void triggerAiExplain() {
        triggerAiExplain(null);
    }

    private void triggerAiExplain(String customQuestion) {
        switchTab(1);
        final String key = KeyVault.load(this);
        final String ctx = ocrText == null ? "" : ocrText.trim();
        if (ctx.isEmpty() && (customQuestion == null || customQuestion.trim().isEmpty())) {
            toast("先圈选一段含文字的区域，或输入问题后再发送");
            return;
        }
        if (key == null || key.trim().isEmpty()) {
            try {
                String prompt = (customQuestion == null || customQuestion.trim().isEmpty())
                        ? ("解释：" + ctx)
                        : (ctx.isEmpty() ? customQuestion : (customQuestion + " " + ctx));
                String q = java.net.URLEncoder.encode(prompt, "UTF-8");
                Intent out = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://cn.bing.com/search?q=" + q));
                out.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(out);
                toast("未填智谱密钥，已打开必应搜索");
            } catch (Exception e) {
                toast("请先在主页填写智谱密钥以启用内置 AI");
            }
            return;
        }
        if (translateEngine != null) {
            translateEngine.setText(customQuestion == null
                    ? "当前模式：智谱 AI 解释" : "当前模式：智谱 AI 追问");
        }
        if (translateText != null) {
            translateText.setText(customQuestion == null
                    ? "正在请 AI 解释这段内容…"
                    : "问题：" + customQuestion + "\n\n正在思考…");
        }
        final int gen = cropGen;
        IO.execute(() -> {
            try {
                String ans = Net.askAi(key, ctx, customQuestion);
                main.post(() -> {
                    if (destroyed || gen != cropGen) return;
                    if (translateText != null) {
                        translateText.setText(customQuestion == null
                                ? ans : ("问：" + customQuestion + "\n\n" + ans));
                    }
                });
            } catch (Throwable t) {
                String msg = t instanceof Net.Fail
                        ? t.getMessage() : "处理失败，稍后再试";
                main.post(() -> {
                    if (destroyed || gen != cropGen) return;
                    if (translateText != null) {
                        translateText.setText("AI 请求失败：" + msg);
                    }
                });
            }
        });
    }

    /** 切换跟随滚动：开启后主浮层设为 FLAG_NOT_TOUCHABLE（真正触摸穿透），
     *  并在底部挂出独立可点的迷你悬浮控制胶囊（刷新 / 退出）。 */
    private void setRootTouchable(boolean touchable) {
        if (wm == null || root == null || rootParams == null) return;
        if (touchable) {
            rootParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            rootParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            wm.updateViewLayout(root, rootParams);
        } catch (Exception ignored) {
        }
    }

    private void showScrollMiniBar() {
        if (wm == null || scrollMiniBar != null) return;
        scrollMiniBar = new LinearLayout(this);
        scrollMiniBar.setOrientation(LinearLayout.HORIZONTAL);
        scrollMiniBar.setGravity(Gravity.CENTER_VERTICAL);
        scrollMiniBar.setBackground(Ui.roundStroke(
                Color.argb(215, 22, 28, 42),
                Color.argb(130, 138, 180, 248), 1f, 999, this));
        scrollMiniBar.setPadding(Ui.dp(this, 8), Ui.dp(this, 5),
                Ui.dp(this, 8), Ui.dp(this, 5));

        TextView label = Ui.text(this, "跟随中", 12, Color.WHITE, true);
        label.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 8), 0);
        scrollMiniBar.addView(label);

        Button refreshBtn = Ui.chipButton(this, "刷新", true);
        refreshBtn.setTextSize(12);
        refreshBtn.setMinHeight(Ui.dp(this, 32));
        refreshBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        refreshBtn.setOnClickListener(v -> reCaptureForFullTranslate());
        scrollMiniBar.addView(refreshBtn);

        Button exitBtn = Ui.chipButton(this, "退出", false);
        exitBtn.setTextSize(12);
        exitBtn.setMinHeight(Ui.dp(this, 32));
        exitBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        exitBtn.setOnClickListener(v -> {
            scrollFollowOn = false;
            A11yService.clearScrollListener(fullScrollListener);
            main.removeCallbacks(scrollRetranslateTask);
            removeScrollMiniBar();
            setRootTouchable(true);
            close();
        });
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32));
        exLp.leftMargin = Ui.dp(this, 6);
        scrollMiniBar.addView(exitBtn, exLp);

        WindowManager.LayoutParams mlp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        mlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        mlp.y = Ui.dp(this, 36);
        try {
            wm.addView(scrollMiniBar, mlp);
        } catch (Exception ignored) {
            scrollMiniBar = null;
        }
    }

    private void removeScrollMiniBar() {
        if (scrollMiniBar != null && wm != null) {
            try { wm.removeView(scrollMiniBar); } catch (Exception ignored) {}
        }
        scrollMiniBar = null;
    }

    private void toggleScrollFollow() {
        scrollFollowOn = !scrollFollowOn;
        if (fullScrollBtn != null) {
            fullScrollBtn.setText(scrollFollowOn ? "穿透中 ✓" : "跟随滚动");
            fullScrollBtn.setBackground(scrollFollowOn
                    ? Ui.round(Ui.primary(this), 999, this)
                    : Ui.roundStroke(Color.argb(170, 24, 34, 52),
                            Color.argb(120, 138, 180, 248), 1f, 999, this));
        }
        if (scrollFollowOn) {
            A11yService.setScrollListener(fullScrollListener);
            if (fullPanel != null) {
                for (int i = 0; i < fullPanel.getChildCount(); i++) {
                    View ch = fullPanel.getChildAt(i);
                    if (ch instanceof GlassCancelButton || ch == fullScrollBtn) {
                        ch.setVisibility(View.GONE);
                    }
                }
            }
            setRootTouchable(false);
            showScrollMiniBar();
            toast("已开启穿透跟随滚动：可直接滑原 App，停顿自动重译");
        } else {
            A11yService.clearScrollListener(fullScrollListener);
            main.removeCallbacks(scrollRetranslateTask);
            removeScrollMiniBar();
            setRootTouchable(true);
            if (fullPanel != null) {
                for (int i = 0; i < fullPanel.getChildCount(); i++) {
                    View ch = fullPanel.getChildAt(i);
                    if (ch instanceof GlassCancelButton || ch == fullScrollBtn) {
                        ch.setVisibility(View.VISIBLE);
                    }
                }
            }
            toast("已关闭跟随滚动");
        }
    }

    private void reCaptureForFullTranslate() {
        if (destroyed || Build.VERSION.SDK_INT < 30 || A11yService.instance == null) return;
        A11yService svc = A11yService.instance;
        if (fullPanel != null) fullPanel.setVisibility(View.INVISIBLE);
        if (scrollMiniBar != null) scrollMiniBar.setVisibility(View.INVISIBLE);
        main.postDelayed(() -> {
            if (destroyed) return;
            try {
                svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                        new AccessibilityService.TakeScreenshotCallback() {
                            @Override
                            public void onSuccess(AccessibilityService.ScreenshotResult res) {
                                Bitmap b = null;
                                try {
                                    android.hardware.HardwareBuffer hb =
                                            res == null ? null : res.getHardwareBuffer();
                                    if (hb != null) {
                                        b = Bitmap.wrapHardwareBuffer(hb, res.getColorSpace());
                                        if (b != null) b = b.copy(Bitmap.Config.ARGB_8888, false);
                                        hb.close();
                                    }
                                } catch (Exception ignored) {}
                                final Bitmap next = b;
                                main.post(() -> {
                                    if (fullPanel != null) fullPanel.setVisibility(View.VISIBLE);
                                    if (scrollMiniBar != null) scrollMiniBar.setVisibility(View.VISIBLE);
                                    if (destroyed || next == null) return;
                                    if (shot != null && !shot.isRecycled()) shot.recycle();
                                    shot = next;
                                    fullStarted = false;
                                    startFullTranslate();
                                });
                            }

                            @Override
                            public void onFailure(int code) {
                                main.post(() -> {
                                    if (fullPanel != null) fullPanel.setVisibility(View.VISIBLE);
                                    if (scrollMiniBar != null) scrollMiniBar.setVisibility(View.VISIBLE);
                                });
                            }
                        });
            } catch (Exception e) {
                if (fullPanel != null) fullPanel.setVisibility(View.VISIBLE);
                if (scrollMiniBar != null) scrollMiniBar.setVisibility(View.VISIBLE);
            }
        }, 120);
    }

    private void buildFullPanel() {
        // 全屏只留两样：原位译文 + 一个流光玻璃取消按钮。
        // 顶部状态卡、底部看原文/复制/重试/重圈/引擎/关闭栏全部去掉，
        // 搜索等多余入口不进全屏，内容不被任何卡片挡住。
        fullPanel = new FrameLayout(this);
        fullPanel.setClickable(true);
        fullView = new FullView(this);
        fullPanel.addView(fullView, match());

        // 旧状态/按钮对象保留但不挂到界面：异步回调仍可安全 setText，
        // 失败改走 toast 明说，不静默、也不占屏。
        fullStatus = Ui.text(this, "", 15, Ui.INK, true);
        fullToggle = Ui.button(this, "看原文", true);
        fullRetry = Ui.button(this, "重试", false);
        fullRetry.setVisibility(View.GONE);
        fullRetry.setOnClickListener(v -> {
            fullStarted = false;
            startFullTranslate();
        });
        fullEngineBtn = Ui.button(this, engineShortLabel(translateMode()), false);

        // 小字角标（左上，半透底）：全屏仍只留译文+取消钮，
        // 只多这一行引擎名，满足「显示所用引擎」又不挡内容
        fullEngineBadge = Ui.text(this, "", 12, Color.WHITE, false);
        fullEngineBadge.setBackground(Ui.round(
                Color.argb(140, 20, 30, 45), 999, this));
        fullEngineBadge.setPadding(Ui.dp(this, 10), Ui.dp(this, 4),
                Ui.dp(this, 10), Ui.dp(this, 4));
        fullEngineBadge.setMaxLines(1);
        fullEngineBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.TOP | Gravity.START;
        blp.setMargins(Ui.dp(this, 12), Ui.dp(this, 12), 0, 0);
        fullPanel.addView(fullEngineBadge, blp);

        GlassCancelButton cancel = new GlassCancelButton(this);
        cancel.setText("取消");
        cancel.setOnClickListener(v -> close());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Ui.dp(this, 104), Ui.dp(this, 50));
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, 0, 0, Ui.dp(this, 26));
        lp.setMargins(Ui.dp(this, 64), 0, 0, Ui.dp(this, 26));
        fullPanel.addView(cancel, lp);

        fullScrollBtn = Ui.chipButton(this, "跟随滚动", false);
        fullScrollBtn.setTextSize(12);
        fullScrollBtn.setMinHeight(Ui.dp(this, 46));
        fullScrollBtn.setBackground(Ui.roundStroke(
                Color.argb(170, 24, 34, 52), Color.argb(120, 138, 180, 248), 1f, 999, this));
        fullScrollBtn.setTextColor(Color.WHITE);
        fullScrollBtn.setOnClickListener(v -> toggleScrollFollow());
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                Ui.dp(this, 108), Ui.dp(this, 46));
        slp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        slp.setMargins(0, 0, Ui.dp(this, 64), Ui.dp(this, 28));
        fullPanel.addView(fullScrollBtn, slp);
        root.addView(fullPanel, match());
    }

    /** 流光玻璃取消按钮：半透磨砂底 + 流动高光描边，动画随挂载启停。 */
    private static class GlassCancelButton extends Button {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator animator;
        private float phase;
        // 尺寸不变的渐变缓存：onDraw 每帧新建 3 个渐变+
        // RectF 会攒 GC，流光动画 60fps 下尤其明显
        private int cachedH = -1;
        private int cachedW = -1;
        private LinearGradient fillShader;
        private LinearGradient shineShader;
        private LinearGradient strokeShader;
        private final android.graphics.Matrix strokeMatrix =
                new android.graphics.Matrix();
        private final RectF rect = new RectF();
        private final RectF gloss = new RectF();

        GlassCancelButton(Context c) {
            super(c);
            setAllCaps(false);
            setTextSize(16);
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            setTextColor(Color.rgb(18, 82, 140));
            setBackgroundColor(Color.TRANSPARENT);
            setPadding(0, 0, 0, 0);
            setMinWidth(0);
            setMinHeight(0);
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Ui.dp(c, 1.6f));
            shine.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2400);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new android.view.animation.LinearInterpolator());
            animator.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            animator = null;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h / 2f;
            float inset = Ui.dp(getContext(), 1.2f);
            rect.set(inset, inset, w - inset, h - inset);
            if (cachedH != (int) h || cachedW != (int) w) {
                cachedH = (int) h;
                cachedW = (int) w;
                // 磨砂玻璃底：上亮下透的浅蓝渐变
                fillShader = new LinearGradient(0, 0, 0, h,
                        new int[]{Color.argb(205, 255, 255, 255),
                                Color.argb(140, 205, 233, 255),
                                Color.argb(165, 170, 216, 255)},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP);
                shineShader = new LinearGradient(0, 0, 0, h * 0.55f,
                        Color.argb(120, 255, 255, 255),
                        Color.argb(0, 255, 255, 255),
                        Shader.TileMode.CLAMP);
                strokeShader = new LinearGradient(-w, 0, w, h,
                        new int[]{Color.argb(90, 120, 200, 255),
                                Color.argb(255, 255, 255, 255),
                                Color.argb(230, 64, 170, 255),
                                Color.argb(90, 120, 200, 255)},
                        new float[]{0f, 0.45f, 0.62f, 1f},
                        Shader.TileMode.CLAMP);
            }
            fill.setShader(fillShader);
            canvas.drawRoundRect(rect, r, r, fill);
            // 流光描边：渐变只建一次，每帧平移矩阵（旧版 60fps 每帧
            // 新建渐变+RectF 攒 GC）
            float shift = (phase * 2f - 0.5f) * w;
            strokeMatrix.setTranslate(shift, 0);
            strokeShader.setLocalMatrix(strokeMatrix);
            stroke.setShader(strokeShader);
            canvas.drawRoundRect(rect, r, r, stroke);
            // 顶部玻璃反光
            shine.setShader(shineShader);
            gloss.set(rect.left + Ui.dp(getContext(), 6),
                    rect.top + Ui.dp(getContext(), 3),
                    rect.right - Ui.dp(getContext(), 6),
                    rect.top + h * 0.48f);
            canvas.drawRoundRect(gloss, r, r, shine);
            super.onDraw(canvas); // 文字最后画，压在玻璃之上
        }
    }

    /** 整屏译文原位覆盖：白底盖住原文行，译文贴回原位置。 */
    private class FullView extends View {
        private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint textPaint =
                new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);

        FullView(Context c) {
            super(c);
            boxPaint.setColor(Color.argb(244, 255, 255, 255));
            borderPaint.setColor(Color.argb(160, 27, 127, 212));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(Ui.dp(c, 1));
            textPaint.setColor(Ui.INK);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (shot == null || shot.isRecycled() || fullItems.isEmpty()
                    || shot.getWidth() <= 0 || shot.getHeight() <= 0
                    || getWidth() <= 0 || getHeight() <= 0) return;
            float sx = (float) getWidth() / shot.getWidth();
            float sy = (float) getHeight() / shot.getHeight();
            for (FullItem it : fullItems) {
                RectF r = new RectF(it.box.left * sx, it.box.top * sy,
                        it.box.right * sx, it.box.bottom * sy);
                if (!fullShowingTranslated || it.translated == null
                        || it.translated.equals(it.original)) {
                    canvas.drawRoundRect(r, Ui.dp(getContext(), 4),
                            Ui.dp(getContext(), 4), borderPaint);
                } else {
                    float size = Math.max(Ui.dp(getContext(), 10),
                            Math.min(Ui.dp(getContext(), 26), r.height() * 0.86f));
                    float avail = getWidth() - r.left - Ui.dp(getContext(), 6);
                    float w = r.width();
                    android.text.StaticLayout layout = null;
                    for (int i = 0; i < 6; i++) {
                        textPaint.setTextSize(size);
                        w = Math.max(Ui.dp(getContext(), 40),
                                Math.min(Math.max(avail, Ui.dp(getContext(), 40)),
                                        Math.max(r.width(),
                                                textPaint.measureText(it.translated)
                                                        + Ui.dp(getContext(), 10))));
                        layout = android.text.StaticLayout.Builder
                                .obtain(it.translated, 0, it.translated.length(),
                                        textPaint, Math.max(1, Math.round(w)))
                                .setLineSpacing(0, 1.05f).build();
                        if (layout.getHeight() <= r.height() * 1.9f
                                || size <= Ui.dp(getContext(), 10)) break;
                        size *= 0.88f;
                    }
                    RectF bg = new RectF(r.left - Ui.dp(getContext(), 3),
                            r.top - Ui.dp(getContext(), 2),
                            r.left + w + Ui.dp(getContext(), 3),
                            r.top + Math.max(r.height(),
                                    layout.getHeight() + Ui.dp(getContext(), 6)));
                    if (bg.bottom > getHeight()) {
                        bg.offset(0, getHeight() - bg.bottom);
                    }
                    canvas.drawRoundRect(bg, Ui.dp(getContext(), 5),
                            Ui.dp(getContext(), 5), boxPaint);
                    canvas.drawRoundRect(bg, Ui.dp(getContext(), 5),
                            Ui.dp(getContext(), 5), borderPaint);
                    canvas.save();
                    canvas.translate(bg.left + Ui.dp(getContext(), 5),
                            bg.top + Ui.dp(getContext(), 3));
                    layout.draw(canvas);
                    canvas.restore();
                }
            }
        }
    }

    private void shareToLens() {
        if (crop == null) return;
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "screenshots");
            if (!dir.exists()) dir.mkdirs();
            java.io.File file = new java.io.File(dir,
                    "circle-search-" + System.currentTimeMillis() + ".jpg");
            try (java.io.FileOutputStream out =
                         new java.io.FileOutputStream(file)) {
                if (!crop.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                    throw new Exception("compress");
                }
            }
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/jpeg");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.setClipData(ClipData.newUri(getContentResolver(), "圈搜", uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.setPackage("com.google.ar.lens");
            try {
                startActivity(intent);
            } catch (Exception e) {
                intent.setPackage(null);
                Intent chooser = Intent.createChooser(intent, "用 Lens 打开");
                chooser.setClipData(
                        ClipData.newUri(getContentResolver(), "圈搜", uri));
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(chooser);
            }
            close();
        } catch (Exception e) {
            toast("分享失败，再试一次");
        }
    }

    private String translateMode() {
        return getSharedPreferences("circle_search", MODE_PRIVATE)
                .getString("translate_engine", Net.MODE_AUTO);
    }

    private void refreshEngineBtns() {
        if (engineBtns == null) return;
        String cur = translateMode();
        for (int i = 0; i < engineBtns.length; i++) {
            boolean on = ENGINE_MODES[i].equals(cur);
            engineBtns[i].setBackground(Ui.round(
                    on ? Ui.BLUE : Ui.CHIP, 14, this));
            engineBtns[i].setTextColor(on ? Color.WHITE : Ui.BLUE);
        }
        if (fullEngineBtn != null) {
            fullEngineBtn.setText(engineShortLabel(cur));
        }
        if (engineRow != null) {
            engineRow.setVisibility(engineExpanded ? View.VISIBLE : View.GONE);
        }
        if (engineToggleBtn != null) {
            engineToggleBtn.setText(engineExpanded ? "收起 ▴" : "换引擎 ▾");
        }
    }

    private String engineShortLabel(String mode) {
        for (int i = 0; i < ENGINE_MODES.length; i++) {
            if (ENGINE_MODES[i].equals(mode)) return ENGINE_LABELS[i];
        }
        return "自动";
    }

    /** 手动选引擎：存下来、刷高亮，已有圈选立刻按新引擎重译。 */
    private void selectEngine(String mode) {
        getSharedPreferences("circle_search", MODE_PRIVATE)
                .edit().putString("translate_engine", mode).apply();
        if (Net.MODE_AUTO.equals(mode)) engineExpanded = false; // 回自动就收起，内容区变大
        refreshEngineBtns();
        toast("翻译引擎：" + engineShortLabel(mode)
                + (Net.MODE_AUTO.equals(mode)
                        ? "（失败自动切有道/必应/谷歌/Lens）" : ""));
        if (crop != null && tab == 1) {
            translateStarted = false;
            startTranslate();
        }
    }

    private String autoChainText(String key) {
        return key.isEmpty()
                ? "自动（有道→必应→MyMemory→谷歌翻译→Lens，失败自动切换）"
                : "自动（智谱→有道→必应→MyMemory→谷歌翻译→Lens，失败自动切换）";
    }

    private void startTranslate() {
        if (crop == null || translateStarted) return;
        // 手动选 Lens：不偷偷换别的引擎，明说并给 Lens 入口；
        // 也不直接跳搜索页，免得用户切不回翻译页换引擎
        if (Net.MODE_LENS.equals(translateMode())) {
            translateStarted = false;
            if (translateEngine != null) {
                translateEngine.setText("当前翻译：Lens（手动选择，要开 Clash）");
            }
            translateText.setText("已手动选 Lens 翻译。点「用 Lens 翻译」"
                    + "看图翻译；想换引擎点上方「换引擎」。");
            translateActions.removeAllViews();
            addTranslateAction("用 Lens 翻译", true, v -> switchTab(0));
            addTranslateAction("切自动翻译", false,
                    v -> selectEngine(Net.MODE_AUTO));
            return;
        }
        translateStarted = true;
        translateText.setText("正在识别文字…");
        translateActions.removeAllViews();
        final int gen = cropGen;
        TextRecognizer recognizer;
        try {
            recognizer = TextRecognition.getClient(
                    new ChineseTextRecognizerOptions.Builder().build());
        } catch (Exception e) {
            translateStarted = false;
            translateText.setText("识别启动失败，再圈一次，或切到「搜索」。");
            addTranslateAction("去搜索", true, v -> switchTab(0));
            return;
        }
        try {
        recognizer.process(InputImage.fromBitmap(crop, 0))
                .addOnSuccessListener(result -> {
                    if (destroyed || gen != cropGen) {
                        recognizer.close();
                        return;
                    }
                    ocrText = result == null || result.getText() == null
                            ? "" : result.getText().trim();
                    main.post(() -> refreshSmartScan(ocrText));
                    recognizer.close();
                    if (ocrText.isEmpty()) {
                        translateText.setText(
                                "没识别到文字。圈大一点，或切到「搜索」用 Lens 看图。");
                        addTranslateAction("去搜索", true, v -> switchTab(0));
                        return;
                    }
                    String key = KeyVault.load(this);
                    String mode = translateMode();
                    if (translateEngine != null) {
                        translateEngine.setText("当前翻译："
                                + (Net.MODE_AUTO.equals(mode)
                                        ? autoChainText(key)
                                        : Net.engineName(mode) + "（手动选择）"));
                    }
                    translateText.setText("原文：\n" + ocrText + "\n\n翻译中…");
                    IO.execute(() -> {
                        try {
                            Net.TranslateResult res =
                                    Net.translateAdaptive(key, ocrText, mode);
                            if (res == null || res.text == null) {
                                throw new Net.Fail("没返回译文，再试一次");
                            }
                            String out = res.text;
                            main.post(() -> {
                                if (destroyed || gen != cropGen) return;
                                translated = out;
                                if (translateEngine != null) {
                                    translateEngine.setText("当前翻译："
                                            + res.engine
                                            + (res.note == null || res.note.isEmpty() ? ""
                                                    : "（" + res.note + "）"));
                                }
                                translateText.setText("译文：\n" + out
                                        + "\n\n原文：\n" + ocrText);
                                translateActions.removeAllViews();
                                addTranslateAction("复制译文", true,
                                        v -> copy(translated));
                                addTranslateAction("复制原文", false,
                                        v -> copy(ocrText));
                                addTranslateAction("用 Lens 翻译", false,
                                        v -> switchTab(0));
                            });
                        } catch (Throwable t) {
                            String msg = t instanceof Net.Fail
                                    ? t.getMessage()
                                    : "翻译处理失败，稍后再试";
                            main.post(() -> {
                                if (destroyed || gen != cropGen) return;
                                translateStarted = false;
                                if (translateEngine != null) {
                                    translateEngine.setText(
                                            "当前翻译：Lens 兜底（前面引擎都失败）");
                                }
                                translateText.setText(msg
                                        + "\n\n原文：\n" + ocrText);
                                translateActions.removeAllViews();
                                addTranslateAction("重试翻译", true,
                                        v -> startTranslate());
                                addTranslateAction("用 Lens 翻译", false,
                                        v -> switchTab(0));
                            });
                        }
                    });
                })
                .addOnFailureListener(e -> {
                    recognizer.close();
                    if (destroyed || gen != cropGen) return;
                    translateStarted = false;
                    translateText.setText("识别失败，再圈一次，或切到「搜索」。");
                    addTranslateAction("去搜索", true, v -> switchTab(0));
                });
        } catch (Throwable t) {
            try { recognizer.close(); } catch (Throwable ignored) {}
            translateStarted = false;
            translateText.setText("识别启动失败，再圈一次，或切到「搜索」。");
            addTranslateAction("去搜索", true, v -> switchTab(0));
        }
    }

    private void addTranslateAction(String label, boolean primary,
                                    View.OnClickListener listener) {
        Button b = Ui.button(this, label, primary);
        b.setPadding(Ui.dp(this, 6), Ui.dp(this, 10),
                Ui.dp(this, 6), Ui.dp(this, 10));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (translateActions.getChildCount() > 0) {
            lp.leftMargin = Ui.dp(this, 8);
        }
        translateActions.addView(b, lp);
    }

    private void copy(String text) {
        if (text == null) return;
        try {
            ClipboardManager cm =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("圈搜", text));
            toast("已复制");
        } catch (Exception ignored) {
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void toastLong(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void close() {
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) {}
        stopSelf();
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        cancelCardAnim();
        if (swipeTracker != null) {
            swipeTracker.recycle();
            swipeTracker = null;
        }
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) {}
        if (root != null && wm != null) {
            try { wm.removeView(root); } catch (Exception ignored) {}
            root = null;
        }
        if (webView != null) {
            try {
                webView.stopLoading();
                if (webView.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) webView.getParent())
                            .removeView(webView);
                }
                webView.destroy();
            } catch (Throwable ignored) {
            }
            webView = null;
        }
        main.removeCallbacksAndMessages(null);
        shot = null;
        crop = null;
        scrollFollowOn = false;
        main.removeCallbacks(scrollRetranslateTask);
        A11yService.clearScrollListener(fullScrollListener);
        removeScrollMiniBar();
        fullLineCache.clear();
        super.onDestroy();
    }

    /** 手指圈选层：画轨迹/对角拖选松手出可调节方框，
     *  拖四角对角缩放、拖四边单边、拖框内移动（v2.0）。 */
    private class DrawView extends View {
        private final Path path = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outsidePaint = new Paint();
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final RectF adjust = new RectF();
        private boolean drawing;
        private boolean adjusting;
        // 调节拖动模式：0 无 1 移动 2 左 3 右 4 上 5 下
        // 6 左上 7 右上 8 左下 9 右下；10 框外待确认重圈
        private int dragMode;
        private float lastX, lastY;
        private float downX, downY;
        private boolean cardWasVisible;

        boolean isAdjusting() { return adjusting; }

        DrawView(Context c) {
            super(c);
            // CircleToSearch 风格渐变发光选框（可在主页关闭退回浅蓝细线）
            boolean glow = c.getSharedPreferences("circle_search", Context.MODE_PRIVATE)
                    .getBoolean("glow_border", true);
            paint.setColor(Color.argb(235, 96, 175, 240));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, Ui.dp(c, glow ? 2.6f : 1.5f)));
            if (glow) {
                paint.setShader(new LinearGradient(0, 0,
                        c.getResources().getDisplayMetrics().widthPixels,
                        c.getResources().getDisplayMetrics().heightPixels,
                        Ui.GLOW_COLORS, null, Shader.TileMode.CLAMP));
                paint.setShadowLayer(Ui.dp(c, 8), 0, 0, Color.argb(170, 110, 140, 255));
                setLayerType(LAYER_TYPE_SOFTWARE, null);
            }
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            fillPaint.setColor(Color.argb(26, 96, 175, 240));
            fillPaint.setStyle(Paint.Style.FILL);
            handlePaint.setColor(Color.WHITE);
            handlePaint.setStyle(Paint.Style.FILL);
            handleRing.setColor(Color.rgb(96, 175, 240));
            handleRing.setStyle(Paint.Style.STROKE);
            handleRing.setStrokeWidth(Math.max(1.5f, Ui.dp(c, 1.5f)));
            labelPaint.setColor(Color.WHITE);
            labelPaint.setTextSize(Ui.dp(c, 13));
            labelPaint.setTextAlign(Paint.Align.CENTER);
            labelBg.setColor(Color.argb(215, 15, 55, 95));
            labelBg.setStyle(Paint.Style.FILL);
        }

        void clear() {
            path.reset();
            drawing = false;
            adjusting = false;
            dragMode = 0;
            invalidate();
        }

        void startAdjust(RectF r) {
            RectF target = new RectF(r);
            target.sort();
            adjust.set(target);
            clampAdjust();
            final RectF endRect = new RectF(adjust);
            float pad = Ui.dp(getContext(), 10);
            final RectF startRect = new RectF(
                    endRect.left - pad, endRect.top - pad,
                    endRect.right + pad, endRect.bottom + pad);
            path.reset();
            drawing = false;
            adjusting = true;
            dragMode = 0;
            ValueAnimator snap = ValueAnimator.ofFloat(0f, 1f);
            snap.setDuration(190);
            snap.setInterpolator(new android.view.animation.DecelerateInterpolator());
            snap.addUpdateListener(a -> {
                float t = (Float) a.getAnimatedValue();
                adjust.set(
                        startRect.left + (endRect.left - startRect.left) * t,
                        startRect.top + (endRect.top - startRect.top) * t,
                        startRect.right + (endRect.right - startRect.right) * t,
                        startRect.bottom + (endRect.bottom - startRect.bottom) * t);
                clampAdjust();
                invalidate();
            });
            snap.start();
        }

        RectF adjustRect() {
            return new RectF(adjust);
        }

        private void clampAdjust() {
            float minW = Ui.dp(getContext(), 24);
            float minH = Ui.dp(getContext(), 14);
            adjust.left = Math.max(0, Math.min(adjust.left, getWidth() - minW));
            adjust.top = Math.max(0, Math.min(adjust.top, getHeight() - minH));
            adjust.right = Math.max(adjust.left + minW,
                    Math.min(adjust.right, getWidth()));
            adjust.bottom = Math.max(adjust.top + minH,
                    Math.min(adjust.bottom, getHeight()));
        }

        /** 四角小手柄：浅蓝细线圆角 L 形，不用粗线大圆点；
         *  抓取判定范围不变（44dp），只是画得小而细。 */
        private void drawCorners(Canvas canvas, RectF r, int activeMode) {
            float len = Math.max(Ui.dp(getContext(), 12),
                    Math.min(Ui.dp(getContext(), 18),
                            Math.min(r.width(), r.height()) / 3f));
            float rad = Ui.dp(getContext(), 6);
            float[][] cs = {
                    {r.left, r.top, 1, 1, 6}, {r.right, r.top, -1, 1, 7},
                    {r.left, r.bottom, 1, -1, 8}, {r.right, r.bottom, -1, -1, 9}};
            handleRing.setStrokeCap(Paint.Cap.ROUND);
            handleRing.setStrokeJoin(Paint.Join.ROUND);
            for (float[] c : cs) {
                boolean active = (int) c[4] == activeMode;
                // 白色细描边垫底，深色背景上也看得清
                handleRing.setStrokeWidth(Math.max(2.5f,
                        Ui.dp(getContext(), active ? 3.5f : 3f)));
                handleRing.setColor(Color.argb(200, 255, 255, 255));
                drawCornerPath(canvas, c, len, rad);
                handleRing.setStrokeWidth(Math.max(1.5f,
                        Ui.dp(getContext(), active ? 2.5f : 1.8f)));
                handleRing.setColor(active
                        ? Ui.BLUE : Color.rgb(96, 175, 240));
                drawCornerPath(canvas, c, len, rad);
            }
        }

        private void drawCornerPath(Canvas canvas, float[] c,
                                    float len, float rad) {
            Path p = new Path();
            p.moveTo(c[0] + c[2] * len, c[1]);
            p.lineTo(c[0] + c[2] * rad, c[1]);
            p.quadTo(c[0], c[1], c[0], c[1] + c[3] * rad);
            p.lineTo(c[0], c[1] + c[3] * len);
            canvas.drawPath(p, handleRing);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (adjusting) {
                // 框外再压暗一层，选区一眼分清（框内保持原图亮度对位）
                outsidePaint.setColor(Color.argb(64, 8, 20, 38));
                canvas.drawRect(0, 0, getWidth(), adjust.top, outsidePaint);
                canvas.drawRect(0, adjust.bottom, getWidth(), getHeight(), outsidePaint);
                canvas.drawRect(0, adjust.top, adjust.left, adjust.bottom, outsidePaint);
                canvas.drawRect(adjust.right, adjust.top, getWidth(), adjust.bottom, outsidePaint);
                float boxRad = Ui.dp(getContext(), 10);
                canvas.drawRoundRect(adjust, boxRad, boxRad, fillPaint);
                canvas.drawRoundRect(adjust, boxRad, boxRad, paint);
                drawCorners(canvas, adjust, dragMode);
                // 四边中点手柄：上下左右单边调节
                float[][] mids = {
                        {adjust.centerX(), adjust.top, 4},
                        {adjust.centerX(), adjust.bottom, 5},
                        {adjust.left, adjust.centerY(), 2},
                        {adjust.right, adjust.centerY(), 3}};
                for (float[] m : mids) {
                    boolean active = (int) m[2] == dragMode;
                    float rad = Ui.dp(getContext(), active ? 6 : 4.5f);
                    float hx = Math.max(rad + 2, Math.min(m[0], getWidth() - rad - 2));
                    float hy = Math.max(rad + 2, Math.min(m[1], getHeight() - rad - 2));
                    handlePaint.setColor(active ? Ui.BLUE : Color.WHITE);
                    canvas.drawCircle(hx, hy, rad, handlePaint);
                    handleRing.setStrokeWidth(Math.max(1.5f,
                            Ui.dp(getContext(), 1.5f)));
                    handleRing.setColor(Color.rgb(96, 175, 240));
                    canvas.drawCircle(hx, hy, rad, handleRing);
                }
                if (dragMode >= 1 && dragMode <= 9) {
                    // 拖动中实时显示尺寸，松手前就知道截多大
                    String label = Math.round(adjust.width()) + "×"
                            + Math.round(adjust.height());
                    float tw = labelPaint.measureText(label);
                    float pad = Ui.dp(getContext(), 8);
                    float lh = Ui.dp(getContext(), 24);
                    float cx = Math.max(tw / 2 + pad,
                            Math.min(adjust.centerX(), getWidth() - tw / 2 - pad));
                    float top = adjust.top - lh - Ui.dp(getContext(), 8);
                    if (top < Ui.dp(getContext(), 4)) {
                        top = Math.min(adjust.bottom + Ui.dp(getContext(), 8),
                                getHeight() - lh - Ui.dp(getContext(), 4));
                    }
                    canvas.drawRoundRect(cx - tw / 2 - pad, top,
                            cx + tw / 2 + pad, top + lh,
                            lh / 2, lh / 2, labelBg);
                    canvas.drawText(label, cx,
                            top + lh / 2 + Ui.dp(getContext(), 5), labelPaint);
                }
            } else if (drawing && screenshotMode) {
                // 截图对角拖选：实时方框（从一角拖到对角），
                // 松手进调节；圈选轨迹的包围框同样适用
                float dragRad = Ui.dp(getContext(), 10);
                canvas.drawRoundRect(bounds, dragRad, dragRad, fillPaint);
                canvas.drawRoundRect(bounds, dragRad, dragRad, paint);
                if (bounds.width() > 4 && bounds.height() > 4) {
                    drawCorners(canvas, bounds, 0);
                }
            } else {
                canvas.drawPath(path, paint);
            }
        }

        private int hitMode(float x, float y) {
            // v2.0 根因修复：旧版边按垂距、角按点距比大小，垂距
            // 永远更小，四角被四边抢走，对角拖不动。现在四角优先：
            // 角 44dp 内先判角，再判边，最后框内移动。
            float minSide = Math.min(adjust.width(), adjust.height());
            // 小框保移动：正中心 14dp 内是移动，不然小框处处是角
            if (minSide < Ui.dp(getContext(), 72)
                    && Math.abs(x - adjust.centerX()) <= Ui.dp(getContext(), 14)
                    && Math.abs(y - adjust.centerY()) <= Ui.dp(getContext(), 14)) {
                return 1;
            }
            float cornerT = Math.min(Ui.dp(getContext(), 44),
                    Math.max(Ui.dp(getContext(), 30), minSide * 0.42f));
            int best = 0;
            double bestDist = cornerT;
            float[][] corners = {
                    {adjust.left, adjust.top, 6}, {adjust.right, adjust.top, 7},
                    {adjust.left, adjust.bottom, 8}, {adjust.right, adjust.bottom, 9}};
            for (float[] c : corners) {
                double d = Math.hypot(x - c[0], y - c[1]);
                if (d < bestDist) { bestDist = d; best = (int) c[2]; }
            }
            // 边中点离手指比角更近时判边（小框中点在角判定圈内，
            // 不然小框的边永远抓不到）；抓角本身时角距更小不受影响
            float[][] mids = {
                    {adjust.centerX(), adjust.top, 4},
                    {adjust.centerX(), adjust.bottom, 5},
                    {adjust.left, adjust.centerY(), 2},
                    {adjust.right, adjust.centerY(), 3}};
            for (float[] m : mids) {
                double d = Math.hypot(x - m[0], y - m[1]);
                if (d <= Ui.dp(getContext(), 20) && d < bestDist) {
                    return (int) m[2];
                }
            }
            if (best != 0) return best;
            // 四边：垂距 28dp 内，且投影落在边段中段（两端归角）
            float edgeT = Math.min(Ui.dp(getContext(), 28),
                    Math.max(Ui.dp(getContext(), 20), minSide * 0.35f));
            float endInset = Math.min(Ui.dp(getContext(), 20), minSide / 4f);
            boolean inX = x >= adjust.left + endInset
                    && x <= adjust.right - endInset;
            boolean inY = y >= adjust.top + endInset
                    && y <= adjust.bottom - endInset;
            float[][] edges = {
                    {Math.abs(x - adjust.left), 2}, {Math.abs(x - adjust.right), 3},
                    {Math.abs(y - adjust.top), 4}, {Math.abs(y - adjust.bottom), 5}};
            boolean[] edgeOk = {inY, inY, inX, inX};
            bestDist = edgeT;
            for (int i = 0; i < edges.length; i++) {
                if (edgeOk[i] && edges[i][0] < bestDist) {
                    bestDist = edges[i][0];
                    best = (int) edges[i][1];
                }
            }
            if (best != 0) return best;
            if (adjust.contains(x, y)) return 1;
            return 0;
        }

        /** 一次拖动增量：角同时动两边（对角缩放），边动单边，
         *  框内整体移动；全部夹在屏内、保最小尺寸。增量式应用，
         *  顶到边界反向拖立刻跟手，不用先把手指拖回来。 */
        private void applyDrag(float dx, float dy) {
            float minW = Ui.dp(getContext(), 24);
            float minH = Ui.dp(getContext(), 14);
            switch (dragMode) {
                case 1:
                    float mx = Math.max(-adjust.left,
                            Math.min(dx, getWidth() - adjust.right));
                    float my = Math.max(-adjust.top,
                            Math.min(dy, getHeight() - adjust.bottom));
                    adjust.offset(mx, my);
                    break;
                case 2: case 6: case 8:
                    adjust.left = Math.max(0,
                            Math.min(adjust.left + dx, adjust.right - minW));
                    if (dragMode == 6) {
                        adjust.top = Math.max(0, Math.min(
                                adjust.top + dy, adjust.bottom - minH));
                    } else if (dragMode == 8) {
                        adjust.bottom = Math.min(getHeight(), Math.max(
                                adjust.bottom + dy, adjust.top + minH));
                    }
                    break;
                case 3: case 7: case 9:
                    adjust.right = Math.min(getWidth(),
                            Math.max(adjust.right + dx, adjust.left + minW));
                    if (dragMode == 7) {
                        adjust.top = Math.max(0, Math.min(
                                adjust.top + dy, adjust.bottom - minH));
                    } else if (dragMode == 9) {
                        adjust.bottom = Math.min(getHeight(), Math.max(
                                adjust.bottom + dy, adjust.top + minH));
                    }
                    break;
                case 4:
                    adjust.top = Math.max(0,
                            Math.min(adjust.top + dy, adjust.bottom - minH));
                    break;
                case 5:
                    adjust.bottom = Math.min(getHeight(),
                            Math.max(adjust.bottom + dy, adjust.top + minH));
                    break;
                default:
                    break;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_POINTER_DOWN:
                    // 第二根手指落下取消本次圈选/调节，防轨迹跳变误裁
                    drawing = false;
                    dragMode = 0;
                    path.reset();
                    if (!adjusting) showTop(true);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    cardWasVisible = card != null
                            && card.getVisibility() == View.VISIBLE;
                    if (adjusting) {
                        dragMode = hitMode(x, y);
                        lastX = x;
                        lastY = y;
                        if (dragMode != 0) {
                            // 抓中立刻震一下+手柄变色，知道抓的是角还是边
                            performHapticFeedback(
                                    HapticFeedbackConstants.VIRTUAL_KEY);
                            invalidate();
                            return true;
                        }
                        // 框外落手先不丢框：拖够 12dp 才真重圈，
                        // 误点一下松手方框还在（旧版一碰框外就没了）
                        dragMode = 10;
                        return true;
                    }
                    if (card != null) card.setVisibility(View.GONE);
                    if (adjustBar != null) adjustBar.setVisibility(View.GONE);
                    path.reset();
                    path.moveTo(x, y);
                    bounds.set(x, y, x, y);
                    drawing = true;
                    showTop(false); // 画圈时顶部条让开，顶部内容也能圈
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() > 1) return true;
                    if (adjusting && dragMode == 10) {
                        if (Math.hypot(x - downX, y - downY)
                                > Ui.dp(getContext(), 12)) {
                            adjusting = false;
                            dragMode = 0;
                            // 卡片外拖动=重新选取：卡片和操作行都缩回
                            if (card != null) card.setVisibility(View.GONE);
                            if (adjustBar != null) {
                                adjustBar.setVisibility(View.GONE);
                            }
                            showTop(false);
                            path.reset();
                            path.moveTo(downX, downY);
                            path.lineTo(x, y);
                            bounds.set(downX, downY, downX, downY);
                            bounds.union(x, y);
                            drawing = true;
                            invalidate();
                        }
                        return true;
                    }
                    if (adjusting && dragMode != 0) {
                        // 历史采样点逐个应用：快速拖动不丢点、跟手不跳
                        for (int i = 0; i < e.getHistorySize(); i++) {
                            float hx = e.getHistoricalX(i);
                            float hy = e.getHistoricalY(i);
                            applyDrag(hx - lastX, hy - lastY);
                            lastX = hx;
                            lastY = hy;
                        }
                        applyDrag(x - lastX, y - lastY);
                        lastX = x;
                        lastY = y;
                        invalidate();
                    } else if (drawing) {
                        for (int i = 0; i < e.getHistorySize(); i++) {
                            float hx = e.getHistoricalX(i);
                            float hy = e.getHistoricalY(i);
                            path.lineTo(hx, hy);
                            bounds.union(hx, hy);
                        }
                        path.lineTo(x, y);
                        bounds.union(x, y);
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (adjusting && dragMode == 10) {
                        dragMode = 0; // 框外误点：方框原样保留
                        invalidate();
                        return true;
                    }
                    if (adjusting && dragMode != 0) {
                        dragMode = 0;
                        onAdjustChanged(new RectF(adjust));
                        invalidate();
                        return true;
                    }
                    if (!drawing) return true;
                    drawing = false;
                    // 高度门槛放宽：圈单行小字高度常不到 28dp，
                    // 原门槛会反复报“圈大一点”白折腾
                    if (bounds.width() >= Ui.dp(getContext(), 24)
                            && bounds.height() >= Ui.dp(getContext(), 14)) {
                        if (screenshotMode) {
                            // 先圈选 → 自适应方框 → 调节后保存/分享
                            enterAdjust(new RectF(bounds));
                        } else {
                            onCircled(new RectF(bounds), getWidth(), getHeight());
                        }
                    } else if (cardWasVisible && lastRect != null) {
                        // 卡片外轻点没拖选：卡片缩回，方框继续可调
                        cardWasVisible = false;
                        enterAdjust(new RectF(lastRect));
                        return true;
                    } else {
                        // 轨迹留 0.6 秒让人看清圈小了，再清；顶部条回来
                        showTop(true);
                        toast("圈大一点再松手");
                        main.postDelayed(() -> {
                            if (!drawing && !adjusting) {
                                path.reset();
                                invalidate();
                            }
                        }, 600);
                        invalidate();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }
}
