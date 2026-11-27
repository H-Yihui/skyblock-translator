package com.npctranslator.mixin;

import com.npctranslator.HoverText;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.FormattedText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** 聊天中的"显示文本"悬停事件：文本在此处被拆分成提示行，须在拆分前完成翻译。 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class HoverTextMixin {
    @ModifyArg(method = "componentHoverEffect",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Font;split(Lnet/minecraft/network/chat/FormattedText;I)Ljava/util/List;"),
            index = 0, require = 0)
    private FormattedText npctranslator$hoverText(FormattedText text) {
        try {
            return HoverText.text(text);
        } catch (Throwable t) {
            return text;
        }
    }
}
