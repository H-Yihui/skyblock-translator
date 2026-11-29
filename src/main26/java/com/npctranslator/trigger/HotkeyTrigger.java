package com.npctranslator.trigger;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import com.npctranslator.client.ClientAccess;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.ItemTooltipStateStore;
import com.npctranslator.service.item.PageScanService;
import com.npctranslator.service.item.domain.ShortcutLabels;
import com.npctranslator.service.item.domain.TooltipAction;
import com.npctranslator.service.telemetry.ReportService;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 热键输入触发器：负责注册全部模组快捷键、采样每 Tick 按键边沿脉冲，
 * 并把原始按键状态转换为动作值对象下发至物品、整页扫描与反馈报告业务。
 */
public final class HotkeyTrigger {
    private static final Map<TranslationProvider, KeyMapping> PROVIDER_KEYS = new LinkedHashMap<>();
    private static final Map<TranslationProvider, Boolean> PROVIDER_LAST = new LinkedHashMap<>();
    private static final Map<TranslationProvider, Boolean> PROVIDER_JUST_PRESSED = new LinkedHashMap<>();

    private static KeyMapping keyTranslateCustom;
    private static KeyMapping keyRevertTranslation;
    private static KeyMapping keyTranslatePage;
    private static KeyMapping keyReport;
    private static KeyMapping menuKey;

    private static boolean revertJustPressed = false;
    private static boolean lastRevertState = false;
    private static boolean lastReportState = false;
    private static boolean lastPageState = false;
    private static boolean lastMenuState = false;
    private static long animationTick = 0;

    private HotkeyTrigger() {}

    /** 注册模组快捷键并挂载每客户端 Tick 轮询监听。 */
    public static void register() {
        KeyMapping.Category category = resolveCategory();

        // 中文增强版：Google / Gemini / Groq / Mistral / OpenRouter 在国内不可用，不注册快捷键占用键位
        keyTranslateCustom = new KeyMapping(
                "key.npctranslator.translate.custom", InputConstants.KEY_N, category);
        KeyMappingHelper.registerKeyMapping(keyTranslateCustom);
        PROVIDER_KEYS.put(TranslationProvider.CUSTOM, keyTranslateCustom);
        PROVIDER_LAST.put(TranslationProvider.CUSTOM, false);
        PROVIDER_JUST_PRESSED.put(TranslationProvider.CUSTOM, false);

        keyRevertTranslation = new KeyMapping(
                "key.npctranslator.translate.revert", InputConstants.KEY_V, category);
        KeyMappingHelper.registerKeyMapping(keyRevertTranslation);

        keyTranslatePage = new KeyMapping(
                "key.npctranslator.translate.page", InputConstants.KEY_M, category);
        KeyMappingHelper.registerKeyMapping(keyTranslatePage);

        keyReport = new KeyMapping(
                "key.npctranslator.report", InputConstants.KEY_F8, category);
        KeyMappingHelper.registerKeyMapping(keyReport);

        menuKey = new KeyMapping(
                "key.npctranslator.menu", InputConstants.KEY_Z, category);
        KeyMappingHelper.registerKeyMapping(menuKey);

        ClientTickEvents.END_CLIENT_TICK.register(HotkeyTrigger::onEndTick);
        ModLog.CLIENT.info("快捷键与 Tick 触发器注册完成");
    }

    /** 返回当前 Tick 内激活的提示框按键动作（无按键则返回 null）。 */
    public static TooltipAction currentTooltipAction() {
        boolean forceAi = isCtrlDown() || isShiftDown();
        for (Map.Entry<TranslationProvider, Boolean> e : PROVIDER_JUST_PRESSED.entrySet()) {
            if (Boolean.TRUE.equals(e.getValue())) {
                TranslationProvider p = e.getKey();
                if (!TranslationPolicy.isItemProviderEnabled(p)) continue;
                return forceAi ? TooltipAction.forceRetranslate(p) : TooltipAction.toggle(p);
            }
        }
        if (revertJustPressed) {
            return TooltipAction.revert();
        }
        return null;
    }

    /** 返回当前展示用的快捷键标签快照。 */
    public static ShortcutLabels shortcutLabels() {
        return new ShortcutLabels(
                getKeyName(keyTranslateCustom, "N"),
                getKeyName(keyRevertTranslation, "V"),
                getKeyName(keyTranslatePage, "M"),
                getKeyName(menuKey, "Z"),
                getKeyName(keyReport, "F8"));
    }

    /** 当前动画帧计数（供加载动画使用）。 */
    public static long animationTick() {
        return animationTick;
    }

    /** 检测当前是否按住 Shift 键（兼容 26.2 GLFW 与 26.3 SDL 签名）。 */
    public static boolean isShiftDown() {
        return isAnyKeyCodeDown(340, 344);
    }

    /** 检测当前是否按住 Ctrl 键（兼容 26.2 GLFW 与 26.3 SDL 签名）。 */
    public static boolean isCtrlDown() {
        return isAnyKeyCodeDown(341, 345);
    }

    private static void onEndTick(Minecraft client) {
        GlobalExceptionHandler.runSafe("hotkeyTick", () -> handleEndTick(client));
    }

