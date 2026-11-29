package com.npctranslator.service.chat;

import com.npctranslator.service.chat.domain.ChatMessageRecord;
import com.npctranslator.service.chat.domain.NpcLine;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.network.chat.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 聊天消息快照存储与 NPC 对话滑动窗口仓库：保存原消息记录以便重译/还原，
 * 并维护最近 20 秒内同 NPC 的对话前后文。
 */
public final class ChatMessageStore {
    private static final AtomicInteger COUNTER = new AtomicInteger((int) (System.currentTimeMillis() % 100000));
    private static final Map<String, ChatMessageRecord> RECORDS = new ConcurrentHashMap<>();
    private static final Deque<NpcLine> RECENT_NPC_LINES = new ArrayDeque<>();

    private ChatMessageStore() {}

    /** 分配自增消息 ID 并保存原文快照及 Base64。 */
    public static ChatMessageRecord save(Component original, String rawText) {
        String msgId = String.valueOf(COUNTER.incrementAndGet());
        String encoded = Base64.getEncoder().encodeToString(rawText.getBytes(StandardCharsets.UTF_8));
        ChatMessageRecord record = new ChatMessageRecord(msgId, original.copy(), encoded);
        RECORDS.put(msgId, record);
        rememberNpcLine(msgId, rawText);
        return record;
    }

    /** 按消息 ID 查询完整记录（未命中返回 null）。 */
    public static ChatMessageRecord get(String msgId) {
        return msgId == null ? null : RECORDS.get(msgId);
    }

    /**
     * 取出同 NPC 在 20 秒内本行前后各至多两条对话作为上下文，无上下文返回 null。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>快照定位</b>：拷贝滑动窗口并定位当前 {@code msgId} 所在下标。</li>
     *   <li><b>前后文收集</b>：向前后各收集最多 2 条同说话者且时间差不超过 20 秒的对话。</li>
     *   <li><b>提示文本格式化</b>：无相邻对话返回 null，否则拼接为 {@code Previous/Line/Next} 格式。</li>
     * </ol>
     */
    public static String npcContext(String msgId) {
        // 1. 快照定位：拷贝 NPC 对话滑动窗口并查找当前消息位置
        List<NpcLine> lines;
        synchronized (RECENT_NPC_LINES) {
            lines = new ArrayList<>(RECENT_NPC_LINES);
        }
        int idx = findLineIndex(lines, msgId);
        if (idx < 0) return null;

        // 2. 前后文收集：按同说话者与 20 秒时间窗口收集前序与后续对话
        NpcLine self = lines.get(idx);
        List<String> before = collectAdjacentLines(lines, self, idx - 1, -1);
        List<String> after = collectAdjacentLines(lines, self, idx + 1, 1);

        // 3. 提示文本格式化：无有效前后文返回 null，否则组装上下文文本
        if (before.isEmpty() && after.isEmpty()) return null;
        return formatNpcContext(before, self.text(), after);
    }

    private static int findLineIndex(List<NpcLine> lines, String msgId) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).id().equals(msgId)) return i;
        }
        return -1;
    }

    private static List<String> collectAdjacentLines(List<NpcLine> lines, NpcLine self, int startIdx, int step) {
        List<String> out = new ArrayList<>(2);
        for (int i = startIdx; i >= 0 && i < lines.size() && out.size() < 2; i += step) {
            NpcLine l = lines.get(i);
            long diff = step < 0 ? self.time() - l.time() : l.time() - self.time();
            if (!l.speaker().equals(self.speaker()) || diff > 20_000L) break;
            if (step < 0) out.add(0, l.text());
            else out.add(l.text());
        }
        return out;
    }

    private static String formatNpcContext(List<String> before, String current, List<String> after) {
        StringBuilder sb = new StringBuilder();
        for (String b : before) sb.append("Previous line: ").append(b).append('\n');
        sb.append("Line to translate: ").append(current).append('\n');
        for (String a : after) sb.append("Next line: ").append(a).append('\n');
        return sb.toString().trim();
    }

    private static void rememberNpcLine(String msgId, String rawText) {
        String plain = TranslationUtil.stripColorCodes(rawText).trim();
        int npc = plain.indexOf("[NPC] ");
        if (npc < 0) return;
        int colon = plain.indexOf(": ", npc);
        if (colon < 0) return;
        String speaker = plain.substring(npc + 6, colon).trim();
        String text = plain.substring(colon + 2).trim();
        if (text.isEmpty()) return;
        synchronized (RECENT_NPC_LINES) {
            RECENT_NPC_LINES.addLast(new NpcLine(msgId, System.currentTimeMillis(), speaker, text));
            while (RECENT_NPC_LINES.size() > 60) {
                RECENT_NPC_LINES.removeFirst();
            }
        }
    }
}
