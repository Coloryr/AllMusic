package com.coloryr.allmusic.server.core.objs.music;

import com.coloryr.allmusic.codec.PlayHeaders;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 音乐播放链接对应的 HTTP 请求头匹配规则。
 */
public final class HeaderRuleObj {

    private final Set<String> exactHosts;
    private final Set<String> hostSuffixes;
    private final Set<String> excludedHostContains;
    private final Map<String, String> headers;

    /**
     * 构造不可变请求头规则对象。
     *
     * @param exactHosts           精确匹配的主机名集合
     * @param hostSuffixes         按主域或子域名匹配的主机后缀集合
     * @param excludedHostContains 需排除的主机名特征片段集合
     * @param headers              命中规则后附加的 HTTP 请求头
     */
    public HeaderRuleObj(Collection<String> exactHosts,
                         Collection<String> hostSuffixes,
                         Collection<String> excludedHostContains,
                         Map<String, String> headers) {
        this.exactHosts = normalizeItems(exactHosts, false);
        this.hostSuffixes = normalizeItems(hostSuffixes, true);
        this.excludedHostContains = normalizeItems(excludedHostContains, false);
        this.headers = PlayHeaders.sanitize(headers);
    }

    /**
     * 创建按主域与子域后缀匹配的请求头规则。
     *
     * @param suffixes         主机后缀列表（如 {@code cdn.example.com}）
     * @param excludedContains 排除的主机片段列表（可为 null，如 {@code internal.}）
     * @param headers          命中时附加的请求头
     * @return 请求头规则实例
     */
    public static HeaderRuleObj forHostSuffixes(Collection<String> suffixes,
                                                Collection<String> excludedContains,
                                                Map<String, String> headers) {
        return new HeaderRuleObj(null, suffixes, excludedContains, headers);
    }

    /**
     * 创建按精确主机名匹配的请求头规则。
     *
     * @param hosts   精确主机名列表
     * @param headers 命中时附加的请求头
     * @return 请求头规则实例
     */
    public static HeaderRuleObj forExactHosts(Collection<String> hosts, Map<String, String> headers) {
        return new HeaderRuleObj(hosts, null, null, headers);
    }

    public Set<String> getExactHosts() {
        return exactHosts;
    }

    public Set<String> getHostSuffixes() {
        return hostSuffixes;
    }

    public Set<String> getExcludedHostContains() {
        return excludedHostContains;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    private static Set<String> normalizeItems(Collection<String> items, boolean stripLeadingDot) {
        if (items == null || items.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String item : items) {
            if (item == null) {
                continue;
            }
            String text = item.trim().toLowerCase(Locale.ROOT);
            if (stripLeadingDot) {
                while (text.startsWith(".")) {
                    text = text.substring(1);
                }
            }
            if (!text.isEmpty()) {
                set.add(text);
            }
        }
        if (set.isEmpty()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(set);
    }
}