    /** 处理客户端每 Tick 结尾的按键边沿检测、整页扫描与设置快捷键打开。 */
    private static void handleEndTick(Minecraft client) {
        for (Map.Entry<TranslationProvider, KeyMapping> e : PROVIDER_KEYS.entrySet()) {
            TranslationProvider p = e.getKey();
            boolean down = isKeyCurrentlyDown(e.getValue());
            boolean prev = Boolean.TRUE.equals(PROVIDER_LAST.get(p));
            PROVIDER_JUST_PRESSED.put(p, down && !prev);
            PROVIDER_LAST.put(p, down);
        }

        boolean pRevert = isKeyCurrentlyDown(keyRevertTranslation);
        revertJustPressed = pRevert && !lastRevertState;
        lastRevertState = pRevert;

        ItemTooltipStateStore.clearTickToggles();
        animationTick++;

        boolean reportDown = keyReport != null && isKeyCurrentlyDown(keyReport);
        if (reportDown && !lastReportState) {
            ReportService.writeAndNotify(client, null);
        }
        lastReportState = reportDown;

        boolean pageDown = isKeyCurrentlyDown(keyTranslatePage);
        boolean pagePressed = pageDown && !lastPageState;
        lastPageState = pageDown;
        GlobalExceptionHandler.runSafe("pageScanTick",
                () -> PageScanService.onClientTick(client, pagePressed, isShiftDown() || isCtrlDown()));

        while (menuKey.consumeClick()) {
            LifecycleTrigger.openSettings();
        }
        boolean pMenu = isKeyCurrentlyDown(menuKey);
        boolean menuJust = pMenu && !lastMenuState;
        lastMenuState = pMenu;
        if (menuJust) {
            Screen cur = ClientAccess.getScreen(client);
            if (cur instanceof AbstractContainerScreen<?> && !(cur.getFocused() instanceof EditBox)) {
                if (client.player != null) client.player.closeContainer();
                LifecycleTrigger.openSettings();
            }
        }
    }

    private static KeyMapping.Category resolveCategory() {
        try {
            String[] classNames = {
                    "net.minecraft.resources.Identifier",
                    "net.minecraft.resources.ResourceLocation",
                    "net.minecraft.util.Identifier"
            };
            Class<?> idClass = null;
            for (String name : classNames) {
                try {
                    idClass = Class.forName(name);
                    break;
                } catch (Exception ignored) {
                }
            }
            if (idClass != null) {
                Object idObj = null;
                try {
                    idObj = idClass.getMethod("parse", String.class).invoke(null, "npctranslator:keys");
                } catch (Exception e1) {
                    try {
                        idObj = idClass.getMethod("fromNamespaceAndPath", String.class, String.class)
                                .invoke(null, "npctranslator", "keys");
                    } catch (Exception ignored) {
                    }
                }
                if (idObj != null) {
                    try {
                        Method regMethod = KeyMapping.Category.class.getMethod("register", idClass);
                        return (KeyMapping.Category) regMethod.invoke(null, idObj);
                    } catch (Exception e3) {
                        try {
                            Constructor<?> constructor = KeyMapping.Category.class.getConstructor(idClass);
                            return (KeyMapping.Category) constructor.newInstance(idObj);
                        } catch (Exception e4) {
                            try {
                                Constructor<?> constructor = KeyMapping.Category.class.getConstructor(String.class);
                                return (KeyMapping.Category) constructor.newInstance("key.category.npctranslator.keys");
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            ModLog.CLIENT.warn("初始化自定义按键分类失败，回退至默认分类", e);
        }
        return KeyMapping.Category.MISC;
    }

    private static boolean isKeyCurrentlyDown(KeyMapping keyMapping) {
        if (keyMapping == null || keyMapping.isUnbound()) return false;
        Minecraft client = Minecraft.getInstance();
        if (client == null) return keyMapping.isDown();
        try {
            InputConstants.Key key = InputConstants.getKey(keyMapping.saveString());
            if (key == null || key.equals(InputConstants.UNKNOWN)) return false;
            int keyCode = key.getValue();
            if (keyCode != InputConstants.UNKNOWN.getValue() && keyCode > 0 && isRawKeyDown(client, keyCode)) {
                return true;
            }
            if (keyCode > 0) return false;
        } catch (Exception ignored) {
        }
        return keyMapping.isDown();
    }

    private static boolean isAnyKeyCodeDown(int leftCode, int rightCode) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return false;
        return isRawKeyDown(client, leftCode) || isRawKeyDown(client, rightCode);
    }

    private static boolean isRawKeyDown(Minecraft client, int keyCode) {
        try {
            try {
                Method m = InputConstants.class.getMethod("isKeyDown", int.class);
                return (boolean) m.invoke(null, keyCode);
            } catch (NoSuchMethodException e) {
                Method m = InputConstants.class.getMethod("isKeyDown", Window.class, int.class);
                return client.getWindow() != null && (boolean) m.invoke(null, client.getWindow(), keyCode);
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String getKeyName(KeyMapping bind, String def) {
        try {
            String n = bind.getTranslatedKeyMessage().getString().toUpperCase();
            if (n.isEmpty() || "-".equals(n) || "NONE".equals(n)) return def;
            return n;
        } catch (Exception e) {
            return def;
        }
    }
}
