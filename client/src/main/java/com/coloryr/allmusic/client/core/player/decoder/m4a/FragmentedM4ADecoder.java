package com.coloryr.allmusic.client.core.player.decoder.m4a;

import com.coloryr.allmusic.client.core.player.decoder.BuffPack;
import com.coloryr.allmusic.client.core.player.decoder.IDecoder;
import com.coloryr.allmusic.client.core.player.decoder.m4a.aac.Decoder;
import com.coloryr.allmusic.client.core.player.decoder.m4a.aac.SampleBuffer;
import com.coloryr.allmusic.client.core.player.decoder.m4a.mp4.MP4Container;
import com.coloryr.allmusic.client.core.player.decoder.m4a.mp4.api.AudioTrack;
import com.coloryr.allmusic.client.core.player.decoder.m4a.mp4.api.Track;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 分片 MP4（fMP4）音频解码器。
 * <p>
 * B 站返回的 DASH 音频把样本索引放在各个 moof 分片里，普通 MP4 的样本表为空，
 * 现有 M4ADecoder 因此读不到任何帧。本类改为读取初始化区拿到音轨与 AAC 配置，
 * 再按分片里的 trun 记录定位样本，复用同一套 AAC 解码。
 */
public class FragmentedM4ADecoder implements IDecoder {

    private static final int MAX_SAMPLE_SIZE = 1 << 20;

    private final RandomAccessFile file;
    private final Decoder decoder;
    private final int sampleRate;
    private final int channels;
    private final List<Sample> samples = new ArrayList<Sample>();

    private int current;
    private long position;

    public FragmentedM4ADecoder(File source) throws IOException {
        this.file = new RandomAccessFile(source, "r");
        try {
            Decoder created = null;
            int rate = 0;
            int channel = 0;
            MP4Container container = new MP4Container(file);
            if (container.getMovie() != null) {
                for (Track track : container.getMovie().getTracks()) {
                    if (!(track instanceof AudioTrack)) {
                        continue;
                    }
                    AudioTrack audio = (AudioTrack) track;
                    byte[] config = audio.getDecoderSpecificInfo();
                    if (config == null || config.length == 0) {
                        throw new IOException("audio track has no decoder config");
                    }
                    created = new Decoder(config);
                    rate = audio.getSampleRate();
                    channel = audio.getChannelCount();
                    break;
                }
            }
            if (created == null) {
                throw new IOException("no audio track in fragmented mp4");
            }
            this.decoder = created;
            this.sampleRate = rate > 0 ? rate : 44100;
            this.channels = channel > 0 ? channel : 2;
            readFragments();
            if (samples.isEmpty()) {
                throw new IOException("fragmented mp4 has no audio samples");
            }
        } catch (IOException e) {
            file.close();
            throw e;
        } catch (RuntimeException e) {
            file.close();
            throw new IOException("cannot read fragmented mp4: " + e, e);
        }
    }

    private void readFragments() throws IOException {
        long length = file.length();
        long offset = 0L;
        while (offset < length) {
            file.seek(offset);
            long size = readUInt32();
            String type = readType();
            long end;
            if (size == 1L) {
                size = readUInt64();
                if (size < 16L) {
                    throw new IOException("bad box size");
                }
                end = offset + size;
            } else if (size == 0L) {
                end = length;
            } else {
                if (size < 8L) {
                    throw new IOException("bad box size");
                }
                end = offset + size;
            }
            if (end > length || end <= offset) {
                throw new IOException("box out of range");
            }
            if ("moof".equals(type)) {
                parseMoof(offset, end);
            }
            offset = end;
        }
    }

    private void parseMoof(long start, long end) throws IOException {
        while (file.getFilePointer() < end) {
            long offset = file.getFilePointer();
            long size = readUInt32();
            String type = readType();
            if (size < 8L || offset + size > end) {
                throw new IOException("bad box in moof");
            }
            if ("traf".equals(type)) {
                parseTraf(start, offset + size);
            }
            file.seek(offset + size);
        }
    }

