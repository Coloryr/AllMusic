package com.coloryr.allmusic.client.core;

import com.coloryr.allmusic.client.core.objs.PlayTaskObj;
import com.coloryr.allmusic.client.core.player.decoder.BuffPack;
import com.coloryr.allmusic.client.core.player.decoder.IDecoder;
import com.coloryr.allmusic.client.core.player.decoder.flac.FlacDecoder;
import com.coloryr.allmusic.client.core.player.decoder.m4a.FragmentedM4ADecoder;
import com.coloryr.allmusic.client.core.player.decoder.m4a.M4ADecoder;
import com.coloryr.allmusic.client.core.player.decoder.mp3.Mp3Decoder;
import com.coloryr.allmusic.client.core.player.decoder.ogg.OggDecoder;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.io.CloseMode;
import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL10;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

public class AllMusicPlayer extends InputStream {

    private final Stack<PlayTaskObj> tasks = new Stack<>();
    private final Semaphore semaphore = new Semaphore(0);
    private final Semaphore semaphoreReload = new Semaphore(0);

    private volatile PlayTaskObj nowTask;
    private CloseableHttpResponse response;
    private BufferedInputStream content;
    private boolean isClose = false;
    private boolean reload = false;
    private IDecoder decoder;
    private boolean isPlay = false;
    private boolean wait = false;
    private int index = -1;
    private final IntBuffer source;
    private long local;
    private long contentLength = -1;
    private boolean isRun;
    private boolean isChat;
    private int chatCount = 0;
    private volatile boolean downloading = false;
    private volatile int pendingTime = -1;
    private volatile long pendingAt = 0L;
    private File fragmentFile = null;
    private InputStream fragmentStream = null;

    /** 分片音频下载上限，64 MiB。 */
    private static final long MAX_FRAGMENT_BYTES = 64L * 1024L * 1024L;
    /** 分片音频下载总时限，90 秒。 */
    private static final long FRAGMENT_DEADLINE_MS = 90000L;

    public AllMusicPlayer(IntBuffer source) {
        this.source = source;
        new Thread(this::run, "allmusic_run").start();
        AllMusicCore.service.scheduleAtFixedRate(this::timerTick, 0, 10, TimeUnit.MILLISECONDS);
    }

    public void stop() {
        isRun = false;
        isClose = true;
        semaphore.release();
        semaphoreReload.release();
    }

    public void setChat() {
        isChat = true;
    }

    public void timerTick() {
        if (isPlay && nowTask != null) {
            nowTask.time += 10;
        }
    }

    public boolean isPlay() {
        return isPlay;
    }

    public void setTime(int time) {
        if (nowTask == null) {
            return;
        }
        if (downloading) {
            // 下载期间只记录最新位置，避免打断下载或从头开始
            pendingTime = time;
            pendingAt = System.nanoTime();
            return;
        }
        isClose = true;
        nowTask.time = time;
        tasks.clear();
        tasks.push(nowTask);
        semaphore.release();
    }

