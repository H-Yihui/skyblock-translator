package com.npctranslator.config.section;

/** NPC 聊天气泡配置。 */
public class ChatBubbleConfig {
    public boolean enabled = true;
    public int duration = 6;
    public boolean npcOnly = true;
    public int maxDistance = 16;

    /** 校验聊天气泡正数约束。 */
    public void validate() {
        if (duration <= 0) duration = 6;
        if (maxDistance <= 0) maxDistance = 16;
    }
}
