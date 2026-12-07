package com.coloryr.allmusic.client.core;

import com.coloryr.allmusic.client.core.objs.PlayTaskObj;
import com.coloryr.allmusic.client.core.render.PictureFrameBuffer;
import com.coloryr.allmusic.client.core.render.TextFrameBuffer;
import com.coloryr.allmusic.client.core.render.TextureRender;
import com.coloryr.allmusic.codec.CommandType;
import com.coloryr.allmusic.codec.MusicPack;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public class PlayFallbackClientTest {

    private HttpServer server;
    private AllMusicBridge previousBridge;
    private List<String> chatMessages;

    @Before
    public void setUp() {
        AllMusicCore.clearPendingHeaders();
        previousBridge = AllMusicCore.bridge;
        chatMessages = new ArrayList<>();
        AllMusicCore.bridge = new RecordingBridge(chatMessages);
        AllMusicCore.client = AllMusicCore.createHttpClient();
    }

    @After
    public void tearDown() {
        AllMusicCore.clearPendingHeaders();
        AllMusicCore.bridge = previousBridge;
        if (AllMusicCore.client != null) {
            try {
                AllMusicCore.client.close();
            } catch (IOException ignored) {
            }
            AllMusicCore.client = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    public void packDoCollectsOrderedBackupsWhileKeepingLastPrimaryForLegacyMatch() {
        String backup1 = "https://upos-sz-mirrorcos.bilivideo.com/b1.m4a";
        String backup2 = "https://xy220.mcdn.bilivideo.cn:8082/b2.m4a";
        String primary = "https://upos-sz-mirrorali.bilivideo.com/p.m4a";
        Map<String, String> biliHeaders = new LinkedHashMap<>();
        biliHeaders.put("Referer", "https://www.bilibili.com/");
        biliHeaders.put("Origin", "https://www.bilibili.com");

        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(backup1, biliHeaders));
        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(backup2, Collections.<String, String>emptyMap()));
        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(primary, biliHeaders));

        AllMusicCore.PendingPlayAuth auth = AllMusicCore.consumePendingAuthForPlay(primary);
        Assert.assertEquals("https://www.bilibili.com/", auth.headers.get("Referer"));
        Assert.assertEquals(2, auth.backupHeaders.size());
        List<String> keys = new ArrayList<>(auth.backupHeaders.keySet());
        Assert.assertEquals(backup1, keys.get(0));
        Assert.assertEquals(backup2, keys.get(1));
        Assert.assertEquals("https://www.bilibili.com/", auth.backupHeaders.get(backup1).get("Referer"));
        Assert.assertTrue(auth.backupHeaders.get(backup2).isEmpty());

        // 若 PLAY URL 与批内最后一条主 URL 不匹配，整批头部和备用地址都应清空，避免串歌。
        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(backup1, biliHeaders));
        AllMusicCore.packDo(new MusicPack.PlayHeadersMusicPack(primary, biliHeaders));
        AllMusicCore.PendingPlayAuth mismatch = AllMusicCore.consumePendingAuthForPlay("https://other/x.mp3");
        Assert.assertTrue(mismatch.headers.isEmpty());
        Assert.assertTrue(mismatch.backupHeaders.isEmpty());
        Assert.assertTrue(AllMusicCore.consumePendingHeadersForPlay(primary).isEmpty());
    }

    @Test
    public void fallsBackAcross403And302ToHeaderlessCandidate() throws Exception {
        final AtomicBoolean primarySawReferer = new AtomicBoolean(false);
        final AtomicBoolean mcdnHadReferer = new AtomicBoolean(false);
        final byte[] minimalMp3 = new byte[417 * 3];
        for (int offset = 0; offset < minimalMp3.length; offset += 417) {
            minimalMp3[offset] = (byte) 0xFF;
            minimalMp3[offset + 1] = (byte) 0xFB;
            minimalMp3[offset + 2] = (byte) 0x90;
            minimalMp3[offset + 3] = 0x00;
        }

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final int port = server.getAddress().getPort();
        server.createContext("/primary-403", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                if ("https://www.bilibili.com/".equals(exchange.getRequestHeaders().getFirst("Referer"))) {
                    primarySawReferer.set(true);
                }
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
            }
        });
        server.createContext("/redirect-403", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/pcdn-403");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            }
        });
        server.createContext("/pcdn-403", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
            }
        });
        server.createContext("/mcdn-ok", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                if (exchange.getRequestHeaders().containsKey("Referer")) {
                    mcdnHadReferer.set(true);
                }
                exchange.sendResponseHeaders(200, minimalMp3.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(minimalMp3);
                }
            }
        });
        server.start();

        Map<String, String> biliHeaders = Collections.singletonMap("Referer", "https://www.bilibili.com/");
        String url1 = "http://127.0.0.1:" + port + "/primary-403?token=secret";
        String url2 = "http://127.0.0.1:" + port + "/redirect-403?token=secret";
        String url3 = "http://127.0.0.1:" + port + "/mcdn-ok?token=secret";

        Map<String, Map<String, String>> backups = new LinkedHashMap<>();
        backups.put(url2, biliHeaders);
        backups.put(url3, Collections.<String, String>emptyMap());

        AllMusicPlayer player = AllMusicPlayer.createForTest();
        player.setMusic(url1, biliHeaders, backups);
        PlayTaskObj task = player.popTaskForTest();
        Assert.assertNotNull(task);
        player.setCurrentTaskForTest(task);

        boolean opened = player.openWithFallback(task);
        Assert.assertTrue(opened);
        Assert.assertTrue(primarySawReferer.get());
        Assert.assertFalse(mcdnHadReferer.get());
        Assert.assertEquals(url3, task.url);
        Assert.assertTrue(task.headers.isEmpty());
        Assert.assertTrue(chatMessages.isEmpty());
        player.closePlayer();
    }

    @Test
    public void reportsSafeDiagnosticInChatWhenAllCandidatesFail() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/deny", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
            }
        });
        server.start();

        String secretUrl = "http://127.0.0.1:" + port + "/deny?upsig=very_secret_sig";
        AllMusicPlayer player = AllMusicPlayer.createForTest();
        player.setMusic(secretUrl, Collections.singletonMap("Referer", "https://www.bilibili.com/"),
                Collections.<String, Map<String, String>>emptyMap());
        PlayTaskObj task = player.popTaskForTest();
        Assert.assertNotNull(task);
        player.setCurrentTaskForTest(task);

        boolean opened = player.openWithFallback(task);
        Assert.assertFalse(opened);
        Assert.assertEquals(1, chatMessages.size());
        String msg = chatMessages.get(0);
        Assert.assertTrue(msg.startsWith("获取音乐失败"));
        Assert.assertTrue(msg.contains("Unexpected code 403"));
        Assert.assertTrue(msg.contains("127.0.0.1"));
        Assert.assertFalse(msg.contains("very_secret_sig"));

        String failure = AllMusicPlayer.formatHttpFailure(
                403, secretUrl, HttpClientContext.create(), Collections.singletonMap("Referer", "https://www.bilibili.com/"));
        Assert.assertTrue(failure.contains("headers=[Referer]"));
        Assert.assertFalse(failure.contains("very_secret_sig"));
    }

    private static final class RecordingBridge implements AllMusicBridge {
        private final List<String> messages;

        RecordingBridge(List<String> messages) {
            this.messages = messages;
        }

        @Override public int getScreenWidth() { return 800; }
        @Override public int getScreenHeight() { return 600; }
        @Override public int getTextWidth(String item) { return 0; }
        @Override public int getFontHeight() { return 9; }
        @Override public void sendMessage(String data) { messages.add(data); }
        @Override public float getVolume() { return 1.0f; }
        @Override public void stopPlayMusic() {}
        @Override public TextFrameBuffer makeTextRender(String name) { return null; }
        @Override public TextureRender makeTextureRender(String file) { return null; }
        @Override public PictureFrameBuffer makePictureRender(int size) { return null; }
        @Override public String readText(String file) { return ""; }
        @Override public InputStream readFile(String file) { return null; }
        @Override public void kick() {}
    }
}
