package com.npctranslator.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.npctranslator.trigger.ItemTooltipTrigger;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

// 在 Fabric 默认优先级的提示框回调之后读取价格等附加行。
@Mixin(value = ItemStack.class, priority = 900)
public class ItemStackMixin {

    /** 只变换返回值，不提前返回，以免跳过其他模组的提示框回调。 */
    @ModifyReturnValue(method = "getTooltipLines", at = @At("RETURN"))
    private List<Component> npctranslator$translateTooltip(List<Component> original) {
        List<Component> updated = ItemTooltipTrigger.onItemTooltip((ItemStack) (Object) this, original);
        return updated != null ? updated : original;
    }
}
