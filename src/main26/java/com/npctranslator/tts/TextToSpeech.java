package com.npctranslator.tts;

import com.npctranslator.NPCTranslatorClient;
import com.npctranslator.config.ModConfig;

import java.util.ArrayList;
import java.util.List;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 串行播放语音，避免对话重叠；独立于联网翻译任务队列。 */
public final class TextToSpeech {
    private static final LinkedBlockingQueue<String> TTS_QUEUE =
            new LinkedBlockingQueue<>(50);
    private static volatile boolean TTS_RUNNER_STARTED = false;

    private static Object mciWFunc = null;
    private static Method mciInvokeInt = null;
    private static Constructor<?> mciWStringCons = null;
    private static Object mciAFunc = null;
    private static boolean mciInitialized = false;

    private TextToSpeech() {}

    // 客户端初始化时启动唯一消费线程；重复调用直接返回。
    public static void start() {
        if (TTS_RUNNER_STARTED) return;
        TTS_RUNNER_STARTED = true;
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    String text = TTS_QUEUE.take(); // 阻塞等待消息到来
                    playNow(text);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }, "TTS-Queue-Runner");
        t.setDaemon(true);
        t.start();
    }

    // 把待朗读文本放入有界队列；未开启 TTS 或队列已满时静默丢弃。
    public static void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        ModConfig cfg = ModConfig.INSTANCE;
        if (!cfg.enableTts) return;

        start();

        String clean = text.replaceAll("§[0-9a-fk-rA-FK-R]", "").trim();
        clean = clean.replaceAll("^\\[.*?\\]", "").trim();
        if (clean.isEmpty()) return;

        TTS_QUEUE.offer(clean); // 队列已满（50 条）时静默丢弃
    }

    // 消费线程内串行播放，阻塞到当前片段读完，避免语音重叠。
    private static void playNow(String text) {
        ModConfig cfg = ModConfig.INSTANCE;
        playGoogleTts(text, NPCTranslatorClient.getEffectiveLanguageCode(), cfg.ttsSpeed, cfg.ttsPitch);
    }

    // 依次尝试多个 Google TTS 入口与语言代码，取到音频后交给平台播放器。
    private static void playGoogleTts(String text, String langCode, float speed, float pitch) {
        File tempMp3 = null;
        try {
            String paddedText = " , , " + text;
            String encodedText = URLEncoder.encode(paddedText, "UTF-8");

            List<String> langCandidates = new ArrayList<>();
            if (langCode != null && !langCode.trim().isEmpty()) {
                langCandidates.add(langCode.trim());
            }
            if ("he".equalsIgnoreCase(langCode)) langCandidates.add(0, "iw");
            if ("jv".equalsIgnoreCase(langCode)) langCandidates.add(0, "jw");
            if ("mt".equalsIgnoreCase(langCode)) { langCandidates.add("it"); langCandidates.add("en"); }
            if (!langCandidates.contains("tr")) langCandidates.add("tr");
            if (!langCandidates.contains("en")) langCandidates.add("en");

            byte[] audioBytes = null;

            for (String tryLang : langCandidates) {
                String[] endpoints = new String[]{
                    "https://translate.google.com/translate_tts?ie=UTF-8&tl=" + tryLang + "&client=tw-ob&q=" + encodedText,
                    "https://clients5.google.com/translate_tts?ie=UTF-8&tl=" + tryLang + "&client=dict-chrome-ex&q=" + encodedText,
                    "https://translate.google.com/translate_tts?ie=UTF-8&tl=" + tryLang + "&client=gtx&q=" + encodedText
                };

                for (String urlStr : endpoints) {
                    try {
                        URL url = new URL(urlStr);
                        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
                        conn.setRequestProperty("Accept", "audio/mpeg, audio/*");
                        conn.setConnectTimeout(4000);
                        conn.setReadTimeout(4000);
                        conn.connect();
                        if (conn.getResponseCode() == 200) {
                            try (InputStream in = conn.getInputStream();
                                 ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                                byte[] buf = new byte[8192];
                                int n;
                                while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
                                if (baos.size() > 500) {
                                    audioBytes = baos.toByteArray();
                                    break;
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }
                if (audioBytes != null) break;
            }

            if (audioBytes == null || audioBytes.length == 0) return;

            tempMp3 = File.createTempFile("npctts_", ".mp3");
            tempMp3.deleteOnExit();
            try (FileOutputStream fos = new FileOutputStream(tempMp3)) {
                fos.write(audioBytes);
            }

            float effectiveRate = Math.max(0.2f, Math.min(3.0f, speed * pitch));
            String filePath = tempMp3.getAbsolutePath().replace("\\", "/");
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);

            if (os.contains("win")) {
                playWindowsMci(filePath, effectiveRate);
            } else if (os.contains("mac")) {
                playMacAfplay(tempMp3, effectiveRate);
            } else {
                playLinuxAudio(tempMp3);
            }
        } catch (Exception e) {
            System.err.println("[NPCTranslator] TTS playback error: " + e.getMessage());
        } finally {
            if (tempMp3 != null) try { tempMp3.delete(); } catch (Exception ignored) {}
        }
    }

    private static void playWindowsMci(String filePath, float effectiveRate) {
        int mciSpeed = Math.round(effectiveRate * 1000.0f);
        mciSend("close all");
        int rOpen = mciSend("open \"" + filePath + "\" type mpegvideo alias npctts");
        if (rOpen != 0) {
            System.err.println("[NPCTranslator] MCI open failed (code " + rOpen + ") for " + filePath);
        }
        mciSend("set npctts speed " + mciSpeed);
        int rPlay = mciSend("play npctts wait");
        if (rPlay != 0) {
            System.err.println("[NPCTranslator] MCI play failed (code " + rPlay + ")");
        }
        mciSend("close npctts");
    }

    private static int mciSend(String command) {
        initMci();
        if (mciWFunc != null && mciWStringCons != null && mciInvokeInt != null) {
            try {
                Object wstr = mciWStringCons.newInstance(command);
                Object res = mciInvokeInt.invoke(mciWFunc, new Object[]{ new Object[]{ wstr, null, 0, 0 } });
                return (Integer) res;
            } catch (Throwable ignored) {}
        }
        if (mciAFunc != null && mciInvokeInt != null) {
            try {
                Object res = mciInvokeInt.invoke(mciAFunc, new Object[]{ new Object[]{ command, null, 0, 0 } });
                return (Integer) res;
            } catch (Throwable ignored) {}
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
            } catch (Throwable ignored) {}

            try {
                mciAFunc = getFunc.invoke(null, "winmm", "mciSendStringA");
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            System.err.println("[NPCTranslator] JNA MCI bridge init failed: " + t);
        }
    }

    private static void playMacAfplay(File file, float rate) {
        try {
            float clampedRate = Math.max(0.5f, Math.min(2.0f, rate));
            ProcessBuilder pb = new ProcessBuilder("/usr/bin/afplay", "-r", String.format(Locale.ROOT, "%.2f", clampedRate), file.getAbsolutePath());
            Process p = pb.start();
            p.waitFor(90, TimeUnit.SECONDS);
            if (p.isAlive()) p.destroyForcibly();
        } catch (Exception e) {
            System.err.println("[NPCTranslator] afplay failed: " + e.getMessage());
        }
    }

    private static void playLinuxAudio(File file) {
        String[] players = new String[]{"ffplay -nodisp -autoexit -loglevel quiet", "mpv --no-video --really-quiet", "play -q"};
        for (String pcmd : players) {
            try {
                String[] parts = pcmd.split(" ");
                List<String> cmd = new ArrayList<>(Arrays.asList(parts));
                cmd.add(file.getAbsolutePath());
                Process p = new ProcessBuilder(cmd).start();
                p.waitFor(90, TimeUnit.SECONDS);
                if (p.isAlive()) p.destroyForcibly();
                if (p.exitValue() == 0) return;
            } catch (Exception ignored) {}
        }
    }
}
