package com.xlm.circlesearch;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全屏翻译行级 LRU 缓存（线程安全，最多缓存 300 条）：
 * 跟随滚动重译时直接复用已译过的行，省流量、降延迟、避免重复请求。
 */
final class TranslationCache {
    private static final int MAX_ENTRIES = 300;
    private final Map<String, String> map = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    synchronized String get(String key) {
        if (key == null) return null;
        return map.get(key.trim());
    }

    synchronized void put(String key, String value) {
        if (key == null || value == null) return;
        String k = key.trim();
        String v = value.trim();
        if (!k.isEmpty() && !v.isEmpty()) {
            map.put(k, v);
        }
    }

    synchronized void clear() {
        map.clear();
    }

    synchronized int size() {
        return map.size();
    }
}
