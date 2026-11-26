package com.npctranslator.config;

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
            t.printStackTrace();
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
                                        .binding("", () -> config.customBaseUrl, val -> config.customBaseUrl = val)
                                        .controller(StringControllerBuilder::create)
                                        .build();
        Option<String> modelOption = Option.<String>createBuilder()
                                        .name(Component.translatable("text.autoconfig.npc_translator.option.customModel"))
                                        .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customModel.tooltip")))
                                        .binding("", () -> config.customModel, val -> config.customModel = val)
                                        .controller(StringControllerBuilder::create)
                                        .build();
        ModConfig.ApiPreset[] lastPreset = { config.customPreset != null ? config.customPreset : ModConfig.ApiPreset.CUSTOM };
        Option<ModConfig.ApiPreset> presetOption = Option.<ModConfig.ApiPreset>createBuilder()
                .name(Component.translatable("text.autoconfig.npc_translator.option.customPreset"))
                .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customPreset.tooltip")))
                .binding(ModConfig.ApiPreset.CUSTOM, () -> config.customPreset != null ? config.customPreset : ModConfig.ApiPreset.CUSTOM, val -> config.customPreset = val)
                .controller(opt -> EnumControllerBuilder.create(opt)
                        .enumClass(ModConfig.ApiPreset.class)
                        .formatValue(val -> Component.literal(val.displayName)))
                .listener((opt, val) -> {
                    // picking a provider fills in its address and a suggested model (both can still be edited)
                    if (val == null || val == lastPreset[0]) return;
                    lastPreset[0] = val;
                    if (val == ModConfig.ApiPreset.CUSTOM) return;
                    urlOption.requestSet(val.baseUrl);
                    modelOption.requestSet(val.model);
                })
                .build();

        return YetAnotherConfigLib.createBuilder()
                .title(Component.translatable("text.autoconfig.npc_translator.title"))
                .save(() -> {
                    ModConfig.TranslationSource before = NPCTranslatorClient.loadedSource();
                    ModConfig.save();
                    NPCTranslatorClient.reloadConfig();
                    if (before != config.translationSource) NPCTranslatorClient.reloadData();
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
                    .option(Option.<ModConfig.TranslationSource>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translationSource"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translationSource.tooltip")))
                            .binding(ModConfig.TranslationSource.TABLE_ONLY, () -> config.translationSource != null ? config.translationSource : ModConfig.TranslationSource.TABLE_ONLY, val -> config.translationSource = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ModConfig.TranslationSource.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.enabled"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.enabled.tooltip")))
                            .binding(true, () -> config.enabled, val -> config.enabled = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.checkUpdates"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.checkUpdates.tooltip")))
                            .binding(true, () -> config.checkUpdates, val -> config.checkUpdates = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.useGameLanguage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.useGameLanguage.tooltip")))
                            .binding(true, () -> config.useGameLanguage, val -> config.useGameLanguage = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<ModConfig.TranslationLanguage>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.targetLanguage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.targetLanguage.tooltip")))
                            .binding(ModConfig.TranslationLanguage.TURKISH, () -> config.targetLanguage, val -> config.targetLanguage = val)
                            .controller(opt -> EnumControllerBuilder.create(opt).enumClass(ModConfig.TranslationLanguage.class))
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
                            .binding(true, () -> config.collectMenuText, val -> config.collectMenuText = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
            .build();
    }

    /** API：服务商预设、地址、密钥、模型、超时、调度与提示词。 */
    private static ConfigCategory createApiCategory(ModConfig config, Option<ModConfig.ApiPreset> presetOption,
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
                            .binding("", () -> config.customApiKey, val -> config.customApiKey = val)
                            .controller(StringControllerBuilder::create)
                            .build())
                    .option(modelOption)
                    .option(Option.<Float>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.customTemperature"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customTemperature.tooltip")))
                            .binding(0.3f, () -> config.customTemperature, val -> config.customTemperature = val)
                            .controller(opt -> dev.isxander.yacl3.api.controller.FloatSliderControllerBuilder.create(opt)
                                    .range(-0.1f, 1.5f)
                                    .step(0.1f)
                                    .formatValue(val -> val < 0 ? Component.literal("OFF") : Component.literal(String.format("%.1f", val))))
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.customTimeoutSeconds"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.customTimeoutSeconds.tooltip")))
                            .binding(60, () -> config.customTimeoutSeconds, val -> config.customTimeoutSeconds = val)
                            .controller(opt -> dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder.create(opt)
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
                            .binding(TranslationEngine.ConcurrencyMode.FIXED, () -> config.concurrencyMode, val -> config.concurrencyMode = val)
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
                            .binding(3, () -> config.translationConcurrency, val -> config.translationConcurrency = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(1, 32).step(1))
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.timeoutRetries"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.timeoutRetries.tooltip")))
                            .binding(2, () -> config.timeoutRetries, val -> config.timeoutRetries = val)
                            .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                    .range(0, 5).step(1))
                            .build())
                    .option(Option.<TranslationEngine.BackoffMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.timeoutBackoffMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.timeoutBackoffMode.tooltip")))
                            .binding(TranslationEngine.BackoffMode.FIXED, () -> config.timeoutBackoffMode, val -> config.timeoutBackoffMode = val)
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
                            .binding(2000, () -> config.timeoutBackoffMillis, val -> config.timeoutBackoffMillis = val)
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
                            .binding(ModConfig.DEFAULT_CUSTOM_PROMPT, () -> config.customPrompt, val -> config.customPrompt = val)
                            .controller(StringControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.useGlossary"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.useGlossary.tooltip")))
                            .binding(true, () -> config.useGlossary, val -> config.useGlossary = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.normalizeNumbers"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.normalizeNumbers.tooltip")))
                            .binding(true, () -> config.normalizeNumbers, val -> config.normalizeNumbers = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.clearDictOnDisconnect"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.clearDictOnDisconnect.tooltip")))
                            .binding(false, () -> config.clearDictOnDisconnect, val -> config.clearDictOnDisconnect = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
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
                            .binding(false, () -> config.autoTranslateChat, val -> config.autoTranslateChat = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.onlyTranslateNpcChat"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.onlyTranslateNpcChat.tooltip")))
                            .binding(true, () -> config.onlyTranslateNpcChat, val -> config.onlyTranslateNpcChat = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<ModConfig.TranslationLanguage>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatInputTargetLanguage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatInputTargetLanguage.tooltip")))
                            .binding(ModConfig.TranslationLanguage.ENGLISH,
                                    () -> config.chatInputTargetLanguage != null
                                            ? config.chatInputTargetLanguage
                                            : ModConfig.TranslationLanguage.ENGLISH,
                                    val -> config.chatInputTargetLanguage = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ModConfig.TranslationLanguage.class))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.showTranslateButton"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.showTranslateButton.tooltip")))
                            .binding(true, () -> config.showTranslateButton, val -> config.showTranslateButton = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<ModConfig.ButtonPosition>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.buttonPosition"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.buttonPosition.tooltip")))
                            .binding(ModConfig.ButtonPosition.START, () -> config.buttonPosition != null ? config.buttonPosition : ModConfig.ButtonPosition.START, val -> config.buttonPosition = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ModConfig.ButtonPosition.class)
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
                            .binding(false, () -> config.autoTranslateItems, val -> config.autoTranslateItems = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())

                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.autoTranslatePage"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.autoTranslatePage.tooltip")))
                            .binding(false, () -> config.autoTranslatePage, val -> config.autoTranslatePage = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())

                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.rememberTranslatedItems"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.rememberTranslatedItems.tooltip")))
                            .binding(true, () -> config.rememberTranslatedItems, val -> config.rememberTranslatedItems = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .build())
            .group(OptionGroup.createBuilder()
                    .name(Component.translatable("text.autoconfig.npc_translator.group.fixed"))
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.usePhrasebook"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.usePhrasebook.tooltip")))
                            .binding(true, () -> config.usePhrasebook, val -> config.usePhrasebook = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.fixedChatTranslation"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.fixedChatTranslation.tooltip")))
                            .binding(true, () -> config.fixedChatTranslation, val -> config.fixedChatTranslation = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.autoShowStoredChat"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.autoShowStoredChat.tooltip")))
                            .binding(true, () -> config.autoShowStoredChat, val -> config.autoShowStoredChat = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateSidebar"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateSidebar.tooltip")))
                            .binding(true, () -> config.translateSidebar, val -> config.translateSidebar = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateHeldItemName"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateHeldItemName.tooltip")))
                            .binding(true, () -> config.translateHeldItemName, val -> config.translateHeldItemName = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateWorldText"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateWorldText.tooltip")))
                            .binding(true, () -> config.translateWorldText, val -> config.translateWorldText = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.translateModTooltips"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.translateModTooltips.tooltip")))
                            .binding(true, () -> config.translateModTooltips, val -> config.translateModTooltips = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<ModConfig.EnchantHintMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.nameSubtitleMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.nameSubtitleMode.tooltip")))
                            .binding(ModConfig.EnchantHintMode.ALWAYS, () -> config.nameSubtitleMode != null ? config.nameSubtitleMode : ModConfig.EnchantHintMode.ALWAYS, val -> config.nameSubtitleMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ModConfig.EnchantHintMode.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<ModConfig.EnchantHintMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.enchantHintMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.enchantHintMode.tooltip")))
                            .binding(ModConfig.EnchantHintMode.SHIFT, () -> config.enchantHintMode != null ? config.enchantHintMode : ModConfig.EnchantHintMode.SHIFT, val -> config.enchantHintMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ModConfig.EnchantHintMode.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.hudUseAI"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.hudUseAI.tooltip")))
                            .binding(true, () -> config.hudUseAI, val -> config.hudUseAI = val)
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
                            .binding(false, () -> config.enableTts, val -> config.enableTts = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<ModConfig.TtsMode>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.ttsMode"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.ttsMode.tooltip")))
                            .binding(ModConfig.TtsMode.NPC_ONLY, () -> config.ttsMode != null ? config.ttsMode : ModConfig.TtsMode.NPC_ONLY, val -> config.ttsMode = val)
                            .controller(opt -> EnumControllerBuilder.create(opt)
                                    .enumClass(ModConfig.TtsMode.class)
                                    .formatValue(val -> Component.translatable(val.key)))
                            .build())
                    .option(Option.<Float>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.ttsSpeed"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.ttsSpeed.tooltip")))
                            .binding(1.0f, () -> config.ttsSpeed, val -> config.ttsSpeed = val)
                            .controller(opt -> dev.isxander.yacl3.api.controller.FloatSliderControllerBuilder.create(opt)
                                    .range(0.25f, 2.0f)
                                    .step(0.25f)
                                    .formatValue(val -> Component.literal(String.format("%.2fx", val))))
                            .build())
                    .option(Option.<Float>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.ttsPitch"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.ttsPitch.tooltip")))
                            .binding(1.0f, () -> config.ttsPitch, val -> config.ttsPitch = val)
                            .controller(opt -> dev.isxander.yacl3.api.controller.FloatSliderControllerBuilder.create(opt)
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
                            .binding(true, () -> config.enableChatBubbles, val -> config.enableChatBubbles = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleDuration"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleDuration.tooltip")))
                            .binding(6, () -> config.chatBubbleDuration, val -> config.chatBubbleDuration = val)
                            .controller(opt -> dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder.create(opt)
                                    .range(3, 15)
                                    .step(1)
                                    .formatValue(val -> Component.literal(val + "s")))
                            .build())
                    .option(Option.<Boolean>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleNpcOnly"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleNpcOnly.tooltip")))
                            .binding(true, () -> config.chatBubbleNpcOnly, val -> config.chatBubbleNpcOnly = val)
                            .controller(TickBoxControllerBuilder::create)
                            .build())
                    .option(Option.<Integer>createBuilder()
                            .name(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleMaxDistance"))
                            .description(OptionDescription.of(Component.translatable("text.autoconfig.npc_translator.option.chatBubbleMaxDistance.tooltip")))
                            .binding(16, () -> config.chatBubbleMaxDistance, val -> config.chatBubbleMaxDistance = val)
                            .controller(opt -> dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder.create(opt)
                                    .range(6, 32)
                                    .step(2)
                                    .formatValue(val -> Component.literal(val + "m")))
                            .build())
                    .build())
            .build();
    }

    private static LabelOption schedulerStatusLabel() {
        TranslationEngine.Status[] previous = { null };
        Component[] label = { Component.empty() };
        // A label reads its state on every render. Immutable backing keeps this display read-only.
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
}
