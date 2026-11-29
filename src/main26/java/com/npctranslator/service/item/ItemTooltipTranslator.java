package com.npctranslator.service.item;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.domain.ItemLinePlan;
import com.npctranslator.service.item.domain.ItemTooltipResult;
import com.npctranslator.service.lexicon.EnchantHints;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.service.surface.HudSurfaceService;
import com.npctranslator.service.translation.AiTranslationGateway;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * 单物品提示框异步翻译执行器：负责服务商配置校验、提示框整行异步规划与批译、
 * 数字缺失行二次补译、扩展提示行异步补译及强制重译前的词典清理。
 */
public final class ItemTooltipTranslator {
    private ItemTooltipTranslator() {}

    /** 校验配置后异步触发单物品提示框整行翻译流水线。 */
    public static void triggerTranslation(List<Component> tooltip, String cacheKey, TranslationProvider provider) {
        if (ItemTooltipStateStore.isPending(cacheKey)) return;
        if (!validateProviderForTooltip(cacheKey, provider)) return;

        ItemTooltipStateStore.markPending(cacheKey);
        String langCode = TranslationPolicy.getEffectiveLanguageCode();
        String targetLang = TranslationPolicy.targetLanguageName(langCode);
        // 在主线程先拷贝提示框快照，防止异步遍历期间主线程修改引发 ConcurrentModificationException
        List<Component> tooltipSnapshot = new ArrayList<>(tooltip);
        String menu = ItemTooltipKeys.currentMenu();
        String itemName = ItemTooltipKeys.firstLinePlain(tooltipSnapshot);

        CompletableFuture.runAsync(() -> executeTranslationTask(
                tooltipSnapshot, cacheKey, provider, langCode, targetLang, menu, itemName));
    }

    /** 异步翻译渲染阶段新出现的第三方或动态扩展提示行，并增量回写行替换映射表。 */
    public static void translateExtraLines(String cacheKey, List<String> lines, TranslationProvider provider) {
        Map<String, List<Component>> lineMap = ItemTooltipStateStore.getLineMap(cacheKey);
        if (lineMap == null || lineMap.size() > 400) return;
        if (!ItemTooltipStateStore.tryAcquireExtraPending(cacheKey, System.currentTimeMillis())) return;
        List<String> todo = new ArrayList<>(new LinkedHashSet<>(lines));
        String menu = ItemTooltipKeys.currentMenu();
        CompletableFuture.runAsync(() -> executeExtraLinesTask(cacheKey, todo, provider, menu));
    }

    /** 清除指定提示框所有行在词典中保存的旧译文，并刷新 HUD 缓存。 */
    public static void forgetTooltipLines(List<Component> tooltip, TranslationProvider provider) {
        ModConfig cfg = ModConfig.INSTANCE;
        boolean normalize = cfg == null || cfg.api.normalizeNumbers;
        for (Component line : tooltip) {
            String f = ComponentFormatting.toFormattedString(line).trim();
            if (f.isEmpty()) continue;
            TranslationUtil.Template t = normalize
                    ? TranslationUtil.normalize(f)
                    : TranslationUtil.Template.raw(f);
            DictionaryService.remove(t.text, provider.name());
        }
        DictionaryService.save();
        HudSurfaceService.clearCache();
    }

    /** 校验物品提示框翻译使用的服务商凭证与配置，失败时回退激活状态并写入错误提示。 */
    private static boolean validateProviderForTooltip(String cacheKey, TranslationProvider provider) {
        if (provider == TranslationProvider.CUSTOM && !TranslationPolicy.isCustomConfigured()
                && TranslationPolicy.aiAllowed()) {
            ItemTooltipStateStore.deactivate(cacheKey);
            ItemTooltipStateStore.putCachedTooltip(cacheKey,
                    GlobalExceptionHandler.toTooltipError(
                            new TranslationException(TranslationErrorType.CUSTOM_NOT_CONFIGURED, provider, 401, ""),
                            provider));
            return false;
        }
        if ((provider == TranslationProvider.GROQ || provider == TranslationProvider.GEMINI)
                && !TranslationPolicy.isProviderUsable(provider)) {
            ItemTooltipStateStore.deactivate(cacheKey);
            ItemTooltipStateStore.putCachedTooltip(cacheKey,
                    GlobalExceptionHandler.toTooltipError(
                            new TranslationException(TranslationErrorType.MISSING_API_KEY, provider, 401, ""),
                            provider));
            return false;
        }
        return true;
    }

