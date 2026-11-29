package com.npctranslator.trigger;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.npctranslator.client.ClientAccess;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.ModPaths;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.chat.ChatTranslationService;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.service.telemetry.CoverageService;
import com.npctranslator.service.telemetry.ReportService;
import com.npctranslator.service.telemetry.domain.CoverageStats;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.text.TranslationUtil;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;

/**
 * 命令与本地伪命令触发器：负责注册 {@code /translate} 全部子命令，并接收
 * {@code CommandInterceptMixin} 拦截的点击/设置 API Key 本地指令后下发至对应业务服务。
 */
public final class CommandTrigger {
    private CommandTrigger() {}

    /** 注册全部客户端 Brigadier 命令。 */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register((LiteralArgumentBuilder) LiteralArgumentBuilder.literal("translate")
                    .executes(context -> GlobalExceptionHandler.callSafe("cmd:translate", () -> {
                        LifecycleTrigger.openSettings();
                        return 1;
                    }, 0))
                    .then(LiteralArgumentBuilder.literal("find")
                            .then(RequiredArgumentBuilder.argument("keyword", StringArgumentType.greedyString())
                                    .executes(context -> GlobalExceptionHandler.callSafe("cmd:find",
                                            () -> executeFind((String) context.getArgument("keyword", String.class)), 0))))
                    .then(LiteralArgumentBuilder.literal("forget")
                            .then(RequiredArgumentBuilder.argument("keyword", StringArgumentType.greedyString())
                                    .executes(context -> GlobalExceptionHandler.callSafe("cmd:forget",
                                            () -> executeForget((String) context.getArgument("keyword", String.class)), 0))))
                    .then(LiteralArgumentBuilder.literal("menus")
                            .executes(context -> GlobalExceptionHandler.callSafe("cmd:menus", CommandTrigger::executeMenus, 0)))
                    .then(LiteralArgumentBuilder.literal("forgetmenu")
                            .then(RequiredArgumentBuilder.argument("menu", StringArgumentType.greedyString())
                                    .executes(context -> GlobalExceptionHandler.callSafe("cmd:forgetmenu",
                                            () -> executeForgetMenu((String) context.getArgument("menu", String.class)), 0))))
                    .then(LiteralArgumentBuilder.literal("collect")
                            .executes(context -> GlobalExceptionHandler.callSafe("cmd:collect", CommandTrigger::executeCollectSummary, 0))
                            .then(LiteralArgumentBuilder.literal("reset").executes(context -> GlobalExceptionHandler.callSafe("cmd:collectReset", () -> {
                                CollectorService.reset();
                                Minecraft.getInstance().player.sendSystemMessage(
                                        Component.literal("[原文收集] 已清空，重新开始收集").withStyle(ChatFormatting.GREEN));
                                return 1;
                            }, 0))))
                    .then(LiteralArgumentBuilder.literal("coverage")
                            .executes(context -> GlobalExceptionHandler.callSafe("cmd:coverage", CommandTrigger::executeCoverageSummary, 0))
                            .then(LiteralArgumentBuilder.literal("reset").executes(context -> GlobalExceptionHandler.callSafe("cmd:coverageReset", () -> {
                                CoverageService.reset();
                                Minecraft.getInstance().player.sendSystemMessage(
                                        Component.literal("[翻译覆盖率] 已重新开始统计").withStyle(ChatFormatting.GREEN));
                                return 1;
                            }, 0))))
                    .then(LiteralArgumentBuilder.literal("report")
                            .executes(context -> GlobalExceptionHandler.callSafe("cmd:report", () -> {
                                ReportService.writeAndNotify(Minecraft.getInstance(), null);
                                return 1;
                            }, 0))
                            .then(RequiredArgumentBuilder.argument("note", StringArgumentType.greedyString())
                                    .executes(context -> GlobalExceptionHandler.callSafe("cmd:reportNote", () -> {
                                        ReportService.writeAndNotify(Minecraft.getInstance(),
                                                (String) context.getArgument("note", String.class));
                                        return 1;
                                    }, 0))))
                    .then(LiteralArgumentBuilder.literal("debug")
                            .executes(context -> GlobalExceptionHandler.callSafe("cmd:debug", () -> {
                                boolean enabled = ModLog.toggleDebugMode();
                                ModLog.CLIENT.info("翻译调试模式已{}", enabled ? "开启" : "关闭");
                                Minecraft.getInstance().player.sendSystemMessage(Component.literal(enabled
                                        ? "[翻译调试] 已开启：其他模组提示行的处理过程会写进 logs/latest.log，再输入一次关闭"
                                        : "[翻译调试] 已关闭").withStyle(ChatFormatting.AQUA));
                                return 1;
                            }, 0)))
                    .then(LiteralArgumentBuilder.literal("DeleteDict")
                            .executes(context -> GlobalExceptionHandler.callSafe("cmd:deleteDict", CommandTrigger::executeClearDictionary, 0)))
                    .then(LiteralArgumentBuilder.literal("Delete")
                            .then(LiteralArgumentBuilder.literal("dictionary")
                                    .executes(context -> GlobalExceptionHandler.callSafe("cmd:deleteDictionary", CommandTrigger::executeClearDictionary, 0)))));
        });
        ModLog.CLIENT.info("客户端 /translate 命令注册完成");
    }

    /** 处理 {@code sendCommand} 拦截到的本地命令；已消费返回 true。 */
    public static boolean onSendCommand(String command) {
        return GlobalExceptionHandler.callSafe("sendCommand", () -> dispatchSendCommand(command), false);
    }

    /** 处理聊天按钮点击发送的无确认命令；已消费返回 true。 */
    public static boolean onUnattendedCommand(String command) {
        return GlobalExceptionHandler.callSafe("unattendedCommand", () -> dispatchUnattendedCommand(command), false);
    }

    /** 分发 {@code sendCommand} 拦截到的本地命令，未命中时返回 false。 */
    private static boolean dispatchSendCommand(String command) {
        if (command == null) return false;
        if (command.startsWith("retranslate_npc ")) {
            ChatTranslationService.handleRetranslate(command.substring("retranslate_npc ".length()).trim());
            return true;
        }
        if (command.startsWith("translate_npc ")) {
            ChatTranslationService.handleTranslation(command.substring("translate_npc ".length()).trim());
            return true;
        }
        if (command.startsWith("npc_setkey ")) {
            saveGroqApiKey(command.substring("npc_setkey ".length()).trim());
            return true;
        }
        if (command.startsWith("revert_npc ")) {
            ChatTranslationService.handleRevert(command.substring("revert_npc ".length()).trim().split(" ")[0]);
            return true;
        }
        if ("translate".equals(command)) {
            LifecycleTrigger.openSettings();
            return true;
        }
        return false;
    }

    /** 分发聊天按钮点击的无确认命令，未命中时返回 false。 */
    private static boolean dispatchUnattendedCommand(String command) {
        if (command == null) return false;
        String rc = command.startsWith("/") ? command.substring(1) : command;
        if (rc.startsWith("retranslate_npc ")) {
            ChatTranslationService.handleRetranslate(rc.substring("retranslate_npc ".length()).trim());
            return true;
        }
        if (rc.startsWith("translate_npc ")) {
            ChatTranslationService.handleTranslation(rc.substring("translate_npc ".length()).trim());
            return true;
        }
        if (rc.startsWith("revert_npc ")) {
            ChatTranslationService.handleRevert(rc.substring("revert_npc ".length()).trim().split(" ")[0]);
            return true;
        }
        return false;
    }

    private static void saveGroqApiKey(String apiKey) {
        Minecraft client = Minecraft.getInstance();
        ModConfig.INSTANCE.api.groqApiKey = apiKey;
        ModConfig.save();
        ModLog.CONFIG.info("已更新 Groq API Key 并保存配置");
        if (client != null) {
            client.execute(() -> {
                ChatComponent chat = ClientAccess.getChatComponent(client);
                if (chat != null) {
                    chat.addClientSystemMessage(
                            Component.translatable("npctranslator.key_saved").withStyle(ChatFormatting.GREEN));
                }
            });
        }
    }

    private static int executeFind(String rawKw) {
        String kw = rawKw.trim();
        List<Map.Entry<String, String>> hits = DictionaryService.find(kw, 9);
        Minecraft mc = Minecraft.getInstance();
        if (hits.isEmpty()) {
            mc.player.sendSystemMessage(Component.translatable("npctranslator.find.none", kw).withStyle(ChatFormatting.GRAY));
            return 1;
        }
        mc.player.sendSystemMessage(Component.translatable("npctranslator.find.header", kw).withStyle(ChatFormatting.YELLOW));
        for (int i = 0; i < Math.min(8, hits.size()); i++) {
            Map.Entry<String, String> e = hits.get(i);
            String key = e.getKey();
            String orig = key.substring(key.indexOf(':') + 1);
            String menu = DictionaryService.menuOf(key);
            mc.player.sendSystemMessage(Component.literal(" "
                            + (menu != null ? "[" + menu + "] " : "")
                            + TranslationUtil.stripColorCodes(orig)
                            + " \u2192 "
                            + TranslationUtil.stripColorCodes(e.getValue()))
                    .withStyle(ChatFormatting.GRAY));
        }
        if (hits.size() > 8) {
            mc.player.sendSystemMessage(Component.literal(" …").withStyle(ChatFormatting.GRAY));
        }
        return 1;
    }

    private static int executeForget(String rawKw) {
        String kw = rawKw.trim();
        Minecraft mc = Minecraft.getInstance();
        if (kw.length() < 2) {
            mc.player.sendSystemMessage(Component.translatable("npctranslator.forget.too_short").withStyle(ChatFormatting.RED));
            return 0;
        }
        int n = DictionaryService.removeMatching(kw);
        LifecycleTrigger.clearAllRuntimeCaches();
        mc.player.sendSystemMessage(Component.translatable("npctranslator.forget.done", n, kw).withStyle(ChatFormatting.GREEN));
        return 1;
    }

    private static int executeMenus() {
        Minecraft mc = Minecraft.getInstance();
        List<Map.Entry<String, Integer>> menus = DictionaryService.menus();
        if (menus.isEmpty()) {
            mc.player.sendSystemMessage(Component.literal("[翻译] 还没有按菜单保存的译文").withStyle(ChatFormatting.GRAY));
            return 1;
        }
        mc.player.sendSystemMessage(Component.literal("[翻译] 按菜单保存的译文（菜单名 · 条数）：").withStyle(ChatFormatting.YELLOW));
        for (int i = 0; i < Math.min(15, menus.size()); i++) {
            Map.Entry<String, Integer> m = menus.get(i);
            mc.player.sendSystemMessage(Component.literal(" " + m.getKey() + " · " + m.getValue()).withStyle(ChatFormatting.GRAY));
        }
        if (menus.size() > 15) {
            mc.player.sendSystemMessage(Component.literal(" …共 " + menus.size() + " 个菜单").withStyle(ChatFormatting.GRAY));
        }
        mc.player.sendSystemMessage(Component.literal("用 /translate forgetmenu <菜单名> 清除某个菜单的译文").withStyle(ChatFormatting.DARK_GRAY));
        return 1;
    }

    private static int executeForgetMenu(String rawMenu) {
        String kw = rawMenu.trim();
        Minecraft mc = Minecraft.getInstance();
        if (kw.length() < 2) {
            mc.player.sendSystemMessage(Component.translatable("npctranslator.forget.too_short").withStyle(ChatFormatting.RED));
            return 0;
        }
        int n = DictionaryService.removeMenu(kw);
        LifecycleTrigger.clearAllRuntimeCaches();
        mc.player.sendSystemMessage(Component.literal("[翻译] 已清除菜单名含「" + kw + "」的 " + n
                + " 条译文，下次打开会重新翻译").withStyle(ChatFormatting.GREEN));
        return 1;
    }

    private static int executeCollectSummary() {
        CollectorService.flush();
        Minecraft mc = Minecraft.getInstance();
        boolean collecting = ModConfig.INSTANCE != null && ModConfig.INSTANCE.general.collectMenuText;
        mc.player.sendSystemMessage(Component.literal("[原文收集] " + (collecting ? "已开启" : "已关闭（设置 → 原文收集）")
                        + "，共 " + CollectorService.total() + " 条")
                .withStyle(ChatFormatting.YELLOW));
        for (Map.Entry<String, int[]> e : CollectorService.summary().entrySet()) {
            int[] v = e.getValue();
            mc.player.sendSystemMessage(Component.literal("  " + e.getKey() + "：" + v[0] + " 条"
                            + (v[1] > 0 ? "（本次新增 " + v[1] + "）" : ""))
                    .withStyle(ChatFormatting.GRAY));
        }
        mc.player.sendSystemMessage(Component.literal("文件：" + ModPaths.displayPath(ModPaths.COLLECTED_TEXT)
                        + "，玩一段时间后发给维护者整理进术语表；/translate collect reset 清空重新收集")
                .withStyle(ChatFormatting.DARK_GRAY));
        return 1;
    }

    private static int executeCoverageSummary() {
        Minecraft mc = Minecraft.getInstance();
        CoverageService.saveNow();
        CoverageStats stats = CoverageService.stats(6);
        mc.player.sendSystemMessage(Component.literal("[翻译覆盖率] 本次游戏看到的文本：已翻译 " + stats.covered()
                        + " 条，未覆盖 " + stats.missing() + " 条（" + stats.percentage() + "%）")
                .withStyle(ChatFormatting.YELLOW));
        for (String s : stats.sampleMissing()) {
            mc.player.sendSystemMessage(Component.literal(" 未覆盖 · " + s).withStyle(ChatFormatting.GRAY));
        }
        mc.player.sendSystemMessage(Component.literal("未覆盖的原文已记录到 "
                        + ModPaths.displayPath(ModPaths.MISSING_COVERAGE) + "，可补进术语表")
                .withStyle(ChatFormatting.DARK_GRAY));
        return 1;
    }

    private static int executeClearDictionary() {
        int count = DictionaryService.size();
        DictionaryService.clear();
        LifecycleTrigger.clearAllRuntimeCaches();
        Minecraft.getInstance().player.sendSystemMessage(Component.translatable("npctranslator.dict_cleared", count));
        return 1;
    }
}