    public void connect() throws IOException {
        streamClose();
        contentLength = -1;
        HttpGet request = new HttpGet(nowTask.url);
        request.setHeader("Range", "bytes=" + local + "-");
        // B 站 CDN 的部分主机要求站内来源，缺失会返回 403。
        if (isBilibiliHost(nowTask.url)) {
            request.setHeader("Referer", "https://www.bilibili.com/");
            request.setHeader("Origin", "https://www.bilibili.com");
        }
        response = AllMusicCore.client.execute(request);
        int statusCode = response.getCode();
        if (statusCode < 200 || statusCode >= 400) {
            throw new IOException("Unexpected code " + statusCode);
        }
        HttpEntity entity = response.getEntity();
        if (entity == null) {
            throw new IOException("Response entity is null");
        }
        Header contentRange = response.getFirstHeader("Content-Range");
        if (contentRange != null) {
            String value = contentRange.getValue();
            int slash = value.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < value.length()) {
                try {
                    contentLength = Long.parseLong(value.substring(slash + 1).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (contentLength < 0 && local == 0) {
            contentLength = entity.getContentLength();
        }
        content = new BufferedInputStream(entity.getContent());
    }

    private void resetSource() {
        AL10.alSourceStop(index);
        AL10.alSourcei(index, AL10.AL_BUFFER, AL10.AL_NONE);

        int queued;
        do {
            queued = AL10.alGetSourcei(index, AL10.AL_BUFFERS_QUEUED);
            if (queued > 0) {
                int buffer = AL10.alSourceUnqueueBuffers(index);
                if (buffer != 0) {
                    AL10.alDeleteBuffers(buffer);
                }
            }
        } while (queued > 0);
    }

    private void checkChat() {
        if (isChat) {
            chatCount++;
            if (chatCount >= 200) {
                isChat = false;
                chatCount = 0;
            }
        }
    }

    private void dequeue() {
        int processed = AL10.alGetSourcei(index, AL10.AL_BUFFERS_PROCESSED);
        for (int i = 0; i < processed; i++) {
            int buffer = AL10.alSourceUnqueueBuffers(index);
            if (buffer != 0) {
                AL10.alDeleteBuffers(buffer);
            }
        }
    }

    private void checkVolume() {
        float temp = AllMusicCore.bridge.getVolume();
        float now = AL10.alGetSourcef(index, AL10.AL_GAIN);
        if (isChat) {
            temp *= 0.5F;
        }
        if (now != temp) {
            AL10.alSourcef(index, AL10.AL_GAIN, temp);
        }
    }

    private void run() {
        if (isRun) {
            return;
        }
        isRun = true;
        while (true) {
            try {
                semaphore.acquire();
                if (!isRun) {
                    return;
                }

                if (index == -1) {
                    index = AL10.alGenSources();
                    if (index == 0 && source != null) {
                        index = source.get(0);
                        if (index == 0) {
                            AllMusicCore.bridge.sendMessage("音频源创建失败");
                            return;
                        }
                    }
                }

                dequeue();
                resetSource();

                if (tasks.isEmpty()) {
                    continue;
                }

                nowTask = tasks.pop();
                if (nowTask == null || nowTask.url == null || nowTask.url.isEmpty()) {
                    continue;
                }
                tasks.clear();
                try {
                    local = 0;
                    connect();
                } catch (Exception e) {
                    e.printStackTrace();
                    AllMusicCore.bridge.sendMessage("获取音乐失败");
                    continue;
                }

                byte[] head = new byte[12];
                content.mark(12);
                int headRead = content.read(head);
                content.reset();
                boolean mp4 = headRead >= 8
                        && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p';
                // 只有分片 MP4 才需要先落盘；普通 M4A（中转产物与网易云）继续流式播放
                boolean fragmented = mp4 && headRead >= 12
                        && ((head[8] == 'i' && head[9] == 's' && head[10] == 'o')
                        || (head[8] == 'd' && head[9] == 'a' && head[10] == 's' && head[11] == 'h'));

                if (fragmented) {
                    PlayTaskObj currentTask = nowTask;
                    File source = null;
                    downloading = true;
                    pendingTime = -1;
                    try {
                        source = downloadFragment(currentTask);
                    } catch (Exception e) {
                        closeQuietly();
                        if (isRun && nowTask == currentTask) {
                            AllMusicCore.bridge.sendMessage("获取音乐失败");
                            e.printStackTrace();
                        }
                        continue;
                    } finally {
                        downloading = false;
                    }
                    if (!isRun) {
                        deleteFileQuietly(source);
                        closeQuietly();
                        return;
                    }
                    if (nowTask != currentTask) {
                        deleteFileQuietly(source);
                        closeQuietly();
                        continue;
                    }
                    fragmentFile = source;
                    try {
                        decoder = new FragmentedM4ADecoder(source);
                    } catch (Exception e) {
                        // 品牌像分片但实际是普通 MP4，回退到常规解码
                        try {
                            fragmentStream = new FileInputStream(source);
                            decoder = new M4ADecoder(fragmentStream);
                        } catch (Exception e2) {
                            AllMusicCore.bridge.sendMessage("不支持这样的文件播放");
                            e2.printStackTrace();
                            closeQuietly();
                            continue;
                        }
                    }
                } else if (head[0] == 0 && head[1] == 0 && head[2] == 0 && head[3] == 0x1c) {
                    decoder = new M4ADecoder(this);
                } else if ((head[0] == 'I' && head[1] == 'D' && head[2] == '3')
                        || (head[0] == (byte) 0xFF && head[1] == (byte) 0xFB)
                        || (head[0] == (byte) 0xFF && head[1] == (byte) 0xFA)
                        || (head[0] == (byte) 0xFF && head[1] == (byte) 0xF3)
                        || (head[0] == (byte) 0xFF && head[1] == (byte) 0xF2)
                        || (head[0] == (byte) 0xFF && head[1] == (byte) 0xE3)
                        || (head[0] == (byte) 0xFF && head[1] == (byte) 0xE2)) {
                    decoder = new Mp3Decoder(this);
                } else if (head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') {
                    decoder = new FlacDecoder(this);
                } else {
                    decoder = new OggDecoder(this);
                }

                if (!decoder.set()) {
                    AllMusicCore.bridge.sendMessage("不支持这样的文件播放");
                    closeQuietly();
                    continue;
                }

                isPlay = true;

                int frequency = decoder.getOutputFrequency();
                int channels = decoder.getOutputChannels();
                if (channels != 1 && channels != 2) {
                    closeQuietly();
                    continue;
                }
                if (pendingTime >= 0) {
                    // 下载期间收到过位置更新，按最新位置加上下载耗时起播
                    long elapsed = (System.nanoTime() - pendingAt) / 1000000L;
                    nowTask.time = pendingTime + (int) elapsed;
                    pendingTime = -1;
                }
                if (nowTask.time != 0) {
                    decoder.set(nowTask.time);
                }

                isClose = false;

                while (true) {
                    if (!isRun) {
                        return;
                    }
                    if (isClose) {
                        break;
                    }
                    if (!AL10.alIsSource(index)) {
                        setReload();
                        break;
                    }
                    try {
                        while (AL10.alGetSourcei(index, AL10.AL_BUFFERS_QUEUED) < AllMusicCore.config.queueSize) {
                            if (!isRun) {
                                return;
                            }
                            if (isClose) {
                                break;
                            }
                            BuffPack output = decoder.decodeFrame();
                            if (output == null) {
                                break;
                            }
                            ByteBuffer byteBuffer = BufferUtils.createByteBuffer(output.len)
                                    .put(output.buff, 0, output.len);
                            ((Buffer) byteBuffer).flip();

                            IntBuffer intBuffer = BufferUtils.createIntBuffer(1);
                            AL10.alGenBuffers(intBuffer);
                            int buffer = intBuffer.get(0);

                            if (buffer == 0) continue;

                            AL10.alBufferData(
                                    buffer,
                                    channels == 1 ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16,
                                    byteBuffer,
                                    frequency);

                            AL10.alSourceQueueBuffers(index, buffer);

                            if (AL10.alGetSourcei(index, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) {
                                AL10.alSourcePlay(index);
                            }
                        }

                        Thread.sleep(5);

                        checkChat();
                        checkVolume();
                        dequeue();
                    } catch (Exception e) {
                        if (!isClose) {
                            e.printStackTrace();
                        }
                        break;
                    }
                }

                streamClose();
                decodeClose();

                if (AL10.alIsSource(index)) {
                    while (!isClose && AL10.alGetSourcei(index, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING) {
                        Thread.sleep(50);
                        checkChat();
                        checkVolume();
                        dequeue();
                    }

                    dequeue();
                    resetSource();
                }

                if (reload) {
                    wait = true;
                    if (semaphoreReload.tryAcquire(1, TimeUnit.SECONDS)) {
                        if (reload) {
                            reload = false;
                            index = -1;
                            tasks.push(nowTask);
                            semaphore.release();
                            continue;
                        }
                    }
                }

                isPlay = false;

                if (!isRun) {
                    return;
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public void tick() {
        if (wait) {
            wait = false;
            semaphoreReload.release();
        }
    }

    public void closePlayer() {
        isClose = true;
        nowTask = null;
        tasks.clear();
    }

    public void setMusic(String url) {
        if (nowTask != null && nowTask.url.equalsIgnoreCase(url)) {
            return;
        }
        for (PlayTaskObj item : tasks) {
            if (item.url.equalsIgnoreCase(url)) {
                return;
            }
        }

        closePlayer();
        PlayTaskObj taskObj = new PlayTaskObj();
        taskObj.time = 0;
        taskObj.url = url;
        tasks.push(taskObj);
        semaphore.release();
    }

    /**
     * 判断请求地址主机是否属于 B 站域名。
     */
    static boolean isBilibiliHost(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return false;
            }
            String lower = host.toLowerCase(Locale.ROOT);
            return lower.equals("bilivideo.com") || lower.endsWith(".bilivideo.com")
                    || lower.equals("bilivideo.cn") || lower.endsWith(".bilivideo.cn")
                    || lower.equals("hdslb.com") || lower.endsWith(".hdslb.com")
                    || lower.equals("bilibili.com") || lower.endsWith(".bilibili.com");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * 把分片音频下载到临时文件。
     * <p>
     * 客户端解码分片 MP4 需要按偏移反复读取，先落盘再解析最直接；下载期间的播放
     * 位置更新只记录不打断，下载完成后按最新位置起播。
     *
     * @param currentTask 当前下载任务，用于检测切歌或停播
     * @return 临时文件
     * @throws IOException 下载失败
     */
    private File downloadFragment(PlayTaskObj currentTask) throws IOException {
        if (content == null) {
            throw new IOException("no open audio stream");
        }
        File target = File.createTempFile("allmusic-fmp4-", ".mp4");
        long deadline = System.currentTimeMillis() + FRAGMENT_DEADLINE_MS;
        long written = 0L;
        try {
            try (FileOutputStream output = new FileOutputStream(target)) {
                InputStream in = content;
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    written += read;
                    if (written > MAX_FRAGMENT_BYTES) {
                        throw new IOException("audio exceeds size limit");
                    }
                    if (System.currentTimeMillis() > deadline) {
                        throw new IOException("audio download timed out");
                    }
                    if (!isRun || nowTask != currentTask) {
                        throw new IOException("player stopped");
                    }
                    output.write(buffer, 0, read);
                }
            }
            if (written == 0L) {
                throw new IOException("empty audio response");
            }
            return target;
        } catch (IOException | RuntimeException e) {
            deleteFileQuietly(target);
            throw e;
        }
    }

    private void closeQuietly() {
        try {
            streamClose();
        } catch (Exception ignored) {
        }
        try {
            decodeClose();
        } catch (Exception ignored) {
        }
    }

    private static void deleteFileQuietly(File file) {
        if (file != null && file.exists() && !file.delete()) {
            file.deleteOnExit();
        }
    }

    private void streamClose() throws IOException {
        if (response != null) {
            response.close(CloseMode.IMMEDIATE);
            response = null;
        }
        if (content != null) {
            content.close();
            content = null;
        }
    }

    private void decodeClose() throws Exception {
        if (decoder != null) {
            decoder.close();
            decoder = null;
        }
        if (fragmentStream != null) {
            InputStream stream = fragmentStream;
            fragmentStream = null;
            stream.close();
        }
        if (fragmentFile != null) {
            File file = fragmentFile;
            fragmentFile = null;
            deleteFileQuietly(file);
        }
    }

    public void setReload() {
        if (isPlay) {
            reload = true;
            isClose = true;
        }
    }

    @Override
    public int read() throws IOException {
        local++;
        return content.read();
    }

    @Override
    public int read(byte[] buf) throws IOException {
        int temp = content.read(buf);
        local += temp;
        return temp;
    }

    @Override
    public long skip(long n) throws IOException {
        if (n <= 2048) {
            long temp = content.skip(n);
            local += temp;
            return temp;
        } else {
            local += n;
            connect();
        }
        return n;
    }

    @Override
    public synchronized int read(byte[] buf, int off, int len) throws IOException {
        try {
            int temp = content.read(buf, off, len);
            local += temp;
            return temp;
        } catch (IOException e) {
            connect();
            return this.read(buf, off, len);
        }
    }

    @Override
    public synchronized int available() throws IOException {
        return content.available();
    }

    @Override
    public void close() throws IOException {
        streamClose();
    }

    public void setLocal(long local) throws IOException {
        streamClose();
        this.local = local;
        connect();
    }

    /**
     * Returns the total number of bytes of the resource currently being played, or -1 if the
     * server did not report it. This is used to estimate byte positions when seeking in formats
     * that do not carry their own seek table.
     */
    public long getContentLength() {
        return contentLength;
    }
}