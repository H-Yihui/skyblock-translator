package com.npctranslator.service.item;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.EnchantHintMode;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.service.item.domain.ShortcutLabels;
import com.npctranslator.service.lexicon.EnchantHints;
import com.npctranslator.service.lexicon.OrderBookText;
import com.npctranslator.service.lexicon.TableNames;
import com.npctranslator.service.lexicon.domain.EnchantEntry;
import com.npctranslator.service.surface.HudSurfaceService;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 物品提示框渲染与装饰器：负责已译行重组、加载动画、错误提示追加、
 * 订单簿价格行即时替换、底部快捷键页脚、英文名副标题及附魔解释提示。
 */
public final class ItemTooltipDecorator {
    private ItemTooltipDecorator() {}

    /** 按行级映射或完整缓存重建已翻译提示框，并在开启 AI 时追加译文来源角标。 */
    public static void renderTranslatedTooltip(List<Component> tooltip, String cacheKey,
                                               TranslationProvider provider) {
        List<Component> translated = ItemTooltipStateStore.getCachedTooltip(cacheKey);
        Map<String, List<Component>> lineMap = ItemTooltipStateStore.getLineMap(cacheKey);
        try {
            if (lineMap != null) {
                List<Component> rebuilt = rebuildTranslatedLines(tooltip, lineMap, cacheKey, provider);
                tooltip.clear();
                tooltip.addAll(rebuilt);
            } else if (translated != null) {
                tooltip.clear();
                tooltip.addAll(translated);
            }
            if (TranslationPolicy.aiAllowed()) {
                tooltip.add(Component.empty());
                tooltip.add(Component.translatable(providerTranslationKey(provider))
                        .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
            }
        } catch (Exception ignored) {
        }
    }

    /** 在提示框底部渲染沙漏旋转与省略号加载中提示。 */
    public static void renderPendingSpinner(List<Component> tooltip, long animationTick) {
        try {
            String[] spinnerFrames = { "⏳", "⌛" };
            String[] dotFrames = { "", ".", "..", "..." };
            String spinner = spinnerFrames[(int) ((animationTick / 10) % spinnerFrames.length)];
            String dots = dotFrames[(int) ((animationTick / 8) % dotFrames.length)];
            tooltip.add(Component.empty());
            tooltip.add(Component.literal(spinner + " ")
                    .append(Component.translatable("npctranslator.translating.item"))
                    .append(dots)
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.ITALIC));
        } catch (Exception ignored) {
        }
    }

    /** 向提示框底部追加缓存的翻译错误提示行。 */
    public static void renderErrorTooltip(List<Component> tooltip, String cacheKey) {
        try {
            tooltip.add(Component.empty());
            ItemTooltipStateStore.getCachedTooltip(cacheKey).forEach(tooltip::add);
        } catch (Exception ignored) {
        }
    }

    /** 在等待异步整框翻译完成前，先对订单簿价格档位行做本地即时替换。 */
    public static void applyOrderBookLines(List<Component> tooltip) {
        for (int i = 0; i < tooltip.size(); i++) {
            String level = OrderBookText.translate(ComponentFormatting.toFormattedString(tooltip.get(i)));
            if (level != null) tooltip.set(i, ComponentFormatting.parseColorCodes(level));
        }
    }

