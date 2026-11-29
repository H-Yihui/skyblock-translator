package com.npctranslator.service.chat;

import com.mojang.blaze3d.platform.Window;
import com.npctranslator.config.ModConfig;
import com.npctranslator.service.chat.domain.ChatBubble;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;

/**
 * NPC 头顶气泡屏幕投影渲染器：将世界坐标中的气泡栈投影至 HUD 平面并绘制圆角气泡与尾标。
 */
public final class ChatBubbleRenderer {
    private ChatBubbleRenderer() {}

    /**
     * 在聊天组件渲染末尾叠加绘制活跃气泡栈。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>渲染前置检查</b>：确认气泡开关启用、存在活跃气泡栈且客户端世界/相机/窗口尺寸均有效。</li>
     *   <li><b>世界坐标追踪与视锥剔除</b>：同步栈底气泡绑定实体的最新坐标，过滤超出距离、位于相机后方或屏幕外的气泡栈。</li>
     *   <li><b>气泡栈逐条绘制</b>：将锚点投影至屏幕坐标后，自下而上依次堆叠绘制单个气泡与底部尾标。</li>
     * </ol>
     */
    public static void render(GuiGraphicsExtractor context, Font font) {
        // 1. 渲染前置检查：确认开关启用、存在气泡栈且相机与窗口有效
        ModConfig config = ModConfig.INSTANCE;
        if (config == null || !config.chatBubble.enabled) return;

        Collection<List<ChatBubble>> stacks = ChatBubbleService.getActiveBubbleStacks();
        if (stacks.isEmpty()) return;

        Minecraft client = Minecraft.getInstance();
        Camera camera = (client.level != null && client.player != null) ? getCamera(client) : null;
        Window window = camera != null ? client.getWindow() : null;
        if (window == null) return;

        int screenWidth = window.getGuiScaledWidth();
        int screenHeight = window.getGuiScaledHeight();
        if (screenWidth <= 0 || screenHeight <= 0) return;

        double maxDistSq = config.chatBubble.maxDistance * config.chatBubble.maxDistance;
        for (List<ChatBubble> stack : stacks) {
            if (stack.isEmpty()) continue;

            // 2. 世界坐标追踪与视锥剔除：同步绑定实体位置，过滤过远或不在视口内的气泡栈
            ChatBubble baseBubble = stack.get(stack.size() - 1);
            syncBubbleAnchor(client, baseBubble);
            if (client.player.distanceToSqr(baseBubble.x, baseBubble.y, baseBubble.z) > maxDistSq) continue;

            ScreenPoint anchor = projectToScreen(camera, baseBubble, screenWidth, screenHeight);
            if (anchor == null) continue;

            // 3. 气泡栈逐条绘制：自底向上堆叠绘制当前说话者的所有活跃气泡
            renderBubbleStack(context, font, stack, anchor);
        }
    }

