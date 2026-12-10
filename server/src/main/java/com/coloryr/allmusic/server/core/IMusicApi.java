package com.coloryr.allmusic.server.core;

import com.coloryr.allmusic.server.core.music.LyricSave;
import com.coloryr.allmusic.server.core.objs.music.HeaderRuleObj;
import com.coloryr.allmusic.server.core.objs.music.SearchPageObj;
import com.coloryr.allmusic.server.core.objs.music.SongInfoObj;
import com.coloryr.allmusic.server.core.utils.UrlHeaderMatcher;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public interface IMusicApi {
    void reload(File path);

    String getId();

    SongInfoObj getMusic(String id, String player, boolean isList);

    SearchPageObj search(String[] args);

    void setList(String id, Object sender);

    LyricSave getLyric(String id);

    String getPlayUrl(String id);

    boolean isBusy();

    String getMusicId(String arg);

    boolean checkId(String id);

    void command(Object sender, String name, String[] args);

    List<String> tab(Object sender, String name, String[] args);

    /**
     * 获取当前音乐源声明的播放链接请求头规则列表。
     * <p>
     * 默认返回空列表；只需按域名或主机后缀附加请求头的音乐源可直接覆写本方法。
     *
     * @return 请求头匹配规则列表
     */
    default List<HeaderRuleObj> getPlayHeaderRules() {
        return Collections.emptyList();
    }

    /**
     * 获取指定曲目及其播放地址所需的 HTTP 请求头。
     * <p>
     * 默认依据 {@link #getPlayHeaderRules()} 对播放地址进行规则匹配；
     * 若音乐源需要动态请求头或需以纯 JDK 签名兼容旧版宿主，可直接覆写本方法。
     *
     * @param id  曲目编号
     * @param url 解析得到的播放地址
     * @return 需要附加到下载请求的 HTTP 请求头，默认为空映射
     */
    default Map<String, String> getPlayHeaders(String id, String url) {
        return UrlHeaderMatcher.match(url, getPlayHeaderRules());
    }

    /**
     * 获取曲目备用播放地址列表（按优先级从高到低排序，不含主播放地址）。
     * 客户端在主地址播放失败时可依次尝试这些备用地址，并通过 {@link #getPlayHeaders(String, String)} 匹配各自请求头。
     *
     * @param id 曲目编号
     * @return 备用播放地址列表；不支持或无备用地址时返回空列表
     */
    default List<String> getPlayBackupUrls(String id) {
        return Collections.emptyList();
    }
}
