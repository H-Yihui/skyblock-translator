package com.npctranslator.config;

import com.npctranslator.config.enums.ApiPreset;
import com.npctranslator.config.enums.ButtonPosition;
import com.npctranslator.config.enums.EnchantHintMode;
import com.npctranslator.config.enums.TranslationLanguage;
import com.npctranslator.config.enums.TranslationSource;
import com.npctranslator.config.enums.TtsMode;
import com.npctranslator.log.ModLog;
import com.npctranslator.client.ClientAccess;
import com.npctranslator.NPCTranslatorClient;
import com.npctranslator.engine.TranslationEngine;
import dev.isxander.yacl3.api.*;
import dev.isxander.yacl3.api.controller.*;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;

@Environment(EnvType.CLIENT)
public class ModConfigScreen {
    public static Screen create(Screen parent) {
        try {
            return buildScreen(parent);
        } catch (Throwable t) {
            ModLog.CONFIG.error("构建 YACL 设置界面失败", t);
            Minecraft client = Minecraft.getInstance();
            if (client != null && client.player != null) {
                client.player.sendSystemMessage(Component.literal("§c[NPC Translator] YetAnotherConfigLib (YACL) 出错：" + t.getMessage()));
            }
            return parent;
        }
    }

    /** 分类顺序、选项默认值与保存回调都在这里，各分类方法只负责构造自身控件。 */
    private static Screen buildScreen(Screen parent) {
        ModConfig config = ModConfig.INSTANCE;

        Option<String> urlOption = Option.<String>createBuilder()
                                        .name(Component.translatable("text.autoconfig.npc_translator.option.customBaseUrl"))
                                        .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customBaseUrl.tooltip")))
                                        .binding("", () -> config.api.baseUrl, val -> config.api.baseUrl = val)
                                        .controller(StringControllerBuilder::create)
                                        .build();
        Option<String> modelOption = Option.<String>createBuilder()
                                        .name(Component.translatable("text.autoconfig.npc_translator.option.customModel"))
                                        .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customModel.tooltip")))
                                        .binding("", () -> config.api.model, val -> config.api.model = val)
                                        .controller(StringControllerBuilder::create)
                                        .build();
        ApiPreset[] lastPreset = { config.api.preset != null ? config.api.preset : ApiPreset.CUSTOM };
        Option<ApiPreset> presetOption = Option.<ApiPreset>createBuilder()
                .name(Component.translatable("text.autoconfig.npc_translator.option.customPreset"))
                .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customPreset.tooltip")))
                .binding(ApiPreset.CUSTOM, () -> config.api.preset != null ? config.api.preset : ApiPreset.CUSTOM, val -> config.api.preset = val)
                .controller(opt -> EnumControllerBuilder.create(opt)
                        .enumClass(ApiPreset.class)
                        .formatValue(val -> Component.literal(val.displayName)))
                .listener((opt, val) -> {
                    // 选中服务商时自动填入其地址与推荐模型名（仍可手动编辑）
                    if (val == null || val == lastPreset[0]) return;
                    lastPreset[0] = val;
                    if (val == ApiPreset.CUSTOM) return;
                    urlOption.requestSet(val.baseUrl);
                    modelOption.requestSet(val.model);
                })
                .build();

        return YetAnotherConfigLib.createBuilder()
                .title(Component.translatable("text.autoconfig.npc_translator.title"))
                .save(() -> {
                    TranslationSource before = NPCTranslatorClient.loadedSource();
                    ModConfig.save();
                    NPCTranslatorClient.reloadConfig();
                    if (before != config.general.translationSource) NPCTranslatorClient.reloadData();
                })
                .category(createGeneralCategory(config))
                .category(createCollectionCategory(config))
                .category(createApiCategory(config, presetOption, urlOption, modelOption))
                .category(createChatCategory(config))
                .category(createItemCategory(config))
                .category(createTtsCategory(config))
                .category(createChatBubblesCategory(config))
                .build()
                .generateScreen(parent);
    }

