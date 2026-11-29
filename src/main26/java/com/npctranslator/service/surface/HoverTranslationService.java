package com.npctranslator.service.surface;

import com.npctranslator.config.ModConfig;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 组件悬停文本（{@code show_text} 悬停事件）翻译服务：按「悬停提示」采集并逐行与折行合并翻译。
 */
public final class HoverTranslationService {
    private static final Map<String, FormattedText> CACHE = new ConcurrentHashMap<>();

    private HoverTranslationService() {}

    /** 翻译悬停展示的格式化文本组件。 */
    public static FormattedText translateHover(FormattedText value) {
        if (!(value instanceof Component c)) return value;
        String raw = ComponentFormatting.toFormattedString(c);
        if (raw.trim().isEmpty()) return value;
        FormattedText cached = CACHE.get(raw);
        if (cached != null) return cached;
        List<String> lines = new ArrayList<>(Arrays.asList(raw.split("\n", -1)));
        for (String line : lines) {
            String l = line.trim();
            if (!l.isEmpty()) CollectorService.record(CollectorService.HOVER, "", l, null);
        }
        CollectorService.recordSentences(CollectorService.HOVER, prepend(lines));
        FormattedText shown = value;
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg != null && cfg.general.enabled && cfg.item.usePhrasebook) {
            String[] out = PhraseBook.translateLines(prepend(lines));
            StringBuilder sb = new StringBuilder();
            boolean any = false;
            boolean first = true;
            for (int i = 0; i < lines.size(); i++) {
                String t = out[i + 1];
                if (t == PhraseMatcher.MERGED) continue;
                if (!first) sb.append('\n');
                first = false;
                if (t != null) {
                    sb.append(t);
                    any = true;
                } else {
                    sb.append(lines.get(i));
                }
            }
            if (any) {
                shown = ComponentFormatting.parseColorCodes(sb.toString());
                ModLog.CLIENT.info("悬停文本翻译：{} => {}",
                        TranslationUtil.stripColorCodes(raw).replace("\n", " | "),
                        TranslationUtil.stripColorCodes(sb.toString()).replace("\n", " | "));
            }
        }
        if (CACHE.size() > 2000) CACHE.clear();
        CACHE.put(raw, shown);
        return shown;
    }

    private static List<String> prepend(List<String> lines) {
        List<String> l = new ArrayList<>(lines.size() + 1);
        l.add("");
        l.addAll(lines);
        return l;
    }
}
