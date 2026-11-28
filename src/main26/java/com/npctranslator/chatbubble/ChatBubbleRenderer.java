package com.npctranslator.chatbubble;

import com.npctranslator.config.ModConfig;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Collection;
import java.util.List;
import java.lang.reflect.Method;
import net.minecraft.world.entity.decoration.ArmorStand;

public class ChatBubbleRenderer {
    public static void render(GuiGraphicsExtractor context, Font font) {
        ModConfig config = ModConfig.INSTANCE;
        if (config == null || !config.chatBubble.enabled) return;

        Collection<List<ChatBubble>> stacks = ChatBubbleManager.getActiveBubbleStacks();
        if (stacks.isEmpty()) return;

        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) return;

        Camera camera = getCamera(client);
        if (camera == null) return;

        Window window = client.getWindow();
        if (window == null) return;

        int screenWidth = window.getGuiScaledWidth();
        int screenHeight = window.getGuiScaledHeight();
        if (screenWidth <= 0 || screenHeight <= 0) return;

        double maxDist = config.chatBubble.maxDistance;
        double maxDistSq = maxDist * maxDist;
        Vec3 camPos = camera.position();

        for (List<ChatBubble> stack : stacks) {
            if (stack.isEmpty()) continue;

            // 使用最新气泡的位置
            ChatBubble baseBubble = stack.get(stack.size() - 1);

            // 若正在追踪实体则跟随其位置
            if (baseBubble.entityId != -1) {
                Entity e = client.level.getEntity(baseBubble.entityId);
                if (e != null) {
                    baseBubble.x = e.getX();
                    baseBubble.y = (e instanceof ArmorStand)
                            ? e.getY() + 0.35
                            : e.getY() + e.getEyeHeight() + 0.45;
                    baseBubble.z = e.getZ();
                }
            }

            double distSq = client.player.distanceToSqr(baseBubble.x, baseBubble.y, baseBubble.z);
            if (distSq > maxDistSq) continue;

            // 将世界坐标 (baseBubble.x, baseBubble.y, baseBubble.z) 投影到屏幕空间
            float dx = (float) (baseBubble.x - camPos.x);
            float dy = (float) (baseBubble.y - camPos.y);
            float dz = (float) (baseBubble.z - camPos.z);

            Vector3f rel = new Vector3f(dx, dy, dz);
            Quaternionf rot = new Quaternionf(camera.rotation()).conjugate();
            rot.transform(rel);

            // 检查是否在相机前方（OpenGL 视图空间：-Z 为正前方）
            if (rel.z >= -0.5f) continue;

            float depth = -rel.z;
            float fov = camera.getFov();
            if (fov <= 0f) fov = 70f;
            double tanHalfFov = Math.tan(Math.toRadians(fov) / 2.0);
            double aspect = (double) screenWidth / (double) screenHeight;

            float projX = (float) (rel.x / (depth * tanHalfFov * aspect));
            float projY = (float) (rel.y / (depth * tanHalfFov));

            int screenX = (int) ((screenWidth / 2.0f) * (1.0f + projX));
            int screenY = (int) ((screenHeight / 2.0f) * (1.0f - projY));

            if (screenX < -200 || screenX > screenWidth + 200 || screenY < -200 || screenY > screenHeight + 200) {
                continue;
            }

            // 从底部（最新）到顶部（最旧）垂直堆叠气泡
            // stack 的顺序：索引 0 为最旧，索引 (size - 1) 为最新。
            int currentBottomY = screenY - 10;

            for (int i = stack.size() - 1; i >= 0; i--) {
                ChatBubble bubble = stack.get(i);
                float alpha = bubble.getAlpha();
                if (alpha <= 0f) continue;

                boolean isTopBubble = (i == 0);
                boolean isBottomBubble = (i == stack.size() - 1);

                String title = (bubble.isNpc ? "[NPC] " : "") + bubble.speakerName;
                List<FormattedCharSequence> lines = font.split(FormattedText.of(bubble.text), 165);
                if (lines.isEmpty()) continue;

                int maxLineWidth = isTopBubble ? font.width(title) : 0;
                int maxLinesToRender = Math.min(lines.size(), 6);
                for (int l = 0; l < maxLinesToRender; l++) {
                    maxLineWidth = Math.max(maxLineWidth, font.width(lines.get(l)));
                }

                int bubbleWidth = maxLineWidth + 18;
                int bubbleHeight = (isTopBubble ? 13 : 0) + (maxLinesToRender * 10) + 7;

                int y2 = currentBottomY;
                int y1 = y2 - bubbleHeight;
                int x1 = screenX - bubbleWidth / 2;
                int x2 = screenX + bubbleWidth / 2;

                // 较旧的气泡使用略微柔和的透明度，以突出当前对话
                float renderAlpha = isBottomBubble ? alpha : alpha * 0.90f;

                int bgAlpha = (int) (renderAlpha * 220) & 0xFF;
                int borderAlpha = (int) (renderAlpha * 245) & 0xFF;
                int textAlpha = (int) (renderAlpha * 255) & 0xFF;

                int bgColor = (bgAlpha << 24) | 0x10172A;     // 深石板色背景
                int borderColor = (borderAlpha << 24) | 0x38BDF8; // 天蓝色边框
                int titleColor = (textAlpha << 24) | 0xFBBF24;    // 暖金色标题
                int textColor = (textAlpha << 24) | 0xF8FAFC;     // 柔和白色正文

                // 1. 自然圆角气泡主体与边框
                drawRoundedBubble(context, x1, y1, x2, y2, bgColor, borderColor);

                // 2. 底部气泡的向下指示小尾巴（指向 NPC 头部）
                if (isBottomBubble) {
                    drawTail(context, screenX, y2, bgColor, borderColor);
                }

                // 3. 最顶部气泡的标题（发言者名称）
                int textY = y1 + 5;
                if (isTopBubble) {
                    context.text(font, title, x1 + 9, textY, titleColor, true);
                    textY += 12;
                }

                // 4. 对话正文行
                for (int l = 0; l < maxLinesToRender; l++) {
                    context.text(font, lines.get(l), x1 + 9, textY, textColor, true);
                    textY += 10;
                }

                // 将底部锚点上移并留出 5px 间距，用于下一个堆叠气泡
                currentBottomY = y1 - 5;
            }
        }
    }

    private static Camera getCamera(Minecraft client) {
        if (client.gameRenderer == null) return null;
        for (String mName : new String[]{"mainCamera", "getMainCamera"}) {
            try {
                Method m = client.gameRenderer.getClass().getMethod(mName);
                return (Camera) m.invoke(client.gameRenderer);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static void drawRoundedBubble(GuiGraphicsExtractor context, int x1, int y1, int x2, int y2, int bgColor, int borderColor) {
        // 中心主体填充
        context.fill(x1 + 3, y1, x2 - 3, y2, bgColor);
        context.fill(x1, y1 + 3, x1 + 3, y2 - 3, bgColor);
        context.fill(x2 - 3, y1 + 3, x2, y2 - 3, bgColor);

        // 柔和圆角填充
        context.fill(x1 + 1, y1 + 2, x1 + 3, y1 + 3, bgColor);
        context.fill(x2 - 3, y1 + 2, x2 - 1, y1 + 3, bgColor);
        context.fill(x1 + 1, y2 - 3, x1 + 3, y2 - 2, bgColor);
        context.fill(x2 - 3, y2 - 3, x2 - 1, y2 - 2, bgColor);
        context.fill(x1 + 2, y1 + 1, x1 + 3, y1 + 2, bgColor);
        context.fill(x2 - 3, y1 + 1, x2 - 2, y1 + 2, bgColor);
        context.fill(x1 + 2, y2 - 2, x1 + 3, y2 - 1, bgColor);
        context.fill(x2 - 3, y2 - 2, x2 - 2, y2 - 1, bgColor);

        // 边框 - 水平线
        context.fill(x1 + 3, y1, x2 - 3, y1 + 1, borderColor);
        context.fill(x1 + 3, y2 - 1, x2 - 3, y2, borderColor);

        // 边框 - 垂直线
        context.fill(x1, y1 + 3, x1 + 1, y2 - 3, borderColor);
        context.fill(x2 - 1, y1 + 3, x2, y2 - 3, borderColor);

        // 圆角边框像素
        // 左上角
        context.fill(x1 + 1, y1 + 2, x1 + 2, y1 + 3, borderColor);
        context.fill(x1 + 2, y1 + 1, x1 + 3, y1 + 2, borderColor);
        // 右上角
        context.fill(x2 - 2, y1 + 2, x2 - 1, y1 + 3, borderColor);
        context.fill(x2 - 3, y1 + 1, x2 - 2, y1 + 2, borderColor);
        // 左下角
        context.fill(x1 + 1, y2 - 3, x1 + 2, y2 - 2, borderColor);
        context.fill(x1 + 2, y2 - 2, x1 + 3, y2 - 1, borderColor);
        // 右下角
        context.fill(x2 - 2, y2 - 3, x2 - 1, y2 - 2, borderColor);
        context.fill(x2 - 3, y2 - 2, x2 - 2, y2 - 1, borderColor);
    }

    private static void drawTail(GuiGraphicsExtractor context, int screenX, int y2, int bgColor, int borderColor) {
        // 指向 NPC 头部的三角形指示小尾巴
        context.fill(screenX - 3, y2, screenX + 4, y2 + 1, borderColor);
        context.fill(screenX - 2, y2 + 1, screenX + 3, y2 + 2, borderColor);
        context.fill(screenX - 1, y2 + 2, screenX + 2, y2 + 3, borderColor);
        context.fill(screenX, y2 + 3, screenX + 1, y2 + 4, borderColor);

        // 小尾巴内部填充
        context.fill(screenX - 2, y2, screenX + 3, y2 + 1, bgColor);
        context.fill(screenX - 1, y2 + 1, screenX + 2, y2 + 2, bgColor);
        context.fill(screenX, y2 + 2, screenX + 1, y2 + 3, bgColor);
    }
}
