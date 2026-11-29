package com.npctranslator.service.chat;

import com.npctranslator.config.ModConfig;
import com.npctranslator.service.chat.domain.ChatBubble;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * NPC 头顶聊天气泡生命周期管理服务：负责解析说话者坐标、堆叠气泡栈、
 * 接收异步翻译结果热更新及清理过期气泡。
 */
public final class ChatBubbleService {
    private static final Map<String, List<ChatBubble>> BUBBLES_BY_SPEAKER = new ConcurrentHashMap<>();
    private static final Map<String, ChatBubble> BUBBLES_BY_MSG_ID = new ConcurrentHashMap<>();
    private static final Pattern STRIP_COLOR_PATTERN = Pattern.compile("(?i)§[0-9a-fk-or]");

    private ChatBubbleService() {}

    /** 清理过期气泡并返回当前所有有效说话者气泡栈。 */
    public static Collection<List<ChatBubble>> getActiveBubbleStacks() {
        BUBBLES_BY_SPEAKER.entrySet().removeIf(entry -> {
            List<ChatBubble> list = entry.getValue();
            list.removeIf(b -> b.getAlpha() <= 0f);
            return list.isEmpty();
        });
        BUBBLES_BY_MSG_ID.values().removeIf(b -> b.getAlpha() <= 0f);
        return BUBBLES_BY_SPEAKER.values();
    }

    /**
     * 收到游戏聊天消息时创建并挂起对应说话者的气泡。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>前置过滤与说话者解析</b>：校验气泡总开关、最小长度与仅 NPC 过滤，拆出说话者名称与对话正文。</li>
     *   <li><b>世界坐标锚定</b>：在最大距离内搜索匹配的近景实体坐标；未命中时非 NPC 消息回退至玩家视线前方。</li>
     *   <li><b>气泡构造与入栈</b>：按文本长度计算动态停留时长，限制同一说话者最多堆叠 3 个气泡并索引消息 ID。</li>
     * </ol>
     */
    public static void onChatMessage(String msgId, String rawText, String translatedDialogue) {
        // 1. 前置过滤与说话者解析：校验气泡开关、文本长度与 NPC 约束并拆出说话者与对话
        ModConfig config = ModConfig.INSTANCE;
        if (config == null || !config.chatBubble.enabled) return;

        String clean = stripColor(rawText).trim();
        boolean isNpc = clean.contains("[NPC] ") || clean.contains("[NPC]");
        if (!canCreateBubble(config, clean, isNpc)) return;

        ParsedDialogue parsed = parseSpeakerAndDialogue(clean, isNpc);
        if (parsed == null) return;

        // 2. 世界坐标锚定：搜索最匹配的附近说话实体，未命中且允许非 NPC 时回退至视线前方
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) return;

        Entity matchedEntity = findNearestSpeakerEntity(client, parsed.speaker(), config.chatBubble.maxDistance, isNpc);
        Vec3 pos = resolveBubblePosition(client, matchedEntity, config.chatBubble.npcOnly);
        if (pos == null) return;

