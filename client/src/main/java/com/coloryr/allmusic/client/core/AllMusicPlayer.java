package com.coloryr.allmusic.client.core;

import com.coloryr.allmusic.client.core.objs.PlayTaskObj;
import com.coloryr.allmusic.client.core.player.decoder.BuffPack;
import com.coloryr.allmusic.client.core.player.decoder.IDecoder;
import com.coloryr.allmusic.client.core.player.decoder.flac.FlacDecoder;
import com.coloryr.allmusic.client.core.player.decoder.m4a.FragmentedM4ADecoder;
import com.coloryr.allmusic.client.core.player.decoder.m4a.M4ADecoder;
import com.coloryr.allmusic.client.core.player.decoder.mp3.Mp3Decoder;
import com.coloryr.allmusic.client.core.player.decoder.ogg.OggDecoder;
import com.coloryr.allmusic.codec.PlayHeaders;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.protocol.RedirectLocations;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Stack;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

public class AllMusicPlayer extends InputStream {

    private static final Logger LOGGER = LogManager.getLogger("AllMusic Client");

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
    private final boolean workerActive;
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
    /** 分片音频无进度空闲超时，30 秒。 */
    private static final long FRAGMENT_IDLE_TIMEOUT_MS = 30000L;
    /** 分片音频下载总时限，300 秒。 */
    private static final long FRAGMENT_DEADLINE_MS = 300000L;

    public AllMusicPlayer(IntBuffer source) {
        this(source, true);
    }

    private AllMusicPlayer(IntBuffer source, boolean startWorkers) {
        this.source = source;
        this.workerActive = startWorkers;
        if (startWorkers) {
            new Thread(this::run, "allmusic_run").start();
            AllMusicCore.service.scheduleAtFixedRate(this::timerTick, 0, 10, TimeUnit.MILLISECONDS);
        }
    }

