package com.npctranslator.mixin;

import com.npctranslator.client.ClientAccess;
import com.npctranslator.NPCTranslatorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {
    @Unique private static final String TRIGGER = "   ";

    @Shadow protected EditBox input;

    @Unique private long npctranslator$editRevision;
    @Unique private long npctranslator$triggerRevision;
    @Unique private boolean npctranslator$settingValue;
    @Unique private String npctranslator$queuedSource;
    @Unique private String npctranslator$queuedTriggerValue;
    @Unique private CompletableFuture<String> npctranslator$pendingTranslation;

    @Inject(method = "onEdited", at = @At("TAIL"))
    private void npctranslator$queueTranslationAfterTripleSpace(String value, CallbackInfo ci) {
        if (npctranslator$settingValue) return;

        npctranslator$editRevision++;
        npctranslator$queuedSource = null;
        npctranslator$queuedTriggerValue = null;
        if (npctranslator$pendingTranslation != null && !npctranslator$pendingTranslation.isDone()) {
            npctranslator$pendingTranslation.cancel(true);
        }
        npctranslator$pendingTranslation = null;

        if (!NPCTranslatorClient.isChatInputTranslationEnabled()
                || !value.endsWith(TRIGGER)
                || input.getCursorPosition() != value.length()) {
            return;
        }

        String source = value.substring(0, value.length() - TRIGGER.length());
        if (source.isBlank() || source.stripLeading().startsWith("/")) return;

        // Leave the three spaces in the edit box until this frame has been extracted for rendering.
        npctranslator$triggerRevision = npctranslator$editRevision;
        npctranslator$queuedSource = source;
        npctranslator$queuedTriggerValue = value;
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void npctranslator$startQueuedTranslation(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
            float delta, CallbackInfo ci) {
        String source = npctranslator$queuedSource;
        String triggerValue = npctranslator$queuedTriggerValue;
        if (source == null || triggerValue == null) return;
        npctranslator$queuedSource = null;
        npctranslator$queuedTriggerValue = null;
        if (npctranslator$triggerRevision != npctranslator$editRevision
                || !input.getValue().equals(triggerValue)) {
            return;
        }

        String translating = Component.translatable("npctranslator.chat_input.translating").getString();
        npctranslator$setValue(translating);
        long requestRevision = npctranslator$editRevision;
        CompletableFuture<String> request = NPCTranslatorClient.translateChatInputAsync(source);
        npctranslator$pendingTranslation = request;
        request.whenComplete((translated, error) -> {
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> {
                if (npctranslator$pendingTranslation != request) return;
                npctranslator$pendingTranslation = null;
                if (requestRevision != npctranslator$editRevision
                        || ClientAccess.getScreen(client) != (Object) this
                        || !input.getValue().equals(translating)) {
                    return;
                }

                Throwable cause = error instanceof CompletionException && error.getCause() != null
                        ? error.getCause() : error;
                if (cause != null) {
                    npctranslator$setValue(source);
                    if (!(cause instanceof CancellationException)) {
                        NPCTranslatorClient.notifyTranslationError(cause);
                    }
                    return;
                }
                String result = translated == null ? "" : translated.trim();
                if (result.isEmpty()) {
                    npctranslator$setValue(source);
                    NPCTranslatorClient.notifyTranslationError(
                            new IllegalStateException("聊天输入翻译返回了空内容"));
                    return;
                }
                if (result.length() > 256) {
                    npctranslator$setValue(source);
                    NPCTranslatorClient.notifyTranslationError(
                            new IllegalStateException("聊天输入翻译超过 256 字符，已保留原文"));
                    return;
                }
                npctranslator$setValue(result);
            });
        });
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void npctranslator$cancelPendingTranslation(CallbackInfo ci) {
        npctranslator$queuedSource = null;
        npctranslator$queuedTriggerValue = null;
        if (npctranslator$pendingTranslation != null) {
            npctranslator$pendingTranslation.cancel(true);
            npctranslator$pendingTranslation = null;
        }
    }

    @Unique
    private void npctranslator$setValue(String value) {
        npctranslator$settingValue = true;
        try {
            input.setValue(value);
        } finally {
            npctranslator$settingValue = false;
        }
    }
}