        // 3. 气泡构造与入栈：计算动态展示时长并挂入对应说话者队列与消息 ID 索引
        String bubbleText = (translatedDialogue != null && !translatedDialogue.isEmpty())
                ? translatedDialogue
                : parsed.dialogue();
        int entityId = matchedEntity != null ? matchedEntity.getId() : -1;
        enqueueSpeakerBubble(msgId, parsed.speaker(), bubbleText, pos, entityId, isNpc, config.chatBubble.duration);
    }

    /** 翻译完成时根据消息 ID 热更新对应气泡内容并延长可读时间。 */
    public static void onTranslationComplete(String msgId, String translatedFullText) {
        if (msgId == null) return;
        ChatBubble bubble = BUBBLES_BY_MSG_ID.get(msgId);
        if (bubble != null) {
            String clean = stripColor(translatedFullText);
            int colonIdx = clean.indexOf(':');
            bubble.text = colonIdx != -1 ? clean.substring(colonIdx + 1).trim() : clean.trim();
            bubble.extendDuration(4500L);
        }
    }

    /** 剥除颜色与格式代码。 */
    public static String stripColor(String str) {
        if (str == null) return "";
        return STRIP_COLOR_PATTERN.matcher(str).replaceAll("");
    }

    /** 校验聊天消息是否满足创建气泡的最小长度与仅 NPC 过滤条件。 */
    private static boolean canCreateBubble(ModConfig config, String clean, boolean isNpc) {
        return clean.length() >= 3 && (!config.chatBubble.npcOnly || isNpc);
    }

    /** 按 NPC 或普通玩家前缀解析说话者与对话正文，失败返回 null。 */
    private static ParsedDialogue parseSpeakerAndDialogue(String clean, boolean isNpc) {
        String speaker = "";
        String dialogue = "";
        if (isNpc) {
            int afterNpc = clean.indexOf("[NPC]") + "[NPC]".length();
            int colonIdx = clean.indexOf(':', afterNpc);
            if (colonIdx != -1) {
                speaker = clean.substring(afterNpc, colonIdx).trim();
                dialogue = clean.substring(colonIdx + 1).trim();
            }
        } else {
            int colonIdx = clean.indexOf(':');
            if (colonIdx > 0 && colonIdx < 32) {
                speaker = clean.substring(0, colonIdx).trim();
                dialogue = clean.substring(colonIdx + 1).trim();
            }
        }
        if (speaker.isEmpty() || dialogue.isEmpty()) return null;
        return new ParsedDialogue(speaker, dialogue);
    }

    /** 在指定半径内搜索名称与说话者匹配的最近实体。 */
    private static Entity findNearestSpeakerEntity(Minecraft client, String speaker, double maxDist, boolean isNpc) {
        double maxDistSq = maxDist * maxDist;
        Entity matched = null;
        double closestDistSq = Double.MAX_VALUE;
        try {
            for (Entity entity : client.level.entitiesForRendering()) {
                if (entity == client.player && isNpc) continue;
                double distSq = client.player.distanceToSqr(entity);
                if (distSq > maxDistSq || distSq >= closestDistSq) continue;
                if (entityMatchesSpeaker(entity, speaker)) {
                    closestDistSq = distSq;
                    matched = entity;
                }
            }
        } catch (Exception ignored) {
        }
        return matched;
    }

    private static boolean entityMatchesSpeaker(Entity entity, String speaker) {
        String entName = stripColor(entity.getName().getString());
        String custName = entity.getCustomName() != null ? stripColor(entity.getCustomName().getString()) : "";
        return matchesSpeaker(entName, speaker) || matchesSpeaker(custName, speaker);
    }

    private static boolean matchesSpeaker(String name, String speaker) {
        if (name == null || name.isEmpty() || speaker == null || speaker.isEmpty()) return false;
        String s1 = name.toLowerCase().trim();
        String s2 = speaker.toLowerCase().trim();
        return s1.equals(s2) || s1.contains(s2) || s2.contains(s1);
    }

    /** 计算气泡在世界中的初始悬浮坐标；仅 NPC 模式且未匹配到实体时返回 null。 */
    private static Vec3 resolveBubblePosition(Minecraft client, Entity matchedEntity, boolean npcOnly) {
        if (matchedEntity != null) {
            double by = (matchedEntity instanceof ArmorStand)
                    ? matchedEntity.getY() + 0.35
                    : matchedEntity.getY() + matchedEntity.getEyeHeight() + 0.45;
            return new Vec3(matchedEntity.getX(), by, matchedEntity.getZ());
        }
        if (npcOnly) return null;
        Vec3 look = client.player.getLookAngle();
        Vec3 eye = client.player.getEyePosition();
        return new Vec3(eye.x + look.x * 2.5, eye.y + look.y * 2.5, eye.z + look.z * 2.5);
    }

    /** 计算动态停留时间并将新气泡压入说话者气泡栈（最多保留 3 条）。 */
    private static void enqueueSpeakerBubble(String msgId, String speaker, String bubbleText,
                                             Vec3 pos, int entityId, boolean isNpc, int durationSec) {
        long baseDuration = durationSec * 1000L;
        long dynamicDuration = 4000L + (bubbleText.length() * 65L);
        long durationMs = Math.min(22000L, Math.max(baseDuration, dynamicDuration));

        ChatBubble bubble = new ChatBubble(speaker, bubbleText, durationMs, pos.x, pos.y, pos.z, entityId, isNpc, msgId);
        List<ChatBubble> speakerBubbles = BUBBLES_BY_SPEAKER.computeIfAbsent(
                speaker.toLowerCase(), k -> new CopyOnWriteArrayList<>());
        while (speakerBubbles.size() >= 3) {
            ChatBubble oldest = speakerBubbles.get(0);
            oldest.fastFade();
            speakerBubbles.remove(0);
        }
        speakerBubbles.add(bubble);
        if (msgId != null && !msgId.isEmpty()) {
            BUBBLES_BY_MSG_ID.put(msgId, bubble);
        }
    }

    /** 解析后的说话者与对话正文。 */
    private record ParsedDialogue(String speaker, String dialogue) {}
}
