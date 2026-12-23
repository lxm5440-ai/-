package com.xlm.circlesearch;

import android.graphics.Bitmap;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 识图上传（谷歌 Lens 优先，不通自动必应）+ 翻译多路自适应。后台线程调用。 */
final class Net {
    // UA 必须像真 Chrome：带真实机型/系统版本、不带 WebView 的 wv 标记。
    // 原写法 "(Linux; Android 14; Mobile)" 真机 Chrome 从不这样写，
    // 谷歌登录容易判成内嵌浏览器拦下（“此浏览器可能不安全”）。
    // 上传和结果 WebView 共用同一 UA，会话一致。
    static final String UA = buildUa();
    static final String DESK_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/130.0.0.0 Safari/537.36";

    // 以图搜图引擎模式（参考 AKS-Labs/CircleToSearch 多引擎设计）
    static final String SEARCH_AUTO = "auto";
    static final String SEARCH_LENS = "lens";
    static final String SEARCH_BING = "bing";
    static final String SEARCH_YANDEX = "yandex";
    static final String SEARCH_TINEYE = "tineye";

    static String searchEngineName(String mode) {
        if (SEARCH_LENS.equals(mode)) return "谷歌 Lens";
        if (SEARCH_BING.equals(mode)) return "必应识图";
        if (SEARCH_YANDEX.equals(mode)) return "Yandex";
        if (SEARCH_TINEYE.equals(mode)) return "TinEye";
        return "自动";
    }

    private static String buildUa() {
        String model = Build.MODEL == null ? "Android" : Build.MODEL.replaceAll("[;()]", " ").trim();
        String rel = Build.VERSION.RELEASE == null ? "14" : Build.VERSION.RELEASE;
        return "Mozilla/5.0 (Linux; Android " + rel + "; " + model + ") "
                + "AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/130.0.0.0 Mobile Safari/537.36";
    }

    private Net() {}

    static class Fail extends Exception {
        Fail(String m) { super(m); }
    }

    static class SearchResult {
        final String url;
        final List<String> setCookies;
        final String engine;     // 谷歌 Lens / 必应识图，明说给用户
        final String cookieHost; // Set-Cookie 回写到哪个站
        SearchResult(String url, List<String> setCookies,
                     String engine, String cookieHost) {
            this.url = url;
            this.setCookies = setCookies;
            this.engine = engine;
            this.cookieHost = cookieHost;
        }
    }