    /** 执行单物品提示框规划、缺失批译、数字行补译、组装与状态存储。 */
    private static void executeTranslationTask(List<Component> tooltipSnapshot, String cacheKey,
                                               TranslationProvider provider, String langCode, String targetLang,
                                               String menu, String itemName) {
        long t0 = System.currentTimeMillis();
        String menuLabel = menu != null ? menu : "背包";
        try {
            ModLog.API.info("物品提示框开始翻译（物品：{}，菜单：{}，接口：{}，共 {} 行）",
                    itemName, menuLabel, provider, tooltipSnapshot.size());
            List<String> allLinesOriginal = new ArrayList<>(tooltipSnapshot.size());
            for (Component line : tooltipSnapshot) {
                allLinesOriginal.add(ComponentFormatting.toFormattedString(line).trim());
            }
            int n = allLinesOriginal.size();
            boolean forceAi = ItemTooltipStateStore.consumeForceAi(cacheKey);
            ModConfig cfg = ModConfig.INSTANCE;
            boolean usePb = (cfg == null || cfg.item.usePhrasebook) && !forceAi;
            ItemLinePlan plan = ItemLinePlanner.plan(allLinesOriginal, usePb);

            LinkedHashSet<String> missingSet = new LinkedHashSet<>();
            ItemLinePlanner.collectMissing(plan, provider, menu, missingSet);
            if (!missingSet.isEmpty()) {
                ItemLinePlanner.translateMissing(missingSet, provider, 25, menu);
            }

            String[] raw = retryMissingNumberLines(plan, n, provider, langCode, targetLang, menu);
            ItemTooltipResult result = ItemLinePlanner.assemble(plan, provider, raw, menu);
            String translatedTitle = result.tooltip().isEmpty()
                    ? itemName
                    : TranslationUtil.stripColorCodes(result.tooltip().get(0).getString()).trim();
            ModLog.API.info("物品提示框翻译完成（物品：{} => {}，有变更：{}，AI 补译：{} 行，耗时 {} ms）",
                    itemName, translatedTitle, result.changed(), missingSet.size(),
                    System.currentTimeMillis() - t0);
            if (result.changed()) {
                logTranslatedLines(allLinesOriginal, result);
            }
            if (!result.tooltip().isEmpty()) {
                ItemTooltipStateStore.putLineMap(cacheKey, result.lineMap());
                ItemTooltipStateStore.putCachedTooltip(cacheKey, result.tooltip());
                if (n > 0) ItemTooltipKeys.rememberItem(allLinesOriginal.get(0), provider);
            }
        } catch (Exception e) {
            ModLog.API.warn("物品提示框翻译失败（物品：{}，耗时 {} ms）：{}",
                    itemName, System.currentTimeMillis() - t0, e.getMessage());
            ItemTooltipStateStore.putCachedTooltip(cacheKey, GlobalExceptionHandler.toTooltipError(e, provider));
            ItemTooltipStateStore.deactivate(cacheKey);
        } finally {
            ItemTooltipStateStore.unmarkPending(cacheKey);
        }
    }

