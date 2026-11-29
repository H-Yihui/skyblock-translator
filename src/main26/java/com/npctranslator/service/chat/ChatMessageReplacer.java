package com.npctranslator.service.chat;

import com.npctranslator.client.ClientAccess;
import com.npctranslator.mixin.ChatHudAccessor;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 聊天栏原位消息替换器：通过 {@link ChatHudAccessor} 在客户端主线程精确匹配点击命令标记，
 * 替换指定历史消息并保持当前滚动位置不变。
 */
public final class ChatMessageReplacer {
    private ChatMessageReplacer() {}

    /** 按唯一标记或回退文本匹配聊天历史条目并原位替换。 */
    public static void replace(Minecraft client, String searchMarker, Component newMessage) {
        if (client == null) return;
        ChatComponent chatHud = ClientAccess.getChatComponent(client);
        if (chatHud == null) return;
        ChatHudAccessor accessor = (ChatHudAccessor) chatHud;
        List<GuiMessage> messages = accessor.getMessages();
        for (int i = 0; i < messages.size(); i++) {
            GuiMessage line = messages.get(i);
            String fullStyled = extractClickCommands(line.content());
            if (containsMarker(fullStyled, searchMarker)) {
                GuiMessage newLine = new GuiMessage(line.addedTime(), newMessage, null, null, null);
                messages.set(i, newLine);
                int scroll = accessor.getScrolledLines();
                accessor.invokeRefresh();
                accessor.setScrolledLines(scroll);
                return;
            }
        }
        String searchText = searchMarker.trim();
        for (int i = 0; i < messages.size(); i++) {
            GuiMessage line = messages.get(i);
            String lineText = line.content().getString();
            if (lineText.contains(searchText) || searchText.contains(lineText.trim())) {
                GuiMessage newLine = new GuiMessage(line.addedTime(), newMessage, null, null, null);
                messages.set(i, newLine);
                int scroll = accessor.getScrolledLines();
                accessor.invokeRefresh();
                accessor.setScrolledLines(scroll);
                return;
            }
        }
    }

    private static String extractClickCommands(Component text) {
        StringBuilder sb = new StringBuilder();
        if (text.getStyle() != null && text.getStyle().getClickEvent() instanceof ClickEvent.RunCommand runCmd) {
            sb.append(runCmd.command()).append('\n');
        }
        for (Component sibling : text.getSiblings()) {
            sb.append(extractClickCommands(sibling));
        }
        return sb.toString();
    }

    /** marker 后必须紧跟非数字字符，以免 "translate_npc 1" 误匹配 "translate_npc 12"。 */
    private static boolean containsMarker(String hay, String marker) {
        int from = 0;
        while (true) {
            int at = hay.indexOf(marker, from);
            if (at < 0) return false;
            int end = at + marker.length();
            if (end >= hay.length() || !Character.isDigit(hay.charAt(end))) return true;
            from = at + 1;
        }
    }
}
