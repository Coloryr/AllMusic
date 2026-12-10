package com.coloryr.allmusic.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public class PlayHeadersCodecTest {

    @Test
    public void roundTripPlayHeadersPacket() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", "https://www.bilibili.com/");
        headers.put("Origin", "https://www.bilibili.com");

        String url = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/123.m4a";
        MusicPack.PlayHeadersMusicPack pack = new MusicPack.PlayHeadersMusicPack(url, headers);

        byte[] packedBytes = MusicPacketCodec.packBytes(pack);
        ByteBuf nettyBuf = MusicPacketCodec.pack(pack);
        byte[] nettyBytes = new byte[nettyBuf.readableBytes()];
        nettyBuf.readBytes(nettyBytes);
        nettyBuf.release();

        Assert.assertArrayEquals(packedBytes, nettyBytes);

        ByteBuf decodeBuf = Unpooled.wrappedBuffer(packedBytes);
        MusicPack decoded = MusicPacketCodec.decode(decodeBuf);
        Assert.assertEquals(0, decodeBuf.readableBytes());
        Assert.assertTrue(decoded instanceof MusicPack.PlayHeadersMusicPack);
        MusicPack.PlayHeadersMusicPack result = (MusicPack.PlayHeadersMusicPack) decoded;
        Assert.assertEquals(CommandType.PLAY_HEADERS, result.type);
        Assert.assertEquals(url, result.url);
        Assert.assertEquals(2, result.headers.size());
        Assert.assertEquals("https://www.bilibili.com/", result.headers.get("Referer"));
        Assert.assertEquals("https://www.bilibili.com", result.headers.get("Origin"));
    }

    @Test
    public void unknownOrdinalDecodesToStopAndClearsBuffer() {
        Assert.assertEquals(3, CommandType.PLAY.ordinal());
        Assert.assertEquals(9, CommandType.TIME.ordinal());
        Assert.assertEquals(10, CommandType.PLAY_HEADERS.ordinal());

        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(CommandType.values().length);
        buf.writeInt(42);
        buf.writeBytes("ignored-tail".getBytes(StandardCharsets.UTF_8));

        MusicPack decoded = MusicPacketCodec.decode(buf);
        Assert.assertEquals(CommandType.STOP, decoded.type);
        Assert.assertEquals(0, buf.readableBytes());
        buf.release();
    }

    @Test
    public void rejectsDangerousHeadersAndMalformedCount() {
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("Host", "evil.example");
        raw.put("range", "bytes=0-1");
        raw.put("Content-Length", "10");
        raw.put("Transfer-Encoding", "chunked");
        raw.put("Connection", "close");
        raw.put("Bad\r\nKey", "x");
        raw.put("Referer", "https://www.bilibili.com/\r\nX-Evil: 1");
        raw.put("   ", "blank");
        raw.put("Origin", "https://www.bilibili.com");
        for (int i = 0; i < 20; i++) {
            raw.put("X-Extra-" + i, "v" + i);
        }

        Map<String, String> clean = PlayHeaders.sanitize(raw);
        Assert.assertEquals(PlayHeaders.MAX_HEADERS, clean.size());
        Assert.assertFalse(clean.containsKey("Host"));
        Assert.assertFalse(clean.containsKey("range"));
        Assert.assertFalse(clean.containsKey("Content-Length"));
        Assert.assertFalse(clean.containsKey("Transfer-Encoding"));
        Assert.assertFalse(clean.containsKey("Connection"));
        Assert.assertFalse(clean.containsKey("Referer"));
        Assert.assertEquals("https://www.bilibili.com", clean.get("Origin"));

        byte[] urlBytes = "https://cdn.example/a.m4a".getBytes(StandardCharsets.UTF_8);
        for (int badCount : new int[]{-1, 999}) {
            ByteBuf buf = Unpooled.buffer();
            buf.writeByte(CommandType.PLAY_HEADERS.ordinal());
            buf.writeInt(urlBytes.length);
            buf.writeBytes(urlBytes);
            buf.writeInt(badCount);

            MusicPack decoded = MusicPacketCodec.decode(buf);
            Assert.assertTrue(decoded instanceof MusicPack.PlayHeadersMusicPack);
            MusicPack.PlayHeadersMusicPack pack = (MusicPack.PlayHeadersMusicPack) decoded;
            Assert.assertEquals("https://cdn.example/a.m4a", pack.url);
            Assert.assertTrue(pack.headers.isEmpty());
            Assert.assertEquals(0, buf.readableBytes());
            buf.release();
        }
    }

    @Test
    public void rejectsOversizedOrTruncatedUrlInPlayHeaders() {
        ByteBuf oversized = Unpooled.buffer();
        oversized.writeByte(CommandType.PLAY_HEADERS.ordinal());
        oversized.writeInt(99_999_999);
        oversized.writeBytes("truncated".getBytes(StandardCharsets.UTF_8));

        MusicPack decoded = MusicPacketCodec.decode(oversized);
        Assert.assertTrue(decoded instanceof MusicPack.PlayHeadersMusicPack);
        MusicPack.PlayHeadersMusicPack pack = (MusicPack.PlayHeadersMusicPack) decoded;
        Assert.assertEquals("", pack.url);
        Assert.assertTrue(pack.headers.isEmpty());
        Assert.assertEquals(0, oversized.readableBytes());
        oversized.release();
    }
}