    /** 对含动态数字且词典未命中的模板行还原数字后做一次批译兜底。 */
    private static String[] retryMissingNumberLines(ItemLinePlan plan, int lineCount, TranslationProvider provider,
                                                    String langCode, String targetLang, String menu) {
        String[] raw = new String[lineCount];
        List<String> retryLines = new ArrayList<>();
        List<Integer> retryIdx = new ArrayList<>();
        for (int i = 0; i < lineCount; i++) {
            TranslationUtil.Template t = plan.templates[i];
            if (t == null || !t.hasNumbers()) continue;
            String tr = DictionaryService.getWithFallback(t.text, provider, menu);
            if (tr == null || tr.isEmpty()) {
                retryLines.add(TranslationUtil.restore(t.text, t.numbers));
                retryIdx.add(i);
            }
        }
        if (!retryLines.isEmpty() && TranslationPolicy.aiAllowed()) {
            try {
                Map<Integer, String> retry = AiTranslationGateway.translateBatch(
                        retryLines, langCode, targetLang, provider, TranslationContext.forTooltip(menu));
                for (Map.Entry<Integer, String> e : retry.entrySet()) {
                    raw[retryIdx.get(e.getKey())] = e.getValue();
                }
            } catch (Exception retryError) {
                ModLog.API.warn("物品提示框缺失行补译失败", retryError);
            }
        }
        return raw;
    }

    /** 输出发生变更的物品提示框逐行对照日志。 */
    private static void logTranslatedLines(List<String> allLinesOriginal, ItemTooltipResult result) {
        Set<String> logged = new HashSet<>();
        for (String orig : allLinesOriginal) {
            if (!logged.add(orig)) continue;
            List<Component> repl = result.lineMap().get(orig);
            if (repl == null || repl.isEmpty()) continue;
            String origPlain = TranslationUtil.stripColorCodes(orig).trim();
            StringBuilder zhSb = new StringBuilder();
            for (Component c : repl) {
                String part = TranslationUtil.stripColorCodes(c.getString()).trim();
                if (!part.isEmpty()) zhSb.append(part);
            }
            String zhPlain = zhSb.toString();
            if (!origPlain.isEmpty() && !zhPlain.isEmpty() && !origPlain.equals(zhPlain)) {
                ModLog.API.info("  [物品行] {} => {}", origPlain, zhPlain);
            }
        }
    }

    /**
     * 执行扩展提示行的本地规则、词典查表、AI 批量补译与结果回写。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>本地与词典预解析</b>：依次检索短语库、附魔提示和持久化词典，收集仍缺失的模板。</li>
     *   <li><b>AI 批译补全与持久化</b>：允许 AI 且存在缺失模板时发起批译，校验占位符并保存词典后回填结果。</li>
     *   <li><b>日志与映射表回写</b>：记录新增扩展行译文，按 64 宽折行写入 {@code lineMap} 并在 {@code finally} 释放锁。</li>
     * </ol>
     */
    private static void executeExtraLinesTask(String cacheKey, List<String> todo,
                                              TranslationProvider provider, String menu) {
        long t0 = System.currentTimeMillis();
        ModLog.API.info("物品扩展行开始翻译（共 {} 行，菜单：{}，接口：{}）",
                todo.size(), menu != null ? menu : "背包", provider);
        try {
            ModConfig cfg = ModConfig.INSTANCE;
            boolean normalize = cfg == null || cfg.api.normalizeNumbers;
            boolean usePb = cfg == null || cfg.item.usePhrasebook;

            // 1. 本地与词典预解析：命中结果放入 done，未命中模板放入 missing
            Map<String, String> done = new HashMap<>();
            List<String> missing = new ArrayList<>();
            resolveLocalOrCachedExtraLines(todo, provider, menu, normalize, usePb, done, missing);

            // 2. AI 批译补全与持久化：存在缺失模板且允许 AI 时请求批译并回填
            if (!missing.isEmpty() && TranslationPolicy.aiAllowed()) {
                translateMissingExtraLines(missing, provider, menu);
                applyNewlyCachedExtraLines(todo, provider, menu, normalize, done);
            }

            // 3. 日志与映射表回写：输出对照日志并写入 lineMap
            for (Map.Entry<String, String> e : done.entrySet()) {
                ModLog.API.info("  [扩展行] {} => {}",
                        TranslationUtil.stripColorCodes(e.getKey()),
                        TranslationUtil.stripColorCodes(e.getValue()));
            }
            ModLog.API.info("物品扩展行翻译完成（成功 {}/{} 行，耗时 {} ms）",
                    done.size(), todo.size(), System.currentTimeMillis() - t0);
            writeExtraLinesToMap(cacheKey, todo, done);
        } catch (Exception e) {
            ModLog.API.warn("物品扩展提示行翻译失败", e);
        } finally {
            ItemTooltipStateStore.releaseExtraPending(cacheKey);
        }
    }

