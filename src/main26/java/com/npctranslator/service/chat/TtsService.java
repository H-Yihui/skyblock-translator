package com.npctranslator.service.chat;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.log.ModLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 语音播报（TTS）服务：串行播放语音避免对话重叠，独立于联网翻译任务队列。
 */
public final class TtsService {
    private static final LinkedBlockingQueue<String> TTS_QUEUE = new LinkedBlockingQueue<>(50);
    private static volatile boolean runnerStarted = false;

    private static Object mciWFunc = null;
    private static Method mciInvokeInt = null;
    private static Constructor<?> mciWStringCons = null;
    private static Object mciAFunc = null;
    private static boolean mciInitialized = false;

    private TtsService() {}

    /** 客户端初始化时启动唯一消费线程（幂等）。 */
    public static void start() {
        if (runnerStarted) return;
        runnerStarted = true;
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    String text = TTS_QUEUE.take();
                    playNow(text);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    ModLog.TTS.warn("TTS 播放队列执行异常", e);
                }
            }
        }, "TTS-Queue-Runner");
        t.setDaemon(true);
        t.start();
        ModLog.TTS.info("TTS 后台播放队列线程已启动");
    }

    /** 把待朗读文本放入有界队列；未开启 TTS 或队列已满时静默丢弃。 */
    public static void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg == null || !cfg.tts.enabled) return;

        start();
        String clean = text.replaceAll("§[0-9a-fk-rA-FK-R]", "").trim();
        clean = clean.replaceAll("^\\[.*?\\]", "").trim();
        if (clean.isEmpty()) return;

        if (!TTS_QUEUE.offer(clean)) {
            ModLog.TTS.debug("TTS 播放队列已满，丢弃一条朗读请求");
        }
    }

    private static void playNow(String text) {
        ModConfig cfg = ModConfig.INSTANCE;
        playGoogleTts(text, TranslationPolicy.getEffectiveLanguageCode(), cfg.tts.speed, cfg.tts.pitch);
    }

    /**
     * 拉取并播放指定语言的 Google TTS 音频。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>候选语言列表构建</b>：按语言别名（如 he→iw）与保底语言（tr/en）构建尝试顺序。</li>
     *   <li><b>多镜像音频下载</b>：依次轮询候选语言与 3 个 Google TTS 接口，获取有效 MP3 字节流。</li>
     *   <li><b>临时文件落地与跨平台播放</b>：写入临时 MP3 后按 Windows MCI / macOS afplay / Linux 播放器播放，并在 {@code finally} 清理临时文件。</li>
     * </ol>
     */
    private static void playGoogleTts(String text, String langCode, float speed, float pitch) {
        File tempMp3 = null;
        try {
            // 1. 候选语言列表构建：编码待朗读文本并生成候选语种列表
            String encodedText = URLEncoder.encode(" , , " + text, StandardCharsets.UTF_8);
            List<String> langCandidates = buildLangCandidates(langCode);

            // 2. 多镜像音频下载：依次尝试不同语言与 Google TTS 节点直至拿到有效音频
            byte[] audioBytes = fetchTtsAudio(encodedText, langCandidates);
            if (audioBytes == null || audioBytes.length == 0) return;

            // 3. 临时文件落地与跨平台播放：写出临时 MP3 并调用系统音频播放
            tempMp3 = File.createTempFile("npctts_", ".mp3");
            tempMp3.deleteOnExit();
            try (FileOutputStream fos = new FileOutputStream(tempMp3)) {
                fos.write(audioBytes);
            }
            float effectiveRate = Math.max(0.2f, Math.min(3.0f, speed * pitch));
            playTempAudioFile(tempMp3, effectiveRate);
        } catch (Exception e) {
            ModLog.TTS.warn("TTS 语音播放失败：{}", e.getMessage());
        } finally {
            if (tempMp3 != null) {
                try {
                    tempMp3.delete();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 构造包含历史语言编码别名及兜底语言在内的 TTS 请求语种列表。 */
    private static List<String> buildLangCandidates(String langCode) {
        List<String> candidates = new ArrayList<>();
        if (langCode != null && !langCode.trim().isEmpty()) {
            candidates.add(langCode.trim());
        }
        if ("he".equalsIgnoreCase(langCode)) candidates.add(0, "iw");
        if ("jv".equalsIgnoreCase(langCode)) candidates.add(0, "jw");
        if ("mt".equalsIgnoreCase(langCode)) {
            candidates.add("it");
            candidates.add("en");
        }
        if (!candidates.contains("tr")) candidates.add("tr");
        if (!candidates.contains("en")) candidates.add("en");
        return candidates;
    }

    /** 按候选语种和镜像接口顺序尝试下载 MP3 音频数据。 */
    private static byte[] fetchTtsAudio(String encodedText, List<String> langCandidates) {
        for (String tryLang : langCandidates) {
            String[] endpoints = new String[] {
                    "https://translate.google.com/translate_tts?ie=UTF-8&tl=" + tryLang + "&client=tw-ob&q=" + encodedText,
                    "https://clients5.google.com/translate_tts?ie=UTF-8&tl=" + tryLang + "&client=dict-chrome-ex&q=" + encodedText,
                    "https://translate.google.com/translate_tts?ie=UTF-8&tl=" + tryLang + "&client=gtx&q=" + encodedText
            };
            for (String urlStr : endpoints) {
                byte[] audio = downloadAudioFromUrl(urlStr);
                if (audio != null) return audio;
            }
        }
        return null;
    }

    private static byte[] downloadAudioFromUrl(String urlStr) {
        try {
            URL url = new URL(urlStr);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
            conn.setRequestProperty("Accept", "audio/mpeg, audio/*");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.connect();
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
                return baos.size() > 500 ? baos.toByteArray() : null;
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 根据当前操作系统分发到对应的音频播放实现。 */
    private static void playTempAudioFile(File tempMp3, float effectiveRate) {
        String filePath = tempMp3.getAbsolutePath().replace("\\", "/");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            playWindowsMci(filePath, effectiveRate);
        } else if (os.contains("mac")) {
            playMacAfplay(tempMp3, effectiveRate);
        } else {
            playLinuxAudio(tempMp3);
        }
    }

    private static void playWindowsMci(String filePath, float effectiveRate) {
        int mciSpeed = Math.round(effectiveRate * 1000.0f);
        mciSend("close all");
        int rOpen = mciSend("open \"" + filePath + "\" type mpegvideo alias npctts");
        if (rOpen != 0) ModLog.TTS.warn("MCI 打开音频失败（错误码 {}）：{}", rOpen, filePath);
        mciSend("set npctts speed " + mciSpeed);
        int rPlay = mciSend("play npctts wait");
        if (rPlay != 0) ModLog.TTS.warn("MCI 播放音频失败（错误码 {}）", rPlay);
        mciSend("close npctts");
    }

    private static int mciSend(String command) {
        initMci();
        if (mciWFunc != null && mciWStringCons != null && mciInvokeInt != null) {
            try {
                Object wstr = mciWStringCons.newInstance(command);
                Object res = mciInvokeInt.invoke(mciWFunc, new Object[] { new Object[] { wstr, null, 0, 0 } });
                return (Integer) res;
            } catch (Throwable ignored) {
            }
        }
        if (mciAFunc != null && mciInvokeInt != null) {
            try {
                Object res = mciInvokeInt.invoke(mciAFunc, new Object[] { new Object[] { command, null, 0, 0 } });
                return (Integer) res;
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    private static synchronized void initMci() {
        if (mciInitialized) return;
        mciInitialized = true;
        try {
            Class<?> funcClass = Class.forName("com.sun.jna.Function");
            Method getFunc = funcClass.getMethod("getFunction", String.class, String.class);
            mciInvokeInt = funcClass.getMethod("invokeInt", Object[].class);

            try {
                Class<?> wstrClass = Class.forName("com.sun.jna.WString");
                mciWStringCons = wstrClass.getConstructor(String.class);
                mciWFunc = getFunc.invoke(null, "winmm", "mciSendStringW");
            } catch (Throwable ignored) {
            }
            try {
                mciAFunc = getFunc.invoke(null, "winmm", "mciSendStringA");
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            ModLog.TTS.warn("初始化 JNA MCI 桥接失败", t);
        }
    }

    private static void playMacAfplay(File file, float rate) {
        try {
            float clampedRate = Math.max(0.5f, Math.min(2.0f, rate));
            ProcessBuilder pb = new ProcessBuilder("/usr/bin/afplay", "-r",
                    String.format(Locale.ROOT, "%.2f", clampedRate), file.getAbsolutePath());
            Process p = pb.start();
            p.waitFor(90, TimeUnit.SECONDS);
            if (p.isAlive()) p.destroyForcibly();
        } catch (Exception e) {
            ModLog.TTS.warn("macOS afplay 播放失败：{}", e.getMessage());
        }
    }

    private static void playLinuxAudio(File file) {
        String[] players = new String[] {
                "ffplay -nodisp -autoexit -loglevel quiet",
                "mpv --no-video --really-quiet",
                "play -q"
        };
        for (String pcmd : players) {
            try {
                List<String> cmd = new ArrayList<>(Arrays.asList(pcmd.split(" ")));
                cmd.add(file.getAbsolutePath());
                Process p = new ProcessBuilder(cmd).start();
                p.waitFor(90, TimeUnit.SECONDS);
                if (p.isAlive()) p.destroyForcibly();
                if (p.exitValue() == 0) return;
            } catch (Exception ignored) {
            }
        }
    }
}
