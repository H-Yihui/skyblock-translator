package com.npctranslator.config.enums;

/** 语音朗读（TTS）触发范围模式。 */
public enum TtsMode {
    NPC_ONLY("npctranslator.config.tts.mode.npc_only"),
    ALL_CHAT("npctranslator.config.tts.mode.all_chat"),
    TRANSLATED_ONLY("npctranslator.config.tts.mode.translated_only");

    public final String key;

    TtsMode(String key) {
        this.key = key;
    }

    @Override
    public String toString() {
        return key;
    }
}
