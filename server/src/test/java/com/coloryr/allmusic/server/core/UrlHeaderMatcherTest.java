package com.coloryr.allmusic.server.core;

import com.coloryr.allmusic.server.core.music.LyricSave;
import com.coloryr.allmusic.server.core.objs.music.HeaderRuleObj;
import com.coloryr.allmusic.server.core.objs.music.SearchPageObj;
import com.coloryr.allmusic.server.core.objs.music.SongInfoObj;
import com.coloryr.allmusic.server.core.utils.UrlHeaderMatcher;
import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class UrlHeaderMatcherTest {

    @Test
    public void matchesExactHostAndSubdomainSuffix() {
        Map<String, String> biliHeaders = new LinkedHashMap<>();
        biliHeaders.put("Referer", "https://www.bilibili.com/");
        biliHeaders.put("Origin", "https://www.bilibili.com");

        HeaderRuleObj suffixRule = HeaderRuleObj.forHostSuffixes(
                Collections.singletonList("bilivideo.com"),
                Collections.emptyList(),
                biliHeaders);
        HeaderRuleObj exactRule = HeaderRuleObj.forExactHosts(
                Collections.singletonList("cdn.example.org"),
                Collections.singletonMap("User-Agent", "AllMusicTest/1.0"));
        List<HeaderRuleObj> rules = Arrays.asList(suffixRule, exactRule);

        Map<String, String> subHit = UrlHeaderMatcher.match(
                "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/a.m4a", rules);
        Assert.assertEquals("https://www.bilibili.com/", subHit.get("Referer"));
        Assert.assertEquals("https://www.bilibili.com", subHit.get("Origin"));

        Map<String, String> rootHit = UrlHeaderMatcher.match("https://bilivideo.com/a.m4a", rules);
        Assert.assertEquals("https://www.bilibili.com/", rootHit.get("Referer"));

        Map<String, String> exactHit = UrlHeaderMatcher.match("https://cdn.example.org/track.mp3", rules);
        Assert.assertEquals("AllMusicTest/1.0", exactHit.get("User-Agent"));

        Map<String, String> suffixMiss = UrlHeaderMatcher.match("https://notbilivideo.com/a.m4a", rules);
        Assert.assertTrue(suffixMiss.isEmpty());
    }

    @Test
    public void ignoresFakeHostInsideQueryOrPath() {
        HeaderRuleObj rule = HeaderRuleObj.forHostSuffixes(
                Collections.singletonList("bilivideo.com"),
                Collections.emptyList(),
                Collections.singletonMap("Referer", "https://www.bilibili.com/"));

        Map<String, String> result = UrlHeaderMatcher.match(
                "https://music.163.com/song?next=https://upos.bilivideo.com/a.m4a",
                Collections.singletonList(rule));
        Assert.assertTrue(result.isEmpty());
    }

    @Test
    public void respectsExcludedHostContains() {
        HeaderRuleObj rule = HeaderRuleObj.forHostSuffixes(
                Collections.singletonList("bilivideo.cn"),
                Collections.singletonList("mcdn."),
                Collections.singletonMap("Referer", "https://www.bilibili.com/"));

        Map<String, String> excluded = UrlHeaderMatcher.match(
                "https://xy123x45mcdn.bilivideo.cn/a.m4a",
                Collections.singletonList(rule));
        Assert.assertTrue(excluded.isEmpty());

        Map<String, String> matched = UrlHeaderMatcher.match(
                "https://upos-sz-302.bilivideo.cn/a.m4a",
                Collections.singletonList(rule));
        Assert.assertEquals("https://www.bilibili.com/", matched.get("Referer"));
    }

    @Test
    public void mergesMultipleRulesAndSanitizesUnsafeHeaders() {
        Map<String, String> first = new LinkedHashMap<>();
        first.put("Referer", "https://first.example/");
        first.put("Range", "bytes=0-1");
        first.put("Bad\r\nHeader", "ignored");

        Map<String, String> second = new LinkedHashMap<>();
        second.put("Referer", "https://www.bilibili.com/");
        second.put("Origin", "https://www.bilibili.com");

        List<HeaderRuleObj> rules = Arrays.asList(
                HeaderRuleObj.forHostSuffixes(Collections.singletonList("bilivideo.com"), null, first),
                HeaderRuleObj.forHostSuffixes(Collections.singletonList("bilivideo.com"), null, second));

        Map<String, String> matched = UrlHeaderMatcher.match(
                "https://upos-sz-1.bilivideo.com/1.m4a", rules);
        Assert.assertEquals(2, matched.size());
        Assert.assertEquals("https://www.bilibili.com/", matched.get("Referer"));
        Assert.assertEquals("https://www.bilibili.com", matched.get("Origin"));
        Assert.assertFalse(matched.containsKey("Range"));
    }

    @Test
    public void legacyIMusicApiDefaultMethodsReturnEmptyAndPreserveCompatibility() {
        IMusicApi legacyApi = new IMusicApi() {
            @Override
            public void reload(File path) {
            }

            @Override
            public String getId() {
                return "legacy";
            }

            @Override
            public SongInfoObj getMusic(String id, String player, boolean isList) {
                return null;
            }

            @Override
            public SearchPageObj search(String[] args) {
                return null;
            }

            @Override
            public void setList(String id, Object sender) {
            }

            @Override
            public LyricSave getLyric(String id) {
                return null;
            }

            @Override
            public String getPlayUrl(String id) {
                return null;
            }

            @Override
            public boolean isBusy() {
                return false;
            }

            @Override
            public String getMusicId(String arg) {
                return arg;
            }

            @Override
            public boolean checkId(String id) {
                return true;
            }

            @Override
            public void command(Object sender, String name, String[] args) {
            }

            @Override
            public List<String> tab(Object sender, String name, String[] args) {
                return Collections.emptyList();
            }
        };

        Assert.assertTrue(legacyApi.getPlayHeaderRules().isEmpty());
        Assert.assertTrue(legacyApi.getPlayHeaders("123", "https://example.com/1.mp3").isEmpty());
    }

    @Test
    public void handlesUrlsWithUnescapedQueryCharacters() {
        HeaderRuleObj rule = HeaderRuleObj.forHostSuffixes(
                Collections.singletonList("bilivideo.com"),
                Collections.singletonList("mcdn."),
                Collections.singletonMap("Referer", "https://www.bilibili.com/"));

        Map<String, String> hit = UrlHeaderMatcher.match(
                "https://upos-sz-1.bilivideo.com/a.m4a?tag=中文 空格|v=1",
                Collections.singletonList(rule));
        Assert.assertEquals("https://www.bilibili.com/", hit.get("Referer"));

        Map<String, String> fakeInQuery = UrlHeaderMatcher.match(
                "https://music.163.com/song?next=https://upos-sz-1.bilivideo.com/a 1.m4a",
                Collections.singletonList(rule));
        Assert.assertTrue(fakeInQuery.isEmpty());
    }
}
