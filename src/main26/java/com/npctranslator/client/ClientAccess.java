package com.npctranslator.client;

import com.npctranslator.log.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.Screen;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** 集中处理不同 Minecraft 版本的聊天面板与界面访问，保留原有反射回退顺序。 */
public final class ClientAccess {
    private ClientAccess() {}

    /** 取得聊天面板；两条反射路径都失败时返回 null。 */
    public static ChatComponent getChatComponent(Minecraft client) {
        try {
            // 26.1：聊天面板挂在 client.gui 上
            Method getChat = client.gui.getClass().getMethod("getChat");
            return (ChatComponent) getChat.invoke(client.gui);
        } catch (Exception e) {
            try {
                // 26.2+：聊天面板挂在 client.gui.hud 上
                Field hudField = client.gui.getClass().getField("hud");
                Object hud = hudField.get(client.gui);
                Method getChat = hud.getClass().getMethod("getChat");
                return (ChatComponent) getChat.invoke(hud);
            } catch (Exception ex) {
                ModLog.CLIENT.warn("无法反射获取聊天面板", ex);
                return null;
            }
        }
    }

    /** 切换界面；传入 null 表示关闭当前界面。 */
    public static void setScreen(Minecraft client, Screen screen) {
        if (client == null) return;
        try {
            // 1.21.11 / 26.1：界面切换方法在客户端对象上
            Method setScreenMethod = client.getClass().getMethod("setScreen", Screen.class);
            setScreenMethod.invoke(client, screen);
        } catch (NoSuchMethodException e) {
            try {
                // 26.2 / 26.3：界面切换方法移到 client.gui
                Method setScreenMethod = client.gui.getClass().getMethod("setScreen", Screen.class);
                setScreenMethod.invoke(client.gui, screen);
            } catch (NoSuchMethodException ex) {
                try {
                    // 26.3：兼容改名后的 setScreenAndShow
                    Method setScreenMethod = client.getClass().getMethod("setScreenAndShow", Screen.class);
                    setScreenMethod.invoke(client, screen);
                } catch (Exception ex2) {
                    ModLog.CLIENT.warn("无法反射切换客户端界面", ex2);
                }
            } catch (Exception ex) {
                ModLog.CLIENT.warn("调用 client.gui.setScreen 失败", ex);
            }
        } catch (Exception e) {
            ModLog.CLIENT.warn("调用 client.setScreen 失败", e);
        }
    }

    /** 取得当前界面，供完成回调核对界面是否仍是发起请求的那个。 */
    public static Screen getScreen(Minecraft client) {
        try {
            // 1.21.11 / 26.1：界面字段在客户端对象上
            Field screenField = client.getClass().getField("screen");
            return (Screen) screenField.get(client);
        } catch (Exception e) {
            try {
                // 26.2 / 26.3：界面由 client.gui.screen() 返回
                Method screenMethod = client.gui.getClass().getMethod("screen");
                return (Screen) screenMethod.invoke(client.gui);
            } catch (Exception ex) {
                ModLog.CLIENT.warn("无法反射获取当前界面", ex);
                return null;
            }
        }
    }
}
