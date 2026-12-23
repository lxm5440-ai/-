package com.xlm.circlesearch;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.TextView;

/**
 * Material 3 风格主题与组件工厂（参考 CircleToSearch 视觉风格）：
 * 支持跟随系统 / 浅色 / 深色三档，统一圆角卡片、描边与渐变发光色。
 * 保留原有静态常量与方法签名以兼容全部现有调用。
 */
final class Ui {
    // 兼容旧常量的默认浅色基准
    static final int BLUE = Color.rgb(66, 133, 244);
    static final int INK = Color.rgb(28, 32, 42);
    static final int MUTED = Color.rgb(104, 114, 130);
    static final int BG = Color.rgb(243, 246, 252);
    static final int CHIP = Color.rgb(230, 238, 252);
    static final float CARD_R = 24f; // M3 大圆角卡片
    static final float BTN_R = 16f;  // 按钮/输入框/标签
    static final float PILL_R = 999f;

    // CircleToSearch 标志性青蓝→紫→粉渐变色
    static final int[] GLOW_COLORS = new int[]{
            Color.rgb(66, 133, 244),  // Blue
            Color.rgb(122, 108, 240), // Indigo-Violet
            Color.rgb(198, 106, 214), // Orchid
            Color.rgb(66, 198, 245)   // Cyan
    };

    static final String THEME_AUTO = "auto";
    static final String THEME_LIGHT = "light";
    static final String THEME_DARK = "dark";

    private Ui() {}

    static String themeMode(Context c) {
        return c.getSharedPreferences("circle_search", Context.MODE_PRIVATE)
                .getString("dark_mode", THEME_AUTO);
    }

    static boolean isDark(Context c) {
        String mode = themeMode(c);
        if (THEME_DARK.equals(mode)) return true;
        if (THEME_LIGHT.equals(mode)) return false;
        int mask = c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    static int bg(Context c) {
        return isDark(c) ? Color.rgb(18, 19, 26) : Color.rgb(243, 246, 252);
    }

    static int cardBg(Context c) {
        return isDark(c) ? Color.rgb(28, 30, 40) : Color.WHITE;
    }

    static int cardBgElevated(Context c) {
        return isDark(c) ? Color.rgb(36, 39, 52) : Color.rgb(247, 249, 255);
    }

    static int chipBg(Context c) {
        return isDark(c) ? Color.rgb(42, 47, 64) : Color.rgb(230, 238, 252);
    }

    static int primary(Context c) {
        return isDark(c) ? Color.rgb(138, 180, 248) : Color.rgb(43, 108, 224);
    }

    static int onPrimary(Context c) {
        return isDark(c) ? Color.rgb(12, 24, 48) : Color.WHITE;
    }

    static int primarySoft(Context c) {
        return isDark(c) ? Color.rgb(38, 56, 92) : Color.rgb(218, 233, 255);
    }

    static int ink(Context c) {
        return isDark(c) ? Color.rgb(234, 238, 246) : Color.rgb(26, 31, 44);
    }

    static int muted(Context c) {
        return isDark(c) ? Color.rgb(154, 162, 178) : Color.rgb(100, 110, 128);
    }

    static int border(Context c) {
        return isDark(c) ? Color.argb(45, 255, 255, 255) : Color.argb(22, 26, 31, 44);
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(int color, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static GradientDrawable roundStroke(int color, int strokeColor,
                                        float strokeDp, float radiusDp, Context c) {
        GradientDrawable g = round(color, radiusDp, c);
        g.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        return g;
    }

    static GradientDrawable cardDrawable(Context c) {
        return roundStroke(cardBg(c), border(c), 0.75f, CARD_R, c);
    }

    static GradientDrawable heroGradient(Context c, float radiusDp) {
        int[] colors = isDark(c)
                ? new int[]{Color.rgb(34, 48, 86), Color.rgb(54, 38, 82)}
                : new int[]{Color.rgb(220, 234, 255), Color.rgb(238, 226, 255)};
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors);
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 0.8f)),
                isDark(c) ? Color.argb(70, 138, 180, 248) : Color.argb(50, 66, 133, 244));
        return g;
    }

    static GradientDrawable pill(int color, Context c) {
        return round(color, PILL_R, c);
    }

    static TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    static TextView badge(Context c, String s, boolean active) {
        TextView t = text(c, s, 12,
                active ? primary(c) : muted(c), active);
        t.setBackground(roundStroke(
                active ? primarySoft(c) : chipBg(c),
                active ? Color.argb(90, 66, 133, 244) : border(c),
                0.6f, PILL_R, c));
        t.setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
        t.setMaxLines(1);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTextColor(primary ? onPrimary(c) : primary(c));
        b.setBackground(primary
                ? round(primary(c), BTN_R, c)
                : roundStroke(chipBg(c), border(c), 0.6f, BTN_R, c));
        b.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        b.setMinHeight(dp(c, 44));
        b.setMaxLines(1);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinWidth(0);
        b.setIncludeFontPadding(false);
        b.setStateListAnimator(null);
        return b;
    }

    static Button chipButton(Context c, String s, boolean selected) {
        Button b = button(c, s, selected);
        b.setTextSize(12.5f);
        b.setMinHeight(dp(c, 36));
        b.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
        b.setBackground(selected
                ? round(primary(c), PILL_R, c)
                : roundStroke(chipBg(c), border(c), 0.6f, PILL_R, c));
        b.setTextColor(selected ? onPrimary(c) : ink(c));
        return b;
    }
}