    // 分类构造独立，选项顺序与保存逻辑由 buildScreen 统一控制。
    /** 常规：译文来源、总开关、更新检查、语言与按键设置。 */
    private static ConfigCategory createGeneralCategory(ModConfig config) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.general"))
            .tooltip(Component.literal("General Settings"))
            .group(OptionGroup.createBuilder()
                    .name(Component.literal("General"))
                    .option(Option.<TranslationSource>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translationSource"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translationSource.tooltip")))
                            .binding(TranslationSource.TABLE_ONLY, () -> config.general.translationSource != null ? config.general.translationSource : TranslationSource.TABLE_ONLY, val -> config.general.translationSource = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(TranslationSource.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.enabled"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.enabled.tooltip")))
                            .binding(true, () -> config.general.enabled, val -> config.general.enabled = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.checkUpdates"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.checkUpdates.tooltip")))
                            .binding(true, () -> config.general.checkUpdates, val -> config.general.checkUpdates = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.useGameLanguage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.useGameLanguage.tooltip")))
                            .binding(true, () -> config.general.useGameLanguage, val -> config.general.useGameLanguage = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<TranslationLanguage>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.targetLanguage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.targetLanguage.tooltip")))
                            .binding(TranslationLanguage.TURKISH, () -> config.general.targetLanguage, val -> config.general.targetLanguage = val)
                            .controller(opt -> EnumControllerBuilder.create(opt).enumClass(TranslationLanguage.class))
                            .build())
                    .option(ButtonOption.createBuilder()
                            .name(Component.translatable("npctranslator.config.keybinds.name"))
                            .description(OptionDescription.of(Component.translatable("npctranslator.config.keybinds.desc")))
                            .action((screen, button) -> {
                                ClientAccess.setScreen(Minecraft.getInstance(), new KeyBindsScreen(screen, Minecraft.getInstance().options));
                            })
                            .build())
                    .build())
            .build();
    }

    /** 原文收集：是否把菜单与提示文本记录到本地 TSV。 */
    private static ConfigCategory createCollectionCategory(ModConfig config) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.collect"))
            .tooltip(Component.translatable("category.npctranslator.collect.tooltip"))
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("category.npctranslator.collect"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.collectMenuText"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.collectMenuText.tooltip")))
                            .binding(true, () -> config.general.collectMenuText, val -> config.general.collectMenuText = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
            .build();
    }

    /** API：服务商预设、地址、密钥、模型、超时、调度与提示词。 */
    private static ConfigCategory createApiCategory(ModConfig config, Option<ApiPreset> presetOption,
            Option<String> urlOption, Option<String> modelOption) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.api"))
            .tooltip(Component.literal("API Settings"))
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("text.autoconfig.npc_translator.group.custom"))
                    .option(presetOption)
                    .option(urlOption)
                    .option(Option.<String>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.customApiKey"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customApiKey.tooltip")))
                            .binding("", () -> config.api.apiKey, val -> config.api.apiKey = val)
                            .controller(StringControllerBuilder::create)
                            .build())
                    .option(modelOption)
                    .option(Option.<Float>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.customTemperature"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customTemperature.tooltip")))
                            .binding(0.3f, () -> config.api.temperature, val -> config.api.temperature = val)
                            .controller(opt -> FloatSliderControllerBuilder.create(opt)
                                    .range(-0.1f, 1.5f)
                                    .step(0.1f)
                                    .formatValue(val -> val < 0 ? Component.literal("OFF") : Component.literal(String.format("%.1f", val))))
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.customTimeoutSeconds"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customTimeoutSeconds.tooltip")))
                            .binding(60, () -> config.api.timeoutSeconds, val -> config.api.timeoutSeconds = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(10, 180)
                                    .step(5)
                                    .formatValue(val -> Component.literal(val + "s")))
                            .build())
                    .build())
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("text.autoconfig.npc_translator.group.scheduler"))
                    .option(schedulerStatusLabel())
                    .option(Option.<TranslationEngine.ConcurrencyMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.concurrencyMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.concurrencyMode.tooltip")))
                            .binding(TranslationEngine.ConcurrencyMode.FIXED, () -> config.api.concurrencyMode, val -> config.api.concurrencyMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(TranslationEngine.ConcurrencyMode.class)
                                    .formatValue(val -> Component.translatable(switch (val) {
                                        case FIXED -> "npctranslator.concurrency.fixed";
                                        case AUTOMATIC -> "npctranslator.concurrency.automatic";
                                    })))
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translationConcurrency"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translationConcurrency.tooltip")))
                            .binding(3, () -> config.api.concurrency, val -> config.api.concurrency = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(1, 32).step(1))
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.timeoutRetries"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.timeoutRetries.tooltip")))
                            .binding(2, () -> config.api.timeoutRetries, val -> config.api.timeoutRetries = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(0, 5).step(1))
                            .build())
                    .option(Option.<TranslationEngine.BackoffMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.timeoutBackoffMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.timeoutBackoffMode.tooltip")))
                            .binding(TranslationEngine.BackoffMode.FIXED, () -> config.api.timeoutBackoffMode, val -> config.api.timeoutBackoffMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(TranslationEngine.BackoffMode.class)
                                    .formatValue(val -> Component.translatable(switch (val) {
                                        case FIXED -> "npctranslator.backoff.fixed";
                                        case LINEAR -> "npctranslator.backoff.linear";
                                    })))
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.timeoutBackoffMillis"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.timeoutBackoffMillis.tooltip")))
                            .binding(2000, () -> config.api.timeoutBackoffMillis, val -> config.api.timeoutBackoffMillis = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(100, 60000).step(100)
                                    .formatValue(val -> Component.literal(val + " ms")))
                            .build())
                    .build())
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("text.autoconfig.npc_translator.group.prompt"))
                    .option(Option.<String>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.customPrompt"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customPrompt.tooltip")))
                            .binding(ModConfig.DEFAULT_CUSTOM_PROMPT, () -> config.api.customPrompt, val -> config.api.customPrompt = val)
                            .controller(StringControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.useGlossary"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.useGlossary.tooltip")))
                            .binding(true, () -> config.api.useGlossary, val -> config.api.useGlossary = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.normalizeNumbers"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.normalizeNumbers.tooltip")))
                            .binding(true, () -> config.api.normalizeNumbers, val -> config.api.normalizeNumbers = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.clearDictOnDisconnect"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.clearDictOnDisconnect.tooltip")))
                            .binding(false, () -> config.api.clearDictOnDisconnect, val -> config.api.clearDictOnDisconnect = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
            .build();
    }

    private static LabelOption schedulerStatusLabel() {
        TranslationEngine.Status[] previous = { null };
        Component[] label = { Component.empty() };
        // 标签在每次渲染时读取状态，不可变后端使其只读。
        return LabelOption.createBuilder()
                .state(StateManager.createImmutable(Component.empty()).xmap(ignored -> {
                    TranslationEngine.Status status = TranslationEngine.INSTANCE.status();
                    if (previous[0] != status) {
                        previous[0] = status;
                        Component mode = Component.translatable(status.mode() == TranslationEngine.ConcurrencyMode.AUTOMATIC
                                ? "npctranslator.concurrency.automatic" : "npctranslator.concurrency.fixed");
                        label[0] = Component.translatableWithFallback("npctranslator.scheduler.status",
                                "Applied mode: %s | Current concurrency: %s / maximum %s | In flight: %s | Queued: %s",
                                mode, status.concurrency(), status.maximum(), status.inFlight(), status.queued());
                    }
                    return label[0];
                }, ignored -> Component.empty()))
                .build();
    }

    /** 聊天：自动翻译、仅 NPC、输入翻译语言与翻译按钮。 */
    private static ConfigCategory createChatCategory(ModConfig config) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.chat"))
            .tooltip(Component.literal("Chat Translation Settings"))
            .group(OptionGroup.createBuilder()
                    .name(Component.literal("Chat Translation"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.autoTranslateChat"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.autoTranslateChat.tooltip")))
                            .binding(false, () -> config.chat.autoTranslate, val -> config.chat.autoTranslate = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.onlyTranslateNpcChat"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.onlyTranslateNpcChat.tooltip")))
                            .binding(true, () -> config.chat.onlyTranslateNpc, val -> config.chat.onlyTranslateNpc = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<TranslationLanguage>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatInputTargetLanguage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatInputTargetLanguage.tooltip")))
                            .binding(TranslationLanguage.ENGLISH,
                                    () -> config.chat.inputTargetLanguage != null
                                            ? config.chat.inputTargetLanguage
                                            : TranslationLanguage.ENGLISH,
                                    val -> config.chat.inputTargetLanguage = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(TranslationLanguage.class))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.showTranslateButton"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.showTranslateButton.tooltip")))
                            .binding(true, () -> config.chat.showTranslateButton, val -> config.chat.showTranslateButton = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<ButtonPosition>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.buttonPosition"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.buttonPosition.tooltip")))
                            .binding(ButtonPosition.START, () -> config.chat.buttonPosition != null ? config.chat.buttonPosition : ButtonPosition.START, val -> config.chat.buttonPosition = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ButtonPosition.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .build())
            .build();
    }

    /** 物品：自动翻译、整页翻译、固定译文与各场景开关。 */
    private static ConfigCategory createItemCategory(ModConfig config) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.item"))
            .tooltip(Component.literal("Item Tooltip Translation Settings"))
            .group(OptionGroup.createBuilder()
                    .name(Component.literal("Item Translation"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.autoTranslateItems"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.autoTranslateItems.tooltip")))
                            .binding(false, () -> config.item.autoTranslate, val -> config.item.autoTranslate = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())

                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.autoTranslatePage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.autoTranslatePage.tooltip")))
                            .binding(false, () -> config.item.autoTranslatePage, val -> config.item.autoTranslatePage = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())

                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.rememberTranslatedItems"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.rememberTranslatedItems.tooltip")))
                            .binding(true, () -> config.item.rememberTranslated, val -> config.item.rememberTranslated = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("text.autoconfig.npc_translator.group.fixed"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.usePhrasebook"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.usePhrasebook.tooltip")))
                            .binding(true, () -> config.item.usePhrasebook, val -> config.item.usePhrasebook = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.fixedChatTranslation"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.fixedChatTranslation.tooltip")))
                            .binding(true, () -> config.chat.fixedTranslation, val -> config.chat.fixedTranslation = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.autoShowStoredChat"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.autoShowStoredChat.tooltip")))
                            .binding(true, () -> config.chat.autoShowStored, val -> config.chat.autoShowStored = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateSidebar"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateSidebar.tooltip")))
                            .binding(true, () -> config.hud.translateSidebar, val -> config.hud.translateSidebar = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateHeldItemName"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateHeldItemName.tooltip")))
                            .binding(true, () -> config.hud.translateHeldItemName, val -> config.hud.translateHeldItemName = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateWorldText"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateWorldText.tooltip")))
                            .binding(true, () -> config.hud.translateWorldText, val -> config.hud.translateWorldText = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateModTooltips"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateModTooltips.tooltip")))
                            .binding(true, () -> config.item.translateModTooltips, val -> config.item.translateModTooltips = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<EnchantHintMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.nameSubtitleMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.nameSubtitleMode.tooltip")))
                            .binding(EnchantHintMode.ALWAYS, () -> config.item.nameSubtitleMode != null ? config.item.nameSubtitleMode : EnchantHintMode.ALWAYS, val -> config.item.nameSubtitleMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(EnchantHintMode.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<EnchantHintMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.enchantHintMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.enchantHintMode.tooltip")))
                            .binding(EnchantHintMode.SHIFT, () -> config.item.enchantHintMode != null ? config.item.enchantHintMode : EnchantHintMode.SHIFT, val -> config.item.enchantHintMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(EnchantHintMode.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.hudUseAI"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.hudUseAI.tooltip")))
                            .binding(true, () -> config.hud.useAi, val -> config.hud.useAi = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
            .build();
    }

    /** 语音朗读：开关、模式、语速与音调。 */
    private static ConfigCategory createTtsCategory(ModConfig config) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.tts"))
            .tooltip(Component.translatable("category.npctranslator.tts.tooltip"))
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("group.npctranslator.tts"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.enableTts"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.enableTts.tooltip")))
                            .binding(false, () -> config.tts.enabled, val -> config.tts.enabled = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<TtsMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.ttsMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.ttsMode.tooltip")))
                            .binding(TtsMode.NPC_ONLY, () -> config.tts.mode != null ? config.tts.mode : TtsMode.NPC_ONLY, val -> config.tts.mode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(TtsMode.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<Float>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.ttsSpeed"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.ttsSpeed.tooltip")))
                            .binding(1.0f, () -> config.tts.speed, val -> config.tts.speed = val)
                            .controller(opt -> FloatSliderControllerBuilder.create(opt)
                                    .range(0.25f, 2.0f)
                                    .step(0.25f)
                                    .formatValue(val -> Component.literal(String.format("%.2fx", val))))
                            .build())
                    .option(Option.<Float>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.ttsPitch"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.ttsPitch.tooltip")))
                            .binding(1.0f, () -> config.tts.pitch, val -> config.tts.pitch = val)
                            .controller(opt -> FloatSliderControllerBuilder.create(opt)
                                    .range(0.60f, 1.40f)
                                    .step(0.05f)
                                    .formatValue(val -> Component.literal(String.format("%.2fx", val))))
                            .build())
                    .build())
            .build();
    }

    /** 聊天气泡：开关、时长、仅 NPC 与最大可见距离。 */
    private static ConfigCategory createChatBubblesCategory(ModConfig config) {
        return ConfigCategory.createBuilder()
            .name(Component.translatable("category.npctranslator.chatbubbles"))
            .tooltip(Component.translatable("category.npctranslator.chatbubbles.tooltip"))
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("group.npctranslator.chatbubbles"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.enableChatBubbles"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.enableChatBubbles.tooltip")))
                            .binding(true, () -> config.chatBubble.enabled, val -> config.chatBubble.enabled = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleDuration"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleDuration.tooltip")))
                            .binding(6, () -> config.chatBubble.duration, val -> config.chatBubble.duration = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(3, 15)
                                    .step(1)
                                    .formatValue(val -> Component.literal(val + "s")))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleNpcOnly"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleNpcOnly.tooltip")))
                            .binding(true, () -> config.chatBubble.npcOnly, val -> config.chatBubble.npcOnly = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleMaxDistance"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleMaxDistance.tooltip")))
                            .binding(16, () -> config.chatBubble.maxDistance, val -> config.chatBubble.maxDistance = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(6, 32)
                                    .step(2)
                                    .formatValue(val -> Component.literal(val + "m")))
                            .build())
                    .build())
            .build();
    }
}