    private static void resolveLocalOrCachedExtraLines(List<String> todo, TranslationProvider provider, String menu,
                                                       boolean normalize, boolean usePb,
                                                       Map<String, String> done, List<String> missing) {
        for (String line : todo) {
            String fixedTr = usePb ? PhraseBook.translate(line) : null;
            if (fixedTr == null) fixedTr = EnchantHints.translateList(line);
            if (fixedTr != null) {
                done.put(line, fixedTr);
                continue;
            }
            TranslationUtil.Template t = normalize ? TranslationUtil.normalize(line) : TranslationUtil.Template.raw(line);
            String tr = DictionaryService.getWithFallback(t.text, provider, menu);
            if (tr != null && !tr.isEmpty()) {
                done.put(line, TranslationUtil.restore(tr, t.numbers));
            } else if (!missing.contains(t.text)) {
                missing.add(t.text);
            }
        }
    }

    private static void translateMissingExtraLines(List<String> missing, TranslationProvider provider,
                                                   String menu) throws Exception {
        String langCode = TranslationPolicy.getEffectiveLanguageCode();
        String targetLang = TranslationPolicy.targetLanguageName(langCode);
        String providerName = DictionaryService.namespace(provider, menu);
        Map<Integer, String> result = AiTranslationGateway.translateBatch(
                missing, langCode, targetLang, provider, TranslationContext.forTooltip(menu));
        boolean changed = false;
        for (Map.Entry<Integer, String> e : result.entrySet()) {
            String template = missing.get(e.getKey());
            if (TranslationUtil.placeholdersMatch(template, e.getValue())) {
                DictionaryService.put(template, e.getValue(), providerName);
                changed = true;
            }
        }
        if (changed) DictionaryService.save();
    }

    private static void applyNewlyCachedExtraLines(List<String> todo, TranslationProvider provider, String menu,
                                                   boolean normalize, Map<String, String> done) {
        for (String line : todo) {
            if (done.containsKey(line)) continue;
            TranslationUtil.Template t = normalize ? TranslationUtil.normalize(line) : TranslationUtil.Template.raw(line);
            String tr = DictionaryService.getWithFallback(t.text, provider, menu);
            if (tr != null && !tr.isEmpty()) {
                done.put(line, TranslationUtil.restore(tr, t.numbers));
            }
        }
    }

    /** 将扩展行译文按 64 宽折行写入缓存映射表，未命中行保留原文占位避免反复触发补译。 */
    private static void writeExtraLinesToMap(String cacheKey, List<String> todo, Map<String, String> done) {
        Map<String, List<Component>> map = ItemTooltipStateStore.getLineMap(cacheKey);
        if (map == null) return;
        for (Map.Entry<String, String> e : done.entrySet()) {
            List<Component> out = new ArrayList<>();
            for (String wrapped : PhraseMatcher.wrap(e.getValue(), 64)) {
                out.add(ComponentFormatting.parseColorCodes(wrapped));
            }
            map.put(e.getKey(), out);
        }
        for (String line : todo) {
            map.putIfAbsent(line, List.of(ComponentFormatting.parseColorCodes(line)));
        }
    }
}