    private void parseTraf(long moofStart, long end) throws IOException {
        long duration = 0L;
        long size = 0L;
        long baseOffset = -1L;
        while (file.getFilePointer() < end) {
            long offset = file.getFilePointer();
            long boxSize = readUInt32();
            String type = readType();
            if (boxSize < 8L || offset + boxSize > end) {
                throw new IOException("bad box in traf");
            }
            long boxEnd = offset + boxSize;
            if ("tfhd".equals(type)) {
                readUInt8();
                long flags = readUInt24();
                readUInt32();
                if ((flags & 0x1L) != 0L) {
                    baseOffset = readUInt64();
                }
                if ((flags & 0x2L) != 0L) {
                    readUInt32();
                }
                if ((flags & 0x8L) != 0L) {
                    duration = readUInt32();
                }
                if ((flags & 0x10L) != 0L) {
                    size = readUInt32();
                }
                if ((flags & 0x20L) != 0L) {
                    readUInt32();
                }
            } else if ("trun".equals(type)) {
                readUInt8();
                long flags = readUInt24();
                long count = readUInt32();
                long dataOffset = 0L;
                if ((flags & 0x1L) != 0L) {
                    dataOffset = readInt32();
                }
                if ((flags & 0x4L) != 0L) {
                    readUInt32();
                }
                // trun 的 data_offset 以 moof 起点为基准
                long cursor = (baseOffset >= 0L ? baseOffset : moofStart) + dataOffset;
                long length = file.length();
                for (long i = 0L; i < count; i++) {
                    long sampleSize = size;
                    if ((flags & 0x100L) != 0L) {
                        readUInt32();
                    }
                    if ((flags & 0x200L) != 0L) {
                        sampleSize = readUInt32();
                    }
                    if ((flags & 0x400L) != 0L) {
                        readUInt32();
                    }
                    if ((flags & 0x800L) != 0L) {
                        readUInt32();
                    }
                    if (sampleSize <= 0L || sampleSize > MAX_SAMPLE_SIZE) {
                        throw new IOException("bad sample size " + sampleSize);
                    }
                    if (cursor < 0L || cursor + sampleSize > length) {
                        throw new IOException("sample out of file");
                    }
                    samples.add(new Sample(cursor, (int) sampleSize));
                    cursor += sampleSize;
                }
            }
            file.seek(boxEnd);
        }
    }

    private long readUInt32() throws IOException {
        return file.readInt() & 0xFFFFFFFFL;
    }

    private int readInt32() throws IOException {
        return file.readInt();
    }

    private long readUInt64() throws IOException {
        return file.readLong();
    }

    private long readUInt24() throws IOException {
        int a = file.readUnsignedByte();
        int b = file.readUnsignedByte();
        int c = file.readUnsignedByte();
        return ((long) a << 16) | ((long) b << 8) | c;
    }

    private int readUInt8() throws IOException {
        return file.readUnsignedByte();
    }

    private String readType() throws IOException {
        byte[] buf = new byte[4];
        file.readFully(buf);
        return new String(buf, StandardCharsets.ISO_8859_1);
    }

    @Override
    public BuffPack decodeFrame() throws Exception {
        if (current >= samples.size()) {
            return null;
        }
        Sample sample = samples.get(current++);
        byte[] data = new byte[sample.size];
        file.seek(sample.offset);
        file.readFully(data);
        SampleBuffer buffer = new SampleBuffer();
        decoder.decodeFrame(data, buffer);
        BuffPack pack = new BuffPack();
        pack.len = buffer.getData().length;
        pack.buff = buffer.getData();
        if (buffer.isBigEndian()) {
            for (int i = 0; i < pack.len; i += 2) {
                if (i + 1 < pack.len) {
                    byte temp = pack.buff[i + 1];
                    pack.buff[i + 1] = pack.buff[i];
                    pack.buff[i] = temp;
                }
            }
        }
        return pack;
    }

    @Override
    public void close() throws Exception {
        file.close();
    }

    @Override
    public boolean set() throws Exception {
        return decoder != null;
    }

    @Override
    public int getOutputFrequency() {
        return sampleRate;
    }

    @Override
    public int getOutputChannels() {
        return channels;
    }

    @Override
    public void set(int time) {
        long target = Math.max(0, time);
        int index = (int) (target * sampleRate / 1000L / 1024L);
        current = Math.min(Math.max(index, 0), samples.size());
    }

    private static final class Sample {
        private final long offset;
        private final int size;

        private Sample(long offset, int size) {
            this.offset = offset;
            this.size = size;
        }
    }
}