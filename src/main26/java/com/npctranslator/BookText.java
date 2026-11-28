package com.npctranslator;

import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.config.ModConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 成书内容（任务日志故事、信件等）：每一页的每个段落都会被采集（分类为“书本”），
 * 若术语表或短语库中有对应译文则显示中文。包含点击或悬停事件的页面仅做采集而不替换，
 * 以确保其中的交互链接保持可用。
 */
public final class BookText {
    private static final Map<String, Component> CACHE = new ConcurrentHashMap<>();

    private BookText() {}

    public static Component page(Component page) {
        if (page == null) return null;
        String raw;
        try {
            raw = ComponentFormatting.toFormattedString(page);
        } catch (Throwable t) {
            return page;
        }
        if (raw.trim().isEmpty()) return page;
        Component cached = CACHE.get(raw);
        if (cached != null) return cached;
        String[] paragraphs = raw.split("\n", -1);
        for (String p : paragraphs) if (!p.trim().isEmpty()) TextCollector.record(TextCollector.BOOK, "书本", p.trim(), null);
        ModConfig c = ModConfig.INSTANCE;
        Component shown = page;
        if (c != null && c.general.enabled && c.item.usePhrasebook && !hasEvents(page)) {
            StringBuilder out = new StringBuilder();
            boolean any = false;
            for (int i = 0; i < paragraphs.length; i++) {
                if (i > 0) out.append('\n');
                String p = paragraphs[i];
                String zh = p.trim().isEmpty() ? null : PhraseBook.translate(p);
                if (zh != null) { out.append(zh); any = true; } else out.append(p);
            }
            if (any) shown = ComponentFormatting.parseColorCodes(out.toString());
        }
        if (CACHE.size() > 500) CACHE.clear();
        CACHE.put(raw, shown);
        return shown;
    }

    private static boolean hasEvents(Component page) {
        boolean[] events = {false};
        page.visit((style, text) -> {
            if (style.getClickEvent() != null || style.getHoverEvent() != null) events[0] = true;
            return Optional.empty();
        }, Style.EMPTY);
        return events[0];
    }
}