    private static Camera getCamera(Minecraft client) {
        if (client.gameRenderer == null) return null;
        for (String mName : new String[] { "mainCamera", "getMainCamera" }) {
            try {
                Method m = client.gameRenderer.getClass().getMethod(mName);
                return (Camera) m.invoke(client.gameRenderer);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** 若气泡绑定了有效实体，同步更新其世界锚点坐标。 */
    private static void syncBubbleAnchor(Minecraft client, ChatBubble baseBubble) {
        if (baseBubble.entityId == -1) return;
        Entity e = client.level.getEntity(baseBubble.entityId);
        if (e == null) return;
        baseBubble.x = e.getX();
        baseBubble.y = (e instanceof ArmorStand)
                ? e.getY() + 0.35
                : e.getY() + e.getEyeHeight() + 0.45;
        baseBubble.z = e.getZ();
    }

    /** 将世界坐标投影至屏幕像素坐标；位于相机后方或屏幕可视区外较远时返回 null。 */
    private static ScreenPoint projectToScreen(Camera camera, ChatBubble baseBubble, int screenWidth, int screenHeight) {
        Vec3 camPos = camera.position();
        Vector3f rel = new Vector3f(
                (float) (baseBubble.x - camPos.x),
                (float) (baseBubble.y - camPos.y),
                (float) (baseBubble.z - camPos.z));
        new Quaternionf(camera.rotation()).conjugate().transform(rel);
        if (rel.z >= -0.5f) return null;

        float depth = -rel.z;
        float fov = camera.getFov() > 0f ? camera.getFov() : 70f;
        double tanHalfFov = Math.tan(Math.toRadians(fov) / 2.0);
        double aspect = (double) screenWidth / (double) screenHeight;

        float projX = (float) (rel.x / (depth * tanHalfFov * aspect));
        float projY = (float) (rel.y / (depth * tanHalfFov));
        int screenX = (int) ((screenWidth / 2.0f) * (1.0f + projX));
        int screenY = (int) ((screenHeight / 2.0f) * (1.0f - projY));
        if (screenX < -200 || screenX > screenWidth + 200 || screenY < -200 || screenY > screenHeight + 200) {
            return null;
        }
        return new ScreenPoint(screenX, screenY);
    }

    /** 自下而上渲染同一个说话者的堆叠气泡列表。 */
    private static void renderBubbleStack(GuiGraphicsExtractor context, Font font,
                                          List<ChatBubble> stack, ScreenPoint anchor) {
        int currentBottomY = anchor.y() - 10;
        for (int i = stack.size() - 1; i >= 0; i--) {
            ChatBubble bubble = stack.get(i);
            float alpha = bubble.getAlpha();
            if (alpha <= 0f) continue;

            boolean isTop = (i == 0);
            boolean isBottom = (i == stack.size() - 1);
            int topY = renderSingleBubble(context, font, bubble, anchor.x(), currentBottomY, alpha, isTop, isBottom);
            if (topY != Integer.MIN_VALUE) {
                currentBottomY = topY - 5;
            }
        }
    }

    /** 绘制单个聊天气泡并返回其顶部 Y 坐标；文本为空时跳过并返回 {@code Integer.MIN_VALUE}。 */
    private static int renderSingleBubble(GuiGraphicsExtractor context, Font font, ChatBubble bubble,
                                          int screenX, int bottomY, float alpha,
                                          boolean isTopBubble, boolean isBottomBubble) {
        String title = (bubble.isNpc ? "[NPC] " : "") + bubble.speakerName;
        List<FormattedCharSequence> lines = font.split(FormattedText.of(bubble.text), 165);
        if (lines.isEmpty()) return Integer.MIN_VALUE;

        int maxLineWidth = isTopBubble ? font.width(title) : 0;
        int maxLinesToRender = Math.min(lines.size(), 6);
        for (int l = 0; l < maxLinesToRender; l++) {
            maxLineWidth = Math.max(maxLineWidth, font.width(lines.get(l)));
        }

        int bubbleWidth = maxLineWidth + 18;
        int bubbleHeight = (isTopBubble ? 13 : 0) + (maxLinesToRender * 10) + 7;
        int y1 = bottomY - bubbleHeight;
        int x1 = screenX - bubbleWidth / 2;
        int x2 = screenX + bubbleWidth / 2;

        float renderAlpha = isBottomBubble ? alpha : alpha * 0.90f;
        int bgColor = (((int) (renderAlpha * 220) & 0xFF) << 24) | 0x10172A;
        int borderColor = (((int) (renderAlpha * 245) & 0xFF) << 24) | 0x38BDF8;
        int textAlpha = (int) (renderAlpha * 255) & 0xFF;
        int titleColor = (textAlpha << 24) | 0xFBBF24;
        int textColor = (textAlpha << 24) | 0xF8FAFC;

        drawRoundedBubble(context, x1, y1, x2, bottomY, bgColor, borderColor);
        if (isBottomBubble) {
            drawTail(context, screenX, bottomY, bgColor, borderColor);
        }

        int textY = y1 + 5;
        if (isTopBubble) {
            context.text(font, title, x1 + 9, textY, titleColor, true);
            textY += 12;
        }
        for (int l = 0; l < maxLinesToRender; l++) {
            context.text(font, lines.get(l), x1 + 9, textY, textColor, true);
            textY += 10;
        }
        return y1;
    }

    private static void drawRoundedBubble(GuiGraphicsExtractor context, int x1, int y1, int x2, int y2,
                                          int bgColor, int borderColor) {
        context.fill(x1 + 3, y1, x2 - 3, y2, bgColor);
        context.fill(x1, y1 + 3, x1 + 3, y2 - 3, bgColor);
        context.fill(x2 - 3, y1 + 3, x2, y2 - 3, bgColor);

        context.fill(x1 + 1, y1 + 2, x1 + 3, y1 + 3, bgColor);
        context.fill(x2 - 3, y1 + 2, x2 - 1, y1 + 3, bgColor);
        context.fill(x1 + 1, y2 - 3, x1 + 3, y2 - 2, bgColor);
        context.fill(x2 - 3, y2 - 3, x2 - 1, y2 - 2, bgColor);
        context.fill(x1 + 2, y1 + 1, x1 + 3, y1 + 2, bgColor);
        context.fill(x2 - 3, y1 + 1, x2 - 2, y1 + 2, bgColor);
        context.fill(x1 + 2, y2 - 2, x1 + 3, y2 - 1, bgColor);
        context.fill(x2 - 3, y2 - 2, x2 - 2, y2 - 1, bgColor);

        context.fill(x1 + 3, y1, x2 - 3, y1 + 1, borderColor);
        context.fill(x1 + 3, y2 - 1, x2 - 3, y2, borderColor);
        context.fill(x1, y1 + 3, x1 + 1, y2 - 3, borderColor);
        context.fill(x2 - 1, y1 + 3, x2, y2 - 3, borderColor);

        context.fill(x1 + 1, y1 + 2, x1 + 2, y1 + 3, borderColor);
        context.fill(x1 + 2, y1 + 1, x1 + 3, y1 + 2, borderColor);
        context.fill(x2 - 2, y1 + 2, x2 - 1, y1 + 3, borderColor);
        context.fill(x2 - 3, y1 + 1, x2 - 2, y1 + 2, borderColor);
        context.fill(x1 + 1, y2 - 3, x1 + 2, y2 - 2, borderColor);
        context.fill(x1 + 2, y2 - 2, x1 + 3, y2 - 1, borderColor);
        context.fill(x2 - 2, y2 - 3, x2 - 1, y2 - 2, borderColor);
        context.fill(x2 - 3, y2 - 2, x2 - 2, y2 - 1, borderColor);
    }

    private static void drawTail(GuiGraphicsExtractor context, int screenX, int y2, int bgColor, int borderColor) {
        context.fill(screenX - 3, y2, screenX + 4, y2 + 1, borderColor);
        context.fill(screenX - 2, y2 + 1, screenX + 3, y2 + 2, borderColor);
        context.fill(screenX - 1, y2 + 2, screenX + 2, y2 + 3, borderColor);
        context.fill(screenX, y2 + 3, screenX + 1, y2 + 4, borderColor);

        context.fill(screenX - 2, y2, screenX + 3, y2 + 1, bgColor);
        context.fill(screenX - 1, y2 + 1, screenX + 2, y2 + 2, bgColor);
        context.fill(screenX, y2 + 2, screenX + 1, y2 + 3, bgColor);
    }

    /** 气泡投影后的屏幕像素坐标。 */
    private record ScreenPoint(int x, int y) {}
}
