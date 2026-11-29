package com.npctranslator.service.telemetry;

import com.npctranslator.config.ModPaths;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.telemetry.domain.CoverageStats;
import com.npctranslator.text.TranslationUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 翻译覆盖率统计服务：记录运行期所见去重文本模板的命中与缺失情况，
 * 并将未覆盖项异步追加至 {@code config/npcTranslator/missing.tsv}。
 */
public final class CoverageService {
    public static final File FILE = ModPaths.MISSING_COVERAGE.toFile();

    private static final Set<String> COVERED = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> MISSING = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String[]> PENDING = new ConcurrentLinkedQueue<>();
    private static volatile long lastFlush = 0;

    private CoverageService() {}

    /** 记录一条已显示的文本；{@code translated} 表示是否找到了译文。 */
    public static void record(String formatted, boolean translated, String where) {
        if (formatted == null) return;
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        if (plain.isEmpty() || !TranslationUtil.needsTranslation(plain)) return;
        String key = TranslationUtil.normalize(plain).text;
        if (translated) {
            if (COVERED.size() < 50000 && COVERED.add(key)) MISSING.remove(key);
            return;
        }
        if (COVERED.contains(key) || MISSING.size() >= 50000) return;
        if (MISSING.putIfAbsent(key, where == null ? "" : where) == null) {
            PENDING.add(new String[] { where == null ? "" : where, key });
            flushSoon();
        }
    }

    /** 返回当前聚合的覆盖率统计快照。 */
    public static CoverageStats stats(int sampleLimit) {
        int ok = COVERED.size();
        int miss = MISSING.size();
        int pct = ok + miss == 0 ? 0 : Math.round(ok * 100f / (ok + miss));
        return new CoverageStats(ok, miss, pct, summary(sampleLimit));
    }

    /** 按出现位置分组返回最多 {@code n} 条未覆盖文本统计。 */
    public static List<String> summary(int n) {
        Map<String, Integer> byPlace = new ConcurrentHashMap<>();
        for (String where : MISSING.values()) byPlace.merge(where.isEmpty() ? "其他" : where, 1, Integer::sum);
        List<Map.Entry<String, Integer>> list = new ArrayList<>(byPlace.entrySet());
        list.sort((a, b) -> b.getValue() - a.getValue());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(n, list.size()); i++) {
            out.add(list.get(i).getKey() + " · " + list.get(i).getValue());
        }
        return out;
    }

    /** 刷新队列并清空覆盖率内存统计。 */
    public static void reset() {
        flush();
        COVERED.clear();
        MISSING.clear();
        ModLog.COLLECTOR.info("已重置本次会话翻译覆盖率统计");
    }

    /** 立即刷盘所有待记录缺失文本。 */
    public static void saveNow() {
        flush();
    }

    private static void flushSoon() {
        long now = System.currentTimeMillis();
        if (now - lastFlush < 5000) return;
        lastFlush = now;
        Thread t = new Thread(CoverageService::flush, "NPCTranslator-Coverage");
        t.setDaemon(true);
        t.start();
    }

    private static synchronized void flush() {
        if (PENDING.isEmpty()) return;
        ModPaths.ensureDir();
        boolean header = !FILE.exists();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE, true), StandardCharsets.UTF_8)) {
            if (header) w.write("位置\t英文（数字为 {0}）\n");
            String[] row;
            while ((row = PENDING.poll()) != null) {
                w.write(row[0].replace('\t', ' ') + "\t" + row[1].replace('\t', ' ') + "\n");
            }
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("写入覆盖率缺失文件失败：{}", e.getMessage());
        }
    }
}
