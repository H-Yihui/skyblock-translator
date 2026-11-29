package com.npctranslator;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.ModPaths;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.chat.TtsService;
import com.npctranslator.service.lexicon.Glossary;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.telemetry.UpdateCheckService;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.trigger.ChatTrigger;
import com.npctranslator.trigger.CommandTrigger;
import com.npctranslator.trigger.HotkeyTrigger;
import com.npctranslator.trigger.HudScheduleTrigger;
import com.npctranslator.trigger.ItemTooltipTrigger;
import com.npctranslator.trigger.LifecycleTrigger;
import net.fabricmc.api.ClientModInitializer;

/**
 * 模组客户端总入口（组合根）：仅负责按依赖顺序初始化配置、词典与后台服务，并注册全部触发器。
 */
public class NPCTranslatorClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        String version = UpdateCheckService.currentVersion();
        ModLog.CLIENT.info("开始初始化 SkyBlock 中文翻译客户端（版本 {}）", version.isEmpty() ? "unknown" : version);

        // 1. 初始化路径、持久化词典、配置与本地词库
        ModPaths.migrateLegacyFiles();
        DictionaryService.load();
        ModConfig.load();
        LifecycleTrigger.reloadConfig();
        Glossary.ensureFile();
        TranslationPolicy.markDataSourceLoaded();
        PhraseBook.loadAsync();

        // 2. 启动后台常驻工作服务
        HudScheduleTrigger.start();
        TtsService.start();

        // 3. 注册客户端事件与交互触发器
        HotkeyTrigger.register();
        ItemTooltipTrigger.registerScreenOverlay();
        ChatTrigger.register();
        LifecycleTrigger.register();
        CommandTrigger.register();

        ModLog.CLIENT.info("客户端初始化完成（译文来源：{}，总开关：{}）",
                ModConfig.INSTANCE.general.translationSource, ModConfig.INSTANCE.general.enabled);
    }
}
