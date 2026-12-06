package com.coloryr.allmusic.client.core;

import com.coloryr.allmusic.client.core.objs.PlayTaskObj;
import com.coloryr.allmusic.codec.CommandType;
import com.coloryr.allmusic.codec.MusicPack;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class PlayHeadersClientTest {

    @Before
    public void setUp() {
        AllMusicCore.clearPendingHeaders();
    }

    @After
    public void tearDown() {
        AllMusicCore.clearPendingHeaders();
    }

    @Test
    public void pendingHeadersBindStrictlyToMatchingPlayUrl() {
        String urlA = "https://upos-sz-mirrorcos.bilivideo.com/a.m4a";
        String urlB = "https://m8.music.126.net/b.mp3";
        Map<String, String> bili = Collections.singletonMap("Referer", "https://www.bilibili.com/");

        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(urlA, bili));
        Map<String, String> consumedA = AllMusicCore.consumePendingHeadersForPlay(urlA);
        Assert.assertEquals("https://www.bilibili.com/", consumedA.get("Referer"));
        Assert.assertTrue(AllMusicCore.consumePendingHeadersForPlay(urlA).isEmpty());

        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(urlA, bili));
        Map<String, String> mismatchB = AllMusicCore.consumePendingHeadersForPlay(urlB);
        Assert.assertTrue(mismatchB.isEmpty());
        Assert.assertTrue(AllMusicCore.consumePendingHeadersForPlay(urlA).isEmpty());

        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(urlA, bili));
        AllMusicCore.packDo(new MusicPack(CommandType.STOP));
        Assert.assertTrue(AllMusicCore.consumePendingHeadersForPlay(urlA).isEmpty());

        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(urlA, bili));
        AllMusicCore.onServerQuit();
        Assert.assertTrue(AllMusicCore.consumePendingHeadersForPlay(urlA).isEmpty());
    }

    @Test
    public void buildRequestAttachesSanitizedHeadersAndStripsForbidden() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", "https://www.bilibili.com/");
        headers.put("Origin", "https://www.bilibili.com");
        headers.put("Range", "bytes=999-");
        headers.put("Host", "evil.example");
        headers.put("Content-Length", "10");
        headers.put("Bad\r\nKey", "x");

        PlayTaskObj task = new PlayTaskObj();
        task.url = "https://upos-sz-1.bilivideo.com/a.m4a";
        task.time = 0;
        task.headers = headers;

        HttpGet request = AllMusicPlayer.createAudioRequest(task, 128L);
        Assert.assertEquals("bytes=128-", request.getFirstHeader("Range").getValue());
        Assert.assertEquals("https://www.bilibili.com/", request.getFirstHeader("Referer").getValue());
        Assert.assertEquals("https://www.bilibili.com", request.getFirstHeader("Origin").getValue());
        Assert.assertNull(request.getFirstHeader("Host"));
        Assert.assertNull(request.getFirstHeader("Content-Length"));
    }

    @Test
    public void duplicateCheckConsidersBothUrlAndHeaders() {
        PlayTaskObj task = new PlayTaskObj();
        task.url = "https://cdn.example/1.m4a";
        task.headers = Collections.emptyMap();

        Assert.assertTrue(AllMusicPlayer.isSameTask(
                task, "https://cdn.example/1.m4a", Collections.emptyMap()));
        Assert.assertFalse(AllMusicPlayer.isSameTask(
                task, "https://cdn.example/1.m4a",
                Collections.singletonMap("Referer", "https://www.bilibili.com/")));
    }

    @Test
    public void noBilibiliHardcodingRemainsInAllMusicPlayer() {
        for (Method method : AllMusicPlayer.class.getDeclaredMethods()) {
            Assert.assertNotEquals("isBilibiliHost", method.getName());
        }
    }

    @Test
    public void readsChunkedMp4MagicHeaderCompletely() throws IOException {
        final byte[] fmp4 = new byte[]{
                0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', '6'
        };
        InputStream chunked = new ByteArrayInputStream(fmp4) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, 3));
            }
        };
        byte[] head = new byte[12];
        int headRead = AllMusicPlayer.readFullyUpTo(chunked, head);
        Assert.assertEquals(12, headRead);
        Assert.assertTrue(AllMusicPlayer.isFragmentedMp4Header(head, headRead));
    }

    @Test
    public void createsHttpClientWithTimeoutsCleanly() throws IOException {
        try (CloseableHttpClient client = AllMusicCore.createHttpClient()) {
            Assert.assertNotNull(client);
        }
    }

    @Test
    public void clearFailedTaskPreventsSetTimeRetryWhenTaskMatches() {
        AllMusicPlayer player = AllMusicPlayer.createForTest();
        player.setMusic("https://cdn.example/fail.m4a", Collections.emptyMap());
        PlayTaskObj first = player.popTaskForTest();
        Assert.assertNotNull(first);
        player.setCurrentTaskForTest(first);

        player.clearFailedTask(first);
        player.setTime(5000);
        Assert.assertNull(player.popTaskForTest());

        // 若期间已经切到新任务，清理旧任务不应误清当前任务
        PlayTaskObj replacement = new PlayTaskObj();
        replacement.url = "https://cdn.example/next.m4a";
        replacement.headers = Collections.emptyMap();
        player.setCurrentTaskForTest(replacement);
        player.clearFailedTask(first);
        player.setTime(2000);
        Assert.assertSame(replacement, player.popTaskForTest());
    }
}
