package com.npctranslator;

import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.config.ModConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天及其他文本组件的悬停文本（"show text" 悬停事件：NPC 对话选项、奖励详情、
 * "Click to …" 提示）：按「悬停提示」采集并逐行翻译，同时合并折行句子。
 */
public final class HoverText {
    private static final Map<String, FormattedText> CACHE = new ConcurrentHashMap<>();

    private HoverText() {}

    public static FormattedText text(FormattedText value) {
        if (!(value instanceof Component c)) return value;
        String raw;
        try {
            raw = ComponentFormatting.toFormattedString(c);
        } catch (Throwable t) {
            return value;
        }
        if (raw.trim().isEmpty()) return value;
        FormattedText cached = CACHE.get(raw);
        if (cached != null) return cached;
        List<String> lines = new ArrayList<>(Arrays.asList(raw.split("\n", -1)));
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (!l.isEmpty()) TextCollector.record(TextCollector.HOVER, "", l, null);
        }
        TextCollector.recordSentences(TextCollector.HOVER, prepend(lines));
        FormattedText shown = value;
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg != null && cfg.general.enabled && cfg.item.usePhrasebook) {
            // 提示框第 0 行（物品名称）从不参与合并：在前面补一个空行
            String[] out = PhraseBook.translateLines(prepend(lines));
            StringBuilder sb = new StringBuilder();
            boolean any = false, first = true;
            for (int i = 0; i < lines.size(); i++) {
                String t = out[i + 1];
                if (t == PhraseMatcher.MERGED) continue;
                if (!first) sb.append('\n');
                first = false;
                if (t != null) { sb.append(t); any = true; } else sb.append(lines.get(i));
            }
            if (any) shown = ComponentFormatting.parseColorCodes(sb.toString());
        }
        if (CACHE.size() > 2000) CACHE.clear();
        CACHE.put(raw, shown);
        return shown;
    }

    /** recordSentences 会跳过第 0 行（物品名称）；悬停文本没有物品名，因此补一个空的首行。 */
    private static List<String> prepend(List<String> lines) {
        List<String> l = new ArrayList<>(lines.size() + 1);
        l.add("");
        l.addAll(lines);
        return l;
    }
}
