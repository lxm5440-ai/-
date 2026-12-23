package com.xlm.circlesearch;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 主页：Material 3 + CircleToSearch 风格（浅/深色自适应）。
 * 顶部渐变 Hero 卡 + 3 宫格快捷入口 + 多识图引擎 + 外观定制 + 多入口触发 + 翻译设置。
 */
public class MainActivity extends Activity {
    private TextView badgeOverlay;
    private TextView badgeA11y;
    private TextView badgeBattery;
    private TextView badgeBar;
    private Button barBtn;
    private EditText keyInput;
    private TextView keyStatus;
    private LinearLayout root;

    private Button[] searchBtns;
    private static final String[] SEARCH_MODES = {
            Net.SEARCH_AUTO, Net.SEARCH_LENS, Net.SEARCH_BING,
            Net.SEARCH_YANDEX, Net.SEARCH_TINEYE};
    private static final String[] SEARCH_LABELS = {
            "自动", "Lens", "必应", "Yandex", "TinEye"};

    private Button[] sbZoneBtns;
    private static final String[] SB_ZONES = {
            A11yService.ZONE_FULL, A11yService.ZONE_RIGHT, A11yService.ZONE_LEFT};
    private static final String[] SB_ZONE_LABELS = {
            "整条状态栏", "右侧电量信号区", "左侧时间区"};

    private Button[] themeBtns;
    private static final String[] THEME_MODES = {
            Ui.THEME_AUTO, Ui.THEME_LIGHT, Ui.THEME_DARK};
    private static final String[] THEME_LABELS = {
            "跟随系统", "浅色", "深色"};

    private Button[] engineBtns;
    private static final String[] ENGINE_MODES = {
            Net.MODE_AUTO, Net.MODE_ZHIPU, Net.MODE_YOUDAO, Net.MODE_BING,
            Net.MODE_MYMEMORY, Net.MODE_GOOGLE, Net.MODE_LENS};
    private static final String[] ENGINE_LABELS = {
            "自动", "智谱", "有道", "必应", "MyMemory", "谷歌", "Lens"};

    private final Handler barApplyHandler = new Handler(Looper.getMainLooper());
    private final Runnable barApplyRunnable = () -> {
        if (BarService.running) safeStartBar();
    };

    private SharedPreferences prefs() {
        return getSharedPreferences("circle_search", MODE_PRIVATE);
    }

    /** 启动前台服务兜底：被系统拦时明说，不崩。 */
    private boolean safeStartBar() {
        try {
            startForegroundService(new Intent(this, BarService.class));
            return true;
        } catch (Exception e) {
            toast("长条启动被系统拦下，稍后再试");
            return false;
        }
    }

