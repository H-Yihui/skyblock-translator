package com.npctranslator.service.item;

import com.npctranslator.service.item.domain.PageScanProgress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * 容器界面左上角整页翻译进度条渲染器。
 */
public final class PageProgressOverlay {
    private PageProgressOverlay() {}

    /** 在容器菜单提取渲染阶段后绘制进度文字与进度条。 */
    public static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) return;
        PageScanProgress p = PageScanService.progress();
        String text;
        int color;
        float frac = -1f;
        if (p.isRunning()) {
            int total = p.linesTotal();
            int done = Math.min(p.linesDone(), total);
            if (total > 0) {
                text = "整页翻译中 · " + p.items() + " 个物品 · " + done + "/" + total + " 句";
                frac = done / (float) total;
            } else {
                text = "整页翻译中 · " + p.items() + " 个物品";
            }
            color = 0xFFFFFF55;
        } else if (p.resultText() != null && System.currentTimeMillis() < p.resultUntil()) {
            text = p.resultText();
            color = p.resultColor();
        } else {
            return;
        }
        int w = mc.font.width(text);
        int x = 4;
        int y = 4;
        g.fill(x - 3, y - 3, x + w + 3, y + 9 + (frac >= 0 ? 5 : 2), 0xC0000000);
        g.text(mc.font, text, x, y, color, true);
        if (frac >= 0) {
            g.fill(x, y + 10, x + w, y + 12, 0xFF404040);
            g.fill(x, y + 10, x + Math.round(w * frac), y + 12, 0xFF55FF55);
        }
    }
}
