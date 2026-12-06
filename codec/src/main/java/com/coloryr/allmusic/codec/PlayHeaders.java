package com.coloryr.allmusic.codec;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 播放链接自定义 HTTP 请求头过滤与规范化工具。
 */
public final class PlayHeaders {

    /**
     * 单次播放允许下发的请求头数量上限。
     */
    public static final int MAX_HEADERS = 16;

    /**
     * 播放链接的 UTF-8 字节上限（受 1.7.10 自定义包长度约束）。
     */
    public static final int MAX_URL_BYTES = 16384;

    /**
     * 单个请求头名称的 UTF-8 字节上限。
     */
    public static final int MAX_NAME_BYTES = 256;

    /**
     * 单个请求头值的 UTF-8 字节上限。
     */
    public static final int MAX_VALUE_BYTES = 2048;

    private static final Set<String> FORBIDDEN_NAMES;

    static {
        Set<String> forbidden = new HashSet<>();
        forbidden.add("host");
        forbidden.add("range");
        forbidden.add("content-length");
        forbidden.add("transfer-encoding");
        forbidden.add("connection");
        forbidden.add("upgrade");
        forbidden.add("te");
        forbidden.add("proxy-connection");
        forbidden.add("keep-alive");
        FORBIDDEN_NAMES = Collections.unmodifiableSet(forbidden);
    }

    private PlayHeaders() {
    }

    /**
     * 过滤、去重并裁剪不安全或超限的请求头，返回不可变映射。
     *
     * @param raw 原始请求头映射
     * @return 规范化后的不可变请求头映射
     */
    public static Map<String, String> sanitize(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> normalized = new LinkedHashMap<>();
        Map<String, String> caseKey = new HashMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String rawKey = entry.getKey();
            String value = entry.getValue();
            if (rawKey == null || value == null) {
                continue;
            }
            String name = rawKey.trim();
            if (!isValidName(name) || !isValidValue(value)) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (FORBIDDEN_NAMES.contains(lower)) {
                continue;
            }
            if (name.getBytes(StandardCharsets.UTF_8).length > MAX_NAME_BYTES
                    || value.getBytes(StandardCharsets.UTF_8).length > MAX_VALUE_BYTES) {
                continue;
            }
            String existingKey = caseKey.get(lower);
            if (existingKey == null) {
                if (normalized.size() >= MAX_HEADERS) {
                    continue;
                }
            } else {
                normalized.remove(existingKey);
            }
            caseKey.put(lower, name);
            normalized.put(name, value);
        }
        if (normalized.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(normalized);
    }

    private static boolean isValidName(String name) {
        if (name.isEmpty()) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch <= 0x20 || ch >= 0x7F || ch == ':') {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidValue(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if ((ch < 0x20 && ch != '\t') || ch == 0x7F) {
                return false;
            }
        }
        return true;
    }
}
