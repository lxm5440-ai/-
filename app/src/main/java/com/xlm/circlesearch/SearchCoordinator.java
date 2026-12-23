package com.xlm.circlesearch;

import android.content.Context;
import android.graphics.Bitmap;
import android.webkit.CookieManager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * 识图上传调度与 Cookie 会话管理（从 CircleService 解耦）：
 * 支持 自动（Lens → 必应）、Google Lens、必应识图、Yandex、TinEye。
 */
final class SearchCoordinator {
    interface Callback {
        void onProgress(String engineLabel, String statusText);
        void onSuccess(Net.SearchResult result, String note);
        void onFailure(String engineLabel, String errorMessage);
    }

    private SearchCoordinator() {}

    static String cookiesFor(String... hosts) {
        CookieManager cm;
        try {
            cm = CookieManager.getInstance();
        } catch (Throwable t) {
            return ""; // WebView 被停用时取 Cookie 会抛，不能崩
        }
        if (cm == null || hosts == null) return "";
        Map<String, String> merged = new LinkedHashMap<>();
        for (String host : hosts) {
            if (host == null) continue;
            String raw;
            try { raw = cm.getCookie(host); } catch (Throwable t) { continue; }
            if (raw == null) continue;
            for (String part : raw.split(";")) {
                String kv = part.trim();
                int eq = kv.indexOf('=');
                if (eq > 0) merged.put(kv.substring(0, eq), kv);
            }
        }
        if (merged.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String kv : merged.values()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(kv);
        }
        return sb.toString();
    }

    static void syncCookies(Net.SearchResult r) {
        if (r == null || r.setCookies == null || r.setCookies.isEmpty()) return;
        try {
            CookieManager cm = CookieManager.getInstance();
            if (cm == null) return;
            for (String sc : r.setCookies) {
                if (sc != null) cm.setCookie(r.cookieHost, sc);
            }
            cm.flush();
        } catch (Throwable ignored) {
        }
    }

    static String currentMode(Context c) {
        return c.getSharedPreferences("circle_search", Context.MODE_PRIVATE)
                .getString("search_engine", Net.SEARCH_AUTO);
    }

    static void execute(ExecutorService io, String mode, Bitmap img, Callback cb) {
        if (cb == null) return;
        if (io == null || img == null || img.isRecycled()) {
            cb.onFailure("当前引擎：图片已失效", "图片已失效，重新圈选再试。");
            return;
        }
        String gCookies = cookiesFor("https://google.com",
                "https://www.google.com", "https://lens.google.com");
        String bCookies = cookiesFor("https://cn.bing.com", "https://www.bing.com");
        String yCookies = cookiesFor("https://yandex.com", "https://yandex.ru");
        String tCookies = cookiesFor("https://tineye.com");

        try {
            io.execute(() -> {
            if (Net.SEARCH_AUTO.equals(mode)) {
                cb.onProgress("当前引擎：检测谷歌中…",
                        "正在上传谷歌 Lens…连不上自动切必应识图（国内直连）");
                String googleFail = null;
                try {
                    Net.SearchResult r = Net.lensUpload(img, gCookies);
                    cb.onSuccess(r, null);
                    return;
                } catch (Net.Fail f) {
                    googleFail = f.getMessage();
                } catch (Throwable t) {
                    googleFail = "谷歌 Lens 处理失败（"
                            + t.getClass().getSimpleName() + "）";
                }
                cb.onProgress("当前引擎：必应识图（谷歌不通，已自动切换）",
                        googleFail + "。已自动切换必应识图，上传中…");
                try {
                    Net.SearchResult r = Net.bingUpload(img, bCookies);
                    cb.onSuccess(r, "谷歌不通，已自动切换");
                    return;
                } catch (Throwable t) {
                    String msg = t instanceof Net.Fail
                            ? t.getMessage()
                            : "处理失败（" + t.getClass().getSimpleName() + "）";
                    cb.onFailure("当前引擎：谷歌和必应都没通",
                            googleFail + "；" + msg + "。可切换 Yandex / TinEye 或检查网络后重试。");
                }
                return;
            }

            String label = Net.searchEngineName(mode);
            cb.onProgress("当前引擎：" + label, "正在上传到 " + label + "…");
            try {
                Net.SearchResult r = Net.searchByMode(mode, img,
                        gCookies, bCookies, yCookies, tCookies);
                cb.onSuccess(r, null);
            } catch (Throwable t) {
                String msg = t instanceof Net.Fail
                        ? t.getMessage()
                        : "处理失败（" + t.getClass().getSimpleName() + "）";
                cb.onFailure("当前引擎：" + label + " 失败",
                        msg + "。可点击上方切换其他引擎重试。");
            }
            });
        } catch (Throwable t) {
            cb.onFailure("当前引擎：启动失败", "搜图启动失败，重新圈选再试。");
        }
    }
}
