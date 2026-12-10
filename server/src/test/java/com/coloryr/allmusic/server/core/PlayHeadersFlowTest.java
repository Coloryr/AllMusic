package com.coloryr.allmusic.server.core;

import com.coloryr.allmusic.codec.CommandType;
import com.coloryr.allmusic.codec.HudPosObj;
import com.coloryr.allmusic.codec.MusicPack;
import com.coloryr.allmusic.server.core.music.LyricSave;
import com.coloryr.allmusic.server.core.music.PlayMusic;
import com.coloryr.allmusic.server.core.music.PlayRuntime;
import com.coloryr.allmusic.server.core.objs.music.PlayerAddMusicObj;
import com.coloryr.allmusic.server.core.objs.music.SearchPageObj;
import com.coloryr.allmusic.server.core.objs.music.SongInfoObj;
import com.coloryr.allmusic.server.core.saves.BanSave;
import com.coloryr.allmusic.server.core.saves.HudSave;
import com.coloryr.allmusic.server.core.side.BaseSide;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class PlayHeadersFlowTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    private RecordingSide side;

    @Before
    public void setUp() throws Exception {
        side = new RecordingSide("p1", "player2");
        AllMusic.side = side;
        AllMusic.log = component -> {};
        File root = tempDir.newFolder("allmusic");
        BanSave.init(root);
        BanSave.loadBan();
        HudSave.init(root);
        HudSave.defaultHud = HudPosObj.make();
        HudSave.HudList.put("p1", HudPosObj.make());
        HudSave.HudList.put("player2", HudPosObj.make());
        PlayMusic.clearNowPlayer();
        PlayMusic.nowPlayMusic = null;
        PlayMusic.url = null;
        PlayMusic.headers = Collections.emptyMap();
    }

    @After
    public void tearDown() {
        PlayMusic.clearNowPlayer();
        PlayMusic.nowPlayMusic = null;
        PlayMusic.url = null;
        PlayMusic.headers = Collections.emptyMap();
        AllMusic.side = null;
    }

    @Test
    public void sendMusicWithHeadersEmitsPlayHeadersThenPlay() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", "https://www.bilibili.com/");
        headers.put("Origin", "https://www.bilibili.com");
        String url = "https://upos-sz-1.bilivideo.com/a.m4a";

        side.sendMusic("p1", url, headers);
        Assert.assertEquals(2, side.sent.size());
        Assert.assertEquals(CommandType.PLAY_HEADERS, side.sent.get(0).pack.type);
        MusicPack.PlayHeadersMusicPack first = (MusicPack.PlayHeadersMusicPack) side.sent.get(0).pack;
        Assert.assertEquals(url, first.url);
        Assert.assertEquals("https://www.bilibili.com/", first.headers.get("Referer"));
        Assert.assertEquals(CommandType.PLAY, side.sent.get(1).pack.type);
        Assert.assertEquals(url, ((MusicPack.StringMusicPack) side.sent.get(1).pack).data);

        side.sent.clear();
        side.sendMusic(url, headers);
        Assert.assertEquals(4, side.sent.size());
        Assert.assertEquals(CommandType.PLAY_HEADERS, side.sent.get(0).pack.type);
        Assert.assertEquals(CommandType.PLAY, side.sent.get(1).pack.type);
        Assert.assertEquals(CommandType.PLAY_HEADERS, side.sent.get(2).pack.type);
        Assert.assertEquals(CommandType.PLAY, side.sent.get(3).pack.type);
    }

    @Test
    public void sendMusicWithEmptyHeadersEmitsOnlyPlayPacket() {
        String url = "https://cdn.example/song.mp3";
        side.sendMusic("p1", url, Collections.emptyMap());
        Assert.assertEquals(1, side.sent.size());
        Assert.assertEquals(CommandType.PLAY, side.sent.get(0).pack.type);
        Assert.assertEquals(url, ((MusicPack.StringMusicPack) side.sent.get(0).pack).data);
    }

    @Test
    public void resolvePlayHeadersIsolatesNullApiAndPluginException() {
        Assert.assertTrue(PlayRuntime.resolvePlayHeaders(null, "id", "https://cdn.example/a.m4a").isEmpty());

        IMusicApi throwingApi = new StubApi() {
            @Override
            public Map<String, String> getPlayHeaders(String id, String url) {
                throw new RuntimeException("boom");
            }
        };
        Assert.assertTrue(PlayRuntime.resolvePlayHeaders(throwingApi, "id", "https://cdn.example/a.m4a").isEmpty());

        IMusicApi okApi = new StubApi() {
            @Override
            public Map<String, String> getPlayHeaders(String id, String url) {
                Map<String, String> map = new LinkedHashMap<>();
                map.put("Referer", "https://www.bilibili.com/");
                map.put("Range", "bytes=0-1");
                return map;
            }
        };
        Map<String, String> resolved = PlayRuntime.resolvePlayHeaders(okApi, "BV1x", "https://upos.bilivideo.com/a.m4a");
        Assert.assertEquals(1, resolved.size());
        Assert.assertEquals("https://www.bilibili.com/", resolved.get("Referer"));
    }

    @Test
    public void midwayJoinResendsStoredPlayHeaders() {
        PlayMusic.nowPlayMusic = new SongInfoObj(
                "author", "name", "BV1xx", "", "p1", "Bilibili",
                false, 10000L, null, false, null, "bilibili");
        PlayMusic.url = "https://upos-sz-1.bilivideo.com/midway.m4a";
        PlayMusic.headers = Collections.singletonMap("Referer", "https://www.bilibili.com/");

        AllMusic.sendJoinPlayToPlayer("player2");

        List<CommandType> types = new ArrayList<>();
        for (SentPacket packet : side.sent) {
            if ("player2".equals(packet.player)) {
                types.add(packet.pack.type);
            }
        }
        int headerIdx = types.indexOf(CommandType.PLAY_HEADERS);
        int playIdx = types.indexOf(CommandType.PLAY);
        Assert.assertTrue(headerIdx >= 0);
        Assert.assertEquals(headerIdx + 1, playIdx);

        PlayRuntime.clear();
        Assert.assertNull(PlayMusic.url);
        Assert.assertTrue(PlayMusic.headers.isEmpty());
    }

    @Test
    public void joinPlaySkipsSafelyWhenTrackClearsBeforeDispatch() {
        PlayMusic.nowPlayMusic = new SongInfoObj(
                "author", "name", "BV1xx", "", "p1", "Bilibili",
                false, 10000L, null, false, null, "bilibili");
        PlayMusic.url = null;
        PlayMusic.headers = Collections.singletonMap("Referer", "https://www.bilibili.com/");

        AllMusic.sendJoinPlayToPlayer("player2");
        Assert.assertTrue(side.sent.isEmpty());
    }

    @Test
    public void concurrentSendMusicKeepsPlayHeadersPairedWithPlay() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        int iterations = 100;
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(iterations);
        String urlA = "https://upos-sz-1.bilivideo.com/a.m4a";
        String urlB = "https://upos-sz-2.bilivideo.com/b.m4a";
        Map<String, String> headers = Collections.singletonMap("Referer", "https://www.bilibili.com/");

        for (int i = 0; i < 4; i++) {
            final int worker = i;
            pool.execute(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int j = worker; j < iterations; j += 4) {
                    String targetUrl = (j % 2 == 0) ? urlA : urlB;
                    side.sendMusic("p1", targetUrl, headers);
                    done.countDown();
                }
            });
        }
        Assert.assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        Assert.assertTrue(done.await(10, TimeUnit.SECONDS));
        pool.shutdown();

        Assert.assertEquals(iterations * 2, side.sent.size());
        for (int i = 0; i < side.sent.size(); i += 2) {
            SentPacket first = side.sent.get(i);
            SentPacket second = side.sent.get(i + 1);
            Assert.assertEquals(CommandType.PLAY_HEADERS, first.pack.type);
            Assert.assertEquals(CommandType.PLAY, second.pack.type);
            String hUrl = ((MusicPack.PlayHeadersMusicPack) first.pack).url;
            String pUrl = ((MusicPack.StringMusicPack) second.pack).data;
            Assert.assertEquals(hUrl, pUrl);
        }
    }

    private static final class SentPacket {
        final String player;
        final MusicPack pack;

        SentPacket(String player, MusicPack pack) {
            this.player = player;
            this.pack = pack;
        }
    }

    private static final class RecordingSide extends BaseSide {
        final List<String> players;
        final List<SentPacket> sent = Collections.synchronizedList(new ArrayList<>());

        RecordingSide(String... names) {
            this.players = Arrays.asList(names);
        }

        @Override
        public void runTask(Runnable run) {
            run.run();
        }

        @Override
        public void runTask(Runnable run, int delay) {
        }

        @Override
        public boolean checkPermission(Object player) {
            return true;
        }

        @Override
        public boolean isPlayer(Object source) {
            return true;
        }

        @Override
        public boolean checkPermission(Object player, String permission) {
            return true;
        }

        @Override
        public boolean needPlay(boolean islist) {
            return true;
        }

        @Override
        public Collection<?> getPlayers() {
            return players;
        }

        @Override
        public String getPlayerName(Object player) {
            return String.valueOf(player);
        }

        @Override
        public String getPlayerServer(Object player) {
            return null;
        }

        @Override
        public void send(Object player, MusicPack pack) {
            sent.add(new SentPacket(String.valueOf(player), pack));
        }

        @Override
        public Object getPlayer(String player) {
            for (String item : players) {
                if (item.equalsIgnoreCase(player)) {
                    return item;
                }
            }
            return null;
        }

        @Override
        public void sendBar(Object player, Component data) {
        }

        @Override
        public File getFolder() {
            return new File(".");
        }

        @Override
        public void sendMessage(Object obj, Component message) {
        }

        @Override
        public boolean onMusicPlay(SongInfoObj obj) {
            return false;
        }

        @Override
        public boolean onMusicAdd(Object obj, PlayerAddMusicObj music) {
            return false;
        }

        @Override
        public void broadcast(Component data) {
        }

        @Override
        public Component miniMessage(String input) {
            return Component.text(input == null ? "" : input);
        }

        @Override
        public Component miniMessageRun(String input, String command) {
            return miniMessage(input);
        }

        @Override
        public Component miniMessageSuggest(String input, String command) {
            return miniMessage(input);
        }
    }

    private static class StubApi implements IMusicApi {
        @Override
        public void reload(File path) {
        }

        @Override
        public String getId() {
            return "stub";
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
    }
}