    /** 打开系统设置页兜底：个别 ROM 没有对应页面时不崩。 */
    private void safeStartActivity(Intent intent, String failText) {
        try {
            startActivity(intent);
        } catch (Exception e) {
            toast(failText);
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.bg(this));
        scroll.setVerticalScrollBarEnabled(false);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 22),
                Ui.dp(this, 16), Ui.dp(this, 32));
        scroll.addView(root);

        // 1. Hero 顶部渐变卡片（CircleToSearch 视觉核心）
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Ui.heroGradient(this, 28));
        hero.setPadding(Ui.dp(this, 20), Ui.dp(this, 20),
                Ui.dp(this, 20), Ui.dp(this, 18));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        GradientDrawable orb = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, Ui.GLOW_COLORS);
        orb.setShape(GradientDrawable.OVAL);
        titleRow.addView(dot, new LinearLayout.LayoutParams(
                Ui.dp(this, 34), Ui.dp(this, 34)));
        dot.setBackground(orb);

        LinearLayout titleTexts = new LinearLayout(this);
        titleTexts.setOrientation(LinearLayout.VERTICAL);
        titleTexts.setPadding(Ui.dp(this, 12), 0, 0, 0);
        TextView appTitle = Ui.text(this, "圈搜 CircleSearch", 22, Ui.ink(this), true);
        TextView appSub = Ui.text(this, "多引擎识图 · 离线 SmartScan · 全屏原位翻译",
                12.5f, Ui.muted(this), false);
        titleTexts.addView(appTitle);
        titleTexts.addView(appSub);
        titleRow.addView(titleTexts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView verBadge = Ui.badge(this, "v3.0", true);
        titleRow.addView(verBadge);
        hero.addView(titleRow);

        // 状态徽章横排
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = Ui.dp(this, 14);
        badgeOverlay = Ui.badge(this, "悬浮窗", false);
        badgeA11y = Ui.badge(this, "无障碍", false);
        badgeBattery = Ui.badge(this, "电池", false);
        badgeBar = Ui.badge(this, "长条", false);
        TextView[] allBadges = {badgeOverlay, badgeA11y, badgeBattery, badgeBar};
        for (int i = 0; i < allBadges.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = Ui.dp(this, 6);
            badges.addView(allBadges[i], lp);
        }
        hero.addView(badges, bLp);
        root.addView(hero);

        // 2. 快捷动作 3 宫格（圈选 / 截图 / 拍照识图）
        LinearLayout quickGrid = new LinearLayout(this);
        quickGrid.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        qgLp.topMargin = Ui.dp(this, 14);
        quickGrid.addView(quickTile("圈选搜索", "即刻圈屏搜译", true, v -> launchCircle(false)),
                tileLp(0));
        quickGrid.addView(quickTile("自由截图", "可调方框保存", false, v -> launchCircle(true)),
                tileLp(Ui.dp(this, 8)));
        quickGrid.addView(quickTile("拍照识图", "调用相机搜图", false, v -> launchCameraSearch()),
                tileLp(Ui.dp(this, 8)));
        root.addView(quickGrid, qgLp);

        // 3. 识图引擎卡
        LinearLayout searchCard = card("以图搜图引擎");
        searchCard.addView(Ui.text(this,
                "自动模式优先 Google Lens，不通自动切国内直连必应；也可手动指定 Yandex / TinEye。",
                12.5f, Ui.muted(this), false));
        LinearLayout sRow = new LinearLayout(this);
        sRow.setOrientation(LinearLayout.HORIZONTAL);
        searchBtns = new Button[SEARCH_MODES.length];
        for (int i = 0; i < SEARCH_MODES.length; i++) {
            final String mode = SEARCH_MODES[i];
            Button b = Ui.chipButton(this, SEARCH_LABELS[i], false);
            b.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
            b.setOnClickListener(v -> {
                prefs().edit().putString("search_engine", mode).apply();
                toast("默认识图引擎：" + SEARCH_LABELS[iIndexOf(SEARCH_MODES, mode)]);
                refresh();
            });
            searchBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 5);
            sRow.addView(b, lp);
        }
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = Ui.dp(this, 10);
        searchCard.addView(sRow, srLp);
        addSwitch(searchCard, "上传前确认", "防止误触上传敏感截图", "confirm_upload", false);
        addSwitch(searchCard, "默认桌面版结果页", "使用 Desktop UA 显示完整结果", "desktop_ua", false);

        // 4. 外观与浮层定制卡
        LinearLayout uiCard = card("外观与浮层");
        LinearLayout tRow = new LinearLayout(this);
        tRow.setOrientation(LinearLayout.HORIZONTAL);
        themeBtns = new Button[THEME_MODES.length];
        for (int i = 0; i < THEME_MODES.length; i++) {
            final String m = THEME_MODES[i];
            Button b = Ui.chipButton(this, THEME_LABELS[i], false);
            b.setOnClickListener(v -> {
                prefs().edit().putString("dark_mode", m).apply();
                buildUi();
                refresh();
            });
            themeBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 8);
            tRow.addView(b, lp);
        }
        uiCard.addView(tRow);
        addSwitch(uiCard, "渐变发光选框", "CircleToSearch 风格青蓝紫描边", "glow_border", true);
        addSlider(uiCard, "结果卡最大高度", "card_max_h_pct", 78, 50, 45, "% 屏高", false);

        // 5. 触发方式卡（右下角长条 + 磁贴 + 系统默认助手）
        LinearLayout barCard = card("触发方式");
        barBtn = Ui.button(this, "开启右下角长条", true);
        barBtn.setOnClickListener(v -> {
            if (BarService.running) {
                prefs().edit().putBoolean("bar_on", false).apply();
                stopService(new Intent(this, BarService.class));
                toast("长条已关闭");
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    toast("先开悬浮窗权限");
                    return;
                }
                requestNotify();
                if (safeStartBar()) {
                    toast("长条已开启，长按右下角长条圈选");
                }
            }
            refreshSoon();
        });
        barCard.addView(barBtn);
        addSlider(barCard, "距右", "bar_right_dp", 4, 20, 0, " dp", true);
        addSlider(barCard, "长度", "bar_width_pct", 26, 29, 16, "% 屏宽", true);
        addSlider(barCard, "距底", "bar_bottom_dp", 2, 20, 0, " dp", true);

        // 状态栏双击触发（需无障碍截屏已开启，下滑自动拉通知栏/快捷设置）
        LinearLayout sbRow = new LinearLayout(this);
        sbRow.setOrientation(LinearLayout.HORIZONTAL);
        sbRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout sbTexts = new LinearLayout(this);
        sbTexts.setOrientation(LinearLayout.VERTICAL);
        sbTexts.addView(Ui.text(this, "双击顶部状态栏触发", 14, Ui.ink(this), true));
        sbTexts.addView(Ui.text(this, "依赖无障碍服务；从热区下滑仍可拉通知栏/快捷设置",
                12, Ui.muted(this), false));
        sbRow.addView(sbTexts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sbSw = new Switch(this);
        sbSw.setChecked(prefs().getBoolean(A11yService.PREF_SB_ENABLE, true));
        sbSw.setOnCheckedChangeListener((v, checked) -> {
            prefs().edit().putBoolean(A11yService.PREF_SB_ENABLE, checked).apply();
            A11yService.refreshStatusBarOverlay();
            if (checked && A11yService.instance == null) {
                toast("请先开启「无障碍截屏」服务");
            }
        });
        sbRow.addView(sbSw);
        LinearLayout.LayoutParams sbrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sbrLp.topMargin = Ui.dp(this, 14);
        barCard.addView(sbRow, sbrLp);

        LinearLayout sbZoneRow = new LinearLayout(this);
        sbZoneRow.setOrientation(LinearLayout.HORIZONTAL);
        sbZoneBtns = new Button[SB_ZONES.length];
        for (int i = 0; i < SB_ZONES.length; i++) {
            final String z = SB_ZONES[i];
            Button b = Ui.chipButton(this, SB_ZONE_LABELS[i], false);
            b.setTextSize(12);
            b.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
            b.setOnClickListener(v -> {
                prefs().edit().putString(A11yService.PREF_SB_ZONE, z).apply();
                A11yService.refreshStatusBarOverlay();
                refresh();
            });
            sbZoneBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 6);
            sbZoneRow.addView(b, lp);
        }
        LinearLayout.LayoutParams sbzLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sbzLp.topMargin = Ui.dp(this, 8);
        barCard.addView(sbZoneRow, sbzLp);

        int curSbW = Math.max(15, Math.min(45, prefs().getInt(A11yService.PREF_SB_WIDTH_PCT, 28)));
        final TextView sbWLab = Ui.text(this, "左右热区长度：" + curSbW + "% 屏宽（调窄避开中间胶囊）",
                13f, Ui.ink(this), false);
        sbWLab.setPadding(0, Ui.dp(this, 10), 0, 0);
        barCard.addView(sbWLab);
        SeekBar sbWSeek = new SeekBar(this);
        sbWSeek.setPadding(Ui.dp(this, 14), Ui.dp(this, 6),
                Ui.dp(this, 14), Ui.dp(this, 4));
        sbWSeek.setMax(30); // 15% ~ 45%
        sbWSeek.setProgress(curSbW - 15);
        sbWSeek.setProgressTintList(ColorStateList.valueOf(Ui.primary(this)));
        sbWSeek.setThumbTintList(ColorStateList.valueOf(Ui.primary(this)));
        sbWSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean user) {
                int pct = v + 15;
                sbWLab.setText("左右热区长度：" + pct + "% 屏宽（调窄避开中间胶囊）");
                prefs().edit().putInt(A11yService.PREF_SB_WIDTH_PCT, pct).apply();
                A11yService.refreshStatusBarOverlay();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        barCard.addView(sbWSeek);

        LinearLayout sbpRow = new LinearLayout(this);
        sbpRow.setOrientation(LinearLayout.HORIZONTAL);
        sbpRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout sbpTexts = new LinearLayout(this);
        sbpTexts.setOrientation(LinearLayout.VERTICAL);
        sbpTexts.addView(Ui.text(this, "高亮显示状态栏热区", 13.5f, Ui.ink(this), false));
        sbpTexts.addView(Ui.text(this, "调试定位用，用完可关闭恢复全透明", 11.5f, Ui.muted(this), false));
        sbpRow.addView(sbpTexts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sbpSw = new Switch(this);
        sbpSw.setChecked(prefs().getBoolean(A11yService.PREF_SB_PREVIEW, false));
        sbpSw.setOnCheckedChangeListener((v, checked) -> {
            prefs().edit().putBoolean(A11yService.PREF_SB_PREVIEW, checked).apply();
            A11yService.refreshStatusBarOverlay();
        });
        sbpRow.addView(sbpSw);
        LinearLayout.LayoutParams sbprLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sbprLp.topMargin = Ui.dp(this, 8);
        barCard.addView(sbpRow, sbprLp);

        Button assistBtn = Ui.button(this, "设为系统默认数字助手", false);
        assistBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
            } catch (Exception e) {
                toast("请在系统设置 → 应用 → 默认应用 → 数字助手中选择「圈搜」");
            }
        });
        addBtn(barCard, assistBtn);
        TextView tileHint = Ui.text(this,
                "快捷设置磁贴：下拉控制中心 → 编辑按钮 → 添加「圈搜」即可一键唤起。",
                12.5f, Ui.muted(this), false);
        tileHint.setPadding(0, Ui.dp(this, 8), 0, 0);
        barCard.addView(tileHint);

        // 6. 权限卡
        LinearLayout perm = card("系统权限");
        Button overlayBtn = Ui.button(this, "开启悬浮窗", false);
        overlayBtn.setOnClickListener(v -> safeStartActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())),
                "打不开悬浮窗设置，请去系统设置 → 应用 → 圈搜"));
        perm.addView(overlayBtn);
        Button a11yBtn = Ui.button(this, "开启无障碍截屏", false);
        a11yBtn.setOnClickListener(v -> safeStartActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                "打不开无障碍设置，请去系统设置里找无障碍"));
        addBtn(perm, a11yBtn);
        TextView a11yHint = Ui.text(this,
                "开关灰色点不了：设置 → 应用 → 圈搜 → 右上角三点 → 允许受限设置",
                12.5f, Ui.muted(this), false);
        a11yHint.setPadding(0, Ui.dp(this, 6), 0, 0);
        perm.addView(a11yHint);
        Button batteryBtn = Ui.button(this, "电池设为不受限", false);
        batteryBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                toast("打不开应用设置，请手动去设置 → 应用 → 圈搜");
            }
        });
        addBtn(perm, batteryBtn);

        // 7. 翻译密钥与引擎卡
        LinearLayout keyCard = card("翻译密钥（可选）");
        keyCard.addView(Ui.text(this,
                "不填也能译（有道/必应/MyMemory/谷歌免密钥，有道国内直连）；密钥用 AndroidKeyStore 加密存本机。",
                12.5f, Ui.muted(this), false));
        keyInput = new EditText(this);
        keyInput.setHint("粘贴智谱 API 密钥");
        keyInput.setHintTextColor(Ui.muted(this));
        keyInput.setTextColor(Ui.ink(this));
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setBackground(Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.7f, Ui.BTN_R, this));
        keyInput.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams kiLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        kiLp.topMargin = Ui.dp(this, 10);
        keyCard.addView(keyInput, kiLp);
        keyStatus = Ui.text(this, "", 12.5f, Ui.muted(this), false);
        keyStatus.setPadding(0, Ui.dp(this, 6), 0, 0);
        keyCard.addView(keyStatus);
        LinearLayout keyRow = new LinearLayout(this);
        Button saveKey = Ui.button(this, "保存密钥", true);
        saveKey.setOnClickListener(v -> {
            String k = keyInput.getText().toString().trim();
            if (k.isEmpty()) {
                toast("先粘贴密钥");
                return;
            }
            if (KeyVault.save(this, k)) {
                keyInput.setText("");
                toast("密钥已加密保存");
            } else {
                toast("保存失败，再试一次");
            }
            refresh();
        });
        Button clearKey = Ui.button(this, "删除密钥", false);
        clearKey.setOnClickListener(v -> {
            KeyVault.clear(this);
            toast("密钥已删除");
            refresh();
        });
        keyRow.addView(saveKey, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(this, 10);
        keyRow.addView(clearKey, clp);
        LinearLayout.LayoutParams krLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        krLp.topMargin = Ui.dp(this, 10);
        keyCard.addView(keyRow, krLp);

        LinearLayout engineCard = card("翻译引擎");
        engineCard.addView(Ui.text(this,
                "自动：智谱 → 有道 → 必应 → MyMemory → 谷歌 → Lens。手动选哪路只走哪路。",
                12.5f, Ui.muted(this), false));
        LinearLayout engineRow = new LinearLayout(this);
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
            Button b = Ui.chipButton(this, ENGINE_LABELS[i], false);
            b.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8));
            b.setOnClickListener(v -> {
                prefs().edit().putString("translate_engine", mode).apply();
                toast("翻译引擎：" + ENGINE_LABELS[iIndexOf(ENGINE_MODES, mode)]);
                refresh();
            });
            engineBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 4 > 0) lp.leftMargin = Ui.dp(this, 6);
            row.addView(b, lp);
        }
        LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        erLp.topMargin = Ui.dp(this, 10);
        engineCard.addView(engineRow, erLp);

        TextView note = Ui.text(this,
                "识图直传所选搜索引擎，无第三方图床；OCR 与 SmartScan 均在本机离线完成。",
                12.5f, Ui.muted(this), false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8), 0);
        root.addView(note);

        setContentView(scroll);
    }

    private LinearLayout quickTile(String title, String sub, boolean primary,
                                   View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setBackground(primary
                ? Ui.round(Ui.primary(this), 20, this)
                : Ui.cardDrawable(this));
        tile.setPadding(Ui.dp(this, 14), Ui.dp(this, 14),
                Ui.dp(this, 12), Ui.dp(this, 14));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setOnClickListener(click);
        tile.addView(Ui.text(this, title, 14.5f,
                primary ? Ui.onPrimary(this) : Ui.ink(this), true));
        TextView st = Ui.text(this, sub, 11.5f,
                primary ? Ui.onPrimary(this) : Ui.muted(this), false);
        st.setAlpha(primary ? 0.85f : 1f);
        st.setPadding(0, Ui.dp(this, 3), 0, 0);
        tile.addView(st);
        return tile;
    }

    private LinearLayout.LayoutParams tileLp(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private void launchCircle(boolean screenshotOnly) {
        if (!Settings.canDrawOverlays(this)) {
            toast("先开悬浮窗权限");
            return;
        }
        BarService.hideTemporarily(3500);
        Intent circle = new Intent(this, CircleService.class);
        circle.putExtra("delay_ms", 900L);
        if (screenshotOnly) circle.putExtra("mode", "screenshot");
        try {
            startService(circle);
        } catch (Exception e) {
            toast("唤起圈选失败，请重试");
            return;
        }
        goHome();
    }

    private void launchCameraSearch() {
        if (!Settings.canDrawOverlays(this)) {
            toast("先开悬浮窗权限");
            return;
        }
        safeStartActivity(new Intent(this, CameraSearchActivity.class),
                "打不开拍照识图，请重试");
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.cardDrawable(this));
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 12);
        root.addView(c, lp);
        if (title != null) {
            TextView t = Ui.text(this, title, 15.5f, Ui.ink(this), true);
            t.setPadding(0, 0, 0, Ui.dp(this, 8));
            c.addView(t);
        }
        return c;
    }

    private void addBtn(LinearLayout parent, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 8);
        parent.addView(b, lp);
    }

    private void addSwitch(LinearLayout parent, String title, String sub,
                           String prefKey, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, title, 14, Ui.ink(this), false));
        texts.addView(Ui.text(this, sub, 12, Ui.muted(this), false));
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(prefs().getBoolean(prefKey, def));
        sw.setOnCheckedChangeListener((v, checked) ->
                prefs().edit().putBoolean(prefKey, checked).apply());
        row.addView(sw);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(this, 12);
        parent.addView(row, rlp);
    }

    private void addSlider(LinearLayout parent, String label, String pref,
                           int def, int max, int offset, String unit, boolean updateBar) {
        int cur = prefs().getInt(pref, pref.equals("bar_width_pct")
                ? prefs().getInt("bar_height_pct", def) : def);
        final TextView lab = Ui.text(this, label + "：" + cur + unit,
                13.5f, Ui.ink(this), false);
        lab.setPadding(0, Ui.dp(this, 12), 0, 0);
        parent.addView(lab);
        SeekBar seek = new SeekBar(this);
        seek.setPadding(Ui.dp(this, 14), Ui.dp(this, 6),
                Ui.dp(this, 14), Ui.dp(this, 4));
        seek.setMax(max);
        seek.setProgress(Math.max(0, Math.min(max, cur - offset)));
        seek.setProgressTintList(ColorStateList.valueOf(Ui.primary(this)));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.primary(this)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean user) {
                lab.setText(label + "：" + (v + offset) + unit);
                prefs().edit().putInt(pref, v + offset).apply();
                if (updateBar) applyBarIfRunning();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        parent.addView(seek);
    }

    private static int iIndexOf(String[] arr, String val) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].equals(val)) return i;
        }
        return 0;
    }

    private void goHome() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(home);
        } catch (Exception ignored) {
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void requestNotify() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void applyBarIfRunning() {
        barApplyHandler.removeCallbacks(barApplyRunnable);
        barApplyHandler.postDelayed(barApplyRunnable, 150);
    }

    private void refreshSoon() {
        new Handler(getMainLooper()).postDelayed(this::refresh, 400);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void styleBadge(TextView t, String name, boolean on) {
        t.setText((on ? "● " : "○ ") + name);
        t.setTextColor(on ? Ui.primary(this) : Ui.muted(this));
        t.setBackground(Ui.roundStroke(
                on ? Ui.primarySoft(this) : Ui.chipBg(this),
                on ? Color.argb(90, 66, 133, 244) : Ui.border(this),
                0.6f, Ui.PILL_R, this));
    }

    private void refresh() {
        boolean overlay = Settings.canDrawOverlays(this);
        boolean a11y = A11yService.instance != null;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batteryFree = pm != null
                && pm.isIgnoringBatteryOptimizations(getPackageName());

        styleBadge(badgeOverlay, "悬浮窗", overlay);
        styleBadge(badgeA11y, "无障碍", a11y);
        styleBadge(badgeBattery, "电池", batteryFree);
        styleBadge(badgeBar, "长条", BarService.running);

        barBtn.setText(BarService.running ? "关闭右下角长条" : "开启右下角长条");
        keyStatus.setText(KeyVault.has(this)
                ? "已保存智谱密钥，自动模式优先走智谱"
                : "未填密钥，自动模式走有道→必应→MyMemory→谷歌");

        String curSearch = SearchCoordinator.currentMode(this);
        for (int i = 0; i < searchBtns.length; i++) {
            boolean on = SEARCH_MODES[i].equals(curSearch);
            searchBtns[i].setBackground(on
                    ? Ui.round(Ui.primary(this), Ui.PILL_R, this)
                    : Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.PILL_R, this));
            searchBtns[i].setTextColor(on ? Ui.onPrimary(this) : Ui.ink(this));
        }

        if (sbZoneBtns != null) {
            String curZone = prefs().getString(A11yService.PREF_SB_ZONE, A11yService.ZONE_FULL);
            for (int i = 0; i < sbZoneBtns.length; i++) {
                boolean on = SB_ZONES[i].equals(curZone);
                sbZoneBtns[i].setBackground(on
                        ? Ui.round(Ui.primary(this), Ui.PILL_R, this)
                        : Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.PILL_R, this));
                sbZoneBtns[i].setTextColor(on ? Ui.onPrimary(this) : Ui.ink(this));
            }
        }

        String curTheme = Ui.themeMode(this);
        for (int i = 0; i < themeBtns.length; i++) {
            boolean on = THEME_MODES[i].equals(curTheme);
            themeBtns[i].setBackground(on
                    ? Ui.round(Ui.primary(this), Ui.PILL_R, this)
                    : Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.PILL_R, this));
            themeBtns[i].setTextColor(on ? Ui.onPrimary(this) : Ui.ink(this));
        }

        String curEng = prefs().getString("translate_engine", Net.MODE_AUTO);
        for (int i = 0; i < engineBtns.length; i++) {
            boolean on = ENGINE_MODES[i].equals(curEng);
            engineBtns[i].setBackground(on
                    ? Ui.round(Ui.primary(this), Ui.PILL_R, this)
                    : Ui.roundStroke(Ui.chipBg(this), Ui.border(this), 0.6f, Ui.PILL_R, this));
            engineBtns[i].setTextColor(on ? Ui.onPrimary(this) : Ui.ink(this));
        }
    }
}
