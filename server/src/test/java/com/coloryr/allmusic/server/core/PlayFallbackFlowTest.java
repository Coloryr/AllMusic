package com.coloryr.allmusic.server.core;

import com.coloryr.allmusic.codec.CommandType;
import com.coloryr.allmusic.codec.MusicPack;
import com.coloryr.allmusic.server.core.music.LyricSave;
import com.coloryr.allmusic.server.core.music.PlayMusic;
import com.coloryr.allmusic.server.core.music.PlayRuntime;
import com.coloryr.allmusic.server.core.objs.music.PlayerAddMusicObj;
import com.coloryr.allmusic.server.core.objs.music.SearchPageObj;
import com.coloryr.allmusic.server.core.objs.music.SongInfoObj;
import com.coloryr.allmusic.server.core.side.BaseSide;
import com.coloryr.allmusic.server.core.side.IAllMusicLogger;
import net.kyori.adventure.text.Component;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class PlayFallbackFlowTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    private BaseSide prevSide;
    private IAllMusicLogger prevLog;
    private File prevBasePath;
    private SongInfoObj prevSong;
    private String prevUrl;
    private Map<String, String> prevHeaders;
    private Map<String, Map<String, String>> prevBackupHeaders;

    private RecordingSide side;

    @Before
    public void setUp() throws Exception {
        prevSide = AllMusic.side;
        prevLog = AllMusic.log;
        prevBasePath = AllMusic.basePath;
        prevSong = PlayMusic.nowPlayMusic;
        prevUrl = PlayMusic.url;
        prevHeaders = PlayMusic.headers;
        prevBackupHeaders = PlayMusic.backupHeaders;

        File folder = tempDir.newFolder("allmusic-server");
        side = new RecordingSide(folder);
        AllMusic.side = side;
        AllMusic.log = data -> {};
        AllMusic.init(folder);
    }

    @After
    public void tearDown() {
        PlayMusic.nowPlayMusic = prevSong;
        PlayMusic.url = prevUrl;
        PlayMusic.headers = prevHeaders == null ? Collections.emptyMap() : prevHeaders;
        PlayMusic.backupHeaders = prevBackupHeaders == null ? Collections.emptyMap() : prevBackupHeaders;
        AllMusic.side = prevSide;
        AllMusic.log = prevLog;
        AllMusic.basePath = prevBasePath;
    }

    @Test
    public void resolvePlayBackupsDeduplicatesCapsAndIsolatesExceptions() {
        IMusicApi throwingApi = new BaseApi() {
            @Override
            public List<String> getPlayBackupUrls(String id) {
                throw new RuntimeException("boom");
            }
        };
        Assert.assertTrue(PlayRuntime.resolvePlayBackups(
                throwingApi, "BV1x", "https://primary.bilivideo.com/p.m4a").isEmpty());

        final String primary = "https://upos-sz-mirrorali.bilivideo.com/p.m4a";
        List<String> raw = new ArrayList<>();
        raw.add(primary);
        for (int i = 1; i <= 8; i++) {
            raw.add("https://cdn" + i + ".bilivideo.com/b" + i + ".m4a");
        }
        raw.add("https://cdn1.bilivideo.com/b1.m4a");

        IMusicApi okApi = new BaseApi() {
            @Override
            public List<String> getPlayBackupUrls(String id) {
                return raw;
            }

            @Override
            public Map<String, String> getPlayHeaders(String id, String url) {
                if (url.contains("cdn3.")) {
                    return Collections.emptyMap();
                }
                return Collections.singletonMap("Referer", "https://www.bilibili.com/");
            }
        };

        Map<String, Map<String, String>> backups = PlayRuntime.resolvePlayBackups(okApi, "BV1x", primary);
        Assert.assertEquals(PlayRuntime.MAX_BACKUP_URLS, backups.size());
        Assert.assertFalse(backups.containsKey(primary));
        Assert.assertEquals("https://www.bilibili.com/",
                backups.get("https://cdn1.bilivideo.com/b1.m4a").get("Referer"));
        Assert.assertTrue(backups.get("https://cdn3.bilivideo.com/b3.m4a").isEmpty());
    }

    @Test
    public void emitOrderKeepsPrimaryPlayHeadersLastRightBeforePlay() {
        String primary = "https://xy220.mcdn.bilivideo.cn:8082/p.m4a";
        String backup1 = "https://upos-sz-mirrorcos.bilivideo.com/b1.m4a";
        String backup2 = "https://upos-sz-mirrorali.bilivideo.com/b2.m4a";

        Map<String, String> biliHeaders = Collections.singletonMap("Referer", "https://www.bilibili.com/");
        Map<String, Map<String, String>> backups = new LinkedHashMap<>();
        backups.put(backup1, biliHeaders);
        backups.put(backup2, biliHeaders);

        // 即便主链接为无需 Referer 的 mcdn（请求头为空），存在备用地址时仍必须最后重发主链接头包以兼容旧客户端。
        side.sendMusic("player2", primary, Collections.emptyMap(), backups);

        List<MusicPack> playPacks = new ArrayList<>();
        for (MusicPack pack : side.packs) {
            if (pack.type == CommandType.PLAY_HEADERS || pack.type == CommandType.PLAY) {
                playPacks.add(pack);
            }
        }
        Assert.assertEquals(4, playPacks.size());
        Assert.assertEquals(backup1, ((MusicPack.PlayHeadersMusicPack) playPacks.get(0)).url);
        Assert.assertEquals(backup2, ((MusicPack.PlayHeadersMusicPack) playPacks.get(1)).url);
        MusicPack.PlayHeadersMusicPack finalHeaderPack = (MusicPack.PlayHeadersMusicPack) playPacks.get(2);
        Assert.assertEquals(primary, finalHeaderPack.url);
        Assert.assertTrue(finalHeaderPack.headers.isEmpty());
        Assert.assertEquals(CommandType.PLAY, playPacks.get(3).type);
        Assert.assertEquals(primary, ((MusicPack.StringMusicPack) playPacks.get(3)).data);

        side.packs.clear();
        PlayMusic.nowPlayMusic = new SongInfoObj();
        PlayMusic.headers = Collections.emptyMap();
        PlayMusic.backupHeaders = backups;
        PlayMusic.url = primary;
        AllMusic.sendJoinPlayToPlayer("player2");

        int playHeadersCount = 0;
        CommandType lastType = null;
        for (MusicPack pack : side.packs) {
            if (pack.type == CommandType.PLAY_HEADERS) {
                playHeadersCount++;
            }
            if (pack.type == CommandType.PLAY_HEADERS || pack.type == CommandType.PLAY) {
                lastType = pack.type;
            }
        }
        Assert.assertEquals(3, playHeadersCount);
        Assert.assertEquals(CommandType.PLAY, lastType);
    }

    private abstract static class BaseApi implements IMusicApi {
        @Override public void reload(File path) {}
        @Override public String getId() { return "test"; }
        @Override public SongInfoObj getMusic(String id, String player, boolean isList) { return null; }
        @Override public SearchPageObj search(String[] args) { return null; }
        @Override public void setList(String id, Object sender) {}
        @Override public LyricSave getLyric(String id) { return new LyricSave(); }
        @Override public String getPlayUrl(String id) { return null; }
        @Override public boolean isBusy() { return false; }
        @Override public String getMusicId(String arg) { return arg; }
        @Override public boolean checkId(String id) { return true; }
        @Override public void command(Object sender, String name, String[] args) {}
        @Override public List<String> tab(Object sender, String name, String[] args) {
            return Collections.emptyList();
        }
    }

    private static final class RecordingSide extends BaseSide {
        private final File folder;
        final List<MusicPack> packs = new ArrayList<>();

        RecordingSide(File folder) {
            this.folder = folder;
        }

        @Override public void runTask(Runnable run) { run.run(); }
        @Override public void runTask(Runnable run, int delay) {}
        @Override public boolean checkPermission(Object player) { return true; }
        @Override public boolean isPlayer(Object source) { return true; }
        @Override public boolean checkPermission(Object player, String permission) { return true; }
        @Override public boolean needPlay(boolean islist) { return true; }
        @Override public Collection<?> getPlayers() { return Arrays.asList("player2"); }
        @Override public String getPlayerName(Object player) { return String.valueOf(player); }
        @Override public String getPlayerServer(Object player) { return "gtnh1"; }
        @Override public void send(Object player, MusicPack pack) { packs.add(pack); }
        @Override public Object getPlayer(String player) { return player; }
        @Override public void sendBar(Object player, Component data) {}
        @Override public File getFolder() { return folder; }
        @Override public void sendMessage(Object obj, Component message) {}
        @Override public boolean onMusicPlay(SongInfoObj obj) { return false; }
        @Override public boolean onMusicAdd(Object obj, PlayerAddMusicObj music) { return false; }
        @Override public void broadcast(Component data) {}
        @Override public Component miniMessage(String input) { return Component.text(input); }
        @Override public Component miniMessageRun(String input, String command) { return Component.text(input); }
        @Override public Component miniMessageSuggest(String input, String command) { return Component.text(input); }
    }
}
