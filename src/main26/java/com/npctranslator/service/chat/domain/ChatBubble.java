package com.npctranslator.service.chat.domain;

/**
 * NPC 头顶聊天气泡实体：持有发言者名称、文本、世界坐标、实体 ID 与渐隐生命周期。
 */
public class ChatBubble {
    public final String speakerName;
    public String text;
    public final long createdAt;
    public long durationMs;
    public double x;
    public double y;
    public double z;
    public int entityId;
    public boolean isNpc;
    public String msgId;

    public ChatBubble(String speakerName, String text, long durationMs,
                      double x, double y, double z, int entityId, boolean isNpc, String msgId) {
        this.speakerName = speakerName;
        this.text = text;
        this.createdAt = System.currentTimeMillis();
        this.durationMs = durationMs;
        this.x = x;
        this.y = y;
        this.z = z;
        this.entityId = entityId;
        this.isNpc = isNpc;
        this.msgId = msgId;
    }

    /** 确保剩余展示时间至少达到指定毫秒数。 */
    public void extendDuration(long minRemainingMs) {
        long elapsed = System.currentTimeMillis() - createdAt;
        long remaining = durationMs - elapsed;
        if (remaining < minRemainingMs) {
            this.durationMs = elapsed + minRemainingMs;
        }
    }

    /** 被更新气泡挤出堆栈时加速淡出。 */
    public void fastFade() {
        long elapsed = System.currentTimeMillis() - createdAt;
        this.durationMs = Math.min(this.durationMs, elapsed + 400L);
    }

    /** 计算当前帧的透明度（淡入 200ms、淡出 600ms）。 */
    public float getAlpha() {
        long elapsed = System.currentTimeMillis() - createdAt;
        if (elapsed > durationMs) return 0f;
        long remaining = durationMs - elapsed;
        if (remaining < 600) {
            return Math.max(0f, (float) remaining / 600f);
        }
        if (elapsed < 200) {
            return Math.min(1.0f, (float) elapsed / 200f);
        }
        return 1.0f;
    }
}
