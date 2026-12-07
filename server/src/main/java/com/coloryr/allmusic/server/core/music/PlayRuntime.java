package com.coloryr.allmusic.server.core.music;

import com.coloryr.allmusic.codec.PlayHeaders;
import com.coloryr.allmusic.server.core.AllMusic;
import com.coloryr.allmusic.server.core.IMusicApi;
import com.coloryr.allmusic.server.core.objs.message.ARG;
import com.coloryr.allmusic.server.core.objs.music.MusicObj;
import com.coloryr.allmusic.server.core.objs.music.SongInfoObj;
import com.coloryr.allmusic.server.core.utils.HudUtils;
import com.coloryr.allmusic.server.core.utils.TextUtils;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class PlayRuntime {
    /**
     * 倒数计数器
     */
    private static int ping = 0;
    /**
     * 歌曲定时器
     */
    private static ScheduledExecutorService service;
    /**
     * 事务定时器
     */
    private static ScheduledExecutorService service2;

    private static boolean isPlay;

    /**
     * 启动歌曲工作
     */
    public static void start() {
        new Thread(PlayRuntime::musicPlayTask, "allmusic_play").start();

        service = Executors.newSingleThreadScheduledExecutor();
        service.scheduleAtFixedRate(PlayRuntime::time1, 0, 10, TimeUnit.MILLISECONDS);
        service2 = Executors.newSingleThreadScheduledExecutor();
        service2.scheduleAtFixedRate(PlayRuntime::time3, 0, 1, TimeUnit.SECONDS);
    }

    /**
     * 停止歌曲工作
     */
    public static void stop() {
        if (service != null) {
            service.shutdown();
            service = null;
        }
        if (service2 != null) {
            service2.shutdown();
            service2 = null;
        }
        PlayMusic.musicLessTime = 0;
    }

    public static final int MAX_BACKUP_URLS = 6;

    /**
     * 安全解析曲目播放所需的自定义 HTTP 请求头。
     * <p>
     * 外部音乐源若抛出异常，仅记录日志并回退为空头，确保不影响歌曲正常下发。
     *
     * @param api 音乐源实例
     * @param id  曲目编号
     * @param url 播放链接
     * @return 规范化后的不可变请求头映射
     */
    public static Map<String, String> resolvePlayHeaders(IMusicApi api, String id, String url) {
        if (api == null || url == null) {
            return Collections.emptyMap();
        }
        try {
            return PlayHeaders.sanitize(api.getPlayHeaders(id, url));
        } catch (Throwable e) {
            if (AllMusic.log != null) {
                AllMusic.log.data("<light_purple>[AllMusic]<red>获取播放请求头失败，已忽略附加请求头");
            }
            e.printStackTrace();
            return Collections.emptyMap();
        }
    }

    /**
     * 安全解析曲目备用播放地址及各自请求头。
     *
     * @param api        音乐源实例
     * @param id         曲目编号
     * @param primaryUrl 主播放地址（自动去重）
     * @return 按优先级保序的备用地址到请求头映射
     */
    public static Map<String, Map<String, String>> resolvePlayBackups(
            IMusicApi api, String id, String primaryUrl) {
        if (api == null || id == null || primaryUrl == null) {
            return Collections.emptyMap();
        }
        try {
            List<String> candidates = api.getPlayBackupUrls(id);
            if (candidates == null || candidates.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, Map<String, String>> resolved = new LinkedHashMap<>();
            for (String candidate : candidates) {
                if (candidate == null || candidate.isEmpty() || candidate.equals(primaryUrl)) {
                    continue;
                }
                if (candidate.getBytes(StandardCharsets.UTF_8).length > PlayHeaders.MAX_URL_BYTES) {
                    continue;
                }
                if (!resolved.containsKey(candidate)) {
                    resolved.put(candidate, resolvePlayHeaders(api, id, candidate));
                    if (resolved.size() >= MAX_BACKUP_URLS) {
                        break;
                    }
                }
            }
            return resolved.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(resolved);
        } catch (Throwable e) {
            if (AllMusic.log != null) {
                AllMusic.log.data("<light_purple>[AllMusic]<red>获取备用播放地址失败，已忽略回落列表");
            }
            e.printStackTrace();
            return Collections.emptyMap();
        }
    }

    /**
     * 清空歌曲数据
     */
    public static void clear() {
        isPlay = false;

        checkVoteNext();

        PlayMusic.musicNowTime = 0;
        PlayMusic.musicAllTime = 0;
        PlayMusic.musicLessTime = 0;
        PlayMusic.lyric = null;
        PlayMusic.nowPlayMusic = null;
        PlayMusic.url = null;
        PlayMusic.headers = Collections.emptyMap();
        PlayMusic.backupHeaders = Collections.emptyMap();
        AllMusic.side.updateInfo();
        HudUtils.sendClearHud();
        HudUtils.sendHudNowData();
        HudUtils.sendHudTime();
        HudUtils.sendHudLyricData();
    }

    private static void checkVoteNext() {
        VoteItem vote = PlayMusic.getVote();
        if (vote != null && vote.getType() == VoteItem.VoteType.NEXT && vote.like(PlayMusic.nowPlayMusic)) {
            AllMusic.side.broadcastInTask(AllMusic.getMessage().vote.cancel1);
            PlayMusic.removeVote();
        }

        for (VoteItem item : PlayMusic.cloneVoteList()) {
            if (item.getType() == VoteItem.VoteType.NEXT && item.like(PlayMusic.nowPlayMusic)) {
                PlayMusic.removeVote(item);
            }
        }
    }

    private static void checkVotePush() {
        VoteItem vote = PlayMusic.getVote();
        SongInfoObj next = PlayMusic.getNextMusic();
        if (next != null) {
            if (vote != null) {
                if (vote.getType() == VoteItem.VoteType.PUSH && vote.like(next)) {
                    PlayMusic.removeVote();
                    AllMusic.side.broadcastInTask(AllMusic.getMessage().push.cancel2);
                }
            }

            for (VoteItem item : PlayMusic.cloneVoteList()) {
                if (item.getType() == VoteItem.VoteType.PUSH && item.like(next)) {
                    PlayMusic.removeVote(item);
                }
            }
        }
    }

    /**
     * 歌曲时间定时器
     */
    private static void time1() {
        if (isPlay) {
            PlayMusic.musicNowTime += 10;
            if (PlayMusic.musicLessTime >= 10) {
                PlayMusic.musicLessTime -= 10;
            } else {
                PlayMusic.musicLessTime = 0;
            }
        }

        if (PlayMusic.lyric != null && PlayMusic.lyric.isHaveLyric()) {
            try {
                if (PlayMusic.lyric == null)
                    return;
                boolean res = PlayMusic.lyric.lyricGetNext(PlayMusic.musicNowTime);
                if (res) {
                    HudUtils.sendHudLyricData();
                    AllMusic.side.updateLyric();
                    AllMusic.side.sendHudKtv();
                }

                if (AllMusic.getConfig().ktvMode) {
                    if (PlayMusic.lyric.ktvGetNext(PlayMusic.musicNowTime)) {
                        AllMusic.side.sendHudKtv();
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public static int getMiniVote() {
        return Math.min(AllMusic.getConfig().vote.minVote, AllMusic.side.getPlayers().size());
    }

    private static void sendVoteInfo(boolean timeout) {
        if (timeout) {
            VoteItem vote = PlayMusic.getVote();
            AllMusic.side.broadcastInTask(AllMusic.getMessage().vote.timeOut
                    .replace(ARG.count, String.valueOf(vote.votePlayer.size()))
                    .replace(ARG.countAll, String.valueOf(getMiniVote())));
        }

        int count = PlayMusic.getVoteCount();
        if (count > 0) {
            AllMusic.side.broadcastInTask(AllMusic.getMessage().vote.list
                    .replace(ARG.count, String.valueOf(count)));
        }
    }

    /**
     * 事务定时器
     */
    private static void time3() {
        try {
            ping++;
            if (ping >= 10) {
                AllMusic.side.ping();
            }

            VoteItem vote = PlayMusic.getVote();
            if (vote != null) {
                PlayMusic.voteTick();
                if (PlayMusic.getVoteTime() <= 0) {
                    sendVoteInfo(true);
                    PlayMusic.removeVote();
                } else {
                    if (PlayMusic.getVote().votePlayer.size() >= getMiniVote()) {
                        sendVoteInfo(false);
                        PlayMusic.doVote();
                    }
                }
            } else {
                vote = PlayMusic.nextVote();
                if (vote != null) {
                    if (vote.getType() == VoteItem.VoteType.NEXT) {
                        String data = AllMusic.getMessage().vote.bq;
                        data = data.replace(ARG.player, vote.getVoteSender())
                                .replace(ARG.time, String.valueOf(AllMusic.getConfig().vote.voteTime))
                                .replace(ARG.countAll, String.valueOf(PlayRuntime.getMiniVote()));
                        AllMusic.side.broadcast(data);
                        if (AllMusic.getConfig().isShowClick()) {
                            AllMusic.side.broadcast(AllMusic.side.miniMessage(AllMusic.getMessage().vote.bq1)
                                    .append(AllMusic.side.clickRun(AllMusic.getMessage().vote.bq2, "/music agree")));
                        }
                    } else if (vote.getType() == VoteItem.VoteType.PUSH) {
                        SongInfoObj music = PlayMusic.getMusic(vote.getId(), vote.getApi());
                        if (music == null) {
                            AllMusic.side.broadcast(AllMusic.getMessage().push.err4);
                            PlayMusic.removeVote();
                            return;
                        }
                        String data = AllMusic.getMessage().push.bq;
                        data = data.replace(ARG.player, vote.getVoteSender())
                                .replace(ARG.time, String.valueOf(AllMusic.getConfig().vote.voteTime))
                                .replace(ARG.musicName, TextUtils.escapeVar(music.getName()))
                                .replace(ARG.musicAuthor, TextUtils.escapeVar(music.getAuthor()))
                                .replace(ARG.countAll, String.valueOf(PlayRuntime.getMiniVote()));
                        AllMusic.side.broadcast(data);
                        if (AllMusic.getConfig().isShowClick()) {
                            AllMusic.side.broadcast(AllMusic.side.miniMessage(AllMusic.getMessage().push.bq1)
                                    .append(AllMusic.side.clickRun(AllMusic.getMessage().push.bq2, "/music agree")));
                        }
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void musicPlayTask() {
        AllMusic.log.data("歌曲播放线程启动");
        while (AllMusic.isRun) {
            try {
                if (PlayMusic.getListSize() == 0) {
                    Thread.sleep(1000);
                    if (PlayMusic.error >= 10) {
                        Thread.sleep(10000);
                    } else if (AllMusic.side.needPlay(true) && PlayMusic.getIdleListSize() > 0) {
                        MusicObj music = PlayMusic.getIdleMusic();
                        if (music != null) {
                            IMusicApi api = AllMusic.MUSIC_APIS.get(music.api);
                            if (api != null && !api.isBusy()) {
                                PlayMusic.addMusic(null, music.id, api, AllMusic.getMessage().custom.idle, true);
                            }
                        }
                    }
                } else {
                    HudUtils.sendClearHud();
                    HudUtils.sendHudNowData();
                    HudUtils.sendHudTime();
                    HudUtils.sendHudLyricData();
                    AllMusic.side.sendHudUtilsAll();
                    PlayMusic.nowPlayMusic = PlayMusic.remove(0);
                    if (AllMusic.side.onMusicPlay(PlayMusic.nowPlayMusic)) {
                        AllMusic.side.broadcastInTask(AllMusic.getMessage().musicPlay.cancel);
                        continue;
                    }

                    checkVotePush();

                    IMusicApi api = AllMusic.MUSIC_APIS.get(PlayMusic.nowPlayMusic.getApi());

                    String nextUrl = PlayMusic.nowPlayMusic.getPlayerUrl() == null ?
                            api.getPlayUrl(PlayMusic.nowPlayMusic.getId()) :
                            PlayMusic.nowPlayMusic.getPlayerUrl();
                    if (nextUrl == null) {
                        PlayMusic.url = null;
                        PlayMusic.headers = Collections.emptyMap();
                        PlayMusic.backupHeaders = Collections.emptyMap();
                        String data = AllMusic.getMessage().musicPlay.emptyCanPlay;
                        AllMusic.side.broadcastInTask(data.replace(ARG.musicId, PlayMusic.nowPlayMusic.getId()));
                        PlayMusic.nowPlayMusic = null;
                        continue;
                    }
                    // 先更新 headers 再暴露 url，避免在途进服补发读到新 url 与旧/空 headers
                    PlayMusic.headers = resolvePlayHeaders(api, PlayMusic.nowPlayMusic.getId(), nextUrl);
                    PlayMusic.backupHeaders = PlayMusic.nowPlayMusic.getPlayerUrl() == null
                            ? resolvePlayBackups(api, PlayMusic.nowPlayMusic.getId(), nextUrl)
                            : Collections.emptyMap();
                    PlayMusic.url = nextUrl;

                    if (PlayMusic.nowPlayMusic.getPlayerUrl() == null)
                        PlayMusic.lyric = api.getLyric(PlayMusic.nowPlayMusic.getId());
                    else
                        PlayMusic.lyric = new LyricSave();

                    if (PlayMusic.nowPlayMusic.getLength() != 0) {
                        PlayMusic.musicAllTime = PlayMusic.musicLessTime = PlayMusic.nowPlayMusic.getLength() + AllMusic.getConfig().fixSongTime;
                        isPlay = true;
                        AllMusic.side.sendMusic(PlayMusic.url, PlayMusic.headers, PlayMusic.backupHeaders);
                        if (!AllMusic.getConfig().mutePlayMessage) {
                            SongInfoObj music = PlayMusic.nowPlayMusic;
                            if (AllMusic.getConfig().showInBar) {
                                String info = AllMusic.getMessage().musicPlay.nowPlay
                                        .replace(ARG.musicName, TextUtils.escapeVar(HudUtils.messageLimit(music.getName())))
                                        .replace(ARG.musicAuthor, TextUtils.escapeVar(HudUtils.messageLimit(music.getAuthor())))
                                        .replace(ARG.musicAl, TextUtils.escapeVar(HudUtils.messageLimit(music.getAl())))
                                        .replace(ARG.musicAlia, TextUtils.escapeVar(HudUtils.messageLimit(music.getAlia())))
                                        .replace(ARG.player, music.getCall());
                                AllMusic.side.sendBarInTask(info);
                            } else {
                                String info = AllMusic.getMessage().musicPlay.nowPlay
                                        .replace(ARG.musicName, TextUtils.escapeVar(music.getName()))
                                        .replace(ARG.musicAuthor, TextUtils.escapeVar(music.getAuthor()))
                                        .replace(ARG.musicAl, TextUtils.escapeVar(music.getAl()))
                                        .replace(ARG.musicAlia, TextUtils.escapeVar(music.getAlia()))
                                        .replace(ARG.player, music.getCall());
                                AllMusic.side.broadcastInTask(info);
                            }
                        }
                        if (PlayMusic.nowPlayMusic.getPicUrl() != null) {
                            AllMusic.side.sendPic(PlayMusic.nowPlayMusic.getPicUrl());
                        }
                        if (PlayMusic.nowPlayMusic.isTrial()) {
                            AllMusic.side.broadcastInTask(AllMusic.getMessage().musicPlay.trail);
                            PlayMusic.musicLessTime = PlayMusic.nowPlayMusic.getTrialInfo().end;
                            PlayMusic.musicNowTime = PlayMusic.nowPlayMusic.getTrialInfo().start;
                        }

                        AllMusic.side.updateInfo();

                        while (PlayMusic.musicLessTime > 0) {
                            HudUtils.sendHudNowData();
                            HudUtils.sendHudTime();
                            if (PlayMusic.nowPlayMusic == null || !AllMusic.side.needPlay(PlayMusic.nowPlayMusic.isList())) {
                                PlayMusic.musicLessTime = 10;
                            }
                            Thread.sleep(AllMusic.getConfig().sendDelay);
                        }
                        AllMusic.side.sendStop();
                    } else {
                        String data = AllMusic.getMessage().musicPlay.emptyCanPlay;
                        AllMusic.side.broadcastInTask(data.replace(ARG.musicId, PlayMusic.nowPlayMusic.getId()));
                    }
                    clear();
                }
            } catch (Exception e) {
                AllMusic.log.data("<red>歌曲播放出现错误");
                e.printStackTrace();
            }
        }
        AllMusic.log.data("歌曲播放线程停止");
    }
}