    /** 按翻译状态与译文来源策略追加底部快捷键操作提示。 */
    public static void renderShortcutsFooter(List<Component> tooltip, boolean isTranslated, boolean isPending,
                                             ShortcutLabels shortcuts) {
        try {
            if (isPending || shortcuts == null) return;
            String tk = shortcuts.translateKey();
            if (!TranslationPolicy.aiAllowed()) {
                tooltip.add(Component.empty());
                tooltip.add(Component.translatable(
                                isTranslated ? "npctranslator.tooltip.footer.local"
                                        : "npctranslator.tooltip.footer.local_translate",
                                isTranslated ? shortcuts.revertKey() : tk,
                                shortcuts.menuKey(), shortcuts.reportKey())
                        .withStyle(ChatFormatting.DARK_GRAY));
                return;
            }
            tooltip.add(Component.empty());
            if (isTranslated) {
                tooltip.add(Component.translatable("npctranslator.tooltip.footer.translated",
                        shortcuts.revertKey(), tk).withStyle(ChatFormatting.DARK_GRAY));
            } else if (TranslationPolicy.isCustomConfigured()) {
                tooltip.add(Component.translatable("npctranslator.tooltip.footer.translate", tk, tk)
                        .withStyle(ChatFormatting.DARK_GRAY));
            } else {
                tooltip.add(Component.translatable("npctranslator.tooltip.footer.setup", shortcuts.menuKey())
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
            tooltip.add(Component.translatable("npctranslator.tooltip.footer.more",
                            shortcuts.pageKey(), shortcuts.menuKey(), shortcuts.reportKey())
                    .withStyle(ChatFormatting.DARK_GRAY));
        } catch (Exception ignored) {
        }
    }

    /** 在已翻译物品标题下方追加原始英文名称及常见别名副标题。 */
    public static void appendNameSubtitle(ItemStack stack, List<Component> tooltip, boolean shiftDown) {
        ModConfig cfg = ModConfig.INSTANCE;
        EnchantHintMode mode = cfg != null && cfg.item.nameSubtitleMode != null
                ? cfg.item.nameSubtitleMode
                : EnchantHintMode.ALWAYS;
        if (mode == EnchantHintMode.OFF || tooltip.isEmpty()) return;
        if (mode == EnchantHintMode.SHIFT && !shiftDown) return;
        try {
            String en = TranslationUtil.stripColorCodes(ComponentFormatting.toFormattedString(stack.getHoverName())).trim();
            String base = TableNames.baseName(en);
            if (base == null || tooltip.get(0).getString().trim().equals(en)) return;
            MutableComponent line = Component.literal(en).withStyle(ChatFormatting.DARK_GRAY);
            List<String> aliases = TableNames.aliases(base);
            if (!aliases.isEmpty()) {
                line.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.translatable("npctranslator.tooltip.subtitle.aliases")
                                .withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.literal(" " + String.join(" / ", aliases)).withStyle(ChatFormatting.GRAY));
            }
            ItemTooltipStateStore.markModTranslated(line);
            tooltip.add(1, line);
        } catch (Exception ignored) {
        }
    }

    /** 在附魔行下方按配置（常驻或按住 Shift）追加附魔效果说明或按 Shift 提示。 */
    public static void appendEnchantHints(List<Component> tooltip, boolean shiftDown) {
        ModConfig cfg = ModConfig.INSTANCE;
        EnchantHintMode mode = cfg != null && cfg.item.enchantHintMode != null
                ? cfg.item.enchantHintMode
                : EnchantHintMode.SHIFT;
        if (mode == EnchantHintMode.OFF) return;
        boolean show = mode == EnchantHintMode.ALWAYS || shiftDown;
        List<EnchantEntry> seen = new ArrayList<>();
        int lastEnchantLine = -1;
        for (int i = 0; i < tooltip.size(); i++) {
            List<EnchantEntry> here = EnchantHints.find(List.of(tooltip.get(i)));
            here.removeAll(seen);
            if (here.isEmpty()) continue;
            seen.addAll(here);
            lastEnchantLine = i;
            if (show) {
                i = insertEnchantEntries(tooltip, i, here);
                lastEnchantLine = i;
            }
            if (seen.size() > 30) break;
        }
        if (!show && lastEnchantLine >= 0) {
            insertShiftHintLine(tooltip, lastEnchantLine);
        }
    }

    private static int insertEnchantEntries(List<Component> tooltip, int lineIndex, List<EnchantEntry> entries) {
        int at = lineIndex + 1;
        for (EnchantEntry e : entries) {
            tooltip.add(at++, EnchantHints.line(e));
        }
        return at - 1;
    }

    private static void insertShiftHintLine(List<Component> tooltip, int lastEnchantLine) {
        int at = lastEnchantLine + 1;
        for (int k = at; k < tooltip.size() && k <= lastEnchantLine + 8; k++) {
            if (tooltip.get(k).getString().isBlank()) {
                at = k;
                break;
            }
            if (k == tooltip.size() - 1) at = k + 1;
        }
        tooltip.add(at, Component.translatable("npctranslator.enchant_hint.press_shift")
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    /** 逐行比对当前提示框与行映射表，收集未命中英文行并触发扩展补译。 */
    private static List<Component> rebuildTranslatedLines(List<Component> tooltip, Map<String, List<Component>> lineMap,
                                                        String cacheKey, TranslationProvider provider) {
        List<Component> rebuilt = new ArrayList<>(tooltip.size());
        List<String> unmatched = null;
        for (Component line : tooltip) {
            // 价格网格由 Skyblocker 按单元格绘制，不能用普通文本缓存替换当前帧的组件。
            if (HudSurfaceService.isGrid(line)) {
                rebuilt.add(line);
                continue;
            }
            String key = ComponentFormatting.toFormattedString(line).trim();
            String priceLevel = OrderBookText.translate(key);
            if (priceLevel != null) {
                rebuilt.add(ComponentFormatting.parseColorCodes(priceLevel));
                continue;
            }
            List<Component> repl = lineMap.get(key);
            if (repl == null) {
                String byTemplate = templateTranslation(key, provider);
                if (byTemplate != null) {
                    List<Component> c = List.of(ComponentFormatting.parseColorCodes(byTemplate));
                    if (lineMap.size() < 400) lineMap.put(key, c);
                    rebuilt.addAll(c);
                    continue;
                }
                rebuilt.add(line);
                if (ItemTooltipStateStore.isModTranslated(line)) continue;
                if (TranslationUtil.needsTranslation(key)) {
                    if (unmatched == null) unmatched = new ArrayList<>();
                    unmatched.add(key);
                }
            } else {
                rebuilt.addAll(repl);
            }
        }
        if (unmatched != null) ItemTooltipTranslator.translateExtraLines(cacheKey, unmatched, provider);
        return rebuilt;
    }

    private static String templateTranslation(String formatted, TranslationProvider provider) {
        ModConfig cfg = ModConfig.INSTANCE;
        if (formatted.isEmpty() || provider == null || (cfg != null && !cfg.api.normalizeNumbers)) return null;
        TranslationUtil.Template t = TranslationUtil.normalize(formatted);
        if (!t.hasNumbers()) return null;
        String tr = DictionaryService.getWithFallback(t.text, provider, ItemTooltipKeys.currentMenu());
        if (tr == null || tr.isEmpty() || !TranslationUtil.placeholdersMatch(t.text, tr)) return null;
        return TranslationUtil.restore(tr, t.numbers);
    }

    private static String providerTranslationKey(TranslationProvider provider) {
        return switch (provider) {
            case GOOGLE -> "npctranslator.tooltip.translated.google";
            case GEMINI -> "npctranslator.tooltip.translated.gemini";
            case MISTRAL -> "npctranslator.tooltip.translated.mistral";
            case OPENROUTER -> "npctranslator.tooltip.translated.openrouter";
            case CUSTOM -> "npctranslator.tooltip.translated.custom";
            case GROQ -> "npctranslator.tooltip.translated.groq";
        };
    }
}
