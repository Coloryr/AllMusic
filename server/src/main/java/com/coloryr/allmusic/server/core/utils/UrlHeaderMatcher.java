package com.coloryr.allmusic.server.core.utils;

import com.coloryr.allmusic.codec.PlayHeaders;
import com.coloryr.allmusic.server.core.objs.music.HeaderRuleObj;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 依据播放链接的主机名匹配并合并请求头规则。
 */
public final class UrlHeaderMatcher {

    private UrlHeaderMatcher() {
    }

    /**
     * 按规则列表匹配播放链接所需的 HTTP 请求头。
     *
     * @param url   播放地址
     * @param rules 请求头规则列表
     * @return 规范化后的不可变请求头映射
     */
    public static Map<String, String> match(String url, Collection<HeaderRuleObj> rules) {
        if (url == null || rules == null || rules.isEmpty()) {
            return Collections.emptyMap();
        }
        String host = extractHost(url);
        if (host == null) {
            return Collections.emptyMap();
        }

        Map<String, String> merged = new LinkedHashMap<>();
        for (HeaderRuleObj rule : rules) {
            if (rule == null || rule.getHeaders().isEmpty()) {
                continue;
            }
            if (isExcluded(host, rule.getExcludedHostContains())) {
                continue;
            }
            if (matchesHost(host, rule)) {
                merged.putAll(rule.getHeaders());
            }
        }
        return PlayHeaders.sanitize(merged);
    }

    private static boolean isExcluded(String host, Collection<String> excludedContains) {
        for (String token : excludedContains) {
            if (host.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesHost(String host, HeaderRuleObj rule) {
        if (rule.getExactHosts().contains(host)) {
            return true;
        }
        for (String suffix : rule.getHostSuffixes()) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    private static String extractHost(String url) {
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String host;
        try {
            host = new URI(trimmed).getHost();
        } catch (URISyntaxException e) {
            // 兼容查询串含未转义字符（如空格、竖线等）的第三方播放链接
            try {
                host = new URL(trimmed).getHost();
            } catch (MalformedURLException ignored) {
                return null;
            }
        }
        if (host == null) {
            return null;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return lower.isEmpty() ? null : lower;
    }
}
