package com.npctranslator.service.surface;

import com.npctranslator.config.ModConfig;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 成书内容翻译服务（任务日志故事、信件等）：每一页的每个段落都会被采集，
 * 若术语表或短语库中有对应译文则显示中文；含交互链接的页面只采不换以保留点击事件。
 */
public final class BookTranslationService {
    private static final Map<String, Component> CACHE = new ConcurrentHashMap<>();

    private BookTranslationService() {}

    /** 翻译单页成书内容（含交互事件的页面仅采集原文、不替换显示文本）。 */
    public static Component translatePage(Component page) {
        if (page == null) return null;
        String raw = ComponentFormatting.toFormattedString(page);
        if (raw.trim().isEmpty()) return page;
        Component cached = CACHE.get(raw);
        if (cached != null) return cached;

        String[] paragraphs = raw.split("\n", -1);
        for (String p : paragraphs) {
            if (!p.trim().isEmpty()) CollectorService.record(CollectorService.BOOK, "书本", p.trim(), null);
        }
        Component shown = canTranslateBook(page) ? translateParagraphs(page, raw, paragraphs) : page;
        if (CACHE.size() > 500) CACHE.clear();
        CACHE.put(raw, shown);
        return shown;
    }

    private static boolean canTranslateBook(Component page) {
        ModConfig c = ModConfig.INSTANCE;
        return c != null && c.general.enabled && c.item.usePhrasebook && !hasEvents(page);
    }

    private static Component translateParagraphs(Component page, String raw, String[] paragraphs) {
        StringBuilder out = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < paragraphs.length; i++) {
            if (i > 0) out.append('\n');
            String p = paragraphs[i];
            String zh = p.trim().isEmpty() ? null : PhraseBook.translate(p);
            if (zh != null) {
                out.append(zh);
                any = true;
            } else {
                out.append(p);
            }
        }
        if (!any) return page;
        ModLog.CLIENT.info("成书页面翻译：{} => {}",
                TranslationUtil.stripColorCodes(raw).replace("\n", " | "),
                TranslationUtil.stripColorCodes(out.toString()).replace("\n", " | "));
        return ComponentFormatting.parseColorCodes(out.toString());
    }

    private static boolean hasEvents(Component page) {
        boolean[] events = { false };
        page.visit((style, text) -> {
            if (style.getClickEvent() != null || style.getHoverEvent() != null) events[0] = true;
            return Optional.empty();
        }, Style.EMPTY);
        return events[0];
    }
}
