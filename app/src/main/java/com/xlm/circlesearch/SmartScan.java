package com.xlm.circlesearch;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 轻量离线 SmartScan：从本机 OCR 文本中提取链接、邮箱、手机号、
 * UPI/付款标识，生成一键打开/拨号/发邮件/复制的快捷操作项。
 * 零额外依赖、100% 本机运行。
 */
final class SmartScan {
    static final int TYPE_URL = 1;
    static final int TYPE_EMAIL = 2;
    static final int TYPE_PHONE = 3;
    static final int TYPE_PAYMENT = 4;

    static final class Item {
        final int type;
        final String value;
        final String label;

        Item(int type, String value, String label) {
            this.type = type;
            this.value = value;
            this.label = label;
        }
    }

    private static final Pattern URL_PAT = Pattern.compile(
            "(?i)(https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+|www\\.[\\w\\-]+\\.[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+)");
    private static final Pattern EMAIL_PAT = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PAT = Pattern.compile(
            "(?<!\\d)(\\+?\\d[\\d\\-\\s]{6,16}\\d)(?!\\d)");
    private static final Pattern UPI_PAT = Pattern.compile(
            "\\b[a-zA-Z0-9.\\-_]{2,64}@[a-zA-Z]{2,32}\\b");

    private static final int MAX_ITEMS = 6;

    private SmartScan() {}

    static List<Item> scan(String text) {
        List<Item> out = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return out;
        Set<String> seen = new LinkedHashSet<>();

        Matcher mu = URL_PAT.matcher(text);
        while (mu.find() && out.size() < MAX_ITEMS) {
            String raw = trimTrailingPunct(mu.group(1));
            if (raw.length() < 8) continue;
            String normalized = raw.toLowerCase().startsWith("http") ? raw : "https://" + raw;
            if (seen.add(normalized)) {
                out.add(new Item(TYPE_URL, normalized, "打开 " + shorten(raw, 20)));
            }
        }

        Matcher me = EMAIL_PAT.matcher(text);
        while (me.find() && out.size() < MAX_ITEMS) {
            String email = me.group();
            if (seen.add(email.toLowerCase())) {
                out.add(new Item(TYPE_EMAIL, email, "邮件 " + shorten(email, 18)));
            }
        }

        Matcher mp = PHONE_PAT.matcher(text);
        while (mp.find() && out.size() < MAX_ITEMS) {
            String raw = mp.group(1).trim();
            String digits = raw.replaceAll("[^\\d+]", "");
            if (digits.replace("+", "").length() < 7
                    || digits.replace("+", "").length() > 15) continue;
            // 避免把纯年份/日期当电话
            if (raw.matches("\\d{4}[-\\s]\\d{1,2}[-\\s]\\d{1,2}")) continue;
            if (seen.add(digits)) {
                out.add(new Item(TYPE_PHONE, digits, "拨打 " + raw));
            }
        }

        Matcher mup = UPI_PAT.matcher(text);
        while (mup.find() && out.size() < MAX_ITEMS) {
            String upi = mup.group();
            // 排除已经识别成邮箱的项
            if (upi.contains(".") && upi.lastIndexOf('.') > upi.indexOf('@')) continue;
            if (seen.add(upi.toLowerCase())) {
                out.add(new Item(TYPE_PAYMENT, upi, "复制 " + shorten(upi, 18)));
            }
        }
        return out;
    }

    static void trigger(Context c, Item item) {
        if (item == null) return;
        try {
            Intent intent = null;
            if (item.type == TYPE_URL) {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(item.value));
            } else if (item.type == TYPE_EMAIL) {
                intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + item.value));
            } else if (item.type == TYPE_PHONE) {
                intent = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + item.value));
            }
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(intent);
                return;
            }
        } catch (Exception ignored) {
            // 打不开目标应用时降级复制
        }
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmartScan", item.value));
                Toast.makeText(c, "已复制：" + item.value, Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {
        }
    }

    private static String trimTrailingPunct(String s) {
        while (s.length() > 0 && ".,;:!?)】」。，；".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String shorten(String s, int max) {
        String clean = s.replaceFirst("(?i)^https?://", "");
        return clean.length() <= max ? clean : clean.substring(0, max - 1) + "…";
    }
}