    private static byte[] jpeg(Bitmap bmp) throws Fail {
        // 图片为空/已回收/缩放内存不足时抛 Fail 走失败兜底，
        // 不能让 NPE/OOM 在后台线程直接崩进程
        if (bmp == null || bmp.isRecycled()
                || bmp.getWidth() <= 0 || bmp.getHeight() <= 0) {
            throw new Fail("图片已失效，重新圈选再试");
        }
        Bitmap img = bmp;
        int max = 1600;
        if (Math.max(bmp.getWidth(), bmp.getHeight()) > max) {
            float sc = (float) max / Math.max(bmp.getWidth(), bmp.getHeight());
            try {
                img = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(bmp.getWidth() * sc)),
                        Math.max(1, Math.round(bmp.getHeight() * sc)), true);
            } catch (Throwable t) {
                throw new Fail("图片太大处理失败，圈小一点再试");
            }
            if (img == null) throw new Fail("图片处理失败，重新圈选再试");
        }
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        boolean ok;
        try {
            ok = img.compress(Bitmap.CompressFormat.JPEG, 88, jpg);
        } catch (Throwable t) {
            ok = false;
        }
        if (img != bmp) img.recycle(); // 缩放副本用完回收，别占内存
        if (!ok || jpg.size() == 0) throw new Fail("图片处理失败，重新圈选再试");
        return jpg.toByteArray();
    }

    private static List<String> setCookiesOf(HttpURLConnection conn) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie")
                    && e.getValue() != null) out.addAll(e.getValue());
        }
        return out;
    }

    /**
     * 把裁剪图上传谷歌 Lens，返回结果页地址。
     * 必须带上结果 WebView 的谷歌 Cookie 上传：匿名上传、再用已登录
     * 账号的 WebView 打开结果，谷歌会报「图片未找到，未与账号关联」。
     * 上传响应 Set-Cookie 也要回写 WebView，整条链同一会话。
     * Lens 需能连谷歌（开 Clash）。失败抛 Fail，明说原因。
     */
    static SearchResult lensUpload(Bitmap bmp, String cookieHeader) throws Fail {
        byte[] data = jpeg(bmp);
        String boundary = "----CircleSearch" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://lens.google.com/v3/upload?stcs="
                    + System.currentTimeMillis() + "&ep=gisbubb");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            // 谷歌不通时尽快失败切必应，别让用户干等 15 秒
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Origin", "https://lens.google.com");
            conn.setRequestProperty("Referer", "https://lens.google.com/");
            if (cookieHeader != null && !cookieHeader.trim().isEmpty()) {
                conn.setRequestProperty("Cookie", cookieHeader.trim());
            }
            conn.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            try (OutputStream out = conn.getOutputStream()) {
                String head = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"encoded_image\"; "
                        + "filename=\"image.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.write(data);
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            List<String> setCookies = setCookiesOf(conn);
            String loc = conn.getHeaderField("Location");
            if (loc != null && !loc.isEmpty()) {
                if (loc.startsWith("//")) loc = "https:" + loc;
                else if (loc.startsWith("/")) loc = "https://lens.google.com" + loc;
                return new SearchResult(loc, setCookies,
                        "谷歌 Lens", "https://lens.google.com");
            }
            if (code >= 200 && code < 300) {
                // 200 没给结果页地址，多半是验证/同意/登录拦截页。
                // 把上传地址当结果页打开只会看到 Lens 首页装成功，
                // 明说失败并给重试/分享兜底。
                throw new Fail("谷歌 Lens 没给出结果页（可能要验证）");
            }
            throw new Fail("谷歌 Lens 上传失败（" + code + "）");
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上谷歌 Lens（没开 Clash 或谷歌不通，"
                    + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }


    /**
     * 必应识图兜底：不连 Clash 也能用（cn.bing.com 国内直连）。
     * 上传走网页版 kblob 接口，字段 image，302 给结果页地址
     * （/search?q=...&bcid=...）。2026-12-19 本机实测通。
     * Cookie 同样带 WebView 的、Set-Cookie 回写，同一会话。
     */
    static SearchResult bingUpload(Bitmap bmp, String cookieHeader) throws Fail {
        byte[] data = jpeg(bmp);
        String boundary = "----CircleSearch" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://cn.bing.com/images/kblob"
                    + "?iss=sbiupload&FORM=SBIIRP&sbisrc=ImgPicker");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Origin", "https://cn.bing.com");
            conn.setRequestProperty("Referer", "https://cn.bing.com/images");
            if (cookieHeader != null && !cookieHeader.trim().isEmpty()) {
                conn.setRequestProperty("Cookie", cookieHeader.trim());
            }
            conn.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            try (OutputStream out = conn.getOutputStream()) {
                String head = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"image\"; "
                        + "filename=\"image.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.write(data);
                out.write(("\r\n--" + boundary + "--\r\n")
                        .getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            List<String> setCookies = setCookiesOf(conn);
            String loc = conn.getHeaderField("Location");
            if (loc != null && !loc.isEmpty()) {
                if (loc.startsWith("//")) loc = "https:" + loc;
                else if (loc.startsWith("/")) loc = "https://cn.bing.com" + loc;
                return new SearchResult(loc, setCookies,
                        "必应识图", "https://cn.bing.com");
            }
            if (code >= 200 && code < 300) {
                // 个别情况 200 + JSON redirectUrl，不装成功、解析出来才算
                String body = readAll(conn.getInputStream());
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\"redirectUrl\"\\s*:\\s*\"([^\"]+)\"")
                        .matcher(body);
                if (m.find()) {
                    String u = m.group(1).replace("\\/", "/");
                    if (u.startsWith("/")) u = "https://cn.bing.com" + u;
                    return new SearchResult(u, setCookies,
                            "必应识图", "https://cn.bing.com");
                }
                throw new Fail("必应没给出结果页（可能要验证）");
            }
            throw new Fail("必应识图上传失败（" + code + "）");
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上必应识图，检查网络（"
                    + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }


    /** Yandex 识图直传（不经第三方图床）。 */
    static SearchResult yandexUpload(Bitmap bmp, String cookieHeader) throws Fail {
        byte[] data = jpeg(bmp);
        String boundary = "----CircleSearch" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://yandex.com/images/search"
                    + "?rpt=imageview&format=json"
                    + "&request=%7B%22blocks%22%3A%5B%7B%22block%22%3A%22b-page_type_search-by-image__link%22%7D%5D%7D");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01");
            conn.setRequestProperty("Origin", "https://yandex.com");
            conn.setRequestProperty("Referer", "https://yandex.com/images/");
            if (cookieHeader != null && !cookieHeader.trim().isEmpty()) {
                conn.setRequestProperty("Cookie", cookieHeader.trim());
            }
            conn.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            try (OutputStream out = conn.getOutputStream()) {
                String head = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"upfile\"; "
                        + "filename=\"image.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.write(data);
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            List<String> setCookies = setCookiesOf(conn);
            String loc = conn.getHeaderField("Location");
            if (loc != null && !loc.isEmpty()) {
                if (loc.startsWith("//")) loc = "https:" + loc;
                else if (loc.startsWith("/")) loc = "https://yandex.com" + loc;
                return new SearchResult(loc, setCookies, "Yandex", "https://yandex.com");
            }
            if (code >= 200 && code < 300) {
                String body = readAllCap(conn.getInputStream(), 256 * 1024);
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("cbir_id=([^&\\\"\s]+)").matcher(body);
                if (m.find()) {
                    String cbir = m.group(1).replace("\\/", "/");
                    String resultUrl = "https://yandex.com/images/search?rpt=imageview&cbir_id=" + cbir;
                    return new SearchResult(resultUrl, setCookies, "Yandex", "https://yandex.com");
                }
                java.util.regex.Matcher m2 = java.util.regex.Pattern
                        .compile("\"url\"\s*:\s*\"([^\"]+)\"").matcher(body);
                if (m2.find()) {
                    String u = m2.group(1).replace("\\/", "/");
                    if (u.startsWith("/")) u = "https://yandex.com" + u;
                    else if (!u.startsWith("http")) u = "https://yandex.com/images/search?" + u;
                    return new SearchResult(u, setCookies, "Yandex", "https://yandex.com");
                }
                throw new Fail("Yandex 没给出结果页（可能触发验证码）");
            }
            throw new Fail("Yandex 上传失败（" + code + "）");
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上 Yandex（" + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** TinEye 反向识图直传（适合查原图/出处）。 */
    static SearchResult tineyeUpload(Bitmap bmp, String cookieHeader) throws Fail {
        byte[] data = jpeg(bmp);
        String boundary = "----CircleSearch" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://tineye.com/search");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Origin", "https://tineye.com");
            conn.setRequestProperty("Referer", "https://tineye.com/");
            if (cookieHeader != null && !cookieHeader.trim().isEmpty()) {
                conn.setRequestProperty("Cookie", cookieHeader.trim());
            }
            conn.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            try (OutputStream out = conn.getOutputStream()) {
                String head = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"image\"; "
                        + "filename=\"image.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.write(data);
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            List<String> setCookies = setCookiesOf(conn);
            String loc = conn.getHeaderField("Location");
            if (loc != null && !loc.isEmpty()) {
                if (loc.startsWith("//")) loc = "https:" + loc;
                else if (loc.startsWith("/")) loc = "https://tineye.com" + loc;
                return new SearchResult(loc, setCookies, "TinEye", "https://tineye.com");
            }
            if (code >= 200 && code < 300) {
                throw new Fail("TinEye 没给出结果页（可能要验证或图片太小）");
            }
            throw new Fail("TinEye 上传失败（" + code + "）");
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上 TinEye（" + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static SearchResult searchByMode(String mode, Bitmap bmp,
                                     String gCookies, String bCookies,
                                     String yCookies, String tCookies) throws Fail {
        if (SEARCH_LENS.equals(mode)) return lensUpload(bmp, gCookies);
        if (SEARCH_BING.equals(mode)) return bingUpload(bmp, bCookies);
        if (SEARCH_YANDEX.equals(mode)) return yandexUpload(bmp, yCookies);
        if (SEARCH_TINEYE.equals(mode)) return tineyeUpload(bmp, tCookies);
        // auto 走 SearchCoordinator 的 fallback 流程
        try {
            return lensUpload(bmp, gCookies);
        } catch (Fail ignored) {
            return bingUpload(bmp, bCookies);
        }
    }

    /** 翻译结果：译文 + 实际用的引擎 + 切换说明，明说当前。 */
    static class TranslateResult {
        final String text;
        final String engine; // 智谱 / MyMemory（免密钥）/ 谷歌翻译（免密钥）
        final String note;   // 切换原因，没有为空
        TranslateResult(String text, String engine, String note) {
            this.text = text; this.engine = engine; this.note = note;
        }
    }

    static class LinesResult {
        final List<String> lines;
        final String engine;
        final String note;
        LinesResult(List<String> lines, String engine, String note) {
            this.lines = lines; this.engine = engine; this.note = note;
        }
    }

    // 翻译引擎模式（手动切换存 SharedPreferences translate_engine）
    static final String MODE_AUTO = "auto";
    static final String MODE_ZHIPU = "zhipu";
    static final String MODE_YOUDAO = "youdao";
    static final String MODE_BING = "bing";
    static final String MODE_MYMEMORY = "mymemory";
    static final String MODE_GOOGLE = "google";
    static final String MODE_LENS = "lens";

    static String engineName(String mode) {
        if (MODE_ZHIPU.equals(mode)) return "智谱";
        if (MODE_YOUDAO.equals(mode)) return "有道翻译（免密钥）";
        if (MODE_BING.equals(mode)) return "必应翻译（免密钥，要 Clash）";
        if (MODE_MYMEMORY.equals(mode)) return "MyMemory（免密钥）";
        if (MODE_GOOGLE.equals(mode)) return "谷歌翻译（免密钥，要 Clash）";
        if (MODE_LENS.equals(mode)) return "Lens";
        return "自动";
    }

    /** 自动顺序：有密钥智谱→有道→必应→MyMemory→谷歌翻译→(上层 Lens 兜底)；
     *  没密钥有道（国内直连）→必应→MyMemory→谷歌翻译→Lens，
     *  MyMemory/谷歌限流时前面两路先顶上。手动选哪路只走哪路，不偷偷换。 */
    private static List<String> engineOrder(String apiKey, String mode) {
        List<String> order = new ArrayList<>();
        boolean hasKey = apiKey != null && !apiKey.trim().isEmpty();
        if (MODE_ZHIPU.equals(mode) || MODE_YOUDAO.equals(mode)
                || MODE_BING.equals(mode) || MODE_MYMEMORY.equals(mode)
                || MODE_GOOGLE.equals(mode)) {
            order.add(mode);
            return order;
        }
        // auto / lens（整屏不能 Lens 时也走自动链，上层明说）
        if (hasKey) order.add(MODE_ZHIPU);
        order.add(MODE_YOUDAO);
        order.add(MODE_BING);
        order.add(MODE_MYMEMORY);
        order.add(MODE_GOOGLE);
        return order;
    }

    private static String translateBy(String mode, String apiKey,
                                      String original) throws Fail {
        if (MODE_ZHIPU.equals(mode)) {
            if (apiKey == null || apiKey.trim().isEmpty()) {
                throw new Fail("还没填智谱密钥，回圈搜设置填，或切自动/谷歌");
            }
            return translate(apiKey, original);
        }
        if (MODE_YOUDAO.equals(mode)) return youdaoTranslate(original);
        if (MODE_BING.equals(mode)) return bingTranslate(original);
        if (MODE_GOOGLE.equals(mode)) return googleTranslate(original);
        return myMemory(original);
    }

    /**
     * 翻译自适应：自动模式按智谱(有密钥)→有道→必应→MyMemory→谷歌翻译逐路试，
     * 哪路失败自动切下一路并在 note 里明说；全失败抛 Fail 写明各路原因，
     * 上层再给 Lens 兜底。手动模式只走选的那路，失败明说不偷换。
     */
    static TranslateResult translateAdaptive(String apiKey, String original,
                                             String mode) throws Fail {
        List<String> order = engineOrder(apiKey, mode);
        List<String> errs = new ArrayList<>();
        for (String m : order) {
            try {
                String out = translateBy(m, apiKey, original);
                String note;
                if (!errs.isEmpty()) {
                    note = String.join("；", errs) + "，已自动切换";
                } else if (!MODE_AUTO.equals(mode)
                        && !MODE_LENS.equals(mode)) {
                    note = "手动选择";
                } else {
                    note = "";
                }
                return new TranslateResult(out, engineName(m), note);
            } catch (RuntimeException e) {
                errs.add(engineName(m) + "：处理失败（"
                        + e.getClass().getSimpleName() + "）");
            } catch (Fail f) {
                errs.add(engineName(m) + "：" + f.getMessage());
            }
        }
        throw new Fail(String.join("；", errs)
                + "。可点「用 Lens 翻译」兜底（Lens 要开 Clash），"
                + "或点上方切换翻译引擎。");
    }

    static TranslateResult translateAdaptive(String apiKey, String original)
            throws Fail {
        return translateAdaptive(apiKey, original, MODE_AUTO);
    }

    /** 整屏逐行自适应：同自动顺序逐路试；某路一行都没译成才切下一路，
     *  译成一部分就明说几行、不换引擎重来。Lens 整屏用不了，走自动链。 */
    static LinesResult translateLinesAdaptive(String apiKey, List<String> lines,
                                              String mode) throws Fail {
        List<String> order = engineOrder(apiKey, mode);
        List<String> errs = new ArrayList<>();
        for (String m : order) {
            try {
                List<String> out;
                if (MODE_ZHIPU.equals(m)) {
                    if (apiKey == null || apiKey.trim().isEmpty()) {
                        throw new Fail("还没填智谱密钥，回圈搜设置填，或切自动/谷歌");
                    }
                    out = translateLines(apiKey, lines);
                } else {
                    out = translateLinesByLine(m, lines);
                }
                String note;
                if (!errs.isEmpty()) {
                    note = String.join("；", errs) + "，已自动切换";
                } else if (MODE_LENS.equals(mode)) {
                    note = "整屏不能用 Lens，已自动切换";
                } else if (!MODE_AUTO.equals(mode)) {
                    note = "手动选择";
                } else {
                    note = "";
                }
                return new LinesResult(out, engineName(m), note);
            } catch (RuntimeException e) {
                errs.add(engineName(m) + "：处理失败（"
                        + e.getClass().getSimpleName() + "）");
            } catch (Fail f) {
                errs.add(engineName(m) + "：" + f.getMessage());
            }
        }
        throw new Fail(String.join("；", errs)
                + "。整屏先显示原文，可点底栏换引擎重试，"
                + "或开 Clash 用 Lens 圈选翻译。");
    }

    static LinesResult translateLinesAdaptive(String apiKey, List<String> lines)
            throws Fail {
        return translateLinesAdaptive(apiKey, lines, MODE_AUTO);
    }

    /** 有道/必应/MyMemory/谷歌逐行译；一行没成才抛 Fail 让上层切下一路。 */
    private static List<String> translateLinesByLine(String mode,
                                                     List<String> lines)
            throws Fail {
        List<String> out = new ArrayList<>(lines);
        int done = 0;
        int consecFail = 0;
        String lastErr = null;
        for (int i = 0; i < lines.size(); i++) {
            try {
                out.set(i, translateBy(mode, null, lines.get(i)));
                done++;
                consecFail = 0;
            } catch (Fail f) {
                lastErr = f.getMessage();
                // 连续失败 3 行就停：整路已挂时逐行干等超时，
                // 整屏几十行能等几分钟；剩下显示原文明说几行
                if (++consecFail >= 3 && done > 0) break;
                if (done == 0) {
                    // 额度/连不上这类整路问题别逐行干等，立刻切下一路
                    String err = lastErr == null ? "" : lastErr;
                    if (err.contains("额度") || err.contains("连不上")
                            || err.contains("频繁") || i >= 2) break;
                }
            }
        }
        if (done == 0) throw new Fail(lastErr == null ? "没译成" : lastErr);
        return out;
    }

    /**
     * 有道翻译免密钥（手机版网页 m.youdao.com 服务端出译文）：
     * 国内直连不用 Clash、不用填密钥。POST inputtext+type，
     * 解析 translateResult 列表。2026-12-19 本机实测通（长文 POST 通）。
     * 长文按 1000 字切段。失败抛 Fail 明说，上层自动切必应。
     */
    private static String youdaoTranslate(String original) throws Fail {
        String text = original.trim();
        if (text.isEmpty()) throw new Fail("没文字可译");
        String type = "EN2ZH_CN";
        for (char c : text.toCharArray()) {
            if (c >= '\u3040' && c <= '\u30ff') { type = "JA2ZH_CN"; break; }
            if (c >= '\uac00' && c <= '\ud7a3') { type = "KR2ZH_CN"; break; }
        }
        StringBuilder result = new StringBuilder();
        for (String chunk : chunks(text, 1000)) {
            if (result.length() > 0) result.append("\n");
            result.append(youdaoChunk(chunk, type));
        }
        String out = result.toString().trim();
        if (out.isEmpty()) throw new Fail("没返回译文");
        return out;
    }

    private static String youdaoChunk(String chunk, String type) throws Fail {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://m.youdao.com/translate");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Referer", "https://m.youdao.com/translate");
            conn.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded; charset=UTF-8");
            String form = "inputtext="
                    + java.net.URLEncoder.encode(chunk, "UTF-8")
                    + "&type=" + type;
            try (OutputStream out = conn.getOutputStream()) {
                out.write(form.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(in);
            if (code == 429) throw new Fail("免费额度太频繁，稍后再试");
            if (code < 200 || code >= 300) {
                throw new Fail("请求失败（" + code + "）");
            }
            java.util.regex.Matcher ul = java.util.regex.Pattern
                    .compile("id=\"translateResult\">(.*?)</ul>",
                            java.util.regex.Pattern.DOTALL)
                    .matcher(resp);
            if (!ul.find()) throw new Fail("没返回译文（页面变了或被拦）");
            StringBuilder sb = new StringBuilder();
            java.util.regex.Matcher li = java.util.regex.Pattern
                    .compile("<li[^>]*>(.*?)</li>",
                            java.util.regex.Pattern.DOTALL)
                    .matcher(ul.group(1));
            while (li.find()) {
                String t = htmlText(li.group(1));
                if (!t.isEmpty()) {
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(t);
                }
            }
            String out = sb.toString().trim();
            if (out.isEmpty()) throw new Fail("没返回译文");
            return out;
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上有道翻译，检查网络（"
                    + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String htmlText(String html) {
        String t = html.replaceAll("(?s)<[^>]+>", " ");
        t = t.replace("&nbsp;", " ").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'");
        java.util.regex.Matcher num = java.util.regex.Pattern
                .compile("&#(\\d+);").matcher(t);
        StringBuffer buf = new StringBuffer();
        while (num.find()) {
            int cp;
            try { cp = Integer.parseInt(num.group(1)); }
            catch (NumberFormatException e) { cp = -1; }
            String ch = cp >= 0 && cp <= 0x10FFFF
                    ? new String(Character.toChars(cp)) : "";
            num.appendReplacement(buf,
                    java.util.regex.Matcher.quoteReplacement(ch));
        }
        num.appendTail(buf);
        return buf.toString().replace("&amp;", "&")
                .replaceAll("[ \\t]+", " ").trim();
    }

    // 必应翻译网页令牌缓存：页面里的 IG+防滥用 token/key，有效期约 1 小时
    private static volatile String bingIg;
    private static volatile String bingToken;
    private static volatile String bingKey;
    private static volatile String bingCookie;
    private static volatile long bingTokenAt;

    /**
     * 必应翻译免密钥（www.bing.com/translator 网页接口 ttranslatev3）：
     * 先取翻译页解析 IG 与防滥用 token/key（缓存约 50 分钟），
     * 再 POST 原文。cn.bing.com 同接口实测返回空，必须走 www
     * （要开 Clash，和谷歌一样；没开自动切下一路）。
     * 2026-12-19 本机实测通（auto-detect 日/英→简中）。
     * 长文按 1000 字切段。令牌失效/空响应时刷新令牌重试一次。
     */
    private static String bingTranslate(String original) throws Fail {
        String text = original.trim();
        if (text.isEmpty()) throw new Fail("没文字可译");
        StringBuilder result = new StringBuilder();
        for (String chunk : chunks(text, 1000)) {
            if (result.length() > 0) result.append("\n");
            result.append(bingChunk(chunk));
        }
        String out = result.toString().trim();
        if (out.isEmpty()) throw new Fail("没返回译文");
        return out;
    }

    private static synchronized void bingFetchToken() throws Fail {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://www.bing.com/translator");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new Fail("取必应令牌失败（" + code + "）");
            }
            String page = readAllCap(conn.getInputStream(), 1500000);
            java.util.regex.Matcher ig = java.util.regex.Pattern
                    .compile("IG:\"([^\"]+)\"").matcher(page);
            java.util.regex.Matcher ab = java.util.regex.Pattern
                    .compile("params_AbusePreventionHelper\\s*=\\s*"
                            + "\\[(\\d+),\"([^\"]+)\",(\\d+)\\]")
                    .matcher(page);
            if (!ig.find() || !ab.find()) {
                throw new Fail("必应翻译页没给出令牌（可能没开 Clash 被转国内站）");
            }
            bingIg = ig.group(1);
            bingKey = ab.group(1);
            bingToken = ab.group(2);
            StringBuilder ck = new StringBuilder();
            for (String sc : setCookiesOf(conn)) {
                String pair = sc.split(";", 2)[0].trim();
                if (!pair.isEmpty()) {
                    if (ck.length() > 0) ck.append("; ");
                    ck.append(pair);
                }
            }
            bingCookie = ck.toString();
            bingTokenAt = System.currentTimeMillis();
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上必应翻译（没开 Clash 或必应不通，"
                    + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String bingChunk(String chunk) throws Fail {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (bingToken == null
                    || System.currentTimeMillis() - bingTokenAt > 50L * 60 * 1000) {
                bingFetchToken();
            }
            HttpURLConnection conn = null;
            try {
                URL url = new URL("https://www.bing.com/ttranslatev3"
                        + "?isVertical=1&&IG=" + bingIg
                        + "&IID=translator.5023.1");
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(20000);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                conn.setRequestProperty("Referer",
                        "https://www.bing.com/translator");
                conn.setRequestProperty("Origin", "https://www.bing.com");
                if (bingCookie != null && !bingCookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", bingCookie);
                }
                conn.setRequestProperty("Content-Type",
                        "application/x-www-form-urlencoded; charset=UTF-8");
                String form = "fromLang=auto-detect&to=zh-Hans&text="
                        + java.net.URLEncoder.encode(chunk, "UTF-8")
                        + "&token="
                        + java.net.URLEncoder.encode(bingToken, "UTF-8")
                        + "&key=" + bingKey;
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(form.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                InputStream in = code >= 200 && code < 300
                        ? conn.getInputStream() : conn.getErrorStream();
                String resp = readAll(in);
                if (code == 429) throw new Fail("免费额度太频繁，稍后再试");
                if (code == 401 || code == 403 || resp.trim().isEmpty()) {
                    // 令牌过期/被转国内站空响应：清缓存刷新重试一次
                    bingToken = null;
                    if (attempt == 0) continue;
                    throw new Fail("没返回译文（令牌失效或没开 Clash）");
                }
                if (code < 200 || code >= 300) {
                    throw new Fail("请求失败（" + code + "）");
                }
                String out = new JSONArray(resp).getJSONObject(0)
                        .getJSONArray("translations").getJSONObject(0)
                        .optString("text", "").trim();
                if (out.isEmpty()) throw new Fail("没返回译文");
                return out;
            } catch (Fail f) {
                throw f;
            } catch (Exception e) {
                throw new Fail("连不上必应翻译（没开 Clash 或必应不通，"
                        + e.getClass().getSimpleName() + "）");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new Fail("没返回译文");
    }

    /**
     * 谷歌翻译免密钥接口（translate.googleapis.com 的 gtx 通道）：
     * 不用填密钥，但要能连谷歌（开 Clash）。长文按 1200 字切段。
     * 2026-12-19 本机实测通（POST）。失败抛 Fail 明说原因，
     * 上层自动切 Lens 兜底，绝不把原文装译文。
     */
    private static String googleTranslate(String original) throws Fail {
        String text = original.trim();
        if (text.isEmpty()) throw new Fail("没文字可译");
        StringBuilder result = new StringBuilder();
        for (String chunk : chunks(text, 1200)) {
            if (result.length() > 0) result.append("\n");
            result.append(googleChunk(chunk));
        }
        String out = result.toString().trim();
        if (out.isEmpty()) throw new Fail("没返回译文");
        return out;
    }

    private static String googleChunk(String chunk) throws Fail {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://translate.googleapis.com"
                    + "/translate_a/single");
            conn = (HttpURLConnection) url.openConnection();
            // 谷歌不通时尽快失败切 Lens，别干等
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Referer", "https://translate.google.com/");
            conn.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded; charset=UTF-8");
            String form = "client=gtx&sl=auto&tl=zh-CN&dt=t&q="
                    + java.net.URLEncoder.encode(chunk, "UTF-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(form.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(in);
            if (code == 429) throw new Fail("免费额度太频繁，稍后再试");
            if (code < 200 || code >= 300) {
                throw new Fail("请求失败（" + code + "）");
            }
            // 返回形如 [[["译文","原文",...],...],null,"en",...]
            JSONArray segs = new JSONArray(resp).getJSONArray(0);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < segs.length(); i++) {
                JSONArray seg = segs.optJSONArray(i);
                if (seg != null && seg.length() > 0
                        && !seg.isNull(0)) {
                    sb.append(seg.optString(0, ""));
                }
            }
            String out = sb.toString().trim();
            if (out.isEmpty()) throw new Fail("没返回译文");
            return out;
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上谷歌翻译（没开 Clash 或谷歌不通，"
                    + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** MyMemory 免费翻译：免密钥。长文按 450 字切段逐段译再拼回。 */
    private static String myMemory(String original) throws Fail {
        String text = original.trim();
        if (text.isEmpty()) throw new Fail("没文字可译");
        String pair = detectPair(text);
        StringBuilder result = new StringBuilder();
        for (String chunk : chunks(text, 450)) {
            if (result.length() > 0) result.append("\n");
            result.append(myMemoryChunk(chunk, pair));
        }
        String out = result.toString().trim();
        if (out.isEmpty()) throw new Fail("没返回译文");
        return out;
    }

    private static List<String> chunks(String text, int max) {
        List<String> out = new ArrayList<>();
        String rest = text;
        while (rest.length() > max) {
            int cut = Math.max(rest.lastIndexOf('\n', max),
                    Math.max(rest.lastIndexOf('。', max),
                            rest.lastIndexOf(". ", max)));
            if (cut < max / 3) cut = max;
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) out.add(rest);
        return out;
    }

    private static String detectPair(String text) {
        int kana = 0, hangul = 0;
        for (char c : text.toCharArray()) {
            if (c >= '\u3040' && c <= '\u30ff') kana++;
            else if (c >= '\uac00' && c <= '\ud7a3') hangul++;
        }
        if (kana > 0) return "ja|zh-CN";
        if (hangul > 0) return "ko|zh-CN";
        return "en|zh-CN";
    }

    private static String myMemoryChunk(String chunk, String pair) throws Fail {
        HttpURLConnection conn = null;
        try {
            String q = java.net.URLEncoder.encode(chunk, "UTF-8");
            URL url = new URL("https://api.mymemory.translated.net/get?q="
                    + q + "&langpair=" + pair);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(in);
            if (code == 429) throw new Fail("免费额度太频繁，稍后再试");
            if (code < 200 || code >= 300) {
                throw new Fail("请求失败（" + code + "）");
            }
            JSONObject json = new JSONObject(resp);
            if (json.optBoolean("quotaFinished")) {
                throw new Fail("今日免费额度用完，明天恢复或填智谱密钥");
            }
            String out = json.getJSONObject("responseData")
                    .optString("translatedText", "").trim();
            // 额度提示会混进译文里，别把提示当译文装成功
            if (out.isEmpty() || out.contains("QUERY LENGTH LIMIT")
                    || out.contains("INVALID EMAIL")
                    || out.contains("YOU USED ALL AVAILABLE")) {
                throw new Fail("免费额度受限，稍后再试或填智谱密钥");
            }
            return out;
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("连不上（" + e.getClass().getSimpleName()
                    + "），检查网络");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 智谱 glm-4-flash 把 OCR 文字译成简体中文。 */
    /** AI 解释 / 追问（复用智谱 chat 接口）：针对当前圈选 OCR 文字直接答疑或总结。 */
    static String askAi(String apiKey, String ocrContext, String question) throws Fail {
        String q = (question == null || question.trim().isEmpty())
                ? "请用简洁中文解释这段内容的核心意思，如有专业术语或外语顺便说明。"
                : question.trim();
        String user = (ocrContext == null || ocrContext.trim().isEmpty())
                ? q
                : "以下是屏幕圈选出的文字：\n\"\"\"\n" + ocrContext.trim() + "\n\"\"\"\n\n问题：" + q;
        return chat(apiKey,
                "你是手机圈搜助手，回答简洁、准确、直接，优先用中文要点说明。",
                user, 800);
    }

    static String translate(String apiKey, String original) throws Fail {
        if (original == null || original.trim().isEmpty()) {
            throw new Fail("没文字可译");
        }
        return chat(apiKey,
                "你是翻译。把用户给的文字译成简体中文，"
                        + "只输出译文，不要解释、不要加引号。原文已是中文就原样输出。",
                original.length() > 6000 ? original.substring(0, 6000) : original,
                2048);
    }

    /**
     * 整屏翻译：多行一次请求，编号对齐逐行译文。
     * 返回与输入等长的列表；对不齐的行回退原文，绝不串行。
     */
    static List<String> translateLines(String apiKey, List<String> lines) throws Fail {
        StringBuilder numbered = new StringBuilder();
        if (lines == null || lines.isEmpty()) throw new Fail("没文字可译");
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i) == null ? "" : lines.get(i);
            numbered.append("【").append(i + 1).append("】")
                    .append(line.replace("\n", " ")).append("\n");
        }
        String out = chat(apiKey,
                "你是翻译。把用户给的每一行译成简体中文。严格保持编号格式："
                        + "每行输出【编号】译文，一行一条，不要解释、不要合并、"
                        + "不要漏行。原文已是中文就原样输出。",
                numbered.toString(), 4096);
        List<String> result = new ArrayList<>(lines);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("【(\\d+)】([^【]*)").matcher(out);
        int matched = 0;
        while (m.find()) {
            int idx;
            try { idx = Integer.parseInt(m.group(1)) - 1; }
            catch (NumberFormatException e) { continue; }
            String text = m.group(2).trim();
            if (idx >= 0 && idx < result.size() && !text.isEmpty()) {
                result.set(idx, text);
                matched++;
            }
        }
        if (matched == 0) throw new Fail("整屏译文对不齐，再试一次");
        return result;
    }

    private static String chat(String apiKey, String system, String user,
                               int maxTokens) throws Fail {
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject()
                    .put("model", "glm-4-flash")
                    .put("stream", false)
                    .put("temperature", 0.2)
                    .put("max_tokens", maxTokens)
                    .put("messages", new JSONArray()
                            .put(new JSONObject().put("role", "system")
                                    .put("content", system))
                            .put(new JSONObject().put("role", "user")
                                    .put("content", user)));
            URL url = new URL("https://open.bigmodel.cn/api/paas/v4/chat/completions");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(in);
            if (code < 200 || code >= 300) {
                if (code == 401 || code == 403) throw new Fail("智谱密钥不对或没权限，回圈搜设置检查");
                if (code == 429) throw new Fail("免费额度太频繁，稍后再试");
                throw new Fail("翻译失败（" + code + "），稍后再试");
            }
            JSONObject json = new JSONObject(resp);
            String text = json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content").trim();
            if (text.isEmpty()) throw new Fail("模型没返回译文，再圈一次");
            return text;
        } catch (Fail f) {
            throw f;
        } catch (Exception e) {
            throw new Fail("翻译连不上智谱，检查网络再试（"
                    + e.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAllCap(InputStream in, int cap) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0 && sb.length() < cap) {
                sb.append(buf, 0, Math.min(n, cap - sb.length()));
            }
        }
        return sb.toString();
    }

    private static String readAll(InputStream in) throws Exception {
        // 字符缓冲+2M 上限：单行超大响应也不会先把内存吃光；
        // 同时保留换行（旧版 readLine 拼接把译文换行全吞了）
        return readAllCap(in, 2000000);
    }
}