    static AllMusicPlayer createForTest() {
        return new AllMusicPlayer(null, false);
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
        HttpGet request = createAudioRequest(nowTask, local);
        HttpClientContext context = HttpClientContext.create();
        response = AllMusicCore.client.execute(request, context);
        int statusCode = response.getCode();
        if (statusCode < 200 || statusCode >= 400) {
            String detail = formatHttpFailure(statusCode, nowTask.url, context, nowTask.headers);
            streamClose();
            throw new IOException(detail);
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
                PlayTaskObj currentTask = nowTask;
                if (currentTask == null || currentTask.url == null || currentTask.url.isEmpty()) {
                    continue;
                }
                tasks.clear();
                if (!openWithFallback(currentTask)) {
                    if (!isRun) {
                        return;
                    }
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
                closeQuietly();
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

    /** 起播或下载失败后清理当前任务，避免随后到达的进度同步包再次触发重试与报错。 */
    void clearFailedTask(PlayTaskObj failedTask) {
        if (tasks.isEmpty() && nowTask == failedTask) {
            nowTask = null;
        }
    }

    PlayTaskObj popTaskForTest() {
        return tasks.isEmpty() ? null : tasks.pop();
    }

    void setCurrentTaskForTest(PlayTaskObj task) {
        this.nowTask = task;
    }

    public void closePlayer() {
        isClose = true;
        nowTask = null;
        tasks.clear();
    }

    public void setMusic(String url) {
        setMusic(url, Collections.emptyMap());
    }

    /**
     * 设置待播放音频链接并附带自定义 HTTP 请求头。
     *
     * @param url     音频链接
     * @param headers 附加 HTTP 请求头
     */
    public void setMusic(String url, Map<String, String> headers) {
        setMusic(url, headers, Collections.emptyMap());
    }

    /**
     * 设置待播放音频链接、请求头及备用候选链接（按优先级排序）。
     *
     * @param url           主播放链接
     * @param headers       主播放链接附加 HTTP 请求头
     * @param backupHeaders 备用链接及各自 HTTP 请求头映射
     */
    public void setMusic(String url, Map<String, String> headers,
                         Map<String, Map<String, String>> backupHeaders) {
        Map<String, String> safeHeaders = PlayHeaders.sanitize(headers);
        if (isSameTask(nowTask, url, safeHeaders)) {
            return;
        }
        for (PlayTaskObj item : tasks) {
            if (isSameTask(item, url, safeHeaders)) {
                return;
            }
        }

        closePlayer();
        PlayTaskObj taskObj = new PlayTaskObj();
        taskObj.time = 0;
        taskObj.primaryUrl = url;
        taskObj.url = url;
        taskObj.headers = safeHeaders;
        taskObj.backupHeaders = sanitizeBackupMap(backupHeaders, url);
        tasks.push(taskObj);
        semaphore.release();
    }

    private static Map<String, Map<String, String>> sanitizeBackupMap(
            Map<String, Map<String, String>> raw, String primaryUrl) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Map<String, String>> safe = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> entry : raw.entrySet()) {
            String candidate = entry.getKey();
            if (candidate == null || candidate.isEmpty() || candidate.equalsIgnoreCase(primaryUrl)) {
                continue;
            }
            safe.put(candidate, PlayHeaders.sanitize(entry.getValue()));
        }
        return safe.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(safe);
    }

    static boolean isSameTask(PlayTaskObj task, String url, Map<String, String> sanitizedHeaders) {
        if (task == null || url == null) {
            return false;
        }
        boolean urlMatch = (task.primaryUrl != null && task.primaryUrl.equalsIgnoreCase(url))
                || (task.url != null && task.url.equalsIgnoreCase(url));
        if (!urlMatch) {
            return false;
        }
        Map<String, String> existing = task.headers == null ? Collections.emptyMap() : task.headers;
        Map<String, String> expected = sanitizedHeaders == null ? Collections.emptyMap() : sanitizedHeaders;
        return Objects.equals(existing, expected);
    }

    boolean openWithFallback(PlayTaskObj currentTask) {
        List<Candidate> candidates = buildCandidates(currentTask);
        List<String> failures = new ArrayList<>();
        boolean onlyUnsupported = !candidates.isEmpty();

        for (int i = 0; i < candidates.size(); i++) {
            if ((workerActive && !isRun) || nowTask != currentTask) {
                closeQuietly();
                return false;
            }
            Candidate candidate = candidates.get(i);
            currentTask.url = candidate.url;
            currentTask.headers = candidate.headers;
            try {
                if (openSingleCandidate(currentTask)) {
                    if (i > 0) {
                        LOGGER.info("备用节点起播成功 (" + (i + 1) + "/" + candidates.size() + "): "
                                + safeHost(candidate.url));
                    }
                    return true;
                }
                if ((workerActive && !isRun) || nowTask != currentTask) {
                    closeQuietly();
                    return false;
                }
                String reason = "不支持的音频格式 @ " + safeHost(candidate.url);
                failures.add(reason);
                LOGGER.warn("播放候选失败 (" + (i + 1) + "/" + candidates.size() + "): " + reason);
            } catch (Exception e) {
                onlyUnsupported = false;
                closeQuietly();
                if ((workerActive && !isRun) || nowTask != currentTask) {
                    return false;
                }
                String reason = shortFailureReason(candidate.url, e);
                failures.add(reason);
                LOGGER.warn("播放候选异常 (" + (i + 1) + "/" + candidates.size() + "): " + reason, e);
            }
        }

        closeQuietly();
        if ((!workerActive || isRun) && nowTask == currentTask) {
            clearFailedTask(currentTask);
            String summary = failures.isEmpty() ? "" : failures.get(failures.size() - 1);
            if (onlyUnsupported) {
                AllMusicCore.bridge.sendMessage("不支持这样的文件播放");
            } else if (summary.isEmpty()) {
                AllMusicCore.bridge.sendMessage("获取音乐失败");
            } else {
                AllMusicCore.bridge.sendMessage("获取音乐失败 (" + summary + ")");
            }
        }
        return false;
    }

    private boolean openSingleCandidate(PlayTaskObj currentTask) throws Exception {
        local = 0;
        connect();

        byte[] head = new byte[12];
        content.mark(12);
        int headRead = readFullyUpTo(content, head);
        content.reset();
        boolean fragmented = isFragmentedMp4Header(head, headRead);

        if (fragmented) {
            File source;
            downloading = true;
            pendingTime = -1;
            try {
                source = downloadFragment(currentTask);
            } finally {
                downloading = false;
            }
            if ((workerActive && !isRun) || nowTask != currentTask) {
                deleteFileQuietly(source);
                closeQuietly();
                return false;
            }
            fragmentFile = source;
            try {
                decoder = new FragmentedM4ADecoder(source);
            } catch (Exception e) {
                // 品牌像分片但实际是普通 MP4，回退到常规解码
                fragmentStream = new FileInputStream(source);
                decoder = new M4ADecoder(fragmentStream);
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
            closeQuietly();
            return false;
        }
        return true;
    }

    static List<Candidate> buildCandidates(PlayTaskObj task) {
        if (task == null || task.url == null || task.url.isEmpty()) {
            return Collections.emptyList();
        }
        List<Candidate> list = new ArrayList<>();
        list.add(new Candidate(task.url, task.headers == null ? Collections.emptyMap() : task.headers));
        if (task.backupHeaders != null) {
            for (Map.Entry<String, Map<String, String>> entry : task.backupHeaders.entrySet()) {
                String candUrl = entry.getKey();
                if (candUrl != null && !candUrl.isEmpty() && !candUrl.equalsIgnoreCase(task.url)) {
                    list.add(new Candidate(candUrl,
                            entry.getValue() == null ? Collections.emptyMap() : entry.getValue()));
                }
            }
        }
        return list;
    }

    static String formatHttpFailure(int statusCode, String rawUrl, HttpClientContext context,
                                    Map<String, String> headers) {
        String host = safeHost(rawUrl);
        String redirectHost = lastRedirectHost(context);
        StringBuilder sb = new StringBuilder();
        sb.append("Unexpected code ").append(statusCode).append(" @ ").append(host);
        if (redirectHost != null && !redirectHost.equalsIgnoreCase(host)) {
            sb.append(" -> ").append(redirectHost);
        }
        sb.append(" headers=").append(headers == null || headers.isEmpty() ? "[]" : headers.keySet());
        return sb.toString();
    }

    private static String lastRedirectHost(HttpClientContext context) {
        if (context == null) {
            return null;
        }
        RedirectLocations redirects = context.getRedirectLocations();
        if (redirects == null) {
            return null;
        }
        List<URI> all = redirects.getAll();
        if (all == null || all.isEmpty()) {
            return null;
        }
        URI last = all.get(all.size() - 1);
        return last == null ? null : last.getHost();
    }

    private static String shortFailureReason(String url, Exception e) {
        String msg = e.getMessage();
        if (msg != null && msg.startsWith("Unexpected code ")) {
            int headersIdx = msg.indexOf(" headers=");
            return headersIdx > 0 ? msg.substring(0, headersIdx) : msg;
        }
        String type = e.getClass().getSimpleName();
        return (msg == null || msg.isEmpty() ? type : type + ": " + msg) + " @ " + safeHost(url);
    }

    private static String safeHost(String url) {
        if (url == null || url.isEmpty()) {
            return "unknown";
        }
        try {
            String host = URI.create(url).getHost();
            if (host != null && !host.isEmpty()) {
                return host;
            }
        } catch (IllegalArgumentException ignored) {
        }
        int query = url.indexOf('?');
        return query > 0 ? url.substring(0, query) : url;
    }

    static final class Candidate {
        final String url;
        final Map<String, String> headers;

        Candidate(String url, Map<String, String> headers) {
            this.url = url;
            this.headers = headers;
        }
    }

    static HttpGet createAudioRequest(PlayTaskObj task, long offset) {
        HttpGet request = new HttpGet(task.url);
        Map<String, String> safeHeaders = PlayHeaders.sanitize(task.headers);
        for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
            request.setHeader(entry.getKey(), entry.getValue());
        }
        request.setHeader("Range", "bytes=" + offset + "-");
        return request;
    }

    static int readFullyUpTo(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int n = in.read(buf, total, buf.length - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total;
    }

    /** 仅分片 MP4 需先落盘再解析；普通 M4A 与其他格式音频继续流式播放。 */
    static boolean isFragmentedMp4Header(byte[] head, int headRead) {
        if (head == null || headRead < 12) {
            return false;
        }
        boolean mp4 = head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p';
        return mp4 && ((head[8] == 'i' && head[9] == 's' && head[10] == 'o')
                || (head[8] == 'd' && head[9] == 'a' && head[10] == 's' && head[11] == 'h'));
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
        long now = System.currentTimeMillis();
        long deadline = now + FRAGMENT_DEADLINE_MS;
        long lastProgressAt = now;
        long written = 0L;
        try {
            try (FileOutputStream output = new FileOutputStream(target)) {
                InputStream in = content;
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    long currentTime = System.currentTimeMillis();
                    if (!isRun || nowTask != currentTask) {
                        throw new IOException("player stopped");
                    }
                    if (currentTime > deadline || currentTime - lastProgressAt > FRAGMENT_IDLE_TIMEOUT_MS) {
                        throw new IOException("audio download timed out");
                    }
                    if (read == 0) {
                        continue;
                    }
                    written += read;
                    if (written > MAX_FRAGMENT_BYTES) {
                        throw new IOException("audio exceeds size limit");
                    }
                    lastProgressAt = currentTime;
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