package com.npctranslator.trigger;

import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.chat.ChatBubbleRenderer;
import com.npctranslator.service.chat.ChatInputService;
import com.npctranslator.service.chat.ChatTranslationService;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.concurrent.CompletableFuture;

/**
 * 聊天触发器：注册游戏消息入站事件，并承接聊天框输入反译及头顶气泡渲染转发。
 */
public final class ChatTrigger {
    private ChatTrigger() {}

    /** 注册入站游戏消息拦截事件。 */
    public static void register() {
        ClientReceiveMessageEvents.MODIFY_GAME.register((text, overlay) ->
                GlobalExceptionHandler.callSafe("chatIncoming",
                        () -> ChatTranslationService.onIncomingMessage(text, overlay), text));
        ModLog.CLIENT.info("聊天触发器注册完成");
    }

    /** 响应 {@code ChatComponent.extractRenderState} 末尾回调，绘制 NPC 头顶气泡。 */
    public static void onRenderBubbles(GuiGraphicsExtractor context, Font font) {
        GlobalExceptionHandler.runSafe("renderBubbles", () -> ChatBubbleRenderer.render(context, font));
    }

    /** 检查聊天输入框反译开关是否开启。 */
    public static boolean isChatInputTranslationEnabled() {
        return GlobalExceptionHandler.callSafe("chatInputEnabled", ChatInputService::isEnabled, false);
    }

    /** 触发聊天输入框文本异步中翻英。 */
    public static CompletableFuture<String> onTranslateChatInput(String source) {
        return GlobalExceptionHandler.asyncSafe(() -> ChatInputService.translateAsync(source));
    }

    /** 将输入框翻译异常统一转交全局异常处理器通知。 */
    public static void onChatInputError(Throwable cause) {
        GlobalExceptionHandler.runSafe("chatInputError", () -> GlobalExceptionHandler.notifyChat(cause));
    }
}
